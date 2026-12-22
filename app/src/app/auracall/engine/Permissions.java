package app.auracall.engine;

import android.Manifest;
import android.app.Activity;
import android.app.NotificationManager;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.PowerManager;
import android.provider.Settings;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** What calls and alarms need from the phone, in plain words. */
final class Permissions {
    static final int MICROPHONE_REQUEST = 11;

    private Permissions() {}

    static JSONArray describe(Context context) throws JSONException {
        return new JSONArray()
                .put(item("microphone", "Microphone", "Claude cannot hear you yet.", "So Claude can hear you on a call.",
                        hasMicrophone(context), true))
                .put(item("notifications", "Notifications", "Calls cannot show on the screen yet.", "Android needs these to show a call or alarm. "
                        + "Keep \"Calls and alarms\" on.", Notices.canRing(context), true))
                .put(item("fullscreen", "Full-screen calls", "Calls do not fill a locked screen yet.", "So a call or alarm fills the screen when the phone is locked.",
                        canFillScreen(context), true))
                .put(item("battery", "Run in the background", "Calls can be late while the phone sleeps.", "So calls still arrive when the phone has been asleep for hours.",
                        context.getSystemService(PowerManager.class).isIgnoringBatteryOptimizations(context.getPackageName()), true))
                .put(item("overlay", "Show over other apps", "", "So a call fills the screen while you use the phone. "
                        + "Without it you get a banner. If Android says that this setting is restricted, open the app's info page, "
                        + "tap the three dots at the top, choose Allow restricted settings, and try again.",
                        Settings.canDrawOverlays(context), false));
    }

    static boolean hasMicrophone(Context context) {
        return context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
    }

    /** @param lack what goes wrong without it, for the one line on the home screen */
    private static JSONObject item(String key, String title, String lack, String why, boolean on, boolean needed)
            throws JSONException {
        return new JSONObject().put("key", key).put("title", title).put("lack", lack).put("why", why).put("on", on).put("needed", needed);
    }

    static void open(Activity host, String key) {
        Uri app = Uri.parse("package:" + host.getPackageName());
        if (key.equals("microphone")) {
            Store store = new Store(host);
            boolean refused = store.askedForMicrophone() && !host.shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO);
            store.setAskedForMicrophone();
            // After two refusals Android no longer asks, and only its settings page helps.
            if (refused) show(host, new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, app));
            else host.requestPermissions(new String[] {Manifest.permission.RECORD_AUDIO}, MICROPHONE_REQUEST);
        } else if (key.equals("notifications")) {
            show(host, new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, host.getPackageName()));
        } else if (key.equals("fullscreen")) {
            show(host, new Intent("android.settings.MANAGE_APP_USE_FULL_SCREEN_INTENT", app));
        } else if (key.equals("battery")) {
            show(host, new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, app));
        } else if (key.equals("overlay")) {
            show(host, new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, app));
        } else if (key.equals("info")) {
            show(host, new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, app));
        } else if (key.equals("voices")) {
            show(host, new Intent("com.android.settings.TTS_SETTINGS"));
        }
    }

    private static void show(Activity host, Intent intent) {
        try {
            host.startActivity(intent);
        } catch (ActivityNotFoundException missing) {
            host.startActivity(new Intent(Settings.ACTION_SETTINGS));
        }
    }

    /** Android 14 added this switch, and older versions always allow it. */
    private static boolean canFillScreen(Context context) {
        if (Build.VERSION.SDK_INT < 34) return true;
        try {
            return (Boolean) NotificationManager.class.getMethod("canUseFullScreenIntent")
                    .invoke(context.getSystemService(NotificationManager.class));
        } catch (ReflectiveOperationException missing) {
            return true;
        }
    }
}
