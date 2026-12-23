package com.otbm.music;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

/**
 * Pequeñas barras animadas tipo ecualizador para distinguir al instante
 * qué canción (o carpeta) está sonando en ese momento.
 */
public class LiveBarsView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private boolean playing = false;
    private int barColor = 0xFFFFFFFF;
    private float phase = 0f;

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            if (!playing) return;
            phase += 0.28f;
            invalidate();
            postDelayed(this, 60);
        }
    };

    public LiveBarsView(Context context) {
        super(context);
    }

    public void setBarColor(int color) {
        this.barColor = color;
        invalidate();
    }

    public void setPlaying(boolean isPlaying) {
        if (this.playing == isPlaying) return;
        this.playing = isPlaying;
        removeCallbacks(ticker);
        if (isPlaying && isAttachedToWindow()) {
            post(ticker);
        }
        invalidate();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (playing) {
            removeCallbacks(ticker);
            post(ticker);
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        removeCallbacks(ticker);
        super.onDetachedFromWindow();
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) return;

        paint.setColor(barColor);
        float barW = Math.max(dp(3), w * 0.20f);
        float gap = (w - barW * 3f) / 4f;
        float maxH = h * 0.78f;
        float minH = h * 0.22f;
        float bottom = h * 0.88f;
        float radius = barW / 2f;

        float[] heights;
        if (playing) {
            heights = new float[]{
                    minH + (maxH - minH) * (0.5f + 0.5f * (float) Math.sin(phase)),
                    minH + (maxH - minH) * (0.5f + 0.5f * (float) Math.sin(phase + 2.1f)),
                    minH + (maxH - minH) * (0.5f + 0.5f * (float) Math.sin(phase + 4.2f))
            };
        } else {
            heights = new float[]{
                    maxH * 0.42f,
                    maxH * 0.72f,
                    maxH * 0.52f
            };
        }

        for (int i = 0; i < 3; i++) {
            float left = gap + i * (barW + gap);
            float top = bottom - heights[i];
            rect.set(left, top, left + barW, bottom);
            canvas.drawRoundRect(rect, radius, radius, paint);
        }
    }
}
