package com.otbm.music;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Respaldo y restauración local v2 (100% offline, a prueba de desinstalación — v5.0):
 * Guarda automáticamente en carpeta VISIBLE fuera de los datos internos de la app:
 *   Descargas/OnlyTheBestMusic-Respaldo/respaldo_otbm.json
 * Incluye: lista completa de renombrados, respaldo de etiquetas originales, canciones marcadas,
 * ocultas, listas, TODAS las letras sincronizadas (+ajuste ms), notas del Bloc, marcadores,
 * streams, reglas personalizadas de limpieza y todos los ajustes (incluidos colores/dueto).
 */
public class BackupManager {

    public static final String EXTERNAL_FOLDER_NAME = "OnlyTheBestMusic-Respaldo";
    public static final String EXTERNAL_FILE_NAME = "respaldo_otbm.json";
    public static final String EXTERNAL_REL_PATH = "Download/" + EXTERNAL_FOLDER_NAME + "/";

    private static final Handler DEBOUNCE_HANDLER = new Handler(Looper.getMainLooper());
    private static Runnable pendingBackupTask = null;

    public static class RestoreSummary {
        public int markedCount;
        public int titlesCount;
        public int renamesCount;
        public int playlistsCount;
        public int lyricsCount;
        public int notesCount;
        public int rulesCount;
        public int streamsCount;
        public long createdAt;
    }

    public static class ExternalBackupPreview {
        public final String stamp;
        public final String locationLabel;
        public final String json;
        public final int renamesCount;
        public final int markedCount;
        public final int playlistsCount;
        public final int lyricsCount;
        public final int notesCount;
        public final int rulesCount;
        public final long createdAt;

        public ExternalBackupPreview(String stamp, String locationLabel, String json,
                                     int renamesCount, int markedCount, int playlistsCount,
                                     int lyricsCount, int notesCount, int rulesCount, long createdAt) {
            this.stamp = stamp;
            this.locationLabel = locationLabel;
            this.json = json;
            this.renamesCount = renamesCount;
            this.markedCount = markedCount;
            this.playlistsCount = playlistsCount;
            this.lyricsCount = lyricsCount;
            this.notesCount = notesCount;
            this.rulesCount = rulesCount;
            this.createdAt = createdAt;
        }
    }

    public static String buildBackupJson(Context ctx, Prefs prefs, LibraryDb db) throws Exception {
        return buildBackupJson(ctx, prefs, db, null);
    }

    public static String buildBackupJson(Context ctx, Prefs prefs, LibraryDb db, Map<Long, Song> songById) throws Exception {
        JSONObject root = new JSONObject();
        root.put("app", "Only The Best Music");
        root.put("backup_version", 2);
        root.put("created_at", System.currentTimeMillis());

        // Marcadas y ocultas (+ claves estables por si cambian los IDs al reinstalar)
        List<Long> markedIds = prefs.loadMarkedIds();
        root.put("marked_ids", toJsonLongArray(markedIds));
        JSONArray markedKeys = new JSONArray();
        for (Long id : markedIds) {
            Song sg = findSongById(songById, db, id);
            if (sg != null) {
                JSONObject mk = new JSONObject();
                mk.put("id", id);
                mk.put("key", NameCleaner.buildStableSongKey(sg.title, sg.durationMs));
                mk.put("title", sg.title);
                mk.put("duration_ms", sg.durationMs);
                markedKeys.put(mk);
            }
        }
        root.put("marked_keys", markedKeys);
        root.put("hidden_ids", toJsonLongArray(prefs.loadHiddenIds()));

        // Nombres personalizados
        JSONObject titles = new JSONObject();
        for (Map.Entry<String, String> e : prefs.exportAllCustomTitles().entrySet()) {
            titles.put(e.getKey(), e.getValue());
        }
        root.put("custom_titles", titles);

        // Lista completa de renombrados (nombre anterior + limpio + clave estable)
        JSONArray renamesArr = new JSONArray();
        JSONObject hist = prefs.getCleanHistoryMapJson();
        Iterator<String> hk = hist.keys();
        while (hk.hasNext()) {
            String idStr = hk.next();
            JSONObject entry = hist.optJSONObject(idStr);
            if (entry == null) continue;
            long sid = 0L;
            try { sid = Long.parseLong(idStr); } catch (Throwable ignored) {}
            Song sg = findSongById(songById, db, sid);
            JSONObject ro = new JSONObject();
            ro.put("song_id", sid);
            ro.put("old_name", entry.optString("old", ""));
            ro.put("clean_name", entry.optString("clean", ""));
            ro.put("clean_artist", entry.optString("artist", ""));
            if (sg != null) {
                ro.put("path", sg.path);
                ro.put("duration_ms", sg.durationMs);
                ro.put("size_bytes", sg.sizeBytes);
                ro.put("key", NameCleaner.buildStableSongKey(sg.title, sg.durationMs));
                ro.put("orig_key", NameCleaner.buildStableSongKey(sg.originalTitle, sg.durationMs));
            }
            String origTag = prefs.getOriginalTagBackup(sid);
            if (!origTag.isEmpty()) ro.put("orig_tag_backup", origTag);
            renamesArr.put(ro);
        }
        root.put("renames", renamesArr);

        // Reglas personalizadas de limpieza + modo
        JSONObject cleanObj = new JSONObject();
        cleanObj.put("auto_enabled", prefs.isAutoCleanEnabled());
        cleanObj.put("rename_physical", prefs.isCleanRenamePhysical());
        JSONArray rulesArr = new JSONArray();
        for (String r : prefs.getCustomCleanRules()) rulesArr.put(r);
        cleanObj.put("custom_rules", rulesArr);
        root.put("clean_config", cleanObj);

        // Ajustes de sonido, reproducción y letras/colores/dueto
        JSONObject settings = new JSONObject();
        settings.put("dark_theme", prefs.isDarkTheme());
        settings.put("sort_mode", prefs.getSortMode());
        settings.put("repeat_mode", prefs.getRepeatMode());
        settings.put("shuffle", prefs.isShuffle());
        settings.put("playback_speed", prefs.getPlaybackSpeed());
        settings.put("crossfade_sec", prefs.getCrossfadeSeconds());
        settings.put("eq_enabled", prefs.isEqEnabled());
        settings.put("eq_preset", prefs.getEqPreset());
        settings.put("eq_named_preset", prefs.getNamedEqPreset());
        settings.put("eq_bands", toJsonShortArray(prefs.loadEqBands(10)));
        short[] custom = prefs.loadCustomSavedEqBands(10);
        if (custom != null) settings.put("eq_custom_saved", toJsonShortArray(custom));
        settings.put("bass_boost", prefs.getBassBoost());
        settings.put("virtualizer", prefs.getVirtualizer());
        settings.put("reverb_preset", prefs.getReverbPreset());
        settings.put("loudness_gain_mb", prefs.getLoudnessGainMb());
        settings.put("compressor_enabled", prefs.isCompressorEnabled());
        settings.put("audio_delay_ms", prefs.getAudioDelayMs());
        settings.put("eq_10_band_mode", prefs.isEq10BandMode());
        settings.put("eq_10_bands", toJsonShortArray(prefs.loadEq10Bands()));
        settings.put("eq_preamp_db", prefs.getEqPreampDb());
        settings.put("rg_mode", prefs.getReplayGainMode());
        settings.put("rg_preamp_db", prefs.getReplayGainPreampDb());
        settings.put("auto_eq_song_genre", prefs.isAutoEqSongGenreEnabled());
        settings.put("auto_output_profile", prefs.isAutoOutputProfileEnabled());
        settings.put("force_libvlc", prefs.isForceLibVlc());
        settings.put("lyrics_show_timestamps", prefs.isShowLyricsTimestamps());
        settings.put("lyrics_font_size_sp", prefs.getLyricsFontSizeSp());
        settings.put("lyrics_active_color", prefs.getLyricsActiveColor());
        settings.put("lyrics_duet_male_color", prefs.getDuetMaleColor());
        settings.put("lyrics_duet_female_color", prefs.getDuetFemaleColor());
        settings.put("lyrics_duet_both_color", prefs.getDuetBothColor());
        settings.put("media_output_rel_path", prefs.getMediaOutputRelPath());
        root.put("settings", settings);

        // Marcadores con nota
        JSONArray bmArr = new JSONArray();
        for (LibraryDb.BookmarkItem bm : db.loadAllBookmarks()) {
            JSONObject bo = new JSONObject();
            bo.put("song_id", bm.songId);
            bo.put("pos_ms", bm.posMs);
            bo.put("note", bm.note);
            bmArr.put(bo);
        }
        root.put("bookmarks", bmArr);

        // Listas de reproducción (+ claves estables)
        JSONArray plArr = new JSONArray();
        for (LibraryDb.PlaylistInfo pl : db.loadPlaylists()) {
            JSONObject po = new JSONObject();
            po.put("name", pl.name);
            List<Long> pids = db.loadPlaylistSongIds(pl.id);
            po.put("song_ids", toJsonLongArray(pids));
            JSONArray pkeys = new JSONArray();
            for (Long sid : pids) {
                Song sg = findSongById(songById, db, sid);
                if (sg != null) pkeys.put(NameCleaner.buildStableSongKey(sg.title, sg.durationMs));
            }
            po.put("song_keys", pkeys);
            plArr.put(po);
        }
        root.put("playlists", plArr);

        // Streams / radios / SMB guardados
        JSONArray stArr = new JSONArray();
        for (LibraryDb.StreamItem s : db.loadStreams()) {
            JSONObject so = new JSONObject();
            so.put("name", s.name);
            so.put("url", s.url);
            so.put("kind", s.kind);
            stArr.put(so);
        }
        root.put("streams", stArr);

        // Bloc de Notas de Letras (v4.6+)
        JSONArray notesArr = new JSONArray();
        for (LibraryDb.LyricNote n : db.loadAllLyricNotes()) {
            JSONObject no = new JSONObject();
            no.put("title", n.title);
            no.put("artist", n.artist);
            no.put("body", n.body);
            no.put("song_id", n.songId);
            notesArr.put(no);
        }
        root.put("lyric_notes", notesArr);

        // TODAS las letras sincronizadas en caché local (+ ajuste fino en ms)
        JSONArray lyrArr = new JSONArray();
        for (LyricsStore.SavedLyricItem item : LyricsStore.exportAllLyrics(ctx)) {
            JSONObject lo = new JSONObject();
            lo.put("song_id", item.songId);
            lo.put("raw_text", item.rawText);
            lo.put("origin", item.origin);
            lo.put("match_info", item.matchInfo);
            lo.put("offset_ms", prefs.getLyricsOffsetMs(item.songId));
            Song sg = findSongById(songById, db, item.songId);
            if (sg != null) {
                lo.put("key", NameCleaner.buildStableSongKey(sg.title, sg.durationMs));
                lo.put("title", sg.title);
            }
            lyrArr.put(lo);
        }
        root.put("lyrics_cache", lyrArr);

        return root.toString(2);
    }

    private static Song findSongById(Map<Long, Song> songById, LibraryDb db, long id) {
        if (id <= 0) return null;
        if (songById != null && songById.containsKey(id)) return songById.get(id);
        return null;
    }

    public static File getAutoBackupInternalFile(Context ctx) {
        return new File(ctx.getFilesDir(), "otbm_auto_backup.json");
    }

    public static File getAutoBackupPublicFile() {
        File dir = new File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC),
                "OnlyTheBestMusic_Backup");
        if (!dir.exists()) dir.mkdirs();
        return new File(dir, "otbm_auto_backup.json");
    }

    public static File getExternalBackupDir() {
        File dir = new File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                EXTERNAL_FOLDER_NAME);
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    public static File getExternalBackupFile() {
        return new File(getExternalBackupDir(), EXTERNAL_FILE_NAME);
    }

    /** Guarda respaldo completo en interno, Music/OnlyTheBestMusic_Backup y Descargas/OnlyTheBestMusic-Respaldo. */
    public static File saveAutoBackup(Context ctx, Prefs prefs, LibraryDb db) throws Exception {
        return saveAutoBackup(ctx, prefs, db, null);
    }

    public static File saveAutoBackup(Context ctx, Prefs prefs, LibraryDb db, Map<Long, Song> songById) throws Exception {
        String json = buildBackupJson(ctx, prefs, db, songById);
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);

        File internal = getAutoBackupInternalFile(ctx);
        try (FileOutputStream fos = new FileOutputStream(internal)) {
            fos.write(bytes);
        }

        // Espejo clásico en Music/OnlyTheBestMusic_Backup/
        try {
            File pubMusic = getAutoBackupPublicFile();
            try (FileOutputStream fos = new FileOutputStream(pubMusic)) {
                fos.write(bytes);
            }
        } catch (Throwable ignored) {}

        // Respaldo principal VISIBLE fuera de la app: Descargas/OnlyTheBestMusic-Respaldo/respaldo_otbm.json
        boolean wroteExt = false;
        try {
            File extFile = getExternalBackupFile();
            try (FileOutputStream fos = new FileOutputStream(extFile)) {
                fos.write(bytes);
                wroteExt = true;
            }
        } catch (Throwable ignored) {}

        if (!wroteExt && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                writeViaMediaStoreDownloads(ctx, bytes);
            } catch (Throwable t) {
                CrashGuard.recordHandledError(ctx, "ExtBackup", t);
            }
        }

        long now = System.currentTimeMillis();
        prefs.setLastAutoBackupMs(now);
        prefs.setLastExternalBackupWriteMs(now);
        prefs.setExternalBackupHandledStamp(stampFor(json));
        return internal;
    }

    private static void writeViaMediaStoreDownloads(Context ctx, byte[] bytes) throws Exception {
        ContentResolver cr = ctx.getContentResolver();
        Uri existing = findLatestDownloadsBackupUri(cr);
        if (existing != null) {
            try (OutputStream os = cr.openOutputStream(existing, "wt")) {
                if (os != null) {
                    os.write(bytes);
                    os.flush();
                    return;
                }
            } catch (Throwable ignored) {
                // Si no somos dueños (reinstalación), creamos uno nuevo
            }
        }
        ContentValues cv = new ContentValues();
        cv.put(MediaStore.Downloads.DISPLAY_NAME, EXTERNAL_FILE_NAME);
        cv.put(MediaStore.Downloads.MIME_TYPE, "application/json");
        cv.put(MediaStore.Downloads.RELATIVE_PATH, EXTERNAL_REL_PATH);
        Uri uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
        if (uri != null) {
            try (OutputStream os = cr.openOutputStream(uri, "wt")) {
                if (os != null) {
                    os.write(bytes);
                    os.flush();
                }
            }
        }
    }

    private static Uri findLatestDownloadsBackupUri(ContentResolver cr) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null;
        Cursor c = null;
        try {
            String sel = MediaStore.Downloads.RELATIVE_PATH + " LIKE ? AND "
                    + MediaStore.Downloads.DISPLAY_NAME + " LIKE ?";
            String[] args = new String[]{"%" + EXTERNAL_FOLDER_NAME + "%", "respaldo_otbm%.json"};
            c = cr.query(MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    new String[]{MediaStore.Downloads._ID},
                    sel, args, MediaStore.Downloads.DATE_MODIFIED + " DESC");
            if (c != null && c.moveToFirst()) {
                long id = c.getLong(0);
                return Uri.withAppendedPath(MediaStore.Downloads.EXTERNAL_CONTENT_URI, String.valueOf(id));
            }
        } catch (Throwable ignored) {
        } finally {
            if (c != null) try { c.close(); } catch (Throwable ignored) {}
        }
        return null;
    }

    /** Programa actualización automática del respaldo externo (debounce 1.2 s) cada vez que algo cambia. */
    public static void scheduleExternalBackup(final Context ctx, final Prefs prefs, final LibraryDb db, final Map<Long, Song> songById) {
        if (ctx == null || prefs == null || db == null) return;
        final Context appCtx = ctx.getApplicationContext();
        final Map<Long, Song> snap = songById != null ? new HashMap<>(songById) : null;
        if (pendingBackupTask != null) DEBOUNCE_HANDLER.removeCallbacks(pendingBackupTask);
        pendingBackupTask = new Runnable() {
            @Override public void run() {
                new Thread(new Runnable() {
                    @Override public void run() {
                        try { saveAutoBackup(appCtx, prefs, db, snap); } catch (Throwable ignored) {}
                    }
                }).start();
            }
        };
        DEBOUNCE_HANDLER.postDelayed(pendingBackupTask, 1200);
    }

    public static void maybeRunDailyAutoBackup(final Context ctx, final Prefs prefs, final LibraryDb db) {
        if (prefs == null || !prefs.isAutoBackupEnabled()) return;
        long now = System.currentTimeMillis();
        long twelveHours = 12L * 60L * 60L * 1000L;
        if (now - prefs.getLastAutoBackupMs() < twelveHours) return;
        new Thread(new Runnable() {
            @Override public void run() {
                try { saveAutoBackup(ctx, prefs, db, null); } catch (Throwable ignored) {}
            }
        }).start();
    }

    /** Busca el respaldo visible más reciente fuera de la app para restaurar con 1 toque al reinstalar. */
    public static ExternalBackupPreview detectExternalBackup(Context ctx) {
        String json = null;
        String label = "Descargas/" + EXTERNAL_FOLDER_NAME + "/" + EXTERNAL_FILE_NAME;

        // 1) Lectura directa en Descargas/OnlyTheBestMusic-Respaldo/respaldo_otbm.json
        try {
            File ext = new File(
                    new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), EXTERNAL_FOLDER_NAME),
                    EXTERNAL_FILE_NAME);
            if (ext.exists() && ext.canRead() && ext.length() > 10) {
                try (FileInputStream fis = new FileInputStream(ext)) {
                    json = readStreamText(fis);
                }
            }
        } catch (Throwable ignored) {}

        // 2) MediaStore.Downloads fallback (Android 10-14 scoped storage)
        if ((json == null || json.isEmpty()) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                Uri uri = findLatestDownloadsBackupUri(ctx.getContentResolver());
                if (uri != null) {
                    try (InputStream is = ctx.getContentResolver().openInputStream(uri)) {
                        if (is != null) json = readStreamText(is);
                    }
                }
            } catch (Throwable ignored) {}
        }

        // 3) Respaldo espejo en Music/OnlyTheBestMusic_Backup/otbm_auto_backup.json
        if (json == null || json.isEmpty()) {
            try {
                File pub = new File(
                        new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC), "OnlyTheBestMusic_Backup"),
                        "otbm_auto_backup.json");
                if (pub.exists() && pub.canRead() && pub.length() > 10) {
                    try (FileInputStream fis = new FileInputStream(pub)) {
                        json = readStreamText(fis);
                        label = "Music/OnlyTheBestMusic_Backup/otbm_auto_backup.json";
                    }
                }
            } catch (Throwable ignored) {}
        }

        if (json == null || json.trim().isEmpty()) return null;
        try {
            JSONObject root = new JSONObject(json);
            if (!"Only The Best Music".equals(root.optString("app", ""))) return null;
            int renames = root.has("renames") ? root.getJSONArray("renames").length()
                    : (root.has("custom_titles") ? root.getJSONObject("custom_titles").length() : 0);
            int marked = root.has("marked_ids") ? root.getJSONArray("marked_ids").length() : 0;
            int pls = root.has("playlists") ? root.getJSONArray("playlists").length() : 0;
            int lyrs = root.has("lyrics_cache") ? root.getJSONArray("lyrics_cache").length() : 0;
            int notes = root.has("lyric_notes") ? root.getJSONArray("lyric_notes").length() : 0;
            int rules = 0;
            if (root.has("clean_config")) {
                JSONObject cc = root.getJSONObject("clean_config");
                if (cc.has("custom_rules")) rules = cc.getJSONArray("custom_rules").length();
            }
            long createdAt = root.optLong("created_at", 0L);
            return new ExternalBackupPreview(stampFor(json), label, json,
                    renames, marked, pls, lyrs, notes, rules, createdAt);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String stampFor(String json) {
        if (json == null) return "";
        try {
            JSONObject root = new JSONObject(json);
            return root.optLong("created_at", 0L) + "_" + json.length();
        } catch (Throwable ignored) {
            return String.valueOf(json.length());
        }
    }

    public static RestoreSummary restoreFromLatestAutoBackup(Context ctx, Prefs prefs, LibraryDb db, Map<Long, Song> songById) throws Exception {
        ExternalBackupPreview ext = detectExternalBackup(ctx);
        if (ext != null && ext.json != null && !ext.json.isEmpty()) {
            RestoreSummary sum = restoreFromJsonString(ctx, ext.json, prefs, db, songById);
            prefs.setExternalBackupHandledStamp(ext.stamp);
            return sum;
        }
        File f = getAutoBackupInternalFile(ctx);
        if (!f.exists() || f.length() < 10) {
            throw new Exception("Todavía no existe ninguna copia automática");
        }
        try (FileInputStream fis = new FileInputStream(f)) {
            return restoreFromStream(ctx, fis, prefs, db, songById);
        }
    }

    public static void writeToStream(OutputStream os, String json) throws Exception {
        os.write(json.getBytes(StandardCharsets.UTF_8));
        os.flush();
    }

    private static String readStreamText(InputStream is) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = is.read(buf)) > 0) bos.write(buf, 0, n);
        return new String(bos.toByteArray(), StandardCharsets.UTF_8);
    }

    public static RestoreSummary restoreFromStream(InputStream is, Prefs prefs, LibraryDb db, Map<Long, Song> songById) throws Exception {
        return restoreFromStream(null, is, prefs, db, songById);
    }

    public static RestoreSummary restoreFromStream(Context ctx, InputStream is, Prefs prefs, LibraryDb db, Map<Long, Song> songById) throws Exception {
        return restoreFromJsonString(ctx, readStreamText(is), prefs, db, songById);
    }

    public static RestoreSummary restoreFromJsonString(Context ctx, String text, Prefs prefs, LibraryDb db, Map<Long, Song> songById) throws Exception {
        JSONObject root = new JSONObject(text);
        RestoreSummary sum = new RestoreSummary();
        sum.createdAt = root.optLong("created_at", 0L);

        // Índice por clave estable y por nombre de archivo para sobrevivir incluso si Android cambia IDs al reinstalar
        Map<String, Song> byStableKey = new HashMap<>();
        Map<String, Song> byOrigKey = new HashMap<>();
        if (songById != null) {
            for (Song sg : songById.values()) {
                byStableKey.put(NameCleaner.buildStableSongKey(sg.title, sg.durationMs), sg);
                byOrigKey.put(NameCleaner.buildStableSongKey(sg.originalTitle, sg.durationMs), sg);
            }
        }

        // Marcadas (por ID + respaldo por clave estable)
        List<Long> restoredMarked = new ArrayList<>();
        if (root.has("marked_ids")) {
            for (Long id : fromJsonLongArray(root.getJSONArray("marked_ids"))) {
                if (songById == null || songById.isEmpty() || songById.containsKey(id)) {
                    if (!restoredMarked.contains(id)) restoredMarked.add(id);
                }
            }
        }
        if (root.has("marked_keys") && songById != null && !songById.isEmpty()) {
            JSONArray mks = root.getJSONArray("marked_keys");
            for (int i = 0; i < mks.length(); i++) {
                JSONObject mk = mks.optJSONObject(i);
                if (mk == null) continue;
                String key = mk.optString("key", "");
                Song match = byStableKey.get(key);
                if (match == null) match = byOrigKey.get(key);
                if (match != null && !restoredMarked.contains(match.id)) {
                    restoredMarked.add(match.id);
                }
            }
        }
        if (!restoredMarked.isEmpty()) {
            prefs.saveMarkedIds(restoredMarked);
            sum.markedCount = restoredMarked.size();
        }

        if (root.has("hidden_ids")) {
            prefs.saveHiddenIds(fromJsonLongArray(root.getJSONArray("hidden_ids")));
        }

        // Nombres personalizados
        if (root.has("custom_titles")) {
            JSONObject titles = root.getJSONObject("custom_titles");
            Map<String, String> map = new HashMap<>();
            Iterator<String> it = titles.keys();
            while (it.hasNext()) {
                String k = it.next();
                map.put(k, titles.optString(k, ""));
            }
            prefs.importCustomTitles(map);
            sum.titlesCount = map.size();
        }

        // Renombrados completos (re-asocia incluso si cambiaron los IDs de MediaStore)
        if (root.has("renames")) {
            JSONArray rArr = root.getJSONArray("renames");
            for (int i = 0; i < rArr.length(); i++) {
                JSONObject ro = rArr.optJSONObject(i);
                if (ro == null) continue;
                String cleanName = ro.optString("clean_name", "").trim();
                if (cleanName.isEmpty()) continue;
                long sid = ro.optLong("song_id", -1L);
                Song target = (songById != null && sid > 0) ? songById.get(sid) : null;
                if (target == null) target = byStableKey.get(ro.optString("key", ""));
                if (target == null) target = byOrigKey.get(ro.optString("orig_key", ""));
                long destId = target != null ? target.id : sid;
                if (destId > 0) {
                    prefs.setCustomTitle(destId, cleanName);
                    prefs.saveCleanHistoryEntry(destId, ro.optString("old_name", ""), cleanName, ro.optString("clean_artist", ""));
                    if (target != null) target.title = cleanName;
                    sum.renamesCount++;
                }
            }
        }

        // Reglas personalizadas y configuración de limpieza
        if (root.has("clean_config")) {
            JSONObject cc = root.getJSONObject("clean_config");
            if (cc.has("auto_enabled")) prefs.setAutoCleanEnabled(cc.optBoolean("auto_enabled", true));
            if (cc.has("rename_physical")) prefs.setCleanRenamePhysical(cc.optBoolean("rename_physical", false));
            if (cc.has("custom_rules")) {
                JSONArray rArr = cc.getJSONArray("custom_rules");
                List<String> rules = new ArrayList<>();
                for (int i = 0; i < rArr.length(); i++) {
                    String r = rArr.optString(i, "").trim();
                    if (!r.isEmpty()) rules.add(r);
                }
                prefs.setCustomCleanRules(rules);
                sum.rulesCount = rules.size();
            }
        }

        // Ajustes generales + letras/colores/dueto
        if (root.has("settings")) {
            JSONObject s = root.getJSONObject("settings");
            if (s.has("dark_theme")) prefs.setDarkTheme(s.optBoolean("dark_theme"));
            if (s.has("sort_mode")) prefs.setSortMode(s.optInt("sort_mode"));
            if (s.has("repeat_mode")) prefs.setRepeatMode(s.optInt("repeat_mode"));
            if (s.has("shuffle")) prefs.setShuffle(s.optBoolean("shuffle"));
            if (s.has("playback_speed")) prefs.setPlaybackSpeed((float) s.optDouble("playback_speed", 1.0));
            if (s.has("crossfade_sec")) prefs.setCrossfadeSeconds(s.optInt("crossfade_sec", 0));
            if (s.has("eq_enabled")) prefs.setEqEnabled(s.optBoolean("eq_enabled", true));
            if (s.has("eq_preset")) prefs.setEqPreset(s.optInt("eq_preset", -1));
            if (s.has("eq_named_preset")) prefs.setNamedEqPreset(s.optString("eq_named_preset", ""));
            if (s.has("eq_bands")) prefs.saveEqBands(fromJsonShortArray(s.getJSONArray("eq_bands")));
            if (s.has("eq_custom_saved")) prefs.saveCustomSavedEqBands(fromJsonShortArray(s.getJSONArray("eq_custom_saved")));
            if (s.has("bass_boost")) prefs.setBassBoost(s.optInt("bass_boost", 0));
            if (s.has("virtualizer")) prefs.setVirtualizer(s.optInt("virtualizer", 0));
            if (s.has("reverb_preset")) prefs.setReverbPreset((short) s.optInt("reverb_preset", 0));
            if (s.has("loudness_gain_mb")) prefs.setLoudnessGainMb(s.optInt("loudness_gain_mb", 0));
            if (s.has("compressor_enabled")) prefs.setCompressorEnabled(s.optBoolean("compressor_enabled", false));
            if (s.has("audio_delay_ms")) prefs.setAudioDelayMs(s.optInt("audio_delay_ms", 0));
            if (s.has("eq_10_band_mode")) prefs.setEq10BandMode(s.optBoolean("eq_10_band_mode", false));
            if (s.has("eq_10_bands")) prefs.saveEq10Bands(fromJsonShortArray(s.getJSONArray("eq_10_bands")));
            if (s.has("eq_preamp_db")) prefs.setEqPreampDb((float) s.optDouble("eq_preamp_db", 0.0));
            if (s.has("rg_mode")) prefs.setReplayGainMode(s.optInt("rg_mode", Prefs.RG_OFF));
            if (s.has("rg_preamp_db")) prefs.setReplayGainPreampDb(s.optInt("rg_preamp_db", 0));
            if (s.has("auto_eq_song_genre")) prefs.setAutoEqSongGenreEnabled(s.optBoolean("auto_eq_song_genre", true));
            if (s.has("auto_output_profile")) prefs.setAutoOutputProfileEnabled(s.optBoolean("auto_output_profile", true));
            if (s.has("force_libvlc")) prefs.setForceLibVlc(s.optBoolean("force_libvlc", false));
            if (s.has("lyrics_show_timestamps")) prefs.setShowLyricsTimestamps(s.optBoolean("lyrics_show_timestamps", false));
            if (s.has("lyrics_font_size_sp")) prefs.setLyricsFontSizeSp(s.optInt("lyrics_font_size_sp", 18));
            if (s.has("lyrics_active_color")) prefs.setLyricsActiveColor(s.optInt("lyrics_active_color", 0));
            if (s.has("lyrics_duet_male_color")) prefs.setDuetMaleColor(s.optInt("lyrics_duet_male_color", LyricsVoiceHelper.DEFAULT_MALE_COLOR));
            if (s.has("lyrics_duet_female_color")) prefs.setDuetFemaleColor(s.optInt("lyrics_duet_female_color", LyricsVoiceHelper.DEFAULT_FEMALE_COLOR));
            if (s.has("lyrics_duet_both_color")) prefs.setDuetBothColor(s.optInt("lyrics_duet_both_color", LyricsVoiceHelper.DEFAULT_BOTH_COLOR));
            if (s.has("media_output_rel_path")) prefs.setMediaOutputRelPath(s.optString("media_output_rel_path", "Music/OnlyTheBestMusic"));
        }

        if (root.has("bookmarks")) {
            JSONArray bms = root.getJSONArray("bookmarks");
            for (int i = 0; i < bms.length(); i++) {
                JSONObject bo = bms.getJSONObject(i);
                long sid = bo.optLong("song_id", -1L);
                if (sid > 0) db.addBookmark(sid, (int) bo.optLong("pos_ms", 0L), bo.optString("note", ""));
            }
        }

        if (root.has("playlists")) {
            List<LibraryDb.PlaylistInfo> existingPls = db.loadPlaylists();
            JSONArray pls = root.getJSONArray("playlists");
            for (int i = 0; i < pls.length(); i++) {
                JSONObject po = pls.getJSONObject(i);
                String name = po.optString("name", "").trim();
                if (name.isEmpty()) continue;
                boolean exists = false;
                for (LibraryDb.PlaylistInfo ep : existingPls) {
                    if (name.equalsIgnoreCase(ep.name)) { exists = true; break; }
                }
                if (exists) continue;
                List<Long> ids = po.has("song_ids") ? fromJsonLongArray(po.getJSONArray("song_ids")) : new ArrayList<Long>();
                List<Song> items = new ArrayList<>();
                for (Long id : ids) {
                    Song sg = songById != null ? songById.get(id) : null;
                    if (sg != null && !items.contains(sg)) items.add(sg);
                }
                if (items.isEmpty() && po.has("song_keys")) {
                    JSONArray sks = po.getJSONArray("song_keys");
                    for (int k = 0; k < sks.length(); k++) {
                        String key = sks.optString(k, "");
                        Song sg = byStableKey.get(key);
                        if (sg == null) sg = byOrigKey.get(key);
                        if (sg != null && !items.contains(sg)) items.add(sg);
                    }
                }
                long pid = db.createPlaylist(name);
                if (pid > 0 && !items.isEmpty()) db.setPlaylistSongs(pid, items);
                sum.playlistsCount++;
            }
        }

        if (root.has("streams")) {
            List<LibraryDb.StreamItem> existing = db.loadStreams();
            JSONArray sts = root.getJSONArray("streams");
            for (int i = 0; i < sts.length(); i++) {
                JSONObject so = sts.getJSONObject(i);
                String url = so.optString("url", "").trim();
                if (url.isEmpty()) continue;
                boolean dup = false;
                for (LibraryDb.StreamItem ex : existing) {
                    if (url.equalsIgnoreCase(ex.url)) { dup = true; break; }
                }
                if (!dup) {
                    db.addStream(so.optString("name", url), url, so.optString("kind", "stream"));
                    sum.streamsCount++;
                }
            }
        }

        if (root.has("lyric_notes")) {
            List<LibraryDb.LyricNote> existingNotes = db.loadAllLyricNotes();
            JSONArray notes = root.getJSONArray("lyric_notes");
            for (int i = 0; i < notes.length(); i++) {
                JSONObject no = notes.optJSONObject(i);
                if (no == null) continue;
                String title = no.optString("title", "Sin título").trim();
                String body = no.optString("body", "");
                boolean dup = false;
                for (LibraryDb.LyricNote ex : existingNotes) {
                    if (title.equalsIgnoreCase(ex.title) && body.equals(ex.body)) { dup = true; break; }
                }
                if (!dup) {
                    db.saveLyricNote(-1L, title, no.optString("artist", ""), body, no.optLong("song_id", -1L));
                    sum.notesCount++;
                }
            }
        }

        if (ctx != null && root.has("lyrics_cache")) {
            JSONArray lyrs = root.getJSONArray("lyrics_cache");
            for (int i = 0; i < lyrs.length(); i++) {
                JSONObject lo = lyrs.optJSONObject(i);
                if (lo == null) continue;
                String raw = lo.optString("raw_text", "");
                if (raw.trim().isEmpty()) continue;
                long sid = lo.optLong("song_id", -1L);
                Song target = (songById != null && sid > 0) ? songById.get(sid) : null;
                if (target == null) target = byStableKey.get(lo.optString("key", ""));
                long destId = target != null ? target.id : sid;
                if (destId > 0) {
                    LyricsStore.importLyrics(ctx, destId, raw,
                            lo.optString("origin", LyricsStore.ORIGIN_MANUAL),
                            lo.optString("match_info", ""));
                    if (lo.has("offset_ms")) prefs.setLyricsOffsetMs(destId, lo.optInt("offset_ms", 0));
                    sum.lyricsCount++;
                }
            }
        }

        return sum;
    }

    private static JSONArray toJsonLongArray(List<Long> list) {
        JSONArray arr = new JSONArray();
        for (Long v : list) arr.put(v);
        return arr;
    }

    private static List<Long> fromJsonLongArray(JSONArray arr) {
        List<Long> res = new ArrayList<>();
        for (int i = 0; i < arr.length(); i++) {
            res.add(arr.optLong(i));
        }
        return res;
    }

    private static JSONArray toJsonShortArray(short[] data) {
        JSONArray arr = new JSONArray();
        for (short v : data) arr.put(v);
        return arr;
    }

    private static short[] fromJsonShortArray(JSONArray arr) {
        short[] res = new short[arr.length()];
        for (int i = 0; i < arr.length(); i++) {
            res[i] = (short) arr.optInt(i, 0);
        }
        return res;
    }
}
