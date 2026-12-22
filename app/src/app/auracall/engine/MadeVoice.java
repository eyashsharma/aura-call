package app.auracall.engine;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import app.auracall.core.Linux;
import app.auracall.core.VoiceKit;
import app.auracall.core.VoiceMaker;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Omega, the Hindi voice that this phone makes itself. */
final class MadeVoice implements VoiceSource {
    /** Stands for this voice where the app keeps the name of the chosen one. */
    static final String ID = "omega";
    private static final int FIRST_PIECE = 12;
    private static final int LONG_PIECE = 45;
    /** How many letters it says in a second, for a piece that is not made yet. */
    private static final int LETTERS_A_SECOND = 15;
    /** The first piece may wait this long, so that the second one follows it without a gap. */
    private static final long MOST_WAIT_MILLIS = 800;
    /** After this much speech in a call it is clear whether the phone keeps up. */
    private static final long JUDGE_AFTER_MILLIS = 8000;

    /** The loaded voice. It is ready before the call begins, and goes when the call ends. */
    private static final class Engine {
        final ExecutorService worker = Executors.newSingleThreadExecutor();
        /** Hands out what is made, in order, and holds the first piece back when that helps. */
        final ExecutorService giver = Executors.newSingleThreadExecutor();
        /** The letters of the pieces that are still to be made. */
        final Queue<Integer> waiting = new ConcurrentLinkedQueue<Integer>();
        final double measured;
        volatile VoiceMaker maker;
        volatile boolean closed;
        // Worker thread only.
        String problem = "";
        long madeMillis;
        long spokenMillis;
        long playsUntil;

        Engine(final Context context) {
            VoiceKit.Speed speed = VoiceSetup.kit(context).speed();
            measured = speed == null ? 1 : speed.share;
            worker.execute(new Runnable() {
                @Override
                public void run() {
                    long begin = System.nanoTime();
                    try {
                        Phone.placePrograms(context, new Linux(context.getFilesDir()));
                        VoiceMaker fresh = VoiceSetup.kit(context).open();
                        maker = fresh;
                        if (closed) fresh.close();
                        else Brain.LOG.add("Omega was ready after " + (System.nanoTime() - begin) / 1000000 + " ms");
                    } catch (IOException broken) {
                        problem = "Omega did not start: " + broken.getMessage();
                        if (!closed) Brain.LOG.add(problem);
                    }
                }
            });
        }

        void close() {
            closed = true;
            VoiceMaker now = maker;
            if (now != null) now.close();
            worker.shutdown();
            giver.shutdownNow();
        }

        short[] make(String words) throws IOException {
            if (closed || !problem.isEmpty()) throw new IOException(problem);
            long begin = System.nanoTime();
            short[] sound = maker.make(words);
            madeMillis += (System.nanoTime() - begin) / 1000000;
            spokenMillis += sound.length * 1000L / maker.rate;
            return sound;
        }

        /** How long the piece that was just made should wait, so that the next one is ready when it ends. */
        long delay(long millis) {
            long now = System.nanoTime() / 1000000;
            Integer next = waiting.peek();
            long wait = 0;
            if (now >= playsUntil && next != null) {
                double share = spokenMillis > 3000 ? madeMillis / (double) spokenMillis : measured;
                wait = Math.max(0, Math.min(MOST_WAIT_MILLIS, (long) (next * 1000L / LETTERS_A_SECOND * share) - millis));
            }
            playsUntil = Math.max(now, playsUntil) + wait + millis;
            return wait;
        }

        boolean isTooSlow() {
            return spokenMillis > JUDGE_AFTER_MILLIS && madeMillis > spokenMillis;
        }
    }

    /** Main thread only. */
    private static Engine engine;

    private final Context context;
    private final Locale locale;
    private final Handler main = new Handler(Looper.getMainLooper());
    private Sink sink;
    /** Counts what was stopped, so that a sentence from before is not made anymore. */
    private volatile int round;
    private int waiting;

    private MadeVoice(Context context, Locale locale) {
        this.context = context;
        this.locale = locale;
    }

    /** The voice that the person chose for this language. */
    static VoiceSource chosen(Context context, Locale locale) {
        return isChosen(context) ? new MadeVoice(context, locale) : new PhoneVoice(context, locale);
    }

    static boolean isChosen(Context context) {
        return new Store(context).voice().equals(ID) && VoiceSetup.kit(context).speed() != null;
    }

    /** Loads the voice while the phone still rings, so that the call can begin at once. */
    static void warm(Context context) {
        if (engine == null && isChosen(context)) engine = new Engine(context.getApplicationContext());
    }

    /** Gives the memory back. */
    static void cool() {
        if (engine != null) engine.close();
        engine = null;
    }

    @Override
    public void start(final Sink to) {
        sink = to;
        warm(context);
        final Engine mine = engine;
        if (mine == null) {
            to.onReady("Omega is not on this phone.");
            return;
        }
        mine.worker.execute(new Runnable() {
            @Override
            public void run() {
                to.onReady(mine.problem);
            }
        });
    }

    @Override
    public void say(final String id, String sentence) {
        final Engine mine = engine;
        if (mine == null) {
            sink.onFailed(id);
            return;
        }
        final List<String> pieces = pieces(sentence, waiting == 0);
        final int now = round;
        waiting++;
        for (String piece : pieces) mine.waiting.add(piece.length());
        mine.worker.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    if (now == round) speak(mine, id, pieces, now);
                    else for (String ignored : pieces) mine.waiting.poll();
                } catch (IOException broken) {
                    if (now == round && !mine.closed) {
                        Brain.LOG.add("Omega: " + broken.getMessage());
                        sink.onFailed(id);
                    }
                } finally {
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            waiting--;
                        }
                    });
                }
            }
        });
    }

    private void speak(Engine mine, final String id, List<String> pieces, final int now) throws IOException {
        if (mine.isTooSlow()) throw new IOException("this phone does not keep up in this call");
        final int rate = mine.maker.rate;
        for (String piece : pieces) {
            mine.waiting.poll();
            final short[] sound = mine.make(piece);
            if (now != round) return;
            // The voice stops right after the last word. People take a short breath.
            final short[] breath = new short[rate * (piece.endsWith(",") ? 6 : 16) / 100];
            final long wait = mine.delay((sound.length + breath.length) * 1000L / rate);
            mine.giver.execute(new Runnable() {
                @Override
                public void run() {
                    try {
                        Thread.sleep(wait);
                    } catch (InterruptedException closed) {
                        return;
                    }
                    if (now != round) return;
                    sink.onSound(id, sound, rate);
                    sink.onSound(id, breath, rate);
                }
            });
        }
        mine.giver.execute(new Runnable() {
            @Override
            public void run() {
                if (now == round) sink.onWhole(id);
            }
        });
    }

    /**
     * A sentence is only heard once all of it is made. So the first one of an answer
     * is cut at its first comma, and a long one at a later comma.
     */
    static List<String> pieces(String sentence, boolean first) {
        List<String> pieces = new ArrayList<String>();
        String rest = sentence;
        int least = first ? FIRST_PIECE : LONG_PIECE;
        while (true) {
            int comma = rest.indexOf(", ", least);
            if (comma < 0 || rest.length() - comma < FIRST_PIECE) break;
            pieces.add(rest.substring(0, comma + 1));
            rest = rest.substring(comma + 2);
            least = LONG_PIECE;
        }
        pieces.add(rest);
        return pieces;
    }

    @Override
    public boolean likesLongTexts() {
        return false;
    }

    @Override
    public void stop() {
        round++;
        final Engine mine = engine;
        if (mine == null) return;
        mine.worker.execute(new Runnable() {
            @Override
            public void run() {
                mine.playsUntil = 0;
            }
        });
    }

    @Override
    public void close() {
        round++;
    }

    @Override
    public VoiceSource other() {
        cool();
        Brain.LOG.add("A voice of the phone goes on");
        return new PhoneVoice(context, locale);
    }
}
