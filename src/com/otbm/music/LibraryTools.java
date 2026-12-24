package com.otbm.music;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Herramientas inteligentes de organización de la biblioteca (v2.10):
 * 1. Detector de canciones duplicadas (nombre parecido / duración similar / tamaño).
 * 2. Limpiador automático de nombres «basura» de descargas (con vista previa antes/después).
 * 3. Escáner de salud (archivos vacíos, rotos, muy cortos <5s, o baja calidad <96 kbps).
 * 4. Planificador de auto-organización en carpetas por Artista o Álbum.
 */
public class LibraryTools {

    public static class DuplicateGroup {
        public final String reason;
        public final List<Song> songs;
        public final Song bestToKeep;
        public DuplicateGroup(String reason, List<Song> songs, Song bestToKeep) {
            this.reason = reason;
            this.songs = songs;
            this.bestToKeep = bestToKeep;
        }
    }

    public static class RenameSuggestion {
        public final Song song;
        public final String oldTitle;
        public final String newTitle;
        public boolean selected = true;
        public RenameSuggestion(Song song, String oldTitle, String newTitle) {
            this.song = song;
            this.oldTitle = oldTitle;
            this.newTitle = newTitle;
        }
    }

    public static class HealthIssue {
        public final Song song;
        public final String category; // "vacío", "no existe", "muy corto", "baja calidad"
        public final String detail;
        public HealthIssue(Song song, String category, String detail) {
            this.song = song;
            this.category = category;
            this.detail = detail;
        }
    }

    public static class MovePlanItem {
        public final Song song;
        public final String destRelPath;
        public MovePlanItem(Song song, String destRelPath) {
            this.song = song;
            this.destRelPath = destRelPath;
        }
    }

    // ---- #1: Detector de duplicados ----
    public static List<DuplicateGroup> findDuplicates(List<Song> songs) {
        List<DuplicateGroup> groups = new ArrayList<>();
        if (songs == null || songs.size() < 2) return groups;

        Map<String, List<Song>> byNorm = new HashMap<>();
        for (Song s : songs) {
            String key = normalizeTitleForMatch(s.originalTitle);
            if (key.length() < 4) continue;
            List<Song> bucket = byNorm.get(key);
            if (bucket == null) {
                bucket = new ArrayList<>();
                byNorm.put(key, bucket);
            }
            bucket.add(s);
        }

        for (Map.Entry<String, List<Song>> e : byNorm.entrySet()) {
            List<Song> b = e.getValue();
            if (b.size() >= 2) {
                Song best = pickBestQuality(b);
                groups.add(new DuplicateGroup("Nombre idéntico/parecido", b, best));
            }
        }

        // También busca archivos con mismo tamaño exacto y duración casi igual
        Map<String, List<Song>> bySizeDur = new HashMap<>();
        for (Song s : songs) {
            if (s.sizeBytes <= 50 * 1024 || s.durationMs <= 5000) continue;
            String k = (s.sizeBytes / 1024) + "_" + (s.durationMs / 1000);
            List<Song> bucket = bySizeDur.get(k);
            if (bucket == null) {
                bucket = new ArrayList<>();
                bySizeDur.put(k, bucket);
            }
            bucket.add(s);
        }
        for (List<Song> b : bySizeDur.values()) {
            if (b.size() < 2) continue;
            boolean already = false;
            for (DuplicateGroup g : groups) {
                if (g.songs.contains(b.get(0)) && g.songs.contains(b.get(1))) {
                    already = true;
                    break;
                }
            }
            if (!already) {
                groups.add(new DuplicateGroup("Mismo tamaño y duración", b, pickBestQuality(b)));
            }
        }
        return groups;
    }

    public static long estimateBitrateKbps(Song s) {
        if (s == null || s.durationMs <= 1000 || s.sizeBytes <= 0) return 0;
        return Math.round((s.sizeBytes * 8.0) / s.durationMs);
    }

    private static Song pickBestQuality(List<Song> list) {
        Song best = list.get(0);
        long bestScore = qualityScore(best);
        for (int i = 1; i < list.size(); i++) {
            Song s = list.get(i);
            long sc = qualityScore(s);
            if (sc > bestScore) {
                best = s;
                bestScore = sc;
            }
        }
        return best;
    }

    private static long qualityScore(Song s) {
        long br = estimateBitrateKbps(s);
        long losslessBonus = ("flac".equals(s.extension) || "wav".equals(s.extension)) ? 5000L : 0L;
        return losslessBonus + br * 10L + (s.sizeBytes / 10000L);
    }

    private static String normalizeTitleForMatch(String raw) {
        if (raw == null) return "";
        String t = cleanTitle(raw).toLowerCase(Locale.ROOT);
        t = t.replaceAll("[^a-z0-9áéíóúñü]+", "");
        return t;
    }

    // ---- #2: Limpiador de nombres «basura» ----
    private static final Pattern JUNK_PARENS = Pattern.compile(
            "\\s*[\\(\\[]\\s*(official\\s*(music\\s*)?(video|audio|lyric(s)?|hd|4k)|video\\s*oficial|audio\\s*oficial|letra(s)?|lyrics?|hq|hd|4k|visualizer|remaster(ed)?|clip\\s*oficial|full\\s*song|mp3\\s*320|free\\s*download|descarga\\s*gratis|www\\.[^)\\]]*)\\s*[\\)\\]]",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern JUNK_WORDS = Pattern.compile(
            "\\b(y2mate\\.com|y2mate|ytmp3\\.cc|ytmp3|snaptube|vidmate|savefrom|mp3juices|www\\.[a-z0-9.-]+\\.[a-z]{2,4})\\b",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern LEADING_NOISE = Pattern.compile("^(?:\\d{1,3}\\s*[-._)]\\s*|track\\s*\\d+\\s*[-._]?\\s*)", Pattern.CASE_INSENSITIVE);

    public static String cleanTitle(String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        // Quita extensión si se coló en el título
        s = s.replaceAll("(?i)\\.(mp3|m4a|flac|wav|ogg|opus|aac|wma)$", "");
        s = JUNK_PARENS.matcher(s).replaceAll("");
        s = JUNK_WORDS.matcher(s).replaceAll("");
        s = s.replace('_', ' ');
        s = s.replaceAll("\\s*-\\s*-+\\s*", " - ");
        s = LEADING_NOISE.matcher(s).replaceAll("");
        s = s.replaceAll("\\s{2,}", " ");
        s = s.replaceAll("^[\\s._-]+|[\\s._-]+$", "");
        return s.trim();
    }

    public static List<RenameSuggestion> buildCleanSuggestions(List<Song> songs) {
        List<RenameSuggestion> out = new ArrayList<>();
        if (songs == null) return out;
        for (Song s : songs) {
            String cleaned = cleanTitle(s.title);
            if (!cleaned.isEmpty() && !cleaned.equals(s.title.trim()) && cleaned.length() >= 2) {
                out.add(new RenameSuggestion(s, s.title, cleaned));
            }
        }
        return out;
    }

    // ---- #4: Escáner de salud de biblioteca ----
    public static List<HealthIssue> scanHealth(List<Song> songs) {
        List<HealthIssue> issues = new ArrayList<>();
        if (songs == null) return issues;
        for (Song s : songs) {
            if (s.path != null && !s.path.isEmpty() && !s.path.startsWith("http")) {
                File f = new File(s.path);
                if (!f.exists()) {
                    issues.add(new HealthIssue(s, "No existe", "Archivo movido o borrado fuera de la app"));
                    continue;
                }
                if (f.length() <= 1024) {
                    issues.add(new HealthIssue(s, "Vacío / roto", "Tamaño: " + AudioTechInfo.formatBytes(f.length())));
                    continue;
                }
            }
            if (s.durationMs > 0 && s.durationMs < 5000) {
                issues.add(new HealthIssue(s, "Muy corto", "Dura solo " + (s.durationMs / 1000L) + " s (posible notificación)"));
                continue;
            }
            long br = estimateBitrateKbps(s);
            if (br > 0 && br < 96 && !"midi".equals(s.extension) && !"amr".equals(s.extension)) {
                issues.add(new HealthIssue(s, "Baja calidad", "Bitrate aprox. " + br + " kbps"));
            }
        }
        return issues;
    }

    // ---- #10: Auto-organizador en carpetas (Download / sueltas -> Music/Artista o Music/Álbum) ----
    public static List<MovePlanItem> buildAutoOrganizePlan(List<Song> songs, boolean byAlbum) {
        List<MovePlanItem> plan = new ArrayList<>();
        if (songs == null) return plan;
        for (Song s : songs) {
            if (s.path == null || s.path.startsWith("http")) continue;
            String group = byAlbum ? s.album : s.artist;
            if (group == null || group.trim().isEmpty()
                    || group.toLowerCase(Locale.ROOT).contains("desconocido")) {
                continue;
            }
            String safeFolder = group.replaceAll("[\\\\/:*?\"<>|]", "_").trim();
            if (safeFolder.isEmpty()) continue;
            String targetRel = "Music/" + safeFolder + "/";
            String curRel = s.relPath != null ? s.relPath : "";
            if (!curRel.equalsIgnoreCase(targetRel)) {
                plan.add(new MovePlanItem(s, targetRel));
            }
        }
        return plan;
    }
}
