package app.auracall;

import android.telecom.Connection;
import android.telecom.ConnectionRequest;
import android.telecom.ConnectionService;
import android.telecom.PhoneAccountHandle;

/** Android asks here for the call that it was told about. */
public final class CallService extends ConnectionService {
    @Override
    public Connection onCreateIncomingConnection(PhoneAccountHandle account, ConnectionRequest request) {
        Connection call = Shell.engine(this).connection(this);
        return call == null ? Connection.createCanceledConnection() : call;
    }

    @Override
    public void onCreateIncomingConnectionFailed(PhoneAccountHandle account, ConnectionRequest request) {
        Shell.engine(this).onNoConnection(this);
    }
}
