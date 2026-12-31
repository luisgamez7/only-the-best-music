package com.otbm.music;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.ArrayList;
import java.util.List;

/**
 * Guarda de forma local (sin internet) tus canciones marcadas, ocultas,
 * nombres personalizados, última canción/cola, ajustes de reproducción y ecualizador.
 */
public class Prefs {
    private static final String PREF_NAME = "otbm_prefs_v1";
    private static final String KEY_MARKED_IDS = "marked_ids";
    private static final String KEY_ONLY_MARKED = "only_marked";
    private static final String KEY_REPEAT_MODE = "repeat_mode"; // 0=OFF, 1=ALL, 2=ONE
    private static final String KEY_SHUFFLE = "shuffle";
    private static final String KEY_DARK_THEME = "dark_theme";
    private static final String KEY_EQ_ENABLED = "eq_enabled";
    private static final String KEY_EQ_PRESET = "eq_preset";
    private static final String KEY_EQ_BANDS = "eq_bands";
    private static final String KEY_BASS_BOOST = "bass_boost";
    private static final String KEY_SORT_MODE = "sort_mode"; // 0=A-Z, 1=Recientes
    private static final String KEY_LAST_SONG_ID = "last_song_id";
    private static final String KEY_LAST_QUEUE_IDS = "last_queue_ids";
    private static final String KEY_PLAYBACK_SPEED = "playback_speed";
    private static final String KEY_CROSSFADE_SEC = "crossfade_sec";

    public static final int REPEAT_OFF = 0;
    public static final int REPEAT_ALL = 1;
    public static final int REPEAT_ONE = 2;

    public static final int SORT_NAME = 0;
    public static final int SORT_RECENT = 1;
    public static final int SORT_ARTIST_TITLE = 2;

    private final SharedPreferences sp;
    private final SharedPreferences titlesSp;

    public Prefs(Context context) {
        Context appCtx = context.getApplicationContext();
        this.sp = appCtx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        this.titlesSp = appCtx.getSharedPreferences("otbm_custom_titles_v1", Context.MODE_PRIVATE);
    }

    public List<Long> loadMarkedIds() {
        return loadIdList(KEY_MARKED_IDS);
    }

    public void saveMarkedIds(List<Long> ids) {
        saveIdList(KEY_MARKED_IDS, ids);
    }

    public List<Long> loadHiddenIds() {
        return loadIdList("hidden_ids");
    }

    public void saveHiddenIds(List<Long> ids) {
        saveIdList("hidden_ids", ids);
    }

    public List<Long> loadLastQueueIds() {
        return loadIdList(KEY_LAST_QUEUE_IDS);
    }

    public void saveLastQueueIds(List<Long> ids) {
        saveIdList(KEY_LAST_QUEUE_IDS, ids);
    }

    private List<Long> loadIdList(String key) {
        List<Long> list = new ArrayList<>();
        String raw = sp.getString(key, "");
        if (raw == null || raw.isEmpty()) return list;
        for (String p : raw.split(",")) {
            try {
                long id = Long.parseLong(p.trim());
                if (!list.contains(id)) list.add(id);
            } catch (NumberFormatException ignored) {}
        }
        return list;
    }

    private void saveIdList(String key, List<Long> ids) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < ids.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(ids.get(i));
        }
        sp.edit().putString(key, sb.toString()).apply();
    }

    public long getLastSongId() {
        return sp.getLong(KEY_LAST_SONG_ID, -1L);
    }

    public void setLastSongId(long id) {
        sp.edit().putLong(KEY_LAST_SONG_ID, id).apply();
    }

    public boolean isOnlyMarked() {
        return sp.getBoolean(KEY_ONLY_MARKED, true);
    }

    public void setOnlyMarked(boolean val) {
        sp.edit().putBoolean(KEY_ONLY_MARKED, val).apply();
    }

    public int getRepeatMode() {
        return sp.getInt(KEY_REPEAT_MODE, REPEAT_ALL);
    }

    public void setRepeatMode(int mode) {
        sp.edit().putInt(KEY_REPEAT_MODE, mode).apply();
    }

    public boolean isShuffle() {
        return sp.getBoolean(KEY_SHUFFLE, false);
    }

    public void setShuffle(boolean val) {
        sp.edit().putBoolean(KEY_SHUFFLE, val).apply();
    }

    public boolean isDarkTheme() {
        return sp.getBoolean(KEY_DARK_THEME, false);
    }

    public void setDarkTheme(boolean val) {
        sp.edit().putBoolean(KEY_DARK_THEME, val).apply();
    }

    public int getSortMode() {
        return sp.getInt(KEY_SORT_MODE, SORT_NAME);
    }

    public void setSortMode(int mode) {
        sp.edit().putInt(KEY_SORT_MODE, mode).apply();
    }

    public float getPlaybackSpeed() {
        return sp.getFloat(KEY_PLAYBACK_SPEED, 1.0f);
    }

    public void setPlaybackSpeed(float speed) {
        float clamped = Math.max(0.25f, Math.min(4.0f, speed));
        sp.edit().putFloat(KEY_PLAYBACK_SPEED, clamped).apply();
    }

    public int getCrossfadeSeconds() {
        return sp.getInt(KEY_CROSSFADE_SEC, 0);
    }

    public void setCrossfadeSeconds(int sec) {
        sp.edit().putInt(KEY_CROSSFADE_SEC, Math.max(0, Math.min(12, sec))).apply();
    }

    public boolean isEqEnabled() {
        return sp.getBoolean(KEY_EQ_ENABLED, true);
    }

    public void setEqEnabled(boolean val) {
        sp.edit().putBoolean(KEY_EQ_ENABLED, val).apply();
    }

    public int getEqPreset() {
        return sp.getInt(KEY_EQ_PRESET, -1);
    }

    public void setEqPreset(int preset) {
        sp.edit().putInt(KEY_EQ_PRESET, preset).apply();
    }

    public short[] loadEqBands(int count) {
        short[] res = new short[count];
        String raw = sp.getString(KEY_EQ_BANDS, "");
        if (raw == null || raw.isEmpty()) return res;
        String[] parts = raw.split(",");
        for (int i = 0; i < count && i < parts.length; i++) {
            try {
                res[i] = Short.parseShort(parts[i].trim());
            } catch (NumberFormatException ignored) {
                res[i] = 0;
            }
        }
        return res;
    }

    public void saveEqBands(short[] bands) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < bands.length; i++) {
            if (i > 0) sb.append(',');
            sb.append(bands[i]);
        }
        sp.edit().putString(KEY_EQ_BANDS, sb.toString()).apply();
    }

    public int getBassBoost() {
        return sp.getInt(KEY_BASS_BOOST, 0);
    }

    public void setBassBoost(int strength) {
        sp.edit().putInt(KEY_BASS_BOOST, Math.max(0, Math.min(1000, strength))).apply();
    }

    public int getVirtualizer() {
        return sp.getInt("virtualizer", 0);
    }

    public void setVirtualizer(int strength) {
        sp.edit().putInt("virtualizer", Math.max(0, Math.min(1000, strength))).apply();
    }

    public short getReverbPreset() {
        return (short) sp.getInt("reverb_preset", 0);
    }

    public void setReverbPreset(short preset) {
        sp.edit().putInt("reverb_preset", Math.max(0, Math.min(6, preset))).apply();
    }

    public int getLoudnessGainMb() {
        return sp.getInt("loudness_gain_mb", 0);
    }

    public void setLoudnessGainMb(int gainMb) {
        sp.edit().putInt("loudness_gain_mb", Math.max(0, Math.min(1500, gainMb))).apply();
    }

    public boolean isCompressorEnabled() {
        return sp.getBoolean("compressor_enabled", false);
    }

    public void setCompressorEnabled(boolean enabled) {
        sp.edit().putBoolean("compressor_enabled", enabled).apply();
    }

    public int getAudioDelayMs() {
        return sp.getInt("audio_delay_ms", 0);
    }

    public void setAudioDelayMs(int delayMs) {
        sp.edit().putInt("audio_delay_ms", Math.max(-500, Math.min(500, delayMs))).apply();
    }

    public String getNamedEqPreset() {
        return sp.getString("eq_named_preset", "");
    }

    public void setNamedEqPreset(String name) {
        sp.edit().putString("eq_named_preset", name == null ? "" : name).apply();
    }

    public short[] loadCustomSavedEqBands(int count) {
        String raw = sp.getString("eq_custom_saved_bands", "");
        if (raw == null || raw.isEmpty()) return null;
        short[] res = new short[count];
        String[] parts = raw.split(",");
        for (int i = 0; i < count && i < parts.length; i++) {
            try {
                res[i] = Short.parseShort(parts[i].trim());
            } catch (NumberFormatException ignored) {
                res[i] = 0;
            }
        }
        return res;
    }

    public void saveCustomSavedEqBands(short[] bands) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < bands.length; i++) {
            if (i > 0) sb.append(',');
            sb.append(bands[i]);
        }
        sp.edit().putString("eq_custom_saved_bands", sb.toString()).apply();
    }

    public boolean isHwDecodePreferred() {
        return sp.getBoolean("hw_decode_preferred", true);
    }

    public void setHwDecodePreferred(boolean val) {
        sp.edit().putBoolean("hw_decode_preferred", val).apply();
    }

    public String getCustomTitle(long songId) {
        return titlesSp.getString(String.valueOf(songId), null);
    }

    public void setCustomTitle(long songId, String newTitle) {
        String key = String.valueOf(songId);
        if (newTitle == null || newTitle.trim().isEmpty()) {
            titlesSp.edit().remove(key).apply();
        } else {
            titlesSp.edit().putString(key, newTitle.trim()).apply();
        }
    }

    public String getCustomVideoTitle(long videoId) {
        return sp.getString("custom_video_title_" + videoId, null);
    }

    public void setCustomVideoTitle(long videoId, String newTitle) {
        String key = "custom_video_title_" + videoId;
        if (newTitle == null || newTitle.trim().isEmpty()) {
            sp.edit().remove(key).apply();
        } else {
            sp.edit().putString(key, newTitle.trim()).apply();
        }
    }

    public java.util.Map<String, String> exportAllCustomTitles() {
        java.util.Map<String, String> out = new java.util.HashMap<>();
        java.util.Map<String, ?> all = titlesSp.getAll();
        for (java.util.Map.Entry<String, ?> e : all.entrySet()) {
            if (e.getValue() instanceof String) {
                out.put(e.getKey(), (String) e.getValue());
            }
        }
        return out;
    }

    public void importCustomTitles(java.util.Map<String, String> map) {
        if (map == null) return;
        SharedPreferences.Editor ed = titlesSp.edit();
        for (java.util.Map.Entry<String, String> e : map.entrySet()) {
            String v = e.getValue();
            if (v != null && !v.trim().isEmpty()) {
                ed.putString(e.getKey(), v.trim());
            }
        }
        ed.apply();
    }

    // ---- Perfiles automáticos por salida (v3.0: speaker / wired / bt) ----
    public boolean isAutoOutputProfileEnabled() {
        return sp.getBoolean("auto_output_profile", false);
    }

    public void setAutoOutputProfileEnabled(boolean enabled) {
        sp.edit().putBoolean("auto_output_profile", enabled).apply();
    }

    public boolean hasOutputProfile(String key) {
        return sp.contains("prof_" + key + "_bands");
    }

    public void saveOutputProfile(String key, short[] bands, int bass, int virt, short reverb, int loudness, boolean comp) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < bands.length; i++) {
            if (i > 0) sb.append(',');
            sb.append(bands[i]);
        }
        sp.edit()
                .putString("prof_" + key + "_bands", sb.toString())
                .putInt("prof_" + key + "_bass", bass)
                .putInt("prof_" + key + "_virt", virt)
                .putInt("prof_" + key + "_reverb", reverb)
                .putInt("prof_" + key + "_loud", loudness)
                .putBoolean("prof_" + key + "_comp", comp)
                .apply();
    }

    public void applyOutputProfileToCurrentPrefs(String key, int defaultBandCount) {
        if (!hasOutputProfile(key)) return;
        String raw = sp.getString("prof_" + key + "_bands", "");
        short[] res = new short[defaultBandCount];
        if (raw != null && !raw.isEmpty()) {
            String[] parts = raw.split(",");
            for (int i = 0; i < defaultBandCount && i < parts.length; i++) {
                try { res[i] = Short.parseShort(parts[i].trim()); } catch (Exception ignored) {}
            }
        }
        saveEqBands(res);
        setBassBoost(sp.getInt("prof_" + key + "_bass", 0));
        setVirtualizer(sp.getInt("prof_" + key + "_virt", 0));
        setReverbPreset((short) sp.getInt("prof_" + key + "_reverb", 0));
        setLoudnessGainMb(sp.getInt("prof_" + key + "_loud", 0));
        setCompressorEnabled(sp.getBoolean("prof_" + key + "_comp", false));
        setEqPreset(-1);
        setNamedEqPreset("");
    }

    // ---- ReplayGain y motor LibVLC (v3.1 — Bloque 1) ----
    public static final int RG_OFF = 0;
    public static final int RG_TRACK = 1;
    public static final int RG_ALBUM = 2;

    public int getReplayGainMode() {
        return sp.getInt("rg_mode", RG_OFF);
    }

    public void setReplayGainMode(int mode) {
        sp.edit().putInt("rg_mode", Math.max(0, Math.min(2, mode))).apply();
    }

    public int getReplayGainPreampDb() {
        return sp.getInt("rg_preamp_db", 0);
    }

    public void setReplayGainPreampDb(int db) {
        sp.edit().putInt("rg_preamp_db", Math.max(-6, Math.min(6, db))).apply();
    }

    public boolean isForceLibVlc() {
        return sp.getBoolean("force_libvlc", false);
    }

    public void setForceLibVlc(boolean force) {
        sp.edit().putBoolean("force_libvlc", force).apply();
    }

    // ---- Ecualizador de 10 bandas + Preamplificador + Auto por canción/género (v3.2 — Bloque 2) ----
    public static final int[] EQ_10_FREQS_HZ = {31, 62, 125, 250, 500, 1000, 2000, 4000, 8000, 16000};

    public boolean isEq10BandMode() {
        return sp.getBoolean("eq_10_band_mode", true);
    }

    public void setEq10BandMode(boolean enabled) {
        sp.edit().putBoolean("eq_10_band_mode", enabled).apply();
    }

    public float getEqPreampDb() {
        return sp.getFloat("eq_preamp_db", 0f);
    }

    public void setEqPreampDb(float db) {
        float clamped = Math.max(-12f, Math.min(12f, db));
        sp.edit().putFloat("eq_preamp_db", clamped).apply();
    }

    public short[] loadEq10Bands() {
        short[] res = new short[10];
        String raw = sp.getString("eq_10_bands", "");
        if (raw == null || raw.isEmpty()) {
            // Inicializa suavemente desde las 5 bandas guardadas si ya existían
            short[] legacy5 = loadEqBands(5);
            for (int i = 0; i < 10; i++) {
                float t = (i / 9f) * 4f;
                int i0 = (int) Math.floor(t);
                int i1 = Math.min(4, i0 + 1);
                float frac = t - i0;
                res[i] = (short) Math.round(legacy5[i0] * (1f - frac) + legacy5[i1] * frac);
            }
            return res;
        }
        String[] parts = raw.split(",");
        for (int i = 0; i < 10 && i < parts.length; i++) {
            try { res[i] = Short.parseShort(parts[i].trim()); } catch (NumberFormatException ignored) {}
        }
        return res;
    }

    public void saveEq10Bands(short[] bands) {
        if (bands == null) return;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 10; i++) {
            if (i > 0) sb.append(',');
            sb.append(i < bands.length ? bands[i] : 0);
        }
        sp.edit().putString("eq_10_bands", sb.toString()).apply();
    }

    public short[] loadCustomSavedEq10Bands() {
        String raw = sp.getString("eq_custom_10_bands", "");
        if (raw == null || raw.isEmpty()) return null;
        short[] res = new short[10];
        String[] parts = raw.split(",");
        for (int i = 0; i < 10 && i < parts.length; i++) {
            try { res[i] = Short.parseShort(parts[i].trim()); } catch (NumberFormatException ignored) {}
        }
        return res;
    }

    public void saveCustomSavedEq10Bands(short[] bands) {
        if (bands == null) return;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 10; i++) {
            if (i > 0) sb.append(',');
            sb.append(i < bands.length ? bands[i] : 0);
        }
        sp.edit().putString("eq_custom_10_bands", sb.toString()).apply();
    }

    public boolean isAutoEqSongGenreEnabled() {
        return sp.getBoolean("auto_eq_song_genre", true);
    }

    public void setAutoEqSongGenreEnabled(boolean enabled) {
        sp.edit().putBoolean("auto_eq_song_genre", enabled).apply();
    }

    // ---- Copia de seguridad automática diaria (1 archivo rotativo ~10-200 KB) (v3.5 — Bloque 5) ----
    public boolean isAutoBackupEnabled() {
        return sp.getBoolean("auto_backup_enabled", true);
    }

    public void setAutoBackupEnabled(boolean enabled) {
        sp.edit().putBoolean("auto_backup_enabled", enabled).apply();
    }

    public long getLastAutoBackupMs() {
        return sp.getLong("last_auto_backup_ms", 0L);
    }

    public void setLastAutoBackupMs(long ts) {
        sp.edit().putLong("last_auto_backup_ms", ts).apply();
    }

    // ---- Sistema avanzado de letras sincronizadas (v3.7) ----
    public int getLyricsOffsetMs(long songId) {
        if (songId <= 0) return 0;
        return sp.getInt("lyrics_offset_ms_" + songId, 0);
    }

    public void setLyricsOffsetMs(long songId, int offsetMs) {
        if (songId <= 0) return;
        int clamped = Math.max(-30000, Math.min(30000, offsetMs));
        sp.edit().putInt("lyrics_offset_ms_" + songId, clamped).apply();
    }

    public boolean isAutoLyricsEnabled() {
        return sp.getBoolean("auto_lyrics_enabled", true);
    }

    public void setAutoLyricsEnabled(boolean enabled) {
        sp.edit().putBoolean("auto_lyrics_enabled", enabled).apply();
    }

    public int getLyricsFontSizeSp() {
        return sp.getInt("lyrics_font_size_sp", 17);
    }

    public void setLyricsFontSizeSp(int spSize) {
        int clamped = Math.max(13, Math.min(34, spSize));
        sp.edit().putInt("lyrics_font_size_sp", clamped).apply();
    }

    // ---- v4.7: Ocultar tiempos, color de letras y colores de dueto (Hombre / Mujer / Juntos) ----
    public boolean isShowLyricsTimestamps() {
        return sp.getBoolean("lyrics_show_timestamps", false);
    }

    public void setShowLyricsTimestamps(boolean show) {
        sp.edit().putBoolean("lyrics_show_timestamps", show).apply();
    }

    /** 0 = color automático del tema. */
    public int getLyricsActiveColor() {
        return sp.getInt("lyrics_active_color", 0);
    }

    public void setLyricsActiveColor(int color) {
        sp.edit().putInt("lyrics_active_color", color).apply();
    }

    /** 0 = usa color global. */
    public int getLyricsSongActiveColor(long songId) {
        return sp.getInt("lyrics_song_color_" + songId, 0);
    }

    public void setLyricsSongActiveColor(long songId, int color) {
        String key = "lyrics_song_color_" + songId;
        if (color == 0) sp.edit().remove(key).apply();
        else sp.edit().putInt(key, color).apply();
    }

    public int getDuetMaleColor() {
        return sp.getInt("lyrics_duet_male_color", LyricsVoiceHelper.DEFAULT_MALE_COLOR);
    }

    public void setDuetMaleColor(int color) {
        sp.edit().putInt("lyrics_duet_male_color", color).apply();
    }

    public int getDuetFemaleColor() {
        return sp.getInt("lyrics_duet_female_color", LyricsVoiceHelper.DEFAULT_FEMALE_COLOR);
    }

    public void setDuetFemaleColor(int color) {
        sp.edit().putInt("lyrics_duet_female_color", color).apply();
    }

    public int getDuetBothColor() {
        return sp.getInt("lyrics_duet_both_color", LyricsVoiceHelper.DEFAULT_BOTH_COLOR);
    }

    public void setDuetBothColor(int color) {
        sp.edit().putInt("lyrics_duet_both_color", color).apply();
    }

    // ---- Traductor opcional de títulos EN → ES y subtítulos de video (v3.8) ----
    public boolean isTitleTranslatorEnabled() {
        return sp.getBoolean("title_translator_enabled", true);
    }

    public void setTitleTranslatorEnabled(boolean enabled) {
        sp.edit().putBoolean("title_translator_enabled", enabled).apply();
    }

    public int getVideoSubFontSizeSp() {
        return sp.getInt("video_sub_size_sp", 17);
    }

    public void setVideoSubFontSizeSp(int spSize) {
        sp.edit().putInt("video_sub_size_sp", Math.max(12, Math.min(32, spSize))).apply();
    }

    public int getVideoSubDelayMs() {
        return sp.getInt("video_sub_delay_ms", 0);
    }

    public void setVideoSubDelayMs(int ms) {
        sp.edit().putInt("video_sub_delay_ms", Math.max(-30000, Math.min(30000, ms))).apply();
    }

    // ---- v5.0: Limpieza automática, formato estricto y persistencia en 3 capas ----
    public boolean isAutoCleanEnabled() {
        return sp.getBoolean("clean_auto_enabled", true);
    }

    public void setAutoCleanEnabled(boolean enabled) {
        sp.edit().putBoolean("clean_auto_enabled", enabled).apply();
    }

    /** false = solo mostrar nombre limpio en pantalla (defecto); true = renombrar archivo físico + ID3. */
    public boolean isCleanRenamePhysical() {
        return sp.getBoolean("clean_rename_physical", false);
    }

    public void setCleanRenamePhysical(boolean physical) {
        sp.edit().putBoolean("clean_rename_physical", physical).apply();
    }

    public String getCustomCleanRulesRaw() {
        return sp.getString("clean_custom_rules", "");
    }

    public void setCustomCleanRulesRaw(String raw) {
        sp.edit().putString("clean_custom_rules", raw == null ? "" : raw).apply();
    }

    public java.util.List<String> getCustomCleanRules() {
        return NameCleaner.parseCustomRules(getCustomCleanRulesRaw());
    }

    public void setCustomCleanRules(java.util.List<String> rules) {
        setCustomCleanRulesRaw(NameCleaner.joinCustomRules(rules));
    }

    public String getLastCleanUndoJson() {
        return sp.getString("clean_last_undo_json", "");
    }

    public void setLastCleanUndoJson(String json) {
        sp.edit().putString("clean_last_undo_json", json == null ? "" : json).apply();
    }

    public void saveOriginalTagBackup(long songId, String origArtist, String origTitle, String origPath) {
        String key = "orig_tag_" + songId;
        if (sp.contains(key)) return; // Conserva siempre el respaldo más antiguo (etiquetas originales reales)
        String val = (origArtist == null ? "" : origArtist.replace("\t", " ")) + "\t"
                + (origTitle == null ? "" : origTitle.replace("\t", " ")) + "\t"
                + (origPath == null ? "" : origPath.replace("\t", " "));
        sp.edit().putString(key, val).apply();
    }

    public String getOriginalTagBackup(long songId) {
        return sp.getString("orig_tag_" + songId, "");
    }

    public boolean isSongAutoCleaned(long songId) {
        return sp.getBoolean("auto_cleaned_" + songId, false);
    }

    public void markSongAutoCleaned(long songId, boolean done) {
        sp.edit().putBoolean("auto_cleaned_" + songId, done).apply();
    }

    public String getExternalBackupHandledStamp() {
        return sp.getString("ext_backup_handled_stamp", "");
    }

    public void setExternalBackupHandledStamp(String stamp) {
        sp.edit().putString("ext_backup_handled_stamp", stamp == null ? "" : stamp).apply();
    }

    public long getLastExternalBackupWriteMs() {
        return sp.getLong("ext_backup_last_write_ms", 0L);
    }

    public void setLastExternalBackupWriteMs(long ms) {
        sp.edit().putLong("ext_backup_last_write_ms", ms).apply();
    }

    public void saveCleanHistoryEntry(long songId, String oldName, String cleanName, String cleanArtist) {
        try {
            org.json.JSONObject obj = getCleanHistoryMapJson();
            org.json.JSONObject entry = new org.json.JSONObject();
            entry.put("old", oldName == null ? "" : oldName);
            entry.put("clean", cleanName == null ? "" : cleanName);
            entry.put("artist", cleanArtist == null ? "" : cleanArtist);
            obj.put(String.valueOf(songId), entry);
            sp.edit().putString("clean_history_map", obj.toString()).apply();
        } catch (Throwable ignored) {}
    }

    public org.json.JSONObject getCleanHistoryMapJson() {
        String raw = sp.getString("clean_history_map", "");
        if (raw == null || raw.isEmpty()) return new org.json.JSONObject();
        try {
            return new org.json.JSONObject(raw);
        } catch (Throwable ignored) {
            return new org.json.JSONObject();
        }
    }

    /**
     * Guarda en lote títulos limpios, historial y marcas auto_cleaned en una sola escritura O(N),
     * evitando miles de .apply() y reescrituras JSON O(N²) durante el escaneo inicial.
     */
    public void saveAutoCleanBatch(java.util.Map<Long, String> newTitles,
                                   java.util.Map<Long, String[]> newHistory,
                                   java.util.List<Long> cleanedIds) {
        try {
            if (newTitles != null && !newTitles.isEmpty()) {
                SharedPreferences.Editor ted = titlesSp.edit();
                for (java.util.Map.Entry<Long, String> e : newTitles.entrySet()) {
                    String val = e.getValue();
                    if (e.getKey() != null && val != null && !val.trim().isEmpty()) {
                        ted.putString(String.valueOf(e.getKey()), val.trim());
                    }
                }
                ted.apply();
            }

            boolean hasHist = newHistory != null && !newHistory.isEmpty();
            boolean hasIds = cleanedIds != null && !cleanedIds.isEmpty();
            if (!hasHist && !hasIds) return;

            SharedPreferences.Editor ed = sp.edit();
            if (hasHist) {
                org.json.JSONObject obj = getCleanHistoryMapJson();
                for (java.util.Map.Entry<Long, String[]> e : newHistory.entrySet()) {
                    if (e.getKey() == null || e.getValue() == null || e.getValue().length < 3) continue;
                    org.json.JSONObject entry = new org.json.JSONObject();
                    entry.put("old", e.getValue()[0] == null ? "" : e.getValue()[0]);
                    entry.put("clean", e.getValue()[1] == null ? "" : e.getValue()[1]);
                    entry.put("artist", e.getValue()[2] == null ? "" : e.getValue()[2]);
                    obj.put(String.valueOf(e.getKey()), entry);
                }
                ed.putString("clean_history_map", obj.toString());
            }
            if (hasIds) {
                for (Long id : cleanedIds) {
                    if (id != null) ed.putBoolean("auto_cleaned_" + id, true);
                }
            }
            ed.apply();
        } catch (Throwable ignored) {}
    }

    public java.util.Map<String, String> getCustomTitlesSnapshot() {
        return exportAllCustomTitles();
    }

    // ---- v5.2: Carpeta visible de descargas/recortes, portapapeles, cola e historial ----
    public String getMediaOutputRelPath() {
        String p = sp.getString("media_output_rel_path", "Music/OnlyTheBestMusic");
        return (p == null || p.trim().isEmpty()) ? "Music/OnlyTheBestMusic" : p.trim();
    }

    public void setMediaOutputRelPath(String relPath) {
        if (relPath == null || relPath.trim().isEmpty()) relPath = "Music/OnlyTheBestMusic";
        sp.edit().putString("media_output_rel_path", relPath.trim()).apply();
    }

    public String getLastClipboardPromptUrl() {
        return sp.getString("last_clipboard_prompt_url", "");
    }

    public void setLastClipboardPromptUrl(String url) {
        sp.edit().putString("last_clipboard_prompt_url", url == null ? "" : url).apply();
    }

    public String getDownloadQueueJson() {
        return sp.getString("dl_queue_json", "");
    }

    public void setDownloadQueueJson(String json) {
        sp.edit().putString("dl_queue_json", json == null ? "" : json).apply();
    }

    public String getDownloadHistoryJson() {
        return sp.getString("dl_history_json", "");
    }

    public void setDownloadHistoryJson(String json) {
        sp.edit().putString("dl_history_json", json == null ? "" : json).apply();
    }
}
