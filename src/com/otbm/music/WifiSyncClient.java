package com.otbm.music;

import android.content.Context;
import android.media.MediaScannerConnection;
import android.os.Environment;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Cliente de sincronización inteligente por Wi-Fi con PIN (v3.4 — Bloque 4):
 * Descarga automáticamente SOLO las canciones nuevas que no tienes en este teléfono,
 * en calidad original y sin cables.
 */
public class WifiSyncClient {

    public interface SyncCallback {
        void onProgress(int done, int total, String fileName);
    }

    public static class SyncResult {
        public final int remoteTotal;
        public final int downloaded;
        public final int skipped;

        public SyncResult(int remoteTotal, int downloaded, int skipped) {
            this.remoteTotal = remoteTotal;
            this.downloaded = downloaded;
            this.skipped = skipped;
        }
    }

    public static SyncResult syncNewSongs(Context ctx, String hostIp, String pin,
                                          List<Song> localSongs, boolean[] cancelled,
                                          SyncCallback cb) throws Exception {
        String ip = hostIp.trim().replace("http://", "").replace("https://", "");
        if (ip.contains(":")) ip = ip.substring(0, ip.indexOf(':'));
        if (ip.endsWith("/")) ip = ip.substring(0, ip.length() - 1);
        String baseUrl = "http://" + ip + ":" + RemoteServer.PORT;

        String manifestJson = httpGet(baseUrl + "/api/manifest?pin=" + pin.trim());
        if (manifestJson == null || manifestJson.isEmpty()) {
            throw new Exception("No se pudo conectar con " + baseUrl + ". Revisa la IP y el PIN.");
        }
        JSONObject root = new JSONObject(manifestJson);
        if (root.has("error")) throw new Exception(root.optString("error", "PIN incorrecto"));
        JSONArray arr = root.optJSONArray("songs");
        if (arr == null) throw new Exception("Respuesta inesperada del otro teléfono");

        Set<String> existingKeys = new HashSet<>();
        Set<Long> existingSizes = new HashSet<>();
        for (Song s : localSongs) {
            existingKeys.add(makeKey(s.title, s.durationMs / 1000L));
            if (s.sizeBytes > 0) existingSizes.add(s.sizeBytes);
        }

        List<JSONObject> missing = new ArrayList<>();
        int skipped = 0;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            String title = o.optString("title", "");
            long durSec = o.optLong("durSec", 0);
            long size = o.optLong("size", 0);
            String key = makeKey(title, durSec);
            if (existingKeys.contains(key) || (size > 50_000L && existingSizes.contains(size))) {
                skipped++;
            } else {
                missing.add(o);
            }
        }

        File destDir = new File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC),
                "Recibidas_WiFi");
        if (!destDir.exists()) destDir.mkdirs();

        int downloaded = 0;
        for (int i = 0; i < missing.size(); i++) {
            if (cancelled != null && cancelled[0]) break;
            JSONObject o = missing.get(i);
            int idx = o.optInt("idx", -1);
            String fileName = o.optString("file", o.optString("title", "cancion_" + i) + ".mp3");
            fileName = fileName.replaceAll("[^a-zA-Z0-9áéíóúñÁÉÍÓÚÑ ._-]", "_").trim();
            if (fileName.isEmpty()) fileName = "cancion_" + System.currentTimeMillis() + ".mp3";
            if (cb != null) cb.onProgress(i + 1, missing.size(), fileName);

            File dest = new File(destDir, fileName);
            boolean ok = downloadFile(baseUrl + "/api/download?i=" + idx + "&lib=1&pin=" + pin.trim(), dest);
            if (ok) {
                downloaded++;
                MediaScannerConnection.scanFile(ctx, new String[]{dest.getAbsolutePath()}, null, null);
            }
        }
        return new SyncResult(arr.length(), downloaded, skipped);
    }

    private static String makeKey(String title, long durSec) {
        return SearchHelper.normalize(title) + "|" + (durSec / 3L);
    }

    private static String httpGet(String urlStr) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(urlStr).openConnection();
            conn.setConnectTimeout(6000);
            conn.setReadTimeout(12000);
            int code = conn.getResponseCode();
            InputStream is = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
            if (is == null) return null;
            BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8));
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

    private static boolean downloadFile(String urlStr, File dest) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(urlStr).openConnection();
            conn.setConnectTimeout(6000);
            conn.setReadTimeout(30000);
            if (conn.getResponseCode() != 200) return false;
            try (InputStream is = conn.getInputStream(); FileOutputStream fos = new FileOutputStream(dest)) {
                byte[] buf = new byte[16384];
                int n;
                while ((n = is.read(buf)) > 0) fos.write(buf, 0, n);
            }
            return dest.exists() && dest.length() > 1024;
        } catch (Throwable ignored) {
            if (dest.exists()) dest.delete();
            return false;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }
}
