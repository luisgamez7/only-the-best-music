package com.otbm.music;

import android.content.Context;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Buscador y descargador de carátulas de álbum (v3.3 — Bloque 3):
 * - Usa la API pública de iTunes Search (sin API key, excelente catálogo en español e inglés).
 * - Descarga versión HD 600x600 JPEG para mostrar vista previa antes de aplicar/incrustar.
 */
public class CoverArtHelper {

    public static class CoverResult {
        public final String trackName;
        public final String artistName;
        public final String albumName;
        public final String imageUrl;
        public final byte[] jpegBytes;

        public CoverResult(String trackName, String artistName, String albumName, String imageUrl, byte[] jpegBytes) {
            this.trackName = trackName;
            this.artistName = artistName;
            this.albumName = albumName;
            this.imageUrl = imageUrl;
            this.jpegBytes = jpegBytes;
        }
    }

    public static CoverResult searchAndDownload(Song song) throws Exception {
        if (song == null) throw new Exception("Canción inválida");
        String artist = song.artist != null && !song.artist.equalsIgnoreCase("Artista desconocido") ? song.artist : "";
        String title = song.title.replaceAll("\\s*\\([^)]*\\)", "").replaceAll("\\s*\\[[^]]*\\]", "").trim();
        String term = (artist + " " + title).trim();
        if (term.isEmpty()) term = song.title;

        String urlStr = "https://itunes.apple.com/search?media=music&entity=song&limit=5&term="
                + URLEncoder.encode(term, "UTF-8");
        String json = httpGetText(urlStr);
        if (json == null || json.isEmpty()) return null;

        JSONObject root = new JSONObject(json);
        JSONArray arr = root.optJSONArray("results");
        if (arr == null || arr.length() == 0) return null;

        JSONObject best = arr.optJSONObject(0);
        if (best == null) return null;
        String art100 = best.optString("artworkUrl100", "");
        if (art100.isEmpty()) return null;
        String art600 = art100.replace("100x100bb", "600x600bb").replace("100x100", "600x600");

        byte[] img = httpGetBytes(art600);
        if (img == null || img.length < 1024) {
            img = httpGetBytes(art100);
        }
        if (img == null || img.length < 512) return null;

        return new CoverResult(
                best.optString("trackName", song.title),
                best.optString("artistName", song.artist),
                best.optString("collectionName", song.album),
                art600,
                img);
    }

    public static File saveLocalCoverFallback(Context ctx, long songId, byte[] jpegBytes) {
        if (ctx == null || songId <= 0 || jpegBytes == null) return null;
        try {
            File dir = new File(ctx.getCacheDir(), "art");
            if (!dir.exists()) dir.mkdirs();
            File f = new File(dir, "song_" + songId + ".jpg");
            try (FileOutputStream fos = new FileOutputStream(f)) {
                fos.write(jpegBytes);
            }
            return f;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String httpGetText(String urlStr) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(urlStr).openConnection();
            conn.setConnectTimeout(7000);
            conn.setReadTimeout(9000);
            conn.setRequestProperty("User-Agent", "OnlyTheBestMusic/3.3");
            if (conn.getResponseCode() != 200) return null;
            BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) sb.append(line);
            br.close();
            return sb.toString();
        } catch (Throwable ignored) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static byte[] httpGetBytes(String urlStr) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(urlStr).openConnection();
            conn.setConnectTimeout(7000);
            conn.setReadTimeout(12000);
            conn.setRequestProperty("User-Agent", "OnlyTheBestMusic/3.3");
            if (conn.getResponseCode() != 200) return null;
            try (InputStream is = conn.getInputStream(); ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = is.read(buf)) > 0) bos.write(buf, 0, n);
                return bos.toByteArray();
            }
        } catch (Throwable ignored) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }
}
