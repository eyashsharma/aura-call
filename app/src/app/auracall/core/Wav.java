package app.auracall.core;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** Writes and reads a sound file with one channel and 16 bits per sample. */
public final class Wav {
    private static final int HEAD = 44;

    private Wav() {}

    public static void write(File file, short[] sound, int rate) throws IOException {
        int size = sound.length * 2;
        ByteBuffer out = ByteBuffer.allocate(HEAD + size).order(ByteOrder.LITTLE_ENDIAN);
        out.put(ascii("RIFF")).putInt(36 + size).put(ascii("WAVEfmt ")).putInt(16);
        out.putShort((short) 1).putShort((short) 1).putInt(rate).putInt(rate * 2).putShort((short) 2).putShort((short) 16);
        out.put(ascii("data")).putInt(size);
        out.asShortBuffer().put(sound);
        Files.write(file.toPath(), out.array());
    }

    /** Reads what write has written. */
    public static short[] read(File file) throws IOException {
        byte[] bytes = Files.readAllBytes(file.toPath());
        if (bytes.length <= HEAD) throw new IOException("There is no sound in " + file.getName());
        short[] sound = new short[(bytes.length - HEAD) / 2];
        ByteBuffer.wrap(bytes, HEAD, sound.length * 2).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(sound);
        return sound;
    }

    public static int rate(File file) throws IOException {
        byte[] bytes = Files.readAllBytes(file.toPath());
        if (bytes.length <= HEAD) throw new IOException("There is no sound in " + file.getName());
        return ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).getInt(24);
    }

    private static byte[] ascii(String text) {
        return text.getBytes(StandardCharsets.US_ASCII);
    }
}
