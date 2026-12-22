package app.auracall;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.PublicKey;
import java.security.Signature;
import java.util.Base64;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * An update: one line of text, one line with a signature, then a zip with
 * engine.dex, a ui folder and a file named build that holds its number. Nothing
 * in it is used before the signature is checked.
 */
public final class UpdateFile {
    public static final String HEADER = "AURA-CALL-UPDATE";
    private static final int LIMIT = 40 << 20;

    private final byte[] zip;
    public final long build;

    private UpdateFile(byte[] zip) throws IOException {
        this.zip = zip;
        byte[] number = entry("build");
        if (number == null || entry("engine.dex") == null) throw new IOException("The update file is not complete");
        try {
            build = Long.parseLong(new String(number, StandardCharsets.US_ASCII).trim());
        } catch (NumberFormatException wrong) {
            throw new IOException("The update file is not complete");
        }
    }

    /** Opens an update, or throws when it was not signed with the key that signed this app. */
    public static UpdateFile open(byte[] file, PublicKey key) throws IOException {
        int first = lineEnd(file, 0);
        int second = first < 0 ? -1 : lineEnd(file, first + 1);
        if (second < 0 || !new String(file, 0, first, StandardCharsets.US_ASCII).equals(HEADER)) {
            throw new IOException("This is not an Aura Call update file");
        }
        byte[] zip = new byte[file.length - second - 1];
        System.arraycopy(file, second + 1, zip, 0, zip.length);
        try {
            byte[] mark = Base64.getDecoder().decode(new String(file, first + 1, second - first - 1, StandardCharsets.US_ASCII));
            Signature check = Signature.getInstance("SHA256withRSA");
            check.initVerify(key);
            // The header is signed too, so the same key cannot be tricked with other signed data.
            check.update(HEADER.getBytes(StandardCharsets.US_ASCII));
            check.update(zip);
            if (!check.verify(mark)) throw new IOException("This update is not signed with this app's key");
        } catch (GeneralSecurityException wrong) {
            throw new IOException("This update is not signed with this app's key");
        } catch (IllegalArgumentException wrong) {
            throw new IOException("This update is not signed with this app's key");
        }
        return new UpdateFile(zip);
    }

    public void unpack(File folder) throws IOException {
        ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip));
        for (ZipEntry entry; (entry = in.getNextEntry()) != null; ) {
            if (entry.isDirectory()) continue;
            if (!entry.getName().matches("[A-Za-z0-9_-]+(\\.[A-Za-z0-9]+)?(/[A-Za-z0-9_-]+(\\.[A-Za-z0-9]+)*)?")) {
                throw new IOException("Unexpected name in the update file");
            }
            File to = new File(folder, entry.getName());
            to.getParentFile().mkdirs();
            FileOutputStream out = new FileOutputStream(to);
            try {
                out.write(read(in));
            } finally {
                out.close();
            }
        }
    }

    private byte[] entry(String name) throws IOException {
        ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip));
        for (ZipEntry entry; (entry = in.getNextEntry()) != null; ) if (entry.getName().equals(name)) return read(in);
        return null;
    }

    /** Reads a stream to its end, and refuses one that is far too big to be an update. */
    public static byte[] read(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[1 << 16];
        for (int n; (n = in.read(buffer)) > 0; ) {
            out.write(buffer, 0, n);
            if (out.size() > LIMIT) throw new IOException("The file is too big");
        }
        return out.toByteArray();
    }

    private static int lineEnd(byte[] file, int from) {
        for (int i = from; i < file.length && i < from + 2048; i++) if (file[i] == '\n') return i;
        return -1;
    }
}
