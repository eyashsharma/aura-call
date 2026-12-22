package app.auracall.core;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * The voice that is made on this phone: Kokoro, spoken by sherpa-onnx inside the
 * small Linux system. Downloads it, measures how fast this phone is, and keeps
 * it only when that is fast enough for a call.
 */
public final class VoiceKit {
    /** One file to download. */
    public static final class Archive {
        final String url;
        final String sha256;

        public Archive(String url, String sha256) {
            this.url = url;
            this.sha256 = sha256;
        }
    }

    private static final String RELEASES = "https://github.com/k2-fsa/sherpa-onnx/releases/download/";
    public static final Archive PROGRAM_ARM64 = new Archive(
            RELEASES + "v1.13.8/sherpa-onnx-v1.13.8-linux-aarch64-shared-cpu.tar.bz2",
            "4e3734f82bc1379fd91f219f5869c7e9d03b7a4f7561907d8abca4849c51a789");
    public static final Archive MODEL = new Archive(
            RELEASES + "tts-models/kokoro-multi-lang-v1_0.tar.bz2",
            "60703707bc05ccd48d60e1eb723f38b07d6e474795a0b6a588d7220400e0f7a4");

    /** The number of the voice hm_omega in the model, and its language. */
    private static final int SPEAKER = 33;
    private static final String LANGUAGE = "hi";
    /** Making a sentence may take at most this share of the time it takes to say it. */
    public static final double FAST_ENOUGH = 0.75;
    private static final long SPACE_NEEDED = 1200L * 1000 * 1000;
    private static final String FOLDER = "/opt/voice";

    /** Hears which step is running. */
    public interface Steps extends Progress {
        void step(String title);
    }

    /** How this phone did. */
    public static final class Speed {
        /** Time to make a sentence, divided by the time it takes to say it. */
        public final double share;
        public final int threads;

        Speed(double share, int threads) {
            this.share = share;
            this.threads = threads;
        }

        public boolean isEnough() {
            return share <= FAST_ENOUGH;
        }
    }

    private final Linux linux;
    /** The voice program that came with the app. */
    private final File program;
    private final Archive library;
    private final Archive model;
    private final Log log;
    private final File home;
    private final File downloads;
    private final File record;

    public VoiceKit(Linux linux, File program, Archive library, Archive model, Log log) {
        this.linux = linux;
        this.program = program;
        this.library = library;
        this.model = model;
        this.log = log;
        home = new File(linux.root, FOLDER.substring(1));
        downloads = new File(linux.base, "voice-downloads");
        record = new File(home, "speed.json");
    }

    /** The measured speed, or null when the voice is not on this phone. */
    public Speed speed() {
        try {
            JSONObject json = new JSONObject(Files2.read(record));
            return new Speed(json.getDouble("share"), json.getInt("threads"));
        } catch (IOException missing) {
            return null;
        } catch (JSONException damaged) {
            return null;
        }
    }

    /** The sentence that was made during the measuring, as a sound file. */
    public File sample() {
        return new File(home, "sample.wav");
    }

    /** Starts the voice. This takes a few seconds, because the model is loaded into memory. */
    public VoiceMaker open() throws IOException {
        Speed speed = speed();
        if (speed == null) throw new IOException("The voice is not on this phone");
        return open(speed.threads);
    }

    private VoiceMaker open(int threads) throws IOException {
        placeProgram();
        return new VoiceMaker(linux, FOLDER, SPEAKER, LANGUAGE, threads);
    }

    /** Downloads the voice and measures it. When it is too slow, nothing of it stays on the phone. */
    public Speed install(String sentence, Steps steps) throws IOException {
        remove();
        downloads.mkdirs();
        if (linux.base.getUsableSpace() < SPACE_NEEDED) {
            throw new IOException("This needs 1.2 GB of free storage while it is set up, and 400 MB after that.");
        }
        steps.step("Downloading");
        File modelFile = new File(downloads, "model.tar.bz2");
        File libraryFile = new File(downloads, "program.tar.bz2");
        Downloader.fetch(library.url, libraryFile, "SHA-256", library.sha256, steps);
        Downloader.fetch(model.url, modelFile, "SHA-256", model.sha256, steps);

        steps.step("Unpacking");
        boolean kept = false;
        try {
            unpack(libraryFile, new File(home, "lib"), new Tar.Filter() {
                @Override
                public String map(String name) {
                    String file = name.substring(name.lastIndexOf('/') + 1);
                    return file.equals("libonnxruntime.so") || file.equals("libsherpa-onnx-c-api.so") ? file : null;
                }
            }, steps);
            unpack(modelFile, new File(home, "model"), new Tar.Filter() {
                @Override
                public String map(String name) {
                    return needed(name.substring(name.indexOf('/') + 1));
                }
            }, steps);

            steps.step("Measuring how fast this phone is");
            Speed speed = measure(sentence, steps);
            log.add("The voice made on this phone needs " + Math.round(speed.share * 100)
                    + " % of the speaking time, with " + speed.threads + " threads");
            if (speed.isEnough()) {
                try {
                    Files2.write(record, new JSONObject().put("share", speed.share).put("threads", speed.threads).toString());
                } catch (JSONException impossible) {
                    throw new IOException(impossible);
                }
                kept = true;
            }
            Files2.delete(downloads);
            return speed;
        } finally {
            if (!kept) remove();
        }
    }

    /** Takes the voice off this phone. */
    public void remove() {
        Files2.delete(home);
    }

    /** True when an earlier setup began and did not finish. */
    public boolean isPartial() {
        return downloads.isDirectory();
    }

    /** Takes away what a download left behind that will not go on. */
    public void forgetDownload() {
        Files2.delete(downloads);
    }

    private static String needed(String name) {
        if (name.equals("model.onnx") || name.equals("voices.bin") || name.equals("tokens.txt") || name.equals("LICENSE")) return name;
        String data = "espeak-ng-data/";
        if (!name.startsWith(data)) return null;
        // The data has a dictionary for each of a hundred languages. Two are needed.
        return !name.endsWith("_dict") || name.equals(data + "hi_dict") || name.equals(data + "en_dict") ? name : null;
    }

    private void placeProgram() throws IOException {
        home.mkdirs();
        File place = new File(home, "voice");
        File fresh = new File(home, "voice.new");
        Files.copy(program.toPath(), fresh.toPath(), StandardCopyOption.REPLACE_EXISTING);
        fresh.setExecutable(true, false);
        Files.move(fresh.toPath(), place.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    /** Ubuntu's small system can read this kind of archive only with a program, and the voice program does it. */
    private void unpack(File archive, File to, Tar.Filter filter, Progress progress) throws IOException {
        placeProgram();
        ProcessBuilder builder = linux.command(java.util.Collections.<String, String>emptyMap(), FOLDER + "/voice", "unpack");
        builder.redirectInput(archive).redirectError(new File("/dev/null"));
        Process process = builder.start();
        InputStream in = new BufferedInputStream(process.getInputStream(), 1 << 16);
        try {
            Tar.extract(in, to, filter, progress);
        } finally {
            process.destroyForcibly();
            in.close();
        }
    }

    private Speed measure(String sentence, Progress progress) throws IOException {
        Speed best = null;
        int cores = Runtime.getRuntime().availableProcessors();
        for (int threads : new int[] {4, 2}) {
            if (threads > cores && threads > 2) continue;
            VoiceMaker maker = open(threads);
            try {
                // The first sentence also gets the program going, so it does not count.
                short[] sound = maker.make(sentence);
                long begin = System.nanoTime();
                for (int i = 0; i < 2; i++) {
                    if (progress.stopped()) throw new StoppedException();
                    sound = maker.make(sentence);
                }
                double seconds = (System.nanoTime() - begin) / 2e9;
                Speed speed = new Speed(seconds * maker.rate / Math.max(1, sound.length), threads);
                if (best == null || speed.share < best.share) best = speed;
                Wav.write(sample(), sound, maker.rate);
            } finally {
                maker.close();
            }
        }
        return best;
    }
}
