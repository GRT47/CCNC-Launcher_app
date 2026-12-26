package com.btbridge.headunit;

import android.Manifest;
import android.app.Activity;
import android.app.role.RoleManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.PowerManager;
import android.provider.Settings;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Evaluates all runtime permissions, special app accesses, default roles,
 * and optional environment capabilities required by com.btbridge.headunit.
 */
public final class PermissionDiag {

    public enum Group {
        SPECIAL("특수 앱 권한"),
        ROLE("기본 앱 역할"),
        RUNTIME("런타임 권한"),
        ENV("권장 · 선택 환경");

        public final String title;

        Group(String title) {
            this.title = title;
        }
    }

    public static final class CheckItem {
        public final String id;
        public final Group group;
        public final String label;
        public final String techName;
        public final String desc;
        public final boolean required;
        public final boolean granted;
        public final String statusText;
        public final String actionLabel;
        public final String runtimePerm;

        CheckItem(String id, Group group, String label, String techName, String desc,
                  boolean required, boolean granted, String statusText,
                  String actionLabel, String runtimePerm) {
            this.id = id;
            this.group = group;
            this.label = label;
            this.techName = techName;
            this.desc = desc;
            this.required = required;
            this.granted = granted;
            this.statusText = statusText;
            this.actionLabel = actionLabel;
            this.runtimePerm = runtimePerm;
        }
    }

    public static final class Report {
        public final List<CheckItem> items;
        public final int coreTotal;
        public final int coreGranted;
        public final int coreMissing;
        public final int envTotal;
        public final int envActive;
        public final List<String> missingCoreLabels;
        public final List<String> missingRuntimePerms;

        Report(List<CheckItem> items, int coreTotal, int coreGranted,
               int envTotal, int envActive,
               List<String> missingCoreLabels, List<String> missingRuntimePerms) {
            this.items = items;
            this.coreTotal = coreTotal;
            this.coreGranted = coreGranted;
            this.coreMissing = coreTotal - coreGranted;
            this.envTotal = envTotal;
            this.envActive = envActive;
            this.missingCoreLabels = missingCoreLabels;
            this.missingRuntimePerms = missingRuntimePerms;
        }

        public boolean allCoreOk() {
            return coreMissing == 0;
        }

        public CheckItem firstMissingNonRuntimeCore() {
            for (CheckItem item : items) {
                if (item.required && !item.granted && item.runtimePerm == null) {
                    return item;
                }
            }
            return null;
        }
    }

    private PermissionDiag() {}

    public static Report evaluate(Context ctx, Boolean rootAvailableOrNull) {
        List<CheckItem> items = new ArrayList<>();

        // 1. Special app accesses (most frequently missed after reinstall)
        boolean notifListener = MediaBridge.isLocalListenerGranted(ctx);
        items.add(new CheckItem(
                "notif_listener", Group.SPECIAL,
                "알림 접근 권한", "HeadunitNotifListener",
                "로컬 곡 정보·앨범커버 · 지도 알림",
                true, notifListener,
                notifListener ? "허용됨" : "누락",
                notifListener ? "" : "설정",
                null));

        boolean overlay = Settings.canDrawOverlays(ctx);
        items.add(new CheckItem(
                "overlay", Group.SPECIAL,
                "다른 앱 위에 표시", "SYSTEM_ALERT_WINDOW",
                "통화 배너 · 외부 앱 하단바 오버레이",
                true, overlay,
                overlay ? "허용됨" : "누락",
                overlay ? "" : "설정",
                null));

        boolean a11y = HeadunitPrefs.isNavBridgeServiceEnabled(ctx);
        items.add(new CheckItem(
                "accessibility", Group.SPECIAL,
                "접근성 서비스", "NavBridgeService",
                "네이버지도 안전운행 · HUD 연동",
                true, a11y,
                a11y ? "활성" : "비활성",
                a11y ? "" : "설정",
                null));

        // 2. Default system roles
        RoleManager rm = ctx.getSystemService(RoleManager.class);
        boolean dialerOk = rm != null && rm.isRoleAvailable(RoleManager.ROLE_DIALER)
                && rm.isRoleHeld(RoleManager.ROLE_DIALER);
        items.add(new CheckItem(
                "role_dialer", Group.ROLE,
                "기본 전화앱", "ROLE_DIALER",
                "ccNC 수신 팝업 · 통화 화면 제어",
                true, dialerOk,
                dialerOk ? "지정됨" : "미지정",
                dialerOk ? "" : "지정",
                null));

        boolean homeOk = rm != null && rm.isRoleAvailable(RoleManager.ROLE_HOME)
                && rm.isRoleHeld(RoleManager.ROLE_HOME);
        items.add(new CheckItem(
                "role_home", Group.ROLE,
                "기본 홈 런처", "ROLE_HOME",
                "차량 헤드유닛 홈 화면 고정",
                true, homeOk,
                homeOk ? "지정됨" : "미지정",
                homeOk ? "" : "지정",
                null));

        // 3. All runtime permissions declared in AndroidManifest.xml
        addRuntime(ctx, items, Manifest.permission.BLUETOOTH_CONNECT,
                "근처 기기 연결", "BT 오디오 · AVRCP 곡 정보 · HFP");
        addRuntime(ctx, items, Manifest.permission.BLUETOOTH_SCAN,
                "근처 기기 검색", "자동 연결 대상 BT 기기 탐색");
        addRuntime(ctx, items, Manifest.permission.BLUETOOTH_ADVERTISE,
                "근처 기기 검색 허용", "페어링 시 헤드유닛 노출");
        addRuntime(ctx, items, Manifest.permission.CALL_PHONE,
                "전화 걸기", "키패드 · 최근 통화 HFP 발신");
        addRuntime(ctx, items, Manifest.permission.READ_PHONE_STATE,
                "전화 상태 읽기", "통화 감지 · 미디어 자동 일시정지");
        addRuntime(ctx, items, Manifest.permission.READ_CALL_LOG,
                "통화 기록 읽기", "최근 통화 · 자주 통화한 번호");
        addRuntime(ctx, items, Manifest.permission.READ_CONTACTS,
                "연락처 읽기", "발신자 · 연락처 이름 매칭");
        addRuntime(ctx, items, Manifest.permission.ANSWER_PHONE_CALLS,
                "전화 수신·거절 제어", "통화 수신 및 거절 동작 지원");
        addRuntime(ctx, items, Manifest.permission.POST_NOTIFICATIONS,
                "알림 표시", "자동 연결 · 오버레이 서비스 알림");
        addRuntime(ctx, items, Manifest.permission.ACCESS_FINE_LOCATION,
                "정확한 위치", "홈 지도 카드 현재 위치 표시");
        addRuntime(ctx, items, Manifest.permission.ACCESS_COARSE_LOCATION,
                "대략적인 위치", "홈 지도 카드 위치 폴백");

        // 4. Optional / environment items (not counted in coreMissing)
        PowerManager pm = ctx.getSystemService(PowerManager.class);
        boolean ignoreBatt = pm != null && pm.isIgnoringBatteryOptimizations(ctx.getPackageName());
        items.add(new CheckItem(
                "battery_opt", Group.ENV,
                "배터리 최적화 제외", "IGNORE_BATTERY_OPT",
                "백그라운드 BT 자동 연결 유지 (권장)",
                false, ignoreBatt,
                ignoreBatt ? "제외됨" : "제한됨",
                ignoreBatt ? "" : "해제",
                null));

        boolean xposedOk = HeadunitPrefs.isXposedHookActive(ctx);
        items.add(new CheckItem(
                "lsposed", Group.ENV,
                "LSPosed 내장 모듈", "NavMapXposedHook",
                "순수 지도(모드 C) · 전체 HUD용 (선택)",
                false, xposedOk,
                xposedOk ? "감지됨" : "미감지",
                xposedOk ? "" : "안내",
                null));

        boolean rootChecked = rootAvailableOrNull != null;
        boolean rootOk = Boolean.TRUE.equals(rootAvailableOrNull);
        items.add(new CheckItem(
                "root", Group.ENV,
                "루트(su) 권한", "su / uid=0",
                "코덱 전환 · 무음 업데이트 · 가상 디스플레이",
                false, rootOk,
                !rootChecked ? "확인 중" : (rootOk ? "허용됨" : "미허용"),
                (rootChecked && !rootOk) ? "안내" : "",
                null));

        int coreTotal = 0;
        int coreGranted = 0;
        int envTotal = 0;
        int envActive = 0;
        List<String> missingLabels = new ArrayList<>();
        List<String> missingRuntime = new ArrayList<>();
        for (CheckItem item : items) {
            if (item.required) {
                coreTotal++;
                if (item.granted) {
                    coreGranted++;
                } else {
                    missingLabels.add(item.label);
                    if (item.runtimePerm != null) {
                        missingRuntime.add(item.runtimePerm);
                    }
                }
            } else {
                envTotal++;
                if (item.granted) envActive++;
            }
        }
        return new Report(items, coreTotal, coreGranted, envTotal, envActive,
                missingLabels, missingRuntime);
    }

    private static void addRuntime(Context ctx, List<CheckItem> items,
                                   String perm, String label, String desc) {
        boolean ok = ctx.checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED;
        String tech = perm.startsWith("android.permission.")
                ? perm.substring("android.permission.".length()) : perm;
        items.add(new CheckItem(
                "perm_" + perm, Group.RUNTIME,
                label, tech, desc,
                true, ok,
                ok ? "허용됨" : "누락",
                ok ? "" : "요청",
                perm));
    }

    public static boolean checkRootAvailable() {
        Process p = null;
        try {
            p = new ProcessBuilder("su", "-c", "id").redirectErrorStream(true).start();
            boolean done = p.waitFor(3, TimeUnit.SECONDS);
            if (!done) {
                p.destroyForcibly();
                return false;
            }
            if (p.exitValue() != 0) return false;
            try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                String line = br.readLine();
                return line != null && line.contains("uid=0");
            }
        } catch (Throwable ignored) {
            return false;
        } finally {
            if (p != null) {
                try { p.destroy(); } catch (Throwable ignored) {}
            }
        }
    }

    public static void openAppDetailsSettings(Activity act) {
        try {
            Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + act.getPackageName()));
            act.startActivity(i);
        } catch (Throwable t) {
            Toast.makeText(act, "앱 정보 화면을 열 수 없습니다.", Toast.LENGTH_SHORT).show();
        }
    }

    public static void openFix(Activity act, CheckItem item, int reqPerms,
                               Runnable onRequestDialer, Runnable onRequestHome) {
        if (item == null) return;
        try {
            if (item.runtimePerm != null) {
                act.requestPermissions(new String[]{item.runtimePerm}, reqPerms);
                return;
            }
            switch (item.id) {
                case "notif_listener":
                    try {
                        act.startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
                    } catch (Throwable t) {
                        openAppDetailsSettings(act);
                    }
                    break;
                case "overlay":
                    try {
                        act.startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                Uri.parse("package:" + act.getPackageName())));
                    } catch (Throwable t) {
                        try {
                            act.startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION));
                        } catch (Throwable t2) {
                            openAppDetailsSettings(act);
                        }
                    }
                    break;
                case "accessibility":
                    act.startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
                    break;
                case "role_dialer":
                    if (onRequestDialer != null) onRequestDialer.run();
                    break;
                case "role_home":
                    if (onRequestHome != null) onRequestHome.run();
                    break;
                case "battery_opt":
                    try {
                        act.startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                Uri.parse("package:" + act.getPackageName())));
                    } catch (Throwable t) {
                        act.startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
                    }
                    break;
                case "lsposed":
                    Toast.makeText(act, "LSPosed 관리자에서 BT 헤드유닛 모듈과 네이버지도를 활성화한 뒤 지도를 실행해 주세요.",
                            Toast.LENGTH_LONG).show();
                    break;
                case "root":
                    Toast.makeText(act, "Magisk에서 BT 헤드유닛의 루트(su) 권한을 허용해 주세요.",
                            Toast.LENGTH_LONG).show();
                    break;
                default:
                    openAppDetailsSettings(act);
                    break;
            }
        } catch (Throwable t) {
            Toast.makeText(act, "설정 화면을 열 수 없습니다: " + t.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }
}
