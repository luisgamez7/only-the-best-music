package com.otbm.music;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Utilidades puras para el Bloc de Notas de Letras (v4.6).
 */
public final class LyricsNoteHelper {

    private static final Pattern LRC_TAG_PAT = Pattern.compile("\\[\\d{1,3}:\\d{2}(?:[.,:]\\d{1,3})?\\]");

    private LyricsNoteHelper() {}

    public static int countNonEmptyLines(String body) {
        if (body == null || body.isEmpty()) return 0;
        int count = 0;
        for (String line : body.replace("\r\n", "\n").replace('\r', '\n').split("\n")) {
            if (!line.trim().isEmpty()) count++;
        }
        return count;
    }

    public static boolean hasLrcTimestamps(String body) {
        if (body == null || body.isEmpty()) return false;
        return LRC_TAG_PAT.matcher(body).find();
    }

    public static List<String> extractCleanLinesForSync(String body) {
        List<String> out = new ArrayList<>();
        if (body == null || body.isEmpty()) return out;
        for (String raw : body.replace("\r\n", "\n").replace('\r', '\n').split("\n")) {
            String stripped = LRC_TAG_PAT.matcher(raw).replaceAll("").trim();
            if (!stripped.isEmpty()) out.add(stripped);
        }
        return out;
    }

    public static String stripTimestampsOnly(String body) {
        if (body == null || body.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        String[] lines = body.replace("\r\n", "\n").replace('\r', '\n').split("\n");
        for (int i = 0; i < lines.length; i++) {
            String stripped = LRC_TAG_PAT.matcher(lines[i]).replaceAll("").trim();
            sb.append(LyricsVoiceHelper.stripVoiceTag(stripped));
            if (i < lines.length - 1) sb.append('\n');
        }
        return sb.toString();
    }

    public static String extractPreviewLine(String body) {
        if (body == null || body.isEmpty()) return "Nota vacía";
        for (String raw : body.replace("\r\n", "\n").replace('\r', '\n').split("\n")) {
            String stripped = LyricsVoiceHelper.stripVoiceTag(LRC_TAG_PAT.matcher(raw).replaceAll("").trim());
            if (!stripped.isEmpty()) {
                return stripped.length() > 54 ? stripped.substring(0, 51) + "…" : stripped;
            }
        }
        return "Nota vacía";
    }

    public static String sanitizeFilename(String title) {
        String s = (title == null ? "nota_letra" : title.trim())
                .replaceAll("[\\\\/:*?\"<>|]", "_")
                .replaceAll("\\s+", " ");
        if (s.length() > 50) s = s.substring(0, 50).trim();
        return s.isEmpty() ? "nota_letra" : s;
    }
}
