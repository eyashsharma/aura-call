package app.auracall.engine;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import app.auracall.core.AlarmPlan;
import app.auracall.core.Hinglish;
import app.auracall.core.Wav;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalTime;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

/**
 * What the phone says by itself when an alarm or a wake-up call rings. The chosen voice makes the
 * sound ahead and the phone keeps it, so it is there at once, and without internet.
 */
final class Lines {
    /** Marks a sound that the chosen voice could not make. It is made again when that voice works. */
    private static final String PLAIN = "-plain";
    private static final String SOUND = ".wav";
    private static final long KEEP_MILLIS = 24 * 60 * 60 * 1000L;
    private static final long SLOWEST_MILLIS = 60 * 1000L;
    private static final long PAUSE_MILLIS = 1500;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    /** The work under way, or null. Main thread only. */
    private static Maker maker;
    private static Runnable later;

    private Lines() {}

    // ---- The words ----

    /** The first words when this alarm rings, or an empty string in a language without any. */
    static String of(Context context, AlarmPlan plan) {
        if (!plan.say.isEmpty()) return plan.say;
        String language = locale(context).getLanguage();
        boolean morning = plan.time.getHour() >= 4 && plan.time.getHour() < 11;
        if (language.equals("hi")) {
            return (morning ? "\u0917\u0941\u0921 \u092E\u0949\u0930\u094D\u0928\u093F\u0902\u0917! " : "\u0939\u0948\u0932\u094B! ") + hindi(plan.time) + "\u0964 " + reminder(plan, true)
                    + question(plan, true);
        }
        if (language.equals("en")) {
            return (morning ? "Good morning! " : "Hello! ") + "It is " + english(plan.time) + ". " + reminder(plan, false)
                    + question(plan, false);
        }
        return "";
    }

    /** The first words when it had to ring again. */
    static String again(Context context, AlarmPlan plan) {
        if (!plan.wakes() && plan.label.isEmpty() && !plan.say.isEmpty()) return plan.say;
        String language = locale(context).getLanguage();
        if (language.equals("hi")) {
            return plan.wakes() ? "\u0905\u0930\u0947, \u0905\u092D\u0940 \u0924\u0915 \u0938\u094B \u0930\u0939\u0947 \u0939\u094B? \u092C\u0939\u0941\u0924 \u0926\u0947\u0930 \u0939\u094B \u0930\u0939\u0940 \u0939\u0948, \u0905\u092C \u0924\u094B \u0909\u0920 \u091C\u093E\u0913! \u092C\u0924\u093E\u0913, \u0909\u0920 \u0917\u090F \u0915\u094D\u092F\u093E?"
                    : "\u0939\u0948\u0932\u094B, \u090F\u0915 \u092C\u093E\u0930 \u092B\u093F\u0930! " + reminder(plan, true) + questionAgain(plan, true);
        }
        if (!language.equals("en")) return "";
        return plan.wakes() ? "Hey, still asleep? It is getting late, so up you get! Tell me, are you up?" : "Hello, once more! " + reminder(plan, false) + questionAgain(plan, false);
    }

    /** What it is for. The words before the label fit a thing, a sentence and an order. */
    private static String reminder(AlarmPlan plan, boolean hindi) {
        // "Get up" comes anyway.
        if (plan.wakes() && plan.onlySaysGetUp()) return "";
        if (plan.label.isEmpty()) {
            if (plan.wakes() || !plan.kind.equals(AlarmPlan.CALL)) return "";
            return hindi ? "\u0924\u0941\u092E\u0928\u0947 \u0907\u0938 \u0935\u0915\u093C\u094D\u0924 \u0915\u0949\u0932 \u0915\u0930\u0928\u0947 \u0915\u094B \u0915\u0939\u093E \u0925\u093E\u0964" : "You asked for a call at this time.";
        }
        String label = hindi ? Hinglish.toHindi(plan.label) : plan.label;
        String end = label.matches("(?s).*[.!?\u0964]") ? " " : hindi ? "\u0964 " : ". ";
        return (hindi ? "\u092F\u093E\u0926 \u0926\u093F\u0932\u093E\u0928\u093E \u0925\u093E, " : "Here is your reminder: ") + label + end;
    }

    /** What a call ends with, so that the person answers. An alarm only rings, so it asks nothing. */
    private static String question(AlarmPlan plan, boolean hindi) {
        if (!plan.kind.equals(AlarmPlan.CALL)) return "";
        if (plan.wakes()) {
            return hindi ? "\u091A\u0932\u094B, \u0905\u092C \u0909\u0920 \u091C\u093E\u0913! \u092C\u0924\u093E\u0913, \u092C\u093F\u0938\u094D\u0924\u0930 \u0938\u0947 \u092C\u093E\u0939\u0930 \u0906 \u0917\u090F \u0915\u094D\u092F\u093E?"
                    : "Come on, up you get! Tell me, are you out of bed?";
        }
        if (plan.sendsToBed()) {
            return hindi ? "\u092C\u0938, \u0906\u091C \u0915\u0947 \u0932\u093F\u090F \u0907\u0924\u0928\u093E \u0915\u093E\u092B\u093C\u0940 \u0939\u0948, \u0905\u092C \u0906\u0930\u093E\u092E \u0915\u0930\u094B! \u0938\u094B\u0928\u0947 \u091C\u093E \u0930\u0939\u0947 \u0939\u094B \u0928\u093E?"
                    : "That is enough for today, so get some rest! Are you going to bed now?";
        }
        if (plan.label.isEmpty()) return hindi ? "\u092C\u0924\u093E\u0913, \u0915\u094D\u092F\u093E \u0915\u093E\u092E \u0925\u093E?" : "Tell me, what was it for?";
        return hindi ? "\u091A\u0932\u094B, \u0939\u094B \u091C\u093E\u090F! \u0905\u092D\u0940 \u0936\u0941\u0930\u0942 \u0915\u0930 \u0930\u0939\u0947 \u0939\u094B \u0928\u093E?" : "Let's go! Are you starting now?";
    }

    private static String questionAgain(AlarmPlan plan, boolean hindi) {
        if (!plan.kind.equals(AlarmPlan.CALL)) return "";
        if (plan.sendsToBed()) {
            return hindi ? "\u092C\u0939\u0941\u0924 \u0926\u0947\u0930 \u0939\u094B \u0930\u0939\u0940 \u0939\u0948, \u0905\u092C \u0906\u0930\u093E\u092E \u0915\u0930\u094B! \u0938\u094B\u0928\u0947 \u091C\u093E \u0930\u0939\u0947 \u0939\u094B \u0928\u093E?" : "It is getting late, so get some rest! Are you going to bed now?";
        }
        if (plan.label.isEmpty()) return question(plan, hindi);
        return hindi ? "\u091A\u0932\u094B, \u0905\u092C \u0926\u0947\u0930 \u092E\u0924 \u0915\u0930\u094B! \u0936\u0941\u0930\u0942 \u0915\u0930 \u0926\u093F\u092F\u093E \u0915\u094D\u092F\u093E?" : "Come on, no more waiting! Have you started?";
    }

    /** Said when Claude does not answer. */
    static String unreachable(Context context) {
        if (locale(context).getLanguage().equals("hi")) return "\u0905\u092D\u0940 Claude \u0938\u0947 \u092C\u093E\u0924 \u0928\u0939\u0940\u0902 \u0939\u094B \u092A\u093E \u0930\u0939\u0940 \u0939\u0948\u0964 \u0935\u091C\u0939 \u0938\u094D\u0915\u094D\u0930\u0940\u0928 \u092A\u0930 \u0932\u093F\u0916\u0940 \u0939\u0948\u0964";
        return "I can't reach Claude right now. The reason is on your screen.";
    }

    private static String hindi(LocalTime time) {
        int hour = time.getHour();
        String part = hour >= 4 && hour < 12 ? "\u0938\u0941\u092C\u0939 \u0915\u0947 " : hour >= 12 && hour < 16 ? "\u0926\u094B\u092A\u0939\u0930 \u0915\u0947 " : hour >= 16 && hour < 20 ? "\u0936\u093E\u092E \u0915\u0947 " : "\u0930\u093E\u0924 \u0915\u0947 ";
        int clock = (hour + 11) % 12 + 1;
        int next = clock % 12 + 1;
        switch (time.getMinute()) {
            case 0: return part + (clock == 1 ? "1 \u092C\u091C \u0917\u092F\u093E \u0939\u0948" : clock + " \u092C\u091C \u0917\u090F \u0939\u0948\u0902");
            case 15: return part + "\u0938\u0935\u093E " + clock + " \u092C\u091C \u0917\u090F \u0939\u0948\u0902";
            case 30: return part + (clock == 1 ? "\u0921\u0947\u0922\u093C \u092C\u091C \u0917\u090F \u0939\u0948\u0902" : clock == 2 ? "\u0922\u093E\u0908 \u092C\u091C \u0917\u090F \u0939\u0948\u0902" : "\u0938\u093E\u0922\u093C\u0947 " + clock + " \u092C\u091C \u0917\u090F \u0939\u0948\u0902");
            case 45: return part + (next == 1 ? "\u092A\u094C\u0928 \u092C\u091C \u0917\u092F\u093E \u0939\u0948" : "\u092A\u094C\u0928\u0947 " + next + " \u092C\u091C \u0917\u090F \u0939\u0948\u0902");
            default: return part + clock + " \u092C\u091C\u0915\u0930 " + time.getMinute() + " \u092E\u093F\u0928\u091F \u0939\u094B \u0917\u090F \u0939\u0948\u0902";
        }
    }

    private static String english(LocalTime time) {
        int clock = (time.getHour() + 11) % 12 + 1;
        return clock + (time.getMinute() == 0 ? "" : String.format(Locale.US, ":%02d", time.getMinute()))
                + (time.getHour() < 4 || time.getHour() >= 21 ? " at night" : time.getHour() < 12 ? " in the morning" : time.getHour() < 17 ? " in the afternoon" : " in the evening");
    }

    private static Locale locale(Context context) {
        return Locale.forLanguageTag(new Store(context).language());
    }

    // ---- The sound ----

    /** The sound of these words, or null when it is not made yet. */
    static File sound(Context context, String words) {
        if (words.isEmpty()) return null;
        String name = name(context, words);
        File best = new File(folder(context), name + SOUND);
        if (best.isFile()) return best;
        File plain = new File(folder(context), name + PLAIN + SOUND);
        return plain.isFile() ? plain : null;
    }

    private static File folder(Context context) {
        return new File(context.getFilesDir(), "lines");
    }

    private static String name(Context context, String words) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest((new Store(context).voice() + "\n" + words).getBytes(StandardCharsets.UTF_8));
            StringBuilder name = new StringBuilder();
            for (int i = 0; i < 12; i++) name.append(String.format("%02x", hash[i] & 0xff));
            return name.toString();
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    /** Makes what is missing, a moment later and never during a call. */
    static void prepare(Context any) {
        final Context context = any.getApplicationContext();
        if (!Main.isUnlocked(context)) return;
        MAIN.post(new Runnable() {
            @Override
            public void run() {
                if (later != null) MAIN.removeCallbacks(later);
                later = new Runnable() {
                    @Override
                    public void run() {
                        later = null;
                        if (RingWorker.current() == null) prepareNow(context);
                    }
                };
                MAIN.postDelayed(later, PAUSE_MILLIS);
            }
        });
    }

    /** The phone and its voice are needed for a call. */
    static void stop() {
        if (maker != null) maker.end();
    }

    private static void prepareNow(Context context) {
        stop();
        Set<String> wanted = new LinkedHashSet<String>();
        boolean calls = false;
        for (AlarmPlan plan : Alarms.all(context)) {
            if (!plan.on) continue;
            wanted.add(of(context, plan));
            wanted.add(again(context, plan));
            calls |= plan.kind.equals(AlarmPlan.CALL);
        }
        if (calls) wanted.add(unreachable(context));
        wanted.remove("");
        forgetOld(context, wanted);
        boolean canBeBest = canBeBest(context);
        Deque<String> missing = new ArrayDeque<String>();
        for (String words : wanted) {
            File there = sound(context, words);
            if (there == null || there.getName().contains(PLAIN) && canBeBest) missing.add(words);
        }
        if (!missing.isEmpty()) maker = new Maker(context, missing, canBeBest);
    }

    private static boolean canBeBest(Context context) {
        return Phone.isOnline(context) || MadeVoice.isChosen(context);
    }

    /** An alarm that has rung may ring again soon, so its words stay for a day. */
    private static void forgetOld(Context context, Set<String> wanted) {
        Set<String> names = new HashSet<String>();
        for (String words : wanted) names.add(name(context, words));
        File[] files = folder(context).listFiles();
        if (files == null) return;
        long now = System.currentTimeMillis();
        for (File file : files) {
            String name = file.getName().replace(PLAIN, "").replace(SOUND, "");
            if (names.contains(name)) file.setLastModified(now);
            else if (now - file.lastModified() > KEEP_MILLIS) file.delete();
        }
    }

    /** Has the chosen voice say one text after another into files. */
    private static final class Maker implements VoiceSource.Sink {
        private final Context context;
        private final Deque<String> missing;
        private VoiceSource source;
        private boolean best;
        private String name = "";
        private volatile boolean ended;
        private int made;

        // Whatever thread brings the sound.
        private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        private int rate;

        private final Runnable tooSlow = new Runnable() {
            @Override
            public void run() {
                Brain.LOG.add("The voice took too long to prepare the words for an alarm");
                end();
            }
        };

        Maker(Context context, Deque<String> missing, boolean best) {
            this.context = context;
            this.missing = missing;
            this.best = best;
            source = MadeVoice.chosen(context, locale(context));
            MAIN.postDelayed(tooSlow, SLOWEST_MILLIS);
            source.start(this);
        }

        void end() {
            if (ended) return;
            ended = true;
            MAIN.removeCallbacks(tooSlow);
            source.close();
            // A call that rings now loads the voice again for itself.
            MadeVoice.cool();
            if (maker == this) maker = null;
            if (made > 0) Brain.LOG.add("Words for alarms made ahead: " + made);
        }

        private void next() {
            if (ended) return;
            if (missing.isEmpty()) {
                end();
                return;
            }
            MAIN.removeCallbacks(tooSlow);
            MAIN.postDelayed(tooSlow, SLOWEST_MILLIS);
            synchronized (bytes) {
                bytes.reset();
            }
            name = name(context, missing.peek()) + (best ? "" : PLAIN);
            source.say(name, missing.peek());
        }

        private void change() {
            if (ended) return;
            VoiceSource other = source.other();
            if (other == null) {
                end();
                return;
            }
            best = false;
            if (other == source) {
                next();
                return;
            }
            source.close();
            source = other;
            source.start(this);
        }

        @Override
        public void onReady(final String problem) {
            MAIN.post(new Runnable() {
                @Override
                public void run() {
                    if (problem.isEmpty()) next();
                    else change();
                }
            });
        }

        @Override
        public void onSound(String id, short[] sound, int rate) {
            ByteBuffer piece = ByteBuffer.allocate(sound.length * 2).order(ByteOrder.LITTLE_ENDIAN);
            piece.asShortBuffer().put(sound);
            synchronized (bytes) {
                this.rate = rate;
                bytes.write(piece.array(), 0, piece.capacity());
            }
        }

        @Override
        public void onWhole(final String id) {
            MAIN.post(new Runnable() {
                @Override
                public void run() {
                    if (ended || !id.equals(name)) return;
                    if (save()) made++;
                    missing.poll();
                    next();
                }
            });
        }

        private boolean save() {
            short[] sound;
            synchronized (bytes) {
                sound = new short[bytes.size() / 2];
                ByteBuffer.wrap(bytes.toByteArray()).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(sound);
            }
            if (sound.length == 0) return false;
            File folder = folder(context);
            folder.mkdirs();
            File fresh = new File(folder, "new");
            try {
                Wav.write(fresh, sound, rate);
            } catch (IOException full) {
                Brain.LOG.add("The words for an alarm could not be saved: " + full.getMessage());
                return false;
            }
            if (best) new File(folder, id(PLAIN)).delete();
            return fresh.renameTo(new File(folder, id("")));
        }

        private String id(String mark) {
            return name + mark + SOUND;
        }

        @Override
        public void onFailed(final String id) {
            MAIN.post(new Runnable() {
                @Override
                public void run() {
                    if (id.equals(name)) change();
                }
            });
        }
    }
}
