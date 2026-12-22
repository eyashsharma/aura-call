package app.auracall.engine;

import android.content.Context;
import app.auracall.Shell;
import app.auracall.UpdateFile;
import java.io.IOException;
import java.io.InputStream;

/** Takes updates from a file. The shell checks the signature, and a restart puts an update to use. */
final class Updates {
    private static volatile String message = "";

    private Updates() {}

    static String message() {
        return message;
    }

    static boolean isWaiting(Context context) {
        return new Store(context).waitingUpdate() > Shell.build();
    }

    static void keep(Context context, InputStream in) {
        try {
            byte[] file;
            try {
                file = UpdateFile.read(in);
            } finally {
                in.close();
            }
            long build = Shell.keepUpdate(context, file);
            new Store(context).setWaitingUpdate(build);
            message = "The update is ready. Restart Aura Call to use it.";
            Brain.LOG.add("Update ready");
        } catch (IOException problem) {
            message = "No update. " + problem.getMessage();
        }
    }
}
