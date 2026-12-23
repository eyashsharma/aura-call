import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import app.auracall.core.Hearing;
import app.auracall.core.Playback;
import java.io.File;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.Test;

/**
 * A phone on a table in a made-up room: Claude's voice comes back into the
 * microphone, and now and then a person talks over it. As on a call, Claude
 * falls silent as soon as someone is noticed.
 * Properties: ears = speech.bin, voices = the folder from make-test-voices.py.
 */
public class HearingTest {
    private static final int RATE = 16000;
    private static final int VOICE_RATE = 24000;
    private static final int PERSONS = 10;
    /** The person hears Claude stop no later than this after they begin, most of the time. */
    private static final int AT_ONCE_MILLIS = 500;

    /** How the phone and the room sound. Levels are in decibels, where 0 is as loud as it gets. */
    static final class Room {
        double echo = -40;
        /** The phone's own echo canceller, which lets short pieces through. */
        boolean canceller = true;
        double noise = -62;
        double person = -28;
        int delay = 100;
        double distortion = 2;
    }

    static final class Result {
        /** Turns that were nobody's. */
        int mistakes;
        /** Milliseconds from the first word until someone was noticed, or -1. */
        int found = -1;
        /** Milliseconds from the last word until the turn was over, or -1. */
        int ended = -1;
        int onsetError;
        String learned;
    }

    static short[] wav(String name) throws Exception {
        byte[] file = Files.readAllBytes(new File(System.getProperty("voices"), name + ".wav").toPath());
        short[] sound = new short[(file.length - 44) / 2];
        ByteBuffer.wrap(file, 44, file.length - 44).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(sound);
        return sound;
    }

    static short[] slower(short[] sound) {
        short[] out = new short[sound.length * 2 / 3];
        for (int i = 0; i < out.length; i++) {
            int at = i * 3 / 2;
            out[i] = (short) (i % 2 == 0 ? (sound[Math.max(0, at - 1)] + 2 * sound[at] + sound[at + 1]) / 4 : (sound[at] + sound[at + 1]) / 2);
        }
        return out;
    }

    static float[] loud(short[] sound, double level) {
        double power = 0;
        int count = 0;
        for (short s : sound) if (Math.abs(s) > 100) { power += (double) s * s; count++; }
        float gain = (float) (Math.pow(10, level / 20) / Math.sqrt(power / count));
        float[] out = new float[sound.length];
        for (int i = 0; i < out.length; i++) out[i] = sound[i] * gain;
        return out;
    }

    static Result call(Room room, String learned, int person, long seed, String... claude) throws Exception {
        Random random = new Random(seed);
        int length = 0;
        for (String name : claude) length += wav(name).length;
        short[] voice = new short[length];
        int at = 0;
        for (String name : claude) { short[] one = wav(name); System.arraycopy(one, 0, voice, at, one.length); at += one.length; }
        float[] dry = loud(slower(voice), -18);
        float last = 0;
        float kept = 0;
        for (int i = 0; i < dry.length; i++) { // A small loudspeaker: distorted, and without low notes.
            float s = (float) (Math.tanh(dry[i] * room.distortion) / room.distortion);
            kept = 0.85f * (kept + s - last);
            last = s;
            dry[i] = kept;
        }
        List<int[]> times = new ArrayList<>();
        List<Float> strengths = new ArrayList<>();
        double power = 0;
        for (int k = 0; k < 3200; k++) {
            if (k > 0 && (k < 40 || random.nextInt(20) != 0)) continue;
            float strength = k == 0 ? 1 : (float) (random.nextGaussian() * 0.35 * Math.exp(-k / 700.0));
            times.add(new int[] {k});
            strengths.add(strength);
            power += strength * strength;
        }
        double active = 0;
        int count = 0;
        for (float s : dry) if (Math.abs(s) > 0.003) { active += s * s; count++; }
        double gain = Math.pow(10, room.echo / 20) / Math.sqrt(power * active / count);

        int start = 16000;
        int frames = (start + dry.length) / 512 + 400;
        float[] air = new float[frames * 512 + 8000];
        int from = -1;
        int to = -1;
        if (person >= 0) {
            float[] words = loud(slower(wav("u" + person)), room.person);
            int place = start + (int) (dry.length * (0.2 + 0.4 * random.nextDouble()));
            for (int i = 0; i < words.length; i++) {
                air[place + i] += words[i];
                if (Math.abs(words[i]) < Math.pow(10, room.person / 20) * 0.5) continue;
                if (from < 0) from = place + i;
                to = place + i;
            }
        }
        Hearing hearing = new Hearing(Files.readAllBytes(new File(System.getProperty("ears")).toPath()), learned);
        Playback playback = new Playback(VOICE_RATE);
        Result result = new Result();
        int played = 0;
        int handed = 0;
        boolean paused = false;
        double cut = 1;
        double cutNext = 1;
        float hiss = 0;
        for (int n = 0; n < frames; n++) {
            short[] frame = new short[512];
            for (int i = 0; i < 512; i++) {
                int now = n * 512 + i;
                if (!paused && now >= start && played < dry.length) {
                    float s = dry[played++];
                    if (s != 0) for (int k = 0; k < strengths.size(); k++) {
                        int then = now + room.delay * RATE / 1000 + times.get(k)[0];
                        if (then < air.length) air[then] += (float) (s * strengths.get(k) * gain * cut);
                    }
                }
                if (now % 1600 == 0) cutNext = !room.canceller || random.nextInt(12) == 0 ? 1 : Math.pow(10, -(10 + random.nextInt(20)) / 20.0);
                cut += (cutNext - cut) * 0.01;
                hiss = 0.9f * hiss + (float) (random.nextGaussian() * Math.pow(10, room.noise / 20) * 0.436);
                frame[i] = (short) Math.max(-32768, Math.min(32767, (air[now] + hiss) * 32768));
            }
            long head = played * 3L / 2;
            while (handed < voice.length && handed < head + 4800) {
                int part = Math.min(480, voice.length - handed);
                playback.add(voice, handed, part);
                handed += part;
            }
            int now = (n + 1) * 512;
            if (result.found >= 0 && result.ended < 0) paused = true;
            switch (hearing.frame(frame, playback.lately(head, now / 16))) {
                case STARTED:
                    if (from >= 0 && now > from && result.ended < 0 && now < to + 16000) {
                        if (result.found < 0) {
                            result.found = (now - from) / 16;
                            result.onsetError = (now - hearing.onset() * 512 - from) / 16;
                        }
                    } else if (played < dry.length) result.mistakes++;
                    break;
                case ENDED:
                    if (from >= 0 && result.found >= 0) {
                        if (result.ended < 0) result.ended = (now - to) / 16;
                    } else hearing.wasEcho(); // Speech recognition found no words of a person.
                    paused = false;
                    break;
                default:
            }
        }
        result.learned = hearing.learned();
        return result;
    }

    // ---- Tests ----

    private static final String[] ALL = {"c0", "c1", "c2", "c3", "c4"};

    /** How many of the ten sentences were noticed, and that nothing else was. */
    private static int found(Room room, String learned, int most) throws Exception {
        int found = 0;
        int mistakes = 0;
        int atOnce = 0;
        for (int i = 0; i < PERSONS; i++) {
            Result one = call(room, learned, i, 10 + i, "c" + i % 5);
            mistakes += one.mistakes;
            if (one.found < 0) continue;
            found++;
            if (one.found <= AT_ONCE_MILLIS) atOnce++;
            assertTrue("sentence " + i + " ended after " + one.ended, one.ended > 350 && one.ended < 1200);
            // The end of a word can be what gives the person away when an echo covers the rest.
            if (room.canceller) assertTrue("the beginning is in the recording: " + one.onsetError, one.onsetError <= 60);
        }
        assertTrue("turns of nobody: " + mistakes, mistakes <= most);
        assertTrue("at once: " + atOnce + " of " + found, atOnce >= found * 0.8);
        return found;
    }

    @Test
    public void claudeIsNotTakenForAPerson() throws Exception {
        for (double echo : new double[] {-50, -40, -34}) {
            Room room = new Room();
            room.echo = echo;
            Result first = call(room, "", -1, 1, ALL);
            assertTrue("first call at " + echo + ": " + first.mistakes, first.mistakes <= 1);
            int later = call(room, first.learned, -1, 2, ALL).mistakes;
            assertTrue("later calls at " + echo + ": " + later, later <= (echo > -38 ? 1 : 0));
        }
    }

    @Test
    public void personCutsIn() throws Exception {
        for (double echo : new double[] {-50, -38}) {
            Room room = new Room();
            room.echo = echo;
            assertTrue(found(room, call(room, "", -1, 1, ALL).learned, 0) >= 9);
        }
    }

    @Test
    public void aPhoneWithoutAnEchoCanceller() throws Exception {
        Room room = new Room();
        room.canceller = false;
        room.echo = -40;
        room.person = -24;
        Result first = call(room, "", -1, 1, ALL);
        assertTrue(first.mistakes <= 1);
        assertTrue(found(room, first.learned, 0) >= 8);
        // Far too loud to hear a person over it. Then Claude just speaks on, and a tap still works.
        room.echo = -22;
        first = call(room, "", -1, 1, ALL);
        assertTrue("it learns quickly: " + first.mistakes, first.mistakes <= 4);
        assertEquals(0, call(room, first.learned, -1, 2, ALL).mistakes);
    }

    @Test
    public void aFanInTheRoom() throws Exception {
        Room room = new Room();
        room.noise = -52;
        room.person = -26;
        Result first = call(room, "", -1, 1, ALL);
        assertTrue(first.mistakes <= 1);
        assertTrue(found(room, first.learned, 1) >= 6);
    }

    /** One frame after another of the person's sentence, or of nobody, while someone else talks on and on. */
    private static int[] street(Hearing hearing, int person, double others, int seconds) throws Exception {
        float[] air = new float[seconds * RATE];
        for (int at = 0, n = 0; at < air.length; n++) {
            float[] words = loud(slower(wav("c" + n % 5)), others);
            for (int i = 0; i < words.length && at + i < air.length; i++) air[at + i] += words[i];
            at += words.length;
        }
        int to = 0;
        if (person >= 0) {
            float[] words = loud(slower(wav("u" + person)), -26);
            for (int i = 0; i < words.length; i++) {
                air[2 * RATE + i] += words[i];
                if (Math.abs(words[i]) > 0.02) to = 2 * RATE + i;
            }
        }
        int started = 0;
        int ended = -1;
        for (int n = 0; (n + 1) * 512 <= air.length && ended < 0; n++) {
            short[] frame = new short[512];
            for (int i = 0; i < 512; i++) frame[i] = (short) Math.max(-32768, Math.min(32767, air[n * 512 + i] * 32768));
            Hearing.Event event = hearing.frame(frame, null);
            if (event == Hearing.Event.STARTED) started++;
            if (event == Hearing.Event.ENDED && person >= 0 && (n + 1) * 512 > to) ended = ((n + 1) * 512 - to) / 16;
        }
        return new int[] {started, ended};
    }

    @Test
    public void otherPeopleAround() throws Exception {
        byte[] weights = Files.readAllBytes(new File(System.getProperty("ears")).toPath());
        for (int person : new int[] {0, 1, 3, 7}) {
            Hearing hearing = new Hearing(weights, "");
            int ended = street(hearing, person, -42, 12)[1];
            assertTrue("the turn ends although others talk on: " + ended, ended > 400 && ended < 1800);
            hearing.wasPerson(hearing.turn());
            assertEquals("others start no turn", 0, street(hearing, -1, -46, 8)[0]);
            assertTrue("the person still does", street(hearing, person, -46, 8)[0] > 0);
        }
        // As loud as the person: no silence shows the end, so the call ends the turn, and what goes on is background.
        Hearing hearing = new Hearing(weights, "");
        assertEquals(-1, street(hearing, 0, -26, 8)[1]);
        hearing.endTurn();
        assertEquals(Hearing.Event.ENDED, hearing.frame(new short[512], null));
        hearing.wasBackground();
        assertEquals(0, street(hearing, -1, -28, 2)[0]);
    }

    /** For setting the limits: one line for each kind of room. */
    public static void main(String[] args) {
        List<Room> rooms = new ArrayList<>();
        for (boolean canceller : new boolean[] {true, false}) for (double distortion : new double[] {1, 4}) {
            for (double echo : new double[] {-55, -45, -35, -28, -22}) {
                Room room = new Room();
                room.canceller = canceller;
                room.distortion = distortion;
                room.echo = echo;
                rooms.add(room);
            }
        }
        rooms.stream().parallel().map(room -> {
            try {
                Result first = call(room, "", -1, 1, "c0", "c1", "c2", "c3", "c4");
                Result second = call(room, first.learned, -1, 2, "c4", "c2", "c0", "c3", "c1");
                String line = String.format("%4.0f %-5s %.0f | mistakes %d then %d |", room.echo, room.canceller, room.distortion, first.mistakes, second.mistakes);
                for (double level : new double[] {-22, -28, -34}) {
                    room.person = level;
                    List<Integer> found = new ArrayList<>();
                    int mistakes = 0;
                    int ended = 0;
                    for (int i = 0; i < PERSONS; i++) {
                        Result one = call(room, second.learned, i, 10 + i, "c" + i % 5);
                        mistakes += one.mistakes;
                        if (one.found >= 0) found.add(one.found);
                        if (one.ended >= 0) ended++;
                    }
                    Collections.sort(found);
                    line += String.format("  %.0f: %2d found, %4s ms, %2d ended, %d wrong |", level, found.size(), found.isEmpty() ? "-" : found.get(found.size() / 2), ended, mistakes);
                }
                return line;
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        }).collect(Collectors.toList()).forEach(System.out::println);
    }
}
