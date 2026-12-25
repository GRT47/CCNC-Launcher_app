package com.btbridge.headunit;

import android.Manifest;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothServerSocket;
import android.bluetooth.BluetoothSocket;
import android.content.Context;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.UUID;

/**
 * Lightweight Classic Bluetooth RFCOMM/SPP server hosted inside AutoConnectService.
 * Accepts destination payloads from already-bonded devices (e.g. S23+ BtDestSender companion app),
 * replies "OK\n", and launches Naver Map inside ExternalAppActivity at the target coordinates or query.
 */
public final class DestReceiverServer {
    private static final String TAG = "BtHeadunitDestRx";
    public static final String SERVICE_NAME = "BtHeadunitDestBridge";
    public static final UUID BRIDGE_UUID = UUID.fromString("b7b21d6e-4c1a-4f3b-9e8a-7f3a2c1d0001");
    private static final int MAX_LINE_BYTES = 4096;

    private final Context mAppCtx;
    private final Handler mMain = new Handler(Looper.getMainLooper());
    private volatile boolean mRunning = false;
    private volatile BluetoothServerSocket mServerSocket;
    private Thread mAcceptThread;

    public DestReceiverServer(Context ctx) {
        mAppCtx = ctx.getApplicationContext();
    }

    public synchronized void start(BluetoothAdapter adapter) {
        if (!HeadunitPrefs.isDestReceiverEnabled(mAppCtx)) {
            stop();
            return;
        }
        if (mRunning) return;
        if (adapter == null || !adapter.isEnabled()) return;
        if (mAppCtx.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            Log.w(TAG, "BLUETOOTH_CONNECT missing; cannot start RFCOMM listener");
            return;
        }
        mRunning = true;
        final BluetoothAdapter bt = adapter;
        mAcceptThread = new Thread(() -> acceptLoop(bt), "BtDestReceiver");
        mAcceptThread.setDaemon(true);
        mAcceptThread.start();
    }

    public synchronized void stop() {
        mRunning = false;
        BluetoothServerSocket ss = mServerSocket;
        mServerSocket = null;
        if (ss != null) {
            try { ss.close(); } catch (Throwable ignored) {}
        }
        Thread t = mAcceptThread;
        mAcceptThread = null;
        if (t != null) t.interrupt();
    }

    private void acceptLoop(BluetoothAdapter adapter) {
        Log.i(TAG, "Starting RFCOMM server UUID=" + BRIDGE_UUID);
        try {
            BluetoothServerSocket ss = adapter.listenUsingRfcommWithServiceRecord(SERVICE_NAME, BRIDGE_UUID);
            mServerSocket = ss;
            while (mRunning) {
                BluetoothSocket sock;
                try {
                    sock = ss.accept();
                } catch (Throwable t) {
                    if (mRunning) Log.w(TAG, "accept ended: " + t.getMessage());
                    break;
                }
                handleClient(sock);
            }
        } catch (Throwable t) {
            if (mRunning) Log.w(TAG, "RFCOMM listen failed: " + t.getMessage());
        } finally {
            synchronized (this) {
                BluetoothServerSocket ss = mServerSocket;
                mServerSocket = null;
                if (ss != null) {
                    try { ss.close(); } catch (Throwable ignored) {}
                }
                mRunning = false;
            }
            Log.i(TAG, "RFCOMM server stopped");
        }
    }

    private void handleClient(BluetoothSocket sock) {
        if (sock == null) return;
        try {
            BluetoothDevice remote = sock.getRemoteDevice();
            String remoteName = "BT";
            if (remote != null) {
                try {
                    if (remote.getBondState() != BluetoothDevice.BOND_BONDED) {
                        Log.w(TAG, "Rejected unbonded device: " + remote.getAddress());
                        writeLine(sock, "ERR:UNBONDED\n");
                        return;
                    }
                    String n = remote.getName();
                    if (n != null && !n.trim().isEmpty()) remoteName = n.trim();
                } catch (SecurityException se) {
                    Log.w(TAG, "Bond check failed: " + se.getMessage());
                    return;
                }
            }

            BufferedReader br = new BufferedReader(
                    new InputStreamReader(sock.getInputStream(), StandardCharsets.UTF_8), MAX_LINE_BYTES);
            StringBuilder sb = new StringBuilder();
            int ch;
            long deadline = System.currentTimeMillis() + 5000L;
            while (System.currentTimeMillis() < deadline && sb.length() < MAX_LINE_BYTES) {
                ch = br.read();
                if (ch == -1 || ch == '\n') break;
                if (ch != '\r') sb.append((char) ch);
            }
            String raw = sb.toString().trim();
            if (raw.isEmpty()) {
                writeLine(sock, "ERR:EMPTY\n");
                return;
            }

            JSONObject obj = new JSONObject(raw);
            String name = obj.optString("name", "").trim();
            String query = obj.optString("query", "").trim();
            boolean hasLatLng = obj.has("lat") && obj.has("lng") && !obj.isNull("lat") && !obj.isNull("lng");
            double lat = hasLatLng ? obj.optDouble("lat", Double.NaN) : Double.NaN;
            double lng = hasLatLng ? obj.optDouble("lng", Double.NaN) : Double.NaN;
            boolean validCoords = !Double.isNaN(lat) && !Double.isNaN(lng)
                    && lat >= -90.0 && lat <= 90.0 && lng >= -180.0 && lng <= 180.0;

            if (!validCoords && query.isEmpty() && name.isEmpty()) {
                writeLine(sock, "ERR:NO_DEST\n");
                return;
            }

            String label = !name.isEmpty() ? name : (!query.isEmpty() ? query : String.format(Locale.US, "%.5f, %.5f", lat, lng));
            String uri;
            if (validCoords) {
                uri = "nmap://navigation?dlat=" + String.format(Locale.US, "%.6f", lat)
                        + "&dlng=" + String.format(Locale.US, "%.6f", lng)
                        + "&dname=" + Uri.encode(label)
                        + "&appname=" + mAppCtx.getPackageName();
            } else {
                String q = !query.isEmpty() ? query : name;
                uri = "nmap://search?query=" + Uri.encode(q)
                        + "&appname=" + mAppCtx.getPackageName();
            }

            Log.i(TAG, "Received destination from " + remoteName + ": " + label + " -> " + uri);
            writeLine(sock, "OK\n");

            final String finalLabel = label;
            final String finalUri = uri;
            final boolean autoStart = validCoords && HeadunitPrefs.isDestAutoStartEnabled(mAppCtx);
            CcncSearchStore.addRecent(mAppCtx, new CcncSearchStore.PlaceItem(
                    "", finalLabel, query.equals(finalLabel) ? "" : query, "BT 전송", "",
                    validCoords ? lat : 0.0, validCoords ? lng : 0.0, System.currentTimeMillis()));
            mMain.post(() -> {
                Toast.makeText(mAppCtx, "목적지 수신: " + finalLabel, Toast.LENGTH_SHORT).show();
                ExternalAppActivity.launchDestination(mAppCtx, finalUri, autoStart);
            });
        } catch (Throwable t) {
            Log.w(TAG, "handleClient error: " + t.getMessage());
            try { writeLine(sock, "ERR:PARSE\n"); } catch (Throwable ignored) {}
        } finally {
            try { sock.close(); } catch (Throwable ignored) {}
        }
    }

    private static void writeLine(BluetoothSocket sock, String line) {
        try {
            OutputStream os = sock.getOutputStream();
            os.write(line.getBytes(StandardCharsets.UTF_8));
            os.flush();
        } catch (Throwable ignored) {}
    }
}
