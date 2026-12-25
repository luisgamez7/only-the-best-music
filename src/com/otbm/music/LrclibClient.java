package com.otbm.music;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Cliente ligero en Java puro para LRCLIB (gratis y sin API key).
 * Descarga letras sincronizadas (.lrc) o simples para mostrarlas, indexarlas
 * e incrustarlas directamente dentro del archivo MP3.
 */
public class LrclibClient {

    public static class LrcResponse {
        public final String trackName;
        public final String artistName;
        public final String syncedLyrics;
        public final String plainLyrics;

        public LrcResponse(String trackName, String artistName, String syncedLyrics, String plainLyrics) {
            this.trackName = trackName != null ? trackName : "";
            this.artistName = artistName != null ? artistName : "";
            this.syncedLyrics = syncedLyrics != null ? syncedLyrics : "";
            this.plainLyrics = plainLyrics != null ? plainLyrics : "";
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
        int durSec = (int) Math.max(0, song.durationMs / 1000L);

        // 1) Intento exacto via /api/get
        if (!artist.isEmpty() && !title.isEmpty()) {
            StringBuilder url = new StringBuilder("https://lrclib.net/api/get?track_name=")
                    .append(enc(title))
                    .append("&artist_name=").append(enc(artist));
            if (!album.isEmpty()) url.append("&album_name=").append(enc(album));
            if (durSec > 10) url.append("&duration=").append(durSec);
            String json = httpGet(url.toString());
            if (json != null && !json.isEmpty()) {
                LrcResponse r = parseObject(new JSONObject(json));
                if (r != null && !r.bestText().trim().isEmpty()) return r;
            }
        }

        // 2) Respaldo flexible via /api/search
        String q = (artist + " " + title).trim();
        if (q.isEmpty()) q = title;
        String searchJson = httpGet("https://lrclib.net/api/search?q=" + enc(q));
        if (searchJson != null && searchJson.trim().startsWith("[")) {
            JSONArray arr = new JSONArray(searchJson);
            LrcResponse bestPlain = null;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                LrcResponse r = parseObject(o);
                if (r == null) continue;
                if (r.hasSynced()) return r; // prioriza siempre sincronizada
                if (bestPlain == null && !r.plainLyrics.trim().isEmpty()) bestPlain = r;
            }
            if (bestPlain != null) return bestPlain;
        }
        return null;
    }

    private static LrcResponse parseObject(JSONObject o) {
        String synced = o.isNull("syncedLyrics") ? "" : o.optString("syncedLyrics", "");
        String plain = o.isNull("plainLyrics") ? "" : o.optString("plainLyrics", "");
        if (synced.trim().isEmpty() && plain.trim().isEmpty()) return null;
        return new LrcResponse(
                o.optString("trackName", ""),
                o.optString("artistName", ""),
                synced,
                plain);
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
            conn.setRequestProperty("User-Agent", "OnlyTheBestMusic/3.3 (https://github.com/luisgamez7/only-the-best-music)");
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
