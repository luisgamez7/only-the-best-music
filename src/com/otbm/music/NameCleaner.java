package com.otbm.music;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Motor local de limpieza y formato estricto de nombres de canciones (v5.0).
 * 100% offline, rápido para miles de canciones y sin dependencias Android.
 *
 * Formato exacto:
 * - Toda palabra inicia en MAYÚSCULA y el resto en minúscula (ninguna palabra toda en minúsculas ni toda en MAYÚSCULAS).
 * - Intérprete primero, separado por " - " (espacio, guión, espacio): "Bryan Adams - Heaven".
 * - Versiones/remixes/en vivo/acústicas conservadas entre paréntesis: "Bryan Adams - Please For Give Me (Techo Remix)".
 * - Sin guiones bajos, sin puntos entre palabras, sin espacios dobles ni basura de descarga.
 * - Si hay etiquetas ID3 válidas de intérprete y título, son la fuente principal.
 * - Nunca inventa un intérprete si no puede determinarse con seguridad.
 */
public final class NameCleaner {

    public static class CleanResult {
        public final String artist;       // "" si no se conoce con seguridad
        public final String title;        // Incluye "(Versión)" si aplica
        public final String displayName;  // "Artist - Title" o "Title"
        public final String fileBaseName; // Seguro para el sistema de archivos
        public final boolean changed;

        public CleanResult(String artist, String title, String displayName, String fileBaseName, boolean changed) {
            this.artist = artist != null ? artist : "";
            this.title = title != null ? title : "";
            this.displayName = displayName != null ? displayName : "";
            this.fileBaseName = fileBaseName != null ? fileBaseName : "";
            this.changed = changed;
        }
    }

    public static class DuplicateEntry {
        public final String cleanName;
        public final List<Long> songIds;
        public DuplicateEntry(String cleanName, List<Long> songIds) {
            this.cleanName = cleanName;
            this.songIds = songIds;
        }
    }

    private static final Pattern EXT_PAT = Pattern.compile(
            "(?i)\\.(mp3|m4a|flac|wav|ogg|oga|opus|aac|wma|aiff|aif|ape|wv|mid|midi|amr|mka)$");

    private static final Pattern PAREN_BLOCK_PAT = Pattern.compile("\\(([^()]+)\\)|\\[([^\\[\\]]+)\\]");

    private static final Pattern VARIANT_KEYWORDS = Pattern.compile(
            "(?i)\\b(remix|mix|edit|vip|bootleg|rework|mashup|version|versi[oó]n|en\\s+vivo|live|"
                    + "acoustic|ac[uú]stic[oa]|unplugged|cover|karaoke|instrumental|extended|"
                    + "radio|club|dub|slowed|reverb|sped\\s+up|speed\\s+up|nightcore|demo|"
                    + "deluxe|session|sesi[oó]n|techo|techno|house|trance|electro|salsa|bachata|"
                    + "cumbia|balada|rock|pop|jazz|piano|guitarra|uncut|remaster|remastered|"
                    + "remasterizad[oa]|feat\\.?|ft\\.?|con|part\\.?|parte|pt\\.?|mambo|reguet[oó]n|"
                    + "reggaeton|merengue|vallenato|ranchera|bolero|rap|hip\\s*hop|trap|drill|"
                    + "dembow|lo\\s*fi|lofi|orchestra|orquesta|symphonic|sinf[oó]nic[oa]|original\\s+mix|"
                    + "radio\\s+edit|club\\s+mix|extended\\s+mix|bonus|explicit|clean|dueto|duet)\\b");

    private static final Pattern JUNK_INNER_KEYWORDS = Pattern.compile(
            "(?i)(official\\s*(music\\s*)?(video|audio|lyric(s)?|hd|4k|visualizer|clip)|"
                    + "video\\s*oficial|audio\\s*oficial|clip\\s*oficial|letra\\s*oficial|"
                    + "lyric(s)?\\s*video|music\\s*video|letra(s)?|lyrics?|visualizer|visualizador|"
                    + "320\\s*kbps|256\\s*kbps|192\\s*kbps|128\\s*kbps|96\\s*kbps|320k|128k|"
                    + "free\\s*download|descarga\\s*gratis|descargar|download|full\\s*(song|audio|hd)|"
                    + "sub\\s*espa[nñ]ol|subtitulad[oa]|espa[nñ]ol\\s*sub|con\\s*letra|"
                    + "y2mate|ytmp3|snaptube|vidmate|savefrom|mp3juices|mp3xd|tubidy|descargamp3|"
                    + "m[uú]sica\\s*gratis|audio\\s*hd|video\\s*hd|hq\\s*audio|hd\\s*audio|"
                    + "www\\.|https?://|\\.com\\b|\\.net\\b|\\.org\\b|\\.cc\\b|\\.xyz\\b|\\.info\\b|"
                    + "promo\\s*only|exclusivo|estreno|spotify|soundcloud|tiktok|youtube|vevo|"
                    + "4k|2160p|1080p|720p|480p|360p|60fps)");

    private static final Pattern STANDALONE_JUNK = Pattern.compile(
            "(?i)(?:https?://\\S+|www\\.[a-z0-9.-]+\\.[a-z]{2,6}|"
                    + "\\b(?:y2mate(?:\\.com)?|ytmp3(?:\\.cc)?|snaptube|vidmate|savefrom(?:\\.net)?|"
                    + "mp3juices(?:\\.cc)?|mp3xd|tubidy|descargamp3|free\\s+download|descarga\\s+gratis|"
                    + "descargar|official\\s+music\\s+video|official\\s+lyric\\s+video|official\\s+video|"
                    + "official\\s+audio|video\\s+oficial|audio\\s+oficial|clip\\s+oficial|"
                    + "lyric\\s+video|music\\s+video|full\\s+song|visualizer|"
                    + "320\\s*kbps|256\\s*kbps|192\\s*kbps|128\\s*kbps|96\\s*kbps|"
                    + "mp3\\s*320|mp3\\s*128|hd|hq|4k|1080p|720p|vevo)\\b)");

    private static final Pattern PURE_JUNK_PAREN = Pattern.compile(
            "(?i)^\\s*(?:hd|hq|4k|mp3|m4a|flac|wav|audio|video|oficial|official|original|"
                    + "lyrics?|letra|320|128|256|192|kbps|download|descargar|gratis|promo|new|nuevo|estreno)+\\s*$");

    private static final Pattern LEADING_TRACK_PAT = Pattern.compile(
            "^(?:(?:track|pista|cd\\d*)\\s*[-._]?\\s*)?\\d{1,3}\\s*(?:[-._)]\\s*)+(?=\\p{L})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private static final Pattern SEPARATORS_PAT = Pattern.compile("\\s+[–—−-]\\s+");

    private NameCleaner() {}

    public static boolean isUnknownArtist(String artist) {
        if (artist == null) return true;
        String t = artist.trim().toLowerCase(Locale.ROOT);
        return t.isEmpty() || t.equals("<unknown>") || t.equals("unknown")
                || t.equals("unknown artist") || t.equals("artista desconocido")
                || t.equals("desconocido") || t.equals("varios") || t.equals("various")
                || t.equals("various artists") || t.equals("sin artista") || t.equals("none")
                || t.equals("null");
    }

    public static boolean isUnknownTitle(String title) {
        if (title == null) return true;
        String t = title.trim().toLowerCase(Locale.ROOT);
        return t.isEmpty() || t.equals("<unknown>") || t.equals("unknown")
                || t.equals("sin título") || t.equals("sin titulo") || t.equals("untitled");
    }

    /** Limpia y formatea usando etiquetas ID3 como fuente principal y el nombre de archivo como respaldo. */
    public static CleanResult clean(String currentDisplay, String id3Artist, String id3Title,
                                    String fileName, List<String> customRules) {
        String artist = "";
        String title = "";

        boolean hasId3Artist = !isUnknownArtist(id3Artist);
        boolean hasId3Title = !isUnknownTitle(id3Title);
        // Evita duplicar cuando el artista es exactamente igual al título (ej. "01 - 01" o tag mal copiado)
        if (hasId3Artist && hasId3Title && equalsLoose(id3Artist, id3Title)) {
            hasId3Artist = false;
        }

        // Si el título ID3 ya contiene "Artista - Canción", lo separamos para no duplicar
        if (hasId3Title) {
            String strippedTitle = stripExtAndCustom(id3Title, customRules);
            String[] splitFromId3 = trySplitArtistTitle(strippedTitle);
            if (hasId3Artist) {
                artist = id3Artist;
                if (splitFromId3 != null && equalsLoose(splitFromId3[0], id3Artist)) {
                    title = splitFromId3[1];
                } else {
                    title = id3Title;
                }
            } else if (splitFromId3 != null) {
                artist = splitFromId3[0];
                title = splitFromId3[1];
            } else {
                title = id3Title;
            }
        }

        // Respaldo con nombre de archivo si falta artista o título
        if (isUnknownArtist(artist) || isUnknownTitle(title)) {
            String src = (fileName != null && !fileName.trim().isEmpty()) ? fileName : currentDisplay;
            String base = stripExtAndCustom(src, customRules);
            base = LEADING_TRACK_PAT.matcher(base).replaceFirst("");
            String[] parts = trySplitArtistTitle(base);
            if (parts != null) {
                if (isUnknownArtist(artist)) artist = parts[0];
                if (isUnknownTitle(title)) title = parts[1];
            } else if (isUnknownTitle(title)) {
                title = base;
            }
        }

        // Si aún falta intérprete, revisamos currentDisplay por si ya traía "Artista - Título"
        if (isUnknownArtist(artist) && currentDisplay != null && !currentDisplay.trim().isEmpty()) {
            String dispBase = LEADING_TRACK_PAT.matcher(stripExtAndCustom(currentDisplay, customRules)).replaceFirst("");
            String[] parts = trySplitArtistTitle(dispBase);
            if (parts != null && !isUnknownArtist(parts[0])) {
                artist = parts[0];
                if (isUnknownTitle(title) || equalsLoose(title, currentDisplay)) {
                    title = parts[1];
                }
            }
        }

        String cleanArtist = cleanPart(artist, customRules, false);
        String cleanTitle = cleanPart(title, customRules, true);

        // Quita repetición accidental del artista al principio del título (ej. "Bryan Adams - Bryan Adams - Heaven")
        if (!cleanArtist.isEmpty() && cleanTitle.toLowerCase(Locale.ROOT).startsWith((cleanArtist + " - ").toLowerCase(Locale.ROOT))) {
            cleanTitle = cleanTitle.substring((cleanArtist + " - ").length()).trim();
        }

        // Si no pudimos limpiar el título a nada válido, conservamos el original formateado
        if (cleanTitle.isEmpty()) {
            cleanTitle = cleanPart(currentDisplay, customRules, true);
        }
        if (cleanTitle.isEmpty() && currentDisplay != null) {
            cleanTitle = currentDisplay.trim();
        }

        String displayName = cleanArtist.isEmpty() ? cleanTitle : (cleanArtist + " - " + cleanTitle);
        String fileBase = sanitizeFileName(displayName);
        String compareRef = currentDisplay != null ? currentDisplay.trim() : "";
        boolean changed = !displayName.isEmpty() && !displayName.equals(compareRef);

        return new CleanResult(cleanArtist, cleanTitle, displayName, fileBase, changed);
    }

    private static String stripExtAndCustom(String raw, List<String> customRules) {
        if (raw == null) return "";
        String s = raw.trim();
        int slash = Math.max(s.lastIndexOf('/'), s.lastIndexOf('\\'));
        if (slash >= 0 && slash + 1 < s.length()) s = s.substring(slash + 1);
        s = EXT_PAT.matcher(s).replaceFirst("");
        s = applyCustomRules(s, customRules);
        return s.trim();
    }

    /**
     * Compila un patrón seguro para un texto personalizado.
     * Si wholeWord=true, evita cortar palabras más largas (ej. "Topic" no afecta "Tropical")
     * usando límites Unicode [\\p{L}\\p{N}] (funciona incluso con guiones bajos como "_topic_").
     */
    private static Pattern buildRulePattern(String rawRule, boolean wholeWord) {
        if (rawRule == null) return null;
        String r = rawRule.trim();
        if (r.isEmpty()) return null;
        String quoted = Pattern.quote(r);
        String prefix = "";
        String suffix = "";
        if (wholeWord) {
            if (Character.isLetterOrDigit(r.charAt(0))) prefix = "(?<![\\p{L}\\p{N}])";
            if (Character.isLetterOrDigit(r.charAt(r.length() - 1))) suffix = "(?![\\p{L}\\p{N}])";
        }
        return Pattern.compile(prefix + quoted + suffix, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }

    /**
     * Quita una palabra/texto específico eliminando también de forma inteligente el guión (-, –, —)
     * pegado a ella sin romper nunca el separador real " - " entre intérprete y canción.
     */
    public static String stripTokenWithSmartDash(String input, String targetText, boolean wholeWord) {
        if (input == null || input.isEmpty() || targetText == null || targetText.trim().isEmpty()) {
            return input == null ? "" : input;
        }
        Pattern pat = buildRulePattern(targetText, wholeWord);
        if (pat == null) return input;
        Matcher m = pat.matcher(input);
        StringBuffer sb = new StringBuffer();
        boolean matchedAny = false;
        while (m.find()) {
            matchedAny = true;
            m.appendReplacement(sb, "\u0001"); // marcador temporal para saber dónde hubo eliminación
        }
        if (!matchedAny) return input;
        m.appendTail(sb);
        String out = sb.toString();

        // 1) Entre dos guiones: "Bryan Adams - [eliminado] - Heaven" -> "Bryan Adams - Heaven"
        out = out.replaceAll("\\s*[-–—]\\s*\\u0001\\s*[-–—]\\s*", " - ");
        // 2) Dentro de paréntesis/corchetes: "([eliminado] - Remix)" -> "(Remix)", "([eliminado])" -> " "
        out = out.replaceAll("([(\\[])\\s*\\u0001\\s*[-–—,:;]*\\s*", "$1");
        out = out.replaceAll("\\s*[-–—,:;]*\\s*\\u0001\\s*([)\\]])", "$1");
        // 3) Guión pegado antes del texto cuando luego NO sigue otra parte (ej. "Heaven - Topic", "Heaven - Topic (Remix)")
        out = out.replaceAll("\\s*[-–—]+\\s*\\u0001(?=\\s*(?:$|[(]|\\[))", " ");
        // 4) Guión pegado después del texto cuando empieza la cadena o precede otra palabra (ej. "Topic - Heaven")
        out = out.replaceAll("(^|[(\\[])\\s*\\u0001\\s*[-–—]+\\s*", "$1");
        // 5) Resto de marcadores -> espacio
        out = out.replace("\u0001", " ");

        // Limpiar restos: paréntesis vacíos, guiones dobles o guiones sueltos al inicio/final
        return collapseLeftoverDashes(out);
    }

    private static String collapseLeftoverDashes(String s) {
        if (s == null) return "";
        String out = s;
        out = out.replaceAll("\\(\\s*[-–—_,;:\\s]*\\)|\\[\\s*[-–—_,;:\\s]*\\]", " ");
        out = out.replaceAll("\\s*[-–—]+(?:\\s+[-–—]+)+\\s*", " - ");
        out = out.replaceAll("\\s*[-–—]{2,}\\s*", " - ");
        out = out.replaceAll("\\s{2,}", " ");
        out = out.replaceAll("^[\\s\\-–—,:;]+|[\\s\\-–—,:;]+$", "").trim();
        return out;
    }

    /** Indica si una canción contiene el texto específico indicado (ignora mayúsculas/minúsculas). */
    public static boolean matchesSpecificText(String text, String targetText, boolean wholeWord) {
        if (text == null || text.isEmpty() || targetText == null || targetText.trim().isEmpty()) return false;
        Pattern p = buildRulePattern(targetText, wholeWord);
        return p != null && p.matcher(text).find();
    }

    /**
     * Quita ÚNICAMENTE un texto específico (con su guión pegado) de una canción,
     * conservando el resto del nombre intacto (con opción de aplicar Title Case exacto).
     */
    public static CleanResult removeSpecificText(String currentDisplay, String id3Artist, String id3Title,
                                                 String fileName, String targetText,
                                                 boolean wholeWord, boolean keepTitleCase) {
        String baseDisplay = currentDisplay != null ? currentDisplay.trim() : "";
        String cleanA = id3Artist != null && !isUnknownArtist(id3Artist) ? id3Artist.trim() : "";
        String updatedDisp = stripTokenWithSmartDash(baseDisplay, targetText, wholeWord);
        String updatedArtist = cleanA.isEmpty() ? "" : stripTokenWithSmartDash(cleanA, targetText, wholeWord);

        boolean dispChanged = !updatedDisp.equals(baseDisplay);
        boolean artistChanged = !cleanA.isEmpty() && !updatedArtist.equals(cleanA);
        if (!dispChanged && !artistChanged) {
            return new CleanResult(cleanA, baseDisplay, baseDisplay, sanitizeFileName(baseDisplay), false);
        }

        // Normalizar espacios y separador principal " - "
        String work = collapseLeftoverDashes(updatedDisp.replaceAll("\\s{2,}", " ").trim());
        String finalArtist = updatedArtist;
        String finalTitle = work;
        String[] parts = trySplitArtistTitle(work);
        if (parts != null) {
            finalArtist = parts[0].trim();
            finalTitle = parts[1].trim();
        } else if (!finalArtist.isEmpty() && work.toLowerCase(Locale.ROOT).startsWith((finalArtist + " ").toLowerCase(Locale.ROOT))) {
            // Mantiene el artista si no había guión
        } else if (finalTitle.isEmpty()) {
            finalTitle = baseDisplay;
        }

        if (keepTitleCase) {
            finalArtist = finalArtist.isEmpty() ? "" : toStrictTitleCase(collapseLeftoverDashes(finalArtist));
            finalTitle = toStrictTitleCase(collapseLeftoverDashes(finalTitle));
            if (parts != null && !finalArtist.isEmpty() && !finalTitle.isEmpty()) {
                work = finalArtist + " - " + finalTitle;
            } else {
                work = finalTitle;
            }
        } else if (parts != null && !finalArtist.isEmpty() && !finalTitle.isEmpty()) {
            work = finalArtist + " - " + finalTitle;
        }

        String displayName = work.trim();
        if (displayName.isEmpty()) displayName = baseDisplay;
        boolean changed = !displayName.equals(baseDisplay) || artistChanged;
        return new CleanResult(finalArtist, finalTitle, displayName, sanitizeFileName(displayName), changed);
    }

    private static String applyCustomRules(String s, List<String> customRules) {
        if (s == null || s.isEmpty() || customRules == null || customRules.isEmpty()) return s == null ? "" : s;
        String out = s;
        for (String rule : customRules) {
            if (rule == null) continue;
            String r = rule.trim();
            if (r.isEmpty()) continue;
            out = stripTokenWithSmartDash(out, r, true);
        }
        return out;
    }

    private static String cleanPart(String raw, List<String> customRules, boolean isTitle) {
        if (raw == null || raw.trim().isEmpty()) return "";
        String s = stripExtAndCustom(raw, customRules);

        // Procesar paréntesis y corchetes ANTES de reemplazar puntos por espacios
        // para detectar correctamente sitios como [www.sitio.com] o (y2mate.com)
        List<String> keptVariants = new ArrayList<>();
        Matcher m = PAREN_BLOCK_PAT.matcher(s);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String inner = m.group(1) != null ? m.group(1) : m.group(2);
            String innerClean = applyCustomRules(inner, customRules);
            innerClean = innerClean.replace('_', ' ').replaceAll("\\s{2,}", " ").trim();
            if (shouldKeepParenthesis(innerClean)) {
                // Limpiar posibles palabras basura mezcladas dentro de una variante (ej. "(Techo Remix Official Audio)")
                String innerNoJunk = STANDALONE_JUNK.matcher(innerClean).replaceAll(" ")
                        .replace('.', ' ').replaceAll("\\s{2,}", " ").trim();
                if (!innerNoJunk.isEmpty()) {
                    String formattedVar = toStrictTitleCase(innerNoJunk);
                    if (isTitle) {
                        keptVariants.add(formattedVar);
                    } else {
                        m.appendReplacement(sb, Matcher.quoteReplacement(" (" + formattedVar + ") "));
                        continue;
                    }
                }
            }
            m.appendReplacement(sb, " ");
        }
        m.appendTail(sb);
        s = sb.toString();

        // Quitar guiones bajos ANTES de buscar palabras basura (para que \b coincida con _descargar_HD),
        // manteniendo puntos hasta quitar dominios como y2mate.com o www.sitio.com
        s = s.replace('_', ' ');
        s = STANDALONE_JUNK.matcher(s).replaceAll(" ");
        // Quitar prefijo de número de pista al inicio
        s = LEADING_TRACK_PAT.matcher(s.trim()).replaceFirst("");
        // Ahora sí: ningún punto entre palabras
        s = s.replace('.', ' ');
        // Quitar paréntesis vacíos o símbolos colgantes
        s = s.replaceAll("[()\\[\\]]+", " ");
        s = s.replaceAll("\\s{2,}", " ");
        s = s.replaceAll("^[\\s\\-–—,:;]+|[\\s\\-–—,:;]+$", "").trim();

        String formatted = toStrictTitleCase(s);

        if (isTitle && !keptVariants.isEmpty()) {
            StringBuilder out = new StringBuilder(formatted);
            for (String v : keptVariants) {
                if (!v.isEmpty()) {
                    // Evita duplicar la misma variante
                    String tag = "(" + v + ")";
                    if (!out.toString().toLowerCase(Locale.ROOT).contains(tag.toLowerCase(Locale.ROOT))) {
                        if (out.length() > 0) out.append(' ');
                        out.append(tag);
                    }
                }
            }
            formatted = out.toString().trim();
        }
        return formatted;
    }

    private static boolean shouldKeepParenthesis(String inner) {
        if (inner == null || inner.trim().isEmpty()) return false;
        String t = inner.trim();
        if (PURE_JUNK_PAREN.matcher(t).matches()) return false;
        // Si trae palabra clave de versión/remix/en vivo/acústico/feat, SIEMPRE conservar
        if (VARIANT_KEYWORDS.matcher(t).find()) return true;
        // Si contiene basura de descarga explícita, descartar
        if (JUNK_INNER_KEYWORDS.matcher(t).find()) return false;
        // Si hay duda entre borrar o conservar, ¡CONSERVAR!
        return true;
    }

    private static String[] trySplitArtistTitle(String base) {
        if (base == null || base.trim().isEmpty()) return null;
        String normalized = base.replace('_', ' ');
        // Acepta " - ", " – ", " — "
        Matcher sm = SEPARATORS_PAT.matcher(normalized);
        if (sm.find()) {
            String left = normalized.substring(0, sm.start()).trim();
            String right = normalized.substring(sm.end()).trim();
            if (!left.isEmpty() && !right.isEmpty()) {
                return new String[]{left, right};
            }
        }
        // También soporta "Bryan-Adams" o "Artist-Title" solo si hay exactamente 1 guión claro y palabras a ambos lados
        int dashIdx = normalized.indexOf('-');
        if (dashIdx > 1 && dashIdx < normalized.length() - 2 && normalized.indexOf('-', dashIdx + 1) < 0) {
            String left = normalized.substring(0, dashIdx).trim();
            String right = normalized.substring(dashIdx + 1).trim();
            if (!left.isEmpty() && !right.isEmpty()) {
                return new String[]{left, right};
            }
        }
        return null;
    }

    /**
     * Regla estricta: TODA palabra empieza con Mayúscula y el resto va en minúscula.
     * Ej: "please FOR give me (TECHO remix)" -> "Please For Give Me (Techo Remix)".
     */
    public static String toStrictTitleCase(String input) {
        if (input == null || input.isEmpty()) return "";
        StringBuilder sb = new StringBuilder(input.length());
        boolean startOfWord = true;
        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            if (Character.isLetter(c)) {
                if (startOfWord) {
                    sb.append(Character.toUpperCase(c));
                    startOfWord = false;
                } else {
                    sb.append(Character.toLowerCase(c));
                }
            } else if (Character.isDigit(c)) {
                sb.append(c);
                startOfWord = false;
            } else {
                sb.append(c);
                // Tras espacio, guión, paréntesis, apóstrofe o barra comienza nueva palabra
                if (c == ' ' || c == '-' || c == '(' || c == ')' || c == '[' || c == ']'
                        || c == '/' || c == '&' || c == '+' || c == ',' || c == ':') {
                    startOfWord = true;
                }
            }
        }
        return sb.toString().replaceAll("\\s{2,}", " ").trim();
    }

    public static String sanitizeFileName(String name) {
        if (name == null) return "Audio";
        String s = name.replaceAll("[\\\\/:*?\"<>|]", " ").replaceAll("\\s{2,}", " ").trim();
        s = s.replaceAll("[. ]+$", "");
        if (s.length() > 120) s = s.substring(0, 120).trim();
        return s.isEmpty() ? "Audio" : s;
    }

    private static boolean equalsLoose(String a, String b) {
        if (a == null || b == null) return false;
        return normalizeMatchKey(a).equals(normalizeMatchKey(b));
    }

    public static String normalizeMatchKey(String s) {
        if (s == null) return "";
        String lower = s.trim().toLowerCase(Locale.ROOT);
        lower = lower.replace('á', 'a').replace('é', 'e').replace('í', 'i')
                .replace('ó', 'o').replace('ú', 'u').replace('ü', 'u').replace('ñ', 'n');
        return lower.replaceAll("[^a-z0-9]+", "");
    }

    /** Clave estable para re-asociar canciones incluso si Android cambia sus IDs tras reinstalar. */
    public static String buildStableSongKey(String displayName, long durationMs) {
        long sec = Math.max(0L, durationMs / 1000L);
        return normalizeMatchKey(displayName) + "|" + sec;
    }

    /** Detecta canciones que quedaron con el mismo nombre limpio (nunca borra ni fusiona). */
    public static List<DuplicateEntry> findPostCleanDuplicates(List<String> cleanNames, List<Long> songIds) {
        Map<String, List<Long>> groups = new HashMap<>();
        Map<String, String> label = new HashMap<>();
        int n = Math.min(cleanNames.size(), songIds.size());
        for (int i = 0; i < n; i++) {
            String name = cleanNames.get(i);
            String key = normalizeMatchKey(name);
            if (key.length() < 2) continue;
            List<Long> ids = groups.get(key);
            if (ids == null) {
                ids = new ArrayList<>();
                groups.put(key, ids);
                label.put(key, name);
            }
            ids.add(songIds.get(i));
        }
        List<DuplicateEntry> out = new ArrayList<>();
        for (Map.Entry<String, List<Long>> e : groups.entrySet()) {
            if (e.getValue().size() >= 2) {
                out.add(new DuplicateEntry(label.get(e.getKey()), e.getValue()));
            }
        }
        return out;
    }

    /** Comparador alfabético: primero Intérprete (natural), luego Título (natural). */
    public static int compareByArtistThenTitle(String aDisplay, String aArtist, String bDisplay, String bArtist) {
        String arA = extractSortArtist(aDisplay, aArtist);
        String arB = extractSortArtist(bDisplay, bArtist);
        int c = Song.compareNatural(arA, arB);
        if (c != 0) return c;
        return Song.compareNatural(extractSortTitle(aDisplay), extractSortTitle(bDisplay));
    }

    private static String extractSortArtist(String display, String fallbackArtist) {
        if (display != null) {
            int sep = display.indexOf(" - ");
            if (sep > 0) return display.substring(0, sep).trim();
        }
        return !isUnknownArtist(fallbackArtist) ? fallbackArtist.trim() : (display != null ? display.trim() : "");
    }

    private static String extractSortTitle(String display) {
        if (display == null) return "";
        int sep = display.indexOf(" - ");
        if (sep > 0 && sep + 3 < display.length()) return display.substring(sep + 3).trim();
        return display.trim();
    }

    /** Parseo/serialización sencilla de reglas personalizadas separadas por salto de línea. */
    public static List<String> parseCustomRules(String raw) {
        List<String> out = new ArrayList<>();
        if (raw == null || raw.trim().isEmpty()) return out;
        Set<String> seen = new HashSet<>();
        for (String line : raw.replace("\r\n", "\n").replace('\r', '\n').split("\n")) {
            String t = line.trim();
            if (!t.isEmpty() && seen.add(t.toLowerCase(Locale.ROOT))) {
                out.add(t);
            }
        }
        return out;
    }

    public static String joinCustomRules(List<String> rules) {
        if (rules == null || rules.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < rules.size(); i++) {
            String t = rules.get(i) != null ? rules.get(i).trim() : "";
            if (t.isEmpty()) continue;
            if (sb.length() > 0) sb.append('\n');
            sb.append(t);
        }
        return sb.toString();
    }
}
