package com.btbridge.headunit;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Messenger;
import android.view.Surface;

/**
 * Narrow UID-restricted Binder bridge (uid 2000 shell / uid 0 root only) allowing
 * RootMapDisplay (running via su 2000 + app_process) to receive the Home Map card's
 * TextureView Surface and exchange Messengers for live VirtualDisplay embedding.
 */
public class MapDisplayProvider extends ContentProvider {
    public static final String AUTHORITY = "com.btbridge.headunit.mapdisplay";
    public static final String METHOD_HANDSHAKE = "handshake";
    public static final String METHOD_CARD_STATE = "card_clean_state";
    public static final String METHOD_REPORT_ACTIVE = "report_hook_active";
    public static final String METHOD_REPORT_LANE = "report_lane";
    public static final String METHOD_REPORT_TURN = "report_turn";
    public static final String METHOD_REPORT_SAFETY = "report_safety";
    public static final String METHOD_REPORT_SEARCH = "report_search";

    public static volatile Surface sSurface;
    public static volatile int sWidth;
    public static volatile int sHeight;
    public static volatile int sDpi;
    public static volatile boolean sLaunchCard;
    public static volatile boolean sHideExtOverlay;
    public static volatile String sLaneData = "";
    public static volatile long sLaneTimeMs = 0L;
    public static volatile String sTurnData = "";
    public static volatile long sTurnTimeMs = 0L;
    public static volatile String sSafetyData = "";
    public static volatile long sSafetyTimeMs = 0L;
    public static volatile String sSearchData = "";
    public static volatile long sSearchTimeMs = 0L;
    public static volatile Runnable sLaneListener;
    public static volatile Runnable sSearchListener;
    public static volatile Messenger sHostMessenger;
    public static volatile DaemonListener sListener;

    public interface DaemonListener {
        void onDaemonConnected(Messenger daemonMessenger);
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    private boolean isNaverMapCaller(int uid) {
        try {
            if (getContext() == null) return false;
            String[] pkgs = getContext().getPackageManager().getPackagesForUid(uid);
            if (pkgs == null) return false;
            for (String p : pkgs) {
                if (HeadunitPrefs.NAVER_MAP_PKG.equals(p)) return true;
            }
        } catch (Throwable ignored) {}
        return false;
    }

    @Override
    public Bundle call(String method, String arg, Bundle extras) {
        int uid = Binder.getCallingUid();
        if (METHOD_CARD_STATE.equals(method)) {
            if (uid != 2000 && uid != 0 && uid != android.os.Process.myUid() && !isNaverMapCaller(uid)) {
                throw new SecurityException("Unauthorized caller uid=" + uid);
            }
            Bundle reply = new Bundle();
            int mode = getContext() != null ? HeadunitPrefs.getHomeMapCleanMode(getContext()) : 0;
            reply.putInt("mode", mode);
            reply.putInt("cardDisplayId", LiveDisplayBridge.getCardDisplayId());
            reply.putInt("extDisplayId", LiveDisplayBridge.getExtDisplayId());
            reply.putBoolean("hideExtOverlay", sHideExtOverlay);
            return reply;
        }
        if (METHOD_REPORT_ACTIVE.equals(method)) {
            if (uid != 2000 && uid != 0 && !isNaverMapCaller(uid)) {
                throw new SecurityException("Unauthorized caller uid=" + uid);
            }
            if (getContext() != null) HeadunitPrefs.markXposedHookActive(getContext());
            Bundle reply = new Bundle();
            reply.putBoolean("ok", true);
            return reply;
        }
        if (METHOD_REPORT_LANE.equals(method)) {
            if (uid != 2000 && uid != 0 && !isNaverMapCaller(uid)) {
                throw new SecurityException("Unauthorized caller uid=" + uid);
            }
            String data = arg != null ? arg : "";
            sLaneData = data;
            sLaneTimeMs = System.currentTimeMillis();
            Runnable listener = sLaneListener;
            if (listener != null) listener.run();
            Bundle reply = new Bundle();
            reply.putBoolean("ok", true);
            return reply;
        }
        if (METHOD_REPORT_TURN.equals(method)) {
            if (uid != 2000 && uid != 0 && !isNaverMapCaller(uid)) {
                throw new SecurityException("Unauthorized caller uid=" + uid);
            }
            sTurnData = arg != null ? arg : "";
            sTurnTimeMs = System.currentTimeMillis();
            Runnable listener = sLaneListener;
            if (listener != null) listener.run();
            Bundle reply = new Bundle();
            reply.putBoolean("ok", true);
            return reply;
        }
        if (METHOD_REPORT_SAFETY.equals(method)) {
            if (uid != 2000 && uid != 0 && !isNaverMapCaller(uid)) {
                throw new SecurityException("Unauthorized caller uid=" + uid);
            }
            sSafetyData = arg != null ? arg : "";
            sSafetyTimeMs = System.currentTimeMillis();
            Runnable listener = sLaneListener;
            if (listener != null) listener.run();
            Bundle reply = new Bundle();
            reply.putBoolean("ok", true);
            return reply;
        }
        if (METHOD_REPORT_SEARCH.equals(method)) {
            if (uid != 2000 && uid != 0 && !isNaverMapCaller(uid)) {
                throw new SecurityException("Unauthorized caller uid=" + uid);
            }
            sSearchData = arg != null ? arg : "";
            sSearchTimeMs = System.currentTimeMillis();
            Runnable sl = sSearchListener;
            if (sl != null) sl.run();
            Bundle reply = new Bundle();
            reply.putBoolean("ok", true);
            return reply;
        }
        if (uid != 2000 && uid != 0) {
            throw new SecurityException("Unauthorized caller uid=" + uid);
        }
        if (METHOD_HANDSHAKE.equals(method)) {
            if (extras != null) {
                IBinder cmdBinder = extras.getBinder("cmd");
                if (cmdBinder != null && sListener != null) {
                    sListener.onDaemonConnected(new Messenger(cmdBinder));
                }
            }
            Bundle reply = new Bundle();
            Surface s = sSurface;
            if (s != null && s.isValid()) {
                reply.putParcelable("surface", s);
            }
            reply.putInt("width", sWidth);
            reply.putInt("height", sHeight);
            reply.putInt("dpi", sDpi);
            reply.putBoolean("launchCard", sLaunchCard);
            Messenger host = sHostMessenger;
            if (host != null) {
                reply.putBinder("host", host.getBinder());
            }
            return reply;
        }
        return null;
    }

    @Override public Cursor query(Uri uri, String[] p, String s, String[] sa, String so) { return null; }
    @Override public String getType(Uri uri) { return null; }
    @Override public Uri insert(Uri uri, ContentValues values) { return null; }
    @Override public int delete(Uri uri, String s, String[] sa) { return 0; }
    @Override public int update(Uri uri, ContentValues values, String s, String[] sa) { return 0; }
}
