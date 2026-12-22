import app.auracall.core.*;
import java.io.File;
import java.util.Arrays;

/**
 * Sets up Omega on this computer with the real archives and lets it speak, without Android.
 * Args: BASE PROGRAM LIBRARY_SHA256
 *   BASE            has bin/proot, an unpacked Ubuntu in linux, and the two archives in
 *                   voice-downloads as program.tar.bz2 and model.tar.bz2
 *   PROGRAM         the voice program, built for this computer
 *   LIBRARY_SHA256  of program.tar.bz2, the sherpa-onnx archive for this computer
 */
public class VoiceTest {
    public static void main(String[] a) throws Exception {
        Linux linux = new Linux(new File(a[0]).getAbsoluteFile());
        Log log = new Log();
        VoiceKit kit = new VoiceKit(linux, new File(a[1]), new VoiceKit.Archive("https://invalid.example/", a[2]), VoiceKit.MODEL, log);
        VoiceKit.Speed speed = kit.install("नमस्ते! सुबह के साढ़े सात बज गए हैं।", new VoiceKit.Steps() {
            public void step(String title) { System.out.println(title); }
            public void at(long done, long total) {}
            public boolean stopped() { return false; }
        });
        System.out.println(log.text());
        File home = new File(linux.root, "opt/voice");
        check(!new File(a[0], "voice-downloads").exists(), "the archives are gone");
        if (!speed.isEnough()) {
            check(kit.speed() == null && !home.exists(), "too slow, so nothing stays");
            return;
        }
        check(kit.speed().threads == speed.threads, "the speed is kept");
        check(kit.sample().length() > 24000 * 2, "there is a sample");
        System.out.println("On the disk: " + size(home) / 1000000 + " MB");
        VoiceMaker maker = kit.open();
        for (String words : new String[] {"हाँ, हो गया।", "मैंने आपका alarm सुबह पाँच बजे के लिए set कर दिया है।"}) {
            long begin = System.nanoTime();
            short[] sound = maker.make(words);
            int loudest = 0;
            for (short s : sound) loudest = Math.max(loudest, Math.abs((int) s));
            System.out.printf("%d ms for %.2f s of speech, loudest %d%n", (System.nanoTime() - begin) / 1000000, sound.length / (double) maker.rate, loudest);
            check(loudest > 3000 && loudest < 32768, "it can be heard");
        }
        maker.close();
        boolean failed = false;
        try {
            maker.make("हाँ");
        } catch (java.io.IOException expected) {
            failed = true;
        }
        check(failed, "a closed voice fails");
        kit.remove();
        check(kit.speed() == null && !home.exists(), "it can be removed");
    }

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
        System.out.println("ok: " + what);
    }

    private static long size(File file) {
        File[] children = file.listFiles();
        return children == null ? file.length() : Arrays.stream(children).mapToLong(VoiceTest::size).sum();
    }
}
