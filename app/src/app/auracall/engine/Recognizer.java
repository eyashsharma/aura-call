package app.auracall.engine;

import android.content.Context;
import android.content.Intent;
import android.media.AudioFormat;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import app.auracall.core.Hearing;
import java.io.IOException;
import java.util.List;
import java.util.Locale;

/**
 * Writes down what the person says, with the phone's speech recognition. It
 * reads a recording that this app makes. Android plays no start tune then. On
 * phones that cannot do that, it opens the microphone by itself. Use it on the
 * main thread.
 */
final class Recognizer {
    interface Listener {
        /** What it has understood so far. */
        void onPartial(String words);

        /** The end of the turn. The words are empty when there were none. */
        void onWords(String words);

        /** Nothing came of it. The code is one of SpeechRecognizer's, or SILENT. */
        void onFault(int code);
    }

    /** The speech service gave no sign of life. */
    static final int SILENT = -1;
    static final int LANGUAGE_NOT_SUPPORTED = 12;
    static final int LANGUAGE_UNAVAILABLE = 13;
    /** Once the recording is over, the words have to come within this time. */
    private static final long PATIENCE_MILLIS = 3000;
    /** The first time, the speech service may still have to start. */
    private static final long FIRST_PATIENCE_MILLIS = 6000;
    private static final String AUDIO_SOURCE = "android.speech.extra.AUDIO_SOURCE";

    private final Context context;
    private final Locale locale;
    private final boolean onPhone;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private SpeechRecognizer service;
    private Turn turn;
    private boolean started;

    /** @param onPhone true to use only the recognition that sends no sound away */
    Recognizer(Context context, Locale locale, boolean onPhone, Listener listener) {
        this.context = context;
        this.locale = locale;
        this.onPhone = onPhone;
        this.listener = listener;
    }

    static boolean isAvailable(Context context, boolean onPhone) {
        return onPhone ? isOnPhone(context) : SpeechRecognizer.isRecognitionAvailable(context);
    }

    /** Android 13 added recordings as a source. */
    static boolean takesRecordings() {
        return Build.VERSION.SDK_INT >= 33;
    }

    /** Whether the phone has a recognition that works without sending sound away. */
    static boolean isOnPhone(Context context) {
        if (Build.VERSION.SDK_INT < 33) return false;
        try {
            return (Boolean) SpeechRecognizer.class.getMethod("isOnDeviceRecognitionAvailable", Context.class).invoke(null, context);
        } catch (ReflectiveOperationException missing) {
            return false;
        }
    }

    /** Listens with the service's own microphone. */
    void begin() {
        begin(null);
    }

    /** Writes down a recording, which may still be growing. */
    void begin(Recording recording) {
        cancel();
        turn = new Turn(recording != null);
        Intent intent = intent();
        if (recording == null) {
            intent.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1300L);
        } else {
            try {
                turn.sound = recording.open();
            } catch (IOException problem) {
                Brain.LOG.add("No pipe for the recording: " + problem.getMessage());
                turn.failLater();
                return;
            }
            intent.putExtra(AUDIO_SOURCE, turn.sound)
                    .putExtra("android.speech.extra.AUDIO_SOURCE_CHANNEL_COUNT", 1)
                    .putExtra("android.speech.extra.AUDIO_SOURCE_ENCODING", AudioFormat.ENCODING_PCM_16BIT)
                    .putExtra("android.speech.extra.AUDIO_SOURCE_SAMPLING_RATE", Hearing.RATE)
                    .putExtra("android.speech.extra.SEGMENTED_SESSION", AUDIO_SOURCE);
        }
        if (service == null) service = create();
        service.setRecognitionListener(turn);
        service.startListening(intent);
    }

    /** The recording is complete, so the words are due. */
    void soundEnded() {
        if (turn == null || turn.soundEnded) return;
        turn.soundEnded = true;
        if (turn.serviceDone) turn.finish();
        else main.postDelayed(turn, started ? PATIENCE_MILLIS : FIRST_PATIENCE_MILLIS);
        started = true;
    }

    void cancel() {
        if (turn == null) return;
        turn.drop();
        if (service != null) service.cancel();
    }

    void close() {
        if (turn != null) turn.drop();
        if (service != null) service.destroy();
        service = null;
    }

    /** Has the phone fetch the language, so that it can write it down by itself. */
    void fetchLanguage() {
        try {
            if (service == null) service = create();
            SpeechRecognizer.class.getMethod("triggerModelDownload", Intent.class).invoke(service, intent());
        } catch (ReflectiveOperationException missing) {
            Brain.LOG.add("This phone cannot fetch a language for speech recognition");
        }
    }

    private Intent intent() {
        return new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, locale.toLanguageTag())
                .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.getPackageName())
                .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
    }

    private SpeechRecognizer create() {
        if (!onPhone) return SpeechRecognizer.createSpeechRecognizer(context);
        try {
            return (SpeechRecognizer) SpeechRecognizer.class.getMethod("createOnDeviceSpeechRecognizer", Context.class)
                    .invoke(null, context);
        } catch (ReflectiveOperationException missing) {
            // Never the other service: the person has decided that their voice stays on the phone.
            throw new IllegalStateException("No speech recognition on this phone", missing);
        }
    }

    /** One turn of the person. News about an earlier turn is dropped. */
    private final class Turn implements RecognitionListener, Runnable {
        private final boolean recorded;
        private ParcelFileDescriptor sound;
        private String done = "";
        private String latest = "";
        private boolean alive;
        private boolean soundEnded;
        private boolean serviceDone;

        Turn(boolean recorded) {
            this.recorded = recorded;
        }

        void drop() {
            if (turn == this) turn = null;
            main.removeCallbacks(this);
            if (sound == null) return;
            try {
                sound.close();
            } catch (IOException closed) {
                // It is of no use anymore either way.
            }
            sound = null;
        }

        void failLater() {
            main.post(new Runnable() {
                @Override
                public void run() {
                    if (turn == Turn.this) fault(SILENT);
                }
            });
        }

        /** The words are overdue. */
        @Override
        public void run() {
            if (turn != this) return;
            if (alive || !words().isEmpty()) finish();
            else {
                Brain.LOG.add("Speech recognition gave no answer");
                fault(SILENT);
            }
        }

        private String words() {
            return (done + " " + latest).trim();
        }

        private void keep(String words) {
            if (!words.isEmpty()) done = (done + " " + words).trim();
            latest = "";
        }

        private void finish() {
            boolean overdue = !serviceDone;
            drop();
            if (overdue) service.cancel();
            listener.onWords(words());
        }

        private void fault(int code) {
            drop();
            // After an error, some speech services only work again when they are started anew.
            if (service != null) service.destroy();
            service = null;
            listener.onFault(code);
        }

        /** The service is done, perhaps before the person is. */
        private void serviceIsDone() {
            serviceDone = true;
            if (!recorded || soundEnded) finish();
        }

        @Override
        public void onResults(Bundle results) {
            if (turn != this) return;
            String words = first(results);
            keep(words.isEmpty() ? latest : words);
            serviceIsDone();
        }

        /** From Android 13. */
        public void onSegmentResults(Bundle results) {
            if (turn != this) return;
            alive = true;
            String words = first(results);
            keep(words.isEmpty() ? latest : words);
            listener.onPartial(words());
        }

        /** From Android 13. */
        public void onEndOfSegmentedSession() {
            if (turn == this) serviceIsDone();
        }

        @Override
        public void onPartialResults(Bundle partial) {
            if (turn != this) return;
            alive = true;
            String words = first(partial);
            if (words.isEmpty()) return;
            latest = words;
            listener.onPartial(words());
        }

        @Override
        public void onError(int code) {
            if (turn != this) return;
            if (!words().isEmpty() || code == SpeechRecognizer.ERROR_NO_MATCH || code == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
                serviceIsDone();
                return;
            }
            Brain.LOG.add("Speech recognition error " + code);
            fault(code);
        }

        private String first(Bundle results) {
            List<String> all = results == null ? null
                    : results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
            return all == null || all.isEmpty() || all.get(0) == null ? "" : all.get(0).trim();
        }

        @Override
        public void onReadyForSpeech(Bundle params) {
            alive = true;
        }

        @Override
        public void onBeginningOfSpeech() {}

        @Override
        public void onRmsChanged(float level) {}

        @Override
        public void onBufferReceived(byte[] buffer) {}

        @Override
        public void onEndOfSpeech() {}

        @Override
        public void onEvent(int type, Bundle params) {}
    }
}
