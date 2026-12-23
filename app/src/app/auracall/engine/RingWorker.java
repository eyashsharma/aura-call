package app.auracall.engine;

import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.media.AudioDeviceInfo;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.telecom.DisconnectCause;
import app.auracall.Worker;
import app.auracall.core.AlarmPlan;
import java.io.File;
import java.util.List;

/** Rings until someone reacts, rings again when nobody does, and holds the call. */
final class RingWorker extends Worker {
    static final String FIRE = "fire";
    static final String RING = "ring";
    static final String AGAIN = "again";
    static final String ANSWER = "answer";
    static final String DECLINE = "decline";
    static final String SNOOZE = "snooze";
    static final String HANG_UP = "hang-up";
    static final String TALK = "talk";
    static final String ID = "id";

    enum Stage { RINGING, ANSWERED, STOPPED, TALKING, ENDED }

    /** Hears that the screen should be drawn again. */
    interface Watcher {
        void onRing();
    }

    private static final long RING_MILLIS = 3 * 60 * 1000L;
    /** By then the phone app shows the call, or this app does. */
    private static final long PHONE_APP_MILLIS = 3000;
    private static final long SOUND_MILLIS = 1000;
    private static final long FIRST_WORDS_MILLIS = 5000;
    private static final long WORDS_AGAIN_MILLIS = 30000;
    private static final long LAST_LOOK_MILLIS = 2500;
    /** The call screen opens within this time, or Android does not allow it. */
    private static final long SCREEN_MILLIS = 1500;
    /** The call screen covers the phone app before that closes. */
    private static final long COVER_MILLIS = 600;
    /** Android needs a moment to give back the sound. */
    private static final long HAND_OVER_MILLIS = 300;
    private static final int MOST_ROUNDS = 6;
    private static final int MINUTES_AFTER_MISS = 2;
    private static final int MINUTES_AFTER_DECLINE = 5;
    static final int SNOOZE_MINUTES = 10;

    private static RingWorker running;
    private static Watcher watcher;

    private final Service host;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Sound sound;
    private final PowerManager.WakeLock wakeLock;
    private RingState ring;
    private Stage stage;
    private Talk talk;
    /** The call as Android knows it while it rings, or null. */
    private Telephone telephone;
    /** What the notification says about the microphone. */
    private boolean unheard;
    /** The call was answered elsewhere, so the call screen has to come first. */
    private boolean elsewhere;
    private long since;
    private String farewell = "";

    RingWorker(Service host) {
        this.host = host;
        sound = new Sound(host);
        wakeLock = host.getSystemService(PowerManager.class)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "auracall:ring");
        wakeLock.setReferenceCounted(false);
    }

    /** The ring or call under way, or null. Main thread only. */
    static RingWorker current() {
        return running != null && running.ring != null ? running : null;
    }

    static void watch(Watcher next) {
        watcher = next;
    }

    /** Stops telling this watcher, unless a newer one has taken its place. */
    static void unwatch(Watcher old) {
        if (watcher == old) watcher = null;
    }

    /** Hangs up once Claude has finished speaking. Returns false when there is no call. */
    static boolean endAfterSpeaking() {
        final RingWorker worker = running;
        if (worker == null || worker.stage != Stage.TALKING) return false;
        worker.main.post(new Runnable() {
            @Override
            public void run() {
                if (worker.talk != null) worker.talk.endAfterSpeaking();
            }
        });
        return true;
    }

    /** Rings this phone for a call from outside. */
    static void ring(Context context, String say) {
        RingState ring = new RingState();
        ring.say = say;
        context.startForegroundService(ring.write(new Intent(context, app.auracall.RingService.class).setAction(RING)));
    }

    /**
     * Tells the call under way that the main chat answered. Returns true when a call will pass the
     * answer on: this one now, or the one that rings once it is picked up. Main thread only.
     *
     * @param call true when the main chat wants the phone to ring
     */
    static boolean newsCame(boolean call) {
        RingWorker worker = current();
        if (worker == null || !worker.ring.isCall()) return false;
        if (worker.stage == Stage.TALKING && worker.talk != null) {
            // Nobody is on the line, so the call rings and takes its place.
            if (call && worker.talk.isStale()) return false;
            worker.wasInCall();
            String news = Contact.get(worker.host).takeNews();
            if (!news.isEmpty()) worker.talk.passOn(Prompts.fromMainChat(news));
            return true;
        }
        return worker.stage == Stage.RINGING;
    }

    static void send(Context context, String action) {
        context.startForegroundService(new Intent(context, app.auracall.RingService.class).setAction(action));
    }

    RingState ring() {
        return ring;
    }

    Stage stage() {
        return stage;
    }

    Talk talk() {
        return talk;
    }

    /** When the talk began, in milliseconds since the phone started. */
    long since() {
        return since;
    }

    /** One line that says what happens next, after the ring or call is over. */
    String farewell() {
        return farewell;
    }

    @Override
    public void onCreate() {
        running = this;
    }

    @Override
    public int onStart(Intent intent, int flags, int startId) {
        String action = intent == null || intent.getAction() == null ? "" : intent.getAction();
        RingState asked = asked(action, intent);
        // Android expects a notification for every start, also when there is nothing to ring.
        if (ring == null) {
            host.startForeground(Notices.RING_ID, asked != null && !action.equals(TALK)
                    ? Notices.ringing(host, asked, title(asked)) : Notices.status(host, "Ready"));
        }
        if (asked != null) {
            if (ring == null) {
                if (action.equals(TALK)) talkNow(asked);
                else ringNow(asked);
            } else if (!action.equals(TALK)) {
                whileBusy(asked);
            }
        } else if (ring != null && stage == Stage.RINGING) {
            if (action.equals(ANSWER)) answer();
            else if (action.equals(DECLINE)) decline();
            else if (action.equals(SNOOZE)) snooze();
        } else if (ring != null && action.equals(HANG_UP)) {
            hangUp();
        }
        if (ring == null) {
            host.stopForeground(true);
            host.stopSelf();
        }
        return Service.START_NOT_STICKY;
    }

    private RingState asked(String action, Intent intent) {
        if (action.equals(RING) || action.equals(AGAIN)) return RingState.read(intent);
        RingState asked = new RingState();
        if (action.equals(TALK)) return asked;
        if (!action.equals(FIRE)) return null;
        List<AlarmPlan> due = Alarms.due(host, String.valueOf(intent.getStringExtra(ID)));
        if (due.isEmpty()) {
            Alarms.schedule(host);
            return null;
        }
        // Alarms for the same minute ring together. A wake-up call among them makes it a call.
        asked.kind = RingState.ALARM;
        for (AlarmPlan plan : due) {
            Alarms.rang(host, plan);
            if (plan.kind.equals(AlarmPlan.CALL)) asked.kind = RingState.CALL;
            // The words of the most urgent one come first.
            if (asked.line.isEmpty() || plan.wakes() || plan.kind.equals(AlarmPlan.CALL) && !asked.wakes) {
                asked.line = Lines.of(host, plan);
                asked.repeat = Lines.again(host, plan);
            }
            asked.wakes |= plan.wakes();
            if (!plan.label.isEmpty()) asked.label += (asked.label.isEmpty() ? "" : ", ") + plan.label;
        }
        asked.planned = asked.isCall();
        return asked;
    }

    /** Something wants to ring while there is a ring or a call already. Nothing gets lost silently. */
    private void whileBusy(RingState asked) {
        if (stage == Stage.TALKING && talk != null && talk.isStale()) {
            Brain.LOG.add("The open call was idle, so it made room for a new one");
            dropCall();
            ringNow(asked);
        } else if (!asked.isCall() || asked.planned) {
            Alarms.again(host, asked, 1);
        } else if (stage == Stage.TALKING && talk != null) {
            Brain.LOG.add("A call came in during a call");
            if (!asked.say.isEmpty()) talk.passOn(asked.say);
            if (asked.round == 1) wasInCall();
        } else {
            Brain.LOG.add("A call came in while the phone was ringing");
            if (!asked.say.isEmpty()) ring.say = asked.say;
            if (!ring.isCall() && asked.round == 1 && Main.isUnlocked(host)) {
                Contact.get(host).lastCallResult("it did not ring, because an alarm was ringing on " + Contact.now() + ".");
            }
        }
    }

    /** Tells the main chat what came of its calls, if there are any. */
    private void result(String words, boolean inCall) {
        if (Main.isUnlocked(host)) Contact.get(host).callResult(words, inCall);
    }

    private void wasInCall() {
        result("the user was on a call with Claude, so it did not ring. Claude passes it on in that call, on " + Contact.now() + ".", true);
    }

    private String title(RingState state) {
        return state.isCall() ? new Store(host).caller() : "Alarm";
    }

    // ---- Ringing ----

    private void ringNow(RingState asked) {
        ring = asked;
        stage = Stage.RINGING;
        elsewhere = false;
        Lines.stop();
        wakeLock.acquire(60 * 60 * 1000L);
        Brain.LOG.add((ring.isCall() ? "Call" : "Alarm") + " ringing, round " + ring.round);
        // A planned call has to be heard and to come back, so it stays with this app.
        telephone = ring.isCall() && !ring.planned && Main.isUnlocked(host) ? Telephone.ring(host, title(ring), new Buttons()) : null;
        if (telephone != null && telephone.isInPhoneApp()) leaveItToThePhoneApp();
        else show();
        if (!ring.isCall()) main.postDelayed(speakAlarm, FIRST_WORDS_MILLIS);
        if (ring.isCall() && Main.isUnlocked(host)) {
            Brain.get(host).prepareCall();
            MadeVoice.warm(host);
        }
        main.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (stage == Stage.RINGING) missed();
            }
        }, RING_MILLIS);
        tell();
    }

    /** Tells what the alarm is for, every now and then while it rings. */
    private final Runnable speakAlarm = new Runnable() {
        @Override
        public void run() {
            if (stage != Stage.RINGING || !Main.isUnlocked(host)) return;
            File words = Lines.sound(host, ring.line);
            if (words != null) sound.speak(words);
            main.postDelayed(this, WORDS_AGAIN_MILLIS);
        }
    };

    private void show() {
        host.startForeground(Notices.RING_ID, Notices.ringing(host, ring, title(ring)));
        // Opens the full screen at once when Android allows it: while this app shows, or with
        // the permission to show over other apps. Otherwise the notification opens it.
        host.startActivity(Notices.ringScreen(host));
        // Earbuds that are still connected must not be all that rings.
        sound.ring(ring.isCall(), !ring.isCall() || ring.wakes);
    }

    private void leaveItToThePhoneApp() {
        host.startForeground(Notices.RING_ID, Notices.status(host, title(ring) + " is calling"));
        // The phone app keeps quiet on a silent phone, and Claude's calls never do.
        if (sound.isPhoneSilent()) sound.ring(true, false);
        final Telephone mine = telephone;
        main.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (stage == Stage.RINGING && telephone == mine && !mine.isConnected()) Telephone.refused();
            }
        }, PHONE_APP_MILLIS);
    }

    /** What happens to the call outside of this app. */
    private final class Buttons implements Telephone.Owner {
        private final RingState mine = ring;

        @Override
        public void onAnswer() {
            if (ring != mine || stage != Stage.RINGING) return;
            elsewhere = true;
            sound.quiet();
            // Android gives the microphone to a call that rang by itself once the call screen has shown. That answers as soon as it is there.
            host.startActivity(Notices.ringScreen(host).putExtra(ANSWER, true));
            main.postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (ring != mine || stage != Stage.RINGING) return;
                    if (watcher == null) Brain.LOG.add("The call screen did not open by itself");
                    answer();
                }
            }, SCREEN_MILLIS);
        }

        @Override
        public void onEnd() {
            if (ring != mine || stage != Stage.RINGING && stage != Stage.ANSWERED) return;
            Brain.LOG.add("Call ended in the phone app");
            over("");
        }

        @Override
        public void onDecline() {
            if (ring == mine) decline();
        }

        @Override
        public void onRefused() {
            if (ring != mine || stage != Stage.RINGING || !telephone.isInPhoneApp()) return;
            sound.quiet();
            show();
        }
    }

    private void letGo(int cause) {
        if (telephone != null) telephone.close(cause);
        telephone = null;
    }

    /** Silences a call that nobody planned. The screen keeps ringing without sound. */
    void hush() {
        if (stage == Stage.RINGING && ring.isCall() && !ring.planned) sound.quiet();
    }

    void answer() {
        if (stage != Stage.RINGING) return;
        main.removeCallbacksAndMessages(null);
        Brain.LOG.add(ring.isCall() ? "Answered" : "Alarm stopped");
        if (ring.isCall()) {
            stage = Stage.ANSWERED;
            result("the user picked up on " + Contact.now() + ".", true);
            if (elsewhere) {
                tell();
                handOver();
                return;
            }
            boolean shared = telephone != null;
            letGo(DisconnectCause.ANSWERED_ELSEWHERE);
            beginTalk(Prompts.opening(ring));
            if (shared) keepTheSound();
        } else {
            stage = Stage.STOPPED;
            over("");
        }
    }

    /** The phone app closes behind the call screen, and then the talk begins. */
    private void handOver() {
        main.postDelayed(new Runnable() {
            @Override
            public void run() {
                letGo(DisconnectCause.LOCAL);
                main.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        beginTalk(Prompts.opening(ring));
                        keepTheSound();
                        keepTheScreen(SOUND_MILLIS);
                        keepTheScreen(LAST_LOOK_MILLIS);
                    }
                }, HAND_OVER_MILLIS);
            }
        }, telephone != null && telephone.isInPhoneApp() ? COVER_MILLIS : 0);
    }

    /** When a phone call ends, the phone app or another one may put a page of its own on top. */
    private void keepTheScreen(long millis) {
        main.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (stage != Stage.TALKING || talk == null || talk.isVisible() && watcher != null) return;
                Brain.LOG.add("Bringing the call screen back");
                host.startActivity(Notices.ringScreen(host));
            }
        }, millis);
    }

    /** Android may still be giving up the sound of the ringing, and change the speaker as it does. */
    private void keepTheSound() {
        main.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (stage == Stage.TALKING) sound.talkAgain();
            }
        }, SOUND_MILLIS);
    }

    void decline() {
        if (stage != Stage.RINGING) return;
        Brain.LOG.add("Declined");
        if (ring.planned) ringLater(MINUTES_AFTER_DECLINE);
        else {
            result("the user declined it on " + Contact.now() + ".", false);
            over("");
        }
    }

    void snooze() {
        if (stage != Stage.RINGING) return;
        Brain.LOG.add("Snoozed");
        ring.round = 0;
        ringLater(SNOOZE_MINUTES);
    }

    private void missed() {
        Brain.LOG.add("Nobody reacted");
        ringLater(MINUTES_AFTER_MISS);
    }

    private void ringLater(int minutes) {
        ringLater(minutes, "");
    }

    private void ringLater(int minutes, String advice) {
        String name = ring.isCall() ? "Call from " + title(ring) : "Alarm";
        if (ring.round >= MOST_ROUNDS) {
            if (ring.isCall()) result("nobody picked up. The phone rang " + ring.round + " times, until " + Contact.now() + ".", false);
            Notices.missed(host, name + (ring.label.isEmpty() ? "" : ": " + ring.label));
            over("");
            return;
        }
        ring.round++;
        // The first words had the time in them, and that is over.
        ring.line = ring.repeat;
        Alarms.again(host, ring, minutes);
        over(advice + (ring.isCall() ? "Calling again in " : "Ringing again in ") + minutes + " minutes");
    }

    // ---- The call ----

    private void talkNow(RingState asked) {
        ring = asked;
        Lines.stop();
        wakeLock.acquire(60 * 60 * 1000L);
        Brain.LOG.add("Talk started in the app");
        Brain.get(host).prepareCall();
        result("nobody picked up, but the user called Claude in the app on " + Contact.now() + ".", true);
        beginTalk(Main.isUnlocked(host) && Guide.isDue(host) ? Prompts.firstTalk(Guide.left(host)) : Prompts.talkNow());
    }

    private void beginTalk(String opening) {
        stage = Stage.TALKING;
        since = android.os.SystemClock.elapsedRealtime();
        showInCall(elsewhere && watcher == null);
        sound.startTalking(ring.wakes, new Runnable() {
            @Override
            public void run() {
                if (talk != null) talk.routeChanged();
                tell();
            }
        });
        sound.tick();
        if (!Main.isUnlocked(host)) {
            // Right after a restart, Claude is out of reach until the first unlock.
            if (ring.planned) ringLater(MINUTES_AFTER_MISS, "Unlock your phone. ");
            else over("Unlock your phone to talk");
            return;
        }
        if (!Permissions.hasMicrophone(host)) Brain.LOG.add("The microphone is not allowed");
        final RingState mine = ring;
        unheard = false;
        talk = new Talk(host, ring.wakes, watcher != null, sound, new Talk.Owner() {
            @Override
            public void onTurn() {
                tell();
                if (ring == mine && talk != null && unheard != talk.isUnheard()) {
                    unheard = !unheard;
                    showInCall(false);
                }
            }

            @Override
            public void onOver(boolean asleep) {
                if (ring != mine) return;
                Brain.LOG.add(asleep ? "Call ended, nobody spoke" : "Call ended by Claude");
                if (asleep && ring.wakes) ringLater(MINUTES_AFTER_MISS);
                else over("");
            }
        });
        String news = Contact.get(host).takeNews();
        talk.start(news.isEmpty() ? opening : opening + " " + Prompts.passOn(Prompts.fromMainChat(news)),
                ring.line);
        tell();
    }

    /** @param open true when the notification should open the call screen by itself */
    private void showInCall(boolean open) {
        host.startForeground(Notices.RING_ID, Notices.inCall(host, title(ring), open, talk != null && talk.isUnheard()));
    }

    /**
     * The call screen shows. Android decides anew at each startForeground whether this service may use the microphone,
     * and what it allows while the screen shows stays until the end of the call, also behind other apps.
     */
    void screenShows() {
        if (stage != Stage.TALKING || talk == null) return;
        showInCall(false);
        talk.setVisible(true);
    }

    void screenHides() {
        if (talk != null) talk.setVisible(false);
    }

    /** Knows where the call comes out, and where else it could. */
    Sound sound() {
        return sound;
    }

    /** Takes the call to another place, or with null from the loudspeaker to the earpiece and back. */
    void playOn(AudioDeviceInfo place) {
        if (stage != Stage.TALKING || talk == null) return;
        if (place == null) sound.goToOther();
        else sound.go(place);
        talk.routeChanged();
        tell();
    }

    void hangUp() {
        if (stage != Stage.TALKING) return;
        Brain.LOG.add("Call ended by the user");
        // Whoever hangs up a wake-up call without a word is probably still in bed.
        if (ring.wakes && talk != null && talk.heard().isEmpty() && talk.problem().isEmpty()) ringLater(MINUTES_AFTER_DECLINE);
        else over("");
    }

    // ---- The end ----

    private void over(String line) {
        letGo(DisconnectCause.REJECTED);
        farewell = line;
        if (stage != Stage.STOPPED) stage = Stage.ENDED;
        dropCall();
        tell();
        ring = null;
        if (wakeLock.isHeld()) wakeLock.release();
        host.stopForeground(true);
        host.getSystemService(NotificationManager.class).cancel(Notices.RING_ID);
        host.stopSelf();
        Lines.prepare(host);
    }

    /** Closes the line without closing the service. */
    private void dropCall() {
        main.removeCallbacksAndMessages(null);
        if (Main.isUnlocked(host)) Contact.get(host).callEnds(talk != null && talk.wasReal() && !talk.holdsMessage());
        if (talk != null) {
            talk.stop();
            if (talk.wasReal()) {
                Brain.get(host).afterCall();
                new Store(host).setGuided();
            }
        }
        talk = null;
        MadeVoice.cool();
        sound.finish();
    }

    private void tell() {
        if (watcher != null) watcher.onRing();
    }

    @Override
    public void onDestroy() {
        if (ring != null) over("");
        if (running == this) running = null;
    }
}
