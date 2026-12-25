package com.otbm.music;

import android.content.Context;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * Soporte real de ReplayGain (v3.1 — Bloque 1):
 * - Lee etiquetas REPLAYGAIN_TRACK_GAIN / REPLAYGAIN_ALBUM_GAIN / R128_TRACK_GAIN
 *   directamente de MP3 (ID3v2 TXXX), FLAC, OGG/Opus y M4A/MP4.
 * - Si un archivo no trae etiqueta, ofrece análisis offline rápido por RMS (dBFS)
 *   usando MediaExtractor + MediaCodec para igualar el volumen de forma segura.
 */
public class ReplayGainHelper {

    public static final double TARGET_RMS_DBFS = -14.0;

    public static class GainInfo {
        public final float trackGainDb;
        public final float albumGainDb;
        public final float peak; // 0..1+ (1.0 si no se conoce)
        public final String source; // "tag" | "analyzed"

        public GainInfo(float trackGainDb, float albumGainDb, float peak, String source) {
            this.trackGainDb = clampDb(trackGainDb);
            this.albumGainDb = clampDb(albumGainDb);
            this.peak = peak > 0f ? peak : 1.0f;
            this.source = source != null ? source : "tag";
        }
    }

    public static float clampDb(float db) {
        if (Float.isNaN(db) || Float.isInfinite(db)) return 0f;
        return Math.max(-12.0f, Math.min(12.0f, db));
    }

    /**
     * Lee etiquetas ReplayGain si existen dentro del archivo (rápido, lee solo encabezados).
     */
    public static GainInfo readTags(Context ctx, Song song) {
        if (song == null || song.path == null || song.path.startsWith("http://") || song.path.startsWith("https://")) {
            return null;
        }
        try {
            byte[] head = readHeaderBytes(ctx, song, 262144); // primeros 256 KB
            if (head == null || head.length < 16) return null;

            String ext = song.extension != null ? song.extension.toLowerCase(Locale.ROOT) : "";
            GainInfo res = null;
            if ("mp3".equals(ext) || (head[0] == 'I' && head[1] == 'D' && head[2] == '3')) {
                res = parseId3ReplayGain(head);
            }
            if (res == null && ("flac".equals(ext) || "ogg".equals(ext) || "oga".equals(ext) || "opus".equals(ext) || "m4a".equals(ext) || "mp4".equals(ext))) {
                res = scanAsciiReplayGain(head, "opus".equals(ext));
            }
            if (res == null) {
                res = scanAsciiReplayGain(head, false);
            }
            return res;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static byte[] readHeaderBytes(Context ctx, Song song, int maxBytes) {
        InputStream is = null;
        try {
            File f = new File(song.path);
            if (f.exists() && f.canRead()) {
                is = new FileInputStream(f);
            } else if (song.contentUri != null && "content".equals(song.contentUri.getScheme())) {
                is = ctx.getContentResolver().openInputStream(song.contentUri);
            }
            if (is == null) return null;
            byte[] buf = new byte[maxBytes];
            int total = 0;
            while (total < maxBytes) {
                int n = is.read(buf, total, maxBytes - total);
                if (n <= 0) break;
                total += n;
            }
            if (total == maxBytes) return buf;
            byte[] trimmed = new byte[total];
            System.arraycopy(buf, 0, trimmed, 0, total);
            return trimmed;
        } catch (Throwable ignored) {
            return null;
        } finally {
            if (is != null) try { is.close(); } catch (Throwable ignored) {}
        }
    }

    private static GainInfo parseId3ReplayGain(byte[] data) {
        if (data.length < 10 || data[0] != 'I' || data[1] != 'D' || data[2] != '3') return null;
        int ver = data[3] & 0xFF;
        int tagSize = ((data[6] & 0x7F) << 21) | ((data[7] & 0x7F) << 14)
                | ((data[8] & 0x7F) << 7) | (data[9] & 0x7F);
        int end = Math.min(data.length, 10 + tagSize);
        int pos = 10;

        Float trackGain = null;
        Float albumGain = null;
        float peak = 1.0f;

        while (pos + 10 <= end) {
            String frameId = new String(data, pos, 4, StandardCharsets.ISO_8859_1);
            if (frameId.charAt(0) == 0) break;
            int fSize;
            if (ver == 4) {
                fSize = ((data[pos + 4] & 0x7F) << 21) | ((data[pos + 5] & 0x7F) << 14)
                        | ((data[pos + 6] & 0x7F) << 7) | (data[pos + 7] & 0x7F);
            } else {
                fSize = ((data[pos + 4] & 0xFF) << 24) | ((data[pos + 5] & 0xFF) << 16)
                        | ((data[pos + 6] & 0xFF) << 8) | (data[pos + 7] & 0xFF);
            }
            pos += 10;
            if (fSize <= 0 || pos + fSize > end) break;

            if ("TXXX".equals(frameId) && fSize > 2) {
                int enc = data[pos] & 0xFF;
                String text = decodeId3String(data, pos + 1, fSize - 1, enc);
                String[] parts = text.split("\0", 2);
                if (parts.length == 2) {
                    String k = parts[0].trim().toUpperCase(Locale.ROOT);
                    String v = parts[1].trim();
                    if (k.equals("REPLAYGAIN_TRACK_GAIN")) {
                        Float parsed = parseDbString(v);
                        if (parsed != null) trackGain = parsed;
                    } else if (k.equals("REPLAYGAIN_ALBUM_GAIN")) {
                        Float parsed = parseDbString(v);
                        if (parsed != null) albumGain = parsed;
                    } else if (k.equals("REPLAYGAIN_TRACK_PEAK")) {
                        Float parsed = parseFloatSafe(v);
                        if (parsed != null && parsed > 0f) peak = parsed;
                    }
                }
            }
            pos += fSize;
        }
        if (trackGain == null && albumGain == null) return null;
        float tg = trackGain != null ? trackGain : albumGain;
        float ag = albumGain != null ? albumGain : tg;
        return new GainInfo(tg, ag, peak, "tag");
    }

    private static String decodeId3String(byte[] data, int off, int len, int enc) {
        try {
            if (enc == 1 || enc == 2) {
                return new String(data, off, len, enc == 1 ? StandardCharsets.UTF_16 : StandardCharsets.UTF_16BE);
            } else if (enc == 3) {
                return new String(data, off, len, StandardCharsets.UTF_8);
            }
            return new String(data, off, len, StandardCharsets.ISO_8859_1);
        } catch (Throwable t) {
            return "";
        }
    }

    private static GainInfo scanAsciiReplayGain(byte[] data, boolean checkR128) {
        String s = new String(data, StandardCharsets.ISO_8859_1);
        String upper = s.toUpperCase(Locale.ROOT);

        Float tg = findKeyDb(upper, s, "REPLAYGAIN_TRACK_GAIN=");
        Float ag = findKeyDb(upper, s, "REPLAYGAIN_ALBUM_GAIN=");
        if (checkR128 && tg == null) {
            Float r128 = findKeyFloat(upper, s, "R128_TRACK_GAIN=");
            if (r128 != null) tg = r128 / 256.0f; // formato Q7.8 de Opus
        }
        if (checkR128 && ag == null) {
            Float r128a = findKeyFloat(upper, s, "R128_ALBUM_GAIN=");
            if (r128a != null) ag = r128a / 256.0f;
        }
        if (tg == null && ag == null) return null;
        float track = tg != null ? tg : ag;
        float album = ag != null ? ag : track;
        Float pk = findKeyFloat(upper, s, "REPLAYGAIN_TRACK_PEAK=");
        return new GainInfo(track, album, pk != null && pk > 0f ? pk : 1.0f, "tag");
    }

    private static Float findKeyDb(String upper, String raw, String keyEq) {
        int idx = upper.indexOf(keyEq);
        if (idx < 0) return null;
        int start = idx + keyEq.length();
        int end = Math.min(raw.length(), start + 24);
        String sub = raw.substring(start, end);
        return parseDbString(sub);
    }

    private static Float findKeyFloat(String upper, String raw, String keyEq) {
        int idx = upper.indexOf(keyEq);
        if (idx < 0) return null;
        int start = idx + keyEq.length();
        int end = Math.min(raw.length(), start + 20);
        return parseFloatSafe(raw.substring(start, end));
    }

    private static Float parseDbString(String s) {
        if (s == null) return null;
        StringBuilder num = new StringBuilder();
        boolean started = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if ((c >= '0' && c <= '9') || c == '.' || (!started && (c == '-' || c == '+'))) {
                num.append(c);
                started = true;
            } else if (started) {
                break;
            }
        }
        if (num.length() == 0) return null;
        try {
            return Float.parseFloat(num.toString());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Float parseFloatSafe(String s) {
        return parseDbString(s);
    }

    /**
     * Analiza el volumen real (RMS dBFS) de una canción tomando muestras distribuidas
     * a lo largo del archivo (rápido, sin reproducirla en voz alta).
     */
    public static GainInfo analyzeTrackLoudness(Context ctx, Song song) {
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
            ex.selectTrack(audioIdx);

            codec = MediaCodec.createDecoderByType(mime);
            codec.configure(fmt, null, null, 0);
            codec.start();

            double sumSq = 0.0;
            long sampleCount = 0;
            int maxAbs = 0;

            int windows = durUs > 15_000_000L ? 5 : 1;
            long windowLenUs = 2_000_000L; // 2 segundos por ventana (~10 s de muestra total)

            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            for (int w = 0; w < windows; w++) {
                long seekUs = windows == 1 ? 0L : (long) (durUs * (0.12 + 0.72 * (w / (double) Math.max(1, windows - 1))));
                ex.seekTo(seekUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC);
                codec.flush();

                long endWindowUs = seekUs + windowLenUs;
                boolean inputDone = false;
                int iter = 0;
                while (iter < 120) {
                    iter++;
                    if (!inputDone) {
                        int inIdx = codec.dequeueInputBuffer(5000);
                        if (inIdx >= 0) {
                            ByteBuffer inBuf = codec.getInputBuffer(inIdx);
                            if (inBuf != null) {
                                int n = ex.readSampleData(inBuf, 0);
                                long ts = ex.getSampleTime();
                                if (n < 0 || ts > endWindowUs) {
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
                            outBuf.position(info.offset);
                            outBuf.limit(info.offset + info.size);
                            outBuf.order(ByteOrder.LITTLE_ENDIAN);
                            while (outBuf.remaining() >= 2) {
                                short s = outBuf.getShort();
                                int a = Math.abs((int) s);
                                if (a > maxAbs) maxAbs = a;
                                double norm = s / 32768.0;
                                sumSq += norm * norm;
                                sampleCount++;
                            }
                        }
                        codec.releaseOutputBuffer(outIdx, false);
                        if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break;
                    } else if (inputDone && outIdx == MediaCodec.INFO_TRY_AGAIN_LATER) {
                        break;
                    }
                }
            }

            if (sampleCount < 1000 || sumSq <= 0.0) return null;
            double rms = Math.sqrt(sumSq / sampleCount);
            if (rms < 1e-6) return null;
            double rmsDb = 20.0 * Math.log10(rms);
            float gainDb = clampDb((float) (TARGET_RMS_DBFS - rmsDb));
            float peak = maxAbs / 32768.0f;
            // Evita clipping fuerte si la pista ya tiene picos altos
            if (gainDb > 0f && peak > 0.05f) {
                float maxSafeDb = (float) (20.0 * Math.log10(0.98 / peak));
                gainDb = Math.min(gainDb, Math.max(-6f, maxSafeDb));
            }
            return new GainInfo(gainDb, gainDb, peak, "analyzed");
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
}
