package com.btbridge.headunit;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.telecom.Call;
import android.telecom.CallAudioState;
import android.text.TextUtils;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.InputStream;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Compact ccNC-style floating active-call overlay pill rendered via TYPE_APPLICATION_OVERLAY.
 * Keeps navigation / home / media visible and fully touchable underneath when a call is active.
 * Tapping the caller info expands full-screen InCallActivity (DTMF / mic vol / audio route).
 */
public final class ActiveCallOverlay {
    private static final String TAG = "BtHeadunitCallOvl";

    private static final int COLOR_PILL_BG = 0xFA161F29;
    private static final int COLOR_PILL_STROKE = 0xFF344454;
    private static final int COLOR_ACTIVE_GREEN = 0xFF47B385;
    private static final int COLOR_END_RED = 0xFFAE4559;
    private static final int COLOR_MUTE_BG = 0xFF25303C;
    private static final int COLOR_MUTE_ACTIVE_BG = 0xFF1A4354;
    private static final int COLOR_CYAN = 0xFF32AFDC;

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService BG = Executors.newSingleThreadExecutor();

    private static WindowManager sWm;
    private static Context sAppCtx;
    private static View sView;
    private static boolean sAttached = false;
    private static boolean sSuppressedByFullscreen = false;
    private static boolean sSuppressedByMap = false;
    private static boolean sPreviewActive = false;
    private static boolean sEndedGrace = false;
    private static boolean sPreviewMuted = false;

    private static ImageView sAvatar;
    private static TextView sNameView;
    private static ImageView sStatusIcon;
    private static TextView sTimerView;
    private static FrameLayout sMuteBtn;
    private static ImageView sMuteIcon;
    private static String sLoadedPhotoUri = "";
    private static int sBuiltDensityDpi = -1;

    private static final Runnable TICK = new Runnable() {
        @Override
        public void run() {
            if (!sAttached || sEndedGrace) return;
            updateTimer();
            MAIN.postDelayed(this, 500L);
        }
    };

    private static final Runnable HIDE_AFTER_END = () -> {
        sEndedGrace = false;
        detach();
    };

    private ActiveCallOverlay() {}

    public static void setSuppressedByFullscreen(boolean suppressed) {
        MAIN.post(() -> {
            sSuppressedByFullscreen = suppressed;
            refreshSuppressionState();
        });
    }

    public static void setSuppressedByMap(boolean suppressed) {
        MAIN.post(() -> {
            sSuppressedByMap = suppressed;
            refreshSuppressionState();
        });
    }

    private static void refreshSuppressionState() {
        if (sSuppressedByFullscreen || sSuppressedByMap) {
            detach();
            return;
        }
        if (sAppCtx == null) return;
        if (sPreviewActive) {
            showPreviewInternal();
            return;
        }
        Call c = CallStateHub.getPrimaryCall();
        if (c != null) {
            int st = c.getDetails().getState();
            if (st != Call.STATE_RINGING && st != Call.STATE_DISCONNECTED) {
                sync(sAppCtx, c, st);
            }
        }
    }

    public static void sync(Context ctx, Call call, int state) {
        if (ctx != null) sAppCtx = ctx.getApplicationContext();
        MAIN.post(() -> {
            if (sPreviewActive) return;
            if (call == null || state == Call.STATE_DISCONNECTED) {
                if (sAttached && !sEndedGrace) {
                    sEndedGrace = true;
                    MAIN.removeCallbacks(TICK);
                    if (sTimerView != null) {
                        sTimerView.setText("통화 종료됨");
                        sTimerView.setTextColor(0xFF9FB0C0);
                    }
                    if (sStatusIcon != null) sStatusIcon.setColorFilter(0xFF8C97A4);
                    MAIN.removeCallbacks(HIDE_AFTER_END);
                    MAIN.postDelayed(HIDE_AFTER_END, 900L);
                } else if (!sAttached) {
                    detach();
                }
                return;
            }
            if (state == Call.STATE_RINGING || sSuppressedByFullscreen || sSuppressedByMap) {
                detach();
                return;
            }
            sEndedGrace = false;
            MAIN.removeCallbacks(HIDE_AFTER_END);
            Context useCtx = sAppCtx != null ? sAppCtx : ctx.getApplicationContext();
            if (!ensureAttached(useCtx)) return;
            bindCall(useCtx, call, state);
            bindAudio(CallStateHub.getAudioState());
            MAIN.removeCallbacks(TICK);
            MAIN.post(TICK);
        });
    }

    public static void syncAudio(CallAudioState audioState) {
        MAIN.post(() -> {
            if (sAttached && !sPreviewActive) {
                bindAudio(audioState);
            }
        });
    }

    public static void forceHide() {
        MAIN.post(() -> {
            sPreviewActive = false;
            sEndedGrace = false;
            detach();
        });
    }

    public static void showPreview(Context ctx) {
        if (ctx == null) return;
        sAppCtx = ctx.getApplicationContext();
        MAIN.post(() -> {
            sPreviewActive = true;
            sEndedGrace = false;
            sPreviewMuted = false;
            if (sSuppressedByFullscreen || sSuppressedByMap) return;
            showPreviewInternal();
        });
    }

    private static void showPreviewInternal() {
        if (sAppCtx == null) return;
        MAIN.removeCallbacks(HIDE_AFTER_END);
        MAIN.removeCallbacks(TICK);
        if (!ensureAttached(sAppCtx)) return;
        if (sAvatar != null) sAvatar.setImageResource(R.drawable.ic_ccnc_call_avatar);
        if (sNameView != null) sNameView.setText("000-0000-0000");
        if (sStatusIcon != null) sStatusIcon.setColorFilter(COLOR_ACTIVE_GREEN);
        if (sTimerView != null) {
            sTimerView.setText("0:15");
            sTimerView.setTextColor(0xFF7CD3AD);
        }
        updateMuteUi(sPreviewMuted);
    }

    private static boolean ensureAttached(Context ctx) {
        if (!Settings.canDrawOverlays(ctx)) {
            Log.w(TAG, "SYSTEM_ALERT_WINDOW not granted");
            return false;
        }
        if (sWm == null) {
            sWm = ctx.getSystemService(WindowManager.class);
        }
        if (sWm == null) return false;

        Context uiCtx = HeadunitPrefs.wrapWithDpi(ctx);
        int curDpi = uiCtx.getResources().getDisplayMetrics().densityDpi;
        if (sAttached && sView != null && sBuiltDensityDpi == curDpi) {
            return true;
        }
        detach();

        sView = buildPillView(uiCtx);
        sBuiltDensityDpi = curDpi;

        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                dp(uiCtx, 50),
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        lp.y = dp(uiCtx, 5);
        try {
            sWm.addView(sView, lp);
            sAttached = true;
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "addView failed: " + t.getMessage());
            sView = null;
            sAttached = false;
            return false;
        }
    }

    private static void detach() {
        MAIN.removeCallbacks(TICK);
        MAIN.removeCallbacks(HIDE_AFTER_END);
        if (sAttached && sView != null && sWm != null) {
            try {
                sWm.removeView(sView);
            } catch (Throwable ignored) {}
        }
        sAttached = false;
        sView = null;
        sAvatar = null;
        sNameView = null;
        sStatusIcon = null;
        sTimerView = null;
        sMuteBtn = null;
        sMuteIcon = null;
        sLoadedPhotoUri = "";
    }

    private static View buildPillView(Context ctx) {
        Typeface lightTf = Typeface.create("sans-serif-light", Typeface.NORMAL);

        LinearLayout pill = new LinearLayout(ctx);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setPadding(dp(ctx, 10), 0, dp(ctx, 9), 0);
        pill.setMinimumWidth(dp(ctx, 420));
        pill.setBackground(roundRect(ctx, COLOR_PILL_BG, dp(ctx, 11), COLOR_PILL_STROKE, 1));
        pill.setElevation(dp(ctx, 10));

        // Left: subtle active-call emerald accent bar inside pill
        View accent = new View(ctx);
        accent.setBackground(roundRect(ctx, COLOR_ACTIVE_GREEN, dp(ctx, 2), Color.TRANSPARENT, 0));
        LinearLayout.LayoutParams acLp = new LinearLayout.LayoutParams(dp(ctx, 3), dp(ctx, 22));
        acLp.rightMargin = dp(ctx, 9);
        pill.addView(accent, acLp);

        // Tap area (avatar + caller info) opens full-screen InCallActivity
        LinearLayout infoTap = new LinearLayout(ctx);
        infoTap.setOrientation(LinearLayout.HORIZONTAL);
        infoTap.setGravity(Gravity.CENTER_VERTICAL);
        infoTap.setOnClickListener(v -> {
            TouchBeep.play(ctx);
            if (sPreviewActive) {
                sPreviewActive = false;
                detach();
                return;
            }
            Intent ui = new Intent(ctx, InCallActivity.class);
            ui.putExtra(InCallActivity.EXTRA_FORCE_FULLSCREEN, true);
            ui.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_ACTIVITY_SINGLE_TOP
                    | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
            try {
                ctx.startActivity(ui);
            } catch (Throwable t) {
                Log.w(TAG, "Expand call screen failed: " + t.getMessage());
            }
        });

        sAvatar = new ImageView(ctx);
        sAvatar.setImageResource(R.drawable.ic_ccnc_call_avatar);
        sAvatar.setScaleType(ImageView.ScaleType.CENTER_CROP);
        sAvatar.setClipToOutline(true);
        sAvatar.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setOval(0, 0, view.getWidth(), view.getHeight());
            }
        });
        infoTap.addView(sAvatar, new LinearLayout.LayoutParams(dp(ctx, 34), dp(ctx, 34)));

        LinearLayout textCol = new LinearLayout(ctx);
        textCol.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tcLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tcLp.leftMargin = dp(ctx, 10);

        sNameView = new TextView(ctx);
        sNameView.setText("000-0000-0000");
        sNameView.setTextColor(0xFFF0F4F8);
        sNameView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
        sNameView.setTypeface(lightTf);
        sNameView.setFontFeatureSettings("tnum");
        sNameView.setSingleLine(true);
        sNameView.setEllipsize(TextUtils.TruncateAt.END);
        sNameView.setMaxWidth(dp(ctx, 210));
        textCol.addView(sNameView, wrap());

        LinearLayout statusRow = new LinearLayout(ctx);
        statusRow.setOrientation(LinearLayout.HORIZONTAL);
        statusRow.setGravity(Gravity.CENTER_VERTICAL);

        sStatusIcon = new ImageView(ctx);
        sStatusIcon.setImageResource(R.drawable.ic_ccnc_call_in);
        sStatusIcon.setColorFilter(COLOR_ACTIVE_GREEN);
        LinearLayout.LayoutParams siLp = new LinearLayout.LayoutParams(dp(ctx, 12), dp(ctx, 12));
        siLp.rightMargin = dp(ctx, 5);
        statusRow.addView(sStatusIcon, siLp);

        sTimerView = new TextView(ctx);
        sTimerView.setText("0:00");
        sTimerView.setTextColor(0xFF7CD3AD);
        sTimerView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        sTimerView.setTypeface(lightTf);
        sTimerView.setFontFeatureSettings("tnum");
        sTimerView.setSingleLine(true);
        statusRow.addView(sTimerView, wrap());
        textCol.addView(statusRow, wrap());

        infoTap.addView(textCol, tcLp);
        LinearLayout.LayoutParams itLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        itLp.rightMargin = dp(ctx, 16);
        pill.addView(infoTap, itLp);

        // Mute button
        sMuteBtn = new FrameLayout(ctx);
        sMuteBtn.setBackground(roundRect(ctx, COLOR_MUTE_BG, dp(ctx, 17), 0x22FFFFFF, 1));
        sMuteBtn.setOnClickListener(v -> {
            TouchBeep.play(ctx);
            if (sPreviewActive) {
                sPreviewMuted = !sPreviewMuted;
                updateMuteUi(sPreviewMuted);
                return;
            }
            CallStateHub.toggleMute();
        });
        sMuteIcon = new ImageView(ctx);
        sMuteIcon.setImageResource(R.drawable.ic_ccnc_mic_off);
        sMuteIcon.setColorFilter(0xFFDDE5ED);
        sMuteBtn.addView(sMuteIcon, new FrameLayout.LayoutParams(dp(ctx, 18), dp(ctx, 18), Gravity.CENTER));
        LinearLayout.LayoutParams mbLp = new LinearLayout.LayoutParams(dp(ctx, 34), dp(ctx, 34));
        mbLp.rightMargin = dp(ctx, 8);
        pill.addView(sMuteBtn, mbLp);

        // End call button (ccNC muted crimson)
        LinearLayout endBtn = new LinearLayout(ctx);
        endBtn.setOrientation(LinearLayout.HORIZONTAL);
        endBtn.setGravity(Gravity.CENTER);
        endBtn.setPadding(dp(ctx, 13), 0, dp(ctx, 13), 0);
        endBtn.setBackground(roundRect(ctx, COLOR_END_RED, dp(ctx, 8), Color.TRANSPARENT, 0));
        endBtn.setOnClickListener(v -> {
            TouchBeep.play(ctx);
            if (sPreviewActive) {
                sPreviewActive = false;
                detach();
                return;
            }
            CallStateHub.rejectOrDisconnect();
        });
        ImageView endIv = new ImageView(ctx);
        endIv.setImageResource(R.drawable.ic_ccnc_call_end);
        LinearLayout.LayoutParams eiLp = new LinearLayout.LayoutParams(dp(ctx, 15), dp(ctx, 15));
        eiLp.rightMargin = dp(ctx, 6);
        endBtn.addView(endIv, eiLp);
        TextView endTv = new TextView(ctx);
        endTv.setText("종료");
        endTv.setTextColor(Color.WHITE);
        endTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        endTv.setTypeface(lightTf);
        endBtn.addView(endTv, wrap());
        pill.addView(endBtn, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(ctx, 34)));

        return pill;
    }

    private static void bindCall(Context ctx, Call call, int state) {
        String rawNum = CallStateHub.callNumber(call);
        String name = CallStateHub.callerName(ctx, call);
        String formatted = CallStateHub.formatPhoneNumber(rawNum);
        String primary = !name.isEmpty() ? name : (!formatted.isEmpty() ? formatted : "발신번호 표시제한");
        if (primary.equals(rawNum) && !formatted.isEmpty()) primary = formatted;
        if (sNameView != null) sNameView.setText(primary);

        updateTimer();

        BG.execute(() -> {
            CallStateHub.ContactInfo ci = CallStateHub.lookupContact(ctx, rawNum);
            String photoUri = ci != null ? ci.photoUri : "";
            if (photoUri.equals(sLoadedPhotoUri)) return;
            Bitmap bmp = null;
            if (!photoUri.isEmpty()) {
                try (InputStream is = ctx.getContentResolver().openInputStream(Uri.parse(photoUri))) {
                    if (is != null) bmp = BitmapFactory.decodeStream(is);
                } catch (Throwable ignored) {}
            }
            final Bitmap finalBmp = bmp;
            final String finalUri = photoUri;
            MAIN.post(() -> {
                if (!sAttached || sAvatar == null) return;
                sLoadedPhotoUri = finalUri;
                if (finalBmp != null) sAvatar.setImageBitmap(finalBmp);
                else sAvatar.setImageResource(R.drawable.ic_ccnc_call_avatar);
            });
        });
    }

    private static void bindAudio(CallAudioState audioState) {
        if (audioState == null) return;
        updateMuteUi(audioState.isMuted());
    }

    private static void updateMuteUi(boolean muted) {
        if (sMuteBtn == null || sMuteIcon == null || sAppCtx == null) return;
        Context ctx = HeadunitPrefs.wrapWithDpi(sAppCtx);
        sMuteBtn.setBackground(roundRect(ctx,
                muted ? COLOR_MUTE_ACTIVE_BG : COLOR_MUTE_BG,
                dp(ctx, 17),
                muted ? COLOR_CYAN : 0x22FFFFFF,
                1));
        sMuteIcon.setColorFilter(muted ? COLOR_CYAN : 0xFFDDE5ED);
    }

    private static void updateTimer() {
        if (sTimerView == null || sPreviewActive) return;
        Call c = CallStateHub.getPrimaryCall();
        if (c == null || c.getDetails() == null) return;
        int st = c.getDetails().getState();
        if (st == Call.STATE_ACTIVE) {
            long connectMs = c.getDetails().getConnectTimeMillis();
            if (connectMs <= 0L) {
                sTimerView.setText("0:00");
            } else {
                long sec = Math.max(0L, (System.currentTimeMillis() - connectMs) / 1000L);
                sTimerView.setText(String.format(Locale.US, "%d:%02d", sec / 60L, sec % 60L));
            }
            sTimerView.setTextColor(0xFF7CD3AD);
            if (sStatusIcon != null) sStatusIcon.setColorFilter(COLOR_ACTIVE_GREEN);
        } else {
            sTimerView.setText(CallStateHub.stateLabel(st));
            sTimerView.setTextColor(0xFF9FB0C0);
            if (sStatusIcon != null) sStatusIcon.setColorFilter(0xFF9FB0C0);
        }
    }

    private static GradientDrawable roundRect(Context ctx, int fill, int radiusPx, int stroke, int strokeDp) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(fill);
        gd.setCornerRadius(radiusPx);
        if (strokeDp > 0 && stroke != Color.TRANSPARENT) {
            gd.setStroke(Math.max(1, dp(ctx, strokeDp)), stroke);
        }
        return gd;
    }

    private static LinearLayout.LayoutParams wrap() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private static int dp(Context ctx, int v) {
        return Math.round(v * ctx.getResources().getDisplayMetrics().density);
    }
}
