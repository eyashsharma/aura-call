package app.auracall.core;

/** How loud a short piece of sound is in each of ten parts of the range that speech uses. */
final class Bands {
    static final int COUNT = 10;
    private static final double[] EDGES = {200, 350, 550, 800, 1150, 1600, 2200, 3000, 4000, 5200, 6800};
    static final float SILENT = -100;
    private static final int SIZE = 1024;

    private final int[] edges = new int[COUNT + 1];
    private final float[] re = new float[SIZE];
    private final float[] im = new float[SIZE];
    private final float[] cos = new float[SIZE / 2];
    private final float[] sin = new float[SIZE / 2];

    Bands(int rate) {
        for (int i = 0; i <= COUNT; i++) edges[i] = Math.min(SIZE / 2, (int) Math.round(EDGES[i] * SIZE / rate));
        for (int i = 0; i < SIZE / 2; i++) {
            cos[i] = (float) Math.cos(2 * Math.PI * i / SIZE);
            sin[i] = (float) Math.sin(2 * Math.PI * i / SIZE);
        }
    }

    /** Fills in decibels, where 0 is as loud as the numbers can get. */
    void measure(short[] sound, int from, int count, float[] into) {
        for (int i = 0; i < SIZE; i++) {
            double window = i < count ? 0.5 - 0.5 * Math.cos(2 * Math.PI * (i + 0.5) / count) : 0;
            re[Integer.reverse(i) >>> 22] = i < count ? (float) (sound[from + i] / 32768.0 * window) : 0;
            im[i] = 0;
        }
        for (int half = 1; half < SIZE; half *= 2) {
            int skip = SIZE / 2 / half;
            for (int start = 0; start < SIZE; start += 2 * half) {
                for (int k = 0; k < half; k++) {
                    int a = start + k;
                    int b = a + half;
                    float c = cos[k * skip];
                    float s = sin[k * skip];
                    float r = re[b] * c + im[b] * s;
                    float q = im[b] * c - re[b] * s;
                    re[b] = re[a] - r;
                    im[b] = im[a] - q;
                    re[a] += r;
                    im[a] += q;
                }
            }
        }
        for (int band = 0; band < COUNT; band++) {
            double power = 0;
            for (int i = edges[band]; i < edges[band + 1]; i++) power += re[i] * re[i] + im[i] * im[i];
            power /= (double) count * count / 16;
            into[band] = power <= 1e-10 ? SILENT : (float) (10 * Math.log10(power));
        }
    }
}
