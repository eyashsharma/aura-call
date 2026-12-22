package app.auracall.core;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Writes common Hindi words in Devanagari when somebody typed them in Latin letters. A Hindi voice would
 * read those as English. Words that are not known stay as they are, because most of them are English.
 */
public final class Hinglish {
    private static final Pattern WORD = Pattern.compile("[A-Za-z]+");
    /** Latin letters, a space, and the word in Devanagari, where _ stands for a space. */
    private static final Map<String, String> HINDI = map(""
            + "workout \u0935\u0930\u094D\u0915\u0906\u0909\u091F "
            + "uth \u0909\u0920 utho \u0909\u0920\u094B uthna \u0909\u0920\u0928\u093E uthne \u0909\u0920\u0928\u0947 "
            + "jao \u091C\u093E\u0913 jaao \u091C\u093E\u0913 ja \u091C\u093E jaa \u091C\u093E jana \u091C\u093E\u0928\u093E "
            + "jaana \u091C\u093E\u0928\u093E jaane \u091C\u093E\u0928\u0947 "
            + "jata \u091C\u093E\u0924\u093E aao \u0906\u0913 aana \u0906\u0928\u093E aane \u0906\u0928\u0947 "
            + "aaya \u0906\u092F\u093E aayi \u0906\u0908 aaye \u0906\u090F aayega \u0906\u090F\u0917\u093E "
            + "aayegi \u0906\u090F\u0917\u0940 ayega \u0906\u090F\u0917\u093E ayegi \u0906\u090F\u0917\u0940 "
            + "jaago \u091C\u093E\u0917\u094B jago \u091C\u093E\u0917\u094B jagna \u091C\u093E\u0917\u0928\u093E "
            + "jaagna \u091C\u093E\u0917\u0928\u093E sona \u0938\u094B\u0928\u093E sone \u0938\u094B\u0928\u0947 "
            + "soja \u0938\u094B_\u091C\u093E sojao \u0938\u094B_\u091C\u093E\u0913 neend \u0928\u0940\u0902\u0926 "
            + "nind \u0928\u0940\u0902\u0926 raat \u0930\u093E\u0924 subah \u0938\u0941\u092C\u0939 shaam \u0936\u093E\u092E "
            + "dopahar \u0926\u094B\u092A\u0939\u0930 aaj \u0906\u091C kal \u0915\u0932 "
            + "parso \u092A\u0930\u0938\u094B\u0902 parson \u092A\u0930\u0938\u094B\u0902 abhi \u0905\u092D\u0940 ab \u0905\u092C "
            + "baad \u092C\u093E\u0926 pehle \u092A\u0939\u0932\u0947 pahle \u092A\u0939\u0932\u0947 "
            + "jaldi \u091C\u0932\u094D\u0926\u0940 roz \u0930\u094B\u091C\u093C baje \u092C\u091C\u0947 samay \u0938\u092E\u092F "
            + "ghanta \u0918\u0902\u091F\u093E ghante \u0918\u0902\u091F\u0947 ka \u0915\u093E ki \u0915\u0940 ke \u0915\u0947 "
            + "ko \u0915\u094B se \u0938\u0947 hai \u0939\u0948 hain \u0939\u0948\u0902 hoon \u0939\u0942\u0901 "
            + "hun \u0939\u0942\u0901 tha \u0925\u093E thi \u0925\u0940 hoga \u0939\u094B\u0917\u093E hogi \u0939\u094B\u0917\u0940 "
            + "hona \u0939\u094B\u0928\u093E gaya \u0917\u092F\u093E gayi \u0917\u0908 "
            + "gaye \u0917\u090F gya \u0917\u092F\u093E gyi \u0917\u0908 raha \u0930\u0939\u093E rahi \u0930\u0939\u0940 "
            + "rahe \u0930\u0939\u0947 wala \u0935\u093E\u0932\u093E wali \u0935\u093E\u0932\u0940 wale \u0935\u093E\u0932\u0947 "
            + "vala \u0935\u093E\u0932\u093E vali \u0935\u093E\u0932\u0940 aur \u0914\u0930 liye \u0932\u093F\u090F "
            + "saath \u0938\u093E\u0925 sath \u0938\u093E\u0925 bhi \u092D\u0940 tak \u0924\u0915 nahi \u0928\u0939\u0940\u0902 "
            + "nahin \u0928\u0939\u0940\u0902 kya \u0915\u094D\u092F\u093E kuch \u0915\u0941\u091B sab \u0938\u092C "
            + "bahut \u092C\u0939\u0941\u0924 mera \u092E\u0947\u0930\u093E meri \u092E\u0947\u0930\u0940 "
            + "tera \u0924\u0947\u0930\u093E teri \u0924\u0947\u0930\u0940 "
            + "apna \u0905\u092A\u0928\u093E apni \u0905\u092A\u0928\u0940 apne \u0905\u092A\u0928\u0947 tum \u0924\u0941\u092E "
            + "mujhe \u092E\u0941\u091D\u0947 tumhe \u0924\u0941\u092E\u094D\u0939\u0947\u0902 mein \u092E\u0947\u0902 "
            + "chalo \u091A\u0932\u094B yaad \u092F\u093E\u0926 khana \u0916\u093E\u0928\u093E khaana \u0916\u093E\u0928\u093E "
            + "khane \u0916\u093E\u0928\u0947 kha \u0916\u093E khao \u0916\u093E\u0913 khaao \u0916\u093E\u0913 "
            + "khalo \u0916\u093E_\u0932\u094B nashta \u0928\u093E\u0936\u094D\u0924\u093E "
            + "naashta \u0928\u093E\u0936\u094D\u0924\u093E paani \u092A\u093E\u0928\u0940 pani \u092A\u093E\u0928\u0940 "
            + "peena \u092A\u0940\u0928\u093E pina \u092A\u0940\u0928\u093E piyo \u092A\u093F\u092F\u094B "
            + "pilo \u092A\u0940_\u0932\u094B chai \u091A\u093E\u092F doodh \u0926\u0942\u0927 "
            + "dudh \u0926\u0942\u0927 dawai \u0926\u0935\u093E\u0908 dawa \u0926\u0935\u093E davai \u0926\u0935\u093E\u0908 "
            + "dawaai \u0926\u0935\u093E\u0908 sabzi \u0938\u092C\u094D\u091C\u093C\u0940 sabji \u0938\u092C\u094D\u091C\u093C\u0940 "
            + "roti \u0930\u094B\u091F\u0940 karna \u0915\u0930\u0928\u093E karne \u0915\u0930\u0928\u0947 karo \u0915\u0930\u094B "
            + "kar \u0915\u0930 karlo \u0915\u0930_\u0932\u094B karke \u0915\u0930\u0915\u0947 lena \u0932\u0947\u0928\u093E "
            + "lene \u0932\u0947\u0928\u0947 lelo \u0932\u0947_\u0932\u094B leke \u0932\u0947\u0915\u0947 "
            + "dena \u0926\u0947\u0928\u093E deni \u0926\u0947\u0928\u0940 dene \u0926\u0947\u0928\u0947 "
            + "dedo \u0926\u0947_\u0926\u094B dekhna \u0926\u0947\u0916\u0928\u093E dekho \u0926\u0947\u0916\u094B "
            + "dekh \u0926\u0947\u0916 padhna \u092A\u0922\u093C\u0928\u093E padhai \u092A\u0922\u093C\u093E\u0908 "
            + "padho \u092A\u0922\u093C\u094B padhne \u092A\u0922\u093C\u0928\u0947 likhna \u0932\u093F\u0916\u0928\u093E "
            + "banao \u092C\u0928\u093E\u0913 bana \u092C\u0928\u093E nikalna \u0928\u093F\u0915\u0932\u0928\u093E "
            + "nikalo \u0928\u093F\u0915\u0932\u094B nikal \u0928\u093F\u0915\u0932 rakhna \u0930\u0916\u0928\u093E "
            + "rakho \u0930\u0916\u094B lagana \u0932\u0917\u093E\u0928\u093E lagao \u0932\u0917\u093E\u0913 "
            + "bharna \u092D\u0930\u0928\u093E bharo \u092D\u0930\u094B milna \u092E\u093F\u0932\u0928\u093E "
            + "milne \u092E\u093F\u0932\u0928\u0947 batana \u092C\u0924\u093E\u0928\u093E bolna \u092C\u094B\u0932\u0928\u093E "
            + "bolo \u092C\u094B\u0932\u094B poochna \u092A\u0942\u091B\u0928\u093E puchna \u092A\u0942\u091B\u0928\u093E "
            + "bhejna \u092D\u0947\u091C\u0928\u093E bhejo \u092D\u0947\u091C\u094B kharidna \u0916\u0930\u0940\u0926\u0928\u093E "
            + "nahana \u0928\u0939\u093E\u0928\u093E nahane \u0928\u0939\u093E\u0928\u0947 nahao \u0928\u0939\u093E\u0913 "
            + "naha \u0928\u0939\u093E daudna \u0926\u094C\u0921\u093C\u0928\u093E daud \u0926\u094C\u0921\u093C "
            + "chalna \u091A\u0932\u0928\u093E chalne \u091A\u0932\u0928\u0947 ghoomna \u0918\u0942\u092E\u0928\u093E "
            + "ghumna \u0918\u0942\u092E\u0928\u093E ghumne \u0918\u0942\u092E\u0928\u0947 shuru \u0936\u0941\u0930\u0942 "
            + "khatam \u0916\u093C\u0924\u094D\u092E kaam \u0915\u093E\u092E ghar \u0918\u0930 maa \u092E\u093E\u0901 "
            + "mummy \u092E\u092E\u094D\u092E\u0940 papa \u092A\u093E\u092A\u093E bhai \u092D\u093E\u0908 "
            + "bhaiya \u092D\u0948\u092F\u093E didi \u0926\u0940\u0926\u0940 behen \u092C\u0939\u0928 "
            + "dukaan \u0926\u0941\u0915\u093E\u0928 dukan \u0926\u0941\u0915\u093E\u0928 mandir \u092E\u0902\u0926\u093F\u0930 "
            + "pooja \u092A\u0942\u091C\u093E puja \u092A\u0942\u091C\u093E namaz \u0928\u092E\u093E\u091C\u093C "
            + "gaadi \u0917\u093E\u0921\u093C\u0940 gadi \u0917\u093E\u0921\u093C\u0940 paisa \u092A\u0948\u0938\u093E "
            + "paise \u092A\u0948\u0938\u0947 bijli \u092C\u093F\u091C\u0932\u0940 kiraya \u0915\u093F\u0930\u093E\u092F\u093E "
            + "waqt \u0935\u0915\u093C\u094D\u0924 vakt \u0935\u0915\u093C\u094D\u0924 safai \u0938\u092B\u093C\u093E\u0908 "
            + "kapde \u0915\u092A\u0921\u093C\u0947 kasrat \u0915\u0938\u0930\u0924 dhyan \u0927\u094D\u092F\u093E\u0928 "
            + "janamdin \u091C\u0928\u094D\u092E\u0926\u093F\u0928 shaadi \u0936\u093E\u0926\u0940 shadi \u0936\u093E\u0926\u0940 ");
    /** These can be English too, so they only count next to a word from above. */
    private static final Map<String, String> EITHER = map(""
            + "mat \u092E\u0924 jane \u091C\u093E\u0928\u0947 mere \u092E\u0947\u0930\u0947 hone \u0939\u094B\u0928\u0947 pee \u092A\u0940 sham \u0936\u093E\u092E aa \u0906 "
            + "time \u091F\u093E\u0907\u092E ho \u0939\u094B so \u0938\u094B lo \u0932\u094B do \u0926\u094B le \u0932\u0947 "
            + "de \u0926\u0947 me \u092E\u0947\u0902 main \u092E\u0948\u0902 is \u0907\u0938 us \u0909\u0938 par \u092A\u0930 "
            + "pe \u092A\u0947 to \u0924\u094B na \u0928\u093E hi \u0939\u0940 ya \u092F\u093E din \u0926\u093F\u0928 "
            + "ek \u090F\u0915 the \u0925\u0947 hum \u0939\u092E log \u0932\u094B\u0917 man \u092E\u0928 bas \u092C\u0938 "
            + "band \u092C\u0902\u0926 rat \u0930\u093E\u0924 kam \u0915\u093E\u092E chal \u091A\u0932 "
            + "dost \u0926\u094B\u0938\u094D\u0924 ");

    private Hinglish() {}

    public static String toHindi(String text) {
        boolean hindi = false;
        for (Matcher word = WORD.matcher(text); word.find(); ) hindi |= HINDI.containsKey(word.group().toLowerCase(Locale.US));
        if (!hindi) return text;
        StringBuffer result = new StringBuffer();
        Matcher word = WORD.matcher(text);
        while (word.find()) {
            String key = word.group().toLowerCase(Locale.US);
            String known = HINDI.containsKey(key) ? HINDI.get(key) : EITHER.get(key);
            word.appendReplacement(result, known == null ? word.group() : known);
        }
        return word.appendTail(result).toString();
    }

    private static Map<String, String> map(String pairs) {
        Map<String, String> map = new HashMap<String, String>();
        String[] parts = pairs.trim().split(" ");
        for (int i = 0; i < parts.length; i += 2) map.put(parts[i], parts[i + 1].replace('_', ' '));
        return map;
    }
}
