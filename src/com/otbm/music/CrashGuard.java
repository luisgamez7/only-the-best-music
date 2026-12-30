package com.otbm.music;

import android.content.Context;
import android.os.Build;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Guardián global contra cierres inesperados (v4.8):
 * - Captura cualquier fallo no controlado y lo guarda en disco (otbm_last_crash.txt + AppLog).
 * - Permite mostrar un aviso claro con botón «Copiar error» al volver a abrir la app.
 * - Incluye formateador puro de texto para pruebas unitarias JVM.
 */
public final class CrashGuard {

    private static final String CRASH_FILE = "otbm_last_crash.txt";
    private static final int MAX_REPORT_CHARS = 3500;
    private static final AtomicBoolean INSTALLED = new AtomicBoolean(false);
    private static final AtomicBoolean HANDLING = new AtomicBoolean(false);
    private static final SimpleDateFormat FMT = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US);

    private CrashGuard() {}

    public static void install(Context context) {
        if (context == null) return;
        final Context appCtx = context.getApplicationContext();
        if (!INSTALLED.compareAndSet(false, true)) return;

        final Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            @Override
            public void uncaughtException(Thread thread, Throwable throwable) {
                if (HANDLING.compareAndSet(false, true)) {
                    try {
                        String report = formatCrashReport(
                                thread != null ? thread.getName() : "unknown",
                                throwable,
                                "4.8",
                                Build.MANUFACTURER + " " + Build.MODEL + " (Android " + Build.VERSION.RELEASE + ", API " + Build.VERSION.SDK_INT + ")");
                        savePendingCrashReport(appCtx, report);
                        AppLog.log(appCtx, "CRASH", firstLineSummary(throwable));
                    } catch (Throwable ignored) {
                    } finally {
                        HANDLING.set(false);
                    }
                }
                if (previous != null) {
                    previous.uncaughtException(thread, throwable);
                }
            }
        });
    }

    public static void recordHandledError(Context context, String tag, Throwable t) {
        if (context == null || t == null) return;
        try {
            AppLog.log(context.getApplicationContext(), tag, firstLineSummary(t));
        } catch (Throwable ignored) {}
    }

    public static String firstLineSummary(Throwable t) {
        if (t == null) return "Error desconocido";
        String type = t.getClass().getSimpleName();
        String msg = t.getMessage();
        if (msg == null || msg.trim().isEmpty()) return type;
        msg = msg.replace('\n', ' ').replace('\r', ' ').trim();
        if (msg.length() > 180) msg = msg.substring(0, 177) + "…";
        return type + ": " + msg;
    }

    public static String formatCrashReport(String threadName, Throwable t, String appVersion, String deviceInfo) {
        StringBuilder sb = new StringBuilder();
        sb.append("Only The Best Music v").append(appVersion != null ? appVersion : "?").append('\n');
        sb.append("Fecha: ").append(FMT.format(new Date())).append('\n');
        if (deviceInfo != null && !deviceInfo.trim().isEmpty()) {
            sb.append("Equipo: ").append(deviceInfo.trim()).append('\n');
        }
        sb.append("Hilo: ").append(threadName != null && !threadName.isEmpty() ? threadName : "desconocido").append('\n');
        sb.append("Resumen: ").append(firstLineSummary(t)).append("\n\n");
        if (t != null) {
            StringWriter sw = new StringWriter();
            PrintWriter pw = new PrintWriter(sw);
            t.printStackTrace(pw);
            pw.flush();
            sb.append(sw.toString());
        }
        String out = sb.toString();
        if (out.length() > MAX_REPORT_CHARS) {
            out = out.substring(0, MAX_REPORT_CHARS) + "\n…(recortado)";
        }
        return out;
    }

    private static synchronized void savePendingCrashReport(Context ctx, String report) {
        if (ctx == null || report == null || report.isEmpty()) return;
        File f = new File(ctx.getFilesDir(), CRASH_FILE);
        try (FileWriter fw = new FileWriter(f, false)) {
            fw.write(report);
            fw.flush();
        } catch (Throwable ignored) {}
    }

    public static synchronized String getPendingCrashReport(Context ctx) {
        if (ctx == null) return null;
        File f = new File(ctx.getFilesDir(), CRASH_FILE);
        if (!f.exists() || f.length() == 0) return null;
        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(new FileReader(f))) {
            String line;
            while ((line = br.readLine()) != null) {
                sb.append(line).append('\n');
            }
        } catch (Throwable ignored) {
            return null;
        }
        String res = sb.toString().trim();
        return res.isEmpty() ? null : res;
    }

    public static synchronized void clearPendingCrashReport(Context ctx) {
        if (ctx == null) return;
        try {
            File f = new File(ctx.getFilesDir(), CRASH_FILE);
            if (f.exists()) f.delete();
        } catch (Throwable ignored) {}
    }
}
