package com.btbridge.headunit;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.View;

/**
 * Crisp custom Canvas line icons matching the Hyundai/Kia ccNC Nearby POI category grid,
 * plus directional bearing arrow view for Search Results rows.
 */
public final class CcncSearchIcons {
    public static final int POI_GAS = 0;
    public static final int POI_GOURMET = 1;
    public static final int POI_RESTAURANT = 2;
    public static final int POI_PARKING = 3;
    public static final int POI_CAFE = 4;
    public static final int POI_CONV = 5;
    public static final int POI_REPAIR = 6;
    public static final int POI_FASTFOOD = 7;
    public static final int POI_MART = 8;
    public static final int POI_SCENIC = 9;
    public static final int POI_CARWASH = 10;
    public static final int POI_BANK = 11;

    private CcncSearchIcons() {}

    public static final class CategoryIconView extends View {
        private final int mType;
        private final Paint mStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint mFill = new Paint(Paint.ANTI_ALIAS_FLAG);

        public CategoryIconView(Context ctx, int type, int color) {
            super(ctx);
            mType = type;
            mStroke.setStyle(Paint.Style.STROKE);
            mStroke.setColor(color);
            mStroke.setStrokeCap(Paint.Cap.ROUND);
            mStroke.setStrokeJoin(Paint.Join.ROUND);
            mFill.setStyle(Paint.Style.FILL);
            mFill.setColor(color);
            mFill.setTextAlign(Paint.Align.CENTER);
            mFill.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        }

        @Override
        protected void onDraw(Canvas c) {
            super.onDraw(c);
            float w = getWidth(), h = getHeight();
            float s = Math.min(w, h);
            float sw = Math.max(1.8f, s * 0.055f);
            mStroke.setStrokeWidth(sw);
            float cx = w * 0.5f, cy = h * 0.5f;

            switch (mType) {
                case POI_GAS: {
                    c.drawRoundRect(new RectF(cx - s * 0.28f, cy - s * 0.36f, cx + s * 0.14f, cy + s * 0.36f), s * 0.06f, s * 0.06f, mStroke);
                    c.drawRect(cx - s * 0.21f, cy - s * 0.26f, cx + s * 0.07f, cy - s * 0.05f, mStroke);
                    c.drawLine(cx - s * 0.34f, cy + s * 0.36f, cx + s * 0.20f, cy + s * 0.36f, mStroke);
                    Path hose = new Path();
                    hose.moveTo(cx + s * 0.14f, cy - s * 0.12f);
                    hose.lineTo(cx + s * 0.26f, cy - s * 0.12f);
                    hose.lineTo(cx + s * 0.26f, cy + s * 0.18f);
                    hose.lineTo(cx + s * 0.32f, cy + s * 0.24f);
                    c.drawPath(hose, mStroke);
                    c.drawLine(cx + s * 0.22f, cy - s * 0.30f, cx + s * 0.33f, cy - s * 0.18f, mStroke);
                    break;
                }
                case POI_GOURMET: {
                    // Spoon + fork + 3 small stars
                    c.drawOval(new RectF(cx - s * 0.24f, cy - s * 0.34f, cx - s * 0.06f, cy - s * 0.08f), mStroke);
                    c.drawLine(cx - s * 0.15f, cy - s * 0.08f, cx - s * 0.15f, cy + s * 0.16f, mStroke);
                    c.drawLine(cx + s * 0.15f, cy - s * 0.34f, cx + s * 0.15f, cy + s * 0.16f, mStroke);
                    c.drawLine(cx + s * 0.08f, cy - s * 0.34f, cx + s * 0.08f, cy - s * 0.14f, mStroke);
                    c.drawLine(cx + s * 0.22f, cy - s * 0.34f, cx + s * 0.22f, cy - s * 0.14f, mStroke);
                    c.drawLine(cx + s * 0.08f, cy - s * 0.14f, cx + s * 0.22f, cy - s * 0.14f, mStroke);
                    drawMiniStar(c, cx - s * 0.22f, cy + s * 0.30f, s * 0.085f);
                    drawMiniStar(c, cx, cy + s * 0.32f, s * 0.095f);
                    drawMiniStar(c, cx + s * 0.22f, cy + s * 0.30f, s * 0.085f);
                    break;
                }
                case POI_RESTAURANT: {
                    c.drawOval(new RectF(cx - s * 0.24f, cy - s * 0.36f, cx - s * 0.04f, cy - s * 0.04f), mStroke);
                    c.drawLine(cx - s * 0.14f, cy - s * 0.04f, cx - s * 0.14f, cy + s * 0.36f, mStroke);
                    c.drawLine(cx + s * 0.14f, cy - s * 0.36f, cx + s * 0.14f, cy + s * 0.36f, mStroke);
                    c.drawLine(cx + s * 0.06f, cy - s * 0.36f, cx + s * 0.06f, cy - s * 0.10f, mStroke);
                    c.drawLine(cx + s * 0.22f, cy - s * 0.36f, cx + s * 0.22f, cy - s * 0.10f, mStroke);
                    c.drawLine(cx + s * 0.06f, cy - s * 0.10f, cx + s * 0.22f, cy - s * 0.10f, mStroke);
                    break;
                }
                case POI_PARKING: {
                    c.drawRoundRect(new RectF(cx - s * 0.34f, cy - s * 0.34f, cx + s * 0.34f, cy + s * 0.34f), s * 0.08f, s * 0.08f, mStroke);
                    mFill.setTextSize(s * 0.48f);
                    Paint.FontMetrics fm = mFill.getFontMetrics();
                    c.drawText("P", cx, cy - (fm.ascent + fm.descent) * 0.5f, mFill);
                    break;
                }
                case POI_CAFE: {
                    Path cup = new Path();
                    cup.moveTo(cx - s * 0.30f, cy - s * 0.22f);
                    cup.lineTo(cx + s * 0.18f, cy - s * 0.22f);
                    cup.lineTo(cx + s * 0.14f, cy + s * 0.18f);
                    cup.quadTo(cx - s * 0.06f, cy + s * 0.30f, cx - s * 0.26f, cy + s * 0.18f);
                    cup.close();
                    c.drawPath(cup, mStroke);
                    c.drawArc(new RectF(cx + s * 0.12f, cy - s * 0.14f, cx + s * 0.34f, cy + s * 0.10f), -90, 180, false, mStroke);
                    c.drawLine(cx - s * 0.34f, cy + s * 0.32f, cx + s * 0.24f, cy + s * 0.32f, mStroke);
                    break;
                }
                case POI_CONV: {
                    // Store roof + box + "24"
                    c.drawRect(cx - s * 0.34f, cy - s * 0.28f, cx + s * 0.34f, cy - s * 0.12f, mStroke);
                    c.drawRect(cx - s * 0.30f, cy - s * 0.12f, cx + s * 0.30f, cy + s * 0.30f, mStroke);
                    c.drawLine(cx - s * 0.14f, cy - s * 0.28f, cx - s * 0.18f, cy - s * 0.12f, mStroke);
                    c.drawLine(cx, cy - s * 0.28f, cx, cy - s * 0.12f, mStroke);
                    c.drawLine(cx + s * 0.14f, cy - s * 0.28f, cx + s * 0.18f, cy - s * 0.12f, mStroke);
                    mFill.setTextSize(s * 0.22f);
                    c.drawText("24", cx, cy + s * 0.16f, mFill);
                    break;
                }
                case POI_REPAIR: {
                    // Front car silhouette + horizontal wrench underneath (matching D-map_search_category.png)
                    Path car = new Path();
                    car.moveTo(cx - s * 0.30f, cy + s * 0.14f);
                    car.lineTo(cx - s * 0.25f, cy - s * 0.04f);
                    car.lineTo(cx - s * 0.14f, cy - s * 0.24f);
                    car.lineTo(cx + s * 0.14f, cy - s * 0.24f);
                    car.lineTo(cx + s * 0.25f, cy - s * 0.04f);
                    car.lineTo(cx + s * 0.30f, cy + s * 0.14f);
                    car.close();
                    c.drawPath(car, mStroke);
                    c.drawLine(cx - s * 0.21f, cy - s * 0.03f, cx + s * 0.21f, cy - s * 0.03f, mStroke);
                    c.drawLine(cx - s * 0.23f, cy + s * 0.14f, cx - s * 0.23f, cy + s * 0.20f, mStroke);
                    c.drawLine(cx + s * 0.23f, cy + s * 0.14f, cx + s * 0.23f, cy + s * 0.20f, mStroke);
                    // Wrench bar underneath
                    c.drawLine(cx - s * 0.22f, cy + s * 0.31f, cx + s * 0.22f, cy + s * 0.31f, mStroke);
                    c.drawArc(new RectF(cx - s * 0.36f, cy + s * 0.22f, cx - s * 0.20f, cy + s * 0.40f), 45, 270, false, mStroke);
                    c.drawArc(new RectF(cx + s * 0.20f, cy + s * 0.22f, cx + s * 0.36f, cy + s * 0.40f), -135, 270, false, mStroke);
                    break;
                }
                case POI_FASTFOOD: {
                    // Drink cup + straw + burger
                    c.drawLine(cx + s * 0.16f, cy - s * 0.34f, cx + s * 0.12f, cy - s * 0.16f, mStroke);
                    Path dc = new Path();
                    dc.moveTo(cx + s * 0.02f, cy - s * 0.16f);
                    dc.lineTo(cx + s * 0.28f, cy - s * 0.16f);
                    dc.lineTo(cx + s * 0.23f, cy + s * 0.30f);
                    dc.lineTo(cx + s * 0.07f, cy + s * 0.30f);
                    dc.close();
                    c.drawPath(dc, mStroke);
                    c.drawArc(new RectF(cx - s * 0.34f, cy - s * 0.04f, cx - s * 0.02f, cy + s * 0.20f), 180, 180, true, mStroke);
                    c.drawLine(cx - s * 0.36f, cy + s * 0.16f, cx, cy + s * 0.16f, mStroke);
                    c.drawRoundRect(new RectF(cx - s * 0.34f, cy + s * 0.22f, cx - s * 0.02f, cy + s * 0.30f), s * 0.04f, s * 0.04f, mStroke);
                    break;
                }
                case POI_MART: {
                    // Shopping basket
                    Path b = new Path();
                    b.moveTo(cx - s * 0.36f, cy - s * 0.06f);
                    b.lineTo(cx + s * 0.36f, cy - s * 0.06f);
                    b.lineTo(cx + s * 0.26f, cy + s * 0.30f);
                    b.lineTo(cx - s * 0.26f, cy + s * 0.30f);
                    b.close();
                    c.drawPath(b, mStroke);
                    c.drawLine(cx - s * 0.22f, cy - s * 0.06f, cx - s * 0.08f, cy - s * 0.30f, mStroke);
                    c.drawLine(cx + s * 0.22f, cy - s * 0.06f, cx + s * 0.08f, cy - s * 0.30f, mStroke);
                    c.drawLine(cx - s * 0.10f, cy + s * 0.04f, cx - s * 0.10f, cy + s * 0.20f, mStroke);
                    c.drawLine(cx, cy + s * 0.04f, cx, cy + s * 0.20f, mStroke);
                    c.drawLine(cx + s * 0.10f, cy + s * 0.04f, cx + s * 0.10f, cy + s * 0.20f, mStroke);
                    break;
                }
                case POI_SCENIC: {
                    // Winding S-road + two slender trees matching ccNC reference
                    Path rL = new Path();
                    rL.moveTo(cx - s * 0.24f, cy + s * 0.34f);
                    rL.cubicTo(cx + s * 0.08f, cy + s * 0.16f, cx - s * 0.10f, cy - s * 0.04f, cx + s * 0.02f, cy - s * 0.26f);
                    c.drawPath(rL, mStroke);
                    Path rR = new Path();
                    rR.moveTo(cx + s * 0.06f, cy + s * 0.34f);
                    rR.cubicTo(cx + s * 0.22f, cy + s * 0.12f, cx + s * 0.02f, cy - s * 0.04f, cx + s * 0.08f, cy - s * 0.26f);
                    c.drawPath(rR, mStroke);
                    c.drawOval(new RectF(cx - s * 0.35f, cy - s * 0.22f, cx - s * 0.16f, cy + s * 0.03f), mStroke);
                    c.drawLine(cx - s * 0.255f, cy + s * 0.03f, cx - s * 0.255f, cy + s * 0.20f, mStroke);
                    c.drawOval(new RectF(cx + s * 0.17f, cy - s * 0.28f, cx + s * 0.35f, cy - s * 0.05f), mStroke);
                    c.drawLine(cx + s * 0.26f, cy - s * 0.05f, cx + s * 0.26f, cy + s * 0.16f, mStroke);
                    break;
                }
                case POI_CARWASH: {
                    // Front car silhouette with wheels + roof water spray droplets matching ccNC reference
                    Path car = new Path();
                    car.moveTo(cx - s * 0.28f, cy + s * 0.22f);
                    car.lineTo(cx - s * 0.24f, cy + s * 0.06f);
                    car.lineTo(cx - s * 0.14f, cy - s * 0.08f);
                    car.lineTo(cx + s * 0.14f, cy - s * 0.08f);
                    car.lineTo(cx + s * 0.24f, cy + s * 0.06f);
                    car.lineTo(cx + s * 0.28f, cy + s * 0.22f);
                    car.close();
                    c.drawPath(car, mStroke);
                    c.drawLine(cx - s * 0.19f, cy + s * 0.07f, cx + s * 0.19f, cy + s * 0.07f, mStroke);
                    c.drawLine(cx - s * 0.21f, cy + s * 0.22f, cx - s * 0.21f, cy + s * 0.31f, mStroke);
                    c.drawLine(cx + s * 0.21f, cy + s * 0.22f, cx + s * 0.21f, cy + s * 0.31f, mStroke);
                    // Water spray jets
                    c.drawLine(cx - s * 0.20f, cy - s * 0.28f, cx - s * 0.12f, cy - s * 0.16f, mStroke);
                    c.drawLine(cx - s * 0.08f, cy - s * 0.34f, cx - s * 0.04f, cy - s * 0.18f, mStroke);
                    c.drawLine(cx + s * 0.08f, cy - s * 0.34f, cx + s * 0.04f, cy - s * 0.18f, mStroke);
                    c.drawLine(cx + s * 0.20f, cy - s * 0.28f, cx + s * 0.12f, cy - s * 0.16f, mStroke);
                    c.drawLine(cx - s * 0.33f, cy - s * 0.14f, cx - s * 0.24f, cy - s * 0.08f, mStroke);
                    c.drawLine(cx + s * 0.33f, cy - s * 0.14f, cx + s * 0.24f, cy - s * 0.08f, mStroke);
                    break;
                }
                case POI_BANK: {
                    Path roof = new Path();
                    roof.moveTo(cx - s * 0.36f, cy - s * 0.10f);
                    roof.lineTo(cx, cy - s * 0.34f);
                    roof.lineTo(cx + s * 0.36f, cy - s * 0.10f);
                    roof.close();
                    c.drawPath(roof, mStroke);
                    c.drawLine(cx - s * 0.26f, cy - s * 0.10f, cx - s * 0.26f, cy + s * 0.20f, mStroke);
                    c.drawLine(cx - s * 0.09f, cy - s * 0.10f, cx - s * 0.09f, cy + s * 0.20f, mStroke);
                    c.drawLine(cx + s * 0.09f, cy - s * 0.10f, cx + s * 0.09f, cy + s * 0.20f, mStroke);
                    c.drawLine(cx + s * 0.26f, cy - s * 0.10f, cx + s * 0.26f, cy + s * 0.20f, mStroke);
                    c.drawLine(cx - s * 0.36f, cy + s * 0.22f, cx + s * 0.36f, cy + s * 0.22f, mStroke);
                    c.drawLine(cx - s * 0.38f, cy + s * 0.32f, cx + s * 0.38f, cy + s * 0.32f, mStroke);
                    break;
                }
            }
        }

        private void drawMiniStar(Canvas c, float cx, float cy, float r) {
            Path p = new Path();
            for (int i = 0; i < 10; i++) {
                double ang = -Math.PI / 2 + i * Math.PI / 5;
                float rr = (i % 2 == 0) ? r : r * 0.45f;
                float x = cx + (float) (Math.cos(ang) * rr);
                float y = cy + (float) (Math.sin(ang) * rr);
                if (i == 0) p.moveTo(x, y);
                else p.lineTo(x, y);
            }
            p.close();
            c.drawPath(p, mStroke);
        }
    }

    /** Crisp bearing arrow pointing relative to North/heading (degrees clockwise from UP). */
    public static final class BearingArrowView extends View {
        private float mDeg = 0f;
        private int mColor = 0xFF40A4BC;
        private final Paint mPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

        public BearingArrowView(Context ctx) {
            super(ctx);
            mPaint.setStyle(Paint.Style.STROKE);
            mPaint.setStrokeCap(Paint.Cap.ROUND);
            mPaint.setStrokeJoin(Paint.Join.ROUND);
        }

        public void setArrow(float degrees, int color) {
            if (mDeg == degrees && mColor == color) return;
            mDeg = degrees;
            mColor = color;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            super.onDraw(c);
            float w = getWidth(), h = getHeight();
            float s = Math.min(w, h);
            float cx = w * 0.5f, cy = h * 0.5f;
            mPaint.setColor(mColor);
            mPaint.setStrokeWidth(Math.max(2f, s * 0.14f));
            c.save();
            c.rotate(mDeg, cx, cy);
            c.drawLine(cx, cy + s * 0.34f, cx, cy - s * 0.30f, mPaint);
            c.drawLine(cx - s * 0.24f, cy - s * 0.08f, cx, cy - s * 0.32f, mPaint);
            c.drawLine(cx + s * 0.24f, cy - s * 0.08f, cx, cy - s * 0.32f, mPaint);
            c.restore();
        }
    }
}
