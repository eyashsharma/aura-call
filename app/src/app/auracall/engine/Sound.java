package app.auracall.engine;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioDeviceCallback;
import android.media.AudioDeviceInfo;
import android.media.AudioFocusRequest;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.media.MediaPlayer;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.VibrationEffect;
import android.os.Vibrator;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Rings, vibrates and sets the phone up for a call. Ringing plays as alarm sound,
 * so it is heard while the phone is on silent. A call uses the phone's call mode,
 * which has the echo canceller. The volume goes back to what it was afterwards.
 * Whoever sleeps next to connected earbuds has to wake up too, so what gets people
 * up always comes out of the phone itself. Any other call begins at the ear, like a
 * phone call, or in a headset. Use it on the main thread.
 */
final class Sound {
    static final int RING_STREAM = AudioManager.STREAM_ALARM;
    static final int CALL_STREAM = AudioManager.STREAM_VOICE_CALL;
    private static final int RATE = 22050;
    /** How loud the ringing is while words are said. */
    private static final float BEHIND_WORDS = 0.1f;
    /** AudioDeviceInfo.TYPE_BLE_HEADSET and TYPE_BLE_SPEAKER, from Android 12. */
    private static final int BLE_HEADSET = 26;
    private static final int BLE_SPEAKER = 27;
    /** What a call takes by itself, the best first. */
    private static final List<Integer> HEADSETS = Arrays.asList(BLE_HEADSET, AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            AudioDeviceInfo.TYPE_HEARING_AID, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES, BLE_SPEAKER);
    private static final List<Integer> WIRED = Arrays.asList(AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES);
    /** How loud a call is, as a part of the most. At the ear it is as loud as the person's own calls, but no louder than this. */
    private static final float LOUD = 0.8f;
    private static final float LOUDEST_AT_EAR = 0.6f;
    /** Android keeps a volume for each place, and needs a moment to change over to another one. */
    private static final long LEVEL_MILLIS = 300;
    private static final long LEVEL_BLUETOOTH_MILLIS = 1500;
    /** Going from one Bluetooth device to another takes one away before it brings the other. */
    private static final long SETTLE_MILLIS = 700;

    private final Context context;
    private final AudioManager manager;
    private final Vibrator vibrator;
    private AudioFocusRequest focus;
    /** One for each place that rings. */
    private final List<MediaPlayer> players = new ArrayList<MediaPlayer>();
    private AudioTrack tone;
    /** Say the words of an alarm, in the same places. */
    private final List<MediaPlayer> voices = new ArrayList<MediaPlayer>();
    private boolean surely;
    private int stream = RING_STREAM;
    private int before = -1;
    /** How loud this call was in each kind of place before it went elsewhere. */
    private final Map<Integer, Integer> levels = new HashMap<Integer, Integer>();
    /** Switches the screen off while the phone is at the ear, or null when the phone cannot. */
    private final PowerManager.WakeLock atEar;
    private boolean calling;
    /** Where the call comes out, or null when the phone names no places. */
    private AudioDeviceInfo place;
    /** The call belongs on a headset, also when that is gone for a moment. */
    private boolean onHeadset;
    private boolean sawBluetooth;
    private Runnable moved;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable settle = new Runnable() {
        @Override
        public void run() {
            settle();
        }
    };
    private final AudioDeviceCallback changes = new AudioDeviceCallback() {
        @Override
        public void onAudioDevicesAdded(AudioDeviceInfo[] added) {
            settleSoon();
        }

        @Override
        public void onAudioDevicesRemoved(AudioDeviceInfo[] removed) {
            settleSoon();
        }
    };

    Sound(Context context) {
        this.context = context;
        manager = context.getSystemService(AudioManager.class);
        vibrator = context.getSystemService(Vibrator.class);
        PowerManager power = context.getSystemService(PowerManager.class);
        atEar = power.isWakeLockLevelSupported(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK)
                ? power.newWakeLock(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK, "auracall:ear") : null;
        if (atEar != null) atEar.setReferenceCounted(false);
    }

    static AudioAttributes attributes(int content) {
        return new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(content).build();
    }

    static AudioAttributes callAttributes() {
        return new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build();
    }

    /**
     * @param surely true when it has to be heard next to the phone, whatever is connected
     */
    void ring(boolean call, boolean surely) {
        this.surely = surely;
        volume(RING_STREAM, 0.9f);
        AudioAttributes sound = attributes(AudioAttributes.CONTENT_TYPE_SONIFICATION);
        takeFocus(sound);
        int[] order = call ? new int[] {RingtoneManager.TYPE_RINGTONE, RingtoneManager.TYPE_ALARM}
                : new int[] {RingtoneManager.TYPE_ALARM, RingtoneManager.TYPE_RINGTONE};
        if (!play(order[0], sound) && !play(order[1], sound)) tryTone(sound);
        vibrator.vibrate(VibrationEffect.createWaveform(new long[] {0, 900, 700}, 0), sound);
    }

    /** Says something over the ringing, which goes quiet meanwhile. */
    void speak(File words) {
        if (!voices.isEmpty()) return;
        try {
            for (AudioDeviceInfo where : ringingPlaces()) {
                MediaPlayer voice = new MediaPlayer();
                voices.add(voice);
                voice.setAudioAttributes(attributes(AudioAttributes.CONTENT_TYPE_SPEECH));
                voice.setDataSource(words.getPath());
                voice.prepare();
                send(voice, where);
            }
            voices.get(voices.size() - 1).setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
                @Override
                public void onCompletion(MediaPlayer done) {
                    endSpeaking();
                }
            });
            ringing(BEHIND_WORDS);
            for (MediaPlayer voice : voices) voice.start();
        } catch (IOException unreadable) {
            endSpeaking();
        } catch (RuntimeException unreadable) {
            endSpeaking();
        }
    }

    private void endSpeaking() {
        release(voices);
        ringing(1);
    }

    private static void release(List<MediaPlayer> all) {
        for (MediaPlayer one : all) one.release();
        all.clear();
    }

    /** Null stands for wherever Android plays an alarm. */
    private List<AudioDeviceInfo> ringingPlaces() {
        AudioDeviceInfo phone = null;
        AudioDeviceInfo headset = null;
        for (AudioDeviceInfo one : manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
            int type = one.getType();
            if (type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER && phone == null) phone = one;
            if (type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
                    || HEADSETS.contains(type) && type != AudioDeviceInfo.TYPE_BLUETOOTH_SCO) headset = one;
        }
        if (!surely || phone == null || Build.VERSION.SDK_INT < 28) return Collections.singletonList(null);
        return headset == null ? Collections.singletonList(phone) : Arrays.asList(phone, headset);
    }

    private static void send(MediaPlayer player, AudioDeviceInfo where) {
        if (where != null && !player.setPreferredDevice(where)) Brain.LOG.add("The phone did not take a place to ring");
    }

    private void ringing(float part) {
        for (MediaPlayer player : players) player.setVolume(part, part);
        if (tone != null) tone.setVolume(part);
    }

    /** Whether the phone app rings out loud, or this app has to. */
    boolean isPhoneSilent() {
        return manager.getRingerMode() != AudioManager.RINGER_MODE_NORMAL;
    }

    /** Stops the ringing. */
    void quiet() {
        vibrator.cancel();
        release(voices);
        release(players);
        if (tone != null) {
            tone.release();
            tone = null;
        }
    }

    /**
     * @param surely true when the call has to be heard next to the phone, whatever is connected
     * @param moved runs when the sound has gone somewhere else by itself, or could now go elsewhere
     */
    void startTalking(boolean surely, Runnable moved) {
        quiet();
        restoreVolume();
        dropFocus();
        takeFocus(callAttributes());
        calling = true;
        this.moved = moved;
        manager.setMode(AudioManager.MODE_IN_COMMUNICATION);
        AudioDeviceInfo headset = headset();
        AudioDeviceInfo ear = device(AudioDeviceInfo.TYPE_BUILTIN_EARPIECE);
        go(!surely && headset != null ? headset : !surely && ear != null ? ear : device(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER));
        manager.registerAudioDeviceCallback(changes, main);
    }

    /** Asks again for the sound of a call, when something else may have changed it. */
    void talkAgain() {
        manager.setMode(AudioManager.MODE_IN_COMMUNICATION);
        apply();
    }

    // ---- Where a call comes out ----

    /** True when the call comes out of the loudspeaker. */
    boolean isLoud() {
        return place == null || place.getType() == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER;
    }

    AudioDeviceInfo place() {
        return place;
    }

    /** The loudspeaker, the earpiece and every headset that Android offers right now. */
    List<AudioDeviceInfo> places() {
        List<AudioDeviceInfo> found = new ArrayList<AudioDeviceInfo>();
        List<String> names = new ArrayList<String>();
        List<AudioDeviceInfo> all = devices();
        boolean wired = false;
        for (AudioDeviceInfo one : all) wired |= WIRED.contains(one.getType());
        List<Integer> types = new ArrayList<Integer>(Arrays.asList(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER));
        // Before Android 12, a plugged headset takes the place of the earpiece.
        if (!wired || Build.VERSION.SDK_INT >= 31) types.add(AudioDeviceInfo.TYPE_BUILTIN_EARPIECE);
        types.addAll(HEADSETS);
        for (int type : types) {
            for (AudioDeviceInfo one : all) {
                // Some headsets are there twice, in the old and the new kind of Bluetooth.
                if (one.getType() != type || names.contains(name(one))) continue;
                names.add(name(one));
                found.add(one);
                sawBluetooth |= isBluetooth(one);
            }
        }
        return found;
    }

    /** What the person knows a place by. */
    static String name(AudioDeviceInfo place) {
        int type = place.getType();
        if (type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER || type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE) return kind(place);
        String own = String.valueOf(place.getProductName()).trim();
        // Android gives the name of the phone when it knows no other.
        if (!own.isEmpty() && !own.equals(Build.MODEL)) return own;
        return isBluetooth(place) ? "Bluetooth headset" : "Headset";
    }

    /** One word for the button. */
    static String kind(AudioDeviceInfo place) {
        if (place == null || place.getType() == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) return "Speaker";
        if (place.getType() == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE) return "Earpiece";
        return isBluetooth(place) ? "Bluetooth" : "Headset";
    }

    private static boolean isBluetooth(AudioDeviceInfo place) {
        return HEADSETS.contains(place.getType()) && !WIRED.contains(place.getType());
    }

    /** With only the loudspeaker and the earpiece, the button just goes to the other one. */
    boolean hasChoice() {
        for (AudioDeviceInfo one : places()) if (HEADSETS.contains(one.getType())) return true;
        return sawBluetooth;
    }

    /** Sends the call to another place. */
    void go(AudioDeviceInfo next) {
        leaveVolume();
        place = next;
        onHeadset = next != null && HEADSETS.contains(next.getType());
        apply();
    }

    /** Goes from the loudspeaker to the earpiece, or back. */
    void goToOther() {
        AudioDeviceInfo other = device(isLoud() ? AudioDeviceInfo.TYPE_BUILTIN_EARPIECE : AudioDeviceInfo.TYPE_BUILTIN_SPEAKER);
        if (other != null) go(other);
    }

    /**
     * Android tells apps only about the Bluetooth device it uses right now. When several are
     * connected, its own list has the others, from Android 14.
     */
    boolean hasOtherBluetooth() {
        return sawBluetooth && Build.VERSION.SDK_INT >= 34;
    }

    /** Opens that list over the call. The call follows to the device chosen there. */
    void chooseOtherBluetooth(Context screen) {
        try {
            Class<?> router = Class.forName("android.media.MediaRouter2");
            Object mine = router.getMethod("getInstance", Context.class).invoke(null, screen);
            if (Boolean.TRUE.equals(router.getMethod("showSystemOutputSwitcher").invoke(mine))) onHeadset = true;
            else Brain.LOG.add("Android did not open its list of devices");
        } catch (ReflectiveOperationException missing) {
            Brain.LOG.add("This phone has no list of devices to open");
        }
    }

    private void settleSoon() {
        main.removeCallbacks(settle);
        main.postDelayed(settle, SETTLE_MILLIS);
    }

    /** Something was connected or is gone. A call on a headset stays on one as long as there is one. */
    private void settle() {
        if (!calling) return;
        AudioDeviceInfo before = place;
        boolean there = false;
        for (AudioDeviceInfo one : devices()) there |= place != null && one.getId() == place.getId();
        // Its volume went with it.
        if (!there) this.before = -1;
        AudioDeviceInfo headset = headset();
        if (onHeadset && headset != null && (!there || !HEADSETS.contains(place.getType()))) {
            go(headset);
        } else if (!there) {
            place = device(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER);
            apply();
        }
        if (place != before) Brain.LOG.add("The sound of the call moved to: " + kind(place));
        moved.run();
    }

    private void apply() {
        boolean near = kindOf(place) == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE;
        if (atEar != null && near != atEar.isHeld()) {
            if (near) atEar.acquire(60 * 60 * 1000L);
            else atEar.release();
        }
        if (before < 0) {
            main.removeCallbacks(level);
            main.postDelayed(level, place != null && isBluetooth(place) ? LEVEL_BLUETOOTH_MILLIS : LEVEL_MILLIS);
        }
        if (Build.VERSION.SDK_INT < 31) {
            boolean bluetooth = place != null && place.getType() == AudioDeviceInfo.TYPE_BLUETOOTH_SCO;
            manager.setSpeakerphoneOn(isLoud());
            if (bluetooth) manager.startBluetoothSco();
            else manager.stopBluetoothSco();
            manager.setBluetoothScoOn(bluetooth);
            return;
        }
        if (place == null) return;
        try {
            Object taken = AudioManager.class.getMethod("setCommunicationDevice", AudioDeviceInfo.class).invoke(manager, place);
            if (Boolean.FALSE.equals(taken)) Brain.LOG.add("The phone did not take the call to: " + kind(place));
        } catch (ReflectiveOperationException refused) {
            Brain.LOG.add("The phone did not switch the speaker");
        }
    }

    /** Names the way that the sound takes, because each has an echo of its own. */
    String route() {
        return isLoud() ? "speaker" : onHeadset ? "headset " + name(place) : "earpiece";
    }

    private AudioDeviceInfo headset() {
        for (int type : HEADSETS) {
            AudioDeviceInfo found = device(type);
            if (found != null) return found;
        }
        return null;
    }

    private AudioDeviceInfo device(int type) {
        for (AudioDeviceInfo one : devices()) if (one.getType() == type) return one;
        return null;
    }

    /** What a call can come out of. */
    @SuppressWarnings("unchecked")
    private List<AudioDeviceInfo> devices() {
        if (Build.VERSION.SDK_INT >= 31) {
            try {
                return (List<AudioDeviceInfo>) AudioManager.class.getMethod("getAvailableCommunicationDevices").invoke(manager);
            } catch (ReflectiveOperationException missing) {
                return Collections.emptyList();
            }
        }
        return Arrays.asList(manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS));
    }

    // ---- The end, and the parts ----

    void finish() {
        quiet();
        dropFocus();
        main.removeCallbacks(level);
        restoreVolume();
        levels.clear();
        if (atEar != null && atEar.isHeld()) atEar.release();
        if (!calling) return;
        calling = false;
        sawBluetooth = false;
        main.removeCallbacks(settle);
        manager.unregisterAudioDeviceCallback(changes);
        if (Build.VERSION.SDK_INT < 31) {
            manager.setSpeakerphoneOn(false);
            manager.stopBluetoothSco();
            manager.setBluetoothScoOn(false);
        } else {
            try {
                AudioManager.class.getMethod("clearCommunicationDevice").invoke(manager);
            } catch (ReflectiveOperationException missing) {
                Brain.LOG.add("The phone kept the call's speaker");
            }
        }
        manager.setMode(AudioManager.MODE_NORMAL);
    }

    /** A short buzz that says the line is open. */
    void tick() {
        vibrator.vibrate(VibrationEffect.createOneShot(40, VibrationEffect.DEFAULT_AMPLITUDE));
    }

    private void volume(int which, float part) {
        restoreVolume();
        stream = which;
        before = manager.getStreamVolume(which);
        setVolume(Math.max(1, Math.round(manager.getStreamMaxVolume(which) * part)));
    }

    private static int kindOf(AudioDeviceInfo place) {
        return place == null ? AudioDeviceInfo.TYPE_BUILTIN_SPEAKER : place.getType();
    }

    /** Sets how loud the call is where it comes out now, or as the person left it there before. */
    private final Runnable level = new Runnable() {
        @Override
        public void run() {
            if (!calling || before >= 0) return;
            stream = CALL_STREAM;
            before = manager.getStreamVolume(CALL_STREAM);
            int most = manager.getStreamMaxVolume(CALL_STREAM);
            Integer left = levels.get(kindOf(place));
            if (left != null) setVolume(left);
            else if (kindOf(place) == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE) setVolume(Math.min(before, Math.round(most * LOUDEST_AT_EAR)));
            else setVolume(Math.round(most * LOUD));
        }
    };

    /** The volume goes back before the call goes elsewhere, because it belongs to the place. */
    private void leaveVolume() {
        if (before >= 0) levels.put(kindOf(place), manager.getStreamVolume(CALL_STREAM));
        restoreVolume();
    }

    private void restoreVolume() {
        if (before >= 0) setVolume(before);
        before = -1;
    }

    private void setVolume(int volume) {
        try {
            manager.setStreamVolume(stream, volume, 0);
        } catch (SecurityException notAllowed) {
            // Do Not Disturb can forbid it. The sound then plays at the volume it has.
        }
    }

    private void dropFocus() {
        if (focus != null) manager.abandonAudioFocusRequest(focus);
        focus = null;
    }

    private void takeFocus(AudioAttributes sound) {
        if (focus != null) return;
        focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
                .setAudioAttributes(sound).build();
        manager.requestAudioFocus(focus);
    }

    private boolean play(int type, AudioAttributes sound) {
        Uri uri = RingtoneManager.getActualDefaultRingtoneUri(context, type);
        if (uri == null) return false;
        try {
            for (AudioDeviceInfo where : ringingPlaces()) {
                MediaPlayer player = new MediaPlayer();
                players.add(player);
                player.setAudioAttributes(sound);
                player.setDataSource(context, uri);
                player.setLooping(true);
                player.prepare();
                send(player, where);
                player.start();
            }
            return true;
        } catch (IOException unreadable) {
            release(players);
        } catch (RuntimeException unreadable) {
            release(players);
        }
        return false;
    }

    /** The screen and the vibration still work when a phone cannot play anything. */
    private void tryTone(AudioAttributes sound) {
        try {
            playTone(sound);
        } catch (RuntimeException silent) {
            Brain.LOG.add("No ring sound could be played: " + silent.getMessage());
        }
    }

    /** Two soft notes and a pause, made here, for a phone whose own sounds cannot be read. */
    private void playTone(AudioAttributes sound) {
        short[] wave = new short[RATE * 2];
        for (int i = 0; i < wave.length; i++) {
            double t = i / (double) RATE;
            double pitch = t < 0.4 ? 880 : 1174.7;
            double fade = t < 0.4 ? Math.min(1, (0.4 - t) * 20) : t < 1 ? Math.min(1, (1 - t) * 4) : 0;
            wave[i] = (short) (Math.sin(2 * Math.PI * pitch * t) * fade * Math.min(1, t * 80) * 24000);
        }
        tone = new AudioTrack.Builder().setAudioAttributes(sound)
                .setAudioFormat(new AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(wave.length * 2).build();
        tone.write(wave, 0, wave.length);
        tone.setLoopPoints(0, wave.length, -1);
        tone.setPreferredDevice(ringingPlaces().get(0));
        tone.play();
    }
}
