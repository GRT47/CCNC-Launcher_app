package com.btbridge.headunit;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.View;

/**
 * Abstract Hyundai/Kia ccNC default album art placeholder:
 * slate-blue bottom-left to dusty-rose top-right gradient with delicate cream hairline curves.
 */
public class CcncMediaPlaceholderView extends View {
    private final Paint mBg = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mLine = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mLineSoft = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path mClip = new Path();
    private final RectF mRect = new RectF();
    private float mRadiusPx;

    public CcncMediaPlaceholderView(Context ctx, float radiusPx) {
        super(ctx);
        mRadiusPx = radiusPx;
        mLine.setStyle(Paint.Style.STROKE);
        mLine.setColor(0x99EAD7C4);
        mLine.setStrokeCap(Paint.Cap.ROUND);
        mLineSoft.setStyle(Paint.Style.STROKE);
        mLineSoft.setColor(0x40F2E8DF);
        mLineSoft.setStrokeCap(Paint.Cap.ROUND);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w <= 0 || h <= 0) return;
        mRect.set(0, 0, w, h);
        mClip.reset();
        mClip.addRoundRect(mRect, mRadiusPx, mRadiusPx, Path.Direction.CW);
        mBg.setShader(new LinearGradient(
                0, h, w, 0,
                new int[]{0xFF6B7787, 0xFF838995, 0xFFB08E98},
                new float[]{0f, 0.52f, 1f},
                Shader.TileMode.CLAMP));
    }

    @Override
    protected void onDraw(Canvas c) {
        super.onDraw(c);
        float w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        c.save();
        c.clipPath(mClip);
        c.drawRect(mRect, mBg);

        mLine.setStrokeWidth(Math.max(1.5f, w * 0.008f));
        mLineSoft.setStrokeWidth(Math.max(1f, w * 0.005f));

        // Delicate overlapping geometric circles/arcs
        c.drawCircle(w * 0.30f, h * 0.30f, w * 0.42f, mLineSoft);
        c.drawCircle(w * 0.62f, h * 0.72f, w * 0.34f, mLineSoft);
        c.drawCircle(w * 0.76f, h * 0.24f, w * 0.22f, mLineSoft);

        // Diagonal cream-gold lines
        c.drawLine(w * 0.08f, h * 0.26f, w * 0.34f, 0, mLine);
        c.drawLine(w * 0.62f, h * 0.34f, w * 0.90f, h * 0.05f, mLine);
        c.drawLine(w * 0.72f, h * 0.72f, w * 0.94f, h * 0.48f, mLine);

        // Stylized musical clef / vertical stem + loops matching reference (8)
        c.drawLine(w * 0.45f, 0, w * 0.45f, h * 0.90f, mLine);
        c.drawArc(new RectF(w * 0.45f, h * 0.10f, w * 0.69f, h * 0.44f), -90, 180, false, mLine);
        c.drawArc(new RectF(w * 0.20f, h * 0.48f, w * 0.45f, h * 0.80f), 0, 200, false, mLine);
        c.drawArc(new RectF(w * 0.29f, h * 0.74f, w * 0.45f, h * 0.94f), 0, 180, false, mLine);

        c.restore();
    }
}
