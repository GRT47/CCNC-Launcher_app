package com.btbridge.headunit;

import android.Manifest;
import android.animation.ObjectAnimator;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.role.RoleManager;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.SurfaceTexture;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.media.AudioManager;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;
import android.provider.CallLog;
import android.provider.ContactsContract;
import android.provider.Settings;
import android.telecom.Call;
import android.telecom.CallAudioState;
import android.telecom.PhoneAccountHandle;
import android.telecom.TelecomManager;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.TextureView;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Hyundai/Kia ccNC-inspired landscape Bluetooth Head Unit UI:
 * - HOME: Live Map card (tap -> fullscreen map app) + Media card + Phone card,
 *   scroll right for vertical ccNC App Launcher cards (built-ins + installed apps).
 * - MEDIA: Full player with cover art, codec/AVRCP badges, progress bar, Prev/Play/Next, volume.
 * - PHONE: 3-column ccNC dialer, deduplicated recent calls, searchable PBAP contacts, bottom mini-player.
 * - SETTINGS: Left-sidebar ccNC Device Connection (with pairing dialog), Codec (AAC/SBC),
 *   Auto-Connect, Map/Home customization, and Magisk/BT Diagnostics.
 */
public class MainActivity extends Activity implements MediaBridge.Listener, CallStateHub.Listener, LiveDisplayBridge.CardListener {
    private static final int REQ_PERMS = 1001;
    private static final int REQ_DIALER_ROLE = 1002;
    private static final int REQ_DISCOVERABLE = 1003;

    private static final int SCR_HOME = 0;
    private static final int SCR_MEDIA = 1;
    private static final int SCR_PHONE = 2;
    private static final int SCR_SETTINGS = 3;
    private static final int SCR_EXT_APPS = 4;

    private static final int PHONE_TAB_RECENTS = 0;
    private static final int PHONE_TAB_CONTACTS = 1;
    private static final int PHONE_TAB_KEYPAD = 2;

    private static final int SET_TAB_DEVICES = 0;
    private static final int SET_TAB_NAV = 1;
    private static final int SET_TAB_DISPLAY = 2;
    private static final int SET_TAB_SOUND = 3;
    private static final int SET_TAB_AUTO = 4;
    private static final int SET_TAB_BT_INFO = 5;
    private static final int SET_TAB_DIAG = 6;
    private static final int SET_TAB_PERMS = 7;

    private static final int[] CARD_TINTS = {
            0xFF202A36, 0xFF1D2E2E, 0xFF2B222E, 0xFF1D2534, 0xFF1B2B30, 0xFF28262F
    };

    private final Handler mMain = new Handler(Looper.getMainLooper());
    private final ExecutorService mBg = Executors.newSingleThreadExecutor();
    private volatile boolean mDestroyed = false;
    private final SimpleDateFormat mTimeFmt = new SimpleDateFormat("h:mm", Locale.US);
    private final SimpleDateFormat mAmPmFmt = new SimpleDateFormat("a", Locale.US);
    private final SimpleDateFormat mDateFmt = new SimpleDateFormat("M월 d일 (E)", Locale.KOREA);

    private MediaBridge mMediaBridge;
    private AudioManager mAudioManager;
    private Typeface mLightTf;

    private int mScreen = SCR_HOME;
    private int mPhoneTab = PHONE_TAB_KEYPAD;
    private int mSetTab = SET_TAB_DEVICES;
    private boolean mKeepScreenOn = true;
    private boolean mSwitchingCodec = false;
    private OnBackInvokedCallback mBackCallback;
    private boolean mBackCbRegistered = false;
    private BroadcastReceiver mPackageReceiver;

    // Shared media snapshot for Home / Full Media / Bottom mini-player
    private String mCurTitle = "재생 중인 미디어 없음";
    private String mCurArtist = "메인폰에서 음악을 재생하세요";
    private String mCurAlbum = "";
    private Bitmap mCurArt;
    private long mDurationMs = 0L;
    private PlaybackState mLastPlayback;
    private boolean mMediaConnected = false;
    private String mMediaSourceStatus = "미디어 대기";
    private String mActiveCodecLabel = "AAC";

    // Active Call Banner (floats above every screen)
    private LinearLayout mActiveCallBanner;
    private TextView mActiveCallText;

    // Screen roots
    private View mHomeScreen;
    private View mMediaScreen;
    private View mPhoneScreen;
    private View mSettingsScreen;
    private View mExtAppsScreen;

    // EXTERNAL APPS views
    private LinearLayout mExtAppsGrid;
    private TextView mExtAppsCountView;
    private TextView mExtAppsClockTime;
    private TextView mExtAppsClockAmPm;
    private ImageView mExtAppsMiniArt;
    private TextView mExtAppsMiniTitle;
    private ImageButton mExtAppsMiniPlayBtn;

    // HOME views
    private TextView mHomeDriverView;
    private TextView mHomeDateView;
    private ImageView mHomeBtIcon;
    private TextView mHomeCodecTiny;
    private TextView mHomeClockTime;
    private TextView mHomeClockAmPm;
    private CcncPagerScrollView mCarousel;
    private LinearLayout mCarouselContent;
    private LinearLayout mHomePageRow;
    private LinearLayout mAppCardsRow;
    private LinearLayout mPageDotsRow;
    private int mLastCarouselWidth = 0;
    private int mCurPage = 0;
    private int mTotalPages = 1;
    private List<HeadunitPrefs.AppEntry> mInstalledApps = new ArrayList<>();

    private CcncMapCardView mMapCardView;
    private FrameLayout mHomeMapContainer;
    private int mHomeMapCardW = 0;
    private int mHomeMapCardH = 0;
    private TextureView mNavTextureView;
    private Surface mLiveSurface;
    private int mLiveW = 0;
    private int mLiveH = 0;
    private boolean mLiveMapReady = false;
    private boolean mLiveFadeStarted = false;
    private int mLiveFrameCount = 0;
    private boolean mActivityResumed = false;
    private static final int LIVE_MAP_DPI = 240;
    private final Runnable mReturnNavToCard = () -> {
        if (mActivityResumed && mScreen == SCR_HOME && shouldEmbedLiveNaver()) {
            LiveDisplayBridge.showNaverOnCard(!NavBridgeService.isSafeDriveOrRouteActive());
        }
    };
    private TextView mHomeMapAddrView;
    private ImageButton mHomeNavHomeBtn;
    private ImageButton mHomeNavOfficeBtn;
    private LinearLayout mHomeMediaArtBg;
    private ImageView mHomeArtView;
    private TextView mHomeMediaTitle;
    private TextView mHomeMediaArtist;
    private ImageButton mHomePlayBtn;

    // MEDIA full screen views
    private TextView mMediaClockTime;
    private TextView mMediaClockAmPm;
    private View mMediaAmbientBg;
    private TextView mMediaHeaderSourceView;
    private TextView mMediaSourceNameView;
    private TextView mMediaPhoneNameView;
    private View mMediaQueueCountRow;
    private TextView mMediaQueueCountView;
    private TextView mMediaTabQueue;
    private TextView mMediaTabLib;
    private View mMediaTabQueueInd;
    private View mMediaTabLibInd;
    private FrameLayout mMediaArtFrame;
    private CcncMediaPlaceholderView mMediaArtPlaceholder;
    private LinearLayout mMediaQueueDrawer;
    private TextView mMediaDrawerTitle;
    private LinearLayout mMediaQueueListBox;
    private int mMediaDrawerMode = 0; // 0=closed, 1=queue, 2=library
    private ImageView mArtView;
    private String mLastMediaTrackKey = "";
    private Bitmap mLastAppliedMediaArt;
    private int mPendingTrackDir = 0;
    private long mPendingTrackDirAtMs = 0L;
    private int mLastMediaEdgeTint = 0xFF2A2934;
    private int mLastHomeEdgeTint = 0xFF282C2B;
    private Button mAnimOffBtn;
    private Button mAnimFlipBtn;
    private Button mAnimCarouselBtn;
    private Button mAnimDeckBtn;
    private TextView mTrackAnimSubView;
    private FrameLayout mTrackAnimPreviewBox;
    private TextView mTrackAnimPreviewLabel;
    private int mTrackAnimPreviewIdx = 0;
    private TextView mMediaConnPill;
    private TextView mMediaCodecPill;
    private TextView mPlayStatePill;
    private TextView mTitleView;
    private TextView mArtistView;
    private TextView mAlbumView;
    private TextView mArtStatusView;
    private ProgressBar mProgressBar;
    private TextView mPosView;
    private TextView mDurView;
    private ImageButton mPlayPauseBtn;
    private SeekBar mVolBar;
    private TextView mVolPctView;

    // PHONE screen views
    private TextView mPhoneClockTime;
    private TextView mPhoneClockAmPm;
    private TextView mPhoneDevPill;
    private TextView mPhoneRightDevName;
    private TextView mPhoneBottomDevName;
    private View mPhoneRecentsPane;
    private View mPhoneContactsPane;
    private View mPhoneKeypadPane;
    private TextView mDialNumberView;
    private ImageButton mDialBackBtn;
    private LinearLayout mKeypadRecentBox;
    private LinearLayout mFullRecentsBox;
    private TextView mContactsHeader;
    private EditText mContactSearchInput;
    private LinearLayout mContactsListBox;
    private ScrollView mContactsScroll;
    private final List<String[]> mAllContacts = new ArrayList<>();
    private final StringBuilder mDialBuf = new StringBuilder();
    private LinearLayout mPhoneNavRecents, mPhoneNavContacts, mPhoneNavKeypad;
    private ImageView mPhoneMiniArt;
    private TextView mPhoneMiniTitle;
    private ImageButton mPhoneMiniPlayBtn;

    // SETTINGS screen views
    private TextView mSetHeaderTitle;
    private TextView mSetClockTime;
    private TextView mSetClockAmPm;
    private final LinearLayout[] mSetNavRows = new LinearLayout[8];
    private final View[] mSetNavBars = new View[8];
    private final TextView[] mSetNavTexts = new TextView[8];
    private final View[] mSetPanes = new View[8];
    private LinearLayout mSetDevicesDockBtns;
    private LinearLayout mBondedListBox;
    private TextView mLocalBtNameView;
    private TextView mCodecStatusText;
    private Button mCodecAacBtn;
    private Button mCodecSbcBtn;
    private TextView mAutoConnStatusText;
    private Button mAutoConnToggleBtn;
    private LinearLayout mAutoMacListBox;
    private TextView mMapAppLabelView;
    private Button mNaverSafeDriveBtn;
    private Button mHomeLiveNavBtn;
    private Button mHomeMapModeFullBtn;
    private Button mHomeMapModeCropBtn;
    private Button mHomeMapModeXposedBtn;
    private TextView mHomeMapModeSubView;
    private Button mMapMediaOffBtn;
    private Button mMapMediaCardBtn;
    private Button mMapMediaSplitBtn;
    private TextView mMapMediaModeSubView;
    private Button mFullCcncHudBtn;
    private TextView mFullCcncHudSubView;
    private Button mDestRxBtn;
    private Button mDestAutoStartBtn;
    private TextView mDestRxSubView;
    private Button mTouchBeepBtn;
    private Button mExternalDockBtn;
    private Button mDockNoOverlapBtn;
    private Button mDockOverlapBtn;
    private Button mNmapBridgeBtn;
    private Button mAutoScreenOffBtn;
    private TextView mDockModeSubView;
    private TextView mPerAppDpiSummaryView;
    private SeekBar mTouchBeepSeekBar;
    private TextView mTouchBeepPctView;
    private TextView mDriverNameLabelView;
    private TouchBeep.TapTracker mTapTracker;
    private TextView mDpiStatusView;
    private SeekBar mDpiSeekBar;
    private int mDraftDpi = 0;
    private Button mKeepScreenBtn;
    private static boolean sReopenMapTab = false;
    private TextView mDiagText;
    private View mDiagPermDot;
    private TextView mDiagPermSummaryText;
    private LinearLayout mDiagPermStrip;
    // Dedicated Permission Diagnostics page views
    private int mPermFilter = 0; // 0=ALL, 1=MISSING, 2=SPECIAL_ROLE, 3=RUNTIME, 4=ENV
    private final Button[] mPermFilterBtns = new Button[5];
    private LinearLayout mPermHeroCard;
    private TextView mPermHeroBadge;
    private TextView mPermHeroTitle;
    private TextView mPermHeroSub;
    private Button mPermHeroFixBtn;
    private LinearLayout mPermGridContainer;
    private Boolean mDiagRootAvailable = null;
    private boolean mDiagRootChecking = false;
    private PermissionDiag.Report mLastPermReport;
    private TextView mUpdateStatusView;
    private Button mUpdateCheckBtn;
    private Button mUpdateInstallBtn;
    private Button mUpdateAutoCheckBtn;
    private Button mUpdateAutoInstallBtn;
    private boolean mUpdateDialogShowing = false;
    private AppUpdater.ReleaseInfo mPendingUpdatePopup;
    private String mDismissedUpdateTagSession = "";
    private TextView mUpdateDlgStatusView;
    private ProgressBar mUpdateDlgProgressBar;
    private Button mUpdateDlgInstallBtn;
    private ImageView mSetMiniArt;
    private TextView mSetMiniTitle;
    private ImageButton mSetMiniPlayBtn;
    private ImageView mMediaMiniArt;
    private TextView mMediaMiniTitle;
    private ImageButton mMediaMiniPlayBtn;

    private final BroadcastReceiver mAutoStatusReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null) return;
            String st = intent.getStringExtra(AutoConnectService.EXTRA_STATUS);
            if (mAutoConnStatusText != null && st != null) {
                mAutoConnStatusText.setText(st);
            }
            if (st != null && st.startsWith("연결됨")) {
                refreshStatusBadges();
                refreshCodecUiAsync();
                refreshBondedDevices();
            }
        }
    };

    private final Runnable mTick = new Runnable() {
        @Override
        public void run() {
            updateClocks();
            updatePlaybackProgress();
            mMain.postDelayed(this, 500L);
        }
    };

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
        mAudioManager = getSystemService(AudioManager.class);
        mLightTf = Typeface.create("sans-serif-light", Typeface.NORMAL);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        TouchBeep.init(this);
        mTapTracker = new TouchBeep.TapTracker(this);

        LiveDisplayBridge.setCardListener(this);

        if (Build.VERSION.SDK_INT >= 33) {
            mBackCallback = () -> {
                if (mScreen != SCR_HOME) showScreen(SCR_HOME);
            };
        }

        setContentView(buildRootUi());
        applyImmersiveMode();

        mMediaBridge = new MediaBridge(this, this);
        CallStateHub.attachMediaBridge(mMediaBridge);
        mMediaBridge.start();

        requestNeededPermissions();
        AutoConnectService.ensureStarted(this);
        OverlayDockService.ensureRunning(this);
        loadInstalledAppsAsync();
        registerPackageReceiver();
        mMain.postDelayed(() -> {
            if (!isFinishing() && !isDestroyed() && AppUpdater.shouldAutoCheckNow(this)) {
                triggerUpdateCheck(false);
            }
        }, 4000L);
        if (sReopenMapTab) {
            sReopenMapTab = false;
            showScreen(SCR_SETTINGS);
            selectSettingsTab(SET_TAB_DISPLAY);
        } else if (!handleIncomingIntent(getIntent())) {
            showScreen(SCR_HOME);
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
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIncomingIntent(intent);
    }

    @Override
    protected void onStart() {
        super.onStart();
        CallStateHub.addListener(this);
        registerReceiver(mAutoStatusReceiver,
                new IntentFilter(AutoConnectService.ACTION_STATUS_CHANGED),
                Context.RECEIVER_NOT_EXPORTED);
        if (mMapCardView != null) mMapCardView.startUpdates();
        mMain.post(mTick);
        refreshStatusBadges();
        refreshVolumeBar();
        refreshCodecUiAsync();
        updateAutoConnUi();
        if (mMediaBridge != null) mMediaBridge.refreshLocalSessions();
        if (mHomeDriverView != null) mHomeDriverView.setText(HeadunitPrefs.getDriverName(this));
        refreshQuickDestButtons();
        if (mScreen == SCR_PHONE) refreshPhoneData();
        if (mScreen == SCR_SETTINGS) refreshSettingsData(false);
    }

    @Override
    protected void onResume() {
        super.onResume();
        mActivityResumed = true;
        OverlayDockService.setHostForeground(true);
        applyHomeCardMapCrop();
        if (mScreen == SCR_HOME && shouldEmbedLiveNaver()) {
            if (LiveDisplayBridge.isCardReady()) {
                mMain.removeCallbacks(mReturnNavToCard);
                mMain.postDelayed(mReturnNavToCard, 280L);
            } else {
                startOrUpdateLiveNavMap();
            }
        }
        if (mScreen == SCR_SETTINGS && (mSetTab == SET_TAB_DIAG || mSetTab == SET_TAB_PERMS)) {
            refreshPermissionDiag(false);
        }
        if (mPendingUpdatePopup != null && !mUpdateDialogShowing) {
            AppUpdater.ReleaseInfo pend = mPendingUpdatePopup;
            mPendingUpdatePopup = null;
            mMain.postDelayed(() -> {
                if (mActivityResumed && !isFinishing() && !isDestroyed()) {
                    showUpdateAvailableDialog(pend);
                }
            }, 350L);
        } else if (AppUpdater.shouldAutoCheckNow(this)) {
            mMain.postDelayed(() -> {
                if (mActivityResumed && !isFinishing() && !isDestroyed() && AppUpdater.shouldAutoCheckNow(this)) {
                    triggerUpdateCheck(false);
                }
            }, 1500L);
        }
    }

    @Override
    protected void onPause() {
        mActivityResumed = false;
        OverlayDockService.setHostForeground(false);
        mMain.removeCallbacks(mReturnNavToCard);
        super.onPause();
    }

    @Override
    protected void onStop() {
        mMain.removeCallbacks(mTick);
        if (mMapCardView != null) mMapCardView.stopUpdates();
        try { unregisterReceiver(mAutoStatusReceiver); } catch (Throwable ignored) {}
        CallStateHub.removeListener(this);
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        mDestroyed = true;
        unregisterPackageReceiver();
        mMain.removeCallbacks(mRecreateForConfig);
        mMain.removeCallbacks(mReturnNavToCard);
        LiveDisplayBridge.setCardListener(null);
        LiveDisplayBridge.updateCardSurface(this, null, 0, 0, LIVE_MAP_DPI, false);
        if (mLiveSurface != null) {
            mLiveSurface.release();
            mLiveSurface = null;
        }
        updateBackCallback(false);
        CallStateHub.attachMediaBridge(null);
        if (mMapCardView != null) mMapCardView.release();
        if (mMediaBridge != null) mMediaBridge.destroy();
        mMain.removeCallbacksAndMessages(null);
        mBg.shutdownNow();
        super.onDestroy();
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

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        if (mTapTracker != null) {
            mTapTracker.onTouchEvent(getWindow().getDecorView(), ev);
        }
        return super.dispatchTouchEvent(ev);
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK && mScreen != SCR_HOME) {
            showScreen(SCR_HOME);
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        CallStateHub.clearContactCache();
        if (mMapCardView != null) mMapCardView.refreshNow();
        refreshStatusBadges();
        if (mScreen == SCR_PHONE) refreshPhoneData();
        if (mScreen == SCR_SETTINGS) refreshSettingsData(false);
    }

    private void applyImmersiveMode() {
        WindowInsetsController ctrl = getWindow().getInsetsController();
        if (ctrl != null) {
            ctrl.hide(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
            ctrl.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        }
    }

    private boolean handleIncomingIntent(Intent intent) {
        if (intent == null) return false;
        String action = intent.getAction();
        Uri data = intent.getData();
        String openTab = intent.getStringExtra(OverlayDockService.EXTRA_OPEN_TAB);
        if (openTab != null && mHomeScreen != null) {
            if ("media".equals(openTab)) {
                showScreen(SCR_MEDIA);
                return true;
            } else if ("devices".equals(openTab)) {
                showScreen(SCR_SETTINGS);
                selectSettingsTab(SET_TAB_DEVICES);
                return true;
            } else if ("nav".equals(openTab)) {
                showScreen(SCR_SETTINGS);
                selectSettingsTab(SET_TAB_NAV);
                return true;
            } else if ("diag".equals(openTab)) {
                showScreen(SCR_SETTINGS);
                selectSettingsTab(SET_TAB_DIAG);
                return true;
            } else if ("perms".equals(openTab)) {
                showScreen(SCR_SETTINGS);
                selectSettingsTab(SET_TAB_PERMS);
                return true;
            } else if ("update_preview".equals(openTab)) {
                showScreen(SCR_HOME);
                AppUpdater.ReleaseInfo mock = new AppUpdater.ReleaseInfo(
                        "headunit-v3.6.7", "3.6.7", 59L,
                        "• 전화 수신 팝업 / 통화 중 플로팅 배너 1:1 ccNC 개편\n"
                                + "• 전화 키패드 1:1 ccNC 리뉴얼\n"
                                + "• 지도 우측 미디어 카드 / 분할화면 모드 추가\n"
                                + "• 미디어 곡 전환 애니메이션(3D 플립/와이드/카드 덱) 추가\n"
                                + "• 외부 앱 가상 디스플레이 Gboard 키보드 표시 수정",
                        "BtHeadunit.apk", "", 349393L, "", true);
                mMain.postDelayed(() -> showUpdateAvailableDialog(mock), 250L);
                return true;
            }
        }
        if (intent.hasCategory(Intent.CATEGORY_HOME) && mHomeScreen != null) {
            showScreen(SCR_HOME);
            if (mCarousel != null) mCarousel.snapToPage(0, false);
            return true;
        }
        if ((Intent.ACTION_DIAL.equals(action) || Intent.ACTION_VIEW.equals(action))
                && data != null && "tel".equals(data.getScheme())) {
            String num = data.getSchemeSpecificPart();
            if (num != null && !num.isEmpty()) {
                mDialBuf.setLength(0);
                mDialBuf.append(num);
                if (mDialNumberView != null) mDialNumberView.setText(mDialBuf.toString());
                showScreen(SCR_PHONE);
                selectPhoneTab(PHONE_TAB_KEYPAD);
                return true;
            }
        }
        return false;
    }

    private View buildRootUi() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundResource(R.drawable.bg_ccnc_root);

        mHomeScreen = buildHomeScreen();
        mMediaScreen = buildMediaScreen();
        mPhoneScreen = buildPhoneScreen();
        mSettingsScreen = buildSettingsScreen();
        mExtAppsScreen = buildExtAppsScreen();

        root.addView(mHomeScreen, matchMatch());
        root.addView(mMediaScreen, matchMatch());
        root.addView(mPhoneScreen, matchMatch());
        root.addView(mSettingsScreen, matchMatch());
        root.addView(mExtAppsScreen, matchMatch());

        // Floating active-call banner at top center
        mActiveCallBanner = new LinearLayout(this);
        mActiveCallBanner.setOrientation(LinearLayout.HORIZONTAL);
        mActiveCallBanner.setGravity(Gravity.CENTER_VERTICAL);
        mActiveCallBanner.setBackground(roundRect(getColor(R.color.green_dark), dp(22), getColor(R.color.green), 1));
        mActiveCallBanner.setPadding(dp(16), dp(6), dp(8), dp(6));
        mActiveCallBanner.setVisibility(View.GONE);
        mActiveCallText = new TextView(this);
        mActiveCallText.setTextColor(Color.WHITE);
        mActiveCallText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        mActiveCallText.setTypeface(Typeface.DEFAULT_BOLD);
        mActiveCallBanner.addView(mActiveCallText, wrap());
        Button openCallBtn = makeFlatBtn("통화 화면", getColor(R.color.green), Color.WHITE, 12);
        openCallBtn.setOnClickListener(v -> startActivity(new Intent(this, InCallActivity.class)));
        LinearLayout.LayoutParams ocbLp = wrap();
        ocbLp.leftMargin = dp(12);
        mActiveCallBanner.addView(openCallBtn, ocbLp);

        FrameLayout.LayoutParams bLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        bLp.topMargin = dp(8);
        root.addView(mActiveCallBanner, bLp);

        return root;
    }

    // =========================================================================
    // SCREEN 0: ccNC HOME CAROUSEL (Map + Media + Phone | right scroll -> Apps)
    // =========================================================================
    private View buildHomeScreen() {
        LinearLayout screen = new LinearLayout(this);
        screen.setOrientation(LinearLayout.VERTICAL);
        screen.setPadding(0, dp(8), 0, dp(10));

        // Top Bar (matched 1:1 to Hyundai ccNC D-systemoverview_home_main.png)
        FrameLayout top = new FrameLayout(this);
        top.setPadding(dp(24), 0, dp(24), 0);

        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.HORIZONTAL);
        left.setGravity(Gravity.CENTER_VERTICAL);
        left.setOnClickListener(v -> {
            showScreen(SCR_SETTINGS);
            selectSettingsTab(SET_TAB_DEVICES);
        });
        ImageView menuIv = new ImageView(this);
        menuIv.setImageResource(R.drawable.ic_ccnc_menu);
        left.addView(menuIv, new LinearLayout.LayoutParams(dp(22), dp(22)));

        mHomeDriverView = new TextView(this);
        mHomeDriverView.setText(HeadunitPrefs.getDriverName(this));
        mHomeDriverView.setTextColor(getColor(R.color.text_primary));
        mHomeDriverView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        LinearLayout.LayoutParams drLp = wrap();
        drLp.leftMargin = dp(12);
        left.addView(mHomeDriverView, drLp);
        top.addView(left, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.START | Gravity.CENTER_VERTICAL));

        mHomeDateView = new TextView(this);
        mHomeDateView.setText(mDateFmt.format(new Date()));
        mHomeDateView.setTextColor(getColor(R.color.text_primary));
        mHomeDateView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        mHomeDateView.setAlpha(0f);
        top.addView(mHomeDateView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));

        LinearLayout right = new LinearLayout(this);
        right.setOrientation(LinearLayout.HORIZONTAL);
        right.setGravity(Gravity.CENTER_VERTICAL);
        right.setOnClickListener(v -> {
            showScreen(SCR_SETTINGS);
            selectSettingsTab(SET_TAB_DEVICES);
        });

        mHomeBtIcon = new ImageView(this);
        mHomeBtIcon.setImageResource(R.drawable.ic_ccnc_bt);
        mHomeBtIcon.setColorFilter(getColor(R.color.text_muted));
        right.addView(mHomeBtIcon, new LinearLayout.LayoutParams(dp(16), dp(16)));

        mHomeCodecTiny = new TextView(this);
        mHomeCodecTiny.setText("AAC");
        mHomeCodecTiny.setTextColor(getColor(R.color.text_muted));
        mHomeCodecTiny.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
        LinearLayout.LayoutParams ctLp = wrap();
        ctLp.leftMargin = dp(3);
        ctLp.rightMargin = dp(12);
        right.addView(mHomeCodecTiny, ctLp);

        TextView[] clk = makeClockViews(30, 14);
        mHomeClockTime = clk[0];
        mHomeClockAmPm = clk[1];
        right.addView(clk[0], wrap());
        LinearLayout.LayoutParams apLp = wrap();
        apLp.leftMargin = dp(4);
        apLp.topMargin = dp(6);
        right.addView(clk[1], apLp);

        top.addView(right, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.END | Gravity.CENTER_VERTICAL));

        screen.addView(top, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)));

        // Horizontal Paged Carousel (snaps strictly 1 page per swipe, ccNC style)
        mCarousel = new CcncPagerScrollView(this);
        mCarousel.setHorizontalScrollBarEnabled(false);
        mCarousel.setOverScrollMode(View.OVER_SCROLL_NEVER);
        mCarousel.setFillViewport(false);

        mCarouselContent = new LinearLayout(this);
        mCarouselContent.setOrientation(LinearLayout.HORIZONTAL);
        mCarouselContent.setPadding(0, dp(8), 0, dp(8));

        mHomePageRow = new LinearLayout(this);
        mHomePageRow.setOrientation(LinearLayout.HORIZONTAL);
        mHomePageRow.setPadding(dp(24), 0, dp(24), 0);
        mHomePageRow.addView(buildHomeMapCard());
        mHomePageRow.addView(buildHomeMediaCard());
        mHomePageRow.addView(buildHomePhoneCard());
        mCarouselContent.addView(mHomePageRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT));

        mAppCardsRow = new LinearLayout(this);
        mAppCardsRow.setOrientation(LinearLayout.HORIZONTAL);
        mCarouselContent.addView(mAppCardsRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT));

        mCarousel.addView(mCarouselContent, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT));

        mCarousel.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            int vw = r - l;
            if (vw > 0 && vw != mLastCarouselWidth) {
                mLastCarouselWidth = vw;
                applyCarouselCardWidths(vw);
            }
        });

        mCarousel.setOnScrollChangeListener((v, scrollX, scrollY, oldScrollX, oldScrollY) -> updateCarouselIndicators(scrollX));

        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        screen.addView(mCarousel, cLp);

        // Bottom ccNC dash page indicator
        mPageDotsRow = new LinearLayout(this);
        mPageDotsRow.setOrientation(LinearLayout.HORIZONTAL);
        mPageDotsRow.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams dotsLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(16));
        dotsLp.topMargin = dp(4);
        screen.addView(mPageDotsRow, dotsLp);

        rebuildAppCards();
        return screen;
    }

    private View buildHomeMapCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.bg_ccnc_card);
        card.setClipToOutline(true);
        card.setOutlineProvider(roundOutline(8));

        // Top map container: OSM dark fallback + live Naver Map safe-driving TextureView + tap overlay
        mHomeMapContainer = new FrameLayout(this);
        mHomeMapContainer.setClipChildren(true);
        mHomeMapContainer.setClipToPadding(true);
        mHomeMapContainer.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            int cw = r - l;
            int ch = b - t;
            if (cw >= 200 && ch >= 150 && (cw != mHomeMapCardW || ch != mHomeMapCardH)) {
                mHomeMapCardW = cw;
                mHomeMapCardH = ch;
                mHomeMapContainer.setClipBounds(new android.graphics.Rect(0, 0, cw, ch));
                applyHomeCardMapCrop();
            }
        });
        mMapCardView = new CcncMapCardView(this);
        mHomeMapContainer.addView(mMapCardView, matchMatch());

        mNavTextureView = new TextureView(this);
        mNavTextureView.setAlpha(0f);
        mNavTextureView.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override
            public void onSurfaceTextureAvailable(SurfaceTexture st, int width, int height) {
                if (mLiveSurface != null) mLiveSurface.release();
                mLiveSurface = new Surface(st);
                mLiveW = width;
                mLiveH = height;
                mLiveFrameCount = 0;
                mLiveFadeStarted = false;
                startOrUpdateLiveNavMap();
            }

            @Override
            public void onSurfaceTextureSizeChanged(SurfaceTexture st, int width, int height) {
                mLiveW = width;
                mLiveH = height;
                LiveDisplayBridge.updateCardSurface(MainActivity.this, mLiveSurface, width, height, LIVE_MAP_DPI, false);
            }

            @Override
            public boolean onSurfaceTextureDestroyed(SurfaceTexture st) {
                LiveDisplayBridge.updateCardSurface(MainActivity.this, null, 0, 0, LIVE_MAP_DPI, false);
                if (mLiveSurface != null) {
                    mLiveSurface.release();
                    mLiveSurface = null;
                }
                mLiveFadeStarted = false;
                return true;
            }

            @Override
            public void onSurfaceTextureUpdated(SurfaceTexture st) {
                if (mLiveMapReady && shouldEmbedLiveNaver() && !mLiveFadeStarted) {
                    mLiveFrameCount++;
                    if (mLiveFrameCount >= 2) {
                        mLiveFadeStarted = true;
                        mNavTextureView.animate().alpha(1f).setDuration(260L).start();
                    }
                }
            }
        });
        mHomeMapContainer.addView(mNavTextureView, matchMatch());

        // Transparent tap layer so horizontal swipes pass cleanly to pager while single taps open fullscreen map
        View tapLayer = new View(this);
        tapLayer.setOnClickListener(v -> openMapFromCard());
        mHomeMapContainer.addView(tapLayer, matchMatch());

        card.addView(mHomeMapContainer, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Footer bar matching ref image 1
        LinearLayout footer = new LinearLayout(this);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setGravity(Gravity.CENTER_VERTICAL);
        footer.setBackgroundColor(getColor(R.color.bg_card_footer));
        footer.setPadding(dp(18), dp(12), dp(14), dp(12));

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setOnClickListener(v -> openMapFromCard());

        TextView title = new TextView(this);
        title.setText("지도");
        title.setTextColor(getColor(R.color.text_primary));
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 25);
        texts.addView(title, wrap());

        LinearLayout addrRow = new LinearLayout(this);
        addrRow.setOrientation(LinearLayout.HORIZONTAL);
        addrRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams arLp = matchWrap();
        arLp.topMargin = dp(8);
        ImageView arrow = new ImageView(this);
        arrow.setImageResource(R.drawable.ic_ccnc_arrow);
        arrow.setColorFilter(getColor(R.color.text_secondary));
        addrRow.addView(arrow, new LinearLayout.LayoutParams(dp(18), dp(18)));

        mHomeMapAddrView = new TextView(this);
        mHomeMapAddrView.setText("터치하여 지도 앱 전체화면 열기");
        mHomeMapAddrView.setTextColor(getColor(R.color.text_secondary));
        mHomeMapAddrView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f);
        mHomeMapAddrView.setMaxLines(1);
        mHomeMapAddrView.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams aLp = wrap();
        aLp.leftMargin = dp(8);
        addrRow.addView(mHomeMapAddrView, aLp);
        texts.addView(addrRow, arLp);

        mMapCardView.setAddressListener(label -> {
            if (mHomeMapAddrView != null) mHomeMapAddrView.setText(label);
        });

        footer.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        // 2 circular outline quick buttons (Home / Office instant navigation) — solid reference symbols
        mHomeNavHomeBtn = makeCcncCircleBtn(R.drawable.ic_ccnc_nav_home, 60, 15);
        mHomeNavHomeBtn.setContentDescription("우리집 바로 안내 (길게 눌러 설정)");
        mHomeNavHomeBtn.setOnClickListener(v -> {
            TouchBeep.play(this);
            handleQuickDestTap(true);
        });
        mHomeNavHomeBtn.setOnLongClickListener(v -> {
            TouchBeep.play(this);
            showQuickDestDialog(true);
            return true;
        });
        footer.addView(mHomeNavHomeBtn, new LinearLayout.LayoutParams(dp(60), dp(60)));

        mHomeNavOfficeBtn = makeCcncCircleBtn(R.drawable.ic_ccnc_nav_office, 60, 15);
        mHomeNavOfficeBtn.setContentDescription("사무실 바로 안내 (길게 눌러 설정)");
        mHomeNavOfficeBtn.setOnClickListener(v -> {
            TouchBeep.play(this);
            handleQuickDestTap(false);
        });
        mHomeNavOfficeBtn.setOnLongClickListener(v -> {
            TouchBeep.play(this);
            showQuickDestDialog(false);
            return true;
        });
        LinearLayout.LayoutParams offLp = new LinearLayout.LayoutParams(dp(60), dp(60));
        offLp.leftMargin = dp(12);
        footer.addView(mHomeNavOfficeBtn, offLp);
        refreshQuickDestButtons();

        card.addView(footer, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(124)));
        return card;
    }

    private View buildHomeMediaCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.bg_ccnc_card);
        card.setClipToOutline(true);
        card.setOutlineProvider(roundOutline(8));
        card.setOnClickListener(v -> showScreen(SCR_MEDIA));

        // Top album art panel: LEFT-aligned square art + horizontal ambient fade (ccNC home_main 1:1)
        mHomeMediaArtBg = new LinearLayout(this);
        mHomeMediaArtBg.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        mHomeMediaArtBg.setBackground(new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{0xFF282C2B, 0xFF15191F}));
        mHomeMediaArtBg.setPadding(dp(20), dp(18), dp(20), dp(14));

        mHomeArtView = new ImageView(this);
        mHomeArtView.setScaleType(ImageView.ScaleType.CENTER_CROP);
        mHomeArtView.setBackground(roundRect(getColor(R.color.bg_card_alt), dp(6), 0x18FFFFFF, 1));
        mHomeArtView.setImageResource(R.drawable.ic_launcher);
        mHomeArtView.setClipToOutline(true);
        mHomeArtView.setOutlineProvider(roundOutline(6));
        mHomeMediaArtBg.addView(mHomeArtView, new LinearLayout.LayoutParams(dp(196), dp(196)));
        card.addView(mHomeMediaArtBg, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Footer bar matching official ccNC home_main
        LinearLayout footer = new LinearLayout(this);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setGravity(Gravity.CENTER_VERTICAL);
        footer.setBackgroundColor(getColor(R.color.bg_card_footer));
        footer.setPadding(dp(18), dp(14), dp(14), dp(14));

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        mHomeMediaTitle = new TextView(this);
        mHomeMediaTitle.setText(mCurTitle);
        mHomeMediaTitle.setTextColor(getColor(R.color.text_primary));
        mHomeMediaTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 23f);
        mHomeMediaTitle.setIncludeFontPadding(false);
        mHomeMediaTitle.setMaxLines(1);
        mHomeMediaTitle.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(mHomeMediaTitle, matchWrap());

        mHomeMediaArtist = new TextView(this);
        mHomeMediaArtist.setText(mCurArtist);
        mHomeMediaArtist.setTextColor(getColor(R.color.text_secondary));
        mHomeMediaArtist.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f);
        mHomeMediaArtist.setIncludeFontPadding(false);
        mHomeMediaArtist.setMaxLines(1);
        mHomeMediaArtist.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams haLp = matchWrap();
        haLp.topMargin = dp(8);
        texts.addView(mHomeMediaArtist, haLp);

        footer.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        mHomePlayBtn = makeCcncCircleBtn(R.drawable.ic_play, 58, 15);
        mHomePlayBtn.setOnClickListener(v -> mMediaBridge.playPause());
        LinearLayout.LayoutParams hpLp = new LinearLayout.LayoutParams(dp(58), dp(58));
        hpLp.leftMargin = dp(10);
        footer.addView(mHomePlayBtn, hpLp);

        ImageButton openMediaBtn = makeCcncCircleBtn(R.drawable.ic_ccnc_media_box, 58, 14);
        openMediaBtn.setOnClickListener(v -> showScreen(SCR_MEDIA));
        LinearLayout.LayoutParams omLp = new LinearLayout.LayoutParams(dp(58), dp(58));
        omLp.leftMargin = dp(10);
        footer.addView(openMediaBtn, omLp);

        card.addView(footer, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(124)));
        return card;
    }

    private View buildHomePhoneCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.bg_ccnc_card);
        card.setClipToOutline(true);
        card.setOutlineProvider(roundOutline(8));
        card.setOnClickListener(v -> {
            showScreen(SCR_PHONE);
            selectPhoneTab(PHONE_TAB_KEYPAD);
        });

        LinearLayout center = new LinearLayout(this);
        center.setGravity(Gravity.CENTER);
        center.setBackgroundColor(0xFF131720);
        ImageView iv = new ImageView(this);
        iv.setImageResource(R.drawable.ic_ccnc_phone_outline);
        center.addView(iv, new LinearLayout.LayoutParams(dp(84), dp(84)));
        card.addView(center, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout footer = new LinearLayout(this);
        footer.setGravity(Gravity.CENTER_VERTICAL);
        footer.setBackgroundColor(getColor(R.color.bg_card_footer));
        footer.setPadding(dp(18), dp(14), dp(14), dp(14));
        TextView lbl = new TextView(this);
        lbl.setText("전화");
        lbl.setTextColor(getColor(R.color.text_primary));
        lbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24);
        footer.addView(lbl, wrap());
        card.addView(footer, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(124)));
        return card;
    }

    private void rebuildAppCards() {
        if (mAppCardsRow == null) return;
        mAppCardsRow.removeAllViews();

        List<View> cards = new ArrayList<>();
        int idx = 0;
        // Built-in ccNC cards first (ref images 6 & 7 style)
        cards.add(makeCcncAppCard(R.drawable.ic_ccnc_media_box, "미디어", null, CARD_TINTS[idx++ % CARD_TINTS.length],
                () -> showScreen(SCR_MEDIA)));
        cards.add(makeCcncAppCard(R.drawable.ic_ccnc_phone_outline, "전화", null, CARD_TINTS[idx++ % CARD_TINTS.length],
                () -> {
                    showScreen(SCR_PHONE);
                    selectPhoneTab(PHONE_TAB_KEYPAD);
                }));
        cards.add(makeCcncAppCard(R.drawable.ic_ccnc_map, "지도", null, CARD_TINTS[idx++ % CARD_TINTS.length],
                this::openMapFromCard));
        cards.add(makeCcncAppCard(R.drawable.ic_ccnc_bt, "기기 연결", null, CARD_TINTS[idx++ % CARD_TINTS.length],
                () -> {
                    showScreen(SCR_SETTINGS);
                    selectSettingsTab(SET_TAB_DEVICES);
                }));
        cards.add(makeCcncAppCard(R.drawable.ic_ccnc_settings_outline, "설정", null, CARD_TINTS[idx++ % CARD_TINTS.length],
                () -> {
                    showScreen(SCR_SETTINGS);
                    selectSettingsTab(SET_TAB_NAV);
                }));

        // Group all normal installed Android apps under the dedicated "외부앱" page
        cards.add(makeCcncAppCard(R.drawable.ic_ccnc_apps_grid, "외부앱", null, CARD_TINTS[idx++ % CARD_TINTS.length],
                () -> {
                    rebuildExtAppsGrid();
                    showScreen(SCR_EXT_APPS);
                }));

        // Group into discrete full-width pages of 6 cards each
        int perPage = 6;
        for (int start = 0; start < cards.size(); start += perPage) {
            LinearLayout page = new LinearLayout(this);
            page.setOrientation(LinearLayout.HORIZONTAL);
            page.setPadding(dp(24), 0, dp(24), 0);
            int end = Math.min(cards.size(), start + perPage);
            for (int i = start; i < end; i++) {
                page.addView(cards.get(i));
            }
            mAppCardsRow.addView(page, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }

        if (mLastCarouselWidth > 0) {
            applyCarouselCardWidths(mLastCarouselWidth);
        }
        rebuildExtAppsGrid();
    }

    private View buildExtAppsScreen() {
        LinearLayout screen = new LinearLayout(this);
        screen.setOrientation(LinearLayout.VERTICAL);
        screen.setBackgroundColor(Color.BLACK);
        screen.setVisibility(View.GONE);

        // Top header aligned with ccNC Phone / Settings
        FrameLayout header = new FrameLayout(this);
        header.setPadding(dp(22), dp(6), dp(24), dp(6));

        LinearLayout hLeft = new LinearLayout(this);
        hLeft.setOrientation(LinearLayout.HORIZONTAL);
        hLeft.setGravity(Gravity.CENTER_VERTICAL);

        ImageButton backBtn = makeBareIconBtn(R.drawable.ic_ccnc_back, 6, 6);
        backBtn.setOnClickListener(v -> {
            TouchBeep.play(this);
            showScreen(SCR_HOME);
        });
        hLeft.addView(backBtn, new LinearLayout.LayoutParams(dp(34), dp(34)));

        TextView title = new TextView(this);
        title.setText("외부앱");
        title.setTextColor(getColor(R.color.text_primary));
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f);
        title.setTypeface(mLightTf);
        LinearLayout.LayoutParams tLp = wrap();
        tLp.leftMargin = dp(8);
        hLeft.addView(title, tLp);

        mExtAppsCountView = new TextView(this);
        mExtAppsCountView.setTextColor(getColor(R.color.text_muted));
        mExtAppsCountView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
        mExtAppsCountView.setTypeface(mLightTf);
        LinearLayout.LayoutParams cLp = wrap();
        cLp.leftMargin = dp(8);
        hLeft.addView(mExtAppsCountView, cLp);

        header.addView(hLeft, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.START | Gravity.CENTER_VERTICAL));

        LinearLayout clk = new LinearLayout(this);
        clk.setOrientation(LinearLayout.HORIZONTAL);
        clk.setGravity(Gravity.BOTTOM);
        mExtAppsClockTime = new TextView(this);
        mExtAppsClockTime.setTextColor(getColor(R.color.text_primary));
        mExtAppsClockTime.setTextSize(TypedValue.COMPLEX_UNIT_SP, 28f);
        mExtAppsClockTime.setTypeface(mLightTf);
        mExtAppsClockTime.setFontFeatureSettings("tnum");
        clk.addView(mExtAppsClockTime, wrap());
        mExtAppsClockAmPm = new TextView(this);
        mExtAppsClockAmPm.setTextColor(getColor(R.color.text_secondary));
        mExtAppsClockAmPm.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        mExtAppsClockAmPm.setTypeface(mLightTf);
        LinearLayout.LayoutParams apLp = wrap();
        apLp.leftMargin = dp(4);
        apLp.bottomMargin = dp(4);
        clk.addView(mExtAppsClockAmPm, apLp);
        header.addView(clk, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.END | Gravity.CENTER_VERTICAL));

        screen.addView(header, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52)));

        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(false);
        sv.setVerticalScrollBarEnabled(true);
        mExtAppsGrid = new LinearLayout(this);
        mExtAppsGrid.setOrientation(LinearLayout.VERTICAL);
        mExtAppsGrid.setPadding(dp(24), dp(10), dp(24), dp(16));
        sv.addView(mExtAppsGrid, matchWrap());
        screen.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        View[] mini = new View[3];
        screen.addView(buildCcncBottomBar(null, mini, false, 0xFF0F161E),
                new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52)));
        mExtAppsMiniArt = (ImageView) mini[0];
        mExtAppsMiniTitle = (TextView) mini[1];
        mExtAppsMiniPlayBtn = (ImageButton) mini[2];

        return screen;
    }

    private void rebuildExtAppsGrid() {
        if (mExtAppsGrid == null) return;
        mExtAppsGrid.removeAllViews();
        int total = mInstalledApps.size();
        if (mExtAppsCountView != null) {
            mExtAppsCountView.setText(total > 0 ? ("(" + total + ")") : "");
        }
        if (total == 0) {
            TextView empty = new TextView(this);
            empty.setText("설치된 외부 앱이 없습니다.");
            empty.setTextColor(getColor(R.color.text_muted));
            empty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(0, dp(80), 0, 0);
            mExtAppsGrid.addView(empty, matchWrap());
            return;
        }
        int cols = 6;
        int gap = dp(10);
        int rowH = dp(160);
        for (int start = 0; start < total; start += cols) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, rowH);
            if (start > 0) rLp.topMargin = gap;
            for (int c = 0; c < cols; c++) {
                int idx = start + c;
                LinearLayout.LayoutParams itemLp = new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
                if (c < cols - 1) itemLp.rightMargin = gap;
                if (idx < total) {
                    final HeadunitPrefs.AppEntry entry = mInstalledApps.get(idx);
                    View card = makeExtAppTile(entry, CARD_TINTS[idx % CARD_TINTS.length]);
                    row.addView(card, itemLp);
                } else {
                    row.addView(new View(this), itemLp);
                }
            }
            mExtAppsGrid.addView(row, rLp);
        }
    }

    private View makeExtAppTile(HeadunitPrefs.AppEntry entry, int tintColor) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER);
        card.setBackground(makeAppCardBg(tintColor));
        card.setClipToOutline(true);
        card.setOutlineProvider(roundOutline(8));
        card.setPadding(dp(10), dp(14), dp(10), dp(12));
        card.setOnClickListener(v -> {
            TouchBeep.play(this);
            launchExternalApp(entry);
        });

        ImageView iv = new ImageView(this);
        if (entry.icon != null) {
            iv.setImageDrawable(entry.icon);
        }
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        card.addView(iv, new LinearLayout.LayoutParams(dp(56), dp(56)));

        TextView tv = new TextView(this);
        tv.setText(entry.label);
        tv.setTextColor(getColor(R.color.text_primary));
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
        tv.setTypeface(mLightTf);
        tv.setSingleLine(true);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        tv.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams tLp = matchWrap();
        tLp.topMargin = dp(12);
        card.addView(tv, tLp);
        return card;
    }

    private View makeCcncAppCard(int vecRes, String label, HeadunitPrefs.AppEntry app, int tintColor, Runnable onClick) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setBackground(makeAppCardBg(tintColor));
        card.setClipToOutline(true);
        card.setOutlineProvider(roundOutline(8));
        card.setPadding(dp(12), dp(24), dp(12), dp(22));
        card.setOnClickListener(v -> onClick.run());

        card.addView(new View(this), new LinearLayout.LayoutParams(1, 0, 0.9f));

        ImageView iv = new ImageView(this);
        if (app != null && app.icon != null) {
            iv.setImageDrawable(app.icon);
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            card.addView(iv, new LinearLayout.LayoutParams(dp(58), dp(58)));
        } else {
            iv.setImageResource(vecRes);
            iv.setColorFilter(getColor(R.color.text_primary));
            card.addView(iv, new LinearLayout.LayoutParams(dp(48), dp(48)));
        }

        card.addView(new View(this), new LinearLayout.LayoutParams(1, 0, 1.1f));

        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextColor(getColor(R.color.text_primary));
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        tv.setGravity(Gravity.CENTER_HORIZONTAL);
        tv.setMaxLines(2);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        card.addView(tv, matchWrap());

        return card;
    }

    private void applyCarouselCardWidths(int viewportW) {
        int pad = dp(24);
        int gap = dp(10);
        int usable = Math.max(dp(400), viewportW - pad * 2);

        // Page 0: matched 1:1 to official Hyundai ccNC D-systemoverview_home_main.png
        // (Map ~49.5%, Media ~33.5%, Phone ~17%)
        mHomePageRow.setLayoutParams(new LinearLayout.LayoutParams(
                viewportW, ViewGroup.LayoutParams.MATCH_PARENT));
        int mapW = Math.round(usable * 0.495f);
        int medW = Math.round(usable * 0.335f);
        int phW = Math.max(dp(140), usable - mapW - medW - gap * 2);

        setCardLp(mHomePageRow.getChildAt(0), mapW, gap);
        setCardLp(mHomePageRow.getChildAt(1), medW, gap);
        setCardLp(mHomePageRow.getChildAt(2), phW, 0);

        // Resize left-aligned square album art inside home media card gracefully
        int artSize = Math.min(medW - dp(40), dp(224));
        if (mHomeArtView != null && artSize > dp(90)) {
            mHomeArtView.getLayoutParams().width = artSize;
            mHomeArtView.getLayoutParams().height = artSize;
            mHomeArtView.requestLayout();
        }

        // Each app page has exact viewportW width and 6 evenly-spaced cards (matches ref img 6 & 7)
        int appW = Math.max(dp(120), (usable - gap * 5) / 6);
        int pageCount = mAppCardsRow.getChildCount();
        for (int p = 0; p < pageCount; p++) {
            LinearLayout page = (LinearLayout) mAppCardsRow.getChildAt(p);
            page.setLayoutParams(new LinearLayout.LayoutParams(
                    viewportW, ViewGroup.LayoutParams.MATCH_PARENT));
            int count = page.getChildCount();
            for (int i = 0; i < count; i++) {
                setCardLp(page.getChildAt(i), appW, i == count - 1 ? 0 : gap);
            }
        }

        mTotalPages = 1 + pageCount;
        mCurPage = Math.min(mCurPage, Math.max(0, mTotalPages - 1));
        if (mCarousel != null) {
            mCarousel.post(() -> mCarousel.scrollTo(mCurPage * viewportW, 0));
        }
        updateCarouselIndicators(mCurPage * viewportW);
    }

    private void setCardLp(View child, int width, int rightMargin) {
        if (child == null) return;
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(width, ViewGroup.LayoutParams.MATCH_PARENT);
        lp.rightMargin = rightMargin;
        child.setLayoutParams(lp);
    }

    private void updateCarouselIndicators(int scrollX) {
        if (mPageDotsRow == null || mLastCarouselWidth <= 0) return;
        int page = Math.min(mTotalPages - 1, Math.max(0,
                Math.round(scrollX / (float) Math.max(1, mLastCarouselWidth))));

        // Show date in center header when scrolled onto App pages (ref img 6 & 7)
        if (mHomeDateView != null) {
            float alpha = Math.min(1f, Math.max(0f, scrollX / (float) (mLastCarouselWidth * 0.45f)));
            mHomeDateView.setAlpha(alpha);
        }

        mPageDotsRow.removeAllViews();
        for (int i = 0; i < mTotalPages; i++) {
            final int target = i;
            View bar = new View(this);
            boolean on = (i == page);
            bar.setBackground(roundRect(on ? 0xFFF2F5F7 : 0x44FFFFFF, dp(2), Color.TRANSPARENT, 0));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(on ? 24 : 18), dp(on ? 3 : 2));
            lp.leftMargin = dp(4);
            lp.rightMargin = dp(4);
            bar.setOnClickListener(v -> {
                if (mCarousel != null) mCarousel.snapToPage(target, true);
            });
            mPageDotsRow.addView(bar, lp);
        }
    }

    /**
     * Custom HorizontalScrollView that strictly snaps one full page per swipe or flick,
     * matching Hyundai/Kia ccNC home carousel behavior without skipping multiple pages.
     */
    private final class CcncPagerScrollView extends HorizontalScrollView {
        private VelocityTracker mTracker;
        private ObjectAnimator mSnapAnim;
        private float mDownX = 0f;
        private int mStartPage = 0;
        private boolean mTrackingDrag = false;

        CcncPagerScrollView(Context context) {
            super(context);
        }

        @Override
        public void fling(int velocityX) {
            // Suppress default free-scroll momentum so every gesture advances at most 1 page.
        }

        @Override
        public boolean onInterceptTouchEvent(MotionEvent ev) {
            if (ev.getActionMasked() == MotionEvent.ACTION_DOWN) {
                cancelSnap();
                mDownX = ev.getRawX();
                mStartPage = currentNearestPage();
                mTrackingDrag = true;
                resetTracker();
                mTracker.addMovement(ev);
            }
            return super.onInterceptTouchEvent(ev);
        }

        @Override
        public boolean onTouchEvent(MotionEvent ev) {
            if (mTracker == null) mTracker = VelocityTracker.obtain();
            mTracker.addMovement(ev);

            int action = ev.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN && !mTrackingDrag) {
                cancelSnap();
                mDownX = ev.getRawX();
                mStartPage = currentNearestPage();
                mTrackingDrag = true;
            }

            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                mTracker.computeCurrentVelocity(1000);
                float vx = mTracker.getXVelocity();
                float dx = ev.getRawX() - mDownX;
                int w = Math.max(1, getWidth());
                float flingThresh = 400f * getResources().getDisplayMetrics().density;

                int target = mStartPage;
                if (Math.abs(vx) > flingThresh) {
                    target += (vx < 0f) ? 1 : -1;
                } else if (Math.abs(dx) > w * 0.16f) {
                    target += (dx < 0f) ? 1 : -1;
                }

                recycleTracker();
                mTrackingDrag = false;
                snapToPage(target, true);
                return true;
            }
            return super.onTouchEvent(ev);
        }

        private int currentNearestPage() {
            int w = Math.max(1, getWidth());
            return Math.min(Math.max(0, mTotalPages - 1),
                    Math.max(0, Math.round(getScrollX() / (float) w)));
        }

        void snapToPage(int page, boolean animate) {
            cancelSnap();
            int w = getWidth();
            if (w <= 0) return;
            int clamped = Math.min(Math.max(0, mTotalPages - 1), Math.max(0, page));
            mCurPage = clamped;
            int targetX = clamped * w;
            if (!animate || Math.abs(getScrollX() - targetX) < 2) {
                scrollTo(targetX, 0);
                updateCarouselIndicators(targetX);
                return;
            }
            mSnapAnim = ObjectAnimator.ofInt(this, "scrollX", getScrollX(), targetX);
            mSnapAnim.setDuration(260L);
            mSnapAnim.setInterpolator(new DecelerateInterpolator(2.0f));
            mSnapAnim.start();
        }

        private void cancelSnap() {
            if (mSnapAnim != null) {
                mSnapAnim.cancel();
                mSnapAnim = null;
            }
        }

        private void resetTracker() {
            if (mTracker == null) mTracker = VelocityTracker.obtain();
            else mTracker.clear();
        }

        private void recycleTracker() {
            if (mTracker != null) {
                mTracker.recycle();
                mTracker = null;
            }
        }
    }

    private void loadInstalledAppsAsync() {
        mBg.execute(() -> {
            List<HeadunitPrefs.AppEntry> apps = HeadunitPrefs.loadLauncherApps(this);
            mMain.post(() -> {
                if (mDestroyed) return;
                mInstalledApps = apps;
                rebuildAppCards();
            });
        });
    }

    private void registerPackageReceiver() {
        if (mPackageReceiver != null) return;
        mPackageReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                loadInstalledAppsAsync();
            }
        };
        IntentFilter filter = new IntentFilter();
        filter.addAction(Intent.ACTION_PACKAGE_ADDED);
        filter.addAction(Intent.ACTION_PACKAGE_REMOVED);
        filter.addAction(Intent.ACTION_PACKAGE_REPLACED);
        filter.addAction(Intent.ACTION_PACKAGE_CHANGED);
        filter.addDataScheme("package");
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(mPackageReceiver, filter, Context.RECEIVER_EXPORTED);
        } else {
            registerReceiver(mPackageReceiver, filter);
        }
    }

    private void unregisterPackageReceiver() {
        if (mPackageReceiver == null) return;
        try {
            unregisterReceiver(mPackageReceiver);
        } catch (Throwable ignored) {}
        mPackageReceiver = null;
    }

    // =========================================================================
    // SCREEN 1: FULL MEDIA PLAYER
    // =========================================================================
    private View buildMediaScreen() {
        FrameLayout root = new FrameLayout(this);
        // Subtle ambient ccNC navy-slate -> muted dusty-rose wash (updated dynamically from album art)
        mMediaAmbientBg = new View(this);
        mMediaAmbientBg.setBackground(new GradientDrawable(
                GradientDrawable.Orientation.BL_TR,
                new int[]{0xFF101922, 0xFF19222C, 0xFF282430}));
        root.addView(mMediaAmbientBg, matchMatch());

        LinearLayout screen = new LinearLayout(this);
        screen.setOrientation(LinearLayout.VERTICAL);

        // --- TOP HEADER: [Q] 블루투스 오디오 [⇄]   |   재생 목록   라이브러리   |   12:00 AM ---
        FrameLayout header = new FrameLayout(this);
        header.setBackgroundColor(0x30101822);
        header.setPadding(dp(22), dp(8), dp(24), 0);

        LinearLayout hdrLeft = new LinearLayout(this);
        hdrLeft.setOrientation(LinearLayout.HORIZONTAL);
        hdrLeft.setGravity(Gravity.CENTER_VERTICAL);
        ImageView hdrSearch = new ImageView(this);
        hdrSearch.setImageResource(R.drawable.ic_ccnc_search);
        hdrSearch.setColorFilter(0xFF9EB0C0);
        hdrSearch.setOnClickListener(v -> {
            TouchBeep.play(this);
            openMapFromCard();
        });
        hdrLeft.addView(hdrSearch, new LinearLayout.LayoutParams(dp(18), dp(18)));

        mMediaHeaderSourceView = new TextView(this);
        mMediaHeaderSourceView.setText("블루투스 오디오");
        mMediaHeaderSourceView.setTextColor(0xFFDDE5EE);
        mMediaHeaderSourceView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 19.5f);
        mMediaHeaderSourceView.setTypeface(mLightTf);
        LinearLayout.LayoutParams hsLp = wrap();
        hsLp.leftMargin = dp(10);
        hdrLeft.addView(mMediaHeaderSourceView, hsLp);

        FrameLayout switchBtn = new FrameLayout(this);
        switchBtn.setBackground(roundRect(0x286D8094, dp(16), 0x22FFFFFF, 1));
        ImageView swIv = new ImageView(this);
        swIv.setImageResource(R.drawable.ic_ccnc_device_switch);
        swIv.setColorFilter(0xFFDCE4EC);
        switchBtn.addView(swIv, new FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER));
        switchBtn.setOnClickListener(v -> {
            TouchBeep.play(this);
            showScreen(SCR_SETTINGS);
            selectSettingsTab(SET_TAB_DEVICES);
        });
        LinearLayout.LayoutParams swLp = new LinearLayout.LayoutParams(dp(32), dp(32));
        swLp.leftMargin = dp(10);
        hdrLeft.addView(switchBtn, swLp);
        header.addView(hdrLeft, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.START | Gravity.CENTER_VERTICAL));

        // Center tabs: 재생 목록 | 라이브러리 with ccNC cyan bottom underline indicator
        LinearLayout hdrTabs = new LinearLayout(this);
        hdrTabs.setOrientation(LinearLayout.HORIZONTAL);
        hdrTabs.setGravity(Gravity.CENTER_HORIZONTAL | Gravity.BOTTOM);

        LinearLayout qWrap = new LinearLayout(this);
        qWrap.setOrientation(LinearLayout.VERTICAL);
        qWrap.setGravity(Gravity.CENTER_HORIZONTAL);
        mMediaTabQueue = new TextView(this);
        mMediaTabQueue.setText("재생 목록");
        mMediaTabQueue.setTextColor(0xFF32AFDC);
        mMediaTabQueue.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f);
        mMediaTabQueue.setTypeface(mLightTf);
        mMediaTabQueue.setPadding(dp(16), dp(6), dp(16), dp(10));
        mMediaTabQueueInd = new View(this);
        mMediaTabQueueInd.setBackgroundColor(0xFF32AFDC);
        qWrap.addView(mMediaTabQueue, wrap());
        qWrap.addView(mMediaTabQueueInd, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(2)));
        qWrap.setOnClickListener(v -> {
            TouchBeep.play(this);
            toggleMediaQueueDrawer(1);
        });
        hdrTabs.addView(qWrap, wrap());

        LinearLayout lWrap = new LinearLayout(this);
        lWrap.setOrientation(LinearLayout.VERTICAL);
        lWrap.setGravity(Gravity.CENTER_HORIZONTAL);
        mMediaTabLib = new TextView(this);
        mMediaTabLib.setText("라이브러리");
        mMediaTabLib.setTextColor(0xFF8C99A8);
        mMediaTabLib.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f);
        mMediaTabLib.setTypeface(mLightTf);
        mMediaTabLib.setPadding(dp(16), dp(6), dp(16), dp(10));
        mMediaTabLibInd = new View(this);
        mMediaTabLibInd.setBackgroundColor(0xFF32AFDC);
        mMediaTabLibInd.setVisibility(View.INVISIBLE);
        lWrap.addView(mMediaTabLib, wrap());
        lWrap.addView(mMediaTabLibInd, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(2)));
        lWrap.setOnClickListener(v -> {
            TouchBeep.play(this);
            toggleMediaQueueDrawer(2);
        });
        LinearLayout.LayoutParams mlLp = wrap();
        mlLp.leftMargin = dp(8);
        hdrTabs.addView(lWrap, mlLp);
        header.addView(hdrTabs, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER_HORIZONTAL | Gravity.BOTTOM));

        // Right clock
        TextView[] clk = makeClockViews(28, 13);
        mMediaClockTime = clk[0];
        mMediaClockAmPm = clk[1];
        LinearLayout clkRow = new LinearLayout(this);
        clkRow.setOrientation(LinearLayout.HORIZONTAL);
        clkRow.setGravity(Gravity.BOTTOM);
        clkRow.addView(clk[0], wrap());
        LinearLayout.LayoutParams apLp = wrap();
        apLp.leftMargin = dp(4);
        apLp.bottomMargin = dp(3);
        clkRow.addView(clk[1], apLp);
        header.addView(clkRow, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.END | Gravity.CENTER_VERTICAL));
        screen.addView(header, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(50)));

        // Thin top hairline under header matching reference
        View hdrLine = new View(this);
        hdrLine.setBackgroundColor(0x18FFFFFF);
        screen.addView(hdrLine, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));

        // --- BODY (1:1 geometric proportions matched to official D-media_bluetooth_audio.png) ---
        FrameLayout bodyStack = new FrameLayout(this);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.HORIZONTAL);
        body.setGravity(Gravity.CENTER_VERTICAL);
        body.setPadding(dp(34), dp(14), dp(50), dp(16));

        // LEFT COLUMN: wraps its vertical height tightly so top/bottom align with 316dp album art
        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);

        // ① Source selector row: ⌄ 블루투스 오디오
        LinearLayout srcRow = new LinearLayout(this);
        srcRow.setOrientation(LinearLayout.HORIZONTAL);
        srcRow.setGravity(Gravity.CENTER_VERTICAL);
        srcRow.setOnClickListener(v -> {
            TouchBeep.play(this);
            if (mMediaBridge != null) mMediaBridge.reconnectNow();
            Toast.makeText(this, "미디어 소스 재연결 시도 중...", Toast.LENGTH_SHORT).show();
        });
        ImageView chIv = new ImageView(this);
        chIv.setImageResource(R.drawable.ic_ccnc_chevron_down);
        chIv.setColorFilter(0xFFDCE4EC);
        srcRow.addView(chIv, new LinearLayout.LayoutParams(dp(18), dp(18)));
        mMediaSourceNameView = new TextView(this);
        mMediaSourceNameView.setText("블루투스 오디오");
        mMediaSourceNameView.setTextColor(0xFFCED8E2);
        mMediaSourceNameView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18.5f);
        mMediaSourceNameView.setTypeface(mLightTf);
        mMediaSourceNameView.setIncludeFontPadding(false);
        LinearLayout.LayoutParams snLp = wrap();
        snLp.leftMargin = dp(14);
        srcRow.addView(mMediaSourceNameView, snLp);
        left.addView(srcRow, matchWrap());

        // Phone Name
        mMediaPhoneNameView = new TextView(this);
        mMediaPhoneNameView.setText(firstBondedName());
        mMediaPhoneNameView.setTextColor(0xFFA0ACB8);
        mMediaPhoneNameView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17.5f);
        mMediaPhoneNameView.setTypeface(mLightTf);
        mMediaPhoneNameView.setIncludeFontPadding(false);
        mMediaPhoneNameView.setSingleLine(true);
        LinearLayout.LayoutParams pnLp = matchWrap();
        pnLp.topMargin = dp(12);
        pnLp.leftMargin = dp(32);
        left.addView(mMediaPhoneNameView, pnLp);

        // Title row + ⑥ track index (♪ 1/6)
        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams trwLp = matchWrap();
        trwLp.topMargin = dp(12);
        trwLp.leftMargin = dp(32);

        mTitleView = new TextView(this);
        mTitleView.setText("타이틀 정보 없음");
        mTitleView.setTextColor(0xFFE2E9F0);
        mTitleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 42f);
        mTitleView.setTypeface(mLightTf);
        mTitleView.setIncludeFontPadding(false);
        mTitleView.setMaxLines(1);
        mTitleView.setEllipsize(TextUtils.TruncateAt.END);
        titleRow.addView(mTitleView, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        LinearLayout qBadge = new LinearLayout(this);
        qBadge.setOrientation(LinearLayout.HORIZONTAL);
        qBadge.setGravity(Gravity.CENTER_VERTICAL);
        ImageView noteIv = new ImageView(this);
        noteIv.setImageResource(R.drawable.ic_ccnc_note);
        qBadge.addView(noteIv, new LinearLayout.LayoutParams(dp(18), dp(18)));
        mMediaQueueCountView = new TextView(this);
        mMediaQueueCountView.setText("");
        mMediaQueueCountView.setTextColor(0xFF98A5B2);
        mMediaQueueCountView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f);
        mMediaQueueCountView.setTypeface(mLightTf);
        mMediaQueueCountView.setFontFeatureSettings("tnum");
        LinearLayout.LayoutParams qcvLp = wrap();
        qcvLp.leftMargin = dp(5);
        qBadge.addView(mMediaQueueCountView, qcvLp);
        qBadge.setVisibility(View.GONE);
        mMediaQueueCountRow = qBadge;
        LinearLayout.LayoutParams qbLp = wrap();
        qbLp.leftMargin = dp(14);
        titleRow.addView(qBadge, qbLp);
        left.addView(titleRow, trwLp);

        // Artist
        mArtistView = new TextView(this);
        mArtistView.setText("아티스트 정보 없음");
        mArtistView.setTextColor(0xFFB0BCC8);
        mArtistView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 21f);
        mArtistView.setTypeface(mLightTf);
        mArtistView.setIncludeFontPadding(false);
        mArtistView.setMaxLines(1);
        mArtistView.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams arLp = matchWrap();
        arLp.topMargin = dp(10);
        arLp.leftMargin = dp(32);
        left.addView(mArtistView, arLp);

        // Album
        mAlbumView = new TextView(this);
        mAlbumView.setText("앨범 정보 없음");
        mAlbumView.setTextColor(0xFF748290);
        mAlbumView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17.5f);
        mAlbumView.setTypeface(mLightTf);
        mAlbumView.setIncludeFontPadding(false);
        mAlbumView.setMaxLines(1);
        mAlbumView.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams alLp = matchWrap();
        alLp.topMargin = dp(6);
        alLp.leftMargin = dp(32);
        left.addView(mAlbumView, alLp);

        // ② ③ ④ Large chunky ccNC playback controls + ⑦ queue list icon (NO dead vertical void)
        LinearLayout ctrlRow = new LinearLayout(this);
        ctrlRow.setOrientation(LinearLayout.HORIZONTAL);
        ctrlRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams crLp = matchWrap();
        crLp.topMargin = dp(26);
        crLp.leftMargin = dp(24);
        crLp.bottomMargin = dp(20);

        ImageButton prevBtn = makeFlatMediaIcon(R.drawable.ic_prev, 0xFFC2CCD6, 5);
        prevBtn.setOnClickListener(v -> {
            TouchBeep.play(this);
            markPendingTrackDir(-1);
            TrackAnim.pulseButton(v);
            mMediaBridge.previous();
        });
        ctrlRow.addView(prevBtn, new LinearLayout.LayoutParams(dp(60), dp(60)));

        mPlayPauseBtn = makeFlatMediaIcon(R.drawable.ic_play, 0xFFD0D9E2, 4);
        mPlayPauseBtn.setOnClickListener(v -> {
            TouchBeep.play(this);
            TrackAnim.pulseButton(v);
            mMediaBridge.playPause();
        });
        LinearLayout.LayoutParams ppLp = new LinearLayout.LayoutParams(dp(64), dp(64));
        ppLp.leftMargin = dp(26);
        ppLp.rightMargin = dp(26);
        ctrlRow.addView(mPlayPauseBtn, ppLp);

        ImageButton nextBtn = makeFlatMediaIcon(R.drawable.ic_next, 0xFFC2CCD6, 5);
        nextBtn.setOnClickListener(v -> {
            TouchBeep.play(this);
            markPendingTrackDir(1);
            TrackAnim.pulseButton(v);
            mMediaBridge.next();
        });
        ctrlRow.addView(nextBtn, new LinearLayout.LayoutParams(dp(60), dp(60)));

        ctrlRow.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));

        ImageButton qBtn = makeFlatMediaIcon(R.drawable.ic_ccnc_queue, 0xFFC2CCD6, 6);
        qBtn.setOnClickListener(v -> {
            TouchBeep.play(this);
            toggleMediaQueueDrawer(1);
        });
        ctrlRow.addView(qBtn, new LinearLayout.LayoutParams(dp(54), dp(54)));
        left.addView(ctrlRow, crLp);

        // ⑤ Champagne-gold progress bar + M:SS timestamps
        mProgressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        mProgressBar.setMax(1000);
        mProgressBar.setProgressDrawable(getDrawable(R.drawable.bg_ccnc_media_progress));
        LinearLayout.LayoutParams pbLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(4));
        pbLp.leftMargin = dp(32);
        left.addView(mProgressBar, pbLp);

        LinearLayout timeRow = new LinearLayout(this);
        timeRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams tmLp = matchWrap();
        tmLp.topMargin = dp(8);
        tmLp.leftMargin = dp(32);
        mPosView = new TextView(this);
        mPosView.setText("0:00");
        mPosView.setTextColor(0xFF98A5B2);
        mPosView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
        mPosView.setTypeface(mLightTf);
        mPosView.setFontFeatureSettings("tnum");
        mPosView.setIncludeFontPadding(false);
        timeRow.addView(mPosView, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        mDurView = new TextView(this);
        mDurView.setText("0:00");
        mDurView.setTextColor(0xFF84919F);
        mDurView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
        mDurView.setTypeface(mLightTf);
        mDurView.setFontFeatureSettings("tnum");
        mDurView.setIncludeFontPadding(false);
        timeRow.addView(mDurView, wrap());
        left.addView(timeRow, tmLp);

        body.addView(left, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        // RIGHT COLUMN: ⑧ Large rounded square album art matched 1:1 to D-media_bluetooth_audio.png (~316dp)
        mMediaArtFrame = new FrameLayout(this);
        FrameLayout artFrame = mMediaArtFrame;
        artFrame.setClipToOutline(true);
        artFrame.setOutlineProvider(roundOutline(12));
        artFrame.setBackground(roundRect(0xFF28323E, dp(12), 0x16FFFFFF, 1));

        mMediaArtPlaceholder = new CcncMediaPlaceholderView(this, dp(12));
        artFrame.addView(mMediaArtPlaceholder, matchMatch());

        mArtView = new ImageView(this);
        mArtView.setScaleType(ImageView.ScaleType.CENTER_CROP);
        mArtView.setVisibility(View.GONE);
        artFrame.addView(mArtView, matchMatch());

        int screenHDp = Math.round(getResources().getDisplayMetrics().heightPixels
                / getResources().getDisplayMetrics().density);
        int artDp = Math.max(240, Math.min(316, screenHDp - 164));
        LinearLayout.LayoutParams afLp = new LinearLayout.LayoutParams(dp(artDp), dp(artDp));
        afLp.leftMargin = dp(52);
        afLp.topMargin = dp(18);
        body.addView(artFrame, afLp);

        bodyStack.addView(body, matchMatch());

        // Hidden-by-default Queue / Library + Volume overlay sheet (preserves volume/codec/reconnect!)
        mMediaQueueDrawer = new LinearLayout(this);
        mMediaQueueDrawer.setOrientation(LinearLayout.VERTICAL);
        mMediaQueueDrawer.setBackground(roundRect(0xF2151E28, dp(10), 0x28FFFFFF, 1));
        mMediaQueueDrawer.setPadding(dp(20), dp(14), dp(20), dp(16));
        mMediaQueueDrawer.setVisibility(View.GONE);

        LinearLayout dHdr = new LinearLayout(this);
        dHdr.setOrientation(LinearLayout.HORIZONTAL);
        dHdr.setGravity(Gravity.CENTER_VERTICAL);
        mMediaDrawerTitle = new TextView(this);
        mMediaDrawerTitle.setText("재생 목록");
        mMediaDrawerTitle.setTextColor(0xFFF0F5FA);
        mMediaDrawerTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        mMediaDrawerTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        dHdr.addView(mMediaDrawerTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button recBtn = makeFlatBtn("재연결", getColor(R.color.bg_button), getColor(R.color.text_primary), 11.5f);
        recBtn.setOnClickListener(v -> mMediaBridge.reconnectNow());
        dHdr.addView(recBtn, wrap());

        Button clsBtn = makeFlatBtn("닫기", getColor(R.color.accent_soft), getColor(R.color.accent), 11.5f);
        clsBtn.setOnClickListener(v -> toggleMediaQueueDrawer(0));
        dHdr.addView(clsBtn, marginLeft(dp(8)));
        mMediaQueueDrawer.addView(dHdr, matchWrap());

        // Preserved status pills inside drawer
        LinearLayout dChips = new LinearLayout(this);
        dChips.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams dcLp = matchWrap();
        dcLp.topMargin = dp(10);
        mPlayStatePill = makePill("대기 중", getColor(R.color.accent_soft), getColor(R.color.stroke_subtle), getColor(R.color.accent));
        dChips.addView(mPlayStatePill, wrap());
        mMediaCodecPill = makePill("코덱 -", getColor(R.color.bg_card_alt), getColor(R.color.stroke_subtle), getColor(R.color.text_secondary));
        dChips.addView(mMediaCodecPill, marginLeft(dp(8)));
        mMediaConnPill = makePill("AVRCP", getColor(R.color.bg_card_alt), getColor(R.color.stroke_subtle), getColor(R.color.text_secondary));
        dChips.addView(mMediaConnPill, marginLeft(dp(8)));
        mArtStatusView = new TextView(this);
        mArtStatusView.setTextColor(getColor(R.color.text_muted));
        mArtStatusView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        mArtStatusView.setVisibility(View.GONE);
        dChips.addView(mArtStatusView, marginLeft(dp(10)));
        mMediaQueueDrawer.addView(dChips, dcLp);

        ScrollView qScroll = new ScrollView(this);
        mMediaQueueListBox = new LinearLayout(this);
        mMediaQueueListBox.setOrientation(LinearLayout.VERTICAL);
        qScroll.addView(mMediaQueueListBox);
        LinearLayout.LayoutParams qsLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        qsLp.topMargin = dp(10);
        mMediaQueueDrawer.addView(qScroll, qsLp);

        // Volume slider preserved at bottom of drawer
        LinearLayout volRow = new LinearLayout(this);
        volRow.setOrientation(LinearLayout.HORIZONTAL);
        volRow.setGravity(Gravity.CENTER_VERTICAL);
        volRow.setBackground(roundRect(getColor(R.color.bg_card_alt), dp(8), getColor(R.color.stroke_subtle), 1));
        volRow.setPadding(dp(14), dp(8), dp(14), dp(8));
        ImageView volIv = new ImageView(this);
        volIv.setImageResource(R.drawable.ic_volume);
        volRow.addView(volIv, new LinearLayout.LayoutParams(dp(18), dp(18)));
        mVolBar = new SeekBar(this);
        mVolBar.setMax(mAudioManager != null ? mAudioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC) : 15);
        mVolBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                if (fromUser && mAudioManager != null) {
                    mAudioManager.setStreamVolume(AudioManager.STREAM_MUSIC, progress, 0);
                }
                if (mVolPctView != null) {
                    int pct = sb.getMax() > 0 ? Math.round(progress * 100f / sb.getMax()) : 0;
                    mVolPctView.setText(pct + "%");
                }
            }
            @Override public void onStartTrackingTouch(SeekBar sb) {}
            @Override public void onStopTrackingTouch(SeekBar sb) {}
        });
        LinearLayout.LayoutParams vbLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        vbLp.leftMargin = dp(10);
        vbLp.rightMargin = dp(10);
        volRow.addView(mVolBar, vbLp);
        mVolPctView = new TextView(this);
        mVolPctView.setText("50%");
        mVolPctView.setTextColor(getColor(R.color.text_secondary));
        mVolPctView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        mVolPctView.setMinWidth(dp(34));
        mVolPctView.setGravity(Gravity.END);
        volRow.addView(mVolPctView, wrap());
        LinearLayout.LayoutParams vrLp = matchWrap();
        vrLp.topMargin = dp(10);
        mMediaQueueDrawer.addView(volRow, vrLp);

        FrameLayout.LayoutParams drLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        drLp.setMargins(dp(24), dp(12), dp(24), dp(12));
        bodyStack.addView(mMediaQueueDrawer, drLp);

        screen.addView(bodyStack, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        View[] mini = new View[3];
        screen.addView(buildCcncBottomBar(null, mini, false, 0xFF15202A),
                new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52)));
        mMediaMiniArt = (ImageView) mini[0];
        mMediaMiniTitle = (TextView) mini[1];
        mMediaMiniPlayBtn = (ImageButton) mini[2];

        root.addView(screen, matchMatch());
        return root;
    }

    private ImageButton makeFlatMediaIcon(int resId, int tint, int padDp) {
        ImageButton b = new ImageButton(this);
        b.setImageResource(resId);
        b.setColorFilter(tint);
        b.setScaleType(ImageView.ScaleType.FIT_CENTER);
        b.setBackgroundColor(Color.TRANSPARENT);
        int p = dp(padDp);
        b.setPadding(p, p, p, p);
        return b;
    }

    private void toggleMediaQueueDrawer(int mode) {
        if (mMediaQueueDrawer == null) return;
        if (mode == 0 || mMediaDrawerMode == mode) {
            mMediaDrawerMode = 0;
            mMediaQueueDrawer.setVisibility(View.GONE);
        } else {
            mMediaDrawerMode = mode;
            mMediaQueueDrawer.setVisibility(View.VISIBLE);
            mMediaDrawerTitle.setText(mode == 1 ? "재생 목록" : "라이브러리 · 볼륨");
            refreshVolumeBar();
            refreshMediaQueueList();
        }
        if (mMediaTabQueue != null) mMediaTabQueue.setTextColor(mMediaDrawerMode == 2 ? 0xFF8C99A8 : 0xFF32AFDC);
        if (mMediaTabLib != null) mMediaTabLib.setTextColor(mMediaDrawerMode == 2 ? 0xFF32AFDC : 0xFF8C99A8);
        if (mMediaTabQueueInd != null) mMediaTabQueueInd.setVisibility(mMediaDrawerMode == 2 ? View.INVISIBLE : View.VISIBLE);
        if (mMediaTabLibInd != null) mMediaTabLibInd.setVisibility(mMediaDrawerMode == 2 ? View.VISIBLE : View.INVISIBLE);
    }

    private void refreshMediaQueueList() {
        if (mMediaQueueListBox == null) return;
        mMediaQueueListBox.removeAllViews();
        if (mMediaDrawerMode == 2) {
            TextView info = new TextView(this);
            String src = mMediaBridge != null ? mMediaBridge.getActiveSourceLabel() : "AVRCP";
            info.setText("소스: " + src + "\n연결 기기: " + firstBondedName()
                    + "\n코덱: " + mActiveCodecLabel + "\n\n블루투스 AVRCP 기기에서는 앨범/아티스트 탐색을 제한적으로 지원합니다. 아래 슬라이더로 음량을 조절하거나 [재연결]을 눌러 세션을 갱신할 수 있습니다.");
            info.setTextColor(getColor(R.color.text_secondary));
            info.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            info.setLineSpacing(dp(4), 1f);
            info.setPadding(dp(4), dp(8), dp(4), dp(8));
            mMediaQueueListBox.addView(info, matchWrap());
            return;
        }
        List<android.media.session.MediaSession.QueueItem> queue =
                mMediaBridge != null ? mMediaBridge.getQueue() : java.util.Collections.emptyList();
        if (queue.isEmpty()) {
            TextView emp = new TextView(this);
            emp.setText("표시할 재생 목록 정보가 없습니다.\n(일부 블루투스 앱은 현재 곡 정보만 전송합니다)");
            emp.setTextColor(getColor(R.color.text_muted));
            emp.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            emp.setPadding(dp(4), dp(14), dp(4), dp(14));
            mMediaQueueListBox.addView(emp, matchWrap());
            return;
        }
        for (int i = 0; i < Math.min(40, queue.size()); i++) {
            final android.media.session.MediaSession.QueueItem qi = queue.get(i);
            String qt = (qi.getDescription() != null && qi.getDescription().getTitle() != null)
                    ? qi.getDescription().getTitle().toString() : ("트랙 " + (i + 1));
            String qs = (qi.getDescription() != null && qi.getDescription().getSubtitle() != null)
                    ? qi.getDescription().getSubtitle().toString() : "";
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(dp(8), dp(10), dp(8), dp(10));
            TextView t1 = new TextView(this);
            t1.setText((i + 1) + ".  " + qt);
            t1.setTextColor(0xFFEEF3F8);
            t1.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
            row.addView(t1, matchWrap());
            if (!qs.isEmpty()) {
                TextView t2 = new TextView(this);
                t2.setText(qs);
                t2.setTextColor(0xFF8E9BA8);
                t2.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
                row.addView(t2, matchWrap());
            }
            row.setOnClickListener(v -> {
                TouchBeep.play(this);
                if (mMediaBridge != null) mMediaBridge.skipToQueueItem(qi.getQueueId());
                toggleMediaQueueDrawer(0);
            });
            mMediaQueueListBox.addView(row, matchWrap());
            View sep = new View(this);
            sep.setBackgroundColor(0x18FFFFFF);
            mMediaQueueListBox.addView(sep, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));
        }
    }

    // =========================================================================
    // SCREEN 2: ccNC 3-COLUMN PHONE (Ref Images 4 & 5)
    // =========================================================================
    private View buildPhoneScreen() {
        LinearLayout screen = new LinearLayout(this);
        screen.setOrientation(LinearLayout.VERTICAL);
        screen.setBackgroundColor(0xFF000000);

        // Official ccNC D-phone_keypad_main.png item ①: circular device-switch icon next to 전화
        FrameLayout phoneSwitchBtn = new FrameLayout(this);
        phoneSwitchBtn.setBackground(roundRect(0xFF1E2630, dp(18), 0x22FFFFFF, 1));
        ImageView pswIv = new ImageView(this);
        pswIv.setImageResource(R.drawable.ic_ccnc_device_switch);
        pswIv.setColorFilter(0xFFDCE4EC);
        phoneSwitchBtn.addView(pswIv, new FrameLayout.LayoutParams(dp(30), dp(30), Gravity.CENTER));
        phoneSwitchBtn.setOnClickListener(v -> {
            TouchBeep.play(this);
            showScreen(SCR_SETTINGS);
            selectSettingsTab(SET_TAB_DEVICES);
        });
        phoneSwitchBtn.setLayoutParams(new LinearLayout.LayoutParams(dp(36), dp(36)));
        mPhoneDevPill = new TextView(this);
        mPhoneDevPill.setVisibility(View.GONE);

        TextView[] clk = makeClockViews(28, 13);
        mPhoneClockTime = clk[0];
        mPhoneClockAmPm = clk[1];
        screen.addView(buildSubHeader("전화", clk[0], clk[1], phoneSwitchBtn));

        // Middle Area: Left/Center Dynamic + Right Wireframe Phone Panel
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.HORIZONTAL);
        body.setPadding(dp(24), dp(8), dp(24), dp(14));

        FrameLayout centerStack = new FrameLayout(this);
        mPhoneRecentsPane = buildPhoneRecentsPane();
        mPhoneContactsPane = buildPhoneContactsPane();
        mPhoneKeypadPane = buildPhoneKeypadPane();
        centerStack.addView(mPhoneRecentsPane, matchMatch());
        centerStack.addView(mPhoneContactsPane, matchMatch());
        centerStack.addView(mPhoneKeypadPane, matchMatch());
        body.addView(centerStack, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.77f));

        // Right Phone Graphic Panel (exact match to official D-phone_keypad_main.png)
        LinearLayout rightPhone = new LinearLayout(this);
        rightPhone.setOrientation(LinearLayout.VERTICAL);
        rightPhone.setGravity(Gravity.CENTER);
        rightPhone.setPadding(dp(12), dp(8), dp(4), dp(8));
        CcncPhoneIllustrationView phoneArt = new CcncPhoneIllustrationView(this);
        rightPhone.addView(phoneArt, new LinearLayout.LayoutParams(dp(190), dp(232)));
        mPhoneRightDevName = new TextView(this);
        mPhoneRightDevName.setText("Phone Name");
        mPhoneRightDevName.setTextColor(0xFFE6EDF3);
        mPhoneRightDevName.setTextSize(TypedValue.COMPLEX_UNIT_SP, 21f);
        mPhoneRightDevName.setTypeface(mLightTf);
        mPhoneRightDevName.setGravity(Gravity.CENTER);
        mPhoneRightDevName.setMaxLines(1);
        mPhoneRightDevName.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams rnLp = matchWrap();
        rnLp.topMargin = dp(4);
        rightPhone.addView(mPhoneRightDevName, rnLp);
        body.addView(rightPhone, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.23f));

        screen.addView(body, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Center bottom 5-icon tab bar (통화기록 / 주소록 / 키패드 / 메시지 / 기기·통화) matching official item ⑥
        LinearLayout phoneTabs = new LinearLayout(this);
        phoneTabs.setOrientation(LinearLayout.HORIZONTAL);
        phoneTabs.setGravity(Gravity.CENTER);
        phoneTabs.setBackgroundColor(Color.TRANSPARENT);
        phoneTabs.setPadding(dp(4), dp(2), dp(4), dp(2));

        mPhoneNavRecents = makeBottomTabPill(R.drawable.ic_ccnc_recents, () -> selectPhoneTab(PHONE_TAB_RECENTS));
        mPhoneNavContacts = makeBottomTabPill(R.drawable.ic_ccnc_contacts, () -> selectPhoneTab(PHONE_TAB_CONTACTS));
        mPhoneNavKeypad = makeBottomTabPill(R.drawable.ic_ccnc_keypad, () -> selectPhoneTab(PHONE_TAB_KEYPAD));
        LinearLayout msgTab = makeBottomTabPill(R.drawable.ic_ccnc_call_mail, this::openMessagesApp);
        styleBottomTabPill(msgTab, false);
        LinearLayout assistTab = makeBottomTabPill(R.drawable.ic_ccnc_phone_assist, () -> {
            showScreen(SCR_SETTINGS);
            selectSettingsTab(SET_TAB_DEVICES);
        });
        styleBottomTabPill(assistTab, false);

        phoneTabs.addView(mPhoneNavRecents, wrap());
        phoneTabs.addView(mPhoneNavContacts, marginLeft(dp(42)));
        phoneTabs.addView(mPhoneNavKeypad, marginLeft(dp(42)));
        phoneTabs.addView(msgTab, marginLeft(dp(42)));
        phoneTabs.addView(assistTab, marginLeft(dp(42)));

        View[] mini = new View[3];
        screen.addView(buildCcncBottomBar(phoneTabs, mini, false, 0xFF0F161E),
                new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52)));
        mPhoneMiniArt = (ImageView) mini[0];
        mPhoneMiniTitle = (TextView) mini[1];
        mPhoneMiniPlayBtn = (ImageButton) mini[2];

        selectPhoneTab(PHONE_TAB_KEYPAD);
        return screen;
    }

    private StateListDrawable ccncKeyBg(int normalColor, int pressedColor) {
        StateListDrawable sld = new StateListDrawable();
        sld.addState(new int[]{android.R.attr.state_pressed}, new ColorDrawable(pressedColor));
        sld.addState(new int[]{}, new ColorDrawable(normalColor));
        return sld;
    }

    private View buildPhoneKeypadPane() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);

        // Left: ccNC Flat 3x4 Korean Keypad + 3 borderless Action Buttons separated by crisp 2dp black seams
        LinearLayout padWrap = new LinearLayout(this);
        padWrap.setOrientation(LinearLayout.VERTICAL);
        padWrap.setBackgroundColor(0xFF000000);

        String[][] keys = {
                {"1", "ㄱ ㅋ"}, {"2", "ㄴ"}, {"3", "ㄷ ㅌ"},
                {"4", "ㄹ"}, {"5", "ㅁ"}, {"6", "ㅂ ㅍ"},
                {"7", "ㅅ"}, {"8", "ㅇ"}, {"9", "ㅈ ㅊ"},
                {"*", ""}, {"0", "ㅎ +"}, {"#", ""}
        };
        GridLayout grid = new GridLayout(this);
        grid.setColumnCount(3);
        grid.setRowCount(4);
        grid.setBackgroundColor(0xFF000000);
        for (int idx = 0; idx < keys.length; idx++) {
            String[] k = keys[idx];
            int c = idx % 3;
            int r = idx / 3;
            LinearLayout cell = new LinearLayout(this);
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.setGravity(Gravity.CENTER);
            cell.setBackground(ccncKeyBg(0xFF15191F, 0xFF26303B));
            if ("*".equals(k[0])) {
                ImageView star = new ImageView(this);
                star.setImageResource(R.drawable.ic_ccnc_keypad_star);
                star.setScaleType(ImageView.ScaleType.FIT_CENTER);
                cell.addView(star, new LinearLayout.LayoutParams(dp(22), dp(22)));
            } else {
                TextView num = new TextView(this);
                num.setText(k[0]);
                num.setTextColor(0xFFE2E8EE);
                num.setTextSize(TypedValue.COMPLEX_UNIT_SP, "#".equals(k[0]) ? 32 : 35);
                num.setTypeface(mLightTf);
                num.setIncludeFontPadding(false);
                cell.addView(num, wrap());
                if (!k[1].isEmpty()) {
                    TextView sub = new TextView(this);
                    sub.setText(k[1]);
                    sub.setTextColor(0xFF757F8A);
                    sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
                    sub.setIncludeFontPadding(false);
                    LinearLayout.LayoutParams slp = wrap();
                    slp.topMargin = dp(1);
                    cell.addView(sub, slp);
                }
            }
            final String digit = k[0];
            cell.setOnClickListener(v -> {
                mDialBuf.append(digit);
                mDialNumberView.setText(mDialBuf.toString());
            });
            GridLayout.LayoutParams glp = new GridLayout.LayoutParams(
                    GridLayout.spec(r, 1f),
                    GridLayout.spec(c, 1f));
            glp.width = 0;
            glp.height = 0;
            glp.rightMargin = (c < 2) ? dp(2) : 0;
            glp.bottomMargin = (r < 3) ? dp(2) : 0;
            grid.addView(cell, glp);
        }
        padWrap.addView(grid, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Bottom keypad row: Solid Backspace | Solid 8-tooth Gear | Muted Emerald Call (ref items ④, ⑤)
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setBackgroundColor(0xFF000000);
        LinearLayout.LayoutParams actLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(54));
        actLp.topMargin = dp(2);
        actions.setLayoutParams(actLp);

        ImageButton backBtn = new ImageButton(this);
        backBtn.setImageResource(R.drawable.ic_ccnc_backspace_filled);
        backBtn.setScaleType(ImageView.ScaleType.FIT_CENTER);
        backBtn.setPadding(0, dp(10), 0, dp(10));
        backBtn.setColorFilter(0xFF4E5863);
        backBtn.setBackground(ccncKeyBg(0xFF0E1316, 0xFF1E2630));
        backBtn.setOnClickListener(v -> {
            if (mDialBuf.length() > 0) {
                mDialBuf.deleteCharAt(mDialBuf.length() - 1);
                mDialNumberView.setText(mDialBuf.toString());
            }
        });
        backBtn.setOnLongClickListener(v -> {
            mDialBuf.setLength(0);
            mDialNumberView.setText("");
            return true;
        });
        mDialBackBtn = backBtn;
        LinearLayout.LayoutParams bsLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        bsLp.rightMargin = dp(2);
        actions.addView(backBtn, bsLp);

        ImageButton roleBtn = new ImageButton(this);
        roleBtn.setImageResource(R.drawable.ic_ccnc_settings_filled);
        roleBtn.setScaleType(ImageView.ScaleType.FIT_CENTER);
        roleBtn.setPadding(0, dp(14), 0, dp(14));
        roleBtn.setBackground(ccncKeyBg(0xFF0E1316, 0xFF1E2630));
        roleBtn.setOnClickListener(v -> requestDialerRole());
        LinearLayout.LayoutParams rlLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        rlLp.rightMargin = dp(2);
        actions.addView(roleBtn, rlLp);

        ImageButton callBtn = new ImageButton(this);
        callBtn.setImageResource(R.drawable.ic_phone);
        callBtn.setScaleType(ImageView.ScaleType.FIT_CENTER);
        callBtn.setPadding(0, dp(12), 0, dp(12));
        callBtn.setColorFilter(0xFFF0F6F4);
        callBtn.setBackground(ccncKeyBg(0xFF176F57, 0xFF1F876B));
        callBtn.setOnClickListener(v -> placeHfpCall());
        actions.addView(callBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));

        padWrap.addView(actions);
        LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.40f);
        pLp.rightMargin = dp(24);
        row.addView(padWrap, pLp);

        // Middle: Number display + 자주 통화한 번호 + bottom Phone Name / BT / Battery strip (official item ③)
        LinearLayout mid = new LinearLayout(this);
        mid.setOrientation(LinearLayout.VERTICAL);
        mid.setPadding(dp(4), dp(6), dp(8), dp(2));

        mDialNumberView = new TextView(this);
        mDialNumberView.setHint("전화번호 입력");
        mDialNumberView.setHintTextColor(0xFF6B7580);
        mDialNumberView.setTextColor(getColor(R.color.text_primary));
        mDialNumberView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 29f);
        mDialNumberView.setTypeface(mLightTf);
        mDialNumberView.setFontFeatureSettings("tnum");
        mDialNumberView.setMaxLines(1);
        mDialNumberView.setEllipsize(TextUtils.TruncateAt.START);
        mDialNumberView.setPadding(dp(2), dp(6), dp(2), dp(14));
        mDialNumberView.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                if (mDialBackBtn != null) {
                    boolean hasText = s != null && s.length() > 0;
                    mDialBackBtn.setColorFilter(hasText ? 0xFFE6EDF3 : 0xFF4E5863);
                }
            }
        });
        mid.addView(mDialNumberView, matchWrap());

        View div = new View(this);
        div.setBackgroundColor(0x22FFFFFF);
        mid.addView(div, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1))));

        TextView lbl = new TextView(this);
        lbl.setText("자주 통화한 번호");
        lbl.setTextColor(0xFF8E99A5);
        lbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        lbl.setTypeface(mLightTf);
        LinearLayout.LayoutParams llp = matchWrap();
        llp.topMargin = dp(10);
        mid.addView(lbl, llp);

        ScrollView rsv = new ScrollView(this);
        rsv.setVerticalScrollBarEnabled(false);
        mKeypadRecentBox = new LinearLayout(this);
        mKeypadRecentBox.setOrientation(LinearLayout.VERTICAL);
        rsv.addView(mKeypadRecentBox);
        LinearLayout.LayoutParams rsvLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        rsvLp.topMargin = dp(4);
        rsvLp.bottomMargin = dp(10);
        mid.addView(rsv, rsvLp);

        // Official bottom strip: Phone Name (left) + BT signal & battery bars (right)
        LinearLayout footStrip = new LinearLayout(this);
        footStrip.setOrientation(LinearLayout.HORIZONTAL);
        footStrip.setGravity(Gravity.CENTER_VERTICAL);
        footStrip.setPadding(dp(2), dp(10), dp(2), dp(6));

        mPhoneBottomDevName = new TextView(this);
        mPhoneBottomDevName.setText("Phone Name");
        mPhoneBottomDevName.setTextColor(0xFF7B8692);
        mPhoneBottomDevName.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        mPhoneBottomDevName.setTypeface(mLightTf);
        mPhoneBottomDevName.setSingleLine(true);
        mPhoneBottomDevName.setEllipsize(TextUtils.TruncateAt.END);
        footStrip.addView(mPhoneBottomDevName, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        ImageView btSigIv = new ImageView(this);
        btSigIv.setImageResource(R.drawable.ic_ccnc_bt_signal);
        footStrip.addView(btSigIv, new LinearLayout.LayoutParams(dp(28), dp(18)));

        ImageView batIv = new ImageView(this);
        batIv.setImageResource(R.drawable.ic_ccnc_battery_bars);
        LinearLayout.LayoutParams batLp = new LinearLayout.LayoutParams(dp(26), dp(16));
        batLp.leftMargin = dp(12);
        footStrip.addView(batIv, batLp);

        mid.addView(footStrip, matchWrap());

        row.addView(mid, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.60f));
        return row;
    }

    private View buildPhoneRecentsPane() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundResource(R.drawable.bg_ccnc_card);
        box.setPadding(dp(16), dp(12), dp(16), dp(12));

        TextView title = new TextView(this);
        title.setText("최근 통화 (PBAP 주소록)");
        title.setTextColor(getColor(R.color.text_primary));
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        box.addView(title, matchWrap());

        ScrollView sv = new ScrollView(this);
        mFullRecentsBox = new LinearLayout(this);
        mFullRecentsBox.setOrientation(LinearLayout.VERTICAL);
        sv.addView(mFullRecentsBox);
        LinearLayout.LayoutParams svLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        svLp.topMargin = dp(8);
        box.addView(sv, svLp);
        return box;
    }

    private View buildPhoneContactsPane() {
        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.HORIZONTAL);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundResource(R.drawable.bg_ccnc_card);
        box.setPadding(dp(16), dp(10), dp(12), dp(10));

        LinearLayout hdr = new LinearLayout(this);
        hdr.setOrientation(LinearLayout.HORIZONTAL);
        hdr.setGravity(Gravity.CENTER_VERTICAL);
        mContactsHeader = new TextView(this);
        mContactsHeader.setText("전체 목록 (0)");
        mContactsHeader.setTextColor(getColor(R.color.text_primary));
        mContactsHeader.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        hdr.addView(mContactsHeader, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        mContactSearchInput = new EditText(this);
        mContactSearchInput.setHint("이름/번호 검색");
        mContactSearchInput.setHintTextColor(getColor(R.color.text_muted));
        mContactSearchInput.setTextColor(getColor(R.color.text_primary));
        mContactSearchInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        mContactSearchInput.setSingleLine(true);
        mContactSearchInput.setBackground(roundRect(getColor(R.color.bg_card_alt), dp(6), getColor(R.color.stroke_subtle), 1));
        mContactSearchInput.setPadding(dp(10), dp(5), dp(10), dp(5));
        mContactSearchInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) {
                renderContactsList(s != null ? s.toString() : "");
            }
        });
        hdr.addView(mContactSearchInput, new LinearLayout.LayoutParams(dp(180), dp(34)));
        box.addView(hdr, matchWrap());

        mContactsScroll = new ScrollView(this);
        mContactsListBox = new LinearLayout(this);
        mContactsListBox.setOrientation(LinearLayout.VERTICAL);
        mContactsScroll.addView(mContactsListBox);
        LinearLayout.LayoutParams svLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        svLp.topMargin = dp(8);
        box.addView(mContactsScroll, svLp);

        outer.addView(box, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));

        // Slim Hangul/Alpha index bar on right edge (ref img 5)
        LinearLayout alphaBar = new LinearLayout(this);
        alphaBar.setOrientation(LinearLayout.VERTICAL);
        alphaBar.setGravity(Gravity.CENTER_HORIZONTAL);
        alphaBar.setPadding(dp(4), dp(8), dp(4), dp(8));
        String[] letters = {"#", "ㄱ", "ㄴ", "ㄷ", "ㅁ", "ㅂ", "ㅅ", "ㅇ", "ㅈ", "ㅎ", "A", "M", "Z"};
        for (String l : letters) {
            TextView tv = new TextView(this);
            tv.setText(l);
            tv.setTextColor(getColor(R.color.text_muted));
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f);
            tv.setGravity(Gravity.CENTER);
            tv.setOnClickListener(v -> jumpContactTo(l));
            alphaBar.addView(tv, new LinearLayout.LayoutParams(dp(20), 0, 1f));
        }
        LinearLayout.LayoutParams abLp = new LinearLayout.LayoutParams(dp(26), ViewGroup.LayoutParams.MATCH_PARENT);
        abLp.leftMargin = dp(4);
        outer.addView(alphaBar, abLp);
        return outer;
    }

    private void selectPhoneTab(int tab) {
        mPhoneTab = tab;
        mPhoneRecentsPane.setVisibility(tab == PHONE_TAB_RECENTS ? View.VISIBLE : View.GONE);
        mPhoneContactsPane.setVisibility(tab == PHONE_TAB_CONTACTS ? View.VISIBLE : View.GONE);
        mPhoneKeypadPane.setVisibility(tab == PHONE_TAB_KEYPAD ? View.VISIBLE : View.GONE);

        styleBottomTabPill(mPhoneNavRecents, tab == PHONE_TAB_RECENTS);
        styleBottomTabPill(mPhoneNavContacts, tab == PHONE_TAB_CONTACTS);
        styleBottomTabPill(mPhoneNavKeypad, tab == PHONE_TAB_KEYPAD);
        refreshPhoneData();
    }

    // =========================================================================
    // SCREEN 3: ccNC LEFT-SIDEBAR DEVICE CONNECTION & SETTINGS (Ref Img 2 & 3)
    // =========================================================================
    private View buildSettingsScreen() {
        LinearLayout screen = new LinearLayout(this);
        screen.setOrientation(LinearLayout.VERTICAL);
        screen.setBackgroundColor(0xFF000000);

        TextView[] clk = makeClockViews(28, 13);
        mSetClockTime = clk[0];
        mSetClockAmPm = clk[1];
        View hdr = buildSubHeader("기기 연결", clk[0], clk[1], null);
        mSetHeaderTitle = hdr.findViewWithTag("sub_title");
        screen.addView(hdr);

        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.HORIZONTAL);
        body.setPadding(dp(0), dp(6), dp(14), dp(8));

        // Left Sidebar aligned flush with 306dp bottom-left dock pill (8 organized ccNC tabs, all visible without scroll)
        LinearLayout sidebar = new LinearLayout(this);
        sidebar.setOrientation(LinearLayout.VERTICAL);
        String[] navLabels = {"기기 연결", "내비게이션", "디스플레이", "사운드", "자동 연결", "블루투스 정보", "시스템 · 진단", "권한 진단"};
        for (int i = 0; i < navLabels.length; i++) {
            final int idx = i;
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(8), dp(14), dp(8));
            row.setOnClickListener(v -> {
                TouchBeep.play(this);
                selectSettingsTab(idx);
            });

            View bar = new View(this);
            bar.setBackgroundColor(0xFF32AFDC);
            row.addView(bar, new LinearLayout.LayoutParams(dp(4), dp(22)));

            TextView tv = new TextView(this);
            tv.setText(navLabels[i]);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18.5f);
            tv.setTypeface(mLightTf);
            LinearLayout.LayoutParams tLp = wrap();
            tLp.leftMargin = dp(24);
            row.addView(tv, tLp);

            mSetNavRows[i] = row;
            mSetNavBars[i] = bar;
            mSetNavTexts[i] = tv;
            sidebar.addView(row, matchWrap());
        }
        body.addView(sidebar, new LinearLayout.LayoutParams(dp(306), ViewGroup.LayoutParams.MATCH_PARENT));

        View sbDiv = new View(this);
        sbDiv.setBackgroundColor(0x22FFFFFF);
        LinearLayout.LayoutParams sbdLp = new LinearLayout.LayoutParams(dp(1), dp(336));
        sbdLp.topMargin = dp(8);
        body.addView(sbDiv, sbdLp);

        // Right Content Stack
        FrameLayout paneStack = new FrameLayout(this);
        mSetPanes[SET_TAB_DEVICES] = buildSetDevicesPane();
        mSetPanes[SET_TAB_NAV] = buildSetNavPane();
        mSetPanes[SET_TAB_DISPLAY] = buildSetDisplayPane();
        mSetPanes[SET_TAB_SOUND] = buildSetSoundPane();
        mSetPanes[SET_TAB_AUTO] = buildSetAutoPane();
        mSetPanes[SET_TAB_BT_INFO] = buildSetBtInfoPane();
        mSetPanes[SET_TAB_DIAG] = buildSetDiagPane();
        mSetPanes[SET_TAB_PERMS] = buildSetPermsPane();
        for (View p : mSetPanes) paneStack.addView(p, matchMatch());
        body.addView(paneStack, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));

        screen.addView(body, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Bottom dock center buttons (official ccNC items ② & ③ seated flush inside the dock gap!)
        mSetDevicesDockBtns = new LinearLayout(this);
        mSetDevicesDockBtns.setOrientation(LinearLayout.HORIZONTAL);
        mSetDevicesDockBtns.setGravity(Gravity.CENTER);

        Button dockAddBtn = makeBorderlessDockBtn("신규 추가");
        dockAddBtn.setOnClickListener(v -> {
            TouchBeep.play(this);
            showPairingDialog();
        });
        mSetDevicesDockBtns.addView(dockAddBtn, new LinearLayout.LayoutParams(dp(232), dp(46)));

        Button dockSysBtBtn = makeBorderlessDockBtn("시스템 BT 설정");
        dockSysBtBtn.setOnClickListener(v -> {
            TouchBeep.play(this);
            startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS));
        });
        LinearLayout.LayoutParams sbBtnLp = new LinearLayout.LayoutParams(dp(232), dp(46));
        sbBtnLp.leftMargin = dp(12);
        mSetDevicesDockBtns.addView(dockSysBtBtn, sbBtnLp);

        // Floating split ccNC dock matching D-settings_connection_connect.png & D-settings_main.png
        View[] mini = new View[3];
        screen.addView(buildCcncBottomBar(mSetDevicesDockBtns, mini, true, 0xFF0F171E),
                new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(56)));
        mSetMiniArt = (ImageView) mini[0];
        mSetMiniTitle = (TextView) mini[1];
        mSetMiniPlayBtn = (ImageButton) mini[2];

        selectSettingsTab(SET_TAB_DEVICES);
        return screen;
    }

    private View buildSetDevicesPane() {
        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.HORIZONTAL);

        // Pure numbered Bluetooth device list (matches official D-settings_connection_connect.png 1:1)
        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        left.setPadding(dp(28), dp(14), dp(24), dp(0));

        ScrollView sv = new ScrollView(this);
        mBondedListBox = new LinearLayout(this);
        mBondedListBox.setOrientation(LinearLayout.VERTICAL);
        sv.addView(mBondedListBox);
        left.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        outer.addView(left, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.67f));

        // Right hint + phone illustration positioned lower/closer (exact match to official screenshot)
        LinearLayout right = new LinearLayout(this);
        right.setOrientation(LinearLayout.VERTICAL);
        right.setGravity(Gravity.CENTER_HORIZONTAL | Gravity.BOTTOM);
        right.setPadding(dp(8), dp(26), dp(8), 0);
        TextView hint = new TextView(this);
        hint.setText("새로운 블루투스 기기를 등록하거나\n등록된 기기를 연결할 수 있습니다.");
        hint.setTextColor(0xFFB6C2CE);
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        hint.setTypeface(mLightTf);
        hint.setGravity(Gravity.CENTER);
        hint.setLineSpacing(dp(3), 1f);
        right.addView(hint, matchWrap());
        CcncPhoneIllustrationView ill = new CcncPhoneIllustrationView(this);
        LinearLayout.LayoutParams iLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(232));
        iLp.topMargin = dp(4);
        right.addView(ill, iLp);
        outer.addView(right, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.33f));

        return outer;
    }

    // Dedicated "블루투스 정보" tab matching official D-settings_connection_bluetooth.png 1:1
    private View buildSetBtInfoPane() {
        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.HORIZONTAL);

        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        left.setPadding(dp(34), dp(20), dp(28), dp(12));

        LinearLayout descRow = new LinearLayout(this);
        descRow.setOrientation(LinearLayout.HORIZONTAL);
        descRow.setGravity(Gravity.CENTER_VERTICAL);
        View dBar = new View(this);
        dBar.setBackgroundColor(0x889AA8B6);
        descRow.addView(dBar, new LinearLayout.LayoutParams(dp(1), dp(14)));
        TextView dTv = new TextView(this);
        dTv.setText("블루투스 기기를 등록할 때 표시되는 기기 이름을 변경합니다.");
        dTv.setTextColor(0xFF9AA8B6);
        dTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        dTv.setTypeface(mLightTf);
        LinearLayout.LayoutParams dtLp = wrap();
        dtLp.leftMargin = dp(10);
        descRow.addView(dTv, dtLp);
        left.addView(descRow, matchWrap());

        LinearLayout nameRow = new LinearLayout(this);
        nameRow.setOrientation(LinearLayout.HORIZONTAL);
        nameRow.setGravity(Gravity.CENTER_VERTICAL);
        nameRow.setPadding(dp(4), dp(24), dp(8), dp(24));
        nameRow.setOnClickListener(v -> {
            TouchBeep.play(this);
            showBtNameDialog(null);
        });

        TextView prefix = new TextView(this);
        prefix.setText("차량 이름: ");
        prefix.setTextColor(0xFFF0F5FA);
        prefix.setTextSize(TypedValue.COMPLEX_UNIT_SP, 21f);
        prefix.setTypeface(mLightTf);
        nameRow.addView(prefix, wrap());

        mLocalBtNameView = new TextView(this);
        mLocalBtNameView.setText(getLocalBtName());
        mLocalBtNameView.setTextColor(0xFF32AFDC);
        mLocalBtNameView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 21f);
        mLocalBtNameView.setTypeface(mLightTf);
        nameRow.addView(mLocalBtNameView, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView chev = new TextView(this);
        chev.setText("›");
        chev.setTextColor(0xFF9AA8B6);
        chev.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26f);
        nameRow.addView(chev, wrap());

        LinearLayout.LayoutParams nrLp = matchWrap();
        nrLp.topMargin = dp(14);
        left.addView(nameRow, nrLp);

        View line = new View(this);
        line.setBackgroundColor(0x1EFFFFFF);
        left.addView(line, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));

        outer.addView(left, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.67f));

        LinearLayout right = new LinearLayout(this);
        right.setGravity(Gravity.CENTER_HORIZONTAL | Gravity.BOTTOM);
        right.setPadding(dp(8), dp(26), dp(8), 0);
        CcncPhoneIllustrationView ill = new CcncPhoneIllustrationView(this);
        right.addView(ill, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(232)));
        outer.addView(right, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.33f));
        return outer;
    }

    private Button makeBorderlessDockBtn(String text) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextColor(0xFFEAF0F6);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f);
        b.setTypeface(mLightTf);
        b.setBackground(roundRect(0xFF181C21, dp(6), Color.TRANSPARENT, 0));
        b.setPadding(dp(12), 0, dp(12), 0);
        b.setMinimumHeight(0);
        b.setMinimumWidth(0);
        return b;
    }

    private View buildSetSoundPane() {
        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundColor(Color.BLACK);
        card.setPadding(dp(24), dp(12), dp(20), dp(16));

        // 1) A2DP Sink Audio Codec
        LinearLayout codecBox = new LinearLayout(this);
        codecBox.setOrientation(LinearLayout.VERTICAL);
        codecBox.setPadding(dp(18), dp(16), dp(18), dp(16));
        codecBox.setBackground(roundRect(getColor(R.color.bg_card), dp(8), Color.TRANSPARENT, 0));

        codecBox.addView(makeSectionTitle("오디오 코덱 모드 (A2DP Sink)"), matchWrap());
        mCodecStatusText = new TextView(this);
        mCodecStatusText.setText("확인 중...");
        mCodecStatusText.setTextColor(getColor(R.color.text_secondary));
        mCodecStatusText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        LinearLayout.LayoutParams csLp = matchWrap();
        csLp.topMargin = dp(6);
        codecBox.addView(mCodecStatusText, csLp);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52));
        rLp.topMargin = dp(14);

        mCodecAacBtn = makeFlatBtn("AAC (고음질)", getColor(R.color.accent_soft), getColor(R.color.text_primary), 15.5f);
        mCodecAacBtn.setOnClickListener(v -> switchCodecMode("aac"));
        row.addView(mCodecAacBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));

        mCodecSbcBtn = makeFlatBtn("SBC (저지연)", getColor(R.color.bg_button), getColor(R.color.text_primary), 15.5f);
        mCodecSbcBtn.setOnClickListener(v -> switchCodecMode("sbc"));
        LinearLayout.LayoutParams sbcLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        sbcLp.leftMargin = dp(12);
        row.addView(mCodecSbcBtn, sbcLp);
        codecBox.addView(row, rLp);

        TextView note = new TextView(this);
        note.setText("• 전환 시 Bluetooth가 약 5초간 재시작됩니다. 통화(HFP)는 mSBC 16kHz 광대역으로 동작합니다.");
        note.setTextColor(getColor(R.color.text_muted));
        note.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        LinearLayout.LayoutParams nLp = matchWrap();
        nLp.topMargin = dp(12);
        codecBox.addView(note, nLp);
        card.addView(codecBox, matchWrap());

        // 2) Touch Beep (moved cleanly into Sound tab)
        LinearLayout beepBox = new LinearLayout(this);
        beepBox.setOrientation(LinearLayout.VERTICAL);
        beepBox.setPadding(dp(18), dp(16), dp(18), dp(16));
        beepBox.setBackground(roundRect(getColor(R.color.bg_card), dp(8), Color.TRANSPARENT, 0));
        LinearLayout.LayoutParams brLp = matchWrap();
        brLp.topMargin = dp(12);

        LinearLayout beepHdr = new LinearLayout(this);
        beepHdr.setOrientation(LinearLayout.HORIZONTAL);
        beepHdr.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout bTexts = new LinearLayout(this);
        bTexts.setOrientation(LinearLayout.VERTICAL);
        TextView bT = new TextView(this);
        bT.setText("터치 효과음 (AVN 1280Hz 비프)");
        bT.setTextColor(getColor(R.color.text_primary));
        bT.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        bTexts.addView(bT, wrap());
        TextView bSub = new TextView(this);
        bSub.setText("시스템 터치음·무음 모드와 무관하게 앱 볼륨으로 재생");
        bSub.setTextColor(getColor(R.color.text_secondary));
        bSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        bTexts.addView(bSub, wrap());
        beepHdr.addView(bTexts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        mTouchBeepBtn = makeFlatBtn("효과음 ON", getColor(R.color.accent_soft), getColor(R.color.accent), 12.5f);
        mTouchBeepBtn.setOnClickListener(v -> {
            boolean next = !HeadunitPrefs.isTouchBeepEnabled(this);
            HeadunitPrefs.setTouchBeepEnabled(this, next);
            refreshMapSettingsLabels();
            if (next) TouchBeep.play(this);
        });
        beepHdr.addView(mTouchBeepBtn, wrap());
        beepBox.addView(beepHdr, matchWrap());

        LinearLayout beepVolRow = new LinearLayout(this);
        beepVolRow.setOrientation(LinearLayout.HORIZONTAL);
        beepVolRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams bvLp = matchWrap();
        bvLp.topMargin = dp(12);

        TextView bvLbl = new TextView(this);
        bvLbl.setText("볼륨");
        bvLbl.setTextColor(getColor(R.color.text_secondary));
        bvLbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        beepVolRow.addView(bvLbl, wrap());

        mTouchBeepSeekBar = new SeekBar(this);
        mTouchBeepSeekBar.setMax(20);
        int initBeepVol = HeadunitPrefs.getTouchBeepVolume(this);
        mTouchBeepSeekBar.setProgress(Math.round(initBeepVol / 5f));
        mTouchBeepSeekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                int pct = progress * 5;
                if (mTouchBeepPctView != null) mTouchBeepPctView.setText(pct + "%");
                if (fromUser) HeadunitPrefs.setTouchBeepVolume(MainActivity.this, pct);
            }
            @Override public void onStartTrackingTouch(SeekBar sb) {}
            @Override
            public void onStopTrackingTouch(SeekBar sb) {
                TouchBeep.playPreview(MainActivity.this, sb.getProgress() * 5);
            }
        });
        LinearLayout.LayoutParams bsbLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        bsbLp.leftMargin = dp(10);
        bsbLp.rightMargin = dp(8);
        beepVolRow.addView(mTouchBeepSeekBar, bsbLp);

        mTouchBeepPctView = new TextView(this);
        mTouchBeepPctView.setText(initBeepVol + "%");
        mTouchBeepPctView.setTextColor(getColor(R.color.accent));
        mTouchBeepPctView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        mTouchBeepPctView.setFontFeatureSettings("tnum");
        mTouchBeepPctView.setMinWidth(dp(42));
        mTouchBeepPctView.setGravity(Gravity.END);
        beepVolRow.addView(mTouchBeepPctView, wrap());

        Button testBeepBtn = makeFlatBtn("테스트", getColor(R.color.bg_button), getColor(R.color.text_primary), 12.5f);
        testBeepBtn.setOnClickListener(v -> TouchBeep.playPreview(this, HeadunitPrefs.getTouchBeepVolume(this)));
        beepVolRow.addView(testBeepBtn, marginLeft(dp(8)));

        beepBox.addView(beepVolRow, bvLp);
        card.addView(beepBox, brLp);

        sv.addView(card);
        return sv;
    }

    private View buildSetNavPane() {
        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundColor(Color.BLACK);
        card.setPadding(dp(24), dp(12), dp(20), dp(16));

        // 1) Prominent entry to full 5-tab ccNC Navigation Settings (CcncNavSettingsView)
        LinearLayout detailRow = new LinearLayout(this);
        detailRow.setOrientation(LinearLayout.HORIZONTAL);
        detailRow.setGravity(Gravity.CENTER_VERTICAL);
        detailRow.setPadding(dp(18), dp(15), dp(16), dp(15));
        detailRow.setBackground(roundRect(0xFF122833, dp(8), 0x4432AFDC, 1));
        detailRow.setOnClickListener(v -> {
            TouchBeep.play(this);
            Intent ni = new Intent(this, ExternalAppActivity.class);
            ni.putExtra(ExternalAppActivity.EXTRA_PKG, HeadunitPrefs.NAVER_MAP_PKG);
            ni.putExtra(ExternalAppActivity.EXTRA_LABEL, "네이버지도");
            ni.putExtra(ExternalAppActivity.EXTRA_OPEN_NAV_SETTINGS, true);
            ni.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            startActivity(ni);
        });
        LinearLayout dTexts = new LinearLayout(this);
        dTexts.setOrientation(LinearLayout.VERTICAL);
        TextView dTitle = new TextView(this);
        dTitle.setText("내비게이션 상세 설정 열기 (ccNC 5개 탭)");
        dTitle.setTextColor(0xFF45C0E6);
        dTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f);
        dTitle.setTypeface(mLightTf);
        dTexts.addView(dTitle, wrap());
        TextView dSub = new TextView(this);
        dSub.setText("표시 정보(속도·TBT·차선) · 경로 안내 · 경고 · 지도 화면 · 편의");
        dSub.setTextColor(0xFF9EB4C2);
        dSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        dTexts.addView(dSub, wrap());
        detailRow.addView(dTexts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView dChev = new TextView(this);
        dChev.setText("›");
        dChev.setTextColor(0xFF45C0E6);
        dChev.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26f);
        detailRow.addView(dChev, wrap());
        card.addView(detailRow, matchWrap());

        // 2) Map App & Safety-Driving defaults
        LinearLayout mapRow = new LinearLayout(this);
        mapRow.setOrientation(LinearLayout.HORIZONTAL);
        mapRow.setGravity(Gravity.CENTER_VERTICAL);
        mapRow.setPadding(dp(18), dp(14), dp(14), dp(14));
        mapRow.setBackground(roundRect(getColor(R.color.bg_card), dp(8), Color.TRANSPARENT, 0));
        LinearLayout.LayoutParams mrLp = matchWrap();
        mrLp.topMargin = dp(12);
        LinearLayout mTexts = new LinearLayout(this);
        mTexts.setOrientation(LinearLayout.VERTICAL);
        TextView mT = new TextView(this);
        mT.setText("지도 앱 · 안전운행 기본 모드");
        mT.setTextColor(getColor(R.color.text_primary));
        mT.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
        mTexts.addView(mT, wrap());
        mMapAppLabelView = new TextView(this);
        mMapAppLabelView.setTextColor(getColor(R.color.accent));
        mMapAppLabelView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        mTexts.addView(mMapAppLabelView, wrap());
        mapRow.addView(mTexts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        mNaverSafeDriveBtn = makeFlatBtn("안전운행 ON", getColor(R.color.accent_soft), getColor(R.color.accent), 12);
        mNaverSafeDriveBtn.setOnClickListener(v -> {
            HeadunitPrefs.setNaverSafeDriveEnabled(this, !HeadunitPrefs.isNaverSafeDriveEnabled(this));
            refreshMapSettingsLabels();
        });
        mapRow.addView(mNaverSafeDriveBtn, wrap());
        mHomeLiveNavBtn = makeFlatBtn("홈 라이브 ON", getColor(R.color.accent_soft), getColor(R.color.accent), 12);
        mHomeLiveNavBtn.setOnClickListener(v -> {
            boolean next = !HeadunitPrefs.isHomeLiveNaverEnabled(this);
            HeadunitPrefs.setHomeLiveNaverEnabled(this, next);
            refreshMapSettingsLabels();
            if (!next) {
                LiveDisplayBridge.stopDaemon();
                if (mNavTextureView != null) mNavTextureView.setAlpha(0f);
                mLiveMapReady = false;
                mLiveFadeStarted = false;
            } else {
                startOrUpdateLiveNavMap();
            }
        });
        mapRow.addView(mHomeLiveNavBtn, marginLeft(dp(8)));
        Button pickMapBtn = makeFlatBtn("앱 선택", getColor(R.color.bg_button), getColor(R.color.text_primary), 12.5f);
        pickMapBtn.setOnClickListener(v -> showMapAppPickerDialog());
        mapRow.addView(pickMapBtn, marginLeft(dp(8)));
        card.addView(mapRow, mrLp);

        // 3) Home Map Card Clean Mode + Fullscreen HUD + Naver Bar Bridge
        LinearLayout hmBox = new LinearLayout(this);
        hmBox.setOrientation(LinearLayout.VERTICAL);
        hmBox.setPadding(dp(18), dp(14), dp(14), dp(14));
        hmBox.setBackground(roundRect(getColor(R.color.bg_card), dp(8), Color.TRANSPARENT, 0));
        LinearLayout.LayoutParams hmLp = matchWrap();
        hmLp.topMargin = dp(12);

        TextView hmTitle = new TextView(this);
        hmTitle.setText("홈 지도 카드 표시 방식 (순수 지도)");
        hmTitle.setTextColor(getColor(R.color.text_primary));
        hmTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
        hmBox.addView(hmTitle, wrap());

        LinearLayout hmBtnRow = new LinearLayout(this);
        hmBtnRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams hmbLp = matchWrap();
        hmbLp.topMargin = dp(8);

        mHomeMapModeFullBtn = makeFlatBtn("기본 (전체 UI)", getColor(R.color.bg_button), getColor(R.color.text_secondary), 12f);
        mHomeMapModeFullBtn.setOnClickListener(v -> selectHomeMapCleanMode(HeadunitPrefs.HOME_MAP_MODE_FULL));
        hmBtnRow.addView(mHomeMapModeFullBtn, new LinearLayout.LayoutParams(0, dp(36), 1f));

        mHomeMapModeCropBtn = makeFlatBtn("A안 (가장자리 크롭)", getColor(R.color.accent_soft), getColor(R.color.accent), 12f);
        mHomeMapModeCropBtn.setOnClickListener(v -> selectHomeMapCleanMode(HeadunitPrefs.HOME_MAP_MODE_CROP));
        LinearLayout.LayoutParams hmcLp = new LinearLayout.LayoutParams(0, dp(36), 1f);
        hmcLp.leftMargin = dp(8);
        hmBtnRow.addView(mHomeMapModeCropBtn, hmcLp);

        mHomeMapModeXposedBtn = makeFlatBtn("C안 (LSPosed)", getColor(R.color.bg_button), getColor(R.color.text_secondary), 12f);
        mHomeMapModeXposedBtn.setOnClickListener(v -> selectHomeMapCleanMode(HeadunitPrefs.HOME_MAP_MODE_XPOSED));
        LinearLayout.LayoutParams hmxLp = new LinearLayout.LayoutParams(0, dp(36), 1f);
        hmxLp.leftMargin = dp(8);
        hmBtnRow.addView(mHomeMapModeXposedBtn, hmxLp);
        hmBox.addView(hmBtnRow, hmbLp);

        mHomeMapModeSubView = new TextView(this);
        mHomeMapModeSubView.setTextColor(getColor(R.color.text_muted));
        mHomeMapModeSubView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        mHomeMapModeSubView.setLineSpacing(dp(2), 1f);
        LinearLayout.LayoutParams hmsLp = matchWrap();
        hmsLp.topMargin = dp(6);
        hmBox.addView(mHomeMapModeSubView, hmsLp);

        View hudDiv = new View(this);
        hudDiv.setBackgroundColor(0x1EFFFFFF);
        LinearLayout.LayoutParams hdLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1));
        hdLp.topMargin = dp(10);
        hmBox.addView(hudDiv, hdLp);

        LinearLayout hudRow = new LinearLayout(this);
        hudRow.setOrientation(LinearLayout.HORIZONTAL);
        hudRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams hrLp = matchWrap();
        hrLp.topMargin = dp(10);
        LinearLayout hudTexts = new LinearLayout(this);
        hudTexts.setOrientation(LinearLayout.VERTICAL);
        TextView hudTitle = new TextView(this);
        hudTitle.setText("전체화면 ccNC HUD (LSPosed)");
        hudTitle.setTextColor(getColor(R.color.text_primary));
        hudTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        hudTexts.addView(hudTitle, wrap());
        mFullCcncHudSubView = new TextView(this);
        mFullCcncHudSubView.setTextColor(getColor(R.color.text_secondary));
        mFullCcncHudSubView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        hudTexts.addView(mFullCcncHudSubView, wrap());
        hudRow.addView(hudTexts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        mFullCcncHudBtn = makeFlatBtn("HUD ON", getColor(R.color.accent_soft), getColor(R.color.accent), 12f);
        mFullCcncHudBtn.setOnClickListener(v -> {
            if (!HeadunitPrefs.isXposedHookActive(this)) {
                Toast.makeText(this, "LSPosed에서 BT 헤드유닛 모듈(범위: 네이버지도)을 활성화해 주세요.", Toast.LENGTH_LONG).show();
                return;
            }
            boolean next = !HeadunitPrefs.isFullCcncHudEnabled(this);
            HeadunitPrefs.setFullCcncHudEnabled(this, next);
            refreshMapSettingsLabels();
        });
        hudRow.addView(mFullCcncHudBtn, wrap());
        hmBox.addView(hudRow, hrLp);

        LinearLayout brRow = new LinearLayout(this);
        brRow.setOrientation(LinearLayout.HORIZONTAL);
        brRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams brrLp = matchWrap();
        brrLp.topMargin = dp(10);
        LinearLayout brTexts = new LinearLayout(this);
        brTexts.setOrientation(LinearLayout.VERTICAL);
        TextView brT = new TextView(this);
        brT.setText("네이버지도 하단바 통합 (브릿지)");
        brT.setTextColor(getColor(R.color.text_primary));
        brT.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        brTexts.addView(brT, wrap());
        TextView brSub = new TextView(this);
        brSub.setText("원본 하단바를 숨기고 도로명·안내종료·메뉴를 ccNC 하단바에 통합");
        brSub.setTextColor(getColor(R.color.text_secondary));
        brSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        brTexts.addView(brSub, wrap());
        brRow.addView(brTexts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        mNmapBridgeBtn = makeFlatBtn("통합 ON", getColor(R.color.accent_soft), getColor(R.color.accent), 12f);
        mNmapBridgeBtn.setOnClickListener(v -> {
            if (!HeadunitPrefs.isNavBridgeServiceEnabled(this)) {
                Toast.makeText(this, "접근성 설정에서 'BT 헤드유닛 지도 브릿지'를 켜 주세요.", Toast.LENGTH_LONG).show();
                try {
                    startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
                } catch (Throwable ignored) {}
                return;
            }
            boolean next = !HeadunitPrefs.isNmapBarBridgeEnabled(this);
            HeadunitPrefs.setNmapBarBridgeEnabled(this, next);
            refreshMapSettingsLabels();
        });
        brRow.addView(mNmapBridgeBtn, wrap());
        hmBox.addView(brRow, brrLp);
        card.addView(hmBox, hmLp);

        // 3b) Map screen right-side Media display mode (OFF / Card / Split-screen)
        LinearLayout mmBox = new LinearLayout(this);
        mmBox.setOrientation(LinearLayout.VERTICAL);
        mmBox.setPadding(dp(18), dp(14), dp(18), dp(14));
        mmBox.setBackground(roundRect(getColor(R.color.bg_card), dp(8), Color.TRANSPARENT, 0));
        LinearLayout.LayoutParams mmLp = matchWrap();
        mmLp.topMargin = dp(12);

        TextView mmTitle = new TextView(this);
        mmTitle.setText("지도 화면 미디어 표시 방식");
        mmTitle.setTextColor(getColor(R.color.text_primary));
        mmTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
        mmBox.addView(mmTitle, wrap());

        LinearLayout mmBtnRow = new LinearLayout(this);
        mmBtnRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams mmbLp = matchWrap();
        mmbLp.topMargin = dp(8);

        mMapMediaOffBtn = makeFlatBtn("끄기", getColor(R.color.bg_button), getColor(R.color.text_secondary), 12f);
        mMapMediaOffBtn.setOnClickListener(v -> selectMapMediaMode(HeadunitPrefs.MAP_MEDIA_MODE_OFF));
        mmBtnRow.addView(mMapMediaOffBtn, new LinearLayout.LayoutParams(0, dp(36), 1f));

        mMapMediaCardBtn = makeFlatBtn("카드형 (오버레이)", getColor(R.color.accent_soft), getColor(R.color.accent), 12f);
        mMapMediaCardBtn.setOnClickListener(v -> selectMapMediaMode(HeadunitPrefs.MAP_MEDIA_MODE_CARD));
        LinearLayout.LayoutParams mmcLp = new LinearLayout.LayoutParams(0, dp(36), 1f);
        mmcLp.leftMargin = dp(8);
        mmBtnRow.addView(mMapMediaCardBtn, mmcLp);

        mMapMediaSplitBtn = makeFlatBtn("분할화면 (우측 고정)", getColor(R.color.bg_button), getColor(R.color.text_secondary), 12f);
        mMapMediaSplitBtn.setOnClickListener(v -> selectMapMediaMode(HeadunitPrefs.MAP_MEDIA_MODE_SPLIT));
        LinearLayout.LayoutParams mmsLp = new LinearLayout.LayoutParams(0, dp(36), 1f);
        mmsLp.leftMargin = dp(8);
        mmBtnRow.addView(mMapMediaSplitBtn, mmsLp);
        mmBox.addView(mmBtnRow, mmbLp);

        mMapMediaModeSubView = new TextView(this);
        mMapMediaModeSubView.setTextColor(getColor(R.color.text_muted));
        mMapMediaModeSubView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        mMapMediaModeSubView.setLineSpacing(dp(2), 1f);
        LinearLayout.LayoutParams mmsubLp = matchWrap();
        mmsubLp.topMargin = dp(6);
        mmBox.addView(mMapMediaModeSubView, mmsubLp);
        card.addView(mmBox, mmLp);

        // 4) BT Destination Receiver (S23+ companion app)
        LinearLayout destBox = new LinearLayout(this);
        destBox.setOrientation(LinearLayout.HORIZONTAL);
        destBox.setGravity(Gravity.CENTER_VERTICAL);
        destBox.setPadding(dp(18), dp(14), dp(14), dp(14));
        destBox.setBackground(roundRect(getColor(R.color.bg_card), dp(8), Color.TRANSPARENT, 0));
        LinearLayout.LayoutParams dsrLp = matchWrap();
        dsrLp.topMargin = dp(12);
        LinearLayout destTexts = new LinearLayout(this);
        destTexts.setOrientation(LinearLayout.VERTICAL);
        TextView destTitle = new TextView(this);
        destTitle.setText("BT 목적지 수신 (메인폰 연동)");
        destTitle.setTextColor(getColor(R.color.text_primary));
        destTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        destTexts.addView(destTitle, wrap());
        mDestRxSubView = new TextView(this);
        mDestRxSubView.setTextColor(getColor(R.color.text_secondary));
        mDestRxSubView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        destTexts.addView(mDestRxSubView, wrap());
        destBox.addView(destTexts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        mDestRxBtn = makeFlatBtn("수신 ON", getColor(R.color.accent_soft), getColor(R.color.accent), 12f);
        mDestRxBtn.setOnClickListener(v -> {
            boolean next = !HeadunitPrefs.isDestReceiverEnabled(this);
            HeadunitPrefs.setDestReceiverEnabled(this, next);
            AutoConnectService.notifyRefresh(this);
            refreshMapSettingsLabels();
        });
        destBox.addView(mDestRxBtn, wrap());
        mDestAutoStartBtn = makeFlatBtn("경로 제안", getColor(R.color.bg_button), getColor(R.color.text_secondary), 12f);
        mDestAutoStartBtn.setOnClickListener(v -> {
            boolean next = !HeadunitPrefs.isDestAutoStartEnabled(this);
            HeadunitPrefs.setDestAutoStartEnabled(this, next);
            refreshMapSettingsLabels();
        });
        LinearLayout.LayoutParams dasLp = wrap();
        dasLp.leftMargin = dp(6);
        destBox.addView(mDestAutoStartBtn, dasLp);
        card.addView(destBox, dsrLp);

        sv.addView(card);
        return sv;
    }

    private View buildSetAutoPane() {
        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundColor(Color.BLACK);
        card.setPadding(dp(24), dp(12), dp(20), dp(16));

        card.addView(makeSectionTitle("근처 기기 자동 연결"), matchWrap());

        // Top master control box matching 화면 · 지도 & 오디오 코덱 style
        LinearLayout ctrlBox = new LinearLayout(this);
        ctrlBox.setOrientation(LinearLayout.HORIZONTAL);
        ctrlBox.setGravity(Gravity.CENTER_VERTICAL);
        ctrlBox.setPadding(dp(16), dp(14), dp(14), dp(14));
        ctrlBox.setBackground(roundRect(getColor(R.color.bg_card_alt), dp(8), getColor(R.color.stroke_subtle), 1));
        LinearLayout.LayoutParams cbLp = matchWrap();
        cbLp.topMargin = dp(14);

        LinearLayout sTexts = new LinearLayout(this);
        sTexts.setOrientation(LinearLayout.VERTICAL);
        TextView sTitle = new TextView(this);
        sTitle.setText("자동 연결 상태");
        sTitle.setTextColor(getColor(R.color.text_primary));
        sTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        sTexts.addView(sTitle, wrap());

        mAutoConnStatusText = new TextView(this);
        mAutoConnStatusText.setText(AutoConnectService.getLastStatus());
        mAutoConnStatusText.setTextColor(getColor(R.color.accent));
        mAutoConnStatusText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        LinearLayout.LayoutParams acsLp = wrap();
        acsLp.topMargin = dp(3);
        sTexts.addView(mAutoConnStatusText, acsLp);
        ctrlBox.addView(sTexts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        mAutoConnToggleBtn = makeFlatBtn("자동 연결 ON", getColor(R.color.accent_soft), getColor(R.color.accent), 13);
        mAutoConnToggleBtn.setOnClickListener(v -> {
            AutoConnectService.setAutoEnabled(this, !AutoConnectService.isAutoEnabled(this));
            updateAutoConnUi();
        });
        ctrlBox.addView(mAutoConnToggleBtn, wrap());

        Button nowBtn = makeFlatBtn("지금 연결", getColor(R.color.bg_button), getColor(R.color.text_primary), 13);
        nowBtn.setOnClickListener(v -> {
            AutoConnectService.connectNow(this, null);
            Toast.makeText(this, "페어링된 기기에 연결 시도 중...", Toast.LENGTH_SHORT).show();
        });
        ctrlBox.addView(nowBtn, marginLeft(dp(8)));
        card.addView(ctrlBox, cbLp);

        // Per-device list section
        TextView devLbl = new TextView(this);
        devLbl.setText("기기별 자동 연결 대상 (터치하여 ON/OFF)");
        devLbl.setTextColor(getColor(R.color.text_muted));
        devLbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        LinearLayout.LayoutParams dlLp = matchWrap();
        dlLp.topMargin = dp(18);
        card.addView(devLbl, dlLp);

        mAutoMacListBox = new LinearLayout(this);
        mAutoMacListBox.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams listLp = matchWrap();
        listLp.topMargin = dp(8);
        card.addView(mAutoMacListBox, listLp);

        // Unified ccNC helper note (matches 오디오 코덱 tab)
        TextView note = new TextView(this);
        note.setText("• 페어링된 기기가 근처에서 감지되면 A2DP · AVRCP · HFP를 자동으로 연결합니다.\n• 코덱 전환 중에는 충돌 방지를 위해 자동 연결이 잠시 대기합니다.");
        note.setTextColor(getColor(R.color.text_muted));
        note.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        note.setLineSpacing(dp(4), 1f);
        LinearLayout.LayoutParams nLp = matchWrap();
        nLp.topMargin = dp(16);
        card.addView(note, nLp);

        sv.addView(card);
        return sv;
    }

    private View buildSetDisplayPane() {
        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundColor(Color.BLACK);
        card.setPadding(dp(24), dp(12), dp(20), dp(16));

        // 1) App DPI Control Card
        LinearLayout dpiBox = new LinearLayout(this);
        dpiBox.setOrientation(LinearLayout.VERTICAL);
        dpiBox.setPadding(dp(18), dp(14), dp(18), dp(14));
        dpiBox.setBackground(roundRect(getColor(R.color.bg_card), dp(8), Color.TRANSPARENT, 0));

        LinearLayout dpiHdr = new LinearLayout(this);
        dpiHdr.setOrientation(LinearLayout.HORIZONTAL);
        dpiHdr.setGravity(Gravity.CENTER_VERTICAL);
        TextView dpiTitle = new TextView(this);
        dpiTitle.setText("앱 DPI (화면 크기 조절)");
        dpiTitle.setTextColor(getColor(R.color.text_primary));
        dpiTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
        dpiHdr.addView(dpiTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        mDpiStatusView = new TextView(this);
        mDpiStatusView.setTextColor(getColor(R.color.accent));
        mDpiStatusView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        dpiHdr.addView(mDpiStatusView, wrap());
        dpiBox.addView(dpiHdr, matchWrap());

        mDraftDpi = HeadunitPrefs.getAppDpi(this);
        int effectiveInitial = mDraftDpi > 0 ? mDraftDpi : HeadunitPrefs.getSystemDpi();

        LinearLayout sliderRow = new LinearLayout(this);
        sliderRow.setOrientation(LinearLayout.HORIZONTAL);
        sliderRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams srLp = matchWrap();
        srLp.topMargin = dp(8);

        Button minusBtn = makeFlatBtn("-10", getColor(R.color.bg_button), getColor(R.color.text_primary), 12);
        minusBtn.setOnClickListener(v -> stepDraftDpi(-10));
        sliderRow.addView(minusBtn, wrap());

        mDpiSeekBar = new SeekBar(this);
        mDpiSeekBar.setMax((HeadunitPrefs.DPI_MAX - HeadunitPrefs.DPI_MIN) / 10);
        mDpiSeekBar.setProgress(dpiToProgress(effectiveInitial));
        mDpiSeekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                if (fromUser) {
                    mDraftDpi = HeadunitPrefs.DPI_MIN + progress * 10;
                    updateDpiLabel();
                }
            }
            @Override public void onStartTrackingTouch(SeekBar sb) {}
            @Override public void onStopTrackingTouch(SeekBar sb) {}
        });
        LinearLayout.LayoutParams sbLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        sbLp.leftMargin = dp(8);
        sbLp.rightMargin = dp(8);
        sliderRow.addView(mDpiSeekBar, sbLp);

        Button plusBtn = makeFlatBtn("+10", getColor(R.color.bg_button), getColor(R.color.text_primary), 12);
        plusBtn.setOnClickListener(v -> stepDraftDpi(10));
        sliderRow.addView(plusBtn, wrap());

        Button applyDpiBtn = makeFlatBtn("적용", getColor(R.color.accent_soft), getColor(R.color.accent), 12);
        applyDpiBtn.setOnClickListener(v -> applyAppDpi(mDraftDpi));
        sliderRow.addView(applyDpiBtn, marginLeft(dp(8)));
        dpiBox.addView(sliderRow, srLp);

        LinearLayout presetRow = new LinearLayout(this);
        presetRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams prLp = matchWrap();
        prLp.topMargin = dp(10);
        int[] presetVals = {320, 380, 0, 480, 560};
        String[] presetNames = {"320 (작게)", "380", "시스템 기본", "480", "560 (크게)"};
        for (int i = 0; i < presetVals.length; i++) {
            final int val = presetVals[i];
            Button pb = makeFlatBtn(presetNames[i], getColor(R.color.bg_button), getColor(R.color.text_secondary), 11);
            pb.setPadding(dp(6), dp(4), dp(6), dp(4));
            pb.setOnClickListener(v -> applyAppDpi(val));
            LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(0, dp(34), 1f);
            if (i > 0) pLp.leftMargin = dp(6);
            presetRow.addView(pb, pLp);
        }
        dpiBox.addView(presetRow, prLp);
        card.addView(dpiBox, matchWrap());

        // 2) Per-App DPI manager row
        LinearLayout perAppDpiRow = new LinearLayout(this);
        perAppDpiRow.setOrientation(LinearLayout.HORIZONTAL);
        perAppDpiRow.setGravity(Gravity.CENTER_VERTICAL);
        perAppDpiRow.setPadding(dp(18), dp(12), dp(14), dp(12));
        perAppDpiRow.setBackground(roundRect(getColor(R.color.bg_card), dp(8), Color.TRANSPARENT, 0));
        LinearLayout.LayoutParams padLp = matchWrap();
        padLp.topMargin = dp(12);
        LinearLayout padTexts = new LinearLayout(this);
        padTexts.setOrientation(LinearLayout.VERTICAL);
        TextView padT = new TextView(this);
        padT.setText("앱별 DPI 설정 (외부 앱 개별 조정)");
        padT.setTextColor(getColor(R.color.text_primary));
        padT.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
        padTexts.addView(padT, wrap());
        mPerAppDpiSummaryView = new TextView(this);
        mPerAppDpiSummaryView.setTextColor(getColor(R.color.accent));
        mPerAppDpiSummaryView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        padTexts.addView(mPerAppDpiSummaryView, wrap());
        perAppDpiRow.addView(padTexts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button managePerAppDpiBtn = makeFlatBtn("앱별 관리", getColor(R.color.bg_button), getColor(R.color.accent), 12.5f);
        managePerAppDpiBtn.setOnClickListener(v -> showPerAppDpiListDialog());
        perAppDpiRow.addView(managePerAppDpiBtn, wrap());
        card.addView(perAppDpiRow, padLp);

        // 3) External app persistent bottom dock card
        LinearLayout dockBox = new LinearLayout(this);
        dockBox.setOrientation(LinearLayout.VERTICAL);
        dockBox.setPadding(dp(18), dp(14), dp(14), dp(14));
        dockBox.setBackground(roundRect(getColor(R.color.bg_card), dp(8), Color.TRANSPARENT, 0));
        LinearLayout.LayoutParams dkLp = matchWrap();
        dkLp.topMargin = dp(12);

        LinearLayout dockHdr = new LinearLayout(this);
        dockHdr.setOrientation(LinearLayout.HORIZONTAL);
        dockHdr.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout dkTexts = new LinearLayout(this);
        dkTexts.setOrientation(LinearLayout.VERTICAL);
        TextView dkT = new TextView(this);
        dkT.setText("외부 앱 하단바 유지");
        dkT.setTextColor(getColor(R.color.text_primary));
        dkT.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
        dkTexts.addView(dkT, wrap());
        TextView dkSub = new TextView(this);
        dkSub.setText("다른 앱 실행 중에도 ccNC 하단 바 표시");
        dkSub.setTextColor(getColor(R.color.text_secondary));
        dkSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        dkTexts.addView(dkSub, wrap());
        dockHdr.addView(dkTexts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        mExternalDockBtn = makeFlatBtn("하단바 ON", getColor(R.color.accent_soft), getColor(R.color.accent), 12.5f);
        mExternalDockBtn.setOnClickListener(v -> {
            boolean next = !HeadunitPrefs.isExternalDockEnabled(this);
            if (next && !HeadunitPrefs.isDockNoOverlapEnabled(this) && !Settings.canDrawOverlays(this)) {
                Intent perm = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + getPackageName()));
                startActivity(perm);
                return;
            }
            HeadunitPrefs.setExternalDockEnabled(this, next);
            OverlayDockService.ensureRunning(this);
            refreshMapSettingsLabels();
        });
        dockHdr.addView(mExternalDockBtn, wrap());
        dockBox.addView(dockHdr, matchWrap());

        LinearLayout modeRow = new LinearLayout(this);
        modeRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams mdLp = matchWrap();
        mdLp.topMargin = dp(10);
        mDockNoOverlapBtn = makeFlatBtn("앱 안 가림 (하단 확보)", getColor(R.color.accent_soft), getColor(R.color.accent), 12.5f);
        mDockNoOverlapBtn.setOnClickListener(v -> {
            HeadunitPrefs.setDockNoOverlapEnabled(this, true);
            OverlayDockService.ensureRunning(this);
            refreshMapSettingsLabels();
        });
        modeRow.addView(mDockNoOverlapBtn, new LinearLayout.LayoutParams(0, dp(38), 1f));
        mDockOverlapBtn = makeFlatBtn("앱 위 겹침 (덮어쓰기)", getColor(R.color.bg_button), getColor(R.color.text_secondary), 12.5f);
        mDockOverlapBtn.setOnClickListener(v -> {
            if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "앱 위 겹침 모드에는 '다른 앱 위에 표시' 권한이 필요합니다.", Toast.LENGTH_SHORT).show();
                Intent perm = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + getPackageName()));
                startActivity(perm);
                return;
            }
            HeadunitPrefs.setDockNoOverlapEnabled(this, false);
            OverlayDockService.ensureRunning(this);
            refreshMapSettingsLabels();
        });
        LinearLayout.LayoutParams ovLp = new LinearLayout.LayoutParams(0, dp(38), 1f);
        ovLp.leftMargin = dp(8);
        modeRow.addView(mDockOverlapBtn, ovLp);
        dockBox.addView(modeRow, mdLp);

        mDockModeSubView = new TextView(this);
        mDockModeSubView.setTextColor(getColor(R.color.text_muted));
        mDockModeSubView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        LinearLayout.LayoutParams msLp = matchWrap();
        msLp.topMargin = dp(6);
        dockBox.addView(mDockModeSubView, msLp);
        card.addView(dockBox, dkLp);

        // 4) Driver Profile Name row
        LinearLayout drvRow = new LinearLayout(this);
        drvRow.setOrientation(LinearLayout.HORIZONTAL);
        drvRow.setGravity(Gravity.CENTER_VERTICAL);
        drvRow.setPadding(dp(18), dp(12), dp(14), dp(12));
        drvRow.setBackground(roundRect(getColor(R.color.bg_card), dp(8), Color.TRANSPARENT, 0));
        LinearLayout.LayoutParams drLp = matchWrap();
        drLp.topMargin = dp(12);
        LinearLayout dTexts = new LinearLayout(this);
        dTexts.setOrientation(LinearLayout.VERTICAL);
        TextView dT = new TextView(this);
        dT.setText("상단 프로필 이름");
        dT.setTextColor(getColor(R.color.text_primary));
        dT.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
        dTexts.addView(dT, wrap());
        mDriverNameLabelView = new TextView(this);
        mDriverNameLabelView.setTextColor(getColor(R.color.text_secondary));
        mDriverNameLabelView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        dTexts.addView(mDriverNameLabelView, wrap());
        drvRow.addView(dTexts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button editDrvBtn = makeFlatBtn("변경", getColor(R.color.bg_button), getColor(R.color.text_primary), 13);
        editDrvBtn.setOnClickListener(v -> showDriverNameDialog());
        drvRow.addView(editDrvBtn, wrap());
        card.addView(drvRow, drLp);

        // 5) Auto screen off when power & USB disconnect for 10s
        LinearLayout pwrOffRow = new LinearLayout(this);
        pwrOffRow.setOrientation(LinearLayout.HORIZONTAL);
        pwrOffRow.setGravity(Gravity.CENTER_VERTICAL);
        pwrOffRow.setPadding(dp(18), dp(12), dp(14), dp(12));
        pwrOffRow.setBackground(roundRect(getColor(R.color.bg_card), dp(8), Color.TRANSPARENT, 0));
        LinearLayout.LayoutParams poLp = matchWrap();
        poLp.topMargin = dp(12);
        LinearLayout poTexts = new LinearLayout(this);
        poTexts.setOrientation(LinearLayout.VERTICAL);
        TextView poT = new TextView(this);
        poT.setText("전원/USB 분리 시 화면 끄기 (10초)");
        poT.setTextColor(getColor(R.color.text_primary));
        poT.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
        poTexts.addView(poT, wrap());
        TextView poSub = new TextView(this);
        poSub.setText("충전·USB 연결이 모두 끊기고 10초 내 재연결되지 않으면 화면을 끕니다.");
        poSub.setTextColor(getColor(R.color.text_secondary));
        poSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        poTexts.addView(poSub, wrap());
        pwrOffRow.addView(poTexts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        mAutoScreenOffBtn = makeFlatBtn("자동 끄기 ON", getColor(R.color.accent_soft), getColor(R.color.accent), 12.5f);
        mAutoScreenOffBtn.setOnClickListener(v -> {
            TouchBeep.play(this);
            boolean next = !HeadunitPrefs.isAutoScreenOffEnabled(this);
            HeadunitPrefs.setAutoScreenOffEnabled(this, next);
            AutoConnectService.notifyRefresh(this);
            refreshMapSettingsLabels();
        });
        pwrOffRow.addView(mAutoScreenOffBtn, wrap());
        card.addView(pwrOffRow, poLp);

        // Media Track-Change Animation selector (with live animated mini album preview!)
        LinearLayout animCard = new LinearLayout(this);
        animCard.setOrientation(LinearLayout.VERTICAL);
        animCard.setPadding(dp(18), dp(14), dp(18), dp(14));
        animCard.setBackground(roundRect(getColor(R.color.bg_card), dp(8), Color.TRANSPARENT, 0));
        LinearLayout.LayoutParams acLp = matchWrap();
        acLp.topMargin = dp(12);

        LinearLayout animHead = new LinearLayout(this);
        animHead.setOrientation(LinearLayout.HORIZONTAL);
        animHead.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout animTitleCol = new LinearLayout(this);
        animTitleCol.setOrientation(LinearLayout.VERTICAL);
        TextView animTitle = new TextView(this);
        animTitle.setText("미디어 곡 전환 애니메이션");
        animTitle.setTextColor(getColor(R.color.text_primary));
        animTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
        animTitleCol.addView(animTitle, wrap());
        mTrackAnimSubView = new TextView(this);
        mTrackAnimSubView.setTextColor(getColor(R.color.text_secondary));
        mTrackAnimSubView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        LinearLayout.LayoutParams asLp = matchWrap();
        asLp.topMargin = dp(2);
        animTitleCol.addView(mTrackAnimSubView, asLp);
        animHead.addView(animTitleCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        mTrackAnimPreviewBox = new FrameLayout(this);
        mTrackAnimPreviewBox.setBackground(roundRect(0xFF28557A, dp(6), 0x44FFFFFF, 1));
        mTrackAnimPreviewBox.setOnClickListener(v -> previewTrackAnimStyle(HeadunitPrefs.getTrackAnimStyle(this)));
        mTrackAnimPreviewLabel = new TextView(this);
        mTrackAnimPreviewLabel.setText("♪ 1");
        mTrackAnimPreviewLabel.setTextColor(Color.WHITE);
        mTrackAnimPreviewLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        mTrackAnimPreviewLabel.setTypeface(Typeface.DEFAULT_BOLD);
        mTrackAnimPreviewLabel.setGravity(Gravity.CENTER);
        mTrackAnimPreviewBox.addView(mTrackAnimPreviewLabel, matchMatch());
        LinearLayout.LayoutParams pbLp = new LinearLayout.LayoutParams(dp(44), dp(44));
        pbLp.leftMargin = dp(12);
        animHead.addView(mTrackAnimPreviewBox, pbLp);
        animCard.addView(animHead, matchWrap());

        LinearLayout animBtnRow = new LinearLayout(this);
        animBtnRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams abrLp = matchWrap();
        abrLp.topMargin = dp(10);

        mAnimOffBtn = makeFlatBtn("끄기", getColor(R.color.bg_button), getColor(R.color.text_secondary), 12f);
        mAnimOffBtn.setOnClickListener(v -> selectTrackAnimStyle(HeadunitPrefs.TRACK_ANIM_OFF));
        animBtnRow.addView(mAnimOffBtn, new LinearLayout.LayoutParams(0, dp(36), 1f));

        mAnimFlipBtn = makeFlatBtn("3D 플립", getColor(R.color.accent_soft), getColor(R.color.accent), 12f);
        mAnimFlipBtn.setOnClickListener(v -> selectTrackAnimStyle(HeadunitPrefs.TRACK_ANIM_FLIP3D));
        LinearLayout.LayoutParams afLp = new LinearLayout.LayoutParams(0, dp(36), 1f);
        afLp.leftMargin = dp(6);
        animBtnRow.addView(mAnimFlipBtn, afLp);

        mAnimCarouselBtn = makeFlatBtn("와이드 스와이프", getColor(R.color.bg_button), getColor(R.color.text_secondary), 12f);
        mAnimCarouselBtn.setOnClickListener(v -> selectTrackAnimStyle(HeadunitPrefs.TRACK_ANIM_CAROUSEL));
        LinearLayout.LayoutParams acaLp = new LinearLayout.LayoutParams(0, dp(36), 1f);
        acaLp.leftMargin = dp(6);
        animBtnRow.addView(mAnimCarouselBtn, acaLp);

        mAnimDeckBtn = makeFlatBtn("카드 덱", getColor(R.color.bg_button), getColor(R.color.text_secondary), 12f);
        mAnimDeckBtn.setOnClickListener(v -> selectTrackAnimStyle(HeadunitPrefs.TRACK_ANIM_DECK));
        LinearLayout.LayoutParams adkLp = new LinearLayout.LayoutParams(0, dp(36), 1f);
        adkLp.leftMargin = dp(6);
        animBtnRow.addView(mAnimDeckBtn, adkLp);

        animCard.addView(animBtnRow, abrLp);
        card.addView(animCard, acLp);

        sv.addView(card);
        return sv;
    }

    private int dpiToProgress(int dpi) {
        int clamped = Math.max(HeadunitPrefs.DPI_MIN, Math.min(HeadunitPrefs.DPI_MAX, dpi));
        return Math.round((clamped - HeadunitPrefs.DPI_MIN) / 10f);
    }

    private void stepDraftDpi(int delta) {
        int base = mDraftDpi > 0 ? mDraftDpi : HeadunitPrefs.getSystemDpi();
        mDraftDpi = Math.max(HeadunitPrefs.DPI_MIN, Math.min(HeadunitPrefs.DPI_MAX, base + delta));
        if (mDpiSeekBar != null) mDpiSeekBar.setProgress(dpiToProgress(mDraftDpi));
        updateDpiLabel();
    }

    private void applyAppDpi(int dpi) {
        HeadunitPrefs.setAppDpi(this, dpi);
        OverlayDockService.reloadLayout(this);
        sReopenMapTab = true;
        Toast.makeText(this, dpi <= 0
                ? "시스템 기본 DPI (" + HeadunitPrefs.getSystemDpi() + ") 적용"
                : "앱 DPI " + dpi + " 적용", Toast.LENGTH_SHORT).show();
        recreate();
    }

    private void updateDpiLabel() {
        if (mDpiStatusView == null) return;
        int cur = HeadunitPrefs.getAppDpi(this);
        int sys = HeadunitPrefs.getSystemDpi();
        String curStr = cur <= 0 ? "기본(" + sys + ")" : String.valueOf(cur);
        String draftStr = mDraftDpi <= 0 ? "기본(" + sys + ")" : String.valueOf(mDraftDpi);
        if (cur == mDraftDpi) {
            mDpiStatusView.setText("적용 중: " + curStr + " dpi");
        } else {
            mDpiStatusView.setText("현재 " + curStr + " → 선택 " + draftStr + " dpi");
        }
    }

    private View buildSetDiagPane() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundColor(Color.BLACK);
        card.setPadding(dp(24), dp(10), dp(20), dp(12));

        // System quick actions (moved cleanly out of Map tab)
        LinearLayout sysRow = new LinearLayout(this);
        sysRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams qLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(36));
        qLp.bottomMargin = dp(8);
        mKeepScreenBtn = makeFlatBtn("화면 유지 ON", getColor(R.color.bg_button), getColor(R.color.text_primary), 11.5f);
        mKeepScreenBtn.setOnClickListener(v -> toggleKeepScreenOn());
        sysRow.addView(mKeepScreenBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));

        Button refAppsBtn = makeFlatBtn("앱 새로고침", getColor(R.color.bg_button), getColor(R.color.text_primary), 11.5f);
        refAppsBtn.setOnClickListener(v -> {
            loadInstalledAppsAsync();
            if (mMapCardView != null) mMapCardView.refreshNow();
            Toast.makeText(this, "앱 목록 · 지도 갱신됨", Toast.LENGTH_SHORT).show();
        });
        LinearLayout.LayoutParams raLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        raLp.leftMargin = dp(8);
        sysRow.addView(refAppsBtn, raLp);

        Button roleBtn = makeFlatBtn("기본 전화앱", getColor(R.color.bg_button), getColor(R.color.text_primary), 11.5f);
        roleBtn.setOnClickListener(v -> requestDialerRole());
        LinearLayout.LayoutParams rlLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        rlLp.leftMargin = dp(8);
        sysRow.addView(roleBtn, rlLp);

        Button homeRoleBtn = makeFlatBtn("기본 홈 런처", getColor(R.color.bg_button), getColor(R.color.text_primary), 11.5f);
        homeRoleBtn.setOnClickListener(v -> requestHomeRole());
        LinearLayout.LayoutParams hlLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        hlLp.leftMargin = dp(8);
        sysRow.addView(homeRoleBtn, hlLp);

        Button sysUiBtn = makeFlatBtn("SystemUI 재시작", getColor(R.color.bg_button), getColor(R.color.accent), 11.5f);
        sysUiBtn.setOnClickListener(v -> {
            TouchBeep.play(this);
            restartSystemUi();
        });
        LinearLayout.LayoutParams suLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.12f);
        suLp.leftMargin = dp(8);
        sysRow.addView(sysUiBtn, suLp);
        card.addView(sysRow, qLp);

        // GitHub Auto-Update section
        LinearLayout updBox = new LinearLayout(this);
        updBox.setOrientation(LinearLayout.VERTICAL);
        updBox.setBackground(roundRect(getColor(R.color.bg_card), dp(8), Color.TRANSPARENT, 0));
        updBox.setPadding(dp(12), dp(8), dp(12), dp(8));

        LinearLayout updHdr = new LinearLayout(this);
        updHdr.setOrientation(LinearLayout.HORIZONTAL);
        updHdr.setGravity(Gravity.CENTER_VERTICAL);
        TextView updTitle = new TextView(this);
        updTitle.setText("앱 업데이트 (GitHub)");
        updTitle.setTextColor(getColor(R.color.text_primary));
        updTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        updTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        updHdr.addView(updTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView updRepo = new TextView(this);
        updRepo.setText(HeadunitPrefs.getUpdateRepo(this));
        updRepo.setTextColor(getColor(R.color.text_muted));
        updRepo.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        updHdr.addView(updRepo, wrap());
        updBox.addView(updHdr, matchWrap());

        mUpdateStatusView = new TextView(this);
        mUpdateStatusView.setTextColor(getColor(R.color.text_secondary));
        mUpdateStatusView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        LinearLayout.LayoutParams usLp = matchWrap();
        usLp.topMargin = dp(2);
        updBox.addView(mUpdateStatusView, usLp);

        LinearLayout updBtnRow = new LinearLayout(this);
        updBtnRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams ubLp = matchWrap();
        ubLp.topMargin = dp(6);

        mUpdateCheckBtn = makeFlatBtn("업데이트 확인", getColor(R.color.bg_button), getColor(R.color.text_primary), 11.5f);
        mUpdateCheckBtn.setOnClickListener(v -> triggerUpdateCheck(true));
        updBtnRow.addView(mUpdateCheckBtn, new LinearLayout.LayoutParams(0, dp(32), 1f));

        mUpdateInstallBtn = makeFlatBtn("지금 업데이트", getColor(R.color.accent_soft), getColor(R.color.accent), 11.5f);
        mUpdateInstallBtn.setOnClickListener(v -> {
            AppUpdater.ReleaseInfo rel = AppUpdater.getCachedLatest();
            if (rel != null && rel.isNewer) {
                startAppUpdateInstall(rel);
            } else {
                triggerUpdateCheck(true);
            }
        });
        LinearLayout.LayoutParams uiLp = new LinearLayout.LayoutParams(0, dp(32), 1f);
        uiLp.leftMargin = dp(8);
        updBtnRow.addView(mUpdateInstallBtn, uiLp);

        mUpdateAutoCheckBtn = makeFlatBtn("자동 확인 ON", getColor(R.color.accent_soft), getColor(R.color.accent), 11.5f);
        mUpdateAutoCheckBtn.setOnClickListener(v -> {
            boolean next = !HeadunitPrefs.isAutoUpdateCheckEnabled(this);
            HeadunitPrefs.setAutoUpdateCheckEnabled(this, next);
            refreshUpdateUi();
        });
        LinearLayout.LayoutParams acLp = new LinearLayout.LayoutParams(0, dp(32), 1f);
        acLp.leftMargin = dp(8);
        updBtnRow.addView(mUpdateAutoCheckBtn, acLp);

        mUpdateAutoInstallBtn = makeFlatBtn("자동 설치 OFF", getColor(R.color.bg_button), getColor(R.color.text_secondary), 11.5f);
        mUpdateAutoInstallBtn.setOnClickListener(v -> {
            boolean next = !HeadunitPrefs.isAutoUpdateInstallEnabled(this);
            HeadunitPrefs.setAutoUpdateInstallEnabled(this, next);
            refreshUpdateUi();
        });
        LinearLayout.LayoutParams aiLp = new LinearLayout.LayoutParams(0, dp(32), 1f);
        aiLp.leftMargin = dp(8);
        updBtnRow.addView(mUpdateAutoInstallBtn, aiLp);

        updBox.addView(updBtnRow, ubLp);
        LinearLayout.LayoutParams boxLp = matchWrap();
        boxLp.bottomMargin = dp(8);
        card.addView(updBox, boxLp);

        // Quick shortcut strip to dedicated Permission Diagnostics page
        mDiagPermStrip = new LinearLayout(this);
        mDiagPermStrip.setOrientation(LinearLayout.HORIZONTAL);
        mDiagPermStrip.setGravity(Gravity.CENTER_VERTICAL);
        mDiagPermStrip.setBackground(roundRect(0xFF0E241C, dp(8), 0xFF1E8F61, dp(1)));
        mDiagPermStrip.setPadding(dp(12), dp(7), dp(10), dp(7));
        mDiagPermStrip.setOnClickListener(v -> {
            TouchBeep.play(this);
            selectSettingsTab(SET_TAB_PERMS);
        });

        mDiagPermDot = new View(this);
        mDiagPermDot.setBackground(roundRect(0xFF26C485, dp(5), Color.TRANSPARENT, 0));
        LinearLayout.LayoutParams dpLp = new LinearLayout.LayoutParams(dp(9), dp(9));
        dpLp.rightMargin = dp(10);
        mDiagPermStrip.addView(mDiagPermDot, dpLp);

        mDiagPermSummaryText = new TextView(this);
        mDiagPermSummaryText.setText("권한 진단 불러오는 중...");
        mDiagPermSummaryText.setTextColor(0xFF69E2AF);
        mDiagPermSummaryText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        mDiagPermSummaryText.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        mDiagPermStrip.addView(mDiagPermSummaryText, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button openPermsBtn = makeFlatBtn("권한 진단 열기  ›", getColor(R.color.bg_button), getColor(R.color.text_primary), 11.5f);
        openPermsBtn.setPadding(dp(12), 0, dp(12), 0);
        openPermsBtn.setOnClickListener(v -> {
            TouchBeep.play(this);
            selectSettingsTab(SET_TAB_PERMS);
        });
        mDiagPermStrip.addView(openPermsBtn, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(28)));

        LinearLayout.LayoutParams stripLp = matchWrap();
        stripLp.bottomMargin = dp(10);
        card.addView(mDiagPermStrip, stripLp);

        // Module · Bluetooth diagnostics header + monospace log
        LinearLayout hdr = new LinearLayout(this);
        hdr.setOrientation(LinearLayout.HORIZONTAL);
        hdr.setGravity(Gravity.CENTER_VERTICAL);
        hdr.addView(makeSectionTitle("모듈 · Bluetooth 진단"), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button refBtn = makeFlatBtn("새로고침", getColor(R.color.bg_button), getColor(R.color.text_primary), 12);
        refBtn.setOnClickListener(v -> refreshSettingsData(false));
        hdr.addView(refBtn, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(32)));
        Button rootBtn = makeFlatBtn("루트 덤프", getColor(R.color.bg_button), getColor(R.color.text_primary), 12);
        rootBtn.setOnClickListener(v -> refreshSettingsData(true));
        LinearLayout.LayoutParams rbLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(32));
        rbLp.leftMargin = dp(8);
        hdr.addView(rootBtn, rbLp);
        card.addView(hdr, matchWrap());

        ScrollView sv = new ScrollView(this);
        mDiagText = new TextView(this);
        mDiagText.setText("불러오는 중...");
        mDiagText.setTextColor(getColor(R.color.text_secondary));
        mDiagText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        mDiagText.setTypeface(Typeface.MONOSPACE);
        sv.addView(mDiagText);
        LinearLayout.LayoutParams svLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        svLp.topMargin = dp(8);
        card.addView(sv, svLp);
        return card;
    }

    // =========================================================================
    // DEDICATED PAGE: PERMISSION DIAGNOSTICS (2-Column ccNC Touch Grid)
    // =========================================================================
    private View buildSetPermsPane() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.BLACK);
        root.setPadding(dp(22), dp(8), dp(18), dp(10));

        // 1. Hero status banner with big car-friendly action buttons
        mPermHeroCard = new LinearLayout(this);
        mPermHeroCard.setOrientation(LinearLayout.HORIZONTAL);
        mPermHeroCard.setGravity(Gravity.CENTER_VERTICAL);
        mPermHeroCard.setBackground(roundRect(0xFF0E241C, dp(10), 0xFF1E8F61, dp(1)));
        mPermHeroCard.setPadding(dp(14), dp(10), dp(12), dp(10));

        mPermHeroBadge = new TextView(this);
        mPermHeroBadge.setText("✓");
        mPermHeroBadge.setTextColor(0xFFFFFFFF);
        mPermHeroBadge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f);
        mPermHeroBadge.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        mPermHeroBadge.setGravity(Gravity.CENTER);
        mPermHeroBadge.setBackground(roundRect(0xFF1D9E68, dp(20), Color.TRANSPARENT, 0));
        LinearLayout.LayoutParams hbLp = new LinearLayout.LayoutParams(dp(40), dp(40));
        hbLp.rightMargin = dp(12);
        mPermHeroCard.addView(mPermHeroBadge, hbLp);

        LinearLayout heroTexts = new LinearLayout(this);
        heroTexts.setOrientation(LinearLayout.VERTICAL);
        mPermHeroTitle = new TextView(this);
        mPermHeroTitle.setText("권한 진단 중...");
        mPermHeroTitle.setTextColor(0xFF7CE8B9);
        mPermHeroTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
        mPermHeroTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        heroTexts.addView(mPermHeroTitle, matchWrap());

        mPermHeroSub = new TextView(this);
        mPermHeroSub.setText("");
        mPermHeroSub.setTextColor(0xFFBFCBD6);
        mPermHeroSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        mPermHeroSub.setSingleLine(true);
        mPermHeroSub.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams hsLp = matchWrap();
        hsLp.topMargin = dp(2);
        heroTexts.addView(mPermHeroSub, hsLp);
        mPermHeroCard.addView(heroTexts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        mPermHeroFixBtn = makeFlatBtn("누락 해결", 0xFFDCA24A, 0xFF121212, 12f);
        mPermHeroFixBtn.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        mPermHeroFixBtn.setPadding(dp(14), 0, dp(14), 0);
        mPermHeroFixBtn.setOnClickListener(v -> {
            TouchBeep.play(this);
            PermissionDiag.Report rep = mLastPermReport != null
                    ? mLastPermReport : PermissionDiag.evaluate(this, mDiagRootAvailable);
            if (!rep.missingRuntimePerms.isEmpty()) {
                requestPermissions(rep.missingRuntimePerms.toArray(new String[0]), REQ_PERMS);
            } else {
                PermissionDiag.CheckItem next = rep.firstMissingNonRuntimeCore();
                if (next != null) {
                    PermissionDiag.openFix(this, next, REQ_PERMS,
                            this::requestDialerRole, this::requestHomeRole);
                } else {
                    Toast.makeText(this, "모든 필수 권한이 허용되어 있습니다.", Toast.LENGTH_SHORT).show();
                }
            }
        });
        LinearLayout.LayoutParams fxLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(36));
        fxLp.leftMargin = dp(10);
        mPermHeroCard.addView(mPermHeroFixBtn, fxLp);

        Button appInfoBtn = makeFlatBtn("앱 정보", getColor(R.color.bg_button), getColor(R.color.text_primary), 12f);
        appInfoBtn.setPadding(dp(14), 0, dp(14), 0);
        appInfoBtn.setOnClickListener(v -> {
            TouchBeep.play(this);
            PermissionDiag.openAppDetailsSettings(this);
        });
        LinearLayout.LayoutParams aiLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(36));
        aiLp.leftMargin = dp(8);
        mPermHeroCard.addView(appInfoBtn, aiLp);

        Button recheckBtn = makeFlatBtn("다시 진단", getColor(R.color.accent_soft), getColor(R.color.accent), 12f);
        recheckBtn.setPadding(dp(14), 0, dp(14), 0);
        recheckBtn.setOnClickListener(v -> {
            TouchBeep.play(this);
            refreshPermissionDiag(true);
            Toast.makeText(this, "권한 상태를 다시 점검했습니다.", Toast.LENGTH_SHORT).show();
        });
        LinearLayout.LayoutParams rcLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(36));
        rcLp.leftMargin = dp(8);
        mPermHeroCard.addView(recheckBtn, rcLp);

        LinearLayout.LayoutParams heroLp = matchWrap();
        heroLp.bottomMargin = dp(10);
        root.addView(mPermHeroCard, heroLp);

        // 2. Category filter pill row (big touch targets)
        LinearLayout filterRow = new LinearLayout(this);
        filterRow.setOrientation(LinearLayout.HORIZONTAL);
        filterRow.setGravity(Gravity.CENTER_VERTICAL);
        String[] filterLabels = {"전체", "누락만", "특수 · 역할", "런타임", "권장 · 선택"};
        for (int i = 0; i < filterLabels.length; i++) {
            final int fIdx = i;
            Button fb = makeFlatBtn(filterLabels[i], getColor(R.color.bg_button), getColor(R.color.text_secondary), 12f);
            fb.setPadding(dp(14), 0, dp(14), 0);
            fb.setOnClickListener(v -> {
                TouchBeep.play(this);
                mPermFilter = fIdx;
                refreshPermissionDiag(false);
            });
            mPermFilterBtns[i] = fb;
            LinearLayout.LayoutParams fbLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(32));
            if (i > 0) fbLp.leftMargin = dp(8);
            filterRow.addView(fb, fbLp);
        }

        filterRow.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
        TextView hint = new TextView(this);
        hint.setText("카드를 탭하면 바로 설정 · 상세 정보");
        hint.setTextColor(getColor(R.color.text_muted));
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        filterRow.addView(hint, wrap());

        LinearLayout.LayoutParams frLp = matchWrap();
        frLp.bottomMargin = dp(8);
        root.addView(filterRow, frLp);

        // 3. Full-height 2-column scrollable permission grid
        ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(true);
        mPermGridContainer = new LinearLayout(this);
        mPermGridContainer.setOrientation(LinearLayout.VERTICAL);
        mPermGridContainer.setPadding(0, 0, dp(4), dp(12));
        sv.addView(mPermGridContainer, matchWrap());
        root.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        return root;
    }

    private void refreshPermissionDiag(boolean recheckRoot) {
        if (recheckRoot) {
            mDiagRootAvailable = null;
        }
        PermissionDiag.Report rep = PermissionDiag.evaluate(this, mDiagRootAvailable);
        mLastPermReport = rep;

        // 1) Update compact shortcut strip inside 시스템 · 진단
        if (mDiagPermStrip != null && mDiagPermDot != null && mDiagPermSummaryText != null) {
            boolean ok = rep.allCoreOk();
            mDiagPermStrip.setBackground(roundRect(
                    ok ? 0xFF0E241C : 0xFF281C11, dp(8),
                    ok ? 0xFF1E8F61 : 0xFFDCA24A, dp(1)));
            mDiagPermDot.setBackground(roundRect(
                    ok ? 0xFF26C485 : 0xFFDCA24A, dp(5), Color.TRANSPARENT, 0));
            mDiagPermSummaryText.setTextColor(ok ? 0xFF69E2AF : 0xFFF6C672);
            mDiagPermSummaryText.setText(ok
                    ? ("필수 권한 " + rep.coreGranted + "/" + rep.coreTotal + " 정상  ·  권장/선택 " + rep.envActive + "/" + rep.envTotal)
                    : ("필수 권한 " + rep.coreMissing + "개 누락  (" + rep.coreGranted + "/" + rep.coreTotal + " 허용)  ·  " + TextUtils.join(", ", rep.missingCoreLabels)));
        }

        // 2) Update dedicated 권한 진단 page if constructed
        if (mPermHeroCard != null && mPermGridContainer != null) {
            boolean ok = rep.allCoreOk();
            mPermHeroCard.setBackground(roundRect(
                    ok ? 0xFF0E241C : 0xFF2A1B10, dp(10),
                    ok ? 0xFF1E8F61 : 0xFFDCA24A, dp(1)));
            mPermHeroBadge.setText(ok ? "✓" : String.valueOf(rep.coreMissing));
            mPermHeroBadge.setBackground(roundRect(
                    ok ? 0xFF1D9E68 : 0xFFDCA24A, dp(20), Color.TRANSPARENT, 0));
            mPermHeroBadge.setTextColor(ok ? 0xFFFFFFFF : 0xFF121212);
            mPermHeroTitle.setText(ok ? "모든 필수 권한 정상" : ("필수 권한 " + rep.coreMissing + "개 확인 필요"));
            mPermHeroTitle.setTextColor(ok ? 0xFF7CE8B9 : 0xFFFFCF7D);
            mPermHeroSub.setText(ok
                    ? ("핵심 " + rep.coreGranted + "/" + rep.coreTotal + " 허용  ·  권장/선택 " + rep.envActive + "/" + rep.envTotal + " 활성  ·  일반 권한 7개 자동 허용됨")
                    : ("누락 항목: " + TextUtils.join(", ", rep.missingCoreLabels)));

            if (mPermHeroFixBtn != null) {
                mPermHeroFixBtn.setVisibility(ok ? View.GONE : View.VISIBLE);
                if (!ok) {
                    mPermHeroFixBtn.setText(!rep.missingRuntimePerms.isEmpty()
                            ? ("누락 일괄 요청 (" + rep.missingRuntimePerms.size() + ")")
                            : "누락 설정 열기");
                }
            }

            // Update filter pill counts & active styles
            int countAll = rep.items.size();
            int countMiss = 0;
            int countSpecRole = 0;
            int countRuntime = 0;
            int countEnv = 0;
            for (PermissionDiag.CheckItem it : rep.items) {
                if (!it.granted) countMiss++;
                if (it.group == PermissionDiag.Group.SPECIAL || it.group == PermissionDiag.Group.ROLE) countSpecRole++;
                else if (it.group == PermissionDiag.Group.RUNTIME) countRuntime++;
                else if (it.group == PermissionDiag.Group.ENV) countEnv++;
            }
            int[] counts = {countAll, countMiss, countSpecRole, countRuntime, countEnv};
            String[] names = {"전체", "미허용", "특수 · 역할", "런타임", "권장 · 선택"};
            for (int i = 0; i < mPermFilterBtns.length; i++) {
                Button fb = mPermFilterBtns[i];
                if (fb == null) continue;
                boolean sel = (mPermFilter == i);
                fb.setText(names[i] + "  " + counts[i]);
                boolean warnPill = (i == 1 && rep.coreMissing > 0 && !sel);
                fb.setBackground(roundRect(
                        sel ? getColor(R.color.accent_soft) : (warnPill ? 0xFF2B1C12 : getColor(R.color.bg_button)),
                        dp(16),
                        sel ? getColor(R.color.accent) : (warnPill ? 0xFFDCA24A : 0x1FFFFFFF),
                        dp(1)));
                fb.setTextColor(sel ? getColor(R.color.accent)
                        : (warnPill ? 0xFFFFCF7D : getColor(R.color.text_secondary)));
            }

            mPermGridContainer.removeAllViews();

            if (mPermFilter == 0) {
                // Float missing core items right to the top when any exist
                List<PermissionDiag.CheckItem> missingCore = new ArrayList<>();
                List<PermissionDiag.CheckItem> specRole = new ArrayList<>();
                List<PermissionDiag.CheckItem> runtime = new ArrayList<>();
                List<PermissionDiag.CheckItem> env = new ArrayList<>();
                for (PermissionDiag.CheckItem it : rep.items) {
                    if (it.required && !it.granted) {
                        missingCore.add(it);
                    } else if (it.group == PermissionDiag.Group.SPECIAL || it.group == PermissionDiag.Group.ROLE) {
                        specRole.add(it);
                    } else if (it.group == PermissionDiag.Group.RUNTIME) {
                        runtime.add(it);
                    } else {
                        env.add(it);
                    }
                }
                if (!missingCore.isEmpty()) {
                    addPermSectionGrid("조치 필요 (필수 누락)", missingCore, 0xFFFFCF7D);
                }
                if (!specRole.isEmpty()) {
                    addPermSectionGrid("특수 권한 · 기본 앱 역할", specRole, getColor(R.color.text_secondary));
                }
                if (!runtime.isEmpty()) {
                    addPermSectionGrid("런타임 권한", runtime, getColor(R.color.text_secondary));
                }
                if (!env.isEmpty()) {
                    addPermSectionGrid("권장 · 선택 환경", env, getColor(R.color.text_secondary));
                }
            } else {
                List<PermissionDiag.CheckItem> filtered = new ArrayList<>();
                for (PermissionDiag.CheckItem it : rep.items) {
                    if (mPermFilter == 1 && !it.granted) filtered.add(it);
                    else if (mPermFilter == 2 && (it.group == PermissionDiag.Group.SPECIAL || it.group == PermissionDiag.Group.ROLE)) filtered.add(it);
                    else if (mPermFilter == 3 && it.group == PermissionDiag.Group.RUNTIME) filtered.add(it);
                    else if (mPermFilter == 4 && it.group == PermissionDiag.Group.ENV) filtered.add(it);
                }
                if (filtered.isEmpty()) {
                    LinearLayout emptyBox = new LinearLayout(this);
                    emptyBox.setOrientation(LinearLayout.VERTICAL);
                    emptyBox.setGravity(Gravity.CENTER);
                    emptyBox.setBackground(roundRect(getColor(R.color.bg_card), dp(10), 0x22FFFFFF, dp(1)));
                    emptyBox.setPadding(dp(20), dp(36), dp(20), dp(36));
                    TextView et = new TextView(this);
                    et.setText("미허용 항목이 없습니다");
                    et.setTextColor(0xFF7CE8B9);
                    et.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
                    et.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
                    emptyBox.addView(et, wrap());
                    TextView es = new TextView(this);
                    es.setText("모든 필수 권한 및 권장 · 선택 항목이 정상 상태입니다.");
                    es.setTextColor(getColor(R.color.text_muted));
                    es.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
                    LinearLayout.LayoutParams esLp = wrap();
                    esLp.topMargin = dp(4);
                    emptyBox.addView(es, esLp);
                    mPermGridContainer.addView(emptyBox, matchWrap());
                } else {
                    addPermSectionGrid(names[mPermFilter], filtered,
                            mPermFilter == 1 ? 0xFFFFCF7D : getColor(R.color.text_secondary));
                }
            }
        }

        // Kick off async root check once (or on explicit re-diagnose)
        if (mDiagRootAvailable == null && !mDiagRootChecking) {
            mDiagRootChecking = true;
            mBg.execute(() -> {
                boolean ok = PermissionDiag.checkRootAvailable();
                mMain.post(() -> {
                    mDiagRootChecking = false;
                    mDiagRootAvailable = ok;
                    if (mScreen == SCR_SETTINGS && (mSetTab == SET_TAB_DIAG || mSetTab == SET_TAB_PERMS)) {
                        refreshPermissionDiag(false);
                    }
                });
            });
        }
    }

    private void addPermSectionGrid(String title, List<PermissionDiag.CheckItem> items, int titleColor) {
        TextView hdr = new TextView(this);
        hdr.setText(title + "  (" + items.size() + ")");
        hdr.setTextColor(titleColor);
        hdr.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        hdr.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        hdr.setPadding(dp(2), dp(6), 0, dp(5));
        mPermGridContainer.addView(hdr, matchWrap());

        for (int i = 0; i < items.size(); i += 2) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.addView(buildPermCard(items.get(i)),
                    new LinearLayout.LayoutParams(0, dp(56), 1f));

            LinearLayout.LayoutParams rightLp = new LinearLayout.LayoutParams(0, dp(56), 1f);
            rightLp.leftMargin = dp(8);
            if (i + 1 < items.size()) {
                row.addView(buildPermCard(items.get(i + 1)), rightLp);
            } else {
                row.addView(new View(this), rightLp);
            }

            LinearLayout.LayoutParams rLp = matchWrap();
            rLp.bottomMargin = dp(8);
            mPermGridContainer.addView(row, rLp);
        }
    }

    private View buildPermCard(final PermissionDiag.CheckItem it) {
        int bg;
        int stroke;
        int iconBg;
        int iconFg;
        String iconTxt;
        if (it.granted) {
            bg = getColor(R.color.bg_card);
            stroke = 0x1EFFFFFF;
            iconBg = 0xFF103224;
            iconFg = 0xFF42DF9D;
            iconTxt = "✓";
        } else if (it.required) {
            bg = 0xFF261618;
            stroke = 0xFFCF5858;
            iconBg = 0xFF431D22;
            iconFg = 0xFFFF8686;
            iconTxt = "!";
        } else {
            bg = 0xFF131920;
            stroke = 0x33DCA24A;
            iconBg = 0xFF242B33;
            iconFg = 0xFFB5C0CB;
            iconTxt = "•";
        }

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(11), dp(6), dp(10), dp(6));

        GradientDrawable normal = roundRect(bg, dp(10), stroke, dp(1));
        GradientDrawable pressed = roundRect(0xFF202B36, dp(10), 0xFF32AFDC, dp(1));
        StateListDrawable sld = new StateListDrawable();
        sld.addState(new int[]{android.R.attr.state_pressed}, pressed);
        sld.addState(new int[]{}, normal);
        card.setBackground(sld);
        card.setClickable(true);
        card.setFocusable(true);
        card.setOnClickListener(v -> {
            TouchBeep.play(this);
            if (!it.granted && it.actionLabel != null && !it.actionLabel.isEmpty()) {
                PermissionDiag.openFix(this, it, REQ_PERMS,
                        this::requestDialerRole, this::requestHomeRole);
            } else {
                Toast.makeText(this, it.label + " (" + it.techName + ") · " + it.statusText,
                        Toast.LENGTH_SHORT).show();
            }
        });

        TextView badge = new TextView(this);
        badge.setText(iconTxt);
        badge.setTextColor(iconFg);
        badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        badge.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        badge.setGravity(Gravity.CENTER);
        badge.setBackground(roundRect(iconBg, dp(14), Color.TRANSPARENT, 0));
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(dp(28), dp(28));
        bLp.rightMargin = dp(10);
        card.addView(badge, bLp);

        LinearLayout tx = new LinearLayout(this);
        tx.setOrientation(LinearLayout.VERTICAL);
        TextView name = new TextView(this);
        name.setText(it.label);
        name.setTextColor(it.granted || !it.required
                ? getColor(R.color.text_primary) : 0xFFFFDCDC);
        name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        name.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        tx.addView(name, matchWrap());

        TextView desc = new TextView(this);
        desc.setText(it.desc);
        desc.setTextColor(getColor(R.color.text_muted));
        desc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        desc.setSingleLine(true);
        desc.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams dLp = matchWrap();
        dLp.topMargin = dp(1);
        tx.addView(desc, dLp);
        card.addView(tx, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (!it.granted && it.actionLabel != null && !it.actionLabel.isEmpty()) {
            Button actBtn = makeFlatBtn(it.actionLabel,
                    it.required ? 0xFF3A1D22 : getColor(R.color.bg_button),
                    it.required ? 0xFFFF9A9A : getColor(R.color.accent),
                    11.5f);
            actBtn.setPadding(dp(8), 0, dp(8), 0);
            actBtn.setBackground(roundRect(
                    it.required ? 0xFF3A1D22 : getColor(R.color.accent_soft),
                    dp(7),
                    it.required ? 0xFFCF5858 : getColor(R.color.accent),
                    dp(1)));
            actBtn.setOnClickListener(v -> {
                TouchBeep.play(this);
                PermissionDiag.openFix(this, it, REQ_PERMS,
                        this::requestDialerRole, this::requestHomeRole);
            });
            LinearLayout.LayoutParams abLp = new LinearLayout.LayoutParams(dp(64), dp(32));
            abLp.leftMargin = dp(8);
            card.addView(actBtn, abLp);
        } else {
            TextView pill = new TextView(this);
            pill.setText(it.statusText);
            pill.setTextColor(it.granted ? 0xFF5ADCA5 : 0xFFA4B0BC);
            pill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
            pill.setGravity(Gravity.CENTER);
            pill.setBackground(roundRect(it.granted ? 0xFF102A20 : 0xFF1D242C, dp(6), Color.TRANSPARENT, 0));
            pill.setPadding(dp(10), dp(4), dp(10), dp(4));
            LinearLayout.LayoutParams pLp = wrap();
            pLp.leftMargin = dp(8);
            card.addView(pill, pLp);
        }

        return card;
    }

    private void selectSettingsTab(int idx) {
        mSetTab = idx;
        String[] titles = {"기기 연결", "내비게이션", "디스플레이", "사운드", "자동 연결", "블루투스 정보", "시스템 · 진단", "권한 진단"};
        if (mSetHeaderTitle != null) mSetHeaderTitle.setText(titles[idx]);
        for (int i = 0; i < mSetPanes.length; i++) {
            boolean on = (i == idx);
            mSetPanes[i].setVisibility(on ? View.VISIBLE : View.GONE);
            mSetNavBars[i].setVisibility(on ? View.VISIBLE : View.INVISIBLE);
            mSetNavTexts[i].setTextColor(on ? 0xFF32AFDC : 0xFFA4B0BC);
            mSetNavRows[i].setBackgroundColor(Color.TRANSPARENT);
        }
        if (mSetDevicesDockBtns != null) {
            mSetDevicesDockBtns.setVisibility(idx == SET_TAB_DEVICES ? View.VISIBLE : View.GONE);
        }
        refreshSettingsData(false);
    }

    // =========================================================================
    // SHARED ccNC HEADER & PERSISTENT BOTTOM BAR
    // =========================================================================
    private View buildSubHeader(String title, TextView clockTime, TextView clockAmPm, View extraBadge) {
        FrameLayout top = new FrameLayout(this);
        top.setPadding(dp(24), dp(8), dp(24), dp(4));

        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.HORIZONTAL);
        left.setGravity(Gravity.CENTER_VERTICAL);
        ImageView icon = new ImageView(this);
        icon.setImageResource(R.drawable.ic_ccnc_search);
        left.addView(icon, new LinearLayout.LayoutParams(dp(20), dp(20)));
        TextView tv = new TextView(this);
        tv.setTag("sub_title");
        tv.setText(title);
        tv.setTextColor(getColor(R.color.text_primary));
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 23);
        LinearLayout.LayoutParams tLp = wrap();
        tLp.leftMargin = dp(8);
        left.addView(tv, tLp);
        if (extraBadge != null) {
            LinearLayout.LayoutParams eLp = (extraBadge.getLayoutParams() instanceof LinearLayout.LayoutParams)
                    ? (LinearLayout.LayoutParams) extraBadge.getLayoutParams()
                    : wrap();
            eLp.leftMargin = dp(12);
            left.addView(extraBadge, eLp);
        }
        top.addView(left, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.START | Gravity.CENTER_VERTICAL));

        LinearLayout right = new LinearLayout(this);
        right.setOrientation(LinearLayout.HORIZONTAL);
        right.setGravity(Gravity.CENTER_VERTICAL);
        right.addView(clockTime, wrap());
        LinearLayout.LayoutParams apLp = wrap();
        apLp.leftMargin = dp(4);
        apLp.topMargin = dp(5);
        right.addView(clockAmPm, apLp);
        top.addView(right, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.END | Gravity.CENTER_VERTICAL));

        top.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52)));
        return top;
    }

    private View buildCcncBottomBar(View centerTabs, View[] outMiniViews, boolean floatingSplit, int barFill) {
        FrameLayout bar = new FrameLayout(this);
        bar.setBackgroundColor(floatingSplit ? 0xFF000000 : barFill);

        if (!floatingSplit) {
            View topLine = new View(this);
            topLine.setBackgroundColor(0x18FFFFFF);
            bar.addView(topLine, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1), Gravity.TOP));
        }

        // Left: < Back | Home | Menu (wide 98dp touch targets = ~306dp pill matching official ccNC 314dp)
        LinearLayout nav = new LinearLayout(this);
        nav.setOrientation(LinearLayout.HORIZONTAL);
        nav.setGravity(Gravity.CENTER_VERTICAL);
        nav.setPadding(dp(6), 0, floatingSplit ? dp(8) : 0, 0);
        if (floatingSplit) {
            GradientDrawable leftPill = new GradientDrawable();
            leftPill.setColor(barFill);
            leftPill.setCornerRadii(new float[]{0, 0, dp(12), dp(12), 0, 0, 0, 0});
            nav.setBackground(leftPill);
        }

        ImageButton back = makeBareIconBtn(R.drawable.ic_ccnc_back, 35, 13);
        back.setOnClickListener(v -> showScreen(SCR_HOME));
        nav.addView(back, new LinearLayout.LayoutParams(dp(98), ViewGroup.LayoutParams.MATCH_PARENT));

        ImageButton home = makeBareIconBtn(R.drawable.ic_ccnc_home, 35, 13);
        home.setOnClickListener(v -> showScreen(SCR_HOME));
        nav.addView(home, new LinearLayout.LayoutParams(dp(98), ViewGroup.LayoutParams.MATCH_PARENT));

        ImageButton menu = makeBareIconBtn(R.drawable.ic_ccnc_menu, 35, 13);
        NavBridgeService.attachMenuLongPress(menu, () -> {
            TouchBeep.play(this);
            showScreen(SCR_SETTINGS);
            selectSettingsTab(SET_TAB_DEVICES);
        });
        nav.addView(menu, new LinearLayout.LayoutParams(dp(98), ViewGroup.LayoutParams.MATCH_PARENT));

        bar.addView(nav, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.START | Gravity.CENTER_VERTICAL));

        if (centerTabs != null) {
            FrameLayout.LayoutParams ctLp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, floatingSplit ? dp(46) : dp(38), Gravity.CENTER);
            if (floatingSplit) {
                ctLp.gravity = Gravity.CENTER_HORIZONTAL | Gravity.BOTTOM;
                ctLp.bottomMargin = dp(4);
            }
            bar.addView(centerTabs, ctLp);
        }

        // Right: mini now-playing media bar (Art + Title + Play/Pause + Next preserved per user request)
        LinearLayout mini = new LinearLayout(this);
        mini.setOrientation(LinearLayout.HORIZONTAL);
        mini.setGravity(Gravity.CENTER_VERTICAL);
        if (floatingSplit) {
            GradientDrawable rightPill = new GradientDrawable();
            rightPill.setColor(barFill);
            rightPill.setCornerRadii(new float[]{dp(12), dp(12), 0, 0, 0, 0, 0, 0});
            mini.setBackground(rightPill);
        } else {
            mini.setBackgroundColor(Color.TRANSPARENT);
        }
        mini.setPadding(dp(8), 0, dp(6), 0);
        mini.setOnClickListener(v -> showScreen(SCR_MEDIA));

        ImageView mArt = new ImageView(this);
        mArt.setScaleType(ImageView.ScaleType.CENTER_CROP);
        mArt.setImageResource(R.drawable.ic_launcher);
        mArt.setClipToOutline(true);
        mArt.setOutlineProvider(roundOutline(4));
        mini.addView(mArt, new LinearLayout.LayoutParams(dp(38), dp(38)));

        TextView mTitle = new TextView(this);
        mTitle.setText(mCurTitle);
        mTitle.setTextColor(getColor(R.color.text_primary));
        mTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        mTitle.setMaxLines(1);
        mTitle.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams mtLp = new LinearLayout.LayoutParams(dp(136), ViewGroup.LayoutParams.WRAP_CONTENT);
        mtLp.leftMargin = dp(8);
        mini.addView(mTitle, mtLp);

        ImageButton mPlay = makeBareIconBtn(R.drawable.ic_play, 12, 12);
        mPlay.setOnClickListener(v -> mMediaBridge.playPause());
        mini.addView(mPlay, new LinearLayout.LayoutParams(dp(46), dp(46)));

        ImageButton mNext = makeBareIconBtn(R.drawable.ic_next, 12, 12);
        mNext.setOnClickListener(v -> {
            markPendingTrackDir(1);
            TrackAnim.pulseButton(v);
            mMediaBridge.next();
        });
        mini.addView(mNext, new LinearLayout.LayoutParams(dp(46), dp(46)));

        bar.addView(mini, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.END | Gravity.CENTER_VERTICAL));

        outMiniViews[0] = mArt;
        outMiniViews[1] = mTitle;
        outMiniViews[2] = mPlay;
        return bar;
    }

    private void showScreen(int screen) {
        mScreen = screen;
        updateBackCallback(screen != SCR_HOME);
        mHomeScreen.setVisibility(screen == SCR_HOME ? View.VISIBLE : View.GONE);
        mMediaScreen.setVisibility(screen == SCR_MEDIA ? View.VISIBLE : View.GONE);
        mPhoneScreen.setVisibility(screen == SCR_PHONE ? View.VISIBLE : View.GONE);
        mSettingsScreen.setVisibility(screen == SCR_SETTINGS ? View.VISIBLE : View.GONE);
        if (mExtAppsScreen != null) {
            mExtAppsScreen.setVisibility(screen == SCR_EXT_APPS ? View.VISIBLE : View.GONE);
            if (screen == SCR_EXT_APPS) {
                loadInstalledAppsAsync();
            }
        }

        if (screen == SCR_HOME) {
            if (mMapCardView != null) mMapCardView.invalidate();
            if (shouldEmbedLiveNaver() && LiveDisplayBridge.isCardReady()) {
                mMain.removeCallbacks(mReturnNavToCard);
                mMain.postDelayed(mReturnNavToCard, 120L);
            }
        }
        if (screen == SCR_MEDIA) refreshVolumeBar();
        if (screen == SCR_PHONE) refreshPhoneData();
        if (screen == SCR_SETTINGS) refreshSettingsData(false);
        refreshStatusBadges();
    }

    // =========================================================================
    // DIALOGS (ccNC Pairing Dialog ref img 2, Map Picker, Driver Name)
    // =========================================================================
    private void showPairingDialog() {
        makeDiscoverable();
        String btName = getLocalBtName();

        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackground(roundRect(0xFF19222E, dp(10), 0x33FFFFFF, 1));
        panel.setPadding(dp(26), dp(22), dp(26), dp(18));

        TextView t = new TextView(this);
        t.setText("신규 기기 추가");
        t.setTextColor(getColor(R.color.text_primary));
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        t.setGravity(Gravity.CENTER);
        panel.addView(t, matchWrap());

        LinearLayout mid = new LinearLayout(this);
        mid.setOrientation(LinearLayout.HORIZONTAL);
        mid.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams mLp = matchWrap();
        mLp.topMargin = dp(18);
        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        info.setGravity(Gravity.CENTER_HORIZONTAL);
        TextView lbl = new TextView(this);
        lbl.setText("기기 이름:");
        lbl.setTextColor(getColor(R.color.text_secondary));
        lbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        info.addView(lbl, wrap());
        TextView nameTv = new TextView(this);
        nameTv.setText(btName);
        nameTv.setTextColor(getColor(R.color.text_primary));
        nameTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        nameTv.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams nLp = wrap();
        nLp.topMargin = dp(4);
        info.addView(nameTv, nLp);
        Button dlgRenameBtn = makeFlatBtn("이름 변경", getColor(R.color.bg_button), getColor(R.color.accent), 12);
        dlgRenameBtn.setOnClickListener(v -> showBtNameDialog(nameTv));
        LinearLayout.LayoutParams drbLp = wrap();
        drbLp.topMargin = dp(8);
        info.addView(dlgRenameBtn, drbLp);
        TextView desc = new TextView(this);
        desc.setText("메인폰 블루투스 설정에서 위 이름을\n검색한 후 등록해 주세요. (5분 대기)");
        desc.setTextColor(getColor(R.color.text_muted));
        desc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        desc.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams dLp = wrap();
        dLp.topMargin = dp(10);
        info.addView(desc, dLp);
        mid.addView(info, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        CcncPhoneIllustrationView phone = new CcncPhoneIllustrationView(this);
        mid.addView(phone, new LinearLayout.LayoutParams(dp(120), dp(140)));
        panel.addView(mid, mLp);

        Button cancelBtn = makeFlatBtn("닫기", 0xFF283444, getColor(R.color.text_primary), 15);
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44));
        cLp.topMargin = dp(18);
        panel.addView(cancelBtn, cLp);

        AlertDialog dlg = new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_NoActionBar)
                .setView(panel)
                .create();
        cancelBtn.setOnClickListener(v -> dlg.dismiss());
        dlg.show();
    }

    private void showMapAppPickerDialog() {
        mBg.execute(() -> {
            List<HeadunitPrefs.AppEntry> candidates = HeadunitPrefs.loadCandidateMapApps(this);
            List<HeadunitPrefs.AppEntry> all = HeadunitPrefs.loadLauncherApps(this);
            List<HeadunitPrefs.AppEntry> list = !candidates.isEmpty() ? new ArrayList<>(candidates) : new ArrayList<>(all);
            // Append remaining apps when candidates exist so user can pick any app
            if (!candidates.isEmpty()) {
                Set<String> seen = new HashSet<>();
                for (HeadunitPrefs.AppEntry e : candidates) seen.add(e.packageName);
                for (HeadunitPrefs.AppEntry e : all) {
                    if (seen.add(e.packageName)) list.add(e);
                }
            }
            String[] labels = new String[list.size() + 1];
            labels[0] = "자동 감지 (티맵/카카오내비/네이버지도 우선)";
            for (int i = 0; i < list.size(); i++) labels[i + 1] = list.get(i).label;

            mMain.post(() -> new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                    .setTitle("지도 카드 터치 시 열릴 앱 선택")
                    .setItems(labels, (d, which) -> {
                        if (which == 0) HeadunitPrefs.setSelectedMapPkg(this, "");
                        else HeadunitPrefs.setSelectedMapPkg(this, list.get(which - 1).packageName);
                        refreshMapSettingsLabels();
                    })
                    .show());
        });
    }

    private void showDriverNameDialog() {
        EditText et = new EditText(this);
        et.setText(HeadunitPrefs.getDriverName(this));
        et.setSingleLine(true);
        et.setPadding(dp(18), dp(14), dp(18), dp(14));
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("상단 프로필 이름 변경")
                .setView(et)
                .setPositiveButton("저장", (d, w) -> {
                    String name = et.getText() != null ? et.getText().toString() : "";
                    HeadunitPrefs.setDriverName(this, name);
                    if (mMediaBridge != null) mMediaBridge.refreshLocalSessions();
        if (mHomeDriverView != null) mHomeDriverView.setText(HeadunitPrefs.getDriverName(this));
        refreshQuickDestButtons();
                    refreshMapSettingsLabels();
                })
                .setNegativeButton("취소", null)
                .show();
    }

    // =========================================================================
    // DATA REFRESH & ACTIONS
    // =========================================================================
    private void updateClocks() {
        Date now = new Date();
        String t = mTimeFmt.format(now);
        String ap = mAmPmFmt.format(now);
        String dt = mDateFmt.format(now);
        setClockPair(mHomeClockTime, mHomeClockAmPm, t, ap);
        setClockPair(mMediaClockTime, mMediaClockAmPm, t, ap);
        setClockPair(mPhoneClockTime, mPhoneClockAmPm, t, ap);
        setClockPair(mSetClockTime, mSetClockAmPm, t, ap);
        setClockPair(mExtAppsClockTime, mExtAppsClockAmPm, t, ap);
        if (mHomeDateView != null) mHomeDateView.setText(dt);
    }

    private void setClockPair(TextView t, TextView ap, String time, String amPm) {
        if (t != null) t.setText(time);
        if (ap != null) ap.setText(amPm);
    }

    private void refreshStatusBadges() {
        boolean hfp = DeviceStatusProbe.findHfpPhoneAccount(this) != null;
        if (mHomeBtIcon != null) {
            mHomeBtIcon.setColorFilter(hfp || mMediaConnected ? getColor(R.color.accent) : getColor(R.color.text_muted));
        }
        if (mHomeCodecTiny != null) {
            mHomeCodecTiny.setText(mActiveCodecLabel);
            mHomeCodecTiny.setTextColor(hfp || mMediaConnected ? getColor(R.color.accent) : getColor(R.color.text_muted));
        }
        if (mMediaConnPill != null) {
            mMediaConnPill.setText(mMediaSourceStatus);
            stylePill(mMediaConnPill, mMediaConnected);
        }
        String devName = firstBondedName();
        if (mPhoneDevPill != null) mPhoneDevPill.setText((hfp ? "HFP · " : "미연결 · ") + devName);
        if (mPhoneRightDevName != null) mPhoneRightDevName.setText(devName);
        if (mPhoneBottomDevName != null) mPhoneBottomDevName.setText(devName);
        if (mMediaPhoneNameView != null) {
            boolean isLocal = mMediaBridge != null && mMediaBridge.isLocalSource();
            mMediaPhoneNameView.setText(isLocal ? mMediaBridge.getActiveSourceLabel() : devName);
            String hdrName = isLocal ? mMediaBridge.getActiveSourceLabel() : "블루투스 오디오";
            if (mMediaHeaderSourceView != null) mMediaHeaderSourceView.setText(hdrName);
            if (mMediaSourceNameView != null) mMediaSourceNameView.setText(hdrName);
        }
    }

    private String firstBondedName() {
        try {
            BluetoothManager bm = getSystemService(BluetoothManager.class);
            BluetoothAdapter adapter = bm != null ? bm.getAdapter() : null;
            if (adapter != null && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED) {
                Set<BluetoothDevice> bonded = adapter.getBondedDevices();
                if (bonded != null && !bonded.isEmpty()) {
                    BluetoothDevice d = bonded.iterator().next();
                    if (d.getName() != null && !d.getName().isEmpty()) return d.getName();
                    return d.getAddress();
                }
            }
        } catch (Throwable ignored) {}
        return "기기 없음";
    }

    private void refreshVolumeBar() {
        if (mAudioManager != null && mVolBar != null) {
            int cur = mAudioManager.getStreamVolume(AudioManager.STREAM_MUSIC);
            int max = mAudioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
            mVolBar.setProgress(cur);
            if (mVolPctView != null) {
                mVolPctView.setText((max > 0 ? Math.round(cur * 100f / max) : 0) + "%");
            }
        }
    }

    private void refreshCodecUiAsync() {
        if (mDestroyed || mBg.isShutdown() || mBg.isTerminated()) return;
        try {
            mBg.execute(() -> {
                if (mDestroyed) return;
                DeviceStatusProbe.LiveBtInfo info = DeviceStatusProbe.queryLiveBtInfo();
                if (!mDestroyed) {
                    mMain.post(() -> {
                        if (!mDestroyed) applyCodecUi(info);
                    });
                }
            });
        } catch (java.util.concurrent.RejectedExecutionException ignored) {}
    }

    private void applyCodecUi(DeviceStatusProbe.LiveBtInfo info) {
        boolean isSbc = "sbc".equalsIgnoreCase(info.savedMode);
        boolean connected = !"미연결".equals(info.activeCodec);
        mActiveCodecLabel = connected ? info.activeCodec : info.savedMode.toUpperCase();

        if (mCodecAacBtn != null && mCodecSbcBtn != null) {
            mCodecAacBtn.setBackground(roundRect(!isSbc ? getColor(R.color.accent_soft) : getColor(R.color.bg_button),
                    dp(8), !isSbc ? getColor(R.color.accent) : getColor(R.color.stroke_subtle), 1));
            mCodecAacBtn.setTextColor(!isSbc ? getColor(R.color.accent) : getColor(R.color.text_primary));
            mCodecSbcBtn.setBackground(roundRect(isSbc ? getColor(R.color.accent_soft) : getColor(R.color.bg_button),
                    dp(8), isSbc ? getColor(R.color.accent) : getColor(R.color.stroke_subtle), 1));
            mCodecSbcBtn.setTextColor(isSbc ? getColor(R.color.accent) : getColor(R.color.text_primary));
        }
        if (mCodecStatusText != null) {
            mCodecStatusText.setText("설정 모드: " + info.savedMode.toUpperCase()
                    + "   |   실제 연결: " + info.activeCodec
                    + "   |   앨범커버(BIP): " + info.coverArtState);
        }
        if (mMediaCodecPill != null) {
            mMediaCodecPill.setText("코덱 " + mActiveCodecLabel);
            stylePill(mMediaCodecPill, connected);
        }
        if (mHomeCodecTiny != null) {
            mHomeCodecTiny.setText(mActiveCodecLabel);
        }
    }

    private void switchCodecMode(String targetMode) {
        if (mSwitchingCodec) return;
        mSwitchingCodec = true;
        AutoConnectService.pauseFor(this, 12000L);
        mCodecAacBtn.setEnabled(false);
        mCodecSbcBtn.setEnabled(false);
        mCodecStatusText.setText(targetMode.toUpperCase() + " 모드 전환 중... (BT 재시작 약 5초)");

        mBg.execute(() -> {
            String result = DeviceStatusProbe.applyCodecMode(targetMode);
            try { Thread.sleep(5000L); } catch (InterruptedException ignored) {}
            DeviceStatusProbe.LiveBtInfo info = DeviceStatusProbe.queryLiveBtInfo();
            mMain.post(() -> {
                mSwitchingCodec = false;
                mCodecAacBtn.setEnabled(true);
                mCodecSbcBtn.setEnabled(true);
                applyCodecUi(info);
                Toast.makeText(this, result.contains("OK:")
                        ? targetMode.toUpperCase() + " 모드 적용 완료"
                        : "전환 확인: " + result, Toast.LENGTH_SHORT).show();
                if (mMediaBridge != null) mMediaBridge.reconnectNow();
            });
        });
    }

    private void updateAutoConnUi() {
        boolean on = AutoConnectService.isAutoEnabled(this);
        if (mAutoConnToggleBtn != null) {
            mAutoConnToggleBtn.setText(on ? "자동 연결 ON" : "자동 연결 OFF");
            mAutoConnToggleBtn.setBackground(roundRect(
                    on ? getColor(R.color.accent_soft) : getColor(R.color.bg_button),
                    dp(8), on ? getColor(R.color.accent) : getColor(R.color.stroke_subtle), 1));
            mAutoConnToggleBtn.setTextColor(on ? getColor(R.color.accent) : getColor(R.color.text_secondary));
        }
        if (mAutoConnStatusText != null) {
            mAutoConnStatusText.setText(AutoConnectService.getLastStatus());
            mAutoConnStatusText.setTextColor(on ? getColor(R.color.accent) : getColor(R.color.text_muted));
        }
    }

    private void refreshSettingsData(boolean includeRootDump) {
        refreshBondedDevices();
        refreshMapSettingsLabels();
        updateAutoConnUi();
        refreshUpdateUi();
        if (mSetTab == SET_TAB_DIAG || mSetTab == SET_TAB_PERMS) {
            refreshPermissionDiag(false);
        }
        if (mSetTab == SET_TAB_SOUND || mSetTab == SET_TAB_DIAG) {
            mBg.execute(() -> {
                DeviceStatusProbe.LiveBtInfo info = DeviceStatusProbe.queryLiveBtInfo();
                String summary = (mSetTab == SET_TAB_DIAG) ? DeviceStatusProbe.collectSummary(this) : null;
                if (summary != null && includeRootDump) {
                    summary += "\n[Root dumpsys bluetooth_manager]\n" + DeviceStatusProbe.collectRootBluetoothDump();
                }
                final String finalSum = summary;
                mMain.post(() -> {
                    applyCodecUi(info);
                    if (finalSum != null && mDiagText != null) mDiagText.setText(finalSum);
                });
            });
        }
    }

    private void refreshUpdateUi() {
        if (mUpdateStatusView == null) return;
        String curVer = AppUpdater.getCurrentVersionName(this);
        long curCode = AppUpdater.getCurrentVersionCode(this);
        long lastMs = HeadunitPrefs.getUpdateLastCheckMs(this);
        String lastStr = lastMs > 0L
                ? android.text.format.DateFormat.format("MM-dd HH:mm", lastMs).toString()
                : "확인 기록 없음";
        String status = AppUpdater.getLastStatus();
        String base = "현재 버전: v" + curVer + " (" + curCode + ")  ·  마지막 확인: " + lastStr;
        if (status != null && !status.isEmpty()) {
            mUpdateStatusView.setText(base + "\n" + status);
        } else {
            mUpdateStatusView.setText(base);
        }

        AppUpdater.ReleaseInfo latest = AppUpdater.getCachedLatest();
        boolean hasNew = latest != null && latest.isNewer;
        boolean busy = AppUpdater.isBusy();

        if (mUpdateCheckBtn != null) {
            mUpdateCheckBtn.setEnabled(!busy);
            mUpdateCheckBtn.setAlpha(busy ? 0.55f : 1f);
        }
        if (mUpdateInstallBtn != null) {
            mUpdateInstallBtn.setText(hasNew ? ("업데이트 " + latest.tagName) : "최신 상태");
            mUpdateInstallBtn.setEnabled(hasNew && !busy);
            mUpdateInstallBtn.setAlpha(hasNew && !busy ? 1f : 0.45f);
            mUpdateInstallBtn.setBackground(roundRect(
                    hasNew ? getColor(R.color.accent_soft) : getColor(R.color.bg_button),
                    dp(8), hasNew ? getColor(R.color.accent) : getColor(R.color.stroke_subtle), 1));
            mUpdateInstallBtn.setTextColor(hasNew ? getColor(R.color.accent) : getColor(R.color.text_secondary));
        }
        if (mUpdateAutoCheckBtn != null) {
            boolean on = HeadunitPrefs.isAutoUpdateCheckEnabled(this);
            mUpdateAutoCheckBtn.setText(on ? "자동 확인 ON" : "자동 확인 OFF");
            mUpdateAutoCheckBtn.setBackground(roundRect(
                    on ? getColor(R.color.accent_soft) : getColor(R.color.bg_button),
                    dp(8), on ? getColor(R.color.accent) : getColor(R.color.stroke_subtle), 1));
            mUpdateAutoCheckBtn.setTextColor(on ? getColor(R.color.accent) : getColor(R.color.text_secondary));
        }
        if (mUpdateAutoInstallBtn != null) {
            boolean on = HeadunitPrefs.isAutoUpdateInstallEnabled(this);
            mUpdateAutoInstallBtn.setText(on ? "자동 설치 ON" : "자동 설치 OFF");
            mUpdateAutoInstallBtn.setBackground(roundRect(
                    on ? getColor(R.color.accent_soft) : getColor(R.color.bg_button),
                    dp(8), on ? getColor(R.color.accent) : getColor(R.color.stroke_subtle), 1));
            mUpdateAutoInstallBtn.setTextColor(on ? getColor(R.color.accent) : getColor(R.color.text_secondary));
        }
    }

    private void triggerUpdateCheck(boolean userInitiated) {
        if (userInitiated) {
            Toast.makeText(this, "GitHub에서 업데이트 확인 중...", Toast.LENGTH_SHORT).show();
        }
        if (mUpdateStatusView != null) {
            mUpdateStatusView.setText("현재 버전: v" + AppUpdater.getCurrentVersionName(this)
                    + " (" + AppUpdater.getCurrentVersionCode(this) + ")\nGitHub 릴리스 확인 중...");
        }
        if (mUpdateCheckBtn != null) {
            mUpdateCheckBtn.setEnabled(false);
            mUpdateCheckBtn.setAlpha(0.55f);
        }
        AppUpdater.checkAsync(this, userInitiated, (info, msg, ok) -> {
            if (isFinishing() || isDestroyed()) return;
            refreshUpdateUi();
            if (info != null && info.isNewer) {
                String skipTag = HeadunitPrefs.getUpdateSkipTag(this);
                if (!userInitiated && (skipTag.equals(info.tagName) || info.tagName.equals(mDismissedUpdateTagSession))) {
                    return;
                }
                if (!userInitiated && HeadunitPrefs.isAutoUpdateInstallEnabled(this)) {
                    Toast.makeText(this, "새 업데이트 " + info.tagName + " 자동 설치 중...", Toast.LENGTH_LONG).show();
                    startAppUpdateInstall(info);
                } else if (mActivityResumed || userInitiated) {
                    showUpdateAvailableDialog(info);
                } else {
                    mPendingUpdatePopup = info;
                }
            } else if (userInitiated) {
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void startAppUpdateInstall(AppUpdater.ReleaseInfo info) {
        if (mUpdateDlgInstallBtn != null) {
            mUpdateDlgInstallBtn.setEnabled(false);
            mUpdateDlgInstallBtn.setAlpha(0.6f);
            mUpdateDlgInstallBtn.setText("설치 중...");
        }
        if (mUpdateDlgProgressBar != null) mUpdateDlgProgressBar.setVisibility(View.VISIBLE);
        if (mUpdateDlgStatusView != null) {
            mUpdateDlgStatusView.setVisibility(View.VISIBLE);
            mUpdateDlgStatusView.setText("다운로드 준비 중...");
        }
        Toast.makeText(this, info.tagName + " 다운로드 시작...", Toast.LENGTH_SHORT).show();
        AppUpdater.downloadAndInstallAsync(this, info, new AppUpdater.InstallCallback() {
            @Override
            public void onProgress(String msg) {
                if (isFinishing() || isDestroyed()) return;
                if (mUpdateStatusView != null) {
                    mUpdateStatusView.setText("현재 버전: v" + AppUpdater.getCurrentVersionName(MainActivity.this)
                            + " (" + AppUpdater.getCurrentVersionCode(MainActivity.this) + ")\n" + msg);
                }
                if (mUpdateDlgStatusView != null) mUpdateDlgStatusView.setText(msg);
            }

            @Override
            public void onFinished(boolean ok, String msg) {
                if (isFinishing() || isDestroyed()) return;
                refreshUpdateUi();
                if (mUpdateDlgStatusView != null) mUpdateDlgStatusView.setText(msg);
                if (!ok && mUpdateDlgInstallBtn != null) {
                    mUpdateDlgInstallBtn.setEnabled(true);
                    mUpdateDlgInstallBtn.setAlpha(1f);
                    mUpdateDlgInstallBtn.setText("다시 시도");
                    if (mUpdateDlgProgressBar != null) mUpdateDlgProgressBar.setVisibility(View.GONE);
                }
                Toast.makeText(MainActivity.this, msg, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void showUpdateAvailableDialog(AppUpdater.ReleaseInfo info) {
        if (mUpdateDialogShowing || isFinishing() || isDestroyed()) return;
        mUpdateDialogShowing = true;

        final AlertDialog dlg = new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_NoActionBar)
                .setOnDismissListener(d -> {
                    mUpdateDialogShowing = false;
                    mUpdateDlgStatusView = null;
                    mUpdateDlgProgressBar = null;
                    mUpdateDlgInstallBtn = null;
                })
                .create();

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundRect(0xFF1E252F, dp(12), 0xFF334252, 1));
        card.setPadding(dp(24), dp(20), dp(24), dp(20));

        // Header: [NEW] badge + Title
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView badge = new TextView(this);
        badge.setText("NEW");
        badge.setTextColor(Color.WHITE);
        badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        badge.setTypeface(Typeface.DEFAULT_BOLD);
        badge.setPadding(dp(8), dp(3), dp(8), dp(3));
        badge.setBackground(roundRect(0xFF32AFDC, dp(5), Color.TRANSPARENT, 0));
        head.addView(badge, wrap());

        TextView title = new TextView(this);
        title.setText("새 업데이트가 있습니다");
        title.setTextColor(0xFFF0F4F8);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f);
        title.setTypeface(mLightTf);
        LinearLayout.LayoutParams tLp = wrap();
        tLp.leftMargin = dp(10);
        head.addView(title, tLp);
        card.addView(head, matchWrap());

        // Version line
        StringBuilder meta = new StringBuilder();
        meta.append("v").append(AppUpdater.getCurrentVersionName(this))
                .append("  →  ").append(info.tagName);
        if (info.assetSize > 0) {
            meta.append("   ·   ").append(info.assetSize / 1024).append(" KB");
        }
        TextView verTv = new TextView(this);
        verTv.setText(meta.toString());
        verTv.setTextColor(0xFF7CD4F2);
        verTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        verTv.setFontFeatureSettings("tnum");
        LinearLayout.LayoutParams vLp = matchWrap();
        vLp.topMargin = dp(8);
        card.addView(verTv, vLp);

        // Scrollable release notes box
        ScrollView nsv = new ScrollView(this);
        nsv.setBackground(roundRect(0xFF131920, dp(8), 0x1EFFFFFF, 1));
        nsv.setPadding(dp(14), dp(10), dp(14), dp(10));
        TextView notesTv = new TextView(this);
        String notes = (info.notes != null && !info.notes.isEmpty())
                ? info.notes
                : "버그 수정 및 UI 개선이 포함되었습니다.";
        if (notes.length() > 800) notes = notes.substring(0, 800) + "...";
        notesTv.setText(notes);
        notesTv.setTextColor(0xFFD6DFE8);
        notesTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        notesTv.setLineSpacing(dp(3), 1f);
        nsv.addView(notesTv, matchWrap());
        LinearLayout.LayoutParams nLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(130));
        nLp.topMargin = dp(12);
        card.addView(nsv, nLp);

        // Inline download progress (hidden until user taps update)
        mUpdateDlgProgressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        mUpdateDlgProgressBar.setIndeterminate(true);
        mUpdateDlgProgressBar.setVisibility(View.GONE);
        LinearLayout.LayoutParams pbLp = matchWrap();
        pbLp.topMargin = dp(10);
        card.addView(mUpdateDlgProgressBar, pbLp);

        mUpdateDlgStatusView = new TextView(this);
        mUpdateDlgStatusView.setTextColor(0xFF9EB0C0);
        mUpdateDlgStatusView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        mUpdateDlgStatusView.setVisibility(View.GONE);
        LinearLayout.LayoutParams stLp = matchWrap();
        stLp.topMargin = dp(4);
        card.addView(mUpdateDlgStatusView, stLp);

        // Action row: 건너뛰기 | 나중에 | 지금 업데이트
        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams brLp = matchWrap();
        brLp.topMargin = dp(16);

        Button skipBtn = makeFlatBtn("이 버전 건너뛰기", 0xFF28313B, 0xFFB0BDC9, 13.5f);
        skipBtn.setOnClickListener(v -> {
            TouchBeep.play(this);
            HeadunitPrefs.setUpdateSkipTag(this, info.tagName);
            Toast.makeText(this, info.tagName + " 자동 알림을 건너뜁니다.", Toast.LENGTH_SHORT).show();
            dlg.dismiss();
        });
        btnRow.addView(skipBtn, new LinearLayout.LayoutParams(0, dp(42), 1f));

        Button laterBtn = makeFlatBtn("나중에", 0xFF333E4A, 0xFFE6EDF3, 14f);
        laterBtn.setOnClickListener(v -> {
            TouchBeep.play(this);
            mDismissedUpdateTagSession = info.tagName;
            dlg.dismiss();
        });
        LinearLayout.LayoutParams ltLp = new LinearLayout.LayoutParams(0, dp(42), 1f);
        ltLp.leftMargin = dp(8);
        btnRow.addView(laterBtn, ltLp);

        mUpdateDlgInstallBtn = makeFlatBtn("지금 업데이트", 0xFF2489AD, Color.WHITE, 14.5f);
        mUpdateDlgInstallBtn.setBackground(roundRect(0xFF2489AD, dp(8), Color.TRANSPARENT, 0));
        mUpdateDlgInstallBtn.setTextColor(Color.WHITE);
        mUpdateDlgInstallBtn.setOnClickListener(v -> {
            TouchBeep.play(this);
            if (info.downloadUrl == null || info.downloadUrl.isEmpty()) {
                Toast.makeText(this, "미리보기 모드입니다.", Toast.LENGTH_SHORT).show();
                dlg.dismiss();
                return;
            }
            startAppUpdateInstall(info);
        });
        LinearLayout.LayoutParams inLp = new LinearLayout.LayoutParams(0, dp(42), 1.35f);
        inLp.leftMargin = dp(8);
        btnRow.addView(mUpdateDlgInstallBtn, inLp);

        card.addView(btnRow, brLp);
        dlg.setView(card);
        dlg.show();
        if (dlg.getWindow() != null) {
            dlg.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            dlg.getWindow().setLayout(dp(540), ViewGroup.LayoutParams.WRAP_CONTENT);
        }
    }

    private void refreshMapSettingsLabels() {
        if (mMapAppLabelView != null) {
            String sel = HeadunitPrefs.getSelectedMapPkg(this);
            String best = HeadunitPrefs.resolveBestMapPkg(this);
            boolean safeOn = HeadunitPrefs.isNaverSafeDriveEnabled(this);
            String name = sel.isEmpty()
                    ? ("자동 감지 → " + (best.isEmpty() ? "설치된 지도 앱 없음" : HeadunitPrefs.getAppLabel(this, best)))
                    : HeadunitPrefs.getAppLabel(this, sel);
            if (HeadunitPrefs.NAVER_MAP_PKG.equals(best) && safeOn) {
                name += " (안전운행모드)";
            }
            mMapAppLabelView.setText(name);
            if (mNaverSafeDriveBtn != null) {
                mNaverSafeDriveBtn.setText(safeOn ? "안전운행 ON" : "안전운행 OFF");
                mNaverSafeDriveBtn.setBackground(roundRect(
                        safeOn ? getColor(R.color.accent_soft) : getColor(R.color.bg_button),
                        dp(8), safeOn ? getColor(R.color.accent) : getColor(R.color.stroke_subtle), 1));
                mNaverSafeDriveBtn.setTextColor(safeOn ? getColor(R.color.accent) : getColor(R.color.text_secondary));
            }
            if (mHomeLiveNavBtn != null) {
                boolean liveOn = HeadunitPrefs.isHomeLiveNaverEnabled(this);
                mHomeLiveNavBtn.setText(liveOn ? "홈 라이브 ON" : "홈 라이브 OFF");
                mHomeLiveNavBtn.setBackground(roundRect(
                        liveOn ? getColor(R.color.accent_soft) : getColor(R.color.bg_button),
                        dp(8), liveOn ? getColor(R.color.accent) : getColor(R.color.stroke_subtle), 1));
                mHomeLiveNavBtn.setTextColor(liveOn ? getColor(R.color.accent) : getColor(R.color.text_secondary));
            }
            if (mMapMediaOffBtn != null && mMapMediaCardBtn != null && mMapMediaSplitBtn != null) {
                int mm = HeadunitPrefs.getMapMediaMode(this);
                styleModeChip(mMapMediaOffBtn, mm == HeadunitPrefs.MAP_MEDIA_MODE_OFF);
                styleModeChip(mMapMediaCardBtn, mm == HeadunitPrefs.MAP_MEDIA_MODE_CARD);
                styleModeChip(mMapMediaSplitBtn, mm == HeadunitPrefs.MAP_MEDIA_MODE_SPLIT);
                if (mMapMediaModeSubView != null) {
                    if (mm == HeadunitPrefs.MAP_MEDIA_MODE_OFF) {
                        mMapMediaModeSubView.setText("• 지도 우측 미디어 위젯을 숨기고 하단 미니플레이어만 사용합니다.");
                    } else if (mm == HeadunitPrefs.MAP_MEDIA_MODE_SPLIT) {
                        mMapMediaModeSubView.setText("• ccNC 분할화면: 지도 영역을 좌측으로 줄이고 우측(280dp)에 고정 미디어 패널을 표시합니다. (시계·TBT·자차 화살표 자동 정렬)");
                    } else {
                        mMapMediaModeSubView.setText("• 카드형: 전체화면 지도 위 우측에 반투명 미디어 카드를 띄웁니다. (경로안내 시 자동 컴팩트)");
                    }
                }
            }
            if (mHomeMapModeFullBtn != null && mHomeMapModeCropBtn != null && mHomeMapModeXposedBtn != null) {
                int mode = HeadunitPrefs.getHomeMapCleanMode(this);
                boolean liveOn = HeadunitPrefs.isHomeLiveNaverEnabled(this);
                boolean hookOn = HeadunitPrefs.isXposedHookActive(this);
                styleModeChip(mHomeMapModeFullBtn, mode == HeadunitPrefs.HOME_MAP_MODE_FULL && liveOn);
                styleModeChip(mHomeMapModeCropBtn, mode == HeadunitPrefs.HOME_MAP_MODE_CROP && liveOn);
                styleModeChip(mHomeMapModeXposedBtn, mode == HeadunitPrefs.HOME_MAP_MODE_XPOSED && liveOn);
                mHomeMapModeFullBtn.setEnabled(liveOn);
                mHomeMapModeCropBtn.setEnabled(liveOn);
                mHomeMapModeXposedBtn.setEnabled(liveOn);
                float a = liveOn ? 1f : 0.45f;
                mHomeMapModeFullBtn.setAlpha(a);
                mHomeMapModeCropBtn.setAlpha(a);
                mHomeMapModeXposedBtn.setAlpha(a);
                if (mHomeMapModeSubView != null) {
                    if (!liveOn) {
                        mHomeMapModeSubView.setText("홈 라이브가 꺼져 있어 내장 순수 다크 지도가 표시됩니다.");
                    } else if (mode == HeadunitPrefs.HOME_MAP_MODE_FULL) {
                        mHomeMapModeSubView.setText("• 네이버지도 안전운행모드 UI를 원본 그대로 홈 카드에 표시합니다.");
                    } else if (mode == HeadunitPrefs.HOME_MAP_MODE_CROP) {
                        mHomeMapModeSubView.setText("• A안 적용 중: 좌·우·하단을 확대 크롭해 안내종료·속도·단속·검색 버튼을 잘라냅니다. (LSPosed 불필요)");
                    } else {
                        mHomeMapModeSubView.setText(hookOn
                                ? "• C안 적용 중: LSPosed 훅으로 네이버 오버레이 레이어만 숨겨 100% 순수 지도를 표시합니다."
                                : "• C안 선택됨 (LSPosed 훅 미감지 → 현재 A안으로 자동 대체). Magisk Zygisk + LSPosed 설치 후 'BT 헤드유닛' 모듈을 활성화하면 C안이 즉시 작동합니다.");
                    }
                }
            }
            if (mFullCcncHudBtn != null) {
                boolean hookOn = HeadunitPrefs.isXposedHookActive(this);
                boolean hudOn = hookOn && HeadunitPrefs.isFullCcncHudEnabled(this);
                mFullCcncHudBtn.setText(!hookOn ? "LSPosed 미감지" : (hudOn ? "HUD ON" : "HUD OFF"));
                mFullCcncHudBtn.setBackground(roundRect(
                        hudOn ? getColor(R.color.accent_soft) : getColor(R.color.bg_button),
                        dp(8), hudOn ? getColor(R.color.accent) : getColor(R.color.stroke_subtle), 1));
                mFullCcncHudBtn.setTextColor(hudOn ? getColor(R.color.accent) : getColor(R.color.text_secondary));
                if (mFullCcncHudSubView != null) {
                    if (!hookOn) {
                        mFullCcncHudSubView.setText("LSPosed 모듈(네이버지도 범위)이 활성화되면 사용 가능합니다.");
                    } else if (hudOn) {
                        mFullCcncHudSubView.setText("주행·경로안내·경로제안 화면에서 네이버 UI를 숨기고 ccNC HUD를 표시합니다.");
                    } else {
                        mFullCcncHudSubView.setText("꺼짐: 네이버지도 원본 UI + 하단바 통합 모드로 표시됩니다.");
                    }
                }
            }
            if (mDestRxBtn != null) {
                boolean rxOn = HeadunitPrefs.isDestReceiverEnabled(this);
                boolean autoStart = HeadunitPrefs.isDestAutoStartEnabled(this);
                mDestRxBtn.setText(rxOn ? "수신 ON" : "수신 OFF");
                mDestRxBtn.setBackground(roundRect(
                        rxOn ? getColor(R.color.accent_soft) : getColor(R.color.bg_button),
                        dp(8), rxOn ? getColor(R.color.accent) : getColor(R.color.stroke_subtle), 1));
                mDestRxBtn.setTextColor(rxOn ? getColor(R.color.accent) : getColor(R.color.text_secondary));
                if (mDestAutoStartBtn != null) {
                    mDestAutoStartBtn.setText(autoStart ? "자동 시작" : "경로 제안");
                    mDestAutoStartBtn.setBackground(roundRect(
                            autoStart ? getColor(R.color.accent_soft) : getColor(R.color.bg_button),
                            dp(8), autoStart ? getColor(R.color.accent) : getColor(R.color.stroke_subtle), 1));
                    mDestAutoStartBtn.setTextColor(autoStart ? getColor(R.color.accent) : getColor(R.color.text_secondary));
                    mDestAutoStartBtn.setEnabled(rxOn);
                    mDestAutoStartBtn.setAlpha(rxOn ? 1f : 0.45f);
                }
                if (mDestRxSubView != null) {
                    mDestRxSubView.setText(rxOn
                            ? (autoStart ? "메인폰 전송 시 네이버지도 안내 시작까지 자동 실행합니다." : "메인폰 전송 시 네이버지도 경로 제안 화면을 엽니다.")
                            : "꺼짐: 블루투스 목적지 수신을 대기하지 않습니다.");
                }
            }
        }
        if (mDriverNameLabelView != null) {
            mDriverNameLabelView.setText(HeadunitPrefs.getDriverName(this));
        }
        if (mTouchBeepBtn != null) {
            boolean on = HeadunitPrefs.isTouchBeepEnabled(this);
            int pct = HeadunitPrefs.getTouchBeepVolume(this);
            mTouchBeepBtn.setText(on ? "효과음 ON" : "효과음 OFF");
            mTouchBeepBtn.setBackground(roundRect(
                    on ? getColor(R.color.accent_soft) : getColor(R.color.bg_button),
                    dp(8), on ? getColor(R.color.accent) : getColor(R.color.stroke_subtle), 1));
            mTouchBeepBtn.setTextColor(on ? getColor(R.color.accent) : getColor(R.color.text_secondary));
            if (mTouchBeepSeekBar != null) {
                mTouchBeepSeekBar.setProgress(Math.round(pct / 5f));
                mTouchBeepSeekBar.setEnabled(on);
                mTouchBeepSeekBar.setAlpha(on ? 1f : 0.45f);
            }
            if (mTouchBeepPctView != null) {
                mTouchBeepPctView.setText(pct + "%");
                mTouchBeepPctView.setTextColor(on ? getColor(R.color.accent) : getColor(R.color.text_muted));
            }
        }
        if (mAnimOffBtn != null && mAnimFlipBtn != null && mAnimCarouselBtn != null && mAnimDeckBtn != null) {
            int st = HeadunitPrefs.getTrackAnimStyle(this);
            styleModeChip(mAnimOffBtn, st == HeadunitPrefs.TRACK_ANIM_OFF);
            styleModeChip(mAnimFlipBtn, st == HeadunitPrefs.TRACK_ANIM_FLIP3D);
            styleModeChip(mAnimCarouselBtn, st == HeadunitPrefs.TRACK_ANIM_CAROUSEL);
            styleModeChip(mAnimDeckBtn, st == HeadunitPrefs.TRACK_ANIM_DECK);
            if (mTrackAnimSubView != null) {
                if (st == HeadunitPrefs.TRACK_ANIM_OFF) {
                    mTrackAnimSubView.setText("애니메이션 없이 즉시 전환합니다.");
                } else if (st == HeadunitPrefs.TRACK_ANIM_FLIP3D) {
                    mTrackAnimSubView.setText("원근감 Y축 3D 플립 + 배경색 크로스페이드 (탭하면 우측 샘플 미리보기)");
                } else if (st == HeadunitPrefs.TRACK_ANIM_CAROUSEL) {
                    mTrackAnimSubView.setText("앨범 폭 전체 와이드 스와이프 + 오버슈트 안착 (탭하면 미리보기)");
                } else {
                    mTrackAnimSubView.setText("기울어지며 넘겨지는 카드 덱 + 스프링 팝업 (탭하면 미리보기)");
                }
            }
        }
        if (mAutoScreenOffBtn != null) {
            boolean offOn = HeadunitPrefs.isAutoScreenOffEnabled(this);
            mAutoScreenOffBtn.setText(offOn ? "자동 끄기 ON" : "자동 끄기 OFF");
            mAutoScreenOffBtn.setBackground(roundRect(
                    offOn ? getColor(R.color.accent_soft) : getColor(R.color.bg_button),
                    dp(8), offOn ? getColor(R.color.accent) : getColor(R.color.stroke_subtle), 1));
            mAutoScreenOffBtn.setTextColor(offOn ? getColor(R.color.accent) : getColor(R.color.text_secondary));
        }
        if (mExternalDockBtn != null) {
            boolean dockOn = HeadunitPrefs.isExternalDockEnabled(this);
            boolean noOverlap = HeadunitPrefs.isDockNoOverlapEnabled(this);
            boolean hasPerm = Settings.canDrawOverlays(this);
            boolean needPerm = dockOn && !noOverlap && !hasPerm;

            mExternalDockBtn.setText(needPerm ? "권한 허용" : (dockOn ? "하단바 ON" : "하단바 OFF"));
            mExternalDockBtn.setBackground(roundRect(
                    dockOn && !needPerm ? getColor(R.color.accent_soft) : getColor(R.color.bg_button),
                    dp(8), dockOn && !needPerm ? getColor(R.color.accent) : getColor(R.color.stroke_subtle), 1));
            mExternalDockBtn.setTextColor(dockOn && !needPerm ? getColor(R.color.accent) : getColor(R.color.text_secondary));

            if (mDockNoOverlapBtn != null && mDockOverlapBtn != null) {
                boolean activeA = dockOn && noOverlap;
                boolean activeB = dockOn && !noOverlap;
                mDockNoOverlapBtn.setBackground(roundRect(
                        activeA ? getColor(R.color.accent_soft) : getColor(R.color.bg_button),
                        dp(8), activeA ? getColor(R.color.accent) : getColor(R.color.stroke_subtle), 1));
                mDockNoOverlapBtn.setTextColor(activeA ? getColor(R.color.accent) : getColor(R.color.text_secondary));
                mDockOverlapBtn.setBackground(roundRect(
                        activeB ? getColor(R.color.accent_soft) : getColor(R.color.bg_button),
                        dp(8), activeB ? getColor(R.color.accent) : getColor(R.color.stroke_subtle), 1));
                mDockOverlapBtn.setTextColor(activeB ? getColor(R.color.accent) : getColor(R.color.text_secondary));
                mDockNoOverlapBtn.setEnabled(dockOn);
                mDockOverlapBtn.setEnabled(dockOn);
                mDockNoOverlapBtn.setAlpha(dockOn ? 1f : 0.45f);
                mDockOverlapBtn.setAlpha(dockOn ? 1f : 0.45f);
            }
            if (mDockModeSubView != null) {
                if (!dockOn) {
                    mDockModeSubView.setText("외부 앱 하단바가 꺼져 있습니다. (앱별 DPI가 지정된 앱은 전체화면 독립 DPI로 실행됩니다)");
                } else if (noOverlap) {
                    mDockModeSubView.setText("• 런처/지도에서 연 앱의 화면을 하단바 위까지만 배치하여 안내종료·하단 메뉴가 가려지지 않습니다.");
                } else {
                    mDockModeSubView.setText(hasPerm
                            ? "• 전체화면 앱 하단 위에 불투명 ccNC 하단바를 겹쳐 표시합니다. (알림으로 연 앱에도 동일 적용)"
                            : "• '다른 앱 위에 표시' 권한을 허용하면 앱 위 겹침 모드를 사용할 수 있습니다.");
                }
            }
            if (mNmapBridgeBtn != null) {
                boolean svcOn = HeadunitPrefs.isNavBridgeServiceEnabled(this);
                boolean brOn = svcOn && HeadunitPrefs.isNmapBarBridgeEnabled(this);
                boolean usable = dockOn && noOverlap;
                mNmapBridgeBtn.setText(!svcOn ? "접근성 허용" : (brOn ? "통합 ON" : "통합 OFF"));
                mNmapBridgeBtn.setBackground(roundRect(
                        brOn && usable ? getColor(R.color.accent_soft) : getColor(R.color.bg_button),
                        dp(8), brOn && usable ? getColor(R.color.accent) : getColor(R.color.stroke_subtle), 1));
                mNmapBridgeBtn.setTextColor(brOn && usable ? getColor(R.color.accent) : getColor(R.color.text_secondary));
                mNmapBridgeBtn.setEnabled(usable || !svcOn);
                mNmapBridgeBtn.setAlpha(usable || !svcOn ? 1f : 0.45f);
            }
        }
        if (mPerAppDpiSummaryView != null) {
            int cnt = HeadunitPrefs.countCustomPkgDpis(this);
            int sys = HeadunitPrefs.getSystemDpi();
            mPerAppDpiSummaryView.setText(cnt > 0
                    ? ("개별 설정 " + cnt + "개 · 런처/지도 실행 시 앱별 독립 DPI 적용")
                    : ("모든 앱 시스템 기본 (" + sys + " dpi)"));
            mPerAppDpiSummaryView.setTextColor(cnt > 0 ? getColor(R.color.accent) : getColor(R.color.text_secondary));
        }
        mDraftDpi = HeadunitPrefs.getAppDpi(this);
        if (mDpiSeekBar != null) {
            mDpiSeekBar.setProgress(dpiToProgress(mDraftDpi > 0 ? mDraftDpi : HeadunitPrefs.getSystemDpi()));
        }
        updateDpiLabel();
    }

    private String getLocalBtName() {
        try {
            BluetoothManager bm = getSystemService(BluetoothManager.class);
            BluetoothAdapter adapter = bm != null ? bm.getAdapter() : null;
            if (adapter != null && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED) {
                String n = adapter.getName();
                if (n != null && !n.trim().isEmpty()) return n.trim();
            }
        } catch (Throwable ignored) {}
        return "BT 헤드유닛";
    }

    private void showBtNameDialog(TextView alsoUpdate) {
        if (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            requestNeededPermissions();
            Toast.makeText(this, "BLUETOOTH_CONNECT 권한이 필요합니다.", Toast.LENGTH_SHORT).show();
            return;
        }
        EditText et = new EditText(this);
        et.setText(getLocalBtName());
        et.setSelection(et.getText().length());
        et.setHint("예: MY CAR ccNC");
        et.setSingleLine(true);
        et.setPadding(dp(18), dp(14), dp(18), dp(14));
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("블루투스 기기 이름 변경")
                .setView(et)
                .setPositiveButton("저장", (d, w) -> {
                    String raw = et.getText() != null ? et.getText().toString().trim() : "";
                    if (raw.isEmpty()) {
                        Toast.makeText(this, "이름을 입력해 주세요.", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    if (raw.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 200) {
                        Toast.makeText(this, "이름이 너무 깁니다.", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    applyLocalBtName(raw, alsoUpdate);
                })
                .setNegativeButton("취소", null)
                .show();
    }

    private void applyLocalBtName(String newName, TextView alsoUpdate) {
        mBg.execute(() -> {
            boolean ok = false;
            String err = null;
            try {
                BluetoothManager bm = getSystemService(BluetoothManager.class);
                BluetoothAdapter adapter = bm != null ? bm.getAdapter() : null;
                if (adapter == null) {
                    err = "Bluetooth 어댑터 없음";
                } else if (!adapter.isEnabled()) {
                    err = "블루투스가 꺼져 있습니다";
                } else if (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
                    err = "권한 없음";
                } else {
                    ok = adapter.setName(newName);
                    if (!ok) {
                        // Fallback via settings provider (root) using positional arg to avoid shell quoting issues
                        Process p = new ProcessBuilder("su", "-c",
                                "settings put secure bluetooth_name \"$1\"", "_", newName)
                                .redirectErrorStream(true).start();
                        ok = (p.waitFor() == 0);
                        if (!ok) err = "이름 변경 실패";
                    }
                }
            } catch (Throwable t) {
                err = t.getMessage();
            }
            final boolean finalOk = ok;
            final String finalErr = err;
            mMain.post(() -> {
                if (finalOk) {
                    if (mLocalBtNameView != null) mLocalBtNameView.setText(newName);
                    if (alsoUpdate != null) alsoUpdate.setText(newName);
                    Toast.makeText(this, "블루투스 이름 변경됨: " + newName, Toast.LENGTH_SHORT).show();
                } else {
                    Toast.makeText(this, "이름 변경 실패: " + (finalErr != null ? finalErr : "알 수 없음"), Toast.LENGTH_LONG).show();
                }
            });
        });
    }

    private void refreshBondedDevices() {
        if (mLocalBtNameView != null) mLocalBtNameView.setText(getLocalBtName());
        if (mBondedListBox == null && mAutoMacListBox == null) return;
        if (mBondedListBox != null) mBondedListBox.removeAllViews();
        if (mAutoMacListBox != null) mAutoMacListBox.removeAllViews();

        BluetoothManager bm = getSystemService(BluetoothManager.class);
        BluetoothAdapter adapter = bm != null ? bm.getAdapter() : null;
        if (adapter == null || !adapter.isEnabled()
                || checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            if (mBondedListBox != null) mBondedListBox.addView(makeSubText("블루투스가 꺼져 있거나 권한이 필요합니다."));
            return;
        }
        Set<BluetoothDevice> bonded = adapter.getBondedDevices();
        if (bonded == null || bonded.isEmpty()) {
            if (mBondedListBox != null) mBondedListBox.addView(makeSubText("페어링된 기기가 없습니다. '신규 추가'를 눌러 연결하세요."));
            return;
        }
        boolean hfpOn = DeviceStatusProbe.findHfpPhoneAccount(this) != null;
        int num = 1;
        for (BluetoothDevice d : bonded) {
            final String mac = d.getAddress();
            final String name = d.getName() != null ? d.getName() : mac;
            final boolean autoOn = AutoConnectService.isMacEnabled(this, mac);

            // ccNC numbered Device Connection row (pure black, matching D-settings_connection_connect.png)
            if (mBondedListBox != null) {
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(12), dp(15), dp(10), dp(15));
                row.setBackgroundColor(Color.TRANSPARENT);

                TextView idxTv = new TextView(this);
                idxTv.setText(String.valueOf(num++));
                idxTv.setTextColor(getColor(R.color.text_secondary));
                idxTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
                idxTv.setMinWidth(dp(30));
                row.addView(idxTv, wrap());

                TextView nameTv = new TextView(this);
                nameTv.setText(name);
                nameTv.setTextColor(hfpOn ? 0xFF32AFDC : getColor(R.color.text_primary));
                nameTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
                row.addView(nameTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                // HFP & A2DP badges + borderless ≡ menu icon (matches official D-settings_connection_connect.png ①!)
                row.setOnClickListener(v -> {
                    TouchBeep.play(this);
                    AutoConnectService.connectNow(this, mac);
                    Toast.makeText(this, name + " 연결 시도 중...", Toast.LENGTH_SHORT).show();
                });
                row.addView(makeProfileChip(R.drawable.ic_ccnc_phone_outline, hfpOn));
                LinearLayout.LayoutParams mChipLp = new LinearLayout.LayoutParams(dp(56), dp(42));
                mChipLp.leftMargin = dp(8);
                row.addView(makeProfileChip(R.drawable.ic_media, mMediaConnected), mChipLp);

                ImageView rowMenu = new ImageView(this);
                rowMenu.setImageResource(R.drawable.ic_ccnc_menu);
                rowMenu.setColorFilter(0xFF9AA8B6);
                rowMenu.setPadding(dp(10), dp(10), dp(6), dp(10));
                LinearLayout.LayoutParams rmLp = new LinearLayout.LayoutParams(dp(40), dp(40));
                rmLp.leftMargin = dp(10);
                row.addView(rowMenu, rmLp);

                mBondedListBox.addView(row, matchWrap());
                View div = new View(this);
                div.setBackgroundColor(0x1EFFFFFF);
                mBondedListBox.addView(div, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));
            }

            if (mAutoMacListBox != null) {
                LinearLayout aRow = new LinearLayout(this);
                aRow.setOrientation(LinearLayout.HORIZONTAL);
                aRow.setGravity(Gravity.CENTER_VERTICAL);
                aRow.setPadding(dp(16), dp(12), dp(14), dp(12));
                aRow.setBackground(roundRect(getColor(R.color.bg_card_alt), dp(8), getColor(R.color.stroke_subtle), 1));

                LinearLayout dTexts = new LinearLayout(this);
                dTexts.setOrientation(LinearLayout.VERTICAL);
                TextView tv = new TextView(this);
                tv.setText(name);
                tv.setTextColor(getColor(R.color.text_primary));
                tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
                dTexts.addView(tv, wrap());
                TextView macTv = new TextView(this);
                macTv.setText(mac);
                macTv.setTextColor(getColor(R.color.text_muted));
                macTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
                LinearLayout.LayoutParams mLp = wrap();
                mLp.topMargin = dp(2);
                dTexts.addView(macTv, mLp);
                aRow.addView(dTexts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                TextView badge = new TextView(this);
                badge.setText(autoOn ? "ON" : "OFF");
                badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
                badge.setTextColor(autoOn ? getColor(R.color.accent) : getColor(R.color.text_muted));
                badge.setPadding(dp(14), dp(6), dp(14), dp(6));
                badge.setBackground(roundRect(
                        autoOn ? getColor(R.color.accent_soft) : getColor(R.color.bg_button),
                        dp(8), autoOn ? getColor(R.color.accent) : getColor(R.color.stroke_subtle), 1));
                aRow.addView(badge, wrap());

                aRow.setOnClickListener(v -> {
                    AutoConnectService.toggleMacEnabled(this, mac);
                    refreshBondedDevices();
                });
                LinearLayout.LayoutParams alp = matchWrap();
                alp.topMargin = dp(8);
                mAutoMacListBox.addView(aRow, alp);
            }
        }
    }

    private View makeProfileChip(int iconRes, boolean active) {
        LinearLayout c = new LinearLayout(this);
        c.setGravity(Gravity.CENTER);
        c.setBackground(roundRect(active ? 0xFF1B7D99 : 0xFF232A32, dp(6), Color.TRANSPARENT, 0));
        ImageView iv = new ImageView(this);
        iv.setImageResource(iconRes);
        iv.setColorFilter(active ? Color.WHITE : getColor(R.color.text_muted));
        c.addView(iv, new LinearLayout.LayoutParams(dp(20), dp(20)));
        c.setLayoutParams(new LinearLayout.LayoutParams(dp(56), dp(42)));
        return c;
    }

    private void refreshPhoneData() {
        refreshStatusBadges();
        mBg.execute(() -> {
            // Load deduplicated recent calls
            List<String[]> recents = new ArrayList<>();
            if (checkSelfPermission(Manifest.permission.READ_CALL_LOG) == PackageManager.PERMISSION_GRANTED) {
                HashSet<String> seen = new HashSet<>();
                SimpleDateFormat fmt = new SimpleDateFormat("MM-dd HH:mm", Locale.KOREA);
                try (Cursor c = getContentResolver().query(
                        CallLog.Calls.CONTENT_URI,
                        new String[]{CallLog.Calls.NUMBER, CallLog.Calls.CACHED_NAME, CallLog.Calls.DATE, CallLog.Calls.TYPE},
                        null, null, CallLog.Calls.DATE + " DESC")) {
                    if (c != null) {
                        while (c.moveToNext() && recents.size() < 20) {
                            String number = c.getString(0);
                            String name = c.getString(1);
                            long date = c.getLong(2);
                            int type = c.getInt(3);
                            String digits = number != null ? number.replaceAll("[^0-9+*#]", "") : "";
                            if (!seen.add(digits + "|" + (date / 60000L) + "|" + type)) continue;
                            if ((name == null || name.trim().isEmpty()) && number != null && !number.isEmpty()) {
                                CallStateHub.ContactInfo ci = CallStateHub.lookupContact(this, number);
                                if (ci != null) name = ci.name;
                            }
                            String typeStr = type == CallLog.Calls.INCOMING_TYPE ? "수신"
                                    : (type == CallLog.Calls.OUTGOING_TYPE ? "발신" : "부재중");
                            recents.add(new String[]{
                                    (name != null && !name.isEmpty()) ? name : (number != null ? number : "알 수 없음"),
                                    (name != null && !name.isEmpty() && number != null ? number + " · " : "")
                                            + typeStr + " · " + fmt.format(new Date(date)),
                                    number != null ? number : ""
                            });
                        }
                    }
                } catch (Throwable ignored) {}
            }

            // Load PBAP Contacts when Contacts tab active or cache empty
            List<String[]> contacts = null;
            if ((mPhoneTab == PHONE_TAB_CONTACTS || mAllContacts.isEmpty())
                    && checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED) {
                contacts = new ArrayList<>();
                HashSet<String> cSeen = new HashSet<>();
                try (Cursor c = getContentResolver().query(
                        ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                        new String[]{ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER},
                        null, null, ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " ASC")) {
                    if (c != null) {
                        while (c.moveToNext() && contacts.size() < 800) {
                            String name = c.getString(0);
                            String num = c.getString(1);
                            if (num == null || num.trim().isEmpty()) continue;
                            String label = (name != null && !name.trim().isEmpty()) ? name.trim() : num.trim();
                            String digits = num.replaceAll("[^0-9+*#]", "");
                            if (!cSeen.add(label + "|" + digits)) continue;
                            contacts.add(new String[]{label, num.trim()});
                        }
                    }
                } catch (Throwable ignored) {}
            }

            final List<String[]> frequent = new ArrayList<>();
            if (!recents.isEmpty()) {
                java.util.LinkedHashMap<String, Integer> freqCount = new java.util.LinkedHashMap<>();
                java.util.LinkedHashMap<String, String[]> freqBest = new java.util.LinkedHashMap<>();
                for (String[] r : recents) {
                    String num = r[2] != null ? r[2] : "";
                    String key = num.replaceAll("[^0-9+*#]", "");
                    if (key.isEmpty()) key = r[0];
                    freqCount.put(key, freqCount.getOrDefault(key, 0) + 1);
                    if (!freqBest.containsKey(key)) freqBest.put(key, r);
                }
                List<String> keysSorted = new ArrayList<>(freqCount.keySet());
                keysSorted.sort((a, b) -> Integer.compare(freqCount.get(b), freqCount.get(a)));
                for (String k : keysSorted) {
                    String[] orig = freqBest.get(k);
                    String fmtNum = CallStateHub.formatPhoneNumber(orig[2]);
                    String dispName = orig[0];
                    String subNum = !fmtNum.isEmpty() ? fmtNum : orig[2];
                    frequent.add(new String[]{dispName, subNum, orig[2]});
                    if (frequent.size() >= 6) break;
                }
            }

            final List<String[]> finalContacts = contacts;
            mMain.post(() -> {
                populateFrequentBox(mKeypadRecentBox, frequent, 3);
                populateRecentsBox(mFullRecentsBox, recents, 20);
                if (finalContacts != null) {
                    mAllContacts.clear();
                    mAllContacts.addAll(finalContacts);
                    String q = mContactSearchInput != null && mContactSearchInput.getText() != null
                            ? mContactSearchInput.getText().toString() : "";
                    renderContactsList(q);
                }
            });
        });
    }

    private void openMessagesApp() {
        TouchBeep.play(this);
        try {
            Intent i = new Intent(Intent.ACTION_MAIN);
            i.addCategory(Intent.CATEGORY_APP_MESSAGING);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Throwable t) {
            Toast.makeText(this, "메시지 앱을 열 수 없습니다.", Toast.LENGTH_SHORT).show();
        }
    }

    private void populateFrequentBox(LinearLayout box, List<String[]> rows, int max) {
        if (box == null) return;
        box.removeAllViews();
        if (rows.isEmpty()) {
            box.addView(makeSubText("자주 통화한 번호가 없습니다."));
            return;
        }
        int n = Math.min(rows.size(), max);
        for (int i = 0; i < n; i++) {
            final String[] r = rows.get(i);
            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setPadding(dp(2), dp(9), dp(6), dp(9));
            item.setOnClickListener(v -> {
                TouchBeep.play(this);
                if (r[2] != null && !r[2].isEmpty()) {
                    mDialBuf.setLength(0);
                    mDialBuf.append(r[2]);
                    if (mDialNumberView != null) mDialNumberView.setText(CallStateHub.formatPhoneNumber(r[2]));
                }
            });

            String pDigits = r[0] != null ? r[0].replaceAll("[^0-9]", "") : "";
            String rDigits = r[2] != null ? r[2].replaceAll("[^0-9]", "") : "";
            boolean isUnnamedNumber = !rDigits.isEmpty() && pDigits.equals(rDigits);

            TextView t1 = new TextView(this);
            t1.setText(isUnnamedNumber ? r[1] : r[0]);
            t1.setTextColor(0xFFEAF0F5);
            t1.setTextSize(TypedValue.COMPLEX_UNIT_SP, 19.5f);
            t1.setTypeface(mLightTf);
            t1.setFontFeatureSettings("tnum");
            t1.setSingleLine(true);
            t1.setEllipsize(TextUtils.TruncateAt.END);
            item.addView(t1, matchWrap());

            if (!isUnnamedNumber) {
                TextView t2 = new TextView(this);
                t2.setText(r[1]);
                t2.setTextColor(0xFF8C97A4);
                t2.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
                t2.setFontFeatureSettings("tnum");
                t2.setSingleLine(true);
                LinearLayout.LayoutParams t2Lp = matchWrap();
                t2Lp.topMargin = dp(2);
                item.addView(t2, t2Lp);
            }

            box.addView(item, matchWrap());
            if (i < n - 1) {
                View d = new View(this);
                d.setBackgroundColor(0x1EFFFFFF);
                box.addView(d, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1))));
            }
        }
    }

    private void populateRecentsBox(LinearLayout box, List<String[]> rows, int max) {
        if (box == null) return;
        box.removeAllViews();
        if (rows.isEmpty()) {
            box.addView(makeSubText("통화 기록이 없습니다."));
            return;
        }
        int n = Math.min(rows.size(), max);
        for (int i = 0; i < n; i++) {
            String[] r = rows.get(i);
            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setPadding(dp(8), dp(9), dp(8), dp(9));
            TextView t1 = new TextView(this);
            t1.setText(r[0]);
            t1.setTextColor(getColor(R.color.text_primary));
            t1.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
            TextView t2 = new TextView(this);
            t2.setText(r[1]);
            t2.setTextColor(getColor(R.color.text_secondary));
            t2.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            item.addView(t1);
            item.addView(t2);
            final String dial = r[2];
            item.setOnClickListener(v -> {
                if (!dial.isEmpty()) {
                    mDialBuf.setLength(0);
                    mDialBuf.append(dial);
                    if (mDialNumberView != null) mDialNumberView.setText(dial);
                    selectPhoneTab(PHONE_TAB_KEYPAD);
                }
            });
            box.addView(item, matchWrap());
            View div = new View(this);
            div.setBackgroundColor(0x16FFFFFF);
            box.addView(div, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));
        }
    }

    private void renderContactsList(String query) {
        if (mContactsListBox == null) return;
        mContactsListBox.removeAllViews();
        String q = query != null ? query.trim().toLowerCase(Locale.KOREA) : "";
        int shown = 0;
        for (String[] c : mAllContacts) {
            if (!q.isEmpty() && !c[0].toLowerCase(Locale.KOREA).contains(q) && !c[1].contains(q)) {
                continue;
            }
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(6), dp(10), dp(8), dp(10));
            row.setTag(c[0]);

            TextView nameTv = new TextView(this);
            nameTv.setText(c[0]);
            nameTv.setTextColor(getColor(R.color.text_primary));
            nameTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
            row.addView(nameTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView numTv = new TextView(this);
            numTv.setText(c[1]);
            numTv.setTextColor(getColor(R.color.text_secondary));
            numTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            row.addView(numTv, wrap());

            final String dial = c[1];
            row.setOnClickListener(v -> {
                mDialBuf.setLength(0);
                mDialBuf.append(dial);
                if (mDialNumberView != null) mDialNumberView.setText(dial);
                selectPhoneTab(PHONE_TAB_KEYPAD);
            });
            mContactsListBox.addView(row, matchWrap());
            View div = new View(this);
            div.setBackgroundColor(0x16FFFFFF);
            mContactsListBox.addView(div, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));
            shown++;
        }
        if (mContactsHeader != null) mContactsHeader.setText("전체 목록 (" + shown + ")");
        if (shown == 0) mContactsListBox.addView(makeSubText("일치하는 연락처가 없습니다."));
    }

    private void jumpContactTo(String ch) {
        if (mContactsListBox == null || mContactsScroll == null) return;
        for (int i = 0; i < mContactsListBox.getChildCount(); i++) {
            View child = mContactsListBox.getChildAt(i);
            Object tag = child.getTag();
            if (!(tag instanceof String)) continue;
            String name = (String) tag;
            if (name.isEmpty()) continue;
            String lead = initialBucket(name.charAt(0));
            if (lead.compareTo(ch) >= 0 || "#".equals(ch)) {
                mContactsScroll.smoothScrollTo(0, child.getTop());
                return;
            }
        }
    }

    private String initialBucket(char c) {
        if (c >= 0xAC00 && c <= 0xD7A3) {
            String[] cho = {"ㄱ","ㄲ","ㄴ","ㄷ","ㄸ","ㄹ","ㅁ","ㅂ","ㅃ","ㅅ","ㅆ","ㅇ","ㅈ","ㅉ","ㅊ","ㅋ","ㅌ","ㅍ","ㅎ"};
            return cho[(c - 0xAC00) / 588];
        }
        char u = Character.toUpperCase(c);
        if (u >= 'A' && u <= 'Z') return String.valueOf(u);
        return "#";
    }

    private void toggleKeepScreenOn() {
        mKeepScreenOn = !mKeepScreenOn;
        if (mKeepScreenOn) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            if (mKeepScreenBtn != null) mKeepScreenBtn.setText("화면 유지 ON");
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            if (mKeepScreenBtn != null) mKeepScreenBtn.setText("화면 유지 OFF");
        }
    }

    private void makeDiscoverable() {
        try {
            Intent i = new Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE);
            i.putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 300);
            startActivityForResult(i, REQ_DISCOVERABLE);
        } catch (Throwable t) {
            Toast.makeText(this, "페어링 대기 요청 실패: " + t.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private boolean shouldEmbedLiveNaver() {
        return HeadunitPrefs.isHomeLiveNaverEnabled(this)
                && HeadunitPrefs.isNaverSafeDriveEnabled(this)
                && HeadunitPrefs.NAVER_MAP_PKG.equals(HeadunitPrefs.resolveBestMapPkg(this));
    }

    private void launchExternalApp(HeadunitPrefs.AppEntry entry) {
        if (entry == null) return;
        String pkg = entry.packageName;
        if (HeadunitPrefs.shouldUseExternalContainer(this, pkg)) {
            boolean isNaverSafe = HeadunitPrefs.NAVER_MAP_PKG.equals(pkg)
                    && HeadunitPrefs.isNaverSafeDriveEnabled(this);
            String uri = isNaverSafe ? ("nmap://navigation?appname=" + getPackageName()) : "";
            boolean forceSafe = isNaverSafe && !NavBridgeService.isSafeDriveOrRouteActive();
            ExternalAppActivity.launch(this, pkg, entry.activityName, uri, entry.label, forceSafe);
        } else {
            HeadunitPrefs.launchApp(this, entry);
        }
    }

    private void showPerAppDpiListDialog() {
        mBg.execute(() -> {
            List<HeadunitPrefs.AppEntry> apps = HeadunitPrefs.loadLauncherApps(this);
            mMain.post(() -> {
                LinearLayout panel = new LinearLayout(this);
                panel.setOrientation(LinearLayout.VERTICAL);
                panel.setBackground(roundRect(0xFF131B24, dp(10), 0x33FFFFFF, 1));
                panel.setPadding(dp(18), dp(14), dp(18), dp(14));

                LinearLayout hdr = new LinearLayout(this);
                hdr.setOrientation(LinearLayout.HORIZONTAL);
                hdr.setGravity(Gravity.CENTER_VERTICAL);
                TextView title = new TextView(this);
                title.setText("앱별 DPI 설정");
                title.setTextColor(getColor(R.color.text_primary));
                title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
                hdr.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                TextView sysHint = new TextView(this);
                sysHint.setText("시스템 기본 " + HeadunitPrefs.getSystemDpi() + " dpi");
                sysHint.setTextColor(getColor(R.color.text_muted));
                sysHint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
                hdr.addView(sysHint, wrap());
                panel.addView(hdr, matchWrap());

                EditText search = new EditText(this);
                search.setHint("앱 이름 또는 패키지 검색...");
                search.setHintTextColor(getColor(R.color.text_muted));
                search.setTextColor(getColor(R.color.text_primary));
                search.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
                search.setSingleLine(true);
                search.setPadding(dp(12), dp(8), dp(12), dp(8));
                search.setBackground(roundRect(0xFF0D131A, dp(6), getColor(R.color.stroke_subtle), 1));
                LinearLayout.LayoutParams sLp = matchWrap();
                sLp.topMargin = dp(10);
                panel.addView(search, sLp);

                ScrollView sv = new ScrollView(this);
                LinearLayout listBox = new LinearLayout(this);
                listBox.setOrientation(LinearLayout.VERTICAL);
                sv.addView(listBox, matchWrap());
                int maxListH = Math.min(dp(175), Math.max(dp(120),
                        getResources().getDisplayMetrics().heightPixels - dp(215)));
                LinearLayout.LayoutParams svLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, maxListH);
                svLp.topMargin = dp(8);
                panel.addView(sv, svLp);

                final Runnable[] renderRef = new Runnable[1];
                renderRef[0] = () -> {
                    listBox.removeAllViews();
                    String q = search.getText() != null ? search.getText().toString().trim().toLowerCase(Locale.KOREA) : "";
                    int shown = 0;
                    for (HeadunitPrefs.AppEntry app : apps) {
                        if (!q.isEmpty()
                                && !app.label.toLowerCase(Locale.KOREA).contains(q)
                                && !app.packageName.toLowerCase(Locale.US).contains(q)) {
                            continue;
                        }
                        int curDpi = HeadunitPrefs.getPkgDpi(this, app.packageName);
                        LinearLayout row = new LinearLayout(this);
                        row.setOrientation(LinearLayout.HORIZONTAL);
                        row.setGravity(Gravity.CENTER_VERTICAL);
                        row.setPadding(dp(10), dp(8), dp(10), dp(8));
                        row.setBackground(roundRect(getColor(R.color.bg_card_alt), dp(7),
                                curDpi > 0 ? getColor(R.color.accent) : getColor(R.color.stroke_subtle), 1));

                        ImageView iv = new ImageView(this);
                        if (app.icon != null) iv.setImageDrawable(app.icon);
                        else iv.setImageResource(R.drawable.ic_launcher);
                        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
                        row.addView(iv, new LinearLayout.LayoutParams(dp(28), dp(28)));

                        LinearLayout texts = new LinearLayout(this);
                        texts.setOrientation(LinearLayout.VERTICAL);
                        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                        tLp.leftMargin = dp(10);
                        TextView nameTv = new TextView(this);
                        nameTv.setText(app.label);
                        nameTv.setTextColor(getColor(R.color.text_primary));
                        nameTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
                        nameTv.setMaxLines(1);
                        nameTv.setEllipsize(TextUtils.TruncateAt.END);
                        texts.addView(nameTv, matchWrap());
                        TextView pkgTv = new TextView(this);
                        pkgTv.setText(app.packageName);
                        pkgTv.setTextColor(getColor(R.color.text_muted));
                        pkgTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f);
                        pkgTv.setMaxLines(1);
                        pkgTv.setEllipsize(TextUtils.TruncateAt.END);
                        texts.addView(pkgTv, matchWrap());
                        row.addView(texts, tLp);

                        TextView badge = new TextView(this);
                        badge.setText(curDpi > 0 ? (curDpi + " dpi") : "기본");
                        badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
                        badge.setTextColor(curDpi > 0 ? getColor(R.color.accent) : getColor(R.color.text_secondary));
                        badge.setPadding(dp(10), dp(4), dp(10), dp(4));
                        badge.setBackground(roundRect(
                                curDpi > 0 ? getColor(R.color.accent_soft) : getColor(R.color.bg_button),
                                dp(6), curDpi > 0 ? getColor(R.color.accent) : getColor(R.color.stroke_subtle), 1));
                        row.addView(badge, wrap());

                        row.setOnClickListener(v -> showSingleAppDpiDialog(app, () -> {
                            renderRef[0].run();
                            refreshMapSettingsLabels();
                        }));
                        LinearLayout.LayoutParams rLp = matchWrap();
                        rLp.topMargin = dp(6);
                        listBox.addView(row, rLp);
                        shown++;
                    }
                    if (shown == 0) {
                        TextView empty = makeSubText("검색 결과가 없습니다.");
                        empty.setPadding(dp(6), dp(16), dp(6), dp(16));
                        listBox.addView(empty, matchWrap());
                    }
                };
                renderRef[0].run();

                search.addTextChangedListener(new TextWatcher() {
                    @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
                    @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                        renderRef[0].run();
                    }
                    @Override public void afterTextChanged(Editable s) {}
                });

                TextView note = new TextView(this);
                note.setText("• 런처/지도에서 실행한 앱에만 개별 DPI가 적용됩니다. (시스템 UI·타 앱 영향 없음)");
                note.setTextColor(getColor(R.color.text_muted));
                note.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
                note.setMaxLines(1);
                note.setEllipsize(TextUtils.TruncateAt.END);
                LinearLayout.LayoutParams nLp = matchWrap();
                nLp.topMargin = dp(6);
                panel.addView(note, nLp);

                AlertDialog dlg = new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_NoActionBar)
                        .setView(panel)
                        .create();

                Button closeBtn = makeFlatBtn("닫기", getColor(R.color.bg_button), getColor(R.color.text_primary), 13);
                closeBtn.setOnClickListener(v -> dlg.dismiss());
                LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(36));
                cLp.topMargin = dp(8);
                panel.addView(closeBtn, cLp);
                dlg.show();
                styleWideDialog(dlg, 620);
            });
        });
    }

    private void showSingleAppDpiDialog(HeadunitPrefs.AppEntry app, Runnable onChanged) {
        final int sysDpi = HeadunitPrefs.getSystemDpi();
        final int[] draft = {HeadunitPrefs.getPkgDpi(this, app.packageName)};

        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackground(roundRect(0xFF131B24, dp(10), 0x33FFFFFF, 1));
        panel.setPadding(dp(20), dp(16), dp(20), dp(14));

        LinearLayout hdr = new LinearLayout(this);
        hdr.setOrientation(LinearLayout.HORIZONTAL);
        hdr.setGravity(Gravity.CENTER_VERTICAL);
        ImageView iv = new ImageView(this);
        if (app.icon != null) iv.setImageDrawable(app.icon);
        else iv.setImageResource(R.drawable.ic_launcher);
        hdr.addView(iv, new LinearLayout.LayoutParams(dp(30), dp(30)));
        LinearLayout hTexts = new LinearLayout(this);
        hTexts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams htLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        htLp.leftMargin = dp(10);
        TextView title = new TextView(this);
        title.setText(app.label + " DPI");
        title.setTextColor(getColor(R.color.text_primary));
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        hTexts.addView(title, wrap());
        TextView sub = new TextView(this);
        sub.setText("기본값: 시스템 " + sysDpi + " dpi");
        sub.setTextColor(getColor(R.color.text_muted));
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        hTexts.addView(sub, wrap());
        hdr.addView(hTexts, htLp);

        TextView valTv = new TextView(this);
        valTv.setTextColor(getColor(R.color.accent));
        valTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        valTv.setFontFeatureSettings("tnum");
        hdr.addView(valTv, wrap());
        panel.addView(hdr, matchWrap());

        Runnable syncVal = () -> valTv.setText(draft[0] <= 0 ? ("기본 (" + sysDpi + ")") : (draft[0] + " dpi"));
        syncVal.run();

        LinearLayout slRow = new LinearLayout(this);
        slRow.setOrientation(LinearLayout.HORIZONTAL);
        slRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams srLp = matchWrap();
        srLp.topMargin = dp(12);

        SeekBar sb = new SeekBar(this);
        sb.setMax((HeadunitPrefs.DPI_MAX - HeadunitPrefs.DPI_MIN) / 10);
        sb.setProgress(dpiToProgress(draft[0] > 0 ? draft[0] : sysDpi));
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (fromUser) {
                    draft[0] = HeadunitPrefs.DPI_MIN + progress * 10;
                    syncVal.run();
                }
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });

        Button minusBtn = makeFlatBtn("-10", getColor(R.color.bg_button), getColor(R.color.text_primary), 12);
        minusBtn.setOnClickListener(v -> {
            int base = draft[0] > 0 ? draft[0] : sysDpi;
            draft[0] = Math.max(HeadunitPrefs.DPI_MIN, Math.min(HeadunitPrefs.DPI_MAX, base - 10));
            sb.setProgress(dpiToProgress(draft[0]));
            syncVal.run();
        });
        slRow.addView(minusBtn, wrap());

        LinearLayout.LayoutParams sbLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        sbLp.leftMargin = dp(8);
        sbLp.rightMargin = dp(8);
        slRow.addView(sb, sbLp);

        Button plusBtn = makeFlatBtn("+10", getColor(R.color.bg_button), getColor(R.color.text_primary), 12);
        plusBtn.setOnClickListener(v -> {
            int base = draft[0] > 0 ? draft[0] : sysDpi;
            draft[0] = Math.max(HeadunitPrefs.DPI_MIN, Math.min(HeadunitPrefs.DPI_MAX, base + 10));
            sb.setProgress(dpiToProgress(draft[0]));
            syncVal.run();
        });
        slRow.addView(plusBtn, wrap());
        panel.addView(slRow, srLp);

        int[][] presetRows = {{0, 120, 160, 200}, {240, 320, 400, 480}};
        String[][] presetLabels = {{"시스템 기본", "120", "160", "200"}, {"240", "320", "400", "480"}};
        for (int r = 0; r < presetRows.length; r++) {
            LinearLayout pr = new LinearLayout(this);
            pr.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams prLp = matchWrap();
            prLp.topMargin = dp(8);
            for (int c = 0; c < presetRows[r].length; c++) {
                final int v = presetRows[r][c];
                Button pb = makeFlatBtn(presetLabels[r][c], getColor(R.color.bg_button), getColor(R.color.text_secondary), 11.5f);
                pb.setPadding(dp(4), dp(4), dp(4), dp(4));
                pb.setOnClickListener(view -> {
                    draft[0] = v;
                    sb.setProgress(dpiToProgress(v > 0 ? v : sysDpi));
                    syncVal.run();
                });
                LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(0, dp(34), 1f);
                if (c > 0) pLp.leftMargin = dp(6);
                pr.addView(pb, pLp);
            }
            panel.addView(pr, prLp);
        }

        AlertDialog dlg = new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_NoActionBar)
                .setView(panel)
                .create();

        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams bLp = matchWrap();
        bLp.topMargin = dp(12);

        Button cancelBtn = makeFlatBtn("취소", getColor(R.color.bg_button), getColor(R.color.text_secondary), 13);
        cancelBtn.setOnClickListener(v -> dlg.dismiss());
        btnRow.addView(cancelBtn, new LinearLayout.LayoutParams(0, dp(38), 1f));

        Button resetBtn = makeFlatBtn("기본값", getColor(R.color.bg_button), getColor(R.color.text_primary), 13);
        resetBtn.setOnClickListener(v -> {
            HeadunitPrefs.setPkgDpi(this, app.packageName, 0);
            if (onChanged != null) onChanged.run();
            dlg.dismiss();
        });
        LinearLayout.LayoutParams rsLp = new LinearLayout.LayoutParams(0, dp(38), 1f);
        rsLp.leftMargin = dp(8);
        btnRow.addView(resetBtn, rsLp);

        Button saveBtn = makeFlatBtn("저장", getColor(R.color.accent_soft), getColor(R.color.accent), 13);
        saveBtn.setOnClickListener(v -> {
            HeadunitPrefs.setPkgDpi(this, app.packageName, draft[0]);
            if (onChanged != null) onChanged.run();
            dlg.dismiss();
        });
        LinearLayout.LayoutParams svbLp = new LinearLayout.LayoutParams(0, dp(38), 1f);
        svbLp.leftMargin = dp(8);
        btnRow.addView(saveBtn, svbLp);

        panel.addView(btnRow, bLp);
        dlg.show();
        styleWideDialog(dlg, 520);
    }

    private void styleWideDialog(AlertDialog dlg, int targetWidthDp) {
        if (dlg == null || dlg.getWindow() == null) return;
        dlg.getWindow().setBackgroundDrawableResource(android.R.color.transparent);
        int maxW = Math.max(dp(320), getResources().getDisplayMetrics().widthPixels - dp(40));
        int w = Math.min(dp(targetWidthDp), maxW);
        dlg.getWindow().setLayout(w, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private void openMapFromCard() {
        String pkg = HeadunitPrefs.resolveBestMapPkg(this);
        boolean isNaverSafe = HeadunitPrefs.NAVER_MAP_PKG.equals(pkg)
                && HeadunitPrefs.isNaverSafeDriveEnabled(this);
        String uri = isNaverSafe ? ("nmap://navigation?appname=" + getPackageName()) : "";
        boolean forceSafe = isNaverSafe && !NavBridgeService.isSafeDriveOrRouteActive();
        if (!pkg.isEmpty() && HeadunitPrefs.shouldUseExternalContainer(this, pkg)) {
            ExternalAppActivity.launch(this, pkg, "", uri, HeadunitPrefs.getAppLabel(this, pkg), forceSafe);
            return;
        }
        if (shouldEmbedLiveNaver() && LiveDisplayBridge.isCardReady() && !forceSafe) {
            LiveDisplayBridge.moveNaverToDisplay0();
        } else {
            HeadunitPrefs.launchMapFullscreen(this);
        }
    }

    private void refreshQuickDestButtons() {
        if (mHomeNavHomeBtn != null) {
            CcncSearchStore.PlaceItem h = CcncSearchStore.getHome(this);
            mHomeNavHomeBtn.setAlpha(h != null ? 1.0f : 0.80f);
        }
        if (mHomeNavOfficeBtn != null) {
            CcncSearchStore.PlaceItem o = CcncSearchStore.getOffice(this);
            mHomeNavOfficeBtn.setAlpha(o != null ? 1.0f : 0.80f);
        }
    }

    private void handleQuickDestTap(boolean isHome) {
        CcncSearchStore.PlaceItem dest = isHome
                ? CcncSearchStore.getHome(this)
                : CcncSearchStore.getOffice(this);
        if (dest == null) {
            showQuickDestDialog(isHome);
            return;
        }
        launchQuickDest(isHome, dest);
    }

    private void launchQuickDest(boolean isHome, CcncSearchStore.PlaceItem dest) {
        String label = isHome ? "우리집" : "사무실";
        String uri;
        if (dest.hasCoords()) {
            uri = "nmap://navigation?dlat=" + String.format(Locale.US, "%.6f", dest.lat)
                    + "&dlng=" + String.format(Locale.US, "%.6f", dest.lng)
                    + "&dname=" + Uri.encode(dest.name)
                    + "&appname=" + getPackageName();
        } else {
            String q = !dest.address.isEmpty() ? dest.address : dest.name;
            uri = "nmap://search?query=" + Uri.encode(q)
                    + "&appname=" + getPackageName();
        }
        Toast.makeText(this, label + " 경로 탐색: " + dest.name, Toast.LENGTH_SHORT).show();
        ExternalAppActivity.launchDestination(this, uri, false);
    }

    private void showQuickDestDialog(boolean isHome) {
        final String label = isHome ? "우리집" : "사무실";
        final CcncSearchStore.PlaceItem current = isHome
                ? CcncSearchStore.getHome(this)
                : CcncSearchStore.getOffice(this);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(roundRect(0xFF1E252F, dp(14), 0x33FFFFFF, dp(1)));
        box.setPadding(dp(20), dp(16), dp(20), dp(14));

        LinearLayout hdr = new LinearLayout(this);
        hdr.setOrientation(LinearLayout.HORIZONTAL);
        hdr.setGravity(Gravity.CENTER_VERTICAL);
        ImageView icon = new ImageView(this);
        icon.setImageResource(isHome ? R.drawable.ic_ccnc_nav_home : R.drawable.ic_ccnc_nav_office);
        icon.setColorFilter(0xFF40B4DA);
        LinearLayout.LayoutParams icLp = new LinearLayout.LayoutParams(dp(22), dp(22));
        icLp.rightMargin = dp(8);
        hdr.addView(icon, icLp);
        TextView title = new TextView(this);
        title.setText(label + " 바로 안내 설정");
        title.setTextColor(0xFFF1F5F8);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        hdr.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        box.addView(hdr, matchWrap());

        TextView curTv = new TextView(this);
        if (current != null) {
            String sub = current.address.isEmpty() ? current.name : (current.name + " · " + current.address);
            curTv.setText("현재 등록: " + sub);
            curTv.setTextColor(0xFF7CE8B9);
        } else {
            curTv.setText("주소·장소명을 입력하거나 아래 등록/최근 목적지에서 선택하세요.");
            curTv.setTextColor(0xFF99A5B2);
        }
        curTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        curTv.setSingleLine(true);
        curTv.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams cLp = matchWrap();
        cLp.topMargin = dp(6);
        box.addView(curTv, cLp);

        EditText input = new EditText(this);
        input.setHint(isHome ? "예: 서울 강남구 테헤란로 123" : "예: 현대모터스튜디오 고양");
        input.setHintTextColor(0xFF636F7D);
        input.setTextColor(0xFFF1F5F8);
        input.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        input.setSingleLine(true);
        input.setPadding(dp(12), dp(8), dp(12), dp(8));
        input.setBackground(roundRect(0xFF131920, dp(8), 0x26FFFFFF, dp(1)));
        if (current != null) input.setText(current.address.isEmpty() ? current.name : current.address);
        LinearLayout.LayoutParams inLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(40));
        inLp.topMargin = dp(10);
        box.addView(input, inLp);

        // Quick-pick from saved places & recent destinations (keeps exact lat/lng!)
        List<CcncSearchStore.PlaceItem> candidates = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (CcncSearchStore.PlaceItem p : CcncSearchStore.getSaved(this)) {
            if (seen.add(p.key())) candidates.add(p);
        }
        for (CcncSearchStore.PlaceItem p : CcncSearchStore.getRecents(this)) {
            if (seen.add(p.key())) candidates.add(p);
            if (candidates.size() >= 10) break;
        }

        final AlertDialog dlg = new AlertDialog.Builder(this)
                .setView(box)
                .create();

        if (!candidates.isEmpty()) {
            TextView pickHdr = new TextView(this);
            pickHdr.setText("등록 지점 · 최근 목적지에서 선택");
            pickHdr.setTextColor(0xFF99A5B2);
            pickHdr.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
            LinearLayout.LayoutParams phLp = matchWrap();
            phLp.topMargin = dp(10);
            phLp.bottomMargin = dp(4);
            box.addView(pickHdr, phLp);

            ScrollView sv = new ScrollView(this);
            LinearLayout list = new LinearLayout(this);
            list.setOrientation(LinearLayout.VERTICAL);
            for (final CcncSearchStore.PlaceItem item : candidates) {
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.VERTICAL);
                row.setPadding(dp(10), dp(7), dp(10), dp(7));
                GradientDrawable rNorm = roundRect(0xFF141B23, dp(7), 0x1AFFFFFF, dp(1));
                GradientDrawable rPress = roundRect(0xFF142B35, dp(7), 0xFF32AFDC, dp(1));
                StateListDrawable rs = new StateListDrawable();
                rs.addState(new int[]{android.R.attr.state_pressed}, rPress);
                rs.addState(new int[]{}, rNorm);
                row.setBackground(rs);
                row.setOnClickListener(v -> {
                    TouchBeep.play(this);
                    if (isHome) CcncSearchStore.setHome(this, item);
                    else CcncSearchStore.setOffice(this, item);
                    refreshQuickDestButtons();
                    Toast.makeText(this, label + " 저장됨: " + item.name, Toast.LENGTH_SHORT).show();
                    dlg.dismiss();
                });

                TextView nm = new TextView(this);
                nm.setText(item.name);
                nm.setTextColor(0xFFF1F5F8);
                nm.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
                nm.setSingleLine(true);
                nm.setEllipsize(TextUtils.TruncateAt.END);
                row.addView(nm, matchWrap());

                if (!item.address.isEmpty()) {
                    TextView ad = new TextView(this);
                    ad.setText(item.address);
                    ad.setTextColor(0xFF7B8794);
                    ad.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
                    ad.setSingleLine(true);
                    ad.setEllipsize(TextUtils.TruncateAt.END);
                    row.addView(ad, matchWrap());
                }
                LinearLayout.LayoutParams rlLp = matchWrap();
                rlLp.bottomMargin = dp(4);
                list.addView(row, rlLp);
            }
            sv.addView(list, matchWrap());
            int maxListH = dp(126);
            box.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, maxListH));
        }

        LinearLayout btns = new LinearLayout(this);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams btLp = matchWrap();
        btLp.topMargin = dp(12);

        if (current != null) {
            Button delBtn = makeFlatBtn("삭제", 0xFF3A1A1E, 0xFFFF8A8A, 12f);
            delBtn.setOnClickListener(v -> {
                TouchBeep.play(this);
                if (isHome) CcncSearchStore.clearHome(this);
                else CcncSearchStore.clearOffice(this);
                refreshQuickDestButtons();
                Toast.makeText(this, label + " 설정을 삭제했습니다.", Toast.LENGTH_SHORT).show();
                dlg.dismiss();
            });
            LinearLayout.LayoutParams dlLp = new LinearLayout.LayoutParams(0, dp(36), 0.8f);
            dlLp.rightMargin = dp(8);
            btns.addView(delBtn, dlLp);
        }

        Button cancelBtn = makeFlatBtn("취소", getColor(R.color.bg_button), getColor(R.color.text_secondary), 12f);
        cancelBtn.setOnClickListener(v -> dlg.dismiss());
        LinearLayout.LayoutParams clLp = new LinearLayout.LayoutParams(0, dp(36), 1f);
        clLp.rightMargin = dp(8);
        btns.addView(cancelBtn, clLp);

        Button saveBtn = makeFlatBtn("저장", getColor(R.color.accent_soft), getColor(R.color.accent), 12f);
        saveBtn.setOnClickListener(v -> {
            TouchBeep.play(this);
            String q = input.getText().toString().trim();
            if (q.isEmpty()) {
                Toast.makeText(this, "주소 또는 장소명을 입력해 주세요.", Toast.LENGTH_SHORT).show();
                return;
            }
            CcncSearchStore.PlaceItem item = new CcncSearchStore.PlaceItem(
                    "", label, q, label, "", 0.0, 0.0, System.currentTimeMillis());
            if (isHome) CcncSearchStore.setHome(this, item);
            else CcncSearchStore.setOffice(this, item);
            refreshQuickDestButtons();
            Toast.makeText(this, label + " 저장됨: " + q, Toast.LENGTH_SHORT).show();
            dlg.dismiss();
        });
        btns.addView(saveBtn, new LinearLayout.LayoutParams(0, dp(36), 1f));
        box.addView(btns, btLp);

        dlg.show();
        styleWideDialog(dlg, 560);
    }

    private void styleModeChip(Button b, boolean active) {
        b.setBackground(roundRect(
                active ? getColor(R.color.accent_soft) : getColor(R.color.bg_button),
                dp(8), active ? getColor(R.color.accent) : getColor(R.color.stroke_subtle), 1));
        b.setTextColor(active ? getColor(R.color.accent) : getColor(R.color.text_secondary));
    }

    private void selectTrackAnimStyle(int style) {
        TouchBeep.play(this);
        HeadunitPrefs.setTrackAnimStyle(this, style);
        refreshMapSettingsLabels();
        previewTrackAnimStyle(style);
    }

    private void previewTrackAnimStyle(int style) {
        if (mTrackAnimPreviewBox == null || mTrackAnimPreviewLabel == null) return;
        int[] palette = {0xFF28557A, 0xFF7B3E52, 0xFF2A6B58, 0xFF6B532A};
        mTrackAnimPreviewIdx = (mTrackAnimPreviewIdx + 1) % palette.length;
        final int color = palette[mTrackAnimPreviewIdx];
        final String label = "♪ " + (mTrackAnimPreviewIdx + 1);
        TrackAnim.slideSwap(style, 1, () -> {
            mTrackAnimPreviewBox.setBackground(roundRect(color, dp(6), 0x44FFFFFF, 1));
            mTrackAnimPreviewLabel.setText(label);
        }, mTrackAnimPreviewBox);
    }

    private void selectMapMediaMode(int mode) {
        HeadunitPrefs.setMapMediaMode(this, mode);
        refreshMapSettingsLabels();
    }

    private void selectHomeMapCleanMode(int mode) {
        HeadunitPrefs.setHomeMapCleanMode(this, mode);
        if (mode == HeadunitPrefs.HOME_MAP_MODE_XPOSED && !HeadunitPrefs.isXposedHookActive(this)) {
            Toast.makeText(this, "LSPosed 미감지: 활성화 전까지 A안(가장자리 크롭)으로 표시됩니다.", Toast.LENGTH_LONG).show();
        }
        refreshMapSettingsLabels();
        applyHomeCardMapCrop();
    }

    private void applyHomeCardMapCrop() {
        if (mNavTextureView == null || mHomeMapContainer == null || mHomeMapCardW < 200 || mHomeMapCardH < 150) {
            return;
        }
        int mode = HeadunitPrefs.getHomeMapCleanMode(this);
        boolean useCrop = (mode == HeadunitPrefs.HOME_MAP_MODE_CROP)
                || (mode == HeadunitPrefs.HOME_MAP_MODE_XPOSED && !HeadunitPrefs.isXposedHookActive(this));

        // Always keep MATCH_PARENT so carousel layout resize (611 -> 1427) propagates cleanly!
        mHomeMapContainer.setClipBounds(new android.graphics.Rect(0, 0, mHomeMapCardW, mHomeMapCardH));
        if (useCrop) {
            mNavTextureView.setPivotX(mHomeMapCardW * 0.50f);
            mNavTextureView.setPivotY(mHomeMapCardH * 0.24f);
            mNavTextureView.setScaleX(1.38f);
            mNavTextureView.setScaleY(1.38f);
        } else {
            mNavTextureView.setPivotX(mHomeMapCardW * 0.50f);
            mNavTextureView.setPivotY(mHomeMapCardH * 0.50f);
            mNavTextureView.setScaleX(1.0f);
            mNavTextureView.setScaleY(1.0f);
        }

        if (mHomeMapCardW >= 800) {
            mLiveW = mHomeMapCardW;
            mLiveH = mHomeMapCardH;
            if (mLiveSurface != null && mLiveSurface.isValid() && LiveDisplayBridge.isDaemonAlive()) {
                LiveDisplayBridge.updateCardSurface(this, mLiveSurface, mHomeMapCardW, mHomeMapCardH, LIVE_MAP_DPI, false);
            }
        }
    }

    private void startOrUpdateLiveNavMap() {
        if (!shouldEmbedLiveNaver()) {
            if (mNavTextureView != null) mNavTextureView.setAlpha(0f);
            return;
        }
        if (mLiveSurface == null || !mLiveSurface.isValid() || mLiveW < 200 || mLiveH < 150) return;

        LiveDisplayBridge.updateCardSurface(this, mLiveSurface, mLiveW, mLiveH, LIVE_MAP_DPI, true);
        if (LiveDisplayBridge.isCardReady() && mScreen == SCR_HOME && mActivityResumed) {
            LiveDisplayBridge.showNaverOnCard(!NavBridgeService.isSafeDriveOrRouteActive());
        }
    }

    // LiveDisplayBridge.CardListener
    @Override
    public void onCardReady(int displayId) {
        mLiveMapReady = (displayId > 0);
    }

    @Override
    public void onCardShown(int displayId) {
        mLiveMapReady = (displayId > 0);
        if (mNavTextureView != null && shouldEmbedLiveNaver()) {
            mNavTextureView.postDelayed(() -> {
                if (mLiveMapReady && shouldEmbedLiveNaver() && mNavTextureView != null) {
                    mLiveFadeStarted = true;
                    mNavTextureView.animate().alpha(1f).setDuration(260L).start();
                }
            }, 900L);
        }
    }

    @Override
    public void onCardFullscreenDone() {}

    @Override
    public void onCardError(String msg) {
        mLiveMapReady = false;
        mLiveFadeStarted = false;
        if (mNavTextureView != null) mNavTextureView.setAlpha(0f);
    }

    private void requestHomeRole() {
        RoleManager rm = getSystemService(RoleManager.class);
        if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_HOME)) {
            if (rm.isRoleHeld(RoleManager.ROLE_HOME)) {
                Toast.makeText(this, "이미 기본 홈 런처로 지정되어 있습니다.", Toast.LENGTH_SHORT).show();
                return;
            }
            try {
                startActivityForResult(rm.createRequestRoleIntent(RoleManager.ROLE_HOME), 1004);
                return;
            } catch (Throwable ignored) {}
        }
        try {
            startActivity(new Intent(Settings.ACTION_HOME_SETTINGS));
        } catch (Throwable t) {
            Toast.makeText(this, "홈 설정 화면을 열 수 없습니다.", Toast.LENGTH_SHORT).show();
        }
    }

    private void restartSystemUi() {
        Toast.makeText(this, "SystemUI 재시작 중...", Toast.LENGTH_SHORT).show();
        mBg.execute(() -> {
            int code = -1;
            String err = null;
            try {
                Process p = new ProcessBuilder("su", "-c",
                        "killall com.android.systemui || pkill -x com.android.systemui")
                        .redirectErrorStream(true).start();
                code = p.waitFor();
            } catch (Throwable t) {
                err = t.getMessage();
            }
            if (code != 0) {
                final String msg = err != null ? err : ("종료 코드 " + code);
                mMain.post(() -> Toast.makeText(this, "SystemUI 재시작 실패: " + msg, Toast.LENGTH_SHORT).show());
            }
        });
    }

    private void requestDialerRole() {
        RoleManager rm = getSystemService(RoleManager.class);
        if (rm == null || !rm.isRoleAvailable(RoleManager.ROLE_DIALER)) {
            Toast.makeText(this, "ROLE_DIALER 사용 불가", Toast.LENGTH_SHORT).show();
            return;
        }
        if (rm.isRoleHeld(RoleManager.ROLE_DIALER)) {
            Toast.makeText(this, "이미 기본 전화앱으로 지정되어 있습니다.", Toast.LENGTH_SHORT).show();
            return;
        }
        startActivityForResult(rm.createRequestRoleIntent(RoleManager.ROLE_DIALER), REQ_DIALER_ROLE);
    }

    private void placeHfpCall() {
        String num = mDialBuf.toString().trim();
        if (num.isEmpty()) {
            Toast.makeText(this, "전화번호를 입력해 주세요.", Toast.LENGTH_SHORT).show();
            return;
        }
        if (checkSelfPermission(Manifest.permission.CALL_PHONE) != PackageManager.PERMISSION_GRANTED) {
            requestNeededPermissions();
            return;
        }
        PhoneAccountHandle hfp = DeviceStatusProbe.findHfpPhoneAccount(this);
        if (hfp == null) {
            Toast.makeText(this, "HFP 통화 연결된 Android 메인폰이 없습니다.", Toast.LENGTH_LONG).show();
            return;
        }
        TelecomManager tm = getSystemService(TelecomManager.class);
        if (tm == null) return;
        Bundle extras = new Bundle();
        extras.putParcelable(TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE, hfp);
        try {
            tm.placeCall(Uri.fromParts("tel", num, null), extras);
        } catch (SecurityException e) {
            Toast.makeText(this, "발신 권한이 필요합니다: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void requestNeededPermissions() {
        List<String> req = new ArrayList<>();
        String[] all = {
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_ADVERTISE,
                Manifest.permission.CALL_PHONE,
                Manifest.permission.READ_PHONE_STATE,
                Manifest.permission.READ_CALL_LOG,
                Manifest.permission.READ_CONTACTS,
                Manifest.permission.ANSWER_PHONE_CALLS,
                Manifest.permission.POST_NOTIFICATIONS,
                Manifest.permission.ACCESS_COARSE_LOCATION,
                Manifest.permission.ACCESS_FINE_LOCATION
        };
        for (String p : all) {
            if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) {
                req.add(p);
            }
        }
        if (!req.isEmpty()) {
            requestPermissions(req.toArray(new String[0]), REQ_PERMS);
        }
    }

    // =========================================================================
    // MediaBridge.Listener & CallStateHub.Listener
    // =========================================================================
    @Override
    public void onConnectionChanged(boolean connected, String status) {
        mMediaConnected = connected;
        if (status != null && !status.isEmpty()) mMediaSourceStatus = status;
        refreshStatusBadges();
        if (connected && (mMediaBridge == null || !mMediaBridge.isLocalSource())) {
            refreshCodecUiAsync();
        }
    }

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
        mCurTitle = title;
        mCurArtist = artist;
        mCurAlbum = album;
        mCurArt = art;
        mDurationMs = durationMs;

        String safeTitle = title != null ? title.trim() : "";
        String safeArtist = artist != null ? artist.trim() : "";
        String newKey = safeTitle + "\n" + safeArtist;
        boolean trackChanged = !mLastMediaTrackKey.isEmpty() && !newKey.equals(mLastMediaTrackKey);
        boolean artNewlyArrived = !trackChanged && art != null && art != mLastAppliedMediaArt;
        mLastMediaTrackKey = newKey;
        mLastAppliedMediaArt = art;

        int dir = trackChanged ? consumeTrackDir() : 1;

        int newHomeTint = art != null ? extractDominantTint(art) : 0xFF282C2B;
        int newMediaTint = art != null ? extractDominantTint(art) : 0xFF2A2934;
        int prevHomeTint = mLastHomeEdgeTint;
        int prevMediaTint = mLastMediaEdgeTint;
        mLastHomeEdgeTint = newHomeTint;
        mLastMediaEdgeTint = newMediaTint;
        int animStyle = HeadunitPrefs.getTrackAnimStyle(this);

        Runnable applyHome = () -> {
            if (mHomeMediaTitle != null) mHomeMediaTitle.setText(title);
            if (mHomeMediaArtist != null) mHomeMediaArtist.setText(artist.isEmpty() ? album : artist);
            if (mHomeArtView != null) {
                if (art != null) mHomeArtView.setImageBitmap(art);
                else mHomeArtView.setImageResource(R.drawable.ic_launcher);
            }
            if (mHomeMediaArtBg != null) {
                if (trackChanged && animStyle != HeadunitPrefs.TRACK_ANIM_OFF) {
                    TrackAnim.animateAmbientGradient(mHomeMediaArtBg, prevHomeTint, newHomeTint,
                            0xFF15191F, 0, GradientDrawable.Orientation.LEFT_RIGHT);
                } else {
                    mHomeMediaArtBg.setBackground(new GradientDrawable(
                            GradientDrawable.Orientation.LEFT_RIGHT, new int[]{newHomeTint, 0xFF15191F}));
                }
            }
        };

        Runnable applyFull = () -> {
            if (mTitleView != null) {
                mTitleView.setText(safeTitle.isEmpty() ? "타이틀 정보 없음" : title);
            }
            if (mArtistView != null) {
                mArtistView.setText(safeArtist.isEmpty() ? "아티스트 정보 없음" : artist);
            }
            if (mAlbumView != null) {
                mAlbumView.setText((album == null || album.trim().isEmpty()) ? "앨범 정보 없음" : album);
            }
            if (mDurView != null) mDurView.setText(formatMs(durationMs));
            if (mMediaAmbientBg != null) {
                if (trackChanged && animStyle != HeadunitPrefs.TRACK_ANIM_OFF) {
                    TrackAnim.animateAmbientGradient(mMediaAmbientBg, prevMediaTint, newMediaTint,
                            0xFF111B24, 0xFF1A2530, GradientDrawable.Orientation.BL_TR);
                } else {
                    mMediaAmbientBg.setBackground(new GradientDrawable(
                            GradientDrawable.Orientation.BL_TR,
                            new int[]{0xFF111B24, 0xFF1A2530, newMediaTint}));
                }
            }
            if (mMediaQueueCountRow != null && mMediaQueueCountView != null) {
                String ql = mMediaBridge != null ? mMediaBridge.getQueuePositionLabel() : "";
                mMediaQueueCountView.setText(ql);
                mMediaQueueCountRow.setVisibility(ql.isEmpty() ? View.GONE : View.VISIBLE);
            }
            if (mArtView != null) {
                if (art != null) {
                    mArtView.setImageBitmap(art);
                    mArtView.setVisibility(View.VISIBLE);
                    if (mMediaArtPlaceholder != null) mMediaArtPlaceholder.setVisibility(View.GONE);
                    if (mArtStatusView != null) mArtStatusView.setVisibility(View.GONE);
                } else {
                    mArtView.setVisibility(View.GONE);
                    if (mMediaArtPlaceholder != null) mMediaArtPlaceholder.setVisibility(View.VISIBLE);
                    if (mArtStatusView != null) {
                        if (artStatus != null && !artStatus.isEmpty()) {
                            mArtStatusView.setText(artStatus);
                            mArtStatusView.setVisibility(View.VISIBLE);
                        } else {
                            mArtStatusView.setVisibility(View.GONE);
                        }
                    }
                }
            }
        };

        if (trackChanged) {
            TrackAnim.slideSwap(dir, applyHome, mHomeArtView, mHomeMediaTitle, mHomeMediaArtist);
            TrackAnim.slideSwap(dir, applyFull, mMediaArtFrame, mTitleView, mArtistView, mAlbumView);
        } else {
            applyHome.run();
            applyFull.run();
            if (artNewlyArrived) {
                TrackAnim.fadeInArt(mArtView);
                TrackAnim.fadeInArt(mHomeArtView);
            }
        }
        if (mMediaDrawerMode != 0) refreshMediaQueueList();

        // Mini-players on bottom bar (animate only the currently shown screen's dock)
        updateMiniPlayer(mMediaMiniArt, mMediaMiniTitle, title, art, trackChanged, dir, artNewlyArrived);
        updateMiniPlayer(mPhoneMiniArt, mPhoneMiniTitle, title, art, trackChanged, dir, artNewlyArrived);
        updateMiniPlayer(mExtAppsMiniArt, mExtAppsMiniTitle, title, art, trackChanged, dir, artNewlyArrived);
        updateMiniPlayer(mSetMiniArt, mSetMiniTitle, title, art, trackChanged, dir, artNewlyArrived);
        updatePlaybackProgress();
    }

    private void updateMiniPlayer(ImageView iv, TextView tv, String title, Bitmap art,
                                  boolean trackChanged, int dir, boolean artNewlyArrived) {
        Runnable apply = () -> {
            if (tv != null) tv.setText(title);
            if (iv != null) {
                if (art != null) iv.setImageBitmap(art);
                else iv.setImageResource(R.drawable.ic_launcher);
            }
        };
        if (trackChanged) {
            TrackAnim.slideSwapDock(dir, apply, iv, tv);
        } else {
            apply.run();
            if (artNewlyArrived) TrackAnim.fadeInArt(iv);
        }
    }

    private int extractDominantTint(Bitmap bmp) {
        try {
            // Average a 4x4 grid and blend subtly (22%) into ccNC cool slate-navy
            long sr = 0, sg = 0, sb = 0;
            int count = 0;
            int w = bmp.getWidth(), h = bmp.getHeight();
            for (int yi = 1; yi <= 4; yi++) {
                int y = Math.min(h - 1, h * yi / 5);
                for (int xi = 1; xi <= 4; xi++) {
                    int x = Math.min(w - 1, w * xi / 5);
                    int p = bmp.getPixel(x, y);
                    sr += Color.red(p);
                    sg += Color.green(p);
                    sb += Color.blue(p);
                    count++;
                }
            }
            float ar = sr / (float) count;
            float ag = sg / (float) count;
            float ab = sb / (float) count;
            // Base slate: (34, 42, 54), blend 22% of downscaled album art average
            int r = Math.round(34f * 0.78f + ar * 0.22f);
            int g = Math.round(42f * 0.78f + ag * 0.22f);
            int b = Math.round(54f * 0.78f + ab * 0.22f);
            return Color.rgb(Math.min(72, Math.max(20, r)), Math.min(72, Math.max(24, g)), Math.min(82, Math.max(32, b)));
        } catch (Throwable ignored) {
            return 0xFF222A36;
        }
    }

    @Override
    public void onPlaybackStateChanged(PlaybackState state) {
        mLastPlayback = state;
        int st = state != null ? state.getState() : PlaybackState.STATE_NONE;
        boolean playing = (st == PlaybackState.STATE_PLAYING);
        int iconRes = playing ? R.drawable.ic_pause : R.drawable.ic_play;

        if (mHomePlayBtn != null) mHomePlayBtn.setImageResource(iconRes);
        if (mPlayPauseBtn != null) mPlayPauseBtn.setImageResource(iconRes);
        if (mMediaMiniPlayBtn != null) mMediaMiniPlayBtn.setImageResource(iconRes);
        if (mPhoneMiniPlayBtn != null) mPhoneMiniPlayBtn.setImageResource(iconRes);
        if (mExtAppsMiniPlayBtn != null) mExtAppsMiniPlayBtn.setImageResource(iconRes);
        if (mSetMiniPlayBtn != null) mSetMiniPlayBtn.setImageResource(iconRes);

        if (mPlayStatePill != null) {
            if (playing) {
                mPlayStatePill.setText("재생 중");
                stylePill(mPlayStatePill, true);
            } else if (st == PlaybackState.STATE_PAUSED) {
                mPlayStatePill.setText("일시정지");
                stylePill(mPlayStatePill, false);
            } else if (st == PlaybackState.STATE_BUFFERING || st == PlaybackState.STATE_CONNECTING) {
                mPlayStatePill.setText("버퍼링");
                stylePill(mPlayStatePill, false);
            } else {
                mPlayStatePill.setText("대기 중");
                stylePill(mPlayStatePill, false);
            }
        }
        updatePlaybackProgress();
    }

    private void updatePlaybackProgress() {
        if (mProgressBar == null || mPosView == null) return;
        if (mLastPlayback == null) {
            mProgressBar.setProgress(0);
            mPosView.setText("00:00");
            return;
        }
        long pos = mLastPlayback.getPosition();
        if (mLastPlayback.getState() == PlaybackState.STATE_PLAYING) {
            long delta = SystemClock.elapsedRealtime() - mLastPlayback.getLastPositionUpdateTime();
            if (delta > 0L) pos += (long) (delta * mLastPlayback.getPlaybackSpeed());
        }
        pos = Math.max(0L, pos);
        if (mDurationMs > 0L) {
            pos = Math.min(pos, mDurationMs);
            mProgressBar.setProgress((int) ((pos * 1000L) / mDurationMs));
        } else {
            mProgressBar.setProgress(0);
        }
        mPosView.setText(formatMs(pos));
    }

    @Override
    public void onCallsChanged(Call primaryCall, int state) {
        if (primaryCall == null || state == Call.STATE_DISCONNECTED) {
            mActiveCallBanner.setVisibility(View.GONE);
        } else {
            mActiveCallBanner.setVisibility(View.VISIBLE);
            mActiveCallText.setText(CallStateHub.stateLabel(state) + " · "
                    + CallStateHub.callerLabel(this, primaryCall).replace('\n', ' '));
        }
        refreshStatusBadges();
    }

    @Override
    public void onAudioStateChanged(CallAudioState audioState) {}

    // =========================================================================
    // UI HELPERS (strict raw-dp convention — never double-dp!)
    // =========================================================================
    private TextView[] makeClockViews(int timeSp, int amPmSp) {
        TextView t = new TextView(this);
        t.setText(mTimeFmt.format(new Date()));
        t.setTextColor(getColor(R.color.text_primary));
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, timeSp);
        t.setTypeface(mLightTf);
        t.setFontFeatureSettings("tnum");

        TextView ap = new TextView(this);
        ap.setText(mAmPmFmt.format(new Date()));
        ap.setTextColor(getColor(R.color.text_secondary));
        ap.setTextSize(TypedValue.COMPLEX_UNIT_SP, amPmSp);
        ap.setTypeface(mLightTf);
        return new TextView[]{t, ap};
    }

    private LinearLayout makeBottomTabPill(int iconRes, Runnable onClick) {
        LinearLayout p = new LinearLayout(this);
        p.setGravity(Gravity.CENTER);
        p.setPadding(dp(24), dp(8), dp(24), dp(8));
        p.setOnClickListener(v -> onClick.run());
        ImageView iv = new ImageView(this);
        iv.setImageResource(iconRes);
        iv.setTag("tab_icon");
        p.addView(iv, new LinearLayout.LayoutParams(dp(20), dp(20)));
        return p;
    }

    private void styleBottomTabPill(LinearLayout p, boolean active) {
        p.setBackground(roundRect(active ? 0xFF526170 : Color.TRANSPARENT, dp(999), Color.TRANSPARENT, 0));
        ImageView iv = p.findViewWithTag("tab_icon");
        if (iv != null) iv.setColorFilter(active ? Color.WHITE : 0xFF7D8894);
    }

    private ImageButton makeCcncCircleBtn(int iconRes, int sizeDp, int padDp) {
        ImageButton b = new ImageButton(this);
        b.setImageResource(iconRes);
        b.setScaleType(ImageView.ScaleType.FIT_CENTER);
        int px = Math.max(0, dp(padDp));
        b.setPadding(px, px, px, px);
        b.setBackgroundResource(R.drawable.bg_ccnc_circle_btn);
        b.setColorFilter(getColor(R.color.text_primary));
        return b;
    }

    private ImageButton makeBareIconBtn(int iconRes, int padHDp, int padVDp) {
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

    private ImageButton makeIconBtn(int iconRes, int bg, int stroke, int padDp) {
        ImageButton b = new ImageButton(this);
        b.setImageResource(iconRes);
        b.setScaleType(ImageView.ScaleType.FIT_CENTER);
        int pxH = Math.max(0, dp(padDp));
        int pxV = Math.max(0, dp(Math.max(0, padDp - 4)));
        b.setPadding(pxH, pxV, pxH, pxV);
        b.setBackground(roundRect(bg, dp(10), stroke, 1));
        b.setColorFilter(Color.WHITE);
        return b;
    }

    private Button makeFlatBtn(String text, int bg, int textColor, float sp) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextColor(textColor);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        b.setPadding(dp(14), dp(6), dp(14), dp(6));
        b.setBackground(roundRect(bg, dp(8), 0x26FFFFFF, 1));
        b.setMinimumHeight(dp(36));
        b.setMinimumWidth(0);
        return b;
    }

    private TextView makeSectionTitle(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(getColor(R.color.text_primary));
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        return tv;
    }

    private TextView makePill(String text, int bg, int stroke, int textColor) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        tv.setPadding(dp(10), dp(4), dp(10), dp(4));
        tv.setBackground(roundRect(bg, dp(999), stroke, 1));
        tv.setTextColor(textColor);
        return tv;
    }

    private void stylePill(TextView tv, boolean on) {
        tv.setBackground(roundRect(
                on ? getColor(R.color.green_dark) : getColor(R.color.bg_card_alt),
                dp(999),
                on ? getColor(R.color.green) : getColor(R.color.stroke_subtle), 1));
        tv.setTextColor(on ? Color.WHITE : getColor(R.color.text_secondary));
    }

    private TextView makeSubText(String s) {
        TextView tv = new TextView(this);
        tv.setText(s);
        tv.setTextColor(getColor(R.color.text_secondary));
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        return tv;
    }

    private GradientDrawable makeAppCardBg(int topColor) {
        GradientDrawable d = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{topColor, 0xFF10161D, 0xFF0B1016});
        d.setCornerRadius(dp(8));
        d.setStroke(dp(1), 0x0EFFFFFF);
        return d;
    }

    private GradientDrawable roundRect(int color, int radiusPx, int strokeColor, int strokeDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(radiusPx);
        if (strokeDp > 0) d.setStroke(dp(strokeDp), strokeColor);
        return d;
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

    private String formatMs(long ms) {
        long sec = Math.max(0L, ms / 1000L);
        return String.format(Locale.US, "%d:%02d", sec / 60L, sec % 60L);
    }

    private LinearLayout.LayoutParams wrap() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private FrameLayout.LayoutParams matchMatch() {
        return new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
    }

    private LinearLayout.LayoutParams marginLeft(int px) {
        LinearLayout.LayoutParams lp = wrap();
        lp.leftMargin = px;
        return lp;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
