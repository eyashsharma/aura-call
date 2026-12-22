package app.auracall.core;

import java.io.IOException;

/** Thrown when the user stops a step that is under way. */
public final class StoppedException extends IOException {
    public StoppedException() {
        super("Stopped");
    }
}
