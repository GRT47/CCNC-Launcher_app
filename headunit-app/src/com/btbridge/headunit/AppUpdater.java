package com.btbridge.headunit;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.content.pm.SigningInfo;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * GitHub Releases auto-updater for com.btbridge.headunit (public repo GRT47/CCNC-Launcher_app).
 * Checks /releases/latest, verifies HTTPS GitHub host, optional SHA-256 digest, package name,
 * non-downgrade versionCode, and matching signing certificate, then installs silently via root
 * (preserving NavBridgeService and other enabled accessibility services).
 */
public final class AppUpdater {
    private static final String TAG = "BtHeadunitUpdater";
    public static final String DEFAULT_REPO = "GRT47/CCNC-Launcher_app";
    public static final long AUTO_CHECK_INTERVAL_MS = 6L * 60L * 60L * 1000L; // 6 hours
    private static final long MAX_APK_BYTES = 120L * 1024L * 1024L;
    private static final Pattern VERSION_CODE_PAT = Pattern.compile(
            "(?i)versionCode\\s*[:=]\\s*(\\d+)");
    private static final Pattern SEMVER_PAT = Pattern.compile("(\\d+(?:\\.\\d+){1,3})");

    private static final ExecutorService EXEC = Executors.newSingleThreadExecutor();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static volatile boolean sBusy = false;
    private static volatile ReleaseInfo sLatestFound = null;
    private static volatile String sLastStatus = "";

    public static final class ReleaseInfo {
        public final String tagName;
        public final String versionName;
        public final long versionCode;
        public final String notes;
        public final String assetName;
        public final String downloadUrl;
        public final long assetSize;
        public final String sha256Hex; // optional, lowercase hex from GitHub asset digest
        public final boolean isNewer;

        public ReleaseInfo(String tagName, String versionName, long versionCode, String notes,
                           String assetName, String downloadUrl, long assetSize,
                           String sha256Hex, boolean isNewer) {
            this.tagName = tagName;
            this.versionName = versionName;
            this.versionCode = versionCode;
            this.notes = notes;
            this.assetName = assetName;
            this.downloadUrl = downloadUrl;
            this.assetSize = assetSize;
            this.sha256Hex = sha256Hex;
            this.isNewer = isNewer;
        }
    }

    public interface CheckCallback {
        void onResult(ReleaseInfo info, String statusMsg, boolean ok);
    }

    public interface InstallCallback {
        void onProgress(String msg);
        void onFinished(boolean ok, String msg);
    }

    private AppUpdater() {}

    public static boolean isBusy() {
        return sBusy;
    }

    public static ReleaseInfo getCachedLatest() {
        return sLatestFound;
    }

    public static String getLastStatus() {
        return sLastStatus;
    }

    public static String getCurrentVersionName(Context ctx) {
        try {
            PackageInfo pi = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0);
            return pi.versionName != null ? pi.versionName : "0.0.0";
        } catch (Throwable ignored) {
            return "0.0.0";
        }
    }

    public static long getCurrentVersionCode(Context ctx) {
        try {
            PackageInfo pi = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0);
            return pi.getLongVersionCode();
        } catch (Throwable ignored) {
            return 0L;
        }
    }

    public static boolean shouldAutoCheckNow(Context ctx) {
        if (!HeadunitPrefs.isAutoUpdateCheckEnabled(ctx)) return false;
        long last = HeadunitPrefs.getUpdateLastCheckMs(ctx);
        long now = System.currentTimeMillis();
        return last <= 0L || now < last || (now - last) >= AUTO_CHECK_INTERVAL_MS;
    }

    public static void checkAsync(Context ctx, boolean userInitiated, CheckCallback cb) {
        final Context appCtx = ctx.getApplicationContext();
        if (sBusy) {
            if (userInitiated && cb != null) {
                MAIN.post(() -> cb.onResult(sLatestFound, "이미 확인 또는 다운로드 중입니다.", false));
            }
            return;
        }
        sBusy = true;
        sLastStatus = "GitHub 릴리스 확인 중...";
        final String curVer = getCurrentVersionName(appCtx);
        final long curCode = getCurrentVersionCode(appCtx);
        final String repo = sanitizeRepo(HeadunitPrefs.getUpdateRepo(appCtx));

        EXEC.execute(() -> {
            ReleaseInfo info = null;
            String msg;
            boolean ok = false;
            HttpURLConnection conn = null;
            try {
                String apiUrl = "https://api.github.com/repos/" + repo + "/releases/latest";
                conn = (HttpURLConnection) new URL(apiUrl).openConnection();
                conn.setRequestMethod("GET");
                conn.setConnectTimeout(6000);
                conn.setReadTimeout(10000);
                conn.setRequestProperty("Accept", "application/vnd.github+json");
                conn.setRequestProperty("X-GitHub-Api-Version", "2022-11-28");
                conn.setRequestProperty("User-Agent", "BtHeadunit/" + curVer);

                int code = conn.getResponseCode();
                HeadunitPrefs.setUpdateLastCheckMs(appCtx, System.currentTimeMillis());

                if (code == 404) {
                    sLatestFound = null;
                    msg = "등록된 릴리스가 없습니다 (현재 v" + curVer + ")";
                    ok = true;
                } else if (code == 403 || code == 429) {
                    msg = "GitHub API 요청 제한 · 잠시 후 다시 시도하세요.";
                } else if (code != 200) {
                    msg = "업데이트 확인 실패 (HTTP " + code + ")";
                } else {
                    String body = readText(conn.getInputStream(), 256 * 1024);
                    JSONObject rel = new JSONObject(body);
                    String tag = rel.optString("tag_name", "").trim();
                    String notes = rel.optString("body", "").trim();
                    JSONArray assets = rel.optJSONArray("assets");
                    JSONObject apkAsset = pickHeadunitApkAsset(assets);
                    if (apkAsset == null) {
                        sLatestFound = null;
                        msg = "최신 릴리스(" + (tag.isEmpty() ? "?" : tag) + ")에 헤드유닛 APK가 없습니다.";
                        ok = true;
                    } else {
                        String assetName = apkAsset.optString("name", "");
                        String dlUrl = apkAsset.optString("browser_download_url", "");
                        long size = apkAsset.optLong("size", 0L);
                        String digestRaw = apkAsset.optString("digest", "").trim();
                        String sha256 = digestRaw.toLowerCase(Locale.US).startsWith("sha256:")
                                ? digestRaw.substring("sha256:".length()).trim().toLowerCase(Locale.US)
                                : "";

                        if (!isAllowedDownloadUrl(dlUrl)) {
                            msg = "허용되지 않은 다운로드 URL: " + dlUrl;
                        } else {
                            String remoteVer = extractSemver(tag);
                            if (remoteVer.isEmpty()) remoteVer = extractSemver(assetName);
                            long remoteCode = extractVersionCode(notes);
                            boolean newer = isNewerVersion(curVer, curCode, remoteVer, remoteCode);
                            info = new ReleaseInfo(tag, remoteVer, remoteCode, notes,
                                    assetName, dlUrl, size, sha256, newer);
                            sLatestFound = newer ? info : null;
                            if (newer) {
                                msg = "새 버전 발견: " + tag + " (현재 v" + curVer + ")";
                            } else {
                                msg = "최신 버전입니다 (v" + curVer + ")";
                            }
                            ok = true;
                        }
                    }
                }
            } catch (Throwable t) {
                Log.w(TAG, "checkAsync failed: " + t.getMessage());
                msg = "업데이트 확인 실패: " + (t.getMessage() != null ? t.getMessage() : "네트워크 오류");
            } finally {
                if (conn != null) conn.disconnect();
                sBusy = false;
            }
            sLastStatus = msg;
            final ReleaseInfo finalInfo = info;
            final String finalMsg = msg;
            final boolean finalOk = ok;
            if (cb != null) {
                MAIN.post(() -> cb.onResult(finalInfo, finalMsg, finalOk));
            }
        });
    }

    public static void downloadAndInstallAsync(Context ctx, ReleaseInfo info, InstallCallback cb) {
        final Context appCtx = ctx.getApplicationContext();
        if (info == null || info.downloadUrl == null || info.downloadUrl.isEmpty()) {
            if (cb != null) MAIN.post(() -> cb.onFinished(false, "설치할 릴리스 정보가 없습니다."));
            return;
        }
        if (sBusy) {
            if (cb != null) MAIN.post(() -> cb.onFinished(false, "이미 업데이트가 진행 중입니다."));
            return;
        }
        sBusy = true;

        EXEC.execute(() -> {
            File tmpPart = null;
            File verifiedApk = null;
            try {
                if (!isAllowedDownloadUrl(info.downloadUrl)) {
                    throw new IllegalStateException("허용되지 않은 URL입니다.");
                }
                File dir = new File(appCtx.getCacheDir(), "updates");
                if (!dir.exists() && !dir.mkdirs()) {
                    throw new IllegalStateException("임시 폴더 생성 실패");
                }
                tmpPart = new File(dir, "BtHeadunit-update.apk.part");
                verifiedApk = new File(dir, "BtHeadunit-update.apk");
                if (tmpPart.exists()) tmpPart.delete();
                if (verifiedApk.exists()) verifiedApk.delete();

                postProgress(cb, "다운로드 시작: " + info.tagName);
                downloadWithRedirects(info.downloadUrl, tmpPart, info.assetSize, cb);

                if (info.sha256Hex != null && !info.sha256Hex.isEmpty()) {
                    postProgress(cb, "무결성(SHA-256) 확인 중...");
                    String actual = sha256File(tmpPart);
                    if (!actual.equalsIgnoreCase(info.sha256Hex)) {
                        throw new IllegalStateException("SHA-256 해시가 일치하지 않습니다.");
                    }
                }

                if (!tmpPart.renameTo(verifiedApk)) {
                    throw new IllegalStateException("임시 파일 이동 실패");
                }

                postProgress(cb, "APK 패키지 및 서명 검증 중...");
                validateApk(appCtx, verifiedApk);

                postProgress(cb, "루트 권한으로 설치 시작 중 (잠시 후 앱이 재시작됩니다)...");
                installViaRoot(appCtx, verifiedApk);

                sLastStatus = "설치 명령 실행됨 (" + info.tagName + ") · 곧 재시작됩니다.";
                if (cb != null) {
                    MAIN.post(() -> cb.onFinished(true, sLastStatus));
                }
            } catch (Throwable t) {
                Log.w(TAG, "downloadAndInstall failed: " + t.getMessage());
                if (tmpPart != null && tmpPart.exists()) tmpPart.delete();
                if (verifiedApk != null && verifiedApk.exists()) verifiedApk.delete();
                String err = "업데이트 실패: " + (t.getMessage() != null ? t.getMessage() : "알 수 없음");
                sLastStatus = err;
                if (cb != null) {
                    MAIN.post(() -> cb.onFinished(false, err));
                }
            } finally {
                sBusy = false;
            }
        });
    }

    private static void downloadWithRedirects(String startUrl, File outFile, long expectedSize, InstallCallback cb) throws Exception {
        String cur = startUrl;
        HttpURLConnection conn = null;
        try {
            for (int hop = 0; hop < 6; hop++) {
                if (!isAllowedDownloadUrl(cur)) {
                    throw new IllegalStateException("허용되지 않은 리다이렉트 호스트: " + cur);
                }
                conn = (HttpURLConnection) new URL(cur).openConnection();
                conn.setInstanceFollowRedirects(false);
                conn.setConnectTimeout(10000);
                conn.setReadTimeout(20000);
                conn.setRequestProperty("User-Agent", "BtHeadunit-Updater");
                int code = conn.getResponseCode();
                if (code >= 300 && code < 400) {
                    String loc = conn.getHeaderField("Location");
                    conn.disconnect();
                    conn = null;
                    if (loc == null || loc.trim().isEmpty()) {
                        throw new IllegalStateException("빈 리다이렉트 응답");
                    }
                    cur = new URL(new URL(cur), loc.trim()).toString();
                    continue;
                }
                if (code != 200) {
                    throw new IllegalStateException("다운로드 HTTP 오류 " + code);
                }
                long total = conn.getContentLengthLong();
                if (total <= 0) total = expectedSize;
                if (total > MAX_APK_BYTES) {
                    throw new IllegalStateException("APK 용량이 비정상적으로 큽니다.");
                }

                long readTotal = 0L;
                int lastPct = -1;
                byte[] buf = new byte[16 * 1024];
                try (InputStream is = new BufferedInputStream(conn.getInputStream());
                     FileOutputStream fos = new FileOutputStream(outFile)) {
                    int n;
                    while ((n = is.read(buf)) != -1) {
                        readTotal += n;
                        if (readTotal > MAX_APK_BYTES) {
                            throw new IllegalStateException("APK 용량 제한 초과");
                        }
                        fos.write(buf, 0, n);
                        if (total > 0) {
                            int pct = (int) Math.min(100L, (readTotal * 100L) / total);
                            if (pct != lastPct && (pct % 5 == 0 || pct == 100)) {
                                lastPct = pct;
                                postProgress(cb, "다운로드 중 " + pct + "% (" + (readTotal / 1024) + " KB)");
                            }
                        }
                    }
                    fos.flush();
                }
                if (readTotal < 10_000L) {
                    throw new IllegalStateException("다운로드된 파일이 너무 작습니다.");
                }
                return;
            }
            throw new IllegalStateException("리다이렉트 횟수 초과");
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    @SuppressWarnings("deprecation")
    private static void validateApk(Context ctx, File apkFile) throws Exception {
        PackageManager pm = ctx.getPackageManager();
        PackageInfo arch = pm.getPackageArchiveInfo(apkFile.getAbsolutePath(),
                PackageManager.GET_SIGNING_CERTIFICATES);
        if (arch == null) {
            throw new IllegalStateException("유효하지 않은 APK 파일입니다.");
        }
        String pkg = ctx.getPackageName();
        if (!pkg.equals(arch.packageName)) {
            throw new IllegalStateException("패키지명 불일치: " + arch.packageName);
        }
        long curCode = getCurrentVersionCode(ctx);
        long newCode = arch.getLongVersionCode();
        if (newCode < curCode) {
            throw new IllegalStateException("다운그레이드 차단 (현재 " + curCode + " > 파일 " + newCode + ")");
        }

        PackageInfo installed = pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES);
        byte[] curSig = firstSignerBytes(installed.signingInfo);
        byte[] newSig = firstSignerBytes(arch.signingInfo);
        if (curSig != null && newSig != null && !Arrays.equals(curSig, newSig)) {
            throw new IllegalStateException("서명 키가 기존 앱과 다릅니다 (동일 keystore로 서명 필요).");
        }
    }

    private static byte[] firstSignerBytes(SigningInfo si) {
        if (si == null) return null;
        Signature[] sigs = si.hasMultipleSigners() ? si.getApkContentsSigners() : si.getSigningCertificateHistory();
        if (sigs == null || sigs.length == 0 || sigs[0] == null) return null;
        return sigs[0].toByteArray();
    }

    private static void installViaRoot(Context ctx, File verifiedApk) throws Exception {
        String srcPath = verifiedApk.getAbsolutePath();
        String tmpDst = "/data/local/tmp/bt_headunit_update.apk";
        String logPath = "/data/local/tmp/bt_headunit_update.log";
        String svc = ctx.getPackageName() + "/" + ctx.getPackageName() + ".NavBridgeService";
        String mainAct = ctx.getPackageName() + "/.MainActivity";

        // First stage APK into /data/local/tmp and verify su works synchronously
        String copyCmd = "cp '" + escapeSq(srcPath) + "' '" + tmpDst + "' && chmod 644 '" + tmpDst + "' && echo COPY_OK";
        Process pCopy = new ProcessBuilder("su", "-c", copyCmd).redirectErrorStream(true).start();
        String copyOut = readText(pCopy.getInputStream(), 4096);
        int copyRc = pCopy.waitFor();
        if (copyRc != 0 || !copyOut.contains("COPY_OK")) {
            throw new IllegalStateException("루트 권한(su) 실패 또는 파일 복사 오류: " + copyOut.trim());
        }

        // Remove cache copy before detached install
        verifiedApk.delete();

        // Spawn detached root shell so installation, accessibility restore, and relaunch survive app kill
        String worker = "sleep 1; "
                + "echo \"=== $(date) ===\" > '" + logPath + "'; "
                + "/system/bin/pm install -r '" + tmpDst + "' >> '" + logPath + "' 2>&1; "
                + "RC=$?; echo \"INSTALL_RC=$RC\" >> '" + logPath + "'; "
                + "if [ $RC -eq 0 ]; then "
                + "  CUR=$(/system/bin/settings get secure enabled_accessibility_services); "
                + "  SVC='" + svc + "'; "
                + "  case \":$CUR:\" in "
                + "    *\":$SVC:\"*) ;; "
                + "    \":null:\"|\"::\") /system/bin/settings put secure enabled_accessibility_services \"$SVC\" ;; "
                + "    *) /system/bin/settings put secure enabled_accessibility_services \"$CUR:$SVC\" ;; "
                + "  esac; "
                + "  /system/bin/settings put secure accessibility_enabled 1; "
                + "  rm -f '" + tmpDst + "'; "
                + "  /system/bin/am force-stop " + HeadunitPrefs.NAVER_MAP_PKG + " >> '" + logPath + "' 2>&1; "
                + "  /system/bin/am start -n '" + mainAct + "' >> '" + logPath + "' 2>&1; "
                + "fi";
        String launchCmd = "/system/bin/setsid /system/bin/nohup /system/bin/sh -c '"
                + escapeSq(worker) + "' </dev/null >/dev/null 2>&1 &";
        Process pLaunch = new ProcessBuilder("su", "-c", launchCmd).redirectErrorStream(true).start();
        pLaunch.waitFor();
    }

    private static JSONObject pickHeadunitApkAsset(JSONArray assets) {
        if (assets == null) return null;
        JSONObject firstApk = null;
        for (int i = 0; i < assets.length(); i++) {
            JSONObject a = assets.optJSONObject(i);
            if (a == null) continue;
            String name = a.optString("name", "").toLowerCase(Locale.US);
            if (!name.endsWith(".apk")) continue;
            if (name.contains("sender")) continue;
            if (name.contains("headunit")) return a;
            if (firstApk == null) firstApk = a;
        }
        return firstApk;
    }

    static boolean isNewerVersion(String curVer, long curCode, String remoteVer, long remoteCode) {
        if (remoteVer != null && !remoteVer.isEmpty()) {
            int cmp = compareSemver(remoteVer, curVer);
            if (cmp > 0) return true;
            if (cmp < 0) return false;
        }
        return remoteCode > 0 && curCode > 0 && remoteCode > curCode;
    }

    static int compareSemver(String a, String b) {
        String[] pa = (a == null ? "" : a.trim()).split("\\.");
        String[] pb = (b == null ? "" : b.trim()).split("\\.");
        int max = Math.max(pa.length, pb.length);
        for (int i = 0; i < max; i++) {
            int va = i < pa.length ? parseIntSafe(pa[i]) : 0;
            int vb = i < pb.length ? parseIntSafe(pb[i]) : 0;
            if (va != vb) return Integer.compare(va, vb);
        }
        return 0;
    }

    private static int parseIntSafe(String s) {
        try {
            return Integer.parseInt(s.replaceAll("[^0-9]", ""));
        } catch (Throwable ignored) {
            return 0;
        }
    }

    private static String extractSemver(String s) {
        if (s == null) return "";
        Matcher m = SEMVER_PAT.matcher(s);
        return m.find() ? m.group(1) : "";
    }

    private static long extractVersionCode(String body) {
        if (body == null) return 0L;
        Matcher m = VERSION_CODE_PAT.matcher(body);
        if (!m.find()) return 0L;
        try {
            return Long.parseLong(m.group(1));
        } catch (Throwable ignored) {
            return 0L;
        }
    }

    private static boolean isAllowedDownloadUrl(String urlStr) {
        if (urlStr == null || urlStr.trim().isEmpty()) return false;
        try {
            URL u = new URL(urlStr.trim());
            if (!"https".equalsIgnoreCase(u.getProtocol())) return false;
            String h = u.getHost() != null ? u.getHost().toLowerCase(Locale.US) : "";
            return h.equals("github.com")
                    || h.equals("objects.githubusercontent.com")
                    || h.equals("release-assets.githubusercontent.com")
                    || h.endsWith(".githubusercontent.com");
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static String sanitizeRepo(String repo) {
        if (repo == null) return DEFAULT_REPO;
        String t = repo.trim();
        if (t.matches("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+")) return t;
        return DEFAULT_REPO;
    }

    private static String sha256File(File f) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        byte[] buf = new byte[16 * 1024];
        try (FileInputStream fis = new FileInputStream(f)) {
            int n;
            while ((n = fis.read(buf)) != -1) {
                md.update(buf, 0, n);
            }
        }
        byte[] digest = md.digest();
        StringBuilder sb = new StringBuilder(digest.length * 2);
        for (byte b : digest) sb.append(String.format(Locale.US, "%02x", b));
        return sb.toString();
    }

    private static String readText(InputStream is, int maxBytes) throws Exception {
        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            char[] buf = new char[4096];
            int n;
            while (sb.length() < maxBytes && (n = br.read(buf)) != -1) {
                sb.append(buf, 0, n);
            }
        }
        return sb.toString();
    }

    private static String escapeSq(String s) {
        return s.replace("'", "'\"'\"'");
    }

    private static void postProgress(InstallCallback cb, String msg) {
        sLastStatus = msg;
        if (cb != null) MAIN.post(() -> cb.onProgress(msg));
    }
}
