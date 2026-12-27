package com.otbm.music;

import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.view.SurfaceView;
import java.io.File;
import java.util.ArrayList;
import org.videolan.libvlc.LibVLC;
import org.videolan.libvlc.Media;
import org.videolan.libvlc.MediaPlayer;
import org.videolan.libvlc.interfaces.IVLCVout;

/**
 * Reproductor de video LibVLC 3.6.5 real (v3.9):
 * Reutiliza la librería que ya viaja en el APK para reproducir MKV (AC3/DTS),
 * AVI, M2TS, MOV, TS, WebM y subtítulos/pistas incrustadas con decodificación HW+SW.
 */
public class VlcVideoHelper {

    public interface Listener {
        void onPlaying();
        void onPaused();
        void onEnded();
        void onError(String message);
        void onVideoSize(int width, int height);
    }

    private static LibVLC sharedVideoVlc;

    private final Context ctx;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private MediaPlayer player;
    private ParcelFileDescriptor activePfd;
    private long lastDurationMs = 0L;
    private boolean released = false;

    public VlcVideoHelper(Context context, Listener listener) {
        this.ctx = context.getApplicationContext();
        this.listener = listener;
    }

    private static synchronized LibVLC getShared(Context ctx) {
        if (sharedVideoVlc != null) return sharedVideoVlc;
        ArrayList<String> opts = new ArrayList<>();
        opts.add(Build.VERSION.SDK_INT >= 28 ? "--aout=aaudio" : "--aout=opensles");
        opts.add("--file-caching=600");
        opts.add("--network-caching=1200");
        opts.add("--no-stats");
        opts.add("--drop-late-frames");
        opts.add("--skip-frames");
        sharedVideoVlc = new LibVLC(ctx.getApplicationContext(), opts);
        return sharedVideoVlc;
    }

    public void play(SurfaceView surfaceView, String path, Uri uri, final int startPosMs, float speed, boolean hwDecode) throws Exception {
        release();
        released = false;
        LibVLC lib = getShared(ctx);
        player = new MediaPlayer(lib);

        IVLCVout vout = player.getVLCVout();
        vout.setVideoView(surfaceView);
        vout.attachViews(new IVLCVout.OnNewVideoLayoutListener() {
            @Override
            public void onNewVideoLayout(IVLCVout vlcVout, int width, int height,
                                         int visibleWidth, int visibleHeight, int sarNum, int sarDen) {
                final int fw = visibleWidth > 0 ? visibleWidth : width;
                final int fh = visibleHeight > 0 ? visibleHeight : height;
                if (fw > 0 && fh > 0 && listener != null) {
                    main.post(new Runnable() {
                        @Override public void run() { listener.onVideoSize(fw, fh); }
                    });
                }
            }
        });

        Media media;
        if (path != null && !path.isEmpty() && !path.startsWith("content://") && new File(path).exists()) {
            media = new Media(lib, path);
        } else if (uri != null) {
            if ("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme())) {
                media = new Media(lib, uri);
            } else {
                activePfd = ctx.getContentResolver().openFileDescriptor(uri, "r");
                if (activePfd == null) throw new Exception("No se pudo abrir el video");
                media = new Media(lib, activePfd.getFileDescriptor());
            }
        } else {
            throw new Exception("Ruta de video inválida");
        }
        media.setHWDecoderEnabled(hwDecode, false);
        media.addOption(":no-mediacodec-dr");
        if (speed > 0.2f && Math.abs(speed - 1.0f) > 0.02f) {
            player.setRate(speed);
        }
        player.setMedia(media);
        media.release();

        final boolean[] soughtOnce = new boolean[]{false};
        player.setEventListener(new MediaPlayer.EventListener() {
            @Override public void onEvent(MediaPlayer.Event event) {
                if (event == null || released) return;
                if (event.type == MediaPlayer.Event.LengthChanged && event.getLengthChanged() > 0) {
                    lastDurationMs = event.getLengthChanged();
                } else if (event.type == MediaPlayer.Event.Playing) {
                    if (!soughtOnce[0] && startPosMs > 2000 && player != null) {
                        soughtOnce[0] = true;
                        try { player.setTime(startPosMs); } catch (Throwable ignored) {}
                    }
                    if (listener != null) main.post(new Runnable() {
                        @Override public void run() { listener.onPlaying(); }
                    });
                } else if (event.type == MediaPlayer.Event.Paused) {
                    if (listener != null) main.post(new Runnable() {
                        @Override public void run() { listener.onPaused(); }
                    });
                } else if (event.type == MediaPlayer.Event.EndReached) {
                    if (listener != null) main.post(new Runnable() {
                        @Override public void run() { listener.onEnded(); }
                    });
                } else if (event.type == MediaPlayer.Event.EncounteredError) {
                    if (listener != null) main.post(new Runnable() {
                        @Override public void run() { listener.onError("LibVLC no pudo reproducir este archivo"); }
                    });
                }
            }
        });
        player.play();
    }

    public boolean isPlaying() {
        try { return player != null && !player.isReleased() && player.isPlaying(); }
        catch (Throwable t) { return false; }
    }

    public void pause() {
        try { if (player != null && !player.isReleased()) player.pause(); } catch (Throwable ignored) {}
    }

    public void resume() {
        try { if (player != null && !player.isReleased()) player.play(); } catch (Throwable ignored) {}
    }

    public int getCurrentPosition() {
        try { return player != null && !player.isReleased() ? (int) Math.max(0L, player.getTime()) : 0; }
        catch (Throwable t) { return 0; }
    }

    public int getDuration() {
        try {
            if (player != null && !player.isReleased()) {
                long len = player.getLength();
                if (len > 0) lastDurationMs = len;
            }
        } catch (Throwable ignored) {}
        return (int) Math.max(0L, lastDurationMs);
    }

    public void seekTo(int ms) {
        try { if (player != null && !player.isReleased()) player.setTime(Math.max(0, ms)); } catch (Throwable ignored) {}
    }

    public void setRate(float rate) {
        try { if (player != null && !player.isReleased()) player.setRate(Math.max(0.25f, Math.min(4.0f, rate))); } catch (Throwable ignored) {}
    }

    public void updateWindowSize(int w, int h) {
        try {
            if (player != null && !player.isReleased() && w > 0 && h > 0) {
                player.getVLCVout().setWindowSize(w, h);
            }
        } catch (Throwable ignored) {}
    }

    public MediaPlayer.TrackDescription[] getAudioTracks() {
        try { return player != null && !player.isReleased() ? player.getAudioTracks() : null; }
        catch (Throwable t) { return null; }
    }

    public void setAudioTrack(int id) {
        try { if (player != null && !player.isReleased()) player.setAudioTrack(id); } catch (Throwable ignored) {}
    }

    public MediaPlayer.TrackDescription[] getSpuTracks() {
        try { return player != null && !player.isReleased() ? player.getSpuTracks() : null; }
        catch (Throwable t) { return null; }
    }

    public void setSpuTrack(int id) {
        try { if (player != null && !player.isReleased()) player.setSpuTrack(id); } catch (Throwable ignored) {}
    }

    public void release() {
        released = true;
        if (player != null) {
            try { player.stop(); } catch (Throwable ignored) {}
            try { player.getVLCVout().detachViews(); } catch (Throwable ignored) {}
            try { player.release(); } catch (Throwable ignored) {}
            player = null;
        }
        if (activePfd != null) {
            try { activePfd.close(); } catch (Throwable ignored) {}
            activePfd = null;
        }
        lastDurationMs = 0L;
    }
}
