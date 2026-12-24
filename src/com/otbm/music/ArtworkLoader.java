package com.otbm.music;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.graphics.RectF;
import android.media.MediaMetadataRetriever;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.widget.ImageView;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Carga carátulas incrustadas de los archivos de audio en segundo plano
 * y las guarda en memoria (LruCache) para que el scroll sea súper rápido.
 */
public class ArtworkLoader {
    public interface Callback {
        void onLoaded(Bitmap bmp);
    }

    private static final int MAX_CACHE_KB = 12 * 1024; // 12 MB máx
    private static final LruCache<String, Bitmap> cache = new LruCache<String, Bitmap>(MAX_CACHE_KB) {
        @Override
        protected int sizeOf(String key, Bitmap value) {
            return Math.max(1, value.getByteCount() / 1024);
        }
    };
    private static final Set<String> missingSet = new HashSet<>();
    private static final ExecutorService pool = Executors.newFixedThreadPool(2);
    private static final Handler mainHandler = new Handler(Looper.getMainLooper());

    public static Bitmap getCached(Song song, int sizePx) {
        if (song == null) return null;
        return cache.get(song.id + "@" + sizePx);
    }

    public static void loadInto(final Context context, final Song song, final int sizePx,
                                final ImageView target, final Callback onDone) {
        if (song == null) {
            if (onDone != null) onDone.onLoaded(null);
            return;
        }
        final String key = song.id + "@" + sizePx;
        Bitmap cached = cache.get(key);
        if (cached != null) {
            if (target != null) target.setImageBitmap(cached);
            if (onDone != null) onDone.onLoaded(cached);
            return;
        }
        synchronized (missingSet) {
            if (missingSet.contains(key)) {
                if (onDone != null) onDone.onLoaded(null);
                return;
            }
        }
        if (target != null) target.setTag(key);

        pool.execute(new Runnable() {
            @Override
            public void run() {
                final Bitmap bmp = decodeEmbedded(context, song, sizePx);
                if (bmp != null) {
                    cache.put(key, bmp);
                } else {
                    synchronized (missingSet) {
                        missingSet.add(key);
                    }
                }
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (target != null && key.equals(target.getTag()) && bmp != null) {
                            target.setImageBitmap(bmp);
                        }
                        if (onDone != null) onDone.onLoaded(bmp);
                    }
                });
            }
        });
    }

    public static Bitmap loadSync(Context context, Song song, int sizePx) {
        if (song == null) return null;
        String key = song.id + "@" + sizePx;
        Bitmap cached = cache.get(key);
        if (cached != null) return cached;
        synchronized (missingSet) {
            if (missingSet.contains(key)) return null;
        }
        Bitmap bmp = decodeEmbedded(context, song, sizePx);
        if (bmp != null) {
            cache.put(key, bmp);
        } else {
            synchronized (missingSet) {
                missingSet.add(key);
            }
        }
        return bmp;
    }

    private static Bitmap decodeEmbedded(Context context, Song song, int reqSize) {
        MediaMetadataRetriever mmr = new MediaMetadataRetriever();
        try {
            if (song.contentUri != null && !"file".equals(song.contentUri.getScheme())) {
                mmr.setDataSource(context.getApplicationContext(), song.contentUri);
            } else if (!song.path.isEmpty()) {
                mmr.setDataSource(song.path);
            } else {
                return null;
            }
            byte[] art = mmr.getEmbeddedPicture();
            if (art == null || art.length == 0) return null;

            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(art, 0, art.length, bounds);

            int sample = 1;
            int maxDim = Math.max(bounds.outWidth, bounds.outHeight);
            while (maxDim / sample > reqSize * 2) {
                sample *= 2;
            }
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            Bitmap raw = BitmapFactory.decodeByteArray(art, 0, art.length, opts);
            if (raw == null) return null;
            Bitmap scaled = Bitmap.createScaledBitmap(raw, reqSize, reqSize, true);
            if (scaled != raw) raw.recycle();
            return roundCorners(scaled, reqSize * 0.18f);
        } catch (Exception ignored) {
            return null;
        } finally {
            try { mmr.release(); } catch (Exception ignored) {}
        }
    }

    private static Bitmap roundCorners(Bitmap src, float radius) {
        int w = src.getWidth();
        int h = src.getHeight();
        Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(out);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        Rect rect = new Rect(0, 0, w, h);
        canvas.drawRoundRect(new RectF(rect), radius, radius, paint);
        paint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.SRC_IN));
        canvas.drawBitmap(src, rect, rect, paint);
        src.recycle();
        return out;
    }
}
