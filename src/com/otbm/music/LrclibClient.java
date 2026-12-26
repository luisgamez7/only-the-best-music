package com.otbm.music;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Cliente ligero en Java puro para LRCLIB (gratis y sin API key).
 * v3.7: cuando hay varias versiones, elige automáticamente la que mejor coincide
 * en duración (y sincronización) con el archivo local, e informa cuál eligió.
 */
public class LrclibClient {

    public static class LrcResponse {
        public final String trackName;
        public final String artistName;
        public final String albumName;
        public final int durationSec;
        public final String syncedLyrics;
        public final String plainLyrics;
        public final String matchSummary;

        public LrcResponse(String trackName, String artistName, String albumName,
                           int durationSec, String syncedLyrics, String plainLyrics, String matchSummary) {
            this.trackName = trackName != null ? trackName : "";
            this.artistName = artistName != null ? artistName : "";
            this.albumName = albumName != null ? albumName : "";
            this.durationSec = durationSec;
            this.syncedLyrics = syncedLyrics != null ? syncedLyrics : "";
            this.plainLyrics = plainLyrics != null ? plainLyrics : "";
            this.matchSummary = matchSummary != null ? matchSummary : "";
        }

        public boolean hasSynced() {
            return syncedLyrics != null && !syncedLyrics.trim().isEmpty();
        }

        public String bestText() {
            return hasSynced() ? syncedLyrics : plainLyrics;
        }
    }

    public static LrcResponse fetchForSong(Song song) throws Exception {
        if (song == null) throw new Exception("Canción inválida");
        String title = cleanQuery(song.title);
        String artist = cleanArtist(song.artist);
        String album = cleanAlbum(song.album);
        int durSec = (int) Math.max(0, Math.round(song.durationMs / 1000.0));

        LrcResponse exactCandidate = null;
        // 1) Intento exacto via /api/get
        if (!artist.isEmpty() && !title.isEmpty()) {
            StringBuilder url = new StringBuilder("https://lrclib.net/api/get?track_name=")
                    .append(enc(title))
                    .append("&artist_name=").append(enc(artist));
            if (!album.isEmpty()) url.append("&album_name=").append(enc(album));
            if (durSec > 10) url.append("&duration=").append(durSec);
            String json = httpGet(url.toString());
            if (json != null && !json.isEmpty()) {
                LrcResponse r = parseObject(new JSONObject(json), durSec);
                if (r != null && r.hasSynced()) {
                    if (durSec <= 0 || r.durationSec <= 0 || Math.abs(r.durationSec - durSec) <= 3) {
                        return r;
                    }
                    exactCandidate = r;
                } else if (r != null) {
                    exactCandidate = r;
                }
            }
        }

        // 2) Búsqueda flexible via /api/search: evalúa TODAS las versiones y elige la mejor por duración
        String q = (artist + " " + title).trim();
        if (q.isEmpty()) q = title;
        if (q.isEmpty()) return exactCandidate;

        String searchJson = httpGet("https://lrclib.net/api/search?q=" + enc(q));
        LrcResponse best = exactCandidate;
        double bestScore = best != null ? scoreCandidate(best, title, artist, durSec) : -1e9;

        if (searchJson != null && searchJson.trim().startsWith("[")) {
            JSONArray arr = new JSONArray(searchJson);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                LrcResponse cand = parseObject(o, durSec);
                if (cand == null) continue;
                double sc = scoreCandidate(cand, title, artist, durSec);
                if (sc > bestScore) {
                    bestScore = sc;
                    best = cand;
                }
            }
        }
        return best;
    }

    private static double scoreCandidate(LrcResponse cand, String targetTitle, String targetArtist, int targetDurSec) {
        double score = 0.0;
        // Prioridad fuerte a letra sincronizada
        if (cand.hasSynced()) score += 500.0;
        // Coincidencia de duración (crucial para elegir entre radio edit / extended / vivo)
        if (targetDurSec > 0 && cand.durationSec > 0) {
            int diff = Math.abs(cand.durationSec - targetDurSec);
            if (diff <= 1) score += 260.0;
            else if (diff <= 3) score += 220.0;
            else if (diff <= 6) score += 170.0;
            else if (diff <= 12) score += 100.0;
            else if (diff <= 25) score += 30.0;
            else score -= Math.min(200.0, diff * 2.0);
        }
        // Coincidencia de título y artista
        String normTargetT = SearchHelper.normalize(targetTitle);
        String normCandT = SearchHelper.normalize(cand.trackName);
        if (!normTargetT.isEmpty() && normCandT.equals(normTargetT)) score += 90.0;
        else if (!normTargetT.isEmpty() && (normCandT.contains(normTargetT) || normTargetT.contains(normCandT))) score += 45.0;

        String normTargetA = SearchHelper.normalize(targetArtist);
        String normCandA = SearchHelper.normalize(cand.artistName);
        if (!normTargetA.isEmpty() && normCandA.equals(normTargetA)) score += 70.0;
        else if (!normTargetA.isEmpty() && (normCandA.contains(normTargetA) || normTargetA.contains(normCandA))) score += 35.0;

        return score;
    }

    private static LrcResponse parseObject(JSONObject o, int targetDurSec) {
        String synced = o.isNull("syncedLyrics") ? "" : o.optString("syncedLyrics", "");
        String plain = o.isNull("plainLyrics") ? "" : o.optString("plainLyrics", "");
        if (synced.trim().isEmpty() && plain.trim().isEmpty()) return null;
        String track = o.optString("trackName", "").trim();
        String artist = o.optString("artistName", "").trim();
        String album = o.optString("albumName", "").trim();
        int durSec = (int) Math.round(o.optDouble("duration", 0.0));
        String durStr = durSec > 0 ? String.format(Locale.US, "%d:%02d", durSec / 60, durSec % 60) : "?";
        String summary;
        if (targetDurSec > 0 && durSec > 0) {
            int diff = Math.abs(durSec - targetDurSec);
            summary = "«" + track + "» — " + artist + " · " + durStr
                    + (diff == 0 ? " (duración exacta)" : " (dif. " + diff + " s)");
        } else {
            summary = "«" + track + "» — " + artist + " · " + durStr;
        }
        return new LrcResponse(track, artist, album, durSec, synced, plain, summary);
    }

    private static String cleanQuery(String raw) {
        if (raw == null) return "";
        String s = raw.replaceAll("\\s*\\([^)]*(official|video|audio|lyric|hd|4k|mp3|feat|ft\\.)[^)]*\\)", "");
        s = s.replaceAll("\\s*\\[[^]]*\\]", "");
        return s.replace('_', ' ').trim();
    }

    private static String cleanArtist(String raw) {
        if (raw == null) return "";
        String r = raw.trim();
        if (r.equalsIgnoreCase("Artista desconocido") || r.equalsIgnoreCase("<unknown>")) return "";
        return r;
    }

    private static String cleanAlbum(String raw) {
        if (raw == null) return "";
        String r = raw.trim();
        if (r.equalsIgnoreCase("Álbum desconocido") || r.equalsIgnoreCase("<unknown>")) return "";
        return r;
    }

    private static String enc(String s) throws Exception {
        return URLEncoder.encode(s, "UTF-8");
    }

    private static String httpGet(String urlStr) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(urlStr).openConnection();
            conn.setConnectTimeout(7000);
            conn.setReadTimeout(9000);
            conn.setRequestProperty("User-Agent", "OnlyTheBestMusic/3.7 (https://github.com/luisgamez7/only-the-best-music)");
            int code = conn.getResponseCode();
            if (code != 200) return null;
            BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) sb.append(line).append('\n');
            br.close();
            return sb.toString();
        } catch (Throwable ignored) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }
}
