package com.otbm.music;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Lector de subtítulos externos (.srt, .ass, .ssa) en Java puro.
 */
public class SubtitleParser {

    public static class Cue {
        public final long startMs;
        public final long endMs;
        public final String text;
        public Cue(long startMs, long endMs, String text) {
            this.startMs = startMs;
            this.endMs = endMs;
            this.text = text;
        }
    }

    private static final Pattern SRT_RANGE = Pattern.compile(
            "(\\d{2}):(\\d{2}):(\\d{2})[,.](\\d{3})\\s*-->\\s*(\\d{2}):(\\d{2}):(\\d{2})[,.](\\d{3})");
    private static final Pattern ASS_TIME = Pattern.compile("(\\d+):(\\d{2}):(\\d{2})[.,](\\d{1,3})");

    public static List<Cue> findAndLoadForMedia(String mediaPath) {
        if (mediaPath == null || mediaPath.isEmpty()) return null;
        File f = new File(mediaPath);
        File parent = f.getParentFile();
        if (parent == null || !parent.exists()) return null;
        String name = f.getName();
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        String[] exts = {".srt", ".ass", ".ssa"};
        File[] files = parent.listFiles();
        if (files == null) return null;
        for (String ext : exts) {
            String target = (base + ext).toLowerCase();
            for (File c : files) {
                if (c.isFile() && c.getName().toLowerCase().equals(target)) {
                    try (FileInputStream fis = new FileInputStream(c)) {
                        List<Cue> res = parseStream(fis, c.getName());
                        if (!res.isEmpty()) return res;
                    } catch (Exception ignored) {}
                }
            }
        }
        return null;
    }

    public static List<Cue> parseStream(InputStream is, String fileName) {
        if (is == null) return new ArrayList<>();
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = is.read(buf)) > 0) {
                bos.write(buf, 0, n);
                if (bos.size() > 4 * 1024 * 1024) break;
            }
            byte[] raw = bos.toByteArray();
            String text = new String(raw, StandardCharsets.UTF_8);
            if (text.contains("\uFFFD")) text = new String(raw, StandardCharsets.ISO_8859_1);
            String lower = fileName != null ? fileName.toLowerCase() : "";
            if (lower.endsWith(".ass") || lower.endsWith(".ssa") || text.contains("[Events]")) {
                return parseAss(text);
            }
            return parseSrt(text);
        } catch (Exception e) {
            return new ArrayList<>();
        }
    }

    public static List<Cue> parseSrt(String raw) {
        List<Cue> cues = new ArrayList<>();
        if (raw == null) return cues;
        String clean = raw.replace("\uFEFF", "").replace("\r\n", "\n").replace("\r", "\n");
        String[] blocks = clean.split("\n\\s*\n");
        for (String block : blocks) {
            String[] lines = block.trim().split("\n");
            if (lines.length < 2) continue;
            int timeIdx = -1;
            Matcher m = null;
            for (int i = 0; i < Math.min(2, lines.length); i++) {
                Matcher cand = SRT_RANGE.matcher(lines[i]);
                if (cand.find()) {
                    timeIdx = i;
                    m = cand;
                    break;
                }
            }
            if (timeIdx < 0 || m == null) continue;
            long start = toMs(m.group(1), m.group(2), m.group(3), m.group(4));
            long end = toMs(m.group(5), m.group(6), m.group(7), m.group(8));
            StringBuilder sb = new StringBuilder();
            for (int i = timeIdx + 1; i < lines.length; i++) {
                if (sb.length() > 0) sb.append('\n');
                sb.append(lines[i].replaceAll("<[^>]+>", "").trim());
            }
            String txt = sb.toString().trim();
            if (!txt.isEmpty()) cues.add(new Cue(start, end, txt));
        }
        sortCues(cues);
        return cues;
    }

    public static List<Cue> parseAss(String raw) {
        List<Cue> cues = new ArrayList<>();
        if (raw == null) return cues;
        String clean = raw.replace("\uFEFF", "").replace("\r\n", "\n").replace("\r", "\n");
        for (String row : clean.split("\n")) {
            String line = row.trim();
            if (!line.startsWith("Dialogue:")) continue;
            String rest = line.substring("Dialogue:".length()).trim();
            String[] parts = rest.split(",", 10);
            if (parts.length < 10) continue;
            long start = parseAssTime(parts[1].trim());
            long end = parseAssTime(parts[2].trim());
            String txt = parts[9]
                    .replaceAll("\\{[^}]*\\}", "")
                    .replace("\\N", "\n")
                    .replace("\\n", "\n")
                    .replace("\\h", " ")
                    .trim();
            if (start >= 0 && end >= start && !txt.isEmpty()) {
                cues.add(new Cue(start, end, txt));
            }
        }
        sortCues(cues);
        return cues;
    }

    public static String getTextAt(List<Cue> cues, long posMs) {
        if (cues == null || cues.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (Cue c : cues) {
            if (posMs >= c.startMs && posMs <= c.endMs) {
                if (sb.length() > 0) sb.append('\n');
                sb.append(c.text);
            } else if (c.startMs > posMs) {
                break;
            }
        }
        return sb.toString();
    }

    private static void sortCues(List<Cue> cues) {
        Collections.sort(cues, new Comparator<Cue>() {
            @Override
            public int compare(Cue a, Cue b) {
                return Long.compare(a.startMs, b.startMs);
            }
        });
    }

    private static long parseAssTime(String t) {
        Matcher m = ASS_TIME.matcher(t);
        if (!m.find()) return -1;
        String frac = m.group(4);
        long ms = frac.length() == 2 ? Long.parseLong(frac) * 10L
                : (frac.length() == 1 ? Long.parseLong(frac) * 100L : Long.parseLong(frac.substring(0, 3)));
        return Long.parseLong(m.group(1)) * 3600000L
                + Long.parseLong(m.group(2)) * 60000L
                + Long.parseLong(m.group(3)) * 1000L + ms;
    }

    private static long toMs(String h, String m, String s, String ms) {
        return Long.parseLong(h) * 3600000L + Long.parseLong(m) * 60000L
                + Long.parseLong(s) * 1000L + Long.parseLong(ms);
    }
}
