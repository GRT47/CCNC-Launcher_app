package com.btbridge.headunit;

import android.content.Context;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.os.Messenger;
import android.util.Log;
import android.view.MotionEvent;
import android.view.Surface;

import java.io.BufferedReader;
import java.io.InputStreamReader;

/**
 * Process-lifetime singleton managing the shared su-2000 RootMapDisplay daemon so both
 * MainActivity (Home Map card VirtualDisplay) and ExternalAppActivity (non-overlapping dock /
 * per-app DPI VirtualDisplay) coordinate cleanly over a single daemon without racing or
 * tearing down displays during Activity recreate().
 */
public final class LiveDisplayBridge {
    private static final String TAG = "BtHeadunitLiveMap";
    private static final Handler sMain = new Handler(Looper.getMainLooper());

    public interface CardListener {
        void onCardReady(int displayId);
        void onCardShown(int displayId);
        void onCardFullscreenDone();
        void onCardError(String msg);
    }

    public interface ExtListener {
        void onExtReady(int displayId);
        void onExtAppShown(int displayId, String pkg);
        void onExtError(String msg);
        void onExtAppEmpty(int displayId);
    }

    private static Messenger sHostMessenger;
    private static volatile Messenger sDaemon;
    private static volatile boolean sLaunching = false;
    private static volatile boolean sCardReady = false;
    private static volatile boolean sExtReady = false;
    private static volatile int sCardDisplayId = -1;
    private static volatile int sExtDisplayId = -1;

    private static CardListener sCardListener;
    private static ExtListener sExtListener;

    private static Bundle sPendingCard;
    private static Bundle sPendingExt;

    private LiveDisplayBridge() {}

    public static void setCardListener(CardListener listener) {
        sCardListener = listener;
    }

    public static void setExtListener(ExtListener listener) {
        sExtListener = listener;
    }

    public static boolean isDaemonAlive() {
        return sDaemon != null;
    }

    public static boolean isCardReady() {
        return sDaemon != null && sCardReady && sCardDisplayId > 0;
    }

    public static boolean isExtReady() {
        return sDaemon != null && sExtReady && sExtDisplayId > 0;
    }

    public static int getCardDisplayId() {
        return sCardDisplayId;
    }

    public static int getExtDisplayId() {
        return sExtDisplayId;
    }

    private static void ensureInit() {
        if (sHostMessenger != null) return;
        sHostMessenger = new Messenger(new Handler(Looper.getMainLooper(), LiveDisplayBridge::handleEvent));
        MapDisplayProvider.sHostMessenger = sHostMessenger;
        MapDisplayProvider.sListener = daemon -> sMain.post(() -> {
            sDaemon = daemon;
            sLaunching = false;
            Log.i(TAG, "Shared daemon connected");
            flushPending();
        });
    }

    private static void ensureDaemon(Context ctx) {
        ensureInit();
        if (sDaemon != null || sLaunching) return;
        sLaunching = true;
        final String apkPath = ctx.getApplicationInfo().sourceDir;
        new Thread(() -> {
            try {
                String cmd = "CLASSPATH=" + apkPath
                        + " /system/bin/app_process /system/bin com.btbridge.headunit.RootMapDisplay";
                Process p = new ProcessBuilder("su", "2000", "-c", cmd)
                        .redirectErrorStream(true).start();
                try (BufferedReader br = new BufferedReader(
                        new InputStreamReader(p.getInputStream()))) {
                    String line;
                    while ((line = br.readLine()) != null) {
                        Log.i(TAG, line);
                    }
                }
                int code = p.waitFor();
                Log.i(TAG, "Daemon exited code=" + code);
            } catch (Throwable t) {
                Log.w(TAG, "Daemon error: " + t.getMessage());
            } finally {
                sMain.post(() -> {
                    sLaunching = false;
                    sDaemon = null;
                    sCardReady = false;
                    sExtReady = false;
                    sCardDisplayId = -1;
                    sExtDisplayId = -1;
                    CardListener cl = sCardListener;
                    if (cl != null) cl.onCardError("daemon exited");
                    ExtListener el = sExtListener;
                    if (el != null && sPendingExt != null) {
                        sPendingExt = null;
                        el.onExtError("백그라운드 디스플레이 데몬을 시작할 수 없습니다.");
                    }
                });
            }
        }, "LiveDisplayDaemon").start();
    }

    private static void flushPending() {
        if (sDaemon == null) return;
        if (sPendingCard != null) {
            Bundle b = sPendingCard;
            sPendingCard = null;
            sendCmd(RootMapDisplay.MSG_SET_SURFACE, 0, b);
        }
        if (sPendingExt != null) {
            Bundle b = sPendingExt;
            sPendingExt = null;
            sendCmd(RootMapDisplay.MSG_OPEN_EXT_APP, 0, b);
        }
    }

    public static void updateCardSurface(Context ctx, Surface surface, int w, int h, int dpi, boolean launch) {
        ensureInit();
        MapDisplayProvider.sSurface = (surface != null && surface.isValid()) ? surface : null;
        MapDisplayProvider.sWidth = w;
        MapDisplayProvider.sHeight = h;
        MapDisplayProvider.sDpi = dpi;
        MapDisplayProvider.sLaunchCard = launch;

        Bundle b = new Bundle();
        if (surface != null && surface.isValid()) {
            b.putParcelable("surface", surface);
        }
        b.putInt("width", w);
        b.putInt("height", h);
        b.putInt("dpi", dpi);
        b.putBoolean("launch", launch);

        if (sDaemon != null) {
            sendCmd(RootMapDisplay.MSG_SET_SURFACE, 0, b);
        } else if (launch && surface != null && surface.isValid() && w >= 200 && h >= 150) {
            sPendingCard = b;
            ensureDaemon(ctx);
        }
    }

    public static void showNaverOnCard(boolean forceSafe) {
        sendCmd(RootMapDisplay.MSG_SHOW_ON_CARD, forceSafe ? 1 : 0, 0, null);
    }

    public static void moveNaverToDisplay0() {
        sendCmd(RootMapDisplay.MSG_MOVE_TO_FULLSCREEN, 0, null);
    }

    public static void setExtSurface(Surface surface, int w, int h, int dpi) {
        if (sDaemon == null) return;
        Bundle b = new Bundle();
        if (surface != null && surface.isValid()) {
            b.putParcelable("surface", surface);
        }
        b.putInt("width", w);
        b.putInt("height", h);
        b.putInt("dpi", dpi);
        sendCmd(RootMapDisplay.MSG_SET_EXT_SURFACE, 0, b);
    }

    public static void openExtApp(Context ctx, Surface surface, int w, int h, int dpi,
                                  String pkg, String activity, String uri, boolean forceUri) {
        ensureInit();
        Bundle b = new Bundle();
        if (surface != null && surface.isValid()) {
            b.putParcelable("surface", surface);
        }
        b.putInt("width", w);
        b.putInt("height", h);
        b.putInt("dpi", dpi);
        b.putString("pkg", pkg != null ? pkg : "");
        b.putString("activity", activity != null ? activity : "");
        b.putString("uri", uri != null ? uri : "");
        b.putBoolean("forceUri", forceUri);

        if (sDaemon != null) {
            sendCmd(RootMapDisplay.MSG_OPEN_EXT_APP, 0, b);
        } else {
            sPendingExt = b;
            ensureDaemon(ctx);
        }
    }

    public static void injectMotion(MotionEvent ev) {
        Messenger d = sDaemon;
        if (d == null || !sExtReady || sExtDisplayId <= 0 || ev == null) return;
        MotionEvent copy = MotionEvent.obtain(ev);
        try {
            Message m = Message.obtain(null, RootMapDisplay.MSG_INJECT_MOTION);
            Bundle b = new Bundle();
            b.putParcelable("ev", copy);
            m.setData(b);
            d.send(m);
        } catch (Throwable t) {
            Log.w(TAG, "injectMotion failed: " + t.getMessage());
        } finally {
            copy.recycle();
        }
    }

    public static void injectBack() {
        sendCmd(RootMapDisplay.MSG_INJECT_BACK, 0, null);
    }

    public static void injectTap(float x, float y) {
        Bundle b = new Bundle();
        b.putFloat("x", x);
        b.putFloat("y", y);
        sendCmd(RootMapDisplay.MSG_INJECT_TAP, 0, b);
    }

    public static void closeExt(boolean moveNavToCard, boolean forceSafe) {
        sPendingExt = null;
        sendCmd(RootMapDisplay.MSG_CLOSE_EXT, moveNavToCard ? 1 : 0, forceSafe ? 1 : 0, null);
    }

    public static void stopDaemon() {
        sPendingCard = null;
        sPendingExt = null;
        sendCmd(RootMapDisplay.MSG_STOP, 0, 0, null);
        sDaemon = null;
        sLaunching = false;
        sCardReady = false;
        sExtReady = false;
        sCardDisplayId = -1;
        sExtDisplayId = -1;
    }

    private static void sendCmd(int what, int arg1, Bundle data) {
        sendCmd(what, arg1, 0, data);
    }

    private static void sendCmd(int what, int arg1, int arg2, Bundle data) {
        Messenger d = sDaemon;
        if (d == null) return;
        try {
            Message m = Message.obtain(null, what, arg1, arg2);
            if (data != null) m.setData(data);
            d.send(m);
        } catch (Throwable t) {
            Log.w(TAG, "sendCmd(" + what + ") failed: " + t.getMessage());
            sDaemon = null;
            sCardReady = false;
            sExtReady = false;
            sCardDisplayId = -1;
            sExtDisplayId = -1;
        }
    }

    private static boolean handleEvent(Message msg) {
        String text = msg.getData() != null ? msg.getData().getString("msg", "") : "";
        switch (msg.what) {
            case RootMapDisplay.EVT_DAEMON_READY:
                Log.i(TAG, "EVT_DAEMON_READY");
                return true;
            case RootMapDisplay.EVT_READY:
                sCardDisplayId = msg.arg1;
                sCardReady = (msg.arg1 > 0);
                Log.i(TAG, "EVT_READY: " + text);
                if (sCardListener != null) sCardListener.onCardReady(msg.arg1);
                return true;
            case RootMapDisplay.EVT_ON_CARD:
                Log.i(TAG, "EVT_ON_CARD: " + text);
                if (sCardListener != null) sCardListener.onCardShown(msg.arg1);
                return true;
            case RootMapDisplay.EVT_FULLSCREEN_DONE:
                Log.i(TAG, "EVT_FULLSCREEN_DONE");
                if (sCardListener != null) sCardListener.onCardFullscreenDone();
                return true;
            case RootMapDisplay.EVT_ERROR:
                sCardReady = false;
                Log.w(TAG, "EVT_ERROR: " + text);
                if (sCardListener != null) sCardListener.onCardError(text);
                return true;
            case RootMapDisplay.EVT_EXT_READY:
                sExtDisplayId = msg.arg1;
                sExtReady = (msg.arg1 > 0);
                Log.i(TAG, "EVT_EXT_READY: " + text);
                if (sExtListener != null) sExtListener.onExtReady(msg.arg1);
                return true;
            case RootMapDisplay.EVT_EXT_APP_SHOWN:
                sExtDisplayId = msg.arg1;
                sExtReady = (msg.arg1 > 0);
                Log.i(TAG, "EVT_EXT_APP_SHOWN: " + text);
                if (sExtListener != null) sExtListener.onExtAppShown(msg.arg1, text);
                return true;
            case RootMapDisplay.EVT_EXT_ERROR:
                Log.w(TAG, "EVT_EXT_ERROR: " + text);
                if (sExtListener != null) sExtListener.onExtError(text);
                return true;
            case RootMapDisplay.EVT_EXT_EMPTY:
                Log.i(TAG, "EVT_EXT_EMPTY: displayId=" + msg.arg1);
                if (sExtListener != null) sExtListener.onExtAppEmpty(msg.arg1);
                return true;
            default:
                return false;
        }
    }
}
