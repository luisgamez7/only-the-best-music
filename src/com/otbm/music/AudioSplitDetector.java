package com.otbm.music;

import android.content.Context;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.net.Uri;
import java.io.File;
import java.io.FileInputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Detector offline de capítulos (ID3v2 CHAP) y silencios claros entre canciones (v5.2).
 * Permite dividir conciertos, mezclas o audios largos automáticamente con vista previa editable.
 */
public final class AudioSplitDetector {

    public static class Segment {
        public long startMs;
        public long endMs;
        public String title;
        public boolean selected = true;

        public Segment(long startMs, long endMs, String title) {
            this.startMs = Math.max(0L, startMs);
            this.endMs = Math.max(this.startMs + 500L, endMs);
            this.title = title != null ? title : "Parte";
        }
    }

    private AudioSplitDetector() {}

    /** Lee capítulos ID3v2.3/v2.4 (frames CHAP) desde un archivo MP3. */
    public static List<Segment> readId3Chapters(File mp3File) {
        List<Segment> out = new ArrayList<>();
        if (mp3File == null || !mp3File.exists() || !mp3File.canRead()) return out;
        try (FileInputStream fis = new FileInputStream(mp3File)) {
            byte[] hdr = new byte[10];
            if (fis.read(hdr) != 10) return out;
            if (hdr[0] != 'I' || hdr[1] != 'D' || hdr[2] != '3') return out;
            int version = hdr[3] & 0xFF;
            if (version != 3 && version != 4) return out;
            int tagSize = ((hdr[6] & 0x7F) << 21) | ((hdr[7] & 0x7F) << 14)
                    | ((hdr[8] & 0x7F) << 7) | (hdr[9] & 0x7F);
            if (tagSize <= 0 || tagSize > 2 * 1024 * 1024) return out;
            byte[] tag = new byte[tagSize];
            int read = 0;
            while (read < tagSize) {
                int r = fis.read(tag, read, tagSize - read);
                if (r <= 0) break;
                read += r;
            }
            return parseId3ChapFrames(tag, read, version);
        } catch (Throwable ignored) {
            return out;
        }
    }

    public static List<Segment> parseId3ChapFrames(byte[] tagBody, int len, int version) {
        List<Segment> out = new ArrayList<>();
        int pos = 0;
        int idx = 1;
        while (pos + 10 <= len) {
            if (tagBody[pos] == 0) break;
            String id = new String(tagBody, pos, 4, StandardCharsets.ISO_8859_1);
            int size = (version == 4)
                    ? (((tagBody[pos + 4] & 0x7F) << 21) | ((tagBody[pos + 5] & 0x7F) << 14)
                        | ((tagBody[pos + 6] & 0x7F) << 7) | (tagBody[pos + 7] & 0x7F))
                    : (((tagBody[pos + 4] & 0xFF) << 24) | ((tagBody[pos + 5] & 0xFF) << 16)
                        | ((tagBody[pos + 6] & 0xFF) << 8) | (tagBody[pos + 7] & 0xFF));
            pos += 10;
            if (size <= 0 || pos + size > len) break;
            if ("CHAP".equals(id)) {
                int end = pos + size;
                int p = pos;
                // Element ID null-terminated
                while (p < end && tagBody[p] != 0) p++;
                p++;
                if (p + 16 <= end) {
                    long startMs = readUInt32(tagBody, p);
                    long endMs = readUInt32(tagBody, p + 4);
                    p += 16; // saltar startOffset/endOffset
                    String subTitle = "Capítulo " + idx;
                    // Buscar subframe TIT2 dentro de CHAP
                    while (p + 10 <= end) {
                        String sid = new String(tagBody, p, 4, StandardCharsets.ISO_8859_1);
                        int ssz = (version == 4)
                                ? (((tagBody[p + 4] & 0x7F) << 21) | ((tagBody[p + 5] & 0x7F) << 14)
                                    | ((tagBody[p + 6] & 0x7F) << 7) | (tagBody[p + 7] & 0x7F))
                                : (((tagBody[p + 4] & 0xFF) << 24) | ((tagBody[p + 5] & 0xFF) << 16)
                                    | ((tagBody[p + 6] & 0xFF) << 8) | (tagBody[p + 7] & 0xFF));
                        p += 10;
                        if (ssz <= 0 || p + ssz > end) break;
                        if ("TIT2".equals(sid) && ssz >= 2) {
                            int enc = tagBody[p] & 0xFF;
                            String dec = (enc == 0x03)
                                    ? new String(tagBody, p + 1, ssz - 1, StandardCharsets.UTF_8)
                                    : (enc == 0x01)
                                    ? new String(tagBody, p + 1, ssz - 1, StandardCharsets.UTF_16)
                                    : new String(tagBody, p + 1, ssz - 1, StandardCharsets.ISO_8859_1);
                            dec = dec.replace("\u0000", "").trim();
                            if (!dec.isEmpty()) subTitle = NameCleaner.toStrictTitleCase(dec);
                        }
                        p += ssz;
                    }
                    if (endMs > startMs + 500) {
                        out.add(new Segment(startMs, endMs, subTitle));
                        idx++;
                    }
                }
            }
            pos += size;
        }
        return out;
    }

    /**
     * Detector puro de silencios sobre muestras PCM 16-bit LE (100% verificable en pruebas unitarias).
     * Divide en segmentos cuando hay un silencio claro >= minSilenceMs y cada pista >= minSegmentMs.
     */
    public static List<Segment> findSilencesInPcm16(short[] rmsPerWindow, long windowMs, long totalDurationMs,
                                                    double thresholdRms, long minSilenceMs, long minSegmentMs,
                                                    String baseTitle) {
        List<Segment> segments = new ArrayList<>();
        if (rmsPerWindow == null || rmsPerWindow.length == 0 || windowMs <= 0) return segments;
        String cleanBase = NameCleaner.toStrictTitleCase(
                (baseTitle == null || baseTitle.trim().isEmpty()) ? "Pista" : baseTitle.trim());

        List<Long> cutPoints = new ArrayList<>();
        int silentStartWin = -1;
        int minSilentWins = Math.max(1, (int) Math.ceil(minSilenceMs / (double) windowMs));

        for (int i = 0; i < rmsPerWindow.length; i++) {
            boolean isSilent = rmsPerWindow[i] <= thresholdRms;
            if (isSilent) {
                if (silentStartWin < 0) silentStartWin = i;
            } else {
                if (silentStartWin >= 0) {
                    int silentLen = i - silentStartWin;
                    if (silentLen >= minSilentWins) {
                        long midMs = ((silentStartWin + i) / 2L) * windowMs;
                        long prevCut = cutPoints.isEmpty() ? 0L : cutPoints.get(cutPoints.size() - 1);
                        if (midMs - prevCut >= minSegmentMs && totalDurationMs - midMs >= minSegmentMs) {
                            cutPoints.add(midMs);
                        }
                    }
                    silentStartWin = -1;
                }
            }
        }

        if (cutPoints.isEmpty()) return segments;

        long curStart = 0L;
        int part = 1;
        for (Long cut : cutPoints) {
            segments.add(new Segment(curStart, cut, cleanBase + " (Parte " + part + ")"));
            curStart = cut;
            part++;
        }
        if (totalDurationMs - curStart >= 1000L) {
            segments.add(new Segment(curStart, totalDurationMs, cleanBase + " (Parte " + part + ")"));
        }
        return segments;
    }

    /** Escanea un audio local con MediaExtractor + MediaCodec y detecta silencios claros offline. */
    public static List<Segment> detectAutoSplitPoints(Context ctx, Uri uri, String path,
                                                      long durationMs, String baseTitle) {
        // 1) Si es MP3 y trae capítulos ID3v2 CHAP, usarlos primero (exactos!)
        if (path != null && path.toLowerCase().endsWith(".mp3")) {
            List<Segment> chaps = readId3Chapters(new File(path));
            if (chaps.size() >= 2) return chaps;
        }
        // 2) Detectar silencios claros por energía RMS cada 250 ms
        MediaExtractor ex = new MediaExtractor();
        MediaCodec codec = null;
        try {
            if (uri != null && "content".equals(uri.getScheme())) {
                ex.setDataSource(ctx, uri, null);
            } else if (path != null && !path.isEmpty()) {
                ex.setDataSource(path);
            } else {
                return new ArrayList<>();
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
            if (audioTrack < 0 || fmt == null) return new ArrayList<>();
            ex.selectTrack(audioTrack);
            int sampleRate = fmt.containsKey(MediaFormat.KEY_SAMPLE_RATE) ? fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE) : 44100;
            int channels = fmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT) ? fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT) : 2;
            long durUs = fmt.containsKey(MediaFormat.KEY_DURATION) ? fmt.getLong(MediaFormat.KEY_DURATION) : (durationMs * 1000L);
            long totalMs = Math.max(durationMs, durUs / 1000L);

            codec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME));
            codec.configure(fmt, null, null, 0);
            codec.start();

            long windowMs = 250L;
            long samplesPerWin = Math.max(1000L, (sampleRate * windowMs) / 1000L);
            long winSampleCount = 0;
            double winSumSq = 0;
            List<Short> rmsList = new ArrayList<>();
            int maxWins = 14400; // hasta 1 hora

            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            boolean inDone = false, outDone = false;
            while (!outDone && rmsList.size() < maxWins) {
                if (!inDone) {
                    int inIdx = codec.dequeueInputBuffer(5000);
                    if (inIdx >= 0) {
                        ByteBuffer ib = codec.getInputBuffer(inIdx);
                        if (ib != null) {
                            int sz = ex.readSampleData(ib, 0);
                            if (sz < 0) {
                                codec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                                inDone = true;
                            } else {
                                codec.queueInputBuffer(inIdx, 0, sz, Math.max(0, ex.getSampleTime()), 0);
                                ex.advance();
                            }
                        }
                    }
                }
                int outIdx = codec.dequeueOutputBuffer(info, 5000);
                if (outIdx >= 0) {
                    ByteBuffer ob = codec.getOutputBuffer(outIdx);
                    if (ob != null && info.size >= 2) {
                        ob.position(info.offset);
                        ob.limit(info.offset + info.size);
                        ByteBuffer le = ob.slice().order(ByteOrder.LITTLE_ENDIAN);
                        int stride = Math.max(1, channels);
                        int totalShorts = info.size / 2;
                        for (int s = 0; s < totalShorts; s += stride) {
                            short v = le.getShort(s * 2);
                            winSumSq += (double) v * (double) v;
                            winSampleCount++;
                            if (winSampleCount >= samplesPerWin) {
                                short rms = (short) Math.min(32767, Math.round(Math.sqrt(winSumSq / winSampleCount)));
                                rmsList.add(rms);
                                winSumSq = 0;
                                winSampleCount = 0;
                            }
                        }
                    }
                    codec.releaseOutputBuffer(outIdx, false);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outDone = true;
                }
            }
            if (rmsList.size() < 20) return new ArrayList<>();
            short[] arr = new short[rmsList.size()];
            double sumRms = 0;
            for (int i = 0; i < rmsList.size(); i++) {
                arr[i] = rmsList.get(i);
                sumRms += arr[i];
            }
            double avgRms = sumRms / arr.length;
            double silenceThreshold = Math.max(180.0, Math.min(1100.0, avgRms * 0.14));
            return findSilencesInPcm16(arr, windowMs, totalMs, silenceThreshold, 1500L, 12000L, baseTitle);
        } catch (Throwable ignored) {
            return new ArrayList<>();
        } finally {
            if (codec != null) {
                try { codec.stop(); codec.release(); } catch (Throwable ignored) {}
            }
            try { ex.release(); } catch (Throwable ignored) {}
        }
    }

    private static long readUInt32(byte[] b, int off) {
        return ((b[off] & 0xFFL) << 24) | ((b[off + 1] & 0xFFL) << 16)
                | ((b[off + 2] & 0xFFL) << 8) | (b[off + 3] & 0xFFL);
    }
}
