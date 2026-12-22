package app.auracall.core;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * A second Claude Code beside the call, connected to the person's account with
 * Remote Control. It carries messages from this phone to one other chat, and
 * can do nothing else: its only tool is SendMessage, and the app checks each
 * use before it happens. Claude Code refuses what other chats send to it.
 */
public final class Courier {
    /** Hears what happens. Called from the reading thread. */
    public interface Owner {
        /** @param address this phone's own session, to connect with the same one again, or an empty string when nothing changed */
        void onConnected(String address);

        /** The connection could not be made, or is lost for good. */
        void onDisconnected(String problem);

        void onEnd();
    }

    private static final int SEND_SECONDS = 120;
    private static final String CONNECT = "connect";
    private static final String STYLE = "You carry messages from a phone app to another Claude chat of the same person. When the app "
            + "asks you to send a message, call SendMessage once, exactly as told, and then answer with the single word done. The app "
            + "puts its own full words into the message before it goes out.";

    private final Process process;
    private final Log log;
    private final Owner owner;
    private final String name;
    private final Object lock = new Object();

    // Guarded by lock.
    private boolean reattaching;
    /** True once Claude Code has agreed to connect. */
    private boolean enabled;
    /** False while the network is away. Claude Code then connects again by itself. */
    private boolean up = true;
    private String to = "";
    private String words = "";
    private boolean allowed;
    /** What came of the message, or null while nobody knows. */
    private String outcome;
    /** True once Claude Code is done with it and free for the next one. */
    private boolean done;

    /**
     * @param name  how this phone shows up among the person's chats
     * @param known the address from an earlier connection, or an empty string
     */
    public Courier(Linux linux, String name, String known, Log log, Owner owner) throws IOException {
        this.log = log;
        this.owner = owner;
        this.name = name;
        reattaching = !known.isEmpty();
        linux.prepare();
        process = linux.command(Collections.singletonMap("CLAUDE_CODE_EFFORT_LEVEL", "low"), "claude", "-p",
                "--input-format", "stream-json", "--output-format", "stream-json", "--verbose",
                "--model", "haiku", "--tools", "SendMessage", "--allowedTools", "SendMessage", "--strict-mcp-config",
                "--settings", "{\"crossSessionInbound\":\"refuse\"}", "--append-system-prompt", STYLE).start();
        read(process.getInputStream(), true);
        read(process.getErrorStream(), false);
        try {
            JSONObject hook = new JSONObject().put("matcher", "SendMessage").put("hookCallbackIds", new JSONArray().put("send"));
            control("start", new JSONObject().put("subtype", "initialize")
                    .put("hooks", new JSONObject().put("PreToolUse", new JSONArray().put(hook))));
            connect(known);
        } catch (JSONException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    public boolean isConnected() {
        synchronized (lock) {
            return enabled && up;
        }
    }

    public boolean isAlive() {
        return process.isAlive();
    }

    public void close() {
        process.destroyForcibly();
    }

    /** Sends exactly these words to that address. Returns an empty string once they are delivered, or what went wrong. */
    public String send(String address, String message) throws IOException {
        synchronized (lock) {
            to = address;
            words = message;
            allowed = false;
            outcome = null;
            done = false;
        }
        try {
            write(new JSONObject().put("type", "user").put("message", new JSONObject().put("role", "user").put("content",
                    new JSONArray().put(new JSONObject().put("type", "text").put("text",
                            "Use SendMessage to send the message \"From Aura Call\" to \"" + address + "\".")))));
        } catch (JSONException impossible) {
            throw new IllegalStateException(impossible);
        }
        long end = System.nanoTime() + SEND_SECONDS * 1000000000L;
        synchronized (lock) {
            try {
                while (!done) {
                    long left = (end - System.nanoTime()) / 1000000;
                    if (left <= 0) break;
                    lock.wait(left);
                }
                return outcome == null ? "No answer after " + SEND_SECONDS + " seconds" : outcome;
            } catch (InterruptedException stop) {
                throw new StoppedException();
            } finally {
                to = "";
                words = "";
            }
        }
    }

    private void connect(String known) throws IOException, JSONException {
        JSONObject request = new JSONObject().put("subtype", "remote_control").put("enabled", true).put("name", name)
                .put("keep_session_on_exit", true);
        if (!known.isEmpty()) request.put("reattach_session_id", known);
        control(CONNECT, request);
    }

    private void control(String id, JSONObject request) throws IOException, JSONException {
        write(new JSONObject().put("type", "control_request").put("request_id", id).put("request", request));
    }

    private void write(JSONObject message) throws IOException {
        synchronized (process) {
            OutputStream in = process.getOutputStream();
            in.write((message.toString() + "\n").getBytes(StandardCharsets.UTF_8));
            in.flush();
        }
    }

    private void event(JSONObject event) throws IOException, JSONException {
        String type = event.optString("type");
        if (type.equals("control_response")) {
            JSONObject response = event.optJSONObject("response");
            if (response != null && CONNECT.equals(response.optString("request_id"))) answered(response);
        } else if (type.equals("control_request")) {
            JSONObject request = event.getJSONObject("request");
            write(new JSONObject().put("type", "control_response").put("response", new JSONObject().put("subtype", "success")
                    .put("request_id", event.getString("request_id")).put("response", decide(request))));
        } else if (type.equals("system") && "bridge_state".equals(event.optString("subtype"))) {
            state(event.optString("state"), event.optString("detail"));
        } else if (type.equals("user")) {
            JSONObject used = event.optJSONObject("tool_use_result");
            if (used != null && used.has("success")) {
                settle(used.optBoolean("success") ? "" : problem(used.optString("message")), false);
            }
        } else if (type.equals("result") && event.optJSONObject("origin") == null) {
            // The words count only when no message was sent.
            settle(event.optBoolean("is_error") ? problem(event.optString("result")) : "Claude Code did not send it", true);
        }
    }

    /** The answer to the request to connect. */
    private void answered(JSONObject response) throws IOException, JSONException {
        boolean again;
        synchronized (lock) {
            again = reattaching;
            reattaching = false;
        }
        if (response.optString("subtype").equals("success")) {
            JSONObject inner = response.optJSONObject("response");
            String address = inner == null ? "" : Letter.chat(inner.optString("bridge_session_id"));
            if (address.isEmpty() && inner != null) address = Letter.chat(inner.optString("session_url"));
            synchronized (lock) {
                enabled = true;
            }
            owner.onConnected(address);
        } else if (again) {
            connect("");
        } else {
            owner.onDisconnected(problem(response.optString("error")));
        }
    }

    private void state(String state, String detail) {
        boolean back;
        boolean lost;
        synchronized (lock) {
            back = enabled && !up && state.equals("connected");
            // Before that, the answer to the request says what went wrong.
            lost = enabled && state.equals("failed");
            if (state.equals("connected")) up = true;
            else if (state.equals("failed") || state.equals("reconnecting") || state.equals("disconnected")) up = false;
        }
        if (back) owner.onConnected("");
        else if (lost) owner.onDisconnected(problem(detail));
    }

    /** Lets one message pass: the one that the app asked for, in the app's own words and to the app's address. */
    private JSONObject decide(JSONObject request) throws JSONException {
        if (!request.optString("subtype").equals("hook_callback")) {
            return new JSONObject().put("behavior", "deny").put("message", "The app does not allow this");
        }
        JSONObject decision = new JSONObject().put("hookEventName", "PreToolUse");
        synchronized (lock) {
            if (to.isEmpty() || allowed) {
                decision.put("permissionDecision", "deny").put("permissionDecisionReason", "The app did not ask for this message");
            } else {
                allowed = true;
                decision.put("permissionDecision", "allow").put("updatedInput", new JSONObject()
                        .put("to", to).put("summary", "From Aura Call").put("message", words));
            }
        }
        return new JSONObject().put("hookSpecificOutput", decision);
    }

    /** Keeps the first news about the message. Last means that nothing more will come. */
    private void settle(String news, boolean last) {
        synchronized (lock) {
            if (to.isEmpty()) return;
            if (outcome == null) outcome = news;
            done = last;
            lock.notifyAll();
        }
    }

    /** Claude Code's own words, without the ids in them. */
    private static String problem(String text) {
        if (text.trim().equals("/login")) return "Sign in to Claude again. Remote Control needs a claude.ai sign-in.";
        String clean = Log.clean(text.replaceAll("(bridge:)?(session|cse)_[A-Za-z0-9]+", "the chat"));
        return clean.isEmpty() ? "No connection" : clean;
    }

    private void read(final InputStream stream, final boolean events) {
        Thread thread = new Thread(events ? "courier-events" : "courier-errors") {
            @Override
            public void run() {
                try {
                    BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8));
                    for (String line; (line = reader.readLine()) != null; ) {
                        if (line.isEmpty()) continue;
                        if (!events) {
                            log.add("Connection: " + problem(line));
                            continue;
                        }
                        try {
                            event(new JSONObject(line));
                        } catch (JSONException notForUs) {
                            // An event of another shape.
                        }
                    }
                } catch (IOException closed) {
                    // The process ended.
                } finally {
                    if (events) {
                        synchronized (lock) {
                            enabled = false;
                        }
                        settle("Claude Code stopped", true);
                        owner.onEnd();
                    }
                }
            }
        };
        thread.setDaemon(true);
        thread.start();
    }
}
