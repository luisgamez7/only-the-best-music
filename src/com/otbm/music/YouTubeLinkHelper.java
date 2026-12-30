package com.otbm.music;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Enlaces híbridos a YouTube y YouTube Music (v4.3):
 * - 100% gratis, sin API key ni peso extra.
 * - Soporta extracción/validación de IDs y URLs, búsqueda directa infalible,
 *   y búsqueda opcional bajo demanda de coincidencias exactas por duración.
 */
public final class YouTubeLinkHelper {

    public static class Candidate {
        public final String videoId;
        public final String title;
        public final String channel;
        public final long durationMs;

        public Candidate(String videoId, String title, String channel, long durationMs) {
            this.videoId = videoId;
            this.title = title != null ? title : "";
            this.channel = channel != null ? channel : "";
            this.durationMs = Math.max(0L, durationMs);
        }

        public String getDurationLabel() {
            if (durationMs <= 0) return "";
            long s = durationMs / 1000L;
            long h = s / 3600L;
            long m = (s % 3600L) / 60L;
            long sec = s % 60L;
            if (h > 0) return String.format(Locale.US, "%d:%02d:%02d", h, m, sec);
            return String.format(Locale.US, "%d:%02d", m, sec);
        }
    }

    public interface SearchCallback {
        void onResult(List<Candidate> candidates, String errorMessage);
    }

    private static final Pattern BARE_ID_PAT = Pattern.compile("^[A-Za-z0-9_-]{11}$");
    private static final Pattern WATCH_V_PAT = Pattern.compile("(?i)(?:youtube\\.com|music\\.youtube\\.com)/watch\\?[^#]*[?&]v=([A-Za-z0-9_-]{11})");
    private static final Pattern WATCH_V_START_PAT = Pattern.compile("(?i)(?:youtube\\.com|music\\.youtube\\.com)/watch\\?v=([A-Za-z0-9_-]{11})");
    private static final Pattern YOUTU_BE_PAT = Pattern.compile("(?i)youtu\\.be/([A-Za-z0-9_-]{11})");
    private static final Pattern SHORTS_PAT = Pattern.compile("(?i)(?:youtube\\.com)/shorts/([A-Za-z0-9_-]{11})");
    private static final Pattern EMBED_PAT = Pattern.compile("(?i)(?:youtube\\.com)/embed/([A-Za-z0-9_-]{11})");

    private static final Pattern VIDEO_RENDERER_PAT = Pattern.compile(
            "\"videoRenderer\"\\s*:\\s*\\{\"videoId\"\\s*:\\s*\"([A-Za-z0-9_-]{11})\".{0,2200}?\"title\"\\s*:\\s*\\{\"runs\"\\s*:\\s*\\[\\{\"text\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"",
            Pattern.DOTALL);
    private static final Pattern LENGTH_PAT = Pattern.compile(
            "\"lengthText\"\\s*:\\s*\\{[^}]{0,220}?\"simpleText\"\\s*:\\s*\"(\\d{1,2}:\\d{2}(?::\\d{2})?)\"");
    private static final Pattern OWNER_PAT = Pattern.compile(
            "\"ownerText\"\\s*:\\s*\\{\"runs\"\\s*:\\s*\\[\\{\"text\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"");

    private YouTubeLinkHelper() {}

    /** Extrae el ID de 11 caracteres desde una URL de YouTube, YouTube Music, youtu.be, Shorts o ID directo. */
    public static String extractVideoId(String raw) {
        if (raw == null) return null;
        String s = raw.trim();
        if (s.isEmpty()) return null;
        if (BARE_ID_PAT.matcher(s).matches()) return s;

        Matcher m;
        m = WATCH_V_START_PAT.matcher(s);
        if (m.find()) return m.group(1);
        m = WATCH_V_PAT.matcher(s);
        if (m.find()) return m.group(1);
        m = YOUTU_BE_PAT.matcher(s);
        if (m.find()) return m.group(1);
        m = SHORTS_PAT.matcher(s);
        if (m.find()) return m.group(1);
        m = EMBED_PAT.matcher(s);
        if (m.find()) return m.group(1);
        return null;
    }

    public static String buildVideoUrl(String videoId) {
        return "https://www.youtube.com/watch?v=" + videoId;
    }

    public static String buildMusicUrl(String videoId) {
        return "https://music.youtube.com/watch?v=" + videoId;
    }

    public static String buildSearchUrl(String query, boolean ytMusic) {
        String q = (query == null) ? "" : query.trim();
        try {
            String enc = URLEncoder.encode(q, "UTF-8");
            return ytMusic
                    ? "https://music.youtube.com/search?q=" + enc
                    : "https://www.youtube.com/results?search_query=" + enc;
        } catch (Exception e) {
            return ytMusic ? "https://music.youtube.com/" : "https://www.youtube.com/";
        }
    }

    /** Limpia título original (ignora prefijos como «01 - », basura MP3) y añade artista si aporta contexto. */
    public static String buildCleanQuery(String originalTitle, String fallbackTitle, String artist) {
        String t = (originalTitle != null && !originalTitle.trim().isEmpty()) ? originalTitle : fallbackTitle;
        if (t == null) t = "";
        t = t.replaceFirst("^\\s*\\d{1,3}\\s*[-._)]\\s*", "");
        t = t.replaceAll("(?i)\\((?:official\\s*(?:music\\s*)?video|official\\s*audio|lyric(?:s)?(?:\\s*video)?|video\\s*oficial|audio\\s*oficial|letra|hd|4k)\\)", " ");
        t = t.replaceAll("(?i)\\[(?:official\\s*(?:music\\s*)?video|official\\s*audio|mp3|flac|hd|4k|lyrics?|video\\s*oficial|audio)\\]", " ");
        t = t.replaceAll("(?i)\\b(?:y2mate(?:\\.com)?|ssyoutube|snaptube|mp3juice|320\\s*kbps)\\b", " ");
        t = t.replace('_', ' ').replaceAll("\\s+", " ").trim();

        String a = (artist == null) ? "" : artist.trim();
        String al = a.toLowerCase(Locale.ROOT);
        boolean badArtist = a.isEmpty() || al.equals("unknown") || al.equals("<unknown>")
                || al.contains("desconocido") || al.equals("privado");
        if (!badArtist && !t.toLowerCase(Locale.ROOT).contains(al)) {
            return (t + " " + a).trim();
        }
        return t;
    }

    public static long parseDurationLabelMs(String raw) {
        if (raw == null || raw.trim().isEmpty()) return 0L;
        String[] parts = raw.trim().split(":");
        try {
            if (parts.length == 2) {
                return (Long.parseLong(parts[0]) * 60L + Long.parseLong(parts[1])) * 1000L;
            } else if (parts.length == 3) {
                return (Long.parseLong(parts[0]) * 3600L + Long.parseLong(parts[1]) * 60L + Long.parseLong(parts[2])) * 1000L;
            }
        } catch (NumberFormatException ignored) {}
        return 0L;
    }

    /** Extrae hasta 5 candidatos reales del HTML público de búsqueda de YouTube y los ordena por cercanía de duración. */
    public static List<Candidate> parseSearchCandidatesFromHtml(String html, final long targetDurationMs) {
        List<Candidate> out = new ArrayList<>();
        if (html == null || html.isEmpty()) return out;

        Set<String> seen = new HashSet<>();
        Matcher m = VIDEO_RENDERER_PAT.matcher(html);
        while (m.find() && out.size() < 10) {
            String vid = m.group(1);
            if (vid == null || seen.contains(vid)) continue;
            String title = unescapeJson(m.group(2));
            int chunkStart = m.start();
            int chunkEnd = Math.min(html.length(), chunkStart + 3500);
            String chunk = html.substring(chunkStart, chunkEnd);

            long durMs = 0L;
            Matcher lm = LENGTH_PAT.matcher(chunk);
            if (lm.find()) durMs = parseDurationLabelMs(lm.group(1));

            String channel = "";
            Matcher om = OWNER_PAT.matcher(chunk);
            if (om.find()) channel = unescapeJson(om.group(1));

            seen.add(vid);
            out.add(new Candidate(vid, title, channel, durMs));
        }

        if (targetDurationMs > 0 && out.size() > 1) {
            Collections.sort(out, new Comparator<Candidate>() {
                @Override public int compare(Candidate a, Candidate b) {
                    long da = a.durationMs > 0 ? Math.abs(a.durationMs - targetDurationMs) : Long.MAX_VALUE / 2;
                    long db = b.durationMs > 0 ? Math.abs(b.durationMs - targetDurationMs) : Long.MAX_VALUE / 2;
                    return Long.compare(da, db);
                }
            });
        }
        return out.size() > 5 ? new ArrayList<>(out.subList(0, 5)) : out;
    }

    private static String unescapeJson(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length()) {
                char n = s.charAt(i + 1);
                if (n == 'u' && i + 5 < s.length()) {
                    try {
                        int code = Integer.parseInt(s.substring(i + 2, i + 6), 16);
                        sb.append((char) code);
                        i += 5;
                        continue;
                    } catch (NumberFormatException ignored) {}
                } else if (n == '"' || n == '\\' || n == '/') {
                    sb.append(n);
                    i++;
                    continue;
                } else if (n == 'n') {
                    sb.append(' ');
                    i++;
                    continue;
                }
            }
            sb.append(c);
        }
        return sb.toString().trim();
    }

    /** Búsqueda gratuita bajo demanda (sin API key). Nunca bloquea la reproducción. */
    public static void findCandidatesAsync(final Song song, final SearchCallback cb) {
        if (song == null) {
            if (cb != null) cb.onResult(new ArrayList<Candidate>(), "Canción inválida");
            return;
        }
        final String query = buildCleanQuery(song.originalTitle, song.title, song.artist);
        final long targetDur = song.durationMs;
        AppExecutors.io(new Runnable() {
            @Override public void run() {
                HttpURLConnection conn = null;
                try {
                    String urlStr = buildSearchUrl(query, false);
                    conn = (HttpURLConnection) new URL(urlStr).openConnection();
                    conn.setConnectTimeout(8000);
                    conn.setReadTimeout(10000);
                    conn.setRequestProperty("User-Agent",
                            "Mozilla/5.0 (Linux; Android 12; Infinix) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36");
                    conn.setRequestProperty("Accept-Language", "es-ES,es;q=0.9,en;q=0.8");
                    int code = conn.getResponseCode();
                    if (code != 200) {
                        postCallback(cb, new ArrayList<Candidate>(), "YouTube respondió HTTP " + code + ". Usa la búsqueda directa.");
                        return;
                    }
                    StringBuilder sb = new StringBuilder();
                    try (BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                        String line;
                        int total = 0;
                        while ((line = br.readLine()) != null && total < 1_500_000) {
                            sb.append(line).append('\n');
                            total += line.length();
                        }
                    }
                    List<Candidate> found = parseSearchCandidatesFromHtml(sb.toString(), targetDur);
                    if (found.isEmpty()) {
                        postCallback(cb, found, "No se encontraron resultados automáticos. Usa la búsqueda directa o pega el enlace.");
                    } else {
                        postCallback(cb, found, null);
                    }
                } catch (Throwable t) {
                    postCallback(cb, new ArrayList<Candidate>(), "Sin conexión o YouTube no respondió. Puedes usar la búsqueda directa o pegar el enlace.");
                } finally {
                    if (conn != null) conn.disconnect();
                }
            }
        });
    }

    private static void postCallback(final SearchCallback cb, final List<Candidate> list, final String err) {
        AppExecutors.main(new Runnable() {
            @Override public void run() {
                if (cb != null) cb.onResult(list, err);
            }
        });
    }

    /** Abre la URL en la app de YouTube Music / YouTube si está instalada, o en el navegador como respaldo. */
    public static boolean openUrlInPreferredApp(Context ctx, String url, boolean preferYtMusic) {
        if (ctx == null || url == null || url.trim().isEmpty()) return false;
        Uri uri = Uri.parse(url.trim());
        String pkg = preferYtMusic ? "com.google.android.apps.youtube.music" : "com.google.android.youtube";
        try {
            Intent appIntent = new Intent(Intent.ACTION_VIEW, uri);
            appIntent.setPackage(pkg);
            appIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (appIntent.resolveActivity(ctx.getPackageManager()) != null) {
                ctx.startActivity(appIntent);
                return true;
            }
        } catch (Throwable ignored) {}
        try {
            Intent browser = new Intent(Intent.ACTION_VIEW, uri);
            browser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(browser);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }
}
