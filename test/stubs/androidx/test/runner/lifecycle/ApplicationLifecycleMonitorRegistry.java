package androidx.test.runner.lifecycle;
import java.util.*;
import android.app.*;
import android.content.*;
import android.os.*;
public final class ApplicationLifecycleMonitorRegistry { private static ApplicationLifecycleMonitor I; public static void registerInstance(ApplicationLifecycleMonitor m){I=m;} public static ApplicationLifecycleMonitor getInstance(){return I;} }
