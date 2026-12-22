package app.auracall.core;

/** Changes how many numbers per second a sound has. It takes the sound in pieces. */
public final class Resampler {
    private final double step;
    private double at;
    private short before;

    public Resampler(int from, int to) {
        step = from / (double) to;
    }

    public short[] next(short[] sound) {
        if (step == 1 || sound.length == 0) return sound;
        // Position 0 is the last number of the piece before this one.
        int count = at >= sound.length ? 0 : (int) Math.ceil((sound.length - at) / step);
        short[] out = new short[count];
        for (int i = 0; i < count; i++) {
            int left = (int) at;
            double part = at - left;
            int a = left == 0 ? before : sound[left - 1];
            out[i] = (short) Math.round(a + (sound[left] - a) * part);
            at += step;
        }
        at -= sound.length;
        before = sound[sound.length - 1];
        return out;
    }
}
