package app.auracall;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import dalvik.system.DexClassLoader;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.PublicKey;
import java.security.cert.CertificateFactory;

/**
 * Finds and starts the engine: the newest signed update when there is one, and
 * otherwise the engine that came with the app. An update that keeps crashing is
 * removed, so the app always gets back to a working state. All of this lives in
 * storage that is open before the phone's first unlock, so alarms can ring then.
 */
public final class Shell {
    /** What this shell offers to the engine. Raise it only together with a new install. */
    public static final int LEVEL = 1;
    private static final String ENGINE = "app.auracall.engine.Main";
    private static final int MAX_TRIES = 5;

    private static Engine engine;
    private static File ui;
    private static long build;

    private Shell() {}

    static synchronized Engine engine(Context context) {
        if (engine != null) return engine;
        File folder = folder(context);
        SharedPreferences notes = notes(context);
        File update = new File(folder, "update.aura");
        if (update.isFile()) {
            int tries = notes.getInt("tries", 0);
            if (tries < MAX_TRIES && notes.edit().putInt("tries", tries + 1).commit()) {
                engine = startUpdate(context, update, folder);
                if (engine != null) return engine;
            }
            removeUpdate(folder, notes);
        }
        engine = startOwn(context, folder);
        return engine;
    }

    /** The folder with the screen's files. */
    public static File ui() {
        return ui;
    }

    /** The number of the engine that runs now. A higher number is newer. */
    public static long build() {
        return build;
    }

    /** The engine calls this once it has run well for a while. */
    public static void healthy(Context context) {
        notes(context).edit().putInt("tries", 0).apply();
    }

    /** Checks an update and keeps it for the next start. Returns its number. */
    public static long keepUpdate(Context context, byte[] file) throws IOException {
        UpdateFile update = UpdateFile.open(file, key(context));
        if (update.build <= build) throw new IOException("This update is not newer than what you have");
        File folder = folder(context);
        File part = new File(folder, "update.part");
        FileOutputStream out = new FileOutputStream(part);
        try {
            out.write(file);
            out.getFD().sync();
        } finally {
            out.close();
        }
        notes(context).edit().putInt("tries", 0).commit();
        if (!part.renameTo(new File(folder, "update.aura"))) throw new IOException("Could not save the update");
        return update.build;
    }

    private static Engine startUpdate(Context context, File file, File folder) {
        try {
            UpdateFile update = UpdateFile.open(read(new FileInputStream(file)), key(context));
            if (update.build <= ownBuild(context)) return null; // A newer app was installed since.
            File place = new File(folder, "updated");
            delete(place);
            update.unpack(place);
            Engine started = load(context, new File(place, "engine.dex"));
            ui = new File(place, "ui");
            build = update.build;
            return started;
        } catch (IOException problem) {
            return null;
        } catch (ReflectiveOperationException problem) {
            return null;
        } catch (LinkageError problem) {
            return null;
        }
    }

    private static Engine startOwn(Context context, File folder) {
        try {
            File place = new File(folder, "own");
            String installed = String.valueOf(context.getPackageManager()
                    .getPackageInfo(context.getPackageName(), 0).lastUpdateTime);
            SharedPreferences notes = notes(context);
            if (!installed.equals(notes.getString("own", ""))) {
                delete(place);
                copy(context, "engine", place);
                notes.edit().putString("own", installed).commit();
            }
            ui = new File(place, "ui");
            build = ownBuild(context);
            try {
                return (Engine) Class.forName(ENGINE).getConstructor().newInstance();
            } catch (ClassNotFoundException separate) {
                return load(context, new File(place, "engine.dex"));
            }
        } catch (IOException problem) {
            throw new IllegalStateException("Could not start Aura Call", problem);
        } catch (PackageManager.NameNotFoundException problem) {
            throw new IllegalStateException("Could not start Aura Call", problem);
        } catch (ReflectiveOperationException problem) {
            throw new IllegalStateException("Could not start Aura Call", problem);
        }
    }

    private static Engine load(Context context, File dex) throws ReflectiveOperationException {
        dex.setReadOnly();
        ClassLoader loader = new DexClassLoader(dex.getPath(), null, null, Shell.class.getClassLoader());
        return (Engine) loader.loadClass(ENGINE).getConstructor().newInstance();
    }

    private static long ownBuild(Context context) throws IOException {
        return Long.parseLong(new String(read(context.getAssets().open("engine/build")), "US-ASCII").trim());
    }

    /** The key that signed the installed app. Android has already checked it. */
    @SuppressWarnings("deprecation")
    private static PublicKey key(Context context) throws IOException {
        try {
            PackageInfo info = context.getPackageManager()
                    .getPackageInfo(context.getPackageName(), PackageManager.GET_SIGNATURES);
            return CertificateFactory.getInstance("X.509")
                    .generateCertificate(new ByteArrayInputStream(info.signatures[0].toByteArray())).getPublicKey();
        } catch (PackageManager.NameNotFoundException impossible) {
            throw new IOException(impossible);
        } catch (java.security.cert.CertificateException unreadable) {
            throw new IOException(unreadable);
        }
    }

    private static File folder(Context context) {
        File folder = new File(context.createDeviceProtectedStorageContext().getFilesDir(), "engine");
        folder.mkdirs();
        return folder;
    }

    private static SharedPreferences notes(Context context) {
        return context.createDeviceProtectedStorageContext().getSharedPreferences("shell", Context.MODE_PRIVATE);
    }

    private static void removeUpdate(File folder, SharedPreferences notes) {
        new File(folder, "update.aura").delete();
        delete(new File(folder, "updated"));
        notes.edit().putInt("tries", 0).commit();
    }

    private static void copy(Context context, String asset, File to) throws IOException {
        String[] children = context.getAssets().list(asset);
        if (children != null && children.length > 0) {
            for (String child : children) copy(context, asset + "/" + child, new File(to, child));
            return;
        }
        to.getParentFile().mkdirs();
        FileOutputStream out = new FileOutputStream(to);
        try {
            out.write(read(context.getAssets().open(asset)));
        } finally {
            out.close();
        }
    }

    private static byte[] read(InputStream in) throws IOException {
        try {
            return UpdateFile.read(in);
        } finally {
            in.close();
        }
    }

    private static void delete(File file) {
        File[] children = file.listFiles();
        if (children != null) for (File child : children) delete(child);
        file.delete();
    }
}
