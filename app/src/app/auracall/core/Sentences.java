package app.auracall.core;

import java.util.ArrayList;
import java.util.List;

/** Cuts text that arrives in small pieces into sentences, so speaking can start early. */
public final class Sentences {
    private static final int SHORTEST = 12;
    private final StringBuilder pending = new StringBuilder();

    /** Adds a piece and returns the sentences that are complete now. */
    public List<String> add(String piece) {
        pending.append(piece);
        List<String> ready = new ArrayList<String>();
        int start = 0;
        for (int i = 0; i < pending.length(); i++) {
            char c = pending.charAt(i);
            boolean stop = c == '\n' || c == '\u0964'; // The second one ends a Hindi sentence.
            // A dot or a question mark only counts when a space follows, so 4.30 stays whole.
            if ((c == '.' || c == '!' || c == '?') && i + 1 < pending.length()) {
                stop = Character.isWhitespace(pending.charAt(i + 1));
            }
            // A word like "Yes!" waits for what follows. On its own it would leave a gap behind it.
            if (!stop || c != '\n' && i + 1 - start < SHORTEST) continue;
            put(ready, pending.substring(start, i + 1));
            start = i + 1;
        }
        pending.delete(0, start);
        return ready;
    }

    /** Returns what is left at the end of the text. */
    public List<String> finish() {
        List<String> ready = new ArrayList<String>();
        put(ready, pending.toString());
        pending.setLength(0);
        return ready;
    }

    private static void put(List<String> into, String text) {
        // Signs that a voice would read out loud, and that nobody says.
        String clean = text.replaceAll("[*_`#]+", "").trim();
        if (!clean.isEmpty()) into.add(clean);
    }
}
