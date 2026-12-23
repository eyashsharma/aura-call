package app.auracall.engine;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import app.auracall.core.Pauses;
import app.auracall.core.Playback;
import app.auracall.core.Resampler;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * Speaks sentences one after another. It can stop at once in the middle of a
 * word, go on from there, and tell how far it got. Use it on the main thread.
 */
final class Speaker implements Microphone.Voice {
    /** Hears from the speaker on the main thread. */
    interface Listener {
        /** The voice cannot be used. */
        void onVoiceProblem(String problem);

        /** The first sound of an answer comes out. */
        void onSounding();

        /** Everything has been said. */
        void onSpoken();
    }

    private static final int RATE = 24000;
    private static final int STEP = RATE / 50;
    /** How long it usually takes to say one letter, for a sentence whose sound is not complete yet. */
    private static final int SAMPLES_PER_LETTER = RATE / 14;

    /** How loud Claude goes on while it is not clear who talks, and the same in decibels. */
    private static final float SOFT = 0.2f;
    private static final float SOFT_DECIBELS = 14;

    /** Sentences that wait go to the voice as one text, up to this many letters. */
    private static final int LONG_TEXT = 220;
    /** This much sound of a sentence has to be there before it begins. It doubles when that was not enough. */
    private static final int LEAST_LEAD = RATE * 3 / 10;
    private static final int MOST_LEAD = RATE * 3 / 2;
    /** A silence that people notice. */
    private static final long GAP_MILLIS = 300;

    /** What the connection or the phone needed in the last call. */
    private static volatile int learnedLead = LEAST_LEAD;

    private static final class Part {
        final String id;
        String text;
        final Deque<short[]> sound = new ArrayDeque<short[]>();
        final Pauses pauses = new Pauses(RATE);
        Resampler resampler;
        boolean sent;
        boolean whole;
        /** Where it begins and ends in what the loudspeaker gets, once that is known. */
        long from = -1;
        long to;
        long samples;

        Part(String id, String text) {
            this.id = id;
            this.text = text;
        }
    }

    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Playback playback = new Playback(RATE);
    private final AudioTrack track;
    private final Object lock = new Object();

    // Guarded by lock.
    private final List<Part> parts = new ArrayList<Part>();
    private final StringBuilder said = new StringBuilder();
    private short[] open = new short[0];
    private int openAt;
    private long written;
    private boolean held;
    private boolean soft;
    private int lead = learnedLead;
    /** Since when the loudspeaker waits for the voice, or 0. */
    private long waitsSince;
    private boolean waitsInside;
    private int gaps;
    private long gapMillis;
    private long letters;
    private long letterSamples;
    private boolean sounding;
    private boolean closed;

    // Main thread only.
    private VoiceSource source;
    private boolean ready;
    private int counter;

    Speaker(VoiceSource source, Listener listener) {
        this.source = source;
        this.listener = listener;
        int size = Math.max(RATE / 5 * 2, AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT));
        track = new AudioTrack.Builder().setAudioAttributes(Sound.callAttributes())
                .setAudioFormat(new AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setTransferMode(AudioTrack.MODE_STREAM).setBufferSizeInBytes(size).build();
        source.start(new Sink(source));
        Thread thread = new Thread("speaker") {
            @Override
            public void run() {
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_AUDIO);
                play();
            }
        };
        thread.start();
    }

    // ---- What Talk uses ----

    void say(String sentence) {
        Part part = new Part(String.valueOf(++counter), sentence);
        synchronized (lock) {
            parts.add(part);
            lock.notifyAll();
        }
        if (ready) send();
    }

    /** Says something whose sound is there already. */
    void say(String sentence, short[] sound, int rate) {
        Part part = new Part(String.valueOf(++counter), sentence);
        part.sent = true;
        synchronized (lock) {
            parts.add(part);
        }
        take(part.id, sound, rate);
        finish(part.id);
    }

    /** For the test report: how the voice did in this call. */
    String report() {
        synchronized (lock) {
            if (letterSamples == 0) return "";
            return "Voice: " + letters * RATE / letterSamples + " letters a second, " + gaps + " gaps"
                    + (gaps == 0 ? "" : " of " + gapMillis / gaps + " ms");
        }
    }

    /** True while something is still to be said. */
    boolean isBusy() {
        synchronized (lock) {
            return !parts.isEmpty();
        }
    }

    /** Falls silent at once, and stays so until goOn or drop. */
    void pause() {
        synchronized (lock) {
            held = true;
            if (track.getPlayState() == AudioTrack.PLAYSTATE_PLAYING) track.pause();
        }
    }

    void goOn() {
        synchronized (lock) {
            held = false;
            soften(false);
            lock.notifyAll();
        }
    }

    /** Goes on more quietly, or as loud as before. */
    void soften(boolean on) {
        synchronized (lock) {
            if (soft == on) return;
            soft = on;
            track.setVolume(on ? SOFT : 1);
        }
    }

    /** The words that the person has heard of the answer so far. */
    String heard() {
        synchronized (lock) {
            StringBuilder heard = new StringBuilder(said);
            long head = head();
            for (Part part : parts) {
                if (part.from < 0 || head <= part.from) break;
                long all = part.whole ? part.samples : Math.max(part.samples, (long) part.text.length() * SAMPLES_PER_LETTER);
                add(heard, begin(part.text, (head - part.from) / (double) Math.max(1, all)));
            }
            return heard.toString();
        }
    }

    /** Forgets the rest of the answer. Returns the words that the person has heard of it. */
    String drop() {
        String heard;
        synchronized (lock) {
            heard = heard();
            parts.clear();
            track.pause();
            track.flush();
            playback.clear();
            open = new short[0];
            openAt = 0;
            written = 0;
            held = false;
            soften(false);
            waitsSince = 0;
            fresh();
        }
        source.stop();
        return heard;
    }

    void close() {
        synchronized (lock) {
            closed = true;
            learnedLead = gaps > 0 ? lead : Math.max(LEAST_LEAD, lead * 2 / 3);
            parts.clear();
            lock.notifyAll();
        }
        source.close();
    }

    @Override
    public float[] playing(long now) {
        synchronized (lock) {
            float[] loud = closed ? null : playback.lately(head(), now);
            if (loud != null && soft) for (int i = 0; i < loud.length; i++) loud[i] -= SOFT_DECIBELS;
            return loud;
        }
    }

    // ---- From the voice ----

    private void send() {
        List<Part> next = new ArrayList<Part>();
        boolean one = source.likesLongTexts();
        synchronized (lock) {
            for (int i = 0; i < parts.size(); i++) {
                Part part = parts.get(i);
                if (part.sent) {
                    // The voice is busy. What comes meanwhile goes to it together.
                    if (one && !part.whole) break;
                    continue;
                }
                while (one && i + 1 < parts.size() && part.text.length() + parts.get(i + 1).text.length() < LONG_TEXT) {
                    part.text += " " + parts.remove(i + 1).text;
                }
                part.sent = true;
                next.add(part);
                if (one) break;
            }
        }
        for (Part part : next) source.say(part.id, part.text);
    }

    private final class Sink implements VoiceSource.Sink {
        private final VoiceSource from;

        Sink(VoiceSource from) {
            this.from = from;
        }

        @Override
        public void onReady(final String problem) {
            main.post(new Runnable() {
                @Override
                public void run() {
                    if (source != from) return;
                    if (problem.isEmpty()) {
                        ready = true;
                        send();
                    } else if (!change()) {
                        listener.onVoiceProblem(problem);
                    }
                }
            });
        }

        @Override
        public void onSound(String id, short[] sound, int rate) {
            take(id, sound, rate);
        }

        @Override
        public void onWhole(String id) {
            finish(id);
            main.post(new Runnable() {
                @Override
                public void run() {
                    if (source == from && ready) send();
                }
            });
        }

        @Override
        public void onFailed(final String id) {
            main.post(new Runnable() {
                @Override
                public void run() {
                    synchronized (lock) {
                        Part part = find(id);
                        if (part == null || part.whole) return;
                    }
                    if (source != from || !change()) onWhole(id);
                }
            });
        }
    }

    /** Has another voice say what this one has not begun yet. Returns false when there is none. */
    private boolean change() {
        VoiceSource next = source.other();
        if (next == null) return false;
        synchronized (lock) {
            for (Part part : parts) {
                if (part.samples > 0) part.whole = true;
                else if (!part.whole) part.sent = false;
            }
        }
        if (next == source) {
            send();
            return true;
        }
        source.close();
        source = next;
        ready = false;
        next.start(new Sink(next));
        return true;
    }

    private void take(String id, short[] sound, int rate) {
        synchronized (lock) {
            Part part = find(id);
            if (part == null) return;
            if (part.resampler == null) part.resampler = new Resampler(rate, RATE);
            short[] fit = part.pauses.next(part.resampler.next(sound));
            part.samples += fit.length;
            if (fit.length > 0) part.sound.add(fit);
            lock.notifyAll();
        }
    }

    private void finish(String id) {
        synchronized (lock) {
            Part part = find(id);
            if (part != null) part.whole = true;
            lock.notifyAll();
        }
    }

    private Part find(String id) {
        for (Part part : parts) if (part.id.equals(id)) return part;
        return null;
    }

    // ---- To the loudspeaker, on a thread of its own ----

    private void play() {
        try {
            synchronized (lock) {
                while (!closed) {
                    finishParts();
                    // The wait lets go of the lock, so a pause never has to wait for the sound.
                    if (held || !write()) lock.wait(held || parts.isEmpty() ? 1000 : 10);
                }
            }
        } catch (InterruptedException stopped) {
            // Nobody does that.
        } catch (IllegalStateException broken) {
            Brain.LOG.add("The loudspeaker stopped working: " + broken.getMessage());
            main.post(new Runnable() {
                @Override
                public void run() {
                    listener.onVoiceProblem("The phone's loudspeaker stopped working. End the call and try again.");
                }
            });
        }
        track.release();
    }

    /** Hands over one short piece. Returns false when there is none or the loudspeaker has enough. */
    private boolean write() {
        if (openAt >= open.length) {
            open = next();
            openAt = 0;
            if (open.length == 0) return false;
        }
        int count = track.write(open, openAt, Math.min(STEP, open.length - openAt), AudioTrack.WRITE_NON_BLOCKING);
        if (count < 0) throw new IllegalStateException("error " + count);
        playback.add(open, openAt, count);
        openAt += count;
        written += count;
        if (track.getPlayState() != AudioTrack.PLAYSTATE_PLAYING) track.play();
        return count > 0;
    }

    private short[] next() {
        boolean empty = head() >= written;
        for (Part part : parts) {
            if (empty && !part.whole && waiting(part) < lead) {
                waits(part);
                break;
            }
            if (!part.sound.isEmpty()) goesOn();
            if (part.from < 0 && !part.sound.isEmpty()) part.from = written;
            if (!part.sound.isEmpty()) {
                short[] sound = part.sound.poll();
                part.to = written + sound.length;
                return sound;
            }
            if (!part.whole) break;
        }
        // Android plays the end of a sound only when more follows, so silence goes behind it.
        return !parts.isEmpty() && parts.get(0).from >= 0 && head() < parts.get(0).to ? new short[STEP] : new short[0];
    }

    private static int waiting(Part part) {
        int count = 0;
        for (short[] sound : part.sound) count += sound.length;
        return count;
    }

    /** The loudspeaker has nothing to play. One longer wait is better than a stop after each word. */
    private void waits(Part part) {
        if (waitsSince != 0 || !sounding) return;
        waitsSince = SystemClock.elapsedRealtime();
        waitsInside = part.from >= 0;
        if (waitsInside) lead = Math.min(MOST_LEAD, lead * 2);
    }

    private void goesOn() {
        if (waitsSince == 0) return;
        long millis = SystemClock.elapsedRealtime() - waitsSince;
        waitsSince = 0;
        if (!waitsInside && millis < GAP_MILLIS) return;
        gaps++;
        gapMillis += millis;
    }

    private void finishParts() {
        if (parts.isEmpty()) return;
        long head = head();
        if (!sounding && parts.get(0).from >= 0 && head > parts.get(0).from) {
            sounding = true;
            main.post(new Runnable() {
                @Override
                public void run() {
                    if (isSounding()) listener.onSounding();
                }
            });
        }
        while (!parts.isEmpty()) {
            Part part = parts.get(0);
            if (!part.whole || !part.sound.isEmpty() || head < part.to) return;
            add(said, part.text);
            letters += part.text.length();
            letterSamples += part.samples;
            parts.remove(0);
        }
        main.post(new Runnable() {
            @Override
            public void run() {
                if (!isBusy()) listener.onSpoken();
            }
        });
    }

    private boolean isSounding() {
        synchronized (lock) {
            return sounding && !closed;
        }
    }

    /** The next sentence begins a new answer. */
    void begin() {
        synchronized (lock) {
            fresh();
        }
    }

    private void fresh() {
        waitsSince = 0;
        said.setLength(0);
        sounding = false;
    }

    private long head() {
        return track.getPlaybackHeadPosition() & 0xffffffffL;
    }

    private static void add(StringBuilder into, String words) {
        if (words.isEmpty()) return;
        if (into.length() > 0) into.append(' ');
        into.append(words);
    }

    /** The first words of a sentence, up to about this share of it. */
    private static String begin(String text, double share) {
        if (share >= 1) return text;
        int end = text.lastIndexOf(' ', (int) (text.length() * share));
        return end <= 0 ? "" : text.substring(0, end);
    }
}
