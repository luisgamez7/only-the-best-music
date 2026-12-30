package com.otbm.music;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.net.Uri;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Base de datos SQLite local para la biblioteca de medios:
 * - Guarda canciones, álbumes, artistas, géneros y carpetas.
 * - Guarda la posición exacta de cada canción (continuar donde iba).
 * - Guarda el historial de reproducción.
 * - Guarda tus listas de reproducción personalizadas (compatibles con M3U/PLS).
 */
public class LibraryDb extends SQLiteOpenHelper {
    private static final String DB_NAME = "otbm_library.db";
    private static final int DB_VERSION = 6;

    private static LibraryDb instance;

    public static class PlaylistInfo {
        public final long id;
        public String name;
        public final long createdAt;
        public int songCount;

        public PlaylistInfo(long id, String name, long createdAt, int songCount) {
            this.id = id;
            this.name = name;
            this.createdAt = createdAt;
            this.songCount = songCount;
        }
    }

    public static class HistoryEntry {
        public final long songId;
        public final long playedAt;

        public HistoryEntry(long songId, long playedAt) {
            this.songId = songId;
            this.playedAt = playedAt;
        }
    }

    public static synchronized LibraryDb get(Context context) {
        if (instance == null) {
            instance = new LibraryDb(context.getApplicationContext());
        }
        return instance;
    }

    private LibraryDb(Context context) {
        super(context, DB_NAME, null, DB_VERSION);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS songs ("
                + "id INTEGER PRIMARY KEY,"
                + "original_title TEXT,"
                + "title TEXT,"
                + "artist TEXT,"
                + "album TEXT,"
                + "genre TEXT,"
                + "album_id INTEGER,"
                + "folder TEXT,"
                + "rel_path TEXT,"
                + "path TEXT,"
                + "uri TEXT,"
                + "duration_ms INTEGER,"
                + "size_bytes INTEGER,"
                + "date_added INTEGER,"
                + "last_pos_ms INTEGER DEFAULT 0,"
                + "play_count INTEGER DEFAULT 0,"
                + "last_played_at INTEGER DEFAULT 0"
                + ")");
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_songs_title ON songs(title)");
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_songs_artist ON songs(artist)");
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_songs_album ON songs(album)");
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_songs_genre ON songs(genre)");

        db.execSQL("CREATE TABLE IF NOT EXISTS history ("
                + "row_id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "song_id INTEGER,"
                + "played_at INTEGER"
                + ")");
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_history_time ON history(played_at DESC)");

        db.execSQL("CREATE TABLE IF NOT EXISTS playlists ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "name TEXT NOT NULL,"
                + "created_at INTEGER"
                + ")");

        db.execSQL("CREATE TABLE IF NOT EXISTS playlist_items ("
                + "playlist_id INTEGER,"
                + "position INTEGER,"
                + "song_id INTEGER,"
                + "song_path TEXT,"
                + "PRIMARY KEY (playlist_id, position)"
                + ")");

        createStreamsTable(db);
        createBookmarksTable(db);
        createReplayGainTable(db);
        createV32Tables(db);
    }

    private void createStreamsTable(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS streams ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "name TEXT,"
                + "url TEXT,"
                + "kind TEXT,"
                + "created_at INTEGER"
                + ")");
    }

    private void createBookmarksTable(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS bookmarks ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "song_id INTEGER,"
                + "pos_ms INTEGER,"
                + "note TEXT,"
                + "created_at INTEGER"
                + ")");
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_bookmarks_song ON bookmarks(song_id)");
    }

    private void createReplayGainTable(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS replay_gain ("
                + "song_id INTEGER PRIMARY KEY,"
                + "track_gain_db REAL,"
                + "album_gain_db REAL,"
                + "peak REAL,"
                + "source TEXT,"
                + "updated_at INTEGER"
                + ")");
    }

    private void createV32Tables(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS eq_profiles_song ("
                + "song_id INTEGER PRIMARY KEY,"
                + "bands TEXT,"
                + "preamp_db REAL,"
                + "label TEXT,"
                + "updated_at INTEGER"
                + ")");
        db.execSQL("CREATE TABLE IF NOT EXISTS eq_profiles_genre ("
                + "genre TEXT PRIMARY KEY,"
                + "bands TEXT,"
                + "preamp_db REAL,"
                + "label TEXT,"
                + "updated_at INTEGER"
                + ")");
        db.execSQL("CREATE TABLE IF NOT EXISTS lyrics_index ("
                + "song_id INTEGER PRIMARY KEY,"
                + "lyrics_text TEXT,"
                + "source TEXT,"
                + "updated_at INTEGER"
                + ")");
        db.execSQL("CREATE TABLE IF NOT EXISTS audio_fp ("
                + "song_id INTEGER PRIMARY KEY,"
                + "fp TEXT,"
                + "updated_at INTEGER"
                + ")");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        createStreamsTable(db);
        createBookmarksTable(db);
        createReplayGainTable(db);
        createV32Tables(db);
    }

    /**
     * Sincroniza la biblioteca con los archivos escaneados conservando
     * la posición guardada (last_pos_ms), play_count y last_played_at.
     */
    public void syncSongs(List<Song> scanned) {
        if (scanned == null) return;
        SQLiteDatabase db = null;
        try {
            db = getWritableDatabase();
        } catch (Throwable ignored) {
            return;
        }
        if (db == null) return;

        Map<Long, long[]> stats = new HashMap<>();
        Cursor c = null;
        try {
            c = db.rawQuery("SELECT id, last_pos_ms, play_count, last_played_at FROM songs", null);
            while (c.moveToNext()) {
                stats.put(c.getLong(0), new long[]{c.getLong(1), c.getInt(2), c.getLong(3)});
            }
        } catch (Throwable ignored) {
        } finally {
            if (c != null) {
                try { c.close(); } catch (Throwable ignored) {}
            }
        }

        boolean inTx = false;
        try {
            db.beginTransaction();
            inTx = true;
            for (Song s : scanned) {
                if (s == null) continue;
                long[] st = stats.get(s.id);
                if (st != null) {
                    s.lastPosMs = st[0];
                    s.playCount = (int) st[1];
                    s.lastPlayedAt = st[2];
                }
                ContentValues cv = new ContentValues();
                cv.put("id", s.id);
                cv.put("original_title", s.originalTitle);
                cv.put("title", s.title);
                cv.put("artist", s.artist);
                cv.put("album", s.album);
                cv.put("genre", s.genre);
                cv.put("album_id", s.albumId);
                cv.put("folder", s.folder);
                cv.put("rel_path", s.relPath);
                cv.put("path", s.path);
                cv.put("uri", s.contentUri != null ? s.contentUri.toString() : "");
                cv.put("duration_ms", s.durationMs);
                cv.put("size_bytes", s.sizeBytes);
                cv.put("date_added", s.dateAdded);
                cv.put("last_pos_ms", s.lastPosMs);
                cv.put("play_count", s.playCount);
                cv.put("last_played_at", s.lastPlayedAt);
                db.insertWithOnConflict("songs", null, cv, SQLiteDatabase.CONFLICT_REPLACE);
            }
            db.setTransactionSuccessful();
        } catch (Throwable ignored) {
        } finally {
            if (inTx) {
                try { db.endTransaction(); } catch (Throwable ignored) {}
            }
        }
    }

    public List<Song> loadCachedSongs() {
        List<Song> list = new ArrayList<>();
        Cursor c = null;
        try {
            SQLiteDatabase db = getReadableDatabase();
            c = db.rawQuery("SELECT id, original_title, title, artist, album, genre, album_id, "
                    + "folder, rel_path, path, uri, duration_ms, size_bytes, date_added, "
                    + "last_pos_ms, play_count, last_played_at FROM songs", null);
            while (c.moveToNext()) {
                String uriStr = c.getString(10);
                Uri uri = (uriStr != null && !uriStr.isEmpty()) ? Uri.parse(uriStr) : Uri.EMPTY;
                Song s = new Song(
                        c.getLong(0), c.getString(1), c.getString(3), c.getString(4),
                        c.getString(5), c.getLong(6), c.getString(7), c.getString(8),
                        c.getString(9), uri, c.getLong(11), c.getLong(12), c.getLong(13));
                String customTitle = c.getString(2);
                if (customTitle != null && !customTitle.trim().isEmpty()) {
                    s.title = customTitle.trim();
                }
                s.lastPosMs = c.getLong(14);
                s.playCount = c.getInt(15);
                s.lastPlayedAt = c.getLong(16);
                list.add(s);
            }
        } catch (Throwable ignored) {
        } finally {
            if (c != null) {
                try { c.close(); } catch (Throwable ignored) {}
            }
        }
        return list;
    }

    public void updateSongPosition(long songId, long posMs) {
        try {
            SQLiteDatabase db = getWritableDatabase();
            ContentValues cv = new ContentValues();
            cv.put("last_pos_ms", Math.max(0, posMs));
            db.update("songs", cv, "id=?", new String[]{String.valueOf(songId)});
        } catch (Exception ignored) {}
    }

    public long getSongPosition(long songId) {
        Cursor c = null;
        try {
            SQLiteDatabase db = getReadableDatabase();
            c = db.rawQuery("SELECT last_pos_ms FROM songs WHERE id=?",
                    new String[]{String.valueOf(songId)});
            if (c.moveToFirst()) return c.getLong(0);
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.close();
        }
        return 0;
    }

    public void updateSongTitle(long songId, String newTitle) {
        try {
            SQLiteDatabase db = getWritableDatabase();
            ContentValues cv = new ContentValues();
            cv.put("title", newTitle);
            db.update("songs", cv, "id=?", new String[]{String.valueOf(songId)});
        } catch (Exception ignored) {}
    }

    public void recordPlayHistory(long songId) {
        long now = System.currentTimeMillis();
        try {
            SQLiteDatabase db = getWritableDatabase();
            ContentValues h = new ContentValues();
            h.put("song_id", songId);
            h.put("played_at", now);
            db.insert("history", null, h);
            // Conserva los últimos 5.000 eventos (~150 KB) para estadísticas del mes y del año
            db.execSQL("DELETE FROM history WHERE row_id NOT IN "
                    + "(SELECT row_id FROM history ORDER BY played_at DESC LIMIT 5000)");
            db.execSQL("UPDATE songs SET play_count = play_count + 1, last_played_at = ? WHERE id = ?",
                    new Object[]{now, songId});
        } catch (Exception ignored) {}
    }

    public List<HistoryEntry> loadHistory(int limit) {
        List<HistoryEntry> list = new ArrayList<>();
        Cursor c = null;
        try {
            SQLiteDatabase db = getReadableDatabase();
            c = db.rawQuery("SELECT song_id, MAX(played_at) AS lp FROM history "
                    + "GROUP BY song_id ORDER BY lp DESC LIMIT ?",
                    new String[]{String.valueOf(limit)});
            while (c.moveToNext()) {
                list.add(new HistoryEntry(c.getLong(0), c.getLong(1)));
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.close();
        }
        return list;
    }

    public void clearHistory() {
        try {
            getWritableDatabase().delete("history", null, null);
        } catch (Exception ignored) {}
    }

    // ---- Listas de reproducción ----
    public long createPlaylist(String name) {
        ContentValues cv = new ContentValues();
        cv.put("name", name.trim());
        cv.put("created_at", System.currentTimeMillis());
        return getWritableDatabase().insert("playlists", null, cv);
    }

    public void renamePlaylist(long playlistId, String newName) {
        ContentValues cv = new ContentValues();
        cv.put("name", newName.trim());
        getWritableDatabase().update("playlists", cv, "id=?", new String[]{String.valueOf(playlistId)});
    }

    public void deletePlaylist(long playlistId) {
        SQLiteDatabase db = getWritableDatabase();
        db.delete("playlist_items", "playlist_id=?", new String[]{String.valueOf(playlistId)});
        db.delete("playlists", "id=?", new String[]{String.valueOf(playlistId)});
    }

    public List<PlaylistInfo> loadPlaylists() {
        List<PlaylistInfo> list = new ArrayList<>();
        Cursor c = null;
        try {
            SQLiteDatabase db = getReadableDatabase();
            c = db.rawQuery("SELECT p.id, p.name, p.created_at, COUNT(i.song_id) "
                    + "FROM playlists p LEFT JOIN playlist_items i ON p.id = i.playlist_id "
                    + "GROUP BY p.id ORDER BY p.name COLLATE NOCASE ASC", null);
            while (c.moveToNext()) {
                list.add(new PlaylistInfo(c.getLong(0), c.getString(1), c.getLong(2), c.getInt(3)));
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.close();
        }
        return list;
    }

    public void setPlaylistSongs(long playlistId, List<Song> songs) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            db.delete("playlist_items", "playlist_id=?", new String[]{String.valueOf(playlistId)});
            for (int i = 0; i < songs.size(); i++) {
                Song s = songs.get(i);
                ContentValues cv = new ContentValues();
                cv.put("playlist_id", playlistId);
                cv.put("position", i);
                cv.put("song_id", s.id);
                cv.put("song_path", s.path);
                db.insert("playlist_items", null, cv);
            }
            db.setTransactionSuccessful();
        } catch (Exception ignored) {
        } finally {
            db.endTransaction();
        }
    }

    public void addSongsToPlaylist(long playlistId, List<Song> toAdd) {
        List<Long> existing = loadPlaylistSongIds(playlistId);
        SQLiteDatabase db = getWritableDatabase();
        int pos = existing.size();
        db.beginTransaction();
        try {
            for (Song s : toAdd) {
                if (existing.contains(s.id)) continue;
                ContentValues cv = new ContentValues();
                cv.put("playlist_id", playlistId);
                cv.put("position", pos++);
                cv.put("song_id", s.id);
                cv.put("song_path", s.path);
                db.insert("playlist_items", null, cv);
                existing.add(s.id);
            }
            db.setTransactionSuccessful();
        } catch (Exception ignored) {
        } finally {
            db.endTransaction();
        }
    }

    public List<Long> loadPlaylistSongIds(long playlistId) {
        List<Long> ids = new ArrayList<>();
        Cursor c = null;
        try {
            SQLiteDatabase db = getReadableDatabase();
            c = db.rawQuery("SELECT song_id FROM playlist_items WHERE playlist_id=? ORDER BY position ASC",
                    new String[]{String.valueOf(playlistId)});
            while (c.moveToNext()) {
                ids.add(c.getLong(0));
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.close();
        }
        return ids;
    }

    // ---- Streams de red / radio / FTP / SMB (Bloque 5) ----
    public static class StreamItem {
        public final long id;
        public final String name;
        public final String url;
        public final String kind; // "stream", "ftp", "smb"
        public StreamItem(long id, String name, String url, String kind) {
            this.id = id;
            this.name = name;
            this.url = url;
            this.kind = kind;
        }
    }

    public List<StreamItem> loadStreams() {
        List<StreamItem> res = new ArrayList<>();
        Cursor c = null;
        try {
            SQLiteDatabase db = getReadableDatabase();
            createStreamsTable(db);
            c = db.rawQuery("SELECT id, name, url, kind FROM streams ORDER BY id DESC", null);
            while (c.moveToNext()) {
                res.add(new StreamItem(c.getLong(0), c.getString(1), c.getString(2), c.getString(3)));
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.close();
        }
        return res;
    }

    public long addStream(String name, String url, String kind) {
        SQLiteDatabase db = getWritableDatabase();
        createStreamsTable(db);
        ContentValues cv = new ContentValues();
        cv.put("name", name == null || name.trim().isEmpty() ? url : name.trim());
        cv.put("url", url == null ? "" : url.trim());
        cv.put("kind", kind == null ? "stream" : kind);
        cv.put("created_at", System.currentTimeMillis());
        return db.insert("streams", null, cv);
    }

    public void deleteStream(long id) {
        SQLiteDatabase db = getWritableDatabase();
        db.delete("streams", "id=?", new String[]{String.valueOf(id)});
    }

    // ---- Estadísticas y diagnóstico (v2.7) ----
    public static class TopPlayedEntry {
        public final long songId;
        public final int playCount;
        public TopPlayedEntry(long songId, int playCount) {
            this.songId = songId;
            this.playCount = playCount;
        }
    }

    public List<TopPlayedEntry> loadTopPlayed(int limit) {
        List<TopPlayedEntry> res = new ArrayList<>();
        Cursor c = null;
        try {
            SQLiteDatabase db = getReadableDatabase();
            c = db.rawQuery("SELECT id, play_count FROM songs WHERE play_count > 0 ORDER BY play_count DESC, last_played_at DESC LIMIT ?",
                    new String[]{String.valueOf(Math.max(1, limit))});
            while (c.moveToNext()) {
                res.add(new TopPlayedEntry(c.getLong(0), c.getInt(1)));
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.close();
        }
        return res;
    }

    // ---- Marcadores con nota en canciones (v3.0) ----
    public static class BookmarkItem {
        public final long id;
        public final long songId;
        public final int posMs;
        public final String note;
        public final long createdAt;

        public BookmarkItem(long id, long songId, int posMs, String note, long createdAt) {
            this.id = id;
            this.songId = songId;
            this.posMs = posMs;
            this.note = note;
            this.createdAt = createdAt;
        }
    }

    public List<BookmarkItem> loadBookmarks(long songId) {
        List<BookmarkItem> res = new ArrayList<>();
        Cursor c = null;
        try {
            SQLiteDatabase db = getReadableDatabase();
            createBookmarksTable(db);
            c = db.rawQuery("SELECT id, song_id, pos_ms, note, created_at FROM bookmarks "
                    + "WHERE song_id=? ORDER BY pos_ms ASC", new String[]{String.valueOf(songId)});
            while (c.moveToNext()) {
                res.add(new BookmarkItem(c.getLong(0), c.getLong(1), c.getInt(2), c.getString(3), c.getLong(4)));
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.close();
        }
        return res;
    }

    public long addBookmark(long songId, int posMs, String note) {
        SQLiteDatabase db = getWritableDatabase();
        createBookmarksTable(db);
        ContentValues cv = new ContentValues();
        cv.put("song_id", songId);
        cv.put("pos_ms", Math.max(0, posMs));
        cv.put("note", (note == null || note.trim().isEmpty()) ? "Marcador" : note.trim());
        cv.put("created_at", System.currentTimeMillis());
        return db.insert("bookmarks", null, cv);
    }

    public void deleteBookmark(long id) {
        try {
            getWritableDatabase().delete("bookmarks", "id=?", new String[]{String.valueOf(id)});
        } catch (Exception ignored) {}
    }

    // ---- ReplayGain (v3.1 — Bloque 1) ----
    public ReplayGainHelper.GainInfo getReplayGain(long songId) {
        Cursor c = null;
        try {
            SQLiteDatabase db = getReadableDatabase();
            createReplayGainTable(db);
            c = db.rawQuery("SELECT track_gain_db, album_gain_db, peak, source FROM replay_gain WHERE song_id=?",
                    new String[]{String.valueOf(songId)});
            if (c.moveToFirst()) {
                return new ReplayGainHelper.GainInfo(c.getFloat(0), c.getFloat(1), c.getFloat(2), c.getString(3));
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.close();
        }
        return null;
    }

    public void saveReplayGain(long songId, ReplayGainHelper.GainInfo info) {
        if (songId <= 0 || info == null) return;
        try {
            SQLiteDatabase db = getWritableDatabase();
            createReplayGainTable(db);
            ContentValues cv = new ContentValues();
            cv.put("song_id", songId);
            cv.put("track_gain_db", info.trackGainDb);
            cv.put("album_gain_db", info.albumGainDb);
            cv.put("peak", info.peak);
            cv.put("source", info.source);
            cv.put("updated_at", System.currentTimeMillis());
            db.insertWithOnConflict("replay_gain", null, cv, SQLiteDatabase.CONFLICT_REPLACE);
        } catch (Exception ignored) {}
    }

    public int countReplayGainEntries() {
        Cursor c = null;
        try {
            SQLiteDatabase db = getReadableDatabase();
            createReplayGainTable(db);
            c = db.rawQuery("SELECT COUNT(*) FROM replay_gain", null);
            if (c.moveToFirst()) return c.getInt(0);
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.close();
        }
        return 0;
    }

    // ---- Perfiles EQ por canción/género e índice de letras (v3.2 — Bloque 2) ----
    public static class EqProfileEntry {
        public final String key; // song_id como String o nombre de género normalizado
        public final String label;
        public final short[] bands10;
        public final float preampDb;
        public final boolean isSong;

        public EqProfileEntry(String key, String label, short[] bands10, float preampDb, boolean isSong) {
            this.key = key;
            this.label = label;
            this.bands10 = bands10;
            this.preampDb = preampDb;
            this.isSong = isSong;
        }
    }

    private static String encodeBands(short[] bands) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 10; i++) {
            if (i > 0) sb.append(',');
            sb.append(bands != null && i < bands.length ? bands[i] : 0);
        }
        return sb.toString();
    }

    private static short[] decodeBands(String raw) {
        short[] res = new short[10];
        if (raw == null || raw.isEmpty()) return res;
        String[] parts = raw.split(",");
        for (int i = 0; i < 10 && i < parts.length; i++) {
            try { res[i] = Short.parseShort(parts[i].trim()); } catch (NumberFormatException ignored) {}
        }
        return res;
    }

    public void saveSongEqProfile(long songId, String label, short[] bands10, float preampDb) {
        if (songId <= 0) return;
        try {
            SQLiteDatabase db = getWritableDatabase();
            createV32Tables(db);
            ContentValues cv = new ContentValues();
            cv.put("song_id", songId);
            cv.put("bands", encodeBands(bands10));
            cv.put("preamp_db", preampDb);
            cv.put("label", label == null ? "" : label);
            cv.put("updated_at", System.currentTimeMillis());
            db.insertWithOnConflict("eq_profiles_song", null, cv, SQLiteDatabase.CONFLICT_REPLACE);
        } catch (Exception ignored) {}
    }

    public EqProfileEntry getSongEqProfile(long songId) {
        Cursor c = null;
        try {
            SQLiteDatabase db = getReadableDatabase();
            createV32Tables(db);
            c = db.rawQuery("SELECT label, bands, preamp_db FROM eq_profiles_song WHERE song_id=?",
                    new String[]{String.valueOf(songId)});
            if (c.moveToFirst()) {
                return new EqProfileEntry(String.valueOf(songId), c.getString(0),
                        decodeBands(c.getString(1)), c.getFloat(2), true);
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.close();
        }
        return null;
    }

    public void deleteSongEqProfile(long songId) {
        try {
            getWritableDatabase().delete("eq_profiles_song", "song_id=?", new String[]{String.valueOf(songId)});
        } catch (Exception ignored) {}
    }

    public void saveGenreEqProfile(String genre, short[] bands10, float preampDb) {
        if (genre == null || genre.trim().isEmpty()) return;
        String key = genre.trim().toLowerCase(java.util.Locale.ROOT);
        try {
            SQLiteDatabase db = getWritableDatabase();
            createV32Tables(db);
            ContentValues cv = new ContentValues();
            cv.put("genre", key);
            cv.put("bands", encodeBands(bands10));
            cv.put("preamp_db", preampDb);
            cv.put("label", genre.trim());
            cv.put("updated_at", System.currentTimeMillis());
            db.insertWithOnConflict("eq_profiles_genre", null, cv, SQLiteDatabase.CONFLICT_REPLACE);
        } catch (Exception ignored) {}
    }

    public EqProfileEntry getGenreEqProfile(String genre) {
        if (genre == null || genre.trim().isEmpty()) return null;
        String key = genre.trim().toLowerCase(java.util.Locale.ROOT);
        Cursor c = null;
        try {
            SQLiteDatabase db = getReadableDatabase();
            createV32Tables(db);
            c = db.rawQuery("SELECT label, bands, preamp_db FROM eq_profiles_genre WHERE genre=?",
                    new String[]{key});
            if (c.moveToFirst()) {
                return new EqProfileEntry(key, c.getString(0),
                        decodeBands(c.getString(1)), c.getFloat(2), false);
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.close();
        }
        return null;
    }

    public void deleteGenreEqProfile(String genre) {
        if (genre == null) return;
        String key = genre.trim().toLowerCase(java.util.Locale.ROOT);
        try {
            getWritableDatabase().delete("eq_profiles_genre", "genre=?", new String[]{key});
        } catch (Exception ignored) {}
    }

    public List<EqProfileEntry> listAllEqProfiles() {
        List<EqProfileEntry> out = new ArrayList<>();
        Cursor c = null;
        try {
            SQLiteDatabase db = getReadableDatabase();
            createV32Tables(db);
            c = db.rawQuery("SELECT song_id, label, bands, preamp_db FROM eq_profiles_song ORDER BY updated_at DESC", null);
            while (c.moveToNext()) {
                out.add(new EqProfileEntry(String.valueOf(c.getLong(0)), c.getString(1),
                        decodeBands(c.getString(2)), c.getFloat(3), true));
            }
            c.close();
            c = db.rawQuery("SELECT genre, label, bands, preamp_db FROM eq_profiles_genre ORDER BY label COLLATE NOCASE ASC", null);
            while (c.moveToNext()) {
                out.add(new EqProfileEntry(c.getString(0), c.getString(1),
                        decodeBands(c.getString(2)), c.getFloat(3), false));
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.close();
        }
        return out;
    }

    public void saveLyricsIndex(long songId, String plainText, String source) {
        if (songId <= 0 || plainText == null || plainText.trim().isEmpty()) return;
        try {
            SQLiteDatabase db = getWritableDatabase();
            createV32Tables(db);
            ContentValues cv = new ContentValues();
            cv.put("song_id", songId);
            cv.put("lyrics_text", plainText);
            cv.put("source", source == null ? "" : source);
            cv.put("updated_at", System.currentTimeMillis());
            db.insertWithOnConflict("lyrics_index", null, cv, SQLiteDatabase.CONFLICT_REPLACE);
        } catch (Exception ignored) {}
    }

    public int countIndexedLyrics() {
        Cursor c = null;
        try {
            SQLiteDatabase db = getReadableDatabase();
            createV32Tables(db);
            c = db.rawQuery("SELECT COUNT(*) FROM lyrics_index", null);
            if (c.moveToFirst()) return c.getInt(0);
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.close();
        }
        return 0;
    }

    public Map<Long, String> loadAllIndexedLyrics() {
        Map<Long, String> out = new HashMap<>();
        Cursor c = null;
        try {
            SQLiteDatabase db = getReadableDatabase();
            createV32Tables(db);
            c = db.rawQuery("SELECT song_id, lyrics_text FROM lyrics_index", null);
            while (c.moveToNext()) {
                out.put(c.getLong(0), c.getString(1));
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.close();
        }
        return out;
    }

    // ---- Huellas acústicas de audio y edición de metadatos en lote (v3.4 — Bloque 4) ----
    public float[] getAudioFingerprint(long songId) {
        Cursor c = null;
        try {
            SQLiteDatabase db = getReadableDatabase();
            createV32Tables(db);
            c = db.rawQuery("SELECT fp FROM audio_fp WHERE song_id=?", new String[]{String.valueOf(songId)});
            if (c.moveToFirst()) {
                String raw = c.getString(0);
                if (raw == null || raw.isEmpty()) return null;
                String[] parts = raw.split(",");
                float[] out = new float[parts.length];
                for (int i = 0; i < parts.length; i++) out[i] = Float.parseFloat(parts[i]);
                return out;
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.close();
        }
        return null;
    }

    public void saveAudioFingerprint(long songId, float[] fp) {
        if (songId <= 0 || fp == null || fp.length == 0) return;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < fp.length; i++) {
            if (i > 0) sb.append(',');
            sb.append(String.format(java.util.Locale.US, "%.4f", fp[i]));
        }
        try {
            SQLiteDatabase db = getWritableDatabase();
            createV32Tables(db);
            ContentValues cv = new ContentValues();
            cv.put("song_id", songId);
            cv.put("fp", sb.toString());
            cv.put("updated_at", System.currentTimeMillis());
            db.insertWithOnConflict("audio_fp", null, cv, SQLiteDatabase.CONFLICT_REPLACE);
        } catch (Exception ignored) {}
    }

    public void updateSongMetadataLocal(long songId, String artist, String album, String genre) {
        if (songId <= 0) return;
        try {
            ContentValues cv = new ContentValues();
            if (artist != null && !artist.isEmpty()) cv.put("artist", artist);
            if (album != null && !album.isEmpty()) cv.put("album", album);
            if (genre != null && !genre.isEmpty()) cv.put("genre", genre);
            if (cv.size() > 0) {
                getWritableDatabase().update("songs", cv, "id=?", new String[]{String.valueOf(songId)});
            }
        } catch (Exception ignored) {}
    }

    // ---- Estadísticas detalladas (Mes / Año / Todo) y respaldo de marcadores (v3.5 — Bloque 5) ----
    public static class ArtistStat {
        public final String artist;
        public final int plays;
        public final long listenMs;
        public ArtistStat(String artist, int plays, long listenMs) {
            this.artist = artist;
            this.plays = plays;
            this.listenMs = listenMs;
        }
    }

    public static class ListeningStats {
        public int totalPlays;
        public long totalListenMs;
        public List<TopPlayedEntry> topSongs = new ArrayList<>();
        public List<ArtistStat> topArtists = new ArrayList<>();
    }

    public ListeningStats computeListeningStats(long sinceMs) {
        ListeningStats st = new ListeningStats();
        Cursor c = null;
        try {
            SQLiteDatabase db = getReadableDatabase();
            String sql = "SELECT h.song_id, COUNT(*), COALESCE(s.duration_ms, 0), COALESCE(s.artist, 'Artista desconocido') "
                    + "FROM history h LEFT JOIN songs s ON h.song_id = s.id "
                    + "WHERE h.played_at >= ? GROUP BY h.song_id ORDER BY COUNT(*) DESC";
            c = db.rawQuery(sql, new String[]{String.valueOf(Math.max(0L, sinceMs))});
            Map<String, long[]> artistTotals = new HashMap<>();
            while (c.moveToNext()) {
                long songId = c.getLong(0);
                int cnt = c.getInt(1);
                long dur = c.getLong(2);
                String artist = c.getString(3);
                if (artist == null || artist.trim().isEmpty()) artist = "Artista desconocido";
                st.totalPlays += cnt;
                long ms = cnt * Math.max(0L, dur);
                st.totalListenMs += ms;
                if (st.topSongs.size() < 10) {
                    st.topSongs.add(new TopPlayedEntry(songId, cnt));
                }
                long[] acc = artistTotals.get(artist);
                if (acc == null) {
                    acc = new long[]{0, 0};
                    artistTotals.put(artist, acc);
                }
                acc[0] += cnt;
                acc[1] += ms;
            }
            List<ArtistStat> aList = new ArrayList<>();
            for (Map.Entry<String, long[]> e : artistTotals.entrySet()) {
                aList.add(new ArtistStat(e.getKey(), (int) e.getValue()[0], e.getValue()[1]));
            }
            java.util.Collections.sort(aList, new java.util.Comparator<ArtistStat>() {
                @Override public int compare(ArtistStat a, ArtistStat b) {
                    return Integer.compare(b.plays, a.plays);
                }
            });
            for (int i = 0; i < Math.min(5, aList.size()); i++) {
                st.topArtists.add(aList.get(i));
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.close();
        }
        return st;
    }

    public List<BookmarkItem> loadAllBookmarks() {
        List<BookmarkItem> res = new ArrayList<>();
        Cursor c = null;
        try {
            SQLiteDatabase db = getReadableDatabase();
            createBookmarksTable(db);
            c = db.rawQuery("SELECT id, song_id, pos_ms, note, created_at FROM bookmarks ORDER BY created_at ASC", null);
            while (c.moveToNext()) {
                res.add(new BookmarkItem(c.getLong(0), c.getLong(1), c.getInt(2), c.getString(3), c.getLong(4)));
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.close();
        }
        return res;
    }

    // ---- Caché de traducciones de títulos EN → ES (v3.8) ----
    private void createTitleTranslationsTable(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS title_translations ("
                + "title_key TEXT PRIMARY KEY, "
                + "orig_title TEXT, "
                + "translated_es TEXT, "
                + "source TEXT, "
                + "updated_at INTEGER)");
    }

    public String getTitleTranslation(String titleKey) {
        if (titleKey == null || titleKey.isEmpty()) return null;
        Cursor c = null;
        try {
            SQLiteDatabase db = getReadableDatabase();
            createTitleTranslationsTable(db);
            c = db.rawQuery("SELECT translated_es FROM title_translations WHERE title_key=?", new String[]{titleKey});
            if (c.moveToFirst()) return c.getString(0);
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.close();
        }
        return null;
    }

    public void saveTitleTranslation(String titleKey, String origTitle, String translatedEs, String source) {
        if (titleKey == null || titleKey.isEmpty() || translatedEs == null || translatedEs.trim().isEmpty()) return;
        try {
            SQLiteDatabase db = getWritableDatabase();
            createTitleTranslationsTable(db);
            ContentValues cv = new ContentValues();
            cv.put("title_key", titleKey);
            cv.put("orig_title", origTitle == null ? "" : origTitle);
            cv.put("translated_es", translatedEs.trim());
            cv.put("source", source == null ? "online" : source);
            cv.put("updated_at", System.currentTimeMillis());
            db.insertWithOnConflict("title_translations", null, cv, SQLiteDatabase.CONFLICT_REPLACE);
        } catch (Exception ignored) {}
    }

    // ---- Enlaces híbridos a YouTube y YouTube Music (v4.3) ----
    public static class YtLinkInfo {
        public final long songId;
        public final String videoId;
        public final String ytUrl;
        public final String ytmUrl;
        public final boolean notFound;

        public YtLinkInfo(long songId, String videoId, String ytUrl, String ytmUrl, boolean notFound) {
            this.songId = songId;
            this.videoId = videoId != null ? videoId : "";
            this.ytUrl = ytUrl != null ? ytUrl : "";
            this.ytmUrl = ytmUrl != null ? ytmUrl : "";
            this.notFound = notFound;
        }

        public boolean hasDirectLink() {
            return !notFound && (!videoId.isEmpty() || !ytUrl.isEmpty() || !ytmUrl.isEmpty());
        }

        public String getBestYouTubeUrl() {
            if (!ytUrl.isEmpty()) return ytUrl;
            if (!videoId.isEmpty()) return YouTubeLinkHelper.buildVideoUrl(videoId);
            return "";
        }

        public String getBestYouTubeMusicUrl() {
            if (!ytmUrl.isEmpty()) return ytmUrl;
            if (!videoId.isEmpty()) return YouTubeLinkHelper.buildMusicUrl(videoId);
            return "";
        }
    }

    private void createYouTubeLinksTable(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS song_yt_links ("
                + "song_id INTEGER PRIMARY KEY, "
                + "video_id TEXT, "
                + "yt_url TEXT, "
                + "ytm_url TEXT, "
                + "not_found INTEGER DEFAULT 0, "
                + "updated_at INTEGER)");
    }

    public YtLinkInfo getYouTubeLink(long songId) {
        if (songId <= 0) return null;
        Cursor c = null;
        try {
            SQLiteDatabase db = getReadableDatabase();
            createYouTubeLinksTable(db);
            c = db.rawQuery("SELECT video_id, yt_url, ytm_url, not_found FROM song_yt_links WHERE song_id=?",
                    new String[]{String.valueOf(songId)});
            if (c.moveToFirst()) {
                return new YtLinkInfo(songId, c.getString(0), c.getString(1), c.getString(2), c.getInt(3) == 1);
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.close();
        }
        return null;
    }

    public void saveYouTubeLink(long songId, String videoId, String ytUrl, String ytmUrl, boolean notFound) {
        if (songId <= 0) return;
        try {
            SQLiteDatabase db = getWritableDatabase();
            createYouTubeLinksTable(db);
            ContentValues cv = new ContentValues();
            cv.put("song_id", songId);
            cv.put("video_id", videoId == null ? "" : videoId.trim());
            cv.put("yt_url", ytUrl == null ? "" : ytUrl.trim());
            cv.put("ytm_url", ytmUrl == null ? "" : ytmUrl.trim());
            cv.put("not_found", notFound ? 1 : 0);
            cv.put("updated_at", System.currentTimeMillis());
            db.insertWithOnConflict("song_yt_links", null, cv, SQLiteDatabase.CONFLICT_REPLACE);
        } catch (Exception ignored) {}
    }

    public void deleteYouTubeLink(long songId) {
        if (songId <= 0) return;
        try {
            SQLiteDatabase db = getWritableDatabase();
            createYouTubeLinksTable(db);
            db.delete("song_yt_links", "song_id=?", new String[]{String.valueOf(songId)});
        } catch (Exception ignored) {}
    }

    public int getYouTubeLinkedCount() {
        Cursor c = null;
        try {
            SQLiteDatabase db = getReadableDatabase();
            createYouTubeLinksTable(db);
            c = db.rawQuery("SELECT COUNT(*) FROM song_yt_links WHERE not_found=0 AND (video_id<>'' OR yt_url<>'' OR ytm_url<>'')", null);
            if (c.moveToFirst()) return c.getInt(0);
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.close();
        }
        return 0;
    }

    // ---- Bloc de Notas de Letras (v4.6) ----
    public static class LyricNote {
        public final long id;
        public final String title;
        public final String artist;
        public final String body;
        public final long songId;
        public final long updatedAt;

        public LyricNote(long id, String title, String artist, String body, long songId, long updatedAt) {
            this.id = id;
            this.title = (title != null && !title.trim().isEmpty()) ? title.trim() : "Sin título";
            this.artist = artist != null ? artist.trim() : "";
            this.body = body != null ? body : "";
            this.songId = songId;
            this.updatedAt = updatedAt;
        }

        public boolean isLinked() { return songId > 0; }
        public boolean isSynced() { return LyricsNoteHelper.hasLrcTimestamps(body); }
        public int getLineCount() { return LyricsNoteHelper.countNonEmptyLines(body); }
    }

    private void createLyricNotesTable(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS lyrics_notes ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT, "
                + "title TEXT, "
                + "artist TEXT, "
                + "body TEXT, "
                + "song_id INTEGER DEFAULT -1, "
                + "updated_at INTEGER)");
    }

    public List<LyricNote> loadAllLyricNotes() {
        List<LyricNote> out = new ArrayList<>();
        Cursor c = null;
        try {
            SQLiteDatabase db = getReadableDatabase();
            createLyricNotesTable(db);
            c = db.rawQuery("SELECT id, title, artist, body, song_id, updated_at FROM lyrics_notes ORDER BY updated_at DESC", null);
            while (c.moveToNext()) {
                out.add(new LyricNote(c.getLong(0), c.getString(1), c.getString(2),
                        c.getString(3), c.getLong(4), c.getLong(5)));
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.close();
        }
        return out;
    }

    public LyricNote getLyricNote(long id) {
        if (id <= 0) return null;
        Cursor c = null;
        try {
            SQLiteDatabase db = getReadableDatabase();
            createLyricNotesTable(db);
            c = db.rawQuery("SELECT id, title, artist, body, song_id, updated_at FROM lyrics_notes WHERE id=?",
                    new String[]{String.valueOf(id)});
            if (c.moveToFirst()) {
                return new LyricNote(c.getLong(0), c.getString(1), c.getString(2),
                        c.getString(3), c.getLong(4), c.getLong(5));
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.close();
        }
        return null;
    }

    public long saveLyricNote(long id, String title, String artist, String body, long songId) {
        try {
            SQLiteDatabase db = getWritableDatabase();
            createLyricNotesTable(db);
            ContentValues cv = new ContentValues();
            cv.put("title", (title != null && !title.trim().isEmpty()) ? title.trim() : "Sin título");
            cv.put("artist", artist == null ? "" : artist.trim());
            cv.put("body", body == null ? "" : body);
            cv.put("song_id", songId > 0 ? songId : -1L);
            cv.put("updated_at", System.currentTimeMillis());
            if (id > 0) {
                int rows = db.update("lyrics_notes", cv, "id=?", new String[]{String.valueOf(id)});
                if (rows > 0) return id;
            }
            return db.insert("lyrics_notes", null, cv);
        } catch (Exception ignored) {
            return id > 0 ? id : -1L;
        }
    }

    public void deleteLyricNote(long id) {
        if (id <= 0) return;
        try {
            SQLiteDatabase db = getWritableDatabase();
            createLyricNotesTable(db);
            db.delete("lyrics_notes", "id=?", new String[]{String.valueOf(id)});
        } catch (Exception ignored) {}
    }

    public int getLyricNotesCount() {
        Cursor c = null;
        try {
            SQLiteDatabase db = getReadableDatabase();
            createLyricNotesTable(db);
            c = db.rawQuery("SELECT COUNT(*) FROM lyrics_notes", null);
            if (c.moveToFirst()) return c.getInt(0);
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.close();
        }
        return 0;
    }

    public static long getDatabaseSizeBytes(Context ctx) {
        if (ctx == null) return 0L;
        java.io.File f = ctx.getDatabasePath(DB_NAME);
        return (f != null && f.exists()) ? f.length() : 0L;
    }
}
