package app.auracall.core;

/** Receives progress from long steps. */
public interface Progress {
    /** @param total total units, or -1 when unknown */
    void at(long done, long total);

    /** True when the user asked to stop. */
    boolean stopped();
}
