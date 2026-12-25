package com.btbridge.headunit;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.telecom.Call;
import android.telecom.CallAudioState;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 1:1 Hyundai/Kia ccNC incoming call popup & active/dialing call screen
 * driven by HeadunitInCallService / CallStateHub.
 */
public class InCallActivity extends Activity implements CallStateHub.Listener, MediaBridge.Listener {
    public static final String EXTRA_PREVIEW_MODE = "preview_mode"; // "incoming" | "active" | "overlay"
    public static final String EXTRA_FORCE_FULLSCREEN = "force_fullscreen";
    private static final String PREFS_CALL = "bt_headunit_prefs";
    private static final String KEY_MIC_LEVEL = "ccnc_call_mic_level";

    private static final int COLOR_GREEN = 0xFF39886B;
    private static final int COLOR_RED = 0xFFAE4559;
    private static final int COLOR_SLATE_BTN = 0xFF37414D;
    private static final int COLOR_DARK_BTN = 0xFF252C36;
    private static final int COLOR_POPUP_BG = 0xFF1E252F;
    private static final int COLOR_POPUP_STROKE = 0xFF2D3642;
    private static final int COLOR_DOCK_PILL = 0xFF151C23;
    private static final int COLOR_CYAN = 0xFF32AFDC;

    private final SimpleDateFormat mTimeFmt = new SimpleDateFormat("h:mm", Locale.US);
    private final SimpleDateFormat mAmPmFmt = new SimpleDateFormat("a", Locale.US);
    private final ExecutorService mBg = Executors.newSingleThreadExecutor();
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private TouchBeep.TapTracker mTapTracker;
    private MediaBridge mMediaBridge;
    private AudioManager mAudioManager;
    private Typeface mLightTf;

    // Mode containers
    private View mIncomingOverlay;
    private View mActiveScreen;
    private View mDtmfOverlay;

    // Incoming popup views
    private ImageView mIncAvatar;
    private TextView mIncNameView;
    private TextView mIncSubNumberView;
    private FrameLayout mPrivacyCheckBox;
    private TextView mPrivacyCheckGlyph;
    private boolean mPrivacyMode = false;

    // Active call views
    private TextView mActClockTime;
    private TextView mActClockAmPm;
    private View mMuteIndicatorBar;
    private ImageView mMuteIcon;
    private TextView mMicLevelBadge;
    private ImageView mActAvatar;
    private TextView mActTimerView;
    private TextView mActNumberView;
    private TextView mActSubNameView;
    private TextView mSwitchBtnText;
    private TextView mRightPhoneName;
    private ImageView mMiniPlayIcon;
    private ImageView mMiniArtView;
    private TextView mMiniTitleView;
    private ImageButton mMiniPlayBtn;
    private ImageButton mMiniNextBtn;

    private int mMicLevel = 3;
    private String mLoadedPhotoUri = "";
    private String mCurrentRawNumber = "";
    private String mCurrentName = "";
    private String mPreviewMode = "";
    private boolean mForceFullscreen = false;
    private boolean mPlaying = false;
    private String mLastMiniTrackKey = "";
    private Bitmap mLastMiniArt;

    private final Runnable mTick = new Runnable() {
        @Override
        public void run() {
            updateClock();
            updateTimer();
            mHandler.postDelayed(this, 500L);
        }
    };

    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(HeadunitPrefs.wrapWithDpi(newBase));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setShowWhenLocked(true);
        setTurnScreenOn(true);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        mAudioManager = getSystemService(AudioManager.class);
        mLightTf = Typeface.create("sans-serif-light", Typeface.NORMAL);
        mMicLevel = Math.max(1, Math.min(5,
                getSharedPreferences(PREFS_CALL, MODE_PRIVATE).getInt(KEY_MIC_LEVEL, 3)));
        TouchBeep.init(this);
        mTapTracker = new TouchBeep.TapTracker(this);

        String pm = getIntent() != null ? getIntent().getStringExtra(EXTRA_PREVIEW_MODE) : null;
        mPreviewMode = pm != null ? pm : "";
        mForceFullscreen = getIntent() != null && getIntent().getBooleanExtra(EXTRA_FORCE_FULLSCREEN, false);

        if ("overlay".equals(mPreviewMode)) {
            ActiveCallOverlay.showPreview(getApplicationContext());
            finish();
            return;
        }

        setContentView(buildRootUi());
        applyImmersiveMode();

        mMediaBridge = new MediaBridge(this, this);
        mMediaBridge.start();

        if (!mPreviewMode.isEmpty()) {
            applyPreviewMode(mPreviewMode);
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        String pm = intent != null ? intent.getStringExtra(EXTRA_PREVIEW_MODE) : null;
        mPreviewMode = pm != null ? pm : "";
        mForceFullscreen = intent != null && intent.getBooleanExtra(EXTRA_FORCE_FULLSCREEN, false);
        if ("overlay".equals(mPreviewMode)) {
            ActiveCallOverlay.showPreview(getApplicationContext());
            finish();
            return;
        }
        if (!mPreviewMode.isEmpty()) {
            applyPreviewMode(mPreviewMode);
        }
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        if (mTapTracker != null) {
            mTapTracker.onTouchEvent(getWindow().getDecorView(), ev);
        }
        return super.dispatchTouchEvent(ev);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) applyImmersiveMode();
    }

    @Override
    protected void onResume() {
        super.onResume();
        OverlayDockService.setHostForeground(true);
        if (mPreviewMode.isEmpty() && mForceFullscreen) {
            ActiveCallOverlay.setSuppressedByFullscreen(true);
        }
        if (mMediaBridge != null) mMediaBridge.refreshLocalSessions();
        updatePhoneDeviceName();
        updateClock();
    }

    @Override
    protected void onPause() {
        OverlayDockService.setHostForeground(false);
        if (mPreviewMode.isEmpty() && mForceFullscreen) {
            ActiveCallOverlay.setSuppressedByFullscreen(false);
        }
        super.onPause();
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (mPreviewMode.isEmpty()) {
            CallStateHub.addListener(this);
        }
        mHandler.post(mTick);
    }

    @Override
    protected void onStop() {
        mHandler.removeCallbacks(mTick);
        if (mPreviewMode.isEmpty()) {
            CallStateHub.removeListener(this);
        }
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        if (mMediaBridge != null) {
            mMediaBridge.destroy();
            mMediaBridge = null;
        }
        mBg.shutdownNow();
        super.onDestroy();
    }

    private void applyImmersiveMode() {
        WindowInsetsController ctrl = getWindow().getInsetsController();
        if (ctrl != null) {
            ctrl.hide(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
            ctrl.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        }
    }

    private View buildRootUi() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.TRANSPARENT);

        mActiveScreen = buildActiveCallScreen();
        mActiveScreen.setVisibility(View.GONE);
        root.addView(mActiveScreen, matchMatch());

        mIncomingOverlay = buildIncomingPopupOverlay();
        mIncomingOverlay.setVisibility(View.GONE);
        root.addView(mIncomingOverlay, matchMatch());

        mDtmfOverlay = buildDtmfOverlay();
        mDtmfOverlay.setVisibility(View.GONE);
        root.addView(mDtmfOverlay, matchMatch());

        return root;
    }

    // =========================================================================
    // 1. INCOMING CALL POPUP (matched 1:1 to ccNC incoming call card)
    // =========================================================================
    private View buildIncomingPopupOverlay() {
        FrameLayout scrim = new FrameLayout(this);
        scrim.setBackgroundColor(0xA8000000);
        scrim.setClickable(true);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundRect(COLOR_POPUP_BG, dp(10), COLOR_POPUP_STROKE, 1));
        card.setPadding(dp(24), dp(18), dp(24), dp(18));
        card.setElevation(dp(12));

        // Top caller row: 90dp avatar + incoming handset icon + formatted number/name
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(dp(6), dp(6), dp(6), dp(14));

        mIncAvatar = makeAvatarView(90);
        top.addView(mIncAvatar, new LinearLayout.LayoutParams(dp(90), dp(90)));

        LinearLayout callerCol = new LinearLayout(this);
        callerCol.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams ccLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        ccLp.leftMargin = dp(26);

        LinearLayout numRow = new LinearLayout(this);
        numRow.setOrientation(LinearLayout.HORIZONTAL);
        numRow.setGravity(Gravity.CENTER_VERTICAL);

        ImageView inIc = new ImageView(this);
        inIc.setImageResource(R.drawable.ic_ccnc_call_in);
        inIc.setColorFilter(0xFFD5DEE7);
        LinearLayout.LayoutParams icLp = new LinearLayout.LayoutParams(dp(24), dp(24));
        icLp.rightMargin = dp(12);
        numRow.addView(inIc, icLp);

        mIncNameView = new TextView(this);
        mIncNameView.setText("000-0000-0000");
        mIncNameView.setTextColor(0xFFEEF3F7);
        mIncNameView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 31f);
        mIncNameView.setTypeface(mLightTf);
        mIncNameView.setFontFeatureSettings("tnum");
        mIncNameView.setSingleLine(true);
        mIncNameView.setEllipsize(TextUtils.TruncateAt.END);
        numRow.addView(mIncNameView, wrap());
        callerCol.addView(numRow, matchWrap());

        mIncSubNumberView = new TextView(this);
        mIncSubNumberView.setTextColor(0xFF9EB0C0);
        mIncSubNumberView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
        mIncSubNumberView.setFontFeatureSettings("tnum");
        mIncSubNumberView.setVisibility(View.GONE);
        LinearLayout.LayoutParams snLp = wrap();
        snLp.leftMargin = dp(36);
        snLp.topMargin = dp(2);
        callerCol.addView(mIncSubNumberView, snLp);

        top.addView(callerCol, ccLp);
        card.addView(top, matchWrap());

        // Hairline divider
        View div = new View(this);
        div.setBackgroundColor(0x20FFFFFF);
        LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1)));
        dLp.topMargin = dp(8);
        dLp.bottomMargin = dp(18);
        card.addView(div, dLp);

        // Centered Privacy Mode checkbox row
        LinearLayout privRow = new LinearLayout(this);
        privRow.setOrientation(LinearLayout.HORIZONTAL);
        privRow.setGravity(Gravity.CENTER);
        privRow.setPadding(dp(12), dp(6), dp(12), dp(10));
        privRow.setOnClickListener(v -> {
            TouchBeep.play(this);
            mPrivacyMode = !mPrivacyMode;
            updatePrivacyCheckbox();
            updateCallerTexts();
        });

        mPrivacyCheckBox = new FrameLayout(this);
        mPrivacyCheckGlyph = new TextView(this);
        mPrivacyCheckGlyph.setText("✓");
        mPrivacyCheckGlyph.setTextColor(Color.WHITE);
        mPrivacyCheckGlyph.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        mPrivacyCheckGlyph.setTypeface(Typeface.DEFAULT_BOLD);
        mPrivacyCheckGlyph.setGravity(Gravity.CENTER);
        mPrivacyCheckBox.addView(mPrivacyCheckGlyph, matchMatch());
        privRow.addView(mPrivacyCheckBox, new LinearLayout.LayoutParams(dp(22), dp(22)));

        TextView privLbl = new TextView(this);
        privLbl.setText("프라이버시 모드");
        privLbl.setTextColor(0xFFDDE5ED);
        privLbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f);
        privLbl.setTypeface(mLightTf);
        LinearLayout.LayoutParams plLp = wrap();
        plLp.leftMargin = dp(12);
        privRow.addView(privLbl, plLp);

        LinearLayout.LayoutParams prLp = wrap();
        prLp.gravity = Gravity.CENTER_HORIZONTAL;
        prLp.bottomMargin = dp(18);
        card.addView(privRow, prLp);
        updatePrivacyCheckbox();

        // Row 1: Full-width 거절 (수신 button removed to prioritize car head unit steering wheel answer)
        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        View rejectBtn = makeCcncCallBtn(R.drawable.ic_ccnc_call_end, "거절", COLOR_RED, 44, 17f, () -> {
            if (!mPreviewMode.isEmpty()) {
                finish();
                return;
            }
            CallStateHub.rejectOrDisconnect();
        });
        row1.addView(rejectBtn, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(42)));
        card.addView(row1, matchWrap());

        // Row 2: 메시지 | 보류
        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams r2Lp = matchWrap();
        r2Lp.topMargin = dp(8);
        View msgBtn = makeCcncCallBtn(R.drawable.ic_ccnc_call_mail, "메시지", COLOR_SLATE_BTN, 42, 16.5f, this::showQuickReplyDialog);
        View holdBtn = makeCcncCallBtn(R.drawable.ic_ccnc_call_hold, "보류", COLOR_SLATE_BTN, 42, 16.5f, this::handleIncomingHold);
        row2.addView(msgBtn, hWeightLp(0, dp(5), dp(42)));
        row2.addView(holdBtn, hWeightLp(dp(5), 0, dp(42)));
        card.addView(row2, r2Lp);

        TextView carHint = new TextView(this);
        carHint.setText("통화 수신은 차량 핸들 버튼을 사용하세요");
        carHint.setTextColor(0xFF84919F);
        carHint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        carHint.setTypeface(mLightTf);
        carHint.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams chLp = matchWrap();
        chLp.topMargin = dp(12);
        card.addView(carHint, chLp);

        FrameLayout.LayoutParams cardLp = new FrameLayout.LayoutParams(
                dp(590), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        scrim.addView(card, cardLp);
        return scrim;
    }

    // =========================================================================
    // 2. ACTIVE / DIALING CALL SCREEN (matched 1:1 to ccNC active call screen)
    // =========================================================================
    private View buildActiveCallScreen() {
        LinearLayout screen = new LinearLayout(this);
        screen.setOrientation(LinearLayout.VERTICAL);
        screen.setBackground(new AmbientCallBackground());

        // Top Header: Q 전화 | 12:00 AM
        FrameLayout header = new FrameLayout(this);
        header.setPadding(dp(26), dp(8), dp(26), dp(4));

        LinearLayout hLeft = new LinearLayout(this);
        hLeft.setOrientation(LinearLayout.HORIZONTAL);
        hLeft.setGravity(Gravity.CENTER_VERTICAL);
        ImageView sIv = new ImageView(this);
        sIv.setImageResource(R.drawable.ic_ccnc_search);
        sIv.setColorFilter(0xFFDDE5EE);
        hLeft.addView(sIv, new LinearLayout.LayoutParams(dp(21), dp(21)));
        TextView title = new TextView(this);
        title.setText("전화");
        title.setTextColor(0xFFF0F4F8);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 23f);
        title.setTypeface(mLightTf);
        LinearLayout.LayoutParams tLp = wrap();
        tLp.leftMargin = dp(12);
        hLeft.addView(title, tLp);
        header.addView(hLeft, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.START | Gravity.CENTER_VERTICAL));

        LinearLayout clk = new LinearLayout(this);
        clk.setOrientation(LinearLayout.HORIZONTAL);
        clk.setGravity(Gravity.BOTTOM);
        mActClockTime = new TextView(this);
        mActClockTime.setTextColor(0xFFF0F4F8);
        mActClockTime.setTextSize(TypedValue.COMPLEX_UNIT_SP, 28f);
        mActClockTime.setTypeface(mLightTf);
        mActClockTime.setFontFeatureSettings("tnum");
        clk.addView(mActClockTime, wrap());
        mActClockAmPm = new TextView(this);
        mActClockAmPm.setTextColor(0xFFC5CFD9);
        mActClockAmPm.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        mActClockAmPm.setTypeface(mLightTf);
        LinearLayout.LayoutParams apLp = wrap();
        apLp.leftMargin = dp(4);
        apLp.bottomMargin = dp(4);
        clk.addView(mActClockAmPm, apLp);
        header.addView(clk, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.END | Gravity.CENTER_VERTICAL));

        screen.addView(header, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52)));

        // Main 3-column body
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.HORIZONTAL);
        body.setGravity(Gravity.CENTER_VERTICAL);
        body.setPadding(dp(24), dp(8), dp(24), dp(12));

        // LEFT: 3 outlined rounded pill buttons (Mute / Mic vol / Keypad)
        LinearLayout leftCol = new LinearLayout(this);
        leftCol.setOrientation(LinearLayout.VERTICAL);
        leftCol.setGravity(Gravity.CENTER_VERTICAL);

        leftCol.addView(buildMutePillBtn(), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(74)));
        LinearLayout.LayoutParams p2Lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(74));
        p2Lp.topMargin = dp(18);
        leftCol.addView(buildMicVolPillBtn(), p2Lp);
        LinearLayout.LayoutParams p3Lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(74));
        p3Lp.topMargin = dp(18);
        leftCol.addView(buildKeypadPillBtn(), p3Lp);
        body.addView(leftCol, new LinearLayout.LayoutParams(dp(250), ViewGroup.LayoutParams.MATCH_PARENT));

        // CENTER: top-right status icons + Avatar/Timer/Number + 2 action buttons
        FrameLayout centerWrap = new FrameLayout(this);
        LinearLayout.LayoutParams cwLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        cwLp.leftMargin = dp(24);
        cwLp.rightMargin = dp(18);

        // Top-right BT signal & battery status glyphs
        LinearLayout statusRow = new LinearLayout(this);
        statusRow.setOrientation(LinearLayout.HORIZONTAL);
        statusRow.setGravity(Gravity.CENTER_VERTICAL);
        ImageView btSig = new ImageView(this);
        btSig.setImageResource(R.drawable.ic_ccnc_bt_signal);
        statusRow.addView(btSig, new LinearLayout.LayoutParams(dp(30), dp(20)));
        ImageView batIv = new ImageView(this);
        batIv.setImageResource(R.drawable.ic_ccnc_battery_bars);
        LinearLayout.LayoutParams batLp = new LinearLayout.LayoutParams(dp(28), dp(18));
        batLp.leftMargin = dp(14);
        statusRow.addView(batIv, batLp);
        FrameLayout.LayoutParams srLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.END);
        srLp.topMargin = dp(18);
        srLp.rightMargin = dp(8);
        centerWrap.addView(statusRow, srLp);

        LinearLayout centerContent = new LinearLayout(this);
        centerContent.setOrientation(LinearLayout.VERTICAL);
        centerContent.setGravity(Gravity.CENTER_VERTICAL);

        // Caller Hero Row
        LinearLayout hero = new LinearLayout(this);
        hero.setOrientation(LinearLayout.HORIZONTAL);
        hero.setGravity(Gravity.CENTER_VERTICAL);
        hero.setPadding(dp(24), 0, dp(10), 0);

        mActAvatar = makeAvatarView(136);
        hero.addView(mActAvatar, new LinearLayout.LayoutParams(dp(136), dp(136)));

        LinearLayout infoCol = new LinearLayout(this);
        infoCol.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams icColLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        icColLp.leftMargin = dp(32);

        LinearLayout timerRow = new LinearLayout(this);
        timerRow.setOrientation(LinearLayout.HORIZONTAL);
        timerRow.setGravity(Gravity.CENTER_VERTICAL);
        ImageView tinyPh = new ImageView(this);
        tinyPh.setImageResource(R.drawable.ic_ccnc_call_in);
        tinyPh.setColorFilter(0xFFD0D9E2);
        LinearLayout.LayoutParams tpLp = new LinearLayout.LayoutParams(dp(17), dp(17));
        tpLp.rightMargin = dp(8);
        timerRow.addView(tinyPh, tpLp);

        mActTimerView = new TextView(this);
        mActTimerView.setText("0:00");
        mActTimerView.setTextColor(0xFFD0D9E2);
        mActTimerView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f);
        mActTimerView.setTypeface(mLightTf);
        mActTimerView.setFontFeatureSettings("tnum");
        timerRow.addView(mActTimerView, wrap());
        infoCol.addView(timerRow, matchWrap());

        mActNumberView = new TextView(this);
        mActNumberView.setText("000-0000-0000");
        mActNumberView.setTextColor(0xFFF2F6FA);
        mActNumberView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 39f);
        mActNumberView.setTypeface(mLightTf);
        mActNumberView.setFontFeatureSettings("tnum");
        mActNumberView.setSingleLine(true);
        mActNumberView.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams anLp = matchWrap();
        anLp.topMargin = dp(8);
        infoCol.addView(mActNumberView, anLp);

        mActSubNameView = new TextView(this);
        mActSubNameView.setTextColor(0xFF9EB0C0);
        mActSubNameView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
        mActSubNameView.setFontFeatureSettings("tnum");
        mActSubNameView.setVisibility(View.GONE);
        LinearLayout.LayoutParams asnLp = matchWrap();
        asnLp.topMargin = dp(2);
        infoCol.addView(mActSubNameView, asnLp);

        hero.addView(infoCol, icColLp);
        centerContent.addView(hero, matchWrap());

        // 2 Action Buttons Row: 휴대폰 통화 전환 | 종료
        LinearLayout actRow = new LinearLayout(this);
        actRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams arLp = matchWrap();
        arLp.topMargin = dp(32);
        arLp.leftMargin = dp(24);
        arLp.rightMargin = dp(8);

        LinearLayout switchBtn = new LinearLayout(this);
        switchBtn.setOrientation(LinearLayout.HORIZONTAL);
        switchBtn.setGravity(Gravity.CENTER);
        switchBtn.setBackground(roundRect(COLOR_DARK_BTN, dp(5), Color.TRANSPARENT, 0));
        switchBtn.setOnClickListener(v -> {
            TouchBeep.play(this);
            if (!mPreviewMode.isEmpty()) {
                Toast.makeText(this, "미리보기: 통화 경로 전환", Toast.LENGTH_SHORT).show();
                return;
            }
            CallStateHub.toggleSpeaker();
        });
        ImageView swIv = new ImageView(this);
        swIv.setImageResource(R.drawable.ic_ccnc_phone_switch);
        LinearLayout.LayoutParams swIcLp = new LinearLayout.LayoutParams(dp(22), dp(22));
        swIcLp.rightMargin = dp(10);
        switchBtn.addView(swIv, swIcLp);
        mSwitchBtnText = new TextView(this);
        mSwitchBtnText.setText("휴대폰 통화 전환");
        mSwitchBtnText.setTextColor(0xFFEAF0F5);
        mSwitchBtnText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f);
        mSwitchBtnText.setTypeface(mLightTf);
        switchBtn.addView(mSwitchBtnText, wrap());
        actRow.addView(switchBtn, hWeightLp(0, dp(7), dp(48)));

        View endBtn = makeCcncCallBtn(R.drawable.ic_ccnc_call_end, "종료", COLOR_RED, 48, 17f, () -> {
            if (!mPreviewMode.isEmpty()) {
                finish();
                return;
            }
            CallStateHub.rejectOrDisconnect();
        });
        actRow.addView(endBtn, hWeightLp(dp(7), 0, dp(48)));
        centerContent.addView(actRow, arLp);

        FrameLayout.LayoutParams ccFrameLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER_VERTICAL);
        ccFrameLp.topMargin = dp(14);
        centerWrap.addView(centerContent, ccFrameLp);
        body.addView(centerWrap, cwLp);

        // RIGHT: Angled phone illustration + Phone Name
        LinearLayout rightCol = new LinearLayout(this);
        rightCol.setOrientation(LinearLayout.VERTICAL);
        rightCol.setGravity(Gravity.CENTER);
        CcncPhoneIllustrationView phoneArt = new CcncPhoneIllustrationView(this);
        rightCol.addView(phoneArt, new LinearLayout.LayoutParams(dp(170), dp(226)));
        mRightPhoneName = new TextView(this);
        mRightPhoneName.setText("Phone Name");
        mRightPhoneName.setTextColor(0xFFE2E8EE);
        mRightPhoneName.setTextSize(TypedValue.COMPLEX_UNIT_SP, 21f);
        mRightPhoneName.setTypeface(mLightTf);
        mRightPhoneName.setGravity(Gravity.CENTER);
        mRightPhoneName.setSingleLine(true);
        mRightPhoneName.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams rnLp = matchWrap();
        rnLp.topMargin = dp(4);
        rightCol.addView(mRightPhoneName, rnLp);
        body.addView(rightCol, new LinearLayout.LayoutParams(dp(260), ViewGroup.LayoutParams.MATCH_PARENT));

        screen.addView(body, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Bottom split floating dock (official ccNC: left 306dp pill + black gap + right mini-player pill)
        screen.addView(buildSplitCallDock(), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(52)));
        return screen;
    }

    private View buildMutePillBtn() {
        FrameLayout pill = new FrameLayout(this);
        pill.setBackground(roundRect(0x9906090E, dp(37), 0xFF343C46, 1));
        pill.setOnClickListener(v -> {
            TouchBeep.play(this);
            if (!mPreviewMode.isEmpty()) {
                boolean muted = (mMuteIndicatorBar.getTag() == Boolean.TRUE);
                setMuteUi(!muted);
                return;
            }
            CallStateHub.toggleMute();
        });

        mMuteIndicatorBar = new View(this);
        mMuteIndicatorBar.setTag(Boolean.FALSE);
        mMuteIndicatorBar.setBackground(roundRect(0xFF5D6672, dp(2), Color.TRANSPARENT, 0));
        FrameLayout.LayoutParams barLp = new FrameLayout.LayoutParams(dp(4), dp(22), Gravity.START | Gravity.CENTER_VERTICAL);
        barLp.leftMargin = dp(20);
        pill.addView(mMuteIndicatorBar, barLp);

        mMuteIcon = new ImageView(this);
        mMuteIcon.setImageResource(R.drawable.ic_ccnc_mic_off);
        pill.addView(mMuteIcon, new FrameLayout.LayoutParams(dp(38), dp(38), Gravity.CENTER));
        return pill;
    }

    private View buildMicVolPillBtn() {
        FrameLayout pill = new FrameLayout(this);
        pill.setBackground(roundRect(0x9906090E, dp(37), 0xFF343C46, 1));
        pill.setOnClickListener(v -> {
            TouchBeep.play(this);
            cycleMicVolume();
        });

        FrameLayout iconBadgeWrap = new FrameLayout(this);
        ImageView micIv = new ImageView(this);
        micIv.setImageResource(R.drawable.ic_ccnc_mic_vol);
        iconBadgeWrap.addView(micIv, new FrameLayout.LayoutParams(dp(38), dp(38), Gravity.CENTER));

        mMicLevelBadge = new TextView(this);
        mMicLevelBadge.setText(String.valueOf(mMicLevel));
        mMicLevelBadge.setTextColor(0xFF0A0F14);
        mMicLevelBadge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        mMicLevelBadge.setTypeface(Typeface.DEFAULT_BOLD);
        mMicLevelBadge.setGravity(Gravity.CENTER);
        mMicLevelBadge.setBackground(roundRect(0xFFDDE5ED, dp(10), Color.TRANSPARENT, 0));
        FrameLayout.LayoutParams bLp = new FrameLayout.LayoutParams(dp(20), dp(20), Gravity.TOP | Gravity.END);
        bLp.topMargin = dp(1);
        bLp.rightMargin = dp(1);
        iconBadgeWrap.addView(mMicLevelBadge, bLp);

        pill.addView(iconBadgeWrap, new FrameLayout.LayoutParams(dp(54), dp(46), Gravity.CENTER));

        TextView chev = makeChevron();
        FrameLayout.LayoutParams cLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.END | Gravity.CENTER_VERTICAL);
        cLp.rightMargin = dp(24);
        pill.addView(chev, cLp);
        return pill;
    }

    private View buildKeypadPillBtn() {
        FrameLayout pill = new FrameLayout(this);
        pill.setBackground(roundRect(0x9906090E, dp(37), 0xFF343C46, 1));
        pill.setOnClickListener(v -> {
            TouchBeep.play(this);
            mDtmfOverlay.setVisibility(View.VISIBLE);
        });

        ImageView kpIv = new ImageView(this);
        kpIv.setImageResource(R.drawable.ic_ccnc_keypad);
        kpIv.setColorFilter(0xFFDCE4EC);
        pill.addView(kpIv, new FrameLayout.LayoutParams(dp(34), dp(34), Gravity.CENTER));

        TextView chev = makeChevron();
        FrameLayout.LayoutParams cLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.END | Gravity.CENTER_VERTICAL);
        cLp.rightMargin = dp(24);
        pill.addView(chev, cLp);
        return pill;
    }

    private View buildSplitCallDock() {
        FrameLayout dock = new FrameLayout(this);
        dock.setBackgroundColor(Color.TRANSPARENT);

        // Left pill: < ⌂ ≡ (98dp x 3 = 294dp + padding -> 306dp flush with ccNC)
        LinearLayout leftPill = new LinearLayout(this);
        leftPill.setOrientation(LinearLayout.HORIZONTAL);
        leftPill.setGravity(Gravity.CENTER_VERTICAL);
        leftPill.setPadding(dp(6), 0, dp(6), 0);
        GradientDrawable lpBg = new GradientDrawable();
        lpBg.setColor(COLOR_DOCK_PILL);
        lpBg.setCornerRadii(new float[]{0, 0, dp(10), dp(10), 0, 0, 0, 0});
        leftPill.setBackground(lpBg);

        ImageButton back = makeDockIconBtn(R.drawable.ic_ccnc_back);
        back.setOnClickListener(v -> {
            TouchBeep.play(this);
            if (mDtmfOverlay.getVisibility() == View.VISIBLE) {
                mDtmfOverlay.setVisibility(View.GONE);
            } else {
                finish();
            }
        });
        leftPill.addView(back, new LinearLayout.LayoutParams(dp(98), ViewGroup.LayoutParams.MATCH_PARENT));

        ImageButton home = makeDockIconBtn(R.drawable.ic_ccnc_home);
        home.setOnClickListener(v -> {
            TouchBeep.play(this);
            Intent i = new Intent(this, MainActivity.class);
            i.setAction(Intent.ACTION_MAIN);
            i.addCategory(Intent.CATEGORY_HOME);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            startActivity(i);
            finish();
        });
        leftPill.addView(home, new LinearLayout.LayoutParams(dp(98), ViewGroup.LayoutParams.MATCH_PARENT));

        ImageButton menu = makeDockIconBtn(R.drawable.ic_ccnc_menu);
        NavBridgeService.attachMenuLongPress(menu, () -> {
            TouchBeep.play(this);
            Intent i = new Intent(this, MainActivity.class);
            i.putExtra(OverlayDockService.EXTRA_OPEN_TAB, "devices");
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            startActivity(i);
            finish();
        });
        leftPill.addView(menu, new LinearLayout.LayoutParams(dp(98), ViewGroup.LayoutParams.MATCH_PARENT));

        dock.addView(leftPill, new FrameLayout.LayoutParams(
                dp(306), ViewGroup.LayoutParams.MATCH_PARENT, Gravity.START | Gravity.BOTTOM));

        // Right mini-player pill: matching official ccNC [▷ | Off] or live track
        LinearLayout rightPill = new LinearLayout(this);
        rightPill.setOrientation(LinearLayout.HORIZONTAL);
        rightPill.setGravity(Gravity.CENTER_VERTICAL);
        rightPill.setPadding(dp(14), 0, dp(10), 0);
        GradientDrawable rpBg = new GradientDrawable();
        rpBg.setColor(COLOR_DOCK_PILL);
        rpBg.setCornerRadii(new float[]{dp(10), dp(10), 0, 0, 0, 0, 0, 0});
        rightPill.setBackground(rpBg);
        rightPill.setOnClickListener(v -> {
            TouchBeep.play(this);
            Intent i = new Intent(this, MainActivity.class);
            i.putExtra(OverlayDockService.EXTRA_OPEN_TAB, "media");
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            startActivity(i);
        });

        mMiniArtView = new ImageView(this);
        mMiniArtView.setScaleType(ImageView.ScaleType.CENTER_CROP);
        mMiniArtView.setVisibility(View.GONE);
        mMiniArtView.setClipToOutline(true);
        mMiniArtView.setOutlineProvider(roundOutline(4));
        rightPill.addView(mMiniArtView, new LinearLayout.LayoutParams(dp(34), dp(34)));

        mMiniPlayIcon = new ImageView(this);
        mMiniPlayIcon.setImageResource(R.drawable.ic_ccnc_media_box);
        mMiniPlayIcon.setColorFilter(0xFFDCE4EC);
        rightPill.addView(mMiniPlayIcon, new LinearLayout.LayoutParams(dp(26), dp(26)));

        View miniDiv = new View(this);
        miniDiv.setBackgroundColor(0x28FFFFFF);
        LinearLayout.LayoutParams mdLp = new LinearLayout.LayoutParams(Math.max(1, dp(1)), dp(26));
        mdLp.leftMargin = dp(12);
        mdLp.rightMargin = dp(12);
        rightPill.addView(miniDiv, mdLp);

        mMiniTitleView = new TextView(this);
        mMiniTitleView.setText("Off");
        mMiniTitleView.setTextColor(0xFFB5C0CA);
        mMiniTitleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        mMiniTitleView.setSingleLine(true);
        mMiniTitleView.setEllipsize(TextUtils.TruncateAt.END);
        rightPill.addView(mMiniTitleView, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        mMiniPlayBtn = new ImageButton(this);
        mMiniPlayBtn.setImageResource(R.drawable.ic_play);
        mMiniPlayBtn.setBackgroundColor(Color.TRANSPARENT);
        mMiniPlayBtn.setColorFilter(0xFFE6EDF3);
        mMiniPlayBtn.setPadding(dp(8), dp(8), dp(8), dp(8));
        mMiniPlayBtn.setScaleType(ImageView.ScaleType.FIT_CENTER);
        mMiniPlayBtn.setVisibility(View.GONE);
        mMiniPlayBtn.setOnClickListener(v -> {
            TouchBeep.play(this);
            if (mMediaBridge != null) mMediaBridge.playPause();
        });
        rightPill.addView(mMiniPlayBtn, new LinearLayout.LayoutParams(dp(34), dp(34)));

        mMiniNextBtn = new ImageButton(this);
        mMiniNextBtn.setImageResource(R.drawable.ic_next);
        mMiniNextBtn.setBackgroundColor(Color.TRANSPARENT);
        mMiniNextBtn.setColorFilter(0xFFE6EDF3);
        mMiniNextBtn.setPadding(dp(8), dp(8), dp(8), dp(8));
        mMiniNextBtn.setScaleType(ImageView.ScaleType.FIT_CENTER);
        mMiniNextBtn.setVisibility(View.GONE);
        mMiniNextBtn.setOnClickListener(v -> {
            TouchBeep.play(this);
            if (mMediaBridge != null) mMediaBridge.next();
        });
        rightPill.addView(mMiniNextBtn, new LinearLayout.LayoutParams(dp(34), dp(34)));

        dock.addView(rightPill, new FrameLayout.LayoutParams(
                dp(306), ViewGroup.LayoutParams.MATCH_PARENT, Gravity.END | Gravity.BOTTOM));

        return dock;
    }

    // =========================================================================
    // 3. DTMF KEYPAD OVERLAY
    // =========================================================================
    private View buildDtmfOverlay() {
        FrameLayout scrim = new FrameLayout(this);
        scrim.setBackgroundColor(0xB8000000);
        scrim.setOnClickListener(v -> scrim.setVisibility(View.GONE));

        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackground(roundRect(COLOR_POPUP_BG, dp(10), COLOR_POPUP_STROKE, 1));
        panel.setPadding(dp(20), dp(16), dp(20), dp(16));
        panel.setClickable(true);

        final TextView dialedTv = new TextView(this);
        dialedTv.setText("키패드");
        dialedTv.setTextColor(0xFFEEF3F7);
        dialedTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f);
        dialedTv.setTypeface(mLightTf);
        dialedTv.setGravity(Gravity.CENTER);
        dialedTv.setFontFeatureSettings("tnum");
        panel.addView(dialedTv, matchWrap());

        final StringBuilder buf = new StringBuilder();
        GridLayout grid = new GridLayout(this);
        grid.setColumnCount(3);
        LinearLayout.LayoutParams gLp = matchWrap();
        gLp.topMargin = dp(12);
        String[] keys = {"1","2","3","4","5","6","7","8","9","*","0","#"};
        for (String k : keys) {
            TextView kb = new TextView(this);
            kb.setText(k);
            kb.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f);
            kb.setTypeface(mLightTf);
            kb.setTextColor(0xFFF0F4F8);
            kb.setGravity(Gravity.CENTER);
            kb.setBackground(roundRect(COLOR_DARK_BTN, dp(6), 0x22FFFFFF, 1));
            kb.setOnClickListener(v -> {
                TouchBeep.play(this);
                buf.append(k);
                dialedTv.setText(buf.toString());
                if (mPreviewMode.isEmpty()) CallStateHub.sendDtmf(k.charAt(0));
            });
            GridLayout.LayoutParams klp = new GridLayout.LayoutParams(
                    GridLayout.spec(GridLayout.UNDEFINED),
                    GridLayout.spec(GridLayout.UNDEFINED, 1f));
            klp.width = 0;
            klp.height = dp(54);
            klp.setMargins(dp(5), dp(5), dp(5), dp(5));
            grid.addView(kb, klp);
        }
        panel.addView(grid, gLp);

        View closeBtn = makeCcncCallBtn(0, "닫기", COLOR_SLATE_BTN, 44, 16f, () -> {
            buf.setLength(0);
            dialedTv.setText("키패드");
            scrim.setVisibility(View.GONE);
        });
        LinearLayout.LayoutParams clLp = matchWrap();
        clLp.topMargin = dp(12);
        panel.addView(closeBtn, clLp);

        scrim.addView(panel, new FrameLayout.LayoutParams(dp(380), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        return scrim;
    }

    // =========================================================================
    // ACTIONS & STATE BINDING
    // =========================================================================
    private void applyPreviewMode(String mode) {
        mCurrentRawNumber = "00000000000";
        mCurrentName = "000-0000-0000";
        if (mRightPhoneName != null) mRightPhoneName.setText("Phone Name");
        updateCallerTexts();
        updateClock();
        if ("incoming".equals(mode)) {
            mIncomingOverlay.setVisibility(View.VISIBLE);
            mActiveScreen.setVisibility(View.GONE);
        } else {
            mIncomingOverlay.setVisibility(View.GONE);
            mActiveScreen.setVisibility(View.VISIBLE);
            mActTimerView.setText("0:15");
            setMuteUi(false);
        }
    }

    private void updatePrivacyCheckbox() {
        if (mPrivacyCheckBox == null) return;
        if (mPrivacyMode) {
            mPrivacyCheckBox.setBackground(roundRect(COLOR_CYAN, dp(3), COLOR_CYAN, 1));
            mPrivacyCheckGlyph.setVisibility(View.VISIBLE);
        } else {
            mPrivacyCheckBox.setBackground(roundRect(Color.TRANSPARENT, dp(3), 0xFF8C97A4, 1));
            mPrivacyCheckGlyph.setVisibility(View.GONE);
        }
    }

    private void updateCallerTexts() {
        String formatted = CallStateHub.formatPhoneNumber(mCurrentRawNumber);
        if (mPrivacyMode && !mPreviewMode.equals("active")) {
            mIncNameView.setText("프라이버시 모드");
            mIncSubNumberView.setText("발신자 정보가 숨겨집니다");
            mIncSubNumberView.setVisibility(View.VISIBLE);
            return;
        }
        String primary = !mCurrentName.isEmpty() ? mCurrentName : (!formatted.isEmpty() ? formatted : "발신번호 표시제한");
        String pDigits = primary.replaceAll("[^0-9]", "");
        String rDigits = mCurrentRawNumber != null ? mCurrentRawNumber.replaceAll("[^0-9]", "") : "";
        boolean hasSeparateNum = !formatted.isEmpty() && !formatted.equals(primary)
                && (pDigits.isEmpty() || !pDigits.equals(rDigits));

        if (mIncNameView != null) mIncNameView.setText(primary);
        if (mIncSubNumberView != null) {
            mIncSubNumberView.setText(hasSeparateNum ? formatted : "");
            mIncSubNumberView.setVisibility(hasSeparateNum ? View.VISIBLE : View.GONE);
        }
        if (mActNumberView != null) mActNumberView.setText(primary);
        if (mActSubNameView != null) {
            mActSubNameView.setText(hasSeparateNum ? formatted : "");
            mActSubNameView.setVisibility(hasSeparateNum ? View.VISIBLE : View.GONE);
        }
    }

    private void showQuickReplyDialog() {
        String[] templates = {
                "지금 운전 중입니다. 나중에 연락드리겠습니다.",
                "곧 도착합니다. 잠시만 기다려 주세요.",
                "회의 중입니다. 문자로 남겨주세요.",
                "잠시 후 다시 전화드리겠습니다."
        };
        AlertDialog.Builder b = new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_NoActionBar);
        b.setTitle("빠른 메시지 거절");
        b.setItems(templates, (d, which) -> {
            if (!mPreviewMode.isEmpty()) {
                Toast.makeText(this, "미리보기 메시지: " + templates[which], Toast.LENGTH_SHORT).show();
                finish();
                return;
            }
            CallStateHub.rejectWithMessage(templates[which]);
        });
        b.setNegativeButton("취소", null);
        b.show();
    }

    private void handleIncomingHold() {
        if (!mPreviewMode.isEmpty()) {
            Toast.makeText(this, "미리보기: 수신 보류(무음)", Toast.LENGTH_SHORT).show();
            return;
        }
        Call c = CallStateHub.getPrimaryCall();
        if (c != null && (c.getDetails().getCallCapabilities() & Call.Details.CAPABILITY_HOLD) != 0) {
            CallStateHub.toggleHold();
        } else {
            try {
                if (mAudioManager != null) {
                    mAudioManager.adjustStreamVolume(AudioManager.STREAM_RING, AudioManager.ADJUST_MUTE, 0);
                }
            } catch (Throwable ignored) {}
            Toast.makeText(this, "수신 벨소리를 무음으로 전환했습니다.", Toast.LENGTH_SHORT).show();
        }
    }

    private void cycleMicVolume() {
        mMicLevel = (mMicLevel % 5) + 1;
        getSharedPreferences(PREFS_CALL, MODE_PRIVATE).edit().putInt(KEY_MIC_LEVEL, mMicLevel).apply();
        if (mMicLevelBadge != null) mMicLevelBadge.setText(String.valueOf(mMicLevel));
        if (mAudioManager != null) {
            try {
                int max = mAudioManager.getStreamMaxVolume(AudioManager.STREAM_VOICE_CALL);
                int target = Math.max(1, Math.round(max * (mMicLevel / 5f)));
                mAudioManager.setStreamVolume(AudioManager.STREAM_VOICE_CALL, target, 0);
            } catch (Throwable ignored) {}
        }
        Toast.makeText(this, "통화 음량 " + mMicLevel + "단계", Toast.LENGTH_SHORT).show();
    }

    private void setMuteUi(boolean muted) {
        if (mMuteIndicatorBar != null) {
            mMuteIndicatorBar.setTag(muted ? Boolean.TRUE : Boolean.FALSE);
            mMuteIndicatorBar.setBackground(roundRect(muted ? COLOR_CYAN : 0xFF5D6672, dp(2), Color.TRANSPARENT, 0));
        }
        if (mMuteIcon != null) {
            mMuteIcon.setColorFilter(muted ? COLOR_CYAN : 0xFFDCE4EC);
        }
    }

    private void updatePhoneDeviceName() {
        if (!mPreviewMode.isEmpty() || mRightPhoneName == null) return;
        String name = resolveConnectedBtName();
        mRightPhoneName.setText(name != null && !name.isEmpty() ? name : "Phone Name");
    }

    private String resolveConnectedBtName() {
        try {
            BluetoothManager bm = getSystemService(BluetoothManager.class);
            BluetoothAdapter adapter = bm != null ? bm.getAdapter() : null;
            if (adapter != null && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED) {
                Set<BluetoothDevice> bonded = adapter.getBondedDevices();
                if (bonded != null && !bonded.isEmpty()) {
                    BluetoothDevice d = bonded.iterator().next();
                    if (d.getName() != null && !d.getName().isEmpty()) return d.getName();
                }
            }
        } catch (Throwable ignored) {}
        return "";
    }

    private void updateClock() {
        Date now = new Date();
        if (mActClockTime != null) mActClockTime.setText(mTimeFmt.format(now));
        if (mActClockAmPm != null) mActClockAmPm.setText(mAmPmFmt.format(now));
    }

    private void updateTimer() {
        if (!mPreviewMode.isEmpty() || mActTimerView == null) return;
        Call c = CallStateHub.getPrimaryCall();
        if (c == null || c.getDetails() == null) {
            mActTimerView.setText("");
            return;
        }
        int st = c.getDetails().getState();
        if (st == Call.STATE_ACTIVE) {
            long connectMs = c.getDetails().getConnectTimeMillis();
            if (connectMs <= 0L) {
                mActTimerView.setText("0:00");
                return;
            }
            long sec = Math.max(0L, (System.currentTimeMillis() - connectMs) / 1000L);
            mActTimerView.setText(String.format(Locale.US, "%d:%02d", sec / 60L, sec % 60L));
        } else {
            mActTimerView.setText(CallStateHub.stateLabel(st));
        }
    }

    @Override
    public void onCallsChanged(Call primaryCall, int state) {
        if (!mPreviewMode.isEmpty()) return;
        if (primaryCall == null || state == Call.STATE_DISCONNECTED) {
            if (mActTimerView != null) mActTimerView.setText("통화 종료됨");
            mHandler.postDelayed(() -> {
                if (CallStateHub.getPrimaryCall() == null && !isFinishing()) finish();
            }, 500L);
            return;
        }
        mCurrentRawNumber = CallStateHub.callNumber(primaryCall);
        mCurrentName = CallStateHub.callerName(this, primaryCall);
        updateCallerTexts();

        boolean ringing = (state == Call.STATE_RINGING);
        if (!ringing && !mForceFullscreen) {
            // Do not hijack the screen with full-screen call page: show compact floating overlay pill instead
            ActiveCallOverlay.sync(this, primaryCall, state);
            if (!isFinishing()) finish();
            return;
        }
        mIncomingOverlay.setVisibility(ringing ? View.VISIBLE : View.GONE);
        mActiveScreen.setVisibility(ringing ? View.GONE : View.VISIBLE);
        if (ringing) mDtmfOverlay.setVisibility(View.GONE);

        mBg.execute(() -> {
            CallStateHub.ContactInfo ci = CallStateHub.lookupContact(this, mCurrentRawNumber);
            String photoUri = (ci != null) ? ci.photoUri : "";
            if (photoUri.equals(mLoadedPhotoUri)) return;
            Bitmap bmp = null;
            if (!photoUri.isEmpty()) {
                try (InputStream is = getContentResolver().openInputStream(Uri.parse(photoUri))) {
                    if (is != null) bmp = BitmapFactory.decodeStream(is);
                } catch (Throwable ignored) {}
            }
            final Bitmap finalBmp = bmp;
            final String finalUri = photoUri;
            mHandler.post(() -> {
                mLoadedPhotoUri = finalUri;
                for (ImageView av : new ImageView[]{mIncAvatar, mActAvatar}) {
                    if (av == null) continue;
                    if (finalBmp != null) av.setImageBitmap(finalBmp);
                    else av.setImageResource(R.drawable.ic_ccnc_call_avatar);
                }
            });
        });
        updatePhoneDeviceName();
        updateTimer();
    }

    @Override
    public void onAudioStateChanged(CallAudioState audioState) {
        if (!mPreviewMode.isEmpty() || audioState == null) return;
        setMuteUi(audioState.isMuted());
        boolean onPhone = audioState.getRoute() == CallAudioState.ROUTE_EARPIECE;
        if (mSwitchBtnText != null) {
            mSwitchBtnText.setText(onPhone ? "차량 통화 전환" : "휴대폰 통화 전환");
        }
    }

    // MediaBridge.Listener for right dock mini-player
    @Override public void onConnectionChanged(boolean connected, String status) {}

    @Override
    public void onMetadataChanged(String title, String artist, String album, long durationMs, Bitmap art, String artStatus) {
        if (mMiniTitleView == null) return;
        boolean hasTrack = title != null && !title.isEmpty() && !"재생 중인 미디어 없음".equals(title);
        String key = (title != null ? title.trim() : "") + "\n" + (artist != null ? artist.trim() : "");
        boolean changed = !mLastMiniTrackKey.isEmpty() && !key.equals(mLastMiniTrackKey);
        boolean artNew = !changed && art != null && art != mLastMiniArt;
        mLastMiniTrackKey = key;
        mLastMiniArt = art;
        Runnable apply = () -> {
            if (hasTrack) {
                mMiniTitleView.setText(title);
                mMiniTitleView.setTextColor(0xFFEAF0F5);
                if (art != null) {
                    mMiniArtView.setImageBitmap(art);
                    mMiniArtView.setVisibility(View.VISIBLE);
                    mMiniPlayIcon.setVisibility(View.GONE);
                } else {
                    mMiniArtView.setVisibility(View.GONE);
                    mMiniPlayIcon.setVisibility(View.VISIBLE);
                }
                mMiniPlayBtn.setVisibility(View.VISIBLE);
                mMiniNextBtn.setVisibility(View.VISIBLE);
            } else {
                mMiniTitleView.setText("Off");
                mMiniTitleView.setTextColor(0xFFB5C0CA);
                mMiniArtView.setVisibility(View.GONE);
                mMiniPlayIcon.setVisibility(View.VISIBLE);
                mMiniPlayBtn.setVisibility(View.GONE);
                mMiniNextBtn.setVisibility(View.GONE);
            }
        };
        if (changed && hasTrack) {
            TrackAnim.slideSwapDock(1, apply, mMiniArtView, mMiniTitleView);
        } else {
            apply.run();
            if (artNew) TrackAnim.fadeInArt(mMiniArtView);
        }
    }

    @Override
    public void onPlaybackStateChanged(PlaybackState state) {
        mPlaying = state != null && state.getState() == PlaybackState.STATE_PLAYING;
        if (mMiniPlayBtn != null) {
            mMiniPlayBtn.setImageResource(mPlaying ? R.drawable.ic_pause : R.drawable.ic_play);
        }
    }

    // =========================================================================
    // UI HELPERS
    // =========================================================================
    private ImageView makeAvatarView(int sizeDp) {
        ImageView iv = new ImageView(this);
        iv.setImageResource(R.drawable.ic_ccnc_call_avatar);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        iv.setClipToOutline(true);
        iv.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setOval(0, 0, view.getWidth(), view.getHeight());
            }
        });
        return iv;
    }

    private View makeCcncCallBtn(int iconRes, String label, int bgColor, int heightDp, float textSp, Runnable onClick) {
        LinearLayout btn = new LinearLayout(this);
        btn.setOrientation(LinearLayout.HORIZONTAL);
        btn.setGravity(Gravity.CENTER);
        btn.setBackground(roundRect(bgColor, dp(5), Color.TRANSPARENT, 0));
        btn.setMinimumHeight(dp(heightDp));
        btn.setOnClickListener(v -> {
            TouchBeep.play(this);
            onClick.run();
        });
        if (iconRes != 0) {
            ImageView iv = new ImageView(this);
            iv.setImageResource(iconRes);
            LinearLayout.LayoutParams iLp = new LinearLayout.LayoutParams(dp(20), dp(20));
            iLp.rightMargin = dp(10);
            btn.addView(iv, iLp);
        }
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, textSp);
        tv.setTypeface(mLightTf);
        btn.addView(tv, wrap());
        return btn;
    }

    private ImageButton makeDockIconBtn(int iconRes) {
        ImageButton b = new ImageButton(this);
        b.setImageResource(iconRes);
        b.setBackgroundColor(Color.TRANSPARENT);
        b.setColorFilter(0xFFE6EDF3);
        b.setScaleType(ImageView.ScaleType.FIT_CENTER);
        b.setPadding(dp(35), dp(13), dp(35), dp(13));
        return b;
    }

    private TextView makeChevron() {
        TextView chev = new TextView(this);
        chev.setText("›");
        chev.setTextColor(0xFF9BA8B6);
        chev.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26f);
        chev.setTypeface(mLightTf);
        return chev;
    }

    private ViewOutlineProvider roundOutline(int radiusDp) {
        final int r = dp(radiusDp);
        return new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), r);
            }
        };
    }

    private GradientDrawable roundRect(int fill, int radiusPx, int stroke, int strokeDp) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(fill);
        gd.setCornerRadius(radiusPx);
        if (strokeDp > 0 && stroke != Color.TRANSPARENT) {
            gd.setStroke(Math.max(1, dp(strokeDp)), stroke);
        }
        return gd;
    }

    private LinearLayout.LayoutParams hWeightLp(int left, int right, int height) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, height, 1f);
        lp.leftMargin = left;
        lp.rightMargin = right;
        return lp;
    }

    private LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private FrameLayout.LayoutParams matchMatch() {
        return new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
    }

    private LinearLayout.LayoutParams wrap() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    /** Pure black background with subtle dark blue ambient spotlight behind caller hero. */
    private static final class AmbientCallBackground extends android.graphics.drawable.Drawable {
        private final Paint mPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

        @Override
        public void draw(Canvas canvas) {
            int w = getBounds().width();
            int h = getBounds().height();
            canvas.drawColor(Color.BLACK);
            if (w <= 0 || h <= 0) return;
            mPaint.setShader(new RadialGradient(
                    w * 0.48f, h * 0.42f, Math.max(w, h) * 0.34f,
                    new int[]{0xFF151E2C, 0xFF0A0F18, 0xFF000000},
                    new float[]{0f, 0.55f, 1f},
                    Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, w, h, mPaint);
        }

        @Override public void setAlpha(int alpha) {}
        @Override public void setColorFilter(android.graphics.ColorFilter cf) {}
        @SuppressWarnings("deprecation")
        @Override public int getOpacity() { return android.graphics.PixelFormat.OPAQUE; }
    }
}
