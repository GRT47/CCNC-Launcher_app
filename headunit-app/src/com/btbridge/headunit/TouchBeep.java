package com.btbridge.headunit;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.SoundPool;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;

/**
 * Low-latency AVN touch beep player backed by SoundPool (48 kHz mono PCM WAV in res/raw).
 * Uses USAGE_MEDIA so it is completely unaffected by Android's system touch-sound setting,
 * silent/vibrate ringer mode, ring/notification/system volume, or DND.
 * Volume is controlled exclusively via the app's own 0~100% slider in Settings.
 */
public final class TouchBeep {
    private static SoundPool sPool;
    private static int sSoundId = 0;
    private static volatile boolean sLoaded = false;

    private TouchBeep() {}

    public static synchronized void init(Context ctx) {
        if (sPool != null || ctx == null) return;
        Context app = ctx.getApplicationContext();
        AudioAttributes attrs = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build();
        sPool = new SoundPool.Builder()
                .setMaxStreams(4)
                .setAudioAttributes(attrs)
                .build();
        sPool.setOnLoadCompleteListener((pool, sampleId, status) -> {
            if (sampleId == sSoundId && status == 0) {
                sLoaded = true;
            }
        });
        sSoundId = sPool.load(app, R.raw.avn_touch_beep, 1);
    }

    public static void play(Context ctx) {
        if (ctx == null || !HeadunitPrefs.isTouchBeepEnabled(ctx)) return;
        playAtVolume(ctx, HeadunitPrefs.getTouchBeepVolume(ctx));
    }

    public static void playPreview(Context ctx, int volPct) {
        if (ctx == null) return;
        playAtVolume(ctx, volPct);
    }

    private static void playAtVolume(Context ctx, int volPct) {
        int clamped = Math.max(0, Math.min(100, volPct));
        if (clamped <= 0) return;
        if (sPool == null) init(ctx);
        if (sPool != null && sLoaded && sSoundId != 0) {
            // Mild perceptual curve so lower percentages feel smooth and soft
            float gain = (float) Math.pow(clamped / 100.0, 1.5);
            sPool.play(sSoundId, gain, gain, 1, 0, 1.0f);
        }
    }

    /** Per-Activity tap tracker that triggers TouchBeep on non-drag taps over clickable views. */
    public static final class TapTracker {
        private final Context mCtx;
        private final int mTouchSlop;
        private final int[] mLoc = new int[2];
        private float mDownX = 0f;
        private float mDownY = 0f;
        private long mDownTime = 0L;
        private boolean mMoved = false;

        public TapTracker(Context ctx) {
            mCtx = ctx;
            mTouchSlop = ViewConfiguration.get(ctx).getScaledTouchSlop();
        }

        public void onTouchEvent(View decor, MotionEvent ev) {
            if (ev == null || decor == null) return;
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    mDownX = ev.getRawX();
                    mDownY = ev.getRawY();
                    mDownTime = ev.getEventTime();
                    mMoved = false;
                    break;
                case MotionEvent.ACTION_MOVE:
                    if (!mMoved) {
                        float dx = ev.getRawX() - mDownX;
                        float dy = ev.getRawY() - mDownY;
                        if (dx * dx + dy * dy > mTouchSlop * mTouchSlop) {
                            mMoved = true;
                        }
                    }
                    break;
                case MotionEvent.ACTION_UP:
                    if (!mMoved && (ev.getEventTime() - mDownTime) < 600L) {
                        if (hasClickableAt(decor, ev.getRawX(), ev.getRawY())) {
                            TouchBeep.play(mCtx);
                        }
                    }
                    break;
                case MotionEvent.ACTION_CANCEL:
                    mMoved = true;
                    break;
                default:
                    break;
            }
        }

        private boolean hasClickableAt(View v, float rawX, float rawY) {
            if (v == null || v.getVisibility() != View.VISIBLE || v.getAlpha() <= 0.01f) return false;
            v.getLocationOnScreen(mLoc);
            int l = mLoc[0];
            int t = mLoc[1];
            int r = l + v.getWidth();
            int b = t + v.getHeight();
            if (rawX < l || rawX > r || rawY < t || rawY > b) return false;

            if (v instanceof ViewGroup) {
                ViewGroup vg = (ViewGroup) v;
                for (int i = vg.getChildCount() - 1; i >= 0; i--) {
                    if (hasClickableAt(vg.getChildAt(i), rawX, rawY)) {
                        return true;
                    }
                }
            }
            return v.isEnabled() && v.isClickable();
        }
    }
}
