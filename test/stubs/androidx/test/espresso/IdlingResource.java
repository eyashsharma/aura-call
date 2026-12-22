package androidx.test.espresso;
import java.util.*;
import android.app.*;
import android.content.*;
import android.os.*;
public interface IdlingResource { String getName(); boolean isIdleNow(); void registerIdleTransitionCallback(ResourceCallback c); interface ResourceCallback { void onTransitionToIdle(); } }
