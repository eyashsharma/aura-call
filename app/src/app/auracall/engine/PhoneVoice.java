package app.auracall.engine;

import android.content.Context;
import android.media.AudioFormat;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;
import app.auracall.core.Tone;
import java.io.File;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.ShortBuffer;
import java.util.Locale;

/** The voices of the phone's own text-to-speech. */
final class PhoneVoice implements VoiceSource {
    /** The voices read out loud at their own pace. People talk faster. */
    private static final float PACE = 1.15f;

    private final Context context;
    private final Locale locale;
    private final Handler main = new Handler(Looper.getMainLooper());
    private TextToSpeech speech;
    private Sink sink;
    private boolean closed;
    private float pace = PACE;

    PhoneVoice(Context context, Locale locale) {
        this.context = context;
        this.locale = locale;
    }

    @Override
    public void start(final Sink to) {
        sink = to;
        speech = new TextToSpeech(context, new TextToSpeech.OnInitListener() {
            @Override
            public void onInit(final int status) {
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        if (!closed) prepare(status == TextToSpeech.SUCCESS);
                    }
                });
            }
        });
    }

    private void prepare(boolean works) {
        if (!works) {
            Brain.LOG.add("Text to speech did not start");
            sink.onReady("This phone has no working text-to-speech voice. Install one in the phone's settings.");
            return;
        }
        int fit = speech.setLanguage(locale);
        if (fit == TextToSpeech.LANG_MISSING_DATA || fit == TextToSpeech.LANG_NOT_SUPPORTED) {
            Brain.LOG.add("No voice for " + locale.toLanguageTag());
        }
        Voice best = Voices.pick(context, speech, locale, new Store(context).voice());
        if (best != null) speech.setVoice(best);
        // Whoever likes it faster has set that in the phone.
        pace = PACE * Math.max(100, Settings.Secure.getInt(context.getContentResolver(), Settings.Secure.TTS_DEFAULT_RATE, 100)) / 100;
        speech.setOnUtteranceProgressListener(new Progress());
        sink.onReady("");
    }

    @Override
    public void say(String id, String sentence) {
        Tone tone = Tone.of(sentence);
        speech.setSpeechRate(pace * tone.pace / 100);
        speech.setPitch(tone.pitch / 100f);
        // The sound arrives in pieces while the phone works on it. The file is only a by-product.
        if (speech.synthesizeToFile(sentence, new Bundle(), file(id), id) != TextToSpeech.SUCCESS) sink.onFailed(id);
    }

    private File file(String id) {
        return new File(context.getCacheDir(), "voice-" + id + ".wav");
    }

    /** Each request takes the voice a moment, and one text sounds better than three. */
    @Override
    public boolean likesLongTexts() {
        return true;
    }

    @Override
    public void stop() {
        if (speech != null) speech.stop();
    }

    @Override
    public void close() {
        closed = true;
        if (speech == null) return;
        speech.stop();
        speech.shutdown();
    }

    /** An online voice fails without internet. The rest is then said with a voice on the phone. */
    @Override
    public VoiceSource other() {
        Voice now = speech.getVoice();
        Voice local = Voices.onPhone(speech, locale);
        if (now == null || !now.isNetworkConnectionRequired() || local == null) return null;
        Brain.LOG.add("The online voice failed, so a voice on the phone goes on");
        speech.stop();
        speech.setVoice(local);
        return this;
    }

    private final class Progress extends UtteranceProgressListener {
        private int rate;
        private int format;
        private int channels;

        @Override
        public void onBeginSynthesis(String id, int rate, int format, int channels) {
            this.rate = rate;
            this.format = format;
            this.channels = Math.max(1, channels);
        }

        @Override
        public void onAudioAvailable(String id, byte[] audio) {
            if (format != AudioFormat.ENCODING_PCM_16BIT || rate <= 0) return;
            ShortBuffer from = ByteBuffer.wrap(audio).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer();
            short[] sound = new short[from.remaining() / channels];
            for (int i = 0; i < sound.length; i++) sound[i] = from.get(i * channels);
            sink.onSound(id, sound, rate);
        }

        @Override
        public void onStart(String id) {}

        @Override
        public void onDone(String id) {
            file(id).delete();
            sink.onWhole(id);
        }

        @Override
        public void onError(String id) {
            file(id).delete();
            sink.onFailed(id);
        }

        @Override
        public void onError(String id, int code) {
            Brain.LOG.add("Text to speech error " + code);
            onError(id);
        }
    }
}
