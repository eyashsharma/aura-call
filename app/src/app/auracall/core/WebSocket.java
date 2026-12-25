package app.auracall.core;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Collections;
import java.util.Locale;
import javax.net.ssl.SNIHostName;
import javax.net.ssl.SNIServerName;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * Listens to a server over a WebSocket (RFC 6455). It only reads texts, and
 * answers the server's pings. One thread reads, and any thread may close.
 */
public final class WebSocket {
    private static final String MAGIC = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";
    private static final int CONNECT_MILLIS = 20000;
    private static final int LONGEST = 256 * 1024;
    private static final int TEXT = 1;
    private static final int CLOSE = 8;
    private static final int PING = 9;

    private final URL url;
    private final int silence;
    private final SecureRandom random = new SecureRandom();
    private final Object lock = new Object();
    private Socket socket;
    private boolean closed;
    private InputStream in;
    private OutputStream out;
    private final ByteArrayOutputStream text = new ByteArrayOutputStream();

    /** @param silence after so many milliseconds without a sign of the server, the connection counts as dead */
    public WebSocket(String address, int silence) throws IOException {
        url = new URL(address);
        this.silence = silence;
    }

    public void open() throws IOException {
        boolean safe = url.getProtocol().equals("https");
        int port = url.getPort() < 0 ? url.getDefaultPort() : url.getPort();
        Socket plain = connect(port);
        if (safe) {
            SSLSocket tls = (SSLSocket) ((SSLSocketFactory) SSLSocketFactory.getDefault()).createSocket(plain, url.getHost(), port, true);
            use(tls);
            SSLParameters checks = tls.getSSLParameters();
            checks.setEndpointIdentificationAlgorithm("HTTPS");
            // Cloudflare serves many names at one address, so it has to be told which.
            checks.setServerNames(Collections.<SNIServerName>singletonList(new SNIHostName(url.getHost())));
            tls.setSSLParameters(checks);
            tls.setSoTimeout(CONNECT_MILLIS);
            tls.startHandshake();
            plain = tls;
        }
        plain.setSoTimeout(CONNECT_MILLIS);
        in = new BufferedInputStream(plain.getInputStream());
        out = plain.getOutputStream();
        greet(url.getPort() < 0 ? url.getHost() : url.getHost() + ":" + port);
        plain.setSoTimeout(silence);
    }

    /** Waits for the next text. An empty one is only a sign that the server is there, and null is the end. */
    public String read() throws IOException {
        while (true) {
            int first = in.read();
            if (first < 0) return null;
            int second = next();
            if ((first & 0x70) != 0 || (second & 0x80) != 0) throw new IOException("the server broke the rules");
            long length = second & 0x7f;
            if (length > 125) {
                int bytes = length == 126 ? 2 : 8;
                length = 0;
                for (int i = 0; i < bytes; i++) length = length << 8 | next();
            }
            if (length < 0 || length + text.size() > LONGEST) throw new IOException("the message is too long");
            byte[] data = new byte[(int) length];
            for (int i = 0, got; i < data.length; i += got) {
                got = in.read(data, i, data.length - i);
                if (got < 0) throw new IOException("the connection broke");
            }
            int kind = first & 0x0f;
            if (kind == CLOSE) {
                write(CLOSE, data.length < 2 ? new byte[0] : new byte[] {data[0], data[1]});
                return null;
            }
            if (kind == PING) write(PING + 1, data);
            if (kind > TEXT) return "";
            if (kind == TEXT) text.reset();
            text.write(data);
            if ((first & 0x80) == 0) continue;
            String whole = new String(text.toByteArray(), StandardCharsets.UTF_8);
            text.reset();
            return whole;
        }
    }

    public void close() {
        Socket current;
        synchronized (lock) {
            closed = true;
            current = socket;
        }
        shut(current);
    }

    /** Tries every address of the server, because some networks reach only one kind. */
    private Socket connect(int port) throws IOException {
        IOException problem = null;
        for (InetAddress one : InetAddress.getAllByName(url.getHost())) {
            Socket next = new Socket();
            use(next);
            try {
                next.connect(new InetSocketAddress(one, port), CONNECT_MILLIS);
                return next;
            } catch (IOException failed) {
                shut(next);
                problem = failed;
            }
        }
        throw problem;
    }

    private void use(Socket next) throws IOException {
        synchronized (lock) {
            socket = next;
            if (!closed) return;
        }
        shut(next);
        throw new SocketException("closed");
    }

    private static void shut(Socket socket) {
        if (socket == null) return;
        try {
            socket.close();
        } catch (IOException gone) {
            // It is closed either way.
        }
    }

    private void greet(String host) throws IOException {
        byte[] nonce = new byte[16];
        random.nextBytes(nonce);
        String key = Base64.getEncoder().encodeToString(nonce);
        out.write(("GET " + url.getFile() + " HTTP/1.1\r\nHost: " + host + "\r\nUser-Agent: AuraCall\r\nUpgrade: websocket\r\n"
                + "Connection: Upgrade\r\nSec-WebSocket-Key: " + key + "\r\nSec-WebSocket-Version: 13\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
        out.flush();
        String status = header();
        if (!status.matches("HTTP/1\\.1 101( .*)?")) throw new IOException(status.matches("HTTP/1\\.[01] [0-9]{3}.*") ? "HTTP " + status.substring(9, 12) : "no web server answers there");
        String accept = "";
        for (String line; !(line = header()).isEmpty(); ) {
            if (line.toLowerCase(Locale.ROOT).startsWith("sec-websocket-accept:")) accept = line.substring(21).trim();
        }
        try {
            byte[] proof = MessageDigest.getInstance("SHA-1").digest((key + MAGIC).getBytes(StandardCharsets.US_ASCII));
            if (!accept.equals(Base64.getEncoder().encodeToString(proof))) throw new IOException("the server is not a relay");
        } catch (GeneralSecurityException missing) {
            throw new IllegalStateException(missing);
        }
    }

    private String header() throws IOException {
        StringBuilder line = new StringBuilder();
        for (int c; (c = next()) != '\n'; ) {
            if (line.length() > 8192) throw new IOException("the server is not a relay");
            if (c != '\r') line.append((char) c);
        }
        return line.toString();
    }

    private int next() throws IOException {
        int value = in.read();
        if (value < 0) throw new IOException("the connection broke");
        return value;
    }

    /** What a client sends has to be masked. All of it is shorter than 126 bytes. */
    private void write(int kind, byte[] data) throws IOException {
        byte[] mask = new byte[4];
        random.nextBytes(mask);
        byte[] frame = new byte[6 + data.length];
        frame[0] = (byte) (0x80 | kind);
        frame[1] = (byte) (0x80 | data.length);
        System.arraycopy(mask, 0, frame, 2, 4);
        for (int i = 0; i < data.length; i++) frame[6 + i] = (byte) (data[i] ^ mask[i % 4]);
        out.write(frame);
        out.flush();
    }
}
