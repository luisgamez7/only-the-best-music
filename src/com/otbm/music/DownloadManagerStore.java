package com.otbm.music;

import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Modelo y serialización local de la cola e historial de descargas (v5.2).
 * Permite pausar, reanudar desde el byte exacto (HTTP Range), cancelar y mantener historial
 * persistente en SharedPreferences incluso si se cierra la app.
 */
public final class DownloadManagerStore {

    public static final int STATUS_PENDING = 0;
    public static final int STATUS_RUNNING = 1;
    public static final int STATUS_PAUSED = 2;
    public static final int STATUS_DONE = 3;
    public static final int STATUS_ERROR = 4;
    public static final int STATUS_CANCELLED = 5;

    public static class DownloadTask {
        public String id;
        public String url;
        public String title;          // Siempre en formato exacto Title Case
        public String outExt;         // "mp4", "mp3", "m4a", "wav"
        public String srcExt;         // extensión real del origen
        public String mime;
        public boolean extractAudio;
        public int audioBitrateKbps;  // 128/192/256/320
        public boolean isFragment;
        public long startMs;
        public long endMs;
        public long downloadedBytes;
        public long totalBytes;
        public int status;
        public String errorMsg = "";
        public String tempFilePath = "";
        public String savedPath = "";
        public String savedUri = "";
        public long createdAt;

        public DownloadTask(String id, String url, String title, String srcExt, String outExt,
                            String mime, boolean extractAudio, int audioBitrateKbps,
                            boolean isFragment, long startMs, long endMs, long totalBytes) {
            this.id = id;
            this.url = url;
            this.title = title;
            this.srcExt = srcExt != null ? srcExt : "mp4";
            this.outExt = outExt != null ? outExt : this.srcExt;
            this.mime = mime != null ? mime : "";
            this.extractAudio = extractAudio;
            this.audioBitrateKbps = audioBitrateKbps > 0 ? audioBitrateKbps : 192;
            this.isFragment = isFragment;
            this.startMs = Math.max(0L, startMs);
            this.endMs = Math.max(0L, endMs);
            this.totalBytes = totalBytes;
            this.status = STATUS_PENDING;
            this.createdAt = System.currentTimeMillis();
        }

        public int progressPercent() {
            if (status == STATUS_DONE) return 100;
            if (totalBytes <= 0) return 0;
            return (int) Math.max(0, Math.min(99, (downloadedBytes * 100L) / totalBytes));
        }

        public String statusLabel() {
            switch (status) {
                case STATUS_RUNNING: return "Descargando " + (totalBytes > 0 ? progressPercent() + "%" : "");
                case STATUS_PAUSED: return "En pausa (" + progressPercent() + "%)";
                case STATUS_DONE: return "Completada ✓";
                case STATUS_ERROR: return "Error: " + (errorMsg != null && !errorMsg.isEmpty() ? errorMsg : "conexión");
                case STATUS_CANCELLED: return "Cancelada";
                default: return "En cola…";
            }
        }

        public JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("id", id);
                o.put("url", url);
                o.put("title", title);
                o.put("srcExt", srcExt);
                o.put("outExt", outExt);
                o.put("mime", mime);
                o.put("extractAudio", extractAudio);
                o.put("audioBitrateKbps", audioBitrateKbps);
                o.put("isFragment", isFragment);
                o.put("startMs", startMs);
                o.put("endMs", endMs);
                o.put("downloadedBytes", downloadedBytes);
                o.put("totalBytes", totalBytes);
                o.put("status", status);
                o.put("errorMsg", errorMsg != null ? errorMsg : "");
                o.put("tempFilePath", tempFilePath != null ? tempFilePath : "");
                o.put("savedPath", savedPath != null ? savedPath : "");
                o.put("savedUri", savedUri != null ? savedUri : "");
                o.put("createdAt", createdAt);
            } catch (Throwable ignored) {}
            return o;
        }

        public static DownloadTask fromJson(JSONObject o) {
            if (o == null) return null;
            DownloadTask t = new DownloadTask(
                    o.optString("id", ""),
                    o.optString("url", ""),
                    o.optString("title", "Descarga"),
                    o.optString("srcExt", "mp4"),
                    o.optString("outExt", "mp4"),
                    o.optString("mime", ""),
                    o.optBoolean("extractAudio", false),
                    o.optInt("audioBitrateKbps", 192),
                    o.optBoolean("isFragment", false),
                    o.optLong("startMs", 0L),
                    o.optLong("endMs", 0L),
                    o.optLong("totalBytes", -1L));
            t.downloadedBytes = o.optLong("downloadedBytes", 0L);
            t.status = o.optInt("status", STATUS_PAUSED);
            if (t.status == STATUS_RUNNING) t.status = STATUS_PAUSED;
            t.errorMsg = o.optString("errorMsg", "");
            t.tempFilePath = o.optString("tempFilePath", "");
            t.savedPath = o.optString("savedPath", "");
            t.savedUri = o.optString("savedUri", "");
            t.createdAt = o.optLong("createdAt", System.currentTimeMillis());
            return t;
        }
    }

    private DownloadManagerStore() {}

    public static String serialize(List<DownloadTask> tasks) {
        JSONArray arr = new JSONArray();
        if (tasks != null) {
            for (DownloadTask t : tasks) {
                if (t != null) arr.put(t.toJson());
            }
        }
        return arr.toString();
    }

    public static List<DownloadTask> deserialize(String raw) {
        List<DownloadTask> out = new ArrayList<>();
        if (raw == null || raw.trim().isEmpty()) return out;
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                DownloadTask t = DownloadTask.fromJson(arr.optJSONObject(i));
                if (t != null && !t.id.isEmpty()) out.add(t);
            }
        } catch (Throwable ignored) {}
        return out;
    }
}
