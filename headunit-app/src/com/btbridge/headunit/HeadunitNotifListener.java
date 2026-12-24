package com.btbridge.headunit;

import android.app.Notification;
import android.os.Bundle;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.util.Log;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Lightweight NotificationListenerService enabling:
 *  1. MediaSessionManager.getActiveSessions() for local on-device media playback.
 *  2. Reading ongoing com.nhn.android.nmap navigation notifications (destination name,
 *     remaining distance, ETA) to populate the unified ccNC destination capsule pill.
 */
public class HeadunitNotifListener extends NotificationListenerService {
    private static final String TAG = "BtHeadunitNotif";
    private static final String NMAP_PKG = HeadunitPrefs.NAVER_MAP_PKG;

    private static final Pattern PAT_DIST = Pattern.compile("(\\d+(?:\\.\\d+)?)\\s*(km|m)(?![a-zA-Z])", Pattern.CASE_INSENSITIVE);
    private static final Pattern PAT_KR_TIME = Pattern.compile("(오전|오후)\\s*(\\d{1,2}):(\\d{2})");
    private static final Pattern PAT_EN_TIME = Pattern.compile("(\\d{1,2}):(\\d{2})\\s*(AM|PM)", Pattern.CASE_INSENSITIVE);
    private static final Pattern PAT_24_ARR = Pattern.compile("(\\d{1,2}):(\\d{2})\\s*도착");
    private static final Pattern PAT_DUR = Pattern.compile("(?:(\\d+)\\s*시간\\s*)?(\\d+)\\s*분");

    public static final class NavNotifInfo {
        public final boolean active;
        public final String destination;
        public final String distValue;
        public final String distUnit;
        public final String etaTime;
        public final String etaAmPm;
        public final String rawSummary;

        public NavNotifInfo(boolean active, String destination, String distValue, String distUnit,
                            String etaTime, String etaAmPm, String rawSummary) {
            this.active = active;
            this.destination = destination != null ? destination : "";
            this.distValue = distValue != null ? distValue : "";
            this.distUnit = distUnit != null ? distUnit : "";
            this.etaTime = etaTime != null ? etaTime : "";
            this.etaAmPm = etaAmPm != null ? etaAmPm : "";
            this.rawSummary = rawSummary != null ? rawSummary : "";
        }

        public static NavNotifInfo empty() {
            return new NavNotifInfo(false, "", "", "", "", "", "");
        }

        public boolean hasRouteData() {
            return !destination.isEmpty() || !distValue.isEmpty() || !etaTime.isEmpty();
        }
    }

    public interface Listener {
        void onNotifListenerReady();
    }

    private static volatile Listener sListener;
    private static volatile NavNotifInfo sNavInfo = NavNotifInfo.empty();

    public static void setListener(Listener l) {
        sListener = l;
    }

    public static NavNotifInfo getNavInfo() {
        return sNavInfo;
    }

    @Override
    public void onListenerConnected() {
        super.onListenerConnected();
        refreshNavNotification();
        Listener l = sListener;
        if (l != null) l.onNotifListenerReady();
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        if (sbn != null && NMAP_PKG.equals(sbn.getPackageName())) {
            refreshNavNotification();
            NavBridgeService.requestScan();
        }
    }

    @Override
    public void onNotificationRemoved(StatusBarNotification sbn) {
        if (sbn != null && NMAP_PKG.equals(sbn.getPackageName())) {
            refreshNavNotification();
            NavBridgeService.requestScan();
        }
    }

    private void refreshNavNotification() {
        try {
            StatusBarNotification[] list = getActiveNotifications();
            if (list == null) {
                sNavInfo = NavNotifInfo.empty();
                return;
            }
            for (StatusBarNotification sbn : list) {
                if (sbn == null || !NMAP_PKG.equals(sbn.getPackageName())) continue;
                Notification n = sbn.getNotification();
                if (n == null || n.extras == null) continue;
                // Only consider ongoing navigation notifications
                if (!sbn.isOngoing() && (n.flags & Notification.FLAG_ONGOING_EVENT) == 0) continue;

                Bundle ex = n.extras;
                String title = str(ex.getCharSequence(Notification.EXTRA_TITLE));
                String text = str(ex.getCharSequence(Notification.EXTRA_TEXT));
                String sub = str(ex.getCharSequence(Notification.EXTRA_SUB_TEXT));
                String big = str(ex.getCharSequence(Notification.EXTRA_BIG_TEXT));
                String combined = (title + " | " + text + " | " + sub + " | " + big);

                if (combined.contains("안전운행") && !combined.contains("도착") && !combined.contains("km")) {
                    sNavInfo = NavNotifInfo.empty();
                    return;
                }

                String[] dist = parseDistance(text, big, sub, title);
                String[] eta = parseEta(text, big, sub, title);
                String dest = parseDestination(sub, title, text);

                NavNotifInfo info = new NavNotifInfo(true, dest, dist[0], dist[1], eta[0], eta[1],
                        (title + " / " + text + " / " + sub).trim());
                if (info.hasRouteData()) {
                    sNavInfo = info;
                    Log.i(TAG, "NavNotif: dest='" + dest + "' dist='" + dist[0] + dist[1]
                            + "' eta='" + eta[0] + " " + eta[1] + "'");
                    return;
                }
            }
            sNavInfo = NavNotifInfo.empty();
        } catch (Throwable t) {
            Log.w(TAG, "refreshNavNotification failed: " + t.getMessage());
        }
    }

    static String[] parseDistance(String... candidates) {
        for (String s : candidates) {
            if (s == null || s.isEmpty() || s.contains("과속") || s.contains("단속")) continue;
            Matcher m = PAT_DIST.matcher(s);
            if (m.find()) {
                return new String[]{m.group(1), m.group(2).toLowerCase(Locale.US)};
            }
        }
        return new String[]{"", ""};
    }

    static String[] parseEta(String... candidates) {
        for (String s : candidates) {
            if (s == null || s.isEmpty()) continue;
            Matcher mk = PAT_KR_TIME.matcher(s);
            if (mk.find()) {
                String amPm = "오후".equals(mk.group(1)) ? "PM" : "AM";
                int h = safeInt(mk.group(2), 12);
                String mm = mk.group(3);
                if (h == 0) h = 12;
                if (h > 12) h -= 12;
                return new String[]{h + ":" + mm, amPm};
            }
            Matcher me = PAT_EN_TIME.matcher(s);
            if (me.find()) {
                return new String[]{me.group(1) + ":" + me.group(2), me.group(3).toUpperCase(Locale.US)};
            }
            Matcher m24 = PAT_24_ARR.matcher(s);
            if (m24.find()) {
                int h24 = safeInt(m24.group(1), 0);
                String mm = m24.group(2);
                String amPm = h24 >= 12 ? "PM" : "AM";
                int h12 = h24 % 12;
                if (h12 == 0) h12 = 12;
                return new String[]{h12 + ":" + mm, amPm};
            }
        }
        // Fallback: compute ETA from remaining duration ("1시간 20분", "25분")
        for (String s : candidates) {
            if (s == null || s.isEmpty() || s.contains("과속") || s.contains("단속")) continue;
            Matcher md = PAT_DUR.matcher(s);
            if (md.find()) {
                int hrs = safeInt(md.group(1), 0);
                int mins = safeInt(md.group(2), 0);
                long totalMin = hrs * 60L + mins;
                if (totalMin > 0 && totalMin < 24 * 60L) {
                    Date arr = new Date(System.currentTimeMillis() + totalMin * 60_000L);
                    String t = new SimpleDateFormat("h:mm", Locale.US).format(arr);
                    String ap = new SimpleDateFormat("a", Locale.US).format(arr);
                    return new String[]{t, ap};
                }
            }
        }
        return new String[]{"", ""};
    }

    static String parseDestination(String... candidates) {
        for (String raw : candidates) {
            if (raw == null || raw.isEmpty()) continue;
            String[] parts = raw.split("\\s*[·•|]\\s*");
            for (String p : parts) {
                String s = p.trim();
                if (s.length() < 2) continue;
                s = s.replaceFirst("^목적지\\s*[:：]?\\s*", "")
                        .replaceFirst("\\s*(?:까지|도착(?:\\s*예정)?)$", "")
                        .trim();
                if (isGenericNavText(s)) continue;
                if (PAT_DIST.matcher(s).matches()) continue;
                if (PAT_KR_TIME.matcher(s).find() && s.length() <= 14) continue;
                if (PAT_EN_TIME.matcher(s).find() && s.length() <= 14) continue;
                if (PAT_DUR.matcher(s).matches()) continue;
                if (s.contains("도착") && (s.contains(":") || s.contains("분") || s.contains("km"))) continue;
                if (s.contains("남음") && (s.contains("km") || s.contains("분") || s.contains("m"))) continue;
                return s;
            }
        }
        return "";
    }

    private static boolean isGenericNavText(String s) {
        return s.isEmpty()
                || "네이버지도".equals(s)
                || "네이버 지도".equals(s)
                || "안전운행".equals(s)
                || "안전운행 모드".equals(s)
                || "안전운행모드".equals(s)
                || "길안내".equals(s)
                || "길안내 중".equals(s)
                || "경로 안내 중".equals(s)
                || "경로안내 중".equals(s)
                || "내비게이션".equals(s)
                || s.contains("안내 중")
                || s.contains("안내중")
                || s.startsWith("내비게이션")
                || "모의주행".equals(s)
                || "안내종료".equals(s)
                || "안내 종료".equals(s)
                || "길안내종료".equals(s)
                || "길안내 종료".equals(s)
                || s.contains("과속")
                || s.contains("단속");
    }

    private static String str(CharSequence cs) {
        return cs != null ? cs.toString().trim() : "";
    }

    private static int safeInt(String s, int fallback) {
        if (s == null || s.isEmpty()) return fallback;
        try { return Integer.parseInt(s); } catch (Throwable ignored) { return fallback; }
    }
}
