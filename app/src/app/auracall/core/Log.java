package app.auracall.core;

import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.Locale;

/** Keeps the last few events in memory, with anything private removed first. */
public final class Log {
    private static final int LIMIT = 80;
    private final ArrayDeque<String> lines = new ArrayDeque<String>();

    public synchronized void add(String text) {
        String time = new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date());
        lines.addLast(time + "  " + clean(text));
        while (lines.size() > LIMIT) lines.removeFirst();
    }

    public synchronized String text() {
        StringBuilder all = new StringBuilder();
        for (String line : lines) all.append(line).append('\n');
        return all.toString();
    }

    /** Removes sign-in links, tokens, keys, the ring address and email addresses, and shortens long lines. */
    public static String clean(String text) {
        if (text == null) return "";
        String out = text.replaceAll("(?i)https?://[^\\s\"']*(oauth|authorize|callback|code=)[^\\s\"']*", "[sign-in link]")
                .replaceAll("(https?://[^\\s\"'?]+)\\?[^\\s\"']*", "$1")
                .replaceAll("[0-9a-fA-F]{32,}", "[key]")
                .replaceAll("sk-ant-[A-Za-z0-9_-]+", "[token]")
                .replaceAll("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}", "[email]")
                .replaceAll("[\\r\\n]+", " | ")
                .trim();
        return out.length() > 400 ? out.substring(0, 400) + "..." : out;
    }
}
