package com.otbm.music;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;

/**
 * Barra de tiempo con dos controles deslizables (Inicio y Fin) para marcar fragmentos (v5.2).
 */
public class RangeSeekBar extends View {

    public interface OnRangeChangeListener {
        void onRangeChanging(long startMs, long endMs, boolean draggingStart);
        void onRangeChanged(long startMs, long endMs, boolean draggedStart);
    }

    private long maxMs = 60_000L;
    private long startMs = 0L;
    private long endMs = 60_000L;
    private int activeThumb = 0; // 0=none, 1=start, 2=end
    private OnRangeChangeListener listener;

    private int colorTrack = Color.parseColor("#3C4043");
    private int colorSelected = Color.parseColor("#1A73E8");
    private int colorThumb = Color.parseColor("#FFFFFF");
    private int colorBorder = Color.parseColor("#1A73E8");

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();

    public RangeSeekBar(Context ctx) {
        super(ctx);
        setMinimumHeight(dp(44));
    }

    public void setColors(int track, int selected, int thumb) {
        this.colorTrack = track;
        this.colorSelected = selected;
        this.colorBorder = selected;
        this.colorThumb = thumb;
        invalidate();
    }

    public void setOnRangeChangeListener(OnRangeChangeListener l) {
        this.listener = l;
    }

    public void setDurationAndRange(long maxMs, long startMs, long endMs) {
        this.maxMs = Math.max(1000L, maxMs);
        this.startMs = Math.max(0L, Math.min(this.maxMs - 500L, startMs));
        this.endMs = Math.max(this.startMs + 500L, Math.min(this.maxMs, endMs));
        invalidate();
    }

    public long getStartMs() { return startMs; }
    public long getEndMs() { return endMs; }

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private float getPadX() { return dp(14); }

    private float msToX(long ms) {
        float w = Math.max(1f, getWidth() - 2f * getPadX());
        return getPadX() + w * (ms / (float) Math.max(1L, maxMs));
    }

    private long xToMs(float x) {
        float w = Math.max(1f, getWidth() - 2f * getPadX());
        float frac = Math.max(0f, Math.min(1f, (x - getPadX()) / w));
        return Math.round(frac * maxMs);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float cy = getHeight() / 2f;
        float trackH = dp(6);
        float pad = getPadX();
        float xStart = msToX(startMs);
        float xEnd = msToX(endMs);

        // Pista base
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(colorTrack);
        rect.set(pad, cy - trackH / 2f, getWidth() - pad, cy + trackH / 2f);
        canvas.drawRoundRect(rect, trackH / 2f, trackH / 2f, paint);

        // Tramo seleccionado
        paint.setColor(colorSelected);
        rect.set(xStart, cy - trackH / 2f, xEnd, cy + trackH / 2f);
        canvas.drawRoundRect(rect, trackH / 2f, trackH / 2f, paint);

        // Controles circulares
        float r = dp(activeThumb == 1 ? 12 : 10);
        drawThumb(canvas, xStart, cy, r);
        float r2 = dp(activeThumb == 2 ? 12 : 10);
        drawThumb(canvas, xEnd, cy, r2);
    }

    private void drawThumb(Canvas canvas, float cx, float cy, float r) {
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(colorThumb);
        canvas.drawCircle(cx, cy, r, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(2.5f));
        paint.setColor(colorBorder);
        canvas.drawCircle(cx, cy, r, paint);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        float x = event.getX();
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                getParent().requestDisallowInterceptTouchEvent(true);
                float ds = Math.abs(x - msToX(startMs));
                float de = Math.abs(x - msToX(endMs));
                activeThumb = (ds <= de) ? 1 : 2;
                updateFromX(x, true);
                return true;
            case MotionEvent.ACTION_MOVE:
                if (activeThumb != 0) updateFromX(x, true);
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (activeThumb != 0) {
                    boolean wasStart = (activeThumb == 1);
                    updateFromX(x, false);
                    activeThumb = 0;
                    invalidate();
                    if (listener != null) listener.onRangeChanged(startMs, endMs, wasStart);
                }
                return true;
        }
        return super.onTouchEvent(event);
    }

    private void updateFromX(float x, boolean notifyChanging) {
        long ms = xToMs(x);
        if (activeThumb == 1) {
            startMs = Math.max(0L, Math.min(endMs - 500L, ms));
        } else if (activeThumb == 2) {
            endMs = Math.max(startMs + 500L, Math.min(maxMs, ms));
        }
        invalidate();
        if (notifyChanging && listener != null) {
            listener.onRangeChanging(startMs, endMs, activeThumb == 1);
        }
    }
}
