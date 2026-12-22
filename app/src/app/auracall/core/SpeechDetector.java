package app.auracall.core;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Tells speech from other sound, on the phone itself. This is the 16 kHz
 * network of Silero VAD, which is under the MIT licence, worked out in plain
 * Java. Give it one frame after another.
 */
public final class SpeechDetector {
    public static final int FRAME = 512;
    private static final int BEFORE = 64;
    private static final int SIZE = 256;
    private static final int STEP = 128;
    private static final int TIMES = 4;
    private static final int BINS = SIZE / 2 + 1;
    private static final int MEMORY = 128;

    private final float[] basis;
    private final Layer[] layers;
    private final float[] inWeights;
    private final float[] keepWeights;
    private final float[] gateBias;
    private final float[] outWeights;
    private final float outBias;

    private final float[] sound = new float[BEFORE + FRAME + 64];
    private final float[] spectrum = new float[BINS * TIMES];
    private float[] hidden = new float[MEMORY];
    private final float[] cell = new float[MEMORY];

    /** One convolution of width three, followed by dropping what is below zero. */
    private static final class Layer {
        final int in;
        final int out;
        final int stride;
        final float[] weights;
        final float[] bias;

        Layer(Numbers from, int in, int out, int stride) {
            this.in = in;
            this.out = out;
            this.stride = stride;
            weights = from.next(out * in * 3);
            bias = from.next(out);
        }

        float[] run(float[] x, int times) {
            int after = (times + stride - 1) / stride;
            float[] y = new float[out * after];
            for (int o = 0; o < out; o++) {
                for (int t = 0; t < after; t++) {
                    float sum = bias[o];
                    int w = o * in * 3;
                    int at = t * stride - 1;
                    for (int k = 0; k < 3; k++) {
                        if (at + k < 0 || at + k >= times) continue;
                        for (int i = 0; i < in; i++) sum += weights[w + i * 3 + k] * x[i * times + at + k];
                    }
                    y[o * after + t] = sum > 0 ? sum : 0;
                }
            }
            return y;
        }
    }

    /** Reads the weights: for each block a scale and then whole numbers of two bytes. */
    private static final class Numbers {
        private final ByteBuffer data;

        Numbers(byte[] file) {
            data = ByteBuffer.wrap(file).order(ByteOrder.LITTLE_ENDIAN);
        }

        float[] next(int count) {
            float scale = data.getFloat();
            float[] values = new float[count];
            for (int i = 0; i < count; i++) values[i] = data.getShort() * scale;
            return values;
        }
    }

    public SpeechDetector(byte[] weights) throws IOException {
        try {
            Numbers from = new Numbers(weights);
            basis = from.next(2 * BINS * SIZE);
            layers = new Layer[] {new Layer(from, BINS, 128, 1), new Layer(from, 128, 64, 2), new Layer(from, 64, 64, 2),
                    new Layer(from, 64, 128, 1)};
            inWeights = from.next(4 * MEMORY * MEMORY);
            keepWeights = from.next(4 * MEMORY * MEMORY);
            gateBias = from.next(4 * MEMORY);
            outWeights = from.next(MEMORY);
            outBias = from.next(1)[0];
        } catch (java.nio.BufferUnderflowException tooShort) {
            throw new IOException("The speech detector's file is damaged");
        }
    }

    /** How sure it is that this frame holds speech, from 0 to 1. */
    public float next(short[] frame) {
        System.arraycopy(sound, FRAME, sound, 0, BEFORE);
        for (int i = 0; i < FRAME; i++) sound[BEFORE + i] = frame[i] / 32768f;
        int end = BEFORE + FRAME;
        for (int i = 0; i < 64; i++) sound[end + i] = sound[end - 2 - i];

        for (int t = 0; t < TIMES; t++) {
            int from = t * STEP;
            for (int bin = 0; bin < BINS; bin++) {
                float real = 0;
                float other = 0;
                int a = bin * SIZE;
                int b = (bin + BINS) * SIZE;
                for (int i = 0; i < SIZE; i++) {
                    float s = sound[from + i];
                    real += basis[a + i] * s;
                    other += basis[b + i] * s;
                }
                spectrum[bin * TIMES + t] = (float) Math.sqrt(real * real + other * other);
            }
        }
        float[] x = spectrum;
        int times = TIMES;
        for (Layer layer : layers) {
            x = layer.run(x, times);
            times = (times + layer.stride - 1) / layer.stride;
        }
        remember(x);
        float sum = outBias;
        for (int i = 0; i < MEMORY; i++) if (hidden[i] > 0) sum += outWeights[i] * hidden[i];
        return squash(sum);
    }

    /** The memory cell that carries what was heard from frame to frame. */
    private void remember(float[] x) {
        float[] gates = new float[4 * MEMORY];
        for (int g = 0; g < gates.length; g++) {
            float sum = gateBias[g];
            int row = g * MEMORY;
            for (int i = 0; i < MEMORY; i++) sum += inWeights[row + i] * x[i] + keepWeights[row + i] * hidden[i];
            gates[g] = sum;
        }
        float[] next = new float[MEMORY];
        for (int i = 0; i < MEMORY; i++) {
            float in = squash(gates[i]);
            float keep = squash(gates[MEMORY + i]);
            float fresh = (float) Math.tanh(gates[2 * MEMORY + i]);
            float out = squash(gates[3 * MEMORY + i]);
            cell[i] = keep * cell[i] + in * fresh;
            next[i] = out * (float) Math.tanh(cell[i]);
        }
        hidden = next;
    }

    private static float squash(float x) {
        return (float) (1 / (1 + Math.exp(-x)));
    }
}
