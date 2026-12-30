package com.otbm.music;

import android.content.Context;
import java.io.ByteArrayOutputStream;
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
 * Copia de seguridad y restauración local en formato JSON (100% offline):
 * Guarda marcadas, ocultas, nombres editados, listas, radios/streams y ajustes de ecualizador/sonido.
 */
public class BackupManager {

    public static class RestoreSummary {
        public int markedCount;
        public int titlesCount;
        public int playlistsCount;
        public int streamsCount;
    }

    public static String buildBackupJson(Context ctx, Prefs prefs, LibraryDb db) throws Exception {
        JSONObject root = new JSONObject();
        root.put("app", "Only The Best Music");
        root.put("backup_version", 1);
        root.put("created_at", System.currentTimeMillis());

        // Marcadas y ocultas
        root.put("marked_ids", toJsonLongArray(prefs.loadMarkedIds()));
        root.put("hidden_ids", toJsonLongArray(prefs.loadHiddenIds()));

        // Nombres personalizados
        JSONObject titles = new JSONObject();
        for (Map.Entry<String, String> e : prefs.exportAllCustomTitles().entrySet()) {
            titles.put(e.getKey(), e.getValue());
        }
        root.put("custom_titles", titles);

        // Ajustes de sonido y reproducción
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

        // Listas de reproducción
        JSONArray plArr = new JSONArray();
        for (LibraryDb.PlaylistInfo pl : db.loadPlaylists()) {
            JSONObject po = new JSONObject();
            po.put("name", pl.name);
            po.put("song_ids", toJsonLongArray(db.loadPlaylistSongIds(pl.id)));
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

        // v4.6: Bloc de Notas de Letras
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

        return root.toString(2);
    }

    public static java.io.File getAutoBackupInternalFile(Context ctx) {
        return new java.io.File(ctx.getFilesDir(), "otbm_auto_backup.json");
    }

    public static java.io.File getAutoBackupPublicFile() {
        java.io.File dir = new java.io.File(
                android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_MUSIC),
                "OnlyTheBestMusic_Backup");
        if (!dir.exists()) dir.mkdirs();
        return new java.io.File(dir, "otbm_auto_backup.json");
    }

    /** Guarda 1 solo archivo rotativo (~10-200 KB) sobrescribiendo el anterior para no ocupar espacio. */
    public static java.io.File saveAutoBackup(Context ctx, Prefs prefs, LibraryDb db) throws Exception {
        String json = buildBackupJson(ctx, prefs, db);
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        java.io.File internal = getAutoBackupInternalFile(ctx);
        try (java.io.FileOutputStream fos = new java.io.FileOutputStream(internal)) {
            fos.write(bytes);
        }
        try {
            java.io.File pub = getAutoBackupPublicFile();
            try (java.io.FileOutputStream fos = new java.io.FileOutputStream(pub)) {
                fos.write(bytes);
            }
        } catch (Throwable ignored) {}
        prefs.setLastAutoBackupMs(System.currentTimeMillis());
        return internal;
    }

    public static void maybeRunDailyAutoBackup(final Context ctx, final Prefs prefs, final LibraryDb db) {
        if (!prefs.isAutoBackupEnabled()) return;
        long now = System.currentTimeMillis();
        long twelveHours = 12L * 60L * 60L * 1000L;
        if (now - prefs.getLastAutoBackupMs() < twelveHours) return;
        new Thread(new Runnable() {
            @Override public void run() {
                try { saveAutoBackup(ctx, prefs, db); } catch (Throwable ignored) {}
            }
        }).start();
    }

    public static RestoreSummary restoreFromLatestAutoBackup(Context ctx, Prefs prefs, LibraryDb db, Map<Long, Song> songById) throws Exception {
        java.io.File f = getAutoBackupInternalFile(ctx);
        if (!f.exists() || f.length() < 10) {
            f = getAutoBackupPublicFile();
        }
        if (!f.exists() || f.length() < 10) {
            throw new Exception("Todavía no existe ninguna copia automática");
        }
        try (java.io.FileInputStream fis = new java.io.FileInputStream(f)) {
            return restoreFromStream(fis, prefs, db, songById);
        }
    }

    public static void writeToStream(OutputStream os, String json) throws Exception {
        os.write(json.getBytes(StandardCharsets.UTF_8));
        os.flush();
    }

    public static RestoreSummary restoreFromStream(InputStream is, Prefs prefs, LibraryDb db, Map<Long, Song> songById) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = is.read(buf)) > 0) bos.write(buf, 0, n);
        String text = new String(bos.toByteArray(), StandardCharsets.UTF_8);
        JSONObject root = new JSONObject(text);
        RestoreSummary sum = new RestoreSummary();

        if (root.has("marked_ids")) {
            List<Long> marked = fromJsonLongArray(root.getJSONArray("marked_ids"));
            prefs.saveMarkedIds(marked);
            sum.markedCount = marked.size();
        }
        if (root.has("hidden_ids")) {
            prefs.saveHiddenIds(fromJsonLongArray(root.getJSONArray("hidden_ids")));
        }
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
            if (s.has("eq_10_band_mode")) prefs.setEq10BandMode(s.optBoolean("eq_10_band_mode", true));
            if (s.has("eq_10_bands")) prefs.saveEq10Bands(fromJsonShortArray(s.getJSONArray("eq_10_bands")));
            if (s.has("eq_preamp_db")) prefs.setEqPreampDb((float) s.optDouble("eq_preamp_db", 0.0));
            if (s.has("rg_mode")) prefs.setReplayGainMode(s.optInt("rg_mode", 0));
            if (s.has("rg_preamp_db")) prefs.setReplayGainPreampDb(s.optInt("rg_preamp_db", 0));
            if (s.has("auto_eq_song_genre")) prefs.setAutoEqSongGenreEnabled(s.optBoolean("auto_eq_song_genre", true));
            if (s.has("auto_output_profile")) prefs.setAutoOutputProfileEnabled(s.optBoolean("auto_output_profile", false));
            if (s.has("force_libvlc")) prefs.setForceLibVlc(s.optBoolean("force_libvlc", false));
            if (s.has("bass_boost")) prefs.setBassBoost(s.optInt("bass_boost", 0));
            if (s.has("virtualizer")) prefs.setVirtualizer(s.optInt("virtualizer", 0));
            if (s.has("reverb_preset")) prefs.setReverbPreset((short) s.optInt("reverb_preset", 0));
            if (s.has("loudness_gain_mb")) prefs.setLoudnessGainMb(s.optInt("loudness_gain_mb", 0));
            if (s.has("compressor_enabled")) prefs.setCompressorEnabled(s.optBoolean("compressor_enabled", false));
            if (s.has("audio_delay_ms")) prefs.setAudioDelayMs(s.optInt("audio_delay_ms", 0));
        }
        if (root.has("bookmarks")) {
            JSONArray bms = root.getJSONArray("bookmarks");
            for (int i = 0; i < bms.length(); i++) {
                JSONObject bo = bms.optJSONObject(i);
                if (bo != null) {
                    db.addBookmark(bo.optLong("song_id"), bo.optInt("pos_ms"), bo.optString("note", "Marcador"));
                }
            }
        }
        if (root.has("playlists")) {
            JSONArray pls = root.getJSONArray("playlists");
            for (int i = 0; i < pls.length(); i++) {
                JSONObject po = pls.getJSONObject(i);
                String name = po.optString("name", "").trim();
                if (name.isEmpty()) continue;
                List<Long> ids = po.has("song_ids") ? fromJsonLongArray(po.getJSONArray("song_ids")) : new ArrayList<Long>();
                long pid = db.createPlaylist(name);
                if (pid > 0 && !ids.isEmpty()) {
                    List<Song> items = new ArrayList<>();
                    for (Long id : ids) {
                        Song sg = songById != null ? songById.get(id) : null;
                        if (sg != null) items.add(sg);
                    }
                    if (!items.isEmpty()) db.setPlaylistSongs(pid, items);
                }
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
