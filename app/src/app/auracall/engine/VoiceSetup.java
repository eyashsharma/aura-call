package app.auracall.engine;

import android.content.Context;
import android.os.PowerManager;
import app.auracall.Shell;
import app.auracall.core.Linux;
import app.auracall.core.StoppedException;
import app.auracall.core.VoiceKit;
import java.io.File;
import java.io.IOException;
import java.util.Locale;
import org.json.JSONException;
import org.json.JSONObject;

/** Brings Omega onto the phone, if the person wants it and the phone is fast enough. */
final class VoiceSetup {
    private static final Object LOCK = new Object();
    private static final String INTERRUPTED = "What was downloaded is kept, and the rest can follow.";

    // Guarded by LOCK.
    private static boolean running;
    private static boolean stopped;
    private static String step = "";
    private static long done;
    private static long total;
    private static String error = "";

    private VoiceSetup() {}

    static VoiceKit kit(Context context) {
        return new VoiceKit(new Linux(context.getFilesDir()), new File(Shell.ui().getParentFile(), "voice/voice"),
                VoiceKit.PROGRAM_ARM64, VoiceKit.MODEL, Brain.LOG);
    }

    static JSONObject describe(Context context) throws JSONException {
        Store store = new Store(context);
        VoiceKit kit = kit(context);
        VoiceKit.Speed speed = kit.speed();
        boolean partial = kit.isPartial();
        synchronized (LOCK) {
            return new JSONObject()
                    .put("possible", isHindi(store) && Brain.get(context).isInstalled())
                    .put("running", running).put("step", step).put("done", done).put("total", total)
                    .put("error", error.isEmpty() && partial && !running ? INTERRUPTED : error)
                    .put("ready", speed != null && !running)
                    .put("percent", speed != null ? percent(speed.share) : 0)
                    .put("tooSlow", store.omegaTooSlow());
        }
    }

    static boolean isHindi(Store store) {
        return Locale.forLanguageTag(store.language()).getLanguage().equals("hi");
    }

    static void start(final Context context) {
        synchronized (LOCK) {
            if (running) return;
            running = true;
            stopped = false;
            step = "";
            done = 0;
            total = -1;
            error = "";
        }
        final Store store = new Store(context);
        final String language = store.language();
        store.setOmegaTooSlow(0);
        final PowerManager.WakeLock awake = context.getSystemService(PowerManager.class)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "auracall:voice");
        awake.acquire(60 * 60 * 1000L);
        new Thread("voice-setup") {
            @Override
            public void run() {
                String problem = "";
                try {
                    VoiceKit.Speed speed = kit(context).install(Voices.sample(Locale.forLanguageTag("hi-IN")), new Steps());
                    if (speed.isEnough()) {
                        store.setVoice(language, MadeVoice.ID);
                        Lines.prepare(context);
                    }
                    if (!speed.isEnough()) store.setOmegaTooSlow(percent(speed.share));
                } catch (StoppedException stop) {
                    Brain.LOG.add("The setup of Omega was stopped");
                    problem = INTERRUPTED;
                } catch (IOException wrong) {
                    problem = String.valueOf(wrong.getMessage());
                    Brain.LOG.add("The setup of Omega failed: " + problem);
                } finally {
                    awake.release();
                    synchronized (LOCK) {
                        running = false;
                        error = problem;
                    }
                }
            }
        }.start();
    }

    static void stop() {
        synchronized (LOCK) {
            stopped = true;
        }
    }

    /** Takes the voice, or what is there of it, off the phone. */
    static void remove(final Context context) {
        synchronized (LOCK) {
            if (running) return;
            error = "";
        }
        Store store = new Store(context);
        if (store.voice().equals(MadeVoice.ID)) store.setVoice("");
        MadeVoice.cool();
        kit(context).remove();
        kit(context).forgetDownload();
        Brain.LOG.add("Omega was removed");
    }

    private static int percent(double share) {
        return (int) Math.max(1, Math.round(share * 100));
    }

    private static final class Steps implements VoiceKit.Steps {
        @Override
        public void step(String title) {
            synchronized (LOCK) {
                step = title;
                done = 0;
                total = -1;
            }
        }

        @Override
        public void at(long now, long all) {
            synchronized (LOCK) {
                done = now;
                total = all;
            }
        }

        @Override
        public boolean stopped() {
            synchronized (LOCK) {
                return stopped;
            }
        }
    }
}
