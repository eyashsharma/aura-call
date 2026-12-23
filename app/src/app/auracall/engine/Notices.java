package app.auracall.engine;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.media.AudioAttributes;
import app.auracall.MainActivity;
import app.auracall.RingActivity;
import app.auracall.RingService;

/** Notifications. */
final class Notices {
    static final int STATUS_ID = 1;
    static final int RING_ID = 3;
    private static final int NOTICE_ID = 2;
    private static final String STATUS = "status";
    private static final String RINGING = "ringing";

    private Notices() {}

    static void prepare(Context context) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel(STATUS, "Status", NotificationManager.IMPORTANCE_LOW));
        NotificationChannel ringing = new NotificationChannel(RINGING, "Calls and alarms", NotificationManager.IMPORTANCE_HIGH);
        // The app plays the sound itself. Marking this as an alarm lets it through Do Not Disturb.
        ringing.setSound(null, new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build());
        ringing.enableVibration(false);
        ringing.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        manager.createNotificationChannel(ringing);
    }

    /** False when the user turned off the notifications that calls need. */
    static boolean canRing(Context context) {
        prepare(context);
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        return manager.areNotificationsEnabled()
                && manager.getNotificationChannel(RINGING).getImportance() >= NotificationManager.IMPORTANCE_HIGH;
    }

    static Notification status(Context context, String text) {
        prepare(context);
        return plain(context, STATUS).setContentTitle("Aura Call").setContentText(text)
                .setOngoing(true).setOnlyAlertOnce(true).build();
    }

    static void notice(Context context, String title, String text) {
        prepare(context);
        context.getSystemService(NotificationManager.class).notify(NOTICE_ID,
                plain(context, STATUS).setContentTitle(title).setContentText(text).setAutoCancel(true).build());
    }

    static void missed(Context context, String what) {
        notice(context, "Missed", what);
    }

    /** Opens the full screen over the lock screen. While the phone is in use, Android shows a banner instead. */
    static Notification ringing(Context context, RingState ring, String title) {
        prepare(context);
        PendingIntent full = PendingIntent.getActivity(context, 1, ringScreen(context),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder builder = new Notification.Builder(context, RINGING)
                .setSmallIcon(icon(context)).setColor(0xff8fff3a)
                .setContentTitle(title)
                .setContentText(ring.isCall() ? "is calling" : ring.label.isEmpty() ? "Alarm" : ring.label)
                .setCategory(Notification.CATEGORY_ALARM).setVisibility(Notification.VISIBILITY_PUBLIC)
                .setOngoing(true).setContentIntent(full).setFullScreenIntent(full, true);
        if (ring.isCall()) {
            // Answering opens the call screen, because the microphone only works while it shows.
            PendingIntent answer = PendingIntent.getActivity(context, 2, ringScreen(context).putExtra(RingWorker.ANSWER, true),
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            builder.addAction(new Notification.Action.Builder(null, "Answer", answer).build()).addAction(action(context, "Decline", RingWorker.DECLINE));
        } else {
            builder.addAction(action(context, "Stop", RingWorker.ANSWER)).addAction(action(context, "Snooze", RingWorker.SNOOZE));
        }
        return builder.build();
    }

    /** @param open true to bring up the call screen as well as Android allows it */
    static Notification inCall(Context context, String title, boolean open, boolean unheard) {
        prepare(context);
        PendingIntent screen = PendingIntent.getActivity(context, 1, ringScreen(context),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder builder = new Notification.Builder(context, open ? RINGING : STATUS).setSmallIcon(icon(context)).setColor(0xff8fff3a)
                .setContentTitle(title).setContentText(unheard ? "Claude cannot hear you now. Tap to return." : "On a call. Tap to return.")
                .setOngoing(true).setContentIntent(screen).addAction(action(context, "End call", RingWorker.HANG_UP));
        if (open) builder.setCategory(Notification.CATEGORY_CALL).setFullScreenIntent(screen, true);
        return builder.build();
    }

    /** Looked up by name, because the numbers belong to the installed app and not to an update. */
    private static int icon(Context context) {
        return context.getResources().getIdentifier("status", "drawable", context.getPackageName());
    }

    static Intent ringScreen(Context context) {
        return new Intent(context, RingActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_NO_USER_ACTION);
    }

    private static Notification.Action action(Context context, String title, String action) {
        PendingIntent intent = PendingIntent.getForegroundService(context, action.hashCode(),
                new Intent(context, RingService.class).setAction(action),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Action.Builder(null, title, intent).build();
    }

    private static Notification.Builder plain(Context context, String channel) {
        PendingIntent open = PendingIntent.getActivity(context, 0, new Intent(context, MainActivity.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(context, channel).setSmallIcon(icon(context)).setContentIntent(open);
    }
}
