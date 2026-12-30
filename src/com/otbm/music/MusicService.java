package com.otbm.music;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.bluetooth.BluetoothDevice;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.MediaPlayer;
import android.media.PlaybackParams;
import android.media.audiofx.BassBoost;
import android.media.audiofx.DynamicsProcessing;
import android.media.audiofx.Equalizer;
import android.media.audiofx.LoudnessEnhancer;
import android.media.audiofx.PresetReverb;
import android.media.audiofx.Virtualizer;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Binder;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * Servicio de reproducción avanzado (Bloques 1 y 2 — v2.1):
 * - Velocidad variable (0,25x – 4x) sin cambiar el tono (PlaybackParams).
 * - Fundido cruzado (Crossfade 1–10s) y reproducción sin pausas (Gapless).
 * - Temporizador para dormir (Sleep Timer) por minutos o al terminar la canción.
 * - Pausa automática al desconectar auriculares (ACTION_AUDIO_BECOMING_NOISY) + botones físicos.
 * - Cola editable (reproducir a continuación, añadir a la cola, reordenar, quitar).
 * - Actualización en vivo del widget de pantalla de inicio y notificación con carátula.
 */
public class MusicService extends Service implements
        MediaPlayer.OnCompletionListener,
        MediaPlayer.OnPreparedListener,
        MediaPlayer.OnErrorListener,
        AudioManager.OnAudioFocusChangeListener {

    public static final String ACTION_PREV = "com.otbm.music.ACTION_PREV";
    public static final String ACTION_PLAY_PAUSE = "com.otbm.music.ACTION_PLAY_PAUSE";
    public static final String ACTION_NEXT = "com.otbm.music.ACTION_NEXT";
    public static final String ACTION_CLOSE = "com.otbm.music.ACTION_CLOSE";
    private static final String CHANNEL_ID = "otbm_playback_channel";
    private static final int NOTIF_ID = 1001;

    public interface PlaybackListener {
        void onStateChanged();
        void onPlaybackMessage(String msg);
    }

    public class LocalBinder extends Binder {
        public MusicService getService() {
            return MusicService.this;
        }
    }

    private final IBinder binder = new LocalBinder();
    private final List<PlaybackListener> listeners = new ArrayList<>();
    private final Random random = new Random();
    private final Handler handler = new Handler(Looper.getMainLooper());

    private Prefs prefs;
    private LibraryDb db;
    private AudioManager audioManager;
    private AudioFocusRequest focusRequest;
    private MediaSession mediaSession;
    private Equalizer equalizer;
    private BassBoost bassBoost;
    private Virtualizer virtualizer;
    private PresetReverb presetReverb;
    private LoudnessEnhancer loudnessEnhancer;
    private DynamicsProcessing dynamicsProcessing;
    private int selectedAudioTrackIdx = -1;

    // Motor doble de MediaPlayer para gapless y crossfade
    private MediaPlayer player;
    private MediaPlayer nextPlayer;
    private int nextPreparedIndex = -1;
    private boolean nextPlayerReady = false;
    private boolean isCrossfading = false;
    private long crossfadeStartMs = 0;

    // Motor universal LibVLC (v3.1 — Bloque 1: WMA, APE, WV, AIFF, fallback universal)
    private VlcAudioBridge vlcBridge;
    private boolean useVlcForCurrent = false;
    private boolean vlcFallbackAttempted = false;
    private float activeReplayGainDb = 0f;
    private boolean vlcCrossfadeTriggered = false;
    private String activeEqProfileBadge = "";

    private List<Song> queue = new ArrayList<>();
    private int currentIndex = -1;
    private int pendingSeekMs = 0;
    private boolean autoStartOnPrepared = true;
    private boolean isPrepared = false;
    private boolean isPlayingNow = false;
    private boolean resumeOnFocusGain = false;
    private boolean isForeground = false;

    // Sleep Timer
    private long sleepDeadlineMs = 0;
    private boolean sleepAtEndOfTrack = false;

    // Bucle A–B (v3.0)
    private int loopStartMs = -1;
    private int loopEndMs = -1;

    // Detección de salida de audio (v3.0: speaker / wired / bt)
    private String lastOutputKey = "speaker";
    private boolean outputReceiverRegistered = false;
    private final BroadcastReceiver outputChangeReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            handler.postDelayed(new Runnable() {
                @Override
                public void run() {
                    checkAudioOutputProfile(true);
                }
            }, 600);
        }
    };

    // Pausa automática al desconectar auriculares o Bluetooth
    private final BroadcastReceiver noisyReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (AudioManager.ACTION_AUDIO_BECOMING_NOISY.equals(intent.getAction())) {
                if (isPlaying()) {
                    pause();
                    emitMessage("Pausa automática: se desconectaron los auriculares");
                }
            }
        }
    };
    private boolean noisyRegistered = false;

    private final Runnable monitorTask = new Runnable() {
        private int tickCount = 0;

        @Override
        public void run() {
            tickCount++;
            // Guarda posición cada ~3 segundos (15 ticks x 200ms)
            if (isPlaying() && tickCount % 15 == 0) {
                persistCurrentPosition();
            }
            if (isPlayingNow && loopStartMs >= 0 && loopEndMs > loopStartMs + 300) {
                int pos = getCurrentPosition();
                if (pos >= loopEndMs) {
                    seekTo(loopStartMs);
                }
            }
            handleSleepTimerTick();
            handleTransitionTick();
            handler.postDelayed(this, 200);
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        CrashGuard.install(this);
        prefs = new Prefs(this);
        db = LibraryDb.get(this);
        try {
            audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        } catch (Throwable t) {
            CrashGuard.recordHandledError(this, "Service", t);
        }
        try {
            createNotificationChannel();
        } catch (Throwable t) {
            CrashGuard.recordHandledError(this, "NotifCh", t);
        }

        try {
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(noisyReceiver, new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), Context.RECEIVER_NOT_EXPORTED);
            } else {
                registerReceiver(noisyReceiver, new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY));
            }
            noisyRegistered = true;
        } catch (Throwable t) {
            CrashGuard.recordHandledError(this, "Receiver", t);
        }

        try {
            IntentFilter outFilter = new IntentFilter();
            outFilter.addAction(Intent.ACTION_HEADSET_PLUG);
            outFilter.addAction(BluetoothDevice.ACTION_ACL_CONNECTED);
            outFilter.addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED);
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(outputChangeReceiver, outFilter, Context.RECEIVER_NOT_EXPORTED);
            } else {
                registerReceiver(outputChangeReceiver, outFilter);
            }
            outputReceiverRegistered = true;
        } catch (Throwable t) {
            CrashGuard.recordHandledError(this, "Receiver", t);
        }
        try {
            lastOutputKey = getCurrentOutputKey();
        } catch (Throwable ignored) {}

        try {
            mediaSession = new MediaSession(this, "OnlyTheBestMusic");
            mediaSession.setCallback(new MediaSession.Callback() {
                @Override public void onPlay() { resume(); }
                @Override public void onPause() { pause(); }
                @Override public void onSkipToNext() { playNext(false); }
                @Override public void onSkipToPrevious() { playPrevious(); }
                @Override public void onStop() { pause(); }
                @Override public void onSeekTo(long pos) { seekTo((int) pos); }
            });
            mediaSession.setActive(true);
        } catch (Throwable t) {
            mediaSession = null;
            CrashGuard.recordHandledError(this, "MediaSession", t);
        }

        vlcBridge = new VlcAudioBridge(this, new VlcAudioBridge.Listener() {
            @Override
            public void onVlcPlaying() {
                if (!useVlcForCurrent) return;
                isPrepared = true;
                isPlayingNow = true;
                syncVlcEq();
                applyEffectiveVolume(1.0f);
                Song cur = getCurrentSong();
                if (cur != null && cur.id > 0) db.recordPlayHistory(cur.id);
                ensureForeground();
                notifyListeners();
            }

            @Override
            public void onVlcPaused() {
                if (!useVlcForCurrent) return;
                isPlayingNow = false;
                notifyListeners();
            }

            @Override
            public void onVlcEndReached() {
                if (!useVlcForCurrent) return;
                if (vlcCrossfadeTriggered) {
                    vlcCrossfadeTriggered = false;
                    return;
                }
                handleTrackEndedCommon();
            }

            @Override
            public void onVlcError(String message) {
                if (!useVlcForCurrent) return;
                isPrepared = false;
                isPlayingNow = false;
                emitMessage(message != null ? message : "No se pudo reproducir este archivo.");
                notifyListeners();
            }
        });

        try {
            initPlayer();
        } catch (Throwable t) {
            CrashGuard.recordHandledError(this, "InitPlayer", t);
        }
        try {
            checkAudioOutputProfile(false);
        } catch (Throwable t) {
            CrashGuard.recordHandledError(this, "OutputProf", t);
        }
        handler.postDelayed(monitorTask, 200);
    }

    private MediaPlayer createConfiguredPlayer() {
        MediaPlayer mp = new MediaPlayer();
        try {
            mp.setWakeMode(getApplicationContext(), PowerManager.PARTIAL_WAKE_LOCK);
        } catch (Throwable ignored) {}
        try {
            mp.setAudioAttributes(new AudioAttributes.Builder()
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .build());
        } catch (Throwable ignored) {}
        return mp;
    }

    private void initPlayer() {
        releaseNextPlayer();
        releasePlayerAndFx();
        try {
            player = createConfiguredPlayer();
            player.setOnPreparedListener(this);
            player.setOnCompletionListener(this);
            player.setOnErrorListener(this);
            int sid = player.getAudioSessionId();
            if (sid != 0) {
                attachAudioEffects(sid);
            }
        } catch (Throwable t) {
            CrashGuard.recordHandledError(this, "InitPlayer", t);
            try { if (player != null) player.release(); } catch (Throwable ignored) {}
            player = null;
        }
    }

    private void releaseNextPlayer() {
        isCrossfading = false;
        nextPlayerReady = false;
        nextPreparedIndex = -1;
        if (player != null) {
            try { player.setNextMediaPlayer(null); } catch (Throwable ignored) {}
        }
        if (nextPlayer != null) {
            try { nextPlayer.release(); } catch (Throwable ignored) {}
            nextPlayer = null;
        }
    }

    private void attachAudioEffects(int sessionId) {
        releaseFx();
        try {
            equalizer = new Equalizer(0, sessionId);
            short numBands = equalizer.getNumberOfBands();
            short[] range = equalizer.getBandLevelRange();
            short[] saved = prefs.loadEqBands(numBands);
            int preset = prefs.getEqPreset();
            if (preset >= 0 && preset < equalizer.getNumberOfPresets()) {
                equalizer.usePreset((short) preset);
            } else {
                for (short i = 0; i < numBands; i++) {
                    short val = saved[i];
                    if (val < range[0]) val = range[0];
                    if (val > range[1]) val = range[1];
                    equalizer.setBandLevel(i, val);
                }
            }
            equalizer.setEnabled(prefs.isEqEnabled());
        } catch (Throwable t) {
            equalizer = null;
            CrashGuard.recordHandledError(this, "AudioFX", t);
        }

        try {
            bassBoost = new BassBoost(0, sessionId);
            if (bassBoost.getStrengthSupported()) {
                bassBoost.setStrength((short) prefs.getBassBoost());
            }
            bassBoost.setEnabled(prefs.isEqEnabled());
        } catch (Throwable ignored) {
            bassBoost = null;
        }

        try {
            virtualizer = new Virtualizer(0, sessionId);
            if (virtualizer.getStrengthSupported()) {
                virtualizer.setStrength((short) prefs.getVirtualizer());
            }
            virtualizer.setEnabled(prefs.isEqEnabled() && prefs.getVirtualizer() > 0);
        } catch (Throwable ignored) {
            virtualizer = null;
        }

        try {
            presetReverb = new PresetReverb(0, sessionId);
            short rp = prefs.getReverbPreset();
            presetReverb.setPreset(rp);
            presetReverb.setEnabled(prefs.isEqEnabled() && rp > 0);
            if (player != null && rp > 0) {
                try {
                    player.attachAuxEffect(presetReverb.getId());
                    player.setAuxEffectSendLevel(0.6f);
                } catch (Throwable ignored) {}
            }
        } catch (Throwable ignored) {
            presetReverb = null;
        }

        try {
            loudnessEnhancer = new LoudnessEnhancer(sessionId);
            int gain = prefs.getLoudnessGainMb();
            loudnessEnhancer.setTargetGain(gain);
            loudnessEnhancer.setEnabled(prefs.isEqEnabled() && gain > 0);
        } catch (Throwable ignored) {
            loudnessEnhancer = null;
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                DynamicsProcessing.Config cfg = new DynamicsProcessing.Config.Builder(
                        DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
                        2, true, 10, true, 1, false, 0, true).build();
                dynamicsProcessing = new DynamicsProcessing(0, sessionId, cfg);
                // Compresor multibanda suave + limitador anti-distorsión
                DynamicsProcessing.MbcBand band = new DynamicsProcessing.MbcBand(
                        true, 20000f, 3.0f, 120.0f, 2.5f, -18.0f, 6.0f, -60.0f, 0.0f, 0.0f, 2.0f);
                dynamicsProcessing.setMbcBandAllChannelsTo(0, band);
                DynamicsProcessing.Limiter lim = new DynamicsProcessing.Limiter(
                        true, true, 0, 1.0f, 60.0f, 10.0f, -1.5f, 0.0f);
                dynamicsProcessing.setLimiterAllChannelsTo(lim);
                apply10BandToDsp();
            } catch (Throwable t) {
                dynamicsProcessing = null;
                CrashGuard.recordHandledError(this, "DSP", t);
            }
        }
    }

    private void releaseFx() {
        if (equalizer != null) {
            try { equalizer.release(); } catch (Exception ignored) {}
            equalizer = null;
        }
        if (bassBoost != null) {
            try { bassBoost.release(); } catch (Exception ignored) {}
            bassBoost = null;
        }
        if (virtualizer != null) {
            try { virtualizer.release(); } catch (Exception ignored) {}
            virtualizer = null;
        }
        if (presetReverb != null) {
            try { presetReverb.release(); } catch (Exception ignored) {}
            presetReverb = null;
        }
        if (loudnessEnhancer != null) {
            try { loudnessEnhancer.release(); } catch (Exception ignored) {}
            loudnessEnhancer = null;
        }
        if (dynamicsProcessing != null) {
            try { dynamicsProcessing.release(); } catch (Exception ignored) {}
            dynamicsProcessing = null;
        }
    }

    private void releasePlayerAndFx() {
        releaseFx();
        if (player != null) {
            try { player.release(); } catch (Exception ignored) {}
            player = null;
        }
        isPrepared = false;
        isPlayingNow = false;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && intent.getAction() != null) {
            String action = intent.getAction();
            if (ACTION_PLAY_PAUSE.equals(action)) {
                togglePlayPause();
            } else if (ACTION_NEXT.equals(action)) {
                playNext(false);
            } else if (ACTION_PREV.equals(action)) {
                playPrevious();
            } else if (ACTION_CLOSE.equals(action)) {
                stopAndHideNotification();
            }
        }
        return START_NOT_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return binder;
    }

    public void addListener(PlaybackListener l) {
        if (!listeners.contains(l)) listeners.add(l);
    }

    public void removeListener(PlaybackListener l) {
        listeners.remove(l);
    }

    private void notifyListeners() {
        updateMediaMetadataAndState();
        updateNotification();
        updateWidget();
        for (PlaybackListener l : new ArrayList<>(listeners)) {
            l.onStateChanged();
        }
    }

    private void updateWidget() {
        try {
            Song s = getCurrentSong();
            if (s == null) {
                MusicWidgetProvider.updateAll(this, "Only The Best Music", "Toca para abrir tu música", false);
            } else {
                boolean playing = isPlaying();
                String sub = (playing ? "● Sonando · " : "⏸ En pausa · ") + s.artist;
                MusicWidgetProvider.updateAll(this, s.title, sub, playing, s);
            }
        } catch (Throwable t) {
            CrashGuard.recordHandledError(this, "Widget", t);
        }
    }

    private void emitMessage(String msg) {
        for (PlaybackListener l : new ArrayList<>(listeners)) {
            l.onPlaybackMessage(msg);
        }
    }

    // ---- Velocidad de reproducción (0.25x - 4.0x) sin cambiar el tono ----
    public float getPlaybackSpeed() {
        return prefs.getPlaybackSpeed();
    }

    public void setPlaybackSpeed(float speed) {
        float clamped = Math.max(0.25f, Math.min(4.0f, speed));
        prefs.setPlaybackSpeed(clamped);
        if (useVlcForCurrent && vlcBridge != null) {
            vlcBridge.setSpeed(clamped);
        } else {
            applyPlaybackSpeed(player, isPlaying());
        }
        notifyListeners();
    }

    private void applyPlaybackSpeed(MediaPlayer mp, boolean shouldPlay) {
        if (mp == null) return;
        float speed = prefs.getPlaybackSpeed();
        try {
            PlaybackParams params = mp.getPlaybackParams();
            params.setSpeed(shouldPlay ? speed : 0.0f);
            params.setPitch(1.0f);
            if (shouldPlay) {
                mp.setPlaybackParams(params);
            }
        } catch (Exception e) {
            if (speed > 2.0f) {
                try {
                    PlaybackParams fallback = mp.getPlaybackParams();
                    fallback.setSpeed(2.0f);
                    fallback.setPitch(1.0f);
                    if (shouldPlay) mp.setPlaybackParams(fallback);
                    prefs.setPlaybackSpeed(2.0f);
                    emitMessage("Tu teléfono permite máximo 2.0x de velocidad.");
                } catch (Exception ignored) {}
            }
        }
    }

    // ---- Crossfade / Gapless (0–12 s) ----
    public int getCrossfadeSeconds() {
        return prefs.getCrossfadeSeconds();
    }

    public void setCrossfadeSeconds(int sec) {
        prefs.setCrossfadeSeconds(Math.max(0, Math.min(12, sec)));
        releaseNextPlayer();
        prepareNextTrackIfNeeded();
    }

    private int computeNextIndex(boolean fromAutoEnd) {
        if (queue.isEmpty()) return -1;
        int repeatMode = prefs.getRepeatMode();
        if (fromAutoEnd && repeatMode == Prefs.REPEAT_ONE && currentIndex >= 0) {
            return currentIndex;
        }
        if (prefs.isShuffle() && queue.size() > 1) {
            int nextIdx;
            do {
                nextIdx = random.nextInt(queue.size());
            } while (nextIdx == currentIndex);
            return nextIdx;
        }
        if (currentIndex + 1 < queue.size()) {
            return currentIndex + 1;
        } else if (repeatMode == Prefs.REPEAT_ALL || !fromAutoEnd) {
            return 0;
        }
        return -1;
    }

    private void prepareNextTrackIfNeeded() {
        if (useVlcForCurrent || !isPrepared || sleepAtEndOfTrack || queue.isEmpty()) return;
        if (prefs.isForceLibVlc()) return;
        if (prefs.isShuffle() || prefs.getRepeatMode() == Prefs.REPEAT_ONE) {
            return;
        }
        int nextIdx = computeNextIndex(true);
        if (nextIdx < 0 || nextIdx >= queue.size() || nextIdx == currentIndex) return;
        if (nextPlayer != null && nextPreparedIndex == nextIdx) return;

        releaseNextPlayer();
        final Song nextSong = queue.get(nextIdx);
        if (!nextSong.isNativeAndroidCodec()) return;

        try {
            final MediaPlayer np = createConfiguredPlayer();
            boolean isNextRemote = nextSong.path != null && (nextSong.path.startsWith("http://") || nextSong.path.startsWith("https://"));
            if (isNextRemote) {
                np.setDataSource(nextSong.path);
            } else if (nextSong.contentUri != null && !"file".equals(nextSong.contentUri.getScheme())) {
                np.setDataSource(getApplicationContext(), nextSong.contentUri);
            } else {
                np.setDataSource(nextSong.path);
            }
            nextPreparedIndex = nextIdx;
            nextPlayer = np;
            np.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
                @Override
                public void onPrepared(MediaPlayer mp) {
                    if (mp != nextPlayer) return;
                    nextPlayerReady = true;
                    if (prefs.getCrossfadeSeconds() == 0 && player != null && isPrepared) {
                        try {
                            player.setNextMediaPlayer(mp);
                        } catch (Exception ignored) {}
                    }
                }
            });
            np.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                @Override
                public boolean onError(MediaPlayer mp, int what, int extra) {
                    if (mp == nextPlayer) releaseNextPlayer();
                    return true;
                }
            });
            np.prepareAsync();
        } catch (Exception ignored) {
            releaseNextPlayer();
        }
    }

    private void handleTransitionTick() {
        if (!isPlaying() || sleepAtEndOfTrack) return;
        int cfSec = prefs.getCrossfadeSeconds();
        if (cfSec <= 0) return;

        int dur = getDuration();
        int pos = getCurrentPosition();
        int cfMs = cfSec * 1000;

        // Transición suave cuando la pista actual usa LibVLC
        if (useVlcForCurrent && vlcBridge != null) {
            if (dur > cfMs + 2000 && pos >= dur - cfMs) {
                float rem = Math.max(0f, (dur - pos) / (float) cfMs);
                applyEffectiveVolume(Math.max(0.05f, rem));
                if (pos >= dur - 250 && !vlcCrossfadeTriggered) {
                    vlcCrossfadeTriggered = true;
                    handleTrackEndedCommon();
                }
            }
            return;
        }

        if (player == null || !isPrepared || !nextPlayerReady || nextPlayer == null) return;

        if (!isCrossfading && dur > cfMs + 2000 && pos >= dur - cfMs) {
            isCrossfading = true;
            crossfadeStartMs = System.currentTimeMillis();
            try {
                nextPlayer.setVolume(0f, 0f);
                nextPlayer.start();
                applyPlaybackSpeed(nextPlayer, true);
            } catch (Exception e) {
                isCrossfading = false;
                releaseNextPlayer();
            }
        }

        if (isCrossfading && nextPlayer != null) {
            float progress = (System.currentTimeMillis() - crossfadeStartMs) / (float) cfMs;
            if (progress >= 1.0f) {
                // Completa el relevo al siguiente reproductor
                MediaPlayer old = player;
                player = nextPlayer;
                nextPlayer = null;
                currentIndex = nextPreparedIndex;
                nextPreparedIndex = -1;
                nextPlayerReady = false;
                isCrossfading = false;
                loopStartMs = -1;
                loopEndMs = -1;

                player.setOnPreparedListener(this);
                player.setOnCompletionListener(this);
                player.setOnErrorListener(this);
                attachAudioEffects(player.getAudioSessionId());
                try { old.release(); } catch (Exception ignored) {}

                Song cur = getCurrentSong();
                if (cur != null && cur.id > 0) {
                    db.recordPlayHistory(cur.id);
                    prefs.setLastSongId(cur.id);
                }
                activeReplayGainDb = computeGainDbForSong(cur);
                applyEffectiveVolume(1f);
                isPlayingNow = true;
                isPrepared = true;
                saveQueueState();
                notifyListeners();
                prepareNextTrackIfNeeded();
            } else {
                float volOut = Math.max(0f, 1f - progress);
                float volIn = Math.min(1f, progress);
                try {
                    applyEffectiveVolume(volOut);
                    nextPlayer.setVolume(volIn, volIn);
                } catch (Exception ignored) {}
            }
        }
    }

    // ---- Sleep Timer ----
    public void startSleepTimerMinutes(int minutes) {
        sleepAtEndOfTrack = false;
        sleepDeadlineMs = System.currentTimeMillis() + minutes * 60_000L;
        if (player != null) {
            try { player.setVolume(1f, 1f); } catch (Exception ignored) {}
        }
        notifyListeners();
    }

    public void startSleepTimerEndOfTrack() {
        sleepDeadlineMs = 0;
        sleepAtEndOfTrack = true;
        releaseNextPlayer();
        notifyListeners();
    }

    public void cancelSleepTimer() {
        sleepDeadlineMs = 0;
        sleepAtEndOfTrack = false;
        if (player != null) {
            try { player.setVolume(1f, 1f); } catch (Exception ignored) {}
        }
        notifyListeners();
    }

    public boolean isSleepTimerEndOfTrack() {
        return sleepAtEndOfTrack;
    }

    public long getSleepTimerRemainingMs() {
        if (sleepDeadlineMs <= 0) return 0;
        return Math.max(0, sleepDeadlineMs - System.currentTimeMillis());
    }

    private void handleSleepTimerTick() {
        if (sleepDeadlineMs <= 0) return;
        long rem = sleepDeadlineMs - System.currentTimeMillis();
        if (rem <= 0) {
            sleepDeadlineMs = 0;
            sleepAtEndOfTrack = false;
            applyEffectiveVolume(1f);
            pause();
            emitMessage("Temporizador terminado: música en pausa");
        } else if (rem <= 5000 && isPlaying()) {
            float fade = Math.max(0.05f, rem / 5000f);
            applyEffectiveVolume(fade);
        }
    }

    // ---- Cola de reproducción editable ----
    public void playNextInQueue(Song song) {
        if (song == null) return;
        if (queue.isEmpty() || currentIndex < 0) {
            List<Song> one = new ArrayList<>();
            one.add(song);
            playQueue(one, 0);
            return;
        }
        // Evita duplicar si ya está más adelante
        int insertPos = currentIndex + 1;
        queue.add(insertPos, song);
        releaseNextPlayer();
        saveQueueState();
        notifyListeners();
        prepareNextTrackIfNeeded();
    }

    public void addToQueue(Song song) {
        if (song == null) return;
        if (queue.isEmpty()) {
            List<Song> one = new ArrayList<>();
            one.add(song);
            playQueue(one, 0);
            return;
        }
        queue.add(song);
        releaseNextPlayer();
        saveQueueState();
        notifyListeners();
        prepareNextTrackIfNeeded();
    }

    public void moveQueueItem(int fromIdx, int toIdx) {
        if (fromIdx < 0 || toIdx < 0 || fromIdx >= queue.size() || toIdx >= queue.size() || fromIdx == toIdx) return;
        Song moved = queue.remove(fromIdx);
        queue.add(toIdx, moved);
        if (currentIndex == fromIdx) {
            currentIndex = toIdx;
        } else if (fromIdx < currentIndex && toIdx >= currentIndex) {
            currentIndex--;
        } else if (fromIdx > currentIndex && toIdx <= currentIndex) {
            currentIndex++;
        }
        releaseNextPlayer();
        saveQueueState();
        notifyListeners();
        prepareNextTrackIfNeeded();
    }

    public void removeFromQueue(int idx) {
        if (idx < 0 || idx >= queue.size()) return;
        boolean removingCurrent = (idx == currentIndex);
        queue.remove(idx);
        if (removingCurrent) {
            if (queue.isEmpty()) {
                currentIndex = -1;
                stopAndHideNotification();
            } else {
                currentIndex = Math.min(idx, queue.size() - 1);
                startCurrentSong(0, isPlayingNow);
            }
        } else if (idx < currentIndex) {
            currentIndex--;
        }
        releaseNextPlayer();
        saveQueueState();
        notifyListeners();
        prepareNextTrackIfNeeded();
    }

    public int getCurrentIndex() {
        return currentIndex;
    }

    public void playQueue(List<Song> newQueue, int startIndex) {
        playQueueAt(newQueue, startIndex, 0, true);
    }

    public void playQueueAt(List<Song> newQueue, int startIndex, int startPosMs, boolean autoStart) {
        if (newQueue == null || newQueue.isEmpty()) return;
        persistCurrentPosition();
        releaseNextPlayer();
        queue = new ArrayList<>(newQueue);
        currentIndex = Math.max(0, Math.min(startIndex, queue.size() - 1));
        saveQueueState();
        startCurrentSong(startPosMs, autoStart);
    }

    public boolean restoreLastSession(Map<Long, Song> songById) {
        try {
            if (getCurrentSong() != null || songById == null || songById.isEmpty()) return false;
            long lastId = prefs.getLastSongId();
            if (lastId < 0 || !songById.containsKey(lastId)) return false;

            List<Song> restoredQueue = new ArrayList<>();
            for (Long id : prefs.loadLastQueueIds()) {
                Song s = songById.get(id);
                if (s != null) restoredQueue.add(s);
            }
            if (restoredQueue.isEmpty()) restoredQueue.add(songById.get(lastId));

            int idx = 0;
            for (int i = 0; i < restoredQueue.size(); i++) {
                if (restoredQueue.get(i).id == lastId) {
                    idx = i;
                    break;
                }
            }
            Song target = restoredQueue.get(idx);
            long savedPos = target.lastPosMs > 0 ? target.lastPosMs : db.getSongPosition(target.id);
            int startPos = (target.durationMs > 0 && savedPos < target.durationMs - 4000) ? (int) savedPos : 0;

            queue = restoredQueue;
            currentIndex = idx;
            startCurrentSong(startPos, false);
            return true;
        } catch (Throwable t) {
            CrashGuard.recordHandledError(this, "Restore", t);
            return false;
        }
    }

    public void syncQueueWithoutInterrupt(List<Song> newQueue) {
        Song current = getCurrentSong();
        queue = new ArrayList<>(newQueue != null ? newQueue : new ArrayList<Song>());
        if (current != null) {
            int found = -1;
            for (int i = 0; i < queue.size(); i++) {
                if (queue.get(i).id == current.id) {
                    found = i;
                    break;
                }
            }
            currentIndex = found;
        } else {
            currentIndex = -1;
        }
        releaseNextPlayer();
        saveQueueState();
        notifyListeners();
        prepareNextTrackIfNeeded();
    }

    private void saveQueueState() {
        List<Long> ids = new ArrayList<>();
        for (Song s : queue) {
            if (s.id > 0) ids.add(s.id);
        }
        prefs.saveLastQueueIds(ids);
        Song cur = getCurrentSong();
        if (cur != null && cur.id > 0) prefs.setLastSongId(cur.id);
    }

    private void persistCurrentPosition() {
        Song cur = getCurrentSong();
        if (cur == null || cur.id <= 0 || !isPrepared) return;
        try {
            int pos = useVlcForCurrent && vlcBridge != null
                    ? vlcBridge.getCurrentPosition()
                    : (player != null ? player.getCurrentPosition() : 0);
            cur.lastPosMs = pos;
            db.updateSongPosition(cur.id, pos);
        } catch (Throwable ignored) {}
    }

    private void startCurrentSong(int startPosMs, boolean autoStart) {
        Song song = getCurrentSong();
        if (song == null) return;
        if (autoStart && !requestAudioFocus()) return;

        releaseNextPlayer();
        loopStartMs = -1;
        loopEndMs = -1;
        vlcCrossfadeTriggered = false;
        vlcFallbackAttempted = false;
        pendingSeekMs = Math.max(0, startPosMs);
        autoStartOnPrepared = autoStart;
        activeReplayGainDb = computeGainDbForSong(song);
        applyAutoEqProfileForSong(song);

        boolean shouldUseVlc = prefs.isForceLibVlc() || !song.isNativeAndroidCodec();
        if (shouldUseVlc && !autoStart) {
            // Evita arrancar LibVLC nativo silenciosamente al abrir la app tras reiniciar el teléfono;
            // se preparará en el segundo guardado justo cuando el usuario toque Play.
            useVlcForCurrent = true;
            isPrepared = false;
            isPlayingNow = false;
            notifyListeners();
            return;
        }
        if (shouldUseVlc && tryStartWithLibVlc(song, startPosMs, autoStart)) {
            return;
        }

        // Ruta nativa Android MediaPlayer
        useVlcForCurrent = false;
        if (vlcBridge != null) vlcBridge.stop();

        try {
            if (player == null) {
                initPlayer();
            } else {
                player.reset();
            }
            isPrepared = false;
            isPlayingNow = false;
            boolean isRemote = song.path != null && (song.path.startsWith("http://") || song.path.startsWith("https://"));
            if (isRemote) {
                player.setDataSource(song.path);
            } else if (song.contentUri != null && !"file".equals(song.contentUri.getScheme())) {
                player.setDataSource(getApplicationContext(), song.contentUri);
            } else {
                player.setDataSource(song.path);
            }
            player.prepareAsync();
            if (song.id > 0) prefs.setLastSongId(song.id);
            preloadNearbyArtwork();
            if (autoStart) ensureForeground();
            notifyListeners();
        } catch (Exception e) {
            // Reintento automático con LibVLC si el motor nativo no soporta el formato
            if (!vlcFallbackAttempted) {
                vlcFallbackAttempted = true;
                if (tryStartWithLibVlc(song, startPosMs, autoStart)) {
                    return;
                }
            }
            isPrepared = false;
            isPlayingNow = false;
            AppLog.log(getApplicationContext(), "Audio", "No se pudo abrir «" + song.title + "»: " + e.getMessage());
            if (song.path != null && (song.path.startsWith("http://") || song.path.startsWith("https://"))) {
                emitMessage("No se pudo conectar al stream. Revisa tu conexión o la URL.");
            } else {
                emitMessage("No se pudo abrir «" + song.title + "».");
            }
            notifyListeners();
        }
    }

    private boolean tryStartWithLibVlc(Song song, int startPosMs, boolean autoStart) {
        if (vlcBridge == null || !VlcAudioBridge.isAvailable(this)) return false;
        try {
            if (player != null) {
                try { player.reset(); } catch (Exception ignored) {}
            }
            useVlcForCurrent = true;
            isPrepared = false;
            isPlayingNow = false;
            int volPct = computeVlcVolumePct(1.0f);
            boolean ok = vlcBridge.playSong(song, startPosMs, autoStart, volPct,
                    prefs.getPlaybackSpeed(), prefs.getAudioDelayMs());
            if (!ok) {
                useVlcForCurrent = false;
                return false;
            }
            isPrepared = true;
            isPlayingNow = autoStart;
            if (song.id > 0) prefs.setLastSongId(song.id);
            syncVlcEq();
            preloadNearbyArtwork();
            if (autoStart) ensureForeground();
            notifyListeners();
            return true;
        } catch (Throwable t) {
            useVlcForCurrent = false;
            AppLog.log(this, "LibVLC", "Fallo al reproducir con LibVLC: " + t.getMessage());
            return false;
        }
    }

    private void preloadNearbyArtwork() {
        if (queue.isEmpty() || currentIndex < 0) return;
        int[] offsets = {0, 1, 2, -1};
        for (int off : offsets) {
            int idx = currentIndex + off;
            if (idx >= 0 && idx < queue.size()) {
                ArtworkLoader.preload(getApplicationContext(), queue.get(idx));
            }
        }
    }

    @Override
    public void onPrepared(MediaPlayer mp) {
        if (useVlcForCurrent) return;
        isPrepared = true;
        selectedAudioTrackIdx = -1;
        applySavedEq();
        applyEffectiveVolume(1.0f);
        if (pendingSeekMs > 0 && pendingSeekMs < mp.getDuration() - 1000) {
            try { mp.seekTo(pendingSeekMs); } catch (Exception ignored) {}
        }
        pendingSeekMs = 0;

        if (autoStartOnPrepared) {
            mp.start();
            applyPlaybackSpeed(mp, true);
            isPlayingNow = true;
            Song cur = getCurrentSong();
            if (cur != null && cur.id > 0) db.recordPlayHistory(cur.id);
            ensureForeground();
            prepareNextTrackIfNeeded();
        } else {
            isPlayingNow = false;
        }
        notifyListeners();
    }

    private void handleTrackEndedCommon() {
        Song cur = getCurrentSong();
        if (cur != null && cur.id > 0) {
            cur.lastPosMs = 0;
            db.updateSongPosition(cur.id, 0);
        }
        loopStartMs = -1;
        loopEndMs = -1;

        if (sleepAtEndOfTrack) {
            sleepAtEndOfTrack = false;
            sleepDeadlineMs = 0;
            isPlayingNow = false;
            notifyListeners();
            emitMessage("Terminó la canción: música en pausa (temporizador)");
            return;
        }

        isPlayingNow = false;
        playNext(true);
    }

    @Override
    public void onCompletion(MediaPlayer mp) {
        if (useVlcForCurrent) return;
        Song cur = getCurrentSong();
        if (cur != null && cur.id > 0) {
            cur.lastPosMs = 0;
            db.updateSongPosition(cur.id, 0);
        }
        loopStartMs = -1;
        loopEndMs = -1;

        if (sleepAtEndOfTrack) {
            sleepAtEndOfTrack = false;
            sleepDeadlineMs = 0;
            isPlayingNow = false;
            notifyListeners();
            emitMessage("Terminó la canción: música en pausa (temporizador)");
            return;
        }

        // Si gapless ya avanzó al nextPlayer
        if (prefs.getCrossfadeSeconds() == 0 && nextPlayer != null && nextPlayerReady && nextPreparedIndex >= 0) {
            MediaPlayer old = player;
            player = nextPlayer;
            nextPlayer = null;
            currentIndex = nextPreparedIndex;
            nextPreparedIndex = -1;
            nextPlayerReady = false;
            player.setOnPreparedListener(this);
            player.setOnCompletionListener(this);
            player.setOnErrorListener(this);
            attachAudioEffects(player.getAudioSessionId());
            applyPlaybackSpeed(player, true);
            try { old.release(); } catch (Exception ignored) {}
            Song nextCur = getCurrentSong();
            if (nextCur != null && nextCur.id > 0) {
                db.recordPlayHistory(nextCur.id);
                prefs.setLastSongId(nextCur.id);
            }
            activeReplayGainDb = computeGainDbForSong(nextCur);
            applyAutoEqProfileForSong(nextCur);
            applyEffectiveVolume(1f);
            isPlayingNow = true;
            isPrepared = true;
            saveQueueState();
            notifyListeners();
            prepareNextTrackIfNeeded();
            return;
        }

        isPlayingNow = false;
        playNext(true);
    }

    @Override
    public boolean onError(MediaPlayer mp, int what, int extra) {
        if (useVlcForCurrent) return true;
        Song cur = getCurrentSong();
        AppLog.log(getApplicationContext(), "MediaPlayer",
                "Error what=" + what + " extra=" + extra + (cur != null ? " archivo=«" + cur.title + "» (." + cur.extension + ")" : ""));
        if (cur != null && !vlcFallbackAttempted) {
            vlcFallbackAttempted = true;
            if (tryStartWithLibVlc(cur, pendingSeekMs, true)) {
                emitMessage("Abierto con LibVLC (." + cur.extension.toUpperCase() + ")");
                return true;
            }
        }
        isPrepared = false;
        isPlayingNow = false;
        initPlayer();
        emitMessage("Error al reproducir este archivo de audio.");
        notifyListeners();
        return true;
    }

    public void togglePlayPause() {
        if (isPlaying()) {
            pause();
        } else if (useVlcForCurrent && vlcBridge != null && isPrepared) {
            resume();
        } else if (isPrepared && player != null && currentIndex >= 0) {
            resume();
        } else if (!queue.isEmpty()) {
            if (currentIndex < 0) currentIndex = 0;
            startCurrentSong(0, true);
        }
    }

    public void pause() {
        persistCurrentPosition();
        if (useVlcForCurrent && vlcBridge != null) {
            vlcBridge.pause();
        } else if (player != null && isPrepared && player.isPlaying()) {
            player.pause();
        }
        if (isCrossfading && nextPlayer != null) {
            try { nextPlayer.pause(); } catch (Exception ignored) {}
            isCrossfading = false;
        }
        isPlayingNow = false;
        notifyListeners();
    }

    public void resume() {
        if (useVlcForCurrent && vlcBridge != null && isPrepared) {
            if (!requestAudioFocus()) return;
            applyEffectiveVolume(1f);
            vlcBridge.resume();
            isPlayingNow = true;
            ensureForeground();
            notifyListeners();
        } else if (player != null && isPrepared) {
            if (!requestAudioFocus()) return;
            applyEffectiveVolume(1f);
            player.start();
            applyPlaybackSpeed(player, true);
            isPlayingNow = true;
            Song cur = getCurrentSong();
            if (cur != null && cur.id > 0) db.recordPlayHistory(cur.id);
            ensureForeground();
            prepareNextTrackIfNeeded();
            notifyListeners();
        } else if (!queue.isEmpty()) {
            if (currentIndex < 0) currentIndex = 0;
            startCurrentSong(Math.max(0, pendingSeekMs), true);
        }
    }

    public void playNext(boolean fromAutoEnd) {
        if (queue.isEmpty()) {
            pause();
            return;
        }
        persistCurrentPosition();
        int nextIdx = computeNextIndex(fromAutoEnd);
        if (nextIdx < 0) {
            seekTo(0);
            isPlayingNow = false;
            notifyListeners();
            return;
        }
        if (fromAutoEnd && prefs.getRepeatMode() == Prefs.REPEAT_ONE && nextIdx == currentIndex) {
            seekTo(0);
            resume();
            return;
        }
        currentIndex = nextIdx;
        startCurrentSong(0, true);
    }

    public void playPrevious() {
        if (queue.isEmpty()) return;
        if (getCurrentPosition() > 3000) {
            seekTo(0);
            return;
        }
        persistCurrentPosition();
        if (prefs.isShuffle() && queue.size() > 1) {
            int prevIdx;
            do {
                prevIdx = random.nextInt(queue.size());
            } while (prevIdx == currentIndex);
            currentIndex = prevIdx;
        } else {
            currentIndex = (currentIndex <= 0) ? queue.size() - 1 : currentIndex - 1;
        }
        startCurrentSong(0, true);
    }

    public void seekTo(int msec) {
        int dur = Math.max(1, getDuration());
        int clamped = Math.max(0, Math.min(msec, dur));
        if (useVlcForCurrent && vlcBridge != null && isPrepared) {
            vlcBridge.seekTo(clamped);
            Song cur = getCurrentSong();
            if (cur != null && cur.id > 0) {
                cur.lastPosMs = clamped;
                db.updateSongPosition(cur.id, clamped);
            }
            updateMediaMetadataAndState();
        } else if (player != null && isPrepared) {
            try {
                player.seekTo(clamped);
                Song cur = getCurrentSong();
                if (cur != null && cur.id > 0) {
                    cur.lastPosMs = clamped;
                    db.updateSongPosition(cur.id, clamped);
                }
                updateMediaMetadataAndState();
            } catch (Exception ignored) {}
        }
    }

    public Song getCurrentSong() {
        if (currentIndex >= 0 && currentIndex < queue.size()) {
            return queue.get(currentIndex);
        }
        return null;
    }

    public List<Song> getQueue() {
        return new ArrayList<>(queue);
    }

    public boolean isPlaying() {
        if (useVlcForCurrent && vlcBridge != null) {
            return vlcBridge.isPlaying();
        }
        try {
            return player != null && isPrepared && player.isPlaying();
        } catch (Exception e) {
            return false;
        }
    }

    public int getCurrentPosition() {
        if (useVlcForCurrent && vlcBridge != null) {
            return isPrepared ? vlcBridge.getCurrentPosition() : pendingSeekMs;
        }
        try {
            return (player != null && isPrepared) ? player.getCurrentPosition() : pendingSeekMs;
        } catch (Exception e) {
            return 0;
        }
    }

    public int getDuration() {
        if (useVlcForCurrent && vlcBridge != null) {
            int d = vlcBridge.getDuration();
            if (d > 0) return d;
        } else {
            try {
                if (player != null && isPrepared) return player.getDuration();
            } catch (Exception ignored) {}
        }
        Song s = getCurrentSong();
        return s != null ? (int) s.durationMs : 0;
    }

    // ---- Ecualizador Gráfico real ----
    public Equalizer getEqualizer() { return equalizer; }

    public void applySavedEq() {
        boolean on = prefs.isEqEnabled();
        boolean use10 = prefs.isEq10BandMode() && dynamicsProcessing != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P;
        if (equalizer != null) {
            try {
                short numBands = equalizer.getNumberOfBands();
                short[] range = equalizer.getBandLevelRange();
                short[] saved = prefs.loadEqBands(numBands);
                for (short i = 0; i < numBands; i++) {
                    short val = saved[i];
                    if (val < range[0]) val = range[0];
                    if (val > range[1]) val = range[1];
                    equalizer.setBandLevel(i, val);
                }
                equalizer.setEnabled(on && !use10);
            } catch (Exception ignored) {}
        }
        if (bassBoost != null) {
            try {
                if (bassBoost.getStrengthSupported()) {
                    bassBoost.setStrength((short) prefs.getBassBoost());
                }
                bassBoost.setEnabled(on);
            } catch (Exception ignored) {}
        }
        if (virtualizer != null) {
            try {
                if (virtualizer.getStrengthSupported()) {
                    virtualizer.setStrength((short) prefs.getVirtualizer());
                }
                virtualizer.setEnabled(on && prefs.getVirtualizer() > 0);
            } catch (Exception ignored) {}
        }
        if (presetReverb != null) {
            try {
                short rp = prefs.getReverbPreset();
                presetReverb.setPreset(rp);
                presetReverb.setEnabled(on && rp > 0);
                if (player != null && rp > 0) {
                    player.attachAuxEffect(presetReverb.getId());
                    player.setAuxEffectSendLevel(0.6f);
                } else if (player != null) {
                    player.setAuxEffectSendLevel(0.0f);
                }
            } catch (Exception ignored) {}
        }
        if (loudnessEnhancer != null) {
            try {
                int gain = prefs.getLoudnessGainMb();
                loudnessEnhancer.setTargetGain(gain);
                loudnessEnhancer.setEnabled(on && gain > 0);
            } catch (Exception ignored) {}
        }
        if (dynamicsProcessing != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            apply10BandToDsp();
        }
        syncVlcEq();
        applyEffectiveVolume(1f);
    }

    public void setEqEnabled(boolean enabled) {
        prefs.setEqEnabled(enabled);
        boolean use10 = prefs.isEq10BandMode() && dynamicsProcessing != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P;
        try { if (equalizer != null) equalizer.setEnabled(enabled && !use10); } catch (Exception ignored) {}
        try { if (bassBoost != null) bassBoost.setEnabled(enabled); } catch (Exception ignored) {}
        try { if (virtualizer != null) virtualizer.setEnabled(enabled && prefs.getVirtualizer() > 0); } catch (Exception ignored) {}
        try { if (presetReverb != null) presetReverb.setEnabled(enabled && prefs.getReverbPreset() > 0); } catch (Exception ignored) {}
        if (dynamicsProcessing != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            apply10BandToDsp();
        }
        syncVlcEq();
        applyEffectiveVolume(1f);
    }

    public void setBandLevel(short band, short levelMb) {
        if (equalizer != null) {
            try {
                short[] range = equalizer.getBandLevelRange();
                short clamped = (short) Math.max(range[0], Math.min(range[1], levelMb));
                equalizer.setBandLevel(band, clamped);
                short num = equalizer.getNumberOfBands();
                short[] all = new short[num];
                for (short i = 0; i < num; i++) all[i] = equalizer.getBandLevel(i);
                prefs.setEqPreset(-1);
                prefs.setNamedEqPreset("");
                prefs.saveEqBands(all);
            } catch (Exception ignored) {}
        }
        syncVlcEq();
    }

    public void applyPreset(short presetIdx) {
        if (equalizer != null) {
            try {
                equalizer.usePreset(presetIdx);
                short num = equalizer.getNumberOfBands();
                short[] all = new short[num];
                for (short i = 0; i < num; i++) all[i] = equalizer.getBandLevel(i);
                prefs.setEqPreset(presetIdx);
                prefs.setNamedEqPreset("");
                prefs.saveEqBands(all);
            } catch (Exception ignored) {}
        }
        syncVlcEq();
    }

    public void applyNamedPreset(String name, short[] fiveBandCurveMb) {
        prefs.setEqPreset(-1);
        prefs.setNamedEqPreset(name);
        if (equalizer == null) {
            prefs.saveEqBands(fiveBandCurveMb);
            syncVlcEq();
            return;
        }
        try {
            short num = equalizer.getNumberOfBands();
            short[] range = equalizer.getBandLevelRange();
            short[] all = new short[num];
            for (short i = 0; i < num; i++) {
                float t = (num <= 1) ? 0f : (i / (float) (num - 1)) * (fiveBandCurveMb.length - 1);
                int idx0 = (int) Math.floor(t);
                int idx1 = Math.min(fiveBandCurveMb.length - 1, idx0 + 1);
                float frac = t - idx0;
                int interp = Math.round(fiveBandCurveMb[idx0] * (1f - frac) + fiveBandCurveMb[idx1] * frac);
                short clamped = (short) Math.max(range[0], Math.min(range[1], interp));
                equalizer.setBandLevel(i, clamped);
                all[i] = clamped;
            }
            prefs.saveEqBands(all);
        } catch (Exception ignored) {}
        syncVlcEq();
    }

    public void saveCurrentAsCustomPreset() {
        short num = 5;
        if (equalizer != null) {
            try { num = equalizer.getNumberOfBands(); } catch (Exception ignored) {}
        }
        short[] cur = prefs.loadEqBands(num);
        if (equalizer != null) {
            try {
                for (short i = 0; i < num; i++) cur[i] = equalizer.getBandLevel(i);
            } catch (Exception ignored) {}
        }
        prefs.saveCustomSavedEqBands(cur);
        prefs.setNamedEqPreset("Mi ajuste");
    }

    public void resetEqualizer() {
        if (equalizer != null) {
            try {
                short num = equalizer.getNumberOfBands();
                short[] zeros = new short[num];
                for (short i = 0; i < num; i++) {
                    equalizer.setBandLevel(i, (short) 0);
                    zeros[i] = 0;
                }
                prefs.saveEqBands(zeros);
            } catch (Exception ignored) {}
        } else {
            prefs.saveEqBands(new short[5]);
        }
        prefs.setEqPreset(-1);
        prefs.setNamedEqPreset("Plano");
        prefs.saveEq10Bands(new short[10]);
        prefs.setEqPreampDb(0f);
        if (dynamicsProcessing != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            apply10BandToDsp();
        }
        setBassBoostStrength(0);
        setVirtualizerStrength(0);
        setReverbPreset((short) 0);
        setLoudnessGainMb(0);
        setCompressorEnabled(false);
        syncVlcEq();
    }

    public void setBassBoostStrength(int strength) {
        int clamped = Math.max(0, Math.min(1000, strength));
        prefs.setBassBoost(clamped);
        if (bassBoost != null) {
            try {
                if (bassBoost.getStrengthSupported()) {
                    bassBoost.setStrength((short) clamped);
                }
            } catch (Exception ignored) {}
        }
        syncVlcEq();
    }

    public boolean isBassBoostSupported() {
        try {
            return bassBoost != null && bassBoost.getStrengthSupported();
        } catch (Exception e) {
            return false;
        }
    }

    public void setVirtualizerStrength(int strength) {
        int clamped = Math.max(0, Math.min(1000, strength));
        prefs.setVirtualizer(clamped);
        if (virtualizer != null) {
            try {
                if (virtualizer.getStrengthSupported()) {
                    virtualizer.setStrength((short) clamped);
                }
                virtualizer.setEnabled(prefs.isEqEnabled() && clamped > 0);
            } catch (Exception ignored) {}
        }
    }

    public boolean isVirtualizerSupported() {
        try {
            return virtualizer != null && virtualizer.getStrengthSupported();
        } catch (Exception e) {
            return false;
        }
    }

    public void setReverbPreset(short preset) {
        short clamped = (short) Math.max(0, Math.min(6, preset));
        prefs.setReverbPreset(clamped);
        if (presetReverb != null) {
            try {
                presetReverb.setPreset(clamped);
                presetReverb.setEnabled(prefs.isEqEnabled() && clamped > 0);
                if (player != null) {
                    if (clamped > 0 && prefs.isEqEnabled()) {
                        player.attachAuxEffect(presetReverb.getId());
                        player.setAuxEffectSendLevel(0.6f);
                    } else {
                        player.setAuxEffectSendLevel(0.0f);
                    }
                }
            } catch (Exception ignored) {}
        }
    }

    public boolean isReverbSupported() {
        return presetReverb != null;
    }

    public void setLoudnessGainMb(int gainMb) {
        int clamped = Math.max(0, Math.min(1500, gainMb));
        prefs.setLoudnessGainMb(clamped);
        applyEffectiveVolume(1f);
    }

    public boolean isLoudnessSupported() {
        return loudnessEnhancer != null;
    }

    public void setCompressorEnabled(boolean enabled) {
        prefs.setCompressorEnabled(enabled);
        if (dynamicsProcessing != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            apply10BandToDsp();
        }
    }

    public boolean isCompressorSupported() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && dynamicsProcessing != null;
    }

    public static class TrackItem {
        public final int index;
        public final String label;
        public TrackItem(int index, String label) {
            this.index = index;
            this.label = label;
        }
    }

    public List<TrackItem> getAudioTracks() {
        if (useVlcForCurrent && vlcBridge != null) {
            return vlcBridge.getAudioTracks();
        }
        List<TrackItem> res = new ArrayList<>();
        if (player == null || !isPrepared) return res;
        try {
            MediaPlayer.TrackInfo[] infos = player.getTrackInfo();
            int count = 0;
            for (int i = 0; i < infos.length; i++) {
                if (infos[i].getTrackType() == MediaPlayer.TrackInfo.MEDIA_TRACK_TYPE_AUDIO) {
                    count++;
                    String lang = infos[i].getLanguage();
                    if (lang == null || lang.isEmpty() || "und".equals(lang)) {
                        lang = "Pista " + count;
                    } else {
                        lang = "Pista " + count + " (" + lang.toUpperCase() + ")";
                    }
                    res.add(new TrackItem(i, lang));
                }
            }
        } catch (Exception ignored) {}
        return res;
    }

    public int getSelectedAudioTrack() {
        return selectedAudioTrackIdx;
    }

    public boolean selectAudioTrack(int trackIndex) {
        if (useVlcForCurrent && vlcBridge != null) {
            selectedAudioTrackIdx = trackIndex;
            return vlcBridge.selectAudioTrack(trackIndex);
        }
        if (player == null || !isPrepared) return false;
        try {
            player.selectTrack(trackIndex);
            selectedAudioTrackIdx = trackIndex;
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    // ---- Foco de audio ----
    private boolean requestAudioFocus() {
        if (audioManager == null) return true;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (focusRequest == null) {
                focusRequest = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                        .setAudioAttributes(new AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_MEDIA)
                                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                                .build())
                        .setOnAudioFocusChangeListener(this)
                        .build();
            }
            return audioManager.requestAudioFocus(focusRequest) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
        }
        return true;
    }

    @Override
    public void onAudioFocusChange(int focusChange) {
        if (focusChange == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT ||
                focusChange == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) {
            if (isPlaying()) {
                resumeOnFocusGain = true;
                pause();
            }
        } else if (focusChange == AudioManager.AUDIOFOCUS_LOSS) {
            resumeOnFocusGain = false;
            pause();
        } else if (focusChange == AudioManager.AUDIOFOCUS_GAIN) {
            if (resumeOnFocusGain) {
                resumeOnFocusGain = false;
                resume();
            }
        }
    }

    // ---- Notificación con carátula real ----
    private void createNotificationChannel() {
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        NotificationChannel ch = new NotificationChannel(
                CHANNEL_ID, "Reproducción de música", NotificationManager.IMPORTANCE_LOW);
        ch.setDescription("Controles para reproducir tu música con la pantalla apagada");
        ch.setShowBadge(false);
        nm.createNotificationChannel(ch);
    }

    private void ensureForeground() {
        Notification n = buildNotification();
        if (n == null) return;
        if (!isForeground) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
            } else {
                startForeground(NOTIF_ID, n);
            }
            isForeground = true;
        } else {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.notify(NOTIF_ID, n);
        }
    }

    private void updateNotification() {
        if (!isForeground) return;
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        Notification n = buildNotification();
        if (nm != null && n != null) nm.notify(NOTIF_ID, n);
    }

    private PendingIntent actionIntent(String action, int reqCode) {
        Intent i = new Intent(this, MusicService.class);
        i.setAction(action);
        return PendingIntent.getService(this, reqCode, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private Notification buildNotification() {
        Song s = getCurrentSong();
        if (s == null) return null;

        Intent openIntent = new Intent(this, MainActivity.class);
        openIntent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent contentPi = PendingIntent.getActivity(
                this, 0, openIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        boolean playing = isPlaying();
        Bitmap art = ArtworkLoader.getCached(s, 192);
        Notification.Builder b = new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notif_music)
                .setContentTitle(s.title)
                .setContentText(s.artist + " · " + s.album)
                .setContentIntent(contentPi)
                .setOngoing(playing)
                .setOnlyAlertOnce(true)
                .addAction(new Notification.Action.Builder(
                        android.R.drawable.ic_media_previous, "Anterior",
                        actionIntent(ACTION_PREV, 1)).build())
                .addAction(new Notification.Action.Builder(
                        playing ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play,
                        playing ? "Pausa" : "Play",
                        actionIntent(ACTION_PLAY_PAUSE, 2)).build())
                .addAction(new Notification.Action.Builder(
                        android.R.drawable.ic_media_next, "Siguiente",
                        actionIntent(ACTION_NEXT, 3)).build())
                .addAction(new Notification.Action.Builder(
                        android.R.drawable.ic_menu_close_clear_cancel, "Cerrar",
                        actionIntent(ACTION_CLOSE, 4)).build())
                .setStyle(new Notification.MediaStyle()
                        .setMediaSession(mediaSession.getSessionToken())
                        .setShowActionsInCompactView(0, 1, 2));
        if (art != null) b.setLargeIcon(art);
        return b.build();
    }

    private void updateMediaMetadataAndState() {
        if (mediaSession == null) return;
        Song s = getCurrentSong();
        if (s != null) {
            Bitmap art = ArtworkLoader.getCached(s, 256);
            MediaMetadata.Builder mb = new MediaMetadata.Builder()
                    .putString(MediaMetadata.METADATA_KEY_TITLE, s.title)
                    .putString(MediaMetadata.METADATA_KEY_ARTIST, s.artist)
                    .putString(MediaMetadata.METADATA_KEY_ALBUM, s.album)
                    .putLong(MediaMetadata.METADATA_KEY_DURATION, Math.max(getDuration(), s.durationMs));
            if (art != null) mb.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, art);
            mediaSession.setMetadata(mb.build());
        }
        int state = isPlaying() ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED;
        long actions = PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE |
                PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_SKIP_TO_NEXT |
                PlaybackState.ACTION_SKIP_TO_PREVIOUS | PlaybackState.ACTION_SEEK_TO |
                PlaybackState.ACTION_STOP;
        mediaSession.setPlaybackState(new PlaybackState.Builder()
                .setActions(actions)
                .setState(state, getCurrentPosition(), isPlaying() ? prefs.getPlaybackSpeed() : 0f)
                .build());
    }

    public String getAudioFxDiagnostics() {
        StringBuilder sb = new StringBuilder();
        sb.append("• Motor activo: ").append(getActiveEngineLabel()).append('\n');
        sb.append("• Motor universal LibVLC: ").append(VlcAudioBridge.getVersionInfo(this)).append('\n');
        sb.append("• ReplayGain: ").append(prefs.getReplayGainMode() == Prefs.RG_OFF ? "Apagado"
                : (prefs.getReplayGainMode() == Prefs.RG_TRACK ? "Por pista" : "Por álbum"))
                .append(" (").append(db.countReplayGainEntries()).append(" canciones con datos)").append('\n');
        sb.append("• Ecualizador gráfico: ").append(equalizer != null ? "Sí ✓ (" + equalizer.getNumberOfBands() + " bandas)" : "No / sin pista activa").append('\n');
        sb.append("• Refuerzo de graves (Bass Boost): ").append(isBassBoostSupported() ? "Sí ✓" : "No soportado").append('\n');
        sb.append("• Virtualizador 3D: ").append(isVirtualizerSupported() ? "Sí ✓" : "No soportado").append('\n');
        sb.append("• Reverberación (PresetReverb): ").append(isReverbSupported() ? "Sí ✓" : "No soportado").append('\n');
        sb.append("• Normalizador (LoudnessEnhancer): ").append(isLoudnessSupported() ? "Sí ✓" : "No soportado").append('\n');
        sb.append("• Compresor dinámico: ").append(isCompressorSupported() ? "Sí ✓ (Android 9+)" : "No disponible");
        return sb.toString();
    }

    // ---- ReplayGain y motor activo (v3.1 — Bloque 1) ----
    public boolean isUsingVlcEngine() {
        return useVlcForCurrent;
    }

    public String getActiveEngineLabel() {
        return useVlcForCurrent ? "LibVLC (universal)" : "Android nativo";
    }

    public float getActiveReplayGainDb() {
        return activeReplayGainDb;
    }

    public void refreshReplayGainAndVolume() {
        Song cur = getCurrentSong();
        activeReplayGainDb = computeGainDbForSong(cur);
        applyEffectiveVolume(1f);
        notifyListeners();
    }

    private float computeGainDbForSong(Song song) {
        int mode = prefs.getReplayGainMode();
        if (mode == Prefs.RG_OFF || song == null || song.id <= 0) return 0f;
        ReplayGainHelper.GainInfo gi = db.getReplayGain(song.id);
        if (gi == null) {
            gi = ReplayGainHelper.readTags(this, song);
            if (gi != null) db.saveReplayGain(song.id, gi);
        }
        float raw = gi != null ? (mode == Prefs.RG_ALBUM ? gi.albumGainDb : gi.trackGainDb) : 0f;
        return ReplayGainHelper.clampDb(raw + prefs.getReplayGainPreampDb());
    }

    private int computeVlcVolumePct(float fadeFactor) {
        float linear = (float) Math.pow(10.0, activeReplayGainDb / 20.0);
        int pct = Math.round(100f * linear * Math.max(0f, Math.min(1f, fadeFactor)));
        return Math.max(0, Math.min(150, pct));
    }

    private void applyEffectiveVolume(float fadeFactor) {
        float f = Math.max(0f, Math.min(1f, fadeFactor));
        if (useVlcForCurrent && vlcBridge != null) {
            vlcBridge.setVolumePct(computeVlcVolumePct(f));
            return;
        }
        float rgDb = prefs.getReplayGainMode() == Prefs.RG_OFF ? 0f : activeReplayGainDb;
        float atten = 1.0f;
        int boostMb = 0;
        if (rgDb < 0f) {
            atten = (float) Math.pow(10.0, rgDb / 20.0);
        } else if (rgDb > 0f) {
            boostMb = Math.round(rgDb * 100f);
        }
        float finalVol = Math.max(0f, Math.min(1f, atten * f));
        if (player != null) {
            try { player.setVolume(finalVol, finalVol); } catch (Exception ignored) {}
        }
        if (loudnessEnhancer != null) {
            try {
                int userGain = prefs.isEqEnabled() ? prefs.getLoudnessGainMb() : 0;
                int totalGainMb = Math.max(0, Math.min(1500, userGain + boostMb));
                loudnessEnhancer.setTargetGain(totalGainMb);
                loudnessEnhancer.setEnabled(totalGainMb > 0);
            } catch (Exception ignored) {}
        }
    }

    private void syncVlcEq() {
        if (vlcBridge == null || !useVlcForCurrent) return;
        short[] bands;
        if (prefs.isEq10BandMode()) {
            bands = prefs.loadEq10Bands();
        } else {
            short num = 5;
            if (equalizer != null) {
                try { num = equalizer.getNumberOfBands(); } catch (Exception ignored) {}
            }
            bands = prefs.loadEqBands(num);
        }
        vlcBridge.applyEqBandsMb(prefs.isEqEnabled(), bands, prefs.getEqPreampDb(), prefs.getBassBoost());
    }

    // ---- Ecualizador 10 bandas + Preamplificador + Auto por canción/género (v3.2 — Bloque 2) ----
    public boolean is10BandDspSupported() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && dynamicsProcessing != null;
    }

    public String getActiveEqProfileBadge() {
        return activeEqProfileBadge != null ? activeEqProfileBadge : "";
    }

    private void apply10BandToDsp() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P || dynamicsProcessing == null) return;
        try {
            boolean eqOn = prefs.isEqEnabled();
            boolean use10 = eqOn && prefs.isEq10BandMode();
            boolean compOn = eqOn && prefs.isCompressorEnabled();
            dynamicsProcessing.setInputGainAllChannelsTo(use10 ? prefs.getEqPreampDb() : 0f);
            short[] b10 = prefs.loadEq10Bands();
            float[] cutoffs = {44f, 88f, 177f, 355f, 707f, 1414f, 2828f, 5657f, 11314f, 20000f};
            for (int i = 0; i < 10; i++) {
                float db = use10 ? (b10[i] / 100f) : 0f;
                db = Math.max(-12f, Math.min(12f, db));
                DynamicsProcessing.EqBand band = new DynamicsProcessing.EqBand(use10, cutoffs[i], db);
                dynamicsProcessing.setPreEqBandAllChannelsTo(i, band);
            }
            dynamicsProcessing.setEnabled(use10 || compOn);
        } catch (Exception ignored) {}
    }

    public void setEq10BandLevel(int bandIdx, short levelMb) {
        if (bandIdx < 0 || bandIdx >= 10) return;
        short[] b10 = prefs.loadEq10Bands();
        short clamped = (short) Math.max(-1200, Math.min(1200, levelMb));
        b10[bandIdx] = clamped;
        prefs.saveEq10Bands(b10);
        prefs.setEqPreset(-1);
        prefs.setNamedEqPreset("");
        // Mantiene sincronizada una curva aproximada de 5 bandas como respaldo
        short[] b5 = new short[5];
        for (int i = 0; i < 5; i++) b5[i] = (short) ((b10[i * 2] + b10[i * 2 + 1]) / 2);
        prefs.saveEqBands(b5);
        apply10BandToDsp();
        syncVlcEq();
    }

    public void setEqPreampDb(float db) {
        prefs.setEqPreampDb(db);
        apply10BandToDsp();
        syncVlcEq();
    }

    public void applyEq10BandPreset(String name, short[] curve10) {
        if (curve10 == null || curve10.length < 10) return;
        prefs.setEqPreset(-1);
        prefs.setNamedEqPreset(name);
        prefs.saveEq10Bands(curve10);
        short[] b5 = new short[5];
        for (int i = 0; i < 5; i++) b5[i] = (short) ((curve10[i * 2] + curve10[i * 2 + 1]) / 2);
        prefs.saveEqBands(b5);
        applySavedEq();
    }

    public boolean saveEqProfileForCurrentSong() {
        Song cur = getCurrentSong();
        if (cur == null || cur.id <= 0) return false;
        db.saveSongEqProfile(cur.id, cur.title, prefs.loadEq10Bands(), prefs.getEqPreampDb());
        activeEqProfileBadge = "EQ Canción";
        notifyListeners();
        return true;
    }

    public boolean saveEqProfileForCurrentGenre() {
        Song cur = getCurrentSong();
        if (cur == null || cur.genre == null || cur.genre.trim().isEmpty()) return false;
        db.saveGenreEqProfile(cur.genre, prefs.loadEq10Bands(), prefs.getEqPreampDb());
        activeEqProfileBadge = "EQ Género";
        notifyListeners();
        return true;
    }

    private void applyAutoEqProfileForSong(Song song) {
        activeEqProfileBadge = "";
        if (song == null) return;
        if (prefs.isAutoEqSongGenreEnabled()) {
            LibraryDb.EqProfileEntry sp = song.id > 0 ? db.getSongEqProfile(song.id) : null;
            if (sp != null) {
                prefs.saveEq10Bands(sp.bands10);
                prefs.setEqPreampDb(sp.preampDb);
                short[] b5 = new short[5];
                for (int i = 0; i < 5; i++) b5[i] = (short) ((sp.bands10[i * 2] + sp.bands10[i * 2 + 1]) / 2);
                prefs.saveEqBands(b5);
                activeEqProfileBadge = "EQ Canción";
                applySavedEq();
                return;
            }
            if (song.genre != null && !song.genre.trim().isEmpty() && !"Sin género".equalsIgnoreCase(song.genre.trim())) {
                LibraryDb.EqProfileEntry gp = db.getGenreEqProfile(song.genre);
                if (gp != null) {
                    prefs.saveEq10Bands(gp.bands10);
                    prefs.setEqPreampDb(gp.preampDb);
                    short[] b5 = new short[5];
                    for (int i = 0; i < 5; i++) b5[i] = (short) ((gp.bands10[i * 2] + gp.bands10[i * 2 + 1]) / 2);
                    prefs.saveEqBands(b5);
                    activeEqProfileBadge = "EQ Género";
                    applySavedEq();
                    return;
                }
            }
        }
        if (prefs.isAutoOutputProfileEnabled()) {
            String nowOut = getCurrentOutputKey();
            if (prefs.hasOutputProfile(nowOut)) {
                short num = 5;
                if (equalizer != null) {
                    try { num = equalizer.getNumberOfBands(); } catch (Exception ignored) {}
                }
                prefs.applyOutputProfileToCurrentPrefs(nowOut, num);
                activeEqProfileBadge = "EQ " + getCurrentOutputLabel();
                applySavedEq();
            }
        }
    }

    // ---- Bucle A–B (v3.0) ----
    public int getLoopA() {
        return loopStartMs;
    }

    public int getLoopB() {
        return loopEndMs;
    }

    public void clearLoopAB() {
        loopStartMs = -1;
        loopEndMs = -1;
        notifyListeners();
    }

    /** Cicla: desactivado -> fija A -> fija B -> desactiva. */
    public String toggleLoopAB() {
        if (!isPrepared || (player == null && !useVlcForCurrent)) return "Reproduce una canción primero";
        int pos = Math.max(0, getCurrentPosition());
        if (loopStartMs < 0) {
            loopStartMs = pos;
            loopEndMs = -1;
            notifyListeners();
            return "Punto A fijado. Toca A–B de nuevo para fijar el punto B.";
        } else if (loopEndMs < 0) {
            if (pos <= loopStartMs + 500) {
                return "Avanza un poco más para fijar el punto B";
            }
            loopEndMs = pos;
            seekTo(loopStartMs);
            notifyListeners();
            return "Bucle A–B activo";
        } else {
            loopStartMs = -1;
            loopEndMs = -1;
            notifyListeners();
            return "Bucle A–B desactivado";
        }
    }

    // ---- Perfiles automáticos por salida (v3.0) ----
    public String getCurrentOutputKey() {
        if (audioManager != null) {
            try {
                AudioDeviceInfo[] devs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS);
                boolean hasWired = false;
                for (AudioDeviceInfo d : devs) {
                    int t = d.getType();
                    if (t == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
                            || t == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
                            || (Build.VERSION.SDK_INT >= 31 && (t == AudioDeviceInfo.TYPE_BLE_HEADSET
                            || t == AudioDeviceInfo.TYPE_BLE_SPEAKER))) {
                        return "bt";
                    }
                    if (t == AudioDeviceInfo.TYPE_WIRED_HEADSET
                            || t == AudioDeviceInfo.TYPE_WIRED_HEADPHONES
                            || t == AudioDeviceInfo.TYPE_USB_HEADSET
                            || t == AudioDeviceInfo.TYPE_USB_DEVICE) {
                        hasWired = true;
                    }
                }
                if (hasWired) return "wired";
            } catch (Exception ignored) {}
        }
        return "speaker";
    }

    public String getCurrentOutputLabel() {
        String k = getCurrentOutputKey();
        if ("bt".equals(k)) return "Bluetooth";
        if ("wired".equals(k)) return "Audífonos";
        return "Altavoz";
    }

    public void saveCurrentAsOutputProfile(String key) {
        short num = 5;
        if (equalizer != null) {
            try { num = equalizer.getNumberOfBands(); } catch (Exception ignored) {}
        }
        short[] cur = prefs.loadEqBands(num);
        if (equalizer != null) {
            try {
                for (short i = 0; i < num; i++) cur[i] = equalizer.getBandLevel(i);
            } catch (Exception ignored) {}
        }
        prefs.saveOutputProfile(key, cur, prefs.getBassBoost(), prefs.getVirtualizer(),
                prefs.getReverbPreset(), prefs.getLoudnessGainMb(), prefs.isCompressorEnabled());
    }

    public void checkAudioOutputProfile(boolean notifyUser) {
        String now = getCurrentOutputKey();
        boolean changed = !now.equals(lastOutputKey);
        lastOutputKey = now;
        if (prefs.isAutoOutputProfileEnabled() && prefs.hasOutputProfile(now)) {
            short num = 5;
            if (equalizer != null) {
                try { num = equalizer.getNumberOfBands(); } catch (Exception ignored) {}
            }
            prefs.applyOutputProfileToCurrentPrefs(now, num);
            applySavedEq();
            if (notifyUser && changed) {
                emitMessage("Perfil de sonido aplicado: " + getCurrentOutputLabel());
            }
        }
        if (changed) notifyListeners();
    }

    public void stopAndHideNotification() {
        persistCurrentPosition();
        pause();
        stopForeground(STOP_FOREGROUND_REMOVE);
        isForeground = false;
        notifyListeners();
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacks(monitorTask);
        persistCurrentPosition();
        if (noisyRegistered) {
            try { unregisterReceiver(noisyReceiver); } catch (Exception ignored) {}
            noisyRegistered = false;
        }
        if (outputReceiverRegistered) {
            try { unregisterReceiver(outputChangeReceiver); } catch (Exception ignored) {}
            outputReceiverRegistered = false;
        }
        if (vlcBridge != null) {
            vlcBridge.release();
            vlcBridge = null;
        }
        releaseNextPlayer();
        releasePlayerAndFx();
        if (mediaSession != null) {
            try { mediaSession.release(); } catch (Throwable ignored) {}
            mediaSession = null;
        }
        if (audioManager != null && focusRequest != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try { audioManager.abandonAudioFocusRequest(focusRequest); } catch (Throwable ignored) {}
        }
        super.onDestroy();
    }
}
