package com.otbm.music;

import android.content.Context;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Registro interno ligero para diagnosticar errores de archivos o reproducción.
 * Guarda hasta 120 líneas localmente en el teléfono (nunca envía nada por internet).
 */
public class AppLog {
    private static final String LOG_FILE = "otbm_errors.log";
    private static final int MAX_LINES = 120;
    private static final SimpleDateFormat FMT = new SimpleDateFormat("dd/MM HH:mm:ss", Locale.US);

    public static synchronized void log(Context ctx, String tag, String message) {
        if (ctx == null || message == null) return;
        try {
            List<String> lines = readAll(ctx);
            String entry = "[" + FMT.format(new Date()) + "] " + tag + ": " + message;
            lines.add(entry);
            while (lines.size() > MAX_LINES) {
                lines.remove(0);
            }
            File f = new File(ctx.getFilesDir(), LOG_FILE);
            try (FileWriter fw = new FileWriter(f, false)) {
                for (String l : lines) {
                    fw.write(l);
                    fw.write('\n');
                }
            }
        } catch (Exception ignored) {}
    }

    public static synchronized List<String> readAll(Context ctx) {
        List<String> lines = new ArrayList<>();
        if (ctx == null) return lines;
        File f = new File(ctx.getFilesDir(), LOG_FILE);
        if (!f.exists()) return lines;
        try (BufferedReader br = new BufferedReader(new FileReader(f))) {
            String line;
            while ((line = br.readLine()) != null) {
                if (!line.trim().isEmpty()) lines.add(line);
            }
        } catch (Exception ignored) {}
        return lines;
    }

    public static synchronized String readAsText(Context ctx) {
        List<String> lines = readAll(ctx);
        if (lines.isEmpty()) return "Sin errores registrados.";
        StringBuilder sb = new StringBuilder();
        for (int i = lines.size() - 1; i >= 0; i--) {
            sb.append(lines.get(i)).append('\n');
        }
        return sb.toString().trim();
    }

    public static synchronized void clear(Context ctx) {
        if (ctx == null) return;
        try {
            File f = new File(ctx.getFilesDir(), LOG_FILE);
            if (f.exists()) f.delete();
        } catch (Exception ignored) {}
    }
}
