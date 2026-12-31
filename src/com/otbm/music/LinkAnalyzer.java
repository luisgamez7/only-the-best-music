package com.otbm.music;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Analizador local de enlaces públicos (100% en el teléfono, sin enviar enlaces a servidores de terceros).
 * - Detecta enlaces directos de video/audio (MP4, M4A, MP3, WebM, AAC, OGG, Opus, WAV, FLAC).
 * - Extrae miniatura, título, duración y streams progresivos accesibles desde HTML público (OpenGraph / HTML5).
 * - Detecta muros de inicio de sesión, verificación, DRM o firmas cifradas (ej. YouTube) y devuelve
 *   mensajes claros en español sin errores técnicos incomprensibles.
 */
public final class LinkAnalyzer {

    public static class StreamOption {
        public final String url;
        public final String label;      // ej. "Video MP4 (720p)" o "Audio MP3"
        public final String mime;
        public final String ext;        // "mp4", "mp3", "m4a", etc.
        public final boolean isVideo;
        public final long sizeBytes;    // -1 si desconocido
        public final boolean supportsRange;

        public StreamOption(String url, String label, String mime, String ext,
                            boolean isVideo, long sizeBytes, boolean supportsRange) {
            this.url = url != null ? url : "";
            this.label = label != null ? label : "";
            this.mime = mime != null ? mime : "";
            this.ext = ext != null ? ext : "mp4";
            this.isVideo = isVideo;
            this.sizeBytes = sizeBytes;
            this.supportsRange = supportsRange;
        }
    }

    public static class AnalysisResult {
        public boolean ok;
        public String sourceUrl = "";
        public String title = "";
        public String cleanTitle = "";
        public String thumbUrl = "";
        public long durationMs = -1L;
        public String errorFriendly = "";
        public final List<StreamOption> options = new ArrayList<>();
    }

    private static final Pattern URL_EXTRACT_PAT = Pattern.compile(
            "(https?://[\\w\\-._~:/?#\\[\\]@!$&'()*+,;=%]+)",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern OG_TITLE_PAT = Pattern.compile(
            "(?is)<meta[^>]+(?:property|name)=[\"'](?:og:title|twitter:title)[\"'][^>]+content=[\"']([^\"']+)[\"']");
    private static final Pattern TITLE_TAG_PAT = Pattern.compile(
            "(?is)<title[^>]*>([^<]+)</title>");
    private static final Pattern OG_IMAGE_PAT = Pattern.compile(
            "(?is)<meta[^>]+(?:property|name)=[\"'](?:og:image|twitter:image)[\"'][^>]+content=[\"']([^\"']+)[\"']");
    private static final Pattern OG_VIDEO_PAT = Pattern.compile(
            "(?is)<meta[^>]+(?:property|name)=[\"'](?:og:video(?::url|:secure_url)?|twitter:player:stream)[\"'][^>]+content=[\"']([^\"']+)[\"']");
    private static final Pattern OG_DURATION_PAT = Pattern.compile(
            "(?is)<meta[^>]+(?:property|name)=[\"'](?:og:video:duration|video:duration)[\"'][^>]+content=[\"'](\\d+)[\"']");
    private static final Pattern MEDIA_TAG_SRC_PAT = Pattern.compile(
            "(?is)<(?:video|audio|source)[^>]+src=[\"'](https?://[^\"'\\s<>]+)[\"']");
    private static final Pattern DIRECT_MEDIA_IN_HTML = Pattern.compile(
            "(?i)(https?://[^\"'\\s<>\\\\]+\\.(?:mp4|m4a|mp3|webm|aac|ogg|opus|wav|flac)(?:\\?[^\"'\\s<>\\\\]*)?)");

    private LinkAnalyzer() {}

    /** Extrae el primer enlace http/https válido desde un texto compartido o portapapeles. */
    public static String extractFirstUrl(String text) {
        if (text == null || text.trim().isEmpty()) return null;
        Matcher m = URL_EXTRACT_PAT.matcher(text.trim());
        if (m.find()) {
            String u = m.group(1);
            while (u.endsWith(".") || u.endsWith(",") || u.endsWith(")") || u.endsWith("]")) {
                u = u.substring(0, u.length() - 1);
            }
            if (u.length() >= 10) return u;
        }
        return null;
    }

    public static boolean looksLikeDirectMediaUrl(String url) {
        if (url == null) return false;
        String lower = stripQueryAndFrag(url).toLowerCase(Locale.ROOT);
        return lower.endsWith(".mp4") || lower.endsWith(".m4a") || lower.endsWith(".mp3")
                || lower.endsWith(".webm") || lower.endsWith(".aac") || lower.endsWith(".ogg")
                || lower.endsWith(".opus") || lower.endsWith(".wav") || lower.endsWith(".flac")
                || lower.endsWith(".mov") || lower.endsWith(".mkv");
    }

    public static String stripQueryAndFrag(String url) {
        if (url == null) return "";
        int q = url.indexOf('?');
        int h = url.indexOf('#');
        int cut = url.length();
        if (q >= 0 && q < cut) cut = q;
        if (h >= 0 && h < cut) cut = h;
        return url.substring(0, cut);
    }

    public static String guessExtension(String url, String contentType) {
        String base = stripQueryAndFrag(url).toLowerCase(Locale.ROOT);
        String[] exts = {"mp4", "m4a", "mp3", "webm", "aac", "ogg", "opus", "wav", "flac", "mov", "mkv"};
        for (String e : exts) {
            if (base.endsWith("." + e)) return e;
        }
        String ct = contentType != null ? contentType.toLowerCase(Locale.ROOT) : "";
        if (ct.contains("audio/mpeg") || ct.contains("audio/mp3")) return "mp3";
        if (ct.contains("audio/mp4") || ct.contains("audio/x-m4a")) return "m4a";
        if (ct.contains("audio/aac")) return "aac";
        if (ct.contains("audio/ogg") || ct.contains("application/ogg")) return "ogg";
        if (ct.contains("audio/opus")) return "opus";
        if (ct.contains("audio/wav") || ct.contains("audio/x-wav")) return "wav";
        if (ct.contains("audio/flac")) return "flac";
        if (ct.contains("video/webm")) return "webm";
        if (ct.contains("video/quicktime")) return "mov";
        return "mp4";
    }

    public static boolean isVideoExtension(String ext) {
        String e = ext != null ? ext.toLowerCase(Locale.ROOT) : "";
        return "mp4".equals(e) || "webm".equals(e) || "mov".equals(e) || "mkv".equals(e);
    }

    public static String formatApproxSize(long bytes) {
        if (bytes <= 0) return "tamaño desconocido";
        if (bytes < 1024L * 1024L) return String.format(Locale.US, "%.0f KB", bytes / 1024.0);
        if (bytes < 1024L * 1024L * 1024L) return String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0));
        return String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0));
    }

    public static String extractFileNameFromUrl(String url) {
        String clean = stripQueryAndFrag(url);
        int slash = clean.lastIndexOf('/');
        String name = (slash >= 0 && slash + 1 < clean.length()) ? clean.substring(slash + 1) : "Descarga";
        try {
            name = java.net.URLDecoder.decode(name, "UTF-8");
        } catch (Throwable ignored) {}
        int dot = name.lastIndexOf('.');
        if (dot > 0) name = name.substring(0, dot);
        return name.trim().isEmpty() ? "Descarga" : name.trim();
    }

    /** Análisis puro de HTML público (usado en app y verificable en pruebas unitarias sin internet). */
    public static AnalysisResult analyzeHtmlContent(String pageUrl, String html) {
        AnalysisResult res = new AnalysisResult();
        res.sourceUrl = pageUrl != null ? pageUrl : "";
        if (html == null || html.trim().isEmpty()) {
            res.errorFriendly = "La página no devolvió contenido legible. Verifica el enlace o si requiere iniciar sesión.";
            return res;
        }

        String lowerHtml = html.toLowerCase(Locale.ROOT);
        String lowerUrl = res.sourceUrl.toLowerCase(Locale.ROOT);

        // Detectar YouTube / páginas cifradas con firma o DRM
        if (lowerUrl.contains("youtube.com/watch") || lowerUrl.contains("youtu.be/")
                || lowerUrl.contains("music.youtube.com/")) {
            res.errorFriendly = "YouTube protege sus enlaces de descarga con firmas cifradas que cambian continuamente. "
                    + "Como esta app no usa servidores externos ni incluye herramientas pesadas de Python, no puede bajar directamente de YouTube. "
                    + "Puedes descargar desde enlaces públicos directos (MP4/MP3/M4A/WebM), o usar «Desde mi teléfono» para recortar y extraer audio de videos que ya tengas.";
            return res;
        }
        if (lowerHtml.contains("drm") && (lowerHtml.contains("widevine") || lowerHtml.contains("fairplay") || lowerHtml.contains("playready"))) {
            res.errorFriendly = "Este contenido está protegido con DRM (derechos digitales) y no se puede descargar.";
            return res;
        }
        if (lowerHtml.contains("captcha") || lowerHtml.contains("verify you are human") || lowerHtml.contains("cf-turnstile")) {
            res.errorFriendly = "La página pidió una verificación de seguridad (CAPTCHA). No se puede descargar automáticamente.";
            return res;
        }

        // Título, miniatura y duración
        String title = matchGroup1(OG_TITLE_PAT, html);
        if (title == null) title = matchGroup1(TITLE_TAG_PAT, html);
        res.title = decodeHtmlEntities(title != null ? title : extractFileNameFromUrl(res.sourceUrl));
        res.cleanTitle = NameCleaner.clean(res.title, "", "", res.title, null).displayName;

        String thumb = matchGroup1(OG_IMAGE_PAT, html);
        if (thumb != null) res.thumbUrl = decodeHtmlEntities(thumb);

        String durSec = matchGroup1(OG_DURATION_PAT, html);
        if (durSec != null) {
            try { res.durationMs = Long.parseLong(durSec) * 1000L; } catch (Throwable ignored) {}
        }

        // Extraer streams directos accesibles
        Set<String> foundUrls = new LinkedHashSet<>();
        addAllMatches(OG_VIDEO_PAT, html, foundUrls);
        addAllMatches(MEDIA_TAG_SRC_PAT, html, foundUrls);
        addAllMatches(DIRECT_MEDIA_IN_HTML, html.replace("\\/", "/"), foundUrls);

        for (String u : foundUrls) {
            String cleanU = decodeHtmlEntities(u);
            if (!cleanU.startsWith("http://") && !cleanU.startsWith("https://")) continue;
            if (cleanU.toLowerCase(Locale.ROOT).contains(".m3u8") || cleanU.toLowerCase(Locale.ROOT).contains(".mpd")) continue;
            String ext = guessExtension(cleanU, "");
            boolean isVid = isVideoExtension(ext);
            String label = isVid
                    ? ("Video " + ext.toUpperCase(Locale.ROOT))
                    : ("Audio " + ext.toUpperCase(Locale.ROOT));
            String mime = isVid ? ("video/" + ext) : ("audio/" + ("mp3".equals(ext) ? "mpeg" : ext));
            res.options.add(new StreamOption(cleanU, label, mime, ext, isVid, -1L, false));
            if (res.options.size() >= 8) break;
        }

        if (res.options.isEmpty()) {
            if (lowerHtml.contains("sign in") || lowerHtml.contains("iniciar sesión") || lowerHtml.contains("log in")) {
                res.errorFriendly = "Esta página exige iniciar sesión para ver o descargar el video o audio.";
            } else if (lowerHtml.contains(".m3u8") || lowerHtml.contains(".mpd")) {
                res.errorFriendly = "Este enlace usa transmisión fragmentada protegida (HLS/DASH) que no ofrece archivo directo descargable.";
            } else {
                res.errorFriendly = "No se encontró ningún archivo de video o audio descargable en este enlace público.";
            }
            return res;
        }

        res.ok = true;
        return res;
    }

    /** Análisis real por red (debe ejecutarse siempre en hilo secundario). */
    public static AnalysisResult analyzeUrl(String rawUrl) {
        AnalysisResult res = new AnalysisResult();
        String urlStr = extractFirstUrl(rawUrl);
        if (urlStr == null) {
            res.errorFriendly = "El enlace no es válido. Debe comenzar con https:// o http://";
            return res;
        }
        res.sourceUrl = urlStr;

        String lowerUrl = urlStr.toLowerCase(Locale.ROOT);
        if (lowerUrl.contains("youtube.com/watch") || lowerUrl.contains("youtu.be/")
                || lowerUrl.contains("music.youtube.com/")) {
            return analyzeHtmlContent(urlStr, "<html></html>");
        }

        HttpURLConnection conn = null;
        try {
            URL url = new URL(urlStr);
            conn = (HttpURLConnection) url.openConnection();
            conn.setInstanceFollowRedirects(true);
            conn.setConnectTimeout(12000);
            conn.setReadTimeout(15000);
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36 Chrome/120.0 Mobile Safari/537.36");
            conn.setRequestProperty("Range", "bytes=0-1");

            int code = conn.getResponseCode();
            if (code == 401 || code == 403) {
                res.errorFriendly = "La página bloqueó el acceso o exige iniciar sesión (HTTP " + code + ").";
                return res;
            }
            if (code == 404) {
                res.errorFriendly = "El archivo o página ya no existe (HTTP 404).";
                return res;
            }
            if (code >= 400) {
                res.errorFriendly = "La página no permitió analizar el enlace (HTTP " + code + ").";
                return res;
            }

            String ct = conn.getContentType();
            String finalUrl = conn.getURL().toString();
            String ctLow = ct != null ? ct.toLowerCase(Locale.ROOT) : "";
            boolean isMediaCt = ctLow.startsWith("video/") || ctLow.startsWith("audio/")
                    || (ctLow.contains("octet-stream") && looksLikeDirectMediaUrl(finalUrl));

            if (isMediaCt || looksLikeDirectMediaUrl(finalUrl)) {
                long totalSize = parseTotalLengthFromHeaders(conn, code);
                boolean acceptsRange = (code == 206)
                        || "bytes".equalsIgnoreCase(conn.getHeaderField("Accept-Ranges"));
                String ext = guessExtension(finalUrl, ct);
                boolean isVid = isVideoExtension(ext);
                String rawName = extractFileNameFromUrl(finalUrl);
                res.title = rawName;
                res.cleanTitle = NameCleaner.clean(rawName, "", "", rawName, null).displayName;
                String label = (isVid ? "Video " : "Audio ") + ext.toUpperCase(Locale.ROOT)
                        + (totalSize > 0 ? " (" + formatApproxSize(totalSize) + ")" : "");
                res.options.add(new StreamOption(finalUrl, label, ct != null ? ct : "", ext, isVid, totalSize, acceptsRange));
                res.ok = true;
                return res;
            }

            // Si es una página HTML, descargar hasta 512 KB y extraer metadatos/streams
            conn.disconnect();
            conn = (HttpURLConnection) new URL(finalUrl).openConnection();
            conn.setInstanceFollowRedirects(true);
            conn.setConnectTimeout(12000);
            conn.setReadTimeout(15000);
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36 Chrome/120.0 Mobile Safari/537.36");
            String html = readLimitedText(conn.getInputStream(), 512 * 1024);
            AnalysisResult parsed = analyzeHtmlContent(finalUrl, html);
            // Consultar tamaño y soporte de Range para la primera opción
            for (int i = 0; i < Math.min(parsed.options.size(), 3); i++) {
                StreamOption opt = parsed.options.get(i);
                StreamOption probed = probeStreamMeta(opt);
                parsed.options.set(i, probed);
            }
            return parsed;
        } catch (java.net.UnknownHostException uhe) {
            res.errorFriendly = "Sin conexión o dirección web no encontrada. Revisa tu internet.";
            return res;
        } catch (java.net.SocketTimeoutException ste) {
            res.errorFriendly = "La página tardó demasiado en responder. Intenta de nuevo.";
            return res;
        } catch (Throwable t) {
            res.errorFriendly = "No se pudo leer este enlace. Verifica que sea una página pública y que tengas conexión.";
            return res;
        } finally {
            if (conn != null) try { conn.disconnect(); } catch (Throwable ignored) {}
        }
    }

    private static StreamOption probeStreamMeta(StreamOption opt) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(opt.url).openConnection();
            c.setInstanceFollowRedirects(true);
            c.setConnectTimeout(7000);
            c.setReadTimeout(7000);
            c.setRequestProperty("Range", "bytes=0-0");
            int code = c.getResponseCode();
            if (code >= 200 && code < 400) {
                long sz = parseTotalLengthFromHeaders(c, code);
                boolean rng = (code == 206) || "bytes".equalsIgnoreCase(c.getHeaderField("Accept-Ranges"));
                String lbl = opt.label + (sz > 0 ? " (" + formatApproxSize(sz) + ")" : "");
                return new StreamOption(opt.url, lbl, opt.mime, opt.ext, opt.isVideo, sz, rng);
            }
        } catch (Throwable ignored) {
        } finally {
            if (c != null) try { c.disconnect(); } catch (Throwable ignored) {}
        }
        return opt;
    }

    private static long parseTotalLengthFromHeaders(HttpURLConnection conn, int code) {
        if (code == 206) {
            String cr = conn.getHeaderField("Content-Range");
            if (cr != null && cr.contains("/")) {
                String total = cr.substring(cr.lastIndexOf('/') + 1).trim();
                try { return Long.parseLong(total); } catch (Throwable ignored) {}
            }
        }
        long len = conn.getContentLengthLong();
        return len > 1 ? len : -1L;
    }

    private static String readLimitedText(InputStream is, int maxBytes) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int total = 0;
        int n;
        while (total < maxBytes && (n = is.read(buf, 0, Math.min(buf.length, maxBytes - total))) > 0) {
            bos.write(buf, 0, n);
            total += n;
        }
        return new String(bos.toByteArray(), StandardCharsets.UTF_8);
    }

    private static String matchGroup1(Pattern p, String input) {
        Matcher m = p.matcher(input);
        return m.find() ? m.group(1) : null;
    }

    private static void addAllMatches(Pattern p, String input, Set<String> out) {
        Matcher m = p.matcher(input);
        while (m.find() && out.size() < 16) {
            String g = m.group(1);
            if (g != null && !g.trim().isEmpty()) out.add(g.trim());
        }
    }

    private static String decodeHtmlEntities(String s) {
        if (s == null) return "";
        return s.replace("&amp;", "&")
                .replace("&quot;", "\"")
                .replace("&#39;", "'")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&#x27;", "'")
                .replace("&#x2F;", "/")
                .trim();
    }
}
