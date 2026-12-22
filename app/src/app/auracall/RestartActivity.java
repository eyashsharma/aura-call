package app.auracall;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Process;

/** Runs in a process of its own, ends the main one and opens the app again, so an update takes effect. */
public final class RestartActivity extends Activity {
    private static final String PID = "pid";

    public static void restart(Context context) {
        context.startActivity(new Intent(context, RestartActivity.class)
                .putExtra(PID, Process.myPid()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        Process.killProcess(getIntent().getIntExtra(PID, -1));
        startActivity(new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
        finish();
        Runtime.getRuntime().exit(0);
    }
}
