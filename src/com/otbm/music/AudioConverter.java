package com.otbm.music;

import android.content.ContentResolver;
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
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Convertidor de formatos de audio 100% local y sin peso extra (v4.1).
 * Usa MediaExtractor + MediaCodec + MediaMuxer nativos de Android:
 *   - Salida M4A (AAC): 128 / 192 / 256 / 320 kbps
 *   - Salida WAV (PCM 16-bit): sin pérdida
 * Guarda en Music/OTBM_Convertidas/.
 */
public final class AudioConverter {

    public static final String FMT_M4A = "m4a";
    public static final String FMT_WAV = "wav";

    public interface Callback {
        void onProgress(int percent, String statusText);
        void onDone(Uri outputUri, String displayPath, long sizeBytes);
        void onError(String message);
    }

    private AudioConverter() {}

    public static void convertAsync(final Context ctx,
                                    final Song song,
                                    final String targetFormat,
                                    final int aacBitrateKbps,
                                    final AtomicBoolean cancelled,
                                    final Callback cb) {
        final Context appCtx = ctx.getApplicationContext();
        AppExecutors.io(new Runnable() {
            @Override
            public void run() {
                File tmpOut = null;
                try {
                    if (song == null) throw new IllegalArgumentException("Canción inválida");
                    String baseName = sanitizeBaseName(song.title);
                    boolean toWav = FMT_WAV.equalsIgnoreCase(targetFormat);
                    String ext = toWav ? ".wav" : ".m4a";
                    String mime = toWav ? "audio/x-wav" : "audio/mp4";
                    String outFileName = baseName + (toWav ? "_wav" : "_" + aacBitrateKbps + "k") + ext;

                    tmpOut = new File(appCtx.getCacheDir(), "otbm_conv_" + System.currentTimeMillis() + ext);
                    postProgress(cb, 2, "Abriendo audio original…");

                    if (toWav) {
                        decodeToWav(appCtx, song, tmpOut, cancelled, cb);
                    } else {
                        transcodeToM4aAac(appCtx, song, tmpOut, Math.max(64, Math.min(320, aacBitrateKbps)) * 1000, cancelled, cb);
                    }

                    if (cancelled.get()) {
                        safeDelete(tmpOut);
                        postError(cb, "Conversión cancelada");
                        return;
                    }
                    if (!tmpOut.exists() || tmpOut.length() < 64) {
                        throw new IllegalStateException("No se generó audio válido");
                    }

                    postProgress(cb, 96, "Guardando en Music/OTBM_Convertidas…");
                    Uri savedUri = saveToPublicMusic(appCtx, tmpOut, outFileName, mime);
                    long finalSize = tmpOut.length();
                    safeDelete(tmpOut);
                    final String label = "Music/OTBM_Convertidas/" + outFileName;
                    AppExecutors.main(new Runnable() {
                        @Override
                        public void run() {
                            if (cb != null) cb.onDone(savedUri, label, finalSize);
                        }
                    });
                } catch (Throwable t) {
                    safeDelete(tmpOut);
                    String msg = t.getMessage();
                    if (msg == null || msg.trim().isEmpty()) msg = t.getClass().getSimpleName();
                    postError(cb, cancelled.get() ? "Conversión cancelada" : "No se pudo convertir: " + msg);
                }
            }
        });
    }

    private static void decodeToWav(Context ctx, Song song, File outFile, AtomicBoolean cancelled, Callback cb) throws Exception {
        MediaExtractor extractor = new MediaExtractor();
        MediaCodec decoder = null;
        RandomAccessFile raf = null;
        try {
            setDataSource(ctx, extractor, song);
            int trackIdx = findAudioTrack(extractor);
            if (trackIdx < 0) throw new IllegalStateException("El archivo no contiene pista de audio compatible");
            extractor.selectTrack(trackIdx);
            MediaFormat inFmt = extractor.getTrackFormat(trackIdx);
            String inMime = inFmt.getString(MediaFormat.KEY_MIME);
            long durationUs = inFmt.containsKey(MediaFormat.KEY_DURATION) ? inFmt.getLong(MediaFormat.KEY_DURATION) : (song.durationMs * 1000L);
            int sampleRate = inFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE) ? inFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE) : 44100;
            int channels = inFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT) ? inFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT) : 2;

            decoder = MediaCodec.createDecoderByType(inMime);
            decoder.configure(inFmt, null, null, 0);
            decoder.start();

            raf = new RandomAccessFile(outFile, "rw");
            raf.setLength(0);
            raf.write(new byte[44]); // Cabecera WAV provisional

            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            boolean inDone = false, outDone = false;
            long pcmBytes = 0;
            int lastPct = -1;

            while (!outDone) {
                if (cancelled.get()) return;
                if (!inDone) {
                    int inIdx = decoder.dequeueInputBuffer(10000);
                    if (inIdx >= 0) {
                        ByteBuffer inBuf = decoder.getInputBuffer(inIdx);
                        if (inBuf != null) {
                            int sz = extractor.readSampleData(inBuf, 0);
                            if (sz < 0) {
                                decoder.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                                inDone = true;
                            } else {
                                long pts = extractor.getSampleTime();
                                decoder.queueInputBuffer(inIdx, 0, sz, Math.max(0, pts), 0);
                                extractor.advance();
                            }
                        }
                    }
                }
                int outIdx = decoder.dequeueOutputBuffer(info, 10000);
                if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    MediaFormat of = decoder.getOutputFormat();
                    if (of.containsKey(MediaFormat.KEY_SAMPLE_RATE)) sampleRate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                    if (of.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) channels = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                } else if (outIdx >= 0) {
                    ByteBuffer outBuf = decoder.getOutputBuffer(outIdx);
                    if (outBuf != null && info.size > 0) {
                        byte[] chunk = new byte[info.size];
                        outBuf.position(info.offset);
                        outBuf.get(chunk);
                        raf.write(chunk);
                        pcmBytes += info.size;
                    }
                    if (durationUs > 0 && info.presentationTimeUs > 0) {
                        int pct = Math.min(94, (int) (5 + (info.presentationTimeUs * 89L) / durationUs));
                        if (pct >= lastPct + 2) {
                            lastPct = pct;
                            postProgress(cb, pct, "Convirtiendo a WAV… " + pct + "%");
                        }
                    }
                    decoder.releaseOutputBuffer(outIdx, false);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outDone = true;
                }
            }
            writeWavHeader(raf, pcmBytes, sampleRate, Math.max(1, channels));
        } finally {
            try { if (raf != null) raf.close(); } catch (Throwable ignored) {}
            try { if (decoder != null) { decoder.stop(); decoder.release(); } } catch (Throwable ignored) {}
            try { extractor.release(); } catch (Throwable ignored) {}
        }
    }

    private static void transcodeToM4aAac(Context ctx, Song song, File outFile, int bitrateBps, AtomicBoolean cancelled, Callback cb) throws Exception {
        MediaExtractor extractor = new MediaExtractor();
        MediaCodec decoder = null;
        MediaCodec encoder = null;
        MediaMuxer muxer = null;
        boolean muxerStarted = false;
        try {
            setDataSource(ctx, extractor, song);
            int trackIdx = findAudioTrack(extractor);
            if (trackIdx < 0) throw new IllegalStateException("El archivo no contiene pista de audio compatible");
            extractor.selectTrack(trackIdx);
            MediaFormat inFmt = extractor.getTrackFormat(trackIdx);
            String inMime = inFmt.getString(MediaFormat.KEY_MIME);
            long durationUs = inFmt.containsKey(MediaFormat.KEY_DURATION) ? inFmt.getLong(MediaFormat.KEY_DURATION) : (song.durationMs * 1000L);
            int sampleRate = inFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE) ? inFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE) : 44100;
            int channels = inFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT) ? inFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT) : 2;
            int encChannels = Math.max(1, Math.min(2, channels));

            decoder = MediaCodec.createDecoderByType(inMime);
            decoder.configure(inFmt, null, null, 0);
            decoder.start();

            MediaFormat encFmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, encChannels);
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
            ByteArrayOutputStream pcmQueue = new ByteArrayOutputStream();
            byte[] pendingPcm = new byte[0];
            int pendingOffset = 0;

            boolean inDone = false, decDone = false, encInDone = false, encOutDone = false;
            long totalFrames = 0;
            int bytesPerFrame = 2 * encChannels;
            int lastPct = -1;
            int actualChannels = channels;

            while (!encOutDone) {
                if (cancelled.get()) return;

                // 1) Alimentar decodificador
                if (!inDone) {
                    int inIdx = decoder.dequeueInputBuffer(5000);
                    if (inIdx >= 0) {
                        ByteBuffer ib = decoder.getInputBuffer(inIdx);
                        if (ib != null) {
                            int sz = extractor.readSampleData(ib, 0);
                            if (sz < 0) {
                                decoder.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                                inDone = true;
                            } else {
                                decoder.queueInputBuffer(inIdx, 0, sz, Math.max(0, extractor.getSampleTime()), 0);
                                extractor.advance();
                            }
                        }
                    }
                }

                // 2) Leer PCM del decodificador
                if (!decDone) {
                    int outIdx = decoder.dequeueOutputBuffer(decInfo, 5000);
                    if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        MediaFormat of = decoder.getOutputFormat();
                        if (of.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) actualChannels = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                    } else if (outIdx >= 0) {
                        ByteBuffer ob = decoder.getOutputBuffer(outIdx);
                        if (ob != null && decInfo.size > 0) {
                            byte[] chunk = new byte[decInfo.size];
                            ob.position(decInfo.offset);
                            ob.get(chunk);
                            if (actualChannels > 2) {
                                // Downmix rápido a estéreo
                                int frameCount = chunk.length / (2 * actualChannels);
                                byte[] stereo = new byte[frameCount * 4];
                                for (int i = 0; i < frameCount; i++) {
                                    int src = i * actualChannels * 2;
                                    stereo[i * 4] = chunk[src];
                                    stereo[i * 4 + 1] = chunk[src + 1];
                                    stereo[i * 4 + 2] = chunk[src + 2];
                                    stereo[i * 4 + 3] = chunk[src + 3];
                                }
                                pcmQueue.write(stereo);
                            } else {
                                pcmQueue.write(chunk);
                            }
                        }
                        if (durationUs > 0 && decInfo.presentationTimeUs > 0) {
                            int pct = Math.min(93, (int) (5 + (decInfo.presentationTimeUs * 88L) / durationUs));
                            if (pct >= lastPct + 2) {
                                lastPct = pct;
                                postProgress(cb, pct, "Convirtiendo a M4A (AAC)… " + pct + "%");
                            }
                        }
                        decoder.releaseOutputBuffer(outIdx, false);
                        if ((decInfo.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) decDone = true;
                    }
                }

                // 3) Pasar PCM al codificador AAC
                if (!encInDone) {
                    if (pendingOffset >= pendingPcm.length && pcmQueue.size() > 0) {
                        pendingPcm = pcmQueue.toByteArray();
                        pendingOffset = 0;
                        pcmQueue.reset();
                    }
                    int avail = pendingPcm.length - pendingOffset;
                    if (avail > 0 || decDone) {
                        int eInIdx = encoder.dequeueInputBuffer(5000);
                        if (eInIdx >= 0) {
                            ByteBuffer eib = encoder.getInputBuffer(eInIdx);
                            if (eib != null) {
                                eib.clear();
                                if (avail > 0) {
                                    int toWrite = Math.min(avail, eib.remaining());
                                    toWrite -= (toWrite % bytesPerFrame);
                                    if (toWrite <= 0 && decDone) toWrite = Math.min(avail, eib.remaining());
                                    if (toWrite > 0) {
                                        eib.put(pendingPcm, pendingOffset, toWrite);
                                        pendingOffset += toWrite;
                                        long ptsUs = (totalFrames * 1_000_000L) / Math.max(8000, sampleRate);
                                        totalFrames += (toWrite / bytesPerFrame);
                                        encoder.queueInputBuffer(eInIdx, 0, toWrite, ptsUs, 0);
                                    } else {
                                        encoder.queueInputBuffer(eInIdx, 0, 0, 0, 0);
                                    }
                                } else if (decDone) {
                                    long ptsUs = (totalFrames * 1_000_000L) / Math.max(8000, sampleRate);
                                    encoder.queueInputBuffer(eInIdx, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                                    encInDone = true;
                                }
                            }
                        }
                    }
                }

                // 4) Escribir paquetes AAC en MediaMuxer
                int eOutIdx = encoder.dequeueOutputBuffer(encInfo, 5000);
                if (eOutIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    if (!muxerStarted) {
                        muxTrack = muxer.addTrack(encoder.getOutputFormat());
                        muxer.start();
                        muxerStarted = true;
                    }
                } else if (eOutIdx >= 0) {
                    ByteBuffer eob = encoder.getOutputBuffer(eOutIdx);
                    if ((encInfo.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) encInfo.size = 0;
                    if (eob != null && encInfo.size > 0 && muxerStarted) {
                        eob.position(encInfo.offset);
                        eob.limit(encInfo.offset + encInfo.size);
                        muxer.writeSampleData(muxTrack, eob, encInfo);
                    }
                    encoder.releaseOutputBuffer(eOutIdx, false);
                    if ((encInfo.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) encOutDone = true;
                }
            }
        } finally {
            try { if (muxer != null) { if (muxerStarted) muxer.stop(); muxer.release(); } } catch (Throwable ignored) {}
            try { if (encoder != null) { encoder.stop(); encoder.release(); } } catch (Throwable ignored) {}
            try { if (decoder != null) { decoder.stop(); decoder.release(); } } catch (Throwable ignored) {}
            try { extractor.release(); } catch (Throwable ignored) {}
        }
    }

    private static void setDataSource(Context ctx, MediaExtractor ex, Song song) throws Exception {
        if (song.contentUri != null) {
            try {
                ex.setDataSource(ctx, song.contentUri, null);
                return;
            } catch (Throwable ignored) {}
        }
        if (song.path != null && !song.path.isEmpty()) {
            ex.setDataSource(song.path);
            return;
        }
        throw new IllegalStateException("No se encontró el archivo original");
    }

    private static int findAudioTrack(MediaExtractor ex) {
        for (int i = 0; i < ex.getTrackCount(); i++) {
            MediaFormat f = ex.getTrackFormat(i);
            String m = f.getString(MediaFormat.KEY_MIME);
            if (m != null && m.startsWith("audio/")) return i;
        }
        return -1;
    }

    private static void writeWavHeader(RandomAccessFile raf, long pcmBytes, int sampleRate, int channels) throws Exception {
        long byteRate = (long) sampleRate * channels * 2L;
        ByteBuffer h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN);
        h.put(new byte[]{'R', 'I', 'F', 'F'});
        h.putInt((int) Math.min(Integer.MAX_VALUE, pcmBytes + 36L));
        h.put(new byte[]{'W', 'A', 'V', 'E', 'f', 'm', 't', ' '});
        h.putInt(16);
        h.putShort((short) 1); // PCM
        h.putShort((short) channels);
        h.putInt(sampleRate);
        h.putInt((int) byteRate);
        h.putShort((short) (channels * 2));
        h.putShort((short) 16);
        h.put(new byte[]{'d', 'a', 't', 'a'});
        h.putInt((int) Math.min(Integer.MAX_VALUE, pcmBytes));
        raf.seek(0);
        raf.write(h.array());
    }

    private static Uri saveToPublicMusic(Context ctx, File src, String fileName, String mime) throws Exception {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContentResolver cr = ctx.getContentResolver();
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.Audio.Media.DISPLAY_NAME, fileName);
            cv.put(MediaStore.Audio.Media.MIME_TYPE, mime);
            cv.put(MediaStore.Audio.Media.RELATIVE_PATH, Environment.DIRECTORY_MUSIC + "/OTBM_Convertidas");
            cv.put(MediaStore.Audio.Media.IS_PENDING, 1);
            Uri uri = cr.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, cv);
            if (uri == null) throw new IllegalStateException("No se pudo crear el archivo en Music/");
            try (FileInputStream in = new FileInputStream(src); OutputStream out = cr.openOutputStream(uri)) {
                if (out == null) throw new IllegalStateException("No se pudo abrir flujo de salida");
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            }
            ContentValues done = new ContentValues();
            done.put(MediaStore.Audio.Media.IS_PENDING, 0);
            cr.update(uri, done, null, null);
            return uri;
        } else {
            File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC), "OTBM_Convertidas");
            if (!dir.exists()) dir.mkdirs();
            File dst = new File(dir, fileName);
            try (FileInputStream in = new FileInputStream(src); FileOutputStream out = new FileOutputStream(dst)) {
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            }
            MediaScannerConnection.scanFile(ctx, new String[]{dst.getAbsolutePath()}, new String[]{mime}, null);
            return Uri.fromFile(dst);
        }
    }

    public static String sanitizeBaseName(String raw) {
        String s = (raw == null ? "audio" : raw.trim())
                .replaceAll("[\\\\/:*?\"<>|]", "_")
                .replaceAll("\\s+", " ");
        if (s.length() > 60) s = s.substring(0, 60).trim();
        return s.isEmpty() ? "audio" : s;
    }

    private static void safeDelete(File f) {
        if (f != null && f.exists()) {
            try { f.delete(); } catch (Throwable ignored) {}
        }
    }

    private static void postProgress(final Callback cb, final int pct, final String msg) {
        AppExecutors.main(new Runnable() {
            @Override
            public void run() {
                if (cb != null) cb.onProgress(pct, msg);
            }
        });
    }

    private static void postError(final Callback cb, final String msg) {
        AppExecutors.main(new Runnable() {
            @Override
            public void run() {
                if (cb != null) cb.onError(msg);
            }
        });
    }
}
