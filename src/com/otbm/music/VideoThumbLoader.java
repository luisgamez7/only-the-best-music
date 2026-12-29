package com.otbm.music;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Build;
import android.provider.MediaStore;
import android.util.LruCache;
import android.util.Size;
import android.view.View;
import android.widget.ImageView;

/**
 * Cargador rápido de miniaturas de video con caché RAM (LruCache) y bordes redondeados (v4.1).
 * Evita parpadeos, cuadros negros y bloqueos al desplazarse por la lista de videos.
 */
public final class VideoThumbLoader {

    private static final int MAX_CACHE_KB = 12 * 1024; // 12 MB en RAM
    private static final LruCache<String, Bitmap> CACHE = new LruCache<String, Bitmap>(MAX_CACHE_KB) {
        @Override
        protected int sizeOf(String key, Bitmap value) {
            return Math.max(1, value.getByteCount() / 1024);
        }
    };

    private VideoThumbLoader() {}

    public static void loadInto(final Context ctx,
                                final VideoItem video,
                                final ImageView target,
                                final View fallbackIcon,
                                final int widthPx,
                                final int heightPx,
                                final float cornerRadiusPx) {
        if (ctx == null || video == null || target == null || video.isIso()) {
            if (target != null) target.setVisibility(View.GONE);
            if (fallbackIcon != null) fallbackIcon.setVisibility(View.VISIBLE);
            return;
        }
        final String key = "vid_" + video.id + "_" + widthPx + "x" + heightPx;
        target.setTag(key);

        Bitmap cached = CACHE.get(key);
        if (cached != null && !cached.isRecycled()) {
            target.setImageBitmap(cached);
            target.setVisibility(View.VISIBLE);
            if (fallbackIcon != null) fallbackIcon.setVisibility(View.GONE);
            return;
        }

        target.setVisibility(View.GONE);
        if (fallbackIcon != null) fallbackIcon.setVisibility(View.VISIBLE);

        final Context appCtx = ctx.getApplicationContext();
        AppExecutors.io(new Runnable() {
            @Override
            public void run() {
                Bitmap raw = extractThumbnail(appCtx, video.id, video.contentUri, video.path, widthPx, heightPx);
                final Bitmap rounded = raw != null ? roundCenterCrop(raw, widthPx, heightPx, cornerRadiusPx) : null;
                if (raw != null && raw != rounded && !raw.isRecycled()) {
                    raw.recycle();
                }
                if (rounded != null) {
                    CACHE.put(key, rounded);
                }
                AppExecutors.main(new Runnable() {
                    @Override
                    public void run() {
                        if (!key.equals(target.getTag())) return;
                        if (rounded != null && !rounded.isRecycled()) {
                            target.setImageBitmap(rounded);
                            target.setVisibility(View.VISIBLE);
                            if (fallbackIcon != null) fallbackIcon.setVisibility(View.GONE);
                        }
                    }
                });
            }
        });
    }

    public static void loadVaultVideoInto(final Context ctx,
                                          final String filePath,
                                          final ImageView target,
                                          final View fallbackIcon,
                                          final int widthPx,
                                          final int heightPx,
                                          final float cornerRadiusPx) {
        if (ctx == null || filePath == null || filePath.isEmpty() || target == null) return;
        final String key = "vault_" + filePath.hashCode() + "_" + widthPx + "x" + heightPx;
        target.setTag(key);

        Bitmap cached = CACHE.get(key);
        if (cached != null && !cached.isRecycled()) {
            target.setImageBitmap(cached);
            target.setVisibility(View.VISIBLE);
            if (fallbackIcon != null) fallbackIcon.setVisibility(View.GONE);
            return;
        }
        AppExecutors.io(new Runnable() {
            @Override
            public void run() {
                Bitmap raw = extractFromPath(filePath);
                final Bitmap rounded = raw != null ? roundCenterCrop(raw, widthPx, heightPx, cornerRadiusPx) : null;
                if (raw != null && raw != rounded && !raw.isRecycled()) raw.recycle();
                if (rounded != null) CACHE.put(key, rounded);
                AppExecutors.main(new Runnable() {
                    @Override
                    public void run() {
                        if (!key.equals(target.getTag())) return;
                        if (rounded != null && !rounded.isRecycled()) {
                            target.setImageBitmap(rounded);
                            target.setVisibility(View.VISIBLE);
                            if (fallbackIcon != null) fallbackIcon.setVisibility(View.GONE);
                        }
                    }
                });
            }
        });
    }

    public static void clearCache() {
        CACHE.evictAll();
    }

    private static Bitmap extractThumbnail(Context ctx, long id, Uri uri, String path, int w, int h) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && uri != null) {
            try {
                Bitmap b = ctx.getContentResolver().loadThumbnail(uri, new Size(Math.max(160, w * 2), Math.max(120, h * 2)), null);
                if (b != null) return b;
            } catch (Throwable ignored) {}
        }
        try {
            @SuppressWarnings("deprecation")
            Bitmap b = MediaStore.Video.Thumbnails.getThumbnail(
                    ctx.getContentResolver(), id, MediaStore.Video.Thumbnails.MINI_KIND, null);
            if (b != null) return b;
        } catch (Throwable ignored) {}
        if (path != null && !path.isEmpty()) {
            return extractFromPath(path);
        }
        return null;
    }

    private static Bitmap extractFromPath(String path) {
        MediaMetadataRetriever mmr = new MediaMetadataRetriever();
        try {
            mmr.setDataSource(path);
            Bitmap frame = mmr.getFrameAtTime(1_000_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
            if (frame == null) frame = mmr.getFrameAtTime(0L);
            return frame;
        } catch (Throwable ignored) {
            return null;
        } finally {
            try { mmr.release(); } catch (Throwable ignored) {}
        }
    }

    private static Bitmap roundCenterCrop(Bitmap src, int outW, int outH, float radius) {
        if (src == null || outW <= 0 || outH <= 0) return src;
        int sw = src.getWidth();
        int sh = src.getHeight();
        if (sw <= 0 || sh <= 0) return src;

        float scale = Math.max((float) outW / sw, (float) outH / sh);
        int cropW = Math.max(1, Math.round(outW / scale));
        int cropH = Math.max(1, Math.round(outH / scale));
        int cx = Math.max(0, (sw - cropW) / 2);
        int cy = Math.max(0, (sh - cropH) / 2);

        Bitmap cropped = Bitmap.createBitmap(src, cx, cy, Math.min(cropW, sw - cx), Math.min(cropH, sh - cy));
        Bitmap scaled = (cropped.getWidth() == outW && cropped.getHeight() == outH)
                ? cropped : Bitmap.createScaledBitmap(cropped, outW, outH, true);

        Bitmap out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(out);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        paint.setShader(new BitmapShader(scaled, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP));
        canvas.drawRoundRect(new RectF(0, 0, outW, outH), radius, radius, paint);

        if (scaled != cropped && scaled != src && !scaled.isRecycled()) scaled.recycle();
        if (cropped != src && !cropped.isRecycled()) cropped.recycle();
        return out;
    }
}
