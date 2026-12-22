package androidx.test.espresso;
import java.util.*;
import android.app.*;
import android.content.*;
import android.os.*;
public final class IdlingRegistry { private static final IdlingRegistry I=new IdlingRegistry(); public static IdlingRegistry getInstance(){return I;} public Collection<Looper> getLoopers(){return new ArrayList<Looper>();} public Collection<IdlingResource> getResources(){return new ArrayList<IdlingResource>();} }
