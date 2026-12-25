package com.btbridge.headunit;

import android.content.AttributionSource;
import android.content.ComponentName;
import android.os.Binder;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Message;
import android.os.Messenger;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.InputEvent;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.Surface;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.concurrent.Executor;

/**
 * Unified background helper invoked as uid=2000 (com.android.shell, holds ADD_TRUSTED_DISPLAY,
 * MANAGE_ACTIVITY_TASKS, START_ACTIVITIES_FROM_BACKGROUND, INJECT_EVENTS) via su 2000 + app_process.
 *
 * Manages up to two independent VirtualDisplays:
 *  1. "BtHeadunitNav" (Home Map card): live Naver Map safe-driving mode at 240 dpi.
 *  2. "BtHeadunitExt" (ExternalAppActivity): any external app sized to exclude the bottom dock
 *     and/or rendered at its own per-app densityDpi, with multi-touch & BACK key injection.
 * Automatically releases both VirtualDisplays and exits when the host process dies.
 */
public final class RootMapDisplay {
    private static final String SHELL_PKG = "com.android.shell";
    private static final int SHELL_UID = 2000;
    private static final String HOST_PKG = "com.btbridge.headunit";
    private static final String NMAP_PKG = "com.nhn.android.nmap";
    private static final String NMAP_SAFE_URI = "nmap://navigation?appname=" + HOST_PKG;

    // Commands host -> daemon
    public static final int MSG_SET_SURFACE = 1;
    public static final int MSG_SHOW_ON_CARD = 2;
    public static final int MSG_MOVE_TO_FULLSCREEN = 3;
    public static final int MSG_STOP = 4;
    public static final int MSG_SET_EXT_SURFACE = 5;
    public static final int MSG_OPEN_EXT_APP = 6;
    public static final int MSG_INJECT_MOTION = 7;
    public static final int MSG_INJECT_BACK = 8;
    public static final int MSG_CLOSE_EXT = 9;
    public static final int MSG_INJECT_TAP = 10;

    // Events daemon -> host
    public static final int EVT_READY = 101;
    public static final int EVT_ERROR = 102;
    public static final int EVT_FULLSCREEN_DONE = 103;
    public static final int EVT_ON_CARD = 104;
    public static final int EVT_EXT_READY = 105;
    public static final int EVT_EXT_APP_SHOWN = 106;
    public static final int EVT_EXT_ERROR = 107;
    public static final int EVT_DAEMON_READY = 108;
    public static final int EVT_EXT_EMPTY = 109;

    private static Object sIDm;
    private static Object sIwm;
    private static Object sAtm;
    private static Object sInputMgr;
    private static Method sInjectInput;
    private static Method sSetDisplayId;

    // Home Map card VirtualDisplay
    private static Object sVdCallback;
    private static int sDisplayId = -1;

    // ExternalAppActivity VirtualDisplay
    private static Object sExtVdCallback;
    private static int sExtDisplayId = -1;
    private static int sExtW = 0;
    private static int sExtH = 0;
    private static int sExtDpi = 0;
    private static boolean sExtExpectTask = false;
    private static boolean sExtTaskSeen = false;
    private static int sExtEmptyHits = 0;
    private static long sExtOpenedAtMs = 0L;

    private static final Runnable sExtWatchRunnable = new Runnable() {
        @Override
        public void run() {
            if (sStopping || !sExtExpectTask || sExtDisplayId <= 0 || sMainHandler == null) return;
            if (hasVisibleTaskOnExt()) {
                sExtTaskSeen = true;
                sExtEmptyHits = 0;
                sMainHandler.postDelayed(this, 500L);
            } else if (sExtTaskSeen) {
                sExtEmptyHits++;
                if (sExtEmptyHits >= 2) {
                    sExtExpectTask = false;
                    sExtTaskSeen = false;
                    sExtEmptyHits = 0;
                    System.out.println("EVT:extEmpty displayId=" + sExtDisplayId);
                    sendHost(EVT_EXT_EMPTY, sExtDisplayId, "");
                } else {
                    sMainHandler.postDelayed(this, 220L);
                }
            } else if (SystemClock.uptimeMillis() - sExtOpenedAtMs < 6000L) {
                sMainHandler.postDelayed(this, 450L);
            } else {
                sExtExpectTask = false;
            }
        }
    };

    private static Messenger sHost;
    private static Handler sMainHandler;
    private static boolean sStopping = false;

    private RootMapDisplay() {}

    @SuppressWarnings("deprecation")
    public static void main(String[] args) {
        try {
            Looper.prepareMainLooper();
            sMainHandler = new Handler(Looper.getMainLooper(), RootMapDisplay::handleMessage);
            Messenger self = new Messenger(sMainHandler);

            Class<?> smCls = Class.forName("android.os.ServiceManager");
            Method getService = smCls.getMethod("getService", String.class);

            IBinder amBinder = (IBinder) getService.invoke(null, "activity");
            Object iam = Class.forName("android.app.IActivityManager$Stub")
                    .getMethod("asInterface", IBinder.class).invoke(null, amBinder);

            IBinder atmBinder = (IBinder) getService.invoke(null, "activity_task");
            sAtm = Class.forName("android.app.IActivityTaskManager$Stub")
                    .getMethod("asInterface", IBinder.class).invoke(null, atmBinder);

            IBinder dmBinder = (IBinder) getService.invoke(null, "display");
            sIDm = Class.forName("android.hardware.display.IDisplayManager$Stub")
                    .getMethod("asInterface", IBinder.class).invoke(null, dmBinder);

            try {
                IBinder wmBinder = (IBinder) getService.invoke(null, "window");
                sIwm = Class.forName("android.view.IWindowManager$Stub")
                        .getMethod("asInterface", IBinder.class).invoke(null, wmBinder);
            } catch (Throwable t) {
                System.out.println("WARN:window service unavailable: " + t.getMessage());
            }

            try {
                IBinder inBinder = (IBinder) getService.invoke(null, "input");
                sInputMgr = Class.forName("android.hardware.input.IInputManager$Stub")
                        .getMethod("asInterface", IBinder.class).invoke(null, inBinder);
                sInjectInput = sInputMgr.getClass().getMethod("injectInputEvent", InputEvent.class, int.class);
                sSetDisplayId = InputEvent.class.getMethod("setDisplayId", int.class);
            } catch (Throwable t) {
                System.out.println("WARN:input service unavailable: " + t.getMessage());
            }

            // Connect to MapDisplayProvider via IActivityManager.getContentProviderExternal
            IBinder token = new Binder();
            Method getCp = iam.getClass().getMethod("getContentProviderExternal",
                    String.class, int.class, IBinder.class, String.class);
            Object holder = getCp.invoke(iam, MapDisplayProvider.AUTHORITY, 0, token, "RootMapDisplay");
            if (holder == null) {
                System.out.println("ERR:provider holder null");
                System.exit(3);
            }
            Field provField = holder.getClass().getField("provider");
            Object iCp = provField.get(holder);
            if (iCp == null) {
                System.out.println("ERR:IContentProvider null");
                System.exit(4);
            }

            AttributionSource attr = new AttributionSource.Builder(SHELL_UID)
                    .setPackageName(SHELL_PKG)
                    .build();

            Bundle req = new Bundle();
            req.putBinder("cmd", self.getBinder());

            Method callM = iCp.getClass().getMethod("call",
                    AttributionSource.class, String.class, String.class, String.class, Bundle.class);
            Bundle reply = (Bundle) callM.invoke(iCp, attr, MapDisplayProvider.AUTHORITY,
                    MapDisplayProvider.METHOD_HANDSHAKE, null, req);

            try {
                Method remCp = iam.getClass().getMethod("removeContentProviderExternal",
                        String.class, IBinder.class);
                remCp.invoke(iam, MapDisplayProvider.AUTHORITY, token);
            } catch (Throwable ignored) {}

            if (reply == null) {
                System.out.println("ERR:handshake reply null");
                System.exit(5);
            }

            IBinder hostBinder = reply.getBinder("host");
            if (hostBinder == null) {
                System.out.println("ERR:host binder null");
                System.exit(6);
            }
            sHost = new Messenger(hostBinder);
            hostBinder.linkToDeath(() -> {
                if (sMainHandler != null) {
                    sMainHandler.post(RootMapDisplay::shutdown);
                } else {
                    System.exit(0);
                }
            }, 0);

            System.out.println("OK:daemon_ready");
            sendHost(EVT_DAEMON_READY, 0, "daemon_ready");

            // Optionally initialize the Home Map card display immediately if a Surface is already waiting
            reply.setClassLoader(Surface.class.getClassLoader());
            Surface surface = Build.VERSION.SDK_INT >= 33
                    ? reply.getParcelable("surface", Surface.class)
                    : reply.getParcelable("surface");
            int w = reply.getInt("width", 0);
            int h = reply.getInt("height", 0);
            int dpi = Math.max(120, reply.getInt("dpi", 240));
            boolean launchCard = reply.getBoolean("launchCard", false);

            if (launchCard && surface != null && surface.isValid() && w >= 200 && h >= 150) {
                ensureCardDisplay(surface, w, h, dpi);
            }

            Looper.loop();
        } catch (Throwable t) {
            Throwable root = t.getCause() != null ? t.getCause() : t;
            String msg = root.getClass().getSimpleName() + ": " + root.getMessage();
            System.out.println("ERR:" + msg);
            sendHost(EVT_ERROR, 0, msg);
            shutdown();
        }
    }

    @SuppressWarnings("deprecation")
    private static boolean handleMessage(Message msg) {
        if (sStopping) return true;
        try {
            switch (msg.what) {
                case MSG_SET_SURFACE: {
                    Bundle b = msg.getData();
                    if (b == null) return true;
                    b.setClassLoader(Surface.class.getClassLoader());
                    Surface s = Build.VERSION.SDK_INT >= 33
                            ? b.getParcelable("surface", Surface.class)
                            : b.getParcelable("surface");
                    int w = b.getInt("width", 0);
                    int h = b.getInt("height", 0);
                    int dpi = Math.max(120, b.getInt("dpi", 240));
                    boolean launch = b.getBoolean("launch", false);
                    if (sDisplayId <= 0) {
                        if (s != null && s.isValid() && w >= 200 && h >= 150) {
                            ensureCardDisplay(s, w, h, dpi);
                        }
                    } else {
                        updateVirtualDisplay(sVdCallback, s, w, h, dpi);
                        if (launch && s != null && s.isValid()) {
                            showNaverOnDisplay(sDisplayId, true);
                            sendHost(EVT_ON_CARD, sDisplayId, "card");
                        }
                    }
                    return true;
                }
                case MSG_SHOW_ON_CARD: {
                    if (sDisplayId > 0) {
                        boolean forceSafe = (msg.arg1 == 1);
                        showNaverOnDisplay(sDisplayId, forceSafe);
                        sendHost(EVT_ON_CARD, sDisplayId, "card");
                    }
                    return true;
                }
                case MSG_MOVE_TO_FULLSCREEN: {
                    moveNaverToDisplay0();
                    sendHost(EVT_FULLSCREEN_DONE, 0, "fullscreen");
                    return true;
                }
                case MSG_SET_EXT_SURFACE: {
                    Bundle b = msg.getData();
                    if (b == null) return true;
                    b.setClassLoader(Surface.class.getClassLoader());
                    Surface s = Build.VERSION.SDK_INT >= 33
                            ? b.getParcelable("surface", Surface.class)
                            : b.getParcelable("surface");
                    int w = b.getInt("width", 0);
                    int h = b.getInt("height", 0);
                    int dpi = Math.max(120, b.getInt("dpi", 450));
                    if (sExtDisplayId <= 0) {
                        if (s != null && s.isValid() && w >= 200 && h >= 150) {
                            ensureExtDisplay(s, w, h, dpi);
                        }
                    } else {
                        if (s != null && s.isValid() && w >= 200 && h >= 150) {
                            sExtW = w;
                            sExtH = h;
                            sExtDpi = dpi;
                        }
                        updateVirtualDisplay(sExtVdCallback, s, w, h, dpi);
                    }
                    return true;
                }
                case MSG_OPEN_EXT_APP: {
                    Bundle b = msg.getData();
                    if (b == null) return true;
                    b.setClassLoader(Surface.class.getClassLoader());
                    Surface s = Build.VERSION.SDK_INT >= 33
                            ? b.getParcelable("surface", Surface.class)
                            : b.getParcelable("surface");
                    int w = b.getInt("width", 0);
                    int h = b.getInt("height", 0);
                    int dpi = Math.max(120, b.getInt("dpi", 450));
                    String pkg = b.getString("pkg", "");
                    String act = b.getString("activity", "");
                    String uri = b.getString("uri", "");
                    boolean forceUri = b.getBoolean("forceUri", false);

                    if (s == null || !s.isValid() || w < 200 || h < 150) {
                        sendHost(EVT_EXT_ERROR, 0, "ext surface invalid");
                        return true;
                    }
                    if (!ensureExtDisplay(s, w, h, dpi)) {
                        return true;
                    }
                    if (pkg != null && !pkg.isEmpty()) {
                        showAppOnDisplay(sExtDisplayId, pkg, act, uri, forceUri);
                        sendHost(EVT_EXT_APP_SHOWN, sExtDisplayId, pkg);
                        startExtWatch();
                    }
                    return true;
                }
                case MSG_INJECT_MOTION: {
                    Bundle b = msg.getData();
                    if (b == null || sExtDisplayId <= 0 || sInputMgr == null || sInjectInput == null) {
                        return true;
                    }
                    b.setClassLoader(MotionEvent.class.getClassLoader());
                    MotionEvent ev = Build.VERSION.SDK_INT >= 33
                            ? b.getParcelable("ev", MotionEvent.class)
                            : b.getParcelable("ev");
                    if (ev != null) {
                        try {
                            injectOnExt(ev);
                        } finally {
                            ev.recycle();
                        }
                    }
                    return true;
                }
                case MSG_INJECT_BACK: {
                    if (sExtDisplayId > 0) {
                        injectKeyOnExt(KeyEvent.KEYCODE_BACK);
                        if (sExtExpectTask && sMainHandler != null) {
                            sMainHandler.removeCallbacks(sExtWatchRunnable);
                            sMainHandler.postDelayed(sExtWatchRunnable, 260L);
                        }
                    }
                    return true;
                }
                case MSG_INJECT_TAP: {
                    Bundle b = msg.getData();
                    if (b != null && sExtDisplayId > 0) {
                        injectTapOnExt(b.getFloat("x", -1f), b.getFloat("y", -1f));
                    }
                    return true;
                }
                case MSG_CLOSE_EXT: {
                    stopExtWatch();
                    boolean moveNavBack = (msg.arg1 == 1);
                    boolean forceSafe = (msg.arg2 == 1);
                    if (moveNavBack && sDisplayId > 0 && sExtDisplayId > 0) {
                        int[] nav = findTaskByPkg(NMAP_PKG);
                        if (nav != null && nav[1] == sExtDisplayId) {
                            moveTaskToDisplay(nav[0], sDisplayId);
                            if (forceSafe) {
                                launchUri(sDisplayId, NMAP_PKG, NMAP_SAFE_URI);
                            }
                        }
                    }
                    if (sExtVdCallback != null) {
                        updateVirtualDisplay(sExtVdCallback, null, 0, 0, sExtDpi > 0 ? sExtDpi : 450);
                    }
                    return true;
                }
                case MSG_STOP: {
                    shutdown();
                    return true;
                }
                default:
                    return false;
            }
        } catch (Throwable t) {
            Throwable root = t.getCause() != null ? t.getCause() : t;
            String err = root.getClass().getSimpleName() + ": " + root.getMessage();
            System.out.println("ERR:msg=" + msg.what + " " + err);
            if (msg.what == MSG_SET_EXT_SURFACE || msg.what == MSG_OPEN_EXT_APP) {
                sendHost(EVT_EXT_ERROR, 0, err);
            } else {
                sendHost(EVT_ERROR, 0, err);
            }
            return true;
        }
    }

    private static boolean ensureCardDisplay(Surface surface, int w, int h, int dpi) {
        try {
            if (sDisplayId <= 0) {
                Object[] created = createVirtualDisplay("BtHeadunitNav", surface, w, h, dpi, true);
                sVdCallback = created[0];
                sDisplayId = (Integer) created[1];
                if (sDisplayId <= 0) {
                    sendHost(EVT_ERROR, 0, "createVirtualDisplay failed (" + sDisplayId + ")");
                    return false;
                }
                System.out.println("OK:cardDisplayId=" + sDisplayId);
                sendHost(EVT_READY, sDisplayId, "display=" + sDisplayId);
            } else {
                updateVirtualDisplay(sVdCallback, surface, w, h, dpi);
            }
            showNaverOnDisplay(sDisplayId, true);
            sendHost(EVT_ON_CARD, sDisplayId, "launched");
            return true;
        } catch (Throwable t) {
            Throwable root = t.getCause() != null ? t.getCause() : t;
            sendHost(EVT_ERROR, 0, root.getClass().getSimpleName() + ": " + root.getMessage());
            return false;
        }
    }

    private static boolean ensureExtDisplay(Surface surface, int w, int h, int dpi) {
        try {
            if (sExtDisplayId <= 0) {
                Object[] created = createVirtualDisplay("BtHeadunitExt", surface, w, h, dpi, false);
                sExtVdCallback = created[0];
                sExtDisplayId = (Integer) created[1];
                if (sExtDisplayId <= 0) {
                    sendHost(EVT_EXT_ERROR, 0, "createExtVirtualDisplay failed (" + sExtDisplayId + ")");
                    return false;
                }
                sExtW = w;
                sExtH = h;
                sExtDpi = dpi;
                enableLocalImeOnDisplay(sExtDisplayId);
                System.out.println("OK:extDisplayId=" + sExtDisplayId + " (" + w + "x" + h + "@" + dpi + ")");
                sendHost(EVT_EXT_READY, sExtDisplayId, w + "x" + h + "@" + dpi);
            } else {
                boolean needResize = (w != sExtW || h != sExtH || dpi != sExtDpi);
                updateVirtualDisplay(sExtVdCallback, surface, needResize ? w : 0, needResize ? h : 0, dpi);
                if (needResize) {
                    sExtW = w;
                    sExtH = h;
                    sExtDpi = dpi;
                    System.out.println("OK:extResize " + w + "x" + h + "@" + dpi);
                }
            }
            return true;
        } catch (Throwable t) {
            Throwable root = t.getCause() != null ? t.getCause() : t;
            sendHost(EVT_EXT_ERROR, 0, root.getClass().getSimpleName() + ": " + root.getMessage());
            return false;
        }
    }

    private static void enableLocalImeOnDisplay(int displayId) {
        if (sIwm == null || displayId <= 0) return;
        try {
            // WindowManager.DISPLAY_IME_POLICY_LOCAL = 0 (shows Gboard inside this VirtualDisplay)
            Method m = sIwm.getClass().getMethod("setDisplayImePolicy", int.class, int.class);
            m.invoke(sIwm, displayId, 0);
            int cur = -1;
            try {
                Method g = sIwm.getClass().getMethod("getDisplayImePolicy", int.class);
                cur = (Integer) g.invoke(sIwm, displayId);
            } catch (Throwable ignored) {}
            System.out.println("OK:extImePolicy=" + cur + " displayId=" + displayId);
        } catch (Throwable t) {
            Throwable root = t.getCause() != null ? t.getCause() : t;
            System.out.println("WARN:setDisplayImePolicy failed (" + root.getClass().getSimpleName() + ": " + root.getMessage() + ")");
            try {
                Method m2 = sIwm.getClass().getMethod("setShouldShowIme", int.class, boolean.class);
                m2.invoke(sIwm, displayId, true);
                System.out.println("OK:setShouldShowIme=true displayId=" + displayId);
            } catch (Throwable t2) {
                Throwable r2 = t2.getCause() != null ? t2.getCause() : t2;
                System.out.println("WARN:setShouldShowIme failed (" + r2.getClass().getSimpleName() + ": " + r2.getMessage() + ")");
            }
        }
    }

    private static Object[] createVirtualDisplay(String name, Surface surface, int w, int h, int dpi, boolean disableFocusSteal) throws Exception {
        Class<?> vdCbCls = Class.forName("android.hardware.display.DisplayManagerGlobal$VirtualDisplayCallback");
        Class<?> vdUserCbCls = Class.forName("android.hardware.display.VirtualDisplay$Callback");
        Constructor<?> cbCtor = vdCbCls.getDeclaredConstructor(vdUserCbCls, Executor.class);
        cbCtor.setAccessible(true);
        Executor exec = cmd -> { if (sMainHandler != null) sMainHandler.post(cmd); else cmd.run(); };
        Object cb = cbCtor.newInstance(null, exec);

        int fullFlags = dmFlag("VIRTUAL_DISPLAY_FLAG_PUBLIC")
                | dmFlag("VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY")
                | dmFlag("VIRTUAL_DISPLAY_FLAG_SUPPORTS_TOUCH")
                | dmFlag("VIRTUAL_DISPLAY_FLAG_TRUSTED")
                | dmFlag("VIRTUAL_DISPLAY_FLAG_OWN_FOCUS")
                | dmFlag("VIRTUAL_DISPLAY_FLAG_DESTROY_CONTENT_ON_REMOVAL")
                | dmFlag("VIRTUAL_DISPLAY_FLAG_ALWAYS_UNLOCKED");
        if (disableFocusSteal) {
            fullFlags |= dmFlag("VIRTUAL_DISPLAY_FLAG_STEAL_TOP_FOCUS_DISABLED");
        }

        int safeFlags = dmFlag("VIRTUAL_DISPLAY_FLAG_PUBLIC")
                | dmFlag("VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY")
                | dmFlag("VIRTUAL_DISPLAY_FLAG_SUPPORTS_TOUCH")
                | dmFlag("VIRTUAL_DISPLAY_FLAG_DESTROY_CONTENT_ON_REMOVAL");

        int dispId;
        try {
            dispId = invokeCreateVd(name, cb, surface, w, h, dpi, fullFlags);
        } catch (Throwable t) {
            System.out.println("WARN:fullFlags failed (" + t.getMessage() + "), retrying safeFlags");
            dispId = invokeCreateVd(name, cb, surface, w, h, dpi, safeFlags);
        }
        return new Object[]{cb, dispId};
    }

    private static int invokeCreateVd(String name, Object cb, Surface surface, int w, int h, int dpi, int flags) throws Exception {
        Class<?> builderCls = Class.forName("android.hardware.display.VirtualDisplayConfig$Builder");
        Object builder = builderCls.getConstructor(String.class, int.class, int.class, int.class)
                .newInstance(name, w, h, dpi);
        builderCls.getMethod("setSurface", Surface.class).invoke(builder, surface);
        builderCls.getMethod("setFlags", int.class).invoke(builder, flags);
        Object cfg = builderCls.getMethod("build").invoke(builder);

        Class<?> cfgCls = Class.forName("android.hardware.display.VirtualDisplayConfig");
        Class<?> iVdCbCls = Class.forName("android.hardware.display.IVirtualDisplayCallback");
        Class<?> iMpCls = Class.forName("android.media.projection.IMediaProjection");
        Method create = sIDm.getClass().getMethod("createVirtualDisplay",
                cfgCls, iVdCbCls, iMpCls, String.class);
        return (Integer) create.invoke(sIDm, cfg, cb, null, SHELL_PKG);
    }

    private static void updateVirtualDisplay(Object cb, Surface surface, int w, int h, int dpi) throws Exception {
        if (cb == null || sIDm == null) return;
        Class<?> iVdCbCls = Class.forName("android.hardware.display.IVirtualDisplayCallback");
        if (w >= 200 && h >= 150) {
            Method resize = sIDm.getClass().getMethod("resizeVirtualDisplay",
                    iVdCbCls, int.class, int.class, int.class);
            resize.invoke(sIDm, cb, w, h, Math.max(120, dpi));
        }
        Method setSurf = sIDm.getClass().getMethod("setVirtualDisplaySurface",
                iVdCbCls, Surface.class);
        setSurf.invoke(sIDm, cb, (surface != null && surface.isValid()) ? surface : null);
    }

    private static void showNaverOnDisplay(int displayId, boolean forceSafe) {
        int[] task = findTaskByPkg(NMAP_PKG);
        if (task != null) {
            if (task[1] != displayId) {
                moveTaskToDisplay(task[0], displayId);
            }
            if (!forceSafe) return;
        }
        launchUri(displayId, NMAP_PKG, NMAP_SAFE_URI);
    }

    private static void showAppOnDisplay(int displayId, String pkg, String activity, String uri, boolean forceUri) {
        if (!forceUri) {
            int[] task = findTaskByPkg(pkg);
            if (task != null && moveTaskToDisplay(task[0], displayId)) {
                return;
            }
        }
        if (uri != null && !uri.isEmpty()) {
            int[] task = findTaskByPkg(pkg);
            if (task != null) {
                if (task[1] != displayId) {
                    moveTaskToDisplay(task[0], displayId);
                }
                if (!forceUri) return;
            }
            launchUri(displayId, pkg, uri);
            return;
        }
        if (activity != null && !activity.isEmpty()) {
            String component = activity.contains("/") ? activity : (pkg + "/" + activity);
            runCmd(new String[]{
                    "/system/bin/am", "start",
                    "--display", String.valueOf(displayId),
                    "-a", "android.intent.action.MAIN",
                    "-c", "android.intent.category.LAUNCHER",
                    "-n", component,
                    "-f", "0x10200000"
            });
            return;
        }
        runCmd(new String[]{
                "/system/bin/am", "start",
                "--display", String.valueOf(displayId),
                "-a", "android.intent.action.MAIN",
                "-c", "android.intent.category.LAUNCHER",
                "-p", pkg,
                "-f", "0x10200000"
        });
    }

    private static void moveNaverToDisplay0() {
        int[] task = findTaskByPkg(NMAP_PKG);
        if (task != null && moveTaskToDisplay(task[0], 0)) {
            return;
        }
        launchUri(0, NMAP_PKG, NMAP_SAFE_URI);
    }

    private static int[] findTaskByPkg(String pkg) {
        if (sAtm == null || pkg == null || pkg.isEmpty()) return null;
        try {
            Method getAll = sAtm.getClass().getMethod("getAllRootTaskInfos");
            List<?> list = (List<?>) getAll.invoke(sAtm);
            if (list == null) return null;
            for (Object info : list) {
                if (info == null) continue;
                ComponentName top = (ComponentName) getField(info, "topActivity");
                ComponentName base = (ComponentName) getField(info, "baseActivity");
                boolean match = (top != null && pkg.equals(top.getPackageName()))
                        || (base != null && pkg.equals(base.getPackageName()));
                if (match) {
                    int taskId = (Integer) getField(info, "taskId");
                    int dispId = (Integer) getField(info, "displayId");
                    return new int[]{taskId, dispId};
                }
            }
        } catch (Throwable t) {
            System.out.println("WARN:findTaskByPkg " + t.getMessage());
        }
        return null;
    }

    private static boolean moveTaskToDisplay(int taskId, int targetDisplayId) {
        try {
            Method m = sAtm.getClass().getMethod("moveRootTaskToDisplayOnTopOrBottom",
                    int.class, int.class, boolean.class);
            m.invoke(sAtm, taskId, targetDisplayId, true);
            return true;
        } catch (Throwable t) {
            try {
                Method m2 = sAtm.getClass().getMethod("moveRootTaskToDisplay", int.class, int.class);
                m2.invoke(sAtm, taskId, targetDisplayId);
                return true;
            } catch (Throwable t2) {
                System.out.println("WARN:moveTask failed " + t2.getMessage());
                return false;
            }
        }
    }

    private static void launchUri(int displayId, String pkg, String uri) {
        runCmd(new String[]{
                "/system/bin/am", "start",
                "--display", String.valueOf(displayId),
                "-a", "android.intent.action.VIEW",
                "-d", uri,
                "-f", "0x10000000",
                pkg
        });
    }

    private static void injectOnExt(InputEvent ev) {
        if (ev == null || sInputMgr == null || sInjectInput == null || sExtDisplayId <= 0) return;
        try {
            if (sSetDisplayId != null) {
                sSetDisplayId.invoke(ev, sExtDisplayId);
            }
            sInjectInput.invoke(sInputMgr, ev, 0);
        } catch (Throwable t) {
            System.out.println("WARN:injectOnExt " + t.getMessage());
        }
    }

    private static void injectKeyOnExt(int keyCode) {
        long now = SystemClock.uptimeMillis();
        int flags = KeyEvent.FLAG_FROM_SYSTEM | KeyEvent.FLAG_VIRTUAL_HARD_KEY;
        KeyEvent down = new KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0, 0,
                KeyCharacterMap.VIRTUAL_KEYBOARD, 0, flags, InputDevice.SOURCE_KEYBOARD);
        KeyEvent up = new KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0, 0,
                KeyCharacterMap.VIRTUAL_KEYBOARD, 0, flags, InputDevice.SOURCE_KEYBOARD);
        injectOnExt(down);
        injectOnExt(up);
    }

    private static void injectTapOnExt(float x, float y) {
        if (x < 0f || y < 0f) return;
        long downTime = SystemClock.uptimeMillis();
        MotionEvent down = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, x, y, 0);
        down.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        MotionEvent up = MotionEvent.obtain(downTime, downTime + 45L, MotionEvent.ACTION_UP, x, y, 0);
        up.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        try {
            injectOnExt(down);
            injectOnExt(up);
        } finally {
            down.recycle();
            up.recycle();
        }
    }

    private static void sendHost(int what, int arg1, String text) {
        if (sHost == null) return;
        try {
            Message m = Message.obtain(null, what, arg1, 0);
            if (text != null) {
                Bundle b = new Bundle();
                b.putString("msg", text);
                m.setData(b);
            }
            sHost.send(m);
        } catch (Throwable ignored) {}
    }

    private static void startExtWatch() {
        if (sMainHandler == null) return;
        sExtExpectTask = true;
        sExtTaskSeen = false;
        sExtEmptyHits = 0;
        sExtOpenedAtMs = SystemClock.uptimeMillis();
        sMainHandler.removeCallbacks(sExtWatchRunnable);
        sMainHandler.postDelayed(sExtWatchRunnable, 450L);
    }

    private static void stopExtWatch() {
        sExtExpectTask = false;
        sExtTaskSeen = false;
        sExtEmptyHits = 0;
        if (sMainHandler != null) sMainHandler.removeCallbacks(sExtWatchRunnable);
    }

    private static boolean hasVisibleTaskOnExt() {
        if (sAtm == null || sExtDisplayId <= 0) return true;
        try {
            Method getAll = sAtm.getClass().getMethod("getAllRootTaskInfos");
            List<?> list = (List<?>) getAll.invoke(sAtm);
            if (list == null) return false;
            for (Object info : list) {
                if (info == null) continue;
                int dispId = (Integer) getField(info, "displayId");
                if (dispId != sExtDisplayId) continue;
                ComponentName top = (ComponentName) getField(info, "topActivity");
                ComponentName base = (ComponentName) getField(info, "baseActivity");
                if (top == null && base == null) continue;
                Object vis = null;
                try {
                    vis = getField(info, "visible");
                } catch (NoSuchFieldException ignored) {
                    try {
                        vis = getField(info, "isVisible");
                    } catch (NoSuchFieldException ignored2) {}
                }
                if (vis instanceof Boolean && !((Boolean) vis)) continue;
                return true;
            }
            return false;
        } catch (Throwable t) {
            System.out.println("WARN:hasVisibleTaskOnExt " + t.getMessage());
            return true;
        }
    }

    private static void shutdown() {
        if (sStopping) return;
        sStopping = true;
        stopExtWatch();
        releaseDisplayCallback(sVdCallback);
        releaseDisplayCallback(sExtVdCallback);
        sVdCallback = null;
        sExtVdCallback = null;
        sDisplayId = -1;
        sExtDisplayId = -1;
        System.exit(0);
    }

    private static void releaseDisplayCallback(Object cb) {
        if (sIDm == null || cb == null) return;
        try {
            Class<?> iVdCbCls = Class.forName("android.hardware.display.IVirtualDisplayCallback");
            sIDm.getClass().getMethod("releaseVirtualDisplay", iVdCbCls).invoke(sIDm, cb);
        } catch (Throwable ignored) {}
    }

    private static int dmFlag(String name) {
        try {
            Field f = Class.forName("android.hardware.display.DisplayManager").getDeclaredField(name);
            f.setAccessible(true);
            return f.getInt(null);
        } catch (Throwable ignored) {
            return 0;
        }
    }

    private static Object getField(Object obj, String name) throws Exception {
        Class<?> c = obj.getClass();
        while (c != null) {
            try {
                Field f = c.getDeclaredField(name);
                f.setAccessible(true);
                return f.get(obj);
            } catch (NoSuchFieldException e) {
                c = c.getSuperclass();
            }
        }
        throw new NoSuchFieldException(name);
    }

    private static String runCmd(String[] cmd) {
        try {
            Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            StringBuilder sb = new StringBuilder();
            try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                String line;
                while ((line = br.readLine()) != null) sb.append(line).append('\n');
            }
            p.waitFor();
            return sb.toString();
        } catch (Throwable t) {
            return "ERR:" + t.getMessage();
        }
    }
}
