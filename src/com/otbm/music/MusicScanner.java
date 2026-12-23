package com.otbm.music;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.provider.MediaStore;
import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Lee rápidamente todas las canciones y carpetas de audio guardadas en el teléfono
 * (las mismas que ves dentro de Files).
 */
public class MusicScanner {

    public static class FolderGroup {
        public final String name;
        public final String relPath;
        public final List<Song> songs = new ArrayList<>();

        public FolderGroup(String name, String relPath) {
            this.name = name;
            this.relPath = Song.normalizeRelPath(relPath);
        }
    }

    public static boolean isSafeMoveDestination(String relPath) {
        String r = Song.normalizeRelPath(relPath);
        if (r.isEmpty()) return false;
        String lower = r.toLowerCase(java.util.Locale.ROOT);
        return lower.startsWith("music/")
                || lower.startsWith("download/")
                || lower.startsWith("podcasts/")
                || lower.startsWith("audiobooks/")
                || lower.startsWith("alarms/")
                || lower.startsWith("notifications/")
                || lower.startsWith("ringtones/")
                || lower.startsWith("recordings/")
                || lower.startsWith("documents/");
    }

    public static List<Song> scanAllSongs(Context context, int sortMode) {
        List<Song> result = new ArrayList<>();
        Prefs prefs = new Prefs(context);
        ContentResolver resolver = context.getContentResolver();
        Uri collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI;

        List<String> projList = new ArrayList<>();
        projList.add(MediaStore.Audio.Media._ID);
        projList.add(MediaStore.Audio.Media.TITLE);
        projList.add(MediaStore.Audio.Media.DISPLAY_NAME);
        projList.add(MediaStore.Audio.Media.ARTIST);
        projList.add(MediaStore.Audio.Media.DURATION);
        projList.add(MediaStore.Audio.Media.SIZE);
        projList.add(MediaStore.Audio.Media.DATE_ADDED);
        projList.add(MediaStore.Audio.Media.IS_MUSIC);
        projList.add(MediaStore.Audio.Media.DATA);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            projList.add(MediaStore.Audio.Media.RELATIVE_PATH);
        }

        String[] projection = projList.toArray(new String[0]);
        String sortOrder = (sortMode == Prefs.SORT_RECENT)
                ? MediaStore.Audio.Media.DATE_ADDED + " DESC"
                : MediaStore.Audio.Media.TITLE + " COLLATE NOCASE ASC";

        Cursor cursor = null;
        try {
            cursor = resolver.query(collection, projection, null, null, sortOrder);
            if (cursor == null) return result;

            int idCol = cursor.getColumnIndex(MediaStore.Audio.Media._ID);
            int titleCol = cursor.getColumnIndex(MediaStore.Audio.Media.TITLE);
            int displayCol = cursor.getColumnIndex(MediaStore.Audio.Media.DISPLAY_NAME);
            int artistCol = cursor.getColumnIndex(MediaStore.Audio.Media.ARTIST);
            int durCol = cursor.getColumnIndex(MediaStore.Audio.Media.DURATION);
            int sizeCol = cursor.getColumnIndex(MediaStore.Audio.Media.SIZE);
            int dateCol = cursor.getColumnIndex(MediaStore.Audio.Media.DATE_ADDED);
            int isMusicCol = cursor.getColumnIndex(MediaStore.Audio.Media.IS_MUSIC);
            int dataCol = cursor.getColumnIndex(MediaStore.Audio.Media.DATA);
            int relCol = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                    ? cursor.getColumnIndex(MediaStore.Audio.Media.RELATIVE_PATH) : -1;

            while (cursor.moveToNext()) {
                long id = idCol >= 0 ? cursor.getLong(idCol) : 0;
                long dur = durCol >= 0 ? cursor.getLong(durCol) : 0;
                long size = sizeCol >= 0 ? cursor.getLong(sizeCol) : 0;
                int isMusic = isMusicCol >= 0 ? cursor.getInt(isMusicCol) : 1;

                // Omite archivos vacíos o sonidos cortitos del sistema (notificaciones/tonos < 5s)
                if (size <= 0) continue;
                if (isMusic == 0 && dur < 5000) continue;

                String title = titleCol >= 0 ? cursor.getString(titleCol) : null;
                String displayName = displayCol >= 0 ? cursor.getString(displayCol) : null;
                if ((title == null || title.trim().isEmpty()) && displayName != null) {
                    int dot = displayName.lastIndexOf('.');
                    title = dot > 0 ? displayName.substring(0, dot) : displayName;
                }
                // Si el título es muy genérico o numérico de WhatsApp, prefiere nombre de archivo
                if (displayName != null && (title == null || title.equalsIgnoreCase("<unknown>"))) {
                    int dot = displayName.lastIndexOf('.');
                    title = dot > 0 ? displayName.substring(0, dot) : displayName;
                }

                String artist = artistCol >= 0 ? cursor.getString(artistCol) : "";
                long dateAdded = dateCol >= 0 ? cursor.getLong(dateCol) : 0;
                String path = dataCol >= 0 ? cursor.getString(dataCol) : "";
                String relPath = relCol >= 0 ? cursor.getString(relCol) : null;
                if (relPath == null || relPath.trim().isEmpty()) {
                    relPath = deriveRelPathFromFullPath(path);
                }

                String folder = extractFolderName(path, relPath);
                Uri contentUri = ContentUris.withAppendedId(collection, id);

                Song song = new Song(id, title, artist, folder, relPath, path, contentUri, dur, size, dateAdded);
                String customTitle = prefs.getCustomTitle(id);
                if (customTitle != null && !customTitle.trim().isEmpty()) {
                    song.title = customTitle.trim();
                }
                result.add(song);
            }
        } catch (Exception ignored) {
        } finally {
            if (cursor != null) cursor.close();
        }

        if (sortMode == Prefs.SORT_NAME) {
            Collections.sort(result, new Comparator<Song>() {
                @Override
                public int compare(Song a, Song b) {
                    return Song.compareNatural(a.title, b.title);
                }
            });
        }

        return result;
    }

    private static String deriveRelPathFromFullPath(String fullPath) {
        if (fullPath == null || fullPath.isEmpty()) return "";
        String norm = fullPath.replace('\\', '/');
        String marker = "/storage/emulated/0/";
        int idx = norm.indexOf(marker);
        String rel = idx >= 0 ? norm.substring(idx + marker.length()) : norm;
        int lastSlash = rel.lastIndexOf('/');
        return lastSlash >= 0 ? rel.substring(0, lastSlash + 1) : "";
    }

    public static String folderNameFromRelPath(String relPath) {
        String r = Song.normalizeRelPath(relPath);
        if (r.isEmpty()) return "Audio";
        String cleaned = r.endsWith("/") ? r.substring(0, r.length() - 1) : r;
        int slash = cleaned.lastIndexOf('/');
        return slash >= 0 ? cleaned.substring(slash + 1) : cleaned;
    }

    private static String extractFolderName(String fullPath, String relPath) {
        if (fullPath != null && !fullPath.isEmpty()) {
            File parent = new File(fullPath).getParentFile();
            if (parent != null && parent.getName() != null && !parent.getName().isEmpty()) {
                return parent.getName();
            }
        }
        return folderNameFromRelPath(relPath);
    }

    public static List<FolderGroup> groupByFolder(List<Song> songs) {
        Map<String, FolderGroup> map = new HashMap<>();
        for (Song s : songs) {
            String key = s.folder;
            FolderGroup g = map.get(key);
            if (g == null) {
                g = new FolderGroup(key, s.relPath);
                map.put(key, g);
            }
            g.songs.add(s);
        }
        List<FolderGroup> list = new ArrayList<>(map.values());
        Collections.sort(list, new Comparator<FolderGroup>() {
            @Override
            public int compare(FolderGroup a, FolderGroup b) {
                return Song.compareNatural(a.name, b.name);
            }
        });
        return list;
    }
}
