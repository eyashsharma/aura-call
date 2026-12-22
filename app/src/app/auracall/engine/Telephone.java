package app.auracall.engine;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.telecom.Connection;
import android.telecom.DisconnectCause;
import android.telecom.PhoneAccount;
import android.telecom.PhoneAccountHandle;
import android.telecom.TelecomManager;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Tells Android that a call is ringing, so that the button of a Bluetooth
 * headset, car or scooter can answer it. There are two ways. Normally the call
 * belongs to this app, and nothing else changes. Some buttons only know phone
 * calls: for them the user can have it ring in the phone app. Android knows of
 * the call only while it rings. The talk itself is this app's own business,
 * because its sound needs the loudspeaker and the echo canceller. Use it on the
 * main thread.
 */
final class Telephone {
    interface Owner {
        /** Someone pressed a button. Until close, Android lets this app open its screen from the background. */
        void onAnswer();

        void onDecline();

        /** Someone ended the call right after the answer. */
        void onEnd();

        /** Android did not take the call, so it does not show it either. */
        void onRefused();
    }

    private static final Uri ADDRESS = Uri.fromParts(PhoneAccount.SCHEME_SIP, "claude@auracall", null);
    private static Telephone current;

    private final String caller;
    private final boolean inPhoneApp;
    private final Owner owner;
    private Line line;
    private boolean answered;
    private boolean closed;

    private Telephone(String caller, boolean inPhoneApp, Owner owner) {
        this.caller = caller;
        this.inPhoneApp = inPhoneApp;
        this.owner = owner;
    }

    /** Returns null when this phone or this installation cannot do it. */
    static Telephone ring(Context context, String caller, Owner owner) {
        if (!isThere(context)) return null;
        boolean inPhoneApp = new Store(context).ringsInPhoneApp() && isAllowed(context);
        Telephone call = new Telephone(caller, inPhoneApp, owner);
        current = call;
        try {
            if (!inPhoneApp) register(context, false);
            Bundle extras = new Bundle();
            extras.putParcelable(TelecomManager.EXTRA_INCOMING_CALL_ADDRESS, ADDRESS);
            telecom(context).addNewIncomingCall(handle(context, inPhoneApp), extras);
            return call;
        } catch (RuntimeException refused) {
            // Phones differ here. Whatever is wrong, the app still rings by itself.
            Brain.LOG.add("Android did not take the call: " + refused.getClass().getSimpleName());
            current = null;
            return null;
        }
    }

    /** True when the phone app shows this call. */
    boolean isInPhoneApp() {
        return inPhoneApp;
    }

    /** True once Android has asked for the call. */
    boolean isConnected() {
        return line != null;
    }

    /** The ringing is over, for whatever reason. */
    void close(int cause) {
        if (closed) return;
        closed = true;
        if (current == this) current = null;
        if (line == null) return;
        line.setDisconnected(new DisconnectCause(cause));
        line.destroy();
    }

    /** Android asks for the call that rings. Returns null when it is over by now. */
    static Connection connect() {
        if (current == null || current.line != null) return null;
        current.line = current.new Line();
        return current.line;
    }

    static void refused() {
        Telephone call = current;
        if (call == null || call.line != null) return;
        Brain.LOG.add("Android refused the call");
        call.close(DisconnectCause.ERROR);
        call.owner.onRefused();
    }

    private final class Line extends Connection {
        Line() {
            if (!inPhoneApp) setConnectionProperties(PROPERTY_SELF_MANAGED);
            setAudioModeIsVoip(true);
            setAddress(ADDRESS, TelecomManager.PRESENTATION_ALLOWED);
            setCallerDisplayName(caller, TelecomManager.PRESENTATION_ALLOWED);
            setRinging();
        }

        @Override
        public void onAnswer() {
            if (closed || answered) return;
            answered = true;
            Brain.LOG.add("Answered with a button or in the phone app");
            setActive();
            owner.onAnswer();
        }

        @Override
        public void onReject() {
            decline();
        }

        @Override
        public void onDisconnect() {
            decline();
        }

        @Override
        public void onAbort() {
            decline();
        }

        private void decline() {
            if (closed) return;
            close(DisconnectCause.REJECTED);
            if (answered) owner.onEnd();
            else owner.onDecline();
        }
    }

    // ---- What Android has to know before ----

    /** An older installation does not have the part that Android calls. */
    static boolean isThere(Context context) {
        try {
            context.getPackageManager().getServiceInfo(service(context), 0);
            return telecom(context) != null;
        } catch (PackageManager.NameNotFoundException older) {
            return false;
        }
    }

    static JSONObject describe(Context context) throws JSONException {
        boolean there = isThere(context);
        return new JSONObject().put("there", there).put("on", new Store(context).ringsInPhoneApp())
                .put("allowed", there && isAllowed(context));
    }

    /** Has calls ring in the phone app from now on, or no longer. */
    static void ringInPhoneApp(Activity host, boolean on) {
        new Store(host).setRingsInPhoneApp(on);
        try {
            if (on) register(host, true);
            else telecom(host).unregisterPhoneAccount(handle(host, true));
        } catch (RuntimeException refused) {
            Brain.LOG.add("Android did not take the calling account: " + refused.getClass().getSimpleName());
        }
        if (on && !isAllowed(host)) openAccounts(host);
    }

    /** Only the user can allow an app to ring in the phone app. */
    static void openAccounts(Activity host) {
        try {
            host.startActivity(new Intent(TelecomManager.ACTION_CHANGE_PHONE_ACCOUNTS));
        } catch (ActivityNotFoundException missing) {
            Brain.LOG.add("This phone has no page for calling accounts");
        }
    }

    private static boolean isAllowed(Context context) {
        try {
            PhoneAccount account = telecom(context).getPhoneAccount(handle(context, true));
            return account != null && account.isEnabled();
        } catch (RuntimeException refused) {
            return false;
        }
    }

    private static void register(Context context, boolean inPhoneApp) {
        telecom(context).registerPhoneAccount(PhoneAccount.builder(handle(context, inPhoneApp), "Aura Call")
                .setCapabilities(inPhoneApp ? PhoneAccount.CAPABILITY_CALL_PROVIDER : PhoneAccount.CAPABILITY_SELF_MANAGED)
                .addSupportedUriScheme(PhoneAccount.SCHEME_SIP).build());
    }

    private static PhoneAccountHandle handle(Context context, boolean inPhoneApp) {
        return new PhoneAccountHandle(service(context), inPhoneApp ? "phone" : "own");
    }

    private static ComponentName service(Context context) {
        return new ComponentName(context.getPackageName(), "app.auracall.CallService");
    }

    private static TelecomManager telecom(Context context) {
        return context.getSystemService(TelecomManager.class);
    }
}
