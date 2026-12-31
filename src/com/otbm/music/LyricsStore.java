package com.otbm.music;

import android.content.Context;
import android.content.SharedPreferences;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

/**
 * Caché local persistente de letras (v3.7) con origen claro:
 * - "manual": pegada, sincronizada a mano, editada o importada desde .lrc
 * - "embedded": incrustada dentro del archivo MP3 (SYLT / USLT)
 * - "auto": descargada automáticamente de LRCLIB (funciona offline para siempre)
 */
public class LyricsStore {
    private static final String PREFS = "otbm_lyrics_meta_v1";
    public static final String ORIGIN_MANUAL = "manual";
    public static final String ORIGIN_EMBEDDED = "embedded";
    public static final String ORIGIN_AUTO = "auto";

    public static class Resolved {
        public final LyricsParser.Result result;
        public final String rawText;
        public final String origin; // manual | embedded | auto
        public final String matchInfo;

        public Resolved(LyricsParser.Result result, String rawText, String origin, String matchInfo) {
            this.result = result;
            this.rawText = rawText != null ? rawText : "";
            this.origin = origin != null ? origin : ORIGIN_MANUAL;
            this.matchInfo = matchInfo != null ? matchInfo : "";
        }

        public String originLabel() {
            String base;
            if (ORIGIN_EMBEDDED.equals(origin)) base = "Incrustada (MP3)";
            else if (ORIGIN_AUTO.equals(origin)) base = "Automática (LRCLIB)";
            else base = "Manual";
            if (result != null && result.hasWordTimings) base += " · Karaoke palabra";
            else if (result != null && result.synced) base += " · Sincronizada";
            else base += " · Texto";
            return base;
        }
    }

    private static File cacheDir(Context ctx) {
        File dir = new File(ctx.getFilesDir(), "lyrics_cache");
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    private static File fileFor(Context ctx, long songId) {
        return new File(cacheDir(ctx), "song_" + songId + ".lrc");
    }

    public static void save(Context ctx, long songId, String rawLrc, String origin, String matchInfo) {
        if (ctx == null || songId <= 0 || rawLrc == null || rawLrc.trim().isEmpty()) return;
        try {
            File f = fileFor(ctx, songId);
            try (FileOutputStream fos = new FileOutputStream(f)) {
                fos.write(rawLrc.getBytes(StandardCharsets.UTF_8));
            }
            SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            sp.edit()
                    .putString("origin_" + songId, origin == null ? ORIGIN_MANUAL : origin)
                    .putString("match_" + songId, matchInfo == null ? "" : matchInfo)
                    .apply();
        } catch (Throwable ignored) {}
    }

    public static void clear(Context ctx, long songId) {
        if (ctx == null || songId <= 0) return;
        try {
            File f = fileFor(ctx, songId);
            if (f.exists()) f.delete();
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .edit()
                    .remove("origin_" + songId)
                    .remove("match_" + songId)
                    .apply();
        } catch (Throwable ignored) {}
    }

    private static Resolved loadSavedOnly(Context ctx, long songId) {
        if (ctx == null || songId <= 0) return null;
        File f = fileFor(ctx, songId);
        if (!f.exists() || f.length() == 0) return null;
        try (FileInputStream fis = new FileInputStream(f)) {
            byte[] data = new byte[(int) Math.min(f.length(), 1024 * 1024)];
            int read = 0;
            while (read < data.length) {
                int r = fis.read(data, read, data.length - read);
                if (r <= 0) break;
                read += r;
            }
            String raw = new String(data, 0, read, StandardCharsets.UTF_8);
            SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            String origin = sp.getString("origin_" + songId, ORIGIN_AUTO);
            String match = sp.getString("match_" + songId, "");
            LyricsParser.Result parsed = LyricsParser.parseLrcText(raw, origin);
            if (parsed != null && !parsed.lines.isEmpty()) {
                return new Resolved(parsed, raw, origin, match);
            }
        } catch (Throwable ignored) {}
        return null;
    }

    /**
     * Prioridad estricta (100% offline):
     * 1) Manual guardada (pegada / sincronizada a mano / editada / importada)
     * 2) Archivo .lrc externo en la misma carpeta con el mismo nombre
     * 3) Letra incrustada dentro del MP3 (SYLT / USLT)
     * 4) Letra automática previamente guardada desde LRCLIB
     */
    public static Resolved resolveLocal(Context ctx, Song song) {
        if (ctx == null || song == null) return null;
        Resolved saved = loadSavedOnly(ctx, song.id);
        if (saved != null && ORIGIN_MANUAL.equals(saved.origin)) {
            return saved;
        }
        LyricsParser.Result sidecar = LyricsParser.loadExternalSidecarOnly(song);
        if (sidecar != null && !sidecar.lines.isEmpty()) {
            return new Resolved(sidecar, LyricsParser.toLrcText(sidecar, 0L), ORIGIN_MANUAL, ".lrc en la misma carpeta");
        }
        LyricsParser.Result embedded = LyricsParser.loadEmbeddedOnly(song);
        if (embedded != null && !embedded.lines.isEmpty()) {
            return new Resolved(embedded, LyricsParser.toLrcText(embedded, 0L), ORIGIN_EMBEDDED, embedded.source);
        }
        if (saved != null) {
            return saved;
        }
        return null;
    }

    public static class SavedLyricItem {
        public final long songId;
        public final String rawText;
        public final String origin;
        public final String matchInfo;

        public SavedLyricItem(long songId, String rawText, String origin, String matchInfo) {
            this.songId = songId;
            this.rawText = rawText != null ? rawText : "";
            this.origin = origin != null ? origin : ORIGIN_MANUAL;
            this.matchInfo = matchInfo != null ? matchInfo : "";
        }
    }

    /** Exporta TODAS las letras guardadas en caché local para incluirlas en el respaldo externo. */
    public static java.util.List<SavedLyricItem> exportAllLyrics(Context ctx) {
        java.util.List<SavedLyricItem> out = new java.util.ArrayList<>();
        if (ctx == null) return out;
        try {
            File dir = cacheDir(ctx);
            File[] files = dir.listFiles();
            if (files == null) return out;
            SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            for (File f : files) {
                String name = f.getName();
                if (!name.startsWith("song_") || !name.endsWith(".lrc") || f.length() == 0) continue;
                try {
                    long id = Long.parseLong(name.substring(5, name.length() - 4));
                    try (FileInputStream fis = new FileInputStream(f)) {
                        byte[] data = new byte[(int) Math.min(f.length(), 1024 * 1024)];
                        int read = 0;
                        while (read < data.length) {
                            int r = fis.read(data, read, data.length - read);
                            if (r <= 0) break;
                            read += r;
                        }
                        String raw = new String(data, 0, read, StandardCharsets.UTF_8);
                        if (!raw.trim().isEmpty()) {
                            String origin = sp.getString("origin_" + id, ORIGIN_MANUAL);
                            String match = sp.getString("match_" + id, "");
                            out.add(new SavedLyricItem(id, raw, origin, match));
                        }
                    }
                } catch (Throwable ignored) {}
            }
        } catch (Throwable ignored) {}
        return out;
    }

    public static void importLyrics(Context ctx, long songId, String rawText, String origin, String matchInfo) {
        save(ctx, songId, rawText, origin, matchInfo);
    }
}
