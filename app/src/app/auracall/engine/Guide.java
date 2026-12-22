package app.auracall.engine;

import android.content.Context;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** What is left to set up in the app, for Claude to explain on a call. It holds no name, address or key. */
final class Guide {
    private Guide() {}

    /** True until the first real talk of somebody who has not used the app yet. */
    static boolean isDue(Context context) {
        Knowledge knowledge = new Knowledge(context);
        return !new Store(context).isGuided() && Alarms.all(context).isEmpty() && knowledge.notes().isEmpty()
                && knowledge.memories().length() == 0 && !Contact.get(context).isSet();
    }

    /** The open steps in the order in which they matter, each with the place in the app. */
    static String left(Context context) {
        StringBuilder text = new StringBuilder();
        int steps = 0;
        try {
            JSONArray permissions = Permissions.describe(context);
            for (int i = 0; i < permissions.length(); i++) {
                JSONObject item = permissions.getJSONObject(i);
                if (item.getBoolean("on")) continue;
                add(text, ++steps, item.getString("title"), item.getBoolean("needed"), "Settings, More, Permissions", item.getString("why"));
            }
            Store store = new Store(context);
            if (!store.isLanguageChosen()) add(text, ++steps, "The language of the talks", true, "Settings", "So the phone understands them.");
            if (store.voice().isEmpty()) add(text, ++steps, "Your voice", false, "Settings, More, Voice", "Each voice has a sample.");
            if (Alarms.all(context).isEmpty()) {
                add(text, ++steps, "A first alarm or call", false, "Alarms, or you set it when they say a time", "A call in a few minutes shows how it rings.");
            }
            if (new Knowledge(context).notes().isEmpty()) {
                add(text, ++steps, "Notes about them", false, "Settings, What Claude knows", "You read them before every talk.");
            }
            JSONObject assistant = AssistScreen.describe(context);
            if (assistant.getBoolean("there") && !assistant.getBoolean("on")) {
                add(text, ++steps, "Holding the power button to call you", false, "Settings, More, Buttons",
                        "It takes the place of the assistant that the button opens now.");
            }
            if (!Contact.get(context).isSet()) {
                add(text, ++steps, "The main chat", false, "Settings, More, Main chat", "Only for people who use Claude Code on the web. They enter the "
                        + "link of one of their chats, and then you can pass work on to it.");
            }
        } catch (JSONException impossible) {
            throw new IllegalStateException(impossible);
        }
        return steps == 0 ? "Everything is set up." : "Still open in this app:" + text;
    }

    private static void add(StringBuilder text, int number, String title, boolean needed, String place, String why) {
        text.append("\n").append(number).append(". ").append(title).append(needed ? " (needed)" : " (optional)").append(". Where: ")
                .append(place).append(". ").append(why);
    }
}
