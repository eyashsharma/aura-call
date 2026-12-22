package app.auracall.engine;

import android.content.Context;
import android.os.PowerManager;
import app.auracall.core.Account;
import app.auracall.core.AlarmPlan;
import app.auracall.core.Installer;
import app.auracall.core.Linux;
import app.auracall.core.Log;
import app.auracall.core.PhoneTools;
import app.auracall.core.Session;
import app.auracall.core.StoppedException;
import java.io.IOException;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Claude Code on this phone: setup, sign-in and the running conversation.
 * There is one, and it does one job at a time on its own thread.
 */
final class Brain {
    enum Phase { NEW, SETTING_UP, SETUP_STOPPED, STARTING, SIGNED_OUT, SIGNING_IN, READY, ANSWERING, STOPPED }

    /** Hears about one question. Called from the worker thread. */
    interface Reply {
        /** False once nobody waits for this answer anymore. */
        boolean isWanted();

        void onText(String piece);

        /** All words are written. The rest is Claude Code tidying up. */
        void onWritten();

        void onDone(boolean failed, String text);
    }

    /** Hears that the phase changed. */
    interface Watcher {
        void onPhase();
    }

    static final Log LOG = new Log();
    private static Brain brain;

    private final Context context;
    private final Linux linux;
    private final Installer installer;
    private final Account account;
    private final PowerManager.WakeLock wakeLock;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Object lock = new Object();

    private volatile Session session;
    private volatile boolean stopRequested;
    private volatile Watcher watcher;
    private PhoneTools tools;

    // What the screen shows, guarded by lock.
    private Phase phase;
    private int step;
    private String stepTitle = "";
    private long done;
    private long total;
    private String error = "";
    private long answerMillis;
    private String startedBy = "";
    private String model = "";

    static synchronized Brain get(Context context) {
        if (brain == null) brain = new Brain(context.getApplicationContext());
        return brain;
    }

    private Brain(Context context) {
        this.context = context;
        linux = new Linux(context.getFilesDir());
        installer = new Installer(linux, Installer.ARM64, "/system/bin/sh", LOG);
        account = new Account(linux);
        wakeLock = context.getSystemService(PowerManager.class)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "auracall:work");
        wakeLock.setReferenceCounted(false);
        phase = resting();
    }

    void watch(Watcher watcher) {
        this.watcher = watcher;
    }

    Phase phase() {
        synchronized (lock) {
            return phase;
        }
    }

    boolean isInstalled() {
        return installer.isInstalled();
    }

    boolean isPartial() {
        return installer.isPartial();
    }

    void describe(JSONObject into) throws JSONException {
        synchronized (lock) {
            into.put("phase", phase.name()).put("step", step).put("steps", Installer.STEP_COUNT)
                    .put("stepTitle", stepTitle).put("done", done).put("total", total).put("error", error)
                    .put("answerMillis", answerMillis).put("model", model).put("startedBy", startedBy);
        }
        into.put("claudeCode", installer.version());
    }

    String statusText() {
        synchronized (lock) {
            switch (phase) {
                case SETTING_UP: return "Setting up: step " + step + " of " + Installer.STEP_COUNT;
                case SETUP_STOPPED: return "Setup stopped. Tap to continue.";
                case STARTING: return "Starting";
                case SIGNED_OUT: return "Sign-in needed. Tap to open.";
                case SIGNING_IN: return "Waiting for sign-in in the browser";
                case READY: return "Ready";
                case ANSWERING: return "Answering";
                case STOPPED: return "Stopped. Tap to restart.";
                default: return "Setup needed";
            }
        }
    }

    // ---- Things to do ----

    void setUp() {
        run(new Job() {
            @Override
            public void run() throws IOException {
                if (!installer.isInstalled()) install();
                startNow("setup");
            }
        });
    }

    void start(final String cause) {
        run(new Job() {
            @Override
            public void run() throws IOException {
                startNow(cause);
            }
        });
    }

    void signIn() {
        run(new Job() {
            @Override
            public void run() throws IOException {
                signInNow();
            }
        });
    }

    void cancelSignIn() {
        account.cancel();
    }

    void signOut() {
        run(new Job() {
            @Override
            public void run() throws IOException {
                closeSession();
                Contact.get(context).signedOut();
                account.signOut();
                LOG.add("Signed out");
                synchronized (lock) {
                    answerMillis = 0;
                }
                show(Phase.SIGNED_OUT, "");
            }
        });
    }

    void stop() {
        stopRequested = true;
        account.cancel();
        closeSession();
        run(new Job() {
            @Override
            public void run() {
                LOG.add("Stopped by the user");
                show(resting(), "");
            }
        });
    }

    /** Starts a conversation with nothing in it, so a call opens fresh and answers fast. */
    void prepareCall() {
        run(new Job() {
            @Override
            public void run() throws IOException {
                closeSession();
                startNow("call");
            }
        });
    }

    /** Starts over when nothing is going on, so that new notes or a new language count from now on. */
    void renew() {
        if (phase() == Phase.READY) prepareCall();
    }

    /** Lets Claude keep what matters after a call. The next call waits for it. */
    void afterCall() {
        run(new Job() {
            @Override
            public void run() throws IOException {
                Session current = session;
                if (current == null || !current.isAlive()) return;
                long begin = System.nanoTime();
                current.ask("[" + clock() + Prompts.afterwards() + "]", null);
                LOG.add("Looked back at the call in " + (System.nanoTime() - begin) / 1000000 + " ms");
            }
        });
    }

    /** Stops the answer that is being written. The conversation stays open. */
    void interrupt() {
        Session current = session;
        if (current != null) current.interrupt();
    }

    /** Asks something and reports the answer as it is written. */
    void ask(final String note, final String words, final Reply reply) {
        run(new Job() {
            @Override
            public void run() throws IOException {
                if (!reply.isWanted()) return;
                boolean told = false;
                try {
                    Session current = session;
                    if (!Phone.isOnline(context)) {
                        LOG.add("No internet, so Claude cannot answer");
                        told = true;
                        reply.onDone(true, "There is no internet connection.");
                        return;
                    }
                    if (current == null || !current.isAlive()) {
                        startNow("question");
                        current = session;
                    }
                    if (current == null) {
                        told = true;
                        reply.onDone(true, "Claude is not ready. " + statusText());
                        return;
                    }
                    synchronized (lock) {
                        answerMillis = 0;
                    }
                    show(Phase.ANSWERING, "");
                    Session.Answer result = current.ask("[" + clock() + note + "]\n" + words, new Session.Listener() {
                        @Override
                        public boolean isWanted() {
                            return reply.isWanted();
                        }

                        @Override
                        public void onText(String piece) {
                            reply.onText(piece);
                        }

                        @Override
                        public void onWritten() {
                            reply.onWritten();
                        }
                    });
                    remember(current);
                    if (result.stopped) {
                        LOG.add("Answer stopped after " + result.millis + " ms");
                        show(Phase.READY, "");
                        told = true;
                        return;
                    }
                    LOG.add((result.failed ? "Claude Code reported a problem after " : "Answer finished in ")
                            + result.millis + " ms");
                    synchronized (lock) {
                        answerMillis = result.millis;
                    }
                    show(Phase.READY, result.failed ? result.text : "");
                    told = true;
                    reply.onDone(result.failed, result.text);
                } finally {
                    if (!told) reply.onDone(true, "");
                }
            }
        });
    }

    private void remember(Session current) {
        if (current.hasSwitched()) new Store(context).setModelRefused();
        synchronized (lock) {
            if (current.model().equals(model)) return;
            model = current.model();
        }
        LOG.add("Answered by " + current.model());
    }

    // ---- The work, one job at a time ----

    private interface Job {
        void run() throws IOException;
    }

    private void run(final Job job) {
        worker.execute(new Runnable() {
            @Override
            public void run() {
                wakeLock.acquire(30 * 60 * 1000L);
                stopRequested = false;
                try {
                    job.run();
                } catch (StoppedException stop) {
                    LOG.add("Stopped");
                    show(resting(), "");
                } catch (IOException problem) {
                    fail(problem);
                } catch (RuntimeException problem) {
                    fail(problem);
                } finally {
                    if (wakeLock.isHeld()) wakeLock.release();
                }
            }
        });
    }

    private void fail(Exception problem) {
        String message = problem.getMessage() == null ? problem.toString() : problem.getMessage();
        LOG.add("Error: " + message);
        Session current = session;
        show(current != null && current.isAlive() ? Phase.READY : resting(), message);
    }

    private void install() throws IOException {
        String problem = Phone.problem(context, installer.isPartial());
        if (!problem.isEmpty()) throw new IOException(problem);
        show(Phase.SETTING_UP, "");
        placePrograms();
        linux.useDns(Phone.dnsServers(context));
        installer.install(new Installer.Steps() {
            @Override
            public void step(int number, String title) {
                synchronized (lock) {
                    step = number;
                    stepTitle = title;
                    done = 0;
                    total = -1;
                }
                tell();
            }

            @Override
            public void at(long now, long all) {
                synchronized (lock) {
                    done = now;
                    total = all;
                }
            }

            @Override
            public boolean stopped() {
                return stopRequested;
            }
        });
    }

    private void startNow(String cause) throws IOException {
        if (!installer.isInstalled()) {
            show(resting(), "");
            return;
        }
        Session current = session;
        if (current != null && current.isAlive()) {
            show(Phase.READY, "");
            return;
        }
        LOG.add("Starting, asked by: " + cause);
        if (!cause.equals("call") && !cause.equals("question")) {
            synchronized (lock) {
                startedBy = cause;
            }
        }
        show(Phase.STARTING, "");
        placePrograms();
        linux.useDns(Phone.dnsServers(context));
        linux.prepare();
        // Checking takes a moment, so a call skips it. A missing sign-in shows up in the first answer.
        if (!cause.equals("call") && !account.isSignedIn()) {
            LOG.add("Not signed in");
            show(Phase.SIGNED_OUT, "");
            return;
        }
        long begin = System.nanoTime();
        openSession();
        LOG.add("Running after " + (System.nanoTime() - begin) / 1000000 + " ms");
        show(Phase.READY, "");
    }

    private void openSession() throws IOException {
        if (tools == null) tools = new PhoneTools(new Tools());
        final Session[] mine = new Session[1];
        mine[0] = new Session(linux, new Store(context).bestModelMayWork() ? Session.FIRST : Session.SECOND,
                Prompts.style(new Store(context).language(), Contact.get(context).isSet())
                + (MadeVoice.isChosen(context) ? Prompts.MAN : "") + new Knowledge(context).forClaude() + Contact.get(context).forClaude(), tools.config(), LOG, new Runnable() {
            @Override
            public void run() {
                if (mine[0] == null || session != mine[0]) return; // Closed on purpose.
                session = null;
                LOG.add("Claude Code stopped by itself");
                if (phase() != Phase.READY) return; // The running job reports it.
                show(Phase.STOPPED, "Claude Code stopped by itself. Android may have closed it to save memory.");
            }
        });
        session = mine[0];
        try {
            Thread.sleep(700);
        } catch (InterruptedException stop) {
            throw new StoppedException();
        }
        if (stopRequested) throw new StoppedException();
        if (!mine[0].isAlive()) throw new IOException("Claude Code closed right after it started");
    }

    private void closeSession() {
        Session current = session;
        session = null;
        if (current != null) current.close();
    }

    private void signInNow() throws IOException {
        if (!installer.isInstalled()) return;
        show(Phase.SIGNING_IN, "");
        LOG.add("Sign-in started");
        placePrograms();
        linux.useDns(Phone.dnsServers(context));
        linux.prepare();
        try {
            account.signIn(new Account.Browser() {
                @Override
                public void open(String url) {
                    Phone.openInBrowser(context, url);
                    LOG.add("Sign-in page opened");
                }
            });
        } catch (StoppedException stop) {
            if (stopRequested) throw stop;
            LOG.add("Sign-in cancelled");
            show(Phase.SIGNED_OUT, "");
            return;
        } catch (IOException problem) {
            LOG.add("Sign-in error: " + problem.getMessage());
            show(Phase.SIGNED_OUT, problem.getMessage());
            return;
        }
        if (!account.isSignedIn()) {
            LOG.add("Sign-in did not finish");
            show(Phase.SIGNED_OUT, "Sign-in did not finish. Please try again.");
            return;
        }
        LOG.add("Signed in");
        startNow("sign-in");
    }

    private void placePrograms() throws IOException {
        Phone.placePrograms(context, linux);
    }

    private Phase resting() {
        if (installer.isInstalled()) return Phase.STOPPED;
        return installer.isPartial() ? Phase.SETUP_STOPPED : Phase.NEW;
    }

    private void show(Phase next, String problem) {
        synchronized (lock) {
            phase = next;
            error = problem == null ? "" : problem;
        }
        tell();
    }

    private void tell() {
        Watcher current = watcher;
        if (current != null) current.onPhase();
    }

    private static String clock() {
        return "Phone time: " + ZonedDateTime.now().format(DateTimeFormatter.ofPattern("EEEE d MMMM yyyy, HH:mm", Locale.US)) + ". ";
    }

    /** What Claude may do on this phone. */
    private final class Tools implements PhoneTools.Phone {
        @Override
        public String setAlarm(JSONObject request) {
            AlarmPlan plan = Alarms.save(context, AlarmPlan.request(request, ZonedDateTime.now()));
            LOG.add("Alarm set by voice or text");
            return "Set. " + (plan.wakes() ? "The wake-up call" : plan.kind.equals(AlarmPlan.CALL) ? "The call" : "The alarm")
                    + " rings " + plan.when() + ". Its id is " + plan.id + ".";
        }

        @Override
        public String listAlarms() {
            List<AlarmPlan> plans = Alarms.all(context);
            if (plans.isEmpty()) return "There are no alarms.";
            StringBuilder text = new StringBuilder();
            for (AlarmPlan plan : plans) {
                text.append(plan.id).append(": ").append(plan.kind).append(", ").append(plan.when())
                        .append(plan.on ? "" : ", turned off").append(plan.label.isEmpty() ? "" : ", " + plan.label).append('\n');
            }
            return text.toString();
        }

        @Override
        public String deleteAlarm(String id) {
            if (!Alarms.delete(context, id)) throw new IllegalArgumentException("There is no alarm with that id");
            LOG.add("Alarm deleted by voice or text");
            return "Deleted.";
        }

        @Override
        public String remember(String text) {
            new Knowledge(context).remember(text);
            LOG.add("Claude remembered something");
            return "Kept.";
        }

        @Override
        public String forget(String id) {
            if (!new Knowledge(context).forget(id)) throw new IllegalArgumentException("There is no fact with that number");
            LOG.add("Claude forgot something");
            return "Forgotten.";
        }

        @Override
        public String passOn(String request) {
            return Contact.get(context).pass(request);
        }

        @Override
        public String whatIsLeft() {
            return Guide.left(context);
        }

        @Override
        public String endCall() {
            return RingWorker.endAfterSpeaking() ? "The call ends after your goodbye. Write nothing more once that is said." : "There is no call right now.";
        }
    }
}
