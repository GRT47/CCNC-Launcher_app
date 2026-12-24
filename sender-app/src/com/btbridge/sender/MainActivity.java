package com.btbridge.sender;

import android.Manifest;
import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Lightweight S23+ companion app ("헤드유닛 전송"):
 *  - Registered as ACTION_SEND (text/plain) target for Naver/Kakao/Google/Tmap share sheets.
 *  - Resolves short URLs on the main phone (where mobile data is active) and sends exact
 *    coordinates + name over Classic Bluetooth RFCOMM/SPP to the paired head unit ("nMirror").
 */
public class MainActivity extends Activity {
    static final String PREFS = "bt_dest_sender_prefs";
    static final String KEY_TARGET_MAC = "target_mac";
    private static final int REQ_BT_PERM = 101;

    private final Handler mMain = new Handler(Looper.getMainLooper());
    private final ExecutorService mExec = Executors.newSingleThreadExecutor();

    private BluetoothAdapter mAdapter;
    private final List<BluetoothDevice> mBondedList = new ArrayList<>();
    private final List<String> mBondedLabels = new ArrayList<>();

    private Spinner mDeviceSpinner;
    private EditText mInputEdit;
    private Button mSendBtn;
    private TextView mStatusView;

    private String mPendingSharedText = null;
    private boolean mAutoCloseOnShareSuccess = false;
    private boolean mSuppressSpinnerSave = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        BluetoothManager bm = getSystemService(BluetoothManager.class);
        mAdapter = bm != null ? bm.getAdapter() : null;

        setContentView(buildUi());
        handleIncomingIntent(getIntent());
        ensureBtPermissionAndRefresh();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIncomingIntent(intent);
        if (hasBtPermission()) {
            loadBondedDevices();
            maybeAutoSendPending();
        }
    }

    @Override
    protected void onDestroy() {
        mExec.shutdownNow();
        super.onDestroy();
    }

    private void handleIncomingIntent(Intent intent) {
        if (intent == null) return;
        if (Intent.ACTION_SEND.equals(intent.getAction())) {
            String shared = intent.getStringExtra(Intent.EXTRA_TEXT);
            if (shared != null && !shared.trim().isEmpty()) {
                mPendingSharedText = shared.trim();
                mAutoCloseOnShareSuccess = true;
                if (mInputEdit != null) mInputEdit.setText(mPendingSharedText);
                setStatus("공유된 목적지 감지됨 · 전송 준비 중...", 0xFF40A4BC);
            }
        }
    }

    private boolean hasBtPermission() {
        if (Build.VERSION.SDK_INT < 31) return true;
        return checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED;
    }

    private void ensureBtPermissionAndRefresh() {
        if (!hasBtPermission()) {
            setStatus("블루투스 기기 권한을 허용해 주세요.", 0xFFF59E0B);
            requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT}, REQ_BT_PERM);
            return;
        }
        loadBondedDevices();
        maybeAutoSendPending();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_BT_PERM) {
            if (hasBtPermission()) {
                loadBondedDevices();
                maybeAutoSendPending();
            } else {
                setStatus("블루투스 권한이 없어 전송할 수 없습니다.", 0xFFEF4444);
            }
        }
    }

    private void loadBondedDevices() {
        mBondedList.clear();
        mBondedLabels.clear();
        if (mAdapter == null || !hasBtPermission()) return;

        String savedMac = getSharedPreferences(PREFS, MODE_PRIVATE).getString(KEY_TARGET_MAC, "");
        int selectIdx = -1;

        try {
            Set<BluetoothDevice> bonded = mAdapter.getBondedDevices();
            if (bonded != null) {
                for (BluetoothDevice d : bonded) {
                    String name = d.getName();
                    if (name == null || name.trim().isEmpty()) name = d.getAddress();
                    mBondedList.add(d);
                    mBondedLabels.add(name + "  (" + d.getAddress() + ")");
                    int idx = mBondedList.size() - 1;
                    if (!savedMac.isEmpty() && savedMac.equalsIgnoreCase(d.getAddress())) {
                        selectIdx = idx;
                    } else if (selectIdx < 0 && name.toLowerCase().contains("nmirror")) {
                        selectIdx = idx;
                    }
                }
            }
        } catch (SecurityException se) {
            setStatus("페어링 목록 조회 실패: " + se.getMessage(), 0xFFEF4444);
            return;
        }

        if (mBondedList.isEmpty()) {
            mBondedLabels.add("페어링된 블루투스 기기 없음");
        }

        ArrayAdapter<String> ad = new ArrayAdapter<String>(this, android.R.layout.simple_spinner_item, mBondedLabels) {
            @Override
            public View getView(int position, View convertView, ViewGroup parent) {
                View v = super.getView(position, convertView, parent);
                if (v instanceof TextView) {
                    TextView tv = (TextView) v;
                    tv.setTextColor(0xFFF2F6FA);
                    tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
                }
                return v;
            }

            @Override
            public View getDropDownView(int position, View convertView, ViewGroup parent) {
                View v = super.getDropDownView(position, convertView, parent);
                if (v instanceof TextView) {
                    TextView tv = (TextView) v;
                    tv.setTextColor(0xFFF2F6FA);
                    tv.setBackgroundColor(0xFF202C38);
                    tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
                    tv.setPadding(dp(14), dp(12), dp(14), dp(12));
                }
                return v;
            }
        };
        ad.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        mSuppressSpinnerSave = true;
        mDeviceSpinner.setAdapter(ad);
        if (selectIdx >= 0) {
            mDeviceSpinner.setSelection(selectIdx);
            saveTargetMac(mBondedList.get(selectIdx).getAddress());
        } else if (!mBondedList.isEmpty()) {
            mDeviceSpinner.setSelection(0);
        }
        mSuppressSpinnerSave = false;
    }

    private void maybeAutoSendPending() {
        if (mPendingSharedText == null || mPendingSharedText.isEmpty()) return;
        String text = mPendingSharedText;
        mPendingSharedText = null;
        String savedMac = getSharedPreferences(PREFS, MODE_PRIVATE).getString(KEY_TARGET_MAC, "");
        BluetoothDevice target = findDeviceByMac(savedMac);
        if (target == null) {
            setStatus("전송할 헤드유닛 기기를 먼저 선택하고 전송을 눌러 주세요.", 0xFFF59E0B);
            return;
        }
        sendNow(target, text, mAutoCloseOnShareSuccess);
    }

    private BluetoothDevice findDeviceByMac(String mac) {
        if (mac == null || mac.isEmpty()) return null;
        for (BluetoothDevice d : mBondedList) {
            if (mac.equalsIgnoreCase(d.getAddress())) return d;
        }
        return null;
    }

    private BluetoothDevice getSelectedDevice() {
        if (mBondedList.isEmpty()) return null;
        int pos = mDeviceSpinner.getSelectedItemPosition();
        if (pos < 0 || pos >= mBondedList.size()) return mBondedList.get(0);
        return mBondedList.get(pos);
    }

    private void saveTargetMac(String mac) {
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString(KEY_TARGET_MAC, mac).apply();
    }

    private void sendNow(BluetoothDevice target, String rawText, boolean finishOnOk) {
        if (rawText == null || rawText.trim().isEmpty()) {
            setStatus("주소, 장소명 또는 공유 링크를 입력해 주세요.", 0xFFF59E0B);
            return;
        }
        if (target == null) {
            setStatus("페어링된 헤드유닛 기기가 선택되지 않았습니다.", 0xFFEF4444);
            return;
        }

        mSendBtn.setEnabled(false);
        mSendBtn.setAlpha(0.6f);
        setStatus("목적지 정보 분석 및 블루투스 전송 중...", 0xFF40A4BC);

        final String trimmed = rawText.trim();
        mExec.execute(() -> {
            DestParser.Destination dest = DestParser.parse(trimmed);
            BtSender.SendResult res = BtSender.send(mAdapter, target, dest);
            mMain.post(() -> {
                mSendBtn.setEnabled(true);
                mSendBtn.setAlpha(1f);
                if (res.ok) {
                    setStatus(res.message, 0xFF1CAF9C);
                    Toast.makeText(this, res.message, Toast.LENGTH_SHORT).show();
                    if (finishOnOk) {
                        mMain.postDelayed(this::finish, 450L);
                    }
                } else {
                    setStatus(res.message, 0xFFEF4444);
                    Toast.makeText(this, res.message, Toast.LENGTH_LONG).show();
                }
            });
        });
    }

    private void setStatus(String msg, int color) {
        if (mStatusView != null) {
            mStatusView.setText(msg);
            mStatusView.setTextColor(color);
        }
    }

    private View buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF0F161E);
        root.setFitsSystemWindows(true);
        final int padH = dp(20);
        final int padTop = dp(20);
        final int padBot = dp(20);
        root.setPadding(padH, padTop, padH, padBot);
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            int top, bot, left, right;
            if (Build.VERSION.SDK_INT >= 30) {
                Insets sb = insets.getInsets(
                        WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                top = sb.top;
                bot = sb.bottom;
                left = sb.left;
                right = sb.right;
            } else {
                top = insets.getSystemWindowInsetTop();
                bot = insets.getSystemWindowInsetBottom();
                left = insets.getSystemWindowInsetLeft();
                right = insets.getSystemWindowInsetRight();
            }
            v.setPadding(padH + left, padTop + top, padH + right, padBot + bot);
            return insets;
        });

        TextView title = new TextView(this);
        title.setText("헤드유닛 목적지 전송");
        title.setTextColor(0xFFF2F6FA);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 21f);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        root.addView(title);

        TextView sub = new TextView(this);
        sub.setText("네이버지도·카카오맵·구글지도에서 \"공유 → 헤드유닛 전송\"을 누르거나 직접 입력하세요.");
        sub.setTextColor(0xFF93A1AF);
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        subLp.topMargin = dp(6);
        subLp.bottomMargin = dp(20);
        root.addView(sub, subLp);

        // Card: Target BT device
        LinearLayout devCard = makeCard();
        TextView devLbl = makeLabel("대상 헤드유닛 (페어링된 기기)");
        devCard.addView(devLbl);

        mDeviceSpinner = new Spinner(this);
        mDeviceSpinner.setBackground(roundBox(0xFF202C38, dp(8), 0x28FFFFFF));
        mDeviceSpinner.setPadding(dp(8), dp(4), dp(8), dp(4));
        mDeviceSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (view instanceof TextView) {
                    ((TextView) view).setTextColor(0xFFF2F6FA);
                    ((TextView) view).setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
                }
                if (!mSuppressSpinnerSave && position >= 0 && position < mBondedList.size()) {
                    saveTargetMac(mBondedList.get(position).getAddress());
                }
            }
            @Override
            public void onNothingSelected(AdapterView<?> parent) {}
        });
        LinearLayout.LayoutParams spLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(46));
        spLp.topMargin = dp(8);
        devCard.addView(mDeviceSpinner, spLp);

        Button refreshBtn = new Button(this);
        refreshBtn.setText("기기 목록 새로고침");
        refreshBtn.setTextColor(0xFFD0DCE6);
        refreshBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        refreshBtn.setBackground(roundBox(0xFF243240, dp(6), 0x22FFFFFF));
        refreshBtn.setAllCaps(false);
        refreshBtn.setOnClickListener(v -> ensureBtPermissionAndRefresh());
        LinearLayout.LayoutParams rfLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(36));
        rfLp.topMargin = dp(10);
        devCard.addView(refreshBtn, rfLp);
        root.addView(devCard);

        // Card: Destination input
        LinearLayout inCard = makeCard();
        LinearLayout.LayoutParams icLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        icLp.topMargin = dp(14);
        inCard.addView(makeLabel("목적지 (장소명 / 주소 / 좌표 / 공유 링크)"));

        mInputEdit = new EditText(this);
        mInputEdit.setHint("예: 서울역, 37.5547,126.9707, https://naver.me/...");
        mInputEdit.setHintTextColor(0xFF6B7987);
        mInputEdit.setTextColor(0xFFF2F6FA);
        mInputEdit.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        mInputEdit.setMinLines(3);
        mInputEdit.setMaxLines(5);
        mInputEdit.setGravity(Gravity.TOP | Gravity.START);
        mInputEdit.setPadding(dp(12), dp(10), dp(12), dp(10));
        mInputEdit.setBackground(roundBox(0xFF202C38, dp(8), 0x28FFFFFF));
        LinearLayout.LayoutParams edLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        edLp.topMargin = dp(8);
        inCard.addView(mInputEdit, edLp);

        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams brLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        brLp.topMargin = dp(12);

        Button pasteBtn = new Button(this);
        pasteBtn.setText("붙여넣기");
        pasteBtn.setTextColor(0xFFE0E8F0);
        pasteBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        pasteBtn.setAllCaps(false);
        pasteBtn.setBackground(roundBox(0xFF33414F, dp(8), 0x22FFFFFF));
        pasteBtn.setOnClickListener(v -> {
            ClipboardManager cm = getSystemService(ClipboardManager.class);
            if (cm != null && cm.hasPrimaryClip()) {
                ClipData cd = cm.getPrimaryClip();
                if (cd != null && cd.getItemCount() > 0 && cd.getItemAt(0).getText() != null) {
                    mInputEdit.setText(cd.getItemAt(0).getText().toString());
                    setStatus("클립보드에서 붙여넣었습니다.", 0xFF93A1AF);
                }
            }
        });
        btnRow.addView(pasteBtn, new LinearLayout.LayoutParams(0, dp(48), 0.36f));

        mSendBtn = new Button(this);
        mSendBtn.setText("헤드유닛으로 전송");
        mSendBtn.setTextColor(Color.WHITE);
        mSendBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        mSendBtn.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        mSendBtn.setAllCaps(false);
        mSendBtn.setBackground(roundBox(0xFF197282, dp(8), 0x33FFFFFF));
        mSendBtn.setOnClickListener(v -> sendNow(getSelectedDevice(), mInputEdit.getText().toString(), false));
        LinearLayout.LayoutParams sbLp = new LinearLayout.LayoutParams(0, dp(48), 0.64f);
        sbLp.leftMargin = dp(8);
        btnRow.addView(mSendBtn, sbLp);
        inCard.addView(btnRow, brLp);
        root.addView(inCard, icLp);

        // Status area
        mStatusView = new TextView(this);
        mStatusView.setText("대기 중");
        mStatusView.setTextColor(0xFF93A1AF);
        mStatusView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        mStatusView.setPadding(dp(4), dp(16), dp(4), dp(4));
        root.addView(mStatusView);

        return root;
    }

    private LinearLayout makeCard() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(16), dp(14), dp(16), dp(14));
        c.setBackground(roundBox(0xFF16202A, dp(10), 0x20FFFFFF));
        return c;
    }

    private TextView makeLabel(String s) {
        TextView tv = new TextView(this);
        tv.setText(s);
        tv.setTextColor(0xFFD0DCE6);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return tv;
    }

    private GradientDrawable roundBox(int fill, int radiusPx, int stroke) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(radiusPx);
        d.setStroke(1, stroke);
        return d;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
