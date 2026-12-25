package com.btbridge.headunit;

import android.app.NotificationManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaDescription;
import android.media.MediaMetadata;
import android.media.browse.MediaBrowser;
import android.media.session.MediaController;
import android.media.session.MediaSession;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Unified media controller collecting BOTH:
 * 1) Bluetooth AVRCP Sink sessions (com.android.bluetooth BluetoothMediaBrowserService)
 * 2) Local on-device media sessions (YouTube, Melon, Spotify, Chrome, Samsung Music, etc.)
 *    via MediaSessionManager.getActiveSessions() backed by HeadunitNotifListener.
 */
public final class MediaBridge {
    private static final String TAG = "BtHeadunitMedia";
    public static final ComponentName BT_MBS = new ComponentName(
            "com.android.bluetooth",
            "com.android.bluetooth.avrcpcontroller.BluetoothMediaBrowserService");

    public interface Listener {
        void onConnectionChanged(boolean connected, String status);
        void onMetadataChanged(String title, String artist, String album, long durationMs, Bitmap art, String artStatus);
        void onPlaybackStateChanged(PlaybackState state);
    }

    private static final ExecutorService sArtExec = Executors.newSingleThreadExecutor();
    private static final Object sArtLock = new Object();
    private static final Map<String, List<ArtCallback>> sInFlightArt = new HashMap<>();
    private static volatile String sCachedArtUri;
    private static volatile Bitmap sCachedArt;

    private interface ArtCallback {
        void onResult(Bitmap art, String err);
    }

    private final Context mContext;
    private final ComponentName mNotifListener;
    private final Handler mMain = new Handler(Looper.getMainLooper());
    private final AtomicInteger mArtGen = new AtomicInteger(0);
    private final Listener mListener;
    private final MediaSessionManager mSessionMgr;

    private MediaBrowser mBrowser;
    private MediaController mBtController;
    private final Map<MediaSession.Token, MediaController> mLocalControllers = new HashMap<>();
    private final Map<MediaSession.Token, MediaController.Callback> mLocalCallbacks = new HashMap<>();
    private final Map<MediaSession.Token, Long> mLastPlayingMs = new HashMap<>();
    private final Map<MediaSession.Token, Boolean> mWasPlaying = new HashMap<>();

    private MediaController mActiveController;
    private boolean mActiveIsLocal = false;
    private String mActiveSourceLabel = "AVRCP 대기";

    private PlaybackState mLastState;
    private String mLastArtUri;
    private Bitmap mLastArt;
    private String mLastArtTrackKey = "";
    private String mLastTitle = "재생 중인 미디어 없음";
    private String mLastArtist = "메인폰 또는 이 기기에서 음악을 재생하세요";
    private String mLastAlbum = "";
    private long mLastDuration = 0L;
    private String mLastNoArtKey = "";
    private boolean mBtConnected = false;
    private boolean mLocalListenerRegistered = false;
    private boolean mActive = false;

    private final Runnable mRetryRunnable = this::connectBtInternal;

    private final MediaSessionManager.OnActiveSessionsChangedListener mSessionsChangedListener =
            this::syncLocalControllers;

    private final MediaController.Callback mBtControllerCb = new MediaController.Callback() {
        @Override
        public void onPlaybackStateChanged(PlaybackState state) {
            if (mBtController != null) {
                markPlaybackTransition(mBtController.getSessionToken(), state);
            }
            pickBestController(false);
            if (mActiveController == mBtController) {
                mLastState = state;
                mMain.post(() -> mListener.onPlaybackStateChanged(state));
            }
        }

        @Override
        public void onMetadataChanged(MediaMetadata metadata) {
            pickBestController(false);
            if (mActiveController == mBtController) {
                dispatchMetadata(metadata);
            }
        }

        @Override
        public void onSessionDestroyed() {
            Log.i(TAG, "BT MediaSession destroyed");
            detachBtController();
            mBtConnected = false;
            pickBestController(true);
            scheduleBtRetry();
        }
    };

    private final MediaBrowser.ConnectionCallback mBrowserCb = new MediaBrowser.ConnectionCallback() {
        @Override
        public void onConnected() {
            Log.i(TAG, "Connected to BluetoothMediaBrowserService");
            mMain.removeCallbacks(mRetryRunnable);
            mBtConnected = true;
            try {
                attachBtController(new MediaController(mContext, mBrowser.getSessionToken()));
                String root = mBrowser.getRoot();
                if (root != null) {
                    mBrowser.subscribe(root, new MediaBrowser.SubscriptionCallback() {
                        @Override
                        public void onChildrenLoaded(String parentId, List<MediaBrowser.MediaItem> children) {
                            Log.d(TAG, "BT MBS root children=" + (children != null ? children.size() : 0));
                        }
                    });
                }
                pickBestController(false);
            } catch (Throwable t) {
                Log.w(TAG, "Failed to attach BT MediaController", t);
                mBtConnected = false;
                scheduleBtRetry();
            }
        }

        @Override
        public void onConnectionSuspended() {
            Log.w(TAG, "BluetoothMediaBrowserService suspended");
            detachBtController();
            mBtConnected = false;
            pickBestController(true);
            scheduleBtRetry();
        }

        @Override
        public void onConnectionFailed() {
            Log.w(TAG, "BluetoothMediaBrowserService connection failed");
            detachBtController();
            mBtConnected = false;
            pickBestController(true);
            scheduleBtRetry();
        }
    };

    public MediaBridge(Context context, Listener listener) {
        mContext = context.getApplicationContext();
        mListener = listener;
        mNotifListener = new ComponentName(mContext, HeadunitNotifListener.class);
        mSessionMgr = mContext.getSystemService(MediaSessionManager.class);
        HeadunitNotifListener.setListener(() -> mMain.post(this::refreshLocalSessions));
    }

    public static boolean isLocalListenerGranted(Context ctx) {
        NotificationManager nm = ctx.getSystemService(NotificationManager.class);
        if (nm == null) return false;
        return nm.isNotificationListenerAccessGranted(new ComponentName(ctx, HeadunitNotifListener.class));
    }

    public void start() {
        mActive = true;
        connectBtInternal();
        refreshLocalSessions();
    }

    public void stop() {
        mActive = false;
        mMain.removeCallbacks(mRetryRunnable);
        unregisterLocalListener();
        clearLocalControllers();
        detachBtController();
        disconnectBrowser();
        mBtConnected = false;
        mActiveController = null;
        mActiveIsLocal = false;
    }

    public void reconnectNow() {
        mMain.removeCallbacks(mRetryRunnable);
        detachBtController();
        disconnectBrowser();
        mBtConnected = false;
        mActive = true;
        refreshLocalSessions();
        connectBtInternal();
        pickBestController(true);
    }

    public void destroy() {
        HeadunitNotifListener.setListener(null);
        stop();
    }

    public void refreshLocalSessions() {
        if (!mActive || mSessionMgr == null) return;
        if (!isLocalListenerGranted(mContext)) {
            unregisterLocalListener();
            clearLocalControllers();
            return;
        }
        try {
            if (!mLocalListenerRegistered) {
                mSessionMgr.addOnActiveSessionsChangedListener(mSessionsChangedListener, mNotifListener, mMain);
                mLocalListenerRegistered = true;
            }
            List<MediaController> active = mSessionMgr.getActiveSessions(mNotifListener);
            syncLocalControllers(active);
        } catch (SecurityException e) {
            Log.w(TAG, "No notification listener access for local sessions: " + e.getMessage());
            unregisterLocalListener();
        } catch (Throwable t) {
            Log.w(TAG, "refreshLocalSessions error: " + t.getMessage());
        }
    }

    public boolean isConnected() {
        return mBtConnected || mActiveController != null;
    }

    public boolean isLocalSource() {
        return mActiveIsLocal && mActiveController != null;
    }

    public String getActiveSourceLabel() {
        return mActiveSourceLabel;
    }

    public List<MediaSession.QueueItem> getQueue() {
        try {
            if (mActiveController != null) {
                List<MediaSession.QueueItem> q = mActiveController.getQueue();
                if (q != null) return q;
            }
        } catch (Throwable ignored) {}
        return java.util.Collections.emptyList();
    }

    public String getQueuePositionLabel() {
        try {
            if (mActiveController == null) return "";
            List<MediaSession.QueueItem> q = mActiveController.getQueue();
            if (q == null || q.isEmpty()) return "";
            PlaybackState st = mActiveController.getPlaybackState();
            long activeId = st != null ? st.getActiveQueueItemId() : MediaSession.QueueItem.UNKNOWN_ID;
            int idx = 1;
            if (activeId != MediaSession.QueueItem.UNKNOWN_ID) {
                for (int i = 0; i < q.size(); i++) {
                    if (q.get(i).getQueueId() == activeId) {
                        idx = i + 1;
                        break;
                    }
                }
            }
            return idx + "/" + q.size();
        } catch (Throwable ignored) {
            return "";
        }
    }

    public void skipToQueueItem(long queueId) {
        try {
            if (mActiveController != null) {
                mActiveController.getTransportControls().skipToQueueItem(queueId);
            }
        } catch (Throwable ignored) {}
    }

    public boolean isPlaying() {
        return isPlayingState(mLastState);
    }

    public void playPause() {
        MediaController c = mActiveController;
        if (c == null) {
            reconnectNow();
            return;
        }
        if (isPlaying()) {
            c.getTransportControls().pause();
        } else {
            c.getTransportControls().play();
        }
    }

    public void next() {
        if (mActiveController != null) mActiveController.getTransportControls().skipToNext();
    }

    public void previous() {
        if (mActiveController != null) mActiveController.getTransportControls().skipToPrevious();
    }

    public boolean pauseForCallIfPlaying() {
        if (mActiveController != null && isPlaying()) {
            mActiveController.getTransportControls().pause();
            return true;
        }
        return false;
    }

    public void resumeAfterCall() {
        if (mActiveController != null && !isPlaying()) {
            mActiveController.getTransportControls().play();
        }
    }

    private void syncLocalControllers(List<MediaController> controllers) {
        if (!mActive) return;
        Map<MediaSession.Token, MediaController> incoming = new HashMap<>();
        String selfPkg = mContext.getPackageName();
        if (controllers != null) {
            for (MediaController mc : controllers) {
                if (mc == null) continue;
                String pkg = mc.getPackageName();
                if (selfPkg.equals(pkg)) continue;
                // Avoid duplicating BT AVRCP Sink session when BT MediaBrowser is already bound
                if ("com.android.bluetooth".equals(pkg) && mBtController != null) continue;
                incoming.put(mc.getSessionToken(), mc);
            }
        }

        // Remove stale local controllers
        Iterator<Map.Entry<MediaSession.Token, MediaController>> it = mLocalControllers.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<MediaSession.Token, MediaController> e = it.next();
            if (!incoming.containsKey(e.getKey())) {
                MediaController.Callback cb = mLocalCallbacks.remove(e.getKey());
                if (cb != null) {
                    try { e.getValue().unregisterCallback(cb); } catch (Throwable ignored) {}
                }
                mLastPlayingMs.remove(e.getKey());
                mWasPlaying.remove(e.getKey());
                it.remove();
            }
        }

        // Register new local controllers
        for (Map.Entry<MediaSession.Token, MediaController> e : incoming.entrySet()) {
            MediaSession.Token tok = e.getKey();
            MediaController mc = e.getValue();
            if (mLocalControllers.containsKey(tok)) continue;
            mLocalControllers.put(tok, mc);
            markPlaybackTransition(tok, mc.getPlaybackState());
            MediaController.Callback cb = new MediaController.Callback() {
                @Override
                public void onPlaybackStateChanged(PlaybackState state) {
                    markPlaybackTransition(tok, state);
                    pickBestController(false);
                    if (mActiveController == mc) {
                        mLastState = state;
                        mMain.post(() -> mListener.onPlaybackStateChanged(state));
                    }
                }

                @Override
                public void onMetadataChanged(MediaMetadata metadata) {
                    pickBestController(false);
                    if (mActiveController == mc) {
                        dispatchMetadata(metadata);
                    } else if (mActiveController != null
                            && sameTrack(mActiveController.getMetadata(), metadata)
                            && !hasCoverArt(mActiveController.getMetadata())) {
                        dispatchMetadata(mActiveController.getMetadata());
                    }
                }

                @Override
                public void onSessionDestroyed() {
                    mLocalControllers.remove(tok);
                    mLocalCallbacks.remove(tok);
                    mLastPlayingMs.remove(tok);
                    mWasPlaying.remove(tok);
                    pickBestController(true);
                }
            };
            mLocalCallbacks.put(tok, cb);
            try {
                mc.registerCallback(cb, mMain);
            } catch (Throwable t) {
                mLocalCallbacks.remove(tok);
                mLocalControllers.remove(tok);
            }
        }

        pickBestController(false);
    }

    private void pickBestController(boolean forceNotify) {
        List<MediaController> candidates = new ArrayList<>();
        if (mBtController != null) candidates.add(mBtController);
        candidates.addAll(mLocalControllers.values());

        List<MediaController> playingCandidates = new ArrayList<>();
        for (MediaController mc : candidates) {
            if (isPlayingState(mc.getPlaybackState())) {
                playingCandidates.add(mc);
            }
        }

        MediaController chosen = null;
        if (!playingCandidates.isEmpty()) {
            MediaController cur = (mActiveController != null && playingCandidates.contains(mActiveController))
                    ? mActiveController : null;
            if (cur != null) {
                chosen = cur;
                String curKey = trackKey(cur.getMetadata());
                boolean curArt = hasCoverArt(cur.getMetadata());
                long curTs = mLastPlayingMs.getOrDefault(cur.getSessionToken(), 0L);
                for (MediaController mc : playingCandidates) {
                    if (mc == cur) continue;
                    String mcKey = trackKey(mc.getMetadata());
                    boolean mcArt = hasCoverArt(mc.getMetadata());
                    boolean sameSong = !curKey.isEmpty() && curKey.equals(mcKey);
                    if (sameSong) {
                        // Same song reported by both Spotify Connect & AVRCP: lock onto the one with cover art.
                        if (!curArt && mcArt) {
                            chosen = mc;
                            curKey = mcKey;
                            curArt = true;
                            curTs = mLastPlayingMs.getOrDefault(mc.getSessionToken(), 0L);
                        }
                    } else {
                        long mcTs = mLastPlayingMs.getOrDefault(mc.getSessionToken(), 0L);
                        if (mcTs > curTs + 500L) {
                            chosen = mc;
                            curKey = mcKey;
                            curArt = mcArt;
                            curTs = mcTs;
                        }
                    }
                }
            } else {
                long bestPlayTs = -1L;
                boolean bestArt = false;
                for (MediaController mc : playingCandidates) {
                    long ts = mLastPlayingMs.getOrDefault(mc.getSessionToken(), 0L);
                    boolean art = hasCoverArt(mc.getMetadata());
                    if (chosen == null
                            || (art && !bestArt && sameTrack(chosen.getMetadata(), mc.getMetadata()))
                            || (!sameTrack(chosen.getMetadata(), mc.getMetadata()) && ts > bestPlayTs)
                            || (ts == bestPlayTs && art && !bestArt)) {
                        chosen = mc;
                        bestPlayTs = ts;
                        bestArt = art;
                    }
                }
            }
        }
        if (chosen == null && mActiveController != null && candidates.contains(mActiveController)
                && hasUsefulMetadata(mActiveController.getMetadata())) {
            chosen = mActiveController;
        }
        if (chosen == null && mBtController != null && hasUsefulMetadata(mBtController.getMetadata())) {
            chosen = mBtController;
        }
        if (chosen == null) {
            for (MediaController mc : mLocalControllers.values()) {
                if (hasUsefulMetadata(mc.getMetadata())) {
                    chosen = mc;
                    break;
                }
            }
        }
        if (chosen == null) {
            chosen = mBtController != null ? mBtController
                    : (!mLocalControllers.isEmpty() ? mLocalControllers.values().iterator().next() : null);
        }

        boolean changed = (chosen != mActiveController);
        mActiveController = chosen;
        mActiveIsLocal = (chosen != null && chosen != mBtController
                && !"com.android.bluetooth".equals(chosen.getPackageName()));

        String newLabel;
        if (chosen == null) {
            newLabel = "미디어 대기";
        } else if (mActiveIsLocal) {
            newLabel = "이 기기 · " + appLabel(chosen.getPackageName());
        } else {
            newLabel = "AVRCP 연결됨";
        }

        boolean labelChanged = !newLabel.equals(mActiveSourceLabel);
        mActiveSourceLabel = newLabel;

        if (changed || labelChanged || forceNotify) {
            final boolean conn = (chosen != null || mBtConnected);
            final String lbl = mActiveSourceLabel;
            mMain.post(() -> mListener.onConnectionChanged(conn, lbl));
        }
        if (changed || forceNotify) {
            if (chosen != null) {
                Log.i(TAG, "Active media source: " + mActiveSourceLabel + " (" + chosen.getPackageName() + ")");
                mLastState = chosen.getPlaybackState();
                final PlaybackState st = mLastState;
                mMain.post(() -> mListener.onPlaybackStateChanged(st));
                dispatchMetadata(chosen.getMetadata());
            } else {
                mLastState = null;
                mMain.post(() -> mListener.onPlaybackStateChanged(null));
                dispatchMetadata(null);
            }
        }
    }

    private void connectBtInternal() {
        if (!mActive) return;
        disconnectBrowser();
        try {
            mBrowser = new MediaBrowser(mContext, BT_MBS, mBrowserCb, null);
            mBrowser.connect();
        } catch (Throwable t) {
            Log.w(TAG, "MediaBrowser.connect() error", t);
            scheduleBtRetry();
        }
    }

    private void scheduleBtRetry() {
        if (!mActive) return;
        mMain.removeCallbacks(mRetryRunnable);
        mMain.postDelayed(mRetryRunnable, 5000L);
    }

    private void attachBtController(MediaController controller) {
        detachBtController();
        mBtController = controller;
        markPlaybackTransition(controller.getSessionToken(), controller.getPlaybackState());
        mBtController.registerCallback(mBtControllerCb, mMain);
    }

    private void detachBtController() {
        if (mBtController != null) {
            mLastPlayingMs.remove(mBtController.getSessionToken());
            mWasPlaying.remove(mBtController.getSessionToken());
            try { mBtController.unregisterCallback(mBtControllerCb); } catch (Throwable ignored) {}
            mBtController = null;
        }
    }

    private void unregisterLocalListener() {
        if (mLocalListenerRegistered && mSessionMgr != null) {
            try { mSessionMgr.removeOnActiveSessionsChangedListener(mSessionsChangedListener); } catch (Throwable ignored) {}
            mLocalListenerRegistered = false;
        }
    }

    private void clearLocalControllers() {
        for (Map.Entry<MediaSession.Token, MediaController> e : mLocalControllers.entrySet()) {
            MediaController.Callback cb = mLocalCallbacks.get(e.getKey());
            if (cb != null) {
                try { e.getValue().unregisterCallback(cb); } catch (Throwable ignored) {}
            }
            mLastPlayingMs.remove(e.getKey());
            mWasPlaying.remove(e.getKey());
        }
        mLocalCallbacks.clear();
        mLocalControllers.clear();
    }

    private void disconnectBrowser() {
        if (mBrowser != null) {
            try { mBrowser.disconnect(); } catch (Throwable ignored) {}
            mBrowser = null;
        }
    }

    private void dispatchMetadata(MediaMetadata metadata) {
        if (metadata == null) {
            mLastArtUri = null;
            mLastArt = null;
            mLastArtTrackKey = "";
            mLastNoArtKey = "";
            mLastTitle = "재생 중인 미디어 없음";
            mLastArtist = "메인폰 또는 이 기기에서 음악을 재생하세요";
            mLastAlbum = "";
            mLastDuration = 0L;
            mMain.post(() -> mListener.onMetadataChanged(mLastTitle, mLastArtist, mLastAlbum, 0L, null, ""));
            return;
        }

        final String title = nonEmpty(metadata.getString(MediaMetadata.METADATA_KEY_TITLE), "제목 없음");
        final String artist = nonEmpty(metadata.getString(MediaMetadata.METADATA_KEY_ARTIST), "");
        final String album = nonEmpty(metadata.getString(MediaMetadata.METADATA_KEY_ALBUM), "");
        final long duration = Math.max(0L, metadata.getLong(MediaMetadata.METADATA_KEY_DURATION));
        mLastTitle = title;
        mLastArtist = artist;
        mLastAlbum = album;
        mLastDuration = duration;

        Bitmap embedded = metadata.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
        if (embedded == null) embedded = metadata.getBitmap(MediaMetadata.METADATA_KEY_ART);
        if (embedded == null) embedded = metadata.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON);
        if (embedded == null) {
            MediaDescription desc = metadata.getDescription();
            if (desc != null) embedded = desc.getIconBitmap();
        }
        final String tk = trackKey(title, artist);
        if (embedded != null) {
            mLastArtUri = null;
            mLastArt = embedded;
            mLastArtTrackKey = tk;
            mLastNoArtKey = "";
            final Bitmap art = embedded;
            Log.i(TAG, "Metadata art embedded: " + title + " (" + art.getWidth() + "x" + art.getHeight() + ")");
            mMain.post(() -> mListener.onMetadataChanged(title, artist, album, duration, art, "앨범커버 표시됨"));
            return;
        }

        String uriStr = metadata.getString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI);
        if (empty(uriStr)) uriStr = metadata.getString(MediaMetadata.METADATA_KEY_ART_URI);
        if (empty(uriStr)) uriStr = metadata.getString(MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI);
        if (empty(uriStr)) {
            MediaDescription desc = metadata.getDescription();
            if (desc != null && desc.getIconUri() != null) {
                uriStr = desc.getIconUri().toString();
            }
        }

        if (empty(uriStr)) {
            Bitmap siblingArt = findSiblingCoverArt(tk);
            if (siblingArt != null) {
                mLastNoArtKey = "";
                mLastArtUri = null;
                mLastArt = siblingArt;
                mLastArtTrackKey = tk;
                final Bitmap art = siblingArt;
                Log.i(TAG, "Metadata art borrowed from matching session: " + title
                        + " (" + art.getWidth() + "x" + art.getHeight() + ")");
                mMain.post(() -> mListener.onMetadataChanged(title, artist, album, duration, art, "앨범커버 표시됨"));
                return;
            }
            if (!tk.isEmpty() && tk.equals(mLastArtTrackKey) && mLastArt != null) {
                final Bitmap kept = mLastArt;
                mMain.post(() -> mListener.onMetadataChanged(title, artist, album, duration, kept, "앨범커버 유지됨"));
                return;
            }
            String noArtKey = title + "|" + artist + "|" + album + "|" + duration;
            boolean dup = noArtKey.equals(mLastNoArtKey);
            mLastNoArtKey = noArtKey;
            mLastArtUri = null;
            mLastArt = null;
            mLastArtTrackKey = "";
            if (!dup) {
                Log.i(TAG, "Metadata without cover art: " + title);
            }
            mMain.post(() -> mListener.onMetadataChanged(title, artist, album, duration, null,
                    mActiveIsLocal ? "앨범커버 없음" : "전송된 앨범커버 없음 (AVRCP BIP 미수신)"));
            return;
        }
        mLastNoArtKey = "";

        if (uriStr.equals(mLastArtUri) && mLastArt != null) {
            mLastArtTrackKey = tk;
            final Bitmap art = mLastArt;
            mMain.post(() -> mListener.onMetadataChanged(title, artist, album, duration, art, "앨범커버 표시됨"));
            return;
        }
        if (uriStr.equals(sCachedArtUri) && sCachedArt != null) {
            mLastArtUri = uriStr;
            mLastArt = sCachedArt;
            mLastArtTrackKey = tk;
            final Bitmap art = sCachedArt;
            mMain.post(() -> mListener.onMetadataChanged(title, artist, album, duration, art, "앨범커버 표시됨"));
            return;
        }

        final int gen = mArtGen.incrementAndGet();
        final String finalUri = uriStr;
        mMain.post(() -> mListener.onMetadataChanged(title, artist, album, duration, null, "앨범커버 불러오는 중..."));

        ArtCallback cb = (art, err) -> {
            if (gen != mArtGen.get()) return;
            if (art != null) {
                mLastArtUri = finalUri;
                mLastArt = art;
                mLastArtTrackKey = trackKey(mLastTitle, mLastArtist);
                mMain.post(() -> mListener.onMetadataChanged(mLastTitle, mLastArtist, mLastAlbum, mLastDuration, art, "앨범커버 표시됨"));
            } else {
                final String msg = err != null ? "앨범커버 로드 실패: " + err : "앨범커버 없음";
                mMain.post(() -> mListener.onMetadataChanged(mLastTitle, mLastArtist, mLastAlbum, mLastDuration, null, msg));
            }
        };

        boolean shouldStart;
        synchronized (sArtLock) {
            List<ArtCallback> waiters = sInFlightArt.get(finalUri);
            if (waiters != null) {
                waiters.add(cb);
                shouldStart = false;
            } else {
                waiters = new ArrayList<>();
                waiters.add(cb);
                sInFlightArt.put(finalUri, waiters);
                shouldStart = true;
            }
        }
        if (shouldStart) {
            Log.i(TAG, "Fetching cover art URI once for '" + title + "': " + finalUri);
            fetchSharedArtWithRetry(finalUri, 0);
        }
    }

    private void fetchSharedArtWithRetry(final String uriStr, final int attempt) {
        final long[] delaysMs = {0L, 400L, 1200L, 2500L};
        sArtExec.execute(() -> {
            Bitmap loaded = null;
            String err = null;
            try {
                if (uriStr.startsWith("http://") || uriStr.startsWith("https://")) {
                    HttpURLConnection conn = (HttpURLConnection) new URL(uriStr).openConnection();
                    conn.setConnectTimeout(4000);
                    conn.setReadTimeout(4000);
                    try (InputStream is = conn.getInputStream()) {
                        if (is != null) loaded = BitmapFactory.decodeStream(is);
                    } finally {
                        conn.disconnect();
                    }
                } else {
                    try (InputStream is = mContext.getContentResolver().openInputStream(Uri.parse(uriStr))) {
                        if (is != null) loaded = BitmapFactory.decodeStream(is);
                        else err = "stream null";
                    }
                }
            } catch (Throwable t) {
                err = t.getMessage();
            }

            if (loaded == null && attempt + 1 < delaysMs.length) {
                final long wait = delaysMs[attempt + 1];
                mMain.postDelayed(() -> fetchSharedArtWithRetry(uriStr, attempt + 1), wait);
                return;
            }

            List<ArtCallback> waiters;
            synchronized (sArtLock) {
                if (loaded != null) {
                    sCachedArtUri = uriStr;
                    sCachedArt = loaded;
                }
                waiters = sInFlightArt.remove(uriStr);
            }

            if (loaded != null) {
                Log.i(TAG, "Cover art loaded once: " + loaded.getWidth() + "x" + loaded.getHeight()
                        + " (attempt " + attempt + ", waiters=" + (waiters != null ? waiters.size() : 0) + ")");
            } else {
                Log.w(TAG, "Cover art load failed after retries: " + uriStr + " (" + err + ")");
            }
            if (waiters != null) {
                for (ArtCallback w : waiters) {
                    w.onResult(loaded, err);
                }
            }
        });
    }

    private String appLabel(String pkg) {
        if (empty(pkg)) return "로컬 앱";
        try {
            PackageManager pm = mContext.getPackageManager();
            return pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString();
        } catch (Throwable ignored) {
            return pkg;
        }
    }

    private void markPlaybackTransition(MediaSession.Token tok, PlaybackState st) {
        if (tok == null) return;
        boolean playing = isPlayingState(st);
        boolean was = Boolean.TRUE.equals(mWasPlaying.put(tok, playing));
        if (playing && !was) {
            mLastPlayingMs.put(tok, System.currentTimeMillis());
        } else if (playing && !mLastPlayingMs.containsKey(tok)) {
            mLastPlayingMs.put(tok, System.currentTimeMillis());
        }
    }

    private static String trackKey(MediaMetadata m) {
        if (m == null) return "";
        String t = m.getString(MediaMetadata.METADATA_KEY_TITLE);
        String a = m.getString(MediaMetadata.METADATA_KEY_ARTIST);
        return trackKey(t, a);
    }

    private static String trackKey(String title, String artist) {
        String t = title != null ? title.trim().toLowerCase() : "";
        String a = artist != null ? artist.trim().toLowerCase() : "";
        if (t.isEmpty() || "제목 없음".equals(t)) return "";
        return t + "|" + a;
    }

    private static boolean sameTrack(MediaMetadata a, MediaMetadata b) {
        String ka = trackKey(a);
        return !ka.isEmpty() && ka.equals(trackKey(b));
    }

    private Bitmap findSiblingCoverArt(String tk) {
        if (empty(tk)) return null;
        if (mBtController != null && mBtController != mActiveController) {
            Bitmap b = extractMatchingEmbeddedArt(mBtController.getMetadata(), tk);
            if (b != null) return b;
        }
        for (MediaController mc : mLocalControllers.values()) {
            if (mc == null || mc == mActiveController) continue;
            Bitmap b = extractMatchingEmbeddedArt(mc.getMetadata(), tk);
            if (b != null) return b;
        }
        return null;
    }

    private static Bitmap extractMatchingEmbeddedArt(MediaMetadata m, String tk) {
        if (m == null || !tk.equals(trackKey(m))) return null;
        Bitmap b = m.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
        if (b == null) b = m.getBitmap(MediaMetadata.METADATA_KEY_ART);
        if (b == null) b = m.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON);
        if (b == null) {
            MediaDescription d = m.getDescription();
            if (d != null) b = d.getIconBitmap();
        }
        return b;
    }

    private static boolean hasCoverArt(MediaMetadata m) {
        if (m == null) return false;
        if (m.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) != null
                || m.getBitmap(MediaMetadata.METADATA_KEY_ART) != null
                || m.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON) != null) {
            return true;
        }
        MediaDescription desc = m.getDescription();
        if (desc != null && (desc.getIconBitmap() != null || desc.getIconUri() != null)) {
            return true;
        }
        return !empty(m.getString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI))
                || !empty(m.getString(MediaMetadata.METADATA_KEY_ART_URI))
                || !empty(m.getString(MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI));
    }

    private static boolean hasUsefulMetadata(MediaMetadata m) {
        if (m == null) return false;
        String t = m.getString(MediaMetadata.METADATA_KEY_TITLE);
        return !empty(t);
    }

    private static boolean isPlayingState(PlaybackState st) {
        return st != null && st.getState() == PlaybackState.STATE_PLAYING;
    }

    private static boolean empty(String s) {
        return s == null || s.trim().isEmpty();
    }

    private static String nonEmpty(String s, String fallback) {
        return !empty(s) ? s : fallback;
    }
}
