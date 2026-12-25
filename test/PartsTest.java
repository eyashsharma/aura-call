import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import app.auracall.UpdateFile;
import app.auracall.core.AlarmOrders;
import app.auracall.core.AlarmPlan;
import app.auracall.core.Hinglish;
import app.auracall.core.Answer;
import app.auracall.core.Letter;
import app.auracall.core.PhoneTools;
import app.auracall.core.Resampler;
import app.auracall.core.RingOrder;
import app.auracall.core.Pauses;
import app.auracall.core.Sentences;
import app.auracall.core.Session;
import app.auracall.core.Tone;
import app.auracall.core.WebSocket;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URL;
import java.nio.file.Files;
import java.security.KeyPairGenerator;
import java.security.PublicKey;
import java.security.cert.CertificateFactory;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.json.JSONObject;
import org.junit.Test;

/** The parts that need no Android. Properties: update = an update file, cert = the certificate it was signed for. */
public class PartsTest {
    /** A Tuesday. */
    private static final ZonedDateTime NOW = ZonedDateTime.parse("2026-12-22T14:00:30+05:30[Asia/Kolkata]");

    private static AlarmPlan plan(String json) throws Exception {
        return AlarmPlan.request(new JSONObject(json), NOW);
    }

    @Test
    public void soundKeepsItsPitchAndLength() {
        for (int rate : new int[] {16000, 22050, 24000, 44100}) {
            Resampler resampler = new Resampler(rate, 24000);
            short[] wave = new short[rate];
            for (int i = 0; i < wave.length; i++) wave[i] = (short) (10000 * Math.sin(2 * Math.PI * 440 * i / rate));
            int total = 0;
            int turns = 0;
            short last = 0;
            for (int at = 0; at < rate; at += 777) {
                for (short s : resampler.next(Arrays.copyOfRange(wave, at, Math.min(rate, at + 777)))) {
                    if (last < 0 && s >= 0) turns++;
                    assertTrue("no jumps at " + rate, Math.abs(s - last) < 1300);
                    last = s;
                    total++;
                }
            }
            assertTrue(rate + " gives " + total, Math.abs(total - 24000) <= 2);
            assertTrue(rate + " gives " + turns, Math.abs(turns - 440) <= 1);
        }
    }

    @Test
    public void aShortWordDoesNotGoOutAlone() {
        Sentences sentences = new Sentences();
        assertTrue(sentences.add("Yes! No. That is ").isEmpty());
        assertEquals(Arrays.asList("Yes! No. That is right."), sentences.add("right. "));
        assertEquals("before a tool, everything goes out", Arrays.asList("Sure."), sentences.add("Sure.\n"));
    }

    @Test
    public void theVoiceFollowsTheWords() {
        assertTrue(Tone.of("You got the job!").pace > Tone.of("It is half past seven.").pace);
        assertTrue(Tone.of("You got the job!").pitch > Tone.of("Are you up?").pitch);
        assertTrue(Tone.of("One second...").pace < 100);
        assertEquals(100, Tone.of("It is half past seven.").pitch);
    }

    @Test
    public void longSilencesInAVoiceGetShorter() {
        // Half a second of silence, a tone, a second of silence, a tone, and half a second.
        short[] sound = new short[24000 * 3];
        for (int i = 0; i < sound.length; i++) {
            double t = i / 24000.0;
            if (t >= 0.5 && t < 1 || t >= 2 && t < 2.5) sound[i] = (short) (i % 2 == 0 ? 5000 : -5000);
        }
        Pauses pauses = new Pauses(24000);
        int kept = 0;
        int loud = 0;
        for (int at = 0; at < sound.length; at += 1000) {
            for (short value : pauses.next(Arrays.copyOfRange(sound, at, at + 1000))) {
                kept++;
                if (value != 0) loud++;
            }
        }
        assertEquals("every word is still there", 24000, loud);
        assertEquals((0.04 + 0.5 + 0.24 + 0.5 + 0.24) * 24000, kept, 2);
    }

    @Test
    public void onlyARefusedModelMakesWayForTheOther() throws Exception {
        java.lang.reflect.Method refuses = Session.class.getDeclaredMethod("refusesModel", String.class);
        refuses.setAccessible(true);
        for (String model : new String[] {"You've hit your Opus limit \u00B7 resets 3:45pm",
                "There's an issue with the selected model (claude-opus-1). It may not exist or you may not have access to it.",
                "Claude Opus is not available with the Claude Pro plan.",
                "Model 'opus' is not available. Your organization restricts model selection."}) {
            assertEquals(model, true, refuses.invoke(null, model));
        }
        for (String other : new String[] {"You've hit your session limit \u00B7 resets 3:45pm", "You've hit your weekly limit",
                "Not logged in \u00B7 Please run /login", "API Error: Connection error."}) {
            assertEquals(other, false, refuses.invoke(null, other));
        }
    }

    @Test
    public void anAlarmKeepsItsFirstWords() throws Exception {
        AlarmPlan plan = plan("{\"time\":\"06:45\",\"say\":\"Good morning!  Up you get!\"}");
        assertEquals("Good morning! Up you get!", AlarmPlan.fromJson(plan.toJson()).say);
        assertEquals("", plan("{\"time\":\"06:45\"}").say);
    }

    private static void refused(String json) throws Exception {
        try {
            plan(json);
        } catch (IllegalArgumentException expected) {
            return;
        }
        fail("Accepted " + json);
    }

    @Test
    public void alarmTimes() throws Exception {
        assertEquals("2026-12-23T06:45+05:30[Asia/Kolkata]", plan("{\"time\":\"6:45\"}").next(NOW).toString());
        assertEquals("2026-12-22T23:05+05:30[Asia/Kolkata]", plan("{\"time\":\"23:05\"}").next(NOW).toString());
        assertEquals("Wed 23 Dec, 06:45", plan("{\"time\":\"06:45\"}").when());
        AlarmPlan weekly = plan("{\"time\":\"06:45\",\"days\":[\"Monday\",\"tue\"]}");
        assertEquals("2026-12-28T06:45+05:30[Asia/Kolkata]", weekly.next(NOW).toString());
        assertEquals("06:45 every Mon, Tue", weekly.when());
        assertEquals("2026-12-29T14:00+05:30[Asia/Kolkata]", plan("{\"time\":\"14:00\",\"days\":[\"tue\"]}").next(NOW).toString());
        AlarmPlan soon = plan("{\"in_minutes\":10,\"kind\":\"call\"}");
        assertEquals("2026-12-22T14:11+05:30[Asia/Kolkata]", soon.next(NOW).toString());
        assertEquals(AlarmPlan.CALL, soon.kind);
        AlarmPlan copy = AlarmPlan.fromJson(new JSONObject(weekly.toJson().toString()));
        assertEquals(weekly.toJson().toString(), copy.toJson().toString());
        AlarmPlan old = plan("{\"time\":\"15:00\"}");
        old.on = false;
        old.turnOn(NOW.plusDays(3));
        assertEquals("2026-12-25T15:00+05:30[Asia/Kolkata]", old.next(NOW.plusDays(3)).toString());
    }

    @Test
    public void senselessAlarms() throws Exception {
        for (String bad : new String[] {"{}", "{\"time\":\"24:00\"}", "{\"time\":\"soon\"}", "{\"time\":\"06:45\",\"date\":\"2026-12-20\"}",
                "{\"time\":\"06:45\",\"date\":\"tomorrow\"}", "{\"time\":\"06:45\",\"days\":[\"someday\"]}", "{\"in_minutes\":-5}",
                "{\"in_minutes\":999999}"}) refused(bad);
    }

    @Test
    public void ordersFromOutside() {
        assertEquals("Hello there", RingOrder.read("{\"type\":\"call\",\"say\":\"Hello\\nthere\"}", NOW).say);
        assertEquals("", RingOrder.read("{\"type\":\"call\"}", NOW).say);
        assertNotNull(RingOrder.read("{\"type\":\"alarm\",\"time\":\"06:45\"}", NOW).alarm);
        for (String bad : new String[] {null, "", "call", "[]", "{}", "{\"type\":\"run\",\"command\":\"ls\"}", "{\"type\":\"alarm\"}"}) {
            assertNull(RingOrder.read(bad, NOW));
        }
        char[] long_ = new char[5000];
        Arrays.fill(long_, 'a');
        assertNull(RingOrder.read("{\"type\":\"call\",\"say\":\"" + new String(long_) + "\"}", NOW));
    }

    @Test
    public void lettersToAndFromTheMainChat() {
        assertEquals("session_01abcDEF234", Letter.chat("https://claude.ai/code/session_01abcDEF234?tab=1"));
        assertEquals("session_01abcDEF234", Letter.chat("cse_01abcDEF234"));
        for (String bad : new String[] {"", "session_", "my chat", "https://claude.ai/chat/01abcDEF234"}) assertEquals("", Letter.chat(bad));
        String letter = Letter.request(7, "1 May 2027, 16:40", "Order more tea.", "the command");
        assertTrue(letter, letter.startsWith("Request 7 ") && letter.contains("Order more tea.") && letter.contains("\n\nthe command\n\n")
                && letter.contains("not the user's yes"));
        assertTrue(letter, letter.contains("whether the user picked up"));
        String note = Letter.note("Call of 1 May 2027, 16:45: the user picked up.", "call");
        assertTrue(note, note.contains("needs no answer") && note.endsWith("the user picked up.") && !note.contains("openssl"));
        assertTrue(Letter.read("CALL: The tea\nis here.").ring);
        assertEquals("The tea is here.", Letter.read("CALL: The tea\nis here.").words);
        assertTrue(Letter.read("CALL").ring);
        assertFalse(Letter.read("Call the shop at five.").ring);
        assertFalse(Letter.read("CALLING is off.").ring);
    }

    @Test
    public void oneAlarmCoversAStretchOfTime() throws Exception {
        AlarmPlan plan = plan("{\"time\":\"06:00\",\"until\":\"2026-12-24\"}");
        assertEquals("06:00 every day until 24 Dec", plan.when());
        assertEquals("2026-12-23T06:00", plan.next(NOW).toLocalDateTime().toString());
        assertEquals("2026-12-24T06:00", plan.next(plan.next(NOW)).toLocalDateTime().toString());
        assertNull(plan.next(plan.next(plan.next(NOW))));
        assertEquals(plan.toJson().toString(), AlarmPlan.fromJson(plan.toJson()).toJson().toString());

        AlarmPlan later = plan("{\"time\":\"06:00\",\"days\":[\"mon\"],\"from\":\"2027-02-02\",\"until\":\"2027-02-28\"}");
        assertEquals("06:00 every Mon from 2 Feb until 28 Feb", later.when());
        assertEquals("2027-02-08T06:00", later.next(NOW).toLocalDateTime().toString());

        ZonedDateTime after = NOW.plusDays(9);
        plan.turnOn(after);
        assertEquals("06:00 every day", plan.when());
        for (String bad : new String[] {"{\"time\":\"06:00\",\"until\":\"2026-12-21\"}", "{\"time\":\"06:00\",\"until\":\"soon\"}",
                "{\"time\":\"06:00\",\"from\":\"2027-02-02\",\"until\":\"2027-02-01\"}",
                "{\"time\":\"06:00\",\"date\":\"2027-02-02\",\"until\":\"2027-02-05\"}"}) {
            try {
                plan(bad);
                fail(bad);
            } catch (IllegalArgumentException expected) {
                assertFalse(expected.getMessage().isEmpty());
            }
        }
    }

    private static AlarmOrders orders(List<AlarmPlan> plans, String text) {
        return AlarmOrders.read(text, plans, NOW, NOW);
    }

    @Test
    public void theMainChatManagesTheAlarms() throws Exception {
        assertTrue(AlarmOrders.isOne("ALARMS\n{\"do\":\"list\"}") && AlarmOrders.isOne("ALARMS") && AlarmOrders.isOne(" ALARMS: []"));
        assertFalse(AlarmOrders.isOne("ALARMS are set.") || AlarmOrders.isOne("Alarms\n") || AlarmOrders.isOne("The ALARMS"));

        List<AlarmPlan> none = new ArrayList<AlarmPlan>();
        AlarmOrders first = orders(none, "ALARMS\n{\"do\":\"add\",\"kind\":\"call\",\"wake\":true,\"time\":\"06:45\",\"days\":[\"mon\",\"fri\"],\"label\":\"Run\",\"say\":\"It is 6:45!\"}\n"
                + "{\"do\": \"add\", \"time\": \"22:00\",\n \"date\": \"2026-12-30\"}");
        assertEquals("the list itself is left alone", 0, none.size());
        assertEquals(2, first.plans.size());
        String run = first.plans.get(0).id;
        String late = first.plans.get(1).id;
        assertEquals("added " + run + ", added " + late, first.done);

        AlarmOrders next = orders(first.plans, "ALARMS\n[{\"do\":\"off\",\"id\":\"" + run + "\"},{\"do\":\"change\",\"id\":\"" + run + "\",\"time\":\"05:15\"},"
                + "{\"do\":\"change\",\"id\":\"" + late + "\",\"until\":\"2026-12-31\"}]");
        AlarmPlan changed = next.plans.get(0);
        assertEquals("05:15 every Mon, Fri", changed.when());
        assertTrue("the rest stays", changed.kind.equals("call") && changed.label.equals("Run") && changed.id.equals(run) && !changed.on);
        assertEquals("words for the old time are gone", "", changed.say);
        assertEquals("22:00 every day until 31 Dec", next.plans.get(1).when());
        assertTrue(first.plans.get(0).on);
        assertEquals("", orders(next.plans, "ALARMS\n{\"do\":\"list\"}").done);
        String list = AlarmOrders.list(next.plans);
        assertTrue(list, list.contains(run + ": wake-up call, 05:15 every Mon, Fri, off, \"Run\"\n" + late + ": alarm, 22:00 every day until 31 Dec"));
        assertFalse("it can stop being one", orders(next.plans, "ALARMS {\"do\":\"change\",\"id\":\"" + run + "\",\"wake\":false}").plans.get(0).wakes());
        assertEquals("a name in English stays", "Yoga mat", Hinglish.toHindi("Yoga mat"));
        assertEquals("Wed 30 Dec, 05:15", orders(next.plans, "ALARMS {\"do\":\"change\",\"id\":\"" + run + "\",\"date\":\"2026-12-30\",\"on\":true}").plans.get(0).when());
        assertEquals(0, orders(next.plans, "ALARMS\n{\"do\":\"delete\",\"id\":[\"" + run + "\",\"" + late + "\"]}").plans.size());

        for (String bad : new String[] {"ALARMS\nplease delete all", "ALARMS\n{\"do\":\"wipe\",\"id\":\"" + run + "\"}", "ALARMS\n{\"do\":\"delete\"}",
                "ALARMS\n{\"do\":\"delete\",\"id\":\"" + run + "\"}\n{\"do\":\"off\",\"id\":\"none\"}", "ALARMS\n{\"do\":\"add\"}",
                "ALARMS\n{\"do\":\"change\",\"id\":\"" + run + "\"}", "ALARMS\n{\"do\":\"change\",\"id\":\"" + run + "\",\"time\":\"25:00\"}"}) {
            try {
                orders(next.plans, bad);
                fail(bad);
            } catch (IllegalArgumentException expected) {
                assertEquals(bad, 2, next.plans.size());
            }
        }
        try {
            AlarmOrders.read("ALARMS {\"do\":\"add\",\"in_minutes\":10}", none, NOW, NOW.plusHours(1));
            fail("an alarm that came too late");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage(), expected.getMessage().contains("passed"));
        }
    }

    /** Runs the command as the main chat would. A stand-in for curl keeps what would go to the ring address. */
    private static String post(String key, String words, int code, String said) throws Exception {
        return post(key, words, code, said, "");
    }

    /** @param session the id that Claude Code gives to programs in this session, or an empty string */
    private static String post(String key, String words, int code, String said, String session) throws Exception {
        java.nio.file.Path folder = java.nio.file.Files.createTempDirectory("answer");
        java.nio.file.Path curl = folder.resolve("curl");
        java.nio.file.Files.write(curl, ("#!/bin/bash\nwhile [ $# -gt 1 ]; do [ \"$1\" = -d ] && printf %s \"$2\" > " + folder + "/body; shift; done\n"
                + "printf '{\"error\":\"%s\"} HTTP %s' reason " + code + "; printf %s \"$1\" > " + folder + "/address\n").getBytes("UTF-8"));
        curl.toFile().setExecutable(true);
        String command = Answer.command(key, "https://ring.example/aura-1").replace("\nYour answer\n", "\n" + words + "\n");
        java.nio.file.Files.write(folder.resolve("command"), command.getBytes("UTF-8"));
        ProcessBuilder shell = new ProcessBuilder("bash", folder + "/command").redirectErrorStream(true);
        shell.environment().put("PATH", folder + ":" + System.getenv("PATH"));
        shell.environment().remove("CLAUDE_CODE_BRIDGE_SESSION_ID");
        shell.environment().remove("CLAUDE_CODE_REMOTE_SESSION_ID");
        if (!session.isEmpty()) shell.environment().put(session.startsWith("cse") ? "CLAUDE_CODE_REMOTE_SESSION_ID" : "CLAUDE_CODE_BRIDGE_SESSION_ID", session);
        Process process = shell.start();
        assertEquals(said, new String(app.auracall.UpdateFile.read(process.getInputStream()), "UTF-8").trim());
        assertEquals(said.equals("SENT") ? 0 : 1, process.waitFor());
        if (!folder.resolve("body").toFile().exists()) return "";
        assertEquals("https://ring.example/aura-1", new String(java.nio.file.Files.readAllBytes(folder.resolve("address")), "UTF-8"));
        return new String(java.nio.file.Files.readAllBytes(folder.resolve("body")), "UTF-8");
    }

    private static String refusal(JSONObject message, String key, long now) {
        try {
            Answer.open(message, key, now);
        } catch (IllegalArgumentException refused) {
            return refused.getMessage();
        }
        throw new AssertionError("It was taken");
    }

    @Test
    public void answersFromTheMainChat() throws Exception {
        String key = Answer.newKey();
        assertTrue(key.matches("[0-9a-f]{128}") && !key.equals(Answer.newKey()));
        long now = System.currentTimeMillis() / 1000;
        String words = "CALL: \u0932\u093f\u0938\u094d\u091f \u0924\u0948\u092f\u093e\u0930 \u0939\u0948, \"$HOME\" `date` it's 100% \\n done.\nSecond line.";
        String body = post(key, words, 200, "SENT");
        assertFalse(body, body.contains("done") || body.contains(key.substring(0, 64)) || body.contains(key.substring(64)));
        assertNotNull(RingOrder.read(body, NOW).answer);
        Answer answer = Answer.open(new JSONObject(body), key, now);
        assertEquals(words, answer.words);
        assertTrue(Math.abs(answer.time - now) < 30);
        assertEquals("", answer.from);
        for (String session : new String[] {"cse_01abcDEF234", "session_01abcDEF234"}) {
            Answer here = Answer.open(new JSONObject(post(key, "HERE", 200, "SENT", session)), key, now);
            assertEquals("session_01abcDEF234", here.from);
            assertTrue(Letter.isHere(here.words));
        }
        assertTrue(Letter.isHere(" HERE session_01abcDEF234\n"));
        for (String other : new String[] {"HERE is your answer", "Here", "CALL: HERE", "HEREBY"}) assertFalse(other, Letter.isHere(other));

        String wrong = "it does not fit this phone's key";
        assertEquals(wrong, refusal(new JSONObject(body), Answer.newKey(), now));
        assertEquals(wrong, refusal(new JSONObject(body), key.substring(0, 64) + Answer.newKey().substring(64), now));
        assertEquals(wrong, refusal(new JSONObject(body), "", now));
        assertEquals(wrong, refusal(new JSONObject("{\"type\":\"answer\"}"), key, now));
        for (String field : new String[] {"iv", "text", "mac"}) {
            JSONObject changed = new JSONObject(body);
            String value = changed.getString(field);
            changed.put(field, (value.charAt(0) == 'a' ? 'b' : 'a') + value.substring(1));
            assertEquals(wrong, refusal(changed, key, now));
        }
        assertTrue(refusal(new JSONObject(body), key, now + 25 * 3600).contains("more than a day"));
        assertTrue(refusal(new JSONObject(body), key, now - 25 * 3600).contains("more than a day"));

        StringBuilder longest = new StringBuilder();
        for (int i = 0; i < 900; i++) longest.append('\u0915');
        String full = post(key, longest.toString(), 200, "SENT");
        assertTrue("" + full.length(), full.getBytes("UTF-8").length < 4096);
        assertEquals(longest.toString(), Answer.open(new JSONObject(RingOrder.read(full, NOW).answer.toString()), key, now).words);
        assertEquals("nothing goes out", "", post(key, longest.append(longest).toString(), 200, "NOT SENT: the answer is too long"));
        post(key, "Hello", 429, "NOT SENT: {\"error\":\"reason\"} HTTP 429");
        assertEquals("aura-[key] [key]", app.auracall.core.Log.clean("aura-" + key.substring(0, 40) + " " + key));
    }

    @Test
    public void listeningToAServer() throws Exception {
        final java.net.ServerSocket door = new java.net.ServerSocket(0, 5, java.net.InetAddress.getLoopbackAddress());
        final List<String> asked = java.util.Collections.synchronizedList(new ArrayList<String>());
        final byte[] pong = new byte[8];
        Thread server = new Thread() {
            @Override
            public void run() {
                try {
                    java.net.Socket line = greet(door, asked, "HTTP/1.1 101 Switching Protocols", true);
                    java.io.OutputStream out = line.getOutputStream();
                    String word = "\u0928\u092e\u0938\u094d\u0924\u0947";
                    byte[] all = word.getBytes("UTF-8");
                    // One text in two parts, cut inside a letter, with a ping between them.
                    out.write(new byte[] {0x01, 4});
                    out.write(all, 0, 4);
                    out.write(new byte[] {(byte) 0x89, 2, 'h', 'i'});
                    out.write(new byte[] {(byte) 0x80, (byte) (all.length - 4)});
                    out.write(all, 4, all.length - 4);
                    byte[] large = new byte[4000];
                    java.util.Arrays.fill(large, (byte) 'x');
                    out.write(new byte[] {(byte) 0x81, 126, 4000 >> 8, (byte) (4000 & 255)});
                    out.write(large);
                    out.flush();
                    for (int i = 0; i < pong.length; i++) pong[i] = (byte) line.getInputStream().read();
                    out.write(new byte[] {(byte) 0x88, 2, 3, (byte) 232});
                    out.flush();
                    greet(door, asked, "HTTP/1.1 429 Too Many Requests", true);
                    greet(door, asked, "HTTP/1.1 101 Switching Protocols", false);
                    greet(door, asked, "HTTP/1.1 101 Switching Protocols", true);
                } catch (java.io.IOException gone) {
                    asked.add(gone.toString());
                }
            }
        };
        server.start();
        String address = "http://127.0.0.1:" + door.getLocalPort() + "/aura-1/ws?since=5";
        WebSocket socket = new WebSocket(address, 5000);
        socket.open();
        assertEquals("a ping is a sign", "", socket.read());
        assertEquals("\u0928\u092e\u0938\u094d\u0924\u0947", socket.read());
        assertEquals(4000, socket.read().length());
        assertEquals(null, socket.read());
        assertEquals("GET /aura-1/ws?since=5 HTTP/1.1", asked.get(0));
        assertEquals((byte) 0x8a, pong[0]);
        assertEquals("masked", (byte) 0x82, pong[1]);
        assertEquals("hi", "" + (char) (pong[6] ^ pong[2]) + (char) (pong[7] ^ pong[3]));
        for (String problem : new String[] {"HTTP 429", "the server is not a relay"}) {
            try {
                new WebSocket(address, 5000).open();
                fail(problem);
            } catch (java.io.IOException refused) {
                assertEquals(problem, refused.getMessage());
            }
        }
        final WebSocket quiet = new WebSocket(address, 60000);
        quiet.open();
        new Thread() {
            @Override
            public void run() {
                quiet.close();
            }
        }.start();
        long begin = System.currentTimeMillis();
        try {
            assertEquals(null, quiet.read());
        } catch (java.io.IOException closed) {
            // Either way it does not wait.
        }
        assertTrue(System.currentTimeMillis() - begin < 5000);
        try {
            quiet.open();
            fail("closed is closed");
        } catch (java.io.IOException closed) {
            // As it should be.
        }
        door.close();
    }

    private static java.net.Socket greet(java.net.ServerSocket door, List<String> asked, String status, boolean honest) throws java.io.IOException {
        java.net.Socket line = door.accept();
        java.io.BufferedReader in = new java.io.BufferedReader(new java.io.InputStreamReader(line.getInputStream(), "US-ASCII"));
        String key = "";
        asked.add(in.readLine());
        for (String header; !(header = in.readLine()).isEmpty(); ) if (header.startsWith("Sec-WebSocket-Key: ")) key = header.substring(19);
        try {
            byte[] proof = java.security.MessageDigest.getInstance("SHA-1").digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").getBytes("US-ASCII"));
            line.getOutputStream().write((status + "\r\nsec-websocket-accept: " + (honest ? java.util.Base64.getEncoder().encodeToString(proof) : "no") + "\r\n\r\n").getBytes("US-ASCII"));
        } catch (java.security.GeneralSecurityException missing) {
            throw new IllegalStateException(missing);
        }
        line.getOutputStream().flush();
        return line;
    }

    @Test
    public void sentences() {
        Sentences sentences = new Sentences();
        List<String> all = new ArrayList<String>();
        for (char c : "Good morning! It is 4.30 now. **Ready**?\n\u0909\u0920 \u091C\u093E\u0913 \u092D\u093E\u0908 \u0905\u092C\u0964 Bye".toCharArray()) {
            all.addAll(sentences.add(String.valueOf(c)));
        }
        all.addAll(sentences.finish());
        assertEquals("[Good morning!, It is 4.30 now., Ready?, \u0909\u0920 \u091C\u093E\u0913 \u092D\u093E\u0908 \u0905\u092C\u0964, Bye]",
                all.toString());
    }

    @Test
    public void toolsNeedTheSecret() throws Exception {
        PhoneTools tools = new PhoneTools(new PhoneTools.Phone() {
            @Override
            public String setAlarm(JSONObject request) {
                throw new IllegalArgumentException("No");
            }

            @Override
            public String listAlarms() {
                return "None";
            }

            @Override
            public String deleteAlarm(String id) {
                return id;
            }

            @Override
            public String remember(String text) {
                return text;
            }

            @Override
            public String forget(String id) {
                return id;
            }

            @Override
            public String passOn(String request) {
                return request;
            }

            @Override
            public String whatIsLeft() {
                return "Nothing";
            }

            @Override
            public String endCall() {
                return "Ended";
            }
        });
        JSONObject server = new JSONObject(tools.config()).getJSONObject("mcpServers").getJSONObject("phone");
        String url = server.getString("url");
        String secret = server.getJSONObject("headers").getString("Authorization");
        assertEquals(403, post(url, "Bearer wrong", "{}"));
        assertEquals(400, post(url, secret, "nonsense"));
        assertEquals(202, post(url, secret, "{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}"));
        assertEquals(200, post(url, secret, "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}"));
        tools.close();
    }

    private static int post(String url, String secret, String body) throws IOException {
        HttpURLConnection http = (HttpURLConnection) new URL(url).openConnection(Proxy.NO_PROXY);
        http.setRequestProperty("Authorization", secret);
        http.setDoOutput(true);
        http.getOutputStream().write(body.getBytes("UTF-8"));
        return http.getResponseCode();
    }

    @Test
    public void updates() throws Exception {
        PublicKey key;
        try (FileInputStream in = new FileInputStream(System.getProperty("cert"))) {
            key = CertificateFactory.getInstance("X.509").generateCertificate(in).getPublicKey();
        }
        byte[] file = Files.readAllBytes(new File(System.getProperty("update")).toPath());
        UpdateFile update = UpdateFile.open(file, key);
        assertTrue(update.build > 0);
        File folder = Files.createTempDirectory("update").toFile();
        update.unpack(folder);
        for (String name : new String[] {"engine.dex", "build", "ui/index.html", "ui/doto.ttf", "ui/doto-license.txt"}) {
            assertTrue(name, new File(folder, name).length() > 0);
        }
        refused(file, KeyPairGenerator.getInstance("RSA").generateKeyPair().getPublic());
        for (int at : new int[] {0, 30, 600, file.length / 2, file.length - 1}) {
            byte[] changed = file.clone();
            changed[at] ^= 1;
            refused(changed, key);
        }
        refused(Arrays.copyOf(file, file.length - 10), key);
        refused(new byte[0], key);
    }

    private static void refused(byte[] file, PublicKey key) {
        try {
            UpdateFile.open(file, key);
        } catch (IOException expected) {
            return;
        }
        fail("A wrong update was accepted");
    }
}
