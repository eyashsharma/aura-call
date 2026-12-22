package app.auracall;

import android.app.Activity;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.telecom.Connection;

/**
 * Everything the app does. The installed app is a thin shell around it, and an
 * update can replace the engine without a new install. Keep this contract as it
 * is, because an update may meet an older shell.
 */
public interface Engine {
    Screen screen(Activity host);

    Worker worker(Service host);

    void onEvent(Context context, Intent intent);

    /** The call that rings, for Android, or null when it is over. */
    Connection connection(Context context);

    /** Android does not take the call that rings. */
    void onNoConnection(Context context);
}
