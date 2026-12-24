package com.btbridge.sender;

import android.Manifest;
import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Toast;

import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Headless translucent ACTION_SEND target so sharing from Naver/Kakao/Google/Tmap
 * sends the destination over Bluetooth silently without flashing an Activity UI.
 * Falls back to opening MainActivity only if BT permission or target device setup is missing.
 */
public class ShareReceiverActivity extends Activity {
    private static final ExecutorService EXEC = Executors.newSingleThreadExecutor();
    private final Handler mMain = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Window w = getWindow();
        if (w != null) {
            w.addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                    | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE);
            w.setLayout(0, 0);
            w.setDimAmount(0f);
        }
        disableTransitions();

        Intent intent = getIntent();
        if (intent == null || !Intent.ACTION_SEND.equals(intent.getAction())) {
            finishSilent();
            return;
        }

        String shared = intent.getStringExtra(Intent.EXTRA_TEXT);
        if (shared == null || shared.trim().isEmpty()) {
            shared = intent.getStringExtra(Intent.EXTRA_SUBJECT);
        }
        if (shared == null || shared.trim().isEmpty()) {
            toast("공유된 목적지 정보가 없습니다.", Toast.LENGTH_SHORT);
            finishSilent();
            return;
        }
        final String rawText = shared.trim();

        if (!hasBtPermission()) {
            toast("먼저 블루투스 권한을 허용해 주세요.", Toast.LENGTH_LONG);
            openSetupUi(rawText);
            return;
        }

        BluetoothManager bm = getSystemService(BluetoothManager.class);
        final BluetoothAdapter adapter = bm != null ? bm.getAdapter() : null;
        if (adapter == null || !adapter.isEnabled()) {
            toast("블루투스가 꺼져 있습니다.", Toast.LENGTH_SHORT);
            finishSilent();
            return;
        }

        final BluetoothDevice target = resolveTargetDevice(adapter);
        if (target == null) {
            toast("전송할 헤드유닛 기기를 먼저 선택해 주세요.", Toast.LENGTH_LONG);
            openSetupUi(rawText);
            return;
        }

        final Context appCtx = getApplicationContext();
        EXEC.execute(() -> {
            BtSender.SendResult res;
            try {
                DestParser.Destination dest = DestParser.parse(rawText);
                res = BtSender.send(adapter, target, dest);
            } catch (Throwable t) {
                res = new BtSender.SendResult(false, "전송 오류: " + t.getMessage());
            }
            final BtSender.SendResult finalRes = res;
            mMain.post(() -> {
                Toast.makeText(appCtx, finalRes.message,
                        finalRes.ok ? Toast.LENGTH_SHORT : Toast.LENGTH_LONG).show();
                finishSilent();
            });
        });
    }

    private boolean hasBtPermission() {
        if (Build.VERSION.SDK_INT < 31) return true;
        return checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED;
    }

    private BluetoothDevice resolveTargetDevice(BluetoothAdapter adapter) {
        String savedMac = getSharedPreferences(MainActivity.PREFS, MODE_PRIVATE)
                .getString(MainActivity.KEY_TARGET_MAC, "");
        try {
            Set<BluetoothDevice> bonded = adapter.getBondedDevices();
            if (bonded == null || bonded.isEmpty()) return null;
            BluetoothDevice byName = null;
            for (BluetoothDevice d : bonded) {
                if (!savedMac.isEmpty() && savedMac.equalsIgnoreCase(d.getAddress())) {
                    return d;
                }
                String name = d.getName();
                if (byName == null && name != null && name.toLowerCase().contains("nmirror")) {
                    byName = d;
                }
            }
            if (byName != null) {
                getSharedPreferences(MainActivity.PREFS, MODE_PRIVATE)
                        .edit().putString(MainActivity.KEY_TARGET_MAC, byName.getAddress()).apply();
                return byName;
            }
        } catch (SecurityException ignored) {}
        return null;
    }

    private void openSetupUi(String rawText) {
        Intent setup = new Intent(this, MainActivity.class);
        setup.setAction(Intent.ACTION_SEND);
        setup.setType("text/plain");
        setup.putExtra(Intent.EXTRA_TEXT, rawText);
        setup.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(setup);
        finishSilent();
    }

    private void toast(String msg, int duration) {
        Toast.makeText(getApplicationContext(), msg, duration).show();
    }

    @SuppressWarnings("deprecation")
    private void disableTransitions() {
        if (Build.VERSION.SDK_INT >= 34) {
            overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, 0, 0);
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0);
        } else {
            overridePendingTransition(0, 0);
        }
    }

    private void finishSilent() {
        if (!isFinishing()) {
            finish();
        }
        disableTransitions();
    }
}
