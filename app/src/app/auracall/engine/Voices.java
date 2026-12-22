package app.auracall.engine;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.speech.tts.TextToSpeech;
import android.speech.tts.Voice;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * The voices to choose from: those of the phone's own text-to-speech, and Omega. Which one sounds good is up to
 * the person's ears, so the app plays samples and remembers the choice.
 */
final class Voices {
    private static final int MOST = 12;
    private static TextToSpeech player;
    private static boolean ready;
    private static String waiting = "";
    private static MediaPlayer file;

    private Voices() {}

    /** The voices for a language: natural online ones first, then those on the phone. */
    static List<Voice> all(TextToSpeech speech, Locale locale) {
        List<Voice> fit = new ArrayList<Voice>();
        Set<Voice> known = speech.getVoices();
        if (known == null) return fit;
        for (Voice voice : known) {
            Locale spoken = voice.getLocale();
            if (spoken == null || !language(spoken).equals(language(locale))) continue;
            // Google lists each language once more under a general name, which is one of the others.
            if (voice.getName().endsWith("-language")) continue;
            if (!voice.isNetworkConnectionRequired() && isMissing(voice)) continue;
            fit.add(voice);
        }
        final String country = country(locale);
        Collections.sort(fit, new Comparator<Voice>() {
            @Override
            public int compare(Voice a, Voice b) {
                int home = Boolean.compare(country(b.getLocale()).equals(country), country(a.getLocale()).equals(country));
                if (home != 0) return home;
                int online = Boolean.compare(b.isNetworkConnectionRequired(), a.isNetworkConnectionRequired());
                if (online != 0) return online;
                int quality = Integer.compare(b.getQuality(), a.getQuality());
                return quality != 0 ? quality : a.getName().compareTo(b.getName());
            }
        });
        return fit.size() > MOST ? new ArrayList<Voice>(fit.subList(0, MOST)) : fit;
    }

    /** The chosen voice, or the best one that can work right now. Null leaves it to the phone. */
    static Voice pick(Context context, TextToSpeech speech, Locale locale, String chosen) {
        List<Voice> all = all(speech, locale);
        boolean online = Phone.isOnline(context);
        for (Voice voice : all) {
            if (voice.getName().equals(chosen) && (online || !voice.isNetworkConnectionRequired())) return voice;
        }
        return online && !all.isEmpty() ? all.get(0) : onPhone(speech, locale);
    }

    /** The best voice that needs no internet, or null. */
    static Voice onPhone(TextToSpeech speech, Locale locale) {
        for (Voice voice : all(speech, locale)) if (!voice.isNetworkConnectionRequired()) return voice;
        return null;
    }

    // ---- Samples in the settings. Main thread only. ----

    /** Gets the list ready. It is empty until the phone's speech service answers. */
    static void load(final Context context) {
        if (player != null) return;
        ready = false;
        player = new TextToSpeech(context.getApplicationContext(), new TextToSpeech.OnInitListener() {
            @Override
            public void onInit(int status) {
                ready = status == TextToSpeech.SUCCESS;
                if (ready) player.setAudioAttributes(Sound.attributes(AudioAttributes.CONTENT_TYPE_SPEECH));
                if (ready && !waiting.isEmpty()) play(context, waiting);
                waiting = "";
            }
        });
    }

    static void unload() {
        if (player != null) player.shutdown();
        silence();
        player = null;
        ready = false;
        waiting = "";
    }

    static void play(Context context, String name) {
        silence();
        if (name.equals(MadeVoice.ID)) {
            playOmega(context);
            return;
        }
        load(context);
        if (!ready) {
            waiting = name;
            return;
        }
        Locale locale = Locale.forLanguageTag(new Store(context).language());
        for (Voice voice : all(player, locale)) {
            if (!voice.getName().equals(name)) continue;
            player.setVoice(voice);
            player.speak(sample(locale), TextToSpeech.QUEUE_FLUSH, null, "sample");
        }
    }

    private static void playOmega(Context context) {
        if (player != null) player.stop();
        file = new MediaPlayer();
        try {
            file.setAudioAttributes(Sound.attributes(AudioAttributes.CONTENT_TYPE_SPEECH));
            file.setDataSource(VoiceSetup.kit(context).sample().getPath());
            file.prepare();
            file.start();
        } catch (IOException missing) {
            Brain.LOG.add("The sample of Omega does not play");
            silence();
        }
    }

    private static void silence() {
        if (file != null) file.release();
        file = null;
    }

    static JSONArray describe(Context context) throws JSONException {
        JSONArray list = new JSONArray();
        Store store = new Store(context);
        boolean omega = VoiceSetup.isHindi(store) && VoiceSetup.kit(context).speed() != null;
        boolean omegaOn = omega && store.voice().equals(MadeVoice.ID);
        if (omega) {
            list.put(new JSONObject().put("id", MadeVoice.ID).put("title", "Omega").put("online", false).put("on", omegaOn));
        }
        if (!ready || player == null) return list;
        Locale locale = Locale.forLanguageTag(store.language());
        Voice now = pick(context, player, locale, store.voice());
        int number = 0;
        for (Voice voice : all(player, locale)) {
            list.put(new JSONObject().put("id", voice.getName()).put("title", "Voice " + ++number)
                    .put("online", voice.isNetworkConnectionRequired())
                    .put("on", !omegaOn && now != null && now.getName().equals(voice.getName())));
        }
        return list;
    }

    static String sample(Locale locale) {
        // Each says: Good morning. It is half past seven. Shall we get up?
        if (locale.getLanguage().equals("hi")) {
            return "\u0928\u092E\u0938\u094D\u0924\u0947! \u0938\u0941\u092C\u0939 \u0915\u0947 \u0938\u093E\u0922\u093C\u0947 "
                    + "\u0938\u093E\u0924 \u092C\u091C \u0917\u090F \u0939\u0948\u0902\u0964 \u091A\u0932\u094B, \u0909\u0920 "
                    + "\u091C\u093E\u0913, \u0906\u091C \u0915\u093E \u092A\u094D\u0932\u093E\u0928 \u092C\u0928\u093E\u0924\u0947 "
                    + "\u0939\u0948\u0902\u0964";
        }
        if (locale.getLanguage().equals("en")) return "Good morning! It is half past seven. Come on, let us plan the day.";
        // A language without a sentence here still lets each voice be heard, with numbers.
        return "1, 2, 3, 4, 5, 6, 7";
    }

    private static boolean isMissing(Voice voice) {
        Set<String> features = voice.getFeatures();
        return features != null && features.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED);
    }

    /** Some speech services use three letters for a language or country, others two. */
    private static String language(Locale locale) {
        try {
            return locale.getISO3Language();
        } catch (java.util.MissingResourceException unknown) {
            return locale.getLanguage();
        }
    }

    private static String country(Locale locale) {
        try {
            return locale.getISO3Country();
        } catch (java.util.MissingResourceException unknown) {
            return locale.getCountry();
        }
    }
}
