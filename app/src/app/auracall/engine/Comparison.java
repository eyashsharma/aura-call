package app.auracall.engine;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import java.util.Locale;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Lets the person say one sentence and see what the recognition on the phone
 * and the phone's usual service make of the same sound. Only they can judge
 * which one understands them well enough. Runs on the main thread.
 */
final class Comparison implements Microphone.Listener, Microphone.Voice {
    private static final long PATIENCE_MILLIS = 12000;
    private static Comparison running;
    private static volatile String message = "";
    private static volatile String phoneWords = "";
    private static volatile String serviceWords = "";

    private final Context context;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Microphone microphone = new Microphone(this, "", this);
    private Recording recording;
    private Recognizer recognizer;

    private Comparison(Context context) {
        this.context = context;
    }

    static void start(Context context) {
        stop();
        phoneWords = "";
        serviceWords = "";
        if (RingWorker.current() != null) {
            message = "Not during a call.";
            return;
        }
        Comparison next = new Comparison(context.getApplicationContext());
        if (!next.microphone.open()) {
            message = "The microphone is in use.";
            return;
        }
        running = next;
        message = "Say a sentence now, the way you talk.";
        next.main.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (running != null && running.recording == null) running.finish("Nothing was heard. Try again.");
            }
        }, PATIENCE_MILLIS);
    }

    static void stop() {
        if (running != null) running.finish("");
    }

    static JSONObject describe(Context context) throws JSONException {
        return new JSONObject().put("possible", Recognizer.isOnPhone(context)).put("onPhone", new Store(context).wordsStayOnPhone())
                .put("message", message).put("phone", phoneWords).put("service", serviceWords);
    }

    private void finish(String last) {
        main.removeCallbacksAndMessages(null);
        microphone.close();
        if (recognizer != null) recognizer.close();
        if (running == this) running = null;
        message = last;
    }

    @Override
    public float[] playing(long now) {
        return null;
    }

    @Override
    public void onStarted(Recording started, boolean overVoice) {
        if (recording == null) recording = started;
    }

    @Override
    public void onRejected() {}

    @Override
    public void onEnded(int millis) {
        microphone.close();
        message = "One moment.";
        write(true);
    }

    @Override
    public void onBroken() {
        finish("The phone took the microphone away. Try again.");
    }

    @Override
    public void onSilenced(boolean now) {}

    private void write(final boolean onPhone) {
        final Locale locale = Locale.forLanguageTag(new Store(context).language());
        if (recognizer != null) recognizer.close();
        recognizer = new Recognizer(context, locale, onPhone, new Recognizer.Listener() {
            @Override
            public void onPartial(String words) {}

            @Override
            public void onWords(String words) {
                done(words.isEmpty() ? "Understood nothing." : words);
            }

            @Override
            public void onFault(int code) {
                if (code == Recognizer.LANGUAGE_UNAVAILABLE) recognizer.fetchLanguage();
                String language = locale.getDisplayLanguage(Locale.US);
                done(code == Recognizer.LANGUAGE_UNAVAILABLE ? "The phone still has to fetch " + language + ". Try again in a few minutes."
                        : code == Recognizer.LANGUAGE_NOT_SUPPORTED ? "Not possible for " + language + " on this phone."
                        : "Did not work (error " + code + ").");
            }

            private void done(String result) {
                if (running != Comparison.this) return;
                if (onPhone) {
                    phoneWords = result;
                    write(false);
                } else {
                    serviceWords = result;
                    finish("");
                }
            }
        });
        recognizer.begin(recording);
        recognizer.soundEnded();
    }
}
