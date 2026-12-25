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
import java.util.ArrayList;
import java.util.List;
import java.util.zip.GZIPInputStream;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Buscador y descargador de subtítulos de video por idioma (v3.3 — Bloque 3):
 * Usa el índice público legacy de OpenSubtitles (sin API key) y descomprime el .srt automáticamente.
 */
public class SubtitleDownloader {

    public static class SubOption {
        public final String fileName;
        public final String langName;
        public final String downloadUrl;
        public final String rating;

        public SubOption(String fileName, String langName, String downloadUrl, String rating) {
            this.fileName = fileName;
            this.langName = langName;
            this.downloadUrl = downloadUrl;
            this.rating = rating;
        }
    }

    public static final String[] LANG_LABELS = {"Español", "Inglés", "Portugués", "Francés", "Italiano"};
    public static final String[] LANG_CODES = {"spa", "eng", "por", "fre", "ita"};

    public static List<SubOption> search(String videoTitle, String langCode) {
        List<SubOption> out = new ArrayList<>();
        if (videoTitle == null || videoTitle.trim().isEmpty()) return out;
        try {
            String clean = cleanVideoQuery(videoTitle);
            if (clean.isEmpty()) clean = videoTitle.trim();
            String urlStr = "https://rest.opensubtitles.org/search/query-"
                    + URLEncoder.encode(clean, "UTF-8").replace("+", "%20")
                    + "/sublanguageid-" + langCode;

            HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(10000);
            conn.setRequestProperty("User-Agent", "TemporaryUserAgent");
            if (conn.getResponseCode() != 200) {
                conn.disconnect();
                return out;
            }
            BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) sb.append(line);
            br.close();
            conn.disconnect();

            String json = sb.toString().trim();
            if (!json.startsWith("[")) return out;
            JSONArray arr = new JSONArray(json);
            int limit = Math.min(arr.length(), 8);
            for (int i = 0; i < limit; i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                String dl = o.optString("SubDownloadLink", "");
                if (dl.isEmpty()) continue;
                String fn = o.optString("SubFileName", "subtitulo_" + (i + 1) + ".srt");
                String ln = o.optString("LanguageName", langCode);
                String rt = o.optString("SubRating", "");
                out.add(new SubOption(fn, ln, dl, rt));
            }
        } catch (Throwable ignored) {}
        return out;
    }

    public static String downloadAndDecompress(SubOption opt) throws Exception {
        if (opt == null || opt.downloadUrl == null || opt.downloadUrl.isEmpty()) {
            throw new Exception("Enlace de subtítulo inválido");
        }
        HttpURLConnection conn = (HttpURLConnection) new URL(opt.downloadUrl).openConnection();
        conn.setConnectTimeout(8000);
        conn.setReadTimeout(12000);
        conn.setRequestProperty("User-Agent", "TemporaryUserAgent");
        conn.setInstanceFollowRedirects(true);
        try {
            int code = conn.getResponseCode();
            if (code != 200) throw new Exception("Servidor respondió HTTP " + code);
            InputStream raw = conn.getInputStream();
            InputStream in = opt.downloadUrl.endsWith(".gz") ? new GZIPInputStream(raw) : raw;
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            in.close();
            byte[] bytes = bos.toByteArray();
            String utf8 = new String(bytes, StandardCharsets.UTF_8);
            if (utf8.contains("\uFFFD")) {
                return new String(bytes, "ISO-8859-1");
            }
            return utf8;
        } finally {
            conn.disconnect();
        }
    }

    public static File saveSubToCache(Context ctx, String videoName, String srtText) {
        try {
            File dir = new File(ctx.getCacheDir(), "subs");
            if (!dir.exists()) dir.mkdirs();
            String safe = videoName.replaceAll("[^a-zA-Z0-9áéíóúñÁÉÍÓÚÑ _-]", "_");
            if (safe.length() > 48) safe = safe.substring(0, 48);
            File f = new File(dir, safe + ".srt");
            try (FileOutputStream fos = new FileOutputStream(f)) {
                fos.write(srtText.getBytes(StandardCharsets.UTF_8));
            }
            return f;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String cleanVideoQuery(String raw) {
        String s = raw.replaceAll("\\.[a-zA-Z0-9]{2,4}$", "");
        s = s.replace('_', ' ').replace('.', ' ').replace('-', ' ');
        s = s.replaceAll("\\b(1080p|720p|480p|2160p|4k|x264|x265|hevc|bluray|brrip|webrip|web\\s*dl|dvdrip|hdrip|latino|spanish|sub|mp4|mkv|avi)\\b", " ");
        s = s.replaceAll("\\s+", " ").trim();
        return s;
    }
}
