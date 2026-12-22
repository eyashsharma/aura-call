package app.auracall.core;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;

/** The small Linux system that lives in the app's private storage and runs through proot. */
public final class Linux {
    /** Where the helper inside Linux leaves a sign-in page for the app to open. */
    private static final String OPEN_URL = "/run/aura/open-url";
    private static final String OPENER = "/usr/local/bin/aura-open-url";

    public final File base;
    public final File root;
    private final File bin;
    private final File tmp;
    private final File fake;
    private List<String> dns = Collections.emptyList();

    public Linux(File base) {
        this.base = base;
        this.root = new File(base, "linux");
        this.bin = new File(base, "bin");
        this.tmp = new File(base, "tmp");
        this.fake = new File(base, "proc");
    }

    public File proot() {
        return new File(bin, "proot");
    }

    public File loader() {
        return new File(bin, "loader");
    }

    public void useDns(List<String> servers) {
        dns = new ArrayList<String>(servers);
    }

    public File openUrlFile() {
        return new File(root, OPEN_URL.substring(1));
    }

    /** Writes the files that depend on the phone's current state. Call before each start. */
    public void prepare() throws IOException {
        // Calls and the main chat start on their own threads and write the same files.
        synchronized (Linux.class) {
            writeFiles();
        }
    }

    private void writeFiles() throws IOException {
        tmp.mkdirs();
        StringBuilder resolv = new StringBuilder();
        for (String server : dns) resolv.append("nameserver ").append(server).append('\n');
        resolv.append("nameserver 1.1.1.1\nnameserver 8.8.8.8\n");
        Files2.delete(new File(root, "etc/resolv.conf"));
        Files2.write(new File(root, "etc/resolv.conf"), firstThree(resolv.toString()));
        Files2.write(new File(root, "etc/hosts"), "127.0.0.1 localhost\n::1 localhost\n");
        File opener = new File(root, OPENER.substring(1));
        Files2.write(opener, "#!/bin/sh\n"
                + "umask 077\n"
                + "printf '%s' \"$1\" > " + OPEN_URL + ".new && mv " + OPEN_URL + ".new " + OPEN_URL + "\n");
        opener.setExecutable(true, false);
        openUrlFile().getParentFile().mkdirs();
        openUrlFile().delete();
        new File(root, "root/work").mkdirs();
        writeFakeProc();
    }

    /** Writes a file inside Linux that only this app can read. */
    void writePrivate(String path, String text) throws IOException {
        File file = new File(root, path);
        Files2.write(file, text);
        file.setReadable(false, false);
        file.setReadable(true, true);
    }

    /** Resolvers read at most three servers, so extra lines only mislead. */
    private static String firstThree(String lines) {
        StringBuilder out = new StringBuilder();
        int count = 0;
        for (String line : lines.split("\n")) if (count++ < 3) out.append(line).append('\n');
        return out.toString();
    }

    /** Android hides some /proc files from apps. Programs that read them get plain stand-ins. */
    private void writeFakeProc() throws IOException {
        int cores = Math.max(1, Runtime.getRuntime().availableProcessors());
        StringBuilder stat = new StringBuilder("cpu  1000 0 1000 100000 0 0 0 0 0 0\n");
        for (int i = 0; i < cores; i++) stat.append("cpu").append(i).append(" 100 0 100 10000 0 0 0 0 0 0\n");
        stat.append("intr 0\nctxt 0\nbtime 1700000000\nprocesses 1\nprocs_running 1\nprocs_blocked 0\n");
        Files2.write(new File(fake, "stat"), stat.toString());
        Files2.write(new File(fake, "loadavg"), "0.10 0.10 0.10 1/100 1000\n");
        Files2.write(new File(fake, "uptime"), "10000.00 80000.00\n");
        Files2.write(new File(fake, "version"), "Linux version 6.1.0 (android) #1 SMP PREEMPT\n");
        Files2.write(new File(fake, "vmstat"), "nr_free_pages 100000\n");
    }

    /** Builds a command that runs inside the small Linux system. */
    public ProcessBuilder command(Map<String, String> extraEnv, String... command) {
        List<String> args = new ArrayList<String>(Arrays.asList(
                proot().getPath(), "--kill-on-exit", "--link2symlink", "-0", "-L",
                "-r", root.getPath(), "-w", "/root/work",
                "-b", "/dev", "-b", "/proc", "-b", "/sys",
                "-b", "/proc/self/fd:/dev/fd",
                "-b", new File(root, "tmp").getPath() + ":/dev/shm"));
        for (String name : new String[] {"stat", "loadavg", "uptime", "version", "vmstat"}) {
            if (!readable("/proc/" + name)) {
                args.add("-b");
                args.add(new File(fake, name).getPath() + ":/proc/" + name);
            }
        }
        args.addAll(Arrays.asList("/usr/bin/env", "-i",
                "HOME=/root", "USER=root", "LOGNAME=root", "SHELL=/bin/bash", "LANG=C.UTF-8", "TERM=dumb",
                "TMPDIR=/tmp", "TZ=" + TimeZone.getDefault().getID(),
                "PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin",
                "BROWSER=" + OPENER, "DISABLE_AUTOUPDATER=1"));
        for (Map.Entry<String, String> entry : extraEnv.entrySet()) {
            args.add(entry.getKey() + "=" + entry.getValue());
        }
        args.addAll(Arrays.asList(command));
        return host(args);
    }

    /** Checks that this phone lets the app run proot at all, before anything is downloaded. */
    public String probe(String shell) throws IOException {
        tmp.mkdirs();
        return run(host(Arrays.asList(proot().getPath(), "--kill-on-exit", "-r", "/", shell, "-c", "echo engine-ok")), 30);
    }

    private ProcessBuilder host(List<String> args) {
        ProcessBuilder builder = new ProcessBuilder(args);
        builder.directory(base);
        Map<String, String> env = builder.environment();
        env.remove("LD_PRELOAD");
        env.remove("LD_LIBRARY_PATH");
        env.put("PROOT_LOADER", loader().getPath());
        env.put("PROOT_TMP_DIR", tmp.getPath());
        return builder;
    }

    /** Runs a short command and returns everything it printed. Throws when it fails. */
    public static String run(ProcessBuilder builder, int seconds) throws IOException {
        builder.redirectErrorStream(true);
        final Process process = builder.start();
        process.getOutputStream().close();
        final boolean[] late = {false};
        Thread watchdog = after(seconds, new Runnable() {
            @Override
            public void run() {
                late[0] = true;
                process.destroyForcibly();
            }
        });
        String output;
        int code;
        try {
            output = Files2.read(process.getInputStream()).trim();
            code = process.waitFor();
        } catch (InterruptedException stop) {
            process.destroyForcibly();
            throw new StoppedException();
        } finally {
            watchdog.interrupt();
        }
        if (late[0]) throw new IOException("No answer after " + seconds + " seconds. " + output);
        if (code != 0) throw new IOException("Exit code " + code + ". " + output);
        return output;
    }

    static Thread after(final int seconds, final Runnable action) {
        Thread thread = new Thread("watchdog") {
            @Override
            public void run() {
                try {
                    Thread.sleep(seconds * 1000L);
                } catch (InterruptedException finished) {
                    return;
                }
                action.run();
            }
        };
        thread.setDaemon(true);
        thread.start();
        return thread;
    }

    private static boolean readable(String path) {
        try {
            java.io.FileInputStream in = new java.io.FileInputStream(path);
            try {
                return in.read() >= 0;
            } finally {
                in.close();
            }
        } catch (IOException hidden) {
            return false;
        }
    }
}
