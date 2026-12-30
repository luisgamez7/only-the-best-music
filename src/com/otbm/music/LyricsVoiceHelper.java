package com.otbm.music;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Etiquetas invisibles de voz para duetos (Hombre / Mujer / Juntos) en letras sincronizadas (v4.7).
 * Mantiene compatibilidad total con .lrc y oculta siempre las marcas al usuario.
 */
public final class LyricsVoiceHelper {

    public static final int VOICE_NONE = 0;
    public static final int VOICE_MALE = 1;
    public static final int VOICE_FEMALE = 2;
    public static final int VOICE_BOTH = 3;

    public static final int DEFAULT_MALE_COLOR = 0xFF4FC3F7;   // Azul celeste
    public static final int DEFAULT_FEMALE_COLOR = 0xFFF48FB1; // Rosa
    public static final int DEFAULT_BOTH_COLOR = 0xFFCE93D8;   // Morado suave

    private static final Pattern TAG_PAT = Pattern.compile("^\\s*(?:\\{([HMDhmd])\\}|([vV][123]):)\\s*");
    private static final Pattern ANY_INLINE_TAG_PAT = Pattern.compile("(?i)\\{[HMD]\\}\\s*|\\bv[123]:\\s*");

    private LyricsVoiceHelper() {}

    public static int parseVoice(String text) {
        if (text == null || text.isEmpty()) return VOICE_NONE;
        Matcher m = TAG_PAT.matcher(text);
        if (!m.find()) return VOICE_NONE;
        String brace = m.group(1);
        if (brace != null) {
            char c = Character.toUpperCase(brace.charAt(0));
            if (c == 'H') return VOICE_MALE;
            if (c == 'M') return VOICE_FEMALE;
            if (c == 'D') return VOICE_BOTH;
        }
        String v = m.group(2);
        if (v != null) {
            String vl = v.toLowerCase();
            if ("v1".equals(vl)) return VOICE_MALE;
            if ("v2".equals(vl)) return VOICE_FEMALE;
            if ("v3".equals(vl)) return VOICE_BOTH;
        }
        return VOICE_NONE;
    }

    public static String stripVoiceTag(String text) {
        if (text == null || text.isEmpty()) return "";
        return TAG_PAT.matcher(text).replaceFirst("").trim();
    }

    public static String applyVoiceTag(String text, int voice) {
        String clean = stripVoiceTag(text);
        if (voice == VOICE_MALE) return "{H}" + clean;
        if (voice == VOICE_FEMALE) return "{M}" + clean;
        if (voice == VOICE_BOTH) return "{D}" + clean;
        return clean;
    }

    public static String stripAllVoiceTagsForExport(String rawLrc) {
        if (rawLrc == null || rawLrc.isEmpty()) return "";
        return ANY_INLINE_TAG_PAT.matcher(rawLrc).replaceAll("");
    }

    public static String getVoicePrefixCode(int voice) {
        if (voice == VOICE_MALE) return "{H}";
        if (voice == VOICE_FEMALE) return "{M}";
        if (voice == VOICE_BOTH) return "{D}";
        return "";
    }

    public static String getVoiceLabel(int voice) {
        if (voice == VOICE_MALE) return "🔵 Hombre";
        if (voice == VOICE_FEMALE) return "🌸 Mujer";
        if (voice == VOICE_BOTH) return "🟣 Juntos";
        return "⚪ Normal";
    }

    public static int withAlpha(int color, int alpha) {
        return (Math.max(0, Math.min(255, alpha)) << 24) | (color & 0x00FFFFFF);
    }
}
