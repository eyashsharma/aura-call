package app.auracall;

import android.app.Service;
import android.content.Intent;
import android.os.IBinder;

/** Hands a service's events to the engine. */
abstract class ShellService extends Service {
    private Worker worker;

    @Override
    public void onCreate() {
        super.onCreate();
        worker = Shell.engine(this).worker(this);
        worker.onCreate();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return worker.onStart(intent, flags, startId);
    }

    @Override
    public void onDestroy() {
        worker.onDestroy();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
