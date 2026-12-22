package app.auracall.core;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** One running Claude Code conversation. It stays open between questions. */
public final class Session {
    /** Gets the answer while it is being written. */
    public interface Listener {
        /** False once nobody waits for the answer anymore. */
        boolean isWanted();

        void onText(String piece);

        /** The last word is written. Claude Code may still need a moment to finish up. */
        void onWritten();
    }

    /** The answer to one question. */
    public static final class Answer {
        public final String text;
        public final boolean failed;
        /** True when interrupt() ended it early. */
        public final boolean stopped;
        public final long millis;

        Answer(String text, boolean failed, boolean stopped, long millis) {
            this.text = text;
            this.failed = failed;
            this.stopped = stopped;
            this.millis = millis;
        }
    }

    /** The model for a talk, and the one that takes over when the plan or a limit refuses the first. */
    public static final String FIRST = "claude-opus-5-6";
    public static final String SECOND = "sonnet";
    private static final int TIMEOUT_SECONDS = 180;
    /** After interrupt(), an answer ends within milliseconds. The person is waiting. */
    private static final int STOP_SECONDS = 5;
    private static final String END = "";
    private final Process process;
    private final Log log;
    private final Runnable onEnd;
    private final BlockingQueue<String> lines = new LinkedBlockingQueue<String>();
    private final Object writing = new Object();
    private boolean asking;
    private boolean interrupted;
    private int requests;
    private boolean switched;
    /** The model that answers now, as Claude Code names it. */
    private volatile String model = "";
    private long interruptedAt;

    /**
     * @param chosen the model that should answer
     * @param style how Claude should talk
     * @param tools the settings file for the phone tools
     * @param onEnd runs when the conversation ends, for any reason
     */
    public Session(Linux linux, String chosen, String style, String tools, Log log, Runnable onEnd) throws IOException {
        this.log = log;
        this.onEnd = onEnd;
        linux.prepare();
        linux.writePrivate("run/aura/tools.json", tools);
        // Little thinking makes quick answers. A call needs those most.
        List<String> command = new ArrayList<String>(Arrays.asList("claude", "-p", "--model", chosen,
                "--input-format", "stream-json", "--output-format", "stream-json", "--verbose",
                "--include-partial-messages", "--tools", "", "--strict-mcp-config",
                "--mcp-config", "/run/aura/tools.json", "--allowedTools", PhoneTools.ALLOWED,
                "--append-system-prompt", style));
        // This one helps when the model is overloaded. A refusal is handled in ask.
        if (!chosen.equals(SECOND)) command.addAll(Arrays.asList("--fallback-model", SECOND));
        process = linux.command(Collections.singletonMap("CLAUDE_CODE_EFFORT_LEVEL", "low"), command.toArray(new String[0])).start();
        read(process.getInputStream(), true);
        read(process.getErrorStream(), false);
    }

    public boolean isAlive() {
        return process.isAlive();
    }

    public void close() {
        process.destroyForcibly();
    }

    /** Asks one question and waits for the whole answer. A model that is refused makes way for the second one. */
    public Answer ask(String question, Listener listener) throws IOException {
        Answer answer = askOnce(question, listener);
        if (!answer.failed || switched || !refusesModel(answer.text)) return answer;
        log.add("This model is not available now, so " + SECOND + " answers: " + answer.text);
        synchronized (writing) {
            write("{\"type\":\"control_request\",\"request_id\":\"model-" + ++requests
                    + "\",\"request\":{\"subtype\":\"set_model\",\"model\":\"" + SECOND + "\"}}");
            switched = true;
        }
        return askOnce(question, listener);
    }

    /** True for a message that is about the model alone. The person's other limits hold for every model. */
    static boolean refusesModel(String message) {
        return message.matches("(?is).*(\\bopus\\b|selected model|restricts model|model .*(not available|restricted)).*");
    }

    /** True once the second model had to take over. */
    public boolean hasSwitched() {
        return switched;
    }

    /** The model that answered last, or an empty string. */
    public String model() {
        return model;
    }

    private Answer askOnce(String question, Listener listener) throws IOException {
        long start = System.nanoTime();
        synchronized (writing) {
            if (listener != null && !listener.isWanted()) return new Answer("", false, true, 0);
            lines.clear();
            interrupted = false;
            asking = true;
            write(message(question));
        }
        try {
            return answer(start, listener);
        } finally {
            synchronized (writing) {
                asking = false;
            }
        }
    }

    /** Stops the answer that is being written. What was said so far stays in the conversation. */
    public void interrupt() {
        synchronized (writing) {
            if (!asking || interrupted) return;
            interrupted = true;
            interruptedAt = System.nanoTime();
            try {
                write("{\"type\":\"control_request\",\"request_id\":\"stop-" + ++requests + "\",\"request\":{\"subtype\":\"interrupt\"}}");
            } catch (IOException ended) {
                // Then there is nothing left to stop.
            }
        }
    }

    private void write(String line) throws IOException {
        OutputStream in = process.getOutputStream();
        in.write((line + "\n").getBytes(StandardCharsets.UTF_8));
        in.flush();
    }

    private Answer answer(long start, Listener listener) throws IOException {
        long end = start + TIMEOUT_SECONDS * 1000000000L;
        while (true) {
            String line;
            try {
                line = lines.poll(1, TimeUnit.SECONDS);
            } catch (InterruptedException stop) {
                throw new StoppedException();
            }
            if (line == null && !process.isAlive()) throw new IOException("Claude Code stopped while answering");
            if (line == null && doesNotStop()) {
                close();
                throw new IOException("Claude Code did not stop when asked to");
            }
            if (line == null && System.nanoTime() < end) continue;
            if (line == null) {
                close();
                throw new IOException("No answer after " + TIMEOUT_SECONDS + " seconds");
            }
            if (line.equals(END)) throw new IOException("Claude Code stopped while answering");
            JSONObject event = parse(line);
            if (event == null) continue;
            if ("init".equals(event.optString("subtype"))) model = event.optString("model");
            String piece = piece(event);
            if (!piece.isEmpty() && listener != null) listener.onText(piece);
            if (listener != null && isLast(event)) listener.onWritten();
            if (!"result".equals(event.optString("type"))) continue;
            long millis = (System.nanoTime() - start) / 1000000;
            boolean stopped;
            synchronized (writing) {
                stopped = interrupted;
            }
            return new Answer(event.optString("result"), event.optBoolean("is_error") && !stopped, stopped, millis);
        }
    }

    private boolean doesNotStop() {
        synchronized (writing) {
            return interrupted && System.nanoTime() - interruptedAt > STOP_SECONDS * 1000000000L;
        }
    }

    /** The new words in a streaming event, or an empty string. */
    private static String piece(JSONObject event) {
        if (!"stream_event".equals(event.optString("type"))) return "";
        JSONObject inner = event.optJSONObject("event");
        JSONObject delta = inner == null ? null : inner.optJSONObject("delta");
        if (delta != null && "text_delta".equals(delta.optString("type"))) return delta.optString("text");
        // Text before and after a tool call arrives in separate blocks, and must not run together.
        return inner != null && "content_block_stop".equals(inner.optString("type")) ? "\n" : "";
    }

    /** True for the event that ends an answer, and not for one that a tool call follows. */
    private static boolean isLast(JSONObject event) {
        JSONObject inner = event.optJSONObject("event");
        JSONObject delta = inner == null ? null : inner.optJSONObject("delta");
        return delta != null && "end_turn".equals(delta.optString("stop_reason"));
    }

    private static String message(String question) {
        try {
            JSONArray content = new JSONArray().put(new JSONObject().put("type", "text").put("text", question));
            return new JSONObject().put("type", "user")
                    .put("message", new JSONObject().put("role", "user").put("content", content)).toString();
        } catch (JSONException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static JSONObject parse(String line) {
        try {
            return new JSONObject(line);
        } catch (JSONException notJson) {
            return null;
        }
    }

    private void read(final InputStream stream, final boolean events) {
        Thread thread = new Thread(events ? "session-events" : "session-errors") {
            @Override
            public void run() {
                try {
                    BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8));
                    for (String line; (line = reader.readLine()) != null; ) {
                        if (line.isEmpty()) continue;
                        if (events) lines.add(line);
                        else log.add("Claude Code: " + line);
                    }
                } catch (IOException closed) {
                    // The process ended.
                } finally {
                    if (events) {
                        lines.add(END);
                        onEnd.run();
                    }
                }
            }
        };
        thread.setDaemon(true);
        thread.start();
    }
}
