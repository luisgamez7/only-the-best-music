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
import java.nio.ByteOrder;

/**
 * Recortador de audio y creador de tonos de llamada 100% offline (v3.4 — Bloque 4):
 * - Corte rápido sin pérdida (MP3 byte-range / M4A MediaMuxer) cuando fadeIn = fadeOut = 0.
 * - Fundido de entrada y salida suave (0–5 s) decodificando PCM y aplicando curva coseno,
 *   guardando en WAV limpio (cero pérdida y compatible como tono en cualquier Android).
 * Guarda el resultado en Music/Ringtones/ sin tocar tu canción original.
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
        return trim(ctx, song, startMs, endMs, 0, 0);
    }

    public static TrimResult trim(Context ctx, Song song, long startMs, long endMs,
                                  int fadeInSec, int fadeOutSec) throws Exception {
        if (song == null || endMs <= startMs + 500) {
            throw new Exception("El fragmento debe durar al menos 1 segundo");
        }
        String safeBase = song.title.replaceAll("[^a-zA-Z0-9áéíóúñÁÉÍÓÚÑ _-]", "").trim();
        if (safeBase.isEmpty()) safeBase = "clip";
        if (safeBase.length() > 36) safeBase = safeBase.substring(0, 36);

        boolean useFade = fadeInSec > 0 || fadeOutSec > 0;
        String lowerExt = song.extension != null ? song.extension.toLowerCase() : "mp3";
        boolean isMp3 = "mp3".equals(lowerExt);

        String outExt;
        String outMime;
        if (useFade) {
            outExt = ".wav";
            outMime = "audio/wav";
        } else {
            outExt = isMp3 ? ".mp3" : ".m4a";
            outMime = isMp3 ? "audio/mpeg" : "audio/mp4";
        }
        String fileName = safeBase + "_tono_" + (startMs / 1000) + "-" + (endMs / 1000)
                + (useFade ? "_fade" : "") + outExt;

        File tmpOut = new File(ctx.getCacheDir(), "trim_" + System.currentTimeMillis() + outExt);
        if (useFade) {
            trimWithFadeToWav(ctx, song, startMs, endMs, fadeInSec, fadeOutSec, tmpOut);
        } else if (isMp3) {
            trimMp3Bytes(ctx, song, startMs, endMs, tmpOut);
        } else {
            trimWithMuxer(ctx, song, startMs, endMs, tmpOut);
        }

        Uri savedUri = saveToRingtones(ctx, tmpOut, fileName, outMime);
        try { tmpOut.delete(); } catch (Exception ignored) {}
        return new TrimResult(savedUri, "Music/Ringtones/" + fileName, fileName);
    }

    private static void trimWithFadeToWav(Context ctx, Song song, long startMs, long endMs,
                                          int fadeInSec, int fadeOutSec, File outFile) throws Exception {
        MediaExtractor ex = new MediaExtractor();
        MediaCodec codec = null;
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
            String mime = fmt.getString(MediaFormat.KEY_MIME);
            int sampleRate = fmt.containsKey(MediaFormat.KEY_SAMPLE_RATE) ? fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE) : 44100;
            int channels = fmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT) ? fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT) : 2;
            if (channels < 1) channels = 1;
            if (channels > 2) channels = 2;

            ex.selectTrack(audioTrack);
            codec = MediaCodec.createDecoderByType(mime);
            codec.configure(fmt, null, null, 0);
            codec.start();

            long startUs = startMs * 1000L;
            long endUs = endMs * 1000L;
            ex.seekTo(startUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC);

            ByteArrayOutputStream pcmOut = new ByteArrayOutputStream();
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            boolean inputDone = false;
            boolean outputDone = false;
            int maxBytes = sampleRate * channels * 2 * 120; // límite seguridad 120 s

            while (!outputDone && pcmOut.size() < maxBytes) {
                if (!inputDone) {
                    int inIdx = codec.dequeueInputBuffer(10000);
                    if (inIdx >= 0) {
                        ByteBuffer inBuf = codec.getInputBuffer(inIdx);
                        if (inBuf != null) {
                            int n = ex.readSampleData(inBuf, 0);
                            long ts = ex.getSampleTime();
                            if (n < 0 || ts > endUs) {
                                codec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                                inputDone = true;
                            } else {
                                codec.queueInputBuffer(inIdx, 0, n, ts, 0);
                                ex.advance();
                            }
                        }
                    }
                }
                int outIdx = codec.dequeueOutputBuffer(info, 10000);
                if (outIdx >= 0) {
                    ByteBuffer outBuf = codec.getOutputBuffer(outIdx);
                    if (outBuf != null && info.size > 0 && info.presentationTimeUs >= startUs) {
                        byte[] chunk = new byte[info.size];
                        outBuf.position(info.offset);
                        outBuf.get(chunk);
                        pcmOut.write(chunk);
                    }
                    codec.releaseOutputBuffer(outIdx, false);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outputDone = true;
                } else if (inputDone && outIdx == MediaCodec.INFO_TRY_AGAIN_LATER) {
                    break;
                }
            }

            byte[] pcm = pcmOut.toByteArray();
            if (pcm.length < 4000) throw new Exception("No se pudo decodificar el fragmento seleccionado");

            int frameBytes = channels * 2;
            int totalFrames = pcm.length / frameBytes;
            int fadeInFrames = Math.min(totalFrames / 2, Math.max(0, fadeInSec * sampleRate));
            int fadeOutFrames = Math.min(totalFrames / 2, Math.max(0, fadeOutSec * sampleRate));

            ByteBuffer bb = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN);
            for (int f = 0; f < totalFrames; f++) {
                float gain = 1.0f;
                if (fadeInFrames > 0 && f < fadeInFrames) {
                    float t = f / (float) fadeInFrames;
                    gain *= (float) Math.sin(t * Math.PI * 0.5);
                }
                if (fadeOutFrames > 0 && f >= totalFrames - fadeOutFrames) {
                    float t = (totalFrames - 1 - f) / (float) fadeOutFrames;
                    gain *= (float) Math.sin(t * Math.PI * 0.5);
                }
                if (gain < 0.9999f) {
                    for (int ch = 0; ch < channels; ch++) {
                        int byteIdx = f * frameBytes + ch * 2;
                        short sample = bb.getShort(byteIdx);
                        short scaled = (short) Math.max(-32768, Math.min(32767, Math.round(sample * gain)));
                        bb.putShort(byteIdx, scaled);
                    }
                }
            }

            try (FileOutputStream fos = new FileOutputStream(outFile)) {
                writeWavHeader(fos, pcm.length, sampleRate, channels, 16);
                fos.write(pcm);
            }
        } finally {
            if (codec != null) {
                try { codec.stop(); } catch (Throwable ignored) {}
                try { codec.release(); } catch (Throwable ignored) {}
            }
            try { ex.release(); } catch (Throwable ignored) {}
        }
    }

    private static void writeWavHeader(OutputStream os, int dataLen, int sampleRate, int channels, int bitsPerSample) throws Exception {
        int byteRate = sampleRate * channels * bitsPerSample / 8;
        int blockAlign = channels * bitsPerSample / 8;
        ByteBuffer h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN);
        h.put(new byte[]{'R', 'I', 'F', 'F'});
        h.putInt(36 + dataLen);
        h.put(new byte[]{'W', 'A', 'V', 'E'});
        h.put(new byte[]{'f', 'm', 't', ' '});
        h.putInt(16);
        h.putShort((short) 1); // PCM
        h.putShort((short) channels);
        h.putInt(sampleRate);
        h.putInt(byteRate);
        h.putShort((short) blockAlign);
        h.putShort((short) bitsPerSample);
        h.put(new byte[]{'d', 'a', 't', 'a'});
        h.putInt(dataLen);
        os.write(h.array());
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
