package app.auracall.engine;

import android.app.AlarmManager;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import app.auracall.EventReceiver;
import app.auracall.RuntimeService;
import app.auracall.Worker;

/** Stays in the background so that Claude Code keeps running and calls can come in. */
final class RuntimeWorker extends Worker {
    static final String SET_UP = "set-up";
    static final String START = "start";
    static final String STOP = "stop";
    static final String SIGN_IN = "sign-in";
    private static final String CAUSE = "cause";
    private static final long CHECK_EVERY = 15 * 60 * 1000L;

    /** Null while the service is not running. */
    private static volatile Link link;

    private final Service host;
    private final Brain brain;

    RuntimeWorker(Service host) {
        this.host = host;
        brain = Brain.get(host);
    }

    static void send(Context context, String action, String cause) {
        context.startForegroundService(new Intent(context, RuntimeService.class).setAction(action).putExtra(CAUSE, cause));
    }

    /** Brings the service back unless the user stopped it, or tells the user that setup is not finished. */
    static void wake(Context context, String cause) {
        Brain brain = Brain.get(context);
        if (!brain.isInstalled()) {
            if (cause.equals("phone restart") && brain.isPartial()) {
                Notices.notice(context, "Setup stopped", "Tap to open Aura Call and continue.");
            }
            return;
        }
        if (!new Store(context).isWanted()) return;
        send(context, START, cause);
    }

    static boolean isConnected() {
        Link current = link;
        return current != null && current.isConnected();
    }

    /** Why no calls from outside can arrive, or an empty string. */
    static String linkProblem() {
        Link current = link;
        return current == null ? "" : current.problem();
    }

    /** Starts listening on the new address after it changed. */
    static void reconnect() {
        Link current = link;
        if (current != null) current.restart();
    }

    @Override
    public void onCreate() {
        brain.watch(new Brain.Watcher() {
            @Override
            public void onPhase() {
                if (link == null) return;
                host.getSystemService(NotificationManager.class).notify(Notices.STATUS_ID,
                        Notices.status(host, brain.statusText()));
            }
        });
    }

    @Override
    public int onStart(Intent intent, int flags, int startId) {
        host.startForeground(Notices.STATUS_ID, Notices.status(host, brain.statusText()));
        // Android sends no intent when it brings the service back after closing it.
        String action = intent == null || intent.getAction() == null ? START : intent.getAction();
        String cause = intent == null || intent.getStringExtra(CAUSE) == null ? "Android" : intent.getStringExtra(CAUSE);
        if (action.equals(STOP)) {
            new Store(host).setWanted(false);
            brain.stop();
            Contact.get(host).stop();
            stopLink();
            check(false);
            host.stopForeground(true);
            host.stopSelf();
            return Service.START_NOT_STICKY;
        }
        new Store(host).setWanted(true);
        if (link == null) link = new Link(host.getApplicationContext());
        else link.check();
        check(true);
        if (action.equals(SET_UP)) brain.setUp();
        else if (action.equals(SIGN_IN)) brain.signIn();
        else if (brain.phase() == Brain.Phase.STOPPED) brain.start(cause);
        Contact.get(host).start();
        return Service.START_STICKY;
    }

    @Override
    public void onDestroy() {
        stopLink();
        brain.watch(null);
    }

    private static void stopLink() {
        Link current = link;
        link = null;
        if (current != null) current.close();
    }

    /** A timer that works while the phone sleeps, in case Android closed the service or the connection hangs. */
    private void check(boolean on) {
        AlarmManager manager = host.getSystemService(AlarmManager.class);
        PendingIntent timer = PendingIntent.getBroadcast(host, 0,
                new Intent(host, EventReceiver.class).setAction(Main.CHECK),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        if (on) manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, System.currentTimeMillis() + CHECK_EVERY, timer);
        else manager.cancel(timer);
    }
}
