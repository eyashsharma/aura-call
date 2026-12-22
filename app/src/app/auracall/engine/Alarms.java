package app.auracall.engine;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import app.auracall.MainActivity;
import app.auracall.RingService;
import app.auracall.core.AlarmOrders;
import app.auracall.core.AlarmPlan;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;

/** Keeps the list of alarms and hands the next one to Android's own alarm clock. */
final class Alarms {
    private static final int NEXT = 1;
    private static final int AGAIN = 2;
    /** An alarm that Android delivers later than this is reported as missed. */
    private static final long LATE_MINUTES = 30;
    private static final Object LOCK = new Object();

    private Alarms() {}

    static List<AlarmPlan> all(Context context) {
        synchronized (LOCK) {
            return new Store(context).alarms();
        }
    }

    static AlarmPlan find(Context context, String id) {
        for (AlarmPlan plan : all(context)) if (plan.id.equals(id)) return plan;
        return null;
    }

    /** Adds an alarm, or replaces the one with the same id. */
    static AlarmPlan save(Context context, AlarmPlan plan) {
        synchronized (LOCK) {
            Store store = new Store(context);
            List<AlarmPlan> plans = store.alarms();
            if (plan.id.isEmpty()) plan.id = AlarmOrders.newId();
            int at = plans.size();
            for (int i = 0; i < plans.size(); i++) if (plans.get(i).id.equals(plan.id)) at = i;
            if (at < plans.size()) plans.set(at, plan);
            else if (plans.size() >= AlarmOrders.MOST_ALARMS) throw new IllegalArgumentException("There are already " + AlarmOrders.MOST_ALARMS + " alarms");
            else plans.add(plan);
            store.setAlarms(plans);
        }
        schedule(context);
        return plan;
    }

    static boolean delete(Context context, String id) {
        boolean found = false;
        synchronized (LOCK) {
            Store store = new Store(context);
            List<AlarmPlan> kept = new ArrayList<AlarmPlan>();
            for (AlarmPlan plan : store.alarms()) {
                if (plan.id.equals(id)) found = true;
                else kept.add(plan);
            }
            store.setAlarms(kept);
        }
        schedule(context);
        return found;
    }

    /** Does what the main chat wants, all of it or nothing. */
    static AlarmOrders follow(Context context, String words, ZonedDateTime sent) {
        AlarmOrders orders;
        synchronized (LOCK) {
            Store store = new Store(context);
            orders = AlarmOrders.read(words, store.alarms(), sent, ZonedDateTime.now());
            if (!orders.done.isEmpty()) store.setAlarms(orders.plans);
        }
        if (!orders.done.isEmpty()) schedule(context);
        return orders;
    }

    static void turn(Context context, String id, boolean on) {
        AlarmPlan plan = find(context, id);
        if (plan == null) return;
        if (on) plan.turnOn(ZonedDateTime.now());
        else plan.on = false;
        save(context, plan);
    }

    /** The alarms that should ring right now: the named one, and any other for the same minute. */
    static List<AlarmPlan> due(Context context, String id) {
        ZonedDateTime now = ZonedDateTime.now();
        List<AlarmPlan> due = new ArrayList<AlarmPlan>();
        for (AlarmPlan plan : all(context)) {
            ZonedDateTime at = plan.next(now.minusSeconds(90));
            boolean thisMinute = at != null && !at.isAfter(now.plusSeconds(2));
            if (plan.on && (thisMinute || plan.id.equals(id))) due.add(plan);
        }
        return due;
    }

    /** Called when an alarm rings. After its last time, it is off. */
    static void rang(Context context, AlarmPlan plan) {
        if (plan.days == 0 || plan.next(ZonedDateTime.now()) == null) {
            plan.on = false;
            save(context, plan);
        } else {
            schedule(context);
        }
    }

    /** The alarm that rings next, or null. */
    static AlarmPlan next(Context context) {
        ZonedDateTime now = ZonedDateTime.now();
        AlarmPlan first = null;
        for (AlarmPlan plan : all(context)) {
            ZonedDateTime at = plan.next(now);
            if (at != null && (first == null || at.isBefore(first.next(now)))) first = plan;
        }
        return first;
    }

    /** Hands the next alarm to Android, which rings it even while the phone sleeps. */
    static void schedule(Context context) {
        AlarmManager manager = context.getSystemService(AlarmManager.class);
        AlarmPlan plan = next(context);
        PendingIntent ring = ringer(context, NEXT, new Intent(context, RingService.class)
                .setAction(RingWorker.FIRE).putExtra(RingWorker.ID, plan == null ? "" : plan.id));
        if (plan == null) {
            manager.cancel(ring);
            return;
        }
        set(context, manager, plan.next(ZonedDateTime.now()).toInstant().toEpochMilli(), ring);
        Lines.prepare(context);
    }

    /** Rings again later, after a missed ring, a snooze or a declined call that was planned. */
    static void again(Context context, RingState ring, int minutes) {
        Intent intent = ring.write(new Intent(context, RingService.class).setAction(RingWorker.AGAIN));
        set(context, context.getSystemService(AlarmManager.class),
                System.currentTimeMillis() + minutes * 60000L, ringer(context, AGAIN, intent));
    }

    static void forgetAgain(Context context) {
        context.getSystemService(AlarmManager.class).cancel(ringer(context, AGAIN,
                new Intent(context, RingService.class).setAction(RingWorker.AGAIN)));
    }

    /** After the phone was off: rings what was due a moment ago, and reports what was missed. */
    static void catchUp(Context context) {
        ZonedDateTime now = ZonedDateTime.now();
        for (AlarmPlan plan : all(context)) {
            if (!plan.on || plan.next(now) != null) continue;
            if (plan.days != 0) {
                plan.on = false;
                save(context, plan);
                continue;
            }
            ZonedDateTime due = plan.date.atTime(plan.time).atZone(now.getZone());
            if (due.isAfter(now.minusMinutes(LATE_MINUTES))) {
                context.startForegroundService(new Intent(context, RingService.class)
                        .setAction(RingWorker.FIRE).putExtra(RingWorker.ID, plan.id));
                return;
            }
            plan.on = false;
            save(context, plan);
            Notices.missed(context, plan.when() + (plan.label.isEmpty() ? "" : ": " + plan.label));
        }
    }

    private static void set(Context context, AlarmManager manager, long time, PendingIntent ring) {
        PendingIntent show = PendingIntent.getActivity(context, 0, new Intent(context, MainActivity.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        manager.setAlarmClock(new AlarmManager.AlarmClockInfo(time, show), ring);
    }

    private static PendingIntent ringer(Context context, int code, Intent intent) {
        return PendingIntent.getForegroundService(context, code, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }
}
