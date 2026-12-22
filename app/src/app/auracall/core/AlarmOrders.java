package app.auracall.core;

import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

/**
 * What the main chat wants done with the alarms on this phone. It travels as an
 * answer does, so nobody else can write or read it. Either all of it is done or
 * nothing.
 */
public final class AlarmOrders {
    /** The first line of an answer that is about alarms. */
    public static final String START = "ALARMS";
    public static final int MOST_ALARMS = 50;
    private static final Pattern FIRST = Pattern.compile("^" + START + "\\s*(?::\\s*|\\n|$|(?=[\\[{]))");
    private static final String[] PARTS = {"kind", "wake", "time", "in_minutes", "date", "days", "from", "until", "label", "say"};

    /** All alarms as they should be from now on. */
    public final List<AlarmPlan> plans = new ArrayList<AlarmPlan>();
    /** What was done, in a few words, or an empty string when the chat only wants the list. */
    public String done = "";

    private AlarmOrders() {}

    public static boolean isOne(String words) {
        return FIRST.matcher(words.trim()).find();
    }

    /**
     * Works on a copy of the alarms.
     *
     * @param sent when the chat wrote it. Its times count from then, however late it comes.
     * @throws IllegalArgumentException with a plain reason when any part of it makes no sense
     */
    public static AlarmOrders read(String words, List<AlarmPlan> alarms, ZonedDateTime sent, ZonedDateTime now) {
        AlarmOrders orders = new AlarmOrders();
        for (AlarmPlan plan : alarms) orders.plans.add(AlarmPlan.fromJson(plan.toJson()));
        String text = words.trim();
        Matcher first = FIRST.matcher(text);
        if (!first.find()) throw new IllegalArgumentException("It does not begin with " + START);
        List<JSONObject> list = split(text.substring(first.end()));
        for (int i = 0; i < list.size(); i++) {
            try {
                orders.follow(list.get(i), sent, now);
            } catch (IllegalArgumentException wrong) {
                throw new IllegalArgumentException((list.size() == 1 ? "" : "Number " + (i + 1) + ": ") + wrong.getMessage());
            }
        }
        return orders;
    }

    /** Takes one object after the other, or a list of them. */
    private static List<JSONObject> split(String text) {
        List<JSONObject> list = new ArrayList<JSONObject>();
        try {
            JSONTokener from = new JSONTokener(text);
            while (from.nextClean() != 0) {
                from.back();
                Object next = from.nextValue();
                JSONArray items = next instanceof JSONArray ? (JSONArray) next : new JSONArray().put(next);
                for (int i = 0; i < items.length(); i++) list.add(items.getJSONObject(i));
            }
        } catch (JSONException wrong) {
            throw new IllegalArgumentException("It is not written as JSON objects");
        }
        return list;
    }

    private void follow(JSONObject order, ZonedDateTime sent, ZonedDateTime now) {
        String what = order.optString("do");
        if (what.equals("list")) return;
        if (what.equals("add")) {
            if (plans.size() >= MOST_ALARMS) throw new IllegalArgumentException("There are already " + MOST_ALARMS + " alarms");
            AlarmPlan plan = AlarmPlan.request(order, sent);
            plan.id = newId();
            inTime(plan, now);
            plans.add(plan);
            say("added " + plan.id);
            return;
        }
        List<String> ids = ids(order);
        if (what.equals("change") && ids.size() != 1) throw new IllegalArgumentException("Change one alarm at a time");
        for (String id : ids) {
            int at = find(id);
            AlarmPlan plan = plans.get(at);
            if (what.equals("delete")) {
                plans.remove(at);
            } else if (what.equals("off")) {
                plan.on = false;
            } else if (what.equals("on")) {
                plan.turnOn(now);
            } else if (what.equals("change")) {
                AlarmPlan changed = change(plan, order, sent);
                inTime(changed, now);
                changed.on = order.optBoolean("on", plan.on);
                plans.set(at, changed);
            } else {
                throw new IllegalArgumentException("\"do\" must be list, add, change, on, off or delete");
            }
        }
        String done = what.equals("delete") ? "deleted" : what.equals("change") ? "changed" : "switched " + what;
        StringBuilder names = new StringBuilder(done);
        for (String id : ids) names.append(' ').append(id);
        say(names.toString());
    }

    /** The alarm with the parts from the order in place of its own. */
    private static AlarmPlan change(AlarmPlan old, JSONObject order, ZonedDateTime sent) {
        try {
            JSONObject json = old.toJson();
            // The words made for the old time or purpose would be wrong.
            if (order.has("time") || order.has("in_minutes") || order.has("label") || order.has("kind") || order.has("wake")) json.remove("say");
            // Either a date or days.
            if (order.has("date") || order.has("in_minutes")) for (String part : new String[] {"days", "from", "until"}) json.remove(part);
            if (order.has("days") || order.has("from") || order.has("until")) json.remove("date");
            if (order.has("days") && order.optJSONArray("days") != null && order.optJSONArray("days").length() == 0) {
                json.remove("from");
                json.remove("until");
            }
            boolean changed = order.has("on");
            for (String part : PARTS) {
                if (!order.has(part)) continue;
                json.put(part, order.get(part));
                changed = true;
            }
            if (!changed) throw new IllegalArgumentException("There is nothing to change in it");
            // A one-time alarm that rang keeps no date that is over.
            if (old.date != null && !order.has("date") && old.next(sent) == null && !old.date.isAfter(sent.toLocalDate())) json.remove("date");
            AlarmPlan plan = AlarmPlan.request(json, sent);
            plan.id = old.id;
            return plan;
        } catch (JSONException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static void inTime(AlarmPlan plan, ZonedDateTime now) {
        if (plan.next(now) == null) throw new IllegalArgumentException("That time passed before this reached the phone");
    }

    private static List<String> ids(JSONObject order) {
        List<String> ids = new ArrayList<String>();
        JSONArray several = order.optJSONArray("id");
        if (several == null) several = new JSONArray().put(order.optString("id"));
        for (int i = 0; i < several.length(); i++) if (!ids.contains(several.optString(i))) ids.add(several.optString(i));
        return ids;
    }

    private int find(String id) {
        for (int i = 0; i < plans.size(); i++) if (plans.get(i).id.equals(id)) return i;
        throw new IllegalArgumentException(id.isEmpty() ? "The id is missing" : "There is no alarm with the id " + AlarmPlan.shorten(id));
    }

    private void say(String what) {
        done += (done.isEmpty() ? "" : ", ") + what;
    }

    public static String newId() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    /** Every alarm on a line of its own, for the main chat. */
    public static String list(List<AlarmPlan> plans) {
        if (plans.isEmpty()) return "There are no alarms on the phone.";
        StringBuilder text = new StringBuilder("The alarms on the phone now:");
        for (AlarmPlan plan : plans) {
            text.append("\n").append(plan.id).append(": ").append(plan.wakes() ? "wake-up call" : plan.kind)
                    .append(", ").append(plan.when()).append(plan.on ? "" : ", off")
                    .append(plan.label.isEmpty() ? "" : ", \"" + plan.label + "\"");
        }
        return text.toString();
    }
}
