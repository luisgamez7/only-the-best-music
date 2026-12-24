package com.otbm.music;

import android.content.Context;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMetadataRetriever;
import android.os.Build;
import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Extrae metadatos y ficha técnica real de cualquier archivo de audio local
 * (bitrate, frecuencia de muestreo, canales, códec/MIME, año, pista, compositor, etc.).
 */
public class AudioTechInfo {

    public String mimeType = "Desconocido";
    public String codecLabel = "Desconocido";
    public String bitrate = "No disponible";
    public String sampleRate = "No disponible";
    public String channels = "No disponible";
    public String bitDepth = "";
    public String year = "";
    public String trackNumber = "";
    public String discNumber = "";
    public String composer = "";
    public String albumArtist = "";
    public String fileSize = "0 KB";
    public String lastModified = "";
    public String path = "";
    public boolean isRemote = false;

    public static AudioTechInfo inspect(Context ctx, Song song) {
        AudioTechInfo info = new AudioTechInfo();
        if (song == null) return info;
        info.path = song.path != null ? song.path : "";
        info.isRemote = info.path.startsWith("http://") || info.path.startsWith("https://");
        info.fileSize = song.getFormattedSize();

        if (!info.isRemote && !info.path.isEmpty()) {
            File f = new File(info.path);
            if (f.exists()) {
                info.fileSize = formatBytes(f.length());
                info.lastModified = new SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.US)
                        .format(new Date(f.lastModified()));
            }
        }

        if (info.isRemote) {
            info.mimeType = info.path.toLowerCase(Locale.ROOT).contains(".m3u8") ? "application/x-mpegURL (HLS)" : "Stream HTTP/HTTPS";
            info.codecLabel = "Streaming de red";
            return info;
        }

        // 1) MediaMetadataRetriever: bitrate, MIME, año, pista, disco, compositor
        MediaMetadataRetriever mmr = new MediaMetadataRetriever();
        try {
            if (song.contentUri != null && !"file".equals(song.contentUri.getScheme())) {
                mmr.setDataSource(ctx, song.contentUri);
            } else if (!info.path.isEmpty()) {
                mmr.setDataSource(info.path);
            }
            String mime = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE);
            if (mime != null && !mime.isEmpty()) {
                info.mimeType = mime;
                info.codecLabel = prettyCodec(mime, song.extension);
            }
            String br = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE);
            if (br != null && !br.isEmpty()) {
                try {
                    int kbps = Math.round(Long.parseLong(br) / 1000f);
                    if (kbps > 0) info.bitrate = kbps + " kbps";
                } catch (Exception ignored) {}
            }
            String yr = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_YEAR);
            if (yr == null || yr.trim().isEmpty()) {
                yr = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DATE);
            }
            if (yr != null) info.year = yr.trim();
            String tr = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER);
            if (tr != null) info.trackNumber = tr.trim();
            String disc = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DISC_NUMBER);
            if (disc != null) info.discNumber = disc.trim();
            String comp = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_COMPOSER);
            if (comp != null) info.composer = comp.trim();
            String aa = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST);
            if (aa != null) info.albumArtist = aa.trim();
            if (Build.VERSION.SDK_INT >= 31) {
                String sr = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_SAMPLERATE);
                if (sr != null && !sr.isEmpty()) {
                    try {
                        float khz = Long.parseLong(sr) / 1000f;
                        info.sampleRate = formatKhz(khz);
                    } catch (Exception ignored) {}
                }
                String bits = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITS_PER_SAMPLE);
                if (bits != null && !bits.isEmpty()) {
                    info.bitDepth = bits + "-bit";
                }
            }
        } catch (Exception ignored) {
        } finally {
            try { mmr.release(); } catch (Exception ignored) {}
        }

        // 2) MediaExtractor: frecuencia de muestreo, canales y profundidad de bits exacta
        MediaExtractor ex = new MediaExtractor();
        try {
            if (song.contentUri != null && !"file".equals(song.contentUri.getScheme())) {
                ex.setDataSource(ctx, song.contentUri, null);
            } else if (!info.path.isEmpty()) {
                ex.setDataSource(info.path);
            }
            for (int i = 0; i < ex.getTrackCount(); i++) {
                MediaFormat fmt = ex.getTrackFormat(i);
                String m = fmt.containsKey(MediaFormat.KEY_MIME) ? fmt.getString(MediaFormat.KEY_MIME) : "";
                if (m != null && m.startsWith("audio/")) {
                    if ("Desconocido".equals(info.mimeType)) {
                        info.mimeType = m;
                        info.codecLabel = prettyCodec(m, song.extension);
                    }
                    if (fmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                        int hz = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                        if (hz > 0) info.sampleRate = formatKhz(hz / 1000f);
                    }
                    if (fmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                        int ch = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                        if (ch == 1) info.channels = "Mono (1 canal)";
                        else if (ch == 2) info.channels = "Estéreo (2 canales)";
                        else if (ch > 2) info.channels = ch + " canales";
                    }
                    if ("No disponible".equals(info.bitrate) && fmt.containsKey(MediaFormat.KEY_BIT_RATE)) {
                        int kbps = Math.round(fmt.getInteger(MediaFormat.KEY_BIT_RATE) / 1000f);
                        if (kbps > 0) info.bitrate = kbps + " kbps";
                    }
                    if (info.bitDepth.isEmpty() && fmt.containsKey("bits-per-sample")) {
                        int b = fmt.getInteger("bits-per-sample");
                        if (b > 0) info.bitDepth = b + "-bit";
                    }
                    break;
                }
            }
        } catch (Exception ignored) {
        } finally {
            try { ex.release(); } catch (Exception ignored) {}
        }

        // Estimación de bitrate si el contenedor (ej. FLAC/WAV) no la trajo explícita
        if ("No disponible".equals(info.bitrate) && song.durationMs > 1000 && song.sizeBytes > 0) {
            long kbps = Math.round((song.sizeBytes * 8.0) / song.durationMs);
            if (kbps > 0) info.bitrate = "~" + kbps + " kbps";
        }
        return info;
    }

    private static String prettyCodec(String mime, String ext) {
        String m = mime != null ? mime.toLowerCase(Locale.ROOT) : "";
        if (m.contains("mpeg")) return "MP3 (MPEG Audio)";
        if (m.contains("flac")) return "FLAC (Sin pérdida)";
        if (m.contains("opus")) return "Opus";
        if (m.contains("vorbis")) return "OGG Vorbis";
        if (m.contains("mp4a") || m.contains("aac")) return "AAC / M4A";
        if (m.contains("raw") || m.contains("wav")) return "PCM / WAV";
        if (m.contains("midi")) return "MIDI";
        if (m.contains("amr")) return "AMR";
        if (ext != null && !ext.isEmpty()) return ext.toUpperCase(Locale.ROOT);
        return mime;
    }

    private static String formatKhz(float khz) {
        if (Math.abs(khz - Math.round(khz)) < 0.05f) {
            return Math.round(khz) + " kHz";
        }
        return String.format(Locale.US, "%.1f kHz", khz);
    }

    public static String formatBytes(long bytes) {
        if (bytes < 1024L) return bytes + " B";
        if (bytes < 1024L * 1024L) return String.format(Locale.US, "%.1f KB", bytes / 1024.0);
        if (bytes < 1024L * 1024L * 1024L) return String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0));
        return String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0));
    }

    public static long folderSize(File dir) {
        if (dir == null || !dir.exists()) return 0L;
        if (dir.isFile()) return dir.length();
        long sum = 0L;
        File[] files = dir.listFiles();
        if (files != null) {
            for (File f : files) sum += folderSize(f);
        }
        return sum;
    }

    public static void clearCacheDir(File dir) {
        if (dir == null || !dir.exists()) return;
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File f : files) {
            if (f.isDirectory()) clearCacheDir(f);
            try { f.delete(); } catch (Exception ignored) {}
        }
    }
}
