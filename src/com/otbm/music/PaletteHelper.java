package com.otbm.music;

import android.graphics.Bitmap;
import android.graphics.Color;

/**
 * Extractor ligero de paleta dinámica a partir de la carátula del álbum (v3.9).
 * Da al reproductor grande un degradado moderno estilo Spotify / Symfonium / Poweramp
 * en menos de 1 ms y sin dependencias externas.
 */
public final class PaletteHelper {

    public static final class ThemeColors {
        public final int topColor;
        public final int midColor;
        public final int bottomColor;
        public final int accentColor;

        public ThemeColors(int topColor, int midColor, int bottomColor, int accentColor) {
            this.topColor = topColor;
            this.midColor = midColor;
            this.bottomColor = bottomColor;
            this.accentColor = accentColor;
        }
    }

    private PaletteHelper() {}

    public static ThemeColors extractFromBitmap(Bitmap src) {
        if (src == null || src.isRecycled()) return null;
        try {
            Bitmap small = Bitmap.createScaledBitmap(src, 24, 24, false);
            float[] hsv = new float[3];
            double sumR = 0, sumG = 0, sumB = 0, totalW = 0;
            double bestScore = -1;
            int bestColor = 0;

            for (int y = 0; y < small.getHeight(); y++) {
                for (int x = 0; x < small.getWidth(); x++) {
                    int px = small.getPixel(x, y);
                    int a = Color.alpha(px);
                    if (a < 180) continue;
                    Color.colorToHSV(px, hsv);
                    float sat = hsv[1];
                    float val = hsv[2];
                    // Descarta blancos quemados y negros puros para encontrar el color real de la portada
                    if (val < 0.14f || (val > 0.94f && sat < 0.12f)) continue;
                    double w = 0.25 + sat * 1.8 + (1.0 - Math.abs(val - 0.55));
                    sumR += Color.red(px) * w;
                    sumG += Color.green(px) * w;
                    sumB += Color.blue(px) * w;
                    totalW += w;

                    double score = sat * 1.6 + (1.0 - Math.abs(val - 0.62));
                    if (score > bestScore) {
                        bestScore = score;
                        bestColor = px;
                    }
                }
            }
            if (small != src) small.recycle();
            if (totalW <= 0) return null;

            int avgColor = Color.rgb(
                    clamp((int) Math.round(sumR / totalW)),
                    clamp((int) Math.round(sumG / totalW)),
                    clamp((int) Math.round(sumB / totalW)));

            float[] topHsv = new float[3];
            Color.colorToHSV(bestScore > 0.65 ? bestColor : avgColor, topHsv);
            topHsv[1] = Math.min(0.68f, Math.max(0.24f, topHsv[1]));
            topHsv[2] = Math.min(0.46f, Math.max(0.22f, topHsv[2]));
            int top = Color.HSVToColor(topHsv);

            float[] midHsv = topHsv.clone();
            midHsv[2] = Math.max(0.11f, midHsv[2] * 0.45f);
            int mid = Color.HSVToColor(midHsv);

            int bottom = Color.parseColor("#0B0E14");

            float[] accHsv = new float[3];
            Color.colorToHSV(bestScore > 0.65 ? bestColor : avgColor, accHsv);
            accHsv[1] = Math.min(0.82f, Math.max(0.42f, accHsv[1]));
            accHsv[2] = Math.min(0.88f, Math.max(0.56f, accHsv[2]));
            int accent = Color.HSVToColor(accHsv);

            return new ThemeColors(top, mid, bottom, accent);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static int clamp(int v) {
        return Math.max(0, Math.min(255, v));
    }
}
