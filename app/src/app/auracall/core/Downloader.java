package app.auracall.core;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/** Downloads over HTTPS, picks up where it stopped, and checks the result. */
public final class Downloader {
    private static final int TRIES = 5;

    private Downloader() {}

    public static String text(String address) throws IOException {
        HttpURLConnection link = open(address, 0);
        try {
            if (link.getResponseCode() != 200) throw new IOException("HTTP " + link.getResponseCode() + " from " + address);
            return Files2.read(link.getInputStream());
        } finally {
            link.disconnect();
        }
    }

    /**
     * @param algorithm a MessageDigest name, like "SHA-256"
     * @param expected  the expected digest in lower-case hex
     */
    public static void fetch(String address, File to, String algorithm, String expected, Progress progress)
            throws IOException {
        if (to.isFile() && digest(to, algorithm).equals(expected)) return;
        File part = new File(to.getPath() + ".part");
        IOException last = null;
        for (int attempt = 0; attempt < TRIES; attempt++) {
            if (progress.stopped()) throw new StoppedException();
            if (attempt > 0) pause(attempt * 2000L, progress);
            try {
                pull(address, part, progress);
                if (!digest(part, algorithm).equals(expected)) {
                    part.delete();
                    throw new IOException("The download did not match its checksum");
                }
                to.delete();
                if (!part.renameTo(to)) throw new IOException("Could not save " + to.getName());
                return;
            } catch (StoppedException stop) {
                throw stop;
            } catch (IOException problem) {
                last = problem;
            }
        }
        throw last;
    }

    private static void pull(String address, File part, Progress progress) throws IOException {
        long have = part.length();
        HttpURLConnection link = open(address, have);
        try {
            int code = link.getResponseCode();
            if (code == 416) {
                part.delete();
                throw new IOException("The server refused to continue the download");
            }
            if (code != 200 && code != 206) throw new IOException("HTTP " + code + " from " + address);
            if (code == 200) have = 0;
            long length = link.getContentLengthLong();
            long total = length < 0 ? -1 : have + length;
            InputStream in = link.getInputStream();
            FileOutputStream out = new FileOutputStream(part, code == 206);
            try {
                byte[] buffer = new byte[1 << 16];
                for (int n; (n = in.read(buffer)) >= 0; ) {
                    if (progress.stopped()) throw new StoppedException();
                    out.write(buffer, 0, n);
                    have += n;
                    progress.at(have, total);
                }
            } finally {
                out.close();
            }
            if (total >= 0 && have != total) throw new IOException("The connection dropped");
        } finally {
            link.disconnect();
        }
    }

    private static HttpURLConnection open(String address, long from) throws IOException {
        if (!address.startsWith("https://")) throw new IOException("Not an https address: " + address);
        HttpURLConnection link = (HttpURLConnection) new URL(address).openConnection();
        link.setConnectTimeout(20000);
        link.setReadTimeout(30000);
        link.setRequestProperty("Accept-Encoding", "identity");
        if (from > 0) link.setRequestProperty("Range", "bytes=" + from + "-");
        return link;
    }

    private static void pause(long millis, Progress progress) throws StoppedException {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException stop) {
            throw new StoppedException();
        }
        if (progress.stopped()) throw new StoppedException();
    }

    static String digest(File file, String algorithm) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance(algorithm);
            FileInputStream in = new FileInputStream(file);
            try {
                byte[] buffer = new byte[1 << 16];
                for (int n; (n = in.read(buffer)) > 0; ) digest.update(buffer, 0, n);
            } finally {
                in.close();
            }
            StringBuilder hex = new StringBuilder();
            for (byte b : digest.digest()) hex.append(String.format("%02x", b & 0xff));
            return hex.toString();
        } catch (NoSuchAlgorithmException missing) {
            throw new IOException(missing);
        }
    }
}
