package com.otbm.music;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Lector de letras sincronizadas (.lrc externas e incrustadas en MP3 ID3v2 USLT/SYLT).
 * 100% local, sin librerías externas.
 */
public class LyricsParser {

    public static class Line {
        public final long timeMs; // -1 si la letra no tiene marcas de tiempo
        public final String text;
        public Line(long timeMs, String text) {
            this.timeMs = timeMs;
            this.text = text;
        }
    }

    public static class Result {
        public final List<Line> lines;
        public final boolean synced;
        public final String source;
        public Result(List<Line> lines, boolean synced, String source) {
            this.lines = lines;
            this.synced = synced;
            this.source = source;
        }
    }

    private static final Pattern LRC_TIME_PAT = Pattern.compile("\\[(\\d{1,3}):(\\d{2})(?:[.,:](\\d{1,3}))?\\]");
    private static final Pattern LRC_OFFSET_PAT = Pattern.compile("\\[offset:([+-]?\\d+)\\]", Pattern.CASE_INSENSITIVE);

    public static Result loadForSong(Song song) {
        if (song == null || song.path == null || song.path.isEmpty()) return null;
        File audioFile = new File(song.path);
        // 1) Busca archivo .lrc con el mismo nombre en la misma carpeta
        File lrcFile = findMatchingLrc(audioFile);
        if (lrcFile != null && lrcFile.exists() && lrcFile.canRead()) {
            try (FileInputStream fis = new FileInputStream(lrcFile)) {
                String text = readUtf8WithFallback(fis);
                Result r = parseLrcText(text, "Archivo .lrc");
                if (r != null && !r.lines.isEmpty()) return r;
            } catch (Exception ignored) {}
        }
        // 2) Busca letras incrustadas dentro de MP3 (ID3v2 SYLT o USLT)
        if (audioFile.exists() && audioFile.canRead() && song.path.toLowerCase().endsWith(".mp3")) {
            Result embedded = extractMp3Id3Lyrics(audioFile);
            if (embedded != null && !embedded.lines.isEmpty()) return embedded;
        }
        return null;
    }

    public static Result parseFromStream(InputStream is, String sourceLabel) {
        if (is == null) return null;
        try {
            String text = readUtf8WithFallback(is);
            return parseLrcText(text, sourceLabel);
        } catch (Exception e) {
            return null;
        }
    }

    private static File findMatchingLrc(File audioFile) {
        File parent = audioFile.getParentFile();
        if (parent == null || !parent.exists()) return null;
        String name = audioFile.getName();
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        File exact = new File(parent, base + ".lrc");
        if (exact.exists()) return exact;
        File upper = new File(parent, base + ".LRC");
        if (upper.exists()) return upper;
        // Búsqueda insensible a mayúsculas en esa carpeta
        File[] list = parent.listFiles();
        if (list != null) {
            String target = (base + ".lrc").toLowerCase();
            for (File f : list) {
                if (f.isFile() && f.getName().toLowerCase().equals(target)) return f;
            }
        }
        return null;
    }

    public static Result parseLrcText(String raw, String source) {
        if (raw == null) return null;
        String clean = raw.replace("\uFEFF", "").replace("\r\n", "\n").replace("\r", "\n");
        String[] rows = clean.split("\n");
        long offsetMs = 0;
        List<Line> syncedLines = new ArrayList<>();
        List<Line> plainLines = new ArrayList<>();

        for (String row : rows) {
            String line = row.trim();
            if (line.isEmpty()) continue;
            Matcher offM = LRC_OFFSET_PAT.matcher(line);
            if (offM.find()) {
                try { offsetMs = Long.parseLong(offM.group(1)); } catch (Exception ignored) {}
                continue;
            }
            Matcher m = LRC_TIME_PAT.matcher(line);
            List<Long> times = new ArrayList<>();
            int lastEnd = 0;
            while (m.find()) {
                long min = Long.parseLong(m.group(1));
                long sec = Long.parseLong(m.group(2));
                String frac = m.group(3);
                long ms = 0;
                if (frac != null) {
                    if (frac.length() == 1) ms = Long.parseLong(frac) * 100L;
                    else if (frac.length() == 2) ms = Long.parseLong(frac) * 10L;
                    else ms = Long.parseLong(frac.substring(0, 3));
                }
                times.add(Math.max(0L, min * 60000L + sec * 1000L + ms + offsetMs));
                lastEnd = m.end();
            }
            if (!times.isEmpty()) {
                String txt = line.substring(lastEnd).trim();
                if (txt.isEmpty()) txt = "♪";
                for (long t : times) syncedLines.add(new Line(t, txt));
            } else if (!line.startsWith("[") || !line.endsWith("]")) {
                plainLines.add(new Line(-1L, line));
            }
        }

        if (!syncedLines.isEmpty()) {
            Collections.sort(syncedLines, new Comparator<Line>() {
                @Override
                public int compare(Line a, Line b) {
                    return Long.compare(a.timeMs, b.timeMs);
                }
            });
            return new Result(syncedLines, true, source);
        }
        if (!plainLines.isEmpty()) {
            return new Result(plainLines, false, source);
        }
        return null;
    }

    public static int findActiveLineIndex(List<Line> lines, long posMs) {
        if (lines == null || lines.isEmpty()) return -1;
        int active = -1;
        for (int i = 0; i < lines.size(); i++) {
            Line l = lines.get(i);
            if (l.timeMs < 0) return -1;
            if (l.timeMs <= posMs) active = i;
            else break;
        }
        return active;
    }

    // ---- Parser puro Java de ID3v2 (SYLT y USLT) ----
    private static Result extractMp3Id3Lyrics(File file) {
        try (FileInputStream fis = new FileInputStream(file)) {
            byte[] header = new byte[10];
            if (fis.read(header) != 10) return null;
            if (header[0] != 'I' || header[1] != 'D' || header[2] != '3') return null;
            int version = header[3] & 0xFF;
            if (version < 3 || version > 4) return null;
            int flags = header[5] & 0xFF;
            int tagSize = readSynchSafe(header, 6);
            if (tagSize <= 0 || tagSize > 8 * 1024 * 1024) return null;

            byte[] data = new byte[tagSize];
            int total = 0;
            while (total < tagSize) {
                int r = fis.read(data, total, tagSize - total);
                if (r <= 0) break;
                total += r;
            }
            int pos = 0;
            if ((flags & 0x40) != 0 && total > 4) {
                int extSize = (version == 4) ? readSynchSafe(data, 0) : readInt32(data, 0);
                pos = extSize + (version == 4 ? 0 : 4);
            }

            List<Line> syltLines = null;
            String usltText = null;
            while (pos + 10 <= total) {
                if (data[pos] == 0) break;
                String frameId = new String(data, pos, 4, StandardCharsets.ISO_8859_1);
                int frameSize = (version == 4) ? readSynchSafe(data, pos + 4) : readInt32(data, pos + 4);
                pos += 10;
                if (frameSize <= 0 || pos + frameSize > total) break;

                if ("SYLT".equals(frameId)) {
                    List<Line> parsed = parseSyltFrame(data, pos, frameSize);
                    if (parsed != null && !parsed.isEmpty()) syltLines = parsed;
                } else if ("USLT".equals(frameId) && usltText == null) {
                    usltText = parseUsltFrame(data, pos, frameSize);
                }
                pos += frameSize;
            }
            if (syltLines != null && !syltLines.isEmpty()) {
                return new Result(syltLines, true, "Incrustada (ID3 SYLT)");
            }
            if (usltText != null && !usltText.trim().isEmpty()) {
                return parseLrcText(usltText, "Incrustada (ID3 USLT)");
            }
        } catch (Exception ignored) {}
        return null;
    }

    private static String parseUsltFrame(byte[] d, int off, int len) {
        if (len < 5) return null;
        int enc = d[off] & 0xFF;
        Charset cs = charsetForEncoding(enc);
        int i = off + 4; // skip encoding + 3-byte language
        int end = off + len;
        i = skipNullTerminated(d, i, end, enc);
        if (i >= end) return null;
        return new String(d, i, end - i, cs).trim();
    }

    private static List<Line> parseSyltFrame(byte[] d, int off, int len) {
        if (len < 7) return null;
        int enc = d[off] & 0xFF;
        Charset cs = charsetForEncoding(enc);
        int format = d[off + 4] & 0xFF; // 2 = milliseconds
        int i = off + 6;
        int end = off + len;
        i = skipNullTerminated(d, i, end, enc);
        List<Line> res = new ArrayList<>();
        boolean twoByte = (enc == 1 || enc == 2);
        while (i < end) {
            int start = i;
            if (twoByte) {
                while (i + 1 < end && !(d[i] == 0 && d[i + 1] == 0)) i += 2;
            } else {
                while (i < end && d[i] != 0) i++;
            }
            int txtLen = i - start;
            i += twoByte ? 2 : 1;
            if (i + 4 > end) break;
            long ts = ((long) (d[i] & 0xFF) << 24) | ((long) (d[i + 1] & 0xFF) << 16)
                    | ((long) (d[i + 2] & 0xFF) << 8) | (d[i + 3] & 0xFF);
            i += 4;
            if (format == 2 && txtLen > 0) {
                String txt = new String(d, start, txtLen, cs).trim();
                if (!txt.isEmpty()) res.add(new Line(ts, txt));
            }
        }
        return res;
    }

    private static Charset charsetForEncoding(int enc) {
        switch (enc) {
            case 1: return StandardCharsets.UTF_16;
            case 2: return StandardCharsets.UTF_16BE;
            case 3: return StandardCharsets.UTF_8;
            default: return StandardCharsets.ISO_8859_1;
        }
    }

    private static int skipNullTerminated(byte[] d, int i, int end, int enc) {
        if (enc == 1 || enc == 2) {
            while (i + 1 < end) {
                if (d[i] == 0 && d[i + 1] == 0) return i + 2;
                i += 2;
            }
            return end;
        } else {
            while (i < end) {
                if (d[i] == 0) return i + 1;
                i++;
            }
            return end;
        }
    }

    private static int readSynchSafe(byte[] b, int off) {
        return ((b[off] & 0x7F) << 21) | ((b[off + 1] & 0x7F) << 14)
                | ((b[off + 2] & 0x7F) << 7) | (b[off + 3] & 0x7F);
    }

    private static int readInt32(byte[] b, int off) {
        return ((b[off] & 0xFF) << 24) | ((b[off + 1] & 0xFF) << 16)
                | ((b[off + 2] & 0xFF) << 8) | (b[off + 3] & 0xFF);
    }

    private static String readUtf8WithFallback(InputStream is) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = is.read(buf)) > 0) {
            bos.write(buf, 0, n);
            if (bos.size() > 2 * 1024 * 1024) break;
        }
        byte[] raw = bos.toByteArray();
        String utf8 = new String(raw, StandardCharsets.UTF_8);
        if (utf8.contains("\uFFFD")) {
            return new String(raw, StandardCharsets.ISO_8859_1);
        }
        return utf8;
    }
}
