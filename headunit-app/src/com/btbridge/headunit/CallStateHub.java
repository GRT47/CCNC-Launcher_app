package com.btbridge.headunit;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.ContactsContract;
import android.telecom.Call;
import android.telecom.CallAudioState;
import android.telecom.VideoProfile;
import android.util.Log;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * In-process hub bridging HeadunitInCallService, InCallActivity, MainActivity, and MediaBridge.
 * Also resolves caller contact name & photo URI from Android ContactsProvider (synced via PBAP).
 */
public final class CallStateHub {
    private static final String TAG = "BtHeadunitCallHub";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    public static final class ContactInfo {
        public final String name;
        public final String photoUri;
        public ContactInfo(String name, String photoUri) {
            this.name = name;
            this.photoUri = photoUri;
        }
    }

    public interface Listener {
        void onCallsChanged(Call primaryCall, int state);
        void onAudioStateChanged(CallAudioState audioState);
    }

    private static final List<Listener> LISTENERS = new CopyOnWriteArrayList<>();
    private static final Map<String, ContactInfo> CONTACT_CACHE = new ConcurrentHashMap<>();
    private static final ContactInfo EMPTY_CONTACT = new ContactInfo("", "");

    private static volatile HeadunitInCallService sService;
    private static volatile Call sPrimaryCall;
    private static volatile CallAudioState sAudioState;
    private static volatile boolean sPausedMediaForCall = false;
    private static volatile MediaBridge sMediaBridge;

    private static final Runnable RESUME_MEDIA_RUNNABLE = () -> {
        if (sPrimaryCall == null && sPausedMediaForCall) {
            sPausedMediaForCall = false;
            MediaBridge bridge = sMediaBridge;
            if (bridge != null) {
                Log.i(TAG, "Call ended; resuming A2DP Sink playback");
                bridge.resumeAfterCall();
            }
        }
    };

    private CallStateHub() {}

    public static void attachMediaBridge(MediaBridge bridge) {
        sMediaBridge = bridge;
    }

    public static void attachService(HeadunitInCallService service) {
        sService = service;
    }

    public static void detachService(HeadunitInCallService service) {
        if (sService == service) {
            sService = null;
            sPrimaryCall = null;
            sAudioState = null;
            notifyCalls();
        }
    }

    public static void clearContactCache() {
        CONTACT_CACHE.clear();
    }

    public static void addListener(Listener l) {
        if (!LISTENERS.contains(l)) {
            LISTENERS.add(l);
        }
        Call c = sPrimaryCall;
        int st = c != null ? c.getDetails().getState() : Call.STATE_DISCONNECTED;
        l.onCallsChanged(c, st);
        if (sAudioState != null) {
            l.onAudioStateChanged(sAudioState);
        }
    }

    public static void removeListener(Listener l) {
        LISTENERS.remove(l);
    }

    public static Call getPrimaryCall() {
        return sPrimaryCall;
    }

    public static CallAudioState getAudioState() {
        return sAudioState;
    }

    public static void setPrimaryCall(Call call) {
        Call prev = sPrimaryCall;
        sPrimaryCall = call;

        if (call != null && prev == null) {
            MAIN.removeCallbacks(RESUME_MEDIA_RUNNABLE);
            MediaBridge bridge = sMediaBridge;
            if (bridge != null && bridge.pauseForCallIfPlaying()) {
                sPausedMediaForCall = true;
                Log.i(TAG, "Paused A2DP Sink playback for call");
            }
        } else if (call == null && prev != null) {
            MAIN.removeCallbacks(RESUME_MEDIA_RUNNABLE);
            MAIN.postDelayed(RESUME_MEDIA_RUNNABLE, 700L);
        }
        notifyCalls();
    }

    public static void onCallUpdated() {
        notifyCalls();
    }

    public static void setAudioState(CallAudioState state) {
        sAudioState = state;
        MAIN.post(() -> {
            for (Listener l : LISTENERS) {
                l.onAudioStateChanged(state);
            }
        });
    }

    private static void notifyCalls() {
        final Call c = sPrimaryCall;
        final int st = c != null ? c.getDetails().getState() : Call.STATE_DISCONNECTED;
        MAIN.post(() -> {
            for (Listener l : LISTENERS) {
                l.onCallsChanged(c, st);
            }
        });
    }

    public static void answer() {
        Call c = sPrimaryCall;
        if (c != null) c.answer(VideoProfile.STATE_AUDIO_ONLY);
    }

    @SuppressWarnings("deprecation")
    public static void answerWithPrivacy(boolean privacyToPhone) {
        Call c = sPrimaryCall;
        if (c != null) {
            c.answer(VideoProfile.STATE_AUDIO_ONLY);
            if (privacyToPhone) {
                MAIN.postDelayed(() -> {
                    HeadunitInCallService svc = sService;
                    if (svc != null) {
                        try { svc.setAudioRoute(CallAudioState.ROUTE_EARPIECE); } catch (Throwable ignored) {}
                    }
                }, 450L);
            }
        }
    }

    public static void rejectWithMessage(String msg) {
        Call c = sPrimaryCall;
        if (c == null) return;
        c.reject(msg != null && !msg.isEmpty(), msg);
    }

    public static String formatPhoneNumber(String raw) {
        if (raw == null) return "";
        String d = raw.replaceAll("[^0-9]", "");
        if (d.length() == 11 && d.startsWith("01")) {
            return d.substring(0, 3) + "-" + d.substring(3, 7) + "-" + d.substring(7);
        }
        if (d.length() == 10 && d.startsWith("02")) {
            return d.substring(0, 2) + "-" + d.substring(2, 6) + "-" + d.substring(6);
        }
        if (d.length() == 9 && d.startsWith("02")) {
            return d.substring(0, 2) + "-" + d.substring(2, 5) + "-" + d.substring(5);
        }
        if (d.length() == 10 && d.startsWith("0")) {
            return d.substring(0, 3) + "-" + d.substring(3, 6) + "-" + d.substring(6);
        }
        if (d.length() == 8) {
            return d.substring(0, 4) + "-" + d.substring(4);
        }
        return raw;
    }

    public static void rejectOrDisconnect() {
        Call c = sPrimaryCall;
        if (c == null) return;
        int st = c.getDetails().getState();
        if (st == Call.STATE_RINGING) {
            c.reject(false, null);
        } else {
            c.disconnect();
        }
    }

    public static void toggleHold() {
        Call c = sPrimaryCall;
        if (c == null) return;
        if (c.getDetails().getState() == Call.STATE_HOLDING) {
            c.unhold();
        } else {
            c.hold();
        }
    }

    @SuppressWarnings("deprecation")
    public static void toggleMute() {
        HeadunitInCallService svc = sService;
        CallAudioState audio = sAudioState;
        if (svc != null && audio != null) {
            svc.setMuted(!audio.isMuted());
        }
    }

    @SuppressWarnings("deprecation")
    public static void toggleSpeaker() {
        HeadunitInCallService svc = sService;
        CallAudioState audio = sAudioState;
        if (svc != null && audio != null) {
            int next = (audio.getRoute() == CallAudioState.ROUTE_SPEAKER)
                    ? CallAudioState.ROUTE_EARPIECE
                    : CallAudioState.ROUTE_SPEAKER;
            svc.setAudioRoute(next);
        }
    }

    public static void sendDtmf(char digit) {
        Call c = sPrimaryCall;
        if (c == null) return;
        c.playDtmfTone(digit);
        MAIN.postDelayed(c::stopDtmfTone, 180L);
    }

    public static String stateLabel(int state) {
        switch (state) {
            case Call.STATE_NEW: return "새 통화";
            case Call.STATE_DIALING: return "발신 중";
            case Call.STATE_RINGING: return "수신 중";
            case Call.STATE_HOLDING: return "대기(홀드)";
            case Call.STATE_ACTIVE: return "통화 중";
            case Call.STATE_CONNECTING: return "연결 중";
            case Call.STATE_DISCONNECTING: return "종료 중";
            case Call.STATE_DISCONNECTED: return "종료됨";
            default: return "상태 " + state;
        }
    }

    public static String callNumber(Call call) {
        if (call == null || call.getDetails() == null || call.getDetails().getHandle() == null) {
            return "";
        }
        String n = call.getDetails().getHandle().getSchemeSpecificPart();
        return n != null ? n.trim() : "";
    }

    public static ContactInfo lookupContact(Context ctx, String rawNumber) {
        if (ctx == null || rawNumber == null || rawNumber.trim().isEmpty()) return null;
        if (ctx.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            return null;
        }
        String key = rawNumber.replaceAll("[^0-9+*#]", "");
        if (key.isEmpty()) key = rawNumber.trim();
        ContactInfo cached = CONTACT_CACHE.get(key);
        if (cached != null) {
            return cached == EMPTY_CONTACT ? null : cached;
        }
        try {
            Uri uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(rawNumber));
            String[] proj = {
                    ContactsContract.PhoneLookup.DISPLAY_NAME,
                    ContactsContract.PhoneLookup.PHOTO_URI
            };
            try (Cursor c = ctx.getContentResolver().query(uri, proj, null, null, null)) {
                if (c != null && c.moveToFirst()) {
                    String name = c.getString(0);
                    String photo = c.getString(1);
                    if (name != null && !name.trim().isEmpty()) {
                        ContactInfo info = new ContactInfo(name.trim(), photo != null ? photo : "");
                        CONTACT_CACHE.put(key, info);
                        return info;
                    }
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "Contact lookup failed for " + rawNumber + ": " + t.getMessage());
        }
        CONTACT_CACHE.put(key, EMPTY_CONTACT);
        return null;
    }

    public static String callerName(Context ctx, Call call) {
        if (call == null || call.getDetails() == null) return "알 수 없음";
        CharSequence display = call.getDetails().getCallerDisplayName();
        String number = callNumber(call);
        if (ctx != null && !number.isEmpty()) {
            ContactInfo ci = lookupContact(ctx, number);
            if (ci != null && !ci.name.isEmpty()) {
                return ci.name;
            }
        }
        if (display != null && display.length() > 0) {
            return display.toString();
        }
        return !number.isEmpty() ? number : "발신번호 표시제한";
    }

    public static String callerLabel(Call call) {
        return callerLabel(null, call);
    }

    public static String callerLabel(Context ctx, Call call) {
        if (call == null || call.getDetails() == null) return "알 수 없음";
        String name = callerName(ctx, call);
        String number = callNumber(call);
        if (!number.isEmpty() && !name.equals(number)) {
            return name + "\n" + number;
        }
        return name;
    }
}
