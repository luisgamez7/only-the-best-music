package com.otbm.music;

import android.content.Context;
import android.provider.MediaStore;
import android.database.Cursor;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Constructor de Listas Inteligentes automáticas según reglas (v3.5 — Bloque 5):
 * - Las que no oyes hace más de 30 días
 * - Las más escuchadas
 * - Las que tienen letra guardada / sincronizada
 * - Agregadas recientemente (últimos 30 días)
 * - Sin carátula
 * - Por década (2020s, 2010s, 2000s, 1990s, 1980s…)
 */
public class SmartPlaylistsHelper {

    public static class SmartList {
        public final String title;
        public final String subtitle;
        public final List<Song> songs;

        public SmartList(String title, String subtitle, List<Song> songs) {
            this.title = title;
            this.subtitle = subtitle;
            this.songs = songs;
        }
    }

    public static List<SmartList> buildAll(Context ctx, List<Song> allSongs, LibraryDb db) {
        List<SmartList> result = new ArrayList<>();
        if (allSongs == null || allSongs.isEmpty()) return result;

        long nowMs = System.currentTimeMillis();
        long thirtyDaysMs = 30L * 24L * 60L * 60L * 1000L;
        long thirtyDaysSec = 30L * 24L * 60L * 60L;
        long nowSec = nowMs / 1000L;

        // 1) Más escuchadas
        List<Song> mostPlayed = new ArrayList<>();
        for (Song s : allSongs) {
            if (s.playCount > 0) mostPlayed.add(s);
        }
        Collections.sort(mostPlayed, new Comparator<Song>() {
            @Override public int compare(Song a, Song b) {
                return Integer.compare(b.playCount, a.playCount);
            }
        });
        if (!mostPlayed.isEmpty()) {
            if (mostPlayed.size() > 50) mostPlayed = new ArrayList<>(mostPlayed.subList(0, 50));
            result.add(new SmartList("🔥 Más escuchadas", mostPlayed.size() + " canciones favoritas por reproducción", mostPlayed));
        }

        // 2) Olvidadas (+30 días sin escuchar)
        List<Song> forgotten = new ArrayList<>();
        for (Song s : allSongs) {
            if (s.lastPlayedAt == 0L || (nowMs - s.lastPlayedAt) > thirtyDaysMs) {
                forgotten.add(s);
            }
        }
        if (!forgotten.isEmpty()) {
            result.add(new SmartList("🕒 Sin escuchar hace +30 días", forgotten.size() + " canciones para redescubrir", forgotten));
        }

        // 3) Con letra guardada / sincronizada
        Set<Long> lyricIds = db.loadAllIndexedLyrics().keySet();
        List<Song> withLyrics = new ArrayList<>();
        for (Song s : allSongs) {
            if (lyricIds.contains(s.id)) withLyrics.add(s);
        }
        if (!withLyrics.isEmpty()) {
            result.add(new SmartList("📝 Con letra lista", withLyrics.size() + " canciones indexadas con letra", withLyrics));
        }

        // 4) Agregadas recientemente (últimos 30 días)
        List<Song> recent = new ArrayList<>();
        for (Song s : allSongs) {
            if (s.dateAdded > 0 && (nowSec - s.dateAdded) <= thirtyDaysSec) {
                recent.add(s);
            }
        }
        Collections.sort(recent, new Comparator<Song>() {
            @Override public int compare(Song a, Song b) {
                return Long.compare(b.dateAdded, a.dateAdded);
            }
        });
        if (!recent.isEmpty()) {
            result.add(new SmartList("🆕 Agregadas este mes", recent.size() + " canciones nuevas", recent));
        }

        // 5) Sin carátula
        List<Song> noCover = new ArrayList<>();
        for (Song s : allSongs) {
            if (s.id > 0 && s.path != null && !s.path.startsWith("http://") && !s.path.startsWith("https://")) {
                if (!ArtworkLoader.hasLocalCover(ctx, s)) noCover.add(s);
            }
        }
        if (!noCover.isEmpty()) {
            result.add(new SmartList("🖼 Sin carátula", noCover.size() + " canciones para ponerles portada", noCover));
        }

        // 6) Por década (consultando MediaStore.Audio.Media.YEAR)
        Map<Long, Integer> yearsById = loadYearsMap(ctx);
        Map<Integer, List<Song>> byDecade = new LinkedHashMap<>();
        for (Song s : allSongs) {
            Integer y = yearsById.get(s.id);
            if (y == null || y < 1930 || y > 2035) continue;
            int dec = (y / 10) * 10;
            List<Song> lst = byDecade.get(dec);
            if (lst == null) {
                lst = new ArrayList<>();
                byDecade.put(dec, lst);
            }
            lst.add(s);
        }
        List<Integer> decKeys = new ArrayList<>(byDecade.keySet());
        Collections.sort(decKeys, Collections.reverseOrder());
        for (int dec : decKeys) {
            List<Song> lst = byDecade.get(dec);
            result.add(new SmartList("📅 Década " + dec + "s", lst.size() + " canciones de " + dec + "–" + (dec + 9), lst));
        }

        return result;
    }

    private static Map<Long, Integer> loadYearsMap(Context ctx) {
        Map<Long, Integer> map = new HashMap<>();
        Cursor c = null;
        try {
            c = ctx.getContentResolver().query(
                    MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                    new String[]{MediaStore.Audio.Media._ID, MediaStore.Audio.Media.YEAR},
                    MediaStore.Audio.Media.YEAR + " > 0", null, null);
            if (c != null) {
                while (c.moveToNext()) {
                    map.put(c.getLong(0), c.getInt(1));
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (c != null) c.close();
        }
        return map;
    }
}
