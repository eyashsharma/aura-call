package app.auracall.core;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.Base64;
import java.util.Collections;
import java.util.zip.GZIPInputStream;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * One-time setup: unpacks a small Ubuntu system and installs the official,
 * unmodified Claude Code program into it. Every step can be repeated, so a
 * setup that stopped half way continues where it was.
 */
public final class Installer {
    /** What to download for one processor type. */
    public static final class Source {
        final String ubuntuUrl;
        final String ubuntuSha256;
        final String claudePackage;

        public Source(String ubuntuUrl, String ubuntuSha256, String claudePackage) {
            this.ubuntuUrl = ubuntuUrl;
            this.ubuntuSha256 = ubuntuSha256;
            this.claudePackage = claudePackage;
        }
    }

    private static final String UBUNTU = "https://cdimage.ubuntu.com/ubuntu-base/releases/24.04/release/";
    private static final String REGISTRY = "https://registry.npmjs.org/";

    public static final Source ARM64 = new Source(
            UBUNTU + "ubuntu-base-24.04.5-base-arm64.tar.gz",
            "a91d5a93010193712d346d761372b7c9db6dfcf093893161c64ca107f05914f2",
            "@anthropic-ai/claude-code-linux-arm64");

    /** Shows which step is running. */
    public interface Steps extends Progress {
        void step(int number, String title);
    }

    public static final int STEP_COUNT = 5;

    private final Linux linux;
    private final Source source;
    private final String probeShell;
    private final Log log;
    private final File downloads;
    private final File record;

    public Installer(Linux linux, Source source, String probeShell, Log log) {
        this.linux = linux;
        this.source = source;
        this.probeShell = probeShell;
        this.log = log;
        this.downloads = new File(linux.base, "downloads");
        this.record = new File(linux.base, "installed.json");
    }

    public boolean isInstalled() {
        return record.isFile();
    }

    /** True when an earlier setup began and did not finish. */
    public boolean isPartial() {
        return !isInstalled() && downloads.isDirectory();
    }

    public String version() {
        try {
            return new JSONObject(Files2.read(record)).optString("claudeCode");
        } catch (IOException missing) {
            return "";
        } catch (JSONException damaged) {
            return "";
        }
    }

    /** Runs every step that is not done yet. The proot files must already be in place. */
    public void install(Steps steps) throws IOException {
        downloads.mkdirs();

        long start = begin(steps, 1, "Checking that this phone can run the engine");
        String probe = linux.probe(probeShell);
        if (!probe.contains("engine-ok")) throw new IOException("Unexpected answer from the engine: " + probe);
        end("Engine check", start);

        File ubuntu = new File(downloads, "ubuntu.tar.gz");
        if (!linux.root.isDirectory()) {
            start = begin(steps, 2, "Downloading Ubuntu");
            Downloader.fetch(source.ubuntuUrl, ubuntu, "SHA-256", source.ubuntuSha256, steps);
            end("Ubuntu download", start);

            start = begin(steps, 3, "Unpacking Ubuntu");
            File fresh = new File(linux.base, "linux.new");
            Files2.delete(fresh);
            unpack(ubuntu, fresh, null, steps);
            if (!fresh.renameTo(linux.root)) throw new IOException("Could not finish unpacking Ubuntu");
            end("Ubuntu unpack", start);
        }
        ubuntu.delete();

        start = begin(steps, 4, "Downloading Claude Code");
        String version = installClaudeCode(steps);
        end("Claude Code download and unpack", start);

        start = begin(steps, 5, "Starting Claude Code for the first time");
        linux.prepare();
        String answer = Linux.run(linux.command(Collections.<String, String>emptyMap(), "claude", "--version"), 180);
        if (!answer.contains(version)) throw new IOException("Unexpected answer from Claude Code: " + answer);
        end("Claude Code first start", start);

        try {
            Files2.write(record, new JSONObject().put("claudeCode", version).toString());
        } catch (JSONException impossible) {
            throw new IOException(impossible);
        }
        Files2.delete(downloads);
    }

    private String installClaudeCode(Steps steps) throws IOException {
        String version;
        String url;
        String sha512;
        try {
            JSONObject info = new JSONObject(Downloader.text(REGISTRY + source.claudePackage + "/stable"));
            version = info.getString("version");
            JSONObject dist = info.getJSONObject("dist");
            url = dist.getString("tarball");
            String integrity = dist.getString("integrity");
            if (!integrity.startsWith("sha512-")) throw new IOException("No usable checksum for Claude Code");
            sha512 = hex(Base64.getDecoder().decode(integrity.substring(7)));
        } catch (JSONException problem) {
            throw new IOException("Could not read the Claude Code release details", problem);
        }
        if (!version.matches("[0-9A-Za-z.+-]+") || !url.startsWith(REGISTRY + source.claudePackage + "/")) {
            throw new IOException("Unexpected Claude Code release details");
        }

        File home = new File(linux.root, "opt/claude-code/" + version);
        if (!new File(home, "claude").isFile()) {
            File archive = new File(downloads, "claude-code.tgz");
            Downloader.fetch(url, archive, "SHA-512", sha512, steps);
            File fresh = new File(linux.root, "opt/claude-code.new");
            Files2.delete(fresh);
            unpack(archive, fresh, new Tar.Filter() {
                @Override
                public String map(String name) {
                    return name.startsWith("package/") ? name.substring(8) : null;
                }
            }, steps);
            File program = new File(fresh, "claude");
            if (!program.isFile()) throw new IOException("The Claude Code download has no program in it");
            program.setExecutable(true, false);
            Files2.delete(new File(linux.root, "opt/claude-code"));
            home.getParentFile().mkdirs();
            if (!fresh.renameTo(home)) throw new IOException("Could not finish unpacking Claude Code");
            archive.delete();
        }
        File command = new File(linux.root, "usr/local/bin/claude");
        command.getParentFile().mkdirs();
        Files.deleteIfExists(command.toPath());
        Files.createSymbolicLink(command.toPath(),
                command.toPath().getFileSystem().getPath("/opt/claude-code/" + version + "/claude"));
        return version;
    }

    private static void unpack(File archive, File to, Tar.Filter filter, Progress progress) throws IOException {
        InputStream in = new GZIPInputStream(new BufferedInputStream(new FileInputStream(archive), 1 << 16), 1 << 16);
        try {
            Tar.extract(in, to, filter, progress);
        } finally {
            in.close();
        }
    }

    private long begin(Steps steps, int number, String title) throws StoppedException {
        if (steps.stopped()) throw new StoppedException();
        steps.step(number, title);
        log.add("Step " + number + ": " + title);
        return System.nanoTime();
    }

    private void end(String what, long start) {
        log.add(what + " done in " + (System.nanoTime() - start) / 1000000000L + " s");
    }

    private static String hex(byte[] bytes) {
        StringBuilder out = new StringBuilder();
        for (byte b : bytes) out.append(String.format("%02x", b & 0xff));
        return out.toString();
    }
}
