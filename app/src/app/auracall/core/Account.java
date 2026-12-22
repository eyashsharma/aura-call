package app.auracall.core;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.util.Collections;
import java.util.Map;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Sign-in through Claude Code's own command. The app only opens the page that
 * Claude Code asks for. The browser hands the result straight back to Claude
 * Code on this phone, so the app never sees a password, code or token.
 */
public final class Account {
    /** Opens a web page in the phone's browser. */
    public interface Browser {
        void open(String url);
    }

    private static final int TIMEOUT_SECONDS = 600;
    private static final Map<String, String> NO_ENV = Collections.emptyMap();

    private final Linux linux;
    private volatile Process running;

    public Account(Linux linux) {
        this.linux = linux;
    }

    public boolean isSignedIn() throws IOException {
        ProcessBuilder builder = linux.command(NO_ENV, "claude", "auth", "status");
        String output;
        try {
            output = Linux.run(builder, 120);
        } catch (StoppedException stop) {
            throw stop;
        } catch (IOException exit) {
            // The command exits with 1 when nobody is signed in, and still prints its answer.
            output = String.valueOf(exit.getMessage());
        }
        int from = output.indexOf('{');
        int to = output.lastIndexOf('}');
        if (from < 0 || to < from) throw new IOException("Could not read the sign-in status. " + output);
        try {
            return new JSONObject(output.substring(from, to + 1)).getBoolean("loggedIn");
        } catch (JSONException problem) {
            throw new IOException("Could not read the sign-in status");
        }
    }

    /** Blocks until the user finishes in the browser, cancels, or the time runs out. */
    public void signIn(Browser browser) throws IOException {
        File request = linux.openUrlFile();
        request.delete();
        final Process process = linux.command(NO_ENV, "claude", "auth", "login").redirectErrorStream(true).start();
        running = process;
        drain(process.getInputStream());
        long end = System.nanoTime() + TIMEOUT_SECONDS * 1000000000L;
        boolean opened = false;
        try {
            while (process.isAlive()) {
                if (!opened && request.isFile()) {
                    String url = Files2.read(request).trim();
                    request.delete();
                    if (!isAnthropicPage(url)) throw new IOException("The sign-in page has an unexpected address");
                    browser.open(url);
                    opened = true;
                }
                if (System.nanoTime() > end) throw new IOException("Sign-in was not finished in 10 minutes");
                Thread.sleep(200);
            }
        } catch (InterruptedException stop) {
            throw new StoppedException();
        } finally {
            boolean cancelled = running == null;
            running = null;
            process.destroyForcibly();
            if (cancelled) throw new StoppedException();
        }
        if (!opened) throw new IOException("Claude Code did not open a sign-in page");
    }

    public void cancel() {
        Process process = running;
        running = null;
        if (process != null) process.destroyForcibly();
    }

    public void signOut() throws IOException {
        Linux.run(linux.command(NO_ENV, "claude", "auth", "logout"), 120);
    }

    static boolean isAnthropicPage(String url) {
        try {
            URI uri = URI.create(url);
            String host = uri.getHost();
            if (!"https".equals(uri.getScheme()) || host == null || uri.getUserInfo() != null) return false;
            for (String domain : new String[] {"claude.ai", "claude.com", "anthropic.com"}) {
                if (host.equals(domain) || host.endsWith("." + domain)) return true;
            }
            return false;
        } catch (IllegalArgumentException notAnAddress) {
            return false;
        }
    }

    /** The output holds a sign-in link, so it is read and thrown away, never logged. */
    private static void drain(final InputStream in) {
        Thread thread = new Thread("sign-in-output") {
            @Override
            public void run() {
                byte[] buffer = new byte[4096];
                try {
                    while (in.read(buffer) >= 0) { }
                } catch (IOException closed) {
                    // The process ended.
                }
            }
        };
        thread.setDaemon(true);
        thread.start();
    }
}
