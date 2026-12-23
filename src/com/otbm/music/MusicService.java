package com.otbm.music;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.media.audiofx.BassBoost;
import android.media.audiofx.Equalizer;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Binder;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Servicio de reproducción en segundo plano:
 * - Reproduce únicamente la cola de canciones marcadas (como VLC / WMP) o toda la lista.
 * - Sigue sonando aunque apagues la pantalla del Infinix Hot 20.
 * - Integra el ecualizador gráfico real y el refuerzo de graves (Bass Boost).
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
    }

    public class LocalBinder extends Binder {
        public MusicService getService() {
            return MusicService.this;
        }
    }

    private final IBinder binder = new LocalBinder();
    private final List<PlaybackListener> listeners = new ArrayList<>();
    private final Random random = new Random();

    private Prefs prefs;
    private AudioManager audioManager;
    private AudioFocusRequest focusRequest;
    private MediaPlayer player;
    private MediaSession mediaSession;
    private Equalizer equalizer;
    private BassBoost bassBoost;

    private List<Song> queue = new ArrayList<>();
    private int currentIndex = -1;
    private boolean isPrepared = false;
    private boolean isPlayingNow = false;
    private boolean resumeOnFocusGain = false;
    private boolean isForeground = false;

    @Override
    public void onCreate() {
        super.onCreate();
        prefs = new Prefs(this);
        audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        createNotificationChannel();

        mediaSession = new MediaSession(this, "OnlyTheBestMusic");
        mediaSession.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { resume(); }
            @Override public void onPause() { pause(); }
            @Override public void onSkipToNext() { playNext(false); }
            @Override public void onSkipToPrevious() { playPrevious(); }
            @Override public void onSeekTo(long pos) { seekTo((int) pos); }
        });
        mediaSession.setActive(true);

        initPlayer();
    }

    private void initPlayer() {
        releasePlayerAndFx();
        player = new MediaPlayer();
        player.setWakeMode(getApplicationContext(), PowerManager.PARTIAL_WAKE_LOCK);
        player.setAudioAttributes(new AudioAttributes.Builder()
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .build());
        player.setOnPreparedListener(this);
        player.setOnCompletionListener(this);
        player.setOnErrorListener(this);
        attachAudioEffects(player.getAudioSessionId());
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
        } catch (Exception ignored) {
            equalizer = null;
        }

        try {
            bassBoost = new BassBoost(0, sessionId);
            if (bassBoost.getStrengthSupported()) {
                bassBoost.setStrength((short) prefs.getBassBoost());
            }
            bassBoost.setEnabled(prefs.isEqEnabled());
        } catch (Exception ignored) {
            bassBoost = null;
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
        updateMediaSessionState();
        updateNotification();
        for (PlaybackListener l : new ArrayList<>(listeners)) {
            l.onStateChanged();
        }
    }

    public void playQueue(List<Song> newQueue, int startIndex) {
        if (newQueue == null || newQueue.isEmpty()) return;
        queue = new ArrayList<>(newQueue);
        currentIndex = Math.max(0, Math.min(startIndex, queue.size() - 1));
        startCurrentSong();
    }

    /**
     * Actualiza la cola sin interrumpir la canción actual si sigue presente.
     */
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
        notifyListeners();
    }

    private void startCurrentSong() {
        Song song = getCurrentSong();
        if (song == null) return;
        if (!requestAudioFocus()) return;

        try {
            if (player == null) {
                initPlayer();
            } else {
                player.reset();
            }
            isPrepared = false;
            player.setDataSource(getApplicationContext(), song.contentUri);
            player.prepareAsync();
            // Mantiene el servicio activo para que no se corte con la pantalla apagada
            ensureForeground();
            notifyListeners();
        } catch (Exception e) {
            isPrepared = false;
            isPlayingNow = false;
            notifyListeners();
        }
    }

    @Override
    public void onPrepared(MediaPlayer mp) {
        isPrepared = true;
        applySavedEq();
        mp.start();
        isPlayingNow = true;
        ensureForeground();
        notifyListeners();
    }

    @Override
    public void onCompletion(MediaPlayer mp) {
        isPlayingNow = false;
        playNext(true);
    }

    @Override
    public boolean onError(MediaPlayer mp, int what, int extra) {
        isPrepared = false;
        isPlayingNow = false;
        initPlayer();
        notifyListeners();
        return true;
    }

    public void togglePlayPause() {
        if (isPlaying()) {
            pause();
        } else if (isPrepared && player != null && currentIndex >= 0) {
            resume();
        } else if (!queue.isEmpty()) {
            if (currentIndex < 0) currentIndex = 0;
            startCurrentSong();
        }
    }

    public void pause() {
        if (player != null && isPrepared && player.isPlaying()) {
            player.pause();
        }
        isPlayingNow = false;
        notifyListeners();
    }

    public void resume() {
        if (player != null && isPrepared) {
            if (!requestAudioFocus()) return;
            player.start();
            isPlayingNow = true;
            ensureForeground();
            notifyListeners();
        } else if (!queue.isEmpty()) {
            if (currentIndex < 0) currentIndex = 0;
            startCurrentSong();
        }
    }

    public void playNext(boolean fromAutoEnd) {
        if (queue.isEmpty()) {
            pause();
            return;
        }
        int repeatMode = prefs.getRepeatMode();
        if (fromAutoEnd && repeatMode == Prefs.REPEAT_ONE && currentIndex >= 0) {
            seekTo(0);
            resume();
            return;
        }

        if (prefs.isShuffle() && queue.size() > 1) {
            int nextIdx;
            do {
                nextIdx = random.nextInt(queue.size());
            } while (nextIdx == currentIndex);
            currentIndex = nextIdx;
            startCurrentSong();
            return;
        }

        if (currentIndex + 1 < queue.size()) {
            currentIndex++;
            startCurrentSong();
        } else if (repeatMode == Prefs.REPEAT_ALL || !fromAutoEnd) {
            currentIndex = 0;
            startCurrentSong();
        } else {
            seekTo(0);
            isPlayingNow = false;
            notifyListeners();
        }
    }

    public void playPrevious() {
        if (queue.isEmpty()) return;
        if (getCurrentPosition() > 3000) {
            seekTo(0);
            return;
        }
        if (prefs.isShuffle() && queue.size() > 1) {
            int prevIdx;
            do {
                prevIdx = random.nextInt(queue.size());
            } while (prevIdx == currentIndex);
            currentIndex = prevIdx;
            startCurrentSong();
            return;
        }
        if (currentIndex <= 0) {
            currentIndex = queue.size() - 1;
        } else {
            currentIndex--;
        }
        startCurrentSong();
    }

    public void seekTo(int msec) {
        if (player != null && isPrepared) {
            try {
                player.seekTo(Math.max(0, Math.min(msec, player.getDuration())));
                updateMediaSessionState();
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
        try {
            return player != null && isPrepared && player.isPlaying();
        } catch (Exception e) {
            return false;
        }
    }

    public int getCurrentPosition() {
        try {
            return (player != null && isPrepared) ? player.getCurrentPosition() : 0;
        } catch (Exception e) {
            return 0;
        }
    }

    public int getDuration() {
        try {
            if (player != null && isPrepared) return player.getDuration();
        } catch (Exception ignored) {}
        Song s = getCurrentSong();
        return s != null ? (int) s.durationMs : 0;
    }

    // ---- Controles del Ecualizador Gráfico real ----
    public Equalizer getEqualizer() {
        return equalizer;
    }

    public void applySavedEq() {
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
                equalizer.setEnabled(prefs.isEqEnabled());
            } catch (Exception ignored) {}
        }
        if (bassBoost != null) {
            try {
                if (bassBoost.getStrengthSupported()) {
                    bassBoost.setStrength((short) prefs.getBassBoost());
                }
                bassBoost.setEnabled(prefs.isEqEnabled());
            } catch (Exception ignored) {}
        }
    }

    public void setEqEnabled(boolean enabled) {
        prefs.setEqEnabled(enabled);
        try { if (equalizer != null) equalizer.setEnabled(enabled); } catch (Exception ignored) {}
        try { if (bassBoost != null) bassBoost.setEnabled(enabled); } catch (Exception ignored) {}
    }

    public void setBandLevel(short band, short levelMb) {
        if (equalizer == null) return;
        try {
            short[] range = equalizer.getBandLevelRange();
            short clamped = (short) Math.max(range[0], Math.min(range[1], levelMb));
            equalizer.setBandLevel(band, clamped);
            short num = equalizer.getNumberOfBands();
            short[] all = new short[num];
            for (short i = 0; i < num; i++) {
                all[i] = equalizer.getBandLevel(i);
            }
            prefs.setEqPreset(-1);
            prefs.saveEqBands(all);
        } catch (Exception ignored) {}
    }

    public void applyPreset(short presetIdx) {
        if (equalizer == null) return;
        try {
            equalizer.usePreset(presetIdx);
            short num = equalizer.getNumberOfBands();
            short[] all = new short[num];
            for (short i = 0; i < num; i++) {
                all[i] = equalizer.getBandLevel(i);
            }
            prefs.setEqPreset(presetIdx);
            prefs.saveEqBands(all);
        } catch (Exception ignored) {}
    }

    public void resetEqualizer() {
        if (equalizer == null) return;
        try {
            short num = equalizer.getNumberOfBands();
            short[] zeros = new short[num];
            for (short i = 0; i < num; i++) {
                equalizer.setBandLevel(i, (short) 0);
                zeros[i] = 0;
            }
            prefs.setEqPreset(-1);
            prefs.saveEqBands(zeros);
        } catch (Exception ignored) {}
        setBassBoostStrength(0);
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
    }

    public boolean isBassBoostSupported() {
        try {
            return bassBoost != null && bassBoost.getStrengthSupported();
        } catch (Exception e) {
            return false;
        }
    }

    // ---- Foco de audio (se pausa si entra una llamada) ----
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

    // ---- Notificación con botones en pantalla bloqueada ----
    private void createNotificationChannel() {
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        NotificationChannel ch = new NotificationChannel(
                CHANNEL_ID,
                "Reproducción de música",
                NotificationManager.IMPORTANCE_LOW
        );
        ch.setDescription("Controles para reproducir tu música con la pantalla apagada");
        ch.setShowBadge(false);
        nm.createNotificationChannel(ch);
    }

    private void ensureForeground() {
        Notification n = buildNotification();
        if (n == null) return;
        if (!isForeground) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIF_ID, n,
                        android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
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
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getService(this, reqCode, i, flags);
    }

    private Notification buildNotification() {
        Song s = getCurrentSong();
        if (s == null) return null;

        Intent openIntent = new Intent(this, MainActivity.class);
        openIntent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent contentPi = PendingIntent.getActivity(
                this, 0, openIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        boolean playing = isPlaying();
        Notification.Builder b = new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notif_music)
                .setContentTitle(s.title)
                .setContentText(s.folder + " · " + s.artist)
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

        return b.build();
    }

    private void updateMediaSessionState() {
        if (mediaSession == null) return;
        int state = isPlaying() ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED;
        long actions = PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE |
                PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_SKIP_TO_NEXT |
                PlaybackState.ACTION_SKIP_TO_PREVIOUS | PlaybackState.ACTION_SEEK_TO;
        PlaybackState ps = new PlaybackState.Builder()
                .setActions(actions)
                .setState(state, getCurrentPosition(), 1.0f)
                .build();
        mediaSession.setPlaybackState(ps);
    }

    public void stopAndHideNotification() {
        pause();
        stopForeground(STOP_FOREGROUND_REMOVE);
        isForeground = false;
        notifyListeners();
    }

    @Override
    public void onDestroy() {
        releasePlayerAndFx();
        if (mediaSession != null) {
            mediaSession.release();
            mediaSession = null;
        }
        if (audioManager != null && focusRequest != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            audioManager.abandonAudioFocusRequest(focusRequest);
        }
        super.onDestroy();
    }
}
