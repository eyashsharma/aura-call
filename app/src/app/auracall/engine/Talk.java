package app.auracall.engine;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.speech.SpeechRecognizer;
import app.auracall.core.Sentences;
import app.auracall.core.Wav;
import java.io.File;
import java.io.IOException;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * A spoken conversation. The microphone stays open, so the person can cut in,
 * also while another app is in front. Claude falls silent as soon as someone
 * talks, listens, and goes on when there were no words. Where that was for
 * nothing before, it only gets quieter, and then only words silence it.
 * On a phone whose speech recognition cannot take the app's own
 * recording, both sides take turns, and a tap cuts in. Runs on the main thread.
 */
final class Talk {
    enum Turn { CONNECTING, THINKING, SPEAKING, LISTENING, MUTED, AWAY, NO_MICROPHONE, PROBLEM }

    interface Owner {
        void onTurn();

        /** The talk is over. Asleep means that nobody answered for a long time. */
        void onOver(boolean asleep);
    }

    private static final int QUIET_SECONDS = 6;
    /** A pause this long is the moment for a message that came in. */
    private static final int PAUSE_MILLIS = 1500;
    private static final int QUIET_BEFORE_ASKING = 2;
    /** A wake-up call tries harder before it gives up. */
    private static final int QUIET_BEFORE_ENDING = 4;
    private static final int QUIET_BEFORE_ENDING_WAKE_UP = 8;
    private static final int MOST_FAULTS = 4;
    /** This many turns without words or with errors, before there was any word, and the rest of the call goes without recordings. */
    private static final int MOST_MISSES = 3;
    private static final int MOST_LOST = 2;
    /** How often one recording is tried again. */
    private static final int MOST_RETRIES = 2;
    /** Talking for at least this long should give words. */
    private static final int LONG_ENOUGH_MILLIS = 1200;
    /** The turn ends this long after the last new word, or after this long without any, however noisy it is. */
    private static final long LAST_WORD_MILLIS = 2500;
    private static final long NO_WORD_MILLIS = 8000;
    private static final long WATCH_MILLIS = 250;
    /** Without a doubt a sound silences Claude, and otherwise so many words. Fewer have to wait for the end of the turn. */
    private static final int ENOUGH_WORDS = 2;
    private static final java.util.regex.Pattern HINDI = java.util.regex.Pattern.compile("\\p{InDevanagari}");
    private static final int GOODBYE_SENTENCES = 2;
    private static final int MOST_STRANGERS = 2;
    /** After words that were not for Claude, it takes so many to silence it. */
    private static final int MORE_WORDS = 4;
    private static final int MOST_DOUBTS = 2;
    /** Claude is silent or quieter for so long without words. Some phones give them only at the end. */
    private static final long SILENT_MILLIS = 2000;
    private static final long SILENT_LONGER_MILLIS = 4000;
    private static final long QUIETER_MILLIS = 1200;
    /** A stuck call ends after this, and a muted wake-up call a little later. */
    private static final long IDLE_MILLIS = 45 * 1000L;
    private static final long MUTED_MILLIS = 3 * 60 * 1000L;
    /** A call behind another app, or a muted one, goes on without a word for so long. Then it was forgotten. */
    private static final long FORGOTTEN_MILLIS = 30 * 60 * 1000L;
    /** After this long without a word, such a call makes room for an alarm or another call. */
    private static final long LEFT_MILLIS = 60 * 1000L;

    private final Context context;
    private final Owner owner;
    private final Brain brain;
    private final Sound sound;
    private final Store store;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final boolean wakeUp;
    private final Locale locale;
    private final boolean onPhone;

    private Speaker speaker;
    private Recognizer recognizer;
    private Microphone microphone;
    private String route;
    /** True while the app itself records, which is what makes cutting in possible. */
    private boolean records;

    private Turn turn = Turn.CONNECTING;
    /** Counts questions, so that late news about an interrupted answer is dropped. */
    private volatile int round;
    private boolean real;
    private boolean answered;
    private boolean muted;
    private boolean visible;
    /** Android gives no sound from the microphone. */
    private boolean silenced;
    /** When the person last said or did something. */
    private long presentAt = SystemClock.elapsedRealtime();
    private boolean over;
    private boolean endAfterSpeaking;
    /** How many more sentences may come before the call ends. Claude sometimes adds a report that is not for the ear. */
    private int goodbye;
    /** English at the start of a Hindi answer: a note of Claude to itself, unless the whole answer is English. */
    private String aside = "";
    /** Whether this answer has had Hindi in it. */
    private boolean hindi;
    private int quiet;
    private boolean quietRuns;
    private int faults;
    private int misses;
    private int lost;
    private int breaks;
    private String heard = "";
    private String said = "";
    private String problem = "";
    private String message = "";
    /** What Claude has to know of a call that began without it. */
    private String first = "";

    // The question that Claude answers now.
    private String askedNote = "";
    private String askedWords = "";
    /** True once Claude can be heard answering it. */
    private boolean sounded;
    /** True when the person went on before Claude could be heard. */
    private boolean unanswered;
    /** What the person had heard when they cut in, or null. */
    private String cutAt;

    // The turn that the person takes now.
    private boolean hearing;
    private boolean overVoice;
    private boolean recorded;
    private int retries;
    private int spokenMillis;
    private Recording recording;
    private String before = "";
    /** They went on while the first part was still being written down. */
    private Recording next;
    private boolean nextRecorded;

    private long startedAt;
    private long wordAt;
    private String lastWords = "";
    /** The turn was ended here and not by silence. */
    private boolean forced;
    /** Claude is silent, because the person talks. */
    private boolean held;
    /** It is silent or quieter for a sound, and no words have come yet. */
    private boolean unsure;
    /** How often that was for nothing lately. */
    private int doubts;

    /** The rest of an answer waits, until Claude knows if the words that stopped it were meant for it. */
    private boolean kept;
    private String keptSaid = "";
    private boolean keptEnd;
    /** Claude speaks on meanwhile. */
    private boolean keptAloud;
    /** Rises when words over Claude's voice were not for it, as from a television. Then it takes more to silence it. */
    private int strangers;
    /** How loud the words were that Claude answers now, or 0. */
    private float asker;
    /** False when Claude was still writing it. */
    private boolean keptWhole;

    /** Turns without words since the last one with words. */
    private int noises;

    // For the test report.
    private long endedAt;
    private long askedAt;
    private long wroteAt;

    /** @param visible whether the call screen shows */
    Talk(Context context, boolean wakeUp, boolean visible, Sound sound, Owner owner) {
        this.context = context;
        this.visible = visible;
        this.wakeUp = wakeUp;
        this.sound = sound;
        this.owner = owner;
        brain = Brain.get(context);
        store = new Store(context);
        locale = Locale.forLanguageTag(store.language());
        onPhone = store.wordsStayOnPhone();
    }

    Turn turn() {
        return turn;
    }

    /** True while Claude is silent for the person. */
    boolean isHearing() {
        return hearing && held;
    }

    /** What the person said last, as far as it was understood. */
    String heard() {
        return heard;
    }

    /** What Claude is saying. */
    String said() {
        return said;
    }

    String problem() {
        return problem;
    }

    /** True once the person has said something. */
    boolean wasReal() {
        return real;
    }

    boolean isMuted() {
        return muted;
    }

    /** False when only a tap can stop Claude. */
    boolean canCutIn() {
        return records;
    }

    /**
     * @param line what the phone says first by itself, or an empty string when Claude begins
     */
    void start(String opening, String line) {
        speaker = new Speaker(MadeVoice.chosen(context, locale), new Mouth());
        recognizer = new Recognizer(context, locale, onPhone, new Words());
        records = Recognizer.takesRecordings() && store.recordingsMayWork();
        route = sound.route();
        microphone = new Microphone(speaker, store.echo(route), new Ears());
        openMicrophone();
        if (line.isEmpty()) {
            ask(opening, "");
            return;
        }
        // Claude hears of it with the first words of the person.
        first = Prompts.begunWith(opening, line);
        said = line;
        answered = true;
        askedAt = wroteAt = SystemClock.elapsedRealtime();
        sayReady(line);
        set(Turn.SPEAKING);
    }

    /** Takes the sound that was made ahead, if there is one. */
    private void sayReady(String line) {
        File sound = Lines.sound(context, line);
        try {
            if (sound != null) {
                speaker.say(line, Wav.read(sound), Wav.rate(sound));
                return;
            }
        } catch (IOException unreadable) {
            Brain.LOG.add("The words made ahead cannot be read");
        }
        speaker.say(line);
    }

    void stop() {
        over = true;
        round++;
        main.removeCallbacksAndMessages(null);
        keepEcho();
        microphone.close();
        recognizer.close();
        String report = speaker.report();
        if (!report.isEmpty()) Brain.LOG.add(report);
        speaker.close();
        brain.interrupt();
    }

    void mute(boolean on) {
        muted = on;
        presentAt = SystemClock.elapsedRealtime();
        if (on) closeEars();
        else if (turn == Turn.MUTED) listen();
        else openMicrophone();
        owner.onTurn();
    }

    /** Nobody is really on the line: the call was left alone for a while, or cannot go on by itself. */
    boolean isStale() {
        if (turn == Turn.SPEAKING || turn == Turn.THINKING) return false;
        return (!visible || muted) && isAloneFor(LEFT_MILLIS) || turn == Turn.AWAY || turn == Turn.NO_MICROPHONE || turn == Turn.PROBLEM;
    }

    private boolean isAloneFor(long millis) {
        return SystemClock.elapsedRealtime() - presentAt >= millis;
    }

    /** Has Claude pass on a message that came in during the call: with the next answer, or in the next pause. */
    void passOn(String words) {
        message = join(message, words);
        main.removeCallbacks(tell);
        main.postDelayed(tell, PAUSE_MILLIS);
    }

    /** True while such a message has not reached Claude yet. */
    boolean holdsMessage() {
        return !message.isEmpty();
    }

    /** Goes on once the user has allowed the microphone. */
    void microphoneAllowed() {
        if (over) return;
        if (turn == Turn.NO_MICROPHONE) {
            problem = "";
            listen();
        } else {
            openMicrophone();
        }
    }

    /** Stops Claude mid-sentence and listens. */
    void interrupt() {
        if (over || (turn != Turn.SPEAKING && turn != Turn.THINKING && turn != Turn.PROBLEM)) return;
        presentAt = SystemClock.elapsedRealtime();
        cut();
        if (!hearing) listen();
    }

    /** The call goes on behind other apps. */
    void setVisible(boolean now) {
        if (visible == now || over) return;
        visible = now;
        presentAt = SystemClock.elapsedRealtime();
        quiet = 0;
        Brain.LOG.add(now ? "The call screen shows" : "The call screen is hidden, and the call goes on");
        if (now && silenced) {
            // What was refused behind other apps may be allowed now.
            microphone.close();
            silenced = false;
        }
        if (now && turn == Turn.AWAY) listen();
        else if (now) openMicrophone();
    }

    /** True while the person does something else on the phone. Whoever switches it off in a wake-up call may be asleep. */
    private boolean isElsewhere() {
        return !visible && (!wakeUp || context.getSystemService(PowerManager.class).isInteractive());
    }

    /** True while Claude waits in vain, because Android gives no sound. */
    boolean isUnheard() {
        return turn == Turn.AWAY;
    }

    boolean isVisible() {
        return visible;
    }

    /** The sound now comes out somewhere else, and with it another echo. */
    void routeChanged() {
        if (over || route.equals(sound.route())) return;
        keepEcho();
        route = sound.route();
        boolean open = microphone.isOpen();
        microphone.close();
        microphone = new Microphone(speaker, store.echo(route), new Ears());
        if (!open) return;
        openMicrophone();
        if (!hearing) return;
        recognizer.cancel();
        forgetTurn();
        goOn();
    }

    void endAfterSpeaking() {
        endAfterSpeaking = true;
        goodbye = said.isEmpty() ? GOODBYE_SENTENCES : 0;
    }

    // ---- Claude ----

    private void ask(String note, String words) {
        final int mine = ++round;
        if (!note.startsWith(first)) note = join(first, note);
        askedNote = note;
        askedWords = words;
        answered = false;
        sounded = false;
        unanswered = false;
        cutAt = null;
        said = "";
        aside = "";
        hindi = false;
        askedAt = SystemClock.elapsedRealtime();
        wroteAt = 0;
        if (!kept) {
            speaker.begin();
            speaker.goOn();
        }
        if (!kept || !keptAloud) set(turn == Turn.CONNECTING ? Turn.CONNECTING : Turn.THINKING);
        final Sentences sentences = new Sentences();
        brain.ask(words.isEmpty() ? note : note + " The person said:", words, new Brain.Reply() {
            private boolean anything;

            @Override
            public boolean isWanted() {
                return mine == round;
            }

            @Override
            public void onText(String piece) {
                for (String sentence : sentences.add(piece)) pass(sentence);
            }

            @Override
            public void onWritten() {
                for (String sentence : sentences.finish()) pass(sentence);
                if (anything) end(false, "");
            }

            @Override
            public void onDone(boolean failed, String text) {
                if (!failed) {
                    for (String sentence : sentences.finish()) pass(sentence);
                    if (!anything && !text.trim().isEmpty()) pass(text);
                }
                end(failed, text);
            }

            private void end(final boolean failed, final String text) {
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        if (mine != round || over) return;
                        if (failed) fail(text);
                        else if (!answered) answerDone();
                    }
                });
            }

            private void pass(final String sentence) {
                anything = true;
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        if (mine == round && !over) written(sentence);
                    }
                });
            }
        });
    }

    private void fail(String text) {
        problem = text.isEmpty() ? "Claude could not be reached. Check the internet connection." : text;
        Brain.LOG.add("Call problem: " + problem);
        answered = true;
        say(Lines.unreachable(context));
        set(Turn.PROBLEM);
    }

    /** Not everything that Claude writes is for the person to hear. */
    private void written(String sentence) {
        if (endAfterSpeaking && goodbye-- <= 0) return;
        if (isAside(sentence)) {
            aside = join(aside, sentence);
            return;
        }
        if (HINDI.matcher(sentence).find()) {
            hindi = true;
            aside = "";
        }
        say(sentence);
    }

    private boolean isAside(String sentence) {
        return locale.getLanguage().equals("hi") && (!hindi || endAfterSpeaking) && !HINDI.matcher(sentence).find()
                && sentence.matches("(?s).*[A-Za-z].*") && letters(sentence).split(" ").length >= 3;
    }

    private void answerDone() {
        // Nothing else came, so it was the answer.
        if (!aside.isEmpty() && !hindi && (said.isEmpty() || !endAfterSpeaking)) say(aside);
        aside = "";
        answered = true;
        first = "";
        problem = "";
        if (kept) finishTheOldAnswer();
        else if (!speaker.isBusy() && !held) afterSpeaking();
    }

    /** The words were not meant for Claude. */
    private void finishTheOldAnswer() {
        Brain.LOG.add("The words were not for Claude, so it goes on");
        kept = false;
        // One word may well be the person's own "yes" or "hm".
        if (letters(askedWords).contains(" ")) strangers = Math.min(MOST_STRANGERS, strangers + 1);
        said = keptSaid;
        endAfterSpeaking = keptEnd;
        sounded = true;
        if (!held) goOn();
    }

    private void say(String sentence) {
        // Claude answers with three dots when the words were not meant for it.
        if (letters(sentence).isEmpty()) return;
        if (asker != 0) microphone.wasPerson(asker);
        asker = 0;
        if (kept) {
            kept = false;
            if (strangers > 0) strangers--;
            speaker.drop();
            if (held) speaker.pause();
        }
        if (wroteAt == 0) {
            wroteAt = SystemClock.elapsedRealtime();
            if (!askedWords.isEmpty() && doubts > 0) doubts--;
        }
        said = said.isEmpty() ? sentence : said + " " + sentence;
        sayReady(sentence);
        set(Turn.SPEAKING);
    }

    private void afterSpeaking() {
        if (endAfterSpeaking) {
            finish(false);
            return;
        }
        if (!askedWords.isEmpty()) presentAt = SystemClock.elapsedRealtime();
        if (records) {
            listen();
            return;
        }
        // A short gap keeps the service's microphone from hearing the end of the voice.
        final int mine = round;
        main.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (mine == round && !over) listen();
            }
        }, 250);
    }

    private void finish(boolean asleep) {
        if (over) return;
        owner.onOver(asleep);
    }

    private final class Mouth implements Speaker.Listener {
        @Override
        public void onVoiceProblem(String why) {
            if (over) return;
            problem = why;
            set(Turn.PROBLEM);
        }

        @Override
        public void onSounding() {
            if (over || sounded) return;
            sounded = true;
            long now = SystemClock.elapsedRealtime();
            Brain.LOG.add("Delays: " + (endedAt == 0 ? "" : "words " + (askedAt - endedAt) + " ms, ") + "Claude " + (wroteAt - askedAt)
                    + " ms, voice " + (now - wroteAt) + " ms. Echo " + microphone.echoLevel() + " dB");
            endedAt = 0;
        }

        @Override
        public void onSpoken() {
            if (over || held || kept) return;
            if (answered) afterSpeaking();
            else set(Turn.THINKING);
        }
    }

    // ---- Listening ----

    /** Waits for the person. */
    private void listen() {
        if (over) return;
        if (muted) {
            set(Turn.MUTED);
            return;
        }
        if (silenced) {
            set(Turn.AWAY);
            return;
        }
        if (!Permissions.hasMicrophone(context)) {
            problem = "Claude cannot hear you, because the microphone is off.";
            set(Turn.NO_MICROPHONE);
            return;
        }
        if (!Recognizer.isAvailable(context, onPhone)) {
            problem = onPhone ? "This phone cannot understand speech by itself. Change that in Settings, More, Voice."
                    : "This phone has no speech recognition. Install or turn on the Google app.";
            Brain.LOG.add("No speech recognition on this phone");
            set(Turn.PROBLEM);
            return;
        }
        openMicrophone();
        if (!records) {
            recorded = false;
            recognizer.begin();
        }
        set(Turn.LISTENING);
    }

    private void openMicrophone() {
        if (over || muted || !records || microphone.isOpen()) return;
        if (!Permissions.hasMicrophone(context) || !Recognizer.isAvailable(context, onPhone)) return;
        silenced = false;
        if (!microphone.open()) records = false;
    }

    /** Stops listening, but lets Claude finish speaking. */
    private void closeEars() {
        microphone.close();
        silenced = false;
        recognizer.cancel();
        if (hearing) {
            forgetTurn();
            goOn();
        } else if (turn == Turn.LISTENING) {
            listen();
        }
    }

    private void keepEcho() {
        String learned = microphone.learned();
        if (!learned.isEmpty()) store.setEcho(route, learned);
    }

    /** What the open microphone notices. */
    private final class Ears implements Microphone.Listener {
        @Override
        public void onStarted(Recording started, boolean overClaude) {
            if (turn == Turn.CONNECTING || turn == Turn.PROBLEM) return;
            if (hearing) {
                next = started;
                nextRecorded = false;
                overVoice |= overClaude;
                return;
            }
            hearing = true;
            overVoice = overClaude;
            before = "";
            take(started, false);
            if (speaker.isBusy() && !kept) giveWay();
        }

        @Override
        public void onRejected() {
            if (next != null) {
                next = null;
            } else if (hearing && !recorded) {
                doubt();
                recognizer.cancel();
                forgetTurn();
                goOn();
            }
        }

        @Override
        public void onEnded(int millis) {
            if (next != null) {
                nextRecorded = true;
            } else if (hearing && !recorded) {
                recorded = true;
                spokenMillis = millis;
                endedAt = SystemClock.elapsedRealtime();
                recognizer.soundEnded();
            }
        }

        @Override
        public void onBroken() {
            if (over) return;
            Brain.LOG.add("The phone took the microphone away");
            if (++breaks >= MOST_FAULTS) records = false;
            closeEars();
        }

        @Override
        public void onSilenced(boolean now) {
            if (over) return;
            silenced = now;
            Brain.LOG.add(now ? "Android gives no sound from the microphone" : "Android gives sound from the microphone again");
            if (now ? turn == Turn.LISTENING : turn == Turn.AWAY) listen();
            else owner.onTurn();
        }
    }

    private void take(Recording from, boolean whole) {
        recording = from;
        recorded = whole;
        retries = 0;
        spokenMillis = 0;
        startedAt = SystemClock.elapsedRealtime();
        wordAt = 0;
        lastWords = "";
        forced = false;
        recognizer.begin(from);
        if (whole) recognizer.soundEnded();
        main.removeCallbacks(watch);
        main.postDelayed(watch, WATCH_MILLIS);
    }

    /** Keeps noise from holding up the call. */
    private final Runnable watch = new Runnable() {
        @Override
        public void run() {
            if (over || !hearing || recorded) return;
            long now = SystemClock.elapsedRealtime();
            if (unsure && now - startedAt >= (!held ? QUIETER_MILLIS : store.wordsComeEarly() ? SILENT_MILLIS : SILENT_LONGER_MILLIS)) {
                doubt();
                held = false;
                goOn();
            }
            long limit = wordAt != 0 || !before.isEmpty() ? LAST_WORD_MILLIS : NO_WORD_MILLIS;
            if (now - (wordAt == 0 ? startedAt : wordAt) >= limit) {
                forced = true;
                microphone.endTurn();
                return;
            }
            main.postDelayed(this, WATCH_MILLIS);
        }
    };

    private void forgetTurn() {
        main.removeCallbacks(watch);
        hearing = false;
        held = false;
        unsure = false;
        recording = null;
        next = null;
        before = "";
    }

    /** There were no words, so everything goes on as if nothing had happened. */
    private void goOn() {
        if (kept) {
            set(keptAloud && speaker.isBusy() ? Turn.SPEAKING : Turn.THINKING);
            return;
        }
        speaker.goOn();
        if (speaker.isBusy()) set(Turn.SPEAKING);
        else if (!answered) set(Turn.THINKING);
        else afterSpeaking();
    }

    /** What speech recognition makes of it. */
    private final class Words implements Recognizer.Listener {
        @Override
        public void onPartial(String words) {
            if (over || (!hearing && turn != Turn.LISTENING)) return;
            // Only a recording is understood while the app itself hears someone.
            if (hearing) store.setRecordingsWork();
            if (hearing && !recorded) store.setWordsComeEarly();
            if (isClaudes(words)) return;
            if (!words.equals(lastWords)) wordAt = SystemClock.elapsedRealtime();
            lastWords = words;
            heard = join(before, words);
            if (!hearing) cut();
            else {
                int theirs = foreign(words);
                if (theirs > 0) unsure = false;
                if (!held && (!speaker.isBusy() || theirs >= enoughWords())) hold();
            }
            owner.onTurn();
        }

        @Override
        public void onWords(String words) {
            if (over) return;
            if (!hearing) {
                if (turn != Turn.LISTENING) return;
                if (words.isEmpty()) nothingHeard();
                else understood(words);
                return;
            }
            boolean echo = isClaudes(words) || overVoice && speaker.isBusy() && (!held || unsure) && foreign(words) == 0;
            String all = echo ? before : join(before, words);
            if (!words.isEmpty()) store.setRecordingsWork();
            // Noise that goes on after the words is no reason to wait any longer.
            boolean noise = forced && words.isEmpty();
            if (noise) microphone.wasBackground();
            if (next != null && !noise) {
                Recording more = next;
                next = null;
                before = all;
                if (all.isEmpty()) doubt();
                unsure = false;
                if (all.isEmpty() && held) {
                    held = false;
                    goOn();
                }
                take(more, nextRecorded);
                return;
            }
            note(all, words);
            boolean missed = words.isEmpty() && !overVoice && spokenMillis >= LONG_ENOUGH_MILLIS;
            boolean wasOverVoice = overVoice;
            if (all.isEmpty()) doubt();
            forgetTurn();
            if (!all.isEmpty()) {
                asker = wasOverVoice || noise ? 0 : microphone.turn();
                understood(all);
            } else if (missed && !noise && !store.recordingsWorked() && ++misses >= MOST_MISSES) {
                stopRecording(misses + " turns without words");
            } else {
                if (wasOverVoice) microphone.wasEcho();
                goOn();
            }
        }

        @Override
        public void onFault(int code) {
            if (over || (!hearing && turn != Turn.LISTENING)) return;
            if (code == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS && !visible) {
                Brain.LOG.add("The phone's speech recognition does not listen while the call screen is hidden");
                forgetTurn();
                cut();
                set(Turn.AWAY);
            } else if (code == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                // Aura Call may listen, so it is the phone's speech app that may not.
                stuck("The phone's speech recognition may not use the microphone. Allow it for the Google app in the phone's settings.");
            } else if (onPhone && (code == Recognizer.LANGUAGE_UNAVAILABLE || code == Recognizer.LANGUAGE_NOT_SUPPORTED)) {
                if (code == Recognizer.LANGUAGE_UNAVAILABLE) recognizer.fetchLanguage();
                stuck("This phone cannot understand " + locale.getDisplayLanguage(Locale.US)
                        + " by itself yet. Change that in Settings, More, Voice.");
            } else if (hearing && retries < (code == Recognizer.SILENT ? 1 : MOST_RETRIES)) {
                tryAgain();
            } else if (hearing && !store.recordingsWorked() && !isNetwork(code)) {
                if (++lost >= MOST_LOST) stopRecording(lost + " turns failed, the last with error " + code);
                else lose(code);
            } else if (++faults >= MOST_FAULTS) {
                faults = 0;
                stuck(isNetwork(code) ? "Speech recognition needs the internet, and there is no connection."
                        : "Speech recognition stopped working (error " + code + "). Tap the circle to try again.");
            } else if (hearing) {
                forgetTurn();
                goOn();
            } else {
                listenAgain();
            }
        }
    }

    /** Someone talks while Claude speaks. Words show soon if that was right. */
    private void giveWay() {
        int doubt = Math.max(doubts, strangers);
        if (doubt == 0) hold();
        else if (doubt == 1) speaker.soften(true);
        else return;
        unsure = true;
        Brain.LOG.add(held ? "Someone talks, so Claude is silent" : "Someone may be talking, so Claude is quieter");
        owner.onTurn();
    }

    /** Claude falls silent, but nothing is lost yet. */
    private void hold() {
        held = true;
        if (kept) keptAloud = false;
        speaker.pause();
    }

    /** Whatever Claude gave way to had no words. */
    private void doubt() {
        if (!unsure) return;
        doubts = Math.min(MOST_DOUBTS, doubts + 1);
        unsure = false;
        speaker.soften(false);
    }

    /** So many words that are not Claude's own silence it when the sound did not. */
    private int enoughWords() {
        return strangers == 0 ? ENOUGH_WORDS : strangers == 1 ? MORE_WORDS : Integer.MAX_VALUE;
    }

    /** One line for the test report, without the words themselves. */
    private void note(String all, String words) {
        if (words.isEmpty()) noises++;
        if (all.isEmpty()) return;
        Brain.LOG.add(all.split(" ").length + " words" + (overVoice ? " over Claude's voice, " : ", ") + microphone.levels()
                + (forced ? ", in noise" : "") + (noises == 0 ? "" : ", after " + noises + " sounds without words"));
        noises = 0;
    }

    private static boolean isNetwork(int code) {
        return code == SpeechRecognizer.ERROR_NETWORK || code == SpeechRecognizer.ERROR_NETWORK_TIMEOUT;
    }

    private void stuck(String why) {
        forgetTurn();
        cut();
        problem = why;
        set(Turn.PROBLEM);
    }

    /** The recording is still there, so the person does not have to say it again. */
    private void tryAgain() {
        retries++;
        final Recording same = recording;
        main.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (over || !hearing || recording != same) return;
                recognizer.begin(same);
                if (recorded) recognizer.soundEnded();
            }
        }, 300);
    }

    private void listenAgain() {
        final int mine = round;
        main.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (mine == round && turn == Turn.LISTENING) listen();
            }
        }, 400);
    }

    /** Nothing came of this turn, but one bad start says little about the phone. */
    private void lose(int code) {
        Brain.LOG.add("A recording was lost with error " + code + ". The next one is tried as well");
        if (next != null) {
            Recording more = next;
            next = null;
            take(more, nextRecorded);
            return;
        }
        // Over Claude's voice it may have been no person at all, so Claude finishes first.
        boolean doubtful = overVoice && speaker.isBusy();
        forgetTurn();
        if (doubtful) {
            goOn();
            return;
        }
        cut();
        ask(Prompts.missed(), "");
    }

    /** For the rest of this call the speech service uses its own microphone, and both sides take turns. */
    private void stopRecording(String why) {
        Brain.LOG.add("The phone's speech recognition takes no recordings in this call (" + why + "), so it listens by itself");
        store.setRecordingsFail();
        records = false;
        microphone.close();
        forgetTurn();
        cut();
        ask(Prompts.missed(), "");
    }

    /** Stops the answer for good, because the person has something to say. */
    private void cut() {
        if (answered && !speaker.isBusy()) return;
        round++;
        kept = false;
        String part = speaker.drop();
        held = hearing;
        if (held) speaker.pause();
        brain.interrupt();
        if (sounded) cutAt = part;
        else unanswered = true;
        answered = true;
        endAfterSpeaking = false;
        Brain.LOG.add(sounded ? "Cut in while Claude spoke" : "Went on before Claude spoke");
        if (hearing) set(Turn.LISTENING);
    }

    /** Claude can be heard, so it has to decide first if the words are for it. The rest of its answer waits. */
    private void setAside() {
        round++;
        // While Claude still writes, a new question would end the old answer anyway.
        keptAloud = strangers > 0 && answered && !held;
        if (!keptAloud) speaker.pause();
        cutAt = speaker.heard();
        keptSaid = said;
        keptEnd = endAfterSpeaking;
        keptWhole = answered;
        kept = true;
        if (!answered) brain.interrupt();
        answered = true;
        endAfterSpeaking = false;
        Brain.LOG.add("Cut in while Claude spoke");
    }

    private void understood(String words) {
        if (kept) {
            round++;
            brain.interrupt();
            unanswered = true;
        } else if (records && sounded && speaker.isBusy()) {
            setAside();
        } else {
            cut();
        }
        quiet = 0;
        faults = 0;
        misses = 0;
        real = true;
        presentAt = SystemClock.elapsedRealtime();
        heard = words;
        String note = "On the call.";
        if (unanswered) {
            note = askedNote + (askedWords.isEmpty() ? " They spoke before you did."
                    : " They went on before you answered, so this is all of it. Do nothing twice that you have already done.");
            words = join(askedWords, words);
        } else if (cutAt != null) {
            note += " " + Prompts.cutIn(cutAt, keptWhole);
        }
        if (!message.isEmpty()) note += " " + Prompts.passOn(message);
        message = "";
        ask(note, words);
    }

    /** A last check against Claude hearing itself: its own words, three or more, are no person's. */
    private boolean isClaudes(String words) {
        if (!hearing || !overVoice) return false;
        Set<String> own = own();
        String[] all = letters(words).split(" ");
        int same = 0;
        for (String word : all) if (own.contains(word)) same++;
        return all.length >= 3 && same >= all.length * 0.75;
    }

    private Set<String> own() {
        return new HashSet<String>(Arrays.asList(letters(kept ? keptSaid : said).split(" ")));
    }

    /** How many of the words Claude has not said itself in this answer. */
    private int foreign(String words) {
        Set<String> own = own();
        int count = 0;
        for (String word : letters(words).split(" ")) if (!word.isEmpty() && !own.contains(word)) count++;
        return count;
    }

    private static String letters(String text) {
        return text.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{M}\\p{N}]+", " ").trim();
    }

    private static String join(String first, String second) {
        return (first + " " + second).trim();
    }

    // ---- Silence ----

    private final Runnable quietly = new Runnable() {
        @Override
        public void run() {
            quietRuns = false;
            if (over || turn != Turn.LISTENING) return;
            if (held) waitQuietly(1000);
            else nothingHeard();
        }
    };

    private void waitQuietly(long millis) {
        if (quietRuns) return;
        quietRuns = true;
        main.postDelayed(quietly, millis);
    }

    private boolean paused;
    private final Runnable tell = new Runnable() {
        @Override
        public void run() {
            if (over || message.isEmpty()) return;
            boolean pause = turn == Turn.LISTENING && records && !held;
            if (pause && paused) {
                askWithMessage();
                return;
            }
            paused = pause;
            main.postDelayed(this, PAUSE_MILLIS);
        }
    };

    private void askWithMessage() {
        String note = "On the call. The person is quiet right now. " + Prompts.passOn(message);
        message = "";
        paused = false;
        ask(note, "");
    }

    private void nothingHeard() {
        if (!message.isEmpty()) {
            askWithMessage();
            return;
        }
        if (isElsewhere()) {
            // They may be silent for as long as they like, and hear no questions about it.
            if (isAloneFor(FORGOTTEN_MILLIS)) idle.run();
            else listen();
            return;
        }
        quiet++;
        if (quiet >= (wakeUp ? QUIET_BEFORE_ENDING_WAKE_UP : QUIET_BEFORE_ENDING)) {
            Brain.LOG.add("Nobody spoke for a long time");
            finish(true);
        } else if (quiet % QUIET_BEFORE_ASKING == 0) {
            ask(Prompts.silence(quiet * QUIET_SECONDS, wakeUp), "");
        } else {
            listen();
        }
    }

    private final Runnable idle = new Runnable() {
        @Override
        public void run() {
            Brain.LOG.add("Nobody was on the line for a long time");
            finish(true);
        }
    };

    private void set(Turn now) {
        if (now != turn) {
            main.removeCallbacks(idle);
            if (now == Turn.MUTED) main.postDelayed(idle, wakeUp ? MUTED_MILLIS : FORGOTTEN_MILLIS);
            if (now == Turn.AWAY) main.postDelayed(idle, wakeUp ? IDLE_MILLIS : FORGOTTEN_MILLIS);
            if (now == Turn.NO_MICROPHONE || now == Turn.PROBLEM) main.postDelayed(idle, IDLE_MILLIS);
        }
        turn = now;
        if (now == Turn.LISTENING && records) {
            waitQuietly(QUIET_SECONDS * 1000L);
        } else {
            main.removeCallbacks(quietly);
            quietRuns = false;
        }
        if (!over) owner.onTurn();
    }
}
