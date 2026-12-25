package com.btbridge.headunit;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Foreground service that automatically detects/pages previously paired Bluetooth devices
 * and initiates A2DP Sink + AVRCP Controller + HFP Client connection when none is connected.
 *
 * Uses direct Classic BT paging via RootBtConnect (uid=2000 com.android.shell, BLUETOOTH_PRIVILEGED)
 * because normal Android phones only respond to page scan (not inquiry scan) when screen is off.
 */
public class AutoConnectService extends Service {
    private static final String TAG = "BtHeadunitAutoConn";
    private static final String CHANNEL_ID = "bt_headunit_auto";
    private static final int NOTIF_ID = 1001;

    public static final String PREFS_NAME = "bt_headunit_prefs";
    public static final String KEY_AUTO_ENABLED = "auto_connect_enabled";
    public static final String KEY_DISABLED_MACS = "disabled_auto_macs";

    public static final String ACTION_CONNECT_NOW = "com.btbridge.headunit.ACTION_CONNECT_NOW";
    public static final String ACTION_PAUSE_FOR_MS = "com.btbridge.headunit.ACTION_PAUSE_FOR_MS";
    public static final String ACTION_REFRESH = "com.btbridge.headunit.ACTION_REFRESH";
    public static final String ACTION_STATUS_CHANGED = "com.btbridge.headunit.ACTION_STATUS_CHANGED";

    public static final String EXTRA_MAC = "mac";
    public static final String EXTRA_DURATION_MS = "duration_ms";
    public static final String EXTRA_STATUS = "status";

    private static final long[] BACKOFF_MS = {8000L, 12000L, 15000L, 20000L};
    private static final long POWER_OFF_DELAY_MS = 10_000L;
    private static final String ACTION_USB_STATE = "android.hardware.usb.action.USB_STATE";

    private static volatile String sLastStatus = "대기 중";

    private final Handler mMain = new Handler(Looper.getMainLooper());
    private final ExecutorService mExec = Executors.newSingleThreadExecutor();
    private final Set<String> mConnectedMacs = new HashSet<>();

    private BluetoothAdapter mAdapter;
    private DestReceiverServer mDestServer;
    private String mApkPath;
    private int mAttemptIdx = 0;
    private long mPausedUntilElapsed = 0L;
    private boolean mRunningTick = false;
    private boolean mReceiverRegistered = false;
    private boolean mPowerReceiverRegistered = false;
    private boolean mLastPowerOrUsb = false;
    private boolean mScreenOffPending = false;

    private final Runnable mLoopRunnable = this::runAutoConnectTick;
    private final Runnable mScreenOffRunnable = this::turnScreenOffIfStillDisconnected;

    private final BroadcastReceiver mPowerReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null || intent.getAction() == null) return;
            handlePowerOrUsbEvent(intent);
        }
    };

    private final BroadcastReceiver mBtReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null || intent.getAction() == null) return;
            String action = intent.getAction();
            if (BluetoothAdapter.ACTION_STATE_CHANGED.equals(action)) {
                int st = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR);
                Log.i(TAG, "BT state changed: " + st);
                if (st == BluetoothAdapter.STATE_ON) {
                    mConnectedMacs.clear();
                    mAttemptIdx = 0;
                    if (mDestServer != null) mDestServer.start(mAdapter);
                    scheduleNext(2000L, "블루투스 켜짐 · 자동 연결 준비 중");
                } else if (st == BluetoothAdapter.STATE_OFF || st == BluetoothAdapter.STATE_TURNING_OFF) {
                    mConnectedMacs.clear();
                    if (mDestServer != null) mDestServer.stop();
                    mMain.removeCallbacks(mLoopRunnable);
                    publishStatus("블루투스 꺼짐");
                }
            } else if (BluetoothDevice.ACTION_ACL_CONNECTED.equals(action)) {
                BluetoothDevice dev = extractDevice(intent);
                if (dev != null) {
                    String mac = dev.getAddress();
                    String name = safeName(dev);
                    mConnectedMacs.add(mac);
                    mAttemptIdx = 0;
                    mMain.removeCallbacks(mLoopRunnable);
                    Log.i(TAG, "ACL connected: " + name + " (" + mac + ")");
                    publishStatus("연결됨: " + name);
                }
            } else if (BluetoothDevice.ACTION_ACL_DISCONNECTED.equals(action)) {
                BluetoothDevice dev = extractDevice(intent);
                if (dev != null) {
                    String mac = dev.getAddress();
                    String name = safeName(dev);
                    mConnectedMacs.remove(mac);
                    Log.i(TAG, "ACL disconnected: " + name + " (" + mac + ")");
                }
                if (mConnectedMacs.isEmpty() && isAutoEnabled(context)) {
                    mAttemptIdx = 0;
                    scheduleNext(4000L, "연결 끊김 · 재연결 대기 중");
                }
            } else if (BluetoothDevice.ACTION_FOUND.equals(action)) {
                BluetoothDevice dev = extractDevice(intent);
                if (dev != null && isAutoEnabled(context) && isTargetDevice(context, dev) && mConnectedMacs.isEmpty()) {
                    Log.i(TAG, "Nearby bonded device discovered: " + safeName(dev) + " (" + dev.getAddress() + ")");
                    try {
                        if (mAdapter != null && checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED) {
                            mAdapter.cancelDiscovery();
                        }
                    } catch (Throwable ignored) {}
                    connectSpecificNow(dev.getAddress(), safeName(dev));
                }
            }
        }
    };

    public static String getLastStatus() {
        return sLastStatus;
    }

    public static boolean isAutoEnabled(Context ctx) {
        return ctx.getSharedPreferences(PREFS_NAME, MODE_PRIVATE).getBoolean(KEY_AUTO_ENABLED, true);
    }

    public static void setAutoEnabled(Context ctx, boolean enabled) {
        ctx.getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .edit().putBoolean(KEY_AUTO_ENABLED, enabled).apply();
        Intent i = new Intent(ctx, AutoConnectService.class);
        i.setAction(ACTION_REFRESH);
        try {
            ctx.startForegroundService(i);
        } catch (Throwable ignored) {}
    }

    public static boolean isMacEnabled(Context ctx, String mac) {
        Set<String> disabled = ctx.getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .getStringSet(KEY_DISABLED_MACS, null);
        return disabled == null || !disabled.contains(mac.toUpperCase());
    }

    public static void toggleMacEnabled(Context ctx, String mac) {
        SharedPreferences sp = ctx.getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        Set<String> cur = new HashSet<>();
        Set<String> existing = sp.getStringSet(KEY_DISABLED_MACS, null);
        if (existing != null) cur.addAll(existing);
        String key = mac.toUpperCase();
        if (cur.contains(key)) cur.remove(key);
        else cur.add(key);
        sp.edit().putStringSet(KEY_DISABLED_MACS, cur).apply();
        notifyRefresh(ctx);
    }

    public static void ensureStarted(Context ctx) {
        Intent i = new Intent(ctx, AutoConnectService.class);
        i.setAction(ACTION_REFRESH);
        try {
            ctx.startForegroundService(i);
        } catch (Throwable t) {
            Log.w(TAG, "Cannot start AutoConnectService: " + t.getMessage());
        }
    }

    public static void connectNow(Context ctx, String macOrNull) {
        Intent i = new Intent(ctx, AutoConnectService.class);
        i.setAction(ACTION_CONNECT_NOW);
        if (macOrNull != null && !macOrNull.isEmpty()) {
            i.putExtra(EXTRA_MAC, macOrNull);
        }
        try {
            ctx.startForegroundService(i);
        } catch (Throwable t) {
            Log.w(TAG, "connectNow failed: " + t.getMessage());
        }
    }

    public static void pauseFor(Context ctx, long durationMs) {
        Intent i = new Intent(ctx, AutoConnectService.class);
        i.setAction(ACTION_PAUSE_FOR_MS);
        i.putExtra(EXTRA_DURATION_MS, durationMs);
        try {
            ctx.startForegroundService(i);
        } catch (Throwable ignored) {}
    }

    public static void notifyRefresh(Context ctx) {
        Intent i = new Intent(ctx, AutoConnectService.class);
        i.setAction(ACTION_REFRESH);
        try {
            ctx.startForegroundService(i);
        } catch (Throwable ignored) {}
    }

    @Override
    public void onCreate() {
        super.onCreate();
        BluetoothManager bm = getSystemService(BluetoothManager.class);
        mAdapter = bm != null ? bm.getAdapter() : null;
        mApkPath = getApplicationInfo().sourceDir;
        mDestServer = new DestReceiverServer(this);
        mDestServer.start(mAdapter);

        createNotificationChannel();
        startForeground(NOTIF_ID, buildNotification(sLastStatus));

        IntentFilter f = new IntentFilter();
        f.addAction(BluetoothAdapter.ACTION_STATE_CHANGED);
        f.addAction(BluetoothDevice.ACTION_ACL_CONNECTED);
        f.addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED);
        f.addAction(BluetoothDevice.ACTION_FOUND);
        registerReceiver(mBtReceiver, f);
        mReceiverRegistered = true;

        mLastPowerOrUsb = isPowerOrUsbConnected(this);
        IntentFilter pf = new IntentFilter();
        pf.addAction(Intent.ACTION_BATTERY_CHANGED);
        pf.addAction(Intent.ACTION_POWER_CONNECTED);
        pf.addAction(Intent.ACTION_POWER_DISCONNECTED);
        pf.addAction(ACTION_USB_STATE);
        registerReceiver(mPowerReceiver, pf);
        mPowerReceiverRegistered = true;

        Log.i(TAG, "AutoConnectService started (apk=" + mApkPath + ", powerOrUsb=" + mLastPowerOrUsb + ")");
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : ACTION_REFRESH;
        if (ACTION_PAUSE_FOR_MS.equals(action)) {
            long ms = intent.getLongExtra(EXTRA_DURATION_MS, 10000L);
            mPausedUntilElapsed = SystemClock.elapsedRealtime() + ms;
            mMain.removeCallbacks(mLoopRunnable);
            publishStatus("코덱 전환 중 · 자동 연결 잠시 대기");
            if (isAutoEnabled(this)) {
                mMain.postDelayed(mLoopRunnable, ms + 500L);
            }
            return START_STICKY;
        }
        if (ACTION_CONNECT_NOW.equals(action)) {
            String mac = intent.getStringExtra(EXTRA_MAC);
            mAttemptIdx = 0;
            if (mac != null && !mac.isEmpty()) {
                connectSpecificNow(mac, mac);
            } else {
                scheduleNext(200L, "수동 연결 시도 중...");
            }
            return START_STICKY;
        }

        // ACTION_REFRESH or default sticky restart
        if (!HeadunitPrefs.isAutoScreenOffEnabled(this) && mScreenOffPending) {
            mMain.removeCallbacks(mScreenOffRunnable);
            mScreenOffPending = false;
        }
        if (mDestServer != null) {
            if (HeadunitPrefs.isDestReceiverEnabled(this) && mAdapter != null && mAdapter.isEnabled()) {
                mDestServer.start(mAdapter);
            } else {
                mDestServer.stop();
            }
        }
        if (!isAutoEnabled(this)) {
            mMain.removeCallbacks(mLoopRunnable);
            publishStatus("자동 연결 OFF");
        } else if (mAdapter == null || !mAdapter.isEnabled()) {
            mMain.removeCallbacks(mLoopRunnable);
            publishStatus("블루투스 꺼짐");
        } else if (!mConnectedMacs.isEmpty() || DeviceStatusProbe.findHfpPhoneAccount(this) != null) {
            mMain.removeCallbacks(mLoopRunnable);
            publishStatus("연결됨 (자동 연결 대기 중지)");
        } else {
            scheduleNext(1500L, "자동 연결 대기 중");
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        mMain.removeCallbacks(mLoopRunnable);
        mMain.removeCallbacks(mScreenOffRunnable);
        mScreenOffPending = false;
        if (mDestServer != null) {
            mDestServer.stop();
            mDestServer = null;
        }
        if (mPowerReceiverRegistered) {
            try { unregisterReceiver(mPowerReceiver); } catch (Throwable ignored) {}
            mPowerReceiverRegistered = false;
        }
        if (mReceiverRegistered) {
            try { unregisterReceiver(mBtReceiver); } catch (Throwable ignored) {}
            mReceiverRegistered = false;
        }
        mExec.shutdownNow();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private boolean isPowerOrUsbConnected(Context ctx) {
        try {
            Intent bat = ctx.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (bat != null && bat.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0) {
                return true;
            }
        } catch (Throwable ignored) {}
        try {
            Intent usb = ctx.registerReceiver(null, new IntentFilter(ACTION_USB_STATE));
            if (usb != null && (usb.getBooleanExtra("connected", false)
                    || usb.getBooleanExtra("configured", false)
                    || usb.getBooleanExtra("host_connected", false))) {
                return true;
            }
        } catch (Throwable ignored) {}
        return false;
    }

    private void handlePowerOrUsbEvent(Intent intent) {
        String action = intent.getAction();
        boolean connected = isPowerOrUsbConnected(this);
        if (Intent.ACTION_POWER_CONNECTED.equals(action)) {
            connected = true;
        } else if (ACTION_USB_STATE.equals(action)
                && (intent.getBooleanExtra("connected", false)
                || intent.getBooleanExtra("configured", false)
                || intent.getBooleanExtra("host_connected", false))) {
            connected = true;
        }

        if (connected) {
            if (mScreenOffPending) {
                mMain.removeCallbacks(mScreenOffRunnable);
                mScreenOffPending = false;
                Log.i(TAG, "Power/USB reconnected — cancelled 10s screen-off timer");
                Toast.makeText(this, "전원/USB 재연결 · 화면 끄기 취소", Toast.LENGTH_SHORT).show();
            }
            mLastPowerOrUsb = true;
            return;
        }

        boolean wasConnected = mLastPowerOrUsb;
        mLastPowerOrUsb = false;
        if (!wasConnected && !Intent.ACTION_POWER_DISCONNECTED.equals(action)) {
            return;
        }
        if (!HeadunitPrefs.isAutoScreenOffEnabled(this) || mScreenOffPending) {
            return;
        }
        PowerManager pm = getSystemService(PowerManager.class);
        if (pm != null && !pm.isInteractive()) {
            return;
        }
        mScreenOffPending = true;
        mMain.removeCallbacks(mScreenOffRunnable);
        mMain.postDelayed(mScreenOffRunnable, POWER_OFF_DELAY_MS);
        Log.i(TAG, "Power/USB disconnected (" + action + ") — turning screen off in 10s");
        Toast.makeText(this, "전원/USB 연결 끊김 · 10초 후 화면 꺼짐", Toast.LENGTH_SHORT).show();
    }

    private void turnScreenOffIfStillDisconnected() {
        mScreenOffPending = false;
        if (!HeadunitPrefs.isAutoScreenOffEnabled(this)) return;
        if (isPowerOrUsbConnected(this)) {
            mLastPowerOrUsb = true;
            Log.i(TAG, "Screen-off skipped: power/USB already reconnected");
            return;
        }
        PowerManager pm = getSystemService(PowerManager.class);
        if (pm != null && !pm.isInteractive()) return;
        Log.i(TAG, "Power/USB still disconnected after 10s — putting screen to sleep (KEYCODE_SLEEP)");
        mExec.execute(() -> {
            try {
                new ProcessBuilder("su", "-c", "input keyevent 223")
                        .redirectErrorStream(true).start().waitFor();
            } catch (Throwable t) {
                Log.w(TAG, "KEYCODE_SLEEP failed: " + t.getMessage());
            }
        });
    }

    private void scheduleNext(long delayMs, String status) {
        mMain.removeCallbacks(mLoopRunnable);
        if (status != null) publishStatus(status);
        mMain.postDelayed(mLoopRunnable, delayMs);
    }

    private void runAutoConnectTick() {
        if (mRunningTick) return;
        if (!isAutoEnabled(this)) {
            publishStatus("자동 연결 OFF");
            return;
        }
        long now = SystemClock.elapsedRealtime();
        if (now < mPausedUntilElapsed) {
            mMain.postDelayed(mLoopRunnable, (mPausedUntilElapsed - now) + 300L);
            return;
        }
        if (mAdapter == null || !mAdapter.isEnabled()) {
            publishStatus("블루투스 꺼짐");
            return;
        }
        if (DeviceStatusProbe.findHfpPhoneAccount(this) != null) {
            publishStatus("연결됨 (HFP 활성)");
            return;
        }

        List<BluetoothDevice> targets = getTargetDevices();
        if (targets.isEmpty()) {
            publishStatus("자동 연결 대상 페어링 기기 없음");
            return;
        }

        mRunningTick = true;
        mExec.execute(() -> {
            boolean anyConnected = false;
            String lastTried = "";
            String lastResult = "";
            try {
                for (BluetoothDevice dev : targets) {
                    String mac = dev.getAddress();
                    String name = safeName(dev);
                    String stOut = runRootBt("state", mac);
                    if (isAclConnectedState(stOut)) {
                        mConnectedMacs.add(mac);
                        anyConnected = true;
                        publishStatus("연결됨: " + name);
                        break;
                    }
                    lastTried = name;
                    publishStatus("근처 기기 연결 시도 중: " + name);
                    String ret = runRootBt("connect", mac);
                    lastResult = ret.trim();
                    Log.i(TAG, "Auto-connect " + name + " (" + mac + ") -> " + lastResult);

                    // Give remote phone a short window to accept ACL/profile connection
                    try { Thread.sleep(3500L); } catch (InterruptedException ignored) {}
                    String postSt = runRootBt("state", mac);
                    if (isAclConnectedState(postSt) || mConnectedMacs.contains(mac)
                            || DeviceStatusProbe.findHfpPhoneAccount(AutoConnectService.this) != null) {
                        mConnectedMacs.add(mac);
                        anyConnected = true;
                        publishStatus("연결됨: " + name);
                        break;
                    }
                }
            } finally {
                mRunningTick = false;
            }

            if (anyConnected) {
                mAttemptIdx = 0;
                return;
            }

            long wait = BACKOFF_MS[Math.min(mAttemptIdx, BACKOFF_MS.length - 1)];
            mAttemptIdx++;
            String msg = lastTried.isEmpty()
                    ? "자동 연결 대기 중"
                    : "대기 중 (" + lastTried + " 감지 안 됨 · " + (wait / 1000L) + "초 후 재시도)";
            if (lastResult.startsWith("ERR:")) {
                msg = "오류: " + lastResult + " · " + (wait / 1000L) + "초 후 재시도";
            }
            scheduleNext(wait, msg);
        });
    }

    private void connectSpecificNow(String mac, String displayName) {
        if (mAdapter == null || !mAdapter.isEnabled()) {
            publishStatus("블루투스 꺼짐");
            return;
        }
        publishStatus("연결 시도 중: " + displayName);
        mExec.execute(() -> {
            String ret = runRootBt("connect", mac);
            Log.i(TAG, "Manual connect " + mac + " -> " + ret.trim());
            try { Thread.sleep(3000L); } catch (InterruptedException ignored) {}
            String st = runRootBt("state", mac);
            if (isAclConnectedState(st) || mConnectedMacs.contains(mac)) {
                mConnectedMacs.add(mac);
                mAttemptIdx = 0;
                publishStatus("연결됨: " + displayName);
            } else if (ret.startsWith("ERR:")) {
                publishStatus("연결 오류: " + ret.trim());
            } else if (isAutoEnabled(AutoConnectService.this)) {
                scheduleNext(BACKOFF_MS[0], "대기 중 (" + displayName + " 미응답 · 재시도 예정)");
            } else {
                publishStatus("연결되지 않음: " + displayName);
            }
        });
    }

    private List<BluetoothDevice> getTargetDevices() {
        List<BluetoothDevice> out = new ArrayList<>();
        if (mAdapter == null) return out;
        if (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            return out;
        }
        try {
            Set<BluetoothDevice> bonded = mAdapter.getBondedDevices();
            if (bonded != null) {
                for (BluetoothDevice d : bonded) {
                    if (isTargetDevice(this, d)) out.add(d);
                }
            }
        } catch (SecurityException ignored) {}
        return out;
    }

    private boolean isTargetDevice(Context ctx, BluetoothDevice d) {
        if (d == null || d.getAddress() == null) return false;
        return isMacEnabled(ctx, d.getAddress());
    }

    private boolean isAclConnectedState(String output) {
        if (output == null || !output.startsWith("OK:state=")) return false;
        try {
            int val = Integer.parseInt(output.substring("OK:state=".length()).trim());
            // IBluetooth.getConnectionState bitmask: bit 0 = CONNECTION_STATE_CONNECTED (1), bit 1 = ENCRYPTED_BREDR (2), bit 2 = ENCRYPTED_LE (4)
            return (val & 1) != 0;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    @SuppressWarnings("deprecation")
    private BluetoothDevice extractDevice(Intent intent) {
        if (Build.VERSION.SDK_INT >= 33) {
            return intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice.class);
        }
        return intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
    }

    private String safeName(BluetoothDevice d) {
        try {
            String n = d.getName();
            return (n != null && !n.trim().isEmpty()) ? n : d.getAddress();
        } catch (SecurityException e) {
            return d.getAddress();
        }
    }

    private String runRootBt(String op, String mac) {
        try {
            String cmd = "CLASSPATH=" + mApkPath + " /system/bin/app_process /system/bin com.btbridge.headunit.RootBtConnect " + op + " " + mac;
            Process p = new ProcessBuilder("su", "2000", "-c", cmd).redirectErrorStream(true).start();
            StringBuilder sb = new StringBuilder();
            try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                String line;
                while ((line = br.readLine()) != null) {
                    sb.append(line).append('\n');
                }
            }
            p.waitFor();
            return sb.toString().trim();
        } catch (Throwable t) {
            return "ERR:" + t.getMessage();
        }
    }

    private void publishStatus(String status) {
        sLastStatus = status;
        mMain.post(() -> {
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) {
                nm.notify(NOTIF_ID, buildNotification(status));
            }
            Intent b = new Intent(ACTION_STATUS_CHANGED);
            b.setPackage(getPackageName());
            b.putExtra(EXTRA_STATUS, status);
            sendBroadcast(b);
        });
    }

    private void createNotificationChannel() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm == null) return;
        NotificationChannel ch = new NotificationChannel(
                CHANNEL_ID, "블루투스 자동 연결", NotificationManager.IMPORTANCE_LOW);
        ch.setDescription("페어링된 메인폰이 근처에서 감지되면 자동으로 연결을 시도합니다.");
        nm.createNotificationChannel(ch);
    }

    private Notification buildNotification(String status) {
        PendingIntent pi = PendingIntent.getActivity(
                this, 0,
                new Intent(this, MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_launcher)
                .setContentTitle("BT 헤드유닛 자동 연결")
                .setContentText(status)
                .setContentIntent(pi)
                .setOngoing(true)
                .build();
    }
}
