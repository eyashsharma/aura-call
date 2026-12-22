package app.auracall.engine;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioFocusRequest;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.media.MediaPlayer;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import android.os.VibrationEffect;
import android.os.Vibrator;
import java.io.File;
import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Rings, vibrates and sets the phone up for a call. Ringing plays as alarm sound,
 * so it is heard while the phone is on silent. A call uses the phone's call mode,
 * which has the echo canceller. The volume goes back to what it was afterwards.
 */
final class Sound {
    static final int RING_STREAM = AudioManager.STREAM_ALARM;
    static final int CALL_STREAM = AudioManager.STREAM_VOICE_CALL;
    private static final int RATE = 22050;
    /** How loud the ringing is while words are said. */
    private static final float BEHIND_WORDS = 0.1f;
    /** AudioDeviceInfo.TYPE_BLE_HEADSET, from Android 12. */
    private static final int BLE_HEADSET = 26;

    private final Context context;
    private final AudioManager manager;
    private final Vibrator vibrator;
    private AudioFocusRequest focus;
    private MediaPlayer player;
    private AudioTrack tone;
    /** Says the words of an alarm. */
    private MediaPlayer voice;
    private int stream = RING_STREAM;
    private int before = -1;
    private boolean calling;
    private boolean loud = true;

    Sound(Context context) {
        this.context = context;
        manager = context.getSystemService(AudioManager.class);
        vibrator = context.getSystemService(Vibrator.class);
    }

    static AudioAttributes attributes(int content) {
        return new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(content).build();
    }

    static AudioAttributes callAttributes() {
        return new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build();
    }

    void ring(boolean call) {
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
        if (voice != null) return;
        voice = new MediaPlayer();
        try {
            voice.setAudioAttributes(attributes(AudioAttributes.CONTENT_TYPE_SPEECH));
            voice.setDataSource(words.getPath());
            voice.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
                @Override
                public void onCompletion(MediaPlayer done) {
                    endSpeaking();
                }
            });
            voice.prepare();
            ringing(BEHIND_WORDS);
            voice.start();
        } catch (IOException unreadable) {
            endSpeaking();
        } catch (RuntimeException unreadable) {
            endSpeaking();
        }
    }

    private void endSpeaking() {
        if (voice != null) voice.release();
        voice = null;
        ringing(1);
    }

    private void ringing(float part) {
        if (player != null) player.setVolume(part, part);
        if (tone != null) tone.setVolume(part);
    }

    /** Whether the phone app rings out loud, or this app has to. */
    boolean isPhoneSilent() {
        return manager.getRingerMode() != AudioManager.RINGER_MODE_NORMAL;
    }

    /** Stops the ringing. */
    void quiet() {
        vibrator.cancel();
        if (voice != null) voice.release();
        voice = null;
        if (player != null) {
            player.release();
            player = null;
        }
        if (tone != null) {
            tone.release();
            tone = null;
        }
    }

    void startTalking() {
        quiet();
        restoreVolume();
        dropFocus();
        takeFocus(callAttributes());
        calling = true;
        manager.setMode(AudioManager.MODE_IN_COMMUNICATION);
        setLoud(headset() == null);
        volume(CALL_STREAM, 0.8f);
    }

    /** Asks again for the sound of a call, when something else may have changed it. */
    void talkAgain() {
        manager.setMode(AudioManager.MODE_IN_COMMUNICATION);
        setLoud(loud);
    }

    /** True when the call comes out of the loudspeaker. */
    boolean isLoud() {
        return loud;
    }

    /** Chooses the loudspeaker, or else a headset when there is one, or else the earpiece. */
    void setLoud(boolean on) {
        loud = on;
        if (Build.VERSION.SDK_INT < 31) {
            manager.setSpeakerphoneOn(on);
            return;
        }
        AudioDeviceInfo wanted = on ? device(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) : headset();
        if (wanted == null) wanted = device(AudioDeviceInfo.TYPE_BUILTIN_EARPIECE);
        if (wanted == null) return;
        try {
            AudioManager.class.getMethod("setCommunicationDevice", AudioDeviceInfo.class).invoke(manager, wanted);
        } catch (ReflectiveOperationException refused) {
            Brain.LOG.add("The phone did not switch the speaker");
        }
    }

    /** Names the way that the sound takes, because each has an echo of its own. */
    String route() {
        return loud ? "speaker" : headset() != null ? "headset" : "earpiece";
    }

    private AudioDeviceInfo headset() {
        for (int type : new int[] {BLE_HEADSET, AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_HEARING_AID,
                AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES}) {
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

    void finish() {
        quiet();
        dropFocus();
        restoreVolume();
        if (!calling) return;
        calling = false;
        if (Build.VERSION.SDK_INT < 31) {
            manager.setSpeakerphoneOn(false);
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
        MediaPlayer attempt = new MediaPlayer();
        try {
            attempt.setAudioAttributes(sound);
            attempt.setDataSource(context, uri);
            attempt.setLooping(true);
            attempt.prepare();
            attempt.start();
            player = attempt;
            return true;
        } catch (IOException unreadable) {
            attempt.release();
        } catch (RuntimeException unreadable) {
            attempt.release();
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
        tone.play();
    }
}
