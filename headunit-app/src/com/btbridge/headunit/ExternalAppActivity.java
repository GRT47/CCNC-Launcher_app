package com.btbridge.headunit;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.SurfaceTexture;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.speech.RecognizerIntent;
import android.telecom.Call;
import android.telecom.CallAudioState;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;

import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Hosts an external Android app (Naver Map, Spotify, Chrome, YouTube, etc.) inside an isolated
 * VirtualDisplay ("BtHeadunitExt") managed by RootMapDisplay:
 *  - In non-overlapping dock mode, reserves the exact bottom 48dp for the opaque ccNC dock so
 *    bottom app bars (e.g., Spotify tabs, Chrome bar) are never covered.
 *  - When Naver Map Safety-Driving Mode is detected via NavBridgeService, dynamically extends
 *    the VirtualDisplay by Naver Map's exact bottom bar height, clips it behind the ccNC dock,
 *    and merges navigation controls into ONE unified ccNC bottom bar:
 *      * No destination (안전운행): [ 안내종료 ] [ ▲ 지북로 ] [ ≡ ]
 *      * Active destination (경로안내): ( × ) [ 11 km  10:05 PM | 🏁 목적지 ] ( ≡ )
 *  - Applies per-app custom densityDpi without modifying system density or flickering SystemUI.
 */
public class ExternalAppActivity extends Activity
        implements MediaBridge.Listener, LiveDisplayBridge.ExtListener, NavBridgeService.Listener, CallStateHub.Listener {
    public static final String EXTRA_PKG = "ext_pkg";
    public static final String EXTRA_ACTIVITY = "ext_activity";
    public static final String EXTRA_URI = "ext_uri";
    public static final String EXTRA_LABEL = "ext_label";
    public static final String EXTRA_FORCE_URI = "ext_force_uri";
    public static final String EXTRA_AUTO_START = "ext_auto_start";
    public static final String EXTRA_OPEN_NAV_SETTINGS = "ext_open_nav_settings";
    public static final String EXTRA_PREVIEW_CALL_DOCK = "preview_call_dock";
    public static final String EXTRA_PREVIEW_MEDIA_CARD = "preview_media_card";
    public static final String EXTRA_PREVIEW_MEDIA_MODE = "preview_media_mode"; // "card" | "split" | "off"
    public static final String EXTRA_PREVIEW_ROUTE_TBT = "preview_route_tbt";
    private static final String KEY_MAP_MEDIA_COLLAPSED = "ccnc_map_media_collapsed";
    private static final int REQ_VOICE_SEARCH = 201;

    private final Handler mMain = new Handler(Looper.getMainLooper());

    private String mPkg = "";
    private String mActivity = "";
    private String mUri = "";
    private String mLabel = "";
    private boolean mForceUri = false;
    private boolean mShowBuiltInDock = true;
    private boolean mFallbackDone = false;

    private boolean mLastHudLogOn = false;
    private String mLastHudLogReason = "";
    private FrameLayout mDisplayArea;
    private TextureView mTextureView;
    private Surface mExtSurface;
    private int mDisplayAreaW = 0;
    private int mDisplayAreaH = 0;
    private int mSurfW = 0;
    private int mSurfH = 0;
    private int mCurrentCropPx = 0;
    private long mLastResizeMs = 0L;
    private boolean mAppDispatched = false;
    private boolean mLoadingHidden = false;
    private int mFramesSinceShown = 0;
    private boolean mNavBridgeActive = false;
    private boolean mDrawerOpen = false;
    private boolean mSwallowingEndTap = false;
    private boolean mTempRevealOverlay = false;
    private boolean mRevealSawLeave = false;
    private long mAutoStartUntilMs = 0L;
    private int mSelectedRouteIdx = 0;
    private String mLastRouteKey = "";
    private String mLastHudSpeed = null;
    private String mLastHudLimit = null;
    private String mLastHudCamKey = null;
    private String mLastHudT1Key = null;
    private String mLastHudT2Key = null;
    private String mLastHudLane = null;
    private String mLastHudLanePayload = null;
    private String mLastHudTurnPayload = null;
    private String mLastHudSafetyKey = null;
    private boolean mLastHudIsRoute = false;
    private boolean mCompassRegistered = false;
    private Typeface mLightTf;
    private Typeface mMedTf;
    private LocationManager mLocationManager;
    private final SimpleDateFormat mTimeFmt = new SimpleDateFormat("h:mm", Locale.US);
    private final SimpleDateFormat mAmPmFmt = new SimpleDateFormat("a", Locale.US);

    private LinearLayout mLoadingOverlay;
    private ImageView mLoadIcon;
    private TextView mLoadLabel;
    private View mDockBar;

    // Full ccNC Navigation HUD Overlay (exact match to Kia/Hyundai ccNC reference)
    private FrameLayout mDrivingHud;
    private TextView mHudCompassLbl;
    private CompassNeedleView mHudCompassIv;
    private TextView mHudSpeedView;
    private SafetyEnforcementView mHudSafetyBadge;
    private TextView mHudClockTime;
    private TextView mHudClockAmPm;
    private LinearLayout mHudTurn2Card;
    private TurnArrowView mHudTurn2Arrow;
    private TextView mHudTurn2DistView;
    private TextView mHudTurn2UnitView;
    private LinearLayout mHudTurn1Card;
    private TurnArrowView mHudTurn1Arrow;
    private TextView mHudTurn1DistView;
    private TextView mHudTurn1UnitView;
    private TextView mHudTurn1RoadView;
    private LinearLayout mHudLaneCard;
    private LaneArrowsView mHudLaneArrowsView;
    private TextView mHudLaneDistView;
    private final Runnable mLanePushRunnable = () -> mMain.post(() -> {
        if (mDrivingHud != null && mDrivingHud.getVisibility() == View.VISIBLE) {
            NavBridgeService.SafeDriveState st = NavBridgeService.getLastState();
            updateSafetyBadge(st);
            updateTurnCards(st);
            updateLaneCard(st);
        }
    });

    // Full ccNC Route Proposal Overlay (Image 1: 경로 제안)
    private FrameLayout mPreviewHud;
    private LinearLayout mPreviewRowsBox;
    private TextView mPreviewOtherBtn;
    private boolean mPreviewShowAllRoutes = false;
    private TextView mPreviewClockTime;
    private TextView mPreviewClockAmPm;
    private TextView mRestoreHudChip;

    // Unified ccNC dock views
    private View mDockTopLine;
    private LinearLayout mDockLeftGroup;
    private LinearLayout mDockMiniGroup;
    private LinearLayout mDockCallGroup;
    private LinearLayout mCallDockTexts;
    private ImageView mCallDockAvatar;
    private TextView mCallDockName;
    private ImageView mCallDockStatusIcon;
    private TextView mCallDockTimer;
    private FrameLayout mCallDockMuteBtn;
    private ImageView mCallDockMuteIcon;
    private String mCallDockPhotoUri = "";
    private boolean mCallDockEndedGrace = false;
    private boolean mPreviewCallDock = false;
    private boolean mPreviewCallMuted = false;
    private final Runnable mHideCallDockAfterEnd = () -> {
        mCallDockEndedGrace = false;
        updateDockCallVisibility(false);
    };
    private boolean mDockFloating = false;
    private ImageButton mNavBackBtn;
    private ImageButton mNavHomeBtn;
    private ImageButton mNavMenuBtn;
    private LinearLayout mBridgeCenterBar;
    private View mIdleSpacer;

    // Route Proposal dock controls ([ ▲ 안내 시작 ] [ 경로 탐색 옵션 ] [ 다른 경로 ])
    private LinearLayout mPreviewDockGroup;
    private TextView mPreviewStartText;
    private static final long PREVIEW_AUTO_START_MS = 5000L;
    private long mPreviewAutoStartAtMs = 0L;
    private boolean mPreviewAutoStartFired = false;
    private boolean mPreviewAutoStartCancelled = false;
    private final Runnable mPreviewCountdownTick = new Runnable() {
        @Override
        public void run() {
            if (!isPreviewAutoStartEligible() || mPreviewAutoStartFired
                    || mPreviewAutoStartCancelled || mPreviewAutoStartAtMs <= 0L) {
                if (!isPreviewAutoStartEligible()) {
                    stopPreviewAutoStart(true);
                }
                return;
            }
            long remMs = mPreviewAutoStartAtMs - SystemClock.uptimeMillis();
            if (remMs <= 0L) {
                mPreviewAutoStartAtMs = 0L;
                mPreviewAutoStartFired = true;
                updatePreviewStartLabel(0);
                boolean clicked = NavBridgeService.clickStartRoute();
                android.util.Log.i("BtHeadunitExt", "Preview 5s idle auto-start -> clicked=" + clicked);
                if (clicked) {
                    mMain.postDelayed(NavBridgeService::requestScan, 450L);
                } else {
                    mTempRevealOverlay = false;
                }
                return;
            }
            int sec = Math.max(1, Math.min(5, (int) Math.ceil(remMs / 1000.0)));
            updatePreviewStartLabel(sec);
            mMain.postDelayed(this, 200L);
        }
    };
    // Search Results dock controls ([ 목적지 설정 ] [ 경유지 추가 ] [ 위치 저장 ] [ 선택지 주변 검색 ])
    private LinearLayout mSearchResultDockGroup;
    private TextView mSearchSaveDockBtn;
    private CcncSearchOverlay mSearchOverlay;
    private CcncNavSettingsView mNavSettingsView;
    private boolean mOpenNavSettingsOnStart = false;
    private boolean mNavSettingsFromLauncher = false;
    private boolean mWasRouteGuidance = false;
    private boolean mLeftSafeForSearch = false;
    private long mLastNavLaunchMs = 0L;
    private long mLastCancelMs = 0L;
    private boolean mReenterSafeScheduled = false;
    private int mReenterSafeAttempts = 0;
    private final Runnable mReenterSafeRunnable = () -> {
        mReenterSafeScheduled = false;
        if (isFinishing() || isDestroyed()) return;
        if (!HeadunitPrefs.NAVER_MAP_PKG.equals(mPkg) || !HeadunitPrefs.isNaverSafeDriveEnabled(this)) return;
        if (mTempRevealOverlay) return;
        if (mSearchOverlay != null && mSearchOverlay.isShowing()) return;
        if (mNavSettingsView != null && mNavSettingsView.isShowing()) return;
        NavBridgeService.SafeDriveState cur = NavBridgeService.getLastState();
        if (cur != null && (cur.active || cur.isRoutePreview || cur.drawerOpen)) return;
        if (mExtSurface == null || !mExtSurface.isValid() || mSurfW < 200 || mSurfH < 150) return;
        mReenterSafeAttempts++;
        reenterSafeDrivingNow("watchdog_attempt=" + mReenterSafeAttempts);
    };

    private void reenterSafeDrivingNow(String reason) {
        mMain.removeCallbacks(mReenterSafeRunnable);
        stopPreviewAutoStart(true);
        mReenterSafeScheduled = false;
        if (isFinishing() || isDestroyed()) return;
        if (!HeadunitPrefs.NAVER_MAP_PKG.equals(mPkg) || !HeadunitPrefs.isNaverSafeDriveEnabled(this)) return;
        if (mExtSurface == null || !mExtSurface.isValid() || mSurfW < 200 || mSurfH < 150) return;
        mLeftSafeForSearch = false;
        mLastNavLaunchMs = SystemClock.uptimeMillis();
        android.util.Log.i("BtHeadunitExt", "Re-entering Safe-Driving Mode (" + reason + ")");
        String safeUri = "nmap://navigation?appname=" + getPackageName();
        LiveDisplayBridge.openExtApp(ExternalAppActivity.this, mExtSurface,
                mSurfW, mSurfH, effectiveTargetDpi(), HeadunitPrefs.NAVER_MAP_PKG, "", safeUri, true);
        mMain.postDelayed(NavBridgeService::requestScan, 650L);
    }

    private void handleNavBackAction() {
        if (mNavSettingsView != null && mNavSettingsView.isShowing()) {
            mNavSettingsView.close();
            if (mNavSettingsFromLauncher) {
                mNavSettingsFromLauncher = false;
                returnToHeadunit("nav");
                return;
            }
            applyHudVisualPrefs();
            NavBridgeService.requestScan();
            return;
        }
        if (mSearchOverlay != null && mSearchOverlay.isShowing()) {
            mSearchOverlay.handleBack();
            return;
        }
        NavBridgeService.SafeDriveState st = NavBridgeService.getLastState();
        if (mTempRevealOverlay) {
            if (st != null && st.drawerOpen) {
                LiveDisplayBridge.injectBack();
                return;
            }
            mTempRevealOverlay = false;
            mRevealSawLeave = false;
            if (HeadunitPrefs.NAVER_MAP_PKG.equals(mPkg)
                    && HeadunitPrefs.isNaverSafeDriveEnabled(this)
                    && !NavBridgeService.isSafeDriveOrRouteActive()) {
                mReenterSafeAttempts = 0;
                reenterSafeDrivingNow("exit_reveal");
            } else {
                NavBridgeService.requestScan();
            }
            return;
        }
        // In Safe-Driving Mode, never let Back exit Naver Map into the phone Discovery/Explore screen.
        if (HeadunitPrefs.NAVER_MAP_PKG.equals(mPkg)
                && HeadunitPrefs.isNaverSafeDriveEnabled(this)
                && (st == null || (!st.drawerOpen && !st.isRoutePreview))) {
            returnToHeadunit(null);
            return;
        }
        LiveDisplayBridge.injectBack();
    }
    private boolean mSearchDockActive = false;
    private String mActiveDestName = "";
    private double mActiveDestLat = 0.0;
    private double mActiveDestLng = 0.0;
    private final Runnable mSearchPushRunnable = () -> mMain.post(() -> {
        if (mSearchOverlay != null) {
            mSearchOverlay.onSearchPayloadFromHook(MapDisplayProvider.sSearchData, MapDisplayProvider.sSearchTimeMs);
        }
    });

    // Safety-driving mode (no destination) controls
    private LinearLayout mSafeDriveGroup;
    private Button mBridgeEndBtn;
    private TextView mBridgeAddrView;
    private ImageButton mBridgeMapMenuBtn;

    // Route-guidance mode (destination set — Hyundai/Kia ccNC pill layout)
    private LinearLayout mRouteGroup;
    private ImageButton mRouteCancelCircleBtn;
    private LinearLayout mRouteDistBox;
    private TextView mRouteDistValView;
    private TextView mRouteDistUnitView;
    private LinearLayout mRouteEtaBox;
    private TextView mRouteEtaTimeView;
    private TextView mRouteEtaAmPmView;
    private View mRouteDivider;
    private ImageView mRouteFlagIv;
    private TextView mRouteDestView;
    private ImageButton mRouteMapMenuBtn;

    // Mini media views (right side)
    private TextView mTitleView;
    private TextView mArtistView;
    private ImageView mArtView;
    private ImageButton mPlayBtn;

    private MediaBridge mMediaBridge;
    private String mCurTitle = "재생 중인 미디어 없음";
    private String mCurArtist = "";
    private Bitmap mCurArt;
    private long mCurDurationMs = 0L;
    private PlaybackState mLastPlaybackState;
    private boolean mPlaying = false;

    // Right-side split Media Card on map screen (matched to ccNC split-screen media widget)
    private LinearLayout mHudMediaCard;
    private FrameLayout mHudMediaHead;
    private FrameLayout mHudMediaArtWrap;
    private TextView mHudMediaSource;
    private ImageView mHudMediaArt;
    private CcncMediaPlaceholderView mHudMediaPlaceholder;
    private TextView mHudMediaTitle;
    private TextView mHudMediaArtist;
    private LinearLayout mHudMediaCtrlRow;
    private ImageButton mHudMediaPrevBtn;
    private ImageButton mHudMediaPlayBtn;
    private ImageButton mHudMediaNextBtn;
    private FrameLayout mHudMediaProgTrack;
    private View mHudMediaProgFill;
    private LinearLayout mHudMediaTimeRow;
    private TextView mHudMediaPos;
    private TextView mHudMediaDur;
    private FrameLayout mHudMediaChip;
    private boolean mMediaCardCollapsed = false;
    private boolean mHudMediaCompact = false;
    private boolean mPreviewMediaCard = false;
    private boolean mPreviewRouteTbt = false;
    private int mPreviewMediaModeOverride = -1;

    // True ccNC right-side Split-Screen Media Panel (280dp flush-right beside resized mDisplayArea)
    private LinearLayout mSplitMediaPanel;
    private FrameLayout mSplitMediaArtWrap;
    private TextView mSplitMediaSource;
    private ImageView mSplitMediaArt;
    private CcncMediaPlaceholderView mSplitMediaPlaceholder;
    private TextView mSplitMediaTitle;
    private TextView mSplitMediaArtist;
    private ImageButton mSplitMediaPlayBtn;
    private FrameLayout mSplitMediaProgTrack;
    private View mSplitMediaProgFill;
    private TextView mSplitMediaPos;
    private TextView mSplitMediaDur;
    private FrameLayout mSplitReopenChip;
    private int mCurrentDisplayRightMarginPx = -1;
    private boolean mHostNotFocusable = false;
    private String mLastMediaTrackKey = "";
    private Bitmap mLastAppliedMediaArt;
    private int mPendingTrackDir = 0;
    private long mPendingTrackDirAtMs = 0L;

    private OnBackInvokedCallback mBackCallback;
    private boolean mBackCbRegistered = false;

    private final Runnable mHideLoadingFallback = this::hideLoadingOverlay;
    private final Runnable mClockTick = new Runnable() {
        @Override
        public void run() {
            updateHudClocks();
            updateCallDockTimer();
            updateHudMediaProgress();
            mMain.postDelayed(this, 1000L);
        }
    };
    private final LocationListener mBearingListener = new LocationListener() {
        @Override
        public void onLocationChanged(Location loc) {
            if (loc != null && loc.hasBearing()) {
                updateCompassHeading(loc.getBearing());
            }
        }
    };

    public static void launch(Context ctx, String pkg, String activity, String uri, String label, boolean forceUri) {
        Intent i = new Intent(ctx, ExternalAppActivity.class);
        i.putExtra(EXTRA_PKG, pkg != null ? pkg : "");
        i.putExtra(EXTRA_ACTIVITY, activity != null ? activity : "");
        i.putExtra(EXTRA_URI, uri != null ? uri : "");
        i.putExtra(EXTRA_LABEL, label != null ? label : "");
        i.putExtra(EXTRA_FORCE_URI, forceUri);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        ctx.startActivity(i);
    }

    public static void launchDestination(Context ctx, String uri, boolean autoStart) {
        Intent i = new Intent(ctx, ExternalAppActivity.class);
        i.putExtra(EXTRA_PKG, HeadunitPrefs.NAVER_MAP_PKG);
        i.putExtra(EXTRA_ACTIVITY, "");
        i.putExtra(EXTRA_URI, uri != null ? uri : "");
        i.putExtra(EXTRA_LABEL, "네이버지도");
        i.putExtra(EXTRA_FORCE_URI, true);
        i.putExtra(EXTRA_AUTO_START, autoStart);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        ctx.startActivity(i);
    }

    private int mSysDensityDpi = 0;
    private int mSysScreenW = 0;
    private int mSysScreenH = 0;
    private final Runnable mRecreateForConfig = () -> {
        if (!isFinishing() && !isDestroyed()) {
            recreate();
        }
    };

    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(HeadunitPrefs.wrapWithDpi(newBase));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Configuration sysCfg = getApplicationContext().getResources().getConfiguration();
        mSysDensityDpi = sysCfg.densityDpi;
        mSysScreenW = sysCfg.screenWidthDp;
        mSysScreenH = sysCfg.screenHeightDp;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        TouchBeep.init(this);
        readTargetIntent(getIntent());
        syncWindowFocusFlag();

        mLightTf = Typeface.create("sans-serif-light", Typeface.NORMAL);
        mMedTf = Typeface.create("sans-serif-medium", Typeface.NORMAL);
        mLocationManager = getSystemService(LocationManager.class);
        mMediaCardCollapsed = getSharedPreferences(HeadunitPrefs.PREFS, MODE_PRIVATE)
                .getBoolean(KEY_MAP_MEDIA_COLLAPSED, false);
        mShowBuiltInDock = HeadunitPrefs.isExternalDockEnabled(this)
                && HeadunitPrefs.isDockNoOverlapEnabled(this);

        if (Build.VERSION.SDK_INT >= 33) {
            mBackCallback = this::handleNavBackAction;
        }

        setContentView(buildUi());
        applyImmersiveMode();
        updateLoadingUi();

        mMediaBridge = new MediaBridge(this, this);
        mMediaBridge.start();

        LiveDisplayBridge.setExtListener(this);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        readTargetIntent(intent);

        boolean wantDock = HeadunitPrefs.isExternalDockEnabled(this)
                && HeadunitPrefs.isDockNoOverlapEnabled(this);
        if (wantDock != mShowBuiltInDock) {
            mShowBuiltInDock = wantDock;
            if (mDockBar != null) mDockBar.setVisibility(mShowBuiltInDock ? View.VISIBLE : View.GONE);
            OverlayDockService.setHostForeground(mShowBuiltInDock);
            ActiveCallOverlay.setSuppressedByMap(isMapScreen() && mShowBuiltInDock);
        }
        int wantDaBottom = displayAreaBottomMargin();
        if (mDisplayArea != null && mDisplayArea.getLayoutParams() instanceof FrameLayout.LayoutParams) {
            FrameLayout.LayoutParams daLp = (FrameLayout.LayoutParams) mDisplayArea.getLayoutParams();
            if (daLp.bottomMargin != wantDaBottom) {
                daLp.bottomMargin = wantDaBottom;
                mDisplayArea.setLayoutParams(daLp);
            }
        }

        mFallbackDone = false;
        mAppDispatched = false;
        mLoadingHidden = false;
        mFramesSinceShown = 0;
        mTempRevealOverlay = false;
        mRevealSawLeave = false;
        mSelectedRouteIdx = 0;
        mLastRouteKey = "";
        MapDisplayProvider.sHideExtOverlay = false;
        if (mSearchOverlay != null) mSearchOverlay.hide();
        if (mNavSettingsView != null) mNavSettingsView.close();
        hideHudOverlays();
        applyBridgeUi(NavBridgeService.SafeDriveState.inactive());
        applyTextureCrop(0, true);
        updateLoadingUi();
        if (mLoadingOverlay != null) {
            mLoadingOverlay.setAlpha(1f);
            mLoadingOverlay.setVisibility(View.VISIBLE);
        }

        if (mExtSurface != null && mExtSurface.isValid() && mSurfW >= 200 && mSurfH >= 150) {
            openTargetOnExt();
        }
        NavBridgeService.requestScan();
        applyHudVisualPrefs();
        if (mOpenNavSettingsOnStart && mNavSettingsView != null) {
            mOpenNavSettingsOnStart = false;
            mMain.postDelayed(() -> {
                if (mDrivingHud != null) mDrivingHud.setVisibility(View.GONE);
                if (mPreviewHud != null) mPreviewHud.setVisibility(View.GONE);
                if (mSearchOverlay != null) mSearchOverlay.hide();
                updateMapMediaLayout();
                mNavSettingsView.open(0);
            }, 200L);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        LiveDisplayBridge.setExtListener(this);
        NavBridgeService.setListener(this);
        MapDisplayProvider.sLaneListener = mLanePushRunnable;
        MapDisplayProvider.sSearchListener = mSearchPushRunnable;
        OverlayDockService.setHostForeground(mShowBuiltInDock);
        ActiveCallOverlay.setSuppressedByMap(isMapScreen() && mShowBuiltInDock);
        CallStateHub.addListener(this);
        if (mPreviewCallDock) {
            showCallDockPreview();
        }
        if (mPreviewMediaCard) {
            applyPreviewRouteTbt();
            syncHudMediaCard();
        }
        updateMapMediaLayout();
        if (mMediaBridge != null) mMediaBridge.refreshLocalSessions();
        updateBackCallback(true);
        applyImmersiveMode();
        updateHudClocks();
        mMain.removeCallbacks(mClockTick);
        mMain.postDelayed(mClockTick, 1000L);
        startCompassUpdates();
        if (mExtSurface != null && mExtSurface.isValid() && mSurfW >= 200 && mSurfH >= 150) {
            int dpi = effectiveTargetDpi();
            if (!mAppDispatched) {
                openTargetOnExt();
            } else {
                LiveDisplayBridge.setExtSurface(mExtSurface, mSurfW, mSurfH, dpi);
            }
        }
        NavBridgeService.requestScan();
        applyHudVisualPrefs();
        if (mOpenNavSettingsOnStart && mNavSettingsView != null) {
            mOpenNavSettingsOnStart = false;
            mMain.postDelayed(() -> {
                if (mDrivingHud != null) mDrivingHud.setVisibility(View.GONE);
                if (mPreviewHud != null) mPreviewHud.setVisibility(View.GONE);
                if (mSearchOverlay != null) mSearchOverlay.hide();
                updateMapMediaLayout();
                mNavSettingsView.open(0);
            }, 200L);
        }
    }

    @Override
    protected void onPause() {
        mMain.removeCallbacks(mClockTick);
        mMain.removeCallbacks(mHideCallDockAfterEnd);
        mMain.removeCallbacks(mReenterSafeRunnable);
        stopPreviewAutoStart(true);
        mReenterSafeScheduled = false;
        stopCompassUpdates();
        MapDisplayProvider.sHideExtOverlay = false;
        mTempRevealOverlay = false;
        mRevealSawLeave = false;
        updateBackCallback(false);
        if (MapDisplayProvider.sLaneListener == mLanePushRunnable) {
            MapDisplayProvider.sLaneListener = null;
        }
        if (MapDisplayProvider.sSearchListener == mSearchPushRunnable) {
            MapDisplayProvider.sSearchListener = null;
        }
        CallStateHub.removeListener(this);
        ActiveCallOverlay.setSuppressedByMap(false);
        NavBridgeService.setListener(null);
        OverlayDockService.setHostForeground(false);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        mMain.removeCallbacks(mRecreateForConfig);
        mMain.removeCallbacks(mHideLoadingFallback);
        mMain.removeCallbacks(mClockTick);
        mMain.removeCallbacks(mReenterSafeRunnable);
        stopPreviewAutoStart(true);
        mReenterSafeScheduled = false;
        stopCompassUpdates();
        MapDisplayProvider.sHideExtOverlay = false;
        NavBridgeService.setListener(null);
        if (LiveDisplayBridge.isDaemonAlive()) {
            LiveDisplayBridge.setExtSurface(null, 0, 0, 0);
        }
        LiveDisplayBridge.setExtListener(null);
        if (mExtSurface != null) {
            mExtSurface.release();
            mExtSurface = null;
        }
        if (mMediaBridge != null) {
            mMediaBridge.destroy();
            mMediaBridge = null;
        }
        if (mSearchOverlay != null) {
            mSearchOverlay.destroy();
            mSearchOverlay = null;
        }
        super.onDestroy();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_VOICE_SEARCH && resultCode == RESULT_OK && data != null && mSearchOverlay != null) {
            ArrayList<String> matches = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
            if (matches != null && !matches.isEmpty()) {
                mSearchOverlay.onVoiceResult(matches.get(0));
            }
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) applyImmersiveMode();
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        boolean changed = newConfig.densityDpi != mSysDensityDpi
                || newConfig.screenWidthDp != mSysScreenW
                || newConfig.screenHeightDp != mSysScreenH;
        if (changed && !isFinishing() && !isDestroyed()) {
            mSysDensityDpi = newConfig.densityDpi;
            mSysScreenW = newConfig.screenWidthDp;
            mSysScreenH = newConfig.screenHeightDp;
            mMain.removeCallbacks(mRecreateForConfig);
            mMain.postDelayed(mRecreateForConfig, 150L);
        }
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            LiveDisplayBridge.injectBack();
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    private void updateBackCallback(boolean register) {
        if (Build.VERSION.SDK_INT < 33 || mBackCallback == null) return;
        if (register && !mBackCbRegistered) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    OnBackInvokedDispatcher.PRIORITY_DEFAULT, mBackCallback);
            mBackCbRegistered = true;
        } else if (!register && mBackCbRegistered) {
            getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(mBackCallback);
            mBackCbRegistered = false;
        }
    }

    private void applyImmersiveMode() {
        WindowInsetsController ctrl = getWindow().getInsetsController();
        if (ctrl != null) {
            ctrl.hide(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
            ctrl.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        }
    }

    private void readTargetIntent(Intent intent) {
        if (intent == null) return;
        String pkg = intent.getStringExtra(EXTRA_PKG);
        if (pkg != null) mPkg = pkg;
        String act = intent.getStringExtra(EXTRA_ACTIVITY);
        mActivity = act != null ? act : "";
        String uri = intent.getStringExtra(EXTRA_URI);
        mUri = uri != null ? uri : "";
        String lbl = intent.getStringExtra(EXTRA_LABEL);
        mLabel = (lbl != null && !lbl.isEmpty()) ? lbl : HeadunitPrefs.getAppLabel(this, mPkg);
        mForceUri = intent.getBooleanExtra(EXTRA_FORCE_URI, false);
        mAutoStartUntilMs = intent.getBooleanExtra(EXTRA_AUTO_START, false)
                ? (SystemClock.uptimeMillis() + 15000L) : 0L;
        mOpenNavSettingsOnStart = intent.getBooleanExtra(EXTRA_OPEN_NAV_SETTINGS, false);
        mNavSettingsFromLauncher = mOpenNavSettingsOnStart;
        mPreviewCallDock = intent.getBooleanExtra(EXTRA_PREVIEW_CALL_DOCK, false);
        mPreviewMediaCard = intent.getBooleanExtra(EXTRA_PREVIEW_MEDIA_CARD, false);
        mPreviewRouteTbt = intent.getBooleanExtra(EXTRA_PREVIEW_ROUTE_TBT, false);
        String pmm = intent.getStringExtra(EXTRA_PREVIEW_MEDIA_MODE);
        if ("split".equals(pmm)) mPreviewMediaModeOverride = HeadunitPrefs.MAP_MEDIA_MODE_SPLIT;
        else if ("card".equals(pmm)) mPreviewMediaModeOverride = HeadunitPrefs.MAP_MEDIA_MODE_CARD;
        else if ("off".equals(pmm)) mPreviewMediaModeOverride = HeadunitPrefs.MAP_MEDIA_MODE_OFF;
        else mPreviewMediaModeOverride = -1;
        if (mUri.startsWith("nmap://navigation")) {
            try {
                Uri nu = Uri.parse(mUri);
                String dn = nu.getQueryParameter("dname");
                String dl = nu.getQueryParameter("dlat");
                String dg = nu.getQueryParameter("dlng");
                if (dn != null && !dn.isEmpty()) mActiveDestName = dn;
                if (dl != null && dg != null) {
                    mActiveDestLat = Double.parseDouble(dl);
                    mActiveDestLng = Double.parseDouble(dg);
                }
            } catch (Throwable ignored) {}
        }
    }

    private int effectiveTargetDpi() {
        int custom = HeadunitPrefs.getPkgDpi(this, mPkg);
        return custom > 0 ? custom : HeadunitPrefs.getSystemDpi();
    }

    /**
     * Reserve bottom 48dp above the dock for every non-Naver external app when "앱 안 가림" is ON.
     * Naver Map keeps bottomMargin=0 so the live map shows behind the floating split dock gaps.
     */
    private int displayAreaBottomMargin() {
        return (mShowBuiltInDock && !HeadunitPrefs.NAVER_MAP_PKG.equals(mPkg)) ? dp(48) : 0;
    }

    private View buildUi() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF04060A);

        mDisplayArea = new FrameLayout(this);
        mDisplayArea.setBackgroundColor(Color.BLACK);
        mDisplayArea.setClipChildren(true);
        mDisplayArea.setClipToPadding(true);
        mDisplayArea.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            int w = r - l;
            int h = b - t;
            if (w >= 200 && h >= 150 && (w != mDisplayAreaW || h != mDisplayAreaH)) {
                mDisplayAreaW = w;
                mDisplayAreaH = h;
                mDisplayArea.setClipBounds(new Rect(0, 0, w, h));
                if (mCurrentCropPx > 0) {
                    applyTextureCrop(mCurrentCropPx, true);
                }
            }
        });

        mTextureView = new TextureView(this);
        mTextureView.setFocusable(false);
        mTextureView.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override
            public void onSurfaceTextureAvailable(SurfaceTexture st, int width, int height) {
                if (mExtSurface != null) mExtSurface.release();
                mExtSurface = new Surface(st);
                mSurfW = width;
                mSurfH = height;
                if (mDisplayAreaW == 0 && mDisplayArea != null && mDisplayArea.getWidth() > 0) {
                    mDisplayAreaW = mDisplayArea.getWidth();
                    mDisplayAreaH = mDisplayArea.getHeight();
                    mDisplayArea.setClipBounds(new Rect(0, 0, mDisplayAreaW, mDisplayAreaH));
                }
                openTargetOnExt();
            }

            @Override
            public void onSurfaceTextureSizeChanged(SurfaceTexture st, int width, int height) {
                mSurfW = width;
                mSurfH = height;
                if (mDisplayArea != null && mDisplayArea.getWidth() > 0 && mDisplayArea.getHeight() > 0) {
                    mDisplayAreaW = mDisplayArea.getWidth();
                    mDisplayAreaH = mDisplayArea.getHeight();
                    mDisplayArea.setClipBounds(new Rect(0, 0, mDisplayAreaW, mDisplayAreaH));
                }
                if (mExtSurface != null && mExtSurface.isValid() && width >= 200 && height >= 150) {
                    LiveDisplayBridge.setExtSurface(mExtSurface, width, height, effectiveTargetDpi());
                }
            }

            @Override
            public boolean onSurfaceTextureDestroyed(SurfaceTexture st) {
                LiveDisplayBridge.setExtSurface(null, 0, 0, 0);
                if (mExtSurface != null) {
                    mExtSurface.release();
                    mExtSurface = null;
                }
                return true;
            }

            @Override
            public void onSurfaceTextureUpdated(SurfaceTexture st) {
                if (mAppDispatched && !mLoadingHidden) {
                    mFramesSinceShown++;
                    if (mFramesSinceShown >= 2) {
                        hideLoadingOverlay();
                    }
                }
            }
        });

        mTextureView.setOnTouchListener((v, ev) -> {
            int action = ev.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                Rect blocked = NavBridgeService.getBlockedEndBounds();
                if (blocked != null && blocked.contains(Math.round(ev.getX()), Math.round(ev.getY()))) {
                    mSwallowingEndTap = true;
                    return true;
                }
                mSwallowingEndTap = false;
            }
            if (mSwallowingEndTap) {
                if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                    mSwallowingEndTap = false;
                }
                return true;
            }
            if (LiveDisplayBridge.isExtReady()) {
                LiveDisplayBridge.injectMotion(ev);
            }
            return true;
        });

        mDisplayArea.addView(mTextureView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.TOP));

        int dockInset = mShowBuiltInDock ? dp(48) : 0;
        mDrivingHud = buildDrivingHudOverlay();
        mDrivingHud.setVisibility(View.GONE);
        FrameLayout.LayoutParams dHudLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        dHudLp.bottomMargin = dockInset;
        mDisplayArea.addView(mDrivingHud, dHudLp);

        mPreviewHud = buildPreviewHudOverlay();
        mPreviewHud.setVisibility(View.GONE);
        FrameLayout.LayoutParams pHudLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        pHudLp.bottomMargin = dockInset;
        mDisplayArea.addView(mPreviewHud, pHudLp);

        mSearchOverlay = new CcncSearchOverlay(this, new CcncSearchOverlay.Host() {
            @Override
            public void onExecuteSearch(String query, double anchorLat, double anchorLng) {
                String uri = "nmap://search?query=" + Uri.encode(query) + "&appname=" + getPackageName();
                if (mExtSurface != null && mExtSurface.isValid()) {
                    mLeftSafeForSearch = true;
                    mReenterSafeAttempts = 0;
                    mLastNavLaunchMs = SystemClock.uptimeMillis();
                    mDrivingHud.setVisibility(View.GONE);
                    mPreviewHud.setVisibility(View.GONE);
                    updateMapMediaLayout();
                    MapDisplayProvider.sHideExtOverlay = true;
                    LiveDisplayBridge.openExtApp(ExternalAppActivity.this, mExtSurface,
                            mSurfW, mSurfH, effectiveTargetDpi(), HeadunitPrefs.NAVER_MAP_PKG, "", uri, true);
                }
            }

            @Override
            public void onSetDestination(CcncSearchStore.PlaceItem item) {
                mActiveDestName = item.name;
                mActiveDestLat = item.lat;
                mActiveDestLng = item.lng;
                String uri = item.hasCoords()
                        ? ("nmap://navigation?dlat=" + String.format(Locale.US, "%.6f", item.lat)
                                + "&dlng=" + String.format(Locale.US, "%.6f", item.lng)
                                + "&dname=" + Uri.encode(item.name)
                                + "&appname=" + getPackageName())
                        : ("nmap://search?query=" + Uri.encode(item.name) + "&appname=" + getPackageName());
                mTempRevealOverlay = false;
                mRevealSawLeave = false;
                mLeftSafeForSearch = false;
                mReenterSafeAttempts = 0;
                mLastNavLaunchMs = SystemClock.uptimeMillis();
                MapDisplayProvider.sHideExtOverlay = false;
                if (mExtSurface != null && mExtSurface.isValid()) {
                    LiveDisplayBridge.openExtApp(ExternalAppActivity.this, mExtSurface,
                            mSurfW, mSurfH, effectiveTargetDpi(), HeadunitPrefs.NAVER_MAP_PKG, "", uri, true);
                }
                Toast.makeText(ExternalAppActivity.this, "목적지 설정: " + item.name, Toast.LENGTH_SHORT).show();
                mMain.postDelayed(NavBridgeService::requestScan, 600L);
            }

            @Override
            public void onAddWaypoint(CcncSearchStore.PlaceItem item) {
                if (!item.hasCoords()) {
                    Toast.makeText(ExternalAppActivity.this, "좌표 정보가 없어 경유지를 추가할 수 없습니다.", Toast.LENGTH_SHORT).show();
                    return;
                }
                if (mActiveDestLat == 0.0 || mActiveDestLng == 0.0) {
                    Toast.makeText(ExternalAppActivity.this, "설정된 목적지가 없어 목적지로 지정합니다.", Toast.LENGTH_SHORT).show();
                    onSetDestination(item);
                    return;
                }
                String uri = "nmap://route/car?v1lat=" + String.format(Locale.US, "%.6f", item.lat)
                        + "&v1lng=" + String.format(Locale.US, "%.6f", item.lng)
                        + "&v1name=" + Uri.encode(item.name)
                        + "&dlat=" + String.format(Locale.US, "%.6f", mActiveDestLat)
                        + "&dlng=" + String.format(Locale.US, "%.6f", mActiveDestLng)
                        + "&dname=" + Uri.encode(mActiveDestName)
                        + "&appname=" + getPackageName();
                mLeftSafeForSearch = false;
                mReenterSafeAttempts = 0;
                mLastNavLaunchMs = SystemClock.uptimeMillis();
                if (mExtSurface != null && mExtSurface.isValid()) {
                    LiveDisplayBridge.openExtApp(ExternalAppActivity.this, mExtSurface,
                            mSurfW, mSurfH, effectiveTargetDpi(), HeadunitPrefs.NAVER_MAP_PKG, "", uri, true);
                }
                Toast.makeText(ExternalAppActivity.this, "경유지 추가: " + item.name, Toast.LENGTH_SHORT).show();
                mMain.postDelayed(NavBridgeService::requestScan, 600L);
            }

            @Override
            public void onStartVoiceSearch() {
                try {
                    Intent vi = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
                    vi.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
                    vi.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ko-KR");
                    vi.putExtra(RecognizerIntent.EXTRA_PROMPT, "목적지를 말씀해 주세요");
                    startActivityForResult(vi, REQ_VOICE_SEARCH);
                } catch (Throwable t) {
                    Toast.makeText(ExternalAppActivity.this, "음성인식 서비스를 사용할 수 없습니다.", Toast.LENGTH_SHORT).show();
                }
            }

            @Override
            public void onOpenNativeSearch() {
                if (mNavSettingsView != null) {
                    mNavSettingsFromLauncher = false;
                    if (mDrivingHud != null) mDrivingHud.setVisibility(View.GONE);
                    if (mPreviewHud != null) mPreviewHud.setVisibility(View.GONE);
                    updateMapMediaLayout();
                    mNavSettingsView.open(0);
                    return;
                }
                NavBridgeService.SafeDriveState cur = NavBridgeService.getLastState();
                int scx = cur != null ? cur.searchCx : -1;
                int scy = cur != null ? cur.searchCy : -1;
                revealOriginalTemporarily();
                mMain.postDelayed(() -> {
                    if (scx > 0 && scy > 0) LiveDisplayBridge.injectTap(scx, scy);
                    else NavBridgeService.clickSearch();
                }, 260L);
            }

            @Override
            public void onCloseOverlay() {
                if (mDockBar != null) {
                    mDockBar.setVisibility(mShowBuiltInDock ? View.VISIBLE : View.GONE);
                }
                if (HeadunitPrefs.NAVER_MAP_PKG.equals(mPkg)
                        && HeadunitPrefs.isNaverSafeDriveEnabled(ExternalAppActivity.this)
                        && !mTempRevealOverlay
                        && (mLeftSafeForSearch || !NavBridgeService.isSafeDriveOrRouteActive())) {
                    mReenterSafeAttempts = 0;
                    reenterSafeDrivingNow("close_search");
                    return;
                }
                applyBridgeUi(NavBridgeService.getLastState());
                NavBridgeService.requestScan();
                syncWindowFocusFlag();
            }

            @Override
            public void onDockModeChanged(boolean showResultActions, boolean isSelectedSaved, boolean hasSelection) {
                mSearchDockActive = showResultActions;
                if (mDockBar != null) {
                    int sMode = mSearchOverlay != null ? mSearchOverlay.getMode() : CcncSearchOverlay.MODE_NONE;
                    boolean hideHostDock = (sMode == CcncSearchOverlay.MODE_INPUT);
                    mDockBar.setVisibility((mShowBuiltInDock && !hideHostDock) ? View.VISIBLE : View.GONE);
                }
                if (mSearchSaveDockBtn != null) {
                    mSearchSaveDockBtn.setText(isSelectedSaved ? "저장됨" : "위치 저장");
                    mSearchSaveDockBtn.setBackground(makeFlatBox(isSelectedSaved ? 0xE8236D7E : 0xE836414C, dp(5)));
                }
                if (mSearchResultDockGroup != null) {
                    mSearchResultDockGroup.setAlpha(hasSelection ? 1f : 0.45f);
                    for (int i = 0; i < mSearchResultDockGroup.getChildCount(); i++) {
                        mSearchResultDockGroup.getChildAt(i).setEnabled(hasSelection);
                    }
                }
                applyBridgeUi(NavBridgeService.getLastState());
                syncWindowFocusFlag();
                if (showResultActions) {
                    if (mDrivingHud != null) mDrivingHud.setVisibility(View.GONE);
                    if (mPreviewHud != null) mPreviewHud.setVisibility(View.GONE);
                    updateMapMediaLayout();
                    MapDisplayProvider.sHideExtOverlay = true;
                }
            }

            @Override
            public Location getCurrentLocation() {
                if (mLocationManager == null) return null;
                if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED
                        && checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                    return null;
                }
                for (String p : new String[]{LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER}) {
                    try {
                        Location l = mLocationManager.getLastKnownLocation(p);
                        if (l != null) return l;
                    } catch (Throwable ignored) {}
                }
                return null;
            }

            @Override
            public String getActiveDestinationName() {
                if (mActiveDestName != null && !mActiveDestName.isEmpty()) return mActiveDestName;
                NavBridgeService.SafeDriveState st = NavBridgeService.getLastState();
                return (st != null && st.destination != null) ? st.destination : "";
            }
        });
        mDisplayArea.addView(mSearchOverlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        mNavSettingsView = new CcncNavSettingsView(this, new CcncNavSettingsView.Host() {
            @Override
            public void onClose() {
                if (mNavSettingsFromLauncher) {
                    mNavSettingsFromLauncher = false;
                    returnToHeadunit("nav");
                    return;
                }
                applyHudVisualPrefs();
                NavBridgeService.requestScan();
            }

            @Override
            public void onPrefsChanged() {
                applyHudVisualPrefs();
                NavBridgeService.requestScan();
            }

            @Override
            public void onOpenSearch() {
                mNavSettingsFromLauncher = false;
                if (mSearchOverlay != null) mSearchOverlay.openSearchInput();
            }

            @Override
            public void onOpenRecent() {
                mNavSettingsFromLauncher = false;
                if (mSearchOverlay != null) mSearchOverlay.openRecentList();
            }

            @Override
            public void onOpenSaved() {
                mNavSettingsFromLauncher = false;
                if (mSearchOverlay != null) mSearchOverlay.openSavedList();
            }

            @Override
            public void onOpenNativeSettings() {
                mNavSettingsFromLauncher = false;
                revealOriginalTemporarily();
            }

            @Override
            public void onOpenLauncherMapSettings() {
                mNavSettingsFromLauncher = false;
                returnToHeadunit("nav");
            }
        });
        FrameLayout.LayoutParams nsLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        nsLp.bottomMargin = mShowBuiltInDock ? dp(48) : 0;
        mDisplayArea.addView(mNavSettingsView, nsLp);

        mRestoreHudChip = new TextView(this);
        mRestoreHudChip.setText("HUD 복귀");
        mRestoreHudChip.setTextColor(0xFFF1F5F8);
        mRestoreHudChip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        mRestoreHudChip.setPadding(dp(16), dp(7), dp(16), dp(7));
        mRestoreHudChip.setBackground(makeRoundedBox(0xD81B2530, dp(10), 0x4D4FC3D8));
        mRestoreHudChip.setElevation(dp(3));
        mRestoreHudChip.setVisibility(View.GONE);
        mRestoreHudChip.setOnClickListener(v -> {
            TouchBeep.play(this);
            mTempRevealOverlay = false;
            mRevealSawLeave = false;
            if (HeadunitPrefs.NAVER_MAP_PKG.equals(mPkg)
                    && HeadunitPrefs.isNaverSafeDriveEnabled(this)
                    && !NavBridgeService.isSafeDriveOrRouteActive()) {
                mReenterSafeAttempts = 0;
                reenterSafeDrivingNow("restore_hud");
            } else {
                NavBridgeService.requestScan();
            }
        });
        FrameLayout.LayoutParams rhLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        rhLp.topMargin = dp(12);
        mDisplayArea.addView(mRestoreHudChip, rhLp);

        mLoadingOverlay = new LinearLayout(this);
        mLoadingOverlay.setOrientation(LinearLayout.VERTICAL);
        mLoadingOverlay.setGravity(Gravity.CENTER);
        mLoadingOverlay.setBackgroundColor(0xFF04060A);
        mLoadingOverlay.setClickable(false);

        mLoadIcon = new ImageView(this);
        mLoadIcon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        mLoadingOverlay.addView(mLoadIcon, new LinearLayout.LayoutParams(dp(56), dp(56)));

        mLoadLabel = new TextView(this);
        mLoadLabel.setTextColor(getColor(R.color.text_secondary));
        mLoadLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        LinearLayout.LayoutParams llLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        llLp.topMargin = dp(12);
        mLoadingOverlay.addView(mLoadLabel, llLp);

        mDisplayArea.addView(mLoadingOverlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        FrameLayout.LayoutParams daLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        daLp.bottomMargin = displayAreaBottomMargin();
        root.addView(mDisplayArea, daLp);

        // True ccNC right-side Split-Screen Media Panel (280dp, full height above bottom dock)
        mSplitMediaPanel = buildSplitMediaPanel();
        mSplitMediaPanel.setVisibility(View.GONE);
        FrameLayout.LayoutParams spLp = new FrameLayout.LayoutParams(
                dp(280), ViewGroup.LayoutParams.MATCH_PARENT, Gravity.END | Gravity.TOP);
        spLp.bottomMargin = mShowBuiltInDock ? dp(48) : 0;
        root.addView(mSplitMediaPanel, spLp);

        mSplitReopenChip = new FrameLayout(this);
        mSplitReopenChip.setBackground(roundRect(0xCC242A32, dp(20), 0x33FFFFFF, 1));
        mSplitReopenChip.setElevation(dp(6));
        mSplitReopenChip.setVisibility(View.GONE);
        mSplitReopenChip.setOnClickListener(v -> {
            TouchBeep.play(this);
            setMapMediaCollapsed(false);
        });
        ImageView srIv = new ImageView(this);
        srIv.setImageResource(R.drawable.ic_ccnc_media_box);
        srIv.setColorFilter(0xFFEAF0F5);
        mSplitReopenChip.addView(srIv, new FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER));
        FrameLayout.LayoutParams sChipLp = new FrameLayout.LayoutParams(
                dp(40), dp(40), Gravity.BOTTOM | Gravity.END);
        sChipLp.rightMargin = dp(14);
        sChipLp.bottomMargin = (mShowBuiltInDock ? dp(48) : 0) + dp(14);
        root.addView(mSplitReopenChip, sChipLp);

        mDockBar = buildBottomDock();
        mDockBar.setVisibility(mShowBuiltInDock ? View.VISIBLE : View.GONE);
        root.addView(mDockBar, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(48), Gravity.BOTTOM));

        return root;
    }

    private View buildBottomDock() {
        FrameLayout wrapper = new FrameLayout(this);
        wrapper.setBackgroundColor(0xFF1A252F);

        View topLine = new View(this);
        topLine.setBackgroundColor(0x18FFFFFF);
        mDockTopLine = topLine;
        wrapper.addView(topLine, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 1, Gravity.TOP));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        // Left: ccNC navigation (< | Home | Menu — wide 98dp = ~306dp matching official ccNC 314dp)
        LinearLayout nav = new LinearLayout(this);
        nav.setOrientation(LinearLayout.HORIZONTAL);
        nav.setGravity(Gravity.CENTER_VERTICAL);
        nav.setPadding(dp(6), 0, dp(6), 0);
        mDockLeftGroup = nav;

        mNavBackBtn = makeBareBtn(R.drawable.ic_ccnc_back, 35, 11);
        mNavBackBtn.setOnClickListener(v -> {
            TouchBeep.play(this);
            handleNavBackAction();
        });
        nav.addView(mNavBackBtn, new LinearLayout.LayoutParams(dp(98), ViewGroup.LayoutParams.MATCH_PARENT));

        mNavHomeBtn = makeBareBtn(R.drawable.ic_ccnc_home, 35, 11);
        mNavHomeBtn.setOnClickListener(v -> {
            TouchBeep.play(this);
            returnToHeadunit(null);
        });
        nav.addView(mNavHomeBtn, new LinearLayout.LayoutParams(dp(98), ViewGroup.LayoutParams.MATCH_PARENT));

        mNavMenuBtn = makeBareBtn(R.drawable.ic_ccnc_menu, 35, 11);
        NavBridgeService.attachMenuLongPress(mNavMenuBtn, () -> {
            TouchBeep.play(this);
            if (mNavBridgeActive) {
                if (isHudCapable() && !mDrawerOpen) {
                    revealOriginalTemporarily();
                }
                triggerNavMenu();
            } else {
                returnToHeadunit("devices");
            }
        });
        nav.addView(mNavMenuBtn, new LinearLayout.LayoutParams(dp(98), ViewGroup.LayoutParams.MATCH_PARENT));
        row.addView(nav, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Center container (visible ONLY when Naver Map bridge is active)
        mBridgeCenterBar = new LinearLayout(this);
        mBridgeCenterBar.setOrientation(LinearLayout.HORIZONTAL);
        mBridgeCenterBar.setGravity(Gravity.CENTER_VERTICAL);
        mBridgeCenterBar.setPadding(dp(8), 0, dp(8), 0);
        mBridgeCenterBar.setVisibility(View.GONE);

        // --- Mode A: Safety-Driving (no destination) ---
        // No end button and no duplicate right menu button (mapped to left ≡ button).
        mSafeDriveGroup = new LinearLayout(this);
        mSafeDriveGroup.setOrientation(LinearLayout.HORIZONTAL);
        mSafeDriveGroup.setGravity(Gravity.CENTER);

        View divL = new View(this);
        divL.setBackgroundColor(0x28FFFFFF);
        LinearLayout.LayoutParams dlLp = new LinearLayout.LayoutParams(Math.max(1, dp(1)), dp(26));
        dlLp.rightMargin = dp(10);
        mSafeDriveGroup.addView(divL, dlLp);

        mBridgeEndBtn = new Button(this);
        mBridgeEndBtn.setVisibility(View.GONE);
        mSafeDriveGroup.addView(mBridgeEndBtn, new LinearLayout.LayoutParams(0, 0));

        LinearLayout addrChip = new LinearLayout(this);
        addrChip.setOrientation(LinearLayout.HORIZONTAL);
        addrChip.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        addrChip.setBackground(makeFlatBox(0xFF28323C, dp(999)));
        addrChip.setPadding(dp(18), 0, dp(18), 0);

        ImageView arrowIv = new ImageView(this);
        arrowIv.setImageResource(R.drawable.ic_ccnc_arrow);
        arrowIv.setColorFilter(0xFFDCE4EC);
        addrChip.addView(arrowIv, new LinearLayout.LayoutParams(dp(13), dp(13)));

        mBridgeAddrView = new TextView(this);
        mBridgeAddrView.setTextColor(getColor(R.color.text_primary));
        mBridgeAddrView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        mBridgeAddrView.setMaxLines(1);
        mBridgeAddrView.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams adLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        adLp.leftMargin = dp(7);
        addrChip.addView(mBridgeAddrView, adLp);

        LinearLayout.LayoutParams acLp = new LinearLayout.LayoutParams(0, dp(34), 1f);
        acLp.leftMargin = dp(4);
        acLp.rightMargin = dp(4);
        mSafeDriveGroup.addView(addrChip, acLp);

        mBridgeMapMenuBtn = makeBareBtn(R.drawable.ic_ccnc_menu, 9, 8);
        mBridgeMapMenuBtn.setVisibility(View.GONE);
        mSafeDriveGroup.addView(mBridgeMapMenuBtn, new LinearLayout.LayoutParams(0, 0));

        View divR = new View(this);
        divR.setBackgroundColor(0x28FFFFFF);
        LinearLayout.LayoutParams drLp = new LinearLayout.LayoutParams(Math.max(1, dp(1)), dp(26));
        drLp.leftMargin = dp(10);
        mSafeDriveGroup.addView(divR, drLp);

        mBridgeCenterBar.addView(mSafeDriveGroup, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // --- Mode B: Route Guidance (destination set — matches ccNC reference!) ---
        // ( × )  [  11 km  10:05 PM  |  🏁 기아 양재본사  ]  ( ≡ )
        mRouteGroup = new LinearLayout(this);
        mRouteGroup.setOrientation(LinearLayout.HORIZONTAL);
        mRouteGroup.setGravity(Gravity.CENTER_VERTICAL);
        mRouteGroup.setVisibility(View.GONE);

        mRouteCancelCircleBtn = makeBareBtn(R.drawable.ic_ccnc_close, 10, 10);
        mRouteCancelCircleBtn.setBackground(makeFlatBox(0xFF2E3843, dp(999)));
        mRouteCancelCircleBtn.setOnClickListener(v -> triggerNavEnd());
        LinearLayout.LayoutParams rcLp = new LinearLayout.LayoutParams(dp(36), dp(36));
        rcLp.leftMargin = dp(6);
        mRouteGroup.addView(mRouteCancelCircleBtn, rcLp);

        LinearLayout pill = new LinearLayout(this);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setBackground(makeFlatBox(0xFF30373F, dp(999)));
        pill.setPadding(dp(16), 0, dp(16), 0);
        LinearLayout.LayoutParams pillLp = new LinearLayout.LayoutParams(0, dp(36), 1f);
        pillLp.leftMargin = dp(10);
        pillLp.rightMargin = dp(8);

        // Remaining distance ("11" + "km")
        mRouteDistBox = new LinearLayout(this);
        mRouteDistBox.setOrientation(LinearLayout.HORIZONTAL);
        mRouteDistBox.setGravity(Gravity.BOTTOM);
        mRouteDistValView = new TextView(this);
        mRouteDistValView.setTextColor(getColor(R.color.text_primary));
        mRouteDistValView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
        mRouteDistValView.setFontFeatureSettings("tnum");
        mRouteDistValView.setIncludeFontPadding(false);
        mRouteDistBox.addView(mRouteDistValView);
        mRouteDistUnitView = new TextView(this);
        mRouteDistUnitView.setTextColor(getColor(R.color.text_secondary));
        mRouteDistUnitView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        mRouteDistUnitView.setIncludeFontPadding(false);
        LinearLayout.LayoutParams duLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        duLp.leftMargin = dp(2);
        duLp.bottomMargin = dp(1);
        mRouteDistBox.addView(mRouteDistUnitView, duLp);
        pill.addView(mRouteDistBox);

        // ETA ("10:05" + "PM")
        mRouteEtaBox = new LinearLayout(this);
        mRouteEtaBox.setOrientation(LinearLayout.HORIZONTAL);
        mRouteEtaBox.setGravity(Gravity.BOTTOM);
        LinearLayout.LayoutParams ebLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ebLp.leftMargin = dp(12);
        mRouteEtaTimeView = new TextView(this);
        mRouteEtaTimeView.setTextColor(getColor(R.color.text_primary));
        mRouteEtaTimeView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
        mRouteEtaTimeView.setFontFeatureSettings("tnum");
        mRouteEtaTimeView.setIncludeFontPadding(false);
        mRouteEtaBox.addView(mRouteEtaTimeView);
        mRouteEtaAmPmView = new TextView(this);
        mRouteEtaAmPmView.setTextColor(getColor(R.color.text_secondary));
        mRouteEtaAmPmView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f);
        mRouteEtaAmPmView.setIncludeFontPadding(false);
        LinearLayout.LayoutParams eaLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        eaLp.leftMargin = dp(3);
        eaLp.bottomMargin = dp(1);
        mRouteEtaBox.addView(mRouteEtaAmPmView, eaLp);
        pill.addView(mRouteEtaBox, ebLp);

        // Divider between metrics and destination
        mRouteDivider = new View(this);
        mRouteDivider.setBackgroundColor(0x2EFFFFFF);
        LinearLayout.LayoutParams rdLp = new LinearLayout.LayoutParams(Math.max(1, dp(1)), dp(18));
        rdLp.leftMargin = dp(12);
        rdLp.rightMargin = dp(12);
        pill.addView(mRouteDivider, rdLp);

        // Checkered flag + destination name
        mRouteFlagIv = new ImageView(this);
        mRouteFlagIv.setImageResource(R.drawable.ic_ccnc_flag);
        pill.addView(mRouteFlagIv, new LinearLayout.LayoutParams(dp(15), dp(15)));

        mRouteDestView = new TextView(this);
        mRouteDestView.setTextColor(getColor(R.color.text_primary));
        mRouteDestView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        mRouteDestView.setMaxLines(1);
        mRouteDestView.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams dstLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        dstLp.leftMargin = dp(6);
        pill.addView(mRouteDestView, dstLp);

        mRouteGroup.addView(pill, pillLp);

        // Duplicate menu button removed — Naver Map menu is now mapped to the left ≡ button.
        mRouteMapMenuBtn = makeBareBtn(R.drawable.ic_ccnc_menu, 9, 9);
        mRouteMapMenuBtn.setVisibility(View.GONE);
        mRouteGroup.addView(mRouteMapMenuBtn, new LinearLayout.LayoutParams(0, 0));

        mBridgeCenterBar.addView(mRouteGroup, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // --- Mode C: Route Proposal Dock (matches ccNC Image 1!) ---
        // [ ▲ 안내 시작 ]  [ 경로 탐색 옵션 ]  [ 다른 경로 ]
        mPreviewDockGroup = new LinearLayout(this);
        mPreviewDockGroup.setOrientation(LinearLayout.HORIZONTAL);
        mPreviewDockGroup.setGravity(Gravity.CENTER_VERTICAL);
        mPreviewDockGroup.setVisibility(View.GONE);

        LinearLayout startBtn = new LinearLayout(this);
        startBtn.setOrientation(LinearLayout.HORIZONTAL);
        startBtn.setGravity(Gravity.CENTER);
        startBtn.setBackground(makeFlatBox(0xEB177E96, dp(5)));
        startBtn.setOnClickListener(v -> {
            TouchBeep.play(this);
            stopPreviewAutoStart(true);
            mSelectedRouteIdx = 0;
            mLastRouteKey = "";
            mTempRevealOverlay = false;
            mRevealSawLeave = false;
            if (!NavBridgeService.clickStartRoute()) {
                revealOriginalTemporarily();
                Toast.makeText(this, "안내시작 버튼을 찾지 못했습니다.", Toast.LENGTH_SHORT).show();
            } else {
                mMain.postDelayed(NavBridgeService::requestScan, 400L);
            }
        });
        ImageView sArr = new ImageView(this);
        sArr.setImageResource(R.drawable.ic_ccnc_arrow);
        sArr.setColorFilter(Color.WHITE);
        startBtn.addView(sArr, new LinearLayout.LayoutParams(dp(13), dp(13)));
        mPreviewStartText = new TextView(this);
        mPreviewStartText.setText("안내 시작");
        mPreviewStartText.setTextColor(Color.WHITE);
        mPreviewStartText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        mPreviewStartText.setTypeface(mMedTf);
        LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        stLp.leftMargin = dp(6);
        startBtn.addView(mPreviewStartText, stLp);
        mPreviewDockGroup.addView(startBtn, new LinearLayout.LayoutParams(0, dp(42), 1.1f));

        TextView optBtn = makeDockActionBtn("경로 탐색 옵션", 0xE836414C, 0xFFF0F4F8);
        optBtn.setBackground(makeFlatBox(0xE836414C, dp(5)));
        optBtn.setOnClickListener(v -> {
            TouchBeep.play(this);
            revealOriginalTemporarily();
        });
        LinearLayout.LayoutParams opLp = new LinearLayout.LayoutParams(0, dp(42), 1.1f);
        opLp.leftMargin = dp(8);
        mPreviewDockGroup.addView(optBtn, opLp);

        TextView editBtn = makeDockActionBtn("원본 보기", 0xE836414C, 0xFFF0F4F8);
        editBtn.setBackground(makeFlatBox(0xE836414C, dp(5)));
        editBtn.setOnClickListener(v -> {
            TouchBeep.play(this);
            revealOriginalTemporarily();
        });
        LinearLayout.LayoutParams edLp = new LinearLayout.LayoutParams(0, dp(42), 0.96f);
        edLp.leftMargin = dp(8);
        mPreviewDockGroup.addView(editBtn, edLp);

        mBridgeCenterBar.addView(mPreviewDockGroup, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // --- Mode D: Floating Split Search Results Dock (1:1 ccNC gaps revealing live map) ---
        // [ 목적지 설정 ]   [ 경유지 추가 ]   [ 위치 저장 ]   [ 선택지 주변 검색 ]
        mSearchResultDockGroup = new LinearLayout(this);
        mSearchResultDockGroup.setOrientation(LinearLayout.HORIZONTAL);
        mSearchResultDockGroup.setGravity(Gravity.CENTER_VERTICAL);
        mSearchResultDockGroup.setVisibility(View.GONE);

        TextView srDestBtn = makeDockActionBtn("목적지 설정", 0xEB1A849D, Color.WHITE);
        srDestBtn.setBackground(makeFlatBox(0xEB1A849D, dp(5)));
        srDestBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        srDestBtn.setOnClickListener(v -> {
            TouchBeep.play(this);
            if (mSearchOverlay != null) mSearchOverlay.triggerDockSetDestination();
        });
        mSearchResultDockGroup.addView(srDestBtn, new LinearLayout.LayoutParams(0, dp(42), 1.05f));

        TextView srWpBtn = makeDockActionBtn("경유지 추가", 0xE83F4D5A, 0xFFF2F6FA);
        srWpBtn.setBackground(makeFlatBox(0xE83F4D5A, dp(5)));
        srWpBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        srWpBtn.setOnClickListener(v -> {
            TouchBeep.play(this);
            if (mSearchOverlay != null) mSearchOverlay.triggerDockAddWaypoint();
        });
        LinearLayout.LayoutParams wpLp = new LinearLayout.LayoutParams(0, dp(42), 1.05f);
        wpLp.leftMargin = dp(8);
        mSearchResultDockGroup.addView(srWpBtn, wpLp);

        mSearchSaveDockBtn = makeDockActionBtn("위치 저장", 0xE83F4D5A, 0xFFF2F6FA);
        mSearchSaveDockBtn.setBackground(makeFlatBox(0xE83F4D5A, dp(5)));
        mSearchSaveDockBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        mSearchSaveDockBtn.setOnClickListener(v -> {
            TouchBeep.play(this);
            if (mSearchOverlay != null) mSearchOverlay.triggerDockToggleSave();
        });
        LinearLayout.LayoutParams svLp = new LinearLayout.LayoutParams(0, dp(42), 0.95f);
        svLp.leftMargin = dp(8);
        mSearchResultDockGroup.addView(mSearchSaveDockBtn, svLp);

        TextView srAroundBtn = makeDockActionBtn("선택지 주변 검색", 0xE83F4D5A, 0xFFF2F6FA);
        srAroundBtn.setBackground(makeFlatBox(0xE83F4D5A, dp(5)));
        srAroundBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        srAroundBtn.setOnClickListener(v -> {
            TouchBeep.play(this);
            if (mSearchOverlay != null) mSearchOverlay.triggerDockSearchAround();
        });
        LinearLayout.LayoutParams arLp = new LinearLayout.LayoutParams(0, dp(42), 1.2f);
        arLp.leftMargin = dp(8);
        mSearchResultDockGroup.addView(srAroundBtn, arLp);

        mBridgeCenterBar.addView(mSearchResultDockGroup, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        row.addView(mBridgeCenterBar, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));

        // Spacer used only when bridge center bar is hidden
        mIdleSpacer = new View(this);
        row.addView(mIdleSpacer, new LinearLayout.LayoutParams(0, 1, 1f));

        // Right: mini now-playing media bar (full-height flush square art matching ccNC ref)
        LinearLayout mini = new LinearLayout(this);
        mini.setOrientation(LinearLayout.HORIZONTAL);
        mini.setGravity(Gravity.CENTER_VERTICAL);
        mini.setBackgroundColor(Color.TRANSPARENT);
        mini.setPadding(0, 0, dp(4), 0);
        mDockMiniGroup = mini;
        mini.setOnClickListener(v -> {
            TouchBeep.play(this);
            returnToHeadunit("media");
        });

        mArtView = new ImageView(this);
        mArtView.setScaleType(ImageView.ScaleType.CENTER_CROP);
        mArtView.setClipToOutline(true);
        mArtView.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override
            public void getOutline(View view, android.graphics.Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(4));
            }
        });
        if (mCurArt != null) mArtView.setImageBitmap(mCurArt);
        else mArtView.setImageResource(R.drawable.ic_launcher);
        LinearLayout.LayoutParams avLp = new LinearLayout.LayoutParams(dp(36), dp(36));
        avLp.leftMargin = dp(6);
        mini.addView(mArtView, avLp);

        LinearLayout mTexts = new LinearLayout(this);
        mTexts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams mtxLp = new LinearLayout.LayoutParams(dp(156), ViewGroup.LayoutParams.WRAP_CONTENT);
        mtxLp.leftMargin = dp(9);

        mTitleView = new TextView(this);
        mTitleView.setText(mCurTitle);
        mTitleView.setTextColor(getColor(R.color.text_primary));
        mTitleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        mTitleView.setIncludeFontPadding(false);
        mTitleView.setMaxLines(1);
        mTitleView.setEllipsize(TextUtils.TruncateAt.END);
        mTexts.addView(mTitleView);

        mArtistView = new TextView(this);
        mArtistView.setText(mCurArtist);
        mArtistView.setTextColor(getColor(R.color.text_secondary));
        mArtistView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f);
        mArtistView.setIncludeFontPadding(false);
        mArtistView.setMaxLines(1);
        mArtistView.setEllipsize(TextUtils.TruncateAt.END);
        mArtistView.setVisibility(mCurArtist.isEmpty() ? View.GONE : View.VISIBLE);
        LinearLayout.LayoutParams maLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        maLp.topMargin = dp(2);
        mTexts.addView(mArtistView, maLp);
        mini.addView(mTexts, mtxLp);

        mPlayBtn = makeBareBtn(mPlaying ? R.drawable.ic_pause : R.drawable.ic_play, 12, 12);
        mPlayBtn.setOnClickListener(v -> {
            TouchBeep.play(this);
            if (mMediaBridge != null) mMediaBridge.playPause();
        });
        mini.addView(mPlayBtn, new LinearLayout.LayoutParams(dp(44), dp(44)));

        ImageButton nextBtn = makeBareBtn(R.drawable.ic_next, 12, 12);
        nextBtn.setOnClickListener(v -> {
            TouchBeep.play(this);
            markPendingTrackDir(1);
            TrackAnim.pulseButton(v);
            if (mMediaBridge != null) mMediaBridge.next();
        });
        mini.addView(nextBtn, new LinearLayout.LayoutParams(dp(44), dp(44)));

        row.addView(mini, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Right (alternate): active-call status pill replacing media info on map screen
        mDockCallGroup = buildCallDockGroup();
        mDockCallGroup.setVisibility(View.GONE);
        row.addView(mDockCallGroup, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT));

        wrapper.addView(row, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        return wrapper;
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

    private LinearLayout buildCallDockGroup() {
        LinearLayout call = new LinearLayout(this);
        call.setOrientation(LinearLayout.HORIZONTAL);
        call.setGravity(Gravity.CENTER_VERTICAL);
        call.setBackgroundColor(Color.TRANSPARENT);
        call.setPadding(dp(6), 0, dp(5), 0);

        View accent = new View(this);
        accent.setBackground(roundRect(0xFF47B385, dp(2), Color.TRANSPARENT, 0));
        LinearLayout.LayoutParams acLp = new LinearLayout.LayoutParams(dp(3), dp(22));
        acLp.rightMargin = dp(7);
        call.addView(accent, acLp);

        LinearLayout infoTap = new LinearLayout(this);
        infoTap.setOrientation(LinearLayout.HORIZONTAL);
        infoTap.setGravity(Gravity.CENTER_VERTICAL);
        infoTap.setOnClickListener(v -> {
            TouchBeep.play(this);
            if (mPreviewCallDock) {
                mPreviewCallDock = false;
                updateDockCallVisibility(false);
                return;
            }
            Intent ui = new Intent(this, InCallActivity.class);
            ui.putExtra(InCallActivity.EXTRA_FORCE_FULLSCREEN, true);
            ui.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_ACTIVITY_SINGLE_TOP
                    | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
            try { startActivity(ui); } catch (Throwable ignored) {}
        });

        mCallDockAvatar = new ImageView(this);
        mCallDockAvatar.setImageResource(R.drawable.ic_ccnc_call_avatar);
        mCallDockAvatar.setScaleType(ImageView.ScaleType.CENTER_CROP);
        mCallDockAvatar.setClipToOutline(true);
        mCallDockAvatar.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override
            public void getOutline(View view, android.graphics.Outline outline) {
                outline.setOval(0, 0, view.getWidth(), view.getHeight());
            }
        });
        infoTap.addView(mCallDockAvatar, new LinearLayout.LayoutParams(dp(30), dp(30)));

        mCallDockTexts = new LinearLayout(this);
        mCallDockTexts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams ctLp = new LinearLayout.LayoutParams(dp(128), ViewGroup.LayoutParams.WRAP_CONTENT);
        ctLp.leftMargin = dp(8);

        mCallDockName = new TextView(this);
        mCallDockName.setText("000-0000-0000");
        mCallDockName.setTextColor(0xFFF0F4F8);
        mCallDockName.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        mCallDockName.setTypeface(mLightTf);
        mCallDockName.setFontFeatureSettings("tnum");
        mCallDockName.setIncludeFontPadding(false);
        mCallDockName.setMaxLines(1);
        mCallDockName.setEllipsize(TextUtils.TruncateAt.END);
        mCallDockTexts.addView(mCallDockName);

        LinearLayout stRow = new LinearLayout(this);
        stRow.setOrientation(LinearLayout.HORIZONTAL);
        stRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams srLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        srLp.topMargin = dp(2);

        mCallDockStatusIcon = new ImageView(this);
        mCallDockStatusIcon.setImageResource(R.drawable.ic_ccnc_call_in);
        mCallDockStatusIcon.setColorFilter(0xFF47B385);
        LinearLayout.LayoutParams siLp = new LinearLayout.LayoutParams(dp(10), dp(10));
        siLp.rightMargin = dp(4);
        stRow.addView(mCallDockStatusIcon, siLp);

        mCallDockTimer = new TextView(this);
        mCallDockTimer.setText("0:00");
        mCallDockTimer.setTextColor(0xFF7CD3AD);
        mCallDockTimer.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        mCallDockTimer.setTypeface(mLightTf);
        mCallDockTimer.setFontFeatureSettings("tnum");
        mCallDockTimer.setIncludeFontPadding(false);
        mCallDockTimer.setSingleLine(true);
        stRow.addView(mCallDockTimer);
        mCallDockTexts.addView(stRow, srLp);

        infoTap.addView(mCallDockTexts, ctLp);
        call.addView(infoTap, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT));

        mCallDockMuteBtn = new FrameLayout(this);
        mCallDockMuteBtn.setBackground(roundRect(0xFF25303C, dp(16), 0x22FFFFFF, 1));
        mCallDockMuteBtn.setOnClickListener(v -> {
            TouchBeep.play(this);
            if (mPreviewCallDock) {
                mPreviewCallMuted = !mPreviewCallMuted;
                updateCallDockMuteUi(mPreviewCallMuted);
                return;
            }
            CallStateHub.toggleMute();
        });
        mCallDockMuteIcon = new ImageView(this);
        mCallDockMuteIcon.setImageResource(R.drawable.ic_ccnc_mic_off);
        mCallDockMuteIcon.setColorFilter(0xFFDDE5ED);
        mCallDockMuteBtn.addView(mCallDockMuteIcon, new FrameLayout.LayoutParams(dp(16), dp(16), Gravity.CENTER));
        LinearLayout.LayoutParams mbLp = new LinearLayout.LayoutParams(dp(32), dp(32));
        mbLp.leftMargin = dp(6);
        call.addView(mCallDockMuteBtn, mbLp);

        FrameLayout endBtn = new FrameLayout(this);
        endBtn.setBackground(roundRect(0xFFAE4559, dp(8), Color.TRANSPARENT, 0));
        endBtn.setOnClickListener(v -> {
            TouchBeep.play(this);
            if (mPreviewCallDock) {
                mPreviewCallDock = false;
                updateDockCallVisibility(false);
                return;
            }
            CallStateHub.rejectOrDisconnect();
        });
        ImageView endIv = new ImageView(this);
        endIv.setImageResource(R.drawable.ic_ccnc_call_end);
        endBtn.addView(endIv, new FrameLayout.LayoutParams(dp(16), dp(16), Gravity.CENTER));
        LinearLayout.LayoutParams ebLp = new LinearLayout.LayoutParams(dp(36), dp(32));
        ebLp.leftMargin = dp(6);
        call.addView(endBtn, ebLp);

        return call;
    }

    private boolean isMapScreen() {
        if (mPkg == null || mPkg.isEmpty()) return false;
        if (HeadunitPrefs.NAVER_MAP_PKG.equals(mPkg)) return true;
        return mPkg.equals(HeadunitPrefs.resolveBestMapPkg(this));
    }

    private void showCallDockPreview() {
        if (mCallDockAvatar != null) mCallDockAvatar.setImageResource(R.drawable.ic_ccnc_call_avatar);
        if (mCallDockName != null) mCallDockName.setText("000-0000-0000");
        if (mCallDockStatusIcon != null) mCallDockStatusIcon.setColorFilter(0xFF47B385);
        if (mCallDockTimer != null) {
            mCallDockTimer.setText("0:15");
            mCallDockTimer.setTextColor(0xFF7CD3AD);
        }
        updateCallDockMuteUi(mPreviewCallMuted);
        updateDockCallVisibility(true);
    }

    private void updateDockCallVisibility(boolean showCall) {
        if (mDockCallGroup != null) mDockCallGroup.setVisibility(showCall ? View.VISIBLE : View.GONE);
        if (mDockMiniGroup != null) mDockMiniGroup.setVisibility(showCall ? View.GONE : View.VISIBLE);
    }

    private void updateCallDockMuteUi(boolean muted) {
        if (mCallDockMuteBtn == null || mCallDockMuteIcon == null) return;
        mCallDockMuteBtn.setBackground(roundRect(muted ? 0xFF1A4354 : 0xFF25303C,
                dp(16), muted ? 0xFF32AFDC : 0x22FFFFFF, 1));
        mCallDockMuteIcon.setColorFilter(muted ? 0xFF32AFDC : 0xFFDDE5ED);
    }

    private void updateCallDockTimer() {
        if (mPreviewCallDock || mCallDockEndedGrace || mCallDockTimer == null) return;
        if (mDockCallGroup == null || mDockCallGroup.getVisibility() != View.VISIBLE) return;
        Call c = CallStateHub.getPrimaryCall();
        if (c == null || c.getDetails() == null) return;
        int st = c.getDetails().getState();
        if (st == Call.STATE_ACTIVE) {
            long connectMs = c.getDetails().getConnectTimeMillis();
            if (connectMs <= 0L) {
                mCallDockTimer.setText("0:00");
            } else {
                long sec = Math.max(0L, (System.currentTimeMillis() - connectMs) / 1000L);
                mCallDockTimer.setText(String.format(Locale.US, "%d:%02d", sec / 60L, sec % 60L));
            }
            mCallDockTimer.setTextColor(0xFF7CD3AD);
            if (mCallDockStatusIcon != null) mCallDockStatusIcon.setColorFilter(0xFF47B385);
        } else {
            mCallDockTimer.setText(CallStateHub.stateLabel(st));
            mCallDockTimer.setTextColor(0xFF9FB0C0);
            if (mCallDockStatusIcon != null) mCallDockStatusIcon.setColorFilter(0xFF9FB0C0);
        }
    }

    private TextView makeDockActionBtn(String label, int bg, int fg) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextColor(fg);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        tv.setGravity(Gravity.CENTER);
        tv.setMaxLines(1);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        tv.setBackground(makeFlatBox(bg, dp(3)));
        return tv;
    }

    private FrameLayout buildDrivingHudOverlay() {
        FrameLayout hud = new FrameLayout(this);
        hud.setClickable(false);
        hud.setFocusable(false);

        // --- Left vertical translucent ccNC toolbar (exact match to ccNC reference) ---
        LinearLayout rail = new LinearLayout(this);
        rail.setOrientation(LinearLayout.VERTICAL);
        rail.setClickable(false);

        final int railW = dp(56);
        final int tileGap = dp(5);
        final int tileFill = 0xCC1E252D;
        final int tileStroke = 0; // no border in ccNC reference
        final int tileRadius = dp(5);

        // Tile 1: Search
        FrameLayout searchTile = makeHudTile(tileFill, tileRadius);
        ImageView searchIv = new ImageView(this);
        searchIv.setImageResource(R.drawable.ic_ccnc_search);
        searchIv.setColorFilter(0xFFE6ECF2);
        searchTile.addView(searchIv, new FrameLayout.LayoutParams(dp(26), dp(26), Gravity.CENTER));
        searchTile.setOnClickListener(v -> {
            TouchBeep.play(this);
            if (mSearchOverlay != null) {
                mDrivingHud.setVisibility(View.GONE);
                mPreviewHud.setVisibility(View.GONE);
                updateMapMediaLayout();
                mSearchOverlay.openSearchInput();
                return;
            }
            NavBridgeService.SafeDriveState cur = NavBridgeService.getLastState();
            int scx = cur != null ? cur.searchCx : -1;
            int scy = cur != null ? cur.searchCy : -1;
            revealOriginalTemporarily();
            mMain.postDelayed(() -> {
                if (scx > 0 && scy > 0) {
                    LiveDisplayBridge.injectTap(scx, scy);
                } else {
                    NavBridgeService.clickSearch();
                }
            }, 260L);
        });
        searchTile.setOnLongClickListener(v -> {
            TouchBeep.play(this);
            if (mNavSettingsView != null) {
                mNavSettingsFromLauncher = false;
                if (mDrivingHud != null) mDrivingHud.setVisibility(View.GONE);
                if (mPreviewHud != null) mPreviewHud.setVisibility(View.GONE);
                updateMapMediaLayout();
                mNavSettingsView.open(0);
                return true;
            }
            return false;
        });
        rail.addView(searchTile, makeRailTileLp(railW, 0));

        // Tile 2: Compass (slender ccNC diamond needle + live GPS bearing)
        FrameLayout compassTile = makeHudTile(tileFill, tileRadius);
        mHudCompassLbl = new TextView(this);
        mHudCompassLbl.setText("N");
        mHudCompassLbl.setTextColor(0xFFCED6DF);
        mHudCompassLbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f);
        mHudCompassLbl.setIncludeFontPadding(false);
        FrameLayout.LayoutParams clLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.START);
        clLp.leftMargin = dp(6);
        clLp.topMargin = dp(4);
        compassTile.addView(mHudCompassLbl, clLp);

        mHudCompassIv = new CompassNeedleView(this);
        FrameLayout.LayoutParams ciLp = new FrameLayout.LayoutParams(dp(34), dp(34), Gravity.CENTER);
        ciLp.topMargin = dp(4);
        compassTile.addView(mHudCompassIv, ciLp);
        compassTile.setOnClickListener(v -> {
            TouchBeep.play(this);
            Toast.makeText(this, "방위는 GPS 이동 방향 기준입니다", Toast.LENGTH_SHORT).show();
        });
        rail.addView(compassTile, makeRailTileLp(railW, tileGap));

        // Tile 3: Nav Sound / Menu Drawer
        LinearLayout navVolTile = new LinearLayout(this);
        navVolTile.setOrientation(LinearLayout.VERTICAL);
        navVolTile.setGravity(Gravity.CENTER);
        navVolTile.setBackground(makeFlatBox(tileFill, tileRadius));
        TextView nvLbl = new TextView(this);
        nvLbl.setText("Nav");
        nvLbl.setTextColor(0xFFEAF0F5);
        nvLbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        nvLbl.setGravity(Gravity.CENTER);
        nvLbl.setIncludeFontPadding(false);
        navVolTile.addView(nvLbl, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        ImageView nvIv = new ImageView(this);
        nvIv.setImageResource(R.drawable.ic_ccnc_sound);
        nvIv.setColorFilter(0xFFD8E0E8);
        LinearLayout.LayoutParams nviLp = new LinearLayout.LayoutParams(dp(22), dp(22));
        nviLp.topMargin = dp(3);
        navVolTile.addView(nvIv, nviLp);
        navVolTile.setOnClickListener(v -> {
            TouchBeep.play(this);
            revealOriginalTemporarily();
            triggerNavMenu();
        });
        rail.addView(navVolTile, makeRailTileLp(railW, tileGap));

        // Tile 4: Auto
        LinearLayout autoTile = new LinearLayout(this);
        autoTile.setOrientation(LinearLayout.VERTICAL);
        autoTile.setGravity(Gravity.CENTER);
        autoTile.setBackground(makeFlatBox(tileFill, tileRadius));
        TextView aLbl = new TextView(this);
        aLbl.setText("Auto");
        aLbl.setTextColor(0xFFE0E7EE);
        aLbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        aLbl.setGravity(Gravity.CENTER);
        aLbl.setIncludeFontPadding(false);
        autoTile.addView(aLbl, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        autoTile.setOnClickListener(v -> {
            TouchBeep.play(this);
            revealOriginalTemporarily();
        });
        rail.addView(autoTile, makeRailTileLp(railW, tileGap));

        // Tile 5: Scale (small ▲ + "Scale" + |——| matching ccNC reference)
        LinearLayout scaleTile = new LinearLayout(this);
        scaleTile.setOrientation(LinearLayout.VERTICAL);
        scaleTile.setGravity(Gravity.CENTER);
        scaleTile.setBackground(makeFlatBox(tileFill, tileRadius));
        ScaleTriangleView stv = new ScaleTriangleView(this);
        LinearLayout.LayoutParams stvLp = new LinearLayout.LayoutParams(dp(8), dp(5));
        stvLp.bottomMargin = dp(3);
        scaleTile.addView(stv, stvLp);
        TextView scLbl = new TextView(this);
        scLbl.setText("Scale");
        scLbl.setTextColor(0xFFE0E7EE);
        scLbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        scLbl.setGravity(Gravity.CENTER);
        scLbl.setIncludeFontPadding(false);
        scaleTile.addView(scLbl, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        ScaleBracketView sbv = new ScaleBracketView(this);
        LinearLayout.LayoutParams sbvLp = new LinearLayout.LayoutParams(dp(38), dp(9));
        sbvLp.topMargin = dp(3);
        scaleTile.addView(sbv, sbvLp);
        scaleTile.setOnClickListener(v -> {
            TouchBeep.play(this);
            revealOriginalTemporarily();
        });
        rail.addView(scaleTile, makeRailTileLp(railW, tileGap));

        FrameLayout.LayoutParams railLp = new FrameLayout.LayoutParams(
                railW, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.START);
        railLp.leftMargin = dp(8);
        railLp.topMargin = dp(10);
        railLp.bottomMargin = dp(12);
        hud.addView(rail, railLp);

        // --- Beside top-left rail: Speed (aligned over red circle) + unified ccNC Safety/Section-Speed badge ---
        LinearLayout speedStack = new LinearLayout(this);
        speedStack.setOrientation(LinearLayout.VERTICAL);
        speedStack.setGravity(Gravity.START);
        speedStack.setClickable(false);

        mHudSpeedView = new TextView(this);
        mHudSpeedView.setTextColor(0xFFEAEEF1);
        mHudSpeedView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 35f);
        mHudSpeedView.setTypeface(mMedTf);
        mHudSpeedView.setLetterSpacing(-0.02f);
        mHudSpeedView.setFontFeatureSettings("tnum");
        mHudSpeedView.setIncludeFontPadding(false);
        mHudSpeedView.setGravity(Gravity.CENTER);
        mHudSpeedView.setShadowLayer(6f, 0f, 1.5f, 0xCC000000);
        mHudSpeedView.setVisibility(View.GONE);
        speedStack.addView(mHudSpeedView, new LinearLayout.LayoutParams(dp(60), dp(42)));

        mHudSafetyBadge = new SafetyEnforcementView(this, mMedTf);
        mHudSafetyBadge.setVisibility(View.GONE);
        LinearLayout.LayoutParams sbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sbLp.topMargin = dp(2);
        speedStack.addView(mHudSafetyBadge, sbLp);

        FrameLayout.LayoutParams spLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.START);
        spLp.leftMargin = dp(74);
        spLp.topMargin = dp(10);
        hud.addView(speedStack, spLp);

        // --- Top-right: borderless floating Clock (right-aligned) ---
        TextView[] clkViews = makeFloatingClock();
        mHudClockTime = clkViews[0];
        mHudClockAmPm = clkViews[1];
        FrameLayout.LayoutParams clkLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.END);
        clkLp.topMargin = dp(10);
        clkLp.rightMargin = dp(14);
        hud.addView((View) clkViews[0].getParent(), clkLp);

        // --- Flush-Right Stepped TBT Panel (exact ccNC silhouette!) ---
        LinearLayout tbtStack = new LinearLayout(this);
        tbtStack.setOrientation(LinearLayout.VERTICAL);
        tbtStack.setGravity(Gravity.END);
        tbtStack.setClickable(false);

        mHudTurn2Card = new LinearLayout(this);
        mHudTurn2Card.setOrientation(LinearLayout.HORIZONTAL);
        mHudTurn2Card.setGravity(Gravity.CENTER_VERTICAL);
        mHudTurn2Card.setMinimumWidth(dp(122));
        mHudTurn2Card.setPadding(dp(14), dp(6), dp(14), dp(6));
        mHudTurn2Card.setBackground(makeCornerBox(0xEA354252, dp(8), 0, 0, 0));
        mHudTurn2Card.setVisibility(View.GONE);

        mHudTurn2Arrow = new TurnArrowView(this, 0xFFF0F4F8);
        mHudTurn2Card.addView(mHudTurn2Arrow, new LinearLayout.LayoutParams(dp(20), dp(20)));

        LinearLayout t2Line = new LinearLayout(this);
        t2Line.setOrientation(LinearLayout.HORIZONTAL);
        t2Line.setGravity(Gravity.BOTTOM);
        LinearLayout.LayoutParams t2lLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        t2lLp.leftMargin = dp(9);
        mHudTurn2DistView = new TextView(this);
        mHudTurn2DistView.setTextColor(0xFFF5F8FA);
        mHudTurn2DistView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f);
        mHudTurn2DistView.setTypeface(mMedTf);
        mHudTurn2DistView.setFontFeatureSettings("tnum");
        mHudTurn2DistView.setIncludeFontPadding(false);
        t2Line.addView(mHudTurn2DistView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        mHudTurn2UnitView = new TextView(this);
        mHudTurn2UnitView.setTextColor(0xFFD5DCE4);
        mHudTurn2UnitView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        mHudTurn2UnitView.setIncludeFontPadding(false);
        LinearLayout.LayoutParams t2uLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        t2uLp.leftMargin = dp(3);
        t2uLp.bottomMargin = dp(1);
        t2Line.addView(mHudTurn2UnitView, t2uLp);
        mHudTurn2Card.addView(t2Line, t2lLp);
        tbtStack.addView(mHudTurn2Card, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        mHudTurn1Card = new LinearLayout(this);
        mHudTurn1Card.setOrientation(LinearLayout.HORIZONTAL);
        mHudTurn1Card.setGravity(Gravity.CENTER_VERTICAL);
        mHudTurn1Card.setMinimumWidth(dp(186));
        mHudTurn1Card.setPadding(dp(16), dp(11), dp(16), dp(11));
        mHudTurn1Card.setBackground(makeCornerBox(0xF21A2736, dp(8), 0, 0, dp(10)));
        mHudTurn1Card.setVisibility(View.GONE);

        mHudTurn1Arrow = new TurnArrowView(this, 0xFF32AFDC);
        mHudTurn1Card.addView(mHudTurn1Arrow, new LinearLayout.LayoutParams(dp(40), dp(40)));

        LinearLayout tTexts = new LinearLayout(this);
        tTexts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams ttLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ttLp.leftMargin = dp(14);

        LinearLayout distLine = new LinearLayout(this);
        distLine.setOrientation(LinearLayout.HORIZONTAL);
        distLine.setGravity(Gravity.BOTTOM);
        mHudTurn1DistView = new TextView(this);
        mHudTurn1DistView.setTextColor(0xFFF7F9FB);
        mHudTurn1DistView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 29f);
        mHudTurn1DistView.setTypeface(mMedTf);
        mHudTurn1DistView.setFontFeatureSettings("tnum");
        mHudTurn1DistView.setIncludeFontPadding(false);
        distLine.addView(mHudTurn1DistView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        mHudTurn1UnitView = new TextView(this);
        mHudTurn1UnitView.setTextColor(0xFFE0E6EC);
        mHudTurn1UnitView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        mHudTurn1UnitView.setIncludeFontPadding(false);
        LinearLayout.LayoutParams tuLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tuLp.leftMargin = dp(3);
        tuLp.bottomMargin = dp(3);
        distLine.addView(mHudTurn1UnitView, tuLp);
        tTexts.addView(distLine, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        mHudTurn1RoadView = new TextView(this);
        mHudTurn1RoadView.setTextColor(0xFFD5DCE4);
        mHudTurn1RoadView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        mHudTurn1RoadView.setMaxLines(1);
        mHudTurn1RoadView.setMaxWidth(dp(168));
        mHudTurn1RoadView.setEllipsize(TextUtils.TruncateAt.END);
        mHudTurn1RoadView.setIncludeFontPadding(false);
        LinearLayout.LayoutParams trLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        trLp.topMargin = dp(3);
        tTexts.addView(mHudTurn1RoadView, trLp);
        mHudTurn1Card.addView(tTexts, ttLp);

        tbtStack.addView(mHudTurn1Card, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        FrameLayout.LayoutParams tbtLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.END);
        tbtLp.topMargin = dp(46);
        tbtLp.rightMargin = 0;
        hud.addView(tbtStack, tbtLp);

        // --- Bottom-center Lane Guidance Card (flush to dock, exact ccNC style!) ---
        mHudLaneCard = new LinearLayout(this);
        mHudLaneCard.setOrientation(LinearLayout.HORIZONTAL);
        mHudLaneCard.setGravity(Gravity.CENTER_VERTICAL);
        mHudLaneCard.setPadding(dp(8), dp(6), dp(12), dp(6));
        mHudLaneCard.setBackground(makeCornerBox(0xEA242C36, dp(6), dp(6), 0, 0));
        mHudLaneCard.setVisibility(View.GONE);

        mHudLaneArrowsView = new LaneArrowsView(this);
        mHudLaneCard.addView(mHudLaneArrowsView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(32)));

        mHudLaneDistView = new TextView(this);
        mHudLaneDistView.setTextColor(0xFFF5F8FA);
        mHudLaneDistView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        mHudLaneDistView.setTypeface(mMedTf);
        mHudLaneDistView.setFontFeatureSettings("tnum");
        mHudLaneDistView.setIncludeFontPadding(false);
        LinearLayout.LayoutParams ldLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ldLp.leftMargin = dp(10);
        mHudLaneCard.addView(mHudLaneDistView, ldLp);

        FrameLayout.LayoutParams lnLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        lnLp.bottomMargin = 0;
        hud.addView(mHudLaneCard, lnLp);

        // --- Right-side Split Media Card (exact match to ccNC split-screen media widget) ---
        mHudMediaCard = buildHudMediaCard();
        FrameLayout.LayoutParams mcLp = new FrameLayout.LayoutParams(
                dp(266), ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.END);
        mcLp.rightMargin = dp(14);
        mcLp.bottomMargin = dp(14);
        hud.addView(mHudMediaCard, mcLp);

        // Collapsed reopen chip (shown when user collapses media card or while TBT card is active)
        mHudMediaChip = new FrameLayout(this);
        mHudMediaChip.setBackground(roundRect(0xCC242A32, dp(20), 0x33FFFFFF, 1));
        mHudMediaChip.setElevation(dp(6));
        mHudMediaChip.setVisibility(View.GONE);
        mHudMediaChip.setOnClickListener(v -> {
            TouchBeep.play(this);
            setMapMediaCollapsed(false);
        });
        ImageView chipIv = new ImageView(this);
        chipIv.setImageResource(R.drawable.ic_ccnc_media_box);
        chipIv.setColorFilter(0xFFEAF0F5);
        mHudMediaChip.addView(chipIv, new FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER));
        FrameLayout.LayoutParams chipLp = new FrameLayout.LayoutParams(
                dp(40), dp(40), Gravity.BOTTOM | Gravity.END);
        chipLp.rightMargin = dp(14);
        chipLp.bottomMargin = dp(14);
        hud.addView(mHudMediaChip, chipLp);

        syncHudMediaCard();
        return hud;
    }

    private LinearLayout buildHudMediaCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundRect(0xCC242A32, dp(8), 0x2EFFFFFF, 1));
        card.setPadding(dp(18), dp(12), dp(18), dp(14));
        card.setElevation(dp(8));
        card.setClickable(true);

        // Header: centered source title + subtle top-right collapse X
        mHudMediaHead = new FrameLayout(this);
        FrameLayout head = mHudMediaHead;
        mHudMediaSource = new TextView(this);
        mHudMediaSource.setText("블루투스 오디오");
        mHudMediaSource.setTextColor(0xFFF2F6FA);
        mHudMediaSource.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
        mHudMediaSource.setTypeface(mMedTf);
        mHudMediaSource.setGravity(Gravity.CENTER);
        mHudMediaSource.setSingleLine(true);
        mHudMediaSource.setEllipsize(TextUtils.TruncateAt.END);
        head.addView(mHudMediaSource, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));

        TextView closeX = new TextView(this);
        closeX.setText("✕");
        closeX.setTextColor(0xFFA8B3BE);
        closeX.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        closeX.setGravity(Gravity.CENTER);
        closeX.setOnClickListener(v -> {
            TouchBeep.play(this);
            setMapMediaCollapsed(true);
        });
        head.addView(closeX, new FrameLayout.LayoutParams(
                dp(26), dp(26), Gravity.END | Gravity.CENTER_VERTICAL));
        card.addView(head, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(26)));

        // Square Album Art (placeholder + real bitmap)
        mHudMediaArtWrap = new FrameLayout(this);
        FrameLayout artWrap = mHudMediaArtWrap;
        artWrap.setOnClickListener(v -> {
            TouchBeep.play(this);
            returnToHeadunit("media");
        });
        mHudMediaPlaceholder = new CcncMediaPlaceholderView(this, dp(6));
        artWrap.addView(mHudMediaPlaceholder, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        mHudMediaArt = new ImageView(this);
        mHudMediaArt.setScaleType(ImageView.ScaleType.CENTER_CROP);
        mHudMediaArt.setClipToOutline(true);
        mHudMediaArt.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override
            public void getOutline(View view, android.graphics.Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(6));
            }
        });
        mHudMediaArt.setVisibility(View.GONE);
        artWrap.addView(mHudMediaArt, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout.LayoutParams awLp = new LinearLayout.LayoutParams(dp(134), dp(134));
        awLp.gravity = Gravity.CENTER_HORIZONTAL;
        awLp.topMargin = dp(10);
        card.addView(artWrap, awLp);

        // Title & Artist
        mHudMediaTitle = new TextView(this);
        mHudMediaTitle.setText("재생 중인 미디어 없음");
        mHudMediaTitle.setTextColor(0xFFFFFFFF);
        mHudMediaTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
        mHudMediaTitle.setTypeface(mMedTf);
        mHudMediaTitle.setGravity(Gravity.CENTER);
        mHudMediaTitle.setSingleLine(true);
        mHudMediaTitle.setEllipsize(TextUtils.TruncateAt.END);
        mHudMediaTitle.setIncludeFontPadding(false);
        mHudMediaTitle.setOnClickListener(v -> {
            TouchBeep.play(this);
            returnToHeadunit("media");
        });
        LinearLayout.LayoutParams ttLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ttLp.topMargin = dp(12);
        card.addView(mHudMediaTitle, ttLp);

        mHudMediaArtist = new TextView(this);
        mHudMediaArtist.setText("");
        mHudMediaArtist.setTextColor(0xFFC2CBD4);
        mHudMediaArtist.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        mHudMediaArtist.setTypeface(mLightTf);
        mHudMediaArtist.setGravity(Gravity.CENTER);
        mHudMediaArtist.setSingleLine(true);
        mHudMediaArtist.setEllipsize(TextUtils.TruncateAt.END);
        mHudMediaArtist.setIncludeFontPadding(false);
        LinearLayout.LayoutParams atLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        atLp.topMargin = dp(3);
        card.addView(mHudMediaArtist, atLp);

        // Transport Controls: prev | play/pause | next
        mHudMediaCtrlRow = new LinearLayout(this);
        LinearLayout ctrlRow = mHudMediaCtrlRow;
        ctrlRow.setOrientation(LinearLayout.HORIZONTAL);
        ctrlRow.setGravity(Gravity.CENTER_VERTICAL);
        mHudMediaPrevBtn = makeBareBtn(R.drawable.ic_prev, 10, 6);
        mHudMediaPrevBtn.setColorFilter(0xFFFFFFFF);
        mHudMediaPrevBtn.setOnClickListener(v -> {
            TouchBeep.play(this);
            markPendingTrackDir(-1);
            TrackAnim.pulseButton(v);
            if (mMediaBridge != null) mMediaBridge.previous();
        });
        ctrlRow.addView(mHudMediaPrevBtn, new LinearLayout.LayoutParams(0, dp(36), 1f));

        mHudMediaPlayBtn = makeBareBtn(mPlaying ? R.drawable.ic_pause : R.drawable.ic_play, 10, 5);
        mHudMediaPlayBtn.setColorFilter(0xFFFFFFFF);
        mHudMediaPlayBtn.setOnClickListener(v -> {
            TouchBeep.play(this);
            TrackAnim.pulseButton(v);
            if (mMediaBridge != null) mMediaBridge.playPause();
        });
        ctrlRow.addView(mHudMediaPlayBtn, new LinearLayout.LayoutParams(0, dp(36), 1f));

        mHudMediaNextBtn = makeBareBtn(R.drawable.ic_next, 10, 6);
        mHudMediaNextBtn.setColorFilter(0xFFFFFFFF);
        mHudMediaNextBtn.setOnClickListener(v -> {
            TouchBeep.play(this);
            markPendingTrackDir(1);
            TrackAnim.pulseButton(v);
            if (mMediaBridge != null) mMediaBridge.next();
        });
        ctrlRow.addView(mHudMediaNextBtn, new LinearLayout.LayoutParams(0, dp(36), 1f));

        LinearLayout.LayoutParams crLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        crLp.topMargin = dp(12);
        card.addView(ctrlRow, crLp);

        // Progress Bar (cream-peach accent matching ccNC ref & Media screen)
        mHudMediaProgTrack = new FrameLayout(this);
        mHudMediaProgTrack.setBackground(roundRect(0x4DFFFFFF, dp(2), Color.TRANSPARENT, 0));
        mHudMediaProgFill = new View(this);
        mHudMediaProgFill.setBackground(roundRect(0xFFE8BA96, dp(2), Color.TRANSPARENT, 0));
        mHudMediaProgTrack.addView(mHudMediaProgFill, new FrameLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT));
        LinearLayout.LayoutParams ptLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(3));
        ptLp.topMargin = dp(12);
        card.addView(mHudMediaProgTrack, ptLp);

        // Elapsed / Total Time row
        mHudMediaTimeRow = new LinearLayout(this);
        LinearLayout timeRow = mHudMediaTimeRow;
        timeRow.setOrientation(LinearLayout.HORIZONTAL);
        mHudMediaPos = new TextView(this);
        mHudMediaPos.setText("0:00");
        mHudMediaPos.setTextColor(0xFFEEF2F6);
        mHudMediaPos.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        mHudMediaPos.setFontFeatureSettings("tnum");
        mHudMediaPos.setIncludeFontPadding(false);
        timeRow.addView(mHudMediaPos, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        mHudMediaDur = new TextView(this);
        mHudMediaDur.setText("0:00");
        mHudMediaDur.setTextColor(0xFFB5BFC9);
        mHudMediaDur.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        mHudMediaDur.setFontFeatureSettings("tnum");
        mHudMediaDur.setGravity(Gravity.END);
        mHudMediaDur.setIncludeFontPadding(false);
        timeRow.addView(mHudMediaDur, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout.LayoutParams trLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        trLp.topMargin = dp(6);
        card.addView(timeRow, trLp);

        return card;
    }

    private LinearLayout buildSplitMediaPanel() {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.HORIZONTAL);
        panel.setBackgroundColor(0xFF0E141B);
        panel.setClickable(true);

        // Crisp 1dp ccNC vertical split divider on left edge
        View leftDiv = new View(this);
        leftDiv.setBackgroundColor(0x28FFFFFF);
        panel.addView(leftDiv, new LinearLayout.LayoutParams(Math.max(1, dp(1)), ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout inner = new LinearLayout(this);
        inner.setOrientation(LinearLayout.VERTICAL);
        inner.setPadding(dp(22), dp(12), dp(22), dp(18));

        // Top Header: centered source + collapse button
        FrameLayout head = new FrameLayout(this);
        mSplitMediaSource = new TextView(this);
        mSplitMediaSource.setText("블루투스 오디오");
        mSplitMediaSource.setTextColor(0xFFF0F4F8);
        mSplitMediaSource.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
        mSplitMediaSource.setTypeface(mMedTf);
        mSplitMediaSource.setGravity(Gravity.CENTER);
        mSplitMediaSource.setSingleLine(true);
        mSplitMediaSource.setEllipsize(TextUtils.TruncateAt.END);
        head.addView(mSplitMediaSource, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));

        TextView closeX = new TextView(this);
        closeX.setText("✕");
        closeX.setTextColor(0xFFA0ACB8);
        closeX.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        closeX.setGravity(Gravity.CENTER);
        closeX.setOnClickListener(v -> {
            TouchBeep.play(this);
            setMapMediaCollapsed(true);
        });
        head.addView(closeX, new FrameLayout.LayoutParams(
                dp(28), dp(28), Gravity.END | Gravity.CENTER_VERTICAL));
        inner.addView(head, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(32)));

        // Centered vertical content stack
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setGravity(Gravity.CENTER);

        mSplitMediaArtWrap = new FrameLayout(this);
        FrameLayout artWrap = mSplitMediaArtWrap;
        artWrap.setOnClickListener(v -> {
            TouchBeep.play(this);
            returnToHeadunit("media");
        });
        mSplitMediaPlaceholder = new CcncMediaPlaceholderView(this, dp(8));
        artWrap.addView(mSplitMediaPlaceholder, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        mSplitMediaArt = new ImageView(this);
        mSplitMediaArt.setScaleType(ImageView.ScaleType.CENTER_CROP);
        mSplitMediaArt.setClipToOutline(true);
        mSplitMediaArt.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override
            public void getOutline(View view, android.graphics.Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(8));
            }
        });
        mSplitMediaArt.setVisibility(View.GONE);
        artWrap.addView(mSplitMediaArt, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        body.addView(artWrap, new LinearLayout.LayoutParams(dp(174), dp(174)));

        mSplitMediaTitle = new TextView(this);
        mSplitMediaTitle.setText("재생 중인 미디어 없음");
        mSplitMediaTitle.setTextColor(0xFFFFFFFF);
        mSplitMediaTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f);
        mSplitMediaTitle.setTypeface(mMedTf);
        mSplitMediaTitle.setGravity(Gravity.CENTER);
        mSplitMediaTitle.setSingleLine(true);
        mSplitMediaTitle.setEllipsize(TextUtils.TruncateAt.END);
        mSplitMediaTitle.setIncludeFontPadding(false);
        mSplitMediaTitle.setOnClickListener(v -> {
            TouchBeep.play(this);
            returnToHeadunit("media");
        });
        LinearLayout.LayoutParams ttLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ttLp.topMargin = dp(16);
        body.addView(mSplitMediaTitle, ttLp);

        mSplitMediaArtist = new TextView(this);
        mSplitMediaArtist.setText("");
        mSplitMediaArtist.setTextColor(0xFFAAB6C2);
        mSplitMediaArtist.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        mSplitMediaArtist.setTypeface(mLightTf);
        mSplitMediaArtist.setGravity(Gravity.CENTER);
        mSplitMediaArtist.setSingleLine(true);
        mSplitMediaArtist.setEllipsize(TextUtils.TruncateAt.END);
        mSplitMediaArtist.setIncludeFontPadding(false);
        LinearLayout.LayoutParams atLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        atLp.topMargin = dp(4);
        body.addView(mSplitMediaArtist, atLp);

        LinearLayout ctrlRow = new LinearLayout(this);
        ctrlRow.setOrientation(LinearLayout.HORIZONTAL);
        ctrlRow.setGravity(Gravity.CENTER_VERTICAL);
        ImageButton prevBtn = makeBareBtn(R.drawable.ic_prev, 12, 7);
        prevBtn.setColorFilter(0xFFFFFFFF);
        prevBtn.setOnClickListener(v -> {
            TouchBeep.play(this);
            markPendingTrackDir(-1);
            TrackAnim.pulseButton(v);
            if (mMediaBridge != null) mMediaBridge.previous();
        });
        ctrlRow.addView(prevBtn, new LinearLayout.LayoutParams(0, dp(42), 1f));

        mSplitMediaPlayBtn = makeBareBtn(mPlaying ? R.drawable.ic_pause : R.drawable.ic_play, 12, 6);
        mSplitMediaPlayBtn.setColorFilter(0xFFFFFFFF);
        mSplitMediaPlayBtn.setOnClickListener(v -> {
            TouchBeep.play(this);
            TrackAnim.pulseButton(v);
            if (mMediaBridge != null) mMediaBridge.playPause();
        });
        ctrlRow.addView(mSplitMediaPlayBtn, new LinearLayout.LayoutParams(0, dp(42), 1f));

        ImageButton nextBtn = makeBareBtn(R.drawable.ic_next, 12, 7);
        nextBtn.setColorFilter(0xFFFFFFFF);
        nextBtn.setOnClickListener(v -> {
            TouchBeep.play(this);
            markPendingTrackDir(1);
            TrackAnim.pulseButton(v);
            if (mMediaBridge != null) mMediaBridge.next();
        });
        ctrlRow.addView(nextBtn, new LinearLayout.LayoutParams(0, dp(42), 1f));
        LinearLayout.LayoutParams crLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        crLp.topMargin = dp(18);
        body.addView(ctrlRow, crLp);

        mSplitMediaProgTrack = new FrameLayout(this);
        mSplitMediaProgTrack.setBackground(roundRect(0x38FFFFFF, dp(2), Color.TRANSPARENT, 0));
        mSplitMediaProgFill = new View(this);
        mSplitMediaProgFill.setBackground(roundRect(0xFFE8BA96, dp(2), Color.TRANSPARENT, 0));
        mSplitMediaProgTrack.addView(mSplitMediaProgFill, new FrameLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT));
        LinearLayout.LayoutParams ptLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(3));
        ptLp.topMargin = dp(18);
        body.addView(mSplitMediaProgTrack, ptLp);

        LinearLayout timeRow = new LinearLayout(this);
        timeRow.setOrientation(LinearLayout.HORIZONTAL);
        mSplitMediaPos = new TextView(this);
        mSplitMediaPos.setText("0:00");
        mSplitMediaPos.setTextColor(0xFFEEF2F6);
        mSplitMediaPos.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        mSplitMediaPos.setFontFeatureSettings("tnum");
        mSplitMediaPos.setIncludeFontPadding(false);
        timeRow.addView(mSplitMediaPos, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        mSplitMediaDur = new TextView(this);
        mSplitMediaDur.setText("0:00");
        mSplitMediaDur.setTextColor(0xFFA6B2BE);
        mSplitMediaDur.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        mSplitMediaDur.setFontFeatureSettings("tnum");
        mSplitMediaDur.setGravity(Gravity.END);
        mSplitMediaDur.setIncludeFontPadding(false);
        timeRow.addView(mSplitMediaDur, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams trLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        trLp.topMargin = dp(7);
        body.addView(timeRow, trLp);

        inner.addView(body, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        panel.addView(inner, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        return panel;
    }

    private int effectiveMapMediaMode() {
        return mPreviewMediaModeOverride >= 0
                ? mPreviewMediaModeOverride
                : HeadunitPrefs.getMapMediaMode(this);
    }

    private void setMapMediaCollapsed(boolean collapsed) {
        mMediaCardCollapsed = collapsed;
        getSharedPreferences(HeadunitPrefs.PREFS, MODE_PRIVATE)
                .edit().putBoolean(KEY_MAP_MEDIA_COLLAPSED, collapsed).apply();
        updateHudMediaCardVisibility();
    }

    private void applyPreviewRouteTbt() {
        if (!mPreviewRouteTbt || mHudTurn1Card == null || mHudTurn2Card == null) return;
        mHudTurn2Card.setVisibility(View.VISIBLE);
        mHudTurn2Arrow.setTurnType("L");
        mHudTurn2DistView.setText("2.4");
        mHudTurn2UnitView.setText("km");
        mHudTurn2Card.setBackground(makeCornerBox(0xEA343A48, dp(8), 0, 0, 0));

        mHudTurn1Card.setVisibility(View.VISIBLE);
        mHudTurn1Arrow.setTurnType("R");
        mHudTurn1DistView.setText("300");
        mHudTurn1UnitView.setText("m");
        mHudTurn1RoadView.setText("보은대로");
        mHudTurn1RoadView.setVisibility(View.VISIBLE);
    }

    private void applyHudMediaCardMode(boolean compact) {
        if (mHudMediaCard == null || mHudMediaCompact == compact) return;
        mHudMediaCompact = compact;
        mHudMediaCard.setPadding(
                dp(compact ? 16 : 18),
                dp(compact ? 9 : 12),
                dp(compact ? 16 : 18),
                dp(compact ? 10 : 14));
        if (mHudMediaCard.getLayoutParams() instanceof FrameLayout.LayoutParams) {
            FrameLayout.LayoutParams mcLp = (FrameLayout.LayoutParams) mHudMediaCard.getLayoutParams();
            mcLp.bottomMargin = dp(compact ? 10 : 14);
            mHudMediaCard.setLayoutParams(mcLp);
        }
        if (mHudMediaHead != null) {
            mHudMediaHead.getLayoutParams().height = dp(compact ? 22 : 26);
        }
        if (mHudMediaSource != null) {
            mHudMediaSource.setTextSize(TypedValue.COMPLEX_UNIT_SP, compact ? 14f : 16f);
        }
        if (mHudMediaArtWrap != null) {
            LinearLayout.LayoutParams awLp = (LinearLayout.LayoutParams) mHudMediaArtWrap.getLayoutParams();
            int sz = dp(compact ? 82 : 134);
            awLp.width = sz;
            awLp.height = sz;
            awLp.topMargin = dp(compact ? 5 : 10);
            mHudMediaArtWrap.setLayoutParams(awLp);
        }
        if (mHudMediaTitle != null) {
            mHudMediaTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, compact ? 14f : 15.5f);
            LinearLayout.LayoutParams ttLp = (LinearLayout.LayoutParams) mHudMediaTitle.getLayoutParams();
            ttLp.topMargin = dp(compact ? 6 : 12);
            mHudMediaTitle.setLayoutParams(ttLp);
        }
        if (mHudMediaArtist != null) {
            mHudMediaArtist.setTextSize(TypedValue.COMPLEX_UNIT_SP, compact ? 11.5f : 13f);
            LinearLayout.LayoutParams atLp = (LinearLayout.LayoutParams) mHudMediaArtist.getLayoutParams();
            atLp.topMargin = dp(compact ? 2 : 3);
            mHudMediaArtist.setLayoutParams(atLp);
        }
        if (mHudMediaCtrlRow != null) {
            LinearLayout.LayoutParams crLp = (LinearLayout.LayoutParams) mHudMediaCtrlRow.getLayoutParams();
            crLp.topMargin = dp(compact ? 6 : 12);
            mHudMediaCtrlRow.setLayoutParams(crLp);
            int bh = dp(compact ? 30 : 36);
            int pv = dp(compact ? 4 : 6);
            for (ImageButton b : new ImageButton[]{mHudMediaPrevBtn, mHudMediaPlayBtn, mHudMediaNextBtn}) {
                if (b == null) continue;
                b.getLayoutParams().height = bh;
                b.setPadding(dp(10), b == mHudMediaPlayBtn ? dp(compact ? 3 : 5) : pv, dp(10),
                        b == mHudMediaPlayBtn ? dp(compact ? 3 : 5) : pv);
            }
        }
        if (mHudMediaProgTrack != null) {
            LinearLayout.LayoutParams ptLp = (LinearLayout.LayoutParams) mHudMediaProgTrack.getLayoutParams();
            ptLp.topMargin = dp(compact ? 6 : 12);
            mHudMediaProgTrack.setLayoutParams(ptLp);
        }
        if (mHudMediaTimeRow != null) {
            LinearLayout.LayoutParams trLp = (LinearLayout.LayoutParams) mHudMediaTimeRow.getLayoutParams();
            trLp.topMargin = dp(compact ? 4 : 6);
            mHudMediaTimeRow.setLayoutParams(trLp);
        }
        if (mHudMediaPos != null) mHudMediaPos.setTextSize(TypedValue.COMPLEX_UNIT_SP, compact ? 11f : 12f);
        if (mHudMediaDur != null) mHudMediaDur.setTextSize(TypedValue.COMPLEX_UNIT_SP, compact ? 11f : 12f);
        mHudMediaCard.requestLayout();
    }

    private void updateHudMediaCardVisibility() {
        updateMapMediaLayout();
    }

    private void syncWindowFocusFlag() {
        boolean hostOverlayShowing = (mSearchOverlay != null && mSearchOverlay.isShowing())
                || (mNavSettingsView != null && mNavSettingsView.getVisibility() == View.VISIBLE);
        boolean wantNotFocusable = !hostOverlayShowing;
        if (wantNotFocusable == mHostNotFocusable) return;
        mHostNotFocusable = wantNotFocusable;
        if (wantNotFocusable) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE);
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE);
        }
    }

    private void updateMapMediaLayout() {
        syncWindowFocusFlag();
        int mode = effectiveMapMediaMode();
        boolean hudVisible = mDrivingHud != null && mDrivingHud.getVisibility() == View.VISIBLE && isMapScreen();

        boolean showSplitPanel = hudVisible && mode == HeadunitPrefs.MAP_MEDIA_MODE_SPLIT && !mMediaCardCollapsed;
        boolean showSplitChip = hudVisible && mode == HeadunitPrefs.MAP_MEDIA_MODE_SPLIT && mMediaCardCollapsed;
        int wantRightMargin = showSplitPanel ? dp(280) : 0;

        if (mDisplayArea != null && mDisplayArea.getLayoutParams() instanceof FrameLayout.LayoutParams
                && wantRightMargin != mCurrentDisplayRightMarginPx) {
            mCurrentDisplayRightMarginPx = wantRightMargin;
            FrameLayout.LayoutParams daLp = (FrameLayout.LayoutParams) mDisplayArea.getLayoutParams();
            daLp.rightMargin = wantRightMargin;
            mDisplayArea.setLayoutParams(daLp);
        }
        if (mSplitMediaPanel != null) {
            if (mSplitMediaPanel.getLayoutParams() instanceof FrameLayout.LayoutParams) {
                FrameLayout.LayoutParams spLp = (FrameLayout.LayoutParams) mSplitMediaPanel.getLayoutParams();
                int wantBot = mShowBuiltInDock ? dp(48) : 0;
                if (spLp.bottomMargin != wantBot) {
                    spLp.bottomMargin = wantBot;
                    mSplitMediaPanel.setLayoutParams(spLp);
                }
            }
            mSplitMediaPanel.setVisibility(showSplitPanel ? View.VISIBLE : View.GONE);
        }
        if (mSplitReopenChip != null) {
            mSplitReopenChip.setVisibility(showSplitChip ? View.VISIBLE : View.GONE);
        }

        if (mHudMediaCard != null && mHudMediaChip != null) {
            if (mode == HeadunitPrefs.MAP_MEDIA_MODE_CARD) {
                boolean tbtActive = mPreviewRouteTbt
                        || (mHudTurn1Card != null && mHudTurn1Card.getVisibility() == View.VISIBLE)
                        || (mHudTurn2Card != null && mHudTurn2Card.getVisibility() == View.VISIBLE);
                applyHudMediaCardMode(tbtActive);
                boolean showCard = !mMediaCardCollapsed;
                mHudMediaCard.setVisibility(showCard ? View.VISIBLE : View.GONE);
                mHudMediaChip.setVisibility(showCard ? View.GONE : View.VISIBLE);
            } else {
                mHudMediaCard.setVisibility(View.GONE);
                mHudMediaChip.setVisibility(View.GONE);
            }
        }
    }

    private void syncHudMediaCard() {
        if (mPreviewMediaCard) {
            applyMediaViews("블루투스 오디오", "퇴사할게여 (Narr. 기안84)", "소연",
                    null, true, "3:18", "3:31", 198f / 211f);
            updateMapMediaLayout();
            return;
        }
        String src = "블루투스 오디오";
        if (mMediaBridge != null && mMediaBridge.isLocalSource()) {
            String l = mMediaBridge.getActiveSourceLabel();
            if (l != null && !l.trim().isEmpty()) src = l.trim();
        }
        String t = mCurTitle.isEmpty() ? "재생 중인 미디어 없음" : mCurTitle;
        applyMediaViews(src, t, mCurArtist, mCurArt, mPlaying, null, null, -1f);
        updateHudMediaProgress();
        updateMapMediaLayout();
    }

    private void applyMediaViews(String src, String title, String artist, Bitmap art, boolean playing,
                                 String posTxt, String durTxt, float ratio) {
        boolean hasArt = art != null;
        if (mHudMediaSource != null) mHudMediaSource.setText(src);
        if (mHudMediaTitle != null) mHudMediaTitle.setText(title);
        if (mHudMediaArtist != null) {
            mHudMediaArtist.setText(artist);
            mHudMediaArtist.setVisibility(artist.isEmpty() ? View.GONE : View.VISIBLE);
        }
        if (mHudMediaArt != null) {
            if (hasArt) mHudMediaArt.setImageBitmap(art);
            mHudMediaArt.setVisibility(hasArt ? View.VISIBLE : View.GONE);
        }
        if (mHudMediaPlaceholder != null) mHudMediaPlaceholder.setVisibility(hasArt ? View.GONE : View.VISIBLE);
        if (mHudMediaPlayBtn != null) mHudMediaPlayBtn.setImageResource(playing ? R.drawable.ic_pause : R.drawable.ic_play);
        if (posTxt != null && mHudMediaPos != null) mHudMediaPos.setText(posTxt);
        if (durTxt != null && mHudMediaDur != null) mHudMediaDur.setText(durTxt);

        if (mSplitMediaSource != null) mSplitMediaSource.setText(src);
        if (mSplitMediaTitle != null) mSplitMediaTitle.setText(title);
        if (mSplitMediaArtist != null) {
            mSplitMediaArtist.setText(artist);
            mSplitMediaArtist.setVisibility(artist.isEmpty() ? View.GONE : View.VISIBLE);
        }
        if (mSplitMediaArt != null) {
            if (hasArt) mSplitMediaArt.setImageBitmap(art);
            mSplitMediaArt.setVisibility(hasArt ? View.VISIBLE : View.GONE);
        }
        if (mSplitMediaPlaceholder != null) mSplitMediaPlaceholder.setVisibility(hasArt ? View.GONE : View.VISIBLE);
        if (mSplitMediaPlayBtn != null) mSplitMediaPlayBtn.setImageResource(playing ? R.drawable.ic_pause : R.drawable.ic_play);
        if (posTxt != null && mSplitMediaPos != null) mSplitMediaPos.setText(posTxt);
        if (durTxt != null && mSplitMediaDur != null) mSplitMediaDur.setText(durTxt);

        if (ratio >= 0f) {
            setTrackRatio(mHudMediaProgTrack, mHudMediaProgFill, ratio);
            setTrackRatio(mSplitMediaProgTrack, mSplitMediaProgFill, ratio);
        }
    }

    private void updateHudMediaProgress() {
        if (mPreviewMediaCard) return;
        boolean cardVis = mHudMediaCard != null && mHudMediaCard.getVisibility() == View.VISIBLE;
        boolean splitVis = mSplitMediaPanel != null && mSplitMediaPanel.getVisibility() == View.VISIBLE;
        if (!cardVis && !splitVis) return;
        long posMs = 0L;
        if (mLastPlaybackState != null) {
            posMs = mLastPlaybackState.getPosition();
            if (mLastPlaybackState.getState() == PlaybackState.STATE_PLAYING) {
                long dt = SystemClock.elapsedRealtime() - mLastPlaybackState.getLastPositionUpdateTime();
                if (dt > 0) posMs += Math.round(dt * mLastPlaybackState.getPlaybackSpeed());
            }
        }
        if (mCurDurationMs > 0L) posMs = Math.min(posMs, mCurDurationMs);
        posMs = Math.max(0L, posMs);
        String pt = formatMediaTime(posMs);
        String dtStr = formatMediaTime(mCurDurationMs);
        float ratio = mCurDurationMs > 0L ? Math.min(1f, Math.max(0f, (float) posMs / (float) mCurDurationMs)) : 0f;
        if (mHudMediaPos != null) mHudMediaPos.setText(pt);
        if (mHudMediaDur != null) mHudMediaDur.setText(dtStr);
        if (mSplitMediaPos != null) mSplitMediaPos.setText(pt);
        if (mSplitMediaDur != null) mSplitMediaDur.setText(dtStr);
        setTrackRatio(mHudMediaProgTrack, mHudMediaProgFill, ratio);
        setTrackRatio(mSplitMediaProgTrack, mSplitMediaProgFill, ratio);
    }

    private void setTrackRatio(FrameLayout track, View fill, float ratio) {
        if (track == null || fill == null) return;
        final float r = Math.max(0f, Math.min(1f, ratio));
        int trackW = track.getWidth();
        if (trackW <= 0) {
            track.post(() -> setTrackRatio(track, fill, r));
            return;
        }
        ViewGroup.LayoutParams lp = fill.getLayoutParams();
        int targetW = Math.round(trackW * r);
        if (lp.width != targetW) {
            lp.width = targetW;
            fill.setLayoutParams(lp);
        }
    }

    private static String formatMediaTime(long ms) {
        if (ms <= 0L) return "0:00";
        long sec = ms / 1000L;
        long h = sec / 3600L;
        long m = (sec % 3600L) / 60L;
        long s = sec % 60L;
        if (h > 0) return String.format(Locale.US, "%d:%02d:%02d", h, m, s);
        return String.format(Locale.US, "%d:%02d", m, s);
    }

    private FrameLayout buildPreviewHudOverlay() {
        FrameLayout hud = new FrameLayout(this);
        hud.setClickable(false);
        hud.setFocusable(false);

        // Top-left dark slate Route Proposal card (exact match to ccNC reference!)
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(makeFlatBox(0xF5243240, dp(4)));
        card.setClickable(true);
        card.setElevation(dp(4));

        TextView header = new TextView(this);
        header.setText("경로 제안");
        header.setTextColor(0xFFF0F4F8);
        header.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f);
        header.setTypeface(mMedTf);
        header.setPadding(dp(20), dp(14), dp(20), dp(12));
        card.addView(header);

        ScrollView previewScroll = new ScrollView(this);
        mPreviewRowsBox = new LinearLayout(this);
        mPreviewRowsBox.setOrientation(LinearLayout.VERTICAL);
        previewScroll.addView(mPreviewRowsBox, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        card.addView(previewScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        View div2 = new View(this);
        div2.setBackgroundColor(0x1CFFFFFF);
        LinearLayout.LayoutParams d2Lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 1);
        d2Lp.leftMargin = dp(16);
        d2Lp.rightMargin = dp(16);
        card.addView(div2, d2Lp);

        mPreviewOtherBtn = new TextView(this);
        mPreviewOtherBtn.setText("다른 경로");
        mPreviewOtherBtn.setTextColor(0xFFEAF0F5);
        mPreviewOtherBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        mPreviewOtherBtn.setGravity(Gravity.CENTER);
        mPreviewOtherBtn.setPadding(dp(12), dp(14), dp(12), dp(14));
        mPreviewOtherBtn.setOnClickListener(v -> {
            TouchBeep.play(this);
            cancelPreviewAutoStartByTouch();
            NavBridgeService.SafeDriveState st = NavBridgeService.getLastState();
            List<NavBridgeService.RouteOption> opts = st != null ? st.routeOptions : null;
            if (opts != null && opts.size() > 3) {
                mPreviewShowAllRoutes = !mPreviewShowAllRoutes;
                mLastRouteKey = "";
                updatePreviewHud(st);
            } else if (opts != null && opts.size() >= 2) {
                int nextIdx = (mSelectedRouteIdx + 1) % opts.size();
                NavBridgeService.RouteOption opt = opts.get(nextIdx);
                mSelectedRouteIdx = nextIdx;
                mLastRouteKey = "";
                NavBridgeService.clickRouteOption(opt);
                updatePreviewHud(st);
                Toast.makeText(this, "경로 변경: " + opt.label, Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(this, "선택 가능한 다른 경로가 없습니다.", Toast.LENGTH_SHORT).show();
            }
        });
        card.addView(mPreviewOtherBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        FrameLayout.LayoutParams cardLp = new FrameLayout.LayoutParams(
                dp(344), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.START);
        cardLp.leftMargin = dp(8);
        cardLp.topMargin = dp(6);
        hud.addView(card, cardLp);

        // Top-right borderless floating clock
        TextView[] clkViews = makeFloatingClock();
        mPreviewClockTime = clkViews[0];
        mPreviewClockAmPm = clkViews[1];
        FrameLayout.LayoutParams clLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.END);
        clLp.topMargin = dp(10);
        clLp.rightMargin = dp(14);
        hud.addView((View) clkViews[0].getParent(), clLp);

        return hud;
    }

    private FrameLayout makeHudTile(int fill, int radiusPx) {
        FrameLayout f = new FrameLayout(this);
        f.setBackground(makeFlatBox(fill, radiusPx));
        return f;
    }

    private LinearLayout.LayoutParams makeRailTileLp(int widthPx, int topGapPx) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(widthPx, 0, 1f);
        lp.topMargin = topGapPx;
        return lp;
    }

    private TextView[] makeFloatingClock() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.BOTTOM);

        TextView time = new TextView(this);
        time.setTextColor(0xFFF5F8FA);
        time.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f);
        time.setTypeface(mLightTf);
        time.setFontFeatureSettings("tnum");
        time.setIncludeFontPadding(false);
        time.setShadowLayer(8f, 0f, 1.5f, 0xCC000000);
        box.addView(time, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView ap = new TextView(this);
        ap.setTextColor(0xFFE0E7EE);
        ap.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        ap.setIncludeFontPadding(false);
        ap.setShadowLayer(6f, 0f, 1f, 0xCC000000);
        LinearLayout.LayoutParams apLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        apLp.leftMargin = dp(4);
        apLp.bottomMargin = dp(2);
        box.addView(ap, apLp);
        return new TextView[]{time, ap};
    }

    private GradientDrawable makeFlatBox(int fill, int radiusPx) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(radiusPx);
        return d;
    }

    private GradientDrawable makeCornerBox(int fill, int tl, int tr, int br, int bl) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadii(new float[]{tl, tl, tr, tr, br, br, bl, bl});
        return d;
    }

    private void updateHudClocks() {
        Date now = new Date();
        String t = mTimeFmt.format(now);
        String ap = mAmPmFmt.format(now);
        if (mHudClockTime != null) mHudClockTime.setText(t);
        if (mHudClockAmPm != null) mHudClockAmPm.setText(ap);
        if (mPreviewClockTime != null) mPreviewClockTime.setText(t);
        if (mPreviewClockAmPm != null) mPreviewClockAmPm.setText(ap);
        if (mNavSettingsView != null && mNavSettingsView.isShowing()) mNavSettingsView.updateClock();
        if (mSearchOverlay != null && mSearchOverlay.isShowing()) mSearchOverlay.updateClock();
    }

    private void startCompassUpdates() {
        if (mCompassRegistered || mLocationManager == null) return;
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            return;
        }
        try {
            Location last = mLocationManager.getLastKnownLocation(LocationManager.GPS_PROVIDER);
            if (last != null && last.hasBearing()) updateCompassHeading(last.getBearing());
            mLocationManager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 1f, mBearingListener, Looper.getMainLooper());
            mCompassRegistered = true;
        } catch (Throwable ignored) {}
    }

    private void stopCompassUpdates() {
        if (!mCompassRegistered || mLocationManager == null) return;
        try {
            mLocationManager.removeUpdates(mBearingListener);
        } catch (Throwable ignored) {}
        mCompassRegistered = false;
    }

    private void updateCompassHeading(float bearingDeg) {
        if (mHudCompassLbl == null || mHudCompassIv == null) return;
        float norm = ((bearingDeg % 360f) + 360f) % 360f;
        String[] dirs = {"N", "NE", "E", "SE", "S", "SW", "W", "NW"};
        int idx = Math.round(norm / 45f) % 8;
        mHudCompassLbl.setText(dirs[idx]);
        mHudCompassIv.setRotation(-norm);
    }

    private boolean isHudCapable() {
        return HeadunitPrefs.isFullCcncHudEnabled(this)
                && HeadunitPrefs.isXposedHookActive(this)
                && HeadunitPrefs.isNmapBarBridgeEnabled(this)
                && HeadunitPrefs.NAVER_MAP_PKG.equals(mPkg)
                && mShowBuiltInDock;
    }

    private void revealOriginalTemporarily() {
        mTempRevealOverlay = true;
        mRevealSawLeave = false;
        MapDisplayProvider.sHideExtOverlay = false;
        hideHudOverlays();
        if (mRestoreHudChip != null) mRestoreHudChip.setVisibility(View.VISIBLE);
        NavBridgeService.requestScan();
    }

    private void hideHudOverlays() {
        if (mDrivingHud != null) mDrivingHud.setVisibility(View.GONE);
        if (mPreviewHud != null) mPreviewHud.setVisibility(View.GONE);
        if (mRestoreHudChip != null) mRestoreHudChip.setVisibility(View.GONE);
        updateMapMediaLayout();
    }

    private void applyHudVisualPrefs() {
        float scale = HeadunitPrefs.isHudLargeText(this) ? 1.14f : 1.0f;
        if (mHudSpeedView != null) mHudSpeedView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 35f * scale);
        if (mHudTurn1DistView != null) mHudTurn1DistView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 29f * scale);
        if (mHudTurn1RoadView != null) mHudTurn1RoadView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f * scale);
        if (mHudTurn2DistView != null) mHudTurn2DistView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f * scale);
        if (mHudLaneDistView != null) mHudLaneDistView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f * scale);
        int theme = HeadunitPrefs.getHudThemeMode(this);
        int t1Bg = theme == 1 ? 0xE63D4958 : (theme == 2 ? 0xFA222832 : 0xF2353B4B);
        int t2Bg = theme == 1 ? 0xDF3B4756 : (theme == 2 ? 0xF420252E : 0xEA343A48);
        int laneBg = theme == 1 ? 0xDA2F3A47 : (theme == 2 ? 0xF4181E25 : 0xE6262E38);
        if (mHudTurn1Card != null) mHudTurn1Card.setBackground(makeCornerBox(t1Bg, dp(8), 0, 0, dp(8)));
        if (mHudTurn2Card != null) mHudTurn2Card.setBackground(makeCornerBox(t2Bg, dp(8), 0, 0, 0));
        if (mHudLaneCard != null) mHudLaneCard.setBackground(makeCornerBox(laneBg, dp(6), dp(6), 0, 0));
        mLastHudSpeed = null;
        mLastHudSafetyKey = null;
        mLastHudTurnPayload = null;
        mLastHudLanePayload = null;
    }

    private void updateDrivingHud(NavBridgeService.SafeDriveState st) {
        if (mDrivingHud == null) return;
        boolean showSpeed = HeadunitPrefs.isHudShowSpeed(this);
        if (!showSpeed) {
            mLastHudSpeed = "";
            mHudSpeedView.setVisibility(View.GONE);
        } else if (!st.speed.equals(mLastHudSpeed)) {
            mLastHudSpeed = st.speed;
            mHudSpeedView.setVisibility(st.speed.isEmpty() ? View.GONE : View.VISIBLE);
            if (!st.speed.isEmpty()) mHudSpeedView.setText(st.speed);
        }
        updateSafetyBadge(st);
        updateTurnCards(st);
        if (mPreviewRouteTbt) applyPreviewRouteTbt();
        updateLaneCard(st);
        updateHudMediaCardVisibility();
    }

    private void updateSafetyBadge(NavBridgeService.SafeDriveState st) {
        if (mHudSafetyBadge == null || st == null) return;
        boolean showCamPref = HeadunitPrefs.isHudShowCamera(this);
        int alertMaxM = HeadunitPrefs.getHudCamAlertMeters(this);
        boolean overWarn = HeadunitPrefs.isHudOverSpeedWarn(this);
        boolean showAvg = HeadunitPrefs.isHudShowAvgSpeed(this);
        String safePayload = MapDisplayProvider.sSafetyData != null ? MapDisplayProvider.sSafetyData : "";
        String limA11y = st.speedLimit != null ? st.speedLimit.trim() : "";
        String camDistA11y = st.cameraDist != null ? st.cameraDist.trim() : "";
        String key = safePayload + "#" + limA11y + "#" + camDistA11y + "#" + showCamPref + "#" + alertMaxM + "#" + overWarn + "#" + showAvg;
        if (key.equals(mLastHudSafetyKey)) return;
        mLastHudSafetyKey = key;

        if (!showCamPref) {
            mHudSafetyBadge.setVisibility(View.GONE);
            return;
        }

        int distM = -1, secAvg = -1, secRemain = -1;
        String limit = limA11y;
        boolean hasCam = !camDistA11y.isEmpty() || !st.cameraType.isEmpty();
        boolean over = false;
        if (!safePayload.isEmpty()) {
            String[] c = safePayload.split("\\|", -1);
            if (c.length >= 6) {
                String cat = c[0];
                try { distM = Integer.parseInt(c[1]); } catch (Throwable ignored) {}
                int lp = -1;
                try { lp = Integer.parseInt(c[2]); } catch (Throwable ignored) {}
                if (lp > 0) limit = String.valueOf(lp);
                try { secAvg = Integer.parseInt(c[3]); } catch (Throwable ignored) {}
                try { secRemain = Integer.parseInt(c[4]); } catch (Throwable ignored) {}
                over = "1".equals(c[5]);
                if ("SectionSpeedCam".equals(cat) || "SpeedCam".equals(cat) || "ProtectionZone".equals(cat)) {
                    hasCam = true;
                }
            }
        }

        String distNum = "", distUnit = "";
        int effectiveMeters = (secAvg >= 0 && secRemain >= 0) ? secRemain : distM;
        if (effectiveMeters >= 0) {
            String[] pair = formatMetersPair(effectiveMeters);
            distNum = pair[0];
            distUnit = pair[1];
        } else if (!camDistA11y.isEmpty()) {
            if (camDistA11y.endsWith("km")) {
                distNum = camDistA11y.substring(0, camDistA11y.length() - 2).trim();
                distUnit = "km";
            } else if (camDistA11y.endsWith("m")) {
                distNum = camDistA11y.substring(0, camDistA11y.length() - 1).trim();
                distUnit = "m";
            } else {
                distNum = camDistA11y;
            }
        }

        if (alertMaxM > 0 && effectiveMeters > alertMaxM && secAvg < 0) {
            mHudSafetyBadge.setVisibility(View.GONE);
            return;
        }
        boolean show = !limit.isEmpty() || hasCam || !distNum.isEmpty();
        mHudSafetyBadge.setVisibility(show ? View.VISIBLE : View.GONE);
        if (show) {
            mHudSafetyBadge.setData(limit, hasCam, distNum, distUnit, showAvg ? secAvg : -1, overWarn && over);
        }
    }

    private void updateTurnCards(NavBridgeService.SafeDriveState st) {
        if (mHudTurn1Card == null || st == null) return;
        boolean showTbtPref = HeadunitPrefs.isHudShowTbt(this);
        int distMode = HeadunitPrefs.getHudDistMode(this); // 0=구간별, 1=합산
        boolean route = st.isRouteGuidance;
        String turnPayload = MapDisplayProvider.sTurnData != null ? MapDisplayProvider.sTurnData : "";
        String tKey = route + "|" + showTbtPref + "|" + distMode + "|" + turnPayload + "|" + st.turn1Dist + "|" + st.turn1Unit + "|" + st.turn1Road
                + "|" + st.turn2Dist + "|" + st.turn2Unit;
        if (tKey.equals(mLastHudTurnPayload)) return;
        mLastHudTurnPayload = tKey;

        if (!showTbtPref) {
            mHudTurn1Card.setVisibility(View.GONE);
            mHudTurn2Card.setVisibility(View.GONE);
            return;
        }

        String t1Type = "F", t1Label = "", t2Type = "F";
        int t1Meters = -1, t2Meters = -1;
        if (!turnPayload.isEmpty()) {
            String[] halves = turnPayload.split("\n", -1);
            if (halves.length >= 1 && !halves[0].isEmpty()) {
                String[] c = halves[0].split("\\|", -1);
                if (c.length >= 3) {
                    t1Type = c[0].isEmpty() ? "F" : c[0];
                    t1Label = c[1];
                    try { t1Meters = Integer.parseInt(c[2]); } catch (Throwable ignored) {}
                }
            }
            if (halves.length >= 2 && !halves[1].isEmpty()) {
                String[] c = halves[1].split("\\|", -1);
                if (c.length >= 3) {
                    t2Type = c[0].isEmpty() ? "F" : c[0];
                    try {
                        int seg = Integer.parseInt(c[2]);
                        int cum = (c.length >= 5) ? Integer.parseInt(c[4]) : seg;
                        t2Meters = (distMode == 1 && cum > 0) ? cum : seg;
                    } catch (Throwable ignored) {}
                }
            }
        }

        String d1Val = t1Meters >= 0 ? formatMetersPair(t1Meters)[0] : st.turn1Dist;
        String d1Unit = t1Meters >= 0 ? formatMetersPair(t1Meters)[1] : (st.turn1Unit.isEmpty() ? "m" : st.turn1Unit);
        boolean showT1 = route && !d1Val.isEmpty();
        mHudTurn1Card.setVisibility(showT1 ? View.VISIBLE : View.GONE);
        if (showT1) {
            mHudTurn1Arrow.setTurnType(t1Type);
            mHudTurn1DistView.setText(d1Val);
            mHudTurn1UnitView.setText(d1Unit);
            String sub = !t1Label.isEmpty() ? t1Label : st.turn1Road;
            mHudTurn1RoadView.setVisibility(sub.isEmpty() ? View.GONE : View.VISIBLE);
            if (!sub.isEmpty()) mHudTurn1RoadView.setText(sub);
        }

        String d2Val = t2Meters >= 0 ? formatMetersPair(t2Meters)[0] : st.turn2Dist;
        String d2Unit = t2Meters >= 0 ? formatMetersPair(t2Meters)[1] : (st.turn2Unit.isEmpty() ? "m" : st.turn2Unit);
        boolean showT2 = route && !d2Val.isEmpty();
        mHudTurn2Card.setVisibility(showT2 ? View.VISIBLE : View.GONE);
        if (showT2) {
            mHudTurn2Arrow.setTurnType(t2Type);
            mHudTurn2DistView.setText(d2Val);
            mHudTurn2UnitView.setText(d2Unit);
            mHudTurn2Card.setBackground(makeCornerBox(0xEA343A48, dp(8), 0, 0, showT1 ? 0 : dp(8)));
        }
    }

    private static String[] formatMetersPair(int meters) {
        if (meters >= 1000) {
            return new String[]{String.format(Locale.US, "%.1f", meters / 1000.0), "km"};
        }
        return new String[]{String.valueOf(meters), "m"};
    }

    private void updateLaneCard(NavBridgeService.SafeDriveState st) {
        if (mHudLaneCard == null || st == null) return;
        if (!HeadunitPrefs.isHudShowLane(this)) {
            mLastHudLanePayload = "OFF";
            mHudLaneCard.setVisibility(View.GONE);
            return;
        }
        String payload = MapDisplayProvider.sLaneData != null ? MapDisplayProvider.sLaneData : "";
        String laneDist = st.laneDist != null ? st.laneDist.trim() : "";
        long ageMs = System.currentTimeMillis() - MapDisplayProvider.sLaneTimeMs;
        // Do not expire while stationary at a red light as long as Naver's lane bar is still visible.
        boolean hasFreshPayload = !payload.isEmpty() && (!laneDist.isEmpty() || ageMs < 6000L);
        String key = (hasFreshPayload ? payload : "") + "#" + laneDist + "#" + st.isRouteGuidance;
        if (key.equals(mLastHudLanePayload) && st.isRouteGuidance == mLastHudIsRoute && laneDist.equals(mLastHudLane)) {
            return;
        }
        mLastHudLanePayload = key;
        mLastHudLane = laneDist;
        mLastHudIsRoute = st.isRouteGuidance;

        List<LaneSlot> slots = hasFreshPayload ? parseLaneSlots(payload) : null;
        if (slots != null && !slots.isEmpty()) {
            String distText = !laneDist.isEmpty() ? laneDist : parseLaneDistanceText(payload);
            mHudLaneCard.setVisibility(View.VISIBLE);
            mHudLaneArrowsView.setVisibility(View.VISIBLE);
            mHudLaneArrowsView.setSlots(slots);
            mHudLaneCard.setPadding(dp(8), dp(6), distText.isEmpty() ? dp(8) : dp(14), dp(6));
            boolean hasDist = !distText.isEmpty();
            mHudLaneDistView.setVisibility(hasDist ? View.VISIBLE : View.GONE);
            if (hasDist) mHudLaneDistView.setText(formatDistWithSpace(distText));
        } else if (!laneDist.isEmpty()) {
            // Fallback when LSPosed lane stream has not reported yet
            mHudLaneCard.setVisibility(View.VISIBLE);
            mHudLaneArrowsView.setVisibility(View.GONE);
            mHudLaneDistView.setVisibility(View.VISIBLE);
            mHudLaneCard.setPadding(dp(16), dp(7), dp(16), dp(7));
            mHudLaneDistView.setText("차선 안내 " + formatDistWithSpace(laneDist));
        } else {
            mHudLaneCard.setVisibility(View.GONE);
        }
    }

    private static String formatDistWithSpace(String s) {
        if (s.endsWith("km") && !s.endsWith(" km")) return s.substring(0, s.length() - 2) + " km";
        if (s.endsWith("m") && !s.endsWith(" m")) return s.substring(0, s.length() - 1) + " m";
        return s;
    }

    private static String parseLaneDistanceText(String payload) {
        int bar = payload.indexOf('|');
        if (bar <= 0) return "";
        try {
            int meters = Integer.parseInt(payload.substring(0, bar));
            if (meters < 0) return "";
            if (meters >= 1000) return String.format(Locale.US, "%.1f km", meters / 1000.0);
            return meters + " m";
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static List<LaneSlot> parseLaneSlots(String payload) {
        int bar = payload.indexOf('|');
        if (bar < 0 || bar + 1 >= payload.length()) return null;
        String[] parts = payload.substring(bar + 1).split(";");
        List<LaneSlot> out = new ArrayList<>(parts.length);
        boolean anySelective = false;
        for (String p : parts) {
            String[] cols = p.split(":", -1);
            if (cols.length < 4 || cols[0].isEmpty()) continue;
            String[] guides = cols[0].split("\\+");
            String[] valids = cols[1].isEmpty() ? new String[0] : cols[1].split("\\+");
            boolean rec = "1".equals(cols[2]);
            String color = cols[3];
            if (rec || valids.length > 0) anySelective = true;
            out.add(new LaneSlot(guides, valids, rec, color));
        }
        if (out.isEmpty()) return null;
        if (!anySelective) {
            // In safety-driving mode where no lane is selectively recommended, show all brightly.
            for (LaneSlot s : out) s.showAllBright = true;
        }
        return out;
    }

    private static final class LaneSlot {
        final String[] guides;
        final String[] valids;
        final boolean recommended;
        final String colorCode;
        boolean showAllBright = false;

        LaneSlot(String[] guides, String[] valids, boolean recommended, String colorCode) {
            this.guides = guides;
            this.valids = valids;
            this.recommended = recommended;
            this.colorCode = colorCode;
        }

        boolean isArrowActive(String code) {
            if (showAllBright) return true;
            for (String v : valids) {
                if (code.equals(v)) return true;
            }
            return valids.length == 0 && recommended;
        }
    }

    private static final class CompassNeedleView extends View {
        private final Paint mPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path mPath = new Path();
        CompassNeedleView(Context ctx) {
            super(ctx);
            mPaint.setStyle(Paint.Style.FILL);
        }
        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            float cx = w * 0.5f, cy = h * 0.5f;
            float rx = w * 0.14f, ry = h * 0.42f;
            // North red diamond half
            mPath.reset();
            mPath.moveTo(cx, cy - ry);
            mPath.lineTo(cx + rx, cy);
            mPath.lineTo(cx - rx, cy);
            mPath.close();
            mPaint.setColor(0xFFD93232);
            c.drawPath(mPath, mPaint);
            // South grey-white diamond half
            mPath.reset();
            mPath.moveTo(cx, cy + ry);
            mPath.lineTo(cx + rx, cy);
            mPath.lineTo(cx - rx, cy);
            mPath.close();
            mPaint.setColor(0xFFD4DCE4);
            c.drawPath(mPath, mPaint);
        }
    }

    private static final class ScaleTriangleView extends View {
        private final Paint mPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path mPath = new Path();
        ScaleTriangleView(Context ctx) {
            super(ctx);
            mPaint.setStyle(Paint.Style.FILL);
            mPaint.setColor(0xFF9AA5B1);
        }
        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            mPath.reset();
            mPath.moveTo(w * 0.5f, 0f);
            mPath.lineTo(w, h);
            mPath.lineTo(0f, h);
            mPath.close();
            c.drawPath(mPath, mPaint);
        }
    }

    private static final class SafetyEnforcementView extends View {
        private final float mD;
        private final Paint mPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint mLimitPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint mDistPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint mUnitPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint mAvgLblPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint mAvgNumPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF mRect = new RectF();
        private final Path mPath = new Path();

        private String mLimit = "";
        private boolean mHasCam = false;
        private String mDistNum = "";
        private String mDistUnit = "";
        private int mSecAvg = -1;
        private boolean mOverSpeed = false;

        SafetyEnforcementView(Context ctx, Typeface medTf) {
            super(ctx);
            mD = ctx.getResources().getDisplayMetrics().density;

            mLimitPaint.setColor(0xFF0A0D10);
            mLimitPaint.setTypeface(medTf);
            mLimitPaint.setTextAlign(Paint.Align.CENTER);
            mLimitPaint.setLetterSpacing(-0.04f);
            mLimitPaint.setFontFeatureSettings("tnum");

            mDistPaint.setColor(0xFFEAEFF3);
            mDistPaint.setTypeface(medTf);
            mDistPaint.setTextSize(13.5f * mD);
            mDistPaint.setFontFeatureSettings("tnum");

            mUnitPaint.setColor(0xFFD5DEE6);
            mUnitPaint.setTypeface(medTf);
            mUnitPaint.setTextSize(10.5f * mD);

            mAvgLblPaint.setColor(0xFFEAEFF3);
            mAvgLblPaint.setTypeface(medTf);
            mAvgLblPaint.setTextSize(11f * mD);
            mAvgLblPaint.setTextAlign(Paint.Align.CENTER);

            mAvgNumPaint.setTypeface(medTf);
            mAvgNumPaint.setTextSize(25f * mD);
            mAvgNumPaint.setTextAlign(Paint.Align.CENTER);
            mAvgNumPaint.setLetterSpacing(-0.02f);
            mAvgNumPaint.setFontFeatureSettings("tnum");
        }

        void setData(String limit, boolean hasCam, String distNum, String distUnit, int secAvg, boolean over) {
            mLimit = limit != null ? limit : "";
            mHasCam = hasCam;
            mDistNum = distNum != null ? distNum : "";
            mDistUnit = distUnit != null ? distUnit : "";
            mSecAvg = secAvg;
            mOverSpeed = over;
            requestLayout();
            invalidate();
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            float circleD = 60f * mD;
            float wingW = mSecAvg >= 0 ? 64f * mD : 0f;
            float flapH = !mDistNum.isEmpty() ? 22f * mD : 0f;
            setMeasuredDimension(Math.round(circleD + wingW), Math.round(circleD + flapH));
        }

        @Override
        protected void onDraw(Canvas c) {
            float circleD = 60f * mD;
            float rOuter = circleD * 0.5f;
            float cx = rOuter, cy = rOuter;
            float flapRad = 6f * mD;
            boolean hasDist = !mDistNum.isEmpty();
            boolean hasWing = mSecAvg >= 0;

            mPaint.setStyle(Paint.Style.FILL);

            // 1) Unified dark navy-slate wing ("평균 속도 80") tucked behind red circle
            if (hasWing) {
                float wTop = 2f * mD;
                float wBot = circleD - 2f * mD;
                float wRight = circleD + 64f * mD;
                mPaint.setColor(0xE81A232C);
                mRect.set(cx - 2f * mD, wTop, wRight, wBot);
                mPath.reset();
                mPath.addRoundRect(mRect, new float[]{0, 0, flapRad, flapRad, flapRad, flapRad, 0, 0},
                        Path.Direction.CW);
                c.drawPath(mPath, mPaint);

                float wingCx = circleD + 30f * mD;
                c.drawText("평균 속도", wingCx, wTop + 17.5f * mD, mAvgLblPaint);

                int limitVal = 0;
                try { limitVal = Integer.parseInt(mLimit); } catch (Throwable ignored) {}
                boolean overLimit = mOverSpeed || (limitVal > 0 && mSecAvg > limitVal);
                mAvgNumPaint.setColor(overLimit ? 0xFFFF3B30 : 0xFF84F446);
                Paint.FontMetrics fm = mAvgNumPaint.getFontMetrics();
                c.drawText(String.valueOf(mSecAvg), wingCx,
                        wTop + 37f * mD - (fm.ascent + fm.descent) * 0.5f, mAvgNumPaint);
            }

            // 2) Unified dark navy-slate lower flap ("500 m") tucked behind bottom half of red circle
            if (hasDist) {
                float fBot = circleD + 22f * mD;
                mPaint.setColor(0xEC1B242D);
                mRect.set(0f, cy - 2f * mD, circleD, fBot);
                mPath.reset();
                mPath.addRoundRect(mRect, new float[]{0, 0, 0, 0, flapRad, flapRad, flapRad, flapRad},
                        Path.Direction.CW);
                c.drawPath(mPath, mPaint);

                float nw = mDistPaint.measureText(mDistNum);
                float gap = mDistUnit.isEmpty() ? 0f : 1.5f * mD;
                float uw = mDistUnit.isEmpty() ? 0f : mUnitPaint.measureText(mDistUnit);
                float startX = cx - (nw + gap + uw) * 0.5f;
                Paint.FontMetrics dfm = mDistPaint.getFontMetrics();
                float baseY = circleD + 11f * mD - (dfm.ascent + dfm.descent) * 0.5f;
                c.drawText(mDistNum, startX, baseY, mDistPaint);
                if (!mDistUnit.isEmpty()) {
                    c.drawText(mDistUnit, startX + nw + gap, baseY, mUnitPaint);
                }
            }

            // 3) Crisp off-white disc + vivid #D9080E red ring (exact Hyundai/Kia ccNC proportions)
            float stroke = 5.4f * mD;
            float rMid = rOuter - stroke * 0.5f;
            mPaint.setStyle(Paint.Style.FILL);
            mPaint.setColor(0xFFEEF0F2);
            c.drawCircle(cx, cy, rOuter - stroke * 0.5f, mPaint);

            mPaint.setStyle(Paint.Style.STROKE);
            mPaint.setStrokeWidth(stroke);
            mPaint.setColor(0xFFD9080E);
            c.drawCircle(cx, cy, rMid, mPaint);

            // 4) Pure giant geometric limit numeral (NO traffic lights cluttering the number!)
            if (!mLimit.isEmpty()) {
                mLimitPaint.setTextSize((mLimit.length() >= 3 ? 21.5f : 26f) * mD);
                Paint.FontMetrics fm = mLimitPaint.getFontMetrics();
                c.drawText(mLimit, cx, cy - (fm.ascent + fm.descent) * 0.5f, mLimitPaint);
            } else if (mHasCam) {
                // Full-size traffic-light camera icon when no speed limit number exists
                mPaint.setStyle(Paint.Style.FILL);
                float pillW = circleD * 0.46f, pillH = circleD * 0.16f;
                float py = circleD * 0.24f;
                mPaint.setColor(0xFF101418);
                c.drawRoundRect(cx - pillW * 0.5f, py, cx + pillW * 0.5f, py + pillH,
                        pillH * 0.5f, pillH * 0.5f, mPaint);
                float dr = pillH * 0.30f;
                mPaint.setColor(0xFFEF4444); c.drawCircle(cx - pillW * 0.28f, py + pillH * 0.5f, dr, mPaint);
                mPaint.setColor(0xFFFACC15); c.drawCircle(cx, py + pillH * 0.5f, dr, mPaint);
                mPaint.setColor(0xFF22C55E); c.drawCircle(cx + pillW * 0.28f, py + pillH * 0.5f, dr, mPaint);

                float bw = circleD * 0.33f, bh = circleD * 0.21f, by = circleD * 0.46f;
                mPaint.setColor(0xFF101418);
                c.drawRoundRect(cx - bw * 0.55f, by, cx + bw * 0.30f, by + bh, 2f * mD, 2f * mD, mPaint);
                mPath.reset();
                mPath.moveTo(cx + bw * 0.25f, by + bh * 0.25f);
                mPath.lineTo(cx + bw * 0.62f, by + bh * 0.05f);
                mPath.lineTo(cx + bw * 0.62f, by + bh * 0.95f);
                mPath.lineTo(cx + bw * 0.25f, by + bh * 0.75f);
                mPath.close();
                c.drawPath(mPath, mPaint);
            }
        }
    }

    private static final class TurnArrowView extends View {
        private final float mDensity;
        private final Paint mStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint mFill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path mPath = new Path();
        private String mType = "F";

        TurnArrowView(Context ctx, int color) {
            super(ctx);
            mDensity = ctx.getResources().getDisplayMetrics().density;
            mStroke.setColor(color);
            mStroke.setStyle(Paint.Style.STROKE);
            mStroke.setStrokeCap(Paint.Cap.ROUND);
            mStroke.setStrokeJoin(Paint.Join.ROUND);
            mFill.setColor(color);
            mFill.setStyle(Paint.Style.FILL);
        }

        void setTurnType(String type) {
            String t = type != null ? type : "F";
            if (!t.equals(mType)) {
                mType = t;
                invalidate();
            }
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            float sw = Math.max(2.6f * mDensity, w * 0.135f);
            float head = w * 0.24f;
            mStroke.setStrokeWidth(sw);
            float cx = w * 0.5f;

            switch (mType) {
                case "R":
                    mPath.reset();
                    mPath.moveTo(w * 0.30f, h * 0.88f);
                    mPath.lineTo(w * 0.30f, h * 0.44f);
                    mPath.quadTo(w * 0.30f, h * 0.26f, w * 0.50f, h * 0.26f);
                    mPath.lineTo(w * 0.72f, h * 0.26f);
                    c.drawPath(mPath, mStroke);
                    drawTriHead(c, w * 0.90f, h * 0.26f, 1f, 0f, head);
                    break;
                case "L":
                    mPath.reset();
                    mPath.moveTo(w * 0.70f, h * 0.88f);
                    mPath.lineTo(w * 0.70f, h * 0.44f);
                    mPath.quadTo(w * 0.70f, h * 0.26f, w * 0.50f, h * 0.26f);
                    mPath.lineTo(w * 0.28f, h * 0.26f);
                    c.drawPath(mPath, mStroke);
                    drawTriHead(c, w * 0.10f, h * 0.26f, -1f, 0f, head);
                    break;
                case "SR":
                    mPath.reset();
                    mPath.moveTo(w * 0.32f, h * 0.88f);
                    mPath.lineTo(w * 0.32f, h * 0.54f);
                    mPath.lineTo(w * 0.68f, h * 0.22f);
                    c.drawPath(mPath, mStroke);
                    drawTriHead(c, w * 0.82f, h * 0.12f, 0.76f, -0.65f, head);
                    break;
                case "SL":
                    mPath.reset();
                    mPath.moveTo(w * 0.68f, h * 0.88f);
                    mPath.lineTo(w * 0.68f, h * 0.54f);
                    mPath.lineTo(w * 0.32f, h * 0.22f);
                    c.drawPath(mPath, mStroke);
                    drawTriHead(c, w * 0.18f, h * 0.12f, -0.76f, -0.65f, head);
                    break;
                case "U":
                    mPath.reset();
                    mPath.moveTo(w * 0.70f, h * 0.86f);
                    mPath.lineTo(w * 0.70f, h * 0.36f);
                    mPath.arcTo(w * 0.28f, h * 0.14f, w * 0.70f, h * 0.56f, 0f, -180f, false);
                    mPath.lineTo(w * 0.28f, h * 0.60f);
                    c.drawPath(mPath, mStroke);
                    drawTriHead(c, w * 0.28f, h * 0.82f, 0f, 1f, head * 0.92f);
                    break;
                case "ROUND":
                    float r = w * 0.24f;
                    c.drawCircle(cx, h * 0.52f, r, mStroke);
                    c.drawLine(cx, h * 0.90f, cx, h * 0.52f + r, mStroke);
                    c.drawLine(cx + r * 0.7f, h * 0.52f - r * 0.7f, w * 0.78f, h * 0.18f, mStroke);
                    drawTriHead(c, w * 0.88f, h * 0.10f, 0.707f, -0.707f, head * 0.8f);
                    break;
                case "GOAL":
                    c.drawLine(w * 0.26f, h * 0.18f, w * 0.26f, h * 0.88f, mStroke);
                    mPath.reset();
                    mPath.moveTo(w * 0.26f, h * 0.20f);
                    mPath.lineTo(w * 0.82f, h * 0.20f);
                    mPath.lineTo(w * 0.70f, h * 0.38f);
                    mPath.lineTo(w * 0.82f, h * 0.56f);
                    mPath.lineTo(w * 0.26f, h * 0.56f);
                    mPath.close();
                    c.drawPath(mPath, mFill);
                    break;
                default: // F
                    c.drawLine(cx, h * 0.88f, cx, h * 0.28f, mStroke);
                    drawTriHead(c, cx, h * 0.08f, 0f, -1f, head);
                    break;
            }
        }

        private void drawTriHead(Canvas c, float tipX, float tipY, float dx, float dy, float size) {
            float px = -dy, py = dx;
            mPath.reset();
            mPath.moveTo(tipX, tipY);
            mPath.lineTo(tipX - dx * size * 1.15f + px * size * 0.78f, tipY - dy * size * 1.15f + py * size * 0.78f);
            mPath.lineTo(tipX - dx * size * 1.15f - px * size * 0.78f, tipY - dy * size * 1.15f - py * size * 0.78f);
            mPath.close();
            c.drawPath(mPath, mFill);
        }
    }

    private static final class LaneArrowsView extends View {
        private final float mDensity;
        private final Paint mArrowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint mHeadPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint mDashPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint mBarPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path mPath = new Path();
        private List<LaneSlot> mSlots = new ArrayList<>();

        LaneArrowsView(Context ctx) {
            super(ctx);
            mDensity = ctx.getResources().getDisplayMetrics().density;
            mArrowPaint.setStyle(Paint.Style.STROKE);
            mArrowPaint.setStrokeWidth(2.6f * mDensity);
            mArrowPaint.setStrokeCap(Paint.Cap.BUTT);
            mArrowPaint.setStrokeJoin(Paint.Join.ROUND);

            mHeadPaint.setStyle(Paint.Style.FILL);

            mDashPaint.setStyle(Paint.Style.STROKE);
            mDashPaint.setStrokeWidth(1.0f * mDensity);
            mDashPaint.setColor(0x55FFFFFF);
            mDashPaint.setPathEffect(new DashPathEffect(new float[]{2.2f * mDensity, 2.2f * mDensity}, 0f));

            mBarPaint.setStyle(Paint.Style.FILL);
        }

        void setSlots(List<LaneSlot> slots) {
            mSlots = slots != null ? slots : new ArrayList<>();
            requestLayout();
            invalidate();
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int n = Math.min(mSlots.size(), 10);
            int cellW = Math.round(28f * mDensity);
            int w = Math.max(cellW, n * cellW);
            int h = MeasureSpec.getSize(heightMeasureSpec);
            if (h <= 0) h = Math.round(32f * mDensity);
            setMeasuredDimension(w, h);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int n = Math.min(mSlots.size(), 10);
            if (n == 0) return;
            float cellW = getWidth() / (float) n;
            float h = getHeight();
            float topPad = 2.5f * mDensity;
            float botPad = 3.5f * mDensity;

            for (int i = 0; i < n; i++) {
                LaneSlot slot = mSlots.get(i);
                float left = i * cellW;
                if (i > 0) {
                    canvas.drawLine(left, 2f * mDensity, left, h - 2f * mDensity, mDashPaint);
                }

                int stripColor = 0;
                if ("B".equals(slot.colorCode)) stripColor = 0xCC3B82F6;
                else if ("G".equals(slot.colorCode)) stripColor = 0xCC22C55E;
                else if ("P".equals(slot.colorCode)) stripColor = 0xCCEC4899;
                else if ("H".equals(slot.colorCode)) stripColor = 0xCCF59E0B;
                if (stripColor != 0) {
                    mBarPaint.setColor(stripColor);
                    canvas.drawRoundRect(left + cellW * 0.22f, h - 2.6f * mDensity,
                            left + cellW * 0.78f, h - 0.6f * mDensity,
                            1.2f * mDensity, 1.2f * mDensity, mBarPaint);
                }

                float cx = left + cellW * 0.5f;
                float botY = h - botPad - (stripColor != 0 ? 1.5f * mDensity : 0f);
                float topY = topPad;
                for (int pass = 0; pass < 2; pass++) {
                    for (String g : slot.guides) {
                        boolean active = slot.isArrowActive(g);
                        if ((pass == 0 && active) || (pass == 1 && !active)) continue;
                        int color = active
                                ? (slot.recommended && !slot.showAllBright ? 0xFF1CAF9C : 0xFFF5F8FA)
                                : 0xFF6C7680;
                        mArrowPaint.setColor(color);
                        mHeadPaint.setColor(color);
                        drawDirection(canvas, g, cx, topY, botY, cellW * 0.34f);
                    }
                }
            }
        }

        private void drawDirection(Canvas c, String code, float cx, float topY, float botY, float reach) {
            float midY = topY + (botY - topY) * 0.42f;
            float head = 5.4f * mDensity;
            mPath.reset();
            switch (code) {
                case "F":
                    c.drawLine(cx, botY, cx, topY + head * 0.85f, mArrowPaint);
                    drawArrowHead(c, cx, topY, 0f, -1f, head);
                    break;
                case "L":
                    mPath.moveTo(cx + reach * 0.20f, botY);
                    mPath.lineTo(cx + reach * 0.20f, midY);
                    mPath.lineTo(cx - reach * 0.55f, midY);
                    c.drawPath(mPath, mArrowPaint);
                    drawArrowHead(c, cx - reach * 0.98f, midY, -1f, 0f, head);
                    break;
                case "R":
                    mPath.moveTo(cx - reach * 0.20f, botY);
                    mPath.lineTo(cx - reach * 0.20f, midY);
                    mPath.lineTo(cx + reach * 0.55f, midY);
                    c.drawPath(mPath, mArrowPaint);
                    drawArrowHead(c, cx + reach * 0.98f, midY, 1f, 0f, head);
                    break;
                case "LF":
                    mPath.moveTo(cx + reach * 0.18f, botY);
                    mPath.lineTo(cx + reach * 0.18f, midY + 2f * mDensity);
                    mPath.lineTo(cx - reach * 0.48f, topY + head * 0.7f);
                    c.drawPath(mPath, mArrowPaint);
                    drawArrowHead(c, cx - reach * 0.86f, topY + 0.6f * mDensity, -0.707f, -0.707f, head);
                    break;
                case "RF":
                    mPath.moveTo(cx - reach * 0.18f, botY);
                    mPath.lineTo(cx - reach * 0.18f, midY + 2f * mDensity);
                    mPath.lineTo(cx + reach * 0.48f, topY + head * 0.7f);
                    c.drawPath(mPath, mArrowPaint);
                    drawArrowHead(c, cx + reach * 0.86f, topY + 0.6f * mDensity, 0.707f, -0.707f, head);
                    break;
                case "B":
                    float r = reach * 0.52f;
                    float arcTopY = topY + r + 1.0f * mDensity;
                    mPath.moveTo(cx + r, botY);
                    mPath.lineTo(cx + r, arcTopY);
                    mPath.arcTo(cx - r, topY + 1.0f * mDensity, cx + r, topY + 1.0f * mDensity + 2f * r,
                            0f, -180f, false);
                    mPath.lineTo(cx - r, botY - head * 1.15f);
                    c.drawPath(mPath, mArrowPaint);
                    drawArrowHead(c, cx - r, botY - 1.5f * mDensity, 0f, 1f, head * 0.90f);
                    break;
                case "LB":
                    drawDirection(c, "L", cx, topY, botY, reach);
                    drawDirection(c, "B", cx, topY, botY, reach * 0.85f);
                    break;
                case "RB":
                    drawDirection(c, "R", cx, topY, botY, reach);
                    drawDirection(c, "B", cx, topY, botY, reach * 0.85f);
                    break;
                default:
                    break;
            }
        }

        private void drawArrowHead(Canvas c, float x, float y, float dx, float dy, float size) {
            float px = -dy, py = dx;
            mPath.reset();
            mPath.moveTo(x, y);
            mPath.lineTo(x - dx * size * 1.08f + px * size * 0.78f, y - dy * size * 1.08f + py * size * 0.78f);
            mPath.lineTo(x - dx * size * 1.08f - px * size * 0.78f, y - dy * size * 1.08f - py * size * 0.78f);
            mPath.close();
            c.drawPath(mPath, mHeadPaint);
        }
    }

    private void updatePreviewHud(NavBridgeService.SafeDriveState st) {
        if (mPreviewRowsBox == null) return;
        List<NavBridgeService.RouteOption> opts = st.routeOptions;
        StringBuilder key = new StringBuilder();
        key.append(mSelectedRouteIdx).append('|').append(mPreviewShowAllRoutes ? 1 : 0).append('|').append(st.destination);
        for (NavBridgeService.RouteOption o : opts) {
            key.append('|').append(o.label).append(':').append(o.duration).append(':').append(o.detail);
        }
        String k = key.toString();
        if (k.equals(mLastRouteKey)) return;
        mLastRouteKey = k;

        if (mSelectedRouteIdx >= opts.size()) mSelectedRouteIdx = 0;
        mPreviewRowsBox.removeAllViews();

        int visibleCount = (mPreviewShowAllRoutes || opts.size() <= 3) ? opts.size() : 3;
        if (opts.size() > 3 && mSelectedRouteIdx >= visibleCount) {
            mPreviewShowAllRoutes = true;
            visibleCount = opts.size();
        }
        if (mPreviewRowsBox.getParent() instanceof ScrollView) {
            ScrollView sv = (ScrollView) mPreviewRowsBox.getParent();
            ViewGroup.LayoutParams slp = sv.getLayoutParams();
            int maxH = dp(264);
            int targetH = (mPreviewShowAllRoutes && visibleCount > 3)
                    ? maxH : ViewGroup.LayoutParams.WRAP_CONTENT;
            if (slp != null && slp.height != targetH) {
                slp.height = targetH;
                sv.setLayoutParams(slp);
            }
        }
        if (mPreviewOtherBtn != null) {
            if (opts.size() > 3) {
                int extra = opts.size() - 3;
                mPreviewOtherBtn.setText(mPreviewShowAllRoutes ? "접기" : ("다른 경로 (+" + extra + ")"));
            } else {
                mPreviewOtherBtn.setText("다른 경로");
            }
        }

        if (opts.isEmpty()) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(dp(16), dp(14), dp(16), dp(14));
            TextView tv = new TextView(this);
            tv.setText(st.destination.isEmpty() ? "추천 경로 탐색 완료" : st.destination);
            tv.setTextColor(0xFF4AC3DA);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
            tv.setMaxLines(2);
            tv.setEllipsize(TextUtils.TruncateAt.END);
            row.addView(tv);
            mPreviewRowsBox.addView(row);
            return;
        }

        for (int i = 0; i < visibleCount; i++) {
            final int idx = i;
            final NavBridgeService.RouteOption opt = opts.get(i);
            boolean sel = (i == mSelectedRouteIdx);
            if (i > 0) {
                View sep = new View(this);
                sep.setBackgroundColor(0x18FFFFFF);
                mPreviewRowsBox.addView(sep, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1))));
            }
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(20), dp(14), dp(20), dp(14));
            row.setBackgroundColor(Color.TRANSPARENT);
            row.setOnClickListener(v -> {
                TouchBeep.play(this);
                cancelPreviewAutoStartByTouch();
                mSelectedRouteIdx = idx;
                mLastRouteKey = "";
                NavBridgeService.clickRouteOption(opt);
                updatePreviewHud(st);
            });

            LinearLayout left = new LinearLayout(this);
            left.setOrientation(LinearLayout.VERTICAL);
            TextView lbl = new TextView(this);
            lbl.setText(opt.label);
            lbl.setTextColor(sel ? 0xFF40A4BC : 0xFF8F9CA9);
            lbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
            lbl.setTypeface(sel ? mMedTf : Typeface.DEFAULT);
            lbl.setMaxLines(1);
            lbl.setEllipsize(TextUtils.TruncateAt.END);
            left.addView(lbl);

            if (!opt.detail.isEmpty()) {
                TextView det = new TextView(this);
                det.setText(opt.detail);
                det.setTextColor(sel ? 0xFF3E94AA : 0xFF7B8894);
                det.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
                det.setMaxLines(1);
                det.setEllipsize(TextUtils.TruncateAt.END);
                LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                dLp.topMargin = dp(2);
                left.addView(det, dLp);
            }
            row.addView(left, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            if (!opt.duration.isEmpty()) {
                LinearLayout durBox = new LinearLayout(this);
                durBox.setOrientation(LinearLayout.HORIZONTAL);
                durBox.setGravity(Gravity.BOTTOM);
                int durColor = sel ? 0xFF40A4BC : 0xFF8F9CA9;
                String dStr = opt.duration.trim();
                if (dStr.endsWith("분") && dStr.length() > 1 && Character.isDigit(dStr.charAt(0)) && !dStr.contains("시간")) {
                    TextView num = new TextView(this);
                    num.setText(dStr.substring(0, dStr.length() - 1));
                    num.setTextColor(durColor);
                    num.setTextSize(TypedValue.COMPLEX_UNIT_SP, 23f);
                    num.setTypeface(mLightTf);
                    num.setFontFeatureSettings("tnum");
                    num.setIncludeFontPadding(false);
                    durBox.addView(num);
                    TextView unit = new TextView(this);
                    unit.setText("분");
                    unit.setTextColor(durColor);
                    unit.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
                    unit.setIncludeFontPadding(false);
                    LinearLayout.LayoutParams uLp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    uLp.leftMargin = dp(2);
                    uLp.bottomMargin = dp(2);
                    durBox.addView(unit, uLp);
                } else {
                    TextView dur = new TextView(this);
                    dur.setText(dStr);
                    dur.setTextColor(durColor);
                    dur.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f);
                    dur.setTypeface(mLightTf);
                    dur.setFontFeatureSettings("tnum");
                    durBox.addView(dur);
                }
                LinearLayout.LayoutParams drLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                drLp.leftMargin = dp(10);
                row.addView(durBox, drLp);
            }
            mPreviewRowsBox.addView(row);
        }
    }

    private static final class ScaleBracketView extends View {
        private final Paint mPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        ScaleBracketView(Context ctx) {
            super(ctx);
            mPaint.setColor(0xFFDDE6EE);
            mPaint.setStrokeWidth(ctx.getResources().getDisplayMetrics().density * 1.3f);
            mPaint.setStyle(Paint.Style.STROKE);
        }
        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight();
            float y = h * 0.65f;
            float pad = 2f;
            canvas.drawLine(pad, y, w - pad, y, mPaint);
            canvas.drawLine(pad, y - h * 0.35f, pad, y + h * 0.25f, mPaint);
            canvas.drawLine(w - pad, y - h * 0.35f, w - pad, y + h * 0.25f, mPaint);
        }
    }

    private void triggerNavEnd() {
        // Ignore end requests in safety-driving mode (no active destination).
        if (!NavBridgeService.isRouteGuidanceActive()) return;
        TouchBeep.play(this);
        mWasRouteGuidance = true;
        mLastCancelMs = SystemClock.uptimeMillis();
        mReenterSafeAttempts = 0;
        mActiveDestName = "";
        mActiveDestLat = 0.0;
        mActiveDestLng = 0.0;
        if (!NavBridgeService.clickEnd()) {
            Toast.makeText(this, "안내종료 버튼을 찾지 못했습니다.", Toast.LENGTH_SHORT).show();
        }
    }

    private void triggerNavMenu() {
        if (mDrawerOpen) {
            LiveDisplayBridge.injectBack();
            return;
        }
        if (!NavBridgeService.clickMenu()) {
            Toast.makeText(this, "지도 메뉴 버튼을 찾지 못했습니다.", Toast.LENGTH_SHORT).show();
        }
    }

    private void applyBridgeUi(NavBridgeService.SafeDriveState st) {
        if (mBridgeCenterBar == null || mIdleSpacer == null) return;
        boolean baseShow = st != null && st.active && mShowBuiltInDock
                && HeadunitPrefs.isNmapBarBridgeEnabled(this)
                && HeadunitPrefs.NAVER_MAP_PKG.equals(mPkg);
        boolean nearbyDock = mSearchOverlay != null && mSearchOverlay.getMode() == CcncSearchOverlay.MODE_NEARBY;
        boolean previewDock = baseShow && st.isRoutePreview && isHudCapable() && !mTempRevealOverlay;
        boolean searchDock = mSearchDockActive && mSearchOverlay != null && mSearchOverlay.getMode() == CcncSearchOverlay.MODE_RESULTS;
        boolean show = !nearbyDock && (searchDock || (baseShow && (!st.isRoutePreview || previewDock)));
        mNavBridgeActive = show;
        mDrawerOpen = show && st != null && st.drawerOpen;

        mBridgeCenterBar.setVisibility(show ? View.VISIBLE : View.GONE);
        mIdleSpacer.setVisibility(show ? View.GONE : View.VISIBLE);

        // Keep left 3-button dock wide (98dp x 3 = ~306dp matching official ccNC 314dp pill)
        int navW = dp(98);
        int padH = dp(35);
        int padV = dp(11);
        for (ImageButton b : new ImageButton[]{mNavBackBtn, mNavHomeBtn, mNavMenuBtn}) {
            if (b == null) continue;
            if (b.getLayoutParams().width != navW) {
                b.getLayoutParams().width = navW;
                b.setPadding(padH, padV, padH, padV);
                b.requestLayout();
            }
        }
        if (mTitleView != null && mTitleView.getParent() instanceof View) {
            View texts = (View) mTitleView.getParent();
            int tw = dp(show ? 92 : 128);
            if (texts.getLayoutParams().width != tw) {
                texts.getLayoutParams().width = tw;
                texts.requestLayout();
            }
        }
        if (mCallDockTexts != null) {
            int cw = dp(show ? 92 : 128);
            if (mCallDockTexts.getLayoutParams().width != cw) {
                mCallDockTexts.getLayoutParams().width = cw;
                mCallDockTexts.requestLayout();
            }
        }

        if (!show) {
            applyDockVisualStyle(nearbyDock, nearbyDock);
            return;
        }
        applyDockVisualStyle(searchDock || previewDock, false);

        if (searchDock) {
            mSafeDriveGroup.setVisibility(View.GONE);
            mRouteGroup.setVisibility(View.GONE);
            if (mPreviewDockGroup != null) mPreviewDockGroup.setVisibility(View.GONE);
            if (mSearchResultDockGroup != null) mSearchResultDockGroup.setVisibility(View.VISIBLE);
            return;
        }
        if (mSearchResultDockGroup != null) mSearchResultDockGroup.setVisibility(View.GONE);

        if (previewDock) {
            mSafeDriveGroup.setVisibility(View.GONE);
            mRouteGroup.setVisibility(View.GONE);
            if (mPreviewDockGroup != null) mPreviewDockGroup.setVisibility(View.VISIBLE);
            return;
        }
        if (mPreviewDockGroup != null) mPreviewDockGroup.setVisibility(View.GONE);

        boolean routeMode = st.isRouteGuidance;
        mSafeDriveGroup.setVisibility(routeMode ? View.GONE : View.VISIBLE);
        mRouteGroup.setVisibility(routeMode ? View.VISIBLE : View.GONE);

        if (routeMode) {
            boolean hasDist = !st.distValue.isEmpty();
            boolean hasEta = !st.etaTime.isEmpty();
            boolean hasDest = !st.destination.isEmpty();

            mRouteDistBox.setVisibility(hasDist ? View.VISIBLE : View.GONE);
            if (hasDist) {
                mRouteDistValView.setText(st.distValue);
                mRouteDistUnitView.setText(st.distUnit);
            }
            mRouteEtaBox.setVisibility(hasEta ? View.VISIBLE : View.GONE);
            if (hasEta) {
                mRouteEtaTimeView.setText(st.etaTime);
                mRouteEtaAmPmView.setText(st.etaAmPm);
                LinearLayout.LayoutParams eLp = (LinearLayout.LayoutParams) mRouteEtaBox.getLayoutParams();
                eLp.leftMargin = hasDist ? dp(12) : 0;
                mRouteEtaBox.setLayoutParams(eLp);
            }
            boolean hasMetrics = hasDist || hasEta;
            String label = hasDest ? st.destination : st.address;
            boolean hasLabel = label != null && !label.isEmpty();
            mRouteDivider.setVisibility(hasMetrics && hasLabel ? View.VISIBLE : View.GONE);
            mRouteFlagIv.setVisibility(hasLabel ? View.VISIBLE : View.GONE);
            mRouteFlagIv.setImageResource(hasDest ? R.drawable.ic_ccnc_flag : R.drawable.ic_ccnc_arrow);
            mRouteDestView.setVisibility(hasLabel ? View.VISIBLE : View.GONE);
            if (hasLabel) mRouteDestView.setText(label);
            mRouteMapMenuBtn.setVisibility(View.GONE);
        } else {
            mBridgeEndBtn.setVisibility(View.GONE);
            mBridgeMapMenuBtn.setVisibility(View.GONE);
            mBridgeAddrView.setText(st.address != null && !st.address.isEmpty() ? st.address : "안전운행 모드");
        }
    }

    private boolean mDockDarkSplit = false;
    private void applyDockVisualStyle(boolean floating, boolean darkSplit) {
        if (mDockBar == null || (mDockFloating == floating && mDockDarkSplit == darkSplit)) return;
        mDockFloating = floating;
        mDockDarkSplit = darkSplit;
        if (floating) {
            mDockBar.setBackgroundColor(darkSplit ? 0xFF000000 : Color.TRANSPARENT);
            if (mDockTopLine != null) mDockTopLine.setVisibility(View.GONE);
            if (mDockLeftGroup != null) {
                GradientDrawable lp = new GradientDrawable();
                lp.setColor(darkSplit ? 0xFF0F171E : 0xEB3A4754);
                lp.setCornerRadii(new float[]{0, 0, dp(10), dp(10), 0, 0, 0, 0});
                mDockLeftGroup.setBackground(lp);
            }
            if (mDockMiniGroup != null) {
                GradientDrawable rp = new GradientDrawable();
                rp.setColor(darkSplit ? 0xFF0F171E : 0xEB222E3A);
                rp.setCornerRadii(new float[]{dp(10), dp(10), 0, 0, 0, 0, 0, 0});
                mDockMiniGroup.setBackground(rp);
            }
            if (mDockCallGroup != null) {
                GradientDrawable cp = new GradientDrawable();
                cp.setColor(darkSplit ? 0xFF0F171E : 0xEB222E3A);
                cp.setCornerRadii(new float[]{dp(10), dp(10), 0, 0, 0, 0, 0, 0});
                mDockCallGroup.setBackground(cp);
            }
            if (mBridgeCenterBar != null) mBridgeCenterBar.setPadding(dp(10), 0, dp(10), dp(2));
        } else {
            mDockBar.setBackgroundColor(0xFF1A252F);
            if (mDockTopLine != null) mDockTopLine.setVisibility(View.VISIBLE);
            if (mDockLeftGroup != null) mDockLeftGroup.setBackground(null);
            if (mDockMiniGroup != null) mDockMiniGroup.setBackgroundColor(Color.TRANSPARENT);
            if (mDockCallGroup != null) mDockCallGroup.setBackgroundColor(Color.TRANSPARENT);
            if (mBridgeCenterBar != null) mBridgeCenterBar.setPadding(dp(8), 0, dp(8), 0);
        }
    }

    private void applyTextureCrop(int targetCropPx, boolean force) {
        if (mTextureView == null || mDisplayAreaH < 150) return;
        int baseCrop = Math.max(0, targetCropPx);
        // For Naver Map, the built-in dock overlays the bottom 48dp so only crop beyond 48dp.
        // For all other apps, mDisplayArea already reserves bottomMargin=48dp when the dock is ON.
        int clamped = (mShowBuiltInDock && HeadunitPrefs.NAVER_MAP_PKG.equals(mPkg))
                ? Math.max(0, baseCrop - dp(48)) : baseCrop;
        long now = SystemClock.uptimeMillis();
        if (!force) {
            if (Math.abs(clamped - mCurrentCropPx) <= 8) return;
            if (clamped != 0 && mCurrentCropPx != 0 && (now - mLastResizeMs) < 280L) return;
        }
        mCurrentCropPx = clamped;
        mLastResizeMs = now;

        int targetH = mDisplayAreaH + clamped;
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, targetH, Gravity.TOP);
        mTextureView.setLayoutParams(lp);
        mDisplayArea.setClipBounds(new Rect(0, 0, mDisplayAreaW, mDisplayAreaH));

        mTextureView.post(() -> {
            if (mExtSurface != null && mExtSurface.isValid() && mDisplayAreaW >= 200) {
                int h = mDisplayAreaH + mCurrentCropPx;
                android.util.Log.i("BtHeadunitCrop", "crop=" + mCurrentCropPx
                        + " areaH=" + mDisplayAreaH + " texH=" + mTextureView.getHeight()
                        + " surfH=" + mSurfH + " targetH=" + h);
                if (mSurfH != h) {
                    mSurfH = h;
                    LiveDisplayBridge.setExtSurface(mExtSurface, mDisplayAreaW, h, effectiveTargetDpi());
                }
            }
        });
    }

    private void updateLoadingUi() {
        if (mLoadLabel != null) {
            int custom = HeadunitPrefs.getPkgDpi(this, mPkg);
            String dpiNote = custom > 0 ? (" (" + custom + " dpi)") : "";
            mLoadLabel.setText(mLabel + dpiNote + " 화면 준비 중...");
        }
        if (mLoadIcon != null) {
            Drawable icon = null;
            try {
                PackageManager pm = getPackageManager();
                icon = pm.getApplicationIcon(mPkg);
            } catch (Throwable ignored) {}
            if (icon != null) mLoadIcon.setImageDrawable(icon);
            else mLoadIcon.setImageResource(R.drawable.ic_launcher);
        }
    }

    private void openTargetOnExt() {
        if (mPkg == null || mPkg.isEmpty() || mExtSurface == null || !mExtSurface.isValid()) return;
        mAppDispatched = true;
        mLeftSafeForSearch = false;
        mReenterSafeAttempts = 0;
        mLastNavLaunchMs = SystemClock.uptimeMillis();
        int dpi = effectiveTargetDpi();
        LiveDisplayBridge.openExtApp(this, mExtSurface, mSurfW, mSurfH, dpi, mPkg, mActivity, mUri, mForceUri);
        mMain.removeCallbacks(mHideLoadingFallback);
        mMain.postDelayed(mHideLoadingFallback, 1800L);
    }

    private void hideLoadingOverlay() {
        if (mLoadingHidden || mLoadingOverlay == null) return;
        mLoadingHidden = true;
        mMain.removeCallbacks(mHideLoadingFallback);
        mLoadingOverlay.animate().alpha(0f).setDuration(180L)
                .withEndAction(() -> {
                    if (mLoadingOverlay != null) mLoadingOverlay.setVisibility(View.GONE);
                }).start();
    }

    private void returnToHeadunit(String openTab) {
        MapDisplayProvider.sHideExtOverlay = false;
        boolean moveNavBack = HeadunitPrefs.isHomeLiveNaverEnabled(this)
                && HeadunitPrefs.isNaverSafeDriveEnabled(this)
                && HeadunitPrefs.NAVER_MAP_PKG.equals(HeadunitPrefs.resolveBestMapPkg(this));
        boolean forceSafe = moveNavBack && !NavBridgeService.isSafeDriveOrRouteActive();
        LiveDisplayBridge.closeExt(moveNavBack, forceSafe);

        Intent i = new Intent(this, MainActivity.class);
        i.setAction(Intent.ACTION_MAIN);
        if (openTab != null) {
            i.putExtra(OverlayDockService.EXTRA_OPEN_TAB, openTab);
        } else {
            i.addCategory(Intent.CATEGORY_HOME);
        }
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        startActivity(i);
        finish();
    }

    private void fallbackLaunchOnDisplay0(String reason) {
        if (mFallbackDone) return;
        mFallbackDone = true;
        Toast.makeText(this, "독립 화면 실패 → 일반 실행 (" + reason + ")", Toast.LENGTH_SHORT).show();
        try {
            if (mUri != null && !mUri.isEmpty()) {
                Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(mUri));
                i.setPackage(mPkg);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
                startActivity(i);
            } else {
                Intent i = getPackageManager().getLaunchIntentForPackage(mPkg);
                if (i != null) {
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
                    startActivity(i);
                }
            }
        } catch (Throwable ignored) {}
        finish();
    }

    private GradientDrawable makeRoundedBox(int fill, int radiusPx, int stroke) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(radiusPx);
        d.setStroke(Math.max(1, dp(1)), stroke);
        return d;
    }

    private ImageButton makeBareBtn(int iconRes, int padHDp, int padVDp) {
        ImageButton b = new ImageButton(this);
        b.setImageResource(iconRes);
        b.setScaleType(ImageView.ScaleType.FIT_CENTER);
        int ph = Math.max(0, dp(padHDp));
        int pv = Math.max(0, dp(padVDp));
        b.setPadding(ph, pv, ph, pv);
        b.setBackgroundColor(Color.TRANSPARENT);
        b.setColorFilter(getColor(R.color.text_primary));
        return b;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    // NavBridgeService.Listener
    @Override
    public void onSafeDriveState(NavBridgeService.SafeDriveState st) {
        boolean hudCapable = isHudCapable();
        boolean active = st != null && st.active && mShowBuiltInDock
                && HeadunitPrefs.isNmapBarBridgeEnabled(this)
                && HeadunitPrefs.NAVER_MAP_PKG.equals(mPkg);

        if (mTempRevealOverlay) {
            if (!active || st.drawerOpen) {
                mRevealSawLeave = true;
            } else if (mRevealSawLeave) {
                mTempRevealOverlay = false;
                mRevealSawLeave = false;
            }
        }

        if (mNavSettingsView != null && mNavSettingsView.isShowing()) {
            mMain.removeCallbacks(mReenterSafeRunnable);
            mReenterSafeScheduled = false;
            mWasRouteGuidance = false;
            mLastCancelMs = 0L;
            if (mDrivingHud != null) mDrivingHud.setVisibility(View.GONE);
            if (mPreviewHud != null) mPreviewHud.setVisibility(View.GONE);
            if (mRestoreHudChip != null) mRestoreHudChip.setVisibility(View.GONE);
            if (mDockBar != null) mDockBar.setVisibility(mShowBuiltInDock ? View.VISIBLE : View.GONE);
            return;
        }
        if (mSearchOverlay != null && mSearchOverlay.isShowing()) {
            mMain.removeCallbacks(mReenterSafeRunnable);
            mReenterSafeScheduled = false;
            mWasRouteGuidance = false;
            mLastCancelMs = 0L;
            if (mDrivingHud != null) mDrivingHud.setVisibility(View.GONE);
            if (mPreviewHud != null) mPreviewHud.setVisibility(View.GONE);
            if (mRestoreHudChip != null) mRestoreHudChip.setVisibility(View.GONE);
            applyTextureCrop(0, false);
            MapDisplayProvider.sHideExtOverlay = (mSearchOverlay.getMode() == CcncSearchOverlay.MODE_RESULTS);
            applyBridgeUi(st);
            return;
        }

        // Keep Safe-Driving Mode as the primary screen whenever Naver Map leaves it unintentionally
        // (after search, route cancel, unexpected Back, or cold drop to the Explore/Discovery screen).
        if (st != null && st.active && st.isRouteGuidance) {
            mWasRouteGuidance = true;
            mLeftSafeForSearch = false;
            mReenterSafeAttempts = 0;
            mMain.removeCallbacks(mReenterSafeRunnable);
            mReenterSafeScheduled = false;
        } else if (st != null && st.active && !st.isRouteGuidance && !st.isRoutePreview) {
            mWasRouteGuidance = false;
            mLeftSafeForSearch = false;
            mLastCancelMs = 0L;
            mReenterSafeAttempts = 0;
            mMain.removeCallbacks(mReenterSafeRunnable);
            mReenterSafeScheduled = false;
        } else if (st != null && st.isRoutePreview) {
            mLeftSafeForSearch = false;
            mReenterSafeAttempts = 0;
            mMain.removeCallbacks(mReenterSafeRunnable);
            mReenterSafeScheduled = false;
        } else if ((st == null || (!st.active && !st.isRoutePreview && !st.drawerOpen))
                && !mTempRevealOverlay
                && HeadunitPrefs.NAVER_MAP_PKG.equals(mPkg)
                && HeadunitPrefs.isNaverSafeDriveEnabled(this)) {
            boolean recentCancel = mWasRouteGuidance
                    || (mLastCancelMs > 0L && SystemClock.uptimeMillis() - mLastCancelMs < 10000L);
            boolean pastLaunchGrace = (SystemClock.uptimeMillis() - mLastNavLaunchMs) > 2500L;
            if ((recentCancel || pastLaunchGrace) && !mReenterSafeScheduled && mReenterSafeAttempts < 3) {
                mReenterSafeScheduled = true;
                long delay = recentCancel ? (mReenterSafeAttempts == 0 ? 350L : 1500L)
                        : (mReenterSafeAttempts == 0 ? 600L : 1800L);
                mMain.postDelayed(mReenterSafeRunnable, delay);
            }
        }

        boolean useFullHud = hudCapable && active && !st.drawerOpen && !mTempRevealOverlay;
        String hudReason = useFullHud ? "ok"
                : (!hudCapable ? ("notHudCapable(full=" + HeadunitPrefs.isFullCcncHudEnabled(this)
                        + ",xp=" + HeadunitPrefs.isXposedHookActive(this)
                        + ",br=" + HeadunitPrefs.isNmapBarBridgeEnabled(this)
                        + ",dock=" + mShowBuiltInDock + ")")
                : (!active ? ("inactive(st=" + (st != null ? ("a=" + st.active + ",m=" + mPkg) : "null") + ")")
                : (st.drawerOpen ? "drawerOpen" : "tempReveal")));
        if (useFullHud != mLastHudLogOn || !hudReason.equals(mLastHudLogReason)) {
            mLastHudLogOn = useFullHud;
            mLastHudLogReason = hudReason;
            android.util.Log.i("BtHeadunitExt", "HUD -> " + useFullHud + " (" + hudReason
                    + ", surf=" + mSurfW + "x" + mSurfH + ")");
        }
        MapDisplayProvider.sHideExtOverlay = useFullHud;

        applyBridgeUi(st);

        if (useFullHud) {
            applyTextureCrop(0, false);
            if (mRestoreHudChip != null) mRestoreHudChip.setVisibility(View.GONE);
            if (st.isRoutePreview) {
                if (mDrivingHud != null) mDrivingHud.setVisibility(View.GONE);
                if (mPreviewHud != null) mPreviewHud.setVisibility(View.VISIBLE);
                updateMapMediaLayout();
                updatePreviewHud(st);
                if (mAutoStartUntilMs > 0L) {
                    if (SystemClock.uptimeMillis() <= mAutoStartUntilMs) {
                        mAutoStartUntilMs = 0L;
                        stopPreviewAutoStart(true);
                        mMain.postDelayed(() -> {
                            NavBridgeService.clickStartRoute();
                            mMain.postDelayed(NavBridgeService::requestScan, 500L);
                        }, 350L);
                    } else {
                        mAutoStartUntilMs = 0L;
                        ensurePreviewAutoStartRunning();
                    }
                } else {
                    ensurePreviewAutoStartRunning();
                }
            } else {
                stopPreviewAutoStart(true);
                if (mPreviewHud != null) mPreviewHud.setVisibility(View.GONE);
                if (mDrivingHud != null) mDrivingHud.setVisibility(View.VISIBLE);
                updateDrivingHud(st);
                updateMapMediaLayout();
            }
            return;
        }

        stopPreviewAutoStart(true);
        if (mDrivingHud != null) mDrivingHud.setVisibility(View.GONE);
        if (mPreviewHud != null) mPreviewHud.setVisibility(View.GONE);
        updateMapMediaLayout();
        if (mRestoreHudChip != null) {
            mRestoreHudChip.setVisibility(hudCapable && HeadunitPrefs.NAVER_MAP_PKG.equals(mPkg)
                    && (st == null || !st.drawerOpen) && mTempRevealOverlay
                    ? View.VISIBLE : View.GONE);
        }

        if (active && !st.isRoutePreview) {
            int dpi = effectiveTargetDpi();
            int minC = Math.round(38f * dpi / 160f);
            int maxC = Math.round((st.drawerOpen ? 96f : 76f) * dpi / 160f);
            int est = Math.round(47f * dpi / 160f);
            int crop = st.barHeightPx > 0 ? Math.max(minC, Math.min(maxC, st.barHeightPx)) : est;
            applyTextureCrop(crop, false);
        } else {
            applyTextureCrop(0, false);
        }
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        if (ev != null && isPreviewAutoStartEligible()
                && !mPreviewAutoStartFired && !mPreviewAutoStartCancelled) {
            int act = ev.getActionMasked();
            if (act == MotionEvent.ACTION_DOWN) {
                cancelPreviewAutoStartByTouch();
            }
        }
        return super.dispatchTouchEvent(ev);
    }

    private boolean isPreviewAutoStartEligible() {
        if (isFinishing() || isDestroyed()) return false;
        if (mTempRevealOverlay) return false;
        if (mSearchOverlay != null && mSearchOverlay.isShowing()) return false;
        if (mNavSettingsView != null && mNavSettingsView.isShowing()) return false;
        return mPreviewHud != null && mPreviewHud.getVisibility() == View.VISIBLE;
    }

    private void ensurePreviewAutoStartRunning() {
        if (!isPreviewAutoStartEligible() || mPreviewAutoStartFired || mPreviewAutoStartCancelled) return;
        if (mPreviewAutoStartAtMs <= 0L) {
            mPreviewAutoStartAtMs = SystemClock.uptimeMillis() + PREVIEW_AUTO_START_MS;
            updatePreviewStartLabel(5);
            mMain.removeCallbacks(mPreviewCountdownTick);
            mMain.postDelayed(mPreviewCountdownTick, 200L);
        }
    }

    private void cancelPreviewAutoStartByTouch() {
        mPreviewAutoStartCancelled = true;
        mPreviewAutoStartAtMs = 0L;
        mMain.removeCallbacks(mPreviewCountdownTick);
        updatePreviewStartLabel(0);
    }

    private void stopPreviewAutoStart(boolean resetFired) {
        mMain.removeCallbacks(mPreviewCountdownTick);
        mPreviewAutoStartAtMs = 0L;
        if (resetFired) {
            mPreviewAutoStartFired = false;
            mPreviewAutoStartCancelled = false;
            mPreviewShowAllRoutes = false;
        }
        updatePreviewStartLabel(0);
    }

    private void updatePreviewStartLabel(int sec) {
        if (mPreviewStartText == null) return;
        mPreviewStartText.setText(sec > 0 ? ("안내 시작 (" + sec + ")") : "안내 시작");
    }

    // LiveDisplayBridge.ExtListener
    @Override
    public void onExtReady(int displayId) {
        NavBridgeService.requestScan();
    }

    @Override
    public void onExtAppShown(int displayId, String pkg) {
        mMain.removeCallbacks(mHideLoadingFallback);
        mMain.postDelayed(mHideLoadingFallback, 900L);
        mMain.postDelayed(NavBridgeService::requestScan, 500L);
        mMain.postDelayed(NavBridgeService::requestScan, 1400L);
    }

    @Override
    public void onExtError(String msg) {
        fallbackLaunchOnDisplay0(msg != null ? msg : "오류");
    }

    @Override
    public void onExtAppEmpty(int displayId) {
        if (isFinishing() || isDestroyed()) return;
        if (mTempRevealOverlay) return;
        if (mNavSettingsView != null && mNavSettingsView.isShowing()) return;
        if (mSearchOverlay != null && mSearchOverlay.isShowing()) return;
        int curExt = LiveDisplayBridge.getExtDisplayId();
        if (curExt > 0 && displayId > 0 && displayId != curExt) return;
        if (isTaskRoot()) {
            returnToHeadunit(null);
            return;
        }
        MapDisplayProvider.sHideExtOverlay = false;
        boolean moveNavBack = HeadunitPrefs.isHomeLiveNaverEnabled(this)
                && HeadunitPrefs.isNaverSafeDriveEnabled(this)
                && HeadunitPrefs.NAVER_MAP_PKG.equals(HeadunitPrefs.resolveBestMapPkg(this));
        boolean forceSafe = moveNavBack && !NavBridgeService.isSafeDriveOrRouteActive();
        LiveDisplayBridge.closeExt(moveNavBack, forceSafe);
        finish();
    }

    // MediaBridge.Listener
    @Override
    public void onConnectionChanged(boolean connected, String status) {}

    private void markPendingTrackDir(int dir) {
        mPendingTrackDir = dir < 0 ? -1 : 1;
        mPendingTrackDirAtMs = SystemClock.elapsedRealtime();
    }

    private int consumeTrackDir() {
        int d = 1;
        if (mPendingTrackDir != 0 && (SystemClock.elapsedRealtime() - mPendingTrackDirAtMs) <= 3000L) {
            d = mPendingTrackDir;
        }
        mPendingTrackDir = 0;
        return d;
    }

    @Override
    public void onMetadataChanged(String title, String artist, String album, long durationMs, Bitmap art, String artStatus) {
        mCurTitle = title != null ? title : "";
        mCurArtist = artist != null ? artist : "";
        mCurDurationMs = Math.max(0L, durationMs);
        mCurArt = art;

        String newKey = mCurTitle.trim() + "\n" + mCurArtist.trim();
        boolean trackChanged = !mLastMediaTrackKey.isEmpty() && !newKey.equals(mLastMediaTrackKey);
        boolean artNewlyArrived = !trackChanged && art != null && art != mLastAppliedMediaArt;
        mLastMediaTrackKey = newKey;
        mLastAppliedMediaArt = art;

        Runnable applyAll = () -> {
            if (mTitleView != null) mTitleView.setText(mCurTitle);
            if (mArtistView != null) {
                mArtistView.setText(mCurArtist);
                mArtistView.setVisibility(mCurArtist.isEmpty() ? View.GONE : View.VISIBLE);
            }
            if (mArtView != null) {
                if (art != null) mArtView.setImageBitmap(art);
                else mArtView.setImageResource(R.drawable.ic_launcher);
            }
            syncHudMediaCard();
        };

        if (trackChanged && !mPreviewMediaCard) {
            int dir = consumeTrackDir();
            // Animate bottom-dock mini-player alongside card/split panel
            Runnable applyDock = () -> {
                if (mTitleView != null) mTitleView.setText(mCurTitle);
                if (mArtistView != null) {
                    mArtistView.setText(mCurArtist);
                    mArtistView.setVisibility(mCurArtist.isEmpty() ? View.GONE : View.VISIBLE);
                }
                if (mArtView != null) {
                    if (art != null) mArtView.setImageBitmap(art);
                    else mArtView.setImageResource(R.drawable.ic_launcher);
                }
            };
            TrackAnim.slideSwapDock(dir, applyDock, mArtView, mTitleView, mArtistView);
            if (mHudMediaCard != null && mHudMediaCard.getVisibility() == View.VISIBLE) {
                TrackAnim.slideSwap(dir, this::syncHudMediaCard, mHudMediaArtWrap, mHudMediaTitle, mHudMediaArtist);
            } else if (mSplitMediaPanel != null && mSplitMediaPanel.getVisibility() == View.VISIBLE) {
                TrackAnim.slideSwap(dir, this::syncHudMediaCard, mSplitMediaArtWrap, mSplitMediaTitle, mSplitMediaArtist);
            } else {
                syncHudMediaCard();
            }
        } else {
            applyAll.run();
            if (artNewlyArrived && !mPreviewMediaCard) {
                TrackAnim.fadeInArt(mArtView);
                TrackAnim.fadeInArt(mHudMediaArt);
                TrackAnim.fadeInArt(mSplitMediaArt);
            }
        }
    }

    @Override
    public void onPlaybackStateChanged(PlaybackState state) {
        mLastPlaybackState = state;
        mPlaying = state != null && state.getState() == PlaybackState.STATE_PLAYING;
        if (mPlayBtn != null) {
            mPlayBtn.setImageResource(mPlaying ? R.drawable.ic_pause : R.drawable.ic_play);
        }
        syncHudMediaCard();
    }

    // CallStateHub.Listener — shows call status in map bottom-right dock slot instead of media info
    @Override
    public void onCallsChanged(Call primaryCall, int state) {
        if (!isMapScreen() || !mShowBuiltInDock) {
            if (!mPreviewCallDock) updateDockCallVisibility(false);
            return;
        }
        if (mPreviewCallDock) return;
        if (primaryCall == null || state == Call.STATE_DISCONNECTED) {
            if (mDockCallGroup != null && mDockCallGroup.getVisibility() == View.VISIBLE && !mCallDockEndedGrace) {
                mCallDockEndedGrace = true;
                if (mCallDockTimer != null) {
                    mCallDockTimer.setText("통화 종료됨");
                    mCallDockTimer.setTextColor(0xFF9FB0C0);
                }
                if (mCallDockStatusIcon != null) mCallDockStatusIcon.setColorFilter(0xFF8C97A4);
                mMain.removeCallbacks(mHideCallDockAfterEnd);
                mMain.postDelayed(mHideCallDockAfterEnd, 900L);
            } else if (!mCallDockEndedGrace) {
                updateDockCallVisibility(false);
            }
            return;
        }
        if (state == Call.STATE_RINGING) {
            mCallDockEndedGrace = false;
            mMain.removeCallbacks(mHideCallDockAfterEnd);
            updateDockCallVisibility(false);
            return;
        }
        mCallDockEndedGrace = false;
        mMain.removeCallbacks(mHideCallDockAfterEnd);
        String rawNum = CallStateHub.callNumber(primaryCall);
        String name = CallStateHub.callerName(this, primaryCall);
        String formatted = CallStateHub.formatPhoneNumber(rawNum);
        String primary = !name.isEmpty() ? name : (!formatted.isEmpty() ? formatted : "발신번호 표시제한");
        if (primary.equals(rawNum) && !formatted.isEmpty()) primary = formatted;
        if (mCallDockName != null) mCallDockName.setText(primary);
        updateDockCallVisibility(true);
        updateCallDockTimer();

        final Context appCtx = getApplicationContext();
        new Thread(() -> {
            CallStateHub.ContactInfo ci = CallStateHub.lookupContact(appCtx, rawNum);
            String photoUri = ci != null ? ci.photoUri : "";
            if (photoUri.equals(mCallDockPhotoUri)) return;
            Bitmap bmp = null;
            if (!photoUri.isEmpty()) {
                try (InputStream is = appCtx.getContentResolver().openInputStream(Uri.parse(photoUri))) {
                    if (is != null) bmp = BitmapFactory.decodeStream(is);
                } catch (Throwable ignored) {}
            }
            final Bitmap finalBmp = bmp;
            final String finalUri = photoUri;
            mMain.post(() -> {
                mCallDockPhotoUri = finalUri;
                if (mCallDockAvatar == null) return;
                if (finalBmp != null) mCallDockAvatar.setImageBitmap(finalBmp);
                else mCallDockAvatar.setImageResource(R.drawable.ic_ccnc_call_avatar);
            });
        }).start();
    }

    @Override
    public void onAudioStateChanged(CallAudioState audioState) {
        if (mPreviewCallDock || audioState == null) return;
        updateCallDockMuteUi(audioState.isMuted());
    }
}
