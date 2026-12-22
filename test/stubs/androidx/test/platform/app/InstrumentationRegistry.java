package androidx.test.platform.app;
import java.util.*;
import android.app.*;
import android.content.*;
import android.os.*;
public final class InstrumentationRegistry { private static Instrumentation I; public static Instrumentation getInstrumentation(){return I;} public static void registerInstance(Instrumentation i, Bundle b){I=i;} }
