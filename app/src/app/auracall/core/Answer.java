package app.auracall.core;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.json.JSONObject;

/**
 * An answer from the main chat, as it travels over the ring address. The ring
 * server sees only how long it is and when it came. The words and the time are
 * encrypted with AES-256 in counter mode, and an HMAC-SHA256 over the result
 * shows any change. With them goes the id of the session that ran the command. This phone makes the key, and each request to the main chat
 * carries it inside the command that makes such an answer.
 */
public final class Answer {
    public static final String TYPE = "answer";
    /** An answer that is further from now than this is not taken. */
    public static final long LIFE_SECONDS = 24 * 60 * 60;
    /** The most encrypted letters, so that the whole message stays below the 4096 bytes that a ring server takes. */
    private static final int SEALED_LIMIT = 3800;
    private static final int HALF = 64;

    /** Different for every answer. */
    public final String id;
    /** When the main chat wrote it, in seconds since 1970. */
    public final long time;
    public final String words;
    /** The session that the command ran in, or an empty string when it did not know. */
    public final String from;

    private Answer(String id, long time, String from, String words) {
        this.id = id;
        this.time = time;
        this.from = from;
        this.words = words;
    }

    /** Two secret keys as one text: the first half encrypts, the second half signs. */
    public static String newKey() {
        byte[] random = new byte[HALF];
        new SecureRandom().nextBytes(random);
        return hex(random);
    }

    /**
     * What the main chat runs to answer. The words stand on lines of their own, so any letter and any quote can be in
     * them. It prints SENT only when the ring server took the message, and otherwise NOT SENT with the server's reason.
     */
    public static String command(String key, String address) {
        return "N=$(openssl rand -hex 16)\n"
                + "T=$({ echo \"$(date +%s) ${CLAUDE_CODE_REMOTE_SESSION_ID:-${CLAUDE_CODE_BRIDGE_SESSION_ID:-}}\"; cat <<'END_OF_ANSWER'\n"
                + "Your answer\n"
                + "END_OF_ANSWER\n"
                + "} | openssl enc -aes-256-ctr -K " + key.substring(0, HALF) + " -iv $N | openssl base64 -A)\n"
                + "M=$(printf %s \"$N.$T\" | openssl dgst -sha256 -mac HMAC -macopt hexkey:" + key.substring(HALF) + " | sed 's/.* //')\n"
                + "if [ ${#T} -gt " + SEALED_LIMIT + " ]; then R='the answer is too long'; else R=$(curl -sS -m 30 -w ' HTTP %{http_code}' "
                + "-d \"{\\\"type\\\":\\\"" + TYPE + "\\\",\\\"iv\\\":\\\"$N\\\",\\\"text\\\":\\\"$T\\\",\\\"mac\\\":\\\"$M\\\"}\" " + address + " 2>&1); fi\n"
                + "case \"$R\" in *' HTTP 200') echo SENT;; *) echo \"NOT SENT: $R\"; false;; esac";
    }

    /**
     * Reads an answer that was made with this key.
     *
     * @throws IllegalArgumentException with a plain reason when it was not, or when it is too old
     */
    public static Answer open(JSONObject message, String key, long now) {
        String iv = message.optString("iv");
        String text = message.optString("text");
        if (key.length() != 2 * HALF || !iv.matches("[0-9a-f]{32}")) throw new IllegalArgumentException("it does not fit this phone's key");
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(bytes(key.substring(HALF)), "HmacSHA256"));
            String expected = hex(mac.doFinal((iv + "." + text).getBytes(StandardCharsets.UTF_8)));
            if (!MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), message.optString("mac").getBytes(StandardCharsets.UTF_8))) {
                throw new IllegalArgumentException("it does not fit this phone's key");
            }
            Cipher cipher = Cipher.getInstance("AES/CTR/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(bytes(key.substring(0, HALF)), "AES"), new IvParameterSpec(bytes(iv)));
            String plain = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(cipher.doFinal(Base64.getDecoder().decode(text)))).toString();
            int line = plain.indexOf('\n');
            if (line < 0 || !plain.substring(0, line).matches("[0-9]{1,12}( .*)?")) throw new IllegalArgumentException("it has no time");
            String[] first = plain.substring(0, line).split(" ", 2);
            long time = Long.parseLong(first[0]);
            if (Math.abs(now - time) > LIFE_SECONDS) throw new IllegalArgumentException("its time is more than a day away from the phone's clock");
            return new Answer(iv, time, first.length < 2 ? "" : Letter.chat(first[1]), plain.substring(line + 1).trim());
        } catch (GeneralSecurityException missing) {
            throw new IllegalStateException(missing);
        } catch (CharacterCodingException notText) {
            throw new IllegalArgumentException("it is not text");
        }
    }

    private static String hex(byte[] bytes) {
        StringBuilder text = new StringBuilder();
        for (byte b : bytes) text.append(Character.forDigit(b >> 4 & 15, 16)).append(Character.forDigit(b & 15, 16));
        return text.toString();
    }

    private static byte[] bytes(String hex) {
        byte[] bytes = new byte[hex.length() / 2];
        for (int i = 0; i < bytes.length; i++) bytes[i] = (byte) Integer.parseInt(hex.substring(2 * i, 2 * i + 2), 16);
        return bytes;
    }
}
