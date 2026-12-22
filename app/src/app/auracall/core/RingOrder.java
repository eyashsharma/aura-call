package app.auracall.core;

import java.time.ZonedDateTime;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * A message that reached the phone's ring address. It can ring this phone, add
 * an alarm, or bring an answer from the main chat. Anything else is ignored.
 */
public final class RingOrder {
    private static final int SAY_LIMIT = 600;

    /** What the caller wants to say first, or an empty string. */
    public final String say;
    /** The alarm to add, or null. */
    public final AlarmPlan alarm;
    /** An answer that is still closed, or null. */
    public final JSONObject answer;

    private RingOrder(String say, AlarmPlan alarm, JSONObject answer) {
        this.say = say;
        this.alarm = alarm;
        this.answer = answer;
    }

    /** Returns null when the text is not a valid order. */
    public static RingOrder read(String text, ZonedDateTime now) {
        if (text == null || text.length() > 4096) return null;
        try {
            JSONObject json = new JSONObject(text);
            String type = json.optString("type");
            if (type.equals("call")) {
                String say = json.optString("say").replaceAll("\\s+", " ").trim();
                return new RingOrder(say.length() > SAY_LIMIT ? say.substring(0, SAY_LIMIT) : say, null, null);
            }
            if (type.equals("alarm")) return new RingOrder("", AlarmPlan.request(json, now), null);
            if (type.equals(Answer.TYPE)) return new RingOrder("", null, json);
            return null;
        } catch (JSONException notAnOrder) {
            return null;
        } catch (IllegalArgumentException senseless) {
            return null;
        }
    }
}
