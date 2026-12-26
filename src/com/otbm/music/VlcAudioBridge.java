package com.otbm.music;

import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import org.videolan.libvlc.LibVLC;
import org.videolan.libvlc.Media;
import org.videolan.libvlc.MediaPlayer;

/**
 * Puente limpio y seguro hacia LibVLC 3.6.5 para reproducir audio universal
 * (WMA, APE, WavPack/WV, AIFF, MKA, ALAC, DTS, etc.) sin descargar códecs externos.
 */
public class VlcAudioBridge {

    public interface Listener {
        void onVlcPlaying();
        void onVlcPaused();
        void onVlcEndReached();
        void onVlcError(String message);
    }

    private static LibVLC sharedLibVlc;
    private static boolean initFailed = false;
    private static String initError = "";

    private final Context appCtx;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Listener listener;

    private MediaPlayer vlcPlayer;
    private ParcelFileDescriptor activePfd;
    private boolean hasActiveMedia = false;
    private int lastVolumePct = 100;
    private float lastRate = 1.0f;
    private long lastDurationMs = 0;

    public VlcAudioBridge(Context context, Listener listener) {
        this.appCtx = context.getApplicationContext();
        this.listener = listener;
    }

    public static synchronized LibVLC getSharedLibVlc(Context ctx) {
        if (sharedLibVlc != null) return sharedLibVlc;
        if (initFailed) return null;
        try {
            ArrayList<String> opts = new ArrayList<>();
            opts.add("--no-video");
            opts.add("--audio-resampler=soxr");
            opts.add(android.os.Build.VERSION.SDK_INT >= 28 ? "--aout=aaudio" : "--aout=opensles");
            opts.add("--file-caching=300");
            opts.add("--network-caching=1000");
            opts.add("--no-sub-autodetect-file");
            opts.add("--no-stats");
            opts.add("--no-drop-late-frames");
            sharedLibVlc = new LibVLC(ctx.getApplicationContext(), opts);
            return sharedLibVlc;
        } catch (Throwable t) {
            initFailed = true;
            initError = t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName();
            AppLog.log(ctx, "LibVLC", "No se pudo inicializar LibVLC: " + initError);
            return null;
        }
    }

    public static boolean isAvailable(Context ctx) {
        return getSharedLibVlc(ctx) != null;
    }

    public static String getVersionInfo(Context ctx) {
        LibVLC v = getSharedLibVlc(ctx);
        if (v == null) {
            return "No disponible (" + (initError.isEmpty() ? "error al cargar" : initError) + ")";
        }
        try {
            return "LibVLC " + LibVLC.version();
        } catch (Throwable t) {
            return "LibVLC 3.6.5";
        }
    }

    private void ensurePlayer() throws Exception {
        LibVLC lib = getSharedLibVlc(appCtx);
        if (lib == null) {
            throw new Exception("LibVLC no disponible en este dispositivo");
        }
        if (vlcPlayer == null || vlcPlayer.isReleased()) {
            vlcPlayer = new MediaPlayer(lib);
            vlcPlayer.setEventListener(new MediaPlayer.EventListener() {
                @Override
                public void onEvent(final MediaPlayer.Event event) {
                    if (event == null) return;
                    if (event.type == MediaPlayer.Event.Playing) {
                        mainHandler.post(new Runnable() {
                            @Override public void run() {
                                if (listener != null) listener.onVlcPlaying();
                            }
                        });
                    } else if (event.type == MediaPlayer.Event.Paused) {
                        mainHandler.post(new Runnable() {
                            @Override public void run() {
                                if (listener != null) listener.onVlcPaused();
                            }
                        });
                    } else if (event.type == MediaPlayer.Event.LengthChanged) {
                        long len = event.getLengthChanged();
                        if (len > 0) lastDurationMs = len;
                    } else if (event.type == MediaPlayer.Event.EndReached) {
                        mainHandler.post(new Runnable() {
                            @Override public void run() {
                                if (listener != null) listener.onVlcEndReached();
                            }
                        });
                    } else if (event.type == MediaPlayer.Event.EncounteredError) {
                        mainHandler.post(new Runnable() {
                            @Override public void run() {
                                if (listener != null) listener.onVlcError("LibVLC no pudo decodificar este archivo");
                            }
                        });
                    }
                }
            });
        }
    }

    public boolean playSong(Song song, int startPosMs, boolean autoStart, int volumePct, float speed, int audioDelayMs) {
        if (song == null) return false;
        try {
            stop();
            ensurePlayer();
            LibVLC lib = getSharedLibVlc(appCtx);
            if (lib == null) return false;

            Media media = createMediaForSong(lib, song);
            if (media == null) return false;

            media.addOption(":no-video");
            vlcPlayer.setMedia(media);
            media.release();

            lastDurationMs = Math.max(0, song.durationMs);
            lastVolumePct = Math.max(0, Math.min(150, volumePct));
            lastRate = Math.max(0.25f, Math.min(4.0f, speed));
            hasActiveMedia = true;

            try { vlcPlayer.setVolume(lastVolumePct); } catch (Throwable ignored) {}
            try { vlcPlayer.setAudioDelay(audioDelayMs * 1000L); } catch (Throwable ignored) {}

            if (autoStart) {
                vlcPlayer.play();
                try { vlcPlayer.setRate(lastRate); } catch (Throwable ignored) {}
                if (startPosMs > 300) {
                    final int target = startPosMs;
                    mainHandler.postDelayed(new Runnable() {
                        @Override public void run() {
                            if (hasActiveMedia && vlcPlayer != null && !vlcPlayer.isReleased()) {
                                try { vlcPlayer.setTime(target); } catch (Throwable ignored) {}
                            }
                        }
                    }, 180);
                }
            }
            return true;
        } catch (Throwable t) {
            AppLog.log(appCtx, "LibVLC", "Error abriendo «" + song.title + "»: " + t.getMessage());
            closePfd();
            hasActiveMedia = false;
            return false;
        }
    }

    private Media createMediaForSong(LibVLC lib, Song song) {
        boolean isRemote = song.path != null && (song.path.startsWith("http://") || song.path.startsWith("https://"));
        if (isRemote) {
            return new Media(lib, Uri.parse(song.path));
        }
        // Priorizamos ruta directa si es legible (más rápida y soporta seek exacto en WMA/APE/WV)
        if (song.path != null && !song.path.isEmpty()) {
            File f = new File(song.path);
            if (f.exists() && f.canRead()) {
                return new Media(lib, f.getAbsolutePath());
            }
        }
        // Respaldo Scoped Storage (Android 11/12/13/14) mediante FileDescriptor
        if (song.contentUri != null && "content".equals(song.contentUri.getScheme())) {
            try {
                closePfd();
                activePfd = appCtx.getContentResolver().openFileDescriptor(song.contentUri, "r");
                if (activePfd != null) {
                    return new Media(lib, activePfd.getFileDescriptor());
                }
            } catch (Throwable ignored) {}
        }
        if (song.contentUri != null && song.contentUri != Uri.EMPTY) {
            return new Media(lib, song.contentUri);
        }
        return null;
    }

    public void resume() {
        if (vlcPlayer != null && !vlcPlayer.isReleased() && hasActiveMedia) {
            try {
                vlcPlayer.play();
                vlcPlayer.setRate(lastRate);
            } catch (Throwable ignored) {}
        }
    }

    public void pause() {
        if (vlcPlayer != null && !vlcPlayer.isReleased() && hasActiveMedia) {
            try {
                if (vlcPlayer.isPlaying()) vlcPlayer.pause();
            } catch (Throwable ignored) {}
        }
    }

    public void stop() {
        hasActiveMedia = false;
        if (vlcPlayer != null && !vlcPlayer.isReleased()) {
            try { vlcPlayer.stop(); } catch (Throwable ignored) {}
        }
        closePfd();
    }

    public void release() {
        stop();
        if (vlcPlayer != null) {
            try {
                vlcPlayer.setEventListener(null);
                vlcPlayer.release();
            } catch (Throwable ignored) {}
            vlcPlayer = null;
        }
    }

    private void closePfd() {
        if (activePfd != null) {
            try { activePfd.close(); } catch (Throwable ignored) {}
            activePfd = null;
        }
    }

    public boolean isPlaying() {
        try {
            return vlcPlayer != null && !vlcPlayer.isReleased() && hasActiveMedia && vlcPlayer.isPlaying();
        } catch (Throwable t) {
            return false;
        }
    }

    public int getCurrentPosition() {
        try {
            if (vlcPlayer != null && !vlcPlayer.isReleased() && hasActiveMedia) {
                long t = vlcPlayer.getTime();
                return t > 0 ? (int) t : 0;
            }
        } catch (Throwable ignored) {}
        return 0;
    }

    public int getDuration() {
        try {
            if (vlcPlayer != null && !vlcPlayer.isReleased() && hasActiveMedia) {
                long l = vlcPlayer.getLength();
                if (l > 0) {
                    lastDurationMs = l;
                    return (int) l;
                }
            }
        } catch (Throwable ignored) {}
        return (int) Math.max(0, lastDurationMs);
    }

    public void seekTo(int msec) {
        if (vlcPlayer != null && !vlcPlayer.isReleased() && hasActiveMedia) {
            try { vlcPlayer.setTime(Math.max(0, msec)); } catch (Throwable ignored) {}
        }
    }

    public void setVolumePct(int pct) {
        lastVolumePct = Math.max(0, Math.min(150, pct));
        if (vlcPlayer != null && !vlcPlayer.isReleased()) {
            try { vlcPlayer.setVolume(lastVolumePct); } catch (Throwable ignored) {}
        }
    }

    public void setSpeed(float speed) {
        lastRate = Math.max(0.25f, Math.min(4.0f, speed));
        if (vlcPlayer != null && !vlcPlayer.isReleased() && hasActiveMedia) {
            try { vlcPlayer.setRate(lastRate); } catch (Throwable ignored) {}
        }
    }

    public void setAudioDelayMs(int delayMs) {
        if (vlcPlayer != null && !vlcPlayer.isReleased()) {
            try { vlcPlayer.setAudioDelay(delayMs * 1000L); } catch (Throwable ignored) {}
        }
    }

    /** Aplica las bandas actuales del ecualizador (en mB) y preamplificador (dB) al ecualizador nativo de 10 bandas de LibVLC. */
    public void applyEqBandsMb(boolean enabled, short[] bandsMb, float preampDb, int bassBoostStrength) {
        if (vlcPlayer == null || vlcPlayer.isReleased()) return;
        try {
            if (!enabled) {
                vlcPlayer.setEqualizer(null);
                return;
            }
            MediaPlayer.Equalizer eq = MediaPlayer.Equalizer.create();
            eq.setPreAmp(Math.max(-20f, Math.min(20f, preampDb)));
            int vlcBands = MediaPlayer.Equalizer.getBandCount(); // 10 bandas
            if (bandsMb != null && bandsMb.length > 0) {
                for (int i = 0; i < vlcBands; i++) {
                    float db;
                    if (bandsMb.length == vlcBands) {
                        db = bandsMb[i] / 100f;
                    } else {
                        float t = vlcBands <= 1 ? 0f : (i / (float) (vlcBands - 1)) * (bandsMb.length - 1);
                        int i0 = (int) Math.floor(t);
                        int i1 = Math.min(bandsMb.length - 1, i0 + 1);
                        float frac = t - i0;
                        db = (bandsMb[i0] * (1f - frac) + bandsMb[i1] * frac) / 100f;
                    }
                    if (bassBoostStrength > 0 && i <= 1) {
                        db += (bassBoostStrength / 1000f) * (i == 0 ? 5.0f : 3.0f);
                    }
                    db = Math.max(-20f, Math.min(20f, db));
                    eq.setAmp(i, db);
                }
            }
            vlcPlayer.setEqualizer(eq);
        } catch (Throwable ignored) {}
    }

    public List<MusicService.TrackItem> getAudioTracks() {
        List<MusicService.TrackItem> out = new ArrayList<>();
        if (vlcPlayer == null || vlcPlayer.isReleased() || !hasActiveMedia) return out;
        try {
            MediaPlayer.TrackDescription[] descs = vlcPlayer.getAudioTracks();
            int cur = vlcPlayer.getAudioTrack();
            if (descs != null) {
                for (MediaPlayer.TrackDescription d : descs) {
                    if (d.id < 0) continue;
                    String label = (d.name != null && !d.name.isEmpty()) ? d.name : ("Pista " + d.id);
                    if (d.id == cur) label = label + " (activa)";
                    out.add(new MusicService.TrackItem(d.id, label));
                }
            }
        } catch (Throwable ignored) {}
        return out;
    }

    public boolean selectAudioTrack(int trackId) {
        if (vlcPlayer == null || vlcPlayer.isReleased() || !hasActiveMedia) return false;
        try {
            return vlcPlayer.setAudioTrack(trackId);
        } catch (Throwable ignored) {
            return false;
        }
    }
}
