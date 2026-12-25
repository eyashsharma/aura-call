package app.auracall.engine;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.os.PowerManager;
import app.auracall.core.AlarmPlan;
import app.auracall.core.RingOrder;
import app.auracall.core.WebSocket;
import java.io.IOException;
import java.time.ZonedDateTime;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Listens on this phone's ring address, at the free public server ntfy.sh or at
 * a relay of the person's own. The address is secret, and a message can only
 * ring this phone, add an alarm or bring an answer from the main chat. See
 * RingOrder.
 */
final class Link {
    /** The server says something every 45 seconds, so a longer silence means that the connection is dead. */
    private static final int SILENCE = 100 * 1000;
    private static final int LONGEST_PAUSE = 60 * 1000;
    /** A call that arrives later than this no longer makes sense. */
    static final long LATE_SECONDS = 180;

    private final Context context;
    private final Store store;
    private final PowerManager.WakeLock wakeLock;
    private final ConnectivityManager networks;
    private final ConnectivityManager.NetworkCallback onNetwork = new ConnectivityManager.NetworkCallback() {
        @Override
        public void onAvailable(Network network) {
            // The old connection belonged to the old network.
            restart();
            Contact.get(context).start();
        }
    };
    private final Object pause = new Object();
    /** Something changed, so the next try is not to wait. */
    private boolean hurried;
    private volatile boolean closed;
    private volatile boolean connected;
    private volatile long lastSign;
    private volatile String problem = "";
    private volatile WebSocket connection;

    Link(Context context) {
        this.context = context;
        store = new Store(context);
        wakeLock = context.getSystemService(PowerManager.class)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "auracall:message");
        wakeLock.setReferenceCounted(false);
        networks = context.getSystemService(ConnectivityManager.class);
        networks.registerDefaultNetworkCallback(onNetwork);
        Thread thread = new Thread("link") {
            @Override
            public void run() {
                listen();
            }
        };
        thread.setDaemon(true);
        thread.start();
    }

    boolean isConnected() {
        return connected;
    }

    /** Why there is no connection, or an empty string. */
    String problem() {
        return connected ? "" : problem;
    }

    /** Drops a connection that has gone quiet, so that a new one is made. */
    void check() {
        if (System.currentTimeMillis() - lastSign > SILENCE) restart();
    }

    void restart() {
        final WebSocket current = connection;
        if (current != null) {
            new Thread("link-drop") {
                @Override
                public void run() {
                    current.close();
                }
            }.start();
        }
        hurry();
    }

    void close() {
        closed = true;
        networks.unregisterNetworkCallback(onNetwork);
        restart();
    }

    private void hurry() {
        synchronized (pause) {
            hurried = true;
            pause.notifyAll();
        }
    }

    private void listen() {
        int wait = 1000;
        while (!closed) {
            long begin = System.currentTimeMillis();
            try {
                read();
                problem = "The server ended the connection.";
            } catch (java.net.UnknownHostException nowhere) {
                problem = "No server was found there.";
            } catch (IOException dropped) {
                String why = String.valueOf(dropped.getMessage());
                problem = why.startsWith("HTTP ") ? "The server refuses this phone: " + why : "No connection to the server.";
            } catch (RuntimeException unexpected) {
                Brain.LOG.add("Link error: " + unexpected);
            }
            connected = false;
            if (closed) return;
            if (!Phone.isOnline(context)) problem = "This phone is offline.";
            wait = System.currentTimeMillis() - begin > SILENCE ? 1000 : Math.min(wait * 2, LONGEST_PAUSE);
            synchronized (pause) {
                try {
                    if (!hurried) pause.wait(wait);
                    if (hurried) wait = 1000;
                    hurried = false;
                } catch (InterruptedException stop) {
                    return;
                }
            }
        }
    }

    private void read() throws IOException {
        String topic = store.topic();
        String since = store.lastMessage();
        if (since.isEmpty()) {
            // Only what is sent from now on counts, also when this first connection drops.
            since = String.valueOf(System.currentTimeMillis() / 1000);
            store.setLastMessage(since);
        }
        WebSocket server = new WebSocket(store.ringAddress() + "/ws?since=" + since, SILENCE);
        connection = server;
        try {
            server.open();
            lastSign = System.currentTimeMillis();
            connected = true;
            for (String line; !closed && (line = server.read()) != null; ) {
                wakeLock.acquire(30000);
                lastSign = System.currentTimeMillis();
                if (!topic.equals(store.topic())) return; // The address is a new one.
                if (!line.isEmpty()) message(line);
            }
        } finally {
            connection = null;
            server.close();
        }
    }

    private void message(String line) {
        try {
            JSONObject json = new JSONObject(line);
            if (!json.optString("event").equals("message")) return;
            store.setLastMessage(json.getString("id"));
            RingOrder order = RingOrder.read(json.optString("message"), ZonedDateTime.now());
            if (order == null) {
                Brain.LOG.add("A message arrived that is not a call, an alarm or an answer. Ignored.");
                return;
            }
            if (order.answer != null) {
                Contact.get(context).answered(order.answer);
                return;
            }
            if (order.alarm != null) {
                AlarmPlan plan = Alarms.save(context, order.alarm);
                Brain.LOG.add("Alarm set from outside");
                Notices.notice(context, plan.wakes() ? "Wake-up call added" : plan.kind.equals(AlarmPlan.CALL) ? "Call added" : "Alarm added",
                        plan.when() + (plan.label.isEmpty() ? "" : ": " + plan.label));
                return;
            }
            if (System.currentTimeMillis() / 1000 - json.optLong("time") > LATE_SECONDS) {
                Contact.get(context).calledTooLate(json.optLong("time") * 1000, "");
                Brain.LOG.add("A call arrived too late to ring");
                Notices.missed(context, "A call came while the phone was offline.");
                return;
            }
            Brain.LOG.add("Call from outside");
            Contact.get(context).called(json.optLong("time") * 1000, "");
            RingWorker.ring(context, order.say);
        } catch (JSONException notJson) {
            // Not a line we understand.
        } catch (IllegalArgumentException full) {
            Brain.LOG.add("Alarm from outside refused: " + full.getMessage());
        }
    }
}
