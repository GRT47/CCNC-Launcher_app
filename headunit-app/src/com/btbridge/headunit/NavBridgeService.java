package com.btbridge.headunit;

import android.accessibilityservice.AccessibilityService;
import android.content.Context;
import android.graphics.Rect;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.util.Log;
import android.util.SparseArray;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * Accessibility bridge strictly scoped to com.nhn.android.nmap.
 * Extracts live data for BOTH:
 *  - Legacy crop-and-replace unified bottom bar (when LSPosed HUD is off)
 *  - Full ccNC Navigation HUD & Route Proposal overlay (speed, speed limit, camera alert,
 *    turn-by-turn distances/roads, lane distance, ETA, destination, route options) when
 *    NavMapXposedHook keeps Naver Map's Compose overlay at alpha=0f.
 */
public class NavBridgeService extends AccessibilityService {
    private static final String TAG = "BtHeadunitNavBridge";
    private static final String NMAP_PKG = HeadunitPrefs.NAVER_MAP_PKG;

    public static final class RouteOption {
        public final String label;
        public final String duration;
        public final String detail;
        public final int cx;
        public final int cy;

        public RouteOption(String label, String duration, String detail, int cx, int cy) {
            this.label = label != null ? label : "";
            this.duration = duration != null ? duration : "";
            this.detail = detail != null ? detail : "";
            this.cx = cx;
            this.cy = cy;
        }
    }

    public static final class SafeDriveState {
        public final boolean active;
        public final boolean isRouteGuidance;
        public final boolean isRoutePreview;
        public final boolean drawerOpen;
        public final String address;
        public final String destination;
        public final String distValue;
        public final String distUnit;
        public final String etaTime;
        public final String etaAmPm;
        public final String endLabel;
        public final int barHeightPx;
        public final boolean hasMenu;
        public final int endCx, endCy, menuCx, menuCy;

        // Live HUD telemetry (read from Naver Map's Compose overlay even at alpha=0f)
        public final String speed;
        public final String speedLimit;
        public final String cameraDist;
        public final String cameraType;
        public final String turn1Dist;
        public final String turn1Unit;
        public final String turn1Road;
        public final String turn2Dist;
        public final String turn2Unit;
        public final String laneDist;
        public final int searchCx, searchCy;
        public final int startCx, startCy;
        public final int optionsCx, optionsCy;
        public final List<RouteOption> routeOptions;

        public SafeDriveState(boolean active, boolean isRouteGuidance, boolean isRoutePreview,
                              boolean drawerOpen,
                              String address, String destination,
                              String distValue, String distUnit,
                              String etaTime, String etaAmPm,
                              String endLabel, int barHeightPx, boolean hasMenu,
                              int endCx, int endCy, int menuCx, int menuCy,
                              String speed, String speedLimit, String cameraDist, String cameraType,
                              String turn1Dist, String turn1Unit, String turn1Road,
                              String turn2Dist, String turn2Unit, String laneDist,
                              int searchCx, int searchCy,
                              int startCx, int startCy, int optionsCx, int optionsCy,
                              List<RouteOption> routeOptions) {
            this.active = active;
            this.isRouteGuidance = isRouteGuidance;
            this.isRoutePreview = isRoutePreview;
            this.drawerOpen = drawerOpen;
            this.address = nz(address);
            this.destination = nz(destination);
            this.distValue = nz(distValue);
            this.distUnit = nz(distUnit);
            this.etaTime = nz(etaTime);
            this.etaAmPm = nz(etaAmPm);
            this.endLabel = endLabel != null ? endLabel : "안내종료";
            this.barHeightPx = barHeightPx;
            this.hasMenu = hasMenu;
            this.endCx = endCx;
            this.endCy = endCy;
            this.menuCx = menuCx;
            this.menuCy = menuCy;
            this.speed = nz(speed);
            this.speedLimit = nz(speedLimit);
            this.cameraDist = nz(cameraDist);
            this.cameraType = nz(cameraType);
            this.turn1Dist = nz(turn1Dist);
            this.turn1Unit = nz(turn1Unit);
            this.turn1Road = nz(turn1Road);
            this.turn2Dist = nz(turn2Dist);
            this.turn2Unit = nz(turn2Unit);
            this.laneDist = nz(laneDist);
            this.searchCx = searchCx;
            this.searchCy = searchCy;
            this.startCx = startCx;
            this.startCy = startCy;
            this.optionsCx = optionsCx;
            this.optionsCy = optionsCy;
            this.routeOptions = routeOptions != null ? routeOptions : Collections.emptyList();
        }

        private static String nz(String s) { return s != null ? s : ""; }

        public static SafeDriveState inactive() {
            return new SafeDriveState(false, false, false, false,
                    "", "", "", "", "", "", "안내종료", 0, false,
                    -1, -1, -1, -1,
                    "", "", "", "", "", "", "", "", "", "",
                    -1, -1, -1, -1, -1, -1,
                    Collections.emptyList());
        }
    }

    public interface Listener {
        void onSafeDriveState(SafeDriveState state);
    }

    private static final int MODE_UNKNOWN = 0;
    private static final int MODE_NORMAL = 1;
    private static final int MODE_SAFE_DRIVE = 2;
    private static final int MODE_ROUTE_GUIDANCE = 3;
    private static final int MODE_ROUTE_PREVIEW = 4;

    private static volatile NavBridgeService sInstance;
    private static volatile Listener sListener;
    private static volatile SafeDriveState sLastState = SafeDriveState.inactive();
    private static volatile int sLastMode = MODE_UNKNOWN;
    private static volatile int sPreDrawerMode = MODE_UNKNOWN;
    private static volatile Rect sBlockedEndBounds = null;
    private static volatile SafeDriveState sPreDrawerState = null;
    private static volatile String sCachedDestination = "";
    private static volatile long sPendingAutoEndUntilMs = 0L;

    private final Handler mMain = new Handler(Looper.getMainLooper());
    private HandlerThread mScanThread;
    private volatile Handler mScanHandler;
    private volatile boolean mScanPending = false;
    private final Runnable mScanTask = () -> {
        mScanPending = false;
        try {
            scanNow();
        } catch (Throwable t) {
            Log.w(TAG, "scanNow failed: " + t.getMessage());
        }
    };

    private void ensureScanThread() {
        if (mScanThread != null && mScanThread.isAlive() && mScanHandler != null) return;
        mScanThread = new HandlerThread("NavBridgeScanner");
        mScanThread.start();
        mScanHandler = new Handler(mScanThread.getLooper());
    }

    private void postBg(Runnable r) {
        Handler h = mScanHandler;
        if (h != null) h.post(r);
    }

    public static boolean isConnected() {
        return sInstance != null;
    }

    /** Opens Android Recents via AccessibilityService, with root keyevent fallback. */
    public static boolean openRecents(Context ctx) {
        NavBridgeService inst = sInstance;
        if (inst != null) {
            try {
                if (inst.performGlobalAction(AccessibilityService.GLOBAL_ACTION_RECENTS)) {
                    return true;
                }
            } catch (Throwable t) {
                Log.w(TAG, "GLOBAL_ACTION_RECENTS failed: " + t.getMessage());
            }
        }
        new Thread(() -> {
            try {
                new ProcessBuilder("su", "-c", "input keyevent 187")
                        .redirectErrorStream(true).start().waitFor();
            } catch (Throwable t) {
                Log.w(TAG, "Recents fallback failed: " + t.getMessage());
            }
        }, "OpenRecents").start();
        return false;
    }

    /**
     * Attaches a 1.5s long-press handler to the dock menu (≡) button to open Recent Apps,
     * while preserving the exact short-tap action when released before 1.5s.
     */
    public static void attachMenuLongPress(final View view, final Runnable onShortClick) {
        if (view == null) return;
        final long holdMs = 1500L;
        final Handler h = new Handler(Looper.getMainLooper());
        final int slop = ViewConfiguration.get(view.getContext()).getScaledTouchSlop();
        final boolean[] triggered = {false};
        final boolean[] cancelled = {false};
        final Runnable fire = () -> {
            if (cancelled[0]) return;
            triggered[0] = true;
            view.setPressed(false);
            view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            TouchBeep.play(view.getContext());
            openRecents(view.getContext());
        };
        view.setOnTouchListener((v, ev) -> {
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    triggered[0] = false;
                    cancelled[0] = false;
                    v.setPressed(true);
                    h.removeCallbacks(fire);
                    h.postDelayed(fire, holdMs);
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    float x = ev.getX();
                    float y = ev.getY();
                    if (!cancelled[0] && !triggered[0]
                            && (x < -slop || y < -slop
                            || x > v.getWidth() + slop || y > v.getHeight() + slop)) {
                        cancelled[0] = true;
                        h.removeCallbacks(fire);
                        v.setPressed(false);
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP:
                    h.removeCallbacks(fire);
                    v.setPressed(false);
                    if (!triggered[0] && !cancelled[0] && onShortClick != null) {
                        onShortClick.run();
                    }
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    cancelled[0] = true;
                    h.removeCallbacks(fire);
                    v.setPressed(false);
                    return true;
                default:
                    return false;
            }
        });
    }

    public static Rect getBlockedEndBounds() {
        return sBlockedEndBounds;
    }

    public static boolean isRouteGuidanceActive() {
        return sLastMode == MODE_ROUTE_GUIDANCE || HeadunitNotifListener.getNavInfo().active;
    }

    public static boolean isSafeDriveOrRouteActive() {
        return sLastMode == MODE_SAFE_DRIVE || sLastMode == MODE_ROUTE_GUIDANCE
                || HeadunitNotifListener.getNavInfo().active;
    }

    public static SafeDriveState getLastState() {
        return sLastState;
    }

    public static void setListener(Listener listener) {
        sListener = listener;
        NavBridgeService inst = sInstance;
        if (listener != null && inst != null) {
            inst.scheduleScan(40L, true);
        } else if (listener == null) {
            sLastState = SafeDriveState.inactive();
            sBlockedEndBounds = null;
        }
    }

    public static void requestScan() {
        NavBridgeService inst = sInstance;
        if (inst != null) inst.scheduleScan(80L, true);
    }

    public static boolean clickEnd() {
        NavBridgeService inst = sInstance;
        SafeDriveState st = sLastState;
        if (inst == null || (!st.isRouteGuidance && !isRouteGuidanceActive())) {
            return false;
        }
        if (!(st.active && st.isRouteGuidance && st.hasMenu)) {
            return false;
        }
        sPendingAutoEndUntilMs = System.currentTimeMillis() + 3000L;
        final int mx = st.menuCx;
        final int my = st.menuCy;
        inst.postBg(() -> {
            if (!inst.performNodeClick(false) && mx > 0 && my > 0) {
                LiveDisplayBridge.injectTap(mx, my);
            }
            inst.scheduleScan(240L, true);
        });
        return true;
    }

    public static boolean clickMenu() {
        NavBridgeService inst = sInstance;
        SafeDriveState st = sLastState;
        if (inst == null && !(st.active && st.hasMenu && st.menuCx > 0 && st.menuCy > 0)) {
            return false;
        }
        final int mx = st.menuCx;
        final int my = st.menuCy;
        if (inst != null) {
            inst.postBg(() -> {
                if (!inst.performNodeClick(false) && mx > 0 && my > 0) {
                    LiveDisplayBridge.injectTap(mx, my);
                }
            });
            return true;
        }
        LiveDisplayBridge.injectTap(mx, my);
        return true;
    }

    public static boolean clickSearch() {
        NavBridgeService inst = sInstance;
        SafeDriveState st = sLastState;
        final int sx = st.searchCx;
        final int sy = st.searchCy;
        if (inst != null) {
            inst.postBg(() -> {
                try {
                    AccessibilityNodeInfo root = inst.findExtNmapRoot();
                    if (root != null) {
                        AccessibilityNodeInfo s = inst.findDescNode(root, "검색", new int[]{0});
                        if (s != null) {
                            Rect r = new Rect();
                            s.getBoundsInScreen(r);
                            if (r.centerX() > 0 && r.centerY() > 0) {
                                LiveDisplayBridge.injectTap(r.centerX(), r.centerY());
                                return;
                            }
                            AccessibilityNodeInfo c = inst.findClickableAncestor(s);
                            if (c != null && c.isClickable() && c.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                                return;
                            }
                        }
                    }
                } catch (Throwable t) {
                    Log.w(TAG, "clickSearch failed: " + t.getMessage());
                }
                if (sx > 0 && sy > 0) {
                    LiveDisplayBridge.injectTap(sx, sy);
                }
            });
            return true;
        }
        if (sx > 0 && sy > 0) {
            LiveDisplayBridge.injectTap(sx, sy);
            return true;
        }
        return false;
    }

    public static boolean clickStartRoute() {
        NavBridgeService inst = sInstance;
        SafeDriveState st = sLastState;
        final int bx = st.startCx;
        final int by = st.startCy;
        if (inst != null) {
            inst.postBg(() -> {
                try {
                    AccessibilityNodeInfo root = inst.findExtNmapRoot();
                    if (root != null) {
                        AccessibilityNodeInfo s = inst.findExactTextNode(root, "안내시작", new int[]{0});
                        if (s != null) {
                            AccessibilityNodeInfo c = inst.findClickableAncestor(s);
                            if ((c != null ? c : s).performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                                return;
                            }
                        }
                    }
                } catch (Throwable t) {
                    Log.w(TAG, "clickStartRoute failed: " + t.getMessage());
                }
                if (bx > 0 && by > 0) {
                    LiveDisplayBridge.injectTap(bx, by);
                }
            });
            return true;
        }
        if (bx > 0 && by > 0) {
            LiveDisplayBridge.injectTap(bx, by);
            return true;
        }
        return false;
    }

    public static void clickRouteOption(RouteOption opt) {
        if (opt == null || opt.cx <= 0 || opt.cy <= 0) return;
        LiveDisplayBridge.injectTap(opt.cx, opt.cy);
        requestScan();
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        ensureScanThread();
        sInstance = this;
        Log.i(TAG, "NavBridgeService connected (bg scanner ready)");
        scheduleScan(120L, true);
    }

    @Override
    public void onDestroy() {
        Handler h = mScanHandler;
        if (h != null) h.removeCallbacksAndMessages(null);
        mScanHandler = null;
        if (mScanThread != null) {
            mScanThread.quitSafely();
            mScanThread = null;
        }
        mScanPending = false;
        if (sInstance == this) sInstance = null;
        sLastState = SafeDriveState.inactive();
        Listener l = sListener;
        if (l != null) mMain.post(() -> {
            Listener cur = sListener;
            if (cur != null) cur.onSafeDriveState(SafeDriveState.inactive());
        });
        super.onDestroy();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (sListener == null) return;
        scheduleScan(180L, false);
    }

    @Override
    public void onInterrupt() {}

    private void scheduleScan(long delayMs) {
        scheduleScan(delayMs, false);
    }

    private void scheduleScan(long delayMs, boolean forceReplace) {
        Handler h = mScanHandler;
        if (h == null) return;
        if (forceReplace) {
            h.removeCallbacks(mScanTask);
            mScanPending = true;
            h.postDelayed(mScanTask, delayMs);
        } else if (!mScanPending) {
            mScanPending = true;
            h.postDelayed(mScanTask, delayMs);
        }
    }

    private AccessibilityNodeInfo findExtNmapRoot() {
        int targetDisplay = LiveDisplayBridge.getExtDisplayId();
        if (targetDisplay <= 0) return null;
        try {
            SparseArray<List<AccessibilityWindowInfo>> perDisplay = getWindowsOnAllDisplays();
            return pickExtNmapRoot(perDisplay, targetDisplay, false);
        } catch (Throwable t) {
            Log.w(TAG, "getWindowsOnAllDisplays failed: " + t.getMessage());
            return null;
        }
    }

    private AccessibilityNodeInfo pickExtNmapRoot(SparseArray<List<AccessibilityWindowInfo>> perDisplay,
                                                  int targetDisplay, boolean rejectMultiAppDialog) {
        if (perDisplay == null) return null;
        List<AccessibilityWindowInfo> wins = perDisplay.get(targetDisplay);
        if (wins == null || wins.isEmpty()) return null;

        if (rejectMultiAppDialog && wins.size() > 1) {
            int appWindows = 0;
            for (AccessibilityWindowInfo w : wins) {
                if (w != null && w.getType() == AccessibilityWindowInfo.TYPE_APPLICATION) {
                    appWindows++;
                }
            }
            if (appWindows >= 2) return null;
        }

        AccessibilityNodeInfo fallback = null;
        for (int i = wins.size() - 1; i >= 0; i--) {
            AccessibilityWindowInfo w = wins.get(i);
            if (w == null || w.getType() != AccessibilityWindowInfo.TYPE_APPLICATION) continue;
            AccessibilityNodeInfo root = w.getRoot();
            if (root == null) continue;
            CharSequence pkg = root.getPackageName();
            if (pkg != null && NMAP_PKG.contentEquals(pkg)) {
                Rect wb = new Rect();
                w.getBoundsInScreen(wb);
                if (wb.height() >= 400 && wb.width() >= 600) {
                    return root;
                }
                if (fallback == null) fallback = root;
            }
        }
        return fallback;
    }

    private void scanNow() {
        Listener listener = sListener;
        if (listener == null) return;
        if (!HeadunitPrefs.isNmapBarBridgeEnabled(this)) {
            publish(SafeDriveState.inactive());
            return;
        }
        int targetDisplay = LiveDisplayBridge.getExtDisplayId();
        if (targetDisplay <= 0) {
            publish(SafeDriveState.inactive());
            return;
        }
        AccessibilityNodeInfo root;
        try {
            SparseArray<List<AccessibilityWindowInfo>> perDisplay = getWindowsOnAllDisplays();
            root = pickExtNmapRoot(perDisplay, targetDisplay, true);
        } catch (Throwable t) {
            Log.w(TAG, "scanNow getWindowsOnAllDisplays failed: " + t.getMessage());
            publish(SafeDriveState.inactive());
            return;
        }
        if (root == null) {
            publish(SafeDriveState.inactive());
            return;
        }

        Rect rootBounds = new Rect();
        root.getBoundsInScreen(rootBounds);
        int dispH = rootBounds.height();
        int dispW = rootBounds.width();
        if (dispH < 400 || dispW < 600) {
            publish(SafeDriveState.inactive());
            return;
        }

        // One-shot auto-click "안내 종료" when user tapped our circular (×) button during route guidance
        long nowMs = System.currentTimeMillis();
        if (sPendingAutoEndUntilMs > nowMs) {
            AccessibilityNodeInfo drawerEnd = findDrawerEndButton(root, new int[]{0});
            if (drawerEnd != null) {
                sPendingAutoEndUntilMs = 0L;
                sCachedDestination = "";
                AccessibilityNodeInfo target = findClickableAncestor(drawerEnd);
                (target != null ? target : drawerEnd).performAction(AccessibilityNodeInfo.ACTION_CLICK);
                publish(SafeDriveState.inactive());
                scheduleScan(450L);
                return;
            }
        } else if (sPendingAutoEndUntilMs != 0L) {
            sPendingAutoEndUntilMs = 0L;
        }

        // State 3: Route Preview / Proposal ("안내시작" visible)
        AccessibilityNodeInfo startBtn = findExactTextNode(root, "안내시작", new int[]{0});
        if (startBtn != null) {
            captureRoutePreviewDestination(root, dispW, dispH);
            Rect sb = new Rect();
            startBtn.getBoundsInScreen(sb);

            AccessibilityNodeInfo optBtn = findExactTextNode(root, "나중에 출발", new int[]{0});
            int ocx = -1, ocy = -1;
            if (optBtn != null) {
                Rect ob = new Rect();
                optBtn.getBoundsInScreen(ob);
                ocx = ob.centerX();
                ocy = ob.centerY();
            }

            List<RouteOption> opts = parseRouteOptions(root, dispW, dispH);
            sBlockedEndBounds = null;
            sPreDrawerMode = MODE_UNKNOWN;
            sPreDrawerState = null;

            SafeDriveState previewSt = new SafeDriveState(
                    true, false, true, false,
                    "", sCachedDestination, "", "", "", "",
                    "안내시작", 0, false,
                    -1, -1, -1, -1,
                    "", "", "", "", "", "", "", "", "", "",
                    -1, -1, sb.centerX(), sb.centerY(), ocx, ocy, opts);
            publish(previewSt);
            return;
        }

        // Keep Naver Map's bottom bar (and drawer's blue "안내 종료") cropped behind dock when drawer is open
        if (hasMenuDrawerContent(root, new int[]{0})) {
            int originMode = (sPreDrawerMode != MODE_UNKNOWN) ? sPreDrawerMode : sLastMode;
            sPreDrawerMode = originMode;
            SafeDriveState base = sPreDrawerState != null ? sPreDrawerState : sLastState;
            int cropPx = base.barHeightPx;

            AccessibilityNodeInfo drawerEnd = findDrawerEndButton(root, new int[]{0});
            if (drawerEnd != null) {
                AccessibilityNodeInfo clickTarget = findClickableAncestor(drawerEnd);
                Rect r = new Rect();
                (clickTarget != null ? clickTarget : drawerEnd).getBoundsInScreen(r);
                int toEndTop = Math.max(0, rootBounds.bottom - r.top + 8);
                if (toEndTop > cropPx) cropPx = toEndTop;
                sBlockedEndBounds = (originMode == MODE_SAFE_DRIVE) ? r : null;
            } else {
                sBlockedEndBounds = null;
            }

            if (originMode == MODE_SAFE_DRIVE || originMode == MODE_ROUTE_GUIDANCE) {
                publish(new SafeDriveState(
                        true, originMode == MODE_ROUTE_GUIDANCE, false, true,
                        base.address, base.destination,
                        base.distValue, base.distUnit,
                        base.etaTime, base.etaAmPm,
                        base.endLabel, cropPx, true,
                        -1, -1, -1, -1,
                        base.speed, base.speedLimit, base.cameraDist, base.cameraType,
                        base.turn1Dist, base.turn1Unit, base.turn1Road,
                        base.turn2Dist, base.turn2Unit, base.laneDist,
                        base.searchCx, base.searchCy, -1, -1, -1, -1,
                        Collections.emptyList()), false);
            } else {
                publish(SafeDriveState.inactive(), false);
            }
            return;
        }
        sBlockedEndBounds = null;
        sPreDrawerMode = MODE_UNKNOWN;
        sPreDrawerState = null;

        // Locate right-edge "메뉴 버튼" in bottom 24% — present in BOTH safety drive & route guidance
        AccessibilityNodeInfo menuNode = findBottomMenuNode(root, rootBounds.bottom, dispW, dispH, new int[]{0});
        AccessibilityNodeInfo endTextNode = findEndTextNode(root, rootBounds.bottom, dispH, new int[]{0});

        AccessibilityNodeInfo anchor = endTextNode != null ? endTextNode : menuNode;
        if (anchor == null || menuNode == null) {
            publish(SafeDriveState.inactive());
            return;
        }

        AccessibilityNodeInfo anchorClick = findClickableAncestor(anchor);
        Rect anchorBounds = new Rect();
        (anchorClick != null ? anchorClick : anchor).getBoundsInScreen(anchorBounds);

        int barTop = anchorBounds.top;
        AccessibilityNodeInfo barContainer = findBarContainer(anchorClick != null ? anchorClick : anchor, dispW, rootBounds.bottom);
        if (barContainer == null && menuNode != anchor) {
            barContainer = findBarContainer(menuNode, dispW, rootBounds.bottom);
        }
        if (barContainer != null) {
            Rect cb = new Rect();
            barContainer.getBoundsInScreen(cb);
            if (cb.top > rootBounds.bottom - Math.round(dispH * 0.25f) && cb.top < barTop) {
                barTop = cb.top;
            }
        }
        int barHeightPx = Math.max(0, rootBounds.bottom - barTop);

        Rect menuBounds = new Rect();
        menuNode.getBoundsInScreen(menuBounds);
        int menuCx = menuBounds.centerX();
        int menuCy = menuBounds.centerY();

        List<String> barTexts = new ArrayList<>();
        AccessibilityNodeInfo[] unusedMenu = {menuNode};
        scanBarSiblings(barContainer != null ? barContainer : root, barTop - 16, rootBounds.bottom, dispW, barTexts, unusedMenu, new int[]{0});

        String joined = joinTexts(barTexts);
        String[] barDist = HeadunitNotifListener.parseDistance(joined);
        String[] barEta = HeadunitNotifListener.parseEta(joined);

        String barAddr = "";
        for (String t : barTexts) {
            if (t.matches("[0-9.:\\s]+") || "AM".equalsIgnoreCase(t) || "PM".equalsIgnoreCase(t)
                    || "분".equals(t) || "시간".equals(t) || "km".equalsIgnoreCase(t) || "m".equalsIgnoreCase(t)) {
                continue;
            }
            String candidate = HeadunitNotifListener.parseDestination(t);
            if (!candidate.isEmpty()) {
                barAddr = candidate;
                break;
            }
        }

        boolean isRouteBar = (endTextNode == null) && (!barDist[0].isEmpty() || !barEta[0].isEmpty());
        if (endTextNode == null && !isRouteBar) {
            publish(SafeDriveState.inactive());
            return;
        }

        HeadunitNotifListener.NavNotifInfo notif = HeadunitNotifListener.getNavInfo();
        String distVal = !barDist[0].isEmpty() ? barDist[0] : (notif.active ? notif.distValue : "");
        String distUnit = !barDist[0].isEmpty() ? barDist[1] : (notif.active ? notif.distUnit : "");
        String etaTime = !barEta[0].isEmpty() ? barEta[0] : (notif.active ? notif.etaTime : "");
        String etaAmPm = !barEta[0].isEmpty() ? barEta[1] : (notif.active ? notif.etaAmPm : "");

        String dest = "";
        if (isRouteBar || (notif.active && !notif.destination.isEmpty())) {
            if (!sCachedDestination.isEmpty()) dest = sCachedDestination;
            else if (notif.active && !notif.destination.isEmpty()) dest = notif.destination;
        }

        boolean isRoute = isRouteBar || !distVal.isEmpty() || !etaTime.isEmpty();
        if (!isRoute) sCachedDestination = "";

        String endLabel = "안내종료";
        int endCx = -1, endCy = -1;
        if (endTextNode != null) {
            endLabel = endTextNode.getText() != null ? endTextNode.getText().toString().trim() : "안내종료";
            AccessibilityNodeInfo endClick = findClickableAncestor(endTextNode);
            Rect eb = new Rect();
            (endClick != null ? endClick : endTextNode).getBoundsInScreen(eb);
            endCx = eb.centerX();
            endCy = eb.centerY();
        }

        // Collect live HUD telemetry from all TextViews on screen (works cleanly even at alpha=0f!)
        List<TextEntry> allTexts = new ArrayList<>();
        collectTextViews(root, allTexts, new int[]{0});
        String[] speedCam = extractSpeedAndCamera(allTexts, dispW, dispH);
        String[] turns = extractTurns(allTexts, dispW, dispH);
        String laneDist = extractLaneDist(allTexts, dispW, dispH, barTop);

        int scx = -1, scy = -1;
        AccessibilityNodeInfo searchNode = findDescNode(root, "검색", new int[]{0});
        if (searchNode != null) {
            Rect sr = new Rect();
            searchNode.getBoundsInScreen(sr);
            scx = sr.centerX();
            scy = sr.centerY();
        }

        SafeDriveState st = new SafeDriveState(
                true, isRoute, false, false, barAddr, dest,
                distVal, distUnit, etaTime, etaAmPm,
                endLabel, barHeightPx, true,
                endCx, endCy, menuCx, menuCy,
                speedCam[0], speedCam[1], speedCam[2], speedCam[3],
                turns[0], turns[1], turns[2], turns[3], turns[4],
                laneDist, scx, scy, -1, -1, -1, -1,
                Collections.emptyList());
        sPreDrawerState = st;
        publish(st);
    }

    private static final class TextEntry {
        final String text;
        final Rect bounds;
        TextEntry(String text, Rect bounds) {
            this.text = text;
            this.bounds = bounds;
        }
    }

    private void collectTextViews(AccessibilityNodeInfo node, List<TextEntry> out, int[] visited) {
        if (node == null || visited[0]++ > 480) return;
        CharSequence t = node.getText();
        if (t != null) {
            String s = t.toString().trim();
            if (!s.isEmpty()) {
                Rect r = new Rect();
                node.getBoundsInScreen(r);
                if (r.width() > 0 && r.height() > 0) {
                    out.add(new TextEntry(s, r));
                }
            }
        }
        int count = node.getChildCount();
        for (int i = 0; i < count; i++) {
            collectTextViews(node.getChild(i), out, visited);
        }
    }

    private String[] extractSpeedAndCamera(List<TextEntry> entries, int dispW, int dispH) {
        // Right top area (x >= 78%, y <= 55%) — sorted top-to-bottom
        List<TextEntry> right = new ArrayList<>();
        for (TextEntry e : entries) {
            if (e.bounds.centerX() >= Math.round(dispW * 0.78f)
                    && e.bounds.bottom <= Math.round(dispH * 0.58f)) {
                right.add(e);
            }
        }
        Collections.sort(right, Comparator.comparingInt(a -> a.bounds.top));

        String speed = "", limit = "", camDist = "", camType = "";
        for (TextEntry e : right) {
            String s = e.text;
            if (speed.isEmpty() && s.matches("\\d{1,3}") && e.bounds.top < Math.round(dispH * 0.22f)) {
                speed = s;
            } else if (limit.isEmpty() && s.matches("\\d{2,3}") && !speed.isEmpty() && e.bounds.top >= Math.round(dispH * 0.16f)) {
                limit = s;
            } else if (camDist.isEmpty() && s.matches("\\d+(?:\\.\\d+)?\\s*(?:m|km)")) {
                camDist = s.replace(" ", "");
            } else if (camType.isEmpty() && (s.contains("과속") || s.contains("단속") || s.contains("신호")
                    || s.contains("구간") || s.contains("이동식"))) {
                camType = s;
            }
        }
        return new String[]{speed, limit, camDist, camType};
    }

    private String[] extractTurns(List<TextEntry> entries, int dispW, int dispH) {
        // Left top area (x <= 32%, y <= 40%) — primary & secondary turn distance cards
        List<TextEntry> left = new ArrayList<>();
        for (TextEntry e : entries) {
            if (e.bounds.right <= Math.round(dispW * 0.34f)
                    && e.bounds.bottom <= Math.round(dispH * 0.42f)) {
                left.add(e);
            }
        }
        Collections.sort(left, (a, b) -> {
            int dy = a.bounds.top - b.bounds.top;
            return Math.abs(dy) > 20 ? dy : (a.bounds.left - b.bounds.left);
        });

        String t1d = "", t1u = "", t1r = "", t2d = "", t2u = "";
        int t1RowBottom = -1;
        for (TextEntry e : left) {
            String s = e.text;
            if (t1d.isEmpty() && s.matches("\\d+(?:\\.\\d+)?")) {
                t1d = s;
                t1RowBottom = e.bounds.bottom;
            } else if (!t1d.isEmpty() && t1u.isEmpty() && ("m".equalsIgnoreCase(s) || "km".equalsIgnoreCase(s))) {
                t1u = s.toLowerCase();
            } else if (!t1d.isEmpty() && t1r.isEmpty()
                    && e.bounds.top >= t1RowBottom - 15
                    && e.bounds.top <= t1RowBottom + 60
                    && !s.matches("\\d+(?:\\.\\d+)?") && !"m".equalsIgnoreCase(s) && !"km".equalsIgnoreCase(s)) {
                t1r = s;
            } else if (!t1d.isEmpty() && t2d.isEmpty() && e.bounds.top > t1RowBottom + 50 && s.matches("\\d+(?:\\.\\d+)?")) {
                t2d = s;
            } else if (!t2d.isEmpty() && t2u.isEmpty() && ("m".equalsIgnoreCase(s) || "km".equalsIgnoreCase(s))) {
                t2u = s.toLowerCase();
            }
        }
        return new String[]{t1d, t1u, t1r, t2d, t2u};
    }

    private String extractLaneDist(List<TextEntry> entries, int dispW, int dispH, int barTop) {
        for (TextEntry e : entries) {
            if (e.bounds.centerX() >= Math.round(dispW * 0.30f)
                    && e.bounds.centerX() <= Math.round(dispW * 0.70f)
                    && e.bounds.top >= Math.round(dispH * 0.65f)
                    && e.bounds.bottom <= barTop + 20) {
                if (e.text.matches("\\d+(?:\\.\\d+)?\\s*(?:m|km)")) {
                    return e.text.replace(" ", "");
                }
            }
        }
        return "";
    }

    private List<RouteOption> parseRouteOptions(AccessibilityNodeInfo root, int dispW, int dispH) {
        List<TextEntry> all = new ArrayList<>();
        collectTextViews(root, all, new int[]{0});
        List<RouteOption> out = new ArrayList<>();
        List<String> seenLabels = new ArrayList<>();
        String[] known = {
                "실시간 추천", "큰길우선", "거리우선", "무료우선", "최소시간",
                "자동차 전용", "어린이보호구역 회피", "어린이보호구역회피",
                "최단거리", "편한길", "고속도로 우선", "고속도로우선", "일반도로", "추천경로"
        };
        int maxLeft = Math.round(dispW * 0.42f);
        int minTop = Math.round(dispH * 0.14f);
        int maxDx = Math.round(dispW * 0.14f);
        int maxDy = Math.round(dispH * 0.24f);

        for (TextEntry e : all) {
            if (e.bounds.left > maxLeft || e.bounds.top < minTop) continue;
            if (e.text.isEmpty() || seenLabels.contains(e.text)) continue;
            boolean match = false;
            for (String k : known) {
                if (k.equals(e.text)) { match = true; break; }
            }
            // Fallback: catch any extra Naver Map route card that sits directly above a "N분" duration label
            if (!match && e.text.length() >= 2 && e.text.length() <= 12
                    && !e.text.contains("내위치") && !e.text.contains("도착")
                    && !e.text.contains("출발") && !e.text.contains("안내")
                    && !e.text.contains("원") && !e.text.matches(".*\\d+분.*")
                    && !e.text.matches("\\d+(?:\\.\\d+)?\\s*(?:km|m)")) {
                for (TextEntry other : all) {
                    if (Math.abs(other.bounds.centerX() - e.bounds.centerX()) > maxDx) continue;
                    int dy = other.bounds.top - e.bounds.bottom;
                    if (dy >= -12 && dy <= Math.round(dispH * 0.10f)
                            && other.text.matches("(?:\\d+시간\\s*)?\\d+분")) {
                        match = true;
                        break;
                    }
                }
            }
            if (!match) continue;
            // Find duration ("9분") and detail ("4.8km" / "17m", "통행료 0원") near this card
            String dur = "", dist = "", fee = "";
            for (TextEntry other : all) {
                if (Math.abs(other.bounds.centerX() - e.bounds.centerX()) > maxDx) continue;
                int dy = other.bounds.top - e.bounds.bottom;
                if (dy < -16 || dy > maxDy) continue;
                if (dur.isEmpty() && other.text.matches("(?:\\d+시간\\s*)?\\d+분")) dur = other.text;
                else if (dist.isEmpty() && other.text.matches("\\d+(?:\\.\\d+)?\\s*(?:km|m)")) dist = other.text;
                else if (fee.isEmpty() && (other.text.contains("원") || other.text.contains("무료"))) fee = other.text;
            }
            String detail = dist;
            if (!fee.isEmpty()) detail = detail.isEmpty() ? fee : (detail + " | " + fee);
            seenLabels.add(e.text);
            out.add(new RouteOption(e.text, dur, detail,
                    e.bounds.centerX(), e.bounds.centerY() + Math.round(dispH * 0.045f)));
            if (out.size() >= 8) break;
        }
        return out;
    }

    private boolean performNodeClick(boolean isEndButton) {
        AccessibilityNodeInfo root = findExtNmapRoot();
        if (root == null) return false;
        Rect rootBounds = new Rect();
        root.getBoundsInScreen(rootBounds);
        int dispH = rootBounds.height();
        int dispW = rootBounds.width();

        if (isEndButton) {
            AccessibilityNodeInfo endText = findEndTextNode(root, rootBounds.bottom, dispH, new int[]{0});
            if (endText == null) return false;
            AccessibilityNodeInfo endClick = findClickableAncestor(endText);
            return (endClick != null ? endClick : endText).performAction(AccessibilityNodeInfo.ACTION_CLICK);
        }

        AccessibilityNodeInfo menuNode = findBottomMenuNode(root, rootBounds.bottom, dispW, dispH, new int[]{0});
        if (menuNode != null) {
            AccessibilityNodeInfo mc = findClickableAncestor(menuNode);
            return (mc != null ? mc : menuNode).performAction(AccessibilityNodeInfo.ACTION_CLICK);
        }
        return false;
    }

    private void captureRoutePreviewDestination(AccessibilityNodeInfo root, int dispW, int dispH) {
        List<AccessibilityNodeInfo> topLeftTexts = new ArrayList<>();
        collectTopLeftTexts(root, dispW, dispH, topLeftTexts, new int[]{0});
        String best = "";
        int bestTop = -1;
        for (AccessibilityNodeInfo n : topLeftTexts) {
            CharSequence t = n.getText();
            if (t == null) continue;
            String s = t.toString().trim();
            if (s.length() < 2 || s.startsWith("내위치") || s.contains("출발") || s.equals("도착지 입력")) continue;
            Rect r = new Rect();
            n.getBoundsInScreen(r);
            if (r.top > bestTop) {
                bestTop = r.top;
                best = s;
            }
        }
        if (!best.isEmpty() && !best.equals(sCachedDestination)) {
            sCachedDestination = best;
            Log.i(TAG, "Cached destination from route preview: " + best);
        }
    }

    private void collectTopLeftTexts(AccessibilityNodeInfo node, int dispW, int dispH,
                                     List<AccessibilityNodeInfo> out, int[] visited) {
        if (node == null || visited[0]++ > 250) return;
        Rect r = new Rect();
        node.getBoundsInScreen(r);
        if (r.bottom <= Math.round(dispH * 0.30f) && r.left < Math.round(dispW * 0.42f)) {
            CharSequence t = node.getText();
            if (t != null && t.length() >= 2 && "android.widget.TextView".equals(String.valueOf(node.getClassName()))) {
                out.add(node);
            }
        }
        int count = node.getChildCount();
        for (int i = 0; i < count; i++) {
            collectTopLeftTexts(node.getChild(i), dispW, dispH, out, visited);
        }
    }

    private AccessibilityNodeInfo findExactTextNode(AccessibilityNodeInfo node, String target, int[] visited) {
        if (node == null || visited[0]++ > 400) return null;
        CharSequence t = node.getText();
        if (t != null && target.equals(t.toString().trim())) return node;
        int count = node.getChildCount();
        for (int i = 0; i < count; i++) {
            AccessibilityNodeInfo f = findExactTextNode(node.getChild(i), target, visited);
            if (f != null) return f;
        }
        return null;
    }

    private AccessibilityNodeInfo findDescNode(AccessibilityNodeInfo node, String descExact, int[] visited) {
        if (node == null || visited[0]++ > 450) return null;
        CharSequence d = node.getContentDescription();
        if (d != null && descExact.equals(d.toString().trim())) return node;
        int count = node.getChildCount();
        for (int i = 0; i < count; i++) {
            AccessibilityNodeInfo f = findDescNode(node.getChild(i), descExact, visited);
            if (f != null) return f;
        }
        return null;
    }

    private AccessibilityNodeInfo findDrawerEndButton(AccessibilityNodeInfo node, int[] visited) {
        if (node == null || visited[0]++ > 350) return null;
        CharSequence t = node.getText();
        if (t != null) {
            String s = t.toString().trim();
            if ("안내 종료".equals(s) || "안내종료".equals(s) || "길안내 종료".equals(s)) {
                return node;
            }
        }
        int count = node.getChildCount();
        for (int i = 0; i < count; i++) {
            AccessibilityNodeInfo f = findDrawerEndButton(node.getChild(i), visited);
            if (f != null) return f;
        }
        return null;
    }

    private AccessibilityNodeInfo findBottomMenuNode(AccessibilityNodeInfo node, int bottom, int dispW, int dispH, int[] visited) {
        if (node == null || visited[0]++ > 450) return null;
        CharSequence desc = node.getContentDescription();
        if (desc != null) {
            String ds = desc.toString().trim();
            if (ds.contains("메뉴") || ds.equalsIgnoreCase("menu")) {
                Rect r = new Rect();
                node.getBoundsInScreen(r);
                if (r.top >= bottom - Math.round(dispH * 0.25f) && r.bottom <= bottom + 8
                        && r.centerX() >= Math.round(dispW * 0.7f)) {
                    return node;
                }
            }
        }
        int count = node.getChildCount();
        for (int i = 0; i < count; i++) {
            AccessibilityNodeInfo found = findBottomMenuNode(node.getChild(i), bottom, dispW, dispH, visited);
            if (found != null) return found;
        }
        return null;
    }

    private String joinTexts(List<String> list) {
        StringBuilder sb = new StringBuilder();
        for (String s : list) {
            if (sb.length() > 0) sb.append(' ');
            sb.append(s);
        }
        return sb.toString();
    }

    private boolean hasMenuDrawerContent(AccessibilityNodeInfo node, int[] visited) {
        if (node == null || visited[0]++ > 350) return false;
        CharSequence t = node.getText();
        if (t != null) {
            String s = t.toString().trim();
            if ("안내음성 크기".equals(s) || "경고음 크기".equals(s) || "주행설정".equals(s) || "상세 설정".equals(s)) {
                return true;
            }
        }
        int count = node.getChildCount();
        for (int i = 0; i < count; i++) {
            if (hasMenuDrawerContent(node.getChild(i), visited)) return true;
        }
        return false;
    }

    private AccessibilityNodeInfo findEndTextNode(AccessibilityNodeInfo node, int bottom, int dispH, int[] visited) {
        if (node == null || visited[0]++ > 450) return null;
        CharSequence t = node.getText();
        if (t != null) {
            String s = t.toString().trim();
            if ("안내종료".equals(s) || "길안내종료".equals(s)) {
                Rect r = new Rect();
                node.getBoundsInScreen(r);
                if (r.top >= bottom - Math.round(dispH * 0.25f) && r.bottom <= bottom + 8) {
                    return node;
                }
            }
        }
        int count = node.getChildCount();
        for (int i = 0; i < count; i++) {
            AccessibilityNodeInfo found = findEndTextNode(node.getChild(i), bottom, dispH, visited);
            if (found != null) return found;
        }
        return null;
    }

    private AccessibilityNodeInfo findClickableAncestor(AccessibilityNodeInfo node) {
        AccessibilityNodeInfo cur = node;
        for (int i = 0; i < 4 && cur != null; i++) {
            if (cur.isClickable()) return cur;
            cur = cur.getParent();
        }
        return node;
    }

    private AccessibilityNodeInfo findBarContainer(AccessibilityNodeInfo node, int dispW, int bottom) {
        AccessibilityNodeInfo cur = node;
        AccessibilityNodeInfo best = null;
        for (int i = 0; i < 5 && cur != null; i++) {
            Rect r = new Rect();
            cur.getBoundsInScreen(r);
            int h = r.height();
            if (r.width() >= Math.round(dispW * 0.85f) && h >= 40 && h <= 320 && r.bottom >= bottom - 8) {
                best = cur;
            }
            cur = cur.getParent();
        }
        return best;
    }

    private void scanBarSiblings(AccessibilityNodeInfo node, int minTop, int maxBottom,
                                 int dispW, List<String> textsOut, AccessibilityNodeInfo[] menuOut, int[] visited) {
        if (node == null || visited[0]++ > 250) return;
        Rect r = new Rect();
        node.getBoundsInScreen(r);
        if (r.top >= minTop && r.bottom <= maxBottom + 8) {
            CharSequence desc = node.getContentDescription();
            if (desc != null && menuOut[0] == null) {
                String ds = desc.toString().trim();
                if ((ds.contains("메뉴") || ds.equalsIgnoreCase("menu")) && r.centerX() >= dispW * 0.7f) {
                    menuOut[0] = node;
                }
            }
            CharSequence text = node.getText();
            if (text != null) {
                String ts = text.toString().trim();
                if (!ts.isEmpty() && !"안내종료".equals(ts) && !"길안내종료".equals(ts)
                        && !"안내 종료".equals(ts) && !"길안내 종료".equals(ts)) {
                    textsOut.add(ts);
                }
            }
        }
        int count = node.getChildCount();
        for (int i = 0; i < count; i++) {
            scanBarSiblings(node.getChild(i), minTop, maxBottom, dispW, textsOut, menuOut, visited);
        }
    }

    private void publish(SafeDriveState st) {
        publish(st, true);
    }

    private void publish(SafeDriveState st, boolean updateMode) {
        SafeDriveState prev = sLastState;
        sLastState = st;
        if (updateMode) {
            if (st.isRoutePreview) sLastMode = MODE_ROUTE_PREVIEW;
            else if (st.active) sLastMode = st.isRouteGuidance ? MODE_ROUTE_GUIDANCE : MODE_SAFE_DRIVE;
            else sLastMode = MODE_NORMAL;
        }
        Listener l = sListener;
        if (l != null) {
            mMain.post(() -> {
                Listener cur = sListener;
                if (cur != null) cur.onSafeDriveState(st);
            });
        }
    }
}
