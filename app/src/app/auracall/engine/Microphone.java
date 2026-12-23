package app.auracall.engine;

import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.AudioRecordingConfiguration;
import android.media.MediaRecorder;
import android.media.audiofx.AcousticEchoCanceler;
import android.media.audiofx.NoiseSuppressor;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import app.auracall.Shell;
import app.auracall.core.Hearing;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;

/**
 * Keeps the microphone open during a call and finds out, on the phone itself,
 * when the person starts and stops talking. Use it on the main thread.
 */
final class Microphone {
    /** Hears from the microphone on the main thread. */
    interface Listener {
        /** @param overVoice true when Claude was speaking at that moment */
        void onStarted(Recording recording, boolean overVoice);

        /** It was Claude's own voice. */
        void onRejected();

        void onEnded(int millis);

        /** The phone took the microphone away. */
        void onBroken();

        /** Android gives only silence from now on, as during a phone call, or sound again. */
        void onSilenced(boolean now);
    }

    /** Knows what comes out of the loudspeaker. */
    interface Voice {
        /** As in Playback.lately. */
        float[] playing(long now);
    }

    /** Frames between two looks at what Android gives: about a second. */
    private static final int LOOK = 32;
    /** Sound from before the moment when a person was noticed. */
    private static final int KEPT = 32;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Voice voice;
    private final Listener listener;
    private String learned;
    private Hearing hearing;
    private Line line;

    /** @param learned what learned() gave after an earlier call on the same loudspeaker */
    Microphone(Voice voice, String learned, Listener listener) {
        this.voice = voice;
        this.learned = learned;
        this.listener = listener;
    }

    boolean isOpen() {
        return line != null;
    }

    /** Returns false when the phone does not give the microphone. */
    boolean open() {
        if (line != null) return true;
        AudioRecord record = null;
        try {
            hearing = new Hearing(weights(), learned);
            int least = AudioRecord.getMinBufferSize(Hearing.RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            record = new AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, Hearing.RATE, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, Math.max(least, Hearing.FRAME * 2 * 8));
            if (record.getState() != AudioRecord.STATE_INITIALIZED) throw new IllegalStateException("not ready");
            boolean canceller = cancelEcho(record);
            suppressNoise(record);
            record.startRecording();
            if (record.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) throw new IllegalStateException("in use");
            Brain.LOG.add("Microphone open, the phone's echo canceller is " + (canceller ? "on" : "missing"));
        } catch (IOException problem) {
            return failed(record, problem);
        } catch (RuntimeException problem) {
            return failed(record, problem);
        }
        line = new Line(record);
        line.start();
        return true;
    }

    private static boolean failed(AudioRecord record, Exception problem) {
        Brain.LOG.add("The microphone did not open: " + problem.getMessage());
        if (record != null) record.release();
        return false;
    }

    void close() {
        if (line == null) return;
        learned = hearing.learned();
        line.open = false;
        line = null;
    }

    /** What to give to the next Microphone, or an empty string. */
    String learned() {
        return line == null ? learned : hearing.learned();
    }

    /** How loud Claude's voice comes back, for the test report. */
    int echoLevel() {
        return hearing == null ? 0 : hearing.echoLevel();
    }

    /** How loud it was, for the test report. */
    String levels() {
        return hearing == null ? "" : hearing.levels();
    }

    /** The last turn was Claude's own voice. */
    void wasEcho() {
        if (hearing != null) hearing.wasEcho();
    }

    /** Ends the turn, although something can still be heard. */
    void endTurn() {
        if (line != null) hearing.endTurn();
    }

    /** How loud the last turn was. */
    float turn() {
        return hearing == null ? 0 : hearing.turn();
    }

    /** A turn as loud as this was the person. */
    void wasPerson(float loud) {
        if (hearing != null) hearing.wasPerson(loud);
    }

    /** The last turn, and what can be heard now, is only the background. */
    void wasBackground() {
        if (hearing != null) hearing.wasBackground();
    }

    private static byte[] weights() throws IOException {
        return Files.readAllBytes(new File(Shell.ui().getParentFile(), "ears/speech.bin").toPath());
    }

    private static boolean cancelEcho(AudioRecord record) {
        if (!AcousticEchoCanceler.isAvailable()) return false;
        AcousticEchoCanceler canceller = AcousticEchoCanceler.create(record.getAudioSessionId());
        if (canceller == null) return false;
        canceller.setEnabled(true);
        return canceller.getEnabled();
    }

    /** Most phones do this for calls anyway. */
    private static void suppressNoise(AudioRecord record) {
        if (!NoiseSuppressor.isAvailable()) return;
        NoiseSuppressor suppressor = NoiseSuppressor.create(record.getAudioSessionId());
        if (suppressor != null) suppressor.setEnabled(true);
    }

    /** Whether Android keeps the sound for itself or for another app. */
    static boolean isSilenced(AudioRecord record) {
        if (Build.VERSION.SDK_INT < 29) return false;
        AudioRecordingConfiguration now = record.getActiveRecordingConfiguration();
        return now != null && now.isClientSilenced();
    }

    private final class Line extends Thread {
        private final AudioRecord record;
        private final Hearing mine = hearing;
        private volatile boolean open = true;

        Line(AudioRecord record) {
            super("microphone");
            this.record = record;
        }

        @Override
        public void run() {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO);
            short[][] kept = new short[KEPT][];
            Recording recording = null;
            int length = 0;
            boolean broken = false;
            boolean silenced = false;
            for (int n = 0; open; n++) {
                short[] frame = new short[Hearing.FRAME];
                if (!fill(frame)) {
                    broken = open;
                    break;
                }
                kept[n % KEPT] = frame;
                if (n % LOOK == LOOK - 1 && isSilenced(record) != silenced) {
                    silenced = !silenced;
                    silenced(silenced);
                }
                float[] playing = voice.playing((long) n * Hearing.FRAME_MILLIS);
                Hearing.Event event = mine.frame(frame, playing);
                if (event == Hearing.Event.STARTED) {
                    recording = new Recording();
                    int first = Math.max(0, n - Math.min(mine.onset(), KEPT - 1));
                    for (int i = first; i <= n; i++) recording.add(kept[i % KEPT]);
                    length = n - first;
                    started(recording, playing != null);
                } else if (recording != null) {
                    recording.add(frame);
                    length++;
                }
                if (event != Hearing.Event.ENDED && event != Hearing.Event.REJECTED) continue;
                if (recording != null) recording.end();
                recording = null;
                stopped(event == Hearing.Event.REJECTED, length * Hearing.FRAME_MILLIS);
            }
            if (recording != null) recording.end();
            record.release();
            if (broken) broken();
        }

        private boolean fill(short[] frame) {
            int filled = 0;
            while (filled < frame.length && open) {
                int count = record.read(frame, filled, frame.length - filled);
                if (count <= 0) return false;
                filled += count;
            }
            return open;
        }

        private void started(final Recording recording, final boolean overVoice) {
            main.post(new Runnable() {
                @Override
                public void run() {
                    if (open) listener.onStarted(recording, overVoice);
                }
            });
        }

        private void stopped(final boolean rejected, final int millis) {
            main.post(new Runnable() {
                @Override
                public void run() {
                    if (!open) return;
                    if (rejected) listener.onRejected();
                    else listener.onEnded(millis);
                }
            });
        }

        private void silenced(final boolean now) {
            main.post(new Runnable() {
                @Override
                public void run() {
                    if (open) listener.onSilenced(now);
                }
            });
        }

        private void broken() {
            main.post(new Runnable() {
                @Override
                public void run() {
                    if (line != Line.this) return;
                    close();
                    listener.onBroken();
                }
            });
        }
    }
}
