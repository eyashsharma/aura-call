package app.auracall;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.KeyEvent;

/** Hands an activity's events to the engine. */
abstract class ShellActivity extends Activity {
    private Screen screen;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        screen = Shell.engine(this).screen(this);
        screen.onCreate(saved);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        screen.onNewIntent(intent);
    }

    @Override
    protected void onResume() {
        super.onResume();
        screen.onResume();
    }

    @Override
    protected void onPause() {
        screen.onPause();
        super.onPause();
    }

    @Override
    protected void onStop() {
        screen.onStop();
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        screen.onDestroy();
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (!screen.onBack()) super.onBackPressed();
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        return screen.onKey(event) || super.dispatchKeyEvent(event);
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        screen.onResult(request, result, data);
    }

    @Override
    public void onRequestPermissionsResult(int request, String[] names, int[] results) {
        super.onRequestPermissionsResult(request, names, results);
        screen.onPermissions(request, names, results);
    }
}
