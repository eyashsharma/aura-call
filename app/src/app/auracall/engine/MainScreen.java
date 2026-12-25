package app.auracall.engine;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.ViewGroup;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import app.auracall.RestartActivity;
import app.auracall.Screen;
import app.auracall.Shell;
import app.auracall.core.AlarmPlan;
import app.auracall.core.Log;
import java.io.File;
import java.io.IOException;
import java.time.ZonedDateTime;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** The main screen: a web page from the engine's ui folder, and what it may ask the app to do. */
final class MainScreen extends Screen {
    private static final int PICK_UPDATE = 21;
    private static final int PICK_NOTES = 22;
    private static final Pattern SERVER = Pattern.compile("(?i)(?:(?:https://)?((?:[a-z0-9-]+\\.)+[a-z]{2,}(?::[0-9]{1,5})?)/*)?");

    private final Activity host;
    private final Handler main = new Handler(Looper.getMainLooper());
    private WebView web;
    private boolean talkWhenAllowed;
    private volatile String notesMessage = "";
    /** Written on the main thread, where the speech service answers, and read by the page. */
    private volatile String voices = "[]";

    MainScreen(Activity host) {
        this.host = host;
    }

    @Override
    public void onCreate(Bundle saved) {
        web = new WebView(host);
        web.setBackgroundColor(Look.BLACK);
        WebSettings settings = web.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setAllowFileAccess(true);
        // The page may load the font that lies beside it. It shows nothing from the network.
        settings.setAllowFileAccessFromFileURLs(true);
        settings.setBlockNetworkLoads(true);
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return true; // The screen never leaves its own page.
            }
        });
        web.addJavascriptInterface(new Bridge(), "Aura");
        host.setContentView(web, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        web.setFitsSystemWindows(true);
        web.loadUrl("file://" + new File(Shell.ui(), "index.html").getPath());
        Notices.prepare(host);
        Alarms.schedule(host);
    }

    @Override
    public void onResume() {
        // Opening the app brings everything back, unless the user pressed Stop.
        if (Brain.get(host).phase() == Brain.Phase.STOPPED || !RuntimeWorker.isConnected()) {
            RuntimeWorker.wake(host, "opening the app");
        }
        web.onResume();
        Voices.load(host);
        // Asked once, after setup and before the first call, so that the first call works.
        if (Brain.get(host).isInstalled() && !Permissions.hasMicrophone(host) && !new Store(host).askedForMicrophone()) {
            Permissions.open(host, "microphone");
        }
    }

    @Override
    public void onPermissions(int request, String[] names, int[] results) {
        if (talkWhenAllowed && Permissions.hasMicrophone(host)) startTalk();
        talkWhenAllowed = false;
    }

    @Override
    public void onPause() {
        Voices.unload();
        Comparison.stop();
        web.onPause();
    }

    @Override
    public void onDestroy() {
        web.destroy();
    }

    @Override
    public void onResult(int request, int result, final Intent data) {
        if (result != Activity.RESULT_OK || data == null || data.getData() == null) return;
        final Context context = host.getApplicationContext();
        if (request == PICK_NOTES) {
            openNotes(context, data.getData());
            return;
        }
        if (request != PICK_UPDATE) return;
        new Thread("update-file") {
            @Override
            public void run() {
                try {
                    Updates.keep(context, context.getContentResolver().openInputStream(data.getData()));
                } catch (IOException problem) {
                    Brain.LOG.add("Could not open the update file");
                }
            }
        }.start();
    }

    private void openNotes(final Context context, final android.net.Uri file) {
        new Thread("notes-file") {
            @Override
            public void run() {
                try {
                    java.io.InputStream in = context.getContentResolver().openInputStream(file);
                    byte[] bytes;
                    try {
                        bytes = app.auracall.UpdateFile.read(in);
                    } finally {
                        in.close();
                    }
                    new Knowledge(context).setNotes(new String(bytes, java.nio.charset.StandardCharsets.UTF_8));
                    notesMessage = "Claude knows these notes from the next talk on.";
                    Brain.LOG.add("Notes opened");
                    Brain.get(context).renew();
                } catch (IOException problem) {
                    notesMessage = "Not opened. " + problem.getMessage();
                }
            }
        }.start();
    }

    private String state() throws JSONException {
        Store store = new Store(host);
        Brain brain = Brain.get(host);
        JSONObject json = new JSONObject();
        brain.describe(json);
        JSONArray alarms = new JSONArray();
        for (AlarmPlan plan : Alarms.all(host)) alarms.put(plan.toJson());
        AlarmPlan next = Alarms.next(host);
        return json.put("phone", Phone.facts(host))
                .put("problem", Phone.problem(host, brain.isInstalled() || brain.isPartial()))
                .put("alarms", alarms)
                .put("next", next == null ? "" : next.when())
                .put("nextKind", next == null ? "" : next.kind)
                .put("caller", store.caller())
                .put("language", store.language())
                .put("languageChosen", store.isLanguageChosen())
                .put("voices", new JSONArray(voices))
                .put("omega", VoiceSetup.describe(host))
                .put("understanding", Comparison.describe(host))
                .put("hasNotes", !new Knowledge(host).notes().isEmpty())
                .put("notesMessage", notesMessage)
                .put("memories", new Knowledge(host).memories())
                .put("mainChat", Contact.get(host).describe())
                .put("permissions", Permissions.describe(host))
                .put("telephone", Telephone.describe(host))
                .put("assistant", AssistScreen.describe(host))
                .put("connected", RuntimeWorker.isConnected())
                .put("server", store.server().equals(Store.PUBLIC_SERVER) ? "" : store.server())
                .put("linkProblem", RuntimeWorker.linkProblem())
                .put("inCall", RingWorker.current() != null)
                .put("updateMessage", Updates.message())
                .put("updateReady", Updates.isWaiting(host))
                .toString();
    }

    /** Returns what is wrong with this address of a relay, or an empty string. Without one, it is ntfy.sh again. */
    private String useServer(String text) {
        Matcher found = SERVER.matcher(text.trim());
        if (!found.matches()) return "That is not the address of a relay. It looks like https://aura-relay.your-name.workers.dev";
        String server = found.group(1) == null ? Store.PUBLIC_SERVER : "https://" + found.group(1).toLowerCase(Locale.ROOT);
        if (server.equals(store().server())) return "";
        store().setServer(server);
        addressChanged();
        return "";
    }

    /** The main chat gets new keys with the new address, and the phone listens there from now on. */
    private void addressChanged() {
        Contact.get(host).newKey();
        RuntimeWorker.reconnect();
    }

    private Store store() {
        return new Store(host);
    }

    /** The facts of a test, without the account, the ring address, the main chat, names, labels, questions or answers. */
    private static String telephone(JSONObject telephone) throws JSONException {
        if (!telephone.getBoolean("there")) return "in the app, without Bluetooth buttons";
        if (!telephone.getBoolean("on")) return "in the app";
        return telephone.getBoolean("allowed") ? "in the phone app" : "in the app, because the calling account is off";
    }

    private String report() throws JSONException {
        JSONObject state = new JSONObject(state());
        JSONObject phone = state.getJSONObject("phone");
        StringBuilder text = new StringBuilder("Aura Call test report")
                .append("\nPhone: ").append(phone.getString("model"))
                .append("\nAndroid: ").append(phone.getString("android"))
                .append("\nProcessor: ").append(phone.getString("processor"))
                .append("\nMemory: ").append(phone.getString("ram"))
                .append("\nFree storage: ").append(phone.getString("free"))
                .append("\nClaude Code: ").append(state.getString("claudeCode"))
                .append("\nState: ").append(state.getString("phase"))
                .append("\nStarted by: ").append(state.getString("startedBy").isEmpty() ? "not started" : state.getString("startedBy"))
                .append("\nLast answer took: ").append(state.getLong("answerMillis")).append(" ms")
                .append("\nLast answer by: ").append(state.getString("model").isEmpty() ? "nobody yet" : state.getString("model"))
                .append("\nCan receive calls: ").append(state.getBoolean("connected") ? "yes" : "no")
                .append(state.getString("server").isEmpty() ? ", over ntfy.sh" : ", over a relay")
                .append(state.getString("linkProblem").isEmpty() ? "" : "\nRing address problem: " + state.getString("linkProblem"))
                .append(mainChat(state.getJSONObject("mainChat")))
                .append("\nCalls ring: ").append(telephone(state.getJSONObject("telephone")))
                .append("\nHolding the power button: ").append(!state.getJSONObject("assistant").getBoolean("there") ? "not in this installation"
                        : state.getJSONObject("assistant").getBoolean("on") ? "calls Claude" : "opens another app")
                .append("\nCall language: ").append(state.getString("language"))
                .append("\nVoice: ").append(store().voice().isEmpty() ? "automatic" : store().voice())
                .append(omega(state.getJSONObject("omega")))
                .append("\nSpeech recognition: ").append(store().wordsStayOnPhone() ? "on the phone" : "the phone's service")
                .append(store().recordingsWorked() ? ", takes recordings" : store().recordingsFailed() == 0 ? ""
                        : ", took no recordings in " + store().recordingsFailed() + (store().recordingsFailed() == 1 ? " call" : " calls in a row"))
                .append("\nNotes: ").append(state.getBoolean("hasNotes") ? "yes" : "no")
                .append("\nRemembered facts: ").append(state.getJSONArray("memories").length())
                .append("\nAlarms: ").append(state.getJSONArray("alarms").length());
        JSONArray permissions = state.getJSONArray("permissions");
        for (int i = 0; i < permissions.length(); i++) {
            JSONObject item = permissions.getJSONObject(i);
            text.append("\n").append(item.getString("title")).append(": ").append(item.getBoolean("on") ? "on" : "off");
        }
        String problem = state.getString("problem");
        if (!problem.isEmpty()) text.append("\nProblem: ").append(problem);
        String failure = state.getString("error");
        if (!failure.isEmpty()) text.append("\nError: ").append(Log.clean(failure));
        return text.append("\n\n").append(Brain.LOG.text()).toString();
    }

    private static String mainChat(JSONObject chat) throws JSONException {
        if (chat.getString("chat").isEmpty()) return "\nMain chat: none";
        String problem = chat.getString("problem");
        return "\nMain chat: " + (chat.getBoolean("connected") ? "connected" : "not connected now")
                + ", " + chat.getJSONArray("requests").length() + " waiting to be sent, "
                + chat.getJSONArray("news").length() + " answers not told yet"
                + (problem.isEmpty() ? "" : "\nMain chat problem: " + problem);
    }

    private static String omega(JSONObject omega) throws JSONException {
        int percent = omega.getInt(omega.getBoolean("ready") ? "percent" : "tooSlow");
        if (percent == 0) return "";
        return "\nOmega: takes " + percent + " % of the speaking time" + (omega.getBoolean("ready") ? "" : ", too slow");
    }

    /** What the page may ask for. Android calls these on a thread of their own. */
    private final class Bridge {
        @JavascriptInterface
        public String state() {
            try {
                return MainScreen.this.state();
            } catch (JSONException impossible) {
                throw new IllegalStateException(impossible);
            }
        }

        /** The notes in full. They are long, so they are not part of the state. */
        @JavascriptInterface
        public String notes() {
            return new Knowledge(host).notes();
        }

        /** Returns an empty string, or what went wrong. */
        @JavascriptInterface
        public String act(final String name, final String value) {
            try {
                if (name.equals("saveAlarm")) {
                    JSONObject json = new JSONObject(value);
                    AlarmPlan plan = AlarmPlan.request(json, ZonedDateTime.now());
                    plan.id = json.optString("id");
                    Alarms.save(host, plan);
                    return "";
                }
                if (name.equals("saveNotes")) {
                    try {
                        new Knowledge(host).setNotes(value);
                    } catch (IOException problem) {
                        return problem.getMessage();
                    }
                    notesMessage = "";
                    Brain.get(host).renew();
                    return "";
                }
                if (name.equals("server")) return useServer(value);
                if (name.equals("mainChat")) {
                    if (!Contact.get(host).setChat(value)) return "That holds no chat. Paste the link of a Claude Code chat, or its id.";
                    Brain.get(host).renew();
                    return "";
                }
            } catch (JSONException wrong) {
                return "That alarm could not be read.";
            } catch (IllegalArgumentException wrong) {
                return wrong.getMessage() + ".";
            }
            main.post(new Runnable() {
                @Override
                public void run() {
                    perform(name, value);
                }
            });
            return "";
        }
    }

    private void perform(String name, String value) {
        Store store = new Store(host);
        Brain brain = Brain.get(host);
        switch (name) {
            case "setUp": RuntimeWorker.send(host, RuntimeWorker.SET_UP, "button"); break;
            case "restart": RuntimeWorker.send(host, RuntimeWorker.START, "button"); break;
            case "stop": RuntimeWorker.send(host, RuntimeWorker.STOP, "button"); break;
            case "signIn": RuntimeWorker.send(host, RuntimeWorker.SIGN_IN, "button"); break;
            case "cancelSignIn": brain.cancelSignIn(); break;
            case "signOut": brain.signOut(); break;
            case "talk": talk(); break;
            case "deleteAlarm": Alarms.delete(host, value); break;
            case "alarmOn": Alarms.turn(host, value, true); break;
            case "alarmOff": Alarms.turn(host, value, false); break;
            case "caller": store.setCaller(value); break;
            case "language":
                store.setLanguage(value);
                brain.renew();
                listVoices();
                Lines.prepare(host);
                break;
            case "listVoices": listVoices(); break;
            case "playVoice": Voices.play(host, value); break;
            case "voice":
                store.setVoice(value);
                listVoices();
                Lines.prepare(host);
                break;
            case "getOmega": VoiceSetup.start(host.getApplicationContext()); break;
            case "stopOmega": VoiceSetup.stop(); break;
            case "removeOmega":
                VoiceSetup.remove(host.getApplicationContext());
                listVoices();
                break;
            case "compare":
                if (Permissions.hasMicrophone(host)) Comparison.start(host);
                else Permissions.open(host, "microphone");
                break;
            case "wordsStayOnPhone": store.setWordsStayOnPhone(value.equals("yes")); break;
            case "openNotes": pick(PICK_NOTES); break;
            case "forget":
                new Knowledge(host).forget(value);
                brain.renew();
                break;
            case "dropMainChat":
                Contact.get(host).setChat("");
                brain.renew();
                break;
            case "testMainChat": Contact.get(host).test(); break;
            case "deleteRequest": Contact.get(host).delete("requests", value); break;
            case "deleteNews": Contact.get(host).delete("news", value); break;
            case "fix": fix(); break;
            case "ringInPhoneApp": Telephone.ringInPhoneApp(host, value.equals("yes")); break;
            case "chooseAssistant": AssistScreen.choose(host); break;
            case "openAccounts": Telephone.openAccounts(host); break;
            case "permission": Permissions.open(host, value); break;
            case "copyAddress": copy("Aura Call ring address", store.ringAddress()); break;
            case "newAddress":
                store.newTopic();
                addressChanged();
                break;
            case "copyReport":
                try {
                    copy("Aura Call test report", report());
                } catch (JSONException impossible) {
                    throw new IllegalStateException(impossible);
                }
                break;
            case "pickUpdate": pick(PICK_UPDATE); break;
            case "useUpdate": RestartActivity.restart(host); break;
            default: break;
        }
    }

    private void talk() {
        if (Permissions.hasMicrophone(host)) {
            startTalk();
            return;
        }
        talkWhenAllowed = true;
        Permissions.open(host, "microphone");
    }

    private void startTalk() {
        RingWorker.send(host, RingWorker.TALK);
        host.startActivity(Notices.ringScreen(host));
    }

    private void listVoices() {
        Voices.load(host);
        try {
            voices = Voices.describe(host).toString();
        } catch (JSONException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    /** Opens the first thing that calls still need. */
    private void fix() {
        try {
            JSONArray all = Permissions.describe(host);
            for (int i = 0; i < all.length(); i++) {
                JSONObject item = all.getJSONObject(i);
                if (item.getBoolean("on") || !item.getBoolean("needed")) continue;
                Permissions.open(host, item.getString("key"));
                return;
            }
        } catch (JSONException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private void pick(int request) {
        try {
            host.startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), request);
        } catch (ActivityNotFoundException none) {
            Brain.LOG.add("This phone has no file picker");
        }
    }

    private void copy(String title, String text) {
        host.getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText(title, text));
    }
}
