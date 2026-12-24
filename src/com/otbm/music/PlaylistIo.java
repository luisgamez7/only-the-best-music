package com.otbm.music;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Importa y exporta listas de reproducción reales en formatos M3U / M3U8 y PLS
 * (compatibles con VLC y Windows Media Player).
 */
public class PlaylistIo {

    public static void writeM3u(OutputStream out, List<Song> songs) throws IOException {
        StringBuilder sb = new StringBuilder();
        sb.append("#EXTM3U\n");
        for (Song s : songs) {
            long sec = Math.max(0, s.durationMs / 1000L);
            sb.append("#EXTINF:").append(sec).append(',').append(s.artist).append(" - ").append(s.title).append('\n');
            if (!s.path.isEmpty()) {
                sb.append(s.path).append('\n');
            } else if (s.contentUri != null) {
                sb.append(s.contentUri.toString()).append('\n');
            }
        }
        out.write(sb.toString().getBytes(StandardCharsets.UTF_8));
        out.flush();
    }

    public static void writePls(OutputStream out, List<Song> songs) throws IOException {
        StringBuilder sb = new StringBuilder();
        sb.append("[playlist]\n");
        for (int i = 0; i < songs.size(); i++) {
            Song s = songs.get(i);
            int n = i + 1;
            String ref = !s.path.isEmpty() ? s.path : (s.contentUri != null ? s.contentUri.toString() : "");
            long sec = Math.max(0, s.durationMs / 1000L);
            sb.append("File").append(n).append('=').append(ref).append('\n');
            sb.append("Title").append(n).append('=').append(s.title).append('\n');
            sb.append("Length").append(n).append('=').append(sec).append('\n');
        }
        sb.append("NumberOfEntries=").append(songs.size()).append('\n');
        sb.append("Version=2\n");
        out.write(sb.toString().getBytes(StandardCharsets.UTF_8));
        out.flush();
    }

    /**
     * Empareja las líneas de un archivo .m3u / .m3u8 / .pls con las canciones de la biblioteca.
     */
    public static List<Song> parseAndMatch(InputStream in, List<Song> library) throws IOException {
        Map<String, Song> byPath = new HashMap<>();
        Map<String, Song> byFileName = new HashMap<>();
        Map<String, Song> byTitle = new HashMap<>();
        for (Song s : library) {
            if (!s.path.isEmpty()) {
                byPath.put(s.path.toLowerCase(Locale.ROOT), s);
                int slash = s.path.lastIndexOf('/');
                String fn = slash >= 0 ? s.path.substring(slash + 1) : s.path;
                byFileName.put(fn.toLowerCase(Locale.ROOT), s);
            }
            byTitle.put(s.title.toLowerCase(Locale.ROOT), s);
            byTitle.put(s.originalTitle.toLowerCase(Locale.ROOT), s);
        }

        List<Song> matched = new ArrayList<>();
        BufferedReader br = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
        String line;
        while ((line = br.readLine()) != null) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) continue;

            // Formato PLS: File1=/ruta/cancion.mp3
            if (trimmed.toLowerCase(Locale.ROOT).startsWith("file") && trimmed.contains("=")) {
                int eq = trimmed.indexOf('=');
                trimmed = trimmed.substring(eq + 1).trim();
            } else if (trimmed.startsWith("#") || trimmed.startsWith("[")
                    || trimmed.toLowerCase(Locale.ROOT).startsWith("title")
                    || trimmed.toLowerCase(Locale.ROOT).startsWith("length")
                    || trimmed.toLowerCase(Locale.ROOT).startsWith("numberofentries")
                    || trimmed.toLowerCase(Locale.ROOT).startsWith("version=")) {
                continue;
            }

            Song found = matchLine(trimmed, byPath, byFileName, byTitle);
            if (found != null && !matched.contains(found)) {
                matched.add(found);
            }
        }
        return matched;
    }

    private static Song matchLine(String ref, Map<String, Song> byPath,
                                  Map<String, Song> byFileName, Map<String, Song> byTitle) {
        String norm = ref.replace('\\', '/').toLowerCase(Locale.ROOT);
        Song s = byPath.get(norm);
        if (s != null) return s;

        int slash = norm.lastIndexOf('/');
        String fn = slash >= 0 ? norm.substring(slash + 1) : norm;
        s = byFileName.get(fn);
        if (s != null) return s;

        int dot = fn.lastIndexOf('.');
        String base = dot > 0 ? fn.substring(0, dot) : fn;
        return byTitle.get(base);
    }
}
