package com.otbm.music;

import android.content.ContentValues;
import android.content.Context;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;

/**
 * Recortador de audio y creador de tonos de llamada 100% offline (v3.0):
 * - Para MP3: corte rápido proporcional respetando el encabezado ID3v2.
 * - Para M4A/AAC/MP4: corte exacto sin pérdida usando MediaExtractor + MediaMuxer.
 * Guarda el resultado en Music/Ringtones/ para poder usarlo como tono o compartirlo.
 */
public class AudioTrimmer {

    public static class TrimResult {
        public final Uri uri;
        public final String displayPath;
        public final String fileName;
        public TrimResult(Uri uri, String displayPath, String fileName) {
            this.uri = uri;
            this.displayPath = displayPath;
            this.fileName = fileName;
        }
    }

    public static TrimResult trim(Context ctx, Song song, long startMs, long endMs) throws Exception {
        if (song == null || endMs <= startMs + 500) {
            throw new Exception("El fragmento debe durar al menos 1 segundo");
        }
        String safeBase = song.title.replaceAll("[^a-zA-Z0-9áéíóúñÁÉÍÓÚÑ _-]", "").trim();
        if (safeBase.isEmpty()) safeBase = "clip";
        if (safeBase.length() > 36) safeBase = safeBase.substring(0, 36);
        String lowerExt = song.extension != null ? song.extension.toLowerCase() : "mp3";
        boolean isMp3 = "mp3".equals(lowerExt);
        String outExt = isMp3 ? ".mp3" : ".m4a";
        String outMime = isMp3 ? "audio/mpeg" : "audio/mp4";
        String fileName = safeBase + "_tono_" + (startMs / 1000) + "-" + (endMs / 1000) + outExt;

        File tmpOut = new File(ctx.getCacheDir(), "trim_" + System.currentTimeMillis() + outExt);
        if (isMp3) {
            trimMp3Bytes(ctx, song, startMs, endMs, tmpOut);
        } else {
            trimWithMuxer(ctx, song, startMs, endMs, tmpOut);
        }

        Uri savedUri = saveToRingtones(ctx, tmpOut, fileName, outMime);
        try { tmpOut.delete(); } catch (Exception ignored) {}
        return new TrimResult(savedUri, "Music/Ringtones/" + fileName, fileName);
    }

    private static void trimMp3Bytes(Context ctx, Song song, long startMs, long endMs, File outFile) throws Exception {
        byte[] all;
        File f = new File(song.path);
        if (f.exists() && f.canRead()) {
            all = readAll(new FileInputStream(f));
        } else if (song.contentUri != null) {
            try (InputStream is = ctx.getContentResolver().openInputStream(song.contentUri)) {
                if (is == null) throw new Exception("No se pudo leer el archivo MP3");
                all = readAll(is);
            }
        } else {
            throw new Exception("Archivo no accesible");
        }
        int audioStart = 0;
        if (all.length >= 10 && all[0] == 'I' && all[1] == 'D' && all[2] == '3') {
            int tagSize = ((all[6] & 0x7F) << 21) | ((all[7] & 0x7F) << 14)
                    | ((all[8] & 0x7F) << 7) | (all[9] & 0x7F);
            audioStart = Math.min(all.length, 10 + tagSize);
        }
        long dur = Math.max(1000L, song.durationMs);
        int audioLen = Math.max(0, all.length - audioStart);
        int cutStart = audioStart + (int) Math.round(audioLen * (startMs / (double) dur));
        int cutEnd = audioStart + (int) Math.round(audioLen * (Math.min(endMs, dur) / (double) dur));
        cutStart = Math.max(audioStart, Math.min(all.length - 1, cutStart));
        cutEnd = Math.max(cutStart + 1024, Math.min(all.length, cutEnd));

        try (FileOutputStream fos = new FileOutputStream(outFile)) {
            fos.write(all, cutStart, cutEnd - cutStart);
        }
    }

    private static void trimWithMuxer(Context ctx, Song song, long startMs, long endMs, File outFile) throws Exception {
        MediaExtractor ex = new MediaExtractor();
        MediaMuxer mux = null;
        try {
            if (song.contentUri != null && "content".equals(song.contentUri.getScheme())) {
                ex.setDataSource(ctx, song.contentUri, null);
            } else {
                ex.setDataSource(song.path);
            }
            int audioTrack = -1;
            MediaFormat fmt = null;
            for (int i = 0; i < ex.getTrackCount(); i++) {
                MediaFormat f = ex.getTrackFormat(i);
                String mime = f.containsKey(MediaFormat.KEY_MIME) ? f.getString(MediaFormat.KEY_MIME) : "";
                if (mime != null && mime.startsWith("audio/")) {
                    audioTrack = i;
                    fmt = f;
                    break;
                }
            }
            if (audioTrack < 0 || fmt == null) throw new Exception("No se encontró pista de audio compatible");
            ex.selectTrack(audioTrack);
            mux = new MediaMuxer(outFile.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            int dstTrack = mux.addTrack(fmt);
            mux.start();

            long startUs = startMs * 1000L;
            long endUs = endMs * 1000L;
            ex.seekTo(startUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC);

            ByteBuffer buf = ByteBuffer.allocate(256 * 1024);
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            while (true) {
                info.size = ex.readSampleData(buf, 0);
                if (info.size < 0) break;
                long ts = ex.getSampleTime();
                if (ts > endUs) break;
                if (ts >= startUs) {
                    info.offset = 0;
                    info.presentationTimeUs = ts - startUs;
                    info.flags = ex.getSampleFlags();
                    mux.writeSampleData(dstTrack, buf, info);
                }
                ex.advance();
            }
            mux.stop();
        } finally {
            try { ex.release(); } catch (Exception ignored) {}
            if (mux != null) try { mux.release(); } catch (Exception ignored) {}
        }
    }

    private static Uri saveToRingtones(Context ctx, File src, String fileName, String mime) throws Exception {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.Audio.Media.DISPLAY_NAME, fileName);
            cv.put(MediaStore.Audio.Media.MIME_TYPE, mime);
            cv.put(MediaStore.Audio.Media.RELATIVE_PATH, Environment.DIRECTORY_MUSIC + "/Ringtones");
            cv.put(MediaStore.Audio.Media.IS_RINGTONE, 1);
            cv.put(MediaStore.Audio.Media.IS_MUSIC, 1);
            cv.put(MediaStore.Audio.Media.IS_PENDING, 1);
            Uri uri = ctx.getContentResolver().insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, cv);
            if (uri == null) throw new Exception("No se pudo crear el archivo en Music/Ringtones");
            try (InputStream is = new FileInputStream(src);
                 OutputStream os = ctx.getContentResolver().openOutputStream(uri)) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = is.read(buf)) > 0) os.write(buf, 0, n);
            }
            cv.clear();
            cv.put(MediaStore.Audio.Media.IS_PENDING, 0);
            ctx.getContentResolver().update(uri, cv, null, null);
            return uri;
        } else {
            File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC), "Ringtones");
            if (!dir.exists()) dir.mkdirs();
            File dst = new File(dir, fileName);
            try (InputStream is = new FileInputStream(src); OutputStream os = new FileOutputStream(dst)) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = is.read(buf)) > 0) os.write(buf, 0, n);
            }
            return Uri.fromFile(dst);
        }
    }

    private static byte[] readAll(InputStream is) throws Exception {
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = is.read(buf)) > 0) bos.write(buf, 0, n);
            return bos.toByteArray();
        } finally {
            try { is.close(); } catch (Exception ignored) {}
        }
    }
}
