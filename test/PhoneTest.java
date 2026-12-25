import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.Manifest;
import android.app.Activity;
import android.app.AlarmManager;
import android.app.Application;
import android.app.Notification;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.Bundle;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.UserManager;
import android.speech.RecognitionListener;
import android.speech.SpeechRecognizer;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import app.auracall.EventReceiver;
import app.auracall.MainActivity;
import app.auracall.RingActivity;
import app.auracall.RingService;
import app.auracall.UpdateFile;
import app.auracall.RuntimeService;
import app.auracall.SystemReceiver;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.time.Duration;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.android.controller.ServiceController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.ShadowAlarmManager;
import org.robolectric.shadows.ShadowSpeechRecognizer;
import org.robolectric.shadows.ShadowTextToSpeech;
import org.robolectric.util.ReflectionHelpers;

/** Rings, talks and restarts on the Android 16 framework. fake-claude.py answers in place of Claude Code. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 36, qualifiers = "en-rIN-w411dp-h914dp-xhdpi", shadows = {Room.Listener.class, Room.Loudspeaker.class, Room.Voice.class})
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class PhoneTest {
    private static final String CALLER = "Kiran \uD83D\uDCA5";
    private Application app;
    private MainActivity main;
    private ActivityController<RingActivity> screen;
    private ServiceController<RingService> ringer;
    private Object link;

    @Before
    public void installed() throws Exception {
        app = RuntimeEnvironment.getApplication();
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO);
        // Each test is a fresh phone, so what the engine keeps in memory goes too.
        forget("Brain", "brain");
        forget("RingWorker", "running");
        forget("RuntimeWorker", "link");
        forget("Voices", "player");
        forget("Comparison", "running");
        forget("MadeVoice", "engine");
        forget("Lines", "maker");
        forget("Lines", "later");
        forget("Contact", "contact");
        ShadowSpeechRecognizer.setIsOnDeviceRecognitionAvailable(false);
        Room.reset();
        android.content.ComponentName ears = new android.content.ComponentName("example.ears", "example.ears.Service");
        shadowOf(app.getPackageManager()).addServiceIfNotPresent(ears);
        shadowOf(app.getPackageManager()).addIntentFilterForService(ears,
                new android.content.IntentFilter("android.speech.RecognitionService"));
        File base = app.getFilesDir();
        Files.createDirectories(new File(base, "linux").toPath());
        Files.write(new File(base, "installed.json").toPath(), "{\"claudeCode\":\"0.0.0\"}".getBytes());
    }

    @After
    public void closed() throws Exception {
        if (screen != null) screen.pause().stop().destroy();
        if (ringer != null) ringer.destroy();
        if (link != null) ReflectionHelpers.callInstanceMethod(link, "close");
    }

    // ---- Helpers ----

    private static void forget(String type, String field) throws Exception {
        ReflectionHelpers.setStaticField(Class.forName("app.auracall.engine." + type), field, null);
    }

    private Object bridge() throws Exception {
        if (main == null) main = Robolectric.buildActivity(MainActivity.class).setup().get();
        android.webkit.WebView web = (android.webkit.WebView) ((ViewGroup) main.findViewById(android.R.id.content)).getChildAt(0);
        return shadowOf(web).getJavascriptInterface("Aura");
    }

    private String act(String name, String value) throws Exception {
        Object bridge = bridge();
        Method act = bridge.getClass().getMethod("act", String.class, String.class);
        act.setAccessible(true);
        String problem = (String) act.invoke(bridge, name, value);
        idle(0);
        return problem;
    }

    private JSONObject state() throws Exception {
        Object bridge = bridge();
        Method state = bridge.getClass().getMethod("state");
        state.setAccessible(true);
        return new JSONObject((String) state.invoke(bridge));
    }

    private void idle(long millis) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(millis));
    }

    /** Waits for the engine's own threads, which run in real time. */
    private void until(String what, java.util.concurrent.Callable<Boolean> ready) throws Exception {
        for (int i = 0; i < 200; i++) {
            idle(20);
            if (ready.call()) return;
            Thread.sleep(25);
        }
        throw new AssertionError("Never happened: " + what + "\n" + words() + "\n"
                + ReflectionHelpers.callInstanceMethod(ReflectionHelpers.getStaticField(Class.forName("app.auracall.engine.Brain"), "LOG"), "text"));
    }

    private void ring(Intent intent) {
        if (ringer != null) ringer.destroy();
        if (link != null) ReflectionHelpers.callInstanceMethod(link, "close");
        ringer = Robolectric.buildService(RingService.class, intent).create().startCommand(0, 1);
        idle(0);
    }

    private void open() {
        open(new Intent(app, RingActivity.class));
    }

    private void open(Intent intent) {
        if (screen != null) screen.pause().stop().destroy();
        screen = Robolectric.buildActivity(RingActivity.class, intent).setup();
        idle(50);
    }

    private Intent call() {
        return new Intent(app, RingService.class).setAction("ring");
    }

    private ShadowAlarmManager alarms() {
        return shadowOf(app.getSystemService(AlarmManager.class));
    }

    /** Minutes until Android's alarm clock starts the ringing with this action, or -1. */
    private long minutesTo(String action) {
        for (ShadowAlarmManager.ScheduledAlarm alarm : alarms().getScheduledAlarms()) {
            if (alarm.operation == null) continue;
            Intent intent = shadowOf(alarm.operation).getSavedIntent();
            if (!action.equals(intent.getAction())) continue;
            assertNotNull("must be an alarm clock", alarm.getAlarmClockInfo());
            assertTrue(shadowOf(alarm.operation).isForegroundService());
            return Math.round((alarm.triggerAtTime - System.currentTimeMillis()) / 60000.0);
        }
        return -1;
    }

    private Intent due(String action) {
        for (ShadowAlarmManager.ScheduledAlarm alarm : alarms().getScheduledAlarms()) {
            if (alarm.operation == null) continue;
            Intent intent = shadowOf(alarm.operation).getSavedIntent();
            if (action.equals(intent.getAction())) return intent;
        }
        return null;
    }

    private Notification ringing() {
        return shadowOf(app.getSystemService(NotificationManager.class)).getNotification(3);
    }

    private String words() {
        if (screen == null) return "";
        StringBuilder all = new StringBuilder();
        collect(screen.get().getWindow().getDecorView(), all);
        return all.toString();
    }

    private static void collect(View view, StringBuilder into) {
        if (view instanceof TextView) into.append(((TextView) view).getText()).append(" / ");
        if (view.getClass().getSimpleName().equals("SlideView")) into.append(view.getContentDescription()).append(" / ");
        if (view instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++) collect(((ViewGroup) view).getChildAt(i), into);
    }

    private View find(View view, String text) {
        if (view instanceof TextView && ((TextView) view).getText().toString().startsWith(text)) return view;
        if (text.contentEquals(String.valueOf(view.getContentDescription()))) return view;
        if (view instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++) {
            View found = find(((ViewGroup) view).getChildAt(i), text);
            if (found != null) return found;
        }
        return null;
    }

    private void press(String text) {
        View view = find(screen.get().getWindow().getDecorView(), text);
        assertNotNull(text + " is not on the screen: " + words(), view);
        view.performClick();
        idle(20);
    }

    private void picture(String name) throws Exception {
        View view = screen.get().getWindow().getDecorView();
        Bitmap bitmap = Bitmap.createBitmap(822, 1828, Bitmap.Config.ARGB_8888);
        view.measure(View.MeasureSpec.makeMeasureSpec(822, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1828, View.MeasureSpec.EXACTLY));
        view.layout(0, 0, 822, 1828);
        view.draw(new Canvas(bitmap));
        try (FileOutputStream out = new FileOutputStream(System.getProperty("pictures") + "/" + name + ".png")) {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out);
        }
    }

    private void slide(float share, boolean let) {
        View view = find(screen.get().getWindow().getDecorView(), "Slide to answer");
        if (view == null) view = find(screen.get().getWindow().getDecorView(), "Slide to stop");
        float y = view.getHeight() * 0.7f;
        long now = android.os.SystemClock.uptimeMillis();
        view.dispatchTouchEvent(MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, 60, y, 0));
        view.dispatchTouchEvent(MotionEvent.obtain(now, now + 40, MotionEvent.ACTION_MOVE, 60 + share * view.getWidth() * 0.64f, y, 0));
        if (let) view.dispatchTouchEvent(MotionEvent.obtain(now, now + 60, MotionEvent.ACTION_UP, 60 + share * view.getWidth() * 0.64f, y, 0));
    }

    private void voiceWorks() throws Exception {
        until("the voice starts", () -> !ShadowTextToSpeech.getLastTextToSpeechInstance().equals(null));
        shadowOf(ShadowTextToSpeech.getLastTextToSpeechInstance()).getOnInitListener().onInit(0);
        idle(20);
    }

    private String spoken() {
        synchronized (Room.spoken) {
            return String.join(" ", Room.spoken);
        }
    }

    private static Bundle results(String text) {
        Bundle results = new Bundle();
        results.putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, new ArrayList<String>(Arrays.asList(text)));
        return results;
    }

    private static ShadowSpeechRecognizer ears() {
        return shadowOf(ShadowSpeechRecognizer.getLatestSpeechRecognizer());
    }

    private static <T> T inTalk(String field) throws Exception {
        Object worker = ReflectionHelpers.getStaticField(Class.forName("app.auracall.engine.RingWorker"), "running");
        return ReflectionHelpers.getField(ReflectionHelpers.getField(worker, "talk"), field);
    }

    /** The person says something out loud. Returns when the app has noticed. */
    private void talkOutLoud(String voice) throws Exception {
        Room.person(voice);
        until("the app notices the person", () -> PhoneTest.<Boolean>inTalk("hearing"));
    }

    /** What the speech service gets from the app: seconds of sound. */
    private double recorded() throws Exception {
        until("the recording is complete", () -> PhoneTest.<Boolean>inTalk("recorded"));
        Thread.sleep(50);
        ParcelFileDescriptor sound = ears().getLastRecognizerIntent().getParcelableExtra("android.speech.extra.AUDIO_SOURCE");
        assertNotNull("the app records by itself, so there is no start tune", sound);
        return new FileInputStream(sound.getFileDescriptor()).readAllBytes().length / 32000.0;
    }

    private void understand(String text) {
        if (!text.isEmpty()) ears().triggerOnSegmentResults(results(text));
        ears().triggerOnEndOfSegmentedSession();
        idle(20);
    }

    /** The person waits for Claude to finish and then talks. */
    private void hear(String text) throws Exception {
        until("it listens", () -> words().contains("Listening"));
        talkOutLoud("u3");
        double seconds = recorded();
        assertTrue("about two seconds: " + seconds, seconds > 1.8 && seconds < 3.6);
        understand(text);
    }

    private void answerNow() {
        open(new Intent(app, RingActivity.class).putExtra("answer", true));
    }

    private String asked() throws Exception {
        return new String(Files.readAllBytes(new File(app.getFilesDir(), "linux/asked").toPath()));
    }

    // ---- Tests ----

    @Test
    public void alarmRingsSnoozesAndStops() throws Exception {
        LocalTime soon = LocalTime.now().plusMinutes(10);
        String time = String.format("%02d:%02d", soon.getHour(), soon.getMinute());
        assertEquals("", act("saveAlarm", "{\"time\":\"" + time + "\",\"kind\":\"alarm\",\"label\":\"Tea\",\"days\":[]}"));
        assertTrue(minutesTo("fire") >= 9 && minutesTo("fire") <= 10);
        assertEquals(1, state().getJSONArray("alarms").length());
        assertEquals("", state().getString("next").contains(time) ? "" : state().getString("next"));

        ring(due("fire"));
        Notification note = ringing();
        assertNotNull(note.fullScreenIntent);
        assertEquals(Notification.CATEGORY_ALARM, note.category);
        assertEquals(NotificationManager.IMPORTANCE_HIGH, app.getSystemService(NotificationManager.class)
                .getNotificationChannel(note.getChannelId()).getImportance());
        assertFalse("a one-time alarm is off after it rang", state().getJSONArray("alarms").getJSONObject(0).getBoolean("on"));
        assertEquals(-1, minutesTo("fire"));
        open();
        assertTrue(words(), words().contains("Tea") && words().contains("Slide to stop"));
        picture("alarm");
        press("Snooze 10 minutes");
        assertEquals(10, minutesTo("again"));
        assertTrue(words(), words().contains("Ringing again in 10 minutes"));

        ring(due("again"));
        open();
        assertTrue(words(), words().contains("Tea"));
        slide(0.9f, true);
        idle(3000);
        assertTrue(screen.get().isFinishing());
        assertTrue(shadowOf(ringer.get()).isStoppedBySelf());
    }

    @Test
    public void alarmsForTheSameMinuteRingTogether() throws Exception {
        LocalTime now = LocalTime.now();
        String time = String.format("%02d:%02d", now.getHour(), now.getMinute());
        String days = "[\"mon\",\"tue\",\"wed\",\"thu\",\"fri\",\"sat\",\"sun\"]";
        act("saveAlarm", "{\"time\":\"" + time + "\",\"kind\":\"alarm\",\"label\":\"Tea\",\"days\":" + days + "}");
        act("saveAlarm", "{\"time\":\"" + time + "\",\"kind\":\"call\",\"wake\":true,\"label\":\"Run\",\"days\":" + days + "}");
        ring(due("fire"));
        open();
        assertTrue(words(), words().contains("Wake-up call"));
        assertTrue(state().getJSONArray("alarms").getJSONObject(0).getBoolean("on"));
        assertNotNull("the next day is planned", due("fire"));
    }

    @Test
    public void missedCallRingsAgainAndGivesUp() throws Exception {
        ring(call());
        for (int round = 1; round <= 5; round++) {
            idle(3 * 60 * 1000 + 100);
            assertEquals(2, minutesTo("again"));
            Intent again = due("again");
            assertEquals(round + 1, again.getIntExtra("round", 0));
            alarms().getScheduledAlarms().clear();
            ring(again);
        }
        app.getSystemService(AlarmManager.class).cancel(android.app.PendingIntent.getForegroundService(app, 2,
                new Intent(app, RingService.class).setAction("again"), android.app.PendingIntent.FLAG_IMMUTABLE));
        idle(3 * 60 * 1000 + 100);
        assertEquals(-1, minutesTo("again"));
        assertEquals("Missed", shadowOf(shadowOf(app.getSystemService(NotificationManager.class)).getNotification(2)).getContentTitle().toString());
    }

    @Test
    public void declining() throws Exception {
        ring(call());
        open();
        press("Decline");
        assertEquals(-1, minutesTo("again"));
        ring(call().putExtra("planned", true).putExtra("wakes", true).putExtra("label", "Morning run"));
        open();
        picture("wake-up");
        press("Call me again in 5 minutes");
        assertEquals(5, minutesTo("again"));
        assertTrue(words(), words().contains("Calling again in 5 minutes"));
        picture("again");
    }

    // ---- Buttons outside of the phone ----

    private org.robolectric.shadows.ShadowTelecomManager telecom() {
        return shadowOf(app.getSystemService(android.telecom.TelecomManager.class));
    }

    /** Android fetches the call that it was told about. */
    private android.telecom.Connection fetched() {
        return Robolectric.buildService(app.auracall.CallService.class).create().get().onCreateIncomingConnection(null, null);
    }

    private boolean opened(Class<?> what) {
        for (Intent next; (next = shadowOf(app).getNextStartedActivity()) != null; ) {
            if (next.getComponent() != null && next.getComponent().getClassName().equals(what.getName())) return true;
        }
        return false;
    }

    @Test
    public void aBluetoothButtonAnswers() throws Exception {
        act("caller", CALLER);
        ring(call());
        assertEquals(1, telecom().getAllIncomingCalls().size());
        android.telecom.PhoneAccount account = app.getSystemService(android.telecom.TelecomManager.class)
                .getPhoneAccount(telecom().getLastIncomingCall().phoneAccount);
        assertTrue("the call stays in this app", account.hasCapabilities(android.telecom.PhoneAccount.CAPABILITY_SELF_MANAGED));
        assertTrue("the screen shows as before", opened(RingActivity.class));
        android.telecom.Connection call = fetched();
        assertEquals(android.telecom.Connection.STATE_RINGING, call.getState());
        assertEquals(CALLER, call.getCallerDisplayName());
        open();
        assertTrue(words(), words().contains("is calling"));
        call.onAnswer();
        answerNow();
        assertEquals("Android lets go before the talk", android.telecom.Connection.STATE_DISCONNECTED, call.getState());
        until("the talk", () -> words().contains("End call"));
        voiceWorks();
        until("Claude speaks", () -> spoken().contains("Are you out of bed?"));
        press("End call");
        assertEquals("one ring, one call", 1, telecom().getAllIncomingCalls().size());
    }

    @Test
    public void anInstallationWithoutThePartForButtonsRingsAsBefore() throws Exception {
        shadowOf(app.getPackageManager()).removeService(new android.content.ComponentName(app, app.auracall.CallService.class));
        assertFalse(state().getJSONObject("telephone").getBoolean("there"));
        ring(call());
        assertEquals(0, telecom().getAllIncomingCalls().size());
        answerNow();
        assertTrue(words(), words().contains("End call"));
    }

    @Test
    public void theScreenAndTheButtonAgree() throws Exception {
        ring(call());
        android.telecom.Connection call = fetched();
        answerNow();
        assertEquals(android.telecom.Connection.STATE_DISCONNECTED, call.getState());
        assertEquals("nothing rings anymore", android.telecom.Connection.STATE_DISCONNECTED, fetched().getState());
        press("End call");

        ring(call());
        call = fetched();
        call.onReject();
        idle(20);
        assertTrue(shadowOf(ringer.get()).isStoppedBySelf());
        assertEquals(-1, minutesTo("again"));

        ring(call());
        call = fetched();
        idle(3 * 60 * 1000 + 100);
        assertEquals("a missed ring ends there too", android.telecom.Connection.STATE_DISCONNECTED, call.getState());
        assertEquals(2, minutesTo("again"));

        int before = telecom().getAllIncomingCalls().size();
        ring(call().putExtra("planned", true).putExtra("wakes", true));
        ring(call().putExtra("kind", "alarm"));
        assertEquals("wake-up calls and alarms stay in the app", before, telecom().getAllIncomingCalls().size());
    }

    @Test
    public void aCallCanRingInThePhoneApp() throws Exception {
        assertFalse(state().getJSONObject("telephone").getBoolean("on"));
        act("ringInPhoneApp", "yes");
        assertEquals("android.telecom.action.CHANGE_PHONE_ACCOUNTS", shadowOf(main).getNextStartedActivity().getAction());
        JSONObject telephone = state().getJSONObject("telephone");
        assertTrue(telephone.getBoolean("there") && telephone.getBoolean("on") && !telephone.getBoolean("allowed"));
        ring(call());
        assertTrue("without the user's leave it rings as before", opened(RingActivity.class));

        for (android.telecom.PhoneAccount one : telecom().getAllPhoneAccounts()) {
            if (one.hasCapabilities(android.telecom.PhoneAccount.CAPABILITY_CALL_PROVIDER)) ReflectionHelpers.callInstanceMethod(one,
                    "setIsEnabled", ReflectionHelpers.ClassParameter.from(boolean.class, true));
        }
        assertTrue(state().getJSONObject("telephone").getBoolean("allowed"));
        ring(call());
        assertFalse("the phone app shows it", opened(RingActivity.class));
        assertTrue(shadowOf(ringing()).getContentTitle() + "", shadowOf(ringing()).getContentText().toString().contains("is calling"));
        android.telecom.Connection call = fetched();
        assertEquals("not this app's own", 0, call.getConnectionProperties());
        idle(5000);
        assertFalse(opened(RingActivity.class));
        call.onAnswer();
        Intent next = shadowOf(app).getNextStartedActivity();
        assertEquals("the talk is in this app", RingActivity.class.getName(), next.getComponent().getClassName());
        assertEquals("the phone app stays until this app covers it", android.telecom.Connection.STATE_ACTIVE, call.getState());
        idle(500);
        assertEquals(android.telecom.Connection.STATE_ACTIVE, call.getState());
        open(next);
        assertTrue(words(), words().contains("Connecting"));
        assertEquals("still behind the call screen", android.telecom.Connection.STATE_ACTIVE, call.getState());
        idle(600);
        assertEquals(android.telecom.Connection.STATE_DISCONNECTED, call.getState());
        until("the talk", () -> words().contains("End call"));
        assertNull("the screen is there already", ringing().fullScreenIntent);
        assertFalse(opened(RingActivity.class));
        screen.pause().stop();
        idle(1100);
        assertTrue("another app came on top, so the call screen comes back", opened(RingActivity.class));
        screen.restart().start().resume();
        idle(2000);
        assertFalse("it stays", opened(RingActivity.class));
        screen.pause().stop();
        idle(3000);
        assertFalse("later it was the person who left", opened(RingActivity.class));
        screen.restart().start().resume();
        press("End call");
        screen.pause().stop().destroy();
        screen = null;

        ring(call());
        call = fetched();
        call.onAnswer();
        idle(1400);
        assertEquals(android.telecom.Connection.STATE_ACTIVE, call.getState());
        idle(1100);
        assertEquals("Android did not open the screen", android.telecom.Connection.STATE_DISCONNECTED, call.getState());
        assertNotNull("so a notification does, also over a locked phone", ringing().fullScreenIntent);
        open();
        until("the talk", () -> words().contains("End call"));
        press("End call");

        ring(call());
        call = fetched();
        call.onAnswer();
        call.onDisconnect();
        assertTrue("ended in the phone app at once", shadowOf(ringer.get()).isStoppedBySelf());
        while (shadowOf(app).getNextStartedActivity() != null) { }

        ring(call());
        assertFalse(opened(RingActivity.class));
        idle(3100);
        assertTrue("nobody fetched it, so this app rings", opened(RingActivity.class));
        ring(call());
        Robolectric.buildService(app.auracall.CallService.class).create().get().onCreateIncomingConnectionFailed(null, null);
        assertTrue("Android refused it, so this app rings", opened(RingActivity.class));
        act("ringInPhoneApp", "no");
        assertFalse(state().getJSONObject("telephone").getBoolean("on"));
        assertFalse(state().getJSONObject("telephone").getBoolean("allowed"));
    }

    @Test
    public void callTalksSetsAnAlarmAndHangsUp() throws Exception {
        act("caller", CALLER);
        act("language", "hi-IN");
        ring(call().putExtra("say", "The parcel is here"));
        assertEquals(CALLER, shadowOf(ringing()).getContentTitle().toString());
        open();
        assertTrue(words(), words().contains(CALLER) && words().contains("is calling"));
        picture("call");
        slide(0.5f, false);
        picture("call-half");
        slide(0.5f, true);
        idle(600);
        assertTrue("letting go early keeps ringing", words().contains("Slide to answer"));
        slide(0.9f, true);
        idle(250);
        picture("call-answered");
        until("the call screen", () -> words().contains("End call"));
        voiceWorks();
        until("Claude speaks", () -> spoken().contains("Are you out of bed?"));
        assertTrue(asked(), asked().contains("they just picked up") && asked().contains("The parcel is here"));
        until("both sentences", () -> spoken().contains("Good morning. Are"));
        hear("set an alarm please");
        until("the alarm is set", () -> state().getJSONArray("alarms").length() == 1);
        assertEquals("05:15", state().getJSONArray("alarms").getJSONObject(0).getString("time"));
        assertEquals("call", state().getJSONArray("alarms").getJSONObject(0).getString("kind"));
        assertTrue(minutesTo("fire") > 0);
        until("it says so", () -> spoken().contains("The wake-up call rings"));
        until("it listens", () -> words().contains("Listening"));
        picture("talk");
        hear("bye");
        until("it hangs up", () -> screen.get().isFinishing());
        assertTrue(spoken().contains("Goodbye"));
        assertFalse("a report is not for the ear", spoken().contains("And this too"));
        assertEquals(-1, minutesTo("again"));
    }

    /** Turns the internet on or off. */
    private void internet(boolean on) {
        android.net.ConnectivityManager networks = app.getSystemService(android.net.ConnectivityManager.class);
        shadowOf(networks).setActiveNetworkInfo(on ? org.robolectric.shadows.ShadowNetworkInfo.newInstance(
                android.net.NetworkInfo.DetailedState.CONNECTED, android.net.ConnectivityManager.TYPE_WIFI, 0, true, true) : null);
        assertEquals(on, networks.getActiveNetwork() != null);
    }

    private File[] lines() {
        File[] files = new File(app.getFilesDir(), "lines").listFiles();
        return files == null ? new File[0] : files;
    }

    @Test
    public void aWakeUpCallSpeaksWithoutInternet() throws Exception {
        omegaIsThere();
        assertEquals("", act("saveAlarm", "{\"time\":\"05:30\",\"kind\":\"call\",\"wake\":true,\"label\":\"Gym\"}"));
        until("the words are made ahead: " + Arrays.toString(lines()), () -> lines().length == 3);
        assertTrue(omegaSaid(), omegaSaid().contains("5 \u092C\u091C \u0917\u090F") && omegaSaid().contains("Gym"));
        assertNull("the memory is given back", ReflectionHelpers.getStaticField(Class.forName("app.auracall.engine.MadeVoice"), "engine"));
        String made = omegaSaid();
        internet(false);
        ring(due("fire"));
        open();
        answerNow();
        until("it speaks", () -> words().contains("Gym"));
        until("it listens", () -> words().contains("Listening"));
        assertFalse("Claude was not needed", new File(app.getFilesDir(), "linux/asked").exists() && asked().contains("they just picked up"));
        hear("I am up");
        until("it says that Claude is away", () -> words().contains("There is no internet connection"));
        until("it is said", () -> !PhoneTest.<Object>inTalk("speaker").equals(null) && !busy());
        assertEquals("nothing had to be made", made, omegaSaid());
        internet(true);
        hear("I am up now");
        until("Claude hears how it began", () -> asked().contains("The app has already said this for you") && asked().contains("I am up now"));
        press("End call");
    }

    private static final String GET_UP = "\u0905\u092C \u0909\u0920 \u091C\u093E\u0913!";
    private static final String BED = "\u092C\u093F\u0938\u094D\u0924\u0930";
    private static final String REMINDER = "\u092F\u093E\u0926 \u0926\u093F\u0932\u093E\u0928\u093E \u0925\u093E, ";

    /** What the phone says for an alarm the way it was stored before anyone could say whether a call is for waking up. */
    private String[] says(String time, String kind, String label) throws Exception {
        Object plan = Class.forName("app.auracall.core.AlarmPlan").getMethod("request", JSONObject.class, java.time.ZonedDateTime.class).invoke(null,
                new JSONObject().put("time", time).put("kind", kind).put("label", label), java.time.ZonedDateTime.now());
        String[] words = new String[2];
        for (int i = 0; i < 2; i++) {
            java.lang.reflect.Method method = Class.forName("app.auracall.engine.Lines").getDeclaredMethod(i == 0 ? "of" : "again", android.content.Context.class, plan.getClass());
            method.setAccessible(true);
            words[i] = (String) method.invoke(null, app, plan);
        }
        return words;
    }

    @Test
    public void onlyAWakeUpCallTellsToGetUp() throws Exception {
        act("language", "hi-IN");
        String[] lunch = says("12:15", "call", "Khana kha lo");
        String eat = REMINDER + "\u0916\u093E\u0928\u093E \u0916\u093E \u0932\u094B\u0964 ";
        assertTrue(lunch[0], lunch[0].endsWith(eat + "\u091A\u0932\u094B, \u0939\u094B \u091C\u093E\u090F! \u0905\u092D\u0940 \u0936\u0941\u0930\u0942 \u0915\u0930 \u0930\u0939\u0947 \u0939\u094B \u0928\u093E?") && lunch[1].endsWith(eat + "\u091A\u0932\u094B, \u0905\u092C \u0926\u0947\u0930 \u092E\u0924 \u0915\u0930\u094B! \u0936\u0941\u0930\u0942 \u0915\u0930 \u0926\u093F\u092F\u093E \u0915\u094D\u092F\u093E?"));
        String[] bed = says("00:00", "call", "Sone ka time hai");
        String sleep = REMINDER + "\u0938\u094B\u0928\u0947 \u0915\u093E \u091F\u093E\u0907\u092E \u0939\u0948\u0964 ";
        assertTrue(bed[0], bed[0].contains("\u0930\u093E\u0924 \u0915\u0947 12 \u092C\u091C") && bed[0].contains(sleep) && bed[1].contains(sleep)
                && bed[0].endsWith("\u0938\u094B\u0928\u0947 \u091C\u093E \u0930\u0939\u0947 \u0939\u094B \u0928\u093E?") && bed[1].endsWith("\u0938\u094B\u0928\u0947 \u091C\u093E \u0930\u0939\u0947 \u0939\u094B \u0928\u093E?"));
        for (String[] said : new String[][] {lunch, bed, says("00:00", "call", "Sone jao, subah uthna hai"), says("11:20", "call", "Dentist"),
                says("16:40", "call", "Piano"), says("20:10", "call", "Plants"), says("12:15", "call", ""), says("09:30", "call", "Samaan uthana hai")}) {
            for (String words : said) assertFalse(words, words.contains(GET_UP) || words.contains(BED) || words.contains("\u0938\u094B \u0930\u0939\u0947"));
        }
        String[] up = says("06:20", "call", "Uth jao");
        assertTrue(up[0], up[0].contains("6 \u092C\u091C") && up[0].contains(GET_UP) && up[0].contains(BED) && !up[0].contains(REMINDER));
        assertTrue(up[1], up[1].contains("\u0938\u094B \u0930\u0939\u0947"));
        assertTrue(says("05:00", "call", "")[0].contains(GET_UP));
        assertTrue(says("06:45", "call", "Uth jao")[0].contains(GET_UP));

        act("language", "en-US");
        assertEquals("Hello! It is 12 at night. Here is your reminder: Time to sleep. That is enough for today, so get some rest! Are you going to bed now?", says("00:00", "call", "Time to sleep")[0]);
        assertEquals("Hello, once more! Here is your reminder: Time to sleep. It is getting late, so get some rest! Are you going to bed now?", says("00:00", "call", "Time to sleep")[1]);
        assertTrue("medicine is no sleep", says("22:00", "call", "Sone se pehle dawai")[0].endsWith("Are you starting now?"));
        assertTrue("an alarm asks nothing", says("12:15", "alarm", "Lunch")[0].endsWith("Here is your reminder: Lunch. "));
        assertEquals("Hello! It is 12:15 in the afternoon. Here is your reminder: Lunch. Let's go! Are you starting now?", says("12:15", "call", "Lunch")[0]);
        assertEquals("Hello, once more! Here is your reminder: Lunch. Come on, no more waiting! Have you started?", says("12:15", "call", "Lunch")[1]);
        assertEquals("Good morning! It is 6:20 in the morning. Come on, up you get! Tell me, are you out of bed?", says("06:20", "call", "Uth jao")[0]);
        assertEquals("Hey, still asleep? It is getting late, so up you get! Tell me, are you up?", says("06:20", "call", "Uth jao")[1]);
    }

    @Test
    public void aMiddayCallIsNoWakeUpCall() throws Exception {
        ShadowTextToSpeech.addVoice(voice("en-in-x-a-network", true));
        assertEquals("", act("saveAlarm", "{\"time\":\"12:15\",\"kind\":\"call\",\"label\":\"Lunch\"}"));
        assertFalse(state().getJSONArray("alarms").getJSONObject(0).getBoolean("wakes"));
        idle(2000);
        voiceWorks();
        until("the words are made ahead: " + spoken(), () -> spoken().contains("Hello, once more!"));
        ring(due("fire"));
        open();
        assertFalse(words(), words().contains("Wake-up call"));
        assertTrue(words(), words().contains("Call me again in 5 minutes"));
        press("Call me again in 5 minutes");
        assertEquals(5, minutesTo("again"));
        Intent again = due("again");
        // Android forgets an alarm that has rung.
        for (ShadowAlarmManager.ScheduledAlarm alarm : new ArrayList<>(alarms().getScheduledAlarms())) {
            if (alarm.operation != null && shadowOf(alarm.operation).getSavedIntent() == again) app.getSystemService(android.app.AlarmManager.class).cancel(alarm.operation);
        }
        assertEquals(-1, minutesTo("again"));
        ring(again);
        open();
        answerNow();
        until("it says what it is for", () -> words().contains("Hello, once more! Here is your reminder: Lunch"));
        until("it listens", () -> words().contains("Listening"));
        hear("thanks");
        until("Claude knows", () -> asked().contains("It is no wake-up call"));
        assertFalse(asked(), asked().contains("did not get up"));
        press("End call");
        assertEquals("it does not come back", -1, minutesTo("again"));
    }

    private File made(String words) throws Exception {
        java.lang.reflect.Method sound = Class.forName("app.auracall.engine.Lines").getDeclaredMethod("sound", android.content.Context.class, String.class);
        sound.setAccessible(true);
        return (File) sound.invoke(null, app, words);
    }

    private boolean busy() throws Exception {
        return ReflectionHelpers.callInstanceMethod(PhoneTest.<Object>inTalk("speaker"), "isBusy");
    }

    @Test
    public void anAlarmSaysWhatItIsFor() throws Exception {
        ShadowTextToSpeech.addVoice(voice("en-in-x-a-network", true));
        assertEquals("", act("saveAlarm", "{\"time\":\"16:05\",\"kind\":\"alarm\",\"label\":\"Medicine\",\"say\":\"Hey, medicine time!\"}"));
        idle(2000);
        voiceWorks();
        until("the words are made ahead", () -> lines().length == 2 && spoken().contains("Hey, medicine time!"));
        assertTrue(spoken(), spoken().contains("Hello, once more! Here is your reminder: Medicine."));
        File first = made("Hey, medicine time!");
        android.media.AudioDeviceInfo phone = phoneSpeaker();
        ring(due("fire"));
        org.robolectric.shadows.ShadowMediaPlayer.addMediaInfo(
                org.robolectric.shadows.util.DataSource.toDataSource(first.getPath()),
                new org.robolectric.shadows.ShadowMediaPlayer.MediaInfo(2000, 0));
        Object worker = ReflectionHelpers.getStaticField(Class.forName("app.auracall.engine.RingWorker"), "running");
        Object sound = ReflectionHelpers.getField(worker, "sound");
        List<android.media.MediaPlayer> voices = ReflectionHelpers.getField(sound, "voices");
        assertTrue("first it rings", voices.isEmpty());
        idle(5100);
        assertEquals("then it says why", 1, voices.size());
        assertEquals(phone, voices.get(0).getPreferredDevice());
        idle(2500);
        assertTrue(voices.isEmpty());
        open();
        slide(0.9f, true);
    }

    @Test
    public void anotherModelAnswersWhenThePlanRefusesTheFirst() throws Exception {
        write("no-opus", "You've hit your Opus limit \u00B7 resets 3:45pm");
        ring(call().putExtra("say", "The parcel is here"));
        open();
        answerNow();
        voiceWorks();
        until("the other one answers", () -> spoken().contains("Are you out of bed?"));
        assertTrue(asked(), asked().contains("STARTS WITH claude-opus-5-6") && asked().contains("MODEL sonnet"));
        assertFalse("nobody has to hear of it", spoken().contains("limit"));
        assertEquals("sonnet", state().getString("model"));
        press("End call");
        ring(call());
        until("the next call begins with it", () -> asked().contains("STARTS WITH sonnet"));
    }

    @Test
    public void sentencesThatWaitAreSaidInOneGo() throws Exception {
        ring(call());
        open();
        answerNow();
        voiceWorks();
        Room.voiceTakes = 600;
        hear("tell me a story");
        until("it tells it", () -> spoken().contains("part 9 of"));
        synchronized (Room.spoken) {
            boolean together = false;
            for (String text : Room.spoken) together |= text.indexOf("part") != text.lastIndexOf("part");
            assertTrue(Room.spoken.toString(), together);
        }
        press("End call");
    }

    @Test
    public void aNoteOfClaudeToItselfIsNotSpoken() throws Exception {
        act("language", "hi-IN");
        beginACall();
        hear("say it with an aside");
        until("the answer is spoken", () -> spoken().contains("\u091A\u0932\u094B"));
        assertFalse(spoken(), spoken().contains("Respond"));
        hear("now English please");
        until("an answer in English is no note", () -> spoken().contains("This is all in English now."));
        hear("use both languages");
        until("nor is English after Hindi", () -> spoken().contains("The movie was really good."));
        press("End call");
    }

    @Test
    public void sleepingThroughAWakeUpCall() throws Exception {
        ring(call().putExtra("planned", true).putExtra("wakes", true));
        open(new Intent(app, RingActivity.class).putExtra("answer", true));
        voiceWorks();
        for (int i = 0; i < 8; i++) {
            until("it listens", () -> words().contains("Listening"));
            idle(6000);
        }
        assertEquals(2, minutesTo("again"));
        assertTrue(asked(), asked().contains("has said nothing for about 12 seconds"));
        ring(due("again"));
        open(new Intent(app, RingActivity.class).putExtra("answer", true));
        until("the call screen", () -> words().contains("End call"));
        press("End call");
        assertEquals(5, minutesTo("again"));
    }

    @Test
    public void switchingTheScreenOffDuringAWakeUpCall() throws Exception {
        ring(call().putExtra("planned", true).putExtra("wakes", true));
        open(new Intent(app, RingActivity.class).putExtra("answer", true));
        voiceWorks();
        until("it listens", () -> words().contains("Listening"));
        screen.pause().stop();
        for (int i = 0; i < 12; i++) idle(6000);
        assertEquals("who uses the phone is awake", -1, minutesTo("again"));
        shadowOf(app.getSystemService(android.os.PowerManager.class)).turnScreenOn(false);
        until("Claude tries a few times, and the phone rings again", () -> {
            idle(6000);
            return minutesTo("again") == 2;
        });
        assertTrue(asked(), asked().contains("has said nothing for about 12 seconds"));
    }

    @Test
    public void theCallGoesOnBehindOtherApps() throws Exception {
        beginACall();
        Notification before = shadowOf(ringer.get()).getLastForegroundNotification();
        screen.pause().stop();
        assertTrue(PhoneTest.<Boolean>inTalk("records"));
        hear("hello");
        until("Claude answers", () -> spoken().endsWith("Good morning. Are you out of bed?") && asked().contains("hello"));
        until("it listens", () -> words().contains("Listening") || PhoneTest.<Object>inTalk("turn").toString().equals("LISTENING"));
        String then = asked();
        for (int i = 0; i < 100; i++) idle(6000);
        assertFalse("ten quiet minutes end nothing", shadowOf(ringer.get()).isStoppedBySelf());
        assertEquals("and nobody asks", then, asked());
        screen.restart().start().resume();
        idle(20);
        assertTrue(words(), words().contains("Listening") && words().contains("End call"));
        assertNotSame("Android is asked for the microphone again while the screen shows", before, shadowOf(ringer.get()).getLastForegroundNotification());
        hear("tell me a story");
        until("Claude speaks", () -> PhoneTest.<Boolean>inTalk("sounded"));
        screen.pause().stop();
        Thread.sleep(300);
        talkOutLoud("u0");
        assertTrue("cutting in works there too", isSilent());
        ringer.withIntent(new Intent(app, RingService.class).setAction("hang-up")).startCommand(0, 3);
        idle(20);
        assertTrue(shadowOf(ringer.get()).isStoppedBySelf());
    }

    @Test
    public void anotherAppHasTheMicrophone() throws Exception {
        beginACall();
        screen.pause().stop();
        Room.silenced = true;
        until("the notification says so", () -> ringing().extras.getString(Notification.EXTRA_TEXT).startsWith("Claude cannot hear you"));
        idle(10 * 60 * 1000);
        assertFalse(shadowOf(ringer.get()).isStoppedBySelf());
        Room.silenced = false;
        until("and it is over", () -> ringing().extras.getString(Notification.EXTRA_TEXT).startsWith("On a call"));
        hear("hello");
        until("Claude answers", () -> asked().contains("hello"));
    }

    @Test
    public void speechRecognitionThatWantsTheScreen() throws Exception {
        beginACall();
        screen.pause().stop();
        talkOutLoud("u1");
        recorded();
        ears().triggerOnError(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS);
        idle(20);
        assertTrue(ringing().extras.getString(Notification.EXTRA_TEXT).startsWith("Claude cannot hear you"));
        screen.restart().start().resume();
        idle(20);
        assertTrue(words(), words().contains("Listening"));
        hear("hello");
        until("Claude answers", () -> asked().contains("hello"));
    }

    @Test
    public void callWithoutTheMicrophone() throws Exception {
        shadowOf(app).denyPermissions(Manifest.permission.RECORD_AUDIO);
        ring(call());
        open(new Intent(app, RingActivity.class).putExtra("answer", true));
        voiceWorks();
        until("the reason shows", () -> words().contains("The microphone is off"));
        assertEquals("Android asks right away", Manifest.permission.RECORD_AUDIO,
                shadowOf(screen.get()).getLastRequestedPermission().requestedPermissions[0]);
        assertEquals(View.VISIBLE, find(screen.get().getWindow().getDecorView(), "Turn on the microphone").getVisibility());
        picture("microphone");
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO);
        screen.get().onRequestPermissionsResult(11, new String[] {Manifest.permission.RECORD_AUDIO}, new int[] {0});
        until("it listens", () -> words().contains("Listening"));
        assertEquals(View.GONE, find(screen.get().getWindow().getDecorView(), "Turn on the microphone").getVisibility());
        hear("hello");
        until("Claude answers", () -> asked().contains("hello"));
    }

    @Test
    public void talkAsksForTheMicrophoneFirst() throws Exception {
        shadowOf(app).denyPermissions(Manifest.permission.RECORD_AUDIO);
        act("talk", "");
        assertEquals(Manifest.permission.RECORD_AUDIO, shadowOf(main).getLastRequestedPermission().requestedPermissions[0]);
        while (shadowOf(app).getNextStartedService() != null) { }
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO);
        main.onRequestPermissionsResult(11, new String[] {Manifest.permission.RECORD_AUDIO}, new int[] {0});
        assertEquals("talk", shadowOf(app).getNextStartedService().getAction());
    }

    @Test
    public void theFirstTalkExplainsTheSetup() throws Exception {
        Intent talk = new Intent(app, RingService.class).setAction("talk");
        ring(talk);
        open();
        voiceWorks();
        until("it listens", () -> words().contains("Listening"));
        assertTrue(asked(), asked().contains("for the first time ever") && asked().contains("Still open in this app") && asked().contains("The main chat (optional)"));
        assertFalse("the microphone is on", asked().contains("Microphone (needed)"));
        assertFalse("no address and no key", asked().contains("ntfy"));
        hear("the microphone is on");
        until("Claude can look again", () -> spoken().contains("Still open in this app"));
        press("End call");

        String before = asked();
        ring(talk);
        open();
        until("the next talk", () -> asked().length() > before.length() && asked().substring(before.length()).contains("Greet them in a few words"));
        assertFalse(asked().substring(before.length()).contains("for the first time ever"));
        press("End call");
    }

    @Test
    public void whoeverUsesTheAppAlreadyGetsNoTour() throws Exception {
        assertEquals("", act("saveAlarm", "{\"time\":\"05:30\",\"kind\":\"alarm\"}"));
        ring(new Intent(app, RingService.class).setAction("talk"));
        open();
        voiceWorks();
        until("it listens", () -> words().contains("Listening"));
        assertFalse(asked(), asked().contains("for the first time ever"));
        press("End call");
    }

    @Test
    public void newCallTakesOverFromAnIdleOne() throws Exception {
        ring(call());
        open(new Intent(app, RingActivity.class).putExtra("answer", true));
        voiceWorks();
        until("it listens", () -> words().contains("Listening"));
        screen.pause().stop();
        idle(61000);
        ringer.withIntent(call().putExtra("say", "Second")).startCommand(0, 2);
        idle(50);
        assertNotNull(ringing().fullScreenIntent);
        assertFalse(shadowOf(ringer.get()).isStoppedBySelf());
        screen.restart().start().resume();
        idle(50);
        assertTrue(words(), words().contains("is calling") && words().contains("Slide to answer"));
        press("Slide to answer");
        until("the second call", () -> asked().contains("Second"));
    }

    @Test
    public void messageDuringACallIsPassedOn() throws Exception {
        ring(call());
        open(new Intent(app, RingActivity.class).putExtra("answer", true));
        voiceWorks();
        until("it listens", () -> words().contains("Listening"));
        ringer.withIntent(call().putExtra("say", "The bus is late")).startCommand(0, 2);
        hear("go on");
        until("Claude gets it", () -> asked().contains("The bus is late") && asked().contains("go on"));
        assertTrue(words(), words().contains("End call"));
    }

    // ---- The main chat ----

    private static final String CHAT = "session_0main0main0main";

    private String file(String name) throws Exception {
        File file = new File(app.getFilesDir(), "linux/" + name);
        return file.isFile() ? new String(Files.readAllBytes(file.toPath()), "UTF-8") : "";
    }

    private void write(String name, String text) throws Exception {
        File part = new File(app.getFilesDir(), "linux/" + name + ".part");
        Files.write(part.toPath(), text.getBytes("UTF-8"));
        part.renameTo(new File(app.getFilesDir(), "linux/" + name));
    }

    private JSONObject chat() throws Exception {
        return state().getJSONObject("mainChat");
    }

    private boolean rang() {
        for (Intent next; (next = shadowOf(app).getNextStartedService()) != null; ) if ("ring".equals(next.getAction())) return true;
        return false;
    }

    /** Runs the command from the last request, as the main chat would, and returns what goes to the ring address. */
    private String answer(String words, long secondsAgo) throws Exception {
        String[] all = file("sent").trim().split("\n");
        String letter = new JSONObject(all[all.length - 1]).getString("message");
        String command = letter.substring(letter.indexOf("N=$("), letter.indexOf("\n\nThe same command"));
        File folder = Files.createTempDirectory("curl").toFile();
        File curl = new File(folder, "curl");
        Files.write(curl.toPath(), "#!/bin/bash\nwhile [ $# -gt 1 ]; do [ \"$1\" = -d ] && printf %s \"$2\" >&3; shift; done; printf ' HTTP 200'\n".getBytes());
        curl.setExecutable(true);
        File date = new File(folder, "date");
        Files.write(date.toPath(), ("#!/bin/bash\necho " + (System.currentTimeMillis() / 1000 - secondsAgo) + "\n").getBytes());
        date.setExecutable(true);
        File script = new File(folder, "command");
        Files.write(script.toPath(), command.replace("\nYour answer\n", "\n" + words + "\n").getBytes("UTF-8"));
        ProcessBuilder shell = new ProcessBuilder("bash", "-c", "exec 3>&2; . " + script.getPath());
        shell.environment().put("PATH", folder + ":" + System.getenv("PATH"));
        Process process = shell.start();
        String body = new String(UpdateFile.read(process.getErrorStream()), "UTF-8");
        assertEquals(0, process.waitFor());
        return body;
    }

    /** A message as the ring server hands it over. */
    private void arrives(String body) throws Exception {
        if (link == null) link = ReflectionHelpers.callConstructor(Class.forName("app.auracall.engine.Link"),
                ReflectionHelpers.ClassParameter.from(android.content.Context.class, app));
        ReflectionHelpers.callInstanceMethod(link, "message", ReflectionHelpers.ClassParameter.from(String.class, new JSONObject()
                .put("event", "message").put("id", "m1").put("time", System.currentTimeMillis() / 1000).put("message", body).toString()));
    }

    @Test
    public void aRequestReachesTheMainChatAndTheAnswerComesBack() throws Exception {
        assertFalse(act("mainChat", "my chat").isEmpty());
        assertEquals("", act("mainChat", "https://claude.ai/code/" + CHAT));
        beginACall();
        assertTrue(asked(), asked().contains("The person has a main chat"));
        hear("please book a table");
        until("it is sent", () -> file("sent").contains("Book a table for two"));
        JSONObject sent = new JSONObject(file("sent").trim());
        assertEquals("bridge:" + CHAT, sent.getString("to"));
        assertTrue(sent.getString("message"), sent.getString("message").contains("https://ntfy.sh/aura-")
                && sent.getString("message").contains("not the user's yes"));
        until("nothing waits", () -> chat().getJSONArray("requests").length() == 0);
        until("it listens", () -> words().contains("Listening"));
        String body = answer("The table is booked.", 0);
        assertFalse(body, body.contains("table"));
        arrives(body);
        until("Claude tells it in this call", () -> asked().contains("From your main chat with Claude: The table is booked."));
        press("End call");
        until("a look back after the call", () -> asked().contains("The call is over"));
        assertEquals("told once", 0, chat().getJSONArray("news").length());
        arrives(body);
        assertEquals("a repeat does not count", 0, chat().getJSONArray("news").length());
        act("copyReport", "");
        String report = app.getSystemService(android.content.ClipboardManager.class).getPrimaryClip().getItemAt(0).getText().toString();
        assertTrue(report, report.contains("Main chat: connected"));
        assertFalse(report, report.contains("0main") || report.contains("0phone") || report.contains("table"));
        assertTrue(report, report.contains("An answer was not taken: it came before"));
        java.util.regex.Matcher keys = java.util.regex.Pattern.compile("[0-9a-f]{40,}").matcher(sent.getString("message"));
        int count = 0;
        for (; keys.find(); count++) assertFalse(report + state(), report.contains(keys.group()) || state().toString().contains(keys.group()));
        assertEquals("the ring address and two keys", 3, count);
    }

    @Test
    public void theMainChatGoesOnInANewSession() throws Exception {
        String next = "session_0next0next0next";
        act("mainChat", CHAT);
        act("testMainChat", "");
        until("it is sent", () -> file("sent").contains("only a test"));
        until("nothing waits", () -> chat().getJSONArray("requests").length() == 0);
        String here = answer("HERE " + next, 0);
        String late = answer("HERE session_0late0late0late", 60);
        String more = answer("The key is still the same.", 0);
        assertFalse(here, here.contains("0next"));

        write("over", CHAT);
        act("testMainChat", "");
        until("the reason shows", () -> chat().getString("problem").contains("This session of your main chat is over"));
        assertEquals("it is kept", 1, chat().getJSONArray("requests").length());
        assertEquals(CHAT, chat().getString("chat"));

        arrives("{\"type\":\"answer\",\"text\":\"HERE " + next + "\"}");
        assertEquals("not without the key", CHAT, chat().getString("chat"));
        arrives(here);
        assertEquals(next, chat().getString("chat"));
        until("nothing waits", () -> chat().getJSONArray("requests").length() == 0);
        assertEquals("", chat().getString("problem"));
        String[] all = file("sent").trim().split("\n");
        assertEquals("bridge:" + next, new JSONObject(all[all.length - 1]).getString("to"));
        assertTrue("what waited is there", new JSONObject(all[all.length - 2]).getString("message").contains("only a test")
                && new JSONObject(all[all.length - 2]).getString("to").equals("bridge:" + next));
        assertTrue(notes().toString(), notes().get(0).contains("sends to this session from now on"));
        arrives(late);
        assertEquals("a session from before does not take it back", next, chat().getString("chat"));
        arrives(more);
        assertEquals(1, chat().getJSONArray("news").length());
        act("copyReport", "");
        String report = app.getSystemService(android.content.ClipboardManager.class).getPrimaryClip().getItemAt(0).getText().toString();
        assertFalse(report, report.contains("0next") || report.contains("0main"));
    }

    @Test
    public void aRequestWaitsForTheConnection() throws Exception {
        write("no-remote", "");
        act("mainChat", CHAT);
        beginACall();
        hear("please book a table");
        until("it is kept", () -> chat().getJSONArray("requests").length() == 1);
        until("the reason shows", () -> chat().getString("problem").contains("Remote Control is not there"));
        press("End call");
        assertEquals("", file("sent"));
        // The app starts again, as after a restart of the phone.
        ReflectionHelpers.callInstanceMethod(ReflectionHelpers.getStaticField(Class.forName("app.auracall.engine.Contact"), "contact"), "stop");
        forget("Contact", "contact");
        assertTrue(new File(app.getFilesDir(), "linux/no-remote").delete());
        act("testMainChat", "");
        until("both are sent", () -> file("sent").split("\n").length == 2);
        assertTrue(file("sent").indexOf("Book a table") < file("sent").indexOf("only a test"));
    }

    @Test
    public void theMainChatCallsOverTheRingAddress() throws Exception {
        act("mainChat", CHAT);
        act("testMainChat", "");
        until("the test is sent", () -> file("sent").contains("only a test"));
        until("nothing waits", () -> chat().getJSONArray("requests").length() == 0);
        // Answers need no connection to the main chat.
        ReflectionHelpers.callInstanceMethod(ReflectionHelpers.getStaticField(Class.forName("app.auracall.engine.Contact"), "contact"), "stop");
        until("the connection is closed", () -> !chat().getBoolean("connected"));
        String late = answer("CALL: This waited for hours.", 7200);
        String call = answer("CALL: The parcel is here.", 0);
        String other = answer("With the old key.", 0);
        String old = answer("Too old.", 90000);
        arrives(call.replace("\"mac\":\"", "\"mac\":\"0"));
        idle(100);
        assertEquals("a changed one does not count", 0, chat().getJSONArray("news").length());
        assertFalse(rang());
        arrives(old);
        idle(100);
        assertEquals("a very old one does not count", 0, chat().getJSONArray("news").length());
        arrives(late);
        idle(100);
        assertEquals(1, chat().getJSONArray("news").length());
        assertFalse("a late call does not ring", rang());
        arrives(call);
        until("it rings", () -> rang());
        assertEquals(2, chat().getJSONArray("news").length());
        ring(call());
        open(new Intent(app, RingActivity.class).putExtra("answer", true));
        until("Claude tells both", () -> file("asked").contains("This waited for hours. The parcel is here."));
        act("newAddress", "");
        idle(100);
        arrives(other);
        assertEquals("the key before does not count", 2, chat().getJSONArray("news").length());
        act("dropMainChat", "");
        assertEquals("", chat().getString("chat"));
        assertEquals(0, chat().getJSONArray("news").length());
        arrives(other);
        assertEquals(0, chat().getJSONArray("news").length());
    }

    private void connectChat() throws Exception {
        act("mainChat", CHAT);
        act("testMainChat", "");
        until("the test is sent", () -> file("sent").contains("only a test"));
        until("nothing waits", () -> chat().getJSONArray("requests").length() == 0);
    }

    /** The notes that reached the main chat, without the words around them. */
    private java.util.List<String> notes() throws Exception {
        java.util.List<String> notes = new java.util.ArrayList<String>();
        for (String line : file("sent").trim().split("\n")) {
            String letter = line.isEmpty() ? "" : new JSONObject(line).getString("message");
            if (!letter.startsWith("Note from the user's phone")) continue;
            assertFalse(letter, letter.contains("openssl") || letter.contains("ntfy"));
            notes.add(letter.substring(letter.indexOf("\n\n") + 2));
        }
        return notes;
    }

    @Test
    public void theMainChatChangesTheAlarms() throws Exception {
        act("mainChat", CHAT);
        act("testMainChat", "");
        until("it is sent", () -> file("sent").contains("only a test"));
        until("nothing waits", () -> chat().getJSONArray("requests").length() == 0);
        act("saveAlarm", "{\"time\":\"06:45\",\"kind\":\"call\",\"days\":[\"mon\"],\"label\":\"Get up\"}");
        String id = state().getJSONArray("alarms").getJSONObject(0).getString("id");

        String list = answer("ALARMS\n{\"do\":\"list\"}", 0);
        String change = answer("ALARMS\n{\"do\":\"change\",\"id\":\"" + id + "\",\"time\":\"05:45\"}\n{\"do\":\"add\",\"time\":\"22:00\",\"until\":\"2099-12-31\"}", 60);
        String off = answer("ALARMS\n{\"do\":\"off\",\"id\":\"" + id + "\"}", 120);
        String wrong = answer("ALARMS\n{\"do\":\"delete\",\"id\":\"" + id + "\"}\n{\"do\":\"delete\",\"id\":\"none\"}", 0);
        assertFalse("nobody on the way can read it", change.contains(id) || change.contains("05:45"));

        arrives(change);
        noted(1, "Done: changed " + id + ", added ");
        assertTrue(notes().get(0), notes().get(0).contains(id + ": wake-up call, 05:45 every Mon, \"Get up\""));
        assertEquals(2, state().getJSONArray("alarms").length());
        assertEquals("05:45", state().getJSONArray("alarms").getJSONObject(0).getString("time"));

        arrives(off);
        noted(2, "Nothing was changed. It is older");
        assertTrue(state().getJSONArray("alarms").getJSONObject(0).getBoolean("on"));
        arrives(change);
        idle(1000);
        assertEquals("the same one again does nothing", 2, state().getJSONArray("alarms").length());
        arrives(wrong);
        noted(3, "Nothing was changed. Number 2: There is no alarm with the id none");
        assertEquals(2, state().getJSONArray("alarms").length());
        arrives(list);
        noted(4, "The alarms on the phone now:");
        assertFalse(notes().get(3), notes().get(3).contains("Done"));
        assertEquals("it is no answer for a call", 0, chat().getJSONArray("news").length());
        arrives("{\"type\":\"alarms\",\"do\":\"delete\",\"id\":\"" + id + "\"}");
        assertEquals("not without the key", 2, state().getJSONArray("alarms").length());
    }

    private void holdThePowerButton() {
        Robolectric.buildActivity(app.auracall.AssistActivity.class, new Intent(Intent.ACTION_ASSIST)
                .putExtra(Intent.EXTRA_ASSIST_CONTEXT, new android.os.Bundle())).setup();
    }

    @Test
    public void holdingThePowerButtonCallsClaude() throws Exception {
        act("listVoices", "");
        while (shadowOf(app).getNextStartedActivity() != null);
        while (shadowOf(app).getNextStartedService() != null);
        assertTrue(state().getJSONObject("assistant").getBoolean("there"));
        assertFalse(state().getJSONObject("assistant").getBoolean("on"));
        holdThePowerButton();
        assertEquals("another app may not start to listen", MainActivity.class.getName(), shadowOf(app).getNextStartedActivity().getComponent().getClassName());
        assertNull(shadowOf(app).getNextStartedService());

        shadowOf(app.getSystemService(android.app.role.RoleManager.class)).addHeldRole(android.app.role.RoleManager.ROLE_ASSISTANT);
        assertTrue(state().getJSONObject("assistant").getBoolean("on"));
        holdThePowerButton();
        assertEquals(RingActivity.class.getName(), shadowOf(app).getNextStartedActivity().getComponent().getClassName());
        Intent talk = shadowOf(app).getNextStartedService();
        assertEquals("talk", talk.getAction());
        ring(talk);
        open();
        until("the call screen", () -> words().contains("End call"));

        holdThePowerButton();
        assertEquals("the call comes to the front", RingActivity.class.getName(), shadowOf(app).getNextStartedActivity().getComponent().getClassName());
        assertNull("no second call", shadowOf(app).getNextStartedService());
        press("End call");
    }

    private void noted(int number, String part) throws Exception {
        until("note " + number, () -> notes().size() >= number);
        assertEquals(notes().toString(), number, notes().size());
        assertTrue(notes().toString(), notes().get(number - 1).contains(part));
        until("nothing waits", () -> chat().getJSONArray("requests").length() == 0);
    }

    @Test
    public void theMainChatHearsThatItsCallWasPickedUp() throws Exception {
        connectChat();
        arrives(answer("CALL: The parcel is here.", 0));
        until("it rings", () -> rang());
        beginACall();
        assertEquals("the call comes first", 0, notes().size());
        idle(20000);
        noted(1, "(\"The parcel is here.\"): the user picked up on ");
        // During the call, a second one does not ring.
        String sent = file("sent");
        write("sent", sent.substring(0, sent.indexOf("\n") + 1));
        String second = answer("CALL: The shop is open.", 0);
        write("sent", sent);
        arrives(second);
        until("Claude tells it", () -> asked().contains("The shop is open."));
        idle(20000);
        noted(2, "(\"The shop is open.\"): the user was on a call with Claude, so it did not ring.");
        press("End call");
        idle(30000);
        assertEquals("one note for each call", 2, notes().size());
    }

    @Test
    public void theMainChatHearsThatNobodyPickedUp() throws Exception {
        connectChat();
        String late = answer("CALL: This waited.", 7200);
        String alarm = answer("CALL: During an alarm.", 0);
        arrives(new JSONObject().put("type", "call").put("say", "Dinner").toString());
        until("it rings", () -> rang());
        // One that came too late says nothing about the one that still rings.
        arrives(late);
        noted(1, "(\"This waited.\"): it did not ring, because it reached the phone too late");
        ring(call().putExtra("say", "Dinner"));
        open();
        press("Decline");
        noted(2, ": the user declined it on ");
        assertFalse(notes().toString(), notes().get(1).contains("Dinner"));

        arrives(new JSONObject().put("type", "call").toString());
        ring(call().putExtra("round", 6));
        idle(3 * 60 * 1000 + 100);
        noted(3, ": nobody picked up. The phone rang 6 times, until ");

        // Calls that this phone makes by itself are not the main chat's business.
        ring(call().putExtra("planned", true).putExtra("wakes", true));
        open();
        press("Call me again in 5 minutes");
        ring(call());
        open();
        press("Decline");
        idle(30000);
        assertEquals(notes().toString(), 3, notes().size());

        ring(call().putExtra("kind", "alarm"));
        arrives(alarm);
        idle(100);
        ringer.get().onStartCommand(call(), 0, 2);
        noted(4, "(\"During an alarm.\"): it did not ring, because an alarm was ringing");
    }

    @Test
    public void aNoteWaitsForTheConnection() throws Exception {
        write("no-remote", "");
        act("mainChat", CHAT);
        arrives(new JSONObject().put("type", "call").toString());
        ring(call());
        open();
        press("Decline");
        until("it is kept", () -> chat().getJSONArray("requests").length() == 1);
        String kept = chat().getJSONArray("requests").getJSONObject(0).getString("text");
        until("the reason shows", () -> chat().getString("problem").contains("Remote Control is not there"));
        // The app starts anew, so nothing of the old connection may live on.
        ReflectionHelpers.setField(ReflectionHelpers.getStaticField(Class.forName("app.auracall.engine.Contact"), "contact"), "closed", true);
        forget("Contact", "contact");
        assertTrue(new File(app.getFilesDir(), "linux/no-remote").delete());
        act("testMainChat", "");
        noted(1, kept);
        until("the reason is gone", () -> chat().getString("problem").isEmpty());
    }

    @Test
    public void anEmptyLineEndsSoon() throws Exception {
        ring(call());
        open(new Intent(app, RingActivity.class).putExtra("answer", true));
        voiceWorks();
        until("it listens", () -> words().contains("Listening"));
        for (int i = 0; i < 4; i++) {
            idle(6000);
            until("it listens", () -> words().contains("Listening") || shadowOf(ringer.get()).isStoppedBySelf());
        }
        assertTrue(shadowOf(ringer.get()).isStoppedBySelf());
        assertEquals(-1, minutesTo("again"));
    }

    private static android.speech.tts.Voice voice(String name, boolean online) {
        return new android.speech.tts.Voice(name, new java.util.Locale("hi", "IN"), 400, 200, online, new java.util.HashSet<String>());
    }

    @Test
    public void voicesCanBeHeardAndChosen() throws Exception {
        for (android.speech.tts.Voice v : new android.speech.tts.Voice[] {voice("hi-in-x-b-local", false), voice("hi-in-x-a-network", true),
                voice("hi-in-x-c-network", true), voice("hi-IN-language", false)}) ShadowTextToSpeech.addVoice(v);
        act("language", "hi-IN");
        act("listVoices", "");
        shadowOf(ShadowTextToSpeech.getLastTextToSpeechInstance()).getOnInitListener().onInit(0);
        act("listVoices", "");
        org.json.JSONArray list = state().getJSONArray("voices");
        assertEquals(3, list.length());
        assertTrue("a natural online voice is the default", list.getJSONObject(0).getBoolean("on") && list.getJSONObject(0).getBoolean("online"));
        act("playVoice", "hi-in-x-b-local");
        assertEquals("hi-in-x-b-local", shadowOf(ShadowTextToSpeech.getLastTextToSpeechInstance()).getCurrentVoice().getName());
        assertTrue(shadowOf(ShadowTextToSpeech.getLastTextToSpeechInstance()).getLastSpokenText().contains("\u0928\u092E\u0938\u094D\u0924\u0947"));
        act("voice", "hi-in-x-c-network");
        assertTrue(state().getJSONArray("voices").getJSONObject(1).getBoolean("on"));

        ring(call());
        open(new Intent(app, RingActivity.class).putExtra("answer", true));
        voiceWorks();
        until("it listens", () -> words().contains("Listening"));
        assertEquals("hi-in-x-c-network", shadowOf(ShadowTextToSpeech.getLastTextToSpeechInstance()).getCurrentVoice().getName());
    }

    /** Omega as it is after its setup. The setup itself is in VoiceTest. */
    private void omegaIsThere() throws Exception {
        act("language", "hi-IN");
        assertTrue(state().getJSONObject("omega").getBoolean("possible"));
        assertFalse(state().getJSONObject("omega").getBoolean("ready"));
        File home = new File(app.getFilesDir(), "linux/opt/voice");
        Files.createDirectories(home.toPath());
        Files.write(new File(home, "speed.json").toPath(), "{\"share\":0.5,\"threads\":4}".getBytes());
        act("voice", "omega");
        JSONObject first = state().getJSONArray("voices").getJSONObject(0);
        assertTrue(first.toString(), first.getString("title").equals("Omega") && first.getBoolean("on"));
    }

    private String omegaSaid() throws Exception {
        File said = new File(app.getFilesDir(), "linux/omega");
        return said.exists() ? new String(Files.readAllBytes(said.toPath()), "UTF-8") : "";
    }

    @Test
    public void omegaSpeaksInACall() throws Exception {
        omegaIsThere();
        ring(call());
        open();
        answerNow();
        until("Omega greets", () -> omegaSaid().contains("Are you out of bed?"));
        until("it listens", () -> words().contains("Listening"));
        assertEquals("the phone's own voice stays silent", "", spoken());
        press("End call");
        assertNull("the memory is given back", ReflectionHelpers.getStaticField(Class.forName("app.auracall.engine.MadeVoice"), "engine"));
        act("removeOmega", "");
        assertFalse(state().getJSONObject("omega").getBoolean("ready"));
        assertFalse(new File(app.getFilesDir(), "linux/opt/voice").exists());
    }

    @Test
    public void thePhonesVoiceTakesOverFromOmega() throws Exception {
        omegaIsThere();
        Files.write(new File(app.getFilesDir(), "linux/voice-breaks").toPath(), new byte[0]);
        ring(call());
        open();
        answerNow();
        until("Omega gives up", () -> ReflectionHelpers.getStaticField(Class.forName("app.auracall.engine.MadeVoice"), "engine") == null);
        voiceWorks();
        until("the phone's voice says it", () -> spoken().contains("Are you out of bed?"));
    }

    @Test
    public void onlineVoiceFailsDuringACall() throws Exception {
        ShadowTextToSpeech.addVoice(voice("hi-in-x-a-network", true));
        ShadowTextToSpeech.addVoice(voice("hi-in-x-b-local", false));
        act("language", "hi-IN");
        ring(call());
        open(new Intent(app, RingActivity.class).putExtra("answer", true));
        voiceWorks();
        until("it listens", () -> words().contains("Listening"));
        assertEquals("hi-in-x-a-network", shadowOf(ShadowTextToSpeech.getLastTextToSpeechInstance()).getCurrentVoice().getName());
        Room.spoken.clear();
        Room.onlineFails = true;
        hear("go on");
        until("the voice on the phone says all of it", () -> spoken().equals("Good morning. Are you out of bed?"));
        assertEquals("hi-in-x-b-local", shadowOf(ShadowTextToSpeech.getLastTextToSpeechInstance()).getCurrentVoice().getName());
    }

    @Test
    public void claudeKnowsNotesAndRemembers() throws Exception {
        assertFalse(state().getBoolean("hasNotes"));
        assertEquals("", act("saveNotes", "Likes tea.\r\nPlays the drums."));
        assertTrue(state().getBoolean("hasNotes"));
        ring(call());
        open(new Intent(app, RingActivity.class).putExtra("answer", true));
        voiceWorks();
        hear("my match is on 12 march");
        until("it is kept", () -> state().getJSONArray("memories").length() == 1);
        until("it listens", () -> words().contains("Listening"));
        assertTrue(asked().contains("Likes tea. | Plays the drums."));
        press("End call");
        until("a look back after the call", () -> asked().contains("The call is over"));
        idle(3000);
        ring(call());
        open(new Intent(app, RingActivity.class).putExtra("answer", true));
        until("the next call knows it", () -> asked().contains("[1] " + java.time.LocalDate.now() + ": The match is on 12 March."));
        act("copyReport", "");
        String report = app.getSystemService(android.content.ClipboardManager.class).getPrimaryClip().getItemAt(0).getText().toString();
        assertFalse(report.contains("tea") || report.contains("match"));
        act("forget", "1");
        assertEquals(0, state().getJSONArray("memories").length());
        char[] big = new char[20001];
        Arrays.fill(big, 'a');
        assertTrue(act("saveNotes", new String(big)).contains("too long"));
        assertEquals("", act("saveNotes", ""));
        assertFalse(state().getBoolean("hasNotes"));
    }

    private void beginACall() throws Exception {
        ring(call());
        answerNow();
        voiceWorks();
        until("it listens", () -> words().contains("Listening"));
    }

    @Test
    public void cuttingInWhileClaudeSpeaks() throws Exception {
        beginACall();
        Room.speakFor(36000);
        hear("tell me a story");
        until("the story runs", () -> spoken().contains("part 12"));
        until("Claude can be heard", () -> PhoneTest.<Boolean>inTalk("sounded"));
        assertTrue(words(), words().contains("Speaking. Just talk to cut in."));
        picture("cut-in");
        Thread.sleep(300);
        talkOutLoud("u0");
        assertTrue("it is silent before there are any words", words().contains("Listening") && isSilent());
        ears().triggerOnPartialResults(results("tale wait"));
        idle(1500);
        assertTrue("and stays so", words().contains("Listening") && isSilent());
        assertTrue("it takes in the beginning too", recorded() > 1.5);
        understand("wait a moment");
        until("Claude gets it", () -> asked().contains("wait a moment"));
        String last = asked().substring(asked().lastIndexOf("The person cut in"));
        assertTrue(last, last.contains("The last they heard was: "));
        assertFalse("not more than they can have heard", last.contains("part 12"));
        until("a new answer", () -> spoken().endsWith("Good morning. Are you out of bed?"));
        int spokenThen = Room.spoken.size();
        until("it listens", () -> words().contains("Listening"));
        assertEquals("the rest of the story is gone", spokenThen, Room.spoken.size());
        assertFalse(PhoneTest.<Boolean>inTalk("kept"));
    }

    @Test
    public void wordsOfOthersDoNotEndTheAnswer() throws Exception {
        beginACall();
        Room.speakFor(36000);
        hear("tell me a story");
        until("half of it is written", () -> spoken().contains("part 20"));
        until("all of it is written", () -> spoken().contains("part 39") && PhoneTest.<Boolean>inTalk("answered"));
        until("Claude can be heard", () -> PhoneTest.<Boolean>inTalk("sounded"));
        Thread.sleep(300);
        talkOutLoud("u0");
        recorded();
        int spokenThen = Room.spoken.size();
        understand("tickets please");
        until("Claude looks at it", () -> asked().contains("tickets please"));
        until("and goes on", () -> words().contains("Speaking") && !PhoneTest.<Boolean>inTalk("kept"));
        assertTrue("with the same answer", PhoneTest.<String>inTalk("said").contains("part 39"));
        assertTrue(ReflectionHelpers.callInstanceMethod(PhoneTest.<Object>inTalk("speaker"), "isBusy"));
        // A television goes on, so from now on Claude does not even pause.
        Thread.sleep(300);
        talkOutLoud("u1");
        ears().triggerOnPartialResults(results("more tickets here"));
        assertTrue(words(), words().contains("Speaking"));
        recorded();
        understand("more tickets here");
        until("Claude looks at it", () -> {
            assertTrue(words(), words().contains("Speaking"));
            return asked().contains("more tickets here");
        });
        until("nothing changes", () -> {
            assertTrue(words(), words().contains("Speaking"));
            return !PhoneTest.<Boolean>inTalk("kept");
        });
        assertEquals("nothing new was said", spokenThen, Room.spoken.size());
        // The person still gets through, also in two parts.
        Thread.sleep(300);
        talkOutLoud("u1");
        recorded();
        understand("this is slow");
        until("Claude looks at it", () -> asked().contains("this is slow"));
        talkOutLoud("u0");
        recorded();
        understand("and stop");
        until("both parts arrive", () -> asked().contains("| this is slow and stop"));
        press("End call");
    }

    @Test
    public void thePersonStillCutsInNextToATelevision() throws Exception {
        beginACall();
        Room.speakFor(36000);
        hear("tell me a story");
        until("half of it is written", () -> spoken().contains("part 20"));
        until("all of it is written", () -> spoken().contains("part 39") && PhoneTest.<Boolean>inTalk("answered"));
        for (String said : new String[] {"tickets please", "more tickets", "what is the time"}) {
            until("Claude speaks", () -> words().contains("Speaking") && !PhoneTest.<Boolean>inTalk("kept"));
            Thread.sleep(300);
            talkOutLoud("u1");
            recorded();
            understand(said);
            until("Claude looks at it", () -> asked().contains(said));
        }
        until("a new answer", () -> spoken().endsWith("Are you out of bed?"));
        assertFalse(PhoneTest.<String>inTalk("said").contains("tale"));
        until("it listens", () -> words().contains("Listening"));
    }

    private boolean isSilent() throws Exception {
        return ReflectionHelpers.<Boolean>getField(PhoneTest.<Object>inTalk("speaker"), "held");
    }

    /** Claude tells a story, and has been heard for a moment. */
    private void storyRuns() throws Exception {
        beginACall();
        Room.speakFor(36000);
        hear("tell me a story");
        until("Claude can be heard", () -> PhoneTest.<Boolean>inTalk("sounded"));
        Thread.sleep(300);
    }

    @Test
    public void aNoiseStopsClaudeOnlyOnce() throws Exception {
        storyRuns();
        talkOutLoud("u0");
        assertTrue(words(), words().contains("Listening") && isSilent());
        recorded();
        ears().triggerOnError(SpeechRecognizer.ERROR_NO_MATCH);
        idle(20);
        assertTrue("nothing is lost", words().contains("Speaking") && !isSilent());
        Thread.sleep(300);
        talkOutLoud("u1");
        assertTrue("the next one only makes it quieter", words().contains("Speaking") && !isSilent() && Room.volume < 0.5);
        idle(1500);
        assertEquals("and not for long", 1, Room.volume, 0);
        recorded();
        ears().triggerOnError(SpeechRecognizer.ERROR_NO_MATCH);
        idle(20);
        Thread.sleep(300);
        talkOutLoud("u0");
        assertTrue("from then on it takes words", words().contains("Speaking") && !isSilent() && Room.volume == 1);
        assertFalse(asked().contains("INTERRUPT"));
        until("the story is written", () -> spoken().contains("part 39") && PhoneTest.<Boolean>inTalk("answered"));
        ears().triggerOnPartialResults(results("tale wait"));
        assertTrue("one word may still be anything", words().contains("Speaking"));
        ears().triggerOnPartialResults(results("tale wait a"));
        assertTrue(words(), words().contains("Listening") && isSilent());
        recorded();
        ears().triggerOnSegmentResults(results("tickets"));
        ears().triggerOnEndOfSegmentedSession();
        until("Claude looks at it", () -> asked().contains("tickets"));
        until("and goes on", () -> words().contains("Speaking") && !isSilent());
        assertEquals("a single word may have been a yes of the person", 0, (int) PhoneTest.<Integer>inTalk("strangers"));
        assertTrue("with the same story", PhoneTest.<String>inTalk("said").contains("part 39"));
    }

    @Test
    public void aPhoneThatGivesWordsOnlyAtTheEnd() throws Exception {
        storyRuns();
        Room.others(-26, 400);
        until("someone talks", () -> PhoneTest.<Boolean>inTalk("hearing"));
        idle(3500);
        assertTrue("Claude does not talk into it", words().contains("Listening") && isSilent());
        idle(600);
        assertTrue("but noise does not hold it up for good", words().contains("Speaking") && !isSilent());
        ReflectionHelpers.callInstanceMethod(PhoneTest.<Object>inTalk("store"), "setWordsComeEarly");
        press("End call");
        Room.quiet();

        storyRuns();
        Room.others(-26, 400);
        until("someone talks", () -> PhoneTest.<Boolean>inTalk("hearing"));
        assertTrue(words(), words().contains("Listening") && isSilent());
        idle(2100);
        assertTrue("where words come early, their absence tells sooner", words().contains("Speaking") && !isSilent());
        press("End call");
    }

    @Test
    public void noiseDoesNotHoldUpClaude() throws Exception {
        storyRuns();
        Room.others(-26, 400);
        until("it is silent for a moment", () -> isSilent());
        until("it goes on", () -> {
            idle(300);
            return !isSilent();
        });
        for (int turn = 0; turn < 3; turn++) {
            until("there is talk", () -> {
                assertTrue(words(), words().contains("Speaking"));
                return PhoneTest.<Boolean>inTalk("hearing");
            });
            until("it is over at some time", () -> {
                assertTrue(words(), words().contains("Speaking"));
                idle(300);
                return PhoneTest.<Boolean>inTalk("recorded");
            });
            ears().triggerOnError(SpeechRecognizer.ERROR_NO_MATCH);
            idle(20);
        }
        assertFalse(asked().contains("INTERRUPT"));
        until("to the end of it", () -> spoken().contains("part 39"));
    }

    @Test
    public void claudeAnswersWhileOthersTalkOn() throws Exception {
        beginACall();
        Room.others(-26, 400);
        until("the app hears something", () -> PhoneTest.<Boolean>inTalk("hearing"));
        ears().triggerOnPartialResults(results("tell me a story"));
        idle(1000);
        assertFalse("there may be more to come", PhoneTest.<Boolean>inTalk("recorded"));
        until("no new words are enough", () -> PhoneTest.<Boolean>inTalk("recorded"));
        until("the noise goes on", () -> PhoneTest.inTalk("next") != null);
        understand("tell me a story");
        until("nothing more comes", () -> PhoneTest.<Boolean>inTalk("recorded"));
        ears().triggerOnError(SpeechRecognizer.ERROR_NO_MATCH);
        until("Claude answers", () -> spoken().contains("part 2"));
        assertTrue(asked().contains("tell me a story"));
    }

    @Test
    public void claudeCanLeaveWordsUnanswered() throws Exception {
        beginACall();
        int before = Room.spoken.size();
        hear("tickets please");
        until("Claude got it", () -> asked().contains("tickets please"));
        until("it listens again", () -> words().contains("Listening"));
        assertEquals("nothing was said out loud", before, Room.spoken.size());
    }

    @Test
    public void claudeDoesNotHearItself() throws Exception {
        Room.sentence = HearingTest.wav("c3");
        Room.echo = 0.02f;
        ring(call());
        answerNow();
        voiceWorks();
        until("Claude can be heard", () -> PhoneTest.<Boolean>inTalk("sounded"));
        int pauses = 0;
        for (long end = System.currentTimeMillis() + 2600; System.currentTimeMillis() < end; Thread.sleep(20)) {
            idle(20);
            if (PhoneTest.<Boolean>inTalk("hearing")) pauses++;
        }
        assertEquals("never taken for a person", 0, pauses);
        until("it listens", () -> words().contains("Listening"));
        // Should speech recognition still make words of an echo, they are Claude's own and do not count.
        hear("tell me a story");
        until("Claude can be heard", () -> PhoneTest.<Boolean>inTalk("sounded"));
        Thread.sleep(500);
        talkOutLoud("u1");
        recorded();
        understand("this is part 2 of the tale");
        until("Claude goes on", () -> words().contains("Speaking"));
        Thread.sleep(500);
        talkOutLoud("u1");
        ears().triggerOnPartialResults(results("part 2"));
        assertTrue(words(), words().contains("Speaking"));
        recorded();
        understand("part 2");
        assertTrue(words(), words().contains("Speaking"));
        assertFalse(asked().contains("INTERRUPT"));
        assertFalse(asked().contains("| part 2"));
    }

    @Test
    public void goingOnBeforeClaudeAnswers() throws Exception {
        beginACall();
        hear("this one is slow");
        until("Claude thinks", () -> words().contains("Thinking") && asked().contains("this one is slow"));
        Thread.sleep(300);
        talkOutLoud("u0");
        recorded();
        understand("and quick");
        until("both parts arrive as one", () -> asked().contains("this is all of it"));
        assertTrue(asked(), asked().contains("| this one is slow and quick"));
        assertTrue(asked().contains("INTERRUPT"));
        press("End call");
    }

    @Test
    public void tappingStillStopsClaude() throws Exception {
        beginACall();
        hear("tell me a story");
        until("Claude can be heard", () -> PhoneTest.<Boolean>inTalk("sounded"));
        press("Interrupt and speak");
        until("it listens", () -> words().contains("Listening") && asked().contains("INTERRUPT"));
        hear("thanks");
        until("Claude gets it", () -> asked().contains("thanks"));
    }

    private boolean getsRecording() {
        return ears().getLastRecognizerIntent().getParcelableExtra("android.speech.extra.AUDIO_SOURCE") != null;
    }

    /** One turn of the person that ends in the same error every time. */
    private void loseATurn(int error) throws Exception {
        talkOutLoud("u1");
        recorded();
        for (int attempt = 0; attempt < 3; attempt++) {
            assertTrue("it gets the same recording again", getsRecording());
            ears().triggerOnError(error);
            idle(400);
        }
    }

    private int count(String all, String part) {
        return all.split(java.util.regex.Pattern.quote(part), -1).length - 1;
    }

    @Test
    public void aBadStartDoesNotEndTheRecordings() throws Exception {
        beginACall();
        loseATurn(SpeechRecognizer.ERROR_CLIENT);
        until("Claude asks again", () -> asked().contains("recognition missed it"));
        until("it listens", () -> words().contains("Listening"));
        assertTrue("the app still records", PhoneTest.<Boolean>inTalk("records"));
        hear("hello again");
        until("Claude gets it", () -> asked().contains("hello again"));
        assertTrue(getsRecording());
        press("End call");
        // Now it is known that the phone can do it, so no error takes that away.
        beginACall();
        for (int i = 0; i < 2; i++) {
            until("it listens", () -> words().contains("Listening"));
            loseATurn(SpeechRecognizer.ERROR_CLIENT);
        }
        assertTrue(PhoneTest.<Boolean>inTalk("records"));
    }

    @Test
    public void aSpeechServiceThatIsSlowToStart() throws Exception {
        beginACall();
        talkOutLoud("u1");
        recorded();
        SpeechRecognizer first = ShadowSpeechRecognizer.getLatestSpeechRecognizer();
        idle(5500);
        assertEquals("it has time to start", first, ShadowSpeechRecognizer.getLatestSpeechRecognizer());
        idle(1000);
        assertTrue("the recording is tried once more", getsRecording());
        assertTrue(first != ShadowSpeechRecognizer.getLatestSpeechRecognizer());
        understand("good morning");
        until("Claude gets it", () -> asked().contains("good morning"));
        assertTrue(PhoneTest.<Boolean>inTalk("records"));
    }

    @Test
    public void speechServiceThatTakesNoRecordings() throws Exception {
        for (int call = 1; call <= 3; call++) {
            beginACall();
            assertTrue("call " + call + " tries it again", PhoneTest.<Boolean>inTalk("records"));
            int before = count(asked(), "recognition missed it");
            loseATurn(SpeechRecognizer.ERROR_CLIENT);
            until("Claude asks again", () -> count(asked(), "recognition missed it") == before + 1);
            until("it listens", () -> words().contains("Listening"));
            loseATurn(SpeechRecognizer.ERROR_CLIENT);
            until("Claude asks once more", () -> count(asked(), "recognition missed it") == before + 2);
            until("it listens", () -> words().contains("Listening"));
            assertFalse("the service listens by itself", getsRecording());
            ears().triggerOnResults(results("hello number " + call));
            String said = "hello number " + call;
            until("Claude gets it", () -> asked().contains(said));
            until("a tap is the way to cut in", () -> words().contains("Tap the circle to interrupt"));
            press("End call");
        }
        beginACall();
        assertFalse("after three calls it is clear", getsRecording());
        press("End call");
        android.content.SharedPreferences saved = app.createDeviceProtectedStorageContext()
                .getSharedPreferences("settings", Context.MODE_PRIVATE);
        saved.edit().putLong("recordingsFailedAt", System.currentTimeMillis() - 25 * 3600 * 1000L).commit();
        beginACall();
        assertTrue("a day later it is tried again", PhoneTest.<Boolean>inTalk("records"));
    }

    @Test
    public void callsAndTheMainChatStartAtTheSameTime() throws Exception {
        File base = new File(app.getCacheDir(), "both");
        Method place = Class.forName("app.auracall.engine.Phone").getDeclaredMethod("placeProgram", Context.class, String.class, File.class);
        place.setAccessible(true);
        java.util.concurrent.ExecutorService two = java.util.concurrent.Executors.newFixedThreadPool(2);
        java.util.concurrent.Callable<Void> start = () -> {
            for (int i = 0; i < 60; i++) {
                place.invoke(null, app, "proot", new File(base, "bin/proot"));
                new app.auracall.core.Linux(base).prepare();
            }
            return null;
        };
        for (java.util.concurrent.Future<Void> one : two.invokeAll(Arrays.asList(start, start))) one.get();
        two.shutdown();
    }

    @Test
    public void mutingAndTheSpeaker() throws Exception {
        android.media.AudioManager audio = app.getSystemService(android.media.AudioManager.class);
        beginACall();
        assertEquals(android.media.AudioManager.MODE_IN_COMMUNICATION, audio.getMode());
        press("Mute");
        assertTrue(words(), words().contains("Muted") && words().contains("Unmute"));
        assertFalse("the microphone is closed", ReflectionHelpers.callInstanceMethod(PhoneTest.<Object>inTalk("microphone"), "isOpen"));
        picture("muted");
        press("Speaker");
        assertFalse(ReflectionHelpers.callInstanceMethod(PhoneTest.<Object>inTalk("microphone"), "isOpen"));
        press("Unmute");
        hear("hello there");
        until("Claude gets it", () -> asked().contains("hello there"));
        press("End call");
        assertEquals(android.media.AudioManager.MODE_NORMAL, audio.getMode());
    }

    // ---- Where the sound comes out ----

    private org.robolectric.shadows.ShadowAudioManager sounds() {
        return shadowOf(app.getSystemService(android.media.AudioManager.class));
    }

    /** Connects something that plays sound, as Android 16 tells it. */
    private android.media.AudioDeviceInfo connect(String name, int type) {
        android.media.AudioDeviceInfo device = org.robolectric.shadows.AudioDeviceInfoBuilder.newBuilder().setType(type).build();
        Object port = ReflectionHelpers.getField(device, "mPort");
        ReflectionHelpers.setField(android.media.AudioPort.class, port, "mName", name);
        ReflectionHelpers.setField(android.media.AudioPort.class, port, "mHandle", ReflectionHelpers.callConstructor(
                ReflectionHelpers.loadClass(getClass().getClassLoader(), "android.media.AudioHandle"),
                ReflectionHelpers.ClassParameter.from(int.class, name.hashCode() * 31 + type)));
        ReflectionHelpers.setField(android.media.AudioPort.class, port, "mRole", 2);
        if (type != android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP) sounds().addAvailableCommunicationDevice(device, true);
        sounds().addOutputDevice(device, true);
        idle(1000);
        return device;
    }

    private void disconnect(android.media.AudioDeviceInfo device) {
        sounds().removeAvailableCommunicationDevice(device, true);
        sounds().removeOutputDevice(device, true);
    }

    private android.media.AudioDeviceInfo phoneSpeaker() {
        android.media.AudioDeviceInfo speaker = connect("", android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER);
        connect("", android.media.AudioDeviceInfo.TYPE_BUILTIN_EARPIECE);
        return speaker;
    }

    private android.media.AudioDeviceInfo heardFrom() {
        return app.getSystemService(android.media.AudioManager.class).getCommunicationDevice();
    }

    /** Where each player that rings was sent. */
    private List<android.media.AudioDeviceInfo> ringsFrom() throws Exception {
        List<android.media.AudioDeviceInfo> places = new ArrayList<>();
        Object ring = ReflectionHelpers.getStaticField(Class.forName("app.auracall.engine.RingWorker"), "running");
        Object sound = ReflectionHelpers.getField(ring, "sound");
        List<android.media.MediaPlayer> players = ReflectionHelpers.getField(sound, "players");
        for (android.media.MediaPlayer player : players) places.add(player.getPreferredDevice());
        return places;
    }

    private void aRingtoneIsThere() {
        android.net.Uri tone = android.net.Uri.parse("content://settings/system/ringtone");
        for (int type : new int[] {android.media.RingtoneManager.TYPE_RINGTONE, android.media.RingtoneManager.TYPE_ALARM}) {
            android.media.RingtoneManager.setActualDefaultRingtoneUri(app, type, tone);
        }
        org.robolectric.shadows.ShadowMediaPlayer.setMediaInfoProvider(source -> new org.robolectric.shadows.ShadowMediaPlayer.MediaInfo(2000, 0));
    }

    @Test
    public void earbudsDoNotKeepAWakeUpCallToThemselves() throws Exception {
        aRingtoneIsThere();
        android.media.AudioDeviceInfo phone = phoneSpeaker();
        android.media.AudioDeviceInfo music = connect("Buds", android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP);
        android.media.AudioDeviceInfo buds = connect("Buds", android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO);
        assertEquals("", act("saveAlarm", "{\"time\":\"06:45\",\"kind\":\"call\",\"wake\":true}"));
        ring(due("fire"));
        assertEquals(Arrays.asList(phone, music), ringsFrom());
        open();
        answerNow();
        assertEquals("the talk is in the room too", phone, heardFrom());
        idle(3000);
        assertEquals(phone, heardFrom());
        press("Speaker");
        press("Buds");
        assertEquals("until the user wants it elsewhere", buds, heardFrom());
        press("End call");
    }

    @Test
    public void anAlarmRingsFromThePhone() throws Exception {
        aRingtoneIsThere();
        android.media.AudioDeviceInfo phone = phoneSpeaker();
        assertEquals("", act("saveAlarm", "{\"time\":\"12:15\",\"kind\":\"alarm\",\"label\":\"Lunch\"}"));
        ring(due("fire"));
        assertEquals(Arrays.asList(phone), ringsFrom());
    }

    @Test
    public void otherCallsStartInTheHeadset() throws Exception {
        aRingtoneIsThere();
        phoneSpeaker();
        android.media.AudioDeviceInfo helmet = connect("Helmet", android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO);
        ring(call());
        assertEquals("Android decides", Collections.singletonList(null), ringsFrom());
        answerNow();
        assertEquals(helmet, heardFrom());
    }

    @Test
    public void aCallIsNotTooLoudAtTheEar() throws Exception {
        android.media.AudioManager audio = app.getSystemService(android.media.AudioManager.class);
        shadowOf(app.getSystemService(android.os.PowerManager.class)).setIsWakeLockLevelSupported(android.os.PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK, true);
        int stream = android.media.AudioManager.STREAM_VOICE_CALL;
        int most = audio.getStreamMaxVolume(stream);
        phoneSpeaker();
        audio.setStreamVolume(stream, most, 0);
        beginACall();
        idle(400);
        assertEquals("at most", Math.round(most * 0.6f), audio.getStreamVolume(stream));
        assertTrue("a cheek presses nothing", atEar());
        press("Speaker");
        assertFalse(atEar());
        assertEquals("the ear's own volume is back before the sound goes elsewhere", most, audio.getStreamVolume(stream));
        idle(400);
        assertEquals(Math.round(most * 0.8f), audio.getStreamVolume(stream));
        press("Speaker");
        idle(400);
        assertEquals(Math.round(most * 0.6f), audio.getStreamVolume(stream));
        audio.setStreamVolume(stream, 2, 0);
        press("Speaker");
        idle(400);
        press("Speaker");
        idle(400);
        assertEquals("as the person left it there", 2, audio.getStreamVolume(stream));
        press("End call");
        assertFalse(atEar());
        assertEquals(most, audio.getStreamVolume(stream));

        audio.setStreamVolume(stream, 1, 0);
        beginACall();
        idle(400);
        assertEquals("who has it quieter keeps that", 1, audio.getStreamVolume(stream));
        press("End call");
    }

    private boolean atEar() throws Exception {
        android.os.PowerManager.WakeLock lock = ReflectionHelpers.getField(sound(), "atEar");
        return lock.isHeld();
    }

    @Test
    public void cuttingInWorksAtTheEarAndOnTheLoudspeaker() throws Exception {
        phoneSpeaker();
        for (float echo : new float[] {0.002f, 0.02f}) {
            Room.sentence = HearingTest.wav("c3");
            Room.echo = echo;
            beginACall();
            if (echo > 0.01) press("Speaker");
            assertEquals(echo > 0.01 ? "speaker" : "earpiece", ReflectionHelpers.callInstanceMethod(sound(), "route"));
            hear("tell me a story");
            until("Claude can be heard", () -> PhoneTest.<Boolean>inTalk("sounded"));
            Thread.sleep(800);
            assertFalse("not by its own echo", isSilent());
            talkOutLoud("u0");
            assertTrue(words(), words().contains("Listening") && isSilent());
            press("End call");
            Room.quiet();
        }
    }

    private static Object sound() throws Exception {
        return ReflectionHelpers.getField(ReflectionHelpers.getStaticField(Class.forName("app.auracall.engine.RingWorker"), "running"), "sound");
    }

    @Test
    public void choosingWhereToHearClaude() throws Exception {
        android.media.AudioDeviceInfo phone = phoneSpeaker();
        beginACall();
        assertEquals("a call begins at the ear", android.media.AudioDeviceInfo.TYPE_BUILTIN_EARPIECE, heardFrom().getType());
        press("Speaker");
        assertEquals(phone, heardFrom());
        press("Speaker");
        assertEquals("nothing else to choose", android.media.AudioDeviceInfo.TYPE_BUILTIN_EARPIECE, heardFrom().getType());
        press("Speaker");
        android.media.AudioDeviceInfo buds = connect("Buds", android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO);
        android.media.AudioDeviceInfo again = connect("Buds", 26);
        android.media.AudioDeviceInfo wired = connect("", android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET);
        assertEquals("a talk does not jump away", phone, heardFrom());
        press("Speaker \u25BE");
        assertTrue(words(), words().contains("Hear Claude from / Speaker / Earpiece / Buds / Headset / Another Bluetooth device"));
        picture("choice");
        assertTrue(screen.get().getWindow().getDecorView().isShown());
        press("Close");
        assertFalse(words().contains("Hear Claude from"));
        press("Speaker \u25BE");
        screen.get().onBackPressed();
        assertFalse("Back closes only the list", words().contains("Hear Claude from"));
        press("Speaker \u25BE");
        press("Headset");
        assertEquals(wired, heardFrom());
        press("Headset \u25BE");
        press("Buds");
        assertEquals("the newer kind of Bluetooth", again, heardFrom());
        assertTrue(words(), words().contains("Bluetooth \u25BE") && !words().contains("Hear Claude from"));
        picture("bluetooth");
        hear("hello there");
        until("Claude gets it", () -> asked().contains("hello there"));
        press("End call");
        assertEquals(null, heardFrom());
    }

    @Test
    @Config(shadows = {Room.Listener.class, Room.Loudspeaker.class, Room.Voice.class, Room.Switcher.class})
    public void anotherBluetoothDevice() throws Exception {
        android.media.AudioDeviceInfo phone = phoneSpeaker();
        android.media.AudioDeviceInfo buds = connect("Buds", android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO);
        beginACall();
        press("Bluetooth \u25BE");
        press("Speaker");
        assertEquals(phone, heardFrom());
        press("Speaker \u25BE");
        press("Another Bluetooth device");
        assertEquals("Android shows its list", 1, Room.lists);
        assertEquals(phone, heardFrom());
        disconnect(buds);
        assertEquals(connect("Scooter", android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO), heardFrom());
        press("End call");
    }

    @Test
    public void theCallFollowsAHeadset() throws Exception {
        android.media.AudioDeviceInfo phone = phoneSpeaker();
        android.media.AudioDeviceInfo buds = connect("Buds", android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO);
        beginACall();
        assertEquals(buds, heardFrom());
        // Another device takes over in Android's own list.
        disconnect(buds);
        android.media.AudioDeviceInfo scooter = connect("Scooter", android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO);
        assertEquals(scooter, heardFrom());
        press("Bluetooth \u25BE");
        assertTrue(words(), words().contains("Scooter") && !words().contains("Buds"));
        disconnect(scooter);
        idle(1000);
        assertEquals("nothing is lost when it is gone", phone, heardFrom());
        assertTrue("the open list keeps up: " + words(), words().contains("Hear Claude from") && !words().contains("Scooter"));
        press("Close");
        scooter = connect("Scooter", android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO);
        assertEquals("it is back", scooter, heardFrom());
        press("Bluetooth \u25BE");
        press("Earpiece");
        disconnect(scooter);
        connect("Buds", android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO);
        assertEquals("the user's choice stays", android.media.AudioDeviceInfo.TYPE_BUILTIN_EARPIECE, heardFrom().getType());
        hear("hello there");
        until("Claude gets it", () -> asked().contains("hello there"));
    }

    @Test
    public void comparingWhoUnderstandsBetter() throws Exception {
        assertFalse(state().getJSONObject("understanding").getBoolean("possible"));
        ShadowSpeechRecognizer.setIsOnDeviceRecognitionAvailable(true);
        assertTrue(state().getJSONObject("understanding").getBoolean("possible"));
        act("compare", "");
        Room.person("u3");
        until("it is heard", () -> state().getJSONObject("understanding").getString("message").equals("One moment."));
        understand("on the phone");
        idle(50);
        understand("in the service");
        until("both show", () -> state().getJSONObject("understanding").getString("service").equals("in the service"));
        assertEquals("on the phone", state().getJSONObject("understanding").getString("phone"));
        act("wordsStayOnPhone", "yes");
        assertTrue(state().getJSONObject("understanding").getBoolean("onPhone"));
        act("copyReport", "");
        String report = app.getSystemService(android.content.ClipboardManager.class).getPrimaryClip().getItemAt(0).getText().toString();
        assertFalse(report, report.contains("in the service"));
        beginACall();
        hear("hello there");
        until("Claude gets it", () -> asked().contains("hello there"));
    }

    @Test
    public void claudeOutOfReach() throws Exception {
        ring(call());
        open(new Intent(app, RingActivity.class).putExtra("answer", true));
        voiceWorks();
        hear("broken");
        until("the reason shows", () -> words().contains("Not signed in"));
        assertTrue(spoken().contains("I can't reach Claude"));
        picture("problem");
        press("End call");
        assertEquals(-1, minutesTo("again"));
    }

    @Test
    public void restartBeforeAndAfterTheFirstUnlock() throws Exception {
        act("saveAlarm", "{\"time\":\"06:45\",\"kind\":\"call\",\"label\":\"\",\"days\":[\"mon\",\"tue\",\"wed\",\"thu\",\"fri\",\"sat\",\"sun\"]}");
        alarms().getScheduledAlarms().clear();
        while (shadowOf(app).getNextStartedService() != null) { }
        AlarmManager manager = app.getSystemService(AlarmManager.class);
        manager.cancel(android.app.PendingIntent.getForegroundService(app, 1,
                new Intent(app, RingService.class).setAction("fire"), android.app.PendingIntent.FLAG_IMMUTABLE));
        assertEquals(-1, minutesTo("fire"));

        shadowOf(app.getSystemService(UserManager.class)).setUserUnlocked(false);
        new SystemReceiver().onReceive(app, new Intent(Intent.ACTION_LOCKED_BOOT_COMPLETED));
        assertTrue(minutesTo("fire") > 0);
        assertNull("Claude Code waits for the unlock", shadowOf(app).getNextStartedService());
        ring(due("fire"));
        open();
        slide(0.9f, true);
        idle(100);
        assertTrue(words(), words().contains("Unlock your phone. Calling again in 2 minutes"));

        shadowOf(app.getSystemService(UserManager.class)).setUserUnlocked(true);
        new SystemReceiver().onReceive(app, new Intent(Intent.ACTION_BOOT_COMPLETED));
        Intent started = shadowOf(app).getNextStartedService();
        while (started != null && !started.getComponent().getClassName().equals(RuntimeService.class.getName())) started = shadowOf(app).getNextStartedService();
        assertNotNull("the background service starts", started);
        ServiceController<RuntimeService> service = Robolectric.buildService(RuntimeService.class, started).create().startCommand(0, 1);
        until("Claude is ready", () -> state().getString("phase").equals("READY"));
        assertEquals("phone restart", state().getString("startedBy"));
        boolean timer = false;
        for (ShadowAlarmManager.ScheduledAlarm alarm : alarms().getScheduledAlarms()) {
            if (alarm.operation == null) continue;
            timer |= "app.auracall.CHECK".equals(shadowOf(alarm.operation).getSavedIntent().getAction());
        }
        assertTrue("the connection is checked while the phone sleeps", timer);
        act("stop", "");
        service.startCommand(0, 2);
        service.destroy();
        while (shadowOf(app).getNextStartedService() != null) { }
        new EventReceiver().onReceive(app, new Intent("app.auracall.CHECK"));
        service = Robolectric.buildService(RuntimeService.class, new Intent(app, RuntimeService.class).setAction("stop")).create().startCommand(0, 1);
        while (shadowOf(app).getNextStartedService() != null) { }
        new EventReceiver().onReceive(app, new Intent("app.auracall.CHECK"));
        assertNull("Stop means stop", shadowOf(app).getNextStartedService());
    }

    @Test
    public void badAlarmsAreRefused() throws Exception {
        assertTrue(act("saveAlarm", "{\"time\":\"25:00\"}").contains("not a real"));
        assertTrue(act("saveAlarm", "{\"time\":\"\"}").contains("24-hour"));
        assertEquals(0, state().getJSONArray("alarms").length());
    }

    @Test
    public void reportHoldsNothingPrivate() throws Exception {
        act("caller", CALLER);
        act("saveAlarm", "{\"time\":\"06:45\",\"kind\":\"call\",\"label\":\"Secret plan\",\"days\":[]}");
        act("copyAddress", "");
        android.content.ClipboardManager clip = app.getSystemService(android.content.ClipboardManager.class);
        String address = clip.getPrimaryClip().getItemAt(0).getText().toString();
        assertTrue(address, address.matches("https://ntfy\\.sh/aura-[0-9a-f]{40}"));
        act("copyReport", "");
        String report = clip.getPrimaryClip().getItemAt(0).getText().toString();
        assertTrue(report.contains("Android: 16 (API 36)"));
        for (String secret : new String[] {"Kiran", "Secret plan", address.substring(20)}) assertFalse(report.contains(secret));
        act("newAddress", "");
        act("copyAddress", "");
        assertFalse(address.equals(clip.getPrimaryClip().getItemAt(0).getText().toString()));
    }

    @Test
    public void aRelayOfOnesOwn() throws Exception {
        android.content.ClipboardManager clip = app.getSystemService(android.content.ClipboardManager.class);
        act("copyAddress", "");
        String before = clip.getPrimaryClip().getItemAt(0).getText().toString();
        for (String wrong : new String[] {"http://relay.example.com", "my relay", "localhost", "https://relay.example.com/aura-1", "https://a.example.com?x=1"}) {
            assertTrue(wrong, act("server", wrong).contains("not the address of a relay"));
        }
        assertEquals("", state().getString("server"));
        assertEquals("", act("server", " https://Aura-Relay.example.workers.dev/ "));
        assertEquals("https://aura-relay.example.workers.dev", state().getString("server"));
        act("copyAddress", "");
        String own = clip.getPrimaryClip().getItemAt(0).getText().toString();
        assertTrue(own, own.matches("https://aura-relay\\.example\\.workers\\.dev/aura-[0-9a-f]{40}"));
        assertFalse("a new address", own.endsWith(before.substring(before.lastIndexOf('/'))));
        assertEquals("", act("server", "aura-relay.example.workers.dev"));
        act("copyAddress", "");
        assertEquals("the same relay changes nothing", own, clip.getPrimaryClip().getItemAt(0).getText().toString());
        act("copyReport", "");
        String report = clip.getPrimaryClip().getItemAt(0).getText().toString();
        assertTrue(report, report.contains("over a relay"));
        assertFalse(report, report.contains("example"));

        assertEquals("", act("mainChat", "https://claude.ai/code/" + CHAT));
        act("testMainChat", "");
        until("the request has the relay", () -> file("sent").contains(own));
        assertEquals("", act("server", ""));
        act("copyAddress", "");
        assertTrue(clip.getPrimaryClip().getItemAt(0).getText().toString().startsWith("https://ntfy.sh/aura-"));
    }

    @Test
    public void aCallComesOverTheRelay() throws Exception {
        java.net.ServerSocket door = new java.net.ServerSocket(0, 5, java.net.InetAddress.getLoopbackAddress());
        List<String> asked = Collections.synchronizedList(new ArrayList<>());
        java.util.concurrent.BlockingQueue<String> messages = new java.util.concurrent.LinkedBlockingQueue<>();
        Thread relay = new Thread(() -> {
            while (!door.isClosed()) {
                try (java.net.Socket line = door.accept()) {
                    java.io.BufferedReader in = new java.io.BufferedReader(new java.io.InputStreamReader(line.getInputStream(), "US-ASCII"));
                    asked.add(in.readLine());
                    String key = "";
                    for (String header; !(header = in.readLine()).isEmpty(); ) if (header.startsWith("Sec-WebSocket-Key: ")) key = header.substring(19);
                    byte[] proof = java.security.MessageDigest.getInstance("SHA-1").digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").getBytes("US-ASCII"));
                    java.io.OutputStream out = line.getOutputStream();
                    out.write(("HTTP/1.1 101 Switching Protocols\r\nSec-WebSocket-Accept: " + java.util.Base64.getEncoder().encodeToString(proof) + "\r\n\r\n").getBytes("US-ASCII"));
                    byte[] text = messages.take().getBytes("UTF-8");
                    out.write(new byte[] {(byte) 0x81, 126, (byte) (text.length >> 8), (byte) text.length});
                    out.write(text);
                    out.flush();
                } catch (Exception ended) {
                    // The next connection is a new one.
                }
            }
        });
        relay.setDaemon(true);
        relay.start();
        Object store = ReflectionHelpers.callConstructor(Class.forName("app.auracall.engine.Store"), ReflectionHelpers.ClassParameter.from(android.content.Context.class, app));
        ReflectionHelpers.callInstanceMethod(store, "setServer", ReflectionHelpers.ClassParameter.from(String.class, "http://127.0.0.1:" + door.getLocalPort()));
        link = ReflectionHelpers.callConstructor(Class.forName("app.auracall.engine.Link"), ReflectionHelpers.ClassParameter.from(android.content.Context.class, app));
        until("the phone is connected", () -> ReflectionHelpers.<Boolean>callInstanceMethod(link, "isConnected"));
        assertTrue(asked.get(0), asked.get(0).matches("GET /aura-[0-9a-f]{40}/ws\\?since=[0-9]{10} HTTP/1\\.1"));
        messages.add(new JSONObject().put("event", "message").put("id", "m7").put("time", System.currentTimeMillis() / 1000)
                .put("message", "{\"type\":\"call\",\"say\":\"The parcel is here\"}").toString());
        until("the phone rings", () -> {
            Intent started = shadowOf(app).peekNextStartedService();
            return started != null && started.getComponent().getClassName().contains("Ring");
        });
        until("it comes back and asks for what is new", () -> asked.size() > 1 && asked.get(1).contains("/ws?since=m7 "));
        door.close();
    }
}
