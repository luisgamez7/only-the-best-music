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
import java.util.Locale;
import java.util.Map;

/**
 * Escanea todos los archivos de audio (MP3, FLAC, AAC, M4A, OGG, Opus, WAV,
 * WMA, AIFF, APE, WV, MIDI) en almacenamiento interno, SD y USB,
 * los sincroniza con LibraryDb (SQLite) y los agrupa por Carpeta, Álbum, Artista y Género.
 */
public class MusicScanner {

    public static class FolderGroup {
        public final String name;
        public final String relPath;
        public final String subtitle;
        public final List<Song> songs = new ArrayList<>();

        public FolderGroup(String name, String relPath) {
            this.name = name;
            this.relPath = Song.normalizeRelPath(relPath);
            this.subtitle = "";
        }

        public FolderGroup(String name, String relPath, String subtitle) {
            this.name = name;
            this.relPath = Song.normalizeRelPath(relPath);
            this.subtitle = subtitle != null ? subtitle : "";
        }
    }

    public static boolean isSafeMoveDestination(String relPath) {
        String r = Song.normalizeRelPath(relPath);
        if (r.isEmpty()) return false;
        String lower = r.toLowerCase(Locale.ROOT);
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

        // Mapa opcional de géneros para Android 8-10 (en Android 11+ viene columna GENRE)
        Map<Long, String> genreByAudioId = (Build.VERSION.SDK_INT < Build.VERSION_CODES.R)
                ? loadGenresMapLegacy(resolver) : new HashMap<Long, String>();

        List<String> projList = new ArrayList<>();
        projList.add(MediaStore.Audio.Media._ID);
        projList.add(MediaStore.Audio.Media.TITLE);
        projList.add(MediaStore.Audio.Media.DISPLAY_NAME);
        projList.add(MediaStore.Audio.Media.ARTIST);
        projList.add(MediaStore.Audio.Media.ALBUM);
        projList.add(MediaStore.Audio.Media.ALBUM_ID);
        projList.add(MediaStore.Audio.Media.DURATION);
        projList.add(MediaStore.Audio.Media.SIZE);
        projList.add(MediaStore.Audio.Media.DATE_ADDED);
        projList.add(MediaStore.Audio.Media.IS_MUSIC);
        projList.add(MediaStore.Audio.Media.DATA);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            projList.add(MediaStore.Audio.Media.RELATIVE_PATH);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            projList.add(MediaStore.Audio.Media.GENRE);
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
            int albumCol = cursor.getColumnIndex(MediaStore.Audio.Media.ALBUM);
            int albumIdCol = cursor.getColumnIndex(MediaStore.Audio.Media.ALBUM_ID);
            int durCol = cursor.getColumnIndex(MediaStore.Audio.Media.DURATION);
            int sizeCol = cursor.getColumnIndex(MediaStore.Audio.Media.SIZE);
            int dateCol = cursor.getColumnIndex(MediaStore.Audio.Media.DATE_ADDED);
            int isMusicCol = cursor.getColumnIndex(MediaStore.Audio.Media.IS_MUSIC);
            int dataCol = cursor.getColumnIndex(MediaStore.Audio.Media.DATA);
            int relCol = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                    ? cursor.getColumnIndex(MediaStore.Audio.Media.RELATIVE_PATH) : -1;
            int genreCol = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                    ? cursor.getColumnIndex(MediaStore.Audio.Media.GENRE) : -1;

            while (cursor.moveToNext()) {
                long id = idCol >= 0 ? cursor.getLong(idCol) : 0;
                long dur = durCol >= 0 ? cursor.getLong(durCol) : 0;
                long size = sizeCol >= 0 ? cursor.getLong(sizeCol) : 0;
                int isMusic = isMusicCol >= 0 ? cursor.getInt(isMusicCol) : 1;
                String path = dataCol >= 0 ? cursor.getString(dataCol) : "";
                String displayName = displayCol >= 0 ? cursor.getString(displayCol) : null;
                String ext = Song.extractExtension(path, displayName);

                if (size <= 0) continue;
                // Incluye formatos especiales (FLAC/APE/WV/MIDI/WMA) aunque MediaStore ponga IS_MUSIC=0
                boolean specialFormat = ext.equals("flac") || ext.equals("opus") || ext.equals("wv")
                        || ext.equals("ape") || ext.equals("wma") || ext.equals("aiff")
                        || ext.equals("aif") || ext.equals("mid") || ext.equals("midi");
                if (!specialFormat && isMusic == 0 && dur < 5000) continue;

                String title = titleCol >= 0 ? cursor.getString(titleCol) : null;
                if ((title == null || title.trim().isEmpty()) && displayName != null) {
                    int dot = displayName.lastIndexOf('.');
                    title = dot > 0 ? displayName.substring(0, dot) : displayName;
                }
                if (displayName != null && (title == null || title.equalsIgnoreCase("<unknown>"))) {
                    int dot = displayName.lastIndexOf('.');
                    title = dot > 0 ? displayName.substring(0, dot) : displayName;
                }

                String artist = artistCol >= 0 ? cursor.getString(artistCol) : "";
                String album = albumCol >= 0 ? cursor.getString(albumCol) : "";
                long albumId = albumIdCol >= 0 ? cursor.getLong(albumIdCol) : 0;
                String genre = (genreCol >= 0) ? cursor.getString(genreCol) : genreByAudioId.get(id);
                long dateAdded = dateCol >= 0 ? cursor.getLong(dateCol) : 0;
                String relPath = relCol >= 0 ? cursor.getString(relCol) : null;
                if (relPath == null || relPath.trim().isEmpty()) {
                    relPath = deriveRelPathFromFullPath(path);
                }

                String folder = extractFolderName(path, relPath);
                Uri contentUri = ContentUris.withAppendedId(collection, id);

                Song song = new Song(id, title, artist, album, genre, albumId,
                        folder, relPath, path, contentUri, dur, size, dateAdded);

                // Capa 2 (v5.0): para MP3, priorizar las etiquetas internas TPE1/TIT2
                // (si el usuario desinstaló/reinstaló o cambió el nombre del archivo, recupera el nombre limpio)
                String id3Artist = artist;
                String id3Title = title;
                if ("mp3".equals(song.extension) && path != null && !path.isEmpty()) {
                    Mp3TagEditor.Id3Pair id3 = Mp3TagEditor.readId3ArtistTitle(new File(path));
                    if (id3 != null) {
                        if (!NameCleaner.isUnknownArtist(id3.artist)) id3Artist = id3.artist;
                        if (!NameCleaner.isUnknownTitle(id3.title)) id3Title = id3.title;
                    }
                }

                String customTitle = prefs.getCustomTitle(id);
                if (customTitle != null && !customTitle.trim().isEmpty()) {
                    song.title = customTitle.trim();
                } else if (!NameCleaner.isUnknownArtist(id3Artist) && !NameCleaner.isUnknownTitle(id3Title)
                        && id3Title.equals(NameCleaner.toStrictTitleCase(id3Title))
                        && id3Artist.equals(NameCleaner.toStrictTitleCase(id3Artist))) {
                    // Ya venía escrito con formato limpio dentro del archivo MP3
                    song.title = id3Artist + " - " + id3Title;
                } else if (prefs.isAutoCleanEnabled() && !prefs.isSongAutoCleaned(id)) {
                    // Limpieza automática de canciones nuevas detectadas en carpetas de música/descargas
                    NameCleaner.CleanResult cr = NameCleaner.clean(
                            song.originalTitle, id3Artist, id3Title,
                            displayName != null ? displayName : path,
                            prefs.getCustomCleanRules());
                    if (cr.changed && !cr.displayName.isEmpty()) {
                        song.title = cr.displayName;
                        prefs.setCustomTitle(id, cr.displayName);
                        prefs.saveCleanHistoryEntry(id, song.originalTitle, cr.displayName, cr.artist);
                        prefs.markSongAutoCleaned(id, true);
                    }
                }
                result.add(song);
            }
        } catch (Throwable t) {
            CrashGuard.recordHandledError(context, "Scanner", t);
        } finally {
            if (cursor != null) {
                try { cursor.close(); } catch (Throwable ignored) {}
            }
        }

        // Sincroniza con SQLite para conservar posiciones de reanudación e historial
        try {
            LibraryDb.get(context).syncSongs(result);
        } catch (Throwable t) {
            CrashGuard.recordHandledError(context, "DBSync", t);
        }

        try {
            if (sortMode == Prefs.SORT_ARTIST_TITLE) {
                Collections.sort(result, new Comparator<Song>() {
                    @Override
                    public int compare(Song a, Song b) {
                        return NameCleaner.compareByArtistThenTitle(a.title, a.artist, b.title, b.artist);
                    }
                });
            } else if (sortMode == Prefs.SORT_NAME) {
                Collections.sort(result, new Comparator<Song>() {
                    @Override
                    public int compare(Song a, Song b) {
                        return Song.compareNatural(a.title, b.title);
                    }
                });
            }
        } catch (Throwable ignored) {}

        return result;
    }

    private static Map<Long, String> loadGenresMapLegacy(ContentResolver resolver) {
        Map<Long, String> map = new HashMap<>();
        Cursor gc = null;
        try {
            gc = resolver.query(MediaStore.Audio.Genres.EXTERNAL_CONTENT_URI,
                    new String[]{MediaStore.Audio.Genres._ID, MediaStore.Audio.Genres.NAME},
                    null, null, null);
            if (gc == null) return map;
            while (gc.moveToNext()) {
                long gid = gc.getLong(0);
                String gname = gc.getString(1);
                if (gname == null || gname.trim().isEmpty()) continue;
                Cursor mc = null;
                try {
                    Uri membersUri = MediaStore.Audio.Genres.Members.getContentUri("external", gid);
                    mc = resolver.query(membersUri,
                            new String[]{MediaStore.Audio.Genres.Members.AUDIO_ID}, null, null, null);
                    if (mc != null) {
                        while (mc.moveToNext()) {
                            map.put(mc.getLong(0), gname.trim());
                        }
                    }
                } catch (Exception ignored) {
                } finally {
                    if (mc != null) mc.close();
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (gc != null) gc.close();
        }
        return map;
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
            FolderGroup g = map.get(s.folder);
            if (g == null) {
                g = new FolderGroup(s.folder, s.relPath);
                map.put(s.folder, g);
            }
            g.songs.add(s);
        }
        return sortGroups(map);
    }

    public static List<FolderGroup> groupByAlbum(List<Song> songs) {
        Map<String, FolderGroup> map = new HashMap<>();
        for (Song s : songs) {
            FolderGroup g = map.get(s.album);
            if (g == null) {
                g = new FolderGroup(s.album, "", s.artist);
                map.put(s.album, g);
            }
            g.songs.add(s);
        }
        return sortGroups(map);
    }

    public static List<FolderGroup> groupByArtist(List<Song> songs) {
        Map<String, FolderGroup> map = new HashMap<>();
        for (Song s : songs) {
            FolderGroup g = map.get(s.artist);
            if (g == null) {
                g = new FolderGroup(s.artist, "");
                map.put(s.artist, g);
            }
            g.songs.add(s);
        }
        return sortGroups(map);
    }

    public static List<FolderGroup> groupByGenre(List<Song> songs) {
        Map<String, FolderGroup> map = new HashMap<>();
        for (Song s : songs) {
            FolderGroup g = map.get(s.genre);
            if (g == null) {
                g = new FolderGroup(s.genre, "");
                map.put(s.genre, g);
            }
            g.songs.add(s);
        }
        return sortGroups(map);
    }

    private static List<FolderGroup> sortGroups(Map<String, FolderGroup> map) {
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
