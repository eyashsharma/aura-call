package app.auracall.engine;

import android.app.Activity;
import android.app.role.RoleManager;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import app.auracall.MainActivity;
import app.auracall.Screen;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Starts a talk when the user holds the power button, and is gone at once.
 * Android can hand an assistant the text on the screen. Nothing here reads it.
 */
final class AssistScreen extends Screen {
    static final String ACTIVITY = "app.auracall.AssistActivity";

    private final Activity host;

    AssistScreen(Activity host) {
        this.host = host;
    }

    @Override
    public void onCreate(Bundle saved) {
        if (saved == null) open();
        host.finish();
    }

    @Override
    public void onNewIntent(Intent intent) {
        open();
        host.finish();
    }

    private void open() {
        RingWorker current = RingWorker.current();
        // Other apps can open this too, but only the chosen assistant may start to listen.
        boolean ready = isChosen(host) && Permissions.hasMicrophone(host) && Brain.get(host).isInstalled();
        if (current == null && !ready) {
            host.startActivity(new Intent(host, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            return;
        }
        // A call that is on or rings only comes to the front.
        if (current == null) {
            Brain.LOG.add("Held the power button");
            RingWorker.send(host, RingWorker.TALK);
        }
        host.startActivity(Notices.ringScreen(host));
    }

    static JSONObject describe(Context context) throws JSONException {
        return new JSONObject().put("there", isThere(context)).put("on", isChosen(context));
    }

    /** An older installation does not have the part that Android opens. */
    private static boolean isThere(Context context) {
        try {
            context.getPackageManager().getActivityInfo(new ComponentName(context.getPackageName(), ACTIVITY), 0);
            return true;
        } catch (PackageManager.NameNotFoundException older) {
            return false;
        }
    }

    private static boolean isChosen(Context context) {
        if (Build.VERSION.SDK_INT >= 29) {
            RoleManager roles = context.getSystemService(RoleManager.class);
            return roles != null && roles.isRoleHeld(RoleManager.ROLE_ASSISTANT);
        }
        String chosen = Settings.Secure.getString(context.getContentResolver(), "assistant");
        return chosen != null && chosen.startsWith(context.getPackageName() + "/");
    }

    /** Only the user can choose the assistant, on a page of the phone. */
    static void choose(Activity host) {
        for (String page : new String[] {Settings.ACTION_VOICE_INPUT_SETTINGS, Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS}) {
            try {
                host.startActivity(new Intent(page));
                return;
            } catch (ActivityNotFoundException missing) {
                Brain.LOG.add("This phone has no page " + page);
            }
        }
    }
}
