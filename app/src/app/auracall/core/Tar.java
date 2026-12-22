package app.auracall.core;

import java.io.EOFException;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermission;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * Unpacks a tar stream. Hard links become copies, because Android does not let
 * an app create hard links. Device nodes are skipped.
 */
public final class Tar {
    private Tar() {}

    /** Picks and renames entries. Return null to skip one. */
    public interface Filter {
        String map(String name);
    }

    public static void extract(InputStream in, File dest, Filter filter, Progress progress) throws IOException {
        dest.mkdirs();
        Path root = dest.toPath().toRealPath();
        byte[] header = new byte[512];
        Map<String, String> extra = new HashMap<String, String>();
        long done = 0;
        while (true) {
            if (progress != null && progress.stopped()) throw new StoppedException();
            if (!readFully(in, header)) return;
            if (isEmpty(header)) return;
            String name = extra.containsKey("path") ? extra.get("path") : name(header);
            String link = extra.containsKey("linkpath") ? extra.get("linkpath") : text(header, 157, 100);
            long size = extra.containsKey("size") ? Long.parseLong(extra.get("size")) : number(header, 124, 12);
            int mode = (int) number(header, 100, 8);
            char type = (char) header[156];
            long padding = (512 - size % 512) % 512;

            if (type == 'L' || type == 'K' || type == 'x' || type == 'g') {
                byte[] data = new byte[(int) size];
                if (!readFully(in, data)) throw new EOFException("Archive ended early");
                skip(in, padding);
                if (type == 'L') extra.put("path", text(data, 0, data.length));
                if (type == 'K') extra.put("linkpath", text(data, 0, data.length));
                if (type == 'x') readPax(data, extra);
                continue;
            }
            extra.clear();

            String mapped = filter == null ? name : filter.map(name);
            Path target = mapped == null ? null : resolve(root, mapped);
            boolean isFile = type == '0' || type == 0 || type == '7';
            if (target != null && isFile) {
                Files.deleteIfExists(target);
                OutputStream out = new FileOutputStream(target.toFile());
                try {
                    copy(in, out, size, progress, done);
                } finally {
                    out.close();
                }
                chmod(target, mode | 0600);
            } else {
                skip(in, isFile ? size : 0);
                if (target != null && type == '5') {
                    if (!target.equals(root)) {
                        if (!Files.isDirectory(target)) Files.createDirectories(target);
                        chmod(target, mode | 0700);
                    }
                } else if (target != null && type == '2') {
                    Files.deleteIfExists(target);
                    Files.createSymbolicLink(target, target.getFileSystem().getPath(link));
                } else if (target != null && type == '1') {
                    String source = filter == null ? link : filter.map(link);
                    if (source == null) throw new IOException("Link to a skipped file: " + link);
                    Files.copy(resolve(root, source), target, StandardCopyOption.REPLACE_EXISTING,
                            StandardCopyOption.COPY_ATTRIBUTES);
                }
            }
            if (isFile) skip(in, padding);
            done += isFile ? size : 0;
        }
    }

    /** Resolves a name and refuses anything that would land outside the folder. */
    private static Path resolve(Path root, String name) throws IOException {
        String relative = name;
        while (relative.startsWith("./")) relative = relative.substring(2);
        while (relative.startsWith("/")) relative = relative.substring(1);
        for (String part : relative.split("/")) {
            if (part.equals("..")) throw new IOException("Unsafe name in archive: " + name);
        }
        Path target = root.resolve(relative).normalize();
        if (target.equals(root)) return root;
        Path parent = target.getParent();
        if (!Files.isDirectory(parent)) Files.createDirectories(parent);
        if (!parent.toRealPath().startsWith(root)) throw new IOException("Unsafe name in archive: " + name);
        return target;
    }

    private static void chmod(Path path, int mode) throws IOException {
        Set<PosixFilePermission> set = EnumSet.noneOf(PosixFilePermission.class);
        PosixFilePermission[] order = {
            PosixFilePermission.OTHERS_EXECUTE, PosixFilePermission.OTHERS_WRITE, PosixFilePermission.OTHERS_READ,
            PosixFilePermission.GROUP_EXECUTE, PosixFilePermission.GROUP_WRITE, PosixFilePermission.GROUP_READ,
            PosixFilePermission.OWNER_EXECUTE, PosixFilePermission.OWNER_WRITE, PosixFilePermission.OWNER_READ};
        for (int bit = 0; bit < order.length; bit++) if ((mode & (1 << bit)) != 0) set.add(order[bit]);
        Files.setPosixFilePermissions(path, set);
    }

    private static void copy(InputStream in, OutputStream out, long size, Progress progress, long before)
            throws IOException {
        byte[] buffer = new byte[1 << 16];
        long left = size;
        while (left > 0) {
            if (progress != null && progress.stopped()) throw new StoppedException();
            int n = in.read(buffer, 0, (int) Math.min(buffer.length, left));
            if (n < 0) throw new EOFException("Archive ended early");
            out.write(buffer, 0, n);
            left -= n;
            if (progress != null) progress.at(before + size - left, -1);
        }
    }

    private static void skip(InputStream in, long count) throws IOException {
        byte[] buffer = new byte[1 << 15];
        while (count > 0) {
            int n = in.read(buffer, 0, (int) Math.min(buffer.length, count));
            if (n < 0) throw new EOFException("Archive ended early");
            count -= n;
        }
    }

    private static boolean readFully(InputStream in, byte[] into) throws IOException {
        int at = 0;
        while (at < into.length) {
            int n = in.read(into, at, into.length - at);
            if (n < 0) {
                if (at == 0) return false;
                throw new EOFException("Archive ended early");
            }
            at += n;
        }
        return true;
    }

    private static boolean isEmpty(byte[] header) {
        for (byte b : header) if (b != 0) return false;
        return true;
    }

    private static String name(byte[] header) {
        String name = text(header, 0, 100);
        boolean posix = text(header, 257, 6).equals("ustar") && header[263] == '0';
        String prefix = posix ? text(header, 345, 155) : "";
        return prefix.isEmpty() ? name : prefix + "/" + name;
    }

    private static String text(byte[] from, int start, int length) {
        int end = start;
        while (end < start + length && from[end] != 0) end++;
        return new String(from, start, end - start, StandardCharsets.UTF_8);
    }

    private static long number(byte[] from, int start, int length) {
        if ((from[start] & 0x80) != 0) {
            long value = from[start] & 0x7f;
            for (int i = start + 1; i < start + length; i++) value = (value << 8) | (from[i] & 0xff);
            return value;
        }
        String digits = text(from, start, length).trim();
        return digits.isEmpty() ? 0 : Long.parseLong(digits, 8);
    }

    private static void readPax(byte[] data, Map<String, String> into) {
        int at = 0;
        while (at < data.length) {
            int space = at;
            while (data[space] != ' ') space++;
            int length = Integer.parseInt(new String(data, at, space - at, StandardCharsets.US_ASCII));
            String record = new String(data, space + 1, length - (space - at) - 2, StandardCharsets.UTF_8);
            int equals = record.indexOf('=');
            into.put(record.substring(0, equals), record.substring(equals + 1));
            at += length;
        }
    }
}
