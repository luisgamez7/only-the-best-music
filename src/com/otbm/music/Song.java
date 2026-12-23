package com.otbm.music;

import android.net.Uri;
import java.util.Locale;

/**
 * Representa una canción guardada en el teléfono.
 */
public class Song {
    public final long id;
    public final String title;
    public final String artist;
    public final String folder;
    public final String path;
    public final Uri contentUri;
    public final long durationMs;
    public final long sizeBytes;
    public final long dateAdded;

    public Song(long id, String title, String artist, String folder, String path,
                Uri contentUri, long durationMs, long sizeBytes, long dateAdded) {
        this.id = id;
        this.title = (title != null && !title.trim().isEmpty()) ? title.trim() : "Sin título";
        this.artist = (artist != null && !artist.trim().isEmpty() && !"<unknown>".equalsIgnoreCase(artist.trim()))
                ? artist.trim() : "Artista desconocido";
        this.folder = (folder != null && !folder.trim().isEmpty()) ? folder.trim() : "Audio";
        this.path = path != null ? path : "";
        this.contentUri = contentUri;
        this.durationMs = Math.max(0, durationMs);
        this.sizeBytes = Math.max(0, sizeBytes);
        this.dateAdded = dateAdded;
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
