package app.auracall;

import android.content.Intent;
import android.os.Bundle;
import android.view.KeyEvent;

/** One activity's behavior. */
public abstract class Screen {
    public void onCreate(Bundle saved) {}

    public void onNewIntent(Intent intent) {}

    public void onResume() {}

    public void onPause() {}

    public void onStop() {}

    public void onDestroy() {}

    /** Returns true when the press was used. */
    public boolean onBack() {
        return false;
    }

    /** Returns true when the key was used. */
    public boolean onKey(KeyEvent event) {
        return false;
    }

    public void onResult(int request, int result, Intent data) {}

    public void onPermissions(int request, String[] names, int[] results) {}
}
