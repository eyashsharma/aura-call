package app.auracall;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Hands events from Android and from this app's own timers to the engine. */
public class EventReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        Shell.engine(context).onEvent(context, intent);
    }
}
