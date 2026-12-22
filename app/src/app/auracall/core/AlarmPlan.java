package app.auracall.core;

import java.time.DateTimeException;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** One alarm or wake-up call: when it rings and what it is for. */
public final class AlarmPlan {
    public static final String ALARM = "alarm";
    public static final String CALL = "call";
    private static final String[] DAYS = {"mon", "tue", "wed", "thu", "fri", "sat", "sun"};
    /** "Get up" in English and in Hindi, in either script. The Hindi for picking something up is only a letter away. */
    private static final Pattern GET_UP = Pattern.compile("(?i)\\b(wake|wakeup|get up|uth|utho|uthna|uthne|uthja|uthjao|jago|jaago|jagna|jaagna|jagne|jaagne)\\b"
            + "|\u0909\u0920(?!\u093E)|\u091C\u093E\u0917(?!\u0930)");
    /** "Time to sleep, you have to get up early" is no wake-up call. */
    private static final Pattern SLEEP = Pattern.compile("(?i)\\b(sleep|bed ?time|go to bed|sone|sona|so ja|so jao|so jana|so jaana|soja|sojao)\\b(?! se\\b)"
            + "|\u0938\u094B \u091C\u093E|\u0938\u094B\u0928[\u093E\u0947](?! \u0938\u0947)");
    private static final int EVERY_DAY = 127;
    private static final int LABEL_LIMIT = 80;
    private static final int SAY_LIMIT = 240;

    public String id = "";
    public LocalTime time = LocalTime.MIDNIGHT;
    /** The one day it rings on, or null when it repeats. */
    public LocalDate date;
    /** One bit for each day it repeats on. Bit 0 is Monday. */
    public int days;
    /** The first and the last day of a repeating alarm, or null when it has none. */
    public LocalDate from;
    public LocalDate until;
    public String label = "";
    /** What Claude wants the phone to say when it rings, or an empty string. */
    public String say = "";
    public String kind = ALARM;
    public boolean on = true;
    /** Whether a call has to get the person out of bed, or null when nobody said. */
    public Boolean wake;

    /**
     * Reads a request to set an alarm, whoever it comes from.
     *
     * @throws IllegalArgumentException with a plain reason when it makes no sense
     */
    public static AlarmPlan request(JSONObject from, ZonedDateTime now) {
        AlarmPlan plan = new AlarmPlan();
        if (from.has("wake")) plan.wake = from.optBoolean("wake");
        try {
            plan.kind = from.optString("kind", ALARM).equals(CALL) ? CALL : ALARM;
            plan.label = shorten(from.optString("label"));
            plan.say = shorten(from.optString("say"), SAY_LIMIT);
            int minutes = from.optInt("in_minutes", 0);
            if (minutes != 0) {
                if (minutes < 0 || minutes > 60 * 24 * 7) throw new IllegalArgumentException("in_minutes must be 1 to 10080");
                // An alarm has no seconds, so round up and never ring early.
                ZonedDateTime at = now.plusMinutes(minutes).plusSeconds(59);
                plan.time = LocalTime.of(at.getHour(), at.getMinute());
                plan.date = at.toLocalDate();
                return plan;
            }
            String time = from.optString("time");
            if (!time.matches("\\d{1,2}:\\d{2}")) throw new IllegalArgumentException("time must look like 06:45, in 24-hour form");
            plan.time = LocalTime.of(Integer.parseInt(time.split(":")[0]), Integer.parseInt(time.split(":")[1]));
            plan.days = days(from.optJSONArray("days"));
            String date = from.optString("date");
            plan.from = day(from.optString("from"));
            plan.until = day(from.optString("until"));
            if (plan.days == 0 && (plan.from != null || plan.until != null)) {
                if (!date.isEmpty()) throw new IllegalArgumentException("from and until are for alarms that repeat, so leave date out");
                plan.days = EVERY_DAY;
            }
            if (plan.from != null && plan.until != null && plan.until.isBefore(plan.from)) throw new IllegalArgumentException("until is before from");
            if (plan.days == 0) plan.date = day(date);
            if (plan.days == 0 && plan.date == null) plan.date = plan.nextDay(now);
            if (plan.next(now) == null) throw new IllegalArgumentException("That time has already passed");
            return plan;
        } catch (DateTimeException wrong) {
            throw new IllegalArgumentException("That is not a real date or time");
        }
    }

    /**
     * True for a call that has to get the person out of bed. When nobody said so, the label tells it, or an early hour
     * when there is no label.
     */
    public boolean wakes() {
        if (!kind.equals(CALL)) return false;
        if (wake != null) return wake;
        return label.isEmpty() ? time.getHour() >= 4 && time.getHour() < 9 : saysGetUp(label);
    }

    /** True for a call that sends the person to bed. */
    public boolean sendsToBed() {
        return kind.equals(CALL) && !wakes() && SLEEP.matcher(label).find();
    }

    /** True for a label that says no more than "get up". */
    public boolean onlySaysGetUp() {
        return saysGetUp(label) && label.trim().split("\\s+").length <= 3;
    }

    private static boolean saysGetUp(String label) {
        return GET_UP.matcher(label).find() && !SLEEP.matcher(label).find();
    }

    /**
     * Turns an alarm back on. A one-time alarm that is over moves to the next time its clock time comes round, and a
     * repeating one loses the days it began and ended on.
     */
    public void turnOn(ZonedDateTime now) {
        on = true;
        if (next(now) != null) return;
        if (days == 0) date = nextDay(now);
        from = null;
        until = null;
    }

    private static LocalDate day(String text) {
        return text.isEmpty() ? null : LocalDate.parse(text);
    }

    private LocalDate nextDay(ZonedDateTime now) {
        boolean later = now.toLocalDate().atTime(time).atZone(now.getZone()).isAfter(now);
        return later ? now.toLocalDate() : now.toLocalDate().plusDays(1);
    }

    /** The next moment it rings after the given one, or null when there is none. */
    public ZonedDateTime next(ZonedDateTime after) {
        if (!on) return null;
        if (days == 0) {
            if (date == null) return null;
            ZonedDateTime at = date.atTime(time).atZone(after.getZone());
            return at.isAfter(after) ? at : null;
        }
        LocalDate start = from != null && from.isAfter(after.toLocalDate()) ? from : after.toLocalDate();
        for (int ahead = 0; ahead <= 7; ahead++) {
            LocalDate day = start.plusDays(ahead);
            if (until != null && day.isAfter(until)) return null;
            if ((days & (1 << (day.getDayOfWeek().getValue() - 1))) == 0) continue;
            ZonedDateTime at = day.atTime(time).atZone(after.getZone());
            if (at.isAfter(after)) return at;
        }
        return null;
    }

    /** Says when it rings, like "Wed 23 Dec, 06:45" or "06:45 every Mon, Tue until 31 Dec". */
    public String when() {
        String clock = time.format(DateTimeFormatter.ofPattern("HH:mm", Locale.US));
        if (days == 0) {
            return date == null ? clock : date.format(DateTimeFormatter.ofPattern("EEE d MMM", Locale.US)) + ", " + clock;
        }
        DateTimeFormatter dayAndMonth = DateTimeFormatter.ofPattern("d MMM", Locale.US);
        String span = (from == null ? "" : " from " + from.format(dayAndMonth)) + (until == null ? "" : " until " + until.format(dayAndMonth));
        if (days == EVERY_DAY) return clock + " every day" + span;
        StringBuilder names = new StringBuilder();
        for (DayOfWeek day : DayOfWeek.values()) {
            if ((days & (1 << (day.getValue() - 1))) == 0) continue;
            if (names.length() > 0) names.append(", ");
            names.append(day.name().charAt(0)).append(day.name().substring(1, 3).toLowerCase(Locale.US));
        }
        return clock + " every " + names + span;
    }

    public JSONObject toJson() {
        try {
            JSONArray list = new JSONArray();
            for (int i = 0; i < 7; i++) if ((days & (1 << i)) != 0) list.put(DAYS[i]);
            JSONObject json = wake == null ? new JSONObject() : new JSONObject().put("wake", wake.booleanValue());
            return json.put("id", id).put("wakes", wakes()).put("time", time.toString().substring(0, 5))
                    .put("date", date == null ? "" : date.toString()).put("days", list)
                    .put("from", from == null ? "" : from.toString()).put("until", until == null ? "" : until.toString())
                    .put("label", label).put("say", say).put("kind", kind).put("on", on).put("when", when());
        } catch (JSONException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    public static AlarmPlan fromJson(JSONObject json) {
        AlarmPlan plan = new AlarmPlan();
        plan.id = json.optString("id");
        plan.time = LocalTime.parse(json.optString("time"));
        plan.date = day(json.optString("date"));
        plan.days = days(json.optJSONArray("days"));
        plan.from = day(json.optString("from"));
        plan.until = day(json.optString("until"));
        plan.label = json.optString("label");
        plan.say = json.optString("say");
        plan.kind = json.optString("kind");
        plan.on = json.optBoolean("on");
        if (json.has("wake")) plan.wake = json.optBoolean("wake");
        return plan;
    }

    private static int days(JSONArray list) {
        int days = 0;
        for (int i = 0; list != null && i < list.length(); i++) {
            String name = list.optString(i).toLowerCase(Locale.US);
            boolean known = false;
            for (int d = 0; d < 7; d++) {
                if (!name.startsWith(DAYS[d])) continue;
                days |= 1 << d;
                known = true;
            }
            if (!known) throw new IllegalArgumentException("days must be mon, tue, wed, thu, fri, sat or sun");
        }
        return days;
    }

    static String shorten(String text) {
        return shorten(text, LABEL_LIMIT);
    }

    private static String shorten(String text, int limit) {
        String line = text.replaceAll("\\s+", " ").trim();
        return line.length() > limit ? line.substring(0, limit) : line;
    }
}
