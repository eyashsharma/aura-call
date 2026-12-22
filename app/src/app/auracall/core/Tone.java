package app.auracall.core;

/** How a sentence should sound, as far as a voice can be told: how fast and how high. */
public final class Tone {
    private static final Tone PLAIN = new Tone(100, 100);
    private static final Tone LIVELY = new Tone(106, 107);
    private static final Tone ASKING = new Tone(102, 103);
    private static final Tone SOFT = new Tone(96, 98);

    /** Percent of the usual pace and pitch. */
    public final int pace;
    public final int pitch;

    private Tone(int pace, int pitch) {
        this.pace = pace;
        this.pitch = pitch;
    }

    /** Claude writes for the ear, so the punctuation says how it is meant. */
    public static Tone of(String sentence) {
        if (sentence.contains("...") || sentence.contains("\u2026")) return SOFT;
        if (sentence.indexOf('!') >= 0) return LIVELY;
        return sentence.trim().endsWith("?") ? ASKING : PLAIN;
    }
}
