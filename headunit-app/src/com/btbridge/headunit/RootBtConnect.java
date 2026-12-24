package com.btbridge.headunit;

import android.content.AttributionSource;
import android.content.Context;
import android.os.IBinder;
import android.os.Looper;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;

/**
 * Minimal CLI helper invoked as uid=2000 (com.android.shell, which holds BLUETOOTH_PRIVILEGED)
 * via app_process to call Android 16's real IBluetooth.connectAllEnabledProfiles / getConnectionState.
 *
 * Usage:
 *   app_process /system/bin com.btbridge.headunit.RootBtConnect <connect|disconnect|state> <MAC>
 */
public final class RootBtConnect {
    private static final String SHELL_PKG = "com.android.shell";
    private static final int SHELL_UID = 2000;

    private RootBtConnect() {}

    @SuppressWarnings("deprecation")
    public static void main(String[] args) {
        int exitCode = 1;
        try {
            if (args.length < 2) {
                System.out.println("ERR:usage <connect|disconnect|state> <MAC>");
                System.exit(2);
            }
            String cmd = args[0];
            String mac = args[1].trim().toUpperCase();

            if (Looper.getMainLooper() == null) {
                Looper.prepareMainLooper();
            }

            // Obtain IBluetoothManager from ServiceManager
            Class<?> smCls = Class.forName("android.os.ServiceManager");
            Method getService = smCls.getMethod("getService", String.class);
            IBinder mgrBinder = (IBinder) getService.invoke(null, "bluetooth_manager");
            if (mgrBinder == null) {
                System.out.println("ERR:bluetooth_manager binder null");
                System.exit(3);
            }

            Class<?> mgrInterfaceCls = Class.forName("android.bluetooth.IBluetoothManager");
            Class<?> mgrStubCls = Class.forName("android.bluetooth.IBluetoothManager$Stub");
            Object btMgr = mgrStubCls.getMethod("asInterface", IBinder.class).invoke(null, mgrBinder);

            AttributionSource attr = new AttributionSource.Builder(SHELL_UID)
                    .setPackageName(SHELL_PKG)
                    .build();

            // Instantiate BluetoothAdapter directly with (IBluetoothManager, Context, AttributionSource)
            Class<?> adapterCls = Class.forName("android.bluetooth.BluetoothAdapter");
            Constructor<?> adapterCtor = adapterCls.getDeclaredConstructor(
                    mgrInterfaceCls, Context.class, AttributionSource.class);
            adapterCtor.setAccessible(true);
            Object adapter = adapterCtor.newInstance(btMgr, null, attr);

            Method getBtSvc = adapterCls.getDeclaredMethod("getBluetoothService");
            getBtSvc.setAccessible(true);
            Object iBt = getBtSvc.invoke(adapter);
            if (iBt == null) {
                System.out.println("ERR:IBluetooth null (BT may be OFF)");
                System.exit(5);
            }

            Class<?> devCls = Class.forName("android.bluetooth.BluetoothDevice");
            Constructor<?> devCtor = devCls.getDeclaredConstructor(String.class);
            devCtor.setAccessible(true);
            Object device = devCtor.newInstance(mac);

            Class<?> iBtCls = iBt.getClass();
            if ("state".equals(cmd)) {
                Method m = findMethod(iBtCls, "getConnectionState", devCls, AttributionSource.class);
                int st = (Integer) m.invoke(iBt, device, attr);
                System.out.println("OK:state=" + st);
                exitCode = 0;
            } else if ("connect".equals(cmd)) {
                Method m = findMethod(iBtCls, "connectAllEnabledProfiles", devCls, AttributionSource.class);
                int ret = (Integer) m.invoke(iBt, device, attr);
                System.out.println("OK:connect=" + ret);
                exitCode = 0;
            } else if ("disconnect".equals(cmd)) {
                Method m = findMethod(iBtCls, "disconnectAllEnabledProfiles", devCls, AttributionSource.class);
                int ret = (Integer) m.invoke(iBt, device, attr);
                System.out.println("OK:disconnect=" + ret);
                exitCode = 0;
            } else {
                System.out.println("ERR:unknown cmd " + cmd);
                exitCode = 2;
            }
        } catch (Throwable t) {
            Throwable root = t.getCause() != null ? t.getCause() : t;
            System.out.println("ERR:" + root.getClass().getSimpleName() + ": " + root.getMessage());
            exitCode = 1;
        }
        System.exit(exitCode);
    }

    private static Method findMethod(Class<?> cls, String name, Class<?>... params) throws NoSuchMethodException {
        try {
            return cls.getMethod(name, params);
        } catch (NoSuchMethodException e) {
            Method m = cls.getDeclaredMethod(name, params);
            m.setAccessible(true);
            return m;
        }
    }
}
