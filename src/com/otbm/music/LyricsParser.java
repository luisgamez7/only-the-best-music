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
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Lector y serializador de letras sincronizadas (.lrc externas, Enhanced LRC karaoke
 * palabra por palabra, e incrustadas en MP3 ID3v2 USLT/SYLT).
 * 100% local, sin librerías externas.
 */
public class LyricsParser {

    public static class WordTiming {
        public final long timeMs;
        public final String text;
        public final int startChar;
        public final int endChar;

        public WordTiming(long timeMs, String text, int startChar, int endChar) {
            this.timeMs = timeMs;
            this.text = text;
            this.startChar = startChar;
            this.endChar = endChar;
        }
    }

    public static class Line {
        public final long timeMs; // -1 si la letra no tiene marcas de tiempo
        public final String text;
        public final List<WordTiming> words; // null si no trae tiempos por palabra

        public Line(long timeMs, String text) {
            this(timeMs, text, null);
        }

        public Line(long timeMs, String text, List<WordTiming> words) {
            this.timeMs = timeMs;
            this.text = text != null ? text : "";
            this.words = (words != null && !words.isEmpty()) ? words : null;
        }
    }

    public static class Result {
        public final List<Line> lines;
        public final boolean synced;
        public final String source;
        public final boolean hasWordTimings;

        public Result(List<Line> lines, boolean synced, String source) {
            this.lines = lines;
            this.synced = synced;
            this.source = source;
            boolean hw = false;
            if (lines != null) {
                for (Line l : lines) {
                    if (l.words != null && !l.words.isEmpty()) {
                        hw = true;
                        break;
                    }
                }
            }
            this.hasWordTimings = hw;
        }
    }

    private static final Pattern LRC_TIME_PAT = Pattern.compile("\\[(\\d{1,3}):(\\d{2})(?:[.,:](\\d{1,3}))?\\]");
    private static final Pattern WORD_TIME_PAT = Pattern.compile("<(\\d{1,3}):(\\d{2})(?:[.,:](\\d{1,3}))?>");
    private static final Pattern LRC_OFFSET_PAT = Pattern.compile("\\[offset:([+-]?\\d+)\\]", Pattern.CASE_INSENSITIVE);

    public static Result loadForSong(Song song) {
        if (song == null || song.path == null || song.path.isEmpty()) return null;
        // 1) Busca archivo .lrc con el mismo nombre en la misma carpeta
        Result external = loadExternalSidecarOnly(song);
        if (external != null && !external.lines.isEmpty()) return external;
        // 2) Busca letras incrustadas dentro de MP3 (ID3v2 SYLT o USLT)
        return loadEmbeddedOnly(song);
    }

    public static Result loadExternalSidecarOnly(Song song) {
        if (song == null || song.path == null || song.path.isEmpty()) return null;
        File audioFile = new File(song.path);
        File lrcFile = findMatchingLrc(audioFile);
        if (lrcFile != null && lrcFile.exists() && lrcFile.canRead()) {
            try (FileInputStream fis = new FileInputStream(lrcFile)) {
                String text = readUtf8WithFallback(fis);
                Result r = parseLrcText(text, "Manual (.lrc en carpeta)");
                if (r != null && !r.lines.isEmpty()) return r;
            } catch (Exception ignored) {}
        }
        return null;
    }

    public static Result loadEmbeddedOnly(Song song) {
        if (song == null || song.path == null || song.path.isEmpty()) return null;
        File audioFile = new File(song.path);
        if (audioFile.exists() && audioFile.canRead() && song.path.toLowerCase(Locale.ROOT).endsWith(".mp3")) {
            return extractMp3Id3Lyrics(audioFile);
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

    public static String toLrcText(Result result, long bakeOffsetMs) {
        if (result == null || result.lines == null || result.lines.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (Line l : result.lines) {
            if (result.synced && l.timeMs >= 0) {
                long t = Math.max(0L, l.timeMs - bakeOffsetMs);
                sb.append('[').append(formatLrcTime(t)).append(']');
                if (l.words != null && !l.words.isEmpty()) {
                    for (WordTiming w : l.words) {
                        long wt = Math.max(0L, w.timeMs - bakeOffsetMs);
                        sb.append('<').append(formatLrcTime(wt)).append('>').append(w.text);
                    }
                    sb.append('\n');
                } else {
                    sb.append(l.text).append('\n');
                }
            } else {
                sb.append(l.text).append('\n');
            }
        }
        return sb.toString();
    }

    public static String formatLrcTime(long ms) {
        long safe = Math.max(0L, ms);
        long min = safe / 60000L;
        long sec = (safe % 60000L) / 1000L;
        long cs = (safe % 1000L) / 10L;
        return String.format(Locale.US, "%02d:%02d.%02d", min, sec, cs);
    }

    public static long parseTimeStringMs(String raw) {
        if (raw == null) return -1L;
        String s = raw.trim().replace("[", "").replace("]", "");
        Matcher m = Pattern.compile("^(\\d{1,3}):(\\d{2})(?:[.,:](\\d{1,3}))?$").matcher(s);
        if (!m.matches()) return -1L;
        long min = Long.parseLong(m.group(1));
        long sec = Long.parseLong(m.group(2));
        String frac = m.group(3);
        long ms = 0;
        if (frac != null) {
            if (frac.length() == 1) ms = Long.parseLong(frac) * 100L;
            else if (frac.length() == 2) ms = Long.parseLong(frac) * 10L;
            else ms = Long.parseLong(frac.substring(0, 3));
        }
        return Math.max(0L, min * 60000L + sec * 1000L + ms);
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
        File[] list = parent.listFiles();
        if (list != null) {
            String target = (base + ".lrc").toLowerCase(Locale.ROOT);
            for (File f : list) {
                if (f.isFile() && f.getName().toLowerCase(Locale.ROOT).equals(target)) return f;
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
                long ms = parseFracMs(m.group(1), m.group(2), m.group(3));
                times.add(Math.max(0L, ms + offsetMs));
                lastEnd = m.end();
            }
            if (!times.isEmpty()) {
                String rawTxt = line.substring(lastEnd).trim();
                List<WordTiming> words = null;
                String displayTxt = rawTxt;
                if (rawTxt.contains("<") && rawTxt.contains(">")) {
                    ParsedEnhanced eh = parseEnhancedWords(rawTxt, offsetMs);
                    if (eh != null) {
                        displayTxt = eh.plainText;
                        words = eh.words;
                    }
                }
                if (displayTxt.isEmpty()) displayTxt = "♪";
                for (long t : times) {
                    syncedLines.add(new Line(t, displayTxt, words));
                }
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

    private static class ParsedEnhanced {
        final String plainText;
        final List<WordTiming> words;
        ParsedEnhanced(String plainText, List<WordTiming> words) {
            this.plainText = plainText;
            this.words = words;
        }
    }

    private static ParsedEnhanced parseEnhancedWords(String rawTxt, long offsetMs) {
        Matcher wm = WORD_TIME_PAT.matcher(rawTxt);
        List<int[]> tagRanges = new ArrayList<>();
        List<Long> tagTimes = new ArrayList<>();
        while (wm.find()) {
            long ms = parseFracMs(wm.group(1), wm.group(2), wm.group(3));
            tagRanges.add(new int[]{wm.start(), wm.end()});
            tagTimes.add(Math.max(0L, ms + offsetMs));
        }
        if (tagRanges.isEmpty()) return null;

        StringBuilder plain = new StringBuilder();
        List<WordTiming> words = new ArrayList<>();
        // Texto antes del primer tag
        if (tagRanges.get(0)[0] > 0) {
            plain.append(rawTxt.substring(0, tagRanges.get(0)[0]));
        }
        for (int i = 0; i < tagRanges.size(); i++) {
            int segStart = tagRanges.get(i)[1];
            int segEnd = (i + 1 < tagRanges.size()) ? tagRanges.get(i + 1)[0] : rawTxt.length();
            String seg = rawTxt.substring(segStart, segEnd);
            if (seg.isEmpty()) continue;
            int charStart = plain.length();
            plain.append(seg);
            int charEnd = plain.length();
            words.add(new WordTiming(tagTimes.get(i), seg, charStart, charEnd));
        }
        if (words.isEmpty()) return null;
        return new ParsedEnhanced(plain.toString().trim(), words);
    }

    private static long parseFracMs(String minS, String secS, String frac) {
        long min = Long.parseLong(minS);
        long sec = Long.parseLong(secS);
        long ms = 0;
        if (frac != null) {
            if (frac.length() == 1) ms = Long.parseLong(frac) * 100L;
            else if (frac.length() == 2) ms = Long.parseLong(frac) * 10L;
            else ms = Long.parseLong(frac.substring(0, 3));
        }
        return min * 60000L + sec * 1000L + ms;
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
                return new Result(syltLines, true, "Incrustada (MP3 SYLT)");
            }
            if (usltText != null && !usltText.trim().isEmpty()) {
                return parseLrcText(usltText, "Incrustada (MP3 USLT)");
            }
        } catch (Exception ignored) {}
        return null;
    }

    private static String parseUsltFrame(byte[] d, int off, int len) {
        if (len < 5) return null;
        int enc = d[off] & 0xFF;
        Charset cs = charsetForEncoding(enc);
        int i = off + 4;
        int end = off + len;
        i = skipNullTerminated(d, i, end, enc);
        if (i >= end) return null;
        return new String(d, i, end - i, cs).trim();
    }

    private static List<Line> parseSyltFrame(byte[] d, int off, int len) {
        if (len < 7) return null;
        int enc = d[off] & 0xFF;
        Charset cs = charsetForEncoding(enc);
        int format = d[off + 4] & 0xFF;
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
