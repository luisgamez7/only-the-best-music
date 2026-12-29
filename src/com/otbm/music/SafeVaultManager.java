package com.otbm.music;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Carpeta Segura (Bóveda privada con clave/PIN SHA-256 + salt) para canciones y videos (v4.1).
 * Mueve archivos al almacenamiento privado de la app con .nomedia para ocultarlos también de Files y Galería.
 */
public final class SafeVaultManager {

    private static final String PREFS = "otbm_safe_vault_v1";
    private static final String KEY_SALT = "pin_salt";
    private static final String KEY_HASH = "pin_hash";
    private static final String KEY_ITEMS = "vault_items_json";

    public static class VaultItem {
        public final String id;
        public final boolean isVideo;
        public final String title;
        public final String artist;
        public final String fileName;
        public final String vaultPath;
        public final String mimeType;
        public final long sizeBytes;
        public final long durationMs;
        public final long addedAt;

        public VaultItem(String id, boolean isVideo, String title, String artist, String fileName,
                         String vaultPath, String mimeType, long sizeBytes, long durationMs, long addedAt) {
            this.id = id;
            this.isVideo = isVideo;
            this.title = title != null ? title : fileName;
            this.artist = artist != null ? artist : "";
            this.fileName = fileName != null ? fileName : "archivo";
            this.vaultPath = vaultPath;
            this.mimeType = mimeType != null ? mimeType : (isVideo ? "video/mp4" : "audio/mpeg");
            this.sizeBytes = sizeBytes;
            this.durationMs = durationMs;
            this.addedAt = addedAt;
        }
    }

    public static class LockResult {
        public final boolean ok;
        public final boolean needsSystemDeleteOriginal;
        public final VaultItem item;
        public final String error;

        public LockResult(boolean ok, boolean needsSystemDeleteOriginal, VaultItem item, String error) {
            this.ok = ok;
            this.needsSystemDeleteOriginal = needsSystemDeleteOriginal;
            this.item = item;
            this.error = error;
        }
    }

    private SafeVaultManager() {}

    // ---- Funciones puras de clave/PIN (aptas para pruebas unitarias JVM) ----
    public static String generateSaltHex() {
        byte[] salt = new byte[16];
        new SecureRandom().nextBytes(salt);
        return bytesToHex(salt);
    }

    public static String hashPin(String pin, String saltHex) {
        if (pin == null || pin.trim().isEmpty() || saltHex == null || saltHex.isEmpty()) return "";
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            String payload = saltHex + ":" + pin.trim() + ":otbm_vault_v1";
            byte[] digest = md.digest(payload.getBytes(StandardCharsets.UTF_8));
            return bytesToHex(digest);
        } catch (Exception e) {
            return "";
        }
    }

    public static boolean verifyPinHash(String pin, String saltHex, String expectedHashHex) {
        if (expectedHashHex == null || expectedHashHex.isEmpty()) return false;
        String got = hashPin(pin, saltHex);
        if (got.length() != expectedHashHex.length()) return false;
        // Comparación en tiempo constante
        int diff = 0;
        for (int i = 0; i < got.length(); i++) {
            diff |= got.charAt(i) ^ expectedHashHex.charAt(i);
        }
        return diff == 0;
    }

    private static String bytesToHex(byte[] data) {
        char[] hex = "0123456789abcdef".toCharArray();
        char[] out = new char[data.length * 2];
        for (int i = 0; i < data.length; i++) {
            int v = data[i] & 0xFF;
            out[i * 2] = hex[v >>> 4];
            out[i * 2 + 1] = hex[v & 0x0F];
        }
        return new String(out);
    }

    // ---- Gestión de PIN en SharedPreferences privadas ----
    public static boolean hasPin(Context ctx) {
        SharedPreferences sp = ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        return !sp.getString(KEY_HASH, "").isEmpty() && !sp.getString(KEY_SALT, "").isEmpty();
    }

    public static void setPin(Context ctx, String pin) {
        if (pin == null || pin.trim().length() < 4) return;
        String salt = generateSaltHex();
        String hash = hashPin(pin.trim(), salt);
        ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY_SALT, salt).putString(KEY_HASH, hash).apply();
    }

    public static boolean checkPin(Context ctx, String pin) {
        SharedPreferences sp = ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        return verifyPinHash(pin, sp.getString(KEY_SALT, ""), sp.getString(KEY_HASH, ""));
    }

    // ---- Directorio privado con .nomedia ----
    public static File getVaultDir(Context ctx) {
        File dir = new File(ctx.getApplicationContext().getFilesDir(), "safe_vault");
        if (!dir.exists()) dir.mkdirs();
        File nm = new File(dir, ".nomedia");
        if (!nm.exists()) {
            try { nm.createNewFile(); } catch (Throwable ignored) {}
        }
        return dir;
    }

    public static List<VaultItem> loadItems(Context ctx) {
        List<VaultItem> out = new ArrayList<>();
        SharedPreferences sp = ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String raw = sp.getString(KEY_ITEMS, "[]");
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                String vp = o.optString("path", "");
                if (!new File(vp).exists()) continue;
                out.add(new VaultItem(
                        o.optString("id", String.valueOf(i)),
                        o.optBoolean("isVideo", false),
                        o.optString("title", "Archivo"),
                        o.optString("artist", ""),
                        o.optString("fileName", "archivo"),
                        vp,
                        o.optString("mime", "audio/mpeg"),
                        o.optLong("size", 0L),
                        o.optLong("dur", 0L),
                        o.optLong("addedAt", 0L)
                ));
            }
        } catch (Throwable ignored) {}
        return out;
    }

    public static int getItemCount(Context ctx) {
        return loadItems(ctx).size();
    }

    private static void saveItems(Context ctx, List<VaultItem> list) {
        JSONArray arr = new JSONArray();
        try {
            for (VaultItem it : list) {
                JSONObject o = new JSONObject();
                o.put("id", it.id);
                o.put("isVideo", it.isVideo);
                o.put("title", it.title);
                o.put("artist", it.artist);
                o.put("fileName", it.fileName);
                o.put("path", it.vaultPath);
                o.put("mime", it.mimeType);
                o.put("size", it.sizeBytes);
                o.put("dur", it.durationMs);
                o.put("addedAt", it.addedAt);
                arr.put(o);
            }
        } catch (Throwable ignored) {}
        ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY_ITEMS, arr.toString()).apply();
    }

    public static LockResult lockSong(Context ctx, Song song) {
        if (song == null) return new LockResult(false, false, null, "Canción inválida");
        String ext = guessExt(song.path, ".mp3");
        String fileName = sanitizeFileName(song.title, ext);
        String mime = guessMime(ext, false);
        return lockMedia(ctx, false, song.title, song.artist, fileName, song.contentUri, song.path, mime, song.durationMs);
    }

    public static LockResult lockVideo(Context ctx, VideoItem video) {
        if (video == null) return new LockResult(false, false, null, "Video inválido");
        String ext = guessExt(video.path, ".mp4");
        String fileName = sanitizeFileName(video.title, ext);
        String mime = guessMime(ext, true);
        return lockMedia(ctx, true, video.title, video.folder, fileName, video.contentUri, video.path, mime, video.durationMs);
    }

    private static LockResult lockMedia(Context ctx, boolean isVideo, String title, String artist,
                                        String fileName, Uri srcUri, String srcPath, String mime, long durMs) {
        String id = "v_" + System.currentTimeMillis() + "_" + Math.abs(fileName.hashCode() % 10000);
        File dst = new File(getVaultDir(ctx), id + "_" + fileName);
        long copied = 0L;
        InputStream in = null;
        FileOutputStream out = null;
        try {
            if (srcUri != null) {
                try { in = ctx.getContentResolver().openInputStream(srcUri); } catch (Throwable ignored) {}
            }
            if (in == null && srcPath != null && !srcPath.isEmpty()) {
                File sf = new File(srcPath);
                if (sf.exists()) in = new FileInputStream(sf);
            }
            if (in == null) return new LockResult(false, false, null, "No se pudo leer el archivo original");

            out = new FileOutputStream(dst);
            byte[] buf = new byte[32768];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                copied += n;
            }
            out.flush();
        } catch (Throwable t) {
            try { dst.delete(); } catch (Throwable ignored) {}
            return new LockResult(false, false, null, "Error al copiar a la bóveda: " + t.getMessage());
        } finally {
            try { if (in != null) in.close(); } catch (Throwable ignored) {}
            try { if (out != null) out.close(); } catch (Throwable ignored) {}
        }

        if (copied <= 0) {
            try { dst.delete(); } catch (Throwable ignored) {}
            return new LockResult(false, false, null, "El archivo copiado quedó vacío");
        }

        VaultItem item = new VaultItem(id, isVideo, title, artist, fileName, dst.getAbsolutePath(),
                mime, copied, durMs, System.currentTimeMillis());
        List<VaultItem> list = loadItems(ctx);
        list.add(0, item);
        saveItems(ctx, list);

        // Intentar quitar el original público; en Android 11+ puede requerir confirmación del sistema
        boolean deletedOriginal = tryDeletePublicOriginal(ctx, srcUri, srcPath);
        return new LockResult(true, !deletedOriginal, item, null);
    }

    private static boolean tryDeletePublicOriginal(Context ctx, Uri uri, String path) {
        if (uri != null) {
            try {
                int rows = ctx.getContentResolver().delete(uri, null, null);
                if (rows > 0) return true;
            } catch (Throwable ignored) {}
        }
        if (path != null && !path.isEmpty()) {
            try {
                File f = new File(path);
                if (!f.exists() || f.delete()) return true;
            } catch (Throwable ignored) {}
        }
        return false;
    }

    public static void rollbackVaultEntry(Context ctx, VaultItem item) {
        if (item == null) return;
        deleteVaultItem(ctx, item);
    }

    public static boolean deleteVaultItem(Context ctx, VaultItem item) {
        if (item == null) return false;
        File f = new File(item.vaultPath);
        boolean ok = !f.exists() || f.delete();
        List<VaultItem> list = loadItems(ctx);
        List<VaultItem> keep = new ArrayList<>();
        for (VaultItem it : list) {
            if (!it.id.equals(item.id)) keep.add(it);
        }
        saveItems(ctx, keep);
        return ok;
    }

    public static boolean restoreItem(Context ctx, VaultItem item) {
        if (item == null) return false;
        File src = new File(item.vaultPath);
        if (!src.exists()) return false;
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ContentResolver cr = ctx.getContentResolver();
                ContentValues cv = new ContentValues();
                Uri colUri = item.isVideo ? MediaStore.Video.Media.EXTERNAL_CONTENT_URI : MediaStore.Audio.Media.EXTERNAL_CONTENT_URI;
                String relDir = (item.isVideo ? Environment.DIRECTORY_MOVIES : Environment.DIRECTORY_MUSIC) + "/OTBM_Restauradas";
                if (item.isVideo) {
                    cv.put(MediaStore.Video.Media.DISPLAY_NAME, item.fileName);
                    cv.put(MediaStore.Video.Media.MIME_TYPE, item.mimeType);
                    cv.put(MediaStore.Video.Media.RELATIVE_PATH, relDir);
                    cv.put(MediaStore.Video.Media.IS_PENDING, 1);
                } else {
                    cv.put(MediaStore.Audio.Media.DISPLAY_NAME, item.fileName);
                    cv.put(MediaStore.Audio.Media.MIME_TYPE, item.mimeType);
                    cv.put(MediaStore.Audio.Media.RELATIVE_PATH, relDir);
                    cv.put(MediaStore.Audio.Media.IS_PENDING, 1);
                }
                Uri dstUri = cr.insert(colUri, cv);
                if (dstUri == null) return false;
                try (FileInputStream in = new FileInputStream(src); OutputStream out = cr.openOutputStream(dstUri)) {
                    if (out == null) return false;
                    byte[] buf = new byte[32768];
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                }
                ContentValues done = new ContentValues();
                done.put(item.isVideo ? MediaStore.Video.Media.IS_PENDING : MediaStore.Audio.Media.IS_PENDING, 0);
                cr.update(dstUri, done, null, null);
            } else {
                File dir = new File(Environment.getExternalStoragePublicDirectory(
                        item.isVideo ? Environment.DIRECTORY_MOVIES : Environment.DIRECTORY_MUSIC), "OTBM_Restauradas");
                if (!dir.exists()) dir.mkdirs();
                File dst = new File(dir, item.fileName);
                try (FileInputStream in = new FileInputStream(src); FileOutputStream out = new FileOutputStream(dst)) {
                    byte[] buf = new byte[32768];
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                }
                MediaScannerConnection.scanFile(ctx, new String[]{dst.getAbsolutePath()}, new String[]{item.mimeType}, null);
            }
            deleteVaultItem(ctx, item);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static String guessExt(String path, String def) {
        if (path == null) return def;
        int dot = path.lastIndexOf('.');
        if (dot >= 0 && dot < path.length() - 1 && path.length() - dot <= 6) {
            return path.substring(dot).toLowerCase(Locale.ROOT);
        }
        return def;
    }

    private static String guessMime(String ext, boolean isVideo) {
        String e = ext.replace(".", "").toLowerCase(Locale.ROOT);
        if (isVideo) {
            if ("mkv".equals(e)) return "video/x-matroska";
            if ("webm".equals(e)) return "video/webm";
            if ("avi".equals(e)) return "video/x-msvideo";
            if ("mov".equals(e)) return "video/quicktime";
            return "video/mp4";
        }
        if ("m4a".equals(e) || "aac".equals(e)) return "audio/mp4";
        if ("wav".equals(e)) return "audio/x-wav";
        if ("flac".equals(e)) return "audio/flac";
        if ("ogg".equals(e) || "opus".equals(e)) return "audio/ogg";
        return "audio/mpeg";
    }

    private static String sanitizeFileName(String title, String ext) {
        String base = (title == null ? "archivo" : title.trim())
                .replaceAll("[\\\\/:*?\"<>|]", "_")
                .replaceAll("\\s+", " ");
        if (base.length() > 50) base = base.substring(0, 50).trim();
        if (base.isEmpty()) base = "archivo";
        if (!base.toLowerCase(Locale.ROOT).endsWith(ext)) base += ext;
        return base;
    }
}
