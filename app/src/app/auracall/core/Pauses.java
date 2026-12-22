package app.auracall.core;

import java.util.Arrays;

/**
 * Shortens the silence in a voice. Voices leave gaps around and inside sentences that are
 * longer than those of a person who talks. It takes the sound of one sentence in pieces.
 */
public final class Pauses {
    /** Quieter than this is silence: about -44 dB. */
    private static final int SILENCE = 200;
    private static final int BEFORE_MILLIS = 40;
    private static final int INSIDE_MILLIS = 240;

    private final int before;
    private final int inside;
    private boolean begun;
    private int silent;

    public Pauses(int rate) {
        before = rate * BEFORE_MILLIS / 1000;
        inside = rate * INSIDE_MILLIS / 1000;
    }

    public short[] next(short[] sound) {
        short[] kept = new short[sound.length];
        int count = 0;
        for (short value : sound) {
            if (Math.abs((int) value) < SILENCE) {
                if (++silent > (begun ? inside : before)) continue;
            } else {
                silent = 0;
                begun = true;
            }
            kept[count++] = value;
        }
        return count == sound.length ? sound : Arrays.copyOf(kept, count);
    }
}
