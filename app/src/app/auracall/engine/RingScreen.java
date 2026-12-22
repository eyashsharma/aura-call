package app.auracall.engine;

import android.app.Activity;
import android.app.KeyguardManager;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.Paint;
import android.graphics.Canvas;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioDeviceInfo;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import app.auracall.Screen;
import app.auracall.core.Log;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/** The full screen for a ringing call or alarm, and for the call itself. */
final class RingScreen extends Screen {
    /** Long enough to see the slider finish before the call screen takes over. */
    private static final long AFTER_SLIDE = 1100;
    private static final long AFTER_END = 1900;

    private final Activity host;
    private final Handler main = new Handler(Looper.getMainLooper());
    private FrameLayout root;
    private RingWorker.Stage shown;
    private boolean slid;
    private boolean leaving;
    private final RingWorker.Watcher watcher = new RingWorker.Watcher() {
        @Override
        public void onRing() {
            refresh();
        }
    };

    // Parts of the call screen that change while it shows.
    private OrbView orb;
    private TextView timer;
    private TextView state;
    private TextView said;
    private TextView heard;
    private TextView mute;
    private TextView loud;
    private TextView allow;
    /** The list of places for the sound, while it is open. */
    private View choice;
    private String choices = "";
    private boolean askedNow;

    RingScreen(Activity host) {
        this.host = host;
    }

    @Override
    public void onCreate(Bundle saved) {
        if (Build.VERSION.SDK_INT >= 27) {
            host.setShowWhenLocked(true);
            host.setTurnScreenOn(true);
        } else {
            host.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                    | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON);
        }
        host.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        root = new FrameLayout(host) {
            private final Paint glow = new Paint();

            @Override
            protected void onDraw(Canvas canvas) {
                canvas.drawColor(Look.BLACK);
                float size = getWidth() * 1.1f;
                glow.setShader(new RadialGradient(getWidth() / 2f, getHeight() * 1.05f, size, 0x3d6bff4f, 0x006bff4f,
                        Shader.TileMode.CLAMP));
                canvas.drawRect(0, 0, getWidth(), getHeight(), glow);
            }
        };
        root.setWillNotDraw(false);
        root.setBackgroundColor(Color.BLACK);
        root.setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        host.getWindow().setStatusBarColor(Color.TRANSPARENT);
        host.getWindow().setNavigationBarColor(Color.TRANSPARENT);
        host.setContentView(root);
        root.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            @Override
            public WindowInsets onApplyWindowInsets(View view, WindowInsets insets) {
                view.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                        insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
                return insets;
            }
        });
        RingWorker.watch(watcher);
        onNewIntent(host.getIntent());
    }

    @Override
    public void onNewIntent(Intent intent) {
        leaving = false;
        slid = false;
        shown = null;
        main.removeCallbacksAndMessages(null);
        RingWorker ring = RingWorker.current();
        if (ring != null && intent != null && intent.getBooleanExtra(RingWorker.ANSWER, false)) {
            intent.removeExtra(RingWorker.ANSWER);
            ring.answer();
        }
        refresh();
    }

    @Override
    public void onResume() {
        RingWorker ring = RingWorker.current();
        if (ring != null && ring.talk() != null) {
            ring.talk().setVisible(true);
            // The user may be back from the phone's settings.
            if (Permissions.hasMicrophone(host)) ring.talk().microphoneAllowed();
        }
        if (ring != null || leaving) return;
        // The service may still be starting. With nothing to show after a moment, close.
        main.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (RingWorker.current() == null && !leaving) host.finish();
            }
        }, 2000);
    }

    @Override
    public void onPermissions(int request, String[] names, int[] results) {
        RingWorker ring = RingWorker.current();
        if (ring != null && ring.talk() != null && Permissions.hasMicrophone(host)) ring.talk().microphoneAllowed();
    }

    /** Android shows its question only on an unlocked phone, so the lock screen has to go first. */
    private void askForMicrophone() {
        KeyguardManager keyguard = host.getSystemService(KeyguardManager.class);
        if (!keyguard.isKeyguardLocked()) {
            Permissions.open(host, "microphone");
            return;
        }
        keyguard.requestDismissKeyguard(host, new KeyguardManager.KeyguardDismissCallback() {
            @Override
            public void onDismissSucceeded() {
                Permissions.open(host, "microphone");
            }
        });
    }

    @Override
    public void onStop() {
        RingWorker ring = RingWorker.current();
        if (ring != null && ring.talk() != null) ring.talk().setVisible(false);
    }

    @Override
    public void onDestroy() {
        main.removeCallbacksAndMessages(null);
        RingWorker.unwatch(watcher);
    }

    @Override
    public boolean onBack() {
        // A ringing phone needs an answer. During a call, Back leaves the screen and the call goes on.
        if (choice != null) {
            closeChoice();
            return true;
        }
        RingWorker ring = RingWorker.current();
        if (ring != null && ring.stage() == RingWorker.Stage.TALKING) host.moveTaskToBack(true);
        return ring != null;
    }

    @Override
    public boolean onKey(KeyEvent event) {
        RingWorker ring = RingWorker.current();
        boolean volume = event.getKeyCode() == KeyEvent.KEYCODE_VOLUME_DOWN || event.getKeyCode() == KeyEvent.KEYCODE_VOLUME_UP;
        if (ring == null || ring.stage() != RingWorker.Stage.RINGING || !volume) return false;
        if (event.getAction() == KeyEvent.ACTION_DOWN) ring.hush();
        return true;
    }

    // ---- What to show ----

    private void refresh() {
        RingWorker ring = RingWorker.current();
        if (ring == null || leaving) return;
        RingWorker.Stage stage = ring.stage();
        if (stage == RingWorker.Stage.ENDED || stage == RingWorker.Stage.STOPPED) {
            leave(ring.farewell(), stage == RingWorker.Stage.STOPPED && slid);
            return;
        }
        if (stage == RingWorker.Stage.RINGING && shown != stage) {
            shown = stage;
            host.setVolumeControlStream(Sound.RING_STREAM);
            slid = false;
            main.removeCallbacksAndMessages(null);
            showRinging(ring);
        }
        if (stage == RingWorker.Stage.ANSWERED && shown != stage) {
            shown = stage;
            showLine("Connecting");
        }
        if (stage == RingWorker.Stage.TALKING) {
            if (shown != stage) {
                shown = stage;
                host.setVolumeControlStream(Sound.CALL_STREAM);
                if (slid) {
                    main.postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            showTalk();
                        }
                    }, AFTER_SLIDE);
                } else {
                    showTalk();
                }
            } else {
                updateTalk();
            }
        }
    }

    private void leave(String farewell, boolean afterSlide) {
        leaving = true;
        main.removeCallbacksAndMessages(null);
        boolean words = !farewell.isEmpty();
        if (words) showLine(farewell);
        main.postDelayed(new Runnable() {
            @Override
            public void run() {
                host.finishAndRemoveTask();
            }
        }, words || afterSlide ? AFTER_END : 0);
    }

    private void showLine(String words) {
        choice = null;
        root.removeAllViews();
        TextView line = text(words, 26, Look.WHITE, true);
        line.setGravity(Gravity.CENTER);
        line.setPadding(dp(32), 0, dp(32), 0);
        root.addView(line, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
    }

    private void showRinging(final RingWorker ring) {
        final RingState state = ring.ring();
        choice = null;
        root.removeAllViews();
        LinearLayout column = column();
        if (state.isCall()) {
            OrbView circle = new OrbView(host);
            circle.show(OrbView.Mood.RINGING);
            column.addView(space(1));
            column.addView(circle, sized(220, 220));
            column.addView(gap(28));
            column.addView(name(new Store(host).caller(), 46));
            column.addView(text(state.wakes ? "Wake-up call" : "is calling", 18, Look.SOFT, false));
        } else {
            column.addView(space(1));
            TextView clock = name(LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm", Locale.US)), 104);
            clock.setText(Look.clock(clock.getText().toString()));
            column.addView(clock);
            column.addView(text("Alarm", 18, Look.SOFT, false));
        }
        if (!state.label.isEmpty()) {
            column.addView(gap(14));
            TextView label = text(state.label, 22, Look.WHITE, false);
            label.setMaxLines(3);
            label.setEllipsize(TextUtils.TruncateAt.END);
            column.addView(label);
        }
        column.addView(space(1.2f));
        column.addView(new SlideView(host, state.isCall() ? "Slide to answer" : "Slide to stop",
                state.isCall() ? "Connected" : "Alarm off", state.isCall(), new SlideView.Listener() {
                    @Override
                    public void onSlide() {
                        slid = true;
                        ring.answer();
                    }
                }), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        column.addView(gap(10));
        String other = !state.isCall() ? "Snooze " + RingWorker.SNOOZE_MINUTES + " minutes"
                : state.planned ? "Call me again in 5 minutes" : "Decline";
        TextView second = button(other, false);
        second.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                if (state.isCall()) ring.decline();
                else ring.snooze();
            }
        });
        column.addView(second, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(52)));
        column.addView(gap(20));
        root.addView(column);
    }

    private void showTalk() {
        final RingWorker ring = RingWorker.current();
        if (ring == null || ring.talk() == null) return;
        choice = null;
        root.removeAllViews();
        LinearLayout column = column();
        column.addView(gap(28));
        column.addView(name(new Store(host).caller(), 30));
        timer = text("", 22, Look.SOFT, true);
        column.addView(timer);
        column.addView(space(1));
        orb = new OrbView(host);
        orb.setContentDescription("Interrupt and speak");
        orb.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                if (ring.talk() != null) ring.talk().interrupt();
            }
        });
        column.addView(orb, sized(230, 230));
        column.addView(gap(18));
        state = text("", 18, Look.LIME, false);
        state.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        column.addView(state);
        column.addView(gap(14));
        said = text("", 20, Look.WHITE, false);
        said.setMaxLines(5);
        said.setEllipsize(TextUtils.TruncateAt.START);
        column.addView(said);
        column.addView(gap(10));
        heard = text("", 16, Look.SOFT, false);
        heard.setMaxLines(2);
        heard.setEllipsize(TextUtils.TruncateAt.START);
        column.addView(heard);
        allow = button("Turn on the microphone", false);
        allow.setTextColor(Look.INK);
        allow.setBackground(lit());
        allow.setVisibility(View.GONE);
        allow.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                askForMicrophone();
            }
        });
        column.addView(allow, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(56)));
        column.addView(space(1));
        LinearLayout row = new LinearLayout(host);
        mute = button("Mute", false);
        mute.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                if (ring.talk() != null) ring.talk().mute(!ring.talk().isMuted());
            }
        });
        loud = button("Speaker", false);
        loud.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                if (ring.sound().hasChoice()) openChoice(ring);
                else ring.playOn(null);
            }
        });
        TextView end = button("End call", true);
        end.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                ring.hangUp();
            }
        });
        for (TextView one : new TextView[] {mute, loud, end}) one.setPadding(dp(4), 0, dp(4), 0);
        row.addView(mute, third(0, 5));
        row.addView(loud, third(5, 5));
        row.addView(end, third(5, 0));
        column.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(64)));
        column.addView(gap(24));
        root.addView(column);
        updateTalk();
        tick();
    }

    private void updateTalk() {
        RingWorker ring = RingWorker.current();
        Talk talk = ring == null ? null : ring.talk();
        if (talk == null || state == null) return;
        switch (talk.isHearing() ? Talk.Turn.LISTENING : talk.turn()) {
            case CONNECTING:
                state.setText("Connecting");
                orb.show(OrbView.Mood.THINKING);
                break;
            case THINKING:
                state.setText("Thinking");
                orb.show(OrbView.Mood.THINKING);
                break;
            case SPEAKING:
                state.setText(talk.canCutIn() ? "Speaking. Just talk to cut in." : "Speaking. Tap the circle to interrupt.");
                orb.show(OrbView.Mood.SPEAKING);
                break;
            case LISTENING:
                state.setText("Listening");
                orb.show(OrbView.Mood.LISTENING);
                break;
            case MUTED:
                state.setText("Muted");
                orb.show(OrbView.Mood.STILL);
                break;
            case AWAY:
                state.setText("Paused");
                orb.show(OrbView.Mood.STILL);
                break;
            case NO_MICROPHONE:
                state.setText("The microphone is off");
                orb.show(OrbView.Mood.STILL);
                if (!askedNow) {
                    askedNow = true;
                    if (!host.getSystemService(KeyguardManager.class).isKeyguardLocked()) askForMicrophone();
                }
                break;
            default:
                state.setText("Tap the circle to try again");
                orb.show(OrbView.Mood.STILL);
        }
        said.setText(talk.problem().isEmpty() ? talk.said() : Log.clean(talk.problem()));
        heard.setText(talk.heard().isEmpty() ? "" : "You: " + talk.heard());
        allow.setVisibility(talk.turn() == Talk.Turn.NO_MICROPHONE ? View.VISIBLE : View.GONE);
        mute.setText(talk.isMuted() ? "Unmute" : "Mute");
        light(mute, talk.isMuted());
        Sound sound = ring.sound();
        loud.setText(sound.hasChoice() ? Sound.kind(sound.place()) + " \u25BE" : "Speaker");
        light(loud, sound.isLoud());
        if (choice != null && !choices.equals(choices(sound))) openChoice(ring);
    }

    /** Changes with everything that the list shows. */
    private static String choices(Sound sound) {
        StringBuilder all = new StringBuilder(Sound.kind(sound.place()));
        for (AudioDeviceInfo place : sound.places()) all.append(' ').append(place.getId());
        return all.toString();
    }

    /** Lets the user choose where the call comes out. */
    private void openChoice(final RingWorker ring) {
        closeChoice();
        final Sound sound = ring.sound();
        choices = choices(sound);
        LinearLayout list = column();
        list.setPadding(dp(16), dp(20), dp(16), dp(16));
        list.setClickable(true);
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(0xff141414);
        shape.setStroke(dp(1), 0xff333333);
        shape.setCornerRadius(dp(36));
        list.setBackground(shape);
        list.addView(text("Hear Claude from", 16, Look.SOFT, false));
        list.addView(gap(6));
        for (final AudioDeviceInfo place : sound.places()) {
            TextView one = choice(Sound.name(place), list);
            light(one, sound.place() != null && place.getId() == sound.place().getId());
            one.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    closeChoice();
                    ring.playOn(place);
                }
            });
        }
        if (sound.hasOtherBluetooth()) {
            choice("Another Bluetooth device", list).setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    closeChoice();
                    sound.chooseOtherBluetooth(host);
                }
            });
        }
        FrameLayout around = new FrameLayout(host);
        around.setBackgroundColor(0x99000000);
        around.setContentDescription("Close");
        around.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                closeChoice();
            }
        });
        FrameLayout.LayoutParams low = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        low.setMargins(dp(16), 0, dp(16), dp(20));
        around.addView(list, low);
        choice = around;
        root.addView(around, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private TextView choice(String words, LinearLayout list) {
        TextView one = button(words, false);
        one.setMaxLines(1);
        one.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(56));
        size.topMargin = dp(8);
        list.addView(one, size);
        return one;
    }

    private void closeChoice() {
        if (choice != null) root.removeView(choice);
        choice = null;
    }

    private void tick() {
        RingWorker ring = RingWorker.current();
        if (ring == null || ring.stage() != RingWorker.Stage.TALKING) return;
        long seconds = (SystemClock.elapsedRealtime() - ring.since()) / 1000;
        timer.setText(Look.clock(String.format(Locale.US, "%02d:%02d", seconds / 60, seconds % 60)));
        main.postDelayed(new Runnable() {
            @Override
            public void run() {
                tick();
            }
        }, 500);
    }

    // ---- Building blocks ----

    private LinearLayout column() {
        LinearLayout column = new LinearLayout(host);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setGravity(Gravity.CENTER_HORIZONTAL);
        column.setPadding(dp(24), 0, dp(24), 0);
        return column;
    }

    private TextView text(String words, int size, int color, boolean dots) {
        TextView view = new TextView(host);
        view.setText(words);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, size);
        view.setTextColor(color);
        view.setGravity(Gravity.CENTER);
        if (dots) view.setTypeface(Look.dots());
        return view;
    }

    /** Big dot lettering that shrinks until it fits. */
    private TextView name(String words, int size) {
        TextView view = text(words, size, Look.WHITE, true);
        view.setMaxLines(size > 90 ? 1 : 2);
        view.setEllipsize(TextUtils.TruncateAt.END);
        view.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        float room = host.getResources().getDisplayMetrics().widthPixels - dp(48);
        String[] parts = size > 90 ? new String[] {words} : words.split(" ");
        for (String part : parts) {
            while (view.getPaint().measureText(part) > room && view.getTextSize() > dp(20)) {
                view.setTextSize(TypedValue.COMPLEX_UNIT_PX, view.getTextSize() * 0.94f);
            }
        }
        return view;
    }

    private TextView button(String words, boolean stop) {
        TextView view = text(words, 17, Look.WHITE, false);
        GradientDrawable shape = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                stop ? new int[] {0xffff5a4f, 0xffd92c20} : new int[] {0xff1f1f1f, 0xff0c0c0c});
        shape.setCornerRadius(dp(32));
        if (!stop) shape.setStroke(dp(1), 0xff333333);
        view.setBackground(shape);
        view.setPadding(dp(26), 0, dp(26), 0);
        view.setClickable(true);
        view.setFocusable(true);
        return view;
    }

    /** Shows whether a button that switches something is on. */
    private void light(TextView view, boolean on) {
        if (view.isSelected() == on) return;
        view.setSelected(on);
        view.setTextColor(on ? Look.INK : Look.WHITE);
        view.setBackground(on ? lit() : button("", false).getBackground());
    }

    private GradientDrawable lit() {
        GradientDrawable shape = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[] {Look.GREEN, Look.LIME});
        shape.setCornerRadius(dp(32));
        return shape;
    }

    private LinearLayout.LayoutParams third(int left, int right) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1);
        params.leftMargin = dp(left);
        params.rightMargin = dp(right);
        return params;
    }

    private LinearLayout.LayoutParams sized(int width, int height) {
        return new LinearLayout.LayoutParams(dp(width), dp(height));
    }

    private View gap(int height) {
        View view = new View(host);
        view.setLayoutParams(sized(1, height));
        return view;
    }

    private View space(float weight) {
        View view = new View(host);
        view.setLayoutParams(new LinearLayout.LayoutParams(1, 0, weight));
        return view;
    }

    private int dp(int size) {
        return Math.round(Look.dp(host, size));
    }
}
