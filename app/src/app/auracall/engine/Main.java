package app.auracall.engine;

import android.app.Activity;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.os.UserManager;
import android.telecom.Connection;
import app.auracall.Engine;
import app.auracall.RingActivity;
import app.auracall.RingService;
import app.auracall.Screen;
import app.auracall.Shell;
import app.auracall.Worker;

/** Where the shell enters the engine. */
public final class Main implements Engine {
    /** This app's own timer that checks the connection for calls. */
    static final String CHECK = "app.auracall.CHECK";

    private boolean settled;

    @Override
    public Screen screen(Activity host) {
        settle(host);
        // By name, because an older installation does not have this one.
        if (host.getClass().getName().equals(AssistScreen.ACTIVITY)) return new AssistScreen(host);
        return host instanceof RingActivity ? new RingScreen(host) : new MainScreen(host);
    }

    @Override
    public Worker worker(Service host) {
        settle(host);
        return host instanceof RingService ? new RingWorker(host) : new RuntimeWorker(host);
    }

    @Override
    public void onEvent(Context context, Intent intent) {
        settle(context);
        String action = String.valueOf(intent.getAction());
        // The clock, a restart or an update may have moved or removed the timers.
        Alarms.schedule(context);
        if (action.equals(Intent.ACTION_LOCKED_BOOT_COMPLETED) || !isUnlocked(context)) return;
        if (action.equals(Intent.ACTION_BOOT_COMPLETED)) {
            Alarms.catchUp(context);
            RuntimeWorker.wake(context, "phone restart");
        } else if (action.equals(Intent.ACTION_MY_PACKAGE_REPLACED)) {
            RuntimeWorker.wake(context, "app update");
        } else if (action.equals(CHECK)) {
            RuntimeWorker.wake(context, "timer");
        }
    }

    @Override
    public Connection connection(Context context) {
        settle(context);
        return Telephone.connect();
    }

    @Override
    public void onNoConnection(Context context) {
        settle(context);
        Telephone.refused();
    }

    /** Before the first unlock after a restart, Claude Code and the sign-in are out of reach. */
    static boolean isUnlocked(Context context) {
        return context.getSystemService(UserManager.class).isUserUnlocked();
    }

    /** An engine that ran for a few seconds without a crash is a good one. */
    private void settle(Context context) {
        if (settled) return;
        settled = true;
        final Context app = context.getApplicationContext() == null ? context : context.getApplicationContext();
        new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
            @Override
            public void run() {
                Shell.healthy(app);
            }
        }, 3000);
    }
}
