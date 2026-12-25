package com.otbm.music;

import java.text.Normalizer;
import java.util.Locale;

/**
 * Búsqueda inteligente (v3.2 — Bloque 2):
 * - Normaliza tildes, eñes, mayúsculas y signos de puntuación.
 * - Tolera errores de escritura (distancia de Levenshtein por palabra).
 * - Busca frases dentro de letras sincronizadas y extrae el fragmento coincidente.
 */
public class SearchHelper {

    public static String normalize(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        String n = Normalizer.normalize(raw, Normalizer.Form.NFD);
        n = n.replaceAll("\\p{InCombiningDiacriticalMarks}+", "");
        n = n.toLowerCase(Locale.ROOT);
        n = n.replaceAll("[^a-z0-9\\s]", " ");
        n = n.replaceAll("\\s+", " ").trim();
        return n;
    }

    /**
     * Devuelve una puntuación > 0 si la canción coincide (exacta o con tolerancia a errores),
     * o 0 si no coincide. Mientras mayor el número, más relevante es el resultado.
     */
    public static int scoreSong(Song s, String rawQuery) {
        if (s == null) return 0;
        String q = normalize(rawQuery);
        if (q.isEmpty()) return 1;

        String title = normalize(s.title);
        String orig = normalize(s.originalTitle);
        String artist = normalize(s.artist);
        String album = normalize(s.album);
        String genre = normalize(s.genre);
        String folder = normalize(s.folder);

        // Coincidencias exactas / subcadena (máxima prioridad)
        if (title.equals(q) || orig.equals(q)) return 1000;
        if (title.startsWith(q)) return 900;
        if (title.contains(q) || orig.contains(q)) return 800;
        if (artist.contains(q)) return 650;
        if (album.contains(q)) return 520;
        if (genre.contains(q)) return 400;
        if (folder.contains(q)) return 350;

        // Búsqueda difusa palabra por palabra (tolera faltas de ortografía)
        String[] qTokens = q.split(" ");
        String haystack = title + " " + orig + " " + artist + " " + album + " " + genre + " " + folder;
        String[] hTokens = haystack.split(" ");

        int matched = 0;
        int score = 0;
        for (String qt : qTokens) {
            if (qt.isEmpty()) continue;
            int bestTokenScore = 0;
            int maxDist = qt.length() <= 2 ? 0 : (qt.length() <= 5 ? 1 : 2);
            for (String ht : hTokens) {
                if (ht.isEmpty()) continue;
                if (ht.equals(qt)) {
                    bestTokenScore = Math.max(bestTokenScore, 140);
                    break;
                }
                if (ht.startsWith(qt) || (qt.length() >= 3 && ht.contains(qt))) {
                    bestTokenScore = Math.max(bestTokenScore, 110);
                    continue;
                }
                if (maxDist > 0 && Math.abs(ht.length() - qt.length()) <= maxDist) {
                    int dist = levenshtein(qt, ht, maxDist);
                    if (dist <= maxDist) {
                        int fuzzyPts = dist == 1 ? 85 : 60;
                        bestTokenScore = Math.max(bestTokenScore, fuzzyPts);
                    }
                }
            }
            if (bestTokenScore > 0) {
                matched++;
                score += bestTokenScore;
            }
        }

        if (matched == 0) return 0;
        // Requiere que coincidan todas las palabras (o al menos 2 de 3+) para evitar ruido
        if (qTokens.length == 1 && matched == 1) return score;
        if (matched == qTokens.length) return score + 100;
        if (qTokens.length >= 3 && matched >= qTokens.length - 1) return score;
        return 0;
    }

    /**
     * Busca una frase dentro de la letra indexada y devuelve un recorte legible
     * (por ejemplo: "«...tu sonrisa me recuerda...»"), o null si no coincide.
     */
    public static String findLyricSnippet(String rawLyrics, String rawQuery) {
        if (rawLyrics == null || rawLyrics.isEmpty()) return null;
        String q = normalize(rawQuery);
        if (q.length() < 3) return null;

        String[] lines = rawLyrics.split("\\r?\\n");
        String[] qTokens = q.split(" ");
        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) continue;
            String nl = normalize(trimmed);
            if (nl.contains(q)) {
                return trimSnippet(trimmed);
            }
            if (qTokens.length >= 2) {
                int hits = 0;
                for (String qt : qTokens) {
                    if (qt.length() >= 2 && nl.contains(qt)) hits++;
                }
                if (hits == qTokens.length) {
                    return trimSnippet(trimmed);
                }
            }
        }

        // Búsqueda difusa de una palabra clave larga (5+ letras) en letras
        if (qTokens.length == 1 && q.length() >= 5) {
            for (String line : lines) {
                String trimmed = line.trim();
                if (trimmed.isEmpty()) continue;
                String nl = normalize(trimmed);
                for (String w : nl.split(" ")) {
                    if (w.length() >= 4 && Math.abs(w.length() - q.length()) <= 1) {
                        if (levenshtein(q, w, 1) <= 1) {
                            return trimSnippet(trimmed);
                        }
                    }
                }
            }
        }
        return null;
    }

    private static String trimSnippet(String line) {
        String s = line.trim();
        if (s.length() > 64) s = s.substring(0, 61) + "…";
        return "«" + s + "»";
    }

    private static int levenshtein(String a, String b, int maxAllowed) {
        int la = a.length();
        int lb = b.length();
        if (Math.abs(la - lb) > maxAllowed) return maxAllowed + 1;
        int[] prev = new int[lb + 1];
        int[] cur = new int[lb + 1];
        for (int j = 0; j <= lb; j++) prev[j] = j;
        for (int i = 1; i <= la; i++) {
            cur[0] = i;
            int rowMin = cur[0];
            char ca = a.charAt(i - 1);
            for (int j = 1; j <= lb; j++) {
                int cost = ca == b.charAt(j - 1) ? 0 : 1;
                int v = Math.min(Math.min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
                cur[j] = v;
                if (v < rowMin) rowMin = v;
            }
            if (rowMin > maxAllowed) return maxAllowed + 1;
            int[] tmp = prev;
            prev = cur;
            cur = tmp;
        }
        return prev[lb];
    }
}
