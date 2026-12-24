package com.btbridge.headunit;

import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.telecom.Call;
import android.telecom.CallAudioState;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.GridLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.InputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Landscape automotive full-screen incoming/active call UI driven by HeadunitInCallService.
 */
public class InCallActivity extends Activity implements CallStateHub.Listener {
    private TextView mStateView;
    private ImageView mPhotoView;
    private TextView mCallerNameView;
    private TextView mCallerNumberView;
    private TextView mTimerView;
    private TextView mSourceView;
    private Button mAnswerBtn;
    private Button mEndBtn;
    private Button mMuteBtn;
    private Button mSpeakerBtn;
    private Button mHoldBtn;
    private Button mDtmfToggleBtn;
    private View mControlsGrid;
    private GridLayout mDtmfGrid;
    private String mLoadedPhotoUri = "";

    private final ExecutorService mBg = Executors.newSingleThreadExecutor();
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private TouchBeep.TapTracker mTapTracker;
    private final Runnable mTimerTick = new Runnable() {
        @Override
        public void run() {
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
        TouchBeep.init(this);
        mTapTracker = new TouchBeep.TapTracker(this);
        setContentView(buildUi());
        applyImmersiveMode();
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
    }

    @Override
    protected void onPause() {
        OverlayDockService.setHostForeground(false);
        super.onPause();
    }

    @Override
    protected void onStart() {
        super.onStart();
        CallStateHub.addListener(this);
        mHandler.post(mTimerTick);
    }

    @Override
    protected void onStop() {
        mHandler.removeCallbacks(mTimerTick);
        CallStateHub.removeListener(this);
        super.onStop();
    }

    @Override
    protected void onDestroy() {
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

    private View buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.HORIZONTAL);
        root.setGravity(Gravity.CENTER_VERTICAL);
        root.setBackgroundResource(R.drawable.bg_ccnc_root);
        root.setPadding(dp(18), dp(14), dp(18), dp(14));

        // LEFT: Caller identity card
        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        left.setGravity(Gravity.CENTER);
        left.setBackgroundResource(R.drawable.bg_ccnc_card);
        left.setPadding(dp(20), dp(18), dp(20), dp(18));

        LinearLayout badges = new LinearLayout(this);
        badges.setOrientation(LinearLayout.HORIZONTAL);
        badges.setGravity(Gravity.CENTER);
        mSourceView = makePill("HFP 통화", getColor(R.color.accent_soft), getColor(R.color.accent), getColor(R.color.accent));
        badges.addView(mSourceView, wrap());
        mStateView = makePill("대기", getColor(R.color.bg_card_alt), getColor(R.color.stroke_subtle), getColor(R.color.text_primary));
        LinearLayout.LayoutParams sLp = wrap();
        sLp.leftMargin = dp(8);
        badges.addView(mStateView, sLp);
        left.addView(badges, wrap());

        mPhotoView = new ImageView(this);
        mPhotoView.setScaleType(ImageView.ScaleType.CENTER_CROP);
        mPhotoView.setBackground(roundRect(getColor(R.color.bg_card_alt), dp(60), getColor(R.color.stroke_subtle)));
        mPhotoView.setImageResource(R.drawable.ic_launcher);
        mPhotoView.setClipToOutline(true);
        mPhotoView.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setOval(0, 0, view.getWidth(), view.getHeight());
            }
        });
        LinearLayout.LayoutParams photoLp = new LinearLayout.LayoutParams(dp(116), dp(116));
        photoLp.topMargin = dp(18);
        left.addView(mPhotoView, photoLp);

        mCallerNameView = new TextView(this);
        mCallerNameView.setText("알 수 없음");
        mCallerNameView.setTextColor(getColor(R.color.text_primary));
        mCallerNameView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 30);
        mCallerNameView.setTypeface(Typeface.DEFAULT_BOLD);
        mCallerNameView.setGravity(Gravity.CENTER);
        mCallerNameView.setMaxLines(2);
        LinearLayout.LayoutParams callerLp = wrap();
        callerLp.topMargin = dp(14);
        left.addView(mCallerNameView, callerLp);

        mCallerNumberView = new TextView(this);
        mCallerNumberView.setText("");
        mCallerNumberView.setTextColor(getColor(R.color.text_secondary));
        mCallerNumberView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        mCallerNumberView.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams numLp = wrap();
        numLp.topMargin = dp(4);
        left.addView(mCallerNumberView, numLp);

        mTimerView = new TextView(this);
        mTimerView.setText("00:00");
        mTimerView.setTextColor(getColor(R.color.accent));
        mTimerView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        mTimerView.setFontFeatureSettings("tnum");
        LinearLayout.LayoutParams timerLp = wrap();
        timerLp.topMargin = dp(10);
        left.addView(mTimerView, timerLp);

        LinearLayout.LayoutParams leftLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.46f);
        leftLp.rightMargin = dp(10);
        root.addView(left, leftLp);

        // RIGHT: Tactile call controls + Answer/End
        LinearLayout right = new LinearLayout(this);
        right.setOrientation(LinearLayout.VERTICAL);
        right.setGravity(Gravity.CENTER_VERTICAL);
        right.setBackgroundResource(R.drawable.bg_ccnc_card);
        right.setPadding(dp(20), dp(18), dp(20), dp(18));

        // 2x2 Controls Grid
        LinearLayout gridWrap = new LinearLayout(this);
        gridWrap.setOrientation(LinearLayout.VERTICAL);
        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        mMuteBtn = makeControlBtn("음소거");
        mMuteBtn.setOnClickListener(v -> CallStateHub.toggleMute());
        mSpeakerBtn = makeControlBtn("스피커");
        mSpeakerBtn.setOnClickListener(v -> CallStateHub.toggleSpeaker());
        row1.addView(mMuteBtn, hWeightLp(0, dp(6), dp(68)));
        row1.addView(mSpeakerBtn, hWeightLp(dp(6), 0, dp(68)));
        gridWrap.addView(row1, matchWrap());

        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams r2Lp = matchWrap();
        r2Lp.topMargin = dp(12);
        mHoldBtn = makeControlBtn("홀드");
        mHoldBtn.setOnClickListener(v -> CallStateHub.toggleHold());
        mDtmfToggleBtn = makeControlBtn("키패드");
        mDtmfToggleBtn.setOnClickListener(v -> toggleDtmf());
        row2.addView(mHoldBtn, hWeightLp(0, dp(6), dp(68)));
        row2.addView(mDtmfToggleBtn, hWeightLp(dp(6), 0, dp(68)));
        gridWrap.addView(row2, r2Lp);
        mControlsGrid = gridWrap;
        right.addView(mControlsGrid, matchWrap());

        // Optional inline DTMF keypad
        mDtmfGrid = new GridLayout(this);
        mDtmfGrid.setColumnCount(3);
        mDtmfGrid.setVisibility(View.GONE);
        String[] keys = {"1","2","3","4","5","6","7","8","9","*","0","#"};
        for (String k : keys) {
            Button kb = new Button(this);
            kb.setText(k);
            kb.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
            kb.setTypeface(Typeface.DEFAULT_BOLD);
            kb.setTextColor(getColor(R.color.text_primary));
            kb.setBackgroundResource(R.drawable.bg_btn);
            kb.setOnClickListener(v -> CallStateHub.sendDtmf(k.charAt(0)));
            GridLayout.LayoutParams klp = new GridLayout.LayoutParams(
                    GridLayout.spec(GridLayout.UNDEFINED),
                    GridLayout.spec(GridLayout.UNDEFINED, 1f));
            klp.width = 0;
            klp.height = dp(46);
            klp.setMargins(dp(4), dp(3), dp(4), dp(3));
            mDtmfGrid.addView(kb, klp);
        }
        right.addView(mDtmfGrid, matchWrap());

        Button backFromDtmf = makeControlBtn("컨트롤로 돌아가기");
        backFromDtmf.setVisibility(View.GONE);
        backFromDtmf.setTag("dtmf_back");
        backFromDtmf.setOnClickListener(v -> toggleDtmf());
        LinearLayout.LayoutParams bfdLp = matchWrap();
        bfdLp.topMargin = dp(6);
        right.addView(backFromDtmf, bfdLp);

        right.addView(new View(this), new LinearLayout.LayoutParams(1, 0, 1f));

        // Huge Answer / End bar
        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.HORIZONTAL);
        mAnswerBtn = makeBigColorBtn("수신", getColor(R.color.green));
        mAnswerBtn.setOnClickListener(v -> CallStateHub.answer());
        bottom.addView(mAnswerBtn, hWeightLp(0, dp(8), dp(74)));

        mEndBtn = makeBigColorBtn("통화 종료", getColor(R.color.red));
        mEndBtn.setOnClickListener(v -> CallStateHub.rejectOrDisconnect());
        bottom.addView(mEndBtn, hWeightLp(dp(8), 0, dp(74)));
        right.addView(bottom, matchWrap());

        LinearLayout.LayoutParams rightLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.54f);
        rightLp.leftMargin = dp(10);
        root.addView(right, rightLp);
        return root;
    }

    private void toggleDtmf() {
        boolean show = mDtmfGrid.getVisibility() != View.VISIBLE;
        mDtmfGrid.setVisibility(show ? View.VISIBLE : View.GONE);
        mControlsGrid.setVisibility(show ? View.GONE : View.VISIBLE);
        View backBtn = ((ViewGroup) mDtmfGrid.getParent()).findViewWithTag("dtmf_back");
        if (backBtn != null) backBtn.setVisibility(show ? View.VISIBLE : View.GONE);
    }

    @Override
    public void onCallsChanged(Call primaryCall, int state) {
        if (primaryCall == null || state == Call.STATE_DISCONNECTED) {
            mStateView.setText("통화 종료됨");
            mHandler.postDelayed(() -> {
                if (CallStateHub.getPrimaryCall() == null && !isFinishing()) {
                    finish();
                }
            }, 600L);
            return;
        }
        mStateView.setText(CallStateHub.stateLabel(state));
        final String number = CallStateHub.callNumber(primaryCall);
        final String name = CallStateHub.callerName(this, primaryCall);
        mCallerNameView.setText(name);
        if (!number.isEmpty() && !number.equals(name)) {
            mCallerNumberView.setText(number);
            mCallerNumberView.setVisibility(View.VISIBLE);
        } else {
            mCallerNumberView.setText("");
            mCallerNumberView.setVisibility(View.GONE);
        }

        mBg.execute(() -> {
            CallStateHub.ContactInfo ci = CallStateHub.lookupContact(this, number);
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
                if (finalBmp != null) {
                    mPhotoView.setImageBitmap(finalBmp);
                } else {
                    mPhotoView.setImageResource(R.drawable.ic_launcher);
                }
            });
        });

        boolean isHfp = primaryCall.getDetails().getAccountHandle() != null
                && "com.android.bluetooth".equals(
                primaryCall.getDetails().getAccountHandle().getComponentName().getPackageName());
        mSourceView.setText(isHfp ? "HFP 블루투스 통화" : "기본 통화");

        if (state == Call.STATE_RINGING) {
            mAnswerBtn.setVisibility(View.VISIBLE);
            mEndBtn.setText("거절");
            ((LinearLayout.LayoutParams) mEndBtn.getLayoutParams()).leftMargin = dp(8);
        } else {
            mAnswerBtn.setVisibility(View.GONE);
            mEndBtn.setText("통화 종료");
            ((LinearLayout.LayoutParams) mEndBtn.getLayoutParams()).leftMargin = 0;
        }
        mHoldBtn.setText(state == Call.STATE_HOLDING ? "복귀" : "홀드");
        updateTimer();
    }

    @Override
    public void onAudioStateChanged(CallAudioState audioState) {
        if (audioState == null) return;
        styleToggle(mMuteBtn, audioState.isMuted(), "음소거 ON", "음소거");
        boolean spk = audioState.getRoute() == CallAudioState.ROUTE_SPEAKER;
        styleToggle(mSpeakerBtn, spk, "스피커 ON", "스피커");
    }

    private void styleToggle(Button btn, boolean on, String onText, String offText) {
        btn.setText(on ? onText : offText);
        btn.setBackground(roundRect(on ? getColor(R.color.accent) : getColor(R.color.bg_button), dp(16),
                on ? getColor(R.color.accent) : getColor(R.color.stroke_subtle)));
        btn.setTextColor(on ? Color.WHITE : getColor(R.color.text_primary));
    }

    private void updateTimer() {
        Call c = CallStateHub.getPrimaryCall();
        if (c == null || c.getDetails() == null || c.getDetails().getState() != Call.STATE_ACTIVE) {
            mTimerView.setText(c != null && c.getDetails().getState() == Call.STATE_RINGING ? "벨 울리는 중" : "");
            return;
        }
        long connectMs = c.getDetails().getConnectTimeMillis();
        if (connectMs <= 0L) {
            mTimerView.setText("00:00");
            return;
        }
        long sec = Math.max(0L, (System.currentTimeMillis() - connectMs) / 1000L);
        mTimerView.setText(String.format("%02d:%02d", sec / 60L, sec % 60L));
    }

    private TextView makePill(String text, int bg, int stroke, int textColor) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(textColor);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setPadding(dp(12), dp(5), dp(12), dp(5));
        tv.setBackground(roundRect(bg, dp(999), stroke));
        return tv;
    }

    private Button makeControlBtn(String text) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextColor(getColor(R.color.text_primary));
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setBackground(roundRect(getColor(R.color.bg_button), dp(16), getColor(R.color.stroke_subtle)));
        return b;
    }

    private Button makeBigColorBtn(String text, int bgColor) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setBackground(roundRect(bgColor, dp(20), bgColor));
        return b;
    }

    private GradientDrawable roundRect(int color, int radius, int strokeColor) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(radius);
        d.setStroke(dp(1), strokeColor);
        return d;
    }

    private LinearLayout.LayoutParams wrap() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private LinearLayout.LayoutParams hWeightLp(int left, int right, int height) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, height, 1f);
        lp.leftMargin = left;
        lp.rightMargin = right;
        return lp;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
