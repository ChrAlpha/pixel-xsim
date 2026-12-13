package android.app;

import android.content.ComponentName;
import android.os.Binder;
import android.os.Bundle;
import android.os.IBinder;
import android.os.IInterface;
import android.os.RemoteException;

/**
 * Compile-only stub for the framework's android.app.IInstrumentationWatcher.
 *
 * At runtime inside app_process on Android 12–18 Beta, ART loads the real framework.jar
 * android.app.IInstrumentationWatcher$Stub, preserving the device's exact Binder transaction codes.
 */
public interface IInstrumentationWatcher extends IInterface {
    void instrumentationStatus(ComponentName name, int resultCode, Bundle results)
            throws RemoteException;

    void instrumentationFinished(ComponentName name, int resultCode, Bundle results)
            throws RemoteException;

    abstract class Stub extends Binder implements IInstrumentationWatcher {
        public Stub() {
            throw new RuntimeException("Stub!");
        }

        public static IInstrumentationWatcher asInterface(IBinder obj) {
            throw new RuntimeException("Stub!");
        }

        @Override
        public IBinder asBinder() {
            throw new RuntimeException("Stub!");
        }
    }
}
