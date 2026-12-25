package com.homeinventory.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.View;

/** Dimmed scanner mask with corner brackets and an animated scan line. */
public class ScannerOverlayView extends View {
    private final Paint scrimPaint = new Paint();
    private final Paint bracketPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF frame = new RectF();
    private final float density;

    public ScannerOverlayView(Context context) {
        this(context, null);
    }

    public ScannerOverlayView(Context context, AttributeSet attrs) {
        super(context, attrs);
        density = context.getResources().getDisplayMetrics().density;
        scrimPaint.setColor(Color.parseColor("#A6000000"));
        scrimPaint.setStyle(Paint.Style.FILL);

        bracketPaint.setColor(Color.WHITE);
        bracketPaint.setStyle(Paint.Style.STROKE);
        bracketPaint.setStrokeWidth(dp(4f));
        bracketPaint.setStrokeCap(Paint.Cap.ROUND);
        bracketPaint.setStrokeJoin(Paint.Join.ROUND);

        linePaint.setColor(Color.parseColor("#CC7BE0B0"));
        linePaint.setStyle(Paint.Style.STROKE);
        linePaint.setStrokeWidth(dp(2.2f));
        linePaint.setStrokeCap(Paint.Cap.ROUND);

        glowPaint.setColor(Color.parseColor("#557BE0B0"));
        glowPaint.setStyle(Paint.Style.STROKE);
        glowPaint.setStrokeWidth(dp(9f));
        glowPaint.setStrokeCap(Paint.Cap.ROUND);
    }

    private float dp(float value) {
        return value * density;
    }

    private void updateFrame() {
        int width = getWidth();
        int height = getHeight();
        if (width <= 0 || height <= 0) {
            frame.setEmpty();
            return;
        }
        float size = Math.min(width * 0.74f, height * 0.42f);
        float centerX = width / 2f;
        float centerY = height * 0.44f;
        frame.set(centerX - size / 2f, centerY - size / 2f, centerX + size / 2f, centerY + size / 2f);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        updateFrame();
        if (frame.isEmpty()) return;

        int width = getWidth();
        int height = getHeight();
        // Dim everything outside the scan window.
        canvas.drawRect(0, 0, width, frame.top, scrimPaint);
        canvas.drawRect(0, frame.bottom, width, height, scrimPaint);
        canvas.drawRect(0, frame.top, frame.left, frame.bottom, scrimPaint);
        canvas.drawRect(frame.right, frame.top, width, frame.bottom, scrimPaint);

        // Corner brackets.
        float length = Math.min(frame.width() * 0.17f, dp(30f));
        float inset = bracketPaint.getStrokeWidth() / 2f;
        float left = frame.left + inset;
        float right = frame.right - inset;
        float top = frame.top + inset;
        float bottom = frame.bottom - inset;

        canvas.drawLine(left, top, left + length, top, bracketPaint);
        canvas.drawLine(left, top, left, top + length, bracketPaint);
        canvas.drawLine(right, top, right - length, top, bracketPaint);
        canvas.drawLine(right, top, right, top + length, bracketPaint);
        canvas.drawLine(left, bottom, left + length, bottom, bracketPaint);
        canvas.drawLine(left, bottom, left, bottom - length, bracketPaint);
        canvas.drawLine(right, bottom, right - length, bottom, bracketPaint);
        canvas.drawLine(right, bottom, right, bottom - length, bracketPaint);

        // Animated line sweeping up and down inside the window.
        float pad = dp(10f);
        float travel = Math.max(0f, frame.height() - pad * 2f);
        float phase = (SystemClock.uptimeMillis() % 2400L) / 2400f;
        float t = phase < 0.5f ? phase * 2f : (1f - phase) * 2f;
        float y = frame.top + pad + travel * t;
        float lineLeft = frame.left + dp(12f);
        float lineRight = frame.right - dp(12f);
        canvas.drawLine(lineLeft, y, lineRight, y, glowPaint);
        canvas.drawLine(lineLeft, y, lineRight, y, linePaint);

        if (isAttachedToWindow() && isShown()) {
            postInvalidateOnAnimation();
        }
    }

    @Override
    protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        if (visibility == VISIBLE) invalidate();
    }
}
