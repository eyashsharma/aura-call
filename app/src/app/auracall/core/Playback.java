package app.auracall.core;

/**
 * Knows how loud the voice has just been that comes out of the phone, so that
 * Hearing can tell its echo from a person. Safe to use from several threads.
 */
public final class Playback {
    /** An echo can reach the microphone this much later: the phone's own delay and the room. */
    private static final int WINDOW = 12;
    private static final long STILL_MILLIS = 320;
    private static final int KEPT = 1024;

    private final int rate;
    private final int block;
    private final Bands bands;
    private final float[][] loud = new float[KEPT][Bands.COUNT];
    private final short[] open;
    private int filled;
    private long blocks;
    private long lastHead = -1;
    private long movedAt;

    public Playback(int rate) {
        this.rate = rate;
        block = rate * Hearing.FRAME / Hearing.RATE;
        bands = new Bands(rate);
        open = new short[block];
    }

    public int rate() {
        return rate;
    }

    /** Starts over, after the loudspeaker has thrown away what it still had. */
    public synchronized void clear() {
        filled = 0;
        blocks = 0;
        lastHead = -1;
    }

    /** Adds sound in the order in which it is handed to the loudspeaker. */
    public synchronized void add(short[] sound, int from, int count) {
        while (count > 0) {
            int part = Math.min(count, block - filled);
            System.arraycopy(sound, from, open, filled, part);
            filled += part;
            from += part;
            count -= part;
            if (filled < block) return;
            bands.measure(open, 0, block, loud[(int) (blocks % KEPT)]);
            blocks++;
            filled = 0;
        }
    }

    /**
     * The loudest that each part of the range has been lately, or null when nothing plays.
     *
     * @param head how many samples have come out of the loudspeaker so far
     * @param now the time in milliseconds
     */
    public synchronized float[] lately(long head, long now) {
        if (head != lastHead) {
            lastHead = head;
            movedAt = now;
        }
        if (head <= 0 || now - movedAt > STILL_MILLIS) return null;
        float[] most = new float[Bands.COUNT];
        java.util.Arrays.fill(most, Bands.SILENT);
        long last = Math.min(blocks - 1, head / block + 1);
        for (long i = Math.max(Math.max(0, blocks - KEPT), last - WINDOW); i <= last; i++) {
            float[] one = loud[(int) (i % KEPT)];
            for (int band = 0; band < most.length; band++) most[band] = Math.max(most[band], one[band]);
        }
        return most;
    }
}
