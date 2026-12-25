package com.otbm.music;

import android.content.Context;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Detector de duplicados por huella acústica de audio (v3.4 — Bloque 4):
 * - Extrae 3 ventanas cortas distribuidas (20%, 50%, 80%) decodificadas a PCM.
 * - Calcula una huella compacta de 48 valores (energía normalizada) independiente del volumen o nombre.
 * - Compara canciones de duración parecida (±6 s) usando correlación de Pearson.
 */
public class AudioFingerprintHelper {

    public static class DuplicateMatch {
        public final Song keep;
        public final Song copy;
        public final int similarityPct;

        public DuplicateMatch(Song keep, Song copy, int similarityPct) {
            this.keep = keep;
            this.copy = copy;
            this.similarityPct = similarityPct;
        }
    }

    public static class ProgressListener {
        public void onProgress(int current, int total, String title) {}
    }

    private static final int WINDOWS = 3;
    private static final int SEGMENTS_PER_WINDOW = 16;
    private static final int FP_LEN = WINDOWS * SEGMENTS_PER_WINDOW; // 48 valores

    public static float[] computeFingerprint(Context ctx, Song song) {
        if (song == null || song.path == null || song.path.startsWith("http://") || song.path.startsWith("https://")) {
            return null;
        }
        MediaExtractor ex = new MediaExtractor();
        MediaCodec codec = null;
        try {
            if (song.contentUri != null && "content".equals(song.contentUri.getScheme())) {
                ex.setDataSource(ctx, song.contentUri, null);
            } else {
                ex.setDataSource(song.path);
            }
            int audioIdx = -1;
            MediaFormat fmt = null;
            for (int i = 0; i < ex.getTrackCount(); i++) {
                MediaFormat f = ex.getTrackFormat(i);
                String mime = f.containsKey(MediaFormat.KEY_MIME) ? f.getString(MediaFormat.KEY_MIME) : "";
                if (mime != null && mime.startsWith("audio/")) {
                    audioIdx = i;
                    fmt = f;
                    break;
                }
            }
            if (audioIdx < 0 || fmt == null) return null;
            String mime = fmt.getString(MediaFormat.KEY_MIME);
            if (mime == null) return null;
            long durUs = fmt.containsKey(MediaFormat.KEY_DURATION) ? fmt.getLong(MediaFormat.KEY_DURATION) : (song.durationMs * 1000L);
            if (durUs < 6_000_000L) return null; // muy corto para huella confiable

            ex.selectTrack(audioIdx);
            codec = MediaCodec.createDecoderByType(mime);
            codec.configure(fmt, null, null, 0);
            codec.start();

            float[] fp = new float[FP_LEN];
            double[] positions = {0.20, 0.50, 0.80};
            long windowUs = 1_600_000L; // 1.6 s por ventana (100 ms por segmento)
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();

            for (int w = 0; w < WINDOWS; w++) {
                long seekUs = (long) (durUs * positions[w]);
                ex.seekTo(seekUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC);
                codec.flush();

                double[] segSumSq = new double[SEGMENTS_PER_WINDOW];
                long[] segCount = new long[SEGMENTS_PER_WINDOW];
                long endUs = seekUs + windowUs;
                boolean inputDone = false;
                int iter = 0;

                while (iter < 90) {
                    iter++;
                    if (!inputDone) {
                        int inIdx = codec.dequeueInputBuffer(5000);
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
                    int outIdx = codec.dequeueOutputBuffer(info, 5000);
                    if (outIdx >= 0) {
                        ByteBuffer outBuf = codec.getOutputBuffer(outIdx);
                        if (outBuf != null && info.size > 1) {
                            long relUs = Math.max(0, info.presentationTimeUs - seekUs);
                            int seg = (int) ((relUs * SEGMENTS_PER_WINDOW) / windowUs);
                            if (seg >= 0 && seg < SEGMENTS_PER_WINDOW) {
                                outBuf.position(info.offset);
                                outBuf.limit(info.offset + info.size);
                                outBuf.order(ByteOrder.LITTLE_ENDIAN);
                                while (outBuf.remaining() >= 2) {
                                    short s = outBuf.getShort();
                                    double v = s / 32768.0;
                                    segSumSq[seg] += v * v;
                                    segCount[seg]++;
                                }
                            }
                        }
                        codec.releaseOutputBuffer(outIdx, false);
                        if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break;
                    } else if (inputDone && outIdx == MediaCodec.INFO_TRY_AGAIN_LATER) {
                        break;
                    }
                }

                for (int s = 0; s < SEGMENTS_PER_WINDOW; s++) {
                    double rms = segCount[s] > 0 ? Math.sqrt(segSumSq[s] / segCount[s]) : 0.0;
                    fp[w * SEGMENTS_PER_WINDOW + s] = (float) Math.log10(rms + 1e-4);
                }
            }

            // Normaliza a media 0 y desviación estándar 1 (invariante al volumen)
            double sum = 0.0;
            for (float v : fp) sum += v;
            double mean = sum / FP_LEN;
            double var = 0.0;
            for (float v : fp) {
                double d = v - mean;
                var += d * d;
            }
            double std = Math.sqrt(var / FP_LEN);
            if (std < 1e-4) return null;
            for (int i = 0; i < FP_LEN; i++) {
                fp[i] = (float) ((fp[i] - mean) / std);
            }
            return fp;
        } catch (Throwable ignored) {
            return null;
        } finally {
            if (codec != null) {
                try { codec.stop(); } catch (Throwable ignored) {}
                try { codec.release(); } catch (Throwable ignored) {}
            }
            try { ex.release(); } catch (Throwable ignored) {}
        }
    }

    public static float similarity(float[] a, float[] b) {
        if (a == null || b == null || a.length != b.length) return 0f;
        double dot = 0.0, na = 0.0, nb = 0.0;
        for (int i = 0; i < a.length; i++) {
            dot += a[i] * b[i];
            na += a[i] * a[i];
            nb += b[i] * b[i];
        }
        double den = Math.sqrt(na) * Math.sqrt(nb);
        if (den < 1e-6) return 0f;
        return (float) (dot / den);
    }

    public static List<DuplicateMatch> findAcousticDuplicates(Context ctx, List<Song> songs,
                                                              boolean[] cancelled,
                                                              ProgressListener listener) {
        List<DuplicateMatch> matches = new ArrayList<>();
        List<Song> local = new ArrayList<>();
        for (Song s : songs) {
            if (s != null && s.id > 0 && s.durationMs >= 10_000L
                    && s.path != null && !s.path.startsWith("http://") && !s.path.startsWith("https://")) {
                local.add(s);
            }
        }
        LibraryDb db = LibraryDb.get(ctx);
        List<float[]> fps = new ArrayList<>(local.size());
        for (int i = 0; i < local.size(); i++) {
            if (cancelled != null && cancelled[0]) return matches;
            Song s = local.get(i);
            float[] fp = db.getAudioFingerprint(s.id);
            if (fp == null) {
                fp = computeFingerprint(ctx, s);
                if (fp != null) db.saveAudioFingerprint(s.id, fp);
            }
            fps.add(fp);
            if (listener != null && (i == 0 || i % 2 == 0 || i == local.size() - 1)) {
                listener.onProgress(i + 1, local.size(), s.title);
            }
        }

        Set<Long> alreadyCopy = new HashSet<>();
        for (int i = 0; i < local.size(); i++) {
            float[] fi = fps.get(i);
            if (fi == null) continue;
            Song si = local.get(i);
            if (alreadyCopy.contains(si.id)) continue;

            for (int j = i + 1; j < local.size(); j++) {
                float[] fj = fps.get(j);
                if (fj == null) continue;
                Song sj = local.get(j);
                if (alreadyCopy.contains(sj.id)) continue;
                // Solo compara canciones de duración similar (±6 segundos)
                if (Math.abs(si.durationMs - sj.durationMs) > 6000L) continue;
                float sim = similarity(fi, fj);
                if (sim >= 0.86f) {
                    // Conserva la de mayor tamaño/calidad
                    Song keep = si.sizeBytes >= sj.sizeBytes ? si : sj;
                    Song copy = si.sizeBytes >= sj.sizeBytes ? sj : si;
                    alreadyCopy.add(copy.id);
                    matches.add(new DuplicateMatch(keep, copy, Math.min(100, Math.round(sim * 100f))));
                }
            }
        }
        return matches;
    }
}
