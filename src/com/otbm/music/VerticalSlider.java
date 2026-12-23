package com.otbm.music;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;

/**
 * Barra vertical táctil para el ecualizador gráfico.
 * Crece hacia arriba (+) o hacia abajo (-) desde la línea central de 0 dB.
 */
public class VerticalSlider extends View {
    public interface OnValueChangeListener {
        void onChanged(int value, boolean fromUser);
    }

    private int minValue = -1500;
    private int maxValue = 1500;
    private int value = 0;
    private boolean enabledUi = true;

    private int trackColor = 0xFFDADCE0;
    private int activeColor = 0xFF1A73E8;
    private int zeroLineColor = 0xFF9AA0A6;
    private int thumbColor = 0xFF1A73E8;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private OnValueChangeListener listener;

    public VerticalSlider(Context context) {
        super(context);
        setClickable(true);
    }

    public void setRange(int min, int max) {
        this.minValue = min;
        this.maxValue = Math.max(min + 1, max);
        invalidate();
    }

    public void setValue(int val, boolean notify) {
        int clamped = Math.max(minValue, Math.min(maxValue, val));
        if (clamped != this.value) {
            this.value = clamped;
            invalidate();
            if (notify && listener != null) {
                listener.onChanged(this.value, false);
            }
        } else {
            invalidate();
        }
    }

    public int getValue() {
        return value;
    }

    public void setColors(int trackColor, int activeColor, int zeroLineColor, int thumbColor) {
        this.trackColor = trackColor;
        this.activeColor = activeColor;
        this.zeroLineColor = zeroLineColor;
        this.thumbColor = thumbColor;
        invalidate();
    }

    public void setUiEnabled(boolean enabled) {
        this.enabledUi = enabled;
        setAlpha(enabled ? 1.0f : 0.45f);
        invalidate();
    }

    public void setOnValueChangeListener(OnValueChangeListener l) {
        this.listener = l;
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        float padV = dp(16);
        float trackW = dp(6);
        float cx = w / 2f;
        float top = padV;
        float bottom = h - padV;
        float usableH = Math.max(1f, bottom - top);

        // Pista completa
        paint.setColor(trackColor);
        rect.set(cx - trackW / 2f, top, cx + trackW / 2f, bottom);
        canvas.drawRoundRect(rect, trackW / 2f, trackW / 2f, paint);

        // Posición del centro (0 dB) y del valor actual
        float zeroFrac = (0f - minValue) / (maxValue - minValue);
        zeroFrac = Math.max(0f, Math.min(1f, zeroFrac));
        float zeroY = bottom - zeroFrac * usableH;

        float valFrac = (float) (value - minValue) / (maxValue - minValue);
        valFrac = Math.max(0f, Math.min(1f, valFrac));
        float valY = bottom - valFrac * usableH;

        // Línea horizontal sutil de 0 dB
        paint.setColor(zeroLineColor);
        float tickHalf = dp(11);
        paint.setStrokeWidth(dp(1.5f));
        canvas.drawLine(cx - tickHalf, zeroY, cx + tickHalf, zeroY, paint);

        // Relleno activo desde 0 dB hasta el valor
        paint.setColor(activeColor);
        float fillTop = Math.min(zeroY, valY);
        float fillBottom = Math.max(zeroY, valY);
        if (fillBottom - fillTop < dp(2)) {
            fillTop = valY - dp(1.5f);
            fillBottom = valY + dp(1.5f);
        }
        rect.set(cx - trackW / 2f, fillTop, cx + trackW / 2f, fillBottom);
        canvas.drawRoundRect(rect, trackW / 2f, trackW / 2f, paint);

        // Círculo táctil (perilla)
        paint.setColor(thumbColor);
        canvas.drawCircle(cx, valY, dp(10.5f), paint);
        paint.setColor(0xFFFFFFFF);
        canvas.drawCircle(cx, valY, dp(4f), paint);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (!enabledUi) return false;
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_MOVE) {
            if (getParent() != null) {
                getParent().requestDisallowInterceptTouchEvent(true);
            }
            float padV = dp(16);
            float top = padV;
            float bottom = getHeight() - padV;
            float usableH = Math.max(1f, bottom - top);
            float y = Math.max(top, Math.min(bottom, event.getY()));
            float frac = 1f - (y - top) / usableH;
            int newVal = Math.round(minValue + frac * (maxValue - minValue));
            // Pequeño imán en 0 dB para que sea fácil dejarlo plano
            if (Math.abs(newVal) < (maxValue - minValue) * 0.03f) {
                newVal = 0;
            }
            if (newVal != value) {
                value = newVal;
                invalidate();
                if (listener != null) {
                    listener.onChanged(value, true);
                }
            }
            return true;
        } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            if (getParent() != null) {
                getParent().requestDisallowInterceptTouchEvent(false);
            }
            performClick();
            return true;
        }
        return super.onTouchEvent(event);
    }

    @Override
    public boolean performClick() {
        return super.performClick();
    }
}
