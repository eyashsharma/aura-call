package app.auracall.engine;

import android.os.ParcelFileDescriptor;
import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * What the person says in one turn. It stays in memory and grows while they
 * talk, and speech recognition can read it from its beginning at any time.
 */
final class Recording {
    private final List<short[]> frames = new ArrayList<short[]>();
    private boolean whole;

    synchronized void add(short[] frame) {
        frames.add(frame);
        notifyAll();
    }

    /** Nothing more will come. */
    synchronized void end() {
        whole = true;
        notifyAll();
    }

    /** The next piece, or null after the last one. */
    private synchronized short[] get(int number) throws InterruptedException {
        while (number >= frames.size() && !whole) wait();
        return number < frames.size() ? frames.get(number) : null;
    }

    /** The end of a pipe that gives out this sound as 16 bit numbers. Whoever takes it has to close it. */
    ParcelFileDescriptor open() throws IOException {
        ParcelFileDescriptor[] pipe = ParcelFileDescriptor.createPipe();
        final OutputStream out = new ParcelFileDescriptor.AutoCloseOutputStream(pipe[1]);
        Thread thread = new Thread("recording") {
            @Override
            public void run() {
                try {
                    try {
                        short[] frame;
                        for (int i = 0; (frame = get(i)) != null; i++) {
                            byte[] bytes = new byte[frame.length * 2];
                            for (int k = 0; k < frame.length; k++) {
                                bytes[2 * k] = (byte) frame[k];
                                bytes[2 * k + 1] = (byte) (frame[k] >> 8);
                            }
                            out.write(bytes);
                        }
                    } finally {
                        out.close();
                    }
                } catch (IOException closed) {
                    // Speech recognition has heard enough.
                } catch (InterruptedException stopped) {
                    // Nobody does that.
                }
            }
        };
        thread.setDaemon(true);
        thread.start();
        return pipe[0];
    }
}
