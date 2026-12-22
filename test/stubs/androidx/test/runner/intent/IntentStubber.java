package androidx.test.runner.intent;
import java.util.*;
import android.app.*;
import android.content.*;
import android.os.*;
public interface IntentStubber { Instrumentation.ActivityResult getActivityResultForIntent(Intent i); }
