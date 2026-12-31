package com.otbm.music;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Build;
import android.os.IBinder;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Servicio en segundo plano de descargas (v5.2):
 * - Continúa descargando aunque salgas de la app o apagues la pantalla.
 * - Soporta HTTP Range para pausar, reanudar y continuar tras cortes de conexión sin empezar de cero.
 * - Recorta fragmentos y convierte a MP4 / M4A / WAV / MP3 con formato Title Case y etiquetas ID3.
 */
public class DownloadService extends Service {

    public static final String CHANNEL_ID = "otbm_downloads_ch";
    private static final int NOTIF_ID = 4201;

    public static final String ACTION_ENQUEUE = "com.otbm.music.DL_ENQUEUE";
    public static final String ACTION_PAUSE = "com.otbm.music.DL_PAUSE";
    public static final String ACTION_RESUME = "com.otbm.music.DL_RESUME";
    public static final String ACTION_CANCEL = "com.otbm.music.DL_CANCEL";
    public static final String EXTRA_TASK_ID = "task_id";

    public interface QueueListener {
        void onQueueUpdated(List<DownloadManagerStore.DownloadTask> queue,
                            List<DownloadManagerStore.DownloadTask> history);
    }

    private static final CopyOnWriteArrayList<QueueListener> listeners = new CopyOnWriteArrayList<>();
    private static final List<DownloadManagerStore.DownloadTask> activeQueue = new ArrayList<>();
    private static final List<DownloadManagerStore.DownloadTask> historyList = new ArrayList<>();
    private static final Object LOCK = new Object();

    private volatile boolean workerRunning = false;
    private volatile String currentTaskId = "";
    private final AtomicBoolean currentPaused = new AtomicBoolean(false);
    private final AtomicBoolean currentCancelled = new AtomicBoolean(false);

    public static void addListener(QueueListener l) {
        if (l != null && !listeners.contains(l)) listeners.add(l);
    }

    public static void removeListener(QueueListener l) {
        listeners.remove(l);
    }

    public static List<DownloadManagerStore.DownloadTask> getQueueSnapshot(Context ctx) {
        ensureLoaded(ctx);
        synchronized (LOCK) {
            return new ArrayList<>(activeQueue);
        }
    }

    public static List<DownloadManagerStore.DownloadTask> getHistorySnapshot(Context ctx) {
        ensureLoaded(ctx);
        synchronized (LOCK) {
            return new ArrayList<>(historyList);
        }
    }

    public static void enqueueTask(Context ctx, DownloadManagerStore.DownloadTask task) {
        ensureLoaded(ctx);
        synchronized (LOCK) {
            activeQueue.add(0, task);
            saveStores(ctx);
        }
        notifyListeners();
        Intent i = new Intent(ctx, DownloadService.class);
        i.setAction(ACTION_ENQUEUE);
        startCompat(ctx, i);
    }

    public static void sendControl(Context ctx, String action, String taskId) {
        Intent i = new Intent(ctx, DownloadService.class);
        i.setAction(action);
        i.putExtra(EXTRA_TASK_ID, taskId);
        try {
            ctx.startService(i);
        } catch (Throwable ignored) {
            startCompat(ctx, i);
        }
    }

    public static void removeHistoryItem(Context ctx, String taskId, boolean deleteFile) {
        ensureLoaded(ctx);
        DownloadManagerStore.DownloadTask removed = null;
        synchronized (LOCK) {
            for (int i = historyList.size() - 1; i >= 0; i--) {
                if (historyList.get(i).id.equals(taskId)) {
                    removed = historyList.remove(i);
                    break;
                }
            }
            saveStores(ctx);
        }
        if (deleteFile && removed != null) {
            try {
                if (removed.savedUri != null && !removed.savedUri.isEmpty()) {
                    ctx.getContentResolver().delete(Uri.parse(removed.savedUri), null, null);
                }
            } catch (Throwable ignored) {}
        }
        notifyListeners();
    }

    private static boolean loadedOnce = false;
    private static void ensureLoaded(Context ctx) {
        if (loadedOnce || ctx == null) return;
        synchronized (LOCK) {
            if (loadedOnce) return;
            Prefs p = new Prefs(ctx);
            activeQueue.clear();
            activeQueue.addAll(DownloadManagerStore.deserialize(p.getDownloadQueueJson()));
            historyList.clear();
            historyList.addAll(DownloadManagerStore.deserialize(p.getDownloadHistoryJson()));
            loadedOnce = true;
        }
    }

    private static void saveStores(Context ctx) {
        if (ctx == null) return;
        try {
            Prefs p = new Prefs(ctx);
            p.setDownloadQueueJson(DownloadManagerStore.serialize(activeQueue));
            p.setDownloadHistoryJson(DownloadManagerStore.serialize(historyList));
        } catch (Throwable ignored) {}
    }

    private static void notifyListeners() {
        final List<DownloadManagerStore.DownloadTask> qSnap;
        final List<DownloadManagerStore.DownloadTask> hSnap;
        synchronized (LOCK) {
            qSnap = new ArrayList<>(activeQueue);
            hSnap = new ArrayList<>(historyList);
        }
        AppExecutors.main(new Runnable() {
            @Override public void run() {
                for (QueueListener l : listeners) {
                    try { l.onQueueUpdated(qSnap, hSnap); } catch (Throwable ignored) {}
                }
            }
        });
    }

    private static void startCompat(Context ctx, Intent i) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ctx.startForegroundService(i);
            } else {
                ctx.startService(i);
            }
        } catch (Throwable ignored) {}
    }

    @Override
    public void onCreate() {
        super.onCreate();
        ensureChannel();
        ensureLoaded(this);
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        ensureLoaded(this);
        String act = intent != null ? intent.getAction() : ACTION_ENQUEUE;
        String tid = intent != null ? intent.getStringExtra(EXTRA_TASK_ID) : "";

        if (ACTION_PAUSE.equals(act) && tid != null) {
            synchronized (LOCK) {
                for (DownloadManagerStore.DownloadTask t : activeQueue) {
                    if (t.id.equals(tid)) {
                        t.status = DownloadManagerStore.STATUS_PAUSED;
                        if (tid.equals(currentTaskId)) currentPaused.set(true);
                        break;
                    }
                }
                saveStores(this);
            }
            notifyListeners();
        } else if (ACTION_CANCEL.equals(act) && tid != null) {
            synchronized (LOCK) {
                for (int i = activeQueue.size() - 1; i >= 0; i--) {
                    DownloadManagerStore.DownloadTask t = activeQueue.get(i);
                    if (t.id.equals(tid)) {
                        if (tid.equals(currentTaskId)) currentCancelled.set(true);
                        if (t.tempFilePath != null && !t.tempFilePath.isEmpty()) {
                            try { new File(t.tempFilePath).delete(); } catch (Throwable ignored) {}
                        }
                        t.status = DownloadManagerStore.STATUS_CANCELLED;
                        activeQueue.remove(i);
                        break;
                    }
                }
                saveStores(this);
            }
            notifyListeners();
        } else if (ACTION_RESUME.equals(act) && tid != null) {
            synchronized (LOCK) {
                for (DownloadManagerStore.DownloadTask t : activeQueue) {
                    if (t.id.equals(tid)) {
                        t.status = DownloadManagerStore.STATUS_PENDING;
                        t.errorMsg = "";
                        break;
                    }
                }
                saveStores(this);
            }
            notifyListeners();
        }

        if (!workerRunning) {
            startWorker();
        }
        return START_NOT_STICKY;
    }

    private void startForegroundCompat(Notification n) {
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
            } else {
                startForeground(NOTIF_ID, n);
            }
        } catch (Throwable ignored) {}
    }

    private void startWorker() {
        workerRunning = true;
        startForegroundCompat(buildNotification("Preparando descargas…", 0, true));
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    while (true) {
                        DownloadManagerStore.DownloadTask next = null;
                        synchronized (LOCK) {
                            for (DownloadManagerStore.DownloadTask t : activeQueue) {
                                if (t.status == DownloadManagerStore.STATUS_PENDING) {
                                    next = t;
                                    t.status = DownloadManagerStore.STATUS_RUNNING;
                                    break;
                                }
                            }
                            saveStores(DownloadService.this);
                        }
                        if (next == null) break;
                        currentTaskId = next.id;
                        currentPaused.set(false);
                        currentCancelled.set(false);
                        notifyListeners();
                        executeTask(next);
                        currentTaskId = "";
                        saveStores(DownloadService.this);
                        notifyListeners();
                    }
                } finally {
                    workerRunning = false;
                    try { stopForeground(true); } catch (Throwable ignored) {}
                    stopSelf();
                }
            }
        }).start();
    }

    private void executeTask(DownloadManagerStore.DownloadTask task) {
        File partFile = (task.tempFilePath != null && !task.tempFilePath.isEmpty())
                ? new File(task.tempFilePath)
                : new File(getCacheDir(), "dl_" + task.id + "." + task.srcExt + ".part");
        task.tempFilePath = partFile.getAbsolutePath();

        HttpURLConnection conn = null;
        RandomAccessFile raf = null;
        try {
            long existing = partFile.exists() ? partFile.length() : 0L;
            task.downloadedBytes = existing;

            URL url = new URL(task.url);
            conn = (HttpURLConnection) url.openConnection();
            conn.setInstanceFollowRedirects(true);
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(20000);
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36 Chrome/120.0 Mobile Safari/537.36");
            if (existing > 0) {
                conn.setRequestProperty("Range", "bytes=" + existing + "-");
            }

            int code = conn.getResponseCode();
            if (code == 416) {
                // Archivo temporal ya estaba completo
                existing = partFile.length();
                task.totalBytes = existing;
            } else if (code >= 400) {
                task.status = DownloadManagerStore.STATUS_ERROR;
                task.errorMsg = "HTTP " + code;
                return;
            } else {
                boolean resumed = (code == 206 && existing > 0);
                if (!resumed && existing > 0) {
                    // Servidor no soporta Range: reiniciar limpio
                    existing = 0L;
                    task.downloadedBytes = 0L;
                }
                long len = conn.getContentLengthLong();
                if (len > 0) {
                    task.totalBytes = resumed ? (existing + len) : len;
                }
                raf = new RandomAccessFile(partFile, "rw");
                if (resumed) raf.seek(existing);
                else raf.setLength(0);

                try (InputStream is = conn.getInputStream()) {
                    byte[] buf = new byte[16384];
                    int n;
                    long lastUiMs = 0L;
                    while ((n = is.read(buf)) > 0) {
                        if (currentCancelled.get()) {
                            partFile.delete();
                            task.status = DownloadManagerStore.STATUS_CANCELLED;
                            return;
                        }
                        if (currentPaused.get()) {
                            task.status = DownloadManagerStore.STATUS_PAUSED;
                            return;
                        }
                        raf.write(buf, 0, n);
                        task.downloadedBytes += n;
                        long now = System.currentTimeMillis();
                        if (now - lastUiMs > 350L) {
                            lastUiMs = now;
                            int pct = task.progressPercent();
                            updateNotification(task.title, pct, task.totalBytes <= 0);
                            notifyListeners();
                        }
                    }
                }
            }
            if (raf != null) { raf.close(); raf = null; }
            if (conn != null) { conn.disconnect(); conn = null; }

            // Procesar salida (recorte, extracción de audio, formato exacto Title Case + etiquetas ID3)
            updateNotification("Guardando: " + task.title, 96, false);
            Prefs prefs = new Prefs(this);
            String relFolder = prefs.getMediaOutputRelPath();
            long realDurMs = probeDurationMs(partFile);

            MediaClipEngine.ClipOutput out;
            boolean needAudio = task.extractAudio || !LinkAnalyzer.isVideoExtension(task.outExt);
            if (needAudio) {
                out = MediaClipEngine.processAudio(
                        this, Uri.fromFile(partFile), partFile.getAbsolutePath(),
                        task.srcExt, Math.max(realDurMs, task.endMs), task.title,
                        task.startMs, task.endMs, !task.isFragment,
                        task.outExt, task.audioBitrateKbps, 0, 0, relFolder,
                        currentCancelled, null);
            } else {
                out = MediaClipEngine.trimVideoMp4(
                        this, Uri.fromFile(partFile), partFile.getAbsolutePath(),
                        task.title, task.startMs, task.endMs, !task.isFragment,
                        relFolder, currentCancelled, null);
            }

            try { partFile.delete(); } catch (Throwable ignored) {}
            task.savedUri = out.uri != null ? out.uri.toString() : "";
            task.savedPath = out.displayPath;
            task.downloadedBytes = out.sizeBytes;
            task.totalBytes = out.sizeBytes;
            task.status = DownloadManagerStore.STATUS_DONE;

            synchronized (LOCK) {
                activeQueue.remove(task);
                historyList.add(0, task);
                while (historyList.size() > 60) historyList.remove(historyList.size() - 1);
            }
            notifyFinished(task.title, out.displayPath);
        } catch (Throwable t) {
            task.status = currentPaused.get() ? DownloadManagerStore.STATUS_PAUSED : DownloadManagerStore.STATUS_ERROR;
            task.errorMsg = "Se cortó la conexión (puedes reanudar)";
        } finally {
            try { if (raf != null) raf.close(); } catch (Throwable ignored) {}
            if (conn != null) try { conn.disconnect(); } catch (Throwable ignored) {}
        }
    }

    private long probeDurationMs(File f) {
        MediaMetadataRetriever mmr = new MediaMetadataRetriever();
        try {
            mmr.setDataSource(f.getAbsolutePath());
            String d = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
            if (d != null) return Long.parseLong(d);
        } catch (Throwable ignored) {
        } finally {
            try { mmr.release(); } catch (Throwable ignored) {}
        }
        return 0L;
    }

    private void ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null && nm.getNotificationChannel(CHANNEL_ID) == null) {
                NotificationChannel ch = new NotificationChannel(CHANNEL_ID, "Descargas", NotificationManager.IMPORTANCE_LOW);
                ch.setDescription("Progreso de descargas de Only The Best Music");
                nm.createNotificationChannel(ch);
            }
        }
    }

    private Notification buildNotification(String title, int pct, boolean indeterminate) {
        Intent pi = new Intent(this, DownloadActivity.class);
        PendingIntent pIntent = PendingIntent.getActivity(this, 0, pi,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        b.setContentTitle("Only The Best Music")
                .setContentText(title)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setProgress(100, pct, indeterminate)
                .setContentIntent(pIntent)
                .setOngoing(true);
        return b.build();
    }

    private void updateNotification(String title, int pct, boolean indeterminate) {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.notify(NOTIF_ID, buildNotification(title, pct, indeterminate));
        } catch (Throwable ignored) {}
    }

    private void notifyFinished(String title, String path) {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm == null) return;
            Intent pi = new Intent(this, DownloadActivity.class);
            PendingIntent pIntent = PendingIntent.getActivity(this, 1, pi,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            Notification.Builder b = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                    ? new Notification.Builder(this, CHANNEL_ID)
                    : new Notification.Builder(this);
            b.setContentTitle("Descarga completada ✓")
                    .setContentText(title + " → " + path)
                    .setSmallIcon(android.R.drawable.stat_sys_download_done)
                    .setContentIntent(pIntent)
                    .setAutoCancel(true);
            nm.notify(NOTIF_ID + 1, b.build());
        } catch (Throwable ignored) {}
    }
}
