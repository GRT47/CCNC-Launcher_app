package com.btbridge.headunit;

import android.animation.ValueAnimator;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.view.animation.AccelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;

import java.util.WeakHashMap;

/**
 * Shared GPU-accelerated track transition animations selectable from Settings -> Display:
 *  - OFF: instant swap
 *  - FLIP3D: perspective Y-axis 3D card flip + wide text slide
 *  - CAROUSEL: full-width swipe out + overshoot pop-in
 *  - DECK: tilted card-deck fling + spring pop-up from beneath
 * Plus ambient gradient color crossfade and tactile button bounce.
 */
public final class TrackAnim {
    private static final AccelerateInterpolator ACCEL = new AccelerateInterpolator(1.35f);
    private static final DecelerateInterpolator DECEL = new DecelerateInterpolator(1.8f);
    private static final OvershootInterpolator OVERSHOOT_SOFT = new OvershootInterpolator(0.75f);
    private static final OvershootInterpolator OVERSHOOT_POP = new OvershootInterpolator(1.25f);
    private static final OvershootInterpolator OVERSHOOT_BTN = new OvershootInterpolator(1.8f);
    private static final WeakHashMap<View, ValueAnimator> AMB_ANIMS = new WeakHashMap<>();

    private TrackAnim() {}

    public static void pulseButton(View btn) {
        if (btn == null) return;
        btn.animate().cancel();
        btn.setScaleX(0.78f);
        btn.setScaleY(0.78f);
        btn.animate()
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(210L)
                .setInterpolator(OVERSHOOT_BTN)
                .start();
    }

    public static void fadeInArt(View artView) {
        if (artView == null || artView.getVisibility() != View.VISIBLE) return;
        artView.animate().cancel();
        artView.setAlpha(0.2f);
        artView.animate()
                .alpha(1f)
                .setDuration(240L)
                .setInterpolator(DECEL)
                .start();
    }

    /** Smoothly morphs the ambient media background gradient edge color over 520ms. */
    public static void animateAmbientGradient(View bgView, int fromEdge, int toEdge,
                                              int startColor, int midColor,
                                              GradientDrawable.Orientation orient) {
        if (bgView == null) return;
        ValueAnimator oldAnim = AMB_ANIMS.remove(bgView);
        if (oldAnim != null) {
            oldAnim.cancel();
        }
        if (fromEdge == toEdge) {
            bgView.setBackground(new GradientDrawable(orient,
                    midColor != 0 ? new int[]{startColor, midColor, toEdge} : new int[]{toEdge, startColor}));
            return;
        }
        ValueAnimator va = ValueAnimator.ofArgb(fromEdge, toEdge);
        va.setDuration(520L);
        va.setInterpolator(DECEL);
        va.addUpdateListener(a -> {
            int c = (Integer) a.getAnimatedValue();
            bgView.setBackground(new GradientDrawable(orient,
                    midColor != 0 ? new int[]{startColor, midColor, c} : new int[]{c, startColor}));
        });
        AMB_ANIMS.put(bgView, va);
        va.start();
    }

    public static void slideSwap(int style, int dir, Runnable applyContent, View artTarget, View... textTargets) {
        final int d = dir < 0 ? -1 : 1;
        reset(artTarget);
        if (textTargets != null) {
            for (View v : textTargets) reset(v);
        }

        if (style == HeadunitPrefs.TRACK_ANIM_OFF) {
            if (applyContent != null) applyContent.run();
            return;
        }

        boolean anyVisible = isVis(artTarget);
        if (!anyVisible && textTargets != null) {
            for (View v : textTargets) {
                if (isVis(v)) {
                    anyVisible = true;
                    break;
                }
            }
        }
        if (!anyVisible) {
            if (applyContent != null) applyContent.run();
            return;
        }

        final float density = artTarget != null
                ? artTarget.getResources().getDisplayMetrics().density
                : firstDensity(textTargets);
        if (artTarget != null) {
            artTarget.setCameraDistance(6500f * density);
        }

        View driver = isVis(artTarget) ? artTarget : firstVisible(textTargets);
        if (style == HeadunitPrefs.TRACK_ANIM_FLIP3D) {
            playFlip3D(d, density, driver, applyContent, artTarget, textTargets);
        } else if (style == HeadunitPrefs.TRACK_ANIM_DECK) {
            playDeck(d, density, driver, applyContent, artTarget, textTargets);
        } else {
            playCarousel(d, density, driver, applyContent, artTarget, textTargets);
        }
    }

    /** Backwards-compatible overload using saved user preference. */
    public static void slideSwap(int dir, Runnable applyContent, View artTarget, View... textTargets) {
        View ref = artTarget != null ? artTarget : firstVisible(textTargets);
        int style = ref != null
                ? HeadunitPrefs.getTrackAnimStyle(ref.getContext())
                : HeadunitPrefs.TRACK_ANIM_FLIP3D;
        slideSwap(style, dir, applyContent, artTarget, textTargets);
    }

    /**
     * Compact variant scaled for the 48-52dp bottom dock mini-player so thumbnails and titles
     * animate in the exact same selected style (3D Flip / Wide Swipe / Card Deck) without
     * overlapping neighboring transport controls.
     */
    public static void slideSwapDock(int dir, Runnable applyContent, View artTarget, View... textTargets) {
        final int d = dir < 0 ? -1 : 1;
        reset(artTarget);
        if (textTargets != null) {
            for (View v : textTargets) reset(v);
        }
        View ref = artTarget != null ? artTarget : firstVisible(textTargets);
        int style = ref != null
                ? HeadunitPrefs.getTrackAnimStyle(ref.getContext())
                : HeadunitPrefs.TRACK_ANIM_FLIP3D;
        if (style == HeadunitPrefs.TRACK_ANIM_OFF || (!isVis(artTarget) && firstVisible(textTargets) == null)) {
            if (applyContent != null) applyContent.run();
            return;
        }
        final float density = ref.getResources().getDisplayMetrics().density;
        if (artTarget != null) artTarget.setCameraDistance(3600f * density);

        View driver = isVis(artTarget) ? artTarget : firstVisible(textTargets);
        final float txtOut = -d * 18f * density;
        final float txtIn = d * 24f * density;
        final float artSlide = d * 26f * density;

        Runnable finishIn = () -> {
            if (applyContent != null) applyContent.run();
            if (artTarget != null) {
                if (style == HeadunitPrefs.TRACK_ANIM_FLIP3D) {
                    artTarget.setRotationY(d * 86f);
                    artTarget.setScaleX(0.84f);
                    artTarget.setScaleY(0.84f);
                    artTarget.setAlpha(0.15f);
                    artTarget.animate().rotationY(0f).scaleX(1f).scaleY(1f).alpha(1f)
                            .setDuration(300L).setInterpolator(OVERSHOOT_SOFT).start();
                } else if (style == HeadunitPrefs.TRACK_ANIM_DECK) {
                    artTarget.setTranslationY(12f * density);
                    artTarget.setRotation(d * 8f);
                    artTarget.setScaleX(0.72f);
                    artTarget.setScaleY(0.72f);
                    artTarget.setAlpha(0f);
                    artTarget.animate().translationY(0f).rotation(0f).scaleX(1f).scaleY(1f).alpha(1f)
                            .setDuration(320L).setInterpolator(OVERSHOOT_POP).start();
                } else {
                    artTarget.setTranslationX(artSlide);
                    artTarget.setScaleX(1.08f);
                    artTarget.setScaleY(1.08f);
                    artTarget.setAlpha(0f);
                    artTarget.animate().translationX(0f).scaleX(1f).scaleY(1f).alpha(1f)
                            .setDuration(300L).setInterpolator(OVERSHOOT_SOFT).start();
                }
            }
            animateTextsIn(textTargets, txtIn, style == HeadunitPrefs.TRACK_ANIM_DECK ? 8f * density : 0f,
                    260L, 18L, style == HeadunitPrefs.TRACK_ANIM_DECK ? OVERSHOOT_SOFT : DECEL);
        };

        animateTextsOut(textTargets, driver, txtOut, style == HeadunitPrefs.TRACK_ANIM_DECK ? -4f * density : 0f, 125L);
        if (driver == artTarget && artTarget != null) {
            if (style == HeadunitPrefs.TRACK_ANIM_FLIP3D) {
                artTarget.animate().rotationY(-d * 86f).scaleX(0.84f).scaleY(0.84f).alpha(0.08f)
                        .setDuration(140L).setInterpolator(ACCEL).withEndAction(finishIn).start();
            } else if (style == HeadunitPrefs.TRACK_ANIM_DECK) {
                artTarget.animate().translationX(-d * 28f * density).translationY(-8f * density)
                        .rotation(-d * 14f).scaleX(0.85f).scaleY(0.85f).alpha(0f)
                        .setDuration(145L).setInterpolator(ACCEL).withEndAction(finishIn).start();
            } else {
                artTarget.animate().translationX(-artSlide).scaleX(0.86f).scaleY(0.86f).alpha(0f)
                        .setDuration(140L).setInterpolator(ACCEL).withEndAction(finishIn).start();
            }
        } else if (driver != null) {
            driver.animate().translationX(txtOut).alpha(0f)
                    .setDuration(130L).setInterpolator(ACCEL).withEndAction(finishIn).start();
        } else {
            finishIn.run();
        }
    }

    private static void playFlip3D(int d, float density, View driver, Runnable applyContent,
                                   View artTarget, View... textTargets) {
        final float txtOut = -d * 34f * density;
        final float txtIn = d * 54f * density;

        Runnable finishIn = () -> {
            if (applyContent != null) applyContent.run();
            if (artTarget != null) {
                artTarget.setRotationY(d * 86f);
                artTarget.setScaleX(0.86f);
                artTarget.setScaleY(0.86f);
                artTarget.setAlpha(0.15f);
                artTarget.animate()
                        .rotationY(0f)
                        .scaleX(1f)
                        .scaleY(1f)
                        .alpha(1f)
                        .setDuration(350L)
                        .setInterpolator(OVERSHOOT_SOFT)
                        .start();
            }
            animateTextsIn(textTargets, txtIn, 0f, 300L, 26L, DECEL);
        };

        if (artTarget != null && artTarget != driver) {
            artTarget.animate()
                    .rotationY(-d * 86f)
                    .scaleX(0.86f)
                    .scaleY(0.86f)
                    .alpha(0.08f)
                    .setDuration(175L)
                    .setInterpolator(ACCEL)
                    .start();
        }
        animateTextsOut(textTargets, driver, txtOut, 0f, 145L);

        if (driver == artTarget && artTarget != null) {
            artTarget.animate()
                    .rotationY(-d * 86f)
                    .scaleX(0.86f)
                    .scaleY(0.86f)
                    .alpha(0.08f)
                    .setDuration(175L)
                    .setInterpolator(ACCEL)
                    .withEndAction(finishIn)
                    .start();
        } else if (driver != null) {
            driver.animate()
                    .translationX(txtOut)
                    .alpha(0f)
                    .setDuration(150L)
                    .setInterpolator(ACCEL)
                    .withEndAction(finishIn)
                    .start();
        } else {
            finishIn.run();
        }
    }

    private static void playCarousel(int d, float density, View driver, Runnable applyContent,
                                     View artTarget, View... textTargets) {
        int artW = artTarget != null ? artTarget.getWidth() : 0;
        float travel = artW > 0
                ? Math.max(84f * density, Math.min(220f * density, artW * 0.92f))
                : 110f * density;
        final float artOut = -d * travel;
        final float artIn = d * travel;
        final float txtOut = -d * 48f * density;
        final float txtIn = d * 68f * density;

        Runnable finishIn = () -> {
            if (applyContent != null) applyContent.run();
            if (artTarget != null) {
                artTarget.setTranslationX(artIn);
                artTarget.setScaleX(1.06f);
                artTarget.setScaleY(1.06f);
                artTarget.setAlpha(0f);
                artTarget.animate()
                        .translationX(0f)
                        .scaleX(1f)
                        .scaleY(1f)
                        .alpha(1f)
                        .setDuration(360L)
                        .setInterpolator(OVERSHOOT_SOFT)
                        .start();
            }
            animateTextsIn(textTargets, txtIn, 0f, 320L, 28L, OVERSHOOT_SOFT);
        };

        if (artTarget != null && artTarget != driver) {
            artTarget.animate()
                    .translationX(artOut)
                    .scaleX(0.88f)
                    .scaleY(0.88f)
                    .alpha(0f)
                    .setDuration(175L)
                    .setInterpolator(ACCEL)
                    .start();
        }
        animateTextsOut(textTargets, driver, txtOut, 0f, 150L);

        if (driver == artTarget && artTarget != null) {
            artTarget.animate()
                    .translationX(artOut)
                    .scaleX(0.88f)
                    .scaleY(0.88f)
                    .alpha(0f)
                    .setDuration(175L)
                    .setInterpolator(ACCEL)
                    .withEndAction(finishIn)
                    .start();
        } else if (driver != null) {
            driver.animate()
                    .translationX(txtOut)
                    .alpha(0f)
                    .setDuration(155L)
                    .setInterpolator(ACCEL)
                    .withEndAction(finishIn)
                    .start();
        } else {
            finishIn.run();
        }
    }

    private static void playDeck(int d, float density, View driver, Runnable applyContent,
                                 View artTarget, View... textTargets) {
        final float artOutX = -d * 92f * density;
        final float artOutY = -14f * density;
        final float txtOut = -d * 28f * density;
        final float txtIn = d * 36f * density;
        final float txtInY = 12f * density;

        Runnable finishIn = () -> {
            if (applyContent != null) applyContent.run();
            if (artTarget != null) {
                artTarget.setTranslationX(0f);
                artTarget.setTranslationY(20f * density);
                artTarget.setRotation(d * 6f);
                artTarget.setScaleX(0.74f);
                artTarget.setScaleY(0.74f);
                artTarget.setAlpha(0f);
                artTarget.animate()
                        .translationY(0f)
                        .rotation(0f)
                        .scaleX(1f)
                        .scaleY(1f)
                        .alpha(1f)
                        .setDuration(380L)
                        .setInterpolator(OVERSHOOT_POP)
                        .start();
            }
            animateTextsIn(textTargets, txtIn, txtInY, 310L, 24L, OVERSHOOT_SOFT);
        };

        if (artTarget != null && artTarget != driver) {
            artTarget.animate()
                    .translationX(artOutX)
                    .translationY(artOutY)
                    .rotation(-d * 14f)
                    .scaleX(0.88f)
                    .scaleY(0.88f)
                    .alpha(0f)
                    .setDuration(185L)
                    .setInterpolator(ACCEL)
                    .start();
        }
        animateTextsOut(textTargets, driver, txtOut, -6f * density, 145L);

        if (driver == artTarget && artTarget != null) {
            artTarget.animate()
                    .translationX(artOutX)
                    .translationY(artOutY)
                    .rotation(-d * 14f)
                    .scaleX(0.88f)
                    .scaleY(0.88f)
                    .alpha(0f)
                    .setDuration(185L)
                    .setInterpolator(ACCEL)
                    .withEndAction(finishIn)
                    .start();
        } else if (driver != null) {
            driver.animate()
                    .translationX(txtOut)
                    .translationY(-6f * density)
                    .alpha(0f)
                    .setDuration(150L)
                    .setInterpolator(ACCEL)
                    .withEndAction(finishIn)
                    .start();
        } else {
            finishIn.run();
        }
    }

    private static void animateTextsOut(View[] textTargets, View driver, float outX, float outY, long durMs) {
        if (textTargets == null) return;
        for (View v : textTargets) {
            if (v == null || v == driver) continue;
            v.animate()
                    .translationX(outX)
                    .translationY(outY)
                    .alpha(0f)
                    .setDuration(durMs)
                    .setInterpolator(ACCEL)
                    .start();
        }
    }

    private static void animateTextsIn(View[] textTargets, float inX, float inY, long durMs, long staggerMs,
                                       android.animation.TimeInterpolator interp) {
        if (textTargets == null) return;
        for (int i = 0; i < textTargets.length; i++) {
            View v = textTargets[i];
            if (v == null) continue;
            v.setTranslationX(inX);
            v.setTranslationY(inY);
            v.setAlpha(0f);
            v.animate()
                    .translationX(0f)
                    .translationY(0f)
                    .alpha(1f)
                    .setStartDelay(i * staggerMs)
                    .setDuration(durMs)
                    .setInterpolator(interp)
                    .start();
        }
    }

    private static void reset(View v) {
        if (v == null) return;
        v.animate().cancel();
        v.setTranslationX(0f);
        v.setTranslationY(0f);
        v.setScaleX(1f);
        v.setScaleY(1f);
        v.setRotation(0f);
        v.setRotationY(0f);
        v.setAlpha(1f);
    }

    private static boolean isVis(View v) {
        return v != null && v.isShown();
    }

    private static View firstVisible(View[] arr) {
        if (arr == null) return null;
        for (View v : arr) {
            if (isVis(v)) return v;
        }
        return null;
    }

    private static float firstDensity(View[] arr) {
        if (arr != null) {
            for (View v : arr) {
                if (v != null) return v.getResources().getDisplayMetrics().density;
            }
        }
        return 1.5f;
    }
}
