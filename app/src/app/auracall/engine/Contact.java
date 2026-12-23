package app.auracall.engine;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import app.auracall.core.AlarmOrders;
import app.auracall.core.Answer;
import app.auracall.core.Courier;
import app.auracall.core.Files2;
import app.auracall.core.Letter;
import app.auracall.core.Linux;
import java.io.File;
import java.io.IOException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * The line to the person's main chat with Claude. Requests from calls wait here
 * until they are sent, and answers wait until a call has told them. Both lie in
 * this app's private storage. The connection opens for a waiting request and
 * closes soon after. Answers do not need it: they come over the ring address,
 * encrypted with a key that this phone makes. See Answer.
 */
final class Contact {
    private static final long MINUTE = 60 * 1000L;
    /** Another request often follows within this time. */
    private static final long LINGER_MILLIS = 2 * MINUTE;
    private static final long CONNECT_MILLIS = MINUTE;
    private static final long LONGEST_PAUSE = 15 * MINUTE;
    /** A second Claude Code would slow the first words of a call down, so the note that the user picked up waits this long. */
    private static final long NOTE_MILLIS = 20 * 1000L;
    /** A call that rang and rang again is over by then. */
    private static final long CALL_MILLIS = 60 * MINUTE;
    private static final int CALL_WORDS = 60;
    private static final int MOST_WAITING = 50;
    private static final int MOST_SENT = 5;
    private static final long SENT_DAYS = 2;
    /** What Anthropic's server says when the session was archived or deleted. */
    private static final java.util.regex.Pattern OVER = java.util.regex.Pattern.compile("(?i)\\b409\\b|not active|archived");
    private static final Object FILES = new Object();
    private static Contact contact;

    private final Context context;
    private final Store store;
    private final Linux linux;
    private final File requests;
    private final File sent;
    private final File news;
    /** The answers of the last day, so that none counts twice. */
    private final File seen;
    /** Calls from the main chat that nobody has picked up or declined yet. */
    private final File calls;
    private final PowerManager.WakeLock wakeLock;
    private final Object lock = new Object();

    // Guarded by lock.
    private Thread worker;
    private Courier courier;
    private boolean closed;
    private boolean hurry;
    /** True when the attempt under way to connect was turned down. */
    private boolean refused;
    /** In milliseconds since the phone started. */
    private long lingerUntil;
    private String problem = "";

    static synchronized Contact get(Context context) {
        if (contact == null) contact = new Contact(context.getApplicationContext());
        return contact;
    }

    private Contact(Context context) {
        this.context = context;
        store = new Store(context);
        linux = new Linux(context.getFilesDir());
        File folder = new File(context.getFilesDir(), "main-chat");
        requests = new File(folder, "requests.json");
        sent = new File(folder, "sent.json");
        news = new File(folder, "news.json");
        seen = new File(folder, "seen.json");
        calls = new File(folder, "calls.json");
        wakeLock = context.getSystemService(PowerManager.class)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "auracall:contact");
        wakeLock.setReferenceCounted(false);
    }

    boolean isSet() {
        return !store.mainChat().isEmpty();
    }

    // ---- What the person sees and does ----

    JSONObject describe() throws JSONException {
        JSONObject json = new JSONObject().put("chat", store.mainChat());
        synchronized (lock) {
            json.put("connected", isConnected()).put("connecting", worker != null && !isConnected()).put("problem", problem);
        }
        return json.put("requests", list(requests)).put("news", list(news));
    }

    /** Returns false when the text holds no id of a chat. An empty text ends the connection for good. */
    boolean setChat(String text) {
        String id = Letter.chat(text);
        if (id.isEmpty() && !text.trim().isEmpty()) return false;
        if (id.equals(store.mainChat())) return true;
        store.setMainChat(id);
        // The chat before this one can no longer answer.
        newKey();
        Brain.LOG.add(id.isEmpty() ? "Main chat removed" : "Main chat set");
        if (id.isEmpty()) {
            stop();
            store.setOwnSession("");
            save(requests, new ArrayList<JSONObject>());
            save(sent, new ArrayList<JSONObject>());
            save(news, new ArrayList<JSONObject>());
            save(calls, new ArrayList<JSONObject>());
        } else {
            synchronized (lock) {
                lingerUntil = SystemClock.elapsedRealtime() + LINGER_MILLIS;
            }
            start();
        }
        return true;
    }

    /** Makes a new key for answers. Those that were made with the old one no longer count. */
    void newKey() {
        store.setAnswerKey(isSet() ? Answer.newKey() : "");
        store.setLastOrder(0);
        save(seen, new ArrayList<JSONObject>());
    }

    /** Sends a request that shows whether all of this works on this phone. */
    void test() {
        try {
            pass("This is only a test of the connection from my phone. Please answer with one short sentence.");
        } catch (IllegalArgumentException full) {
            Brain.LOG.add("Test of the main chat: " + full.getMessage());
        }
    }

    void delete(String kind, String id) {
        File file = kind.equals("news") ? news : requests;
        synchronized (FILES) {
            List<JSONObject> kept = list(file, id);
            save(file, kept);
        }
    }

    // ---- What a call needs ----

    /** Keeps the request and sends it as soon as there is a connection. */
    String pass(String text) {
        String words = text.trim();
        if (!isSet()) throw new IllegalArgumentException("There is no main chat yet. The person can set it in this app under Settings, More, Main chat");
        if (words.isEmpty()) throw new IllegalArgumentException("There is nothing to pass on");
        if (words.length() > Letter.REQUEST_LIMIT) throw new IllegalArgumentException("Say it in at most " + Letter.REQUEST_LIMIT + " letters");
        synchronized (FILES) {
            List<JSONObject> waiting = all(requests);
            if (waiting.size() >= MOST_WAITING) throw new IllegalArgumentException("Too many requests are waiting for a connection");
            waiting.add(entry(store.nextRequest(), words));
            save(requests, waiting);
        }
        Brain.LOG.add("A request waits for the main chat");
        start();
        return isOnline() ? "Kept, and being sent now. The answer comes later in this call, or in the next one."
                : "Kept. There is no internet right now, so it goes out as soon as there is.";
    }

    /**
     * Remembers a call from the main chat until it is clear what came of it.
     *
     * @param time  when the chat sent it, in milliseconds since 1970
     * @param words what the chat said, or an empty string when nobody can vouch that it was the chat
     */
    void called(long time, String words) {
        if (!isSet()) return;
        JSONObject call = new JSONObject();
        put(call, "text", name(time, words));
        put(call, "time", System.currentTimeMillis());
        synchronized (FILES) {
            List<JSONObject> open = all(calls);
            while (open.size() >= MOST_WAITING) open.remove(0);
            open.add(call);
            save(calls, open);
        }
    }

    /** Tells the main chat about a call that came too late to ring. Other calls stay open. */
    void calledTooLate(long time, String words) {
        note(name(time, words) + ": it did not ring, because it reached the phone too late, on " + now() + ". The phone shows it as missed.", "call", false);
    }

    private static String name(long time, String words) {
        String start = words.length() > CALL_WORDS ? words.substring(0, CALL_WORDS).trim() + "..." : words;
        return "Call of " + when(time) + (start.isEmpty() ? "" : " (\"" + start + "\")");
    }

    /**
     * Tells the main chat what came of its calls. Does nothing when none is open.
     *
     * @param result the end of a sentence that begins with the call
     * @param inCall true when a call is under way, which this must not slow down
     */
    void callResult(String result, boolean inCall) {
        StringBuilder text = new StringBuilder();
        synchronized (FILES) {
            for (JSONObject call : all(calls)) text.append(text.length() == 0 ? "" : "\n").append(call.optString("text")).append(": ").append(result);
            if (text.length() == 0) return;
            save(calls, new ArrayList<JSONObject>());
        }
        note(text.toString(), "call", inCall);
    }

    /** The same for the newest call only. */
    void lastCallResult(String result) {
        String text;
        synchronized (FILES) {
            List<JSONObject> open = all(calls);
            if (open.isEmpty()) return;
            text = open.remove(open.size() - 1).optString("text") + ": " + result;
            save(calls, open);
        }
        note(text, "call", false);
    }

    private void note(String text, String about, boolean inCall) {
        synchronized (FILES) {
            List<JSONObject> waiting = all(requests);
            // A note never takes the place of a request.
            if (!isSet() || waiting.size() >= MOST_WAITING) return;
            JSONObject note = entry(store.nextRequest(), text);
            put(note, "note", about);
            waiting.add(note);
            save(requests, waiting);
        }
        Brain.LOG.add("A note waits for the main chat");
        new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
            @Override
            public void run() {
                start();
            }
        }, inCall ? NOTE_MILLIS : 0);
    }

    /** Ends calls whose next ring got lost, as when the phone was switched off. */
    private void closeOldCalls() {
        List<JSONObject> open = all(calls);
        if (!open.isEmpty() && System.currentTimeMillis() - open.get(open.size() - 1).optLong("time") > CALL_MILLIS) {
            callResult("nobody picked up.", false);
        }
    }

    /** @param told true when the person heard Claude, so the answers need no second telling */
    void callEnds(boolean told) {
        synchronized (FILES) {
            List<JSONObject> kept = new ArrayList<JSONObject>();
            for (JSONObject item : all(news)) {
                boolean given = item.optBoolean("given");
                if (given && told) continue;
                item.remove("given");
                kept.add(item);
            }
            save(news, kept);
        }
    }

    /** Answers that no call has told yet, for Claude to pass on, or an empty string. */
    String takeNews() {
        StringBuilder text = new StringBuilder();
        synchronized (FILES) {
            List<JSONObject> items = all(news);
            for (JSONObject item : items) {
                if (item.optBoolean("given")) continue;
                text.append(text.length() == 0 ? "" : " ").append(item.optString("text"));
                put(item, "given", true);
            }
            if (text.length() > 0) save(news, items);
        }
        return text.toString();
    }

    /** What Claude knows about earlier requests when a talk starts. */
    String forClaude() {
        if (!isSet()) return "";
        StringBuilder text = new StringBuilder();
        for (JSONObject item : all(requests)) if (!item.has("note")) text.append("\n- Still waiting to be sent: ").append(item.optString("text"));
        long oldest = System.currentTimeMillis() - SENT_DAYS * 24 * 60 * MINUTE;
        for (JSONObject item : all(sent)) {
            if (item.optLong("time") < oldest) continue;
            text.append("\n- Sent on ").append(item.optString("when")).append(": ").append(item.optString("text"));
        }
        return text.length() == 0 ? "" : "\n\nWhat you passed on to the main chat lately:" + text;
    }

    // ---- The connection ----

    /** Opens the connection if there is a reason to. */
    void start() {
        if (!isSet() || !Main.isUnlocked(context) || !Brain.get(context).isInstalled()) return;
        closeOldCalls();
        synchronized (lock) {
            closed = false;
            hurry = true;
            lock.notifyAll();
            if (worker != null || !isNeeded()) return;
            worker = new Thread("contact") {
                @Override
                public void run() {
                    work();
                }
            };
            worker.setDaemon(true);
            worker.start();
        }
    }

    void stop() {
        synchronized (lock) {
            closed = true;
            lingerUntil = 0;
            problem = "";
            if (courier != null) courier.close();
            lock.notifyAll();
        }
    }

    /** Ends the connection of the account that just signed out. */
    void signedOut() {
        stop();
        store.setOwnSession("");
    }

    private boolean isConnected() {
        return courier != null && courier.isConnected();
    }

    /** Called with the lock held. */
    private boolean isNeeded() {
        return !closed && isSet() && (SystemClock.elapsedRealtime() < lingerUntil || !all(requests).isEmpty());
    }

    private boolean isOnline() {
        return Phone.isOnline(context);
    }

    private void work() {
        long pause = 5000;
        while (true) {
            synchronized (lock) {
                if (!isNeeded()) {
                    if (courier != null) {
                        courier.close();
                        Brain.LOG.add("Connection to the main chat closed");
                    }
                    courier = null;
                    worker = null;
                    return;
                }
                hurry = false;
            }
            boolean good = false;
            try {
                if (isOnline()) {
                    good = connect() && deliver();
                }
            } catch (IOException failed) {
                fail(failed.getMessage());
            } catch (RuntimeException unexpected) {
                fail(unexpected.toString());
            } finally {
                if (wakeLock.isHeld()) wakeLock.release();
            }
            synchronized (lock) {
                pause = good ? 5000 : Math.min(pause * 2, LONGEST_PAUSE);
                try {
                    // With a good connection, only something new or the end of the need matters.
                    if (!hurry) lock.wait(good ? MINUTE : pause);
                } catch (InterruptedException stop) {
                    closed = true;
                }
            }
        }
    }

    /** Returns true once this phone is connected. */
    private boolean connect() throws IOException {
        Courier current;
        synchronized (lock) {
            current = courier;
        }
        if (current != null && current.isConnected()) return true;
        wakeLock.acquire(3 * MINUTE);
        if (current == null || !current.isAlive()) {
            Phone.placeProgram(context, "proot", linux.proot());
            Phone.placeProgram(context, "loader", linux.loader());
            linux.useDns(Phone.dnsServers(context));
            Brain.LOG.add("Connecting to the main chat");
            synchronized (lock) {
                refused = false;
            }
            current = new Courier(linux, "Aura Call phone", store.ownSession(), Brain.LOG, new Owner());
            synchronized (lock) {
                courier = current;
            }
        }
        long end = SystemClock.elapsedRealtime() + CONNECT_MILLIS;
        boolean late;
        synchronized (lock) {
            while (!current.isConnected() && current.isAlive() && !refused && !closed) {
                long left = end - SystemClock.elapsedRealtime();
                if (left <= 0) break;
                waitFor(left);
            }
            late = !refused;
        }
        if (current.isConnected()) return true;
        current.close();
        if (late) fail("Claude Code did not connect");
        return false;
    }

    private void waitFor(long millis) {
        try {
            lock.wait(millis);
        } catch (InterruptedException stop) {
            closed = true;
        }
    }

    /** Sends what waits, oldest first. Returns false when something could not be sent. */
    private boolean deliver() throws IOException {
        while (true) {
            List<JSONObject> waiting = all(requests);
            Courier current;
            synchronized (lock) {
                current = courier;
                if (waiting.isEmpty() || closed || current == null) return true;
            }
            wakeLock.acquire(3 * MINUTE);
            if (store.answerKey().isEmpty()) newKey();
            JSONObject next = waiting.get(0);
            boolean note = next.has("note");
            String outcome = current.send("bridge:" + store.mainChat(), note ? Letter.note(next.optString("text"), next.optString("note"))
                    : Letter.request(next.optInt("id"), next.optString("when"), next.optString("text"),
                    Answer.command(store.answerKey(), Link.SERVER + "/" + store.topic())));
            if (!outcome.isEmpty()) {
                fail(OVER.matcher(outcome).find() ? sessionIsOver() : outcome);
                return false;
            }
            Brain.LOG.add((note ? "A note" : "A request") + " went to the main chat");
            synchronized (FILES) {
                save(requests, list(requests, next.optString("id")));
                if (!note) {
                    List<JSONObject> done = all(sent);
                    put(next, "time", System.currentTimeMillis());
                    done.add(next);
                    while (done.size() > MOST_SENT) done.remove(0);
                    save(sent, done);
                }
            }
            synchronized (lock) {
                problem = "";
                if (!note) lingerUntil = SystemClock.elapsedRealtime() + LINGER_MILLIS;
            }
        }
    }

    /** Says so once, because until then nothing gets through. */
    private String sessionIsOver() {
        if (!store.mainChat().equals(store.overChat())) {
            store.setOverChat(store.mainChat());
            Notices.notice(context, "Your main chat has moved on", "Ask it to tell this phone its new session, or enter its link under Settings, More, Main chat.");
        }
        return "This session of your main chat is over. What you pass on waits until the new one tells this phone, or you enter its link here";
    }

    private void fail(String why) {
        synchronized (lock) {
            if (closed) return;
            problem = why == null || why.isEmpty() ? "No connection" : why;
        }
        Brain.LOG.add("Main chat: " + why);
    }

    /** Hears from the courier, on its reading thread. */
    private final class Owner implements Courier.Owner {
        @Override
        public void onConnected(String address) {
            if (!address.isEmpty()) store.setOwnSession(address);
            Brain.LOG.add("Connected to the main chat");
            synchronized (lock) {
                problem = "";
                hurry = true;
                lock.notifyAll();
            }
        }

        @Override
        public void onDisconnected(String why) {
            fail(why);
            synchronized (lock) {
                refused = true;
                lock.notifyAll();
            }
        }

        @Override
        public void onEnd() {
            synchronized (lock) {
                lock.notifyAll();
            }
        }
    }

    /** Takes an answer from the ring address, if the main chat made it with this phone's key and it is new. */
    void answered(JSONObject message) {
        final Letter letter;
        final boolean late;
        final long time;
        try {
            long now = System.currentTimeMillis() / 1000;
            Answer answer = Answer.open(message, store.answerKey(), now);
            synchronized (FILES) {
                List<JSONObject> known = new ArrayList<JSONObject>();
                for (JSONObject item : all(seen)) {
                    if (item.optString("id").equals(answer.id)) throw new IllegalArgumentException("it came before");
                    // Older ones are refused for their time.
                    if (now - item.optLong("time") <= Answer.LIFE_SECONDS) known.add(item);
                }
                JSONObject item = new JSONObject();
                put(item, "id", answer.id);
                put(item, "time", answer.time);
                known.add(item);
                save(seen, known);
            }
            if (AlarmOrders.isOne(answer.words)) {
                alarms(answer);
                return;
            }
            if (Letter.isHere(answer.words)) {
                moved(answer);
                return;
            }
            letter = Letter.read(answer.words);
            time = answer.time;
            late = now - time > Link.LATE_SECONDS;
        } catch (IllegalArgumentException refused) {
            Brain.LOG.add("An answer was not taken: " + refused.getMessage());
            return;
        }
        if (letter.ring && late) calledTooLate(time * 1000, letter.words);
        else if (letter.ring) called(time * 1000, letter.words);
        arrived(letter, late);
    }

    /** The main chat goes on in another session, which has the key from the one before. */
    private void moved(Answer answer) {
        String id = Letter.chat(answer.words);
        if (id.isEmpty()) id = answer.from;
        // The server in between could hold one back and let it through after a newer one.
        if (id.isEmpty() || answer.time < store.lastOrder()) {
            Brain.LOG.add("The main chat did not move: " + (id.isEmpty() ? "it gave no id" : "a newer message came before"));
            return;
        }
        store.setLastOrder(answer.time);
        boolean other = !id.equals(store.mainChat());
        store.setMainChat(id);
        Brain.LOG.add(other ? "The main chat goes on in a new session" : "The main chat is where it was");
        if (other) Notices.notice(context, "Your main chat has a new session", "What you pass on goes there from now on.");
        final String text = "This phone sends to this session from now on. The command that you used stays the same.";
        new Handler(Looper.getMainLooper()).post(new Runnable() {
            @Override
            public void run() {
                note(text, "moved", false);
            }
        });
    }

    /** Lets the main chat see and change the alarms, and tells it what came of that over its own connection. */
    private void alarms(Answer answer) {
        String result;
        try {
            // The server in between could hold one back and let it through after a newer one.
            if (answer.time < store.lastOrder()) throw new IllegalArgumentException("It is older than the last one that came");
            AlarmOrders orders = Alarms.follow(context, answer.words, Instant.ofEpochSecond(answer.time).atZone(ZoneId.systemDefault()));
            store.setLastOrder(answer.time);
            result = orders.done.isEmpty() ? "" : "Done: " + orders.done + ".\n\n";
            Brain.LOG.add(orders.done.isEmpty() ? "The main chat asked for the alarms" : "The main chat changed the alarms");
            if (!orders.done.isEmpty()) Notices.notice(context, "Your main chat changed the alarms", "Open Alarms to see them.");
        } catch (IllegalArgumentException wrong) {
            result = "Nothing was changed. " + wrong.getMessage() + ".\n\n";
            Brain.LOG.add("The main chat could not change the alarms");
        }
        final String text = result + AlarmOrders.list(Alarms.all(context)) + "\n\nThe phone's clock: " + now() + ", " + ZoneId.systemDefault() + ".";
        new Handler(Looper.getMainLooper()).post(new Runnable() {
            @Override
            public void run() {
                note(text, "alarms", RingWorker.current() != null);
            }
        });
    }

    /** Keeps an answer, and rings, tells the call under way, or shows a notice. */
    private void arrived(final Letter letter, final boolean late) {
        Brain.LOG.add(letter.ring ? "The main chat calls" : "An answer from the main chat");
        if (!letter.words.isEmpty()) {
            synchronized (FILES) {
                List<JSONObject> items = all(news);
                while (items.size() >= MOST_WAITING) items.remove(0);
                items.add(entry(store.nextRequest(), letter.words));
                save(news, items);
            }
        }
        new Handler(Looper.getMainLooper()).post(new Runnable() {
            @Override
            public void run() {
                if (RingWorker.newsCame(letter.ring && !late)) return;
                if (letter.ring && !late) RingWorker.ring(context, "");
                else if (letter.ring) Notices.missed(context, "Your main chat called while the phone was not connected.");
                else Notices.notice(context, "Answer from your main chat", "Talk to Claude to hear it, or read it under Settings, More, Main chat.");
            }
        });
    }

    static String now() {
        return when(System.currentTimeMillis());
    }

    private static String when(long time) {
        return Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("d MMMM yyyy, HH:mm", Locale.US));
    }

    // ---- The lists ----

    private static JSONObject entry(int id, String text) {
        try {
            return new JSONObject().put("id", id).put("text", text).put("when", now());
        } catch (JSONException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static void put(JSONObject item, String name, Object value) {
        try {
            item.put(name, value);
        } catch (JSONException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static JSONArray list(File file) {
        return new JSONArray(all(file));
    }

    /** Everything but the entry with this id. */
    private static List<JSONObject> list(File file, String without) {
        List<JSONObject> kept = all(file);
        for (int i = kept.size() - 1; i >= 0; i--) if (kept.get(i).optString("id").equals(without)) kept.remove(i);
        return kept;
    }

    private static List<JSONObject> all(File file) {
        List<JSONObject> items = new ArrayList<JSONObject>();
        synchronized (FILES) {
            try {
                if (!file.isFile()) return items;
                JSONArray array = new JSONArray(Files2.read(file));
                for (int i = 0; i < array.length(); i++) if (array.optJSONObject(i) != null) items.add(array.optJSONObject(i));
            } catch (IOException unreadable) {
                // Nothing to show.
            } catch (JSONException damaged) {
                // Nothing to show.
            }
        }
        return items;
    }

    private static void save(File file, List<JSONObject> items) {
        synchronized (FILES) {
            try {
                Files2.write(file, new JSONArray(items).toString());
            } catch (IOException full) {
                throw new IllegalArgumentException("The phone could not save it");
            }
        }
    }
}
