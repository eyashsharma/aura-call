package app.auracall.core;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * The few things Claude may do on this phone: list, set and delete alarms,
 * remember or forget a fact, pass a request on to the person's main chat, and
 * end the call. Claude Code reaches them as an MCP server that only listens on
 * the phone itself and asks for a secret that is new on every start.
 */
public final class PhoneTools {
    /** Does the work and returns what to tell Claude. */
    public interface Phone {
        String setAlarm(JSONObject request);

        String listAlarms();

        String deleteAlarm(String id);

        String remember(String text);

        String forget(String id);

        String passOn(String request);

        String whatIsLeft();

        String endCall();
    }

    public static final String ALLOWED =
            "mcp__phone__set_alarm,mcp__phone__list_alarms,mcp__phone__delete_alarm,"
            + "mcp__phone__remember,mcp__phone__forget,mcp__phone__pass_on,mcp__phone__setup_left,mcp__phone__end_call";
    private static final int BODY_LIMIT = 1 << 20;

    private final Phone phone;
    private final ServerSocket socket;
    private final String secret;

    public PhoneTools(Phone phone) throws IOException {
        this.phone = phone;
        byte[] random = new byte[24];
        new SecureRandom().nextBytes(random);
        StringBuilder hex = new StringBuilder();
        for (byte b : random) hex.append(String.format("%02x", b & 0xff));
        secret = hex.toString();
        socket = new ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"));
        Thread thread = new Thread("phone-tools") {
            @Override
            public void run() {
                while (!socket.isClosed()) {
                    try {
                        serve(socket.accept());
                    } catch (IOException closed) {
                        // The next request gets a new connection.
                    }
                }
            }
        };
        thread.setDaemon(true);
        thread.start();
    }

    /** The settings file that tells Claude Code where these tools are. */
    public String config() {
        try {
            JSONObject server = new JSONObject().put("type", "http")
                    .put("url", "http://127.0.0.1:" + socket.getLocalPort() + "/mcp")
                    .put("headers", new JSONObject().put("Authorization", "Bearer " + secret));
            return new JSONObject().put("mcpServers", new JSONObject().put("phone", server)).toString();
        } catch (JSONException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    public void close() {
        try {
            socket.close();
        } catch (IOException ignored) {
            // Nothing left to close.
        }
    }

    private void serve(final Socket client) {
        Thread thread = new Thread("phone-tools-request") {
            @Override
            public void run() {
                try {
                    client.setSoTimeout(30000);
                    answer(client);
                } catch (IOException dropped) {
                    // The client went away.
                } catch (RuntimeException unreadable) {
                    // Not a request we understand.
                } finally {
                    try {
                        client.close();
                    } catch (IOException ignored) {
                        // Already closed.
                    }
                }
            }
        };
        thread.setDaemon(true);
        thread.start();
    }

    private void answer(Socket client) throws IOException {
        InputStream in = new BufferedInputStream(client.getInputStream());
        String request = line(in);
        int length = 0;
        String authorization = "";
        for (String header; !(header = line(in)).isEmpty(); ) {
            int colon = header.indexOf(':');
            if (colon < 0) continue;
            String name = header.substring(0, colon).toLowerCase(Locale.US);
            String value = header.substring(colon + 1).trim();
            if (name.equals("content-length")) length = Integer.parseInt(value);
            if (name.equals("authorization")) authorization = value;
        }
        if (!MessageDigest.isEqual(authorization.getBytes(StandardCharsets.UTF_8),
                ("Bearer " + secret).getBytes(StandardCharsets.UTF_8))) {
            send(client, "403 Forbidden", "");
            return;
        }
        if (!request.startsWith("POST /mcp ")) {
            send(client, "405 Method Not Allowed", "");
            return;
        }
        if (length < 0 || length > BODY_LIMIT) {
            send(client, "413 Payload Too Large", "");
            return;
        }
        byte[] body = new byte[length];
        for (int at = 0; at < length; ) {
            int n = in.read(body, at, length - at);
            if (n < 0) return;
            at += n;
        }
        try {
            JSONObject message = new JSONObject(new String(body, StandardCharsets.UTF_8));
            JSONObject reply = handle(message);
            if (reply == null) send(client, "202 Accepted", "");
            else send(client, "200 OK", reply.toString());
        } catch (JSONException notJson) {
            send(client, "400 Bad Request", "");
        }
    }

    /** Returns null for a notification, which gets no answer. */
    private JSONObject handle(JSONObject message) throws JSONException {
        if (!message.has("id")) return null;
        JSONObject reply = new JSONObject().put("jsonrpc", "2.0").put("id", message.get("id"));
        String method = message.optString("method");
        JSONObject params = message.optJSONObject("params");
        if (params == null) params = new JSONObject();
        if (method.equals("initialize")) {
            return reply.put("result", new JSONObject()
                    .put("protocolVersion", params.optString("protocolVersion", "2025-03-26"))
                    .put("capabilities", new JSONObject().put("tools", new JSONObject()))
                    .put("serverInfo", new JSONObject().put("name", "phone").put("version", "1")));
        }
        if (method.equals("ping")) return reply.put("result", new JSONObject());
        if (method.equals("tools/list")) return reply.put("result", new JSONObject().put("tools", tools()));
        if (method.equals("tools/call")) {
            JSONObject arguments = params.optJSONObject("arguments");
            String text;
            boolean failed = false;
            try {
                text = call(params.optString("name"), arguments == null ? new JSONObject() : arguments);
            } catch (IllegalArgumentException problem) {
                text = "Not done. " + problem.getMessage();
                failed = true;
            }
            JSONArray content = new JSONArray().put(new JSONObject().put("type", "text").put("text", text));
            return reply.put("result", new JSONObject().put("content", content).put("isError", failed));
        }
        return reply.put("error", new JSONObject().put("code", -32601).put("message", "Unknown method"));
    }

    private String call(String tool, JSONObject arguments) {
        if (tool.equals("set_alarm")) return phone.setAlarm(arguments);
        if (tool.equals("list_alarms")) return phone.listAlarms();
        if (tool.equals("delete_alarm")) return phone.deleteAlarm(arguments.optString("id"));
        if (tool.equals("remember")) return phone.remember(arguments.optString("text"));
        if (tool.equals("forget")) return phone.forget(arguments.optString("id"));
        if (tool.equals("pass_on")) return phone.passOn(arguments.optString("request"));
        if (tool.equals("setup_left")) return phone.whatIsLeft();
        if (tool.equals("end_call")) return phone.endCall();
        throw new IllegalArgumentException("There is no tool named " + tool);
    }

    private static JSONArray tools() throws JSONException {
        JSONObject days = new JSONObject().put("type", "array")
                .put("items", new JSONObject().put("type", "string")
                        .put("enum", new JSONArray("[\"mon\",\"tue\",\"wed\",\"thu\",\"fri\",\"sat\",\"sun\"]")))
                .put("description", "Days it repeats on. Leave out for a one-time alarm, and with until for every day.");
        JSONObject set = new JSONObject()
                .put("time", text("Clock time on this phone in 24-hour form, like 06:45. Leave out with in_minutes."))
                .put("in_minutes", new JSONObject().put("type", "integer")
                        .put("description", "Ring this many minutes from now, in place of time."))
                .put("date", text("The day as YYYY-MM-DD. Leave out for the next time the clock shows that time."))
                .put("days", days)
                .put("from", text("The first day of an alarm that repeats, as YYYY-MM-DD. Leave out to begin now."))
                .put("until", text("The last day of an alarm that repeats, as YYYY-MM-DD. One alarm with until is better than many with dates."))
                .put("label", text("What it is for, in a few words."))
                .put("say", text("What the phone says first when it rings: one or two short, lively sentences in the language of the "
                        + "call, with the time and what it is for. Only when wake is true, end with a question that gets them out of bed. "
                        + "For any other call, end with a question that fits what it is for, and never tell them to get up. "
                        + "It is made ahead and spoken without you, also without internet."))
                .put("kind", new JSONObject().put("type", "string").put("enum", new JSONArray("[\"alarm\",\"call\"]"))
                        .put("description", "alarm rings like an alarm clock. call makes this app call the person, "
                                + "and you talk with them when they pick up."))
                .put("wake", new JSONObject().put("type", "boolean").put("description", "Always give it for a call. true only when the "
                        + "call has to get them out of bed. false for any other call, like lunch, an appointment or bedtime."));
        return new JSONArray()
                .put(tool("set_alarm", "Set an alarm, a wake-up call or a call at a time on this phone.", set))
                .put(tool("list_alarms", "List the alarms and wake-up calls on this phone, with their ids.", new JSONObject()))
                .put(tool("delete_alarm", "Delete one alarm or wake-up call.",
                        new JSONObject().put("id", text("The id from list_alarms or set_alarm."))))
                .put(tool("remember", "Keep one fact for later talks. Every new talk starts empty except for these.",
                        new JSONObject().put("text", text("One short, complete sentence. Write days as dates."))))
                .put(tool("forget", "Delete one remembered fact.",
                        new JSONObject().put("id", text("The number in square brackets in front of it."))))
                .put(tool("pass_on", "Pass a request or a question on to the person's main chat with Claude, right away. Ask them first "
                        + "only when a needed detail is missing, or when it pays, deletes or publishes something or messages someone.",
                        new JSONObject().put("request", text("What the person wants done, complete and in plain words, with every "
                                + "name, number and time they gave. The main chat did not hear the call. Write days as dates."))))
                .put(tool("setup_left", "Look what is still open in the setup of this app, and where to do it. Use it when the person asks "
                        + "how to set something up here, or says that a step is done.", new JSONObject()))
                .put(tool("end_call", "Hang up. The call ends after your last words are spoken.", new JSONObject()));
    }

    private static JSONObject text(String description) throws JSONException {
        return new JSONObject().put("type", "string").put("description", description);
    }

    private static JSONObject tool(String name, String description, JSONObject properties) throws JSONException {
        return new JSONObject().put("name", name).put("description", description)
                .put("inputSchema", new JSONObject().put("type", "object").put("properties", properties));
    }

    private static String line(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (int c; (c = in.read()) != '\n'; ) {
            if (c < 0) throw new IOException("Connection closed");
            if (out.size() > 16384) throw new IOException("Header too long");
            if (c != '\r') out.write(c);
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    private static void send(Socket client, String status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        String head = "HTTP/1.1 " + status + "\r\n"
                + (bytes.length > 0 ? "Content-Type: application/json\r\n" : "")
                + "Content-Length: " + bytes.length + "\r\nConnection: close\r\n\r\n";
        OutputStream out = client.getOutputStream();
        out.write(head.getBytes(StandardCharsets.UTF_8));
        out.write(bytes);
        out.flush();
    }
}
