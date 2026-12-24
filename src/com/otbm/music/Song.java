package com.otbm.music;

import android.net.Uri;
import java.util.Locale;

/**
 * Representa una canción o archivo de audio local (o en SD/USB).
 */
public class Song {
    public final long id;
    public final String originalTitle;
    public String title;
    public final String artist;
    public final String album;
    public final String genre;
    public final long albumId;
    public String folder;
    public String relPath;
    public final String path;
    public final Uri contentUri;
    public final long durationMs;
    public final long sizeBytes;
    public final long dateAdded;
    public final String extension;
    public long lastPosMs;
    public int playCount;
    public long lastPlayedAt;

    public Song(long id, String title, String artist, String album, String genre, long albumId,
                String folder, String relPath, String path,
                Uri contentUri, long durationMs, long sizeBytes, long dateAdded) {
        this.id = id;
        this.originalTitle = (title != null && !title.trim().isEmpty()) ? title.trim() : "Sin título";
        this.title = this.originalTitle;
        this.artist = (artist != null && !artist.trim().isEmpty() && !"<unknown>".equalsIgnoreCase(artist.trim()))
                ? artist.trim() : "Artista desconocido";
        this.album = (album != null && !album.trim().isEmpty() && !"<unknown>".equalsIgnoreCase(album.trim()))
                ? album.trim() : "Álbum desconocido";
        this.genre = (genre != null && !genre.trim().isEmpty() && !"<unknown>".equalsIgnoreCase(genre.trim()))
                ? genre.trim() : "Sin género";
        this.albumId = albumId;
        this.folder = (folder != null && !folder.trim().isEmpty()) ? folder.trim() : "Audio";
        this.relPath = normalizeRelPath(relPath);
        this.path = path != null ? path : "";
        this.contentUri = contentUri;
        this.durationMs = Math.max(0, durationMs);
        this.sizeBytes = Math.max(0, sizeBytes);
        this.dateAdded = dateAdded;
        this.extension = extractExtension(this.path, this.originalTitle);
    }

    public static String extractExtension(String path, String fallbackName) {
        String source = (path != null && !path.isEmpty()) ? path : (fallbackName != null ? fallbackName : "");
        int slash = source.lastIndexOf('/');
        String base = slash >= 0 ? source.substring(slash + 1) : source;
        int dot = base.lastIndexOf('.');
        if (dot >= 0 && dot + 1 < base.length()) {
            return base.substring(dot + 1).toLowerCase(Locale.ROOT);
        }
        return "";
    }

    public static boolean isSupportedAudioExtension(String ext) {
        if (ext == null) return false;
        String e = ext.toLowerCase(Locale.ROOT);
        return e.equals("mp3") || e.equals("flac") || e.equals("aac") || e.equals("m4a")
                || e.equals("ogg") || e.equals("oga") || e.equals("opus") || e.equals("wav")
                || e.equals("wma") || e.equals("aiff") || e.equals("aif") || e.equals("ape")
                || e.equals("wv") || e.equals("mid") || e.equals("midi") || e.equals("xmf")
                || e.equals("amr") || e.equals("3ga") || e.equals("mka");
    }

    /**
     * Formatos que Android suele reproducir sin códecs externos.
     * WMA/APE/WV/AIFF dependen del fabricante o requieren LibVLC.
     */
    public boolean isNativeAndroidCodec() {
        return !(extension.equals("wma") || extension.equals("ape") || extension.equals("wv")
                || extension.equals("aiff") || extension.equals("aif"));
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

    public String getResumeHint() {
        if (lastPosMs >= 5000 && durationMs > 0 && lastPosMs < durationMs - 5000) {
            return "Continuar en " + formatDuration(lastPosMs);
        }
        return "";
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
                String na = a.substring(sa, i).replaceFirst("^0+", "");
                String nb = b.substring(sb, j).replaceFirst("^0+", "");
                if (na.length() != nb.length()) {
                    return na.length() - nb.length();
                }
                int cmp = na.compareTo(nb);
                if (cmp != 0) return cmp;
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

    public static String formatDuration(long ms) {
        long totalSec = Math.max(0, ms / 1000L);
        long h = totalSec / 3600L;
        long m = (totalSec % 3600L) / 60L;
        long s = totalSec % 60L;
        if (h > 0) {
            return String.format(Locale.US, "%d:%02d:%02d", h, m, s);
        }
        return String.format(Locale.US, "%d:%02d", m, s);
    }

    public String getFormattedDuration() {
        return formatDuration(durationMs);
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
