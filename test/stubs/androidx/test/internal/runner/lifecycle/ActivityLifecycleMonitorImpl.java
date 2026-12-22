package androidx.test.internal.runner.lifecycle;
import java.util.*;
import android.app.*;
import android.content.*;
import android.os.*;
import androidx.test.runner.lifecycle.*;
public final class ActivityLifecycleMonitorImpl implements ActivityLifecycleMonitor { private final Map<Activity,Stage> m=new WeakHashMap<Activity,Stage>(); private final List<ActivityLifecycleCallback> l=new ArrayList<ActivityLifecycleCallback>();
public void addLifecycleCallback(ActivityLifecycleCallback c){l.add(c);} public void removeLifecycleCallback(ActivityLifecycleCallback c){l.remove(c);} public Stage getLifecycleStageOf(Activity a){return m.get(a);} public Collection<Activity> getActivitiesInStage(Stage s){List<Activity> r=new ArrayList<Activity>();for(Map.Entry<Activity,Stage> e:m.entrySet())if(e.getValue()==s)r.add(e.getKey());return r;}
public void signalLifecycleChange(Stage s, Activity a){m.put(a,s);for(ActivityLifecycleCallback c:l)c.onActivityLifecycleChanged(a,s);} }
