import android.media.AudioRecord;
import android.media.AudioTrack;
import android.media.AudioFormat;
import android.os.Bundle;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.shadows.ShadowAudioRecord;
import org.robolectric.shadows.ShadowAudioTrack;
import org.robolectric.shadows.ShadowTextToSpeech;

/**
 * The room that the phone of PhoneTest lies in. The loudspeaker plays into it,
 * the microphone hears that and the person, and time runs faster than outside.
 */
final class Room {
    private static final int SPEED = 4;
    private static final int RATE = 16000;
    private static final int DELAY = RATE / 10;
    private static final Object LOCK = new Object();

    private static long start;
    private static float[] air;
    private static Random random;
    private static final Map<AudioRecord, Ear> ears = new ConcurrentHashMap<AudioRecord, Ear>();
    /** How much of the loudspeaker comes back into the microphone. */
    static volatile float echo;
    /** The sound of every sentence, at 24000 a second. */
    static volatile short[] sentence;
    static volatile boolean onlineFails;
    /** Milliseconds until the sound of a text comes. */
    static volatile int voiceTakes;
    static volatile boolean microphoneBroken;
    /** Android gives the app only silence. */
    static volatile boolean silenced;
    /** How loud the loudspeaker is set, from 0 to 1. */
    static volatile float volume = 1;
    static final List<String> spoken = Collections.synchronizedList(new ArrayList<String>());

    private Room() {}

    static void reset() {
        synchronized (LOCK) {
            start = System.nanoTime();
            air = new float[RATE * 600];
            random = new Random(1);
        }
        echo = 0;
        lists = 0;
        onlineFails = false;
        voiceTakes = 0;
        microphoneBroken = false;
        silenced = false;
        volume = 1;
        spoken.clear();
        speakFor(9600);
        ears.clear();
        ShadowAudioRecord.setSourceProvider(record -> ears.computeIfAbsent(record, one -> new Ear()));
    }

    /** How many samples the voice needs for a sentence from now on. */
    static void speakFor(int samples) {
        short[] sound = new short[samples];
        for (int i = 0; i < samples; i++) sound[i] = (short) (6000 * Math.sin(i * 0.05) * Math.sin(i * 0.002));
        sentence = sound;
    }

    /** Samples since the room was made, at the microphone's rate. */
    private static double now() {
        return (System.nanoTime() - start) / 1e9 * RATE * SPEED;
    }

    /** The person says one of the sentences from make-test-voices.py. Returns how long it takes, in real milliseconds. */
    static long person(String name) throws Exception {
        float[] words = HearingTest.loud(HearingTest.slower(HearingTest.wav(name)), -26);
        synchronized (LOCK) {
            int at = (int) now() + 800;
            for (int i = 0; i < words.length; i++) air[at + i] += words[i];
        }
        return words.length * 1000L / RATE / SPEED;
    }

    /** Someone else talks without a pause from now on, for as many seconds of the room's time. */
    static void others(double level, int seconds) throws Exception {
        synchronized (LOCK) {
            int at = (int) now();
            int end = Math.min(air.length, at + seconds * RATE);
            for (int n = 0; at < end; n++) {
                float[] words = HearingTest.loud(HearingTest.slower(HearingTest.wav("c" + n % 5)), level);
                for (int i = 0; i < words.length && at + i < end; i++) air[at + i] += words[i];
                at += words.length;
            }
        }
    }

    static void quiet() {
        synchronized (LOCK) {
            java.util.Arrays.fill(air, (int) now(), air.length, 0);
        }
    }

    private static final class Ear implements ShadowAudioRecord.AudioRecordSource {
        /** Where it is in the sound of the room. */
        private long heard = -1;

        @Override
        public int readInShortArray(short[] into, int from, int count, boolean blocking) {
            if (microphoneBroken) return -6;
            long at = heard < 0 ? (long) now() : heard;
            heard = at + count;
            try {
                while (now() < at + count) Thread.sleep(1);
            } catch (InterruptedException stop) {
                return -1;
            }
            synchronized (LOCK) {
                for (int i = 0; i < count; i++) {
                    float s = (float) (air[(int) at + i] + random.nextGaussian() * 0.0006);
                    into[from + i] = (short) Math.max(-32768, Math.min(32767, s * 32768));
                }
            }
            return count;
        }
    }

    /** How often Android's own list of devices was opened. */
    static int lists;

    @org.robolectric.annotation.Implements(android.media.MediaRouter2.class)
    public static class Switcher {
        @Implementation
        protected static android.media.MediaRouter2 getInstance(android.content.Context context) {
            return org.robolectric.shadow.api.Shadow.newInstanceOf(android.media.MediaRouter2.class);
        }

        @Implementation
        protected boolean showSystemOutputSwitcher() {
            lists++;
            return true;
        }
    }

    @Implements(className = "android.media.AudioRecordingMonitorImpl", isInAndroidSdk = false)
    public static class Listener {
        @Implementation
        protected android.media.AudioRecordingConfiguration getActiveRecordingConfiguration() {
            return new android.media.AudioRecordingConfiguration(0, 0, 0, null, null, 0, "", 0, silenced, 0, null, null);
        }
    }

    @Implements(AudioTrack.class)
    public static class Loudspeaker extends ShadowAudioTrack {
        private static final int BUFFER = 4800;
        private final List<Short> sound = new ArrayList<Short>();
        private double head;
        private double last = -1;
        private boolean on;

        private void run() {
            synchronized (LOCK) {
                double time = now();
                if (on && last >= 0) {
                    double to = Math.min(sound.size(), head + (time - last) * 1.5);
                    for (int i = (int) Math.ceil(head / 1.5); i * 1.5 < to; i++) {
                        int place = (int) (last + (i * 1.5 - head) / 1.5) + DELAY;
                        if (place < air.length) air[place] += sound.get((int) (i * 1.5)) / 32768f * echo * volume;
                    }
                    head = to;
                }
                last = time;
            }
        }

        @Implementation
        protected int native_write_short(short[] data, int from, int count, int format, boolean blocking) {
            run();
            int fits = Math.max(0, Math.min(count, BUFFER - (sound.size() - (int) head)));
            for (int i = 0; i < fits; i++) sound.add(data[from + i]);
            return fits;
        }

        @Implementation
        @Override
        protected int getPlaybackHeadPosition() {
            run();
            return (int) head;
        }

        @Implementation
        protected int setVolume(float gain) {
            run();
            volume = gain;
            return AudioTrack.SUCCESS;
        }

        @Implementation
        protected void native_start() {
            run();
            on = true;
        }

        @Implementation
        protected void native_pause() {
            run();
            on = false;
        }

        @Implementation
        @Override
        protected void flush() {
            sound.clear();
            head = 0;
        }
    }

    @Implements(TextToSpeech.class)
    public static class Voice extends ShadowTextToSpeech {
        @Implementation
        @Override
        protected int synthesizeToFile(CharSequence text, Bundle params, File file, String id) {
            UtteranceProgressListener listener = getUtteranceProgressListener();
            if (onlineFails && getCurrentVoice() != null && getCurrentVoice().isNetworkConnectionRequired()) {
                listener.onError(id, TextToSpeech.ERROR_NETWORK);
                return TextToSpeech.SUCCESS;
            }
            spoken.add(text.toString());
            listener.onBeginSynthesis(id, 24000, AudioFormat.ENCODING_PCM_16BIT, 1);
            int sentences = text.toString().trim().split("[.!?] ").length;
            byte[] bytes = new byte[sentence.length * 2];
            java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(sentence);
            final Runnable sound = () -> {
                for (int i = 0; i < sentences; i++) listener.onAudioAvailable(id, bytes);
                listener.onDone(id);
            };
            if (voiceTakes == 0) {
                sound.run();
            } else {
                new Thread(() -> {
                    try {
                        Thread.sleep(voiceTakes);
                    } catch (InterruptedException stop) {
                        return;
                    }
                    sound.run();
                }).start();
            }
            return TextToSpeech.SUCCESS;
        }
    }
}
