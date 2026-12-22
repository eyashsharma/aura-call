package app.auracall.core;

import java.io.DataInputStream;
import java.io.EOFException;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Collections;

/**
 * Makes speech on this phone: the running voice program with its model loaded.
 * It makes one sentence at a time, and only one thread may ask it.
 */
public final class VoiceMaker {
    /** Percent of the voice's own pace, which is that of someone who reads out loud. */
    private static final int PACE = 123;
    private static final int LOAD_SECONDS = 60;
    private static final int SENTENCE_SECONDS = 30;
    private static final int MOST_SECONDS = 120;

    public final int rate;
    private final Process process;
    private final DataInputStream in;
    private final OutputStream out;

    /** Starts the program and waits until it can speak. */
    VoiceMaker(Linux linux, String folder, int speaker, String language, int threads) throws IOException {
        ProcessBuilder builder = linux.command(Collections.<String, String>emptyMap(), folder + "/voice", "speak",
                folder, String.valueOf(speaker), language, String.valueOf(threads));
        builder.redirectError(new File("/dev/null"));
        process = builder.start();
        in = new DataInputStream(new java.io.BufferedInputStream(process.getInputStream(), 1 << 16));
        out = process.getOutputStream();
        rate = number(LOAD_SECONDS);
        if (rate < 8000 || rate > 48000) {
            close();
            throw new IOException("The voice program gave an unexpected answer");
        }
    }

    /** Returns the sound of one sentence, at the pace of a person who talks. */
    public short[] make(String sentence) throws IOException {
        out.write((PACE * Tone.of(sentence).pace / 100 + "\t" + sentence.replaceAll("\\s+", " ").trim() + "\n").getBytes(StandardCharsets.UTF_8));
        out.flush();
        int count = number(SENTENCE_SECONDS);
        if (count < 0) throw new IOException("The voice program could not say a sentence");
        if (count > rate * MOST_SECONDS) {
            close();
            throw new IOException("The voice program gave an unexpected answer");
        }
        byte[] bytes = new byte[count * 2];
        in.readFully(bytes);
        short[] sound = new short[count];
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(sound);
        return sound;
    }

    /** May be called from any thread. A sentence under way then fails. */
    public void close() {
        process.destroyForcibly();
    }

    private int number(int seconds) throws IOException {
        Thread watchdog = Linux.after(seconds, new Runnable() {
            @Override
            public void run() {
                close();
            }
        });
        try {
            return Integer.reverseBytes(in.readInt());
        } catch (EOFException ended) {
            close();
            throw new IOException("The voice program stopped", ended);
        } finally {
            watchdog.interrupt();
        }
    }
}
