package com.btbridge.headunit;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

/**
 * Minimal angled wireframe smartphone illustration matching Hyundai/Kia ccNC
 * Device Connection & Phone screens.
 */
public class CcncPhoneIllustrationView extends View {
    private final Paint mStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mHighlight = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF mRect = new RectF();

    public CcncPhoneIllustrationView(Context context) {
        super(context);
        mStroke.setStyle(Paint.Style.STROKE);
        mStroke.setColor(0x88DCE6EE);
        mHighlight.setStyle(Paint.Style.STROKE);
        mHighlight.setColor(0xFF8FC5CF);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) return;
        float d = getResources().getDisplayMetrics().density;

        mStroke.setStrokeWidth(1.5f * d);
        mHighlight.setStrokeWidth(1.3f * d);

        float pw = Math.min(w * 0.48f, h * 0.42f);
        float ph = pw * 1.9f;
        float cx = w * 0.5f;
        float cy = h * 0.48f;

        canvas.save();
        canvas.rotate(14f, cx, cy);

        // Outer subtle side bevel (3D depth illusion)
        mRect.set(cx - pw / 2f + 4f * d, cy - ph / 2f + 2f * d, cx + pw / 2f + 4f * d, cy + ph / 2f + 2f * d);
        canvas.drawRoundRect(mRect, 14f * d, 14f * d, mHighlight);

        // Main phone frame
        mRect.set(cx - pw / 2f, cy - ph / 2f, cx + pw / 2f, cy + ph / 2f);
        canvas.drawRoundRect(mRect, 14f * d, 14f * d, mStroke);

        // Speaker notch line
        canvas.drawLine(cx - pw * 0.16f, cy - ph * 0.42f, cx + pw * 0.16f, cy - ph * 0.42f, mStroke);

        // Bottom gesture pill
        canvas.drawLine(cx - pw * 0.18f, cy + ph * 0.43f, cx + pw * 0.18f, cy + ph * 0.43f, mHighlight);

        canvas.restore();
    }
}
