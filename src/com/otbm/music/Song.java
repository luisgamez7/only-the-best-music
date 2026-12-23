package com.otbm.music;

import android.net.Uri;
import java.util.Locale;

/**
 * Representa una canción guardada en el teléfono.
 */
public class Song {
    public final long id;
    public final String originalTitle;
    public String title;
    public final String artist;
    public String folder;
    public String relPath;
    public final String path;
    public final Uri contentUri;
    public final long durationMs;
    public final long sizeBytes;
    public final long dateAdded;

    public Song(long id, String title, String artist, String folder, String relPath, String path,
                Uri contentUri, long durationMs, long sizeBytes, long dateAdded) {
        this.id = id;
        this.originalTitle = (title != null && !title.trim().isEmpty()) ? title.trim() : "Sin título";
        this.title = this.originalTitle;
        this.artist = (artist != null && !artist.trim().isEmpty() && !"<unknown>".equalsIgnoreCase(artist.trim()))
                ? artist.trim() : "Artista desconocido";
        this.folder = (folder != null && !folder.trim().isEmpty()) ? folder.trim() : "Audio";
        this.relPath = normalizeRelPath(relPath);
        this.path = path != null ? path : "";
        this.contentUri = contentUri;
        this.durationMs = Math.max(0, durationMs);
        this.sizeBytes = Math.max(0, sizeBytes);
        this.dateAdded = dateAdded;
    }

    public static String normalizeRelPath(String raw) {
        if (raw == null) return "";
        String r = raw.trim().replace('\\', '/');
        while (r.startsWith("/")) r = r.substring(1);
        if (!r.isEmpty() && !r.endsWith("/")) r = r + "/";
        return r;
    }

    public boolean isRenamed() {
        return !title.equals(originalTitle);
    }

    /**
     * Orden natural para que "2 - Canción" quede antes que "10 - Canción".
     */
    public static int compareNatural(String a, String b) {
        if (a == null) a = "";
        if (b == null) b = "";
        int i = 0, j = 0;
        int la = a.length(), lb = b.length();
        while (i < la && j < lb) {
            char ca = a.charAt(i);
            char cb = b.charAt(j);
            if (Character.isDigit(ca) && Character.isDigit(cb)) {
                int sa = i, sb = j;
                while (i < la && Character.isDigit(a.charAt(i))) i++;
                while (j < lb && Character.isDigit(b.charAt(j))) j++;
                // Quita ceros a la izquierda para comparar valor numérico real
                String na = a.substring(sa, i).replaceFirst("^0+", "");
                String nb = b.substring(sb, j).replaceFirst("^0+", "");
                if (na.length() != nb.length()) {
                    return na.length() - nb.length();
                }
                int cmp = na.compareTo(nb);
                if (cmp != 0) return cmp;
                // Si valen igual (ej. "01" vs "1"), compara longitud original
                if ((i - sa) != (j - sb)) {
                    return (i - sa) - (j - sb);
                }
            } else {
                char laC = Character.toLowerCase(ca);
                char lbC = Character.toLowerCase(cb);
                if (laC != lbC) return laC - lbC;
                i++;
                j++;
            }
        }
        return (la - i) - (lb - j);
    }

    public String getFormattedDuration() {
        long totalSec = durationMs / 1000L;
        long h = totalSec / 3600L;
        long m = (totalSec % 3600L) / 60L;
        long s = totalSec % 60L;
        if (h > 0) {
            return String.format(Locale.US, "%d:%02d:%02d", h, m, s);
        }
        return String.format(Locale.US, "%d:%02d", m, s);
    }

    public String getFormattedSize() {
        if (sizeBytes < 1024L) {
            return sizeBytes + " B";
        } else if (sizeBytes < 1024L * 1024L) {
            return String.format(Locale.US, "%.0f KB", sizeBytes / 1024.0);
        } else {
            return String.format(Locale.US, "%.1f MB", sizeBytes / (1024.0 * 1024.0));
        }
    }
}
