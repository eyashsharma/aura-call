package app.auracall;

import android.content.Intent;

/** One service's behavior. */
public abstract class Worker {
    public void onCreate() {}

    public abstract int onStart(Intent intent, int flags, int startId);

    public void onDestroy() {}
}
