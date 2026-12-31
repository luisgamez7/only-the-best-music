package com.otbm.music;

import android.content.ContentValues;
import android.content.Context;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.media.MediaScannerConnection;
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
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Motor offline 100% local de recorte, extracción de audio y conversión (v5.2).
 * - NUNCA modifica ni borra el archivo original del teléfono.
 * - Guarda todo con el formato exacto Title Case ("Bryan Adams - Heaven") y etiquetas internas.
 * - Soporta:
 *   • Recorte de video MP4 sin pérdida (MediaExtractor + MediaMuxer conservando audio y video).
 *   • Extracción de audio de video a M4A (AAC 128/192/256/320 kbps) o WAV (sin pérdida).
 *   • Recorte de cualquier audio con fundido de entrada/salida opcional (0–5 s).
 *   • Recorte rápido directo de MP3 conservando calidad + escritura de etiquetas ID3v2.3.
 */
public final class MediaClipEngine {

    public static class ClipOutput {
        public final Uri uri;
        public final String displayPath;
        public final String fileName;
        public final long sizeBytes;

        public ClipOutput(Uri uri, String displayPath, String fileName, long sizeBytes) {
            this.uri = uri;
            this.displayPath = displayPath;
            this.fileName = fileName;
            this.sizeBytes = sizeBytes;
        }
    }

    public interface ProgressListener {
        void onProgress(int percent, String label);
    }

    private MediaClipEngine() {}

    /** Parsea "mm:ss" o "hh:mm:ss" o segundos simples a milisegundos. Devuelve -1 si es inválido. */
    public static long parseTimeToMs(String text) {
        if (text == null) return -1L;
        String s = text.trim();
        if (s.isEmpty()) return -1L;
        String[] parts = s.split(":");
        try {
            if (parts.length == 1) {
                double sec = Double.parseDouble(parts[0].replace(',', '.'));
                return sec >= 0 ? Math.round(sec * 1000.0) : -1L;
            } else if (parts.length == 2) {
                long m = Long.parseLong(parts[0]);
                double sec = Double.parseDouble(parts[1].replace(',', '.'));
                return (m >= 0 && sec >= 0 && sec < 60) ? Math.round((m * 60 + sec) * 1000.0) : -1L;
            } else if (parts.length == 3) {
                long h = Long.parseLong(parts[0]);
                long m = Long.parseLong(parts[1]);
                double sec = Double.parseDouble(parts[2].replace(',', '.'));
                return (h >= 0 && m >= 0 && m < 60 && sec >= 0 && sec < 60)
                        ? Math.round((h * 3600 + m * 60 + sec) * 1000.0) : -1L;
            }
        } catch (Throwable ignored) {}
        return -1L;
    }

    public static String formatMs(long ms) {
        long totalSec = Math.max(0L, ms / 1000L);
        long h = totalSec / 3600L;
        long m = (totalSec % 3600L) / 60L;
        long s = totalSec % 60L;
        if (h > 0) return String.format(Locale.US, "%d:%02d:%02d", h, m, s);
        return String.format(Locale.US, "%d:%02d", m, s);
    }

    /** Estima el tamaño resultante antes de procesar un recorte/extracción. */
    public static long estimateOutputBytes(long sourceSizeBytes, long sourceDurationMs,
                                           long startMs, long endMs,
                                           boolean isVideoOut, String audioFmt, int bitrateKbps) {
        long segMs = Math.max(1000L, endMs > startMs ? (endMs - startMs) : sourceDurationMs);
        if (isVideoOut) {
            if (sourceSizeBytes > 0 && sourceDurationMs > 0) {
                return Math.max(1024L, (sourceSizeBytes * segMs) / sourceDurationMs);
            }
            return (segMs / 1000L) * 400_000L; // ~400 KB/s promedio
        }
        if ("wav".equalsIgnoreCase(audioFmt)) {
            return (segMs / 1000L) * 44100L * 4L; // PCM 16-bit stereo 44.1kHz
        }
        int kbps = bitrateKbps > 0 ? bitrateKbps : 192;
        return Math.max(4096L, (segMs / 1000L) * (kbps * 125L));
    }

    /** Recorta o copia un video MP4 conservando audio y video (sin recomprimir). */
    public static ClipOutput trimVideoMp4(Context ctx, Uri srcUri, String srcPath,
                                          String desiredTitle, long startMs, long endMs,
                                          boolean fullCopy, String outputRelPath,
                                          AtomicBoolean cancelled, ProgressListener listener) throws Exception {
        NameCleaner.CleanResult cr = NameCleaner.clean(desiredTitle, "", "", desiredTitle, null);
        String cleanBase = NameCleaner.sanitizeFileName(cr.displayName.isEmpty() ? "Video" : cr.displayName);
        String fileName = cleanBase + ".mp4";
        File tmp = new File(ctx.getCacheDir(), "otbm_vtrim_" + System.currentTimeMillis() + ".mp4");
        try {
            if (fullCopy && srcUri != null && "content".equals(srcUri.getScheme())) {
                copyUriToFile(ctx, srcUri, tmp, cancelled, listener);
            } else if (fullCopy && srcPath != null && new File(srcPath).exists()) {
                copyFileToFile(new File(srcPath), tmp, cancelled, listener);
            } else {
                muxVideoTrim(ctx, srcUri, srcPath, startMs, endMs, tmp, cancelled, listener);
            }
            if (cancelled != null && cancelled.get()) throw new Exception("Cancelado");
            if (!tmp.exists() || tmp.length() < 1024) throw new Exception("No se pudo generar el video MP4");
            ClipOutput out = saveToPublicFolder(ctx, tmp, fileName, "video/mp4", true, outputRelPath, cr.artist, cr.title);
            return out;
        } finally {
            try { tmp.delete(); } catch (Throwable ignored) {}
        }
    }

    /**
     * Extrae / recorta / convierte audio desde cualquier video o audio local.
     * format: "mp3" (solo passthrough si el origen ya es mp3 y sin fade), "m4a" (AAC), "wav" (PCM 16-bit).
     */
    public static ClipOutput processAudio(Context ctx, Uri srcUri, String srcPath, String srcExt,
                                          long srcDurationMs, String desiredTitle,
                                          long startMs, long endMs, boolean fullLength,
                                          String targetFormat, int bitrateKbps,
                                          int fadeInSec, int fadeOutSec, String outputRelPath,
                                          AtomicBoolean cancelled, ProgressListener listener) throws Exception {
        NameCleaner.CleanResult cr = NameCleaner.clean(desiredTitle, "", "", desiredTitle, null);
        String cleanBase = NameCleaner.sanitizeFileName(cr.displayName.isEmpty() ? "Audio" : cr.displayName);

        boolean useFade = fadeInSec > 0 || fadeOutSec > 0;
        boolean srcIsMp3 = "mp3".equalsIgnoreCase(srcExt);
        String fmt = targetFormat != null ? targetFormat.toLowerCase(Locale.ROOT) : "m4a";
        if (useFade && "mp3".equals(fmt)) {
            fmt = "wav"; // fade real sin pérdida en WAV sin incluir librerías externas LAME
        } else if ("mp3".equals(fmt) && !srcIsMp3) {
            fmt = "m4a"; // extracción/conversión offline usando AAC nativo de Android
        }

        String outExt = "wav".equals(fmt) ? ".wav" : ("mp3".equals(fmt) ? ".mp3" : ".m4a");
        String outMime = "wav".equals(fmt) ? "audio/x-wav" : ("mp3".equals(fmt) ? "audio/mpeg" : "audio/mp4");
        String fileName = cleanBase + outExt;
        File tmp = new File(ctx.getCacheDir(), "otbm_aclip_" + System.currentTimeMillis() + outExt);

        try {
            long realStart = fullLength ? 0L : Math.max(0L, startMs);
            long realEnd = fullLength ? srcDurationMs : Math.max(realStart + 500L, endMs);

            if ("mp3".equals(fmt) && srcIsMp3 && !useFade) {
                if (fullLength) {
                    if (srcPath != null && new File(srcPath).canRead()) {
                        copyFileToFile(new File(srcPath), tmp, cancelled, listener);
                    } else {
                        copyUriToFile(ctx, srcUri, tmp, cancelled, listener);
                    }
                } else {
                    trimMp3Bytes(ctx, srcUri, srcPath, srcDurationMs, realStart, realEnd, tmp, listener);
                }
                // Escribir etiquetas internas ID3v2.3 (Capa 2) en el MP3 resultante
                try {
                    byte[] raw = readAllFile(tmp);
                    byte[] tagged = Mp3TagEditor.writeArtistTitleBytes(raw, cr.artist, cr.title);
                    try (FileOutputStream fos = new FileOutputStream(tmp)) {
                        fos.write(tagged);
                    }
                } catch (Throwable ignored) {}
            } else if ("wav".equals(fmt)) {
                decodeToWav(ctx, srcUri, srcPath, realStart, fullLength ? Long.MAX_VALUE : realEnd,
                        fadeInSec, fadeOutSec, srcDurationMs, tmp, cancelled, listener);
            } else {
                transcodeToM4aAac(ctx, srcUri, srcPath, realStart, fullLength ? Long.MAX_VALUE : realEnd,
                        Math.max(64, Math.min(320, bitrateKbps)) * 1000, srcDurationMs, tmp, cancelled, listener);
            }

            if (cancelled != null && cancelled.get()) throw new Exception("Cancelado");
            if (!tmp.exists() || tmp.length() < 64) throw new Exception("No se generó audio válido");

            return saveToPublicFolder(ctx, tmp, fileName, outMime, false, outputRelPath, cr.artist, cr.title);
        } finally {
            try { tmp.delete(); } catch (Throwable ignored) {}
        }
    }

    private static void muxVideoTrim(Context ctx, Uri srcUri, String srcPath,
                                     long startMs, long endMs, File outFile,
                                     AtomicBoolean cancelled, ProgressListener listener) throws Exception {
        MediaExtractor ex = new MediaExtractor();
        MediaMuxer mux = null;
        try {
            setDataSource(ctx, ex, srcUri, srcPath);
            mux = new MediaMuxer(outFile.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            int nTracks = ex.getTrackCount();
            int[] dstMap = new int[nTracks];
            long durationUs = 0;
            for (int i = 0; i < nTracks; i++) dstMap[i] = -1;
            for (int i = 0; i < nTracks; i++) {
                MediaFormat f = ex.getTrackFormat(i);
                String mime = f.containsKey(MediaFormat.KEY_MIME) ? f.getString(MediaFormat.KEY_MIME) : "";
                if (mime != null && (mime.startsWith("video/") || mime.startsWith("audio/"))) {
                    try {
                        dstMap[i] = mux.addTrack(f);
                        ex.selectTrack(i);
                        if (f.containsKey(MediaFormat.KEY_DURATION)) {
                            durationUs = Math.max(durationUs, f.getLong(MediaFormat.KEY_DURATION));
                        }
                    } catch (Throwable ignored) {}
                }
            }
            mux.start();
            long startUs = Math.max(0L, startMs * 1000L);
            long endUs = (endMs > startMs) ? endMs * 1000L : (durationUs > 0 ? durationUs : Long.MAX_VALUE);
            long spanUs = Math.max(1000L, (endUs < Long.MAX_VALUE ? endUs : Math.max(startUs + 1000L, durationUs)) - startUs);

            ex.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
            ByteBuffer buf = ByteBuffer.allocate(1024 * 1024);
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            int lastPct = -1;
            long basePts = -1L;

            while (true) {
                if (cancelled != null && cancelled.get()) return;
                int tIdx = ex.getSampleTrackIndex();
                if (tIdx < 0) break;
                int sz = ex.readSampleData(buf, 0);
                if (sz < 0) break;
                long pts = ex.getSampleTime();
                if (pts > endUs) break;
                if (pts >= startUs - 500_000L && tIdx < nTracks && dstMap[tIdx] >= 0) {
                    if (basePts < 0) basePts = pts;
                    info.offset = 0;
                    info.size = sz;
                    info.presentationTimeUs = Math.max(0L, pts - basePts);
                    info.flags = ex.getSampleFlags();
                    mux.writeSampleData(dstMap[tIdx], buf, info);
                    int pct = (int) Math.min(96, Math.max(1, ((pts - startUs) * 95L) / spanUs));
                    if (pct >= lastPct + 3 && listener != null) {
                        lastPct = pct;
                        listener.onProgress(pct, "Recortando video… " + pct + "%");
                    }
                }
                ex.advance();
            }
            mux.stop();
        } finally {
            try { ex.release(); } catch (Throwable ignored) {}
            if (mux != null) try { mux.release(); } catch (Throwable ignored) {}
        }
    }

    private static void decodeToWav(Context ctx, Uri srcUri, String srcPath, long startMs, long endMs,
                                    int fadeInSec, int fadeOutSec, long totalDurMs,
                                    File outFile, AtomicBoolean cancelled, ProgressListener listener) throws Exception {
        MediaExtractor ex = new MediaExtractor();
        MediaCodec decoder = null;
        RandomAccessFile raf = null;
        try {
            setDataSource(ctx, ex, srcUri, srcPath);
            int tIdx = findAudioTrack(ex);
            if (tIdx < 0) throw new Exception("El archivo no tiene pista de audio compatible");
            ex.selectTrack(tIdx);
            MediaFormat fmt = ex.getTrackFormat(tIdx);
            int sampleRate = fmt.containsKey(MediaFormat.KEY_SAMPLE_RATE) ? fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE) : 44100;
            int channels = fmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT) ? fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT) : 2;
            long durUs = fmt.containsKey(MediaFormat.KEY_DURATION) ? fmt.getLong(MediaFormat.KEY_DURATION) : (totalDurMs * 1000L);
            long startUs = Math.max(0L, startMs * 1000L);
            long endUs = (endMs < Long.MAX_VALUE / 2) ? endMs * 1000L : Long.MAX_VALUE;
            long spanUs = Math.max(1000L, (endUs < Long.MAX_VALUE ? endUs : durUs) - startUs);

            decoder = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME));
            decoder.configure(fmt, null, null, 0);
            decoder.start();
            if (startUs > 0) ex.seekTo(startUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC);

            raf = new RandomAccessFile(outFile, "rw");
            raf.setLength(0);
            raf.write(new byte[44]);

            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            boolean inDone = false, outDone = false;
            long pcmBytes = 0;
            int lastPct = -1;
            while (!outDone) {
                if (cancelled != null && cancelled.get()) return;
                if (!inDone) {
                    int inIdx = decoder.dequeueInputBuffer(8000);
                    if (inIdx >= 0) {
                        ByteBuffer ib = decoder.getInputBuffer(inIdx);
                        if (ib != null) {
                            int sz = ex.readSampleData(ib, 0);
                            long ts = ex.getSampleTime();
                            if (sz < 0 || ts > endUs) {
                                decoder.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                                inDone = true;
                            } else {
                                decoder.queueInputBuffer(inIdx, 0, sz, Math.max(0L, ts), 0);
                                ex.advance();
                            }
                        }
                    }
                }
                int outIdx = decoder.dequeueOutputBuffer(info, 8000);
                if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    MediaFormat of = decoder.getOutputFormat();
                    if (of.containsKey(MediaFormat.KEY_SAMPLE_RATE)) sampleRate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                    if (of.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) channels = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                } else if (outIdx >= 0) {
                    ByteBuffer ob = decoder.getOutputBuffer(outIdx);
                    if (ob != null && info.size > 0 && info.presentationTimeUs >= startUs) {
                        byte[] chunk = new byte[info.size];
                        ob.position(info.offset);
                        ob.get(chunk);
                        raf.write(chunk);
                        pcmBytes += info.size;
                    }
                    if (listener != null && spanUs > 0 && info.presentationTimeUs > startUs) {
                        int pct = Math.min(92, (int) (((info.presentationTimeUs - startUs) * 90L) / spanUs));
                        if (pct >= lastPct + 3) {
                            lastPct = pct;
                            listener.onProgress(pct, "Procesando audio WAV… " + pct + "%");
                        }
                    }
                    decoder.releaseOutputBuffer(outIdx, false);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outDone = true;
                }
            }
            if ((fadeInSec > 0 || fadeOutSec > 0) && pcmBytes > 0) {
                applyFadeToWavRaf(raf, pcmBytes, sampleRate, Math.max(1, channels), fadeInSec, fadeOutSec);
            }
            writeWavHeader(raf, pcmBytes, sampleRate, Math.max(1, channels));
        } finally {
            try { if (raf != null) raf.close(); } catch (Throwable ignored) {}
            try { if (decoder != null) { decoder.stop(); decoder.release(); } } catch (Throwable ignored) {}
            try { ex.release(); } catch (Throwable ignored) {}
        }
    }

    private static void applyFadeToWavRaf(RandomAccessFile raf, long pcmBytes, int sampleRate,
                                          int channels, int fadeInSec, int fadeOutSec) throws Exception {
        int frameBytes = channels * 2;
        long totalFrames = pcmBytes / frameBytes;
        long fadeInFrames = Math.min(totalFrames / 2, (long) Math.max(0, fadeInSec) * sampleRate);
        long fadeOutFrames = Math.min(totalFrames / 2, (long) Math.max(0, fadeOutSec) * sampleRate);

        if (fadeInFrames > 0) {
            int len = (int) (fadeInFrames * frameBytes);
            byte[] buf = new byte[len];
            raf.seek(44);
            raf.readFully(buf);
            ByteBuffer bb = ByteBuffer.wrap(buf).order(ByteOrder.LITTLE_ENDIAN);
            for (long f = 0; f < fadeInFrames; f++) {
                float gain = (float) Math.sin((f / (float) fadeInFrames) * Math.PI * 0.5);
                for (int ch = 0; ch < channels; ch++) {
                    int idx = (int) (f * frameBytes + ch * 2);
                    bb.putShort(idx, (short) Math.round(bb.getShort(idx) * gain));
                }
            }
            raf.seek(44);
            raf.write(buf);
        }
        if (fadeOutFrames > 0) {
            int len = (int) (fadeOutFrames * frameBytes);
            long startOff = 44 + (totalFrames - fadeOutFrames) * frameBytes;
            byte[] buf = new byte[len];
            raf.seek(startOff);
            raf.readFully(buf);
            ByteBuffer bb = ByteBuffer.wrap(buf).order(ByteOrder.LITTLE_ENDIAN);
            for (long f = 0; f < fadeOutFrames; f++) {
                float gain = (float) Math.sin(((fadeOutFrames - 1 - f) / (float) fadeOutFrames) * Math.PI * 0.5);
                for (int ch = 0; ch < channels; ch++) {
                    int idx = (int) (f * frameBytes + ch * 2);
                    bb.putShort(idx, (short) Math.round(bb.getShort(idx) * gain));
                }
            }
            raf.seek(startOff);
            raf.write(buf);
        }
    }

    private static void transcodeToM4aAac(Context ctx, Uri srcUri, String srcPath, long startMs, long endMs,
                                          int bitrateBps, long totalDurMs, File outFile,
                                          AtomicBoolean cancelled, ProgressListener listener) throws Exception {
        MediaExtractor ex = new MediaExtractor();
        MediaCodec decoder = null, encoder = null;
        MediaMuxer muxer = null;
        boolean muxStarted = false;
        try {
            setDataSource(ctx, ex, srcUri, srcPath);
            int tIdx = findAudioTrack(ex);
            if (tIdx < 0) throw new Exception("El archivo no tiene pista de audio compatible");
            ex.selectTrack(tIdx);
            MediaFormat inFmt = ex.getTrackFormat(tIdx);
            int sampleRate = inFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE) ? inFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE) : 44100;
            int channels = inFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT) ? inFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT) : 2;
            int encCh = Math.max(1, Math.min(2, channels));
            long durUs = inFmt.containsKey(MediaFormat.KEY_DURATION) ? inFmt.getLong(MediaFormat.KEY_DURATION) : (totalDurMs * 1000L);
            long startUs = Math.max(0L, startMs * 1000L);
            long endUs = (endMs < Long.MAX_VALUE / 2) ? endMs * 1000L : Long.MAX_VALUE;
            long spanUs = Math.max(1000L, (endUs < Long.MAX_VALUE ? endUs : durUs) - startUs);

            decoder = MediaCodec.createDecoderByType(inFmt.getString(MediaFormat.KEY_MIME));
            decoder.configure(inFmt, null, null, 0);
            decoder.start();
            if (startUs > 0) ex.seekTo(startUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC);

            MediaFormat encFmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, encCh);
            encFmt.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
            encFmt.setInteger(MediaFormat.KEY_BIT_RATE, bitrateBps);
            encFmt.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384);
            encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC);
            encoder.configure(encFmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            encoder.start();

            muxer = new MediaMuxer(outFile.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            int muxTrack = -1;
            MediaCodec.BufferInfo decInfo = new MediaCodec.BufferInfo();
            MediaCodec.BufferInfo encInfo = new MediaCodec.BufferInfo();
            boolean inDone = false, decDone = false, encInDone = false, encOutDone = false;
            int lastPct = -1;

            while (!encOutDone) {
                if (cancelled != null && cancelled.get()) return;
                if (!inDone) {
                    int inIdx = decoder.dequeueInputBuffer(5000);
                    if (inIdx >= 0) {
                        ByteBuffer ib = decoder.getInputBuffer(inIdx);
                        if (ib != null) {
                            int sz = ex.readSampleData(ib, 0);
                            long ts = ex.getSampleTime();
                            if (sz < 0 || ts > endUs) {
                                decoder.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                                inDone = true;
                            } else {
                                decoder.queueInputBuffer(inIdx, 0, sz, Math.max(0L, ts), 0);
                                ex.advance();
                            }
                        }
                    }
                }
                if (!decDone) {
                    int outIdx = decoder.dequeueOutputBuffer(decInfo, 5000);
                    if (outIdx >= 0) {
                        ByteBuffer ob = decoder.getOutputBuffer(outIdx);
                        if (ob != null && decInfo.size > 0 && decInfo.presentationTimeUs >= startUs) {
                            int eIn = encoder.dequeueInputBuffer(10000);
                            if (eIn >= 0) {
                                ByteBuffer eBuf = encoder.getInputBuffer(eIn);
                                if (eBuf != null) {
                                    eBuf.clear();
                                    int copy = Math.min(decInfo.size, eBuf.remaining());
                                    ob.position(decInfo.offset);
                                    ob.limit(decInfo.offset + copy);
                                    eBuf.put(ob);
                                    encoder.queueInputBuffer(eIn, 0, copy, Math.max(0L, decInfo.presentationTimeUs - startUs), 0);
                                }
                            }
                        }
                        decoder.releaseOutputBuffer(outIdx, false);
                        if ((decInfo.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) decDone = true;
                    }
                }
                if (decDone && !encInDone) {
                    int eIn = encoder.dequeueInputBuffer(5000);
                    if (eIn >= 0) {
                        encoder.queueInputBuffer(eIn, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                        encInDone = true;
                    }
                }
                int eOut = encoder.dequeueOutputBuffer(encInfo, 5000);
                if (eOut == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    if (!muxStarted) {
                        muxTrack = muxer.addTrack(encoder.getOutputFormat());
                        muxer.start();
                        muxStarted = true;
                    }
                } else if (eOut >= 0) {
                    ByteBuffer eb = encoder.getOutputBuffer(eOut);
                    if (eb != null && encInfo.size > 0 && muxStarted && (encInfo.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                        eb.position(encInfo.offset);
                        eb.limit(encInfo.offset + encInfo.size);
                        muxer.writeSampleData(muxTrack, eb, encInfo);
                        if (listener != null && spanUs > 0) {
                            int pct = Math.min(95, (int) ((encInfo.presentationTimeUs * 95L) / spanUs));
                            if (pct >= lastPct + 3) {
                                lastPct = pct;
                                listener.onProgress(pct, "Convirtiendo a M4A… " + pct + "%");
                            }
                        }
                    }
                    encoder.releaseOutputBuffer(eOut, false);
                    if ((encInfo.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) encOutDone = true;
                }
            }
            if (muxStarted) muxer.stop();
        } finally {
            try { if (decoder != null) { decoder.stop(); decoder.release(); } } catch (Throwable ignored) {}
            try { if (encoder != null) { encoder.stop(); encoder.release(); } } catch (Throwable ignored) {}
            try { if (muxer != null) muxer.release(); } catch (Throwable ignored) {}
            try { ex.release(); } catch (Throwable ignored) {}
        }
    }

    private static void trimMp3Bytes(Context ctx, Uri srcUri, String srcPath, long durMs,
                                     long startMs, long endMs, File outFile, ProgressListener listener) throws Exception {
        byte[] all;
        if (srcPath != null && new File(srcPath).canRead()) {
            all = readAllFile(new File(srcPath));
        } else {
            try (InputStream is = ctx.getContentResolver().openInputStream(srcUri)) {
                if (is == null) throw new Exception("No se pudo leer el MP3");
                all = readAllStream(is);
            }
        }
        int audioStart = 0;
        if (all.length >= 10 && all[0] == 'I' && all[1] == 'D' && all[2] == '3') {
            int tagSize = ((all[6] & 0x7F) << 21) | ((all[7] & 0x7F) << 14)
                    | ((all[8] & 0x7F) << 7) | (all[9] & 0x7F);
            audioStart = Math.min(all.length, 10 + tagSize);
        }
        long dur = Math.max(1000L, durMs);
        int audioLen = Math.max(0, all.length - audioStart);
        int cutStart = audioStart + (int) Math.round(audioLen * (startMs / (double) dur));
        int cutEnd = audioStart + (int) Math.round(audioLen * (Math.min(endMs, dur) / (double) dur));
        cutStart = Math.max(audioStart, Math.min(all.length - 1, cutStart));
        cutEnd = Math.max(cutStart + 1024, Math.min(all.length, cutEnd));
        try (FileOutputStream fos = new FileOutputStream(outFile)) {
            fos.write(all, cutStart, cutEnd - cutStart);
        }
        if (listener != null) listener.onProgress(90, "Recortando MP3…");
    }

    public static ClipOutput saveToPublicFolder(Context ctx, File srcFile, String fileName,
                                                String mime, boolean isVideo, String relFolder,
                                                String artist, String title) throws Exception {
        String folder = (relFolder == null || relFolder.trim().isEmpty())
                ? "Music/OnlyTheBestMusic" : relFolder.trim();
        while (folder.endsWith("/")) folder = folder.substring(0, folder.length() - 1);
        long sz = srcFile.length();
        String safeName = pickUniqueFileName(folder, fileName);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            Uri col = isVideo ? MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                    : MediaStore.Audio.Media.EXTERNAL_CONTENT_URI;
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.MediaColumns.DISPLAY_NAME, safeName);
            cv.put(MediaStore.MediaColumns.MIME_TYPE, mime);
            cv.put(MediaStore.MediaColumns.RELATIVE_PATH, folder);
            cv.put(MediaStore.MediaColumns.IS_PENDING, 1);
            if (!isVideo) {
                if (title != null && !title.isEmpty()) cv.put(MediaStore.Audio.Media.TITLE, title);
                if (artist != null && !artist.isEmpty()) cv.put(MediaStore.Audio.Media.ARTIST, artist);
                cv.put(MediaStore.Audio.Media.IS_MUSIC, 1);
            }
            Uri uri = ctx.getContentResolver().insert(col, cv);
            if (uri == null) throw new Exception("No se pudo guardar en " + folder);
            try (InputStream is = new FileInputStream(srcFile);
                 OutputStream os = ctx.getContentResolver().openOutputStream(uri)) {
                byte[] buf = new byte[16384];
                int n;
                while ((n = is.read(buf)) > 0) os.write(buf, 0, n);
            }
            cv.clear();
            cv.put(MediaStore.MediaColumns.IS_PENDING, 0);
            ctx.getContentResolver().update(uri, cv, null, null);
            return new ClipOutput(uri, folder + "/" + safeName, safeName, sz);
        } else {
            File dir = new File(Environment.getExternalStorageDirectory(), folder);
            if (!dir.exists()) dir.mkdirs();
            File dst = new File(dir, safeName);
            copyFileToFile(srcFile, dst, null, null);
            MediaScannerConnection.scanFile(ctx, new String[]{dst.getAbsolutePath()}, new String[]{mime}, null);
            return new ClipOutput(Uri.fromFile(dst), folder + "/" + safeName, safeName, sz);
        }
    }

    private static String pickUniqueFileName(String relFolder, String fileName) {
        try {
            File dir = new File(Environment.getExternalStorageDirectory(), relFolder);
            if (!new File(dir, fileName).exists()) return fileName;
            int dot = fileName.lastIndexOf('.');
            String base = dot > 0 ? fileName.substring(0, dot) : fileName;
            String ext = dot > 0 ? fileName.substring(dot) : "";
            for (int i = 2; i < 99; i++) {
                String cand = base + " (" + i + ")" + ext;
                if (!new File(dir, cand).exists()) return cand;
            }
        } catch (Throwable ignored) {}
        return fileName;
    }

    private static void setDataSource(Context ctx, MediaExtractor ex, Uri uri, String path) throws Exception {
        if (uri != null && "content".equals(uri.getScheme())) {
            ex.setDataSource(ctx, uri, null);
        } else if (path != null && !path.isEmpty()) {
            ex.setDataSource(path);
        } else if (uri != null) {
            ex.setDataSource(ctx, uri, null);
        } else {
            throw new Exception("Archivo no accesible");
        }
    }

    private static int findAudioTrack(MediaExtractor ex) {
        for (int i = 0; i < ex.getTrackCount(); i++) {
            MediaFormat f = ex.getTrackFormat(i);
            String m = f.containsKey(MediaFormat.KEY_MIME) ? f.getString(MediaFormat.KEY_MIME) : "";
            if (m != null && m.startsWith("audio/")) return i;
        }
        return -1;
    }

    private static void writeWavHeader(RandomAccessFile raf, long dataLen, int sampleRate, int channels) throws Exception {
        long byteRate = sampleRate * channels * 2L;
        ByteBuffer h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN);
        h.put(new byte[]{'R', 'I', 'F', 'F'});
        h.putInt((int) (36 + dataLen));
        h.put(new byte[]{'W', 'A', 'V', 'E'});
        h.put(new byte[]{'f', 'm', 't', ' '});
        h.putInt(16);
        h.putShort((short) 1);
        h.putShort((short) channels);
        h.putInt(sampleRate);
        h.putInt((int) byteRate);
        h.putShort((short) (channels * 2));
        h.putShort((short) 16);
        h.put(new byte[]{'d', 'a', 't', 'a'});
        h.putInt((int) dataLen);
        raf.seek(0);
        raf.write(h.array());
    }

    private static void copyFileToFile(File src, File dst, AtomicBoolean cancelled, ProgressListener listener) throws Exception {
        long total = Math.max(1L, src.length());
        long done = 0;
        try (FileInputStream is = new FileInputStream(src); FileOutputStream os = new FileOutputStream(dst)) {
            byte[] buf = new byte[32768];
            int n;
            int lastPct = -1;
            while ((n = is.read(buf)) > 0) {
                if (cancelled != null && cancelled.get()) return;
                os.write(buf, 0, n);
                done += n;
                if (listener != null) {
                    int pct = (int) Math.min(96, (done * 96L) / total);
                    if (pct >= lastPct + 5) {
                        lastPct = pct;
                        listener.onProgress(pct, "Copiando… " + pct + "%");
                    }
                }
            }
        }
    }

    private static void copyUriToFile(Context ctx, Uri src, File dst, AtomicBoolean cancelled, ProgressListener listener) throws Exception {
        try (InputStream is = ctx.getContentResolver().openInputStream(src); FileOutputStream os = new FileOutputStream(dst)) {
            if (is == null) throw new Exception("No se pudo abrir el archivo");
            byte[] buf = new byte[32768];
            int n;
            while ((n = is.read(buf)) > 0) {
                if (cancelled != null && cancelled.get()) return;
                os.write(buf, 0, n);
            }
        }
        if (listener != null) listener.onProgress(95, "Copia lista…");
    }

    private static byte[] readAllFile(File f) throws Exception {
        try (FileInputStream fis = new FileInputStream(f)) {
            return readAllStream(fis);
        }
    }

    private static byte[] readAllStream(InputStream is) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        int n;
        while ((n = is.read(buf)) > 0) bos.write(buf, 0, n);
        return bos.toByteArray();
    }
}
