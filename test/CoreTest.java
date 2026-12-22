import app.auracall.core.*;
import java.io.File;
import java.util.Collections;

/** Runs the whole setup on this computer, without Android. Args: WORK_DIR PROOT LOADER ARCH */
public class CoreTest {
    public static void main(String[] a) throws Exception {
        File base = new File(a[0]).getAbsoluteFile();
        final Linux linux = new Linux(base);
        new File(base, "bin").mkdirs();
        java.nio.file.Files.copy(new File(a[1]).toPath(), linux.proot().toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        java.nio.file.Files.copy(new File(a[2]).toPath(), linux.loader().toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        linux.proot().setExecutable(true); linux.loader().setExecutable(true);
        Installer.Source source = new Installer.Source(System.getProperty("ubuntu"), System.getProperty("sha"), System.getProperty("pkg"));
        final Log log = new Log();
        Installer installer = new Installer(linux, source, "/bin/sh", log);
        final long stopAt = Long.getLong("stopAt", Long.MAX_VALUE);
        Installer.Steps steps = new Installer.Steps() {
            long last; int step;
            public void step(int n, String t) { step = n; last = 0; System.out.println("step " + n + " " + t); }
            public void at(long d, long t) { last = d; }
            public boolean stopped() { return step == 4 && last > stopAt; }
        };
        try { installer.install(steps); }
        catch (StoppedException s) { System.out.println("stopped, partial=" + installer.isPartial() + " installed=" + installer.isInstalled()); return; }
        catch (Exception e) { System.out.println(log.text()); throw e; }
        System.out.println("installed " + installer.version() + " partial=" + installer.isPartial());
        final Account account = new Account(linux);
        System.out.println("signedIn=" + account.isSignedIn());
        final String[] seen = {null};
        Thread cancel = new Thread() { public void run() { try { while (seen[0] == null) sleep(100);
            java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL(
                java.net.URLDecoder.decode(seen[0].replaceAll(".*redirect_uri=([^&]*).*", "$1"), "UTF-8") + "?code=bad&state=bad").openConnection(java.net.Proxy.NO_PROXY);
            System.out.println("callback reachable from outside Linux: HTTP " + c.getResponseCode()); sleep(1500); account.cancel(); } catch (Exception e) { System.out.println("callback " + e); account.cancel(); } } };
        cancel.start();
        try { account.signIn(new Account.Browser() { public void open(String u) { seen[0] = u; System.out.println("open " + u.replaceAll("\\?.*", "") + " redirect=" + u.replaceAll(".*redirect_uri=([^&]*).*", "$1")); } });
            System.out.println("sign-in returned");
        } catch (Exception e) { System.out.println("sign-in ended: " + e.getMessage()); }
        PhoneTools tools = new PhoneTools(new PhoneTools.Phone() {
            public String setAlarm(org.json.JSONObject request) { return "Set."; }
            public String listAlarms() { return "None."; }
            public String deleteAlarm(String id) { return "Deleted."; }
            public String remember(String text) { return "Kept."; }
            public String forget(String id) { return "Forgotten."; }
            public String passOn(String request) { return "Kept."; }
            public String whatIsLeft() { return "Everything is set up."; }
            public String endCall() { return "Ended."; }
        });
        String style = "You are on a phone call. Say one short sentence.";
        Session session = new Session(linux, Session.FIRST, style, tools.config(), log, new Runnable() { public void run() { System.out.println("session ended"); } });
        // The first event says whether Claude Code reached the phone's tools.
        Process raw = linux.command(Collections.<String, String>emptyMap(), "claude", "-p", "--output-format", "stream-json", "--verbose",
                "--tools", "", "--allowedTools", PhoneTools.ALLOWED, "--strict-mcp-config", "--mcp-config", "/run/aura/tools.json", "--append-system-prompt", style, "Say hello").start();
        raw.getOutputStream().close();
        java.util.Scanner lines = new java.util.Scanner(raw.getInputStream());
        while (lines.hasNextLine()) {
            org.json.JSONObject event = new org.json.JSONObject(lines.nextLine());
            if ("init".equals(event.optString("subtype"))) System.out.println("tools=" + event.opt("tools") + " servers=" + event.opt("mcp_servers"));
        }
        raw.destroyForcibly();
        for (int i = 0; i < 2; i++) { Session.Answer r = session.ask("Say hello", null); System.out.println("answer failed=" + r.failed + " ms=" + r.millis + " " + r.text); }
        session.close(); Thread.sleep(500);
        System.out.println("alive after close=" + session.isAlive());
        try { session.ask("x", null); } catch (Exception e) { System.out.println("after close: " + e.getMessage()); }
        System.out.println(log.text());
    }
}
