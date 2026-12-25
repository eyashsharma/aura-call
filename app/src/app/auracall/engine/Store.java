package app.auracall.engine;

import android.content.Context;
import android.content.SharedPreferences;
import app.auracall.core.AlarmPlan;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONException;

/**
 * Settings and alarms. They stay on this phone. The storage opens before the
 * first unlock after a restart, so an alarm can ring then too.
 */
final class Store {
    static final String DEFAULT_CALLER = "Aura";
    private static final int CALLER_LIMIT = 40;
    private static final long WORKED = -1;
    private static final int FAILED_CALLS = 3;
    private static final long DAY_MILLIS = 24 * 60 * 60 * 1000L;
    private static final long MODEL_REST_MILLIS = 3 * 60 * 60 * 1000L;
    static final String PUBLIC_SERVER = "https://ntfy.sh";
    private static final Object LOCK = new Object();

    private final SharedPreferences saved;

    Store(Context context) {
        saved = context.createDeviceProtectedStorageContext().getSharedPreferences("settings", Context.MODE_PRIVATE);
    }

    String caller() {
        String name = saved.getString("caller", "");
        return name.isEmpty() ? DEFAULT_CALLER : name;
    }

    void setCaller(String name) {
        String line = name.replaceAll("\\s+", " ").trim();
        int end = Math.min(line.length(), CALLER_LIMIT);
        // Do not cut an emoji in half.
        if (end < line.length() && Character.isLowSurrogate(line.charAt(end))) end--;
        saved.edit().putString("caller", line.substring(0, end)).apply();
    }

    /** The language spoken on a call, as a tag like hi-IN. */
    String language() {
        return saved.getString("language", Locale.getDefault().toLanguageTag());
    }

    void setLanguage(String tag) {
        saved.edit().putString("language", tag).apply();
    }

    /** The name of the chosen voice for the language in use, or an empty string. */
    String voice() {
        return saved.getString("voice " + language(), "");
    }

    void setVoice(String name) {
        saved.edit().putString("voice " + language(), name).apply();
    }

    void setVoice(String language, String name) {
        saved.edit().putString("voice " + language, name).apply();
    }

    /** The share of the speaking time that this phone needed to make Omega, in percent, or 0. */
    int omegaTooSlow() {
        return saved.getInt("omegaTooSlow", 0);
    }

    void setOmegaTooSlow(int percent) {
        saved.edit().putInt("omegaTooSlow", percent).apply();
    }

    /** True when only the recognition on the phone may hear the person. */
    boolean wordsStayOnPhone() {
        return saved.getBoolean("wordsStayOnPhone", false);
    }

    void setWordsStayOnPhone(boolean stay) {
        saved.edit().putBoolean("wordsStayOnPhone", stay).apply();
    }

    /** How loud Claude's voice came back into the microphone, for one way that the sound comes out. */
    String echo(String route) {
        return saved.getString("echo " + route, "");
    }

    void setEcho(String route, String learned) {
        saved.edit().putString("echo " + route, learned).apply();
    }

    /** Whether the phone's speech recognition has written down a recording of this app before. */
    boolean recordingsWorked() {
        return saved.getLong("recordings", 0) == WORKED;
    }

    /** False after several calls in a row without success. Another call tries again a day later. */
    boolean recordingsMayWork() {
        return recordingsWorked() || recordingsFailed() < FAILED_CALLS
                || Math.abs(System.currentTimeMillis() - saved.getLong("recordingsFailedAt", 0)) > DAY_MILLIS;
    }

    /** In how many calls in a row it gave nothing back. */
    int recordingsFailed() {
        return saved.getInt("recordingsFailed", 0);
    }

    void setRecordingsWork() {
        if (!recordingsWorked()) saved.edit().putLong("recordings", WORKED).apply();
    }

    /** Whether the phone's speech recognition gives the first words while the person still talks. */
    boolean wordsComeEarly() {
        return saved.getBoolean("wordsComeEarly", false);
    }

    void setWordsComeEarly() {
        if (!wordsComeEarly()) saved.edit().putBoolean("wordsComeEarly", true).apply();
    }

    void setRecordingsFail() {
        saved.edit().putInt("recordingsFailed", recordingsFailed() + 1)
                .putLong("recordingsFailedAt", System.currentTimeMillis()).apply();
    }

    boolean isLanguageChosen() {
        return saved.contains("language");
    }

    boolean askedForMicrophone() {
        return saved.getBoolean("askedForMicrophone", false);
    }

    void setAskedForMicrophone() {
        saved.edit().putBoolean("askedForMicrophone", true).apply();
    }

    /** True unless the user pressed Stop. */
    boolean isWanted() {
        return saved.getBoolean("wanted", true);
    }

    void setWanted(boolean wanted) {
        saved.edit().putBoolean("wanted", wanted).apply();
    }

    /** The secret name of this phone's ring address. Whoever has it can make this phone ring. */
    String topic() {
        synchronized (LOCK) {
            String topic = saved.getString("topic", "");
            return topic.isEmpty() ? newTopic() : topic;
        }
    }

    /** Where another chat sends its messages for this phone. */
    String ringAddress() {
        synchronized (LOCK) {
            return server() + "/" + topic();
        }
    }

    /** The server that carries messages from outside: ntfy.sh, or a relay of the person's own. */
    String server() {
        return saved.getString("server", PUBLIC_SERVER);
    }

    /** Takes effect together with a new address, because the messages of one server mean nothing to another. */
    void setServer(String server) {
        synchronized (LOCK) {
            if (server.equals(PUBLIC_SERVER)) saved.edit().remove("server").commit();
            else saved.edit().putString("server", server).commit();
            newTopic();
        }
    }

    String newTopic() {
        byte[] random = new byte[20];
        new SecureRandom().nextBytes(random);
        StringBuilder topic = new StringBuilder("aura-");
        for (byte b : random) topic.append(String.format("%02x", b & 0xff));
        saved.edit().putString("topic", topic.toString()).remove("lastMessage").commit();
        return topic.toString();
    }

    String lastMessage() {
        return saved.getString("lastMessage", "");
    }

    void setLastMessage(String id) {
        saved.edit().putString("lastMessage", id).apply();
    }

    /** The id of the chat that gets the requests from calls, or an empty string. */
    String mainChat() {
        return saved.getString("mainChat", "");
    }

    /** The last main chat of which the user has heard that it is over. */
    String overChat() {
        return saved.getString("overChat", "");
    }

    void setOverChat(String id) {
        saved.edit().putString("overChat", id).apply();
    }

    void setMainChat(String id) {
        saved.edit().putString("mainChat", id).apply();
    }

    /** The secret key for answers from the main chat, or an empty string. */
    String answerKey() {
        return saved.getString("answerKey", "");
    }

    void setAnswerKey(String key) {
        saved.edit().putString("answerKey", key).commit();
    }

    /** When the main chat wrote what it last wanted with the alarms, in seconds since 1970. */
    long lastOrder() {
        return saved.getLong("lastOrder", 0);
    }

    void setLastOrder(long time) {
        saved.edit().putLong("lastOrder", time).commit();
    }

    /** This phone's own session at Remote Control, or an empty string. */
    String ownSession() {
        return saved.getString("ownSession", "");
    }

    void setOwnSession(String id) {
        saved.edit().putString("ownSession", id).apply();
    }

    /** A number for the next message to or from the main chat. */
    int nextRequest() {
        synchronized (LOCK) {
            int number = saved.getInt("request", 0) + 1;
            saved.edit().putInt("request", number).commit();
            return number;
        }
    }

    /** The number of an update that waits for a restart, or 0. */
    long waitingUpdate() {
        return saved.getLong("waitingUpdate", 0);
    }

    void setWaitingUpdate(long build) {
        saved.edit().putLong("waitingUpdate", build).apply();
    }

    /** True once Claude has explained the setup on a first talk. */
    boolean isGuided() {
        return saved.getBoolean("guided", false);
    }

    void setGuided() {
        saved.edit().putBoolean("guided", true).apply();
    }

    /** True when calls ring in the phone app, for buttons that only know phone calls. */
    boolean ringsInPhoneApp() {
        return saved.getBoolean("ringsInPhoneApp", false);
    }

    void setRingsInPhoneApp(boolean on) {
        saved.edit().putBoolean("ringsInPhoneApp", on).apply();
    }

    List<AlarmPlan> alarms() {
        List<AlarmPlan> plans = new ArrayList<AlarmPlan>();
        try {
            JSONArray list = new JSONArray(saved.getString("alarms", "[]"));
            for (int i = 0; i < list.length(); i++) plans.add(AlarmPlan.fromJson(list.getJSONObject(i)));
        } catch (JSONException damaged) {
            // Keep what could be read.
        }
        return plans;
    }

    /** False for a while after the plan or a limit refused the best model. */
    boolean bestModelMayWork() {
        long since = System.currentTimeMillis() - saved.getLong("modelRefused", 0);
        return since < 0 || since > MODEL_REST_MILLIS;
    }

    void setModelRefused() {
        saved.edit().putLong("modelRefused", System.currentTimeMillis()).apply();
    }

    void setAlarms(List<AlarmPlan> plans) {
        JSONArray list = new JSONArray();
        for (AlarmPlan plan : plans) list.put(plan.toJson());
        saved.edit().putString("alarms", list.toString()).commit();
    }
}
