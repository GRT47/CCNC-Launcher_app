package com.btbridge.headunit;

import android.content.Context;
import android.telecom.PhoneAccountHandle;
import android.telecom.TelecomManager;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.InputStreamReader;
import java.util.List;

/**
 * Reads public BT properties, Magisk module state files, active negotiated codec,
 * Cover Art BIP state, and runs the Magisk AAC/SBC codec switcher via root.
 */
public final class DeviceStatusProbe {
    private static final String CODEC_MODE_FILE = "/data/local/tmp/bt_headunit_codec.mode";
    private static final String CODEC_SCRIPT = "/data/adb/modules/bt_headunit/set-codec.sh";

    private static final String[] PROPS = {
            "bluetooth.profile.a2dp.sink.enabled",
            "bluetooth.profile.avrcp.controller.enabled",
            "bluetooth.profile.hfp.hf.enabled",
            "bluetooth.profile.pbap.client.enabled",
            "bluetooth.profile.map.client.enabled",
            "bluetooth.profile.a2dp.source.enabled",
            "bluetooth.profile.avrcp.target.enabled",
            "bluetooth.profile.hfp.ag.enabled",
            "bluetooth.device.class_of_device",
            "persist.sys.nmirror.hfp_audio",
            "persist.sys.nmirror.pair_companion"
    };

    public static final class LiveBtInfo {
        public final String savedMode;      // "aac" or "sbc"
        public final String activeCodec;    // "AAC", "SBC", "Opus", or "미연결"
        public final String coverArtState;  // "true", "false", or "unknown"
        public LiveBtInfo(String savedMode, String activeCodec, String coverArtState) {
            this.savedMode = savedMode;
            this.activeCodec = activeCodec;
            this.coverArtState = coverArtState;
        }
    }

    private DeviceStatusProbe() {}

    public static PhoneAccountHandle findHfpPhoneAccount(Context ctx) {
        TelecomManager tm = ctx.getSystemService(TelecomManager.class);
        if (tm == null) return null;
        try {
            List<PhoneAccountHandle> accounts = tm.getCallCapablePhoneAccounts();
            if (accounts == null) return null;
            for (PhoneAccountHandle h : accounts) {
                if (h != null && h.getComponentName() != null
                        && "com.android.bluetooth".equals(h.getComponentName().getPackageName())) {
                    return h;
                }
            }
        } catch (SecurityException ignored) {}
        return null;
    }

    public static String getSavedCodecMode() {
        String v = readFirstLine(CODEC_MODE_FILE, "aac").toLowerCase();
        return "sbc".equals(v) ? "sbc" : "aac";
    }

    public static LiveBtInfo queryLiveBtInfo() {
        String saved = getSavedCodecMode();
        String dump = runCommand(new String[]{
                "su", "-c",
                "dumpsys bluetooth_manager | grep -E 'Configured codec:|Cover Art:|SEP AVDTP handle|Codec: ' | head -n 20"
        });
        String codec = "미연결";
        String coverArt = "unknown";
        for (String line : dump.split("\n")) {
            String t = line.trim();
            if (t.startsWith("Configured codec:")) {
                codec = t.substring("Configured codec:".length()).trim();
            } else if (t.startsWith("Cover Art:")) {
                coverArt = t.substring("Cover Art:".length()).trim();
            }
        }
        return new LiveBtInfo(saved, codec, coverArt);
    }

    public static String applyCodecMode(String mode) {
        String safe = "sbc".equals(mode) ? "sbc" : "aac";
        return runCommand(new String[]{
                "su", "-mm", "-c",
                "/system/bin/sh " + CODEC_SCRIPT + " " + safe + " restart"
        }).trim();
    }

    public static String collectSummary(Context ctx) {
        LiveBtInfo live = queryLiveBtInfo();
        StringBuilder sb = new StringBuilder();
        sb.append("[Magisk 모듈 상태]\n");
        sb.append("• 코덱 모드 설정: ").append(live.savedMode.toUpperCase()).append(" (실제 연결 코덱: ").append(live.activeCodec).append(")\n");
        sb.append("• AVRCP Cover Art (BIP): ").append(live.coverArtState).append('\n');
        sb.append("• HFP 벤더 라우팅: ").append(readFirstLine("/data/local/tmp/bt_headunit_hfp.state", "미설치/미확인")).append('\n');
        sb.append("• A2DP AutoFocus RRO: ").append(readFirstLine("/data/local/tmp/bt_headunit_overlay.state", "미설치/미확인")).append('\n');
        sb.append("• HFP PhoneAccount: ").append(findHfpPhoneAccount(ctx) != null ? "연결됨 (com.android.bluetooth)" : "미연결").append("\n\n");

        sb.append("[Bluetooth 프로퍼티]\n");
        for (String p : PROPS) {
            sb.append("• ").append(p).append(" = ").append(getProp(p)).append('\n');
        }

        String logTail = readTail("/data/local/tmp/bt_headunit.log", 20);
        if (!logTail.isEmpty()) {
            sb.append("\n[모듈 로그 (최근 20줄)]\n").append(logTail);
        }
        return sb.toString();
    }

    public static String collectRootBluetoothDump() {
        String cmd = "dumpsys bluetooth_manager | grep -E 'Profile: |A2DP Sink State|active peer:|Configured codec:|Cover Art:|Codec: |Download Progress:' | head -n 60";
        return runCommand(new String[]{"su", "-c", cmd});
    }

    private static String getProp(String key) {
        String out = runCommand(new String[]{"/system/bin/getprop", key}).trim();
        return out.isEmpty() ? "(unset)" : out;
    }

    private static String readFirstLine(String path, String fallback) {
        File f = new File(path);
        if (!f.exists() || !f.canRead()) return fallback;
        try (BufferedReader br = new BufferedReader(new FileReader(f))) {
            String line = br.readLine();
            return line != null && !line.trim().isEmpty() ? line.trim() : fallback;
        } catch (Throwable ignored) {
            return fallback;
        }
    }

    private static String readTail(String path, int maxLines) {
        File f = new File(path);
        if (!f.exists() || !f.canRead()) return "";
        java.util.ArrayDeque<String> dq = new java.util.ArrayDeque<>();
        try (BufferedReader br = new BufferedReader(new FileReader(f))) {
            String line;
            while ((line = br.readLine()) != null) {
                dq.addLast(line);
                if (dq.size() > maxLines) dq.removeFirst();
            }
        } catch (Throwable ignored) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (String s : dq) sb.append(s).append('\n');
        return sb.toString();
    }

    private static String runCommand(String[] cmd) {
        try {
            Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            StringBuilder sb = new StringBuilder();
            try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                String line;
                while ((line = br.readLine()) != null) {
                    sb.append(line).append('\n');
                }
            }
            p.waitFor();
            return sb.toString();
        } catch (Throwable t) {
            return "실행 실패: " + t.getMessage() + "\n";
        }
    }
}
