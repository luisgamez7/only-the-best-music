package com.otbm.music;

import android.content.ContentUris;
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
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.util.LruCache;
import android.util.Size;
import android.widget.ImageView;
import java.io.File;
import java.io.FileOutputStream;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Cargador ultrarrápido de carátulas (v2.9):
 * 1. Caché RAM de 24 MB con 2 tamaños unificados (160 px lista/mini, 512 px reproductor/notificación)
 *    y clave compartida por álbum (un álbum de 15 canciones se decodifica una sola vez).
 * 2. Caché persistente en disco (getCacheDir()/art/) para que al reabrir la app aparezcan al instante.
 * 3. Ruta rápida del sistema en Android 10+ (ContentResolver.loadThumbnail) + respaldo MediaMetadataRetriever.
 * 4. Cola prioritaria dedicada para el reproductor grande y precarga automática de la siguiente canción.
 * 5. Muestra al instante la miniatura ya cacheada mientras carga la versión HD (sin pantallazo negro).
 */
public class ArtworkLoader {
    public interface Callback {
        void onLoaded(Bitmap bmp);
    }

    public static final int BUCKET_SMALL = 160;
    public static final int BUCKET_LARGE = 512;

    private static final int MAX_CACHE_KB = 24 * 1024; // 24 MB máx en RAM
    private static final LruCache<String, Bitmap> cache = new LruCache<String, Bitmap>(MAX_CACHE_KB) {
        @Override
        protected int sizeOf(String key, Bitmap value) {
            return Math.max(1, value.getByteCount() / 1024);
        }
    };
    private static final Set<String> missingSet = Collections.synchronizedSet(new HashSet<String>());
    private static final ExecutorService highPool = Executors.newFixedThreadPool(2);
    private static final ExecutorService listPool = Executors.newFixedThreadPool(4);
    private static final Handler mainHandler = new Handler(Looper.getMainLooper());

    private static int bucketFor(int sizePx) {
        return sizePx > 180 ? BUCKET_LARGE : BUCKET_SMALL;
    }

    private static String baseId(Song song) {
        if (song.albumId > 0) return "alb_" + song.albumId;
        return "sng_" + Math.abs(song.id);
    }

    private static String keyFor(Song song, int bucket) {
        return baseId(song) + "_" + bucket;
    }

    private static File diskFileFor(Context ctx, String key) {
        File dir = new File(ctx.getCacheDir(), "art");
        if (!dir.exists()) dir.mkdirs();
        return new File(dir, key + ".png");
    }

    /** Devuelve la carátula en caché RAM para el tamaño pedido (o la versión pequeña/grande si ya existe). */
    public static Bitmap getCached(Song song, int sizePx) {
        if (song == null) return null;
        int bucket = bucketFor(sizePx);
        Bitmap exact = cache.get(keyFor(song, bucket));
        if (exact != null) return exact;
        // Fallback cruzado instantáneo (0 ms) para notificación o reproductor
        int other = (bucket == BUCKET_LARGE) ? BUCKET_SMALL : BUCKET_LARGE;
        return cache.get(keyFor(song, other));
    }

    public static Bitmap getExactCached(Song song, int sizePx) {
        if (song == null) return null;
        return cache.get(keyFor(song, bucketFor(sizePx)));
    }

    /** Precarga en segundo plano (sin bloquear la lista) la carátula de una canción en ambos tamaños. */
    public static void preload(final Context context, final Song song) {
        if (context == null || song == null) return;
        if (song.path != null && (song.path.startsWith("http://") || song.path.startsWith("https://"))) return;
        final Context appCtx = context.getApplicationContext();
        final String keyLarge = keyFor(song, BUCKET_LARGE);
        if (cache.get(keyLarge) != null || missingSet.contains(keyLarge)) return;
        highPool.execute(new Runnable() {
            @Override
            public void run() {
                if (cache.get(keyLarge) != null || missingSet.contains(keyLarge)) return;
                Bitmap large = fetchOrDecode(appCtx, song, BUCKET_LARGE, keyLarge);
                if (large != null) {
                    cache.put(keyLarge, large);
                    // Aprovecha la HD para generar gratis la miniatura de 160 px
                    String keySmall = keyFor(song, BUCKET_SMALL);
                    if (cache.get(keySmall) == null) {
                        Bitmap sm = Bitmap.createScaledBitmap(large, BUCKET_SMALL, BUCKET_SMALL, true);
                        cache.put(keySmall, sm);
                    }
                } else {
                    missingSet.add(keyLarge);
                }
            }
        });
    }

    public static void loadInto(final Context context, final Song song, final int sizePx,
                                final ImageView target, final Callback onDone) {
        loadInto(context, song, sizePx, false, target, onDone);
    }

    public static void loadInto(final Context context, final Song song, final int sizePx,
                                final boolean highPriority, final ImageView target, final Callback onDone) {
        if (context == null || song == null ||
                (song.path != null && (song.path.startsWith("http://") || song.path.startsWith("https://")))) {
            if (onDone != null) onDone.onLoaded(null);
            return;
        }
        final int bucket = bucketFor(sizePx);
        final String key = keyFor(song, bucket);
        final Context appCtx = context.getApplicationContext();

        Bitmap exact = cache.get(key);
        if (exact != null) {
            if (target != null) {
                target.setTag(key);
                target.setImageBitmap(exact);
            }
            if (onDone != null) onDone.onLoaded(exact);
            return;
        }

        if (missingSet.contains(key)) {
            if (onDone != null) onDone.onLoaded(null);
            return;
        }

        // Si es el reproductor grande y aún no está la versión HD en RAM,
        // muestra al instante la miniatura ya cacheada (0 ms, sin pantalla negra).
        if (target != null) target.setTag(key);
        if (bucket == BUCKET_LARGE) {
            Bitmap quickThumb = cache.get(keyFor(song, BUCKET_SMALL));
            if (quickThumb != null) {
                if (target != null) target.setImageBitmap(quickThumb);
                if (onDone != null) onDone.onLoaded(quickThumb);
            }
        }

        ExecutorService exec = highPriority ? highPool : listPool;
        exec.execute(new Runnable() {
            @Override
            public void run() {
                final Bitmap bmp = fetchOrDecode(appCtx, song, bucket, key);
                if (bmp != null) {
                    cache.put(key, bmp);
                } else {
                    missingSet.add(key);
                }
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (target != null && !key.equals(target.getTag())) {
                            // El usuario ya cambió de canción o recicló esta fila: ignora resultado viejo
                            return;
                        }
                        if (target != null && bmp != null) {
                            target.setImageBitmap(bmp);
                        }
                        if (onDone != null) onDone.onLoaded(bmp);
                    }
                });
            }
        });
    }

    public static Bitmap loadSync(Context context, Song song, int sizePx) {
        if (context == null || song == null) return null;
        int bucket = bucketFor(sizePx);
        String key = keyFor(song, bucket);
        Bitmap cached = cache.get(key);
        if (cached != null) return cached;
        if (missingSet.contains(key)) return null;
        Bitmap bmp = fetchOrDecode(context.getApplicationContext(), song, bucket, key);
        if (bmp != null) cache.put(key, bmp);
        else missingSet.add(key);
        return bmp;
    }

    public static void clearMemoryAndMissing() {
        cache.evictAll();
        missingSet.clear();
    }

    private static Bitmap fetchOrDecode(Context appCtx, Song song, int reqSize, String key) {
        // 1) Caché en disco (instantáneo ~2 ms al reabrir la app)
        File df = diskFileFor(appCtx, key);
        if (df.exists() && df.length() > 100) {
            try {
                Bitmap fromDisk = BitmapFactory.decodeFile(df.getAbsolutePath());
                if (fromDisk != null) return fromDisk;
            } catch (Exception ignored) {}
        }

        // 2) Android 10+ MediaStore.loadThumbnail (mucho más rápido que abrir el MP3 entero)
        Bitmap decoded = null;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                if (song.contentUri != null && "content".equals(song.contentUri.getScheme())) {
                    Bitmap osThumb = appCtx.getContentResolver().loadThumbnail(
                            song.contentUri, new Size(reqSize, reqSize), null);
                    if (osThumb != null) {
                        decoded = cropScaleAndRound(osThumb, reqSize);
                    }
                } else if (song.albumId > 0) {
                    Uri albUri = ContentUris.withAppendedId(
                            Uri.parse("content://media/external/audio/albumart"), song.albumId);
                    Bitmap osThumb = appCtx.getContentResolver().loadThumbnail(
                            albUri, new Size(reqSize, reqSize), null);
                    if (osThumb != null) {
                        decoded = cropScaleAndRound(osThumb, reqSize);
                    }
                }
            } catch (Exception ignored) {}
        }

        // 3) Respaldo clásico: leer carátula incrustada directamente del archivo (FLAC/Opus/SD/USB)
        if (decoded == null) {
            decoded = decodeEmbedded(appCtx, song, reqSize);
        }

        // Guarda en caché de disco para la próxima vez
        if (decoded != null) {
            try (FileOutputStream fos = new FileOutputStream(df)) {
                decoded.compress(Bitmap.CompressFormat.PNG, 92, fos);
            } catch (Exception ignored) {}
        }
        return decoded;
    }

    private static Bitmap decodeEmbedded(Context context, Song song, int reqSize) {
        MediaMetadataRetriever mmr = new MediaMetadataRetriever();
        try {
            if (song.contentUri != null && !"file".equals(song.contentUri.getScheme())) {
                mmr.setDataSource(context, song.contentUri);
            } else if (song.path != null && !song.path.isEmpty()) {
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
            return cropScaleAndRound(raw, reqSize);
        } catch (Exception ignored) {
            return null;
        } finally {
            try { mmr.release(); } catch (Exception ignored) {}
        }
    }

    private static Bitmap cropScaleAndRound(Bitmap src, int reqSize) {
        int sw = src.getWidth();
        int sh = src.getHeight();
        int side = Math.min(sw, sh);
        int x = Math.max(0, (sw - side) / 2);
        int y = Math.max(0, (sh - side) / 2);
        Bitmap square = (sw == sh) ? src : Bitmap.createBitmap(src, x, y, side, side);
        Bitmap scaled = (square.getWidth() == reqSize && square.getHeight() == reqSize)
                ? square : Bitmap.createScaledBitmap(square, reqSize, reqSize, true);
        Bitmap rounded = roundCorners(scaled, reqSize * 0.14f);
        if (square != src && square != scaled) square.recycle();
        if (scaled != src && scaled != rounded) scaled.recycle();
        if (src != rounded) src.recycle();
        return rounded;
    }

    /** Guarda una carátula descargada o elegida en RAM + caché persistente en disco al instante. */
    public static void saveOverrideCover(Context ctx, Song song, byte[] jpegBytes) {
        if (ctx == null || song == null || jpegBytes == null || jpegBytes.length == 0) return;
        try {
            Bitmap raw = BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.length);
            if (raw == null) return;
            Bitmap large = cropScaleAndRound(raw, BUCKET_LARGE);
            Bitmap small = Bitmap.createScaledBitmap(large, BUCKET_SMALL, BUCKET_SMALL, true);
            String keyL = keyFor(song, BUCKET_LARGE);
            String keyS = keyFor(song, BUCKET_SMALL);
            missingSet.remove(keyL);
            missingSet.remove(keyS);
            cache.put(keyL, large);
            cache.put(keyS, small);
            try (FileOutputStream fos = new FileOutputStream(diskFileFor(ctx, keyL))) {
                large.compress(Bitmap.CompressFormat.PNG, 100, fos);
            } catch (Exception ignored) {}
            try (FileOutputStream fos = new FileOutputStream(diskFileFor(ctx, keyS))) {
                small.compress(Bitmap.CompressFormat.PNG, 100, fos);
            } catch (Exception ignored) {}
        } catch (Throwable ignored) {}
    }

    /** Comprueba rápidamente si una canción ya tiene portada en RAM o en disco. */
    public static boolean hasLocalCover(Context ctx, Song song) {
        if (ctx == null || song == null) return false;
        String keyL = keyFor(song, BUCKET_LARGE);
        String keyS = keyFor(song, BUCKET_SMALL);
        if (cache.get(keyL) != null || cache.get(keyS) != null) return true;
        return diskFileFor(ctx, keyL).exists() || diskFileFor(ctx, keyS).exists();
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
        return out;
    }
}
