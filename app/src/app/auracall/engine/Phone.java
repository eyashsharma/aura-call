package app.auracall.engine;

import android.app.ActivityManager;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.Uri;
import android.os.Build;
import android.os.StatFs;
import app.auracall.core.Linux;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import org.json.JSONException;
import org.json.JSONObject;

/** Facts about this phone, and whether it can run Claude Code. */
final class Phone {
    /** A phone sold with 4 GB reports a little less, because the system keeps some. */
    private static final long MIN_RAM = 3400L * 1000 * 1000;
    private static final long MIN_FREE = 1500L * 1000 * 1000;

    private Phone() {}

    static boolean isOnline(Context context) {
        return context.getSystemService(ConnectivityManager.class).getActiveNetwork() != null;
    }

    /** Puts the programs that run the small Linux system where they can be started. */
    static void placePrograms(Context context, Linux linux) throws IOException {
        placeProgram(context, "proot", linux.proot());
        placeProgram(context, "loader", linux.loader());
    }

    static JSONObject facts(Context context) throws JSONException {
        ActivityManager.MemoryInfo memory = new ActivityManager.MemoryInfo();
        ((ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE)).getMemoryInfo(memory);
        return new JSONObject()
                .put("model", Build.MANUFACTURER + " " + Build.MODEL)
                .put("android", Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")")
                .put("processor", Build.SUPPORTED_ABIS.length > 0 ? Build.SUPPORTED_ABIS[0] : "unknown")
                .put("ram", gigabytes(memory.totalMem))
                .put("free", gigabytes(freeBytes(context)));
    }

    /** Returns why this phone cannot run Claude Code, or an empty string when it can. */
    static String problem(Context context, boolean installed) {
        if (!Arrays.asList(Build.SUPPORTED_ABIS).contains("arm64-v8a")) {
            return "This phone cannot run Claude Code. It needs a 64-bit ARM processor (arm64-v8a).";
        }
        ActivityManager.MemoryInfo memory = new ActivityManager.MemoryInfo();
        ((ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE)).getMemoryInfo(memory);
        if (memory.totalMem < MIN_RAM) {
            return "This phone cannot run Claude Code. It needs at least 4 GB of memory, and this phone has "
                    + gigabytes(memory.totalMem) + ".";
        }
        if (!installed && freeBytes(context) < MIN_FREE) {
            return "Setup needs 1.5 GB of free storage, and this phone has " + gigabytes(freeBytes(context))
                    + " free. Free up some space, then open the app again.";
        }
        return "";
    }

    static List<String> dnsServers(Context context) {
        List<String> servers = new ArrayList<String>();
        ConnectivityManager manager = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
        Network network = manager.getActiveNetwork();
        LinkProperties link = network == null ? null : manager.getLinkProperties(network);
        if (link == null) return servers;
        for (InetAddress address : link.getDnsServers()) {
            if (address instanceof Inet4Address) servers.add(address.getHostAddress());
        }
        return servers;
    }

    /** Copies a program that ships with the app to a place where it can run. Calls and the main chat both ask for it. */
    static synchronized void placeProgram(Context context, String name, File to) throws IOException {
        to.getParentFile().mkdirs();
        File part = new File(to.getPath() + ".part");
        InputStream in = context.getAssets().open("bin/arm64/" + name);
        try {
            FileOutputStream out = new FileOutputStream(part);
            try {
                byte[] buffer = new byte[1 << 16];
                for (int n; (n = in.read(buffer)) > 0; ) out.write(buffer, 0, n);
            } finally {
                out.close();
            }
        } finally {
            in.close();
        }
        if (!part.renameTo(to) || !to.setExecutable(true, true)) throw new IOException("Could not prepare " + name);
    }

    /**
     * Opens the page in a real browser. Naming the browser keeps another app
     * that also handles this address from catching the page.
     */
    static void openInBrowser(Context context, String url) {
        Intent probe = new Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")).addCategory(Intent.CATEGORY_BROWSABLE);
        PackageManager packages = context.getPackageManager();
        String browser = null;
        ResolveInfo preferred = packages.resolveActivity(probe, PackageManager.MATCH_DEFAULT_ONLY);
        List<ResolveInfo> all = packages.queryIntentActivities(probe, PackageManager.MATCH_ALL);
        for (ResolveInfo info : all) {
            String name = info.activityInfo.packageName;
            if (browser == null) browser = name;
            if (preferred != null && name.equals(preferred.activityInfo.packageName)) browser = name;
        }
        Intent open = new Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (browser != null) open.setPackage(browser);
        try {
            context.startActivity(open);
        } catch (ActivityNotFoundException none) {
            throw new IllegalStateException("No browser was found on this phone.");
        }
    }

    private static long freeBytes(Context context) {
        return new StatFs(context.getFilesDir().getPath()).getAvailableBytes();
    }

    private static String gigabytes(long bytes) {
        return String.format(Locale.US, "%.1f GB", bytes / 1e9);
    }
}
