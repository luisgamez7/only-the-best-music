package com.otbm.music;

import android.content.ContentUris;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.MediaStore;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Modelo y escáner de videos locales (MP4, MKV, AVI, MOV, TS, M2TS, WebM e ISO de DVD).
 */
public class VideoItem {
    public final long id;
    public final String originalTitle;
    public String title;
    public final String folder;
    public final String path;
    public final Uri contentUri;
    public final long durationMs;
    public final long sizeBytes;
    public final int width;
    public final int height;
    public final String extension;

    public VideoItem(long id, String title, String folder, String path, Uri contentUri,
                     long durationMs, long sizeBytes, int width, int height) {
        this.id = id;
        String clean = (title != null && !title.trim().isEmpty()) ? title.trim() : "Video";
        this.originalTitle = clean;
        this.title = clean;
        this.folder = (folder != null && !folder.trim().isEmpty()) ? folder.trim() : "Videos";
        this.path = path != null ? path : "";
        this.contentUri = contentUri;
        this.durationMs = Math.max(0, durationMs);
        this.sizeBytes = Math.max(0, sizeBytes);
        this.width = Math.max(0, width);
        this.height = Math.max(0, height);
        int dot = this.path.lastIndexOf('.');
        this.extension = dot >= 0 ? this.path.substring(dot + 1).toLowerCase(Locale.ROOT) : "";
    }

    public boolean isIso() {
        return "iso".equals(extension);
    }

    public String getFormattedDuration() {
        long s = durationMs / 1000L;
        long h = s / 3600L;
        long m = (s % 3600L) / 60L;
        long sec = s % 60L;
        if (h > 0) return String.format(Locale.US, "%d:%02d:%02d", h, m, sec);
        return String.format(Locale.US, "%d:%02d", m, sec);
    }

    public String getResolutionLabel() {
        if (width > 0 && height > 0) return width + "×" + height;
        return "";
    }

    public static List<VideoItem> scanAll(Context context) {
        List<VideoItem> list = new ArrayList<>();
        String[] proj = {
                MediaStore.Video.Media._ID,
                MediaStore.Video.Media.TITLE,
                MediaStore.Video.Media.DISPLAY_NAME,
                MediaStore.Video.Media.DATA,
                MediaStore.Video.Media.DURATION,
                MediaStore.Video.Media.SIZE,
                MediaStore.Video.Media.WIDTH,
                MediaStore.Video.Media.HEIGHT
        };
        Cursor c = null;
        try {
            c = context.getContentResolver().query(
                    MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                    proj, null, null,
                    MediaStore.Video.Media.DATE_ADDED + " DESC");
            if (c != null) {
                while (c.moveToNext()) {
                    long id = c.getLong(0);
                    String title = c.getString(1);
                    String disp = c.getString(2);
                    String path = c.getString(3);
                    long dur = c.getLong(4);
                    long size = c.getLong(5);
                    int w = c.getInt(6);
                    int h = c.getInt(7);
                    String folder = "Videos";
                    if (path != null && !path.isEmpty()) {
                        File f = new File(path);
                        if (f.getParentFile() != null) folder = f.getParentFile().getName();
                    }
                    String shownTitle = (title != null && !title.trim().isEmpty()) ? title : disp;
                    Uri uri = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id);
                    list.add(new VideoItem(id, shownTitle, folder, path, uri, dur, size, w, h));
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.close();
        }
        return list;
    }
}
