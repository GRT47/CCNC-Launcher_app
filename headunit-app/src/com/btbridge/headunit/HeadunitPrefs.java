package com.btbridge.headunit;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Stores ccNC UI preferences (selected fullscreen map app, driver name) and queries
 * installed launchable / navigation apps for the horizontal app carousel.
 */
public final class HeadunitPrefs {
    public static final String PREFS = "bt_headunit_prefs";
    public static final String KEY_MAP_PKG = "ccnc_map_pkg";
    public static final String KEY_DRIVER_NAME = "ccnc_driver_name";
    public static final String KEY_APP_DPI = "ccnc_app_dpi";
    public static final String KEY_NAVER_SAFE_DRIVE = "ccnc_naver_safe_drive";
    public static final String KEY_HOME_LIVE_NAVER = "ccnc_home_live_naver";
    public static final String KEY_HOME_MAP_CLEAN_MODE = "ccnc_home_map_clean_mode";
    public static final int HOME_MAP_MODE_FULL = 0;
    public static final int HOME_MAP_MODE_CROP = 1;
    public static final int HOME_MAP_MODE_XPOSED = 2;
    public static final String KEY_MAP_MEDIA_MODE = "ccnc_map_media_mode";
    public static final int MAP_MEDIA_MODE_OFF = 0;
    public static final int MAP_MEDIA_MODE_CARD = 1;
    public static final int MAP_MEDIA_MODE_SPLIT = 2;
    public static final String KEY_TRACK_ANIM_STYLE = "ccnc_track_anim_style";
    public static final int TRACK_ANIM_OFF = 0;
    public static final int TRACK_ANIM_FLIP3D = 1;
    public static final int TRACK_ANIM_CAROUSEL = 2;
    public static final int TRACK_ANIM_DECK = 3;
    public static final String KEY_XPOSED_HOOK_SEEN_MS = "ccnc_xposed_hook_seen_ms";
    public static final String KEY_FULL_CCNC_HUD = "ccnc_full_ccnc_hud";
    public static final String KEY_DEST_RECEIVER_ENABLED = "ccnc_dest_receiver_enabled";
    public static final String KEY_DEST_AUTO_START = "ccnc_dest_auto_start";
    public static final String KEY_AUTO_UPDATE_CHECK = "ccnc_auto_update_check";
    public static final String KEY_AUTO_UPDATE_INSTALL = "ccnc_auto_update_install";
    public static final String KEY_UPDATE_LAST_CHECK_MS = "ccnc_update_last_check_ms";
    public static final String KEY_UPDATE_SKIP_TAG = "ccnc_update_skip_tag";
    public static final String KEY_UPDATE_REPO = "ccnc_update_repo";
    public static final String KEY_HUD_SHOW_SPEED = "ccnc_hud_show_speed";
    public static final String KEY_HUD_SHOW_TBT = "ccnc_hud_show_tbt";
    public static final String KEY_HUD_SHOW_LANE = "ccnc_hud_show_lane";
    public static final String KEY_HUD_DIST_MODE = "ccnc_hud_dist_mode"; // 0=구간별, 1=합산
    public static final String KEY_HUD_SHOW_CAMERA = "ccnc_hud_show_camera";
    public static final String KEY_HUD_CAM_ALERT_M = "ccnc_hud_cam_alert_m"; // 0=항상, 300, 600, 1000
    public static final String KEY_HUD_OVER_SPEED_WARN = "ccnc_hud_over_speed_warn";
    public static final String KEY_HUD_SHOW_AVG_SPEED = "ccnc_hud_show_avg_speed";
    public static final String KEY_HUD_LARGE_TEXT = "ccnc_hud_large_text";
    public static final String KEY_HUD_THEME_MODE = "ccnc_hud_theme_mode"; // 0=자동, 1=라이트, 2=다크
    public static final String KEY_TOUCH_BEEP = "ccnc_touch_beep";
    public static final String KEY_TOUCH_BEEP_VOL = "ccnc_touch_beep_vol";
    public static final String KEY_EXTERNAL_DOCK = "ccnc_external_dock";
    public static final String KEY_DOCK_NO_OVERLAP = "ccnc_dock_no_overlap";
    public static final String KEY_NMAP_BAR_BRIDGE = "ccnc_nmap_bar_bridge";
    public static final String KEY_AUTO_SCREEN_OFF = "ccnc_auto_screen_off_power_loss";
    public static final String KEY_PKG_DPI_PREFIX = "ccnc_pkg_dpi_";
    public static final String NAVER_MAP_PKG = "com.nhn.android.nmap";
    public static final int DPI_MIN = 120;
    public static final int DPI_MAX = 640;

    private static final List<String> PREFERRED_MAPS = Arrays.asList(
            "com.skt.tmap.ku",
            "com.locnall.KimGiSa",
            "com.nhn.android.nmap",
            "net.daum.android.map",
            "com.google.android.apps.maps",
            "com.waze",
            "com.mnsoft.mappyobn"
    );

    public static final class AppEntry {
        public final String packageName;
        public final String activityName;
        public final String label;
        public final Drawable icon;

        public AppEntry(String packageName, String activityName, String label, Drawable icon) {
            this.packageName = packageName;
            this.activityName = activityName;
            this.label = label;
            this.icon = icon;
        }
    }

    private HeadunitPrefs() {}

    public static String getDriverName(Context ctx) {
        String s = prefs(ctx).getString(KEY_DRIVER_NAME, "운전자 1");
        return (s != null && !s.trim().isEmpty()) ? s.trim() : "운전자 1";
    }

    public static void setDriverName(Context ctx, String name) {
        String v = (name != null && !name.trim().isEmpty()) ? name.trim() : "운전자 1";
        prefs(ctx).edit().putString(KEY_DRIVER_NAME, v).apply();
    }

    public static String getSelectedMapPkg(Context ctx) {
        return prefs(ctx).getString(KEY_MAP_PKG, "");
    }

    public static void setSelectedMapPkg(Context ctx, String pkg) {
        prefs(ctx).edit().putString(KEY_MAP_PKG, pkg != null ? pkg : "").apply();
    }

    public static int getSystemDpi() {
        return Resources.getSystem().getDisplayMetrics().densityDpi;
    }

    /** Returns 0 for system default, or custom per-app densityDpi in [DPI_MIN, DPI_MAX]. */
    public static int getAppDpi(Context ctx) {
        int v = prefs(ctx).getInt(KEY_APP_DPI, 0);
        if (v <= 0) return 0;
        return Math.max(DPI_MIN, Math.min(DPI_MAX, v));
    }

    public static void setAppDpi(Context ctx, int dpi) {
        int stored = dpi <= 0 ? 0 : Math.max(DPI_MIN, Math.min(DPI_MAX, dpi));
        prefs(ctx).edit().putInt(KEY_APP_DPI, stored).apply();
    }

    /** Wraps an Activity base context with the user-selected per-app densityDpi (never modifies global system DPI). */
    public static Context wrapWithDpi(Context base) {
        if (base == null) return null;
        int custom = getAppDpi(base);
        if (custom <= 0) return base;
        Configuration cfg = new Configuration(base.getResources().getConfiguration());
        cfg.densityDpi = custom;
        return base.createConfigurationContext(cfg);
    }

    public static String resolveBestMapPkg(Context ctx) {
        PackageManager pm = ctx.getPackageManager();
        String chosen = getSelectedMapPkg(ctx);
        if (!chosen.isEmpty() && getLaunchIntent(pm, chosen) != null) {
            return chosen;
        }
        for (String pkg : PREFERRED_MAPS) {
            if (getLaunchIntent(pm, pkg) != null) {
                return pkg;
            }
        }
        Intent geo = new Intent(Intent.ACTION_VIEW, Uri.parse("geo:37.5665,126.9780"));
        List<ResolveInfo> handlers = queryActivities(pm, geo);
        for (ResolveInfo ri : handlers) {
            if (ri.activityInfo != null && ri.activityInfo.packageName != null) {
                String pkg = ri.activityInfo.packageName;
                if (!pkg.equals(ctx.getPackageName()) && getLaunchIntent(pm, pkg) != null) {
                    return pkg;
                }
            }
        }
        return "";
    }

    public static String getAppLabel(Context ctx, String pkg) {
        if (pkg == null || pkg.isEmpty()) return "자동 감지";
        try {
            PackageManager pm = ctx.getPackageManager();
            return pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString();
        } catch (Throwable ignored) {
            return pkg;
        }
    }

    public static boolean isNaverSafeDriveEnabled(Context ctx) {
        return prefs(ctx).getBoolean(KEY_NAVER_SAFE_DRIVE, true);
    }

    public static void setNaverSafeDriveEnabled(Context ctx, boolean enabled) {
        prefs(ctx).edit().putBoolean(KEY_NAVER_SAFE_DRIVE, enabled).apply();
    }

    public static boolean isHomeLiveNaverEnabled(Context ctx) {
        return prefs(ctx).getBoolean(KEY_HOME_LIVE_NAVER, true);
    }

    public static void setHomeLiveNaverEnabled(Context ctx, boolean enabled) {
        prefs(ctx).edit().putBoolean(KEY_HOME_LIVE_NAVER, enabled).apply();
    }

    /** 0 = full Naver UI, 1 = Option A edge crop, 2 = Option C LSPosed overlay hide. */
    public static int getHomeMapCleanMode(Context ctx) {
        int v = prefs(ctx).getInt(KEY_HOME_MAP_CLEAN_MODE, HOME_MAP_MODE_CROP);
        if (v < HOME_MAP_MODE_FULL || v > HOME_MAP_MODE_XPOSED) return HOME_MAP_MODE_CROP;
        return v;
    }

    public static void setHomeMapCleanMode(Context ctx, int mode) {
        int clamped = Math.max(HOME_MAP_MODE_FULL, Math.min(HOME_MAP_MODE_XPOSED, mode));
        prefs(ctx).edit().putInt(KEY_HOME_MAP_CLEAN_MODE, clamped).apply();
    }

    /** 0 = hidden, 1 = floating right card (default), 2 = true ccNC right split-screen panel. */
    public static int getMapMediaMode(Context ctx) {
        int v = prefs(ctx).getInt(KEY_MAP_MEDIA_MODE, MAP_MEDIA_MODE_CARD);
        if (v < MAP_MEDIA_MODE_OFF || v > MAP_MEDIA_MODE_SPLIT) return MAP_MEDIA_MODE_CARD;
        return v;
    }

    public static void setMapMediaMode(Context ctx, int mode) {
        int clamped = Math.max(MAP_MEDIA_MODE_OFF, Math.min(MAP_MEDIA_MODE_SPLIT, mode));
        prefs(ctx).edit().putInt(KEY_MAP_MEDIA_MODE, clamped).apply();
    }

    /** 0 = off, 1 = 3D flip (default), 2 = wide swipe carousel, 3 = card deck spring fling. */
    public static int getTrackAnimStyle(Context ctx) {
        int v = prefs(ctx).getInt(KEY_TRACK_ANIM_STYLE, TRACK_ANIM_FLIP3D);
        if (v < TRACK_ANIM_OFF || v > TRACK_ANIM_DECK) return TRACK_ANIM_FLIP3D;
        return v;
    }

    public static void setTrackAnimStyle(Context ctx, int style) {
        int clamped = Math.max(TRACK_ANIM_OFF, Math.min(TRACK_ANIM_DECK, style));
        prefs(ctx).edit().putInt(KEY_TRACK_ANIM_STYLE, clamped).apply();
    }

    public static void markXposedHookActive(Context ctx) {
        prefs(ctx).edit().putLong(KEY_XPOSED_HOOK_SEEN_MS, System.currentTimeMillis()).apply();
    }

    public static boolean isXposedHookActive(Context ctx) {
        return prefs(ctx).getLong(KEY_XPOSED_HOOK_SEEN_MS, 0L) > 0L;
    }

    /** Fullscreen ccNC Navigation HUD overlay mode (uses LSPosed setAlpha(0f) on BtHeadunitExt). */
    public static boolean isFullCcncHudEnabled(Context ctx) {
        return prefs(ctx).getBoolean(KEY_FULL_CCNC_HUD, true);
    }

    public static void setFullCcncHudEnabled(Context ctx, boolean enabled) {
        prefs(ctx).edit().putBoolean(KEY_FULL_CCNC_HUD, enabled).apply();
    }

    public static boolean isDestReceiverEnabled(Context ctx) {
        return prefs(ctx).getBoolean(KEY_DEST_RECEIVER_ENABLED, true);
    }

    public static void setDestReceiverEnabled(Context ctx, boolean enabled) {
        prefs(ctx).edit().putBoolean(KEY_DEST_RECEIVER_ENABLED, enabled).apply();
    }

    public static boolean isDestAutoStartEnabled(Context ctx) {
        return prefs(ctx).getBoolean(KEY_DEST_AUTO_START, false);
    }

    public static void setDestAutoStartEnabled(Context ctx, boolean enabled) {
        prefs(ctx).edit().putBoolean(KEY_DEST_AUTO_START, enabled).apply();
    }

    public static boolean isAutoUpdateCheckEnabled(Context ctx) {
        return prefs(ctx).getBoolean(KEY_AUTO_UPDATE_CHECK, true);
    }

    public static void setAutoUpdateCheckEnabled(Context ctx, boolean enabled) {
        prefs(ctx).edit().putBoolean(KEY_AUTO_UPDATE_CHECK, enabled).apply();
    }

    public static boolean isAutoUpdateInstallEnabled(Context ctx) {
        return prefs(ctx).getBoolean(KEY_AUTO_UPDATE_INSTALL, false);
    }

    public static void setAutoUpdateInstallEnabled(Context ctx, boolean enabled) {
        prefs(ctx).edit().putBoolean(KEY_AUTO_UPDATE_INSTALL, enabled).apply();
    }

    public static long getUpdateLastCheckMs(Context ctx) {
        return prefs(ctx).getLong(KEY_UPDATE_LAST_CHECK_MS, 0L);
    }

    public static void setUpdateLastCheckMs(Context ctx, long ms) {
        prefs(ctx).edit().putLong(KEY_UPDATE_LAST_CHECK_MS, ms).apply();
    }

    public static String getUpdateSkipTag(Context ctx) {
        String s = prefs(ctx).getString(KEY_UPDATE_SKIP_TAG, "");
        return s != null ? s : "";
    }

    public static void setUpdateSkipTag(Context ctx, String tag) {
        prefs(ctx).edit().putString(KEY_UPDATE_SKIP_TAG, tag != null ? tag : "").apply();
    }

    public static String getUpdateRepo(Context ctx) {
        String s = prefs(ctx).getString(KEY_UPDATE_REPO, AppUpdater.DEFAULT_REPO);
        return (s != null && !s.trim().isEmpty()) ? s.trim() : AppUpdater.DEFAULT_REPO;
    }

    // ccNC Navigation Settings (applied live to ExternalAppActivity HUD)
    public static boolean isHudShowSpeed(Context ctx) { return prefs(ctx).getBoolean(KEY_HUD_SHOW_SPEED, true); }
    public static void setHudShowSpeed(Context ctx, boolean v) { prefs(ctx).edit().putBoolean(KEY_HUD_SHOW_SPEED, v).apply(); }
    public static boolean isHudShowTbt(Context ctx) { return prefs(ctx).getBoolean(KEY_HUD_SHOW_TBT, true); }
    public static void setHudShowTbt(Context ctx, boolean v) { prefs(ctx).edit().putBoolean(KEY_HUD_SHOW_TBT, v).apply(); }
    public static boolean isHudShowLane(Context ctx) { return prefs(ctx).getBoolean(KEY_HUD_SHOW_LANE, true); }
    public static void setHudShowLane(Context ctx, boolean v) { prefs(ctx).edit().putBoolean(KEY_HUD_SHOW_LANE, v).apply(); }
    public static int getHudDistMode(Context ctx) { return prefs(ctx).getInt(KEY_HUD_DIST_MODE, 0); }
    public static void setHudDistMode(Context ctx, int v) { prefs(ctx).edit().putInt(KEY_HUD_DIST_MODE, v == 1 ? 1 : 0).apply(); }
    public static boolean isHudShowCamera(Context ctx) { return prefs(ctx).getBoolean(KEY_HUD_SHOW_CAMERA, true); }
    public static void setHudShowCamera(Context ctx, boolean v) { prefs(ctx).edit().putBoolean(KEY_HUD_SHOW_CAMERA, v).apply(); }
    public static int getHudCamAlertMeters(Context ctx) { return prefs(ctx).getInt(KEY_HUD_CAM_ALERT_M, 0); }
    public static void setHudCamAlertMeters(Context ctx, int m) { prefs(ctx).edit().putInt(KEY_HUD_CAM_ALERT_M, m).apply(); }
    public static boolean isHudOverSpeedWarn(Context ctx) { return prefs(ctx).getBoolean(KEY_HUD_OVER_SPEED_WARN, true); }
    public static void setHudOverSpeedWarn(Context ctx, boolean v) { prefs(ctx).edit().putBoolean(KEY_HUD_OVER_SPEED_WARN, v).apply(); }
    public static boolean isHudShowAvgSpeed(Context ctx) { return prefs(ctx).getBoolean(KEY_HUD_SHOW_AVG_SPEED, true); }
    public static void setHudShowAvgSpeed(Context ctx, boolean v) { prefs(ctx).edit().putBoolean(KEY_HUD_SHOW_AVG_SPEED, v).apply(); }
    public static boolean isHudLargeText(Context ctx) { return prefs(ctx).getBoolean(KEY_HUD_LARGE_TEXT, false); }
    public static void setHudLargeText(Context ctx, boolean v) { prefs(ctx).edit().putBoolean(KEY_HUD_LARGE_TEXT, v).apply(); }
    public static int getHudThemeMode(Context ctx) { return prefs(ctx).getInt(KEY_HUD_THEME_MODE, 0); }
    public static void setHudThemeMode(Context ctx, int m) { prefs(ctx).edit().putInt(KEY_HUD_THEME_MODE, Math.max(0, Math.min(2, m))).apply(); }

    public static boolean isTouchBeepEnabled(Context ctx) {
        return prefs(ctx).getBoolean(KEY_TOUCH_BEEP, true);
    }

    public static void setTouchBeepEnabled(Context ctx, boolean enabled) {
        prefs(ctx).edit().putBoolean(KEY_TOUCH_BEEP, enabled).apply();
    }

    /** App-controlled touch beep volume percentage [0..100], default 70%. */
    public static int getTouchBeepVolume(Context ctx) {
        return Math.max(0, Math.min(100, prefs(ctx).getInt(KEY_TOUCH_BEEP_VOL, 70)));
    }

    public static void setTouchBeepVolume(Context ctx, int pct) {
        int clamped = Math.max(0, Math.min(100, pct));
        prefs(ctx).edit().putInt(KEY_TOUCH_BEEP_VOL, clamped).apply();
    }

    public static boolean isExternalDockEnabled(Context ctx) {
        return prefs(ctx).getBoolean(KEY_EXTERNAL_DOCK, true);
    }

    public static void setExternalDockEnabled(Context ctx, boolean enabled) {
        prefs(ctx).edit().putBoolean(KEY_EXTERNAL_DOCK, enabled).apply();
    }

    /**
     * true  = non-overlapping mode (reserve bottom space so external app UI is never covered)
     * false = overlapping mode (draw opaque ccNC bottom bar on top of fullscreen app)
     */
    public static boolean isDockNoOverlapEnabled(Context ctx) {
        return prefs(ctx).getBoolean(KEY_DOCK_NO_OVERLAP, true);
    }

    public static void setDockNoOverlapEnabled(Context ctx, boolean noOverlap) {
        prefs(ctx).edit().putBoolean(KEY_DOCK_NO_OVERLAP, noOverlap).apply();
    }

    /**
     * When true (default), crops Naver Map Safety-Driving Mode's own bottom bar and merges
     * road address + 안내종료 + 메뉴 버튼 into the single ccNC dock via NavBridgeService.
     */
    public static boolean isNmapBarBridgeEnabled(Context ctx) {
        return prefs(ctx).getBoolean(KEY_NMAP_BAR_BRIDGE, true);
    }

    public static void setNmapBarBridgeEnabled(Context ctx, boolean enabled) {
        prefs(ctx).edit().putBoolean(KEY_NMAP_BAR_BRIDGE, enabled).apply();
    }

    public static boolean isNavBridgeServiceEnabled(Context ctx) {
        if (NavBridgeService.isConnected()) return true;
        try {
            String enabled = android.provider.Settings.Secure.getString(
                    ctx.getContentResolver(),
                    android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            if (enabled == null || enabled.isEmpty()) return false;
            String flat = ctx.getPackageName() + "/" + NavBridgeService.class.getName();
            String shortFlat = ctx.getPackageName() + "/.NavBridgeService";
            return enabled.contains(flat) || enabled.contains(shortFlat);
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** Per-app densityDpi override for an external app package (0 = system default). */
    public static int getPkgDpi(Context ctx, String pkg) {
        if (pkg == null || pkg.isEmpty()) return 0;
        int v = prefs(ctx).getInt(KEY_PKG_DPI_PREFIX + pkg, 0);
        if (v <= 0) return 0;
        return Math.max(DPI_MIN, Math.min(DPI_MAX, v));
    }

    public static void setPkgDpi(Context ctx, String pkg, int dpi) {
        if (pkg == null || pkg.isEmpty()) return;
        SharedPreferences.Editor ed = prefs(ctx).edit();
        if (dpi <= 0) {
            ed.remove(KEY_PKG_DPI_PREFIX + pkg);
        } else {
            ed.putInt(KEY_PKG_DPI_PREFIX + pkg, Math.max(DPI_MIN, Math.min(DPI_MAX, dpi)));
        }
        ed.apply();
    }

    public static int countCustomPkgDpis(Context ctx) {
        int count = 0;
        Map<String, ?> all = prefs(ctx).getAll();
        if (all == null) return 0;
        for (Map.Entry<String, ?> e : all.entrySet()) {
            String k = e.getKey();
            Object v = e.getValue();
            if (k != null && k.startsWith(KEY_PKG_DPI_PREFIX) && v instanceof Integer && ((Integer) v) > 0) {
                count++;
            }
        }
        return count;
    }

    /**
     * Returns true when launching the given external package should route through
     * ExternalAppActivity's isolated VirtualDisplay (either for non-overlapping bottom dock
     * or for a custom per-app DPI override).
     */
    public static boolean shouldUseExternalContainer(Context ctx, String pkg) {
        if (pkg == null || pkg.isEmpty()) return false;
        if (pkg.equals(ctx.getPackageName())) return false;
        return (isExternalDockEnabled(ctx) && isDockNoOverlapEnabled(ctx)) || getPkgDpi(ctx, pkg) > 0;
    }

    public static void launchMapFullscreen(Context ctx) {
        PackageManager pm = ctx.getPackageManager();
        String pkg = resolveBestMapPkg(ctx);
        if (NAVER_MAP_PKG.equals(pkg) && isNaverSafeDriveEnabled(ctx)) {
            Intent safe = new Intent(Intent.ACTION_VIEW,
                    Uri.parse("nmap://navigation?appname=" + ctx.getPackageName()));
            safe.setPackage(NAVER_MAP_PKG);
            safe.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            try {
                ctx.startActivity(safe);
                return;
            } catch (Throwable ignored) {
                // Fall through to standard Naver Map launch
            }
        }
        if (!pkg.isEmpty()) {
            Intent i = getLaunchIntent(pm, pkg);
            if (i != null) {
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
                try {
                    ctx.startActivity(i);
                    return;
                } catch (Throwable t) {
                    Toast.makeText(ctx, "지도 앱 실행 실패: " + t.getMessage(), Toast.LENGTH_SHORT).show();
                    return;
                }
            }
        }
        try {
            Intent geo = new Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0"));
            geo.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(geo);
        } catch (Throwable t) {
            Toast.makeText(ctx, "설치된 지도 앱이 없습니다. 설정에서 지도 앱을 선택해 주세요.", Toast.LENGTH_LONG).show();
        }
    }

    public static void launchApp(Context ctx, AppEntry entry) {
        if (entry == null) return;
        try {
            Intent i = new Intent(Intent.ACTION_MAIN);
            i.addCategory(Intent.CATEGORY_LAUNCHER);
            i.setClassName(entry.packageName, entry.activityName);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
            ctx.startActivity(i);
        } catch (Throwable t) {
            Intent fallback = getLaunchIntent(ctx.getPackageManager(), entry.packageName);
            if (fallback != null) {
                fallback.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                try {
                    ctx.startActivity(fallback);
                    return;
                } catch (Throwable ignored) {}
            }
            Toast.makeText(ctx, entry.label + " 실행 실패", Toast.LENGTH_SHORT).show();
        }
    }

    public static List<AppEntry> loadLauncherApps(Context ctx) {
        PackageManager pm = ctx.getPackageManager();
        Intent main = new Intent(Intent.ACTION_MAIN);
        main.addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> ris = queryActivities(pm, main);
        String selfPkg = ctx.getPackageName();

        Map<String, AppEntry> dedup = new LinkedHashMap<>();
        for (ResolveInfo ri : ris) {
            if (ri.activityInfo == null) continue;
            String pkg = ri.activityInfo.packageName;
            String act = ri.activityInfo.name;
            if (pkg == null || act == null || pkg.equals(selfPkg)) continue;
            if (dedup.containsKey(pkg)) continue;
            String label;
            try {
                CharSequence cs = ri.loadLabel(pm);
                label = cs != null && cs.length() > 0 ? cs.toString().trim() : pkg;
            } catch (Throwable ignored) {
                label = pkg;
            }
            Drawable icon = null;
            try {
                icon = ri.loadIcon(pm);
            } catch (Throwable ignored) {}
            dedup.put(pkg, new AppEntry(pkg, act, label, icon));
        }

        List<AppEntry> out = new ArrayList<>(dedup.values());
        Collections.sort(out, (a, b) -> {
            int pa = mapPriority(a.packageName);
            int pb = mapPriority(b.packageName);
            if (pa != pb) return Integer.compare(pa, pb);
            return a.label.toLowerCase(Locale.KOREA).compareTo(b.label.toLowerCase(Locale.KOREA));
        });
        return out;
    }

    public static List<AppEntry> loadCandidateMapApps(Context ctx) {
        PackageManager pm = ctx.getPackageManager();
        Set<String> pkgs = new HashSet<>();
        for (String p : PREFERRED_MAPS) {
            if (getLaunchIntent(pm, p) != null) pkgs.add(p);
        }
        Intent geo = new Intent(Intent.ACTION_VIEW, Uri.parse("geo:37.5665,126.9780"));
        for (ResolveInfo ri : queryActivities(pm, geo)) {
            if (ri.activityInfo != null && ri.activityInfo.packageName != null
                    && !ri.activityInfo.packageName.equals(ctx.getPackageName())
                    && getLaunchIntent(pm, ri.activityInfo.packageName) != null) {
                pkgs.add(ri.activityInfo.packageName);
            }
        }
        List<AppEntry> out = new ArrayList<>();
        for (AppEntry e : loadLauncherApps(ctx)) {
            if (pkgs.contains(e.packageName)) out.add(e);
        }
        return out;
    }

    private static int mapPriority(String pkg) {
        int idx = PREFERRED_MAPS.indexOf(pkg);
        return idx >= 0 ? idx : 99;
    }

    private static Intent getLaunchIntent(PackageManager pm, String pkg) {
        try {
            return pm.getLaunchIntentForPackage(pkg);
        } catch (Throwable ignored) {
            return null;
        }
    }

    @SuppressWarnings("deprecation")
    private static List<ResolveInfo> queryActivities(PackageManager pm, Intent intent) {
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                return pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0));
            }
            return pm.queryIntentActivities(intent, 0);
        } catch (Throwable ignored) {
            return Collections.emptyList();
        }
    }

    public static boolean isAutoScreenOffEnabled(Context ctx) {
        return prefs(ctx).getBoolean(KEY_AUTO_SCREEN_OFF, true);
    }

    public static void setAutoScreenOffEnabled(Context ctx, boolean enabled) {
        prefs(ctx).edit().putBoolean(KEY_AUTO_SCREEN_OFF, enabled).apply();
    }

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}
