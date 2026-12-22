package androidx.test.runner.lifecycle;
import java.util.*;
import android.app.*;
import android.content.*;
import android.os.*;
public final class ActivityLifecycleMonitorRegistry { private static ActivityLifecycleMonitor I; public static void registerInstance(ActivityLifecycleMonitor m){I=m;} public static ActivityLifecycleMonitor getInstance(){return I;} }
