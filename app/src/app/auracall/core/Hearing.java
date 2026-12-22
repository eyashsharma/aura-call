package app.auracall.core;

import java.io.IOException;

/**
 * Listens to the open microphone and finds where the person starts and stops
 * talking, also while Claude's voice comes out of the loudspeaker, which goes on
 * until there are words. It learns how
 * loud that voice comes back into the microphone, and takes for a person only
 * what is clearly louder than that. The person is close to the phone, so quieter
 * talk around them neither starts a turn nor keeps it going. Safe to use from
 * several threads.
 */
public final class Hearing {
    public static final int RATE = 16000;
    public static final int FRAME = SpeechDetector.FRAME;
    public static final int FRAME_MILLIS = 32;

    public enum Event {
        NOTHING,
        /** Someone seems to talk. */
        STARTED,
        /** It was Claude's own voice after all. */
        REJECTED,
        /** They have been quiet long enough to be done. */
        ENDED
    }

    private static final float SPEECH = 0.5f;
    private static final float NO_SPEECH = 0.35f;
    /** Quiet frames that end a turn: about 0.7 seconds. */
    private static final int GAP = 22;
    private static final int LONGEST = 45 * 1000 / FRAME_MILLIS;
    /** Louder than the echo by this many decibels, in this many parts of the range. */
    private static final float ABOVE_ECHO = 10;
    private static final float ABOVE_NOISE = 6;
    private static final int PARTS = 3;
    private static final float CLEARLY_ABOVE_ECHO = 16;
    /** By this frame there has to be more of it than the beginning. */
    private static final int CHECK = 16;
    /** An echo is no louder than this at first, until the phone has been heard. */
    private static final float FIRST_GUESS = -14;
    private static final int LEARNED = 60;

    /** Within a turn, talk that is this much quieter than the person counts as silence. */
    private static final float OTHERS = 9;
    /** It counts a little less, because it can also be the end of a sentence. */
    private static final float SOFT_FRAME = 0.75f;
    /** Claude's own voice counts as silence too, but it can cover a soft word. */
    private static final float OWN_FRAME = 0.5f;
    /** How much quieter than before the person may begin, in silence and over Claude's voice. */
    private static final float SOFTER = 14;
    private static final float SOFTER_OVER_CLAUDE = 9;
    /** Decibels per frame by which someone who goes on talking softly is let in after all. */
    private static final float GIVE_WAY = 0.015f;
    /** What was only background has to be passed by this much, and is forgotten by this much per frame. */
    private static final float ABOVE_BACKGROUND = 2;
    private static final float FORGET = 0.05f;
    private static final float UNKNOWN = -200;

    private final SpeechDetector detector;
    private final Bands bands = new Bands(RATE);
    private final float[] level = new float[Bands.COUNT];
    private final float[] noise = new float[Bands.COUNT];
    private final float[] echo = new float[Bands.COUNT];
    private final float[] raised = new float[Bands.COUNT];
    private final boolean[] recent = new boolean[8];
    private int frames;
    private int lessons;

    private boolean talking;
    private boolean overClaude;
    private boolean clear;
    private float clearest;
    private int since;
    private float quiet;
    private int more;
    private int onset;

    /** Decibels over the whole range: this moment, the voice in this turn or the last and its loudest, the person as a rule, and the background. */
    private float loud = Bands.SILENT;
    private float turnLevel = UNKNOWN;
    private float turnPeak = UNKNOWN;
    private float person = UNKNOWN;
    private float background = UNKNOWN;
    private boolean ending;

    /** @param learned what learned() gave after an earlier call on the same loudspeaker, or an empty string */
    public Hearing(byte[] weights, String learned) throws IOException {
        detector = new SpeechDetector(weights);
        java.util.Arrays.fill(noise, -60);
        java.util.Arrays.fill(echo, FIRST_GUESS);
        String[] parts = learned.split(" ");
        if (parts.length != echo.length) return;
        try {
            for (int i = 0; i < echo.length; i++) echo[i] = Math.max(-80, Math.min(20, Integer.parseInt(parts[i])));
            lessons = LEARNED;
        } catch (NumberFormatException damaged) {
            java.util.Arrays.fill(echo, FIRST_GUESS);
        }
    }

    /** How loud Claude's voice comes back, to start the next call with. Empty when it is not known yet. */
    public synchronized String learned() {
        if (lessons < LEARNED) return "";
        StringBuilder text = new StringBuilder();
        for (float value : echo) text.append(text.length() == 0 ? "" : " ").append(Math.round(value));
        return text.toString();
    }

    /** The loudest part of the echo, in decibels against what was played. */
    public synchronized int echoLevel() {
        float most = -100;
        for (float value : echo) most = Math.max(most, value);
        return Math.round(most);
    }

    /** After STARTED: how many frames ago the first word began, with a little room before it. */
    public synchronized int onset() {
        return onset;
    }

    /**
     * Takes the next frame from the microphone.
     *
     * @param playing what Playback says about the voice that comes out of the phone, or null
     */
    public synchronized Event frame(short[] sound, float[] playing) {
        frames++;
        float speech = detector.next(sound);
        bands.measure(sound, 0, FRAME, level);
        followLoudness();
        boolean voice = speech > SPEECH && isAboveNoise();
        followNoise();
        if (talking) return goOn(speech, voice, playing);

        boolean close = voice && isClose(playing != null);
        boolean someone = playing == null ? close : close && isAboveEcho(playing);
        if (playing != null && !someone) learn(playing);
        recent[frames % recent.length] = someone;
        int hits = 0;
        int first = 0;
        for (int back = 0; back < recent.length; back++) {
            if (!recent[(frames - back + recent.length) % recent.length]) continue;
            hits++;
            first = back;
        }
        // In silence three frames are enough. Over Claude's voice it takes five of the last eight.
        if (hits < (playing == null ? 3 : 5)) return Event.NOTHING;
        talking = true;
        overClaude = playing != null;
        clear = overClaude && lessons >= LEARNED && clearest / hits >= CLEARLY_ABOVE_ECHO;
        onset = first + 12;
        since = 0;
        quiet = 0;
        more = 0;
        ending = false;
        turnLevel = overClaude ? UNKNOWN : loud;
        turnPeak = turnLevel;
        java.util.Arrays.fill(recent, false);
        clearest = 0;
        return Event.STARTED;
    }

    private Event goOn(float speech, boolean voice, float[] playing) {
        since++;
        if (ending) return stop(Event.ENDED);
        boolean theirs = playing == null || isAboveEcho(playing);
        if (voice && theirs) {
            more++;
            // It follows a louder voice at once, and a softer one slowly, by about one decibel a second.
            turnLevel = Math.max(turnLevel - 0.04f, loud);
            turnPeak = Math.max(turnPeak, turnLevel);
        }
        if (overClaude && !clear && since == CHECK && more == 0) {
            wasEcho();
            return stop(Event.REJECTED);
        }
        if (speech < NO_SPEECH || !isAboveNoise()) quiet++;
        else if (!theirs) quiet += OWN_FRAME;
        else if (loud < turnLevel - OTHERS) quiet += SOFT_FRAME;
        else quiet = 0;
        return quiet >= GAP || since >= LONGEST ? stop(Event.ENDED) : Event.NOTHING;
    }

    private Event stop(Event why) {
        talking = false;
        ending = false;
        java.util.Arrays.fill(raised, Bands.SILENT);
        return why;
    }

    /** Forgets a turn that has begun, for example because the person has muted the call. */
    public synchronized void reset() {
        stop(Event.NOTHING);
        java.util.Arrays.fill(recent, false);
        clearest = 0;
    }

    /** Ends the turn with the next frame, although there is still something to hear. */
    public synchronized void endTurn() {
        ending = talking;
    }

    /** How loud the last turn was. */
    public synchronized float turn() {
        return turnPeak;
    }

    /** A turn as loud as this was the person. */
    public synchronized void wasPerson(float peak) {
        if (peak == UNKNOWN) return;
        person = person == UNKNOWN ? peak : person + (peak - person) * (peak > person ? 0.6f : 0.3f);
    }

    /** What is heard now, or was heard last, is only the background. For a while, a person has to be louder. */
    public synchronized void wasBackground() {
        background = Math.max(background, turnLevel);
        ending = talking;
    }

    /** How loud the last turn, the person as a rule and the surroundings are, for the test report. */
    public synchronized String levels() {
        double power = 0;
        for (float value : noise) power += Math.pow(10, value / 10);
        return (turnPeak == UNKNOWN ? "" : Math.round(turnPeak) + " dB, ") + (person == UNKNOWN ? "" : "you " + Math.round(person) + " dB, ")
                + "around " + Math.round(10 * Math.log10(power)) + " dB";
    }

    private boolean isClose(boolean overVoice) {
        background = Math.max(UNKNOWN, background - FORGET);
        if (loud < background + ABOVE_BACKGROUND) return false;
        if (loud >= person - (overVoice ? SOFTER_OVER_CLAUDE : SOFTER)) return true;
        if (!overVoice) person -= GIVE_WAY;
        return false;
    }

    private void followLoudness() {
        double power = 0;
        for (float value : level) power += Math.pow(10, value / 10);
        float now = (float) (10 * Math.log10(power));
        loud = now > loud ? loud + (now - loud) * 0.6f : loud + (now - loud) * 0.3f;
    }

    /** What sounded like a person was Claude's own voice. From now on it has to be louder than that. */
    public synchronized void wasEcho() {
        for (int i = 0; i < echo.length; i++) echo[i] = Math.min(20, Math.max(echo[i], raised[i]) + 3);
    }

    private boolean isAboveNoise() {
        int parts = 0;
        for (int i = 0; i < level.length; i++) if (level[i] > noise[i] + ABOVE_NOISE) parts++;
        return parts >= PARTS;
    }

    private boolean isAboveEcho(float[] playing) {
        int parts = 0;
        float sum = 0;
        for (int i = 0; i < level.length; i++) {
            float above = level[i] - playing[i] - echo[i];
            if (above <= ABOVE_ECHO || level[i] <= noise[i] + ABOVE_NOISE) continue;
            parts++;
            sum += above;
        }
        boolean person = parts >= PARTS;
        if (person) clearest += sum / parts;
        else clearest *= 0.7f;
        if (person) for (int i = 0; i < echo.length; i++) raised[i] = Math.max(raised[i], level[i] - playing[i]);
        return person;
    }

    /** Rises fast and falls slowly, so it stays near the loudest echo that is usual. */
    private void learn(float[] playing) {
        boolean heard = false;
        for (int i = 0; i < echo.length; i++) {
            if (playing[i] < -55) continue;
            heard = true;
            float now = Math.max(level[i], noise[i]) - playing[i];
            // A fan in the room is no echo.
            if (now > echo[i] && level[i] < noise[i] + ABOVE_NOISE) continue;
            echo[i] += (now - echo[i]) * (now > echo[i] ? 0.3f : lessons < LEARNED ? 0.06f : 0.008f);
        }
        if (heard) lessons++;
    }

    private void followNoise() {
        for (int i = 0; i < noise.length; i++) {
            noise[i] = level[i] < noise[i] ? Math.max(-85, noise[i] + (level[i] - noise[i]) * 0.3f) : noise[i] + 0.04f;
        }
    }
}
