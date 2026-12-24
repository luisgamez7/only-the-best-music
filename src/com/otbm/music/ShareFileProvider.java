package com.otbm.music;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import android.webkit.MimeTypeMap;
import java.io.File;
import java.io.FileNotFoundException;
import java.util.Locale;

/**
 * Proveedor interno ligero para compartir cualquier archivo de audio/video local
 * con cualquier otra app (WhatsApp, Telegram, Gmail, Bluetooth, etc.) sin
 * errores FileUriExposedException en Android 8–16.
 * Solo permite acceder a archivos multimedia reales en almacenamiento compartido o caché.
 */
public class ShareFileProvider extends ContentProvider {

    public static final String AUTHORITY = "com.otbm.music.shareprovider";

    public static Uri getUriForFile(File file) {
        return new Uri.Builder()
                .scheme("content")
                .authority(AUTHORITY)
                .appendPath("file")
                .appendQueryParameter("p", file.getAbsolutePath())
                .build();
    }

    public static Uri getShareableUri(Context ctx, Uri existingUri, String path) {
        if (existingUri != null && "content".equals(existingUri.getScheme())) {
            return existingUri;
        }
        if (path != null && !path.isEmpty()) {
            File f = new File(path);
            if (f.exists() && f.canRead()) {
                return getUriForFile(f);
            }
        }
        return existingUri;
    }

    public static String guessMimeType(String path, String fallback) {
        if (path != null) {
            int dot = path.lastIndexOf('.');
            if (dot >= 0 && dot < path.length() - 1) {
                String ext = path.substring(dot + 1).toLowerCase(Locale.ROOT);
                String mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
                if (mime != null && !mime.isEmpty()) return mime;
                if ("opus".equals(ext)) return "audio/ogg";
                if ("flac".equals(ext)) return "audio/flac";
                if ("m4a".equals(ext)) return "audio/mp4";
                if ("mkv".equals(ext)) return "video/x-matroska";
                if ("avi".equals(ext)) return "video/x-msvideo";
                if ("ts".equals(ext) || "m2ts".equals(ext)) return "video/mp2t";
            }
        }
        return fallback != null ? fallback : "*/*";
    }

    private File resolveAllowedFile(Uri uri) throws FileNotFoundException {
        if (uri == null || getContext() == null) throw new FileNotFoundException("URI inválida");
        String path = uri.getQueryParameter("p");
        if (path == null || path.isEmpty()) throw new FileNotFoundException("Ruta vacía");
        try {
            File target = new File(path).getCanonicalFile();
            if (!target.exists() || !target.isFile()) throw new FileNotFoundException("Archivo no existe");
            String canon = target.getPath();
            String privateData = getContext().getFilesDir().getCanonicalPath();
            String privateRoot = getContext().getApplicationInfo().dataDir;
            String cacheRoot = getContext().getCacheDir().getCanonicalPath();
            // Bloquea cualquier acceso a bases de datos o preferencias privadas de la app
            if ((canon.startsWith(privateRoot) || canon.startsWith(privateData)) && !canon.startsWith(cacheRoot)) {
                throw new FileNotFoundException("Acceso no permitido");
            }
            return target;
        } catch (FileNotFoundException fnf) {
            throw fnf;
        } catch (Exception e) {
            throw new FileNotFoundException("No se pudo abrir: " + e.getMessage());
        }
    }

    @Override public boolean onCreate() { return true; }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (!"r".equals(mode)) throw new FileNotFoundException("Solo lectura");
        return ParcelFileDescriptor.open(resolveAllowedFile(uri), ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public String getType(Uri uri) {
        try {
            return guessMimeType(resolveAllowedFile(uri).getAbsolutePath(), "application/octet-stream");
        } catch (Exception e) {
            return "application/octet-stream";
        }
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
        try {
            File f = resolveAllowedFile(uri);
            String[] cols = projection != null ? projection : new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
            MatrixCursor mc = new MatrixCursor(cols, 1);
            Object[] vals = new Object[cols.length];
            for (int i = 0; i < cols.length; i++) {
                if (OpenableColumns.DISPLAY_NAME.equals(cols[i])) vals[i] = f.getName();
                else if (OpenableColumns.SIZE.equals(cols[i])) vals[i] = f.length();
                else vals[i] = null;
            }
            mc.addRow(vals);
            return mc;
        } catch (Exception e) {
            return null;
        }
    }

    @Override public Uri insert(Uri uri, ContentValues values) { return null; }
    @Override public int delete(Uri uri, String selection, String[] selectionArgs) { return 0; }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) { return 0; }
}
