package app.auracall.engine;

import android.content.Intent;

/** What is ringing, and why. */
final class RingState {
    static final String ALARM = "alarm";
    static final String CALL = "call";

    String kind = CALL;
    /** What the alarm or call is for, or an empty string. */
    String label = "";
    /** What a caller from outside wants to say first, or an empty string. */
    String say = "";
    /** What the phone itself says first, or an empty string. */
    String line = "";
    /** What the phone says first when this rings again, or an empty string. */
    String repeat = "";
    /** True for a call from the list of alarms. It comes back when it is declined or missed. */
    boolean planned;
    /** True when such a call has to get the person out of bed. Then it also comes back when they say nothing. */
    boolean wakes;
    /** How many times it has rung, starting at 1. */
    int round = 1;

    Intent write(Intent intent) {
        return intent.putExtra("kind", kind).putExtra("label", label).putExtra("say", say).putExtra("line", line).putExtra("repeat", repeat)
                .putExtra("planned", planned).putExtra("wakes", wakes).putExtra("round", round);
    }

    static RingState read(Intent intent) {
        RingState ring = new RingState();
        ring.kind = ALARM.equals(intent.getStringExtra("kind")) ? ALARM : CALL;
        ring.label = text(intent, "label");
        ring.say = text(intent, "say");
        ring.line = text(intent, "line");
        ring.repeat = text(intent, "repeat");
        ring.planned = intent.getBooleanExtra("planned", false);
        ring.wakes = intent.getBooleanExtra("wakes", false);
        ring.round = intent.getIntExtra("round", 1);
        return ring;
    }

    private static String text(Intent intent, String name) {
        String value = intent.getStringExtra(name);
        return value == null ? "" : value;
    }

    boolean isCall() {
        return kind.equals(CALL);
    }
}
