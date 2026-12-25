package com.btbridge.headunit;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Persistent ccNC bottom navigation + mini media bar rendered via TYPE_APPLICATION_OVERLAY
 * whenever another app (Naver Map, Spotify, YouTube, Chrome, etc.) is in the foreground.
 * Auto-hides while BT Headunit itself (MainActivity / InCallActivity) is on screen so the
 * Home carousel stays clean and sub-screens never show a double bottom bar.
 */
public class OverlayDockService extends Service implements MediaBridge.Listener {
    private static final String TAG = "BtHeadunitDock";
    private static final String CHANNEL_ID = "bt_headunit_dock";
    private static final int NOTIF_ID = 1002;

    public static final String ACTION_REFRESH = "com.btbridge.headunit.DOCK_REFRESH";
    public static final String ACTION_RELOAD_LAYOUT = "com.btbridge.headunit.DOCK_RELOAD";
    public static final String EXTRA_OPEN_TAB = "open_tab";

    private static volatile boolean sHostForeground = false;
    private static volatile OverlayDockService sInstance;

    private final Handler mMain = new Handler(Looper.getMainLooper());
    private WindowManager mWm;
    private View mDockView;
    private boolean mAttached = false;
    private MediaBridge mMediaBridge;

    private ImageView mArtView;
    private TextView mTitleView;
    private ImageButton mPlayBtn;
    private String mCurTitle = "재생 중인 미디어 없음";
    private Bitmap mCurArt;
    private String mLastTrackKey = "";
    private Bitmap mLastAppliedArt;
    private boolean mPlaying = false;

    private final Runnable mSyncVisibility = this::applyVisibility;

    public static void setHostForeground(boolean foreground) {
        sHostForeground = foreground;
        OverlayDockService inst = sInstance;
        if (inst != null) {
            inst.mMain.removeCallbacks(inst.mSyncVisibility);
            inst.mMain.postDelayed(inst.mSyncVisibility, foreground ? 60L : 180L);
        }
    }

    public static void ensureRunning(Context ctx) {
        if (ctx == null) return;
        try {
            Intent i = new Intent(ctx, OverlayDockService.class);
            i.setAction(ACTION_REFRESH);
            ctx.startForegroundService(i);
        } catch (Throwable t) {
            Log.w(TAG, "ensureRunning failed: " + t.getMessage());
        }
    }

    public static void reloadLayout(Context ctx) {
        if (ctx == null) return;
        try {
            Intent i = new Intent(ctx, OverlayDockService.class);
            i.setAction(ACTION_RELOAD_LAYOUT);
            ctx.startForegroundService(i);
        } catch (Throwable ignored) {}
    }

    @Override
    public void onCreate() {
        super.onCreate();
        sInstance = this;
        mWm = getSystemService(WindowManager.class);
        createChannel();
        startForeground(NOTIF_ID, buildNotification());

        TouchBeep.init(this);
        mMediaBridge = new MediaBridge(this, this);
        mMediaBridge.start();

        rebuildDockView();
        applyVisibility();
        Log.i(TAG, "OverlayDockService started");
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : ACTION_REFRESH;
        if (ACTION_RELOAD_LAYOUT.equals(action)) {
            rebuildDockView();
        }
        if (mMediaBridge != null) mMediaBridge.refreshLocalSessions();
        applyVisibility();
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        mMain.removeCallbacks(mSyncVisibility);
        detachDock();
        if (mMediaBridge != null) {
            mMediaBridge.destroy();
            mMediaBridge = null;
        }
        if (sInstance == this) sInstance = null;
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void applyVisibility() {
        boolean want = HeadunitPrefs.isExternalDockEnabled(this)
                && Settings.canDrawOverlays(this)
                && !sHostForeground;
        if (want) {
            if (mDockView == null) rebuildDockView();
            attachDock();
        } else {
            detachDock();
        }
    }

    private void rebuildDockView() {
        boolean wasAttached = mAttached;
        detachDock();

        Context uiCtx = HeadunitPrefs.wrapWithDpi(this);
        float d = uiCtx.getResources().getDisplayMetrics().density;

        FrameLayout bar = new FrameLayout(uiCtx);
        bar.setBackgroundColor(0xFF090D12);

        View topLine = new View(uiCtx);
        topLine.setBackgroundColor(0x28FFFFFF);
        bar.addView(topLine, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, Math.round(1f * d)), Gravity.TOP));

        // Left: wide 76dp < | Home | Menu buttons matching MainActivity
        LinearLayout nav = new LinearLayout(uiCtx);
        nav.setOrientation(LinearLayout.HORIZONTAL);
        nav.setGravity(Gravity.CENTER_VERTICAL);
        nav.setPadding(dp(d, 4), 0, 0, 0);

        ImageButton back = makeBareBtn(uiCtx, d, R.drawable.ic_ccnc_back, 25, 12);
        back.setOnClickListener(v -> {
            TouchBeep.play(this);
            injectBackKey();
        });
        nav.addView(back, new LinearLayout.LayoutParams(dp(d, 76), ViewGroup.LayoutParams.MATCH_PARENT));

        ImageButton home = makeBareBtn(uiCtx, d, R.drawable.ic_ccnc_home, 25, 12);
        home.setOnClickListener(v -> {
            TouchBeep.play(this);
            launchHeadunit(null);
        });
        nav.addView(home, new LinearLayout.LayoutParams(dp(d, 76), ViewGroup.LayoutParams.MATCH_PARENT));

        ImageButton menu = makeBareBtn(uiCtx, d, R.drawable.ic_ccnc_menu, 25, 12);
        NavBridgeService.attachMenuLongPress(menu, () -> {
            TouchBeep.play(this);
            launchHeadunit("devices");
        });
        nav.addView(menu, new LinearLayout.LayoutParams(dp(d, 76), ViewGroup.LayoutParams.MATCH_PARENT));

        bar.addView(nav, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.START | Gravity.CENTER_VERTICAL));

        // Right: mini now-playing bar (Art + Title + Play/Pause + Next)
        LinearLayout mini = new LinearLayout(uiCtx);
        mini.setOrientation(LinearLayout.HORIZONTAL);
        mini.setGravity(Gravity.CENTER_VERTICAL);
        mini.setBackgroundColor(0xFF141C24);
        mini.setPadding(dp(d, 6), 0, dp(d, 6), 0);
        mini.setOnClickListener(v -> {
            TouchBeep.play(this);
            launchHeadunit("media");
        });

        mArtView = new ImageView(uiCtx);
        mArtView.setScaleType(ImageView.ScaleType.CENTER_CROP);
        if (mCurArt != null) mArtView.setImageBitmap(mCurArt);
        else mArtView.setImageResource(R.drawable.ic_launcher);
        mini.addView(mArtView, new LinearLayout.LayoutParams(dp(d, 36), dp(d, 36)));

        mTitleView = new TextView(uiCtx);
        mTitleView.setText(mCurTitle);
        mTitleView.setTextColor(uiCtx.getColor(R.color.text_primary));
        mTitleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        mTitleView.setMaxLines(1);
        mTitleView.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams mtLp = new LinearLayout.LayoutParams(dp(d, 132), ViewGroup.LayoutParams.WRAP_CONTENT);
        mtLp.leftMargin = dp(d, 8);
        mini.addView(mTitleView, mtLp);

        mPlayBtn = makeBareBtn(uiCtx, d, mPlaying ? R.drawable.ic_pause : R.drawable.ic_play, 12, 12);
        mPlayBtn.setOnClickListener(v -> {
            TouchBeep.play(this);
            TrackAnim.pulseButton(v);
            if (mMediaBridge != null) mMediaBridge.playPause();
        });
        mini.addView(mPlayBtn, new LinearLayout.LayoutParams(dp(d, 46), dp(d, 46)));

        ImageButton nextBtn = makeBareBtn(uiCtx, d, R.drawable.ic_next, 12, 12);
        nextBtn.setOnClickListener(v -> {
            TouchBeep.play(this);
            TrackAnim.pulseButton(v);
            if (mMediaBridge != null) mMediaBridge.next();
        });
        mini.addView(nextBtn, new LinearLayout.LayoutParams(dp(d, 46), dp(d, 46)));

        bar.addView(mini, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.END | Gravity.CENTER_VERTICAL));

        mDockView = bar;
        if (wasAttached && !sHostForeground && HeadunitPrefs.isExternalDockEnabled(this) && Settings.canDrawOverlays(this)) {
            attachDock();
        }
    }

    private void attachDock() {
        if (mAttached || mDockView == null || mWm == null) return;
        Context uiCtx = HeadunitPrefs.wrapWithDpi(this);
        float d = uiCtx.getResources().getDisplayMetrics().density;
        int heightPx = dp(d, 48);

        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                heightPx,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.BOTTOM;
        try {
            mWm.addView(mDockView, lp);
            mAttached = true;
        } catch (Throwable t) {
            Log.w(TAG, "addView failed: " + t.getMessage());
            mAttached = false;
        }
    }

    private void detachDock() {
        if (!mAttached || mDockView == null || mWm == null) return;
        try {
            mWm.removeView(mDockView);
        } catch (Throwable ignored) {}
        mAttached = false;
    }

    private void launchHeadunit(String openTab) {
        Intent i = new Intent(this, MainActivity.class);
        i.setAction(Intent.ACTION_MAIN);
        if (openTab != null) {
            i.putExtra(EXTRA_OPEN_TAB, openTab);
        } else {
            i.addCategory(Intent.CATEGORY_HOME);
        }
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        try {
            startActivity(i);
        } catch (Throwable t) {
            Log.w(TAG, "launchHeadunit failed: " + t.getMessage());
        }
    }

    private void injectBackKey() {
        new Thread(() -> {
            try {
                new ProcessBuilder("su", "-c", "input keyevent 4").start().waitFor();
            } catch (Throwable t) {
                Log.w(TAG, "injectBackKey failed: " + t.getMessage());
            }
        }, "DockBack").start();
    }

    private ImageButton makeBareBtn(Context ctx, float d, int iconRes, int padHDp, int padVDp) {
        ImageButton b = new ImageButton(ctx);
        b.setImageResource(iconRes);
        b.setScaleType(ImageView.ScaleType.FIT_CENTER);
        int ph = Math.max(0, dp(d, padHDp));
        int pv = Math.max(0, dp(d, padVDp));
        b.setPadding(ph, pv, ph, pv);
        b.setBackgroundColor(Color.TRANSPARENT);
        b.setColorFilter(ctx.getColor(R.color.text_primary));
        return b;
    }

    private static int dp(float density, int v) {
        return Math.round(v * density);
    }

    // MediaBridge.Listener
    @Override
    public void onConnectionChanged(boolean connected, String status) {}

    @Override
    public void onMetadataChanged(String title, String artist, String album, long durationMs, Bitmap art, String artStatus) {
        mCurTitle = title;
        mCurArt = art;
        String key = (title != null ? title.trim() : "") + "\n" + (artist != null ? artist.trim() : "");
        boolean changed = !mLastTrackKey.isEmpty() && !key.equals(mLastTrackKey);
        boolean artNew = !changed && art != null && art != mLastAppliedArt;
        mLastTrackKey = key;
        mLastAppliedArt = art;
        Runnable apply = () -> {
            if (mTitleView != null) mTitleView.setText(title);
            if (mArtView != null) {
                if (art != null) mArtView.setImageBitmap(art);
                else mArtView.setImageResource(R.drawable.ic_launcher);
            }
        };
        if (changed) {
            TrackAnim.slideSwapDock(1, apply, mArtView, mTitleView);
        } else {
            apply.run();
            if (artNew) TrackAnim.fadeInArt(mArtView);
        }
    }

    @Override
    public void onPlaybackStateChanged(PlaybackState state) {
        mPlaying = state != null && state.getState() == PlaybackState.STATE_PLAYING;
        if (mPlayBtn != null) {
            mPlayBtn.setImageResource(mPlaying ? R.drawable.ic_pause : R.drawable.ic_play);
        }
    }

    private void createChannel() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm == null) return;
        NotificationChannel ch = new NotificationChannel(
                CHANNEL_ID, "외부 앱 하단바", NotificationManager.IMPORTANCE_MIN);
        ch.setDescription("다른 앱 사용 중에도 ccNC 하단 바를 유지합니다.");
        ch.setShowBadge(false);
        nm.createNotificationChannel(ch);
    }

    private Notification buildNotification() {
        PendingIntent pi = PendingIntent.getActivity(
                this, 1,
                new Intent(this, MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_launcher)
                .setContentTitle("BT 헤드유닛 하단바")
                .setContentText("외부 앱 하단바 대기 중")
                .setContentIntent(pi)
                .setOngoing(true)
                .build();
    }
}
