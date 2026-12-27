package com.otbm.music;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.media.AudioManager;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.media.MediaPlayer;
import android.media.PlaybackParams;
import android.media.audiofx.PresetReverb;
import android.media.audiofx.Virtualizer;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Reproductor de video completo (Bloque 6 — v2.5):
 * - MP4, MKV, AVI, MOV, TS, M2TS, WebM (avisos honestos para DVD ISO o códecs que exijan LibVLC).
 * - Decodificación HW por defecto + visor de códecs del teléfono.
 * - Proporciones (Ajustar, Rellenar, Estirar, 16:9, 4:3, Original), rotación y zoom táctil (1x–3x).
 * - Modo panorámico 360° (arrastre / giroscopio) y Audio 3D (Virtualizer + Reverb).
 * - Subtítulos externos (.srt / .ass / .ssa) e incrustados, pistas de audio, velocidad y sincronía ms.
 * - Gestos: izquierda = Brillo, derecha = Volumen, horizontal = Adelantar/Retroceder.
 * - Transmitir a TV (Ajustes Cast/Miracast y DLNA AVTransport directo por Wi-Fi).
 */
public class VideoPlayerActivity extends Activity implements SurfaceHolder.Callback, SensorEventListener {

    private static final int REQ_PICK_SUB = 701;
    private static final String[] ASPECT_LABELS = {"Ajustar", "Rellenar", "Estirar", "16:9", "4:3", "Original"};

    private long videoId;
    private String videoTitle = "Video";
    private String videoPath = "";
    private Uri videoUri;

    private Prefs prefs;
    private SharedPreferences videoPosSp;
    private AudioManager audioManager;
    private SensorManager sensorManager;
    private Sensor rotSensor;

    private FrameLayout rootFrame;
    private SurfaceView surfaceView;
    private SurfaceHolder surfaceHolder;
    private MediaPlayer player;
    private Virtualizer virtualizer;
    private PresetReverb reverb;
    private boolean isPrepared = false;
    private int videoW = 0, videoH = 0;

    private int aspectMode = 0;
    private int rotationMode = 0; // 0=Auto, 1=Landscape, 2=Portrait
    private float zoomScale = 1.0f;
    private float panX = 0f, panY = 0f;
    private boolean mode360 = false;
    private boolean audio3d = false;
    private float playbackSpeed = 1.0f;

    private List<SubtitleParser.Cue> externalSubs = new ArrayList<>();
    private TextView subtitleTv;
    private TextView gestureHud;
    private LinearLayout controlsOverlay;
    private TextView playPauseBtn, curTimeTv, totTimeTv, aspectBtn, rotBtn, mode360Btn, audio3dBtn, speedBtn;
    private SeekBar seekBar;
    private boolean seeking = false;
    private boolean controlsVisible = true;

    private ScaleGestureDetector scaleDetector;
    private float downX, downY, startBright, lastTouchX, lastTouchY;
    private int startVol, startSeekMs, gestureMode = 0; // 0=none,1=bright,2=vol,3=seek,4=pan
    // v3.8: bloqueo táctil, doble toque ±10s, velocidad 2x manteniendo pulsado y PiP
    private boolean screenLocked = false;
    private TextView unlockBtn;
    private long lastTapMs = 0L;
    private float lastTapX = 0f;
    private boolean hold2xActive = false;
    private float preHoldSpeed = 1.0f;
    // v3.9: motor híbrido MediaPlayer / LibVLC (HW+SW) + modo audio en segundo plano
    private VlcVideoHelper vlcHelper;
    private boolean useVlcEngine = false;
    private boolean vlcHwDecode = true;
    private boolean bgAudioMode = false;
    private TextView engineBtn, bgAudioBtn;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable hold2xTask = new Runnable() {
        @Override public void run() {
            if (!screenLocked && gestureMode == 0 && vIsPlaying()) {
                hold2xActive = true;
                preHoldSpeed = playbackSpeed;
                applyTempSpeed(2.0f);
                gestureHud.setText("⏩ 2.0x (mantén pulsado)");
                gestureHud.setVisibility(View.VISIBLE);
            }
        }
    };
    private ServerSocket castServer;
    private volatile boolean castRunning = false;

    private final Runnable tickTask = new Runnable() {
        @Override
        public void run() {
            updateProgressAndSubs();
            handler.postDelayed(this, 250);
        }
    };

    private final Runnable hideTask = new Runnable() {
        @Override
        public void run() {
            if (vIsPlaying()) {
                setControlsVisible(false);
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                | WindowManager.LayoutParams.FLAG_FULLSCREEN);

        prefs = new Prefs(this);
        videoPosSp = getSharedPreferences("otbm_video_pos", MODE_PRIVATE);
        audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        sensorManager = (SensorManager) getSystemService(Context.SENSOR_SERVICE);
        if (sensorManager != null) rotSensor = sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR);

        Intent i = getIntent();
        videoId = i.getLongExtra("id", -1L);
        String t = i.getStringExtra("title");
        if (t != null) videoTitle = t;
        String p = i.getStringExtra("path");
        if (p != null) videoPath = p;
        String u = i.getStringExtra("uri");
        if (u != null && !u.isEmpty()) videoUri = Uri.parse(u);
        else if (i.getData() != null) {
            videoUri = i.getData();
            if ("Video".equals(videoTitle) && videoUri.getLastPathSegment() != null) {
                videoTitle = videoUri.getLastPathSegment();
            }
        }

        playbackSpeed = prefs.getPlaybackSpeed();

        // Autocarga de subtítulos externos (.srt/.ass/.ssa) con el mismo nombre
        List<SubtitleParser.Cue> autoSubs = SubtitleParser.findAndLoadForMedia(videoPath);
        if (autoSubs != null) externalSubs = autoSubs;

        buildUi();
        handler.post(tickTask);
    }

    private void buildUi() {
        rootFrame = new FrameLayout(this);
        rootFrame.setBackgroundColor(Color.BLACK);

        surfaceView = new SurfaceView(this);
        surfaceHolder = surfaceView.getHolder();
        surfaceHolder.addCallback(this);
        rootFrame.addView(surfaceView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER));

        // Subtítulos encima del video
        subtitleTv = new TextView(this);
        subtitleTv.setTextColor(Color.WHITE);
        subtitleTv.setTextSize(17);
        subtitleTv.setTypeface(null, Typeface.BOLD);
        subtitleTv.setGravity(Gravity.CENTER);
        subtitleTv.setShadowLayer(4f, 0f, 2f, Color.BLACK);
        subtitleTv.setPadding(dp(18), dp(6), dp(18), dp(6));
        subtitleTv.setBackgroundColor(0x66000000);
        subtitleTv.setVisibility(View.GONE);
        FrameLayout.LayoutParams subLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        subLp.bottomMargin = dp(86);
        rootFrame.addView(subtitleTv, subLp);

        // HUD flotante para gestos (Brillo / Volumen / Adelantar)
        gestureHud = new TextView(this);
        gestureHud.setTextColor(Color.WHITE);
        gestureHud.setTextSize(16);
        gestureHud.setTypeface(null, Typeface.BOLD);
        gestureHud.setPadding(dp(18), dp(10), dp(18), dp(10));
        gestureHud.setBackground(roundRect(0xCC111418, 18));
        gestureHud.setVisibility(View.GONE);
        rootFrame.addView(gestureHud, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));

        // Capa de controles superpuestos
        controlsOverlay = new LinearLayout(this);
        controlsOverlay.setOrientation(LinearLayout.VERTICAL);

        // Barra superior
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setBackgroundColor(0xAA000000);
        topBar.setPadding(dp(10), dp(12), dp(10), dp(12));

        TextView backBtn = makePill("←", 0x33FFFFFF);
        backBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });
        topBar.addView(backBtn);

        TextView titleTv = new TextView(this);
        titleTv.setText(videoTitle);
        titleTv.setTextColor(Color.WHITE);
        titleTv.setTextSize(15);
        titleTv.setTypeface(null, Typeface.BOLD);
        titleTv.setSingleLine(true);
        titleTv.setEllipsize(TextUtils.TruncateAt.END);
        titleTv.setPadding(dp(10), 0, dp(10), 0);
        topBar.addView(titleTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        engineBtn = makePill("HW", 0x5534A853);
        engineBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (!useVlcEngine) {
                    switchToVlcEngine(true);
                } else if (vlcHwDecode) {
                    switchToVlcEngine(false);
                } else {
                    switchToNativeEngine();
                }
                scheduleHide();
            }
        });
        topBar.addView(engineBtn);

        TextView castBtn = makePill("📺 TV", 0x551A73E8);
        castBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showCastDialog(); }
        });
        topBar.addView(castBtn, gapLeft(6));

        TextView shareBtn = makePill("📤", 0x33FFFFFF);
        shareBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Uri shareUri = ShareFileProvider.getShareableUri(VideoPlayerActivity.this, videoUri, videoPath);
                if (shareUri == null) {
                    Toast.makeText(VideoPlayerActivity.this, "No se pudo compartir este video", Toast.LENGTH_SHORT).show();
                    return;
                }
                Intent si = new Intent(Intent.ACTION_SEND);
                si.setType(ShareFileProvider.guessMimeType(videoPath, "video/*"));
                si.putExtra(Intent.EXTRA_STREAM, shareUri);
                si.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                try {
                    startActivity(Intent.createChooser(si, "Compartir video con…"));
                } catch (Exception e) {
                    Toast.makeText(VideoPlayerActivity.this, "No hay apps disponibles para compartir", Toast.LENGTH_SHORT).show();
                }
            }
        });
        topBar.addView(shareBtn, gapLeft(6));

        TextView infoBtn = makePill("⚙", 0x33FFFFFF);
        LinearLayout.LayoutParams ibLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ibLp.leftMargin = dp(6);
        infoBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showVideoOptionsDialog(); }
        });
        topBar.addView(infoBtn, ibLp);
        controlsOverlay.addView(topBar);

        // Espaciador central transparente
        View spacer = new View(this);
        controlsOverlay.addView(spacer, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Panel inferior de controles
        LinearLayout bottomBar = new LinearLayout(this);
        bottomBar.setOrientation(LinearLayout.VERTICAL);
        bottomBar.setBackgroundColor(0xBB000000);
        bottomBar.setPadding(dp(14), dp(10), dp(14), dp(14));

        // Fila de funciones rápidas (Proporción, Rotación, 360°, Audio 3D, Velocidad)
        LinearLayout chipRow = new LinearLayout(this);
        chipRow.setOrientation(LinearLayout.HORIZONTAL);
        chipRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams crLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        crLp.bottomMargin = dp(8);

        aspectBtn = makePill("Ajustar", 0x33FFFFFF);
        aspectBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                aspectMode = (aspectMode + 1) % ASPECT_LABELS.length;
                aspectBtn.setText(ASPECT_LABELS[aspectMode]);
                applyVideoTransform();
                scheduleHide();
            }
        });
        chipRow.addView(aspectBtn);

        rotBtn = makePill("↻ Auto", 0x33FFFFFF);
        rotBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                rotationMode = (rotationMode + 1) % 3;
                if (rotationMode == 0) {
                    setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR);
                    rotBtn.setText("↻ Auto");
                } else if (rotationMode == 1) {
                    setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
                    rotBtn.setText("↻ Horiz.");
                } else {
                    setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT);
                    rotBtn.setText("↻ Vert.");
                }
                scheduleHide();
            }
        });
        chipRow.addView(rotBtn, gapLeft(6));

        mode360Btn = makePill("Panor.", 0x33FFFFFF);
        mode360Btn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                toggle360Mode();
                scheduleHide();
            }
        });
        chipRow.addView(mode360Btn, gapLeft(6));

        audio3dBtn = makePill("3D", 0x33FFFFFF);
        audio3dBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                audio3d = !audio3d;
                applyAudio3d();
                audio3dBtn.setBackground(roundRect(audio3d ? 0xFF34A853 : 0x33FFFFFF, 14));
                Toast.makeText(VideoPlayerActivity.this,
                        audio3d ? "Audio 3D espacial activado" : "Audio 3D desactivado", Toast.LENGTH_SHORT).show();
                scheduleHide();
            }
        });
        chipRow.addView(audio3dBtn, gapLeft(6));

        speedBtn = makePill(fmtSpeed(playbackSpeed), 0x33FFFFFF);
        speedBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                float[] spds = {0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f};
                int idx = 0;
                for (int k = 0; k < spds.length; k++) {
                    if (Math.abs(playbackSpeed - spds[k]) < 0.05f) { idx = k; break; }
                }
                playbackSpeed = spds[(idx + 1) % spds.length];
                applySpeed();
                speedBtn.setText(fmtSpeed(playbackSpeed));
                scheduleHide();
            }
        });
        chipRow.addView(speedBtn, gapLeft(6));

        TextView pipBtn = makePill("⧉ PiP", 0x33FFFFFF);
        pipBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                enterPipSafely();
            }
        });
        chipRow.addView(pipBtn, gapLeft(6));

        TextView lockBtn = makePill("🔒", 0x33FFFFFF);
        lockBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                screenLocked = true;
                setControlsVisible(false);
                if (unlockBtn != null) unlockBtn.setVisibility(View.VISIBLE);
                Toast.makeText(VideoPlayerActivity.this, "Pantalla bloqueada", Toast.LENGTH_SHORT).show();
            }
        });
        chipRow.addView(lockBtn, gapLeft(6));

        bgAudioBtn = makePill("🎧 2.º", 0x33FFFFFF);
        bgAudioBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                bgAudioMode = !bgAudioMode;
                bgAudioBtn.setBackground(roundRect(bgAudioMode ? 0xFF34A853 : 0x33FFFFFF, 14));
                Toast.makeText(VideoPlayerActivity.this,
                        bgAudioMode ? "Audio en 2.º plano ACTIVADO (sigue sonando al salir)" : "Audio en 2.º plano desactivado",
                        Toast.LENGTH_SHORT).show();
                scheduleHide();
            }
        });
        chipRow.addView(bgAudioBtn, gapLeft(6));
        bottomBar.addView(chipRow, crLp);

        // SeekBar + tiempos
        LinearLayout seekRow = new LinearLayout(this);
        seekRow.setOrientation(LinearLayout.HORIZONTAL);
        seekRow.setGravity(Gravity.CENTER_VERTICAL);

        curTimeTv = new TextView(this);
        curTimeTv.setText("0:00");
        curTimeTv.setTextColor(Color.WHITE);
        curTimeTv.setTextSize(12);
        seekRow.addView(curTimeTv);

        seekBar = new SeekBar(this);
        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onStartTrackingTouch(SeekBar sb) { seeking = true; }
            @Override public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                if (fromUser) curTimeTv.setText(fmtMs(progress));
            }
            @Override public void onStopTrackingTouch(SeekBar sb) {
                seeking = false;
                vSeekTo(sb.getProgress());
                scheduleHide();
            }
        });
        seekRow.addView(seekBar, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        totTimeTv = new TextView(this);
        totTimeTv.setText("0:00");
        totTimeTv.setTextColor(Color.WHITE);
        totTimeTv.setTextSize(12);
        seekRow.addView(totTimeTv);
        bottomBar.addView(seekRow);

        // Botones -10s, Play/Pausa, +10s, Subtítulos
        LinearLayout ctrlRow = new LinearLayout(this);
        ctrlRow.setOrientation(LinearLayout.HORIZONTAL);
        ctrlRow.setGravity(Gravity.CENTER);
        ctrlRow.setPadding(0, dp(8), 0, 0);

        TextView rewBtn = makePill("−10s", 0x33FFFFFF);
        rewBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                vSeekTo(Math.max(0, vGetPos() - 10000));
                scheduleHide();
            }
        });
        ctrlRow.addView(rewBtn);

        playPauseBtn = makePill("⏸", 0xFF1A73E8);
        playPauseBtn.setTextSize(20);
        playPauseBtn.setPadding(dp(26), dp(8), dp(26), dp(8));
        playPauseBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                togglePlayPause();
                scheduleHide();
            }
        });
        ctrlRow.addView(playPauseBtn, gapLeft(14));

        TextView fwdBtn = makePill("+10s", 0x33FFFFFF);
        fwdBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                vSeekTo(Math.min(Math.max(1, vGetDur()), vGetPos() + 10000));
                scheduleHide();
            }
        });
        ctrlRow.addView(fwdBtn, gapLeft(14));

        TextView subBtn = makePill("💬 Subt.", 0x33FFFFFF);
        subBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showSubtitleOptionsDialog(); }
        });
        ctrlRow.addView(subBtn, gapLeft(14));

        bottomBar.addView(ctrlRow);
        controlsOverlay.addView(bottomBar);
        rootFrame.addView(controlsOverlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Pinch-to-zoom (1x–3x)
        scaleDetector = new ScaleGestureDetector(this, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScale(ScaleGestureDetector d) {
                zoomScale = Math.max(1.0f, Math.min(3.0f, zoomScale * d.getScaleFactor()));
                if (zoomScale <= 1.02f) { panX = 0f; panY = 0f; }
                applyVideoTransform();
                gestureHud.setText(String.format(Locale.US, "Zoom %.1fx", zoomScale));
                gestureHud.setVisibility(View.VISIBLE);
                return true;
            }
        });

        rootFrame.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View v, MotionEvent ev) {
                scaleDetector.onTouchEvent(ev);
                if (scaleDetector.isInProgress()) return true;
                handleTouchGesture(ev);
                return true;
            }
        });

        unlockBtn = makePill("🔓 Desbloquear", 0xCC111418);
        unlockBtn.setPadding(dp(16), dp(10), dp(16), dp(10));
        unlockBtn.setVisibility(View.GONE);
        unlockBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                screenLocked = false;
                unlockBtn.setVisibility(View.GONE);
                setControlsVisible(true);
                scheduleHide();
            }
        });
        FrameLayout.LayoutParams ulLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.START);
        ulLp.topMargin = dp(24);
        ulLp.leftMargin = dp(20);
        rootFrame.addView(unlockBtn, ulLp);

        setContentView(rootFrame);
        scheduleHide();
    }

    private void handleTouchGesture(MotionEvent ev) {
        if (screenLocked) {
            if (ev.getActionMasked() == MotionEvent.ACTION_UP && unlockBtn != null) {
                unlockBtn.setVisibility(View.VISIBLE);
                handler.postDelayed(new Runnable() {
                    @Override public void run() {
                        if (screenLocked && unlockBtn != null) unlockBtn.setVisibility(View.GONE);
                    }
                }, 2500);
            }
            return;
        }
        int w = Math.max(1, rootFrame.getWidth());
        int h = Math.max(1, rootFrame.getHeight());
        int action = ev.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            downX = ev.getX();
            downY = ev.getY();
            lastTouchX = downX;
            lastTouchY = downY;
            gestureMode = 0;
            WindowManager.LayoutParams lp = getWindow().getAttributes();
            startBright = lp.screenBrightness < 0 ? 0.5f : lp.screenBrightness;
            startVol = audioManager != null ? audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) : 0;
            startSeekMs = vGetPos();
            handler.removeCallbacks(hold2xTask);
            handler.postDelayed(hold2xTask, 520);
        } else if (action == MotionEvent.ACTION_MOVE) {
            float dx = ev.getX() - downX;
            float dy = ev.getY() - downY;
            if (Math.abs(dx) > dp(14) || Math.abs(dy) > dp(14)) {
                handler.removeCallbacks(hold2xTask);
            }
            if (hold2xActive) return;
            if (gestureMode == 0 && (Math.abs(dx) > dp(16) || Math.abs(dy) > dp(16))) {
                if (mode360 || zoomScale > 1.05f) {
                    gestureMode = 4;
                } else if (Math.abs(dx) > Math.abs(dy)) {
                    gestureMode = 3;
                } else {
                    gestureMode = (downX < w / 2f) ? 1 : 2;
                }
            }
            if (gestureMode == 1) {
                float nb = Math.max(0.05f, Math.min(1f, startBright - dy / (h * 0.7f)));
                WindowManager.LayoutParams lp = getWindow().getAttributes();
                lp.screenBrightness = nb;
                getWindow().setAttributes(lp);
                gestureHud.setText("☀ Brillo " + Math.round(nb * 100) + "%");
                gestureHud.setVisibility(View.VISIBLE);
            } else if (gestureMode == 2 && audioManager != null) {
                int max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
                int nv = Math.max(0, Math.min(max, startVol + Math.round((-dy / (h * 0.7f)) * max)));
                audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, nv, 0);
                gestureHud.setText("🔊 Volumen " + Math.round(nv * 100f / Math.max(1, max)) + "%");
                gestureHud.setVisibility(View.VISIBLE);
            } else if (gestureMode == 3 && vGetDur() > 0) {
                int dur = Math.max(1, vGetDur());
                int deltaMs = Math.round((dx / w) * 90000f);
                int target = Math.max(0, Math.min(dur, startSeekMs + deltaMs));
                vSeekTo(target);
                gestureHud.setText((deltaMs >= 0 ? "⏩ " : "⏪ ") + fmtMs(target));
                gestureHud.setVisibility(View.VISIBLE);
            } else if (gestureMode == 4) {
                panX += ev.getX() - lastTouchX;
                panY += ev.getY() - lastTouchY;
                applyVideoTransform();
            }
            lastTouchX = ev.getX();
            lastTouchY = ev.getY();
        } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            handler.removeCallbacks(hold2xTask);
            if (hold2xActive) {
                hold2xActive = false;
                applyTempSpeed(preHoldSpeed);
                gestureHud.setVisibility(View.GONE);
                gestureMode = 0;
                return;
            }
            gestureHud.setVisibility(View.GONE);
            if (gestureMode == 0 && action == MotionEvent.ACTION_UP) {
                long now = System.currentTimeMillis();
                if (now - lastTapMs < 300 && Math.abs(downX - lastTapX) < w * 0.35f && vGetDur() > 0) {
                    int dur = Math.max(1, vGetDur());
                    boolean forward = downX >= w / 2f;
                    int delta = forward ? 10000 : -10000;
                    int target = Math.max(0, Math.min(dur, vGetPos() + delta));
                    vSeekTo(target);
                    gestureHud.setText(forward ? "⏩ +10s" : "⏪ −10s");
                    gestureHud.setVisibility(View.VISIBLE);
                    handler.postDelayed(new Runnable() {
                        @Override public void run() {
                            if (!hold2xActive && gestureHud != null) gestureHud.setVisibility(View.GONE);
                        }
                    }, 650);
                    lastTapMs = 0L;
                } else {
                    lastTapMs = now;
                    lastTapX = downX;
                    setControlsVisible(!controlsVisible);
                    if (controlsVisible) scheduleHide();
                }
            }
            gestureMode = 0;
        }
    }

    private void applyTempSpeed(float spd) {
        if (useVlcEngine && vlcHelper != null) {
            vlcHelper.setRate(spd);
            return;
        }
        if (player == null || !isPrepared || Build.VERSION.SDK_INT < 23) return;
        try {
            PlaybackParams pp = player.getPlaybackParams();
            pp.setSpeed(spd);
            player.setPlaybackParams(pp);
        } catch (Throwable ignored) {}
    }

    private void enterPipSafely() {
        if (Build.VERSION.SDK_INT < 26) {
            Toast.makeText(this, "PiP requiere Android 8.0+", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            android.app.PictureInPictureParams.Builder b = new android.app.PictureInPictureParams.Builder();
            if (videoW > 0 && videoH > 0) {
                int rw = Math.max(1, videoW);
                int rh = Math.max(1, videoH);
                float ratio = rw / (float) rh;
                if (ratio < 0.42f) { rw = 42; rh = 100; }
                else if (ratio > 2.38f) { rw = 238; rh = 100; }
                b.setAspectRatio(new android.util.Rational(rw, rh));
            }
            setControlsVisible(false);
            enterPictureInPictureMode(b.build());
        } catch (Throwable t) {
            Toast.makeText(this, "PiP no disponible en este equipo", Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        if (!bgAudioMode && Build.VERSION.SDK_INT >= 26 && vIsPlaying() && !isFinishing()) {
            enterPipSafely();
        }
    }

    @Override
    public void onPictureInPictureModeChanged(boolean isInPictureInPictureMode, android.content.res.Configuration newConfig) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig);
        if (isInPictureInPictureMode) {
            setControlsVisible(false);
            if (unlockBtn != null) unlockBtn.setVisibility(View.GONE);
        }
    }

    private void toggle360Mode() {
        mode360 = !mode360;
        if (mode360) {
            zoomScale = Math.max(zoomScale, 1.6f);
            mode360Btn.setBackground(roundRect(0xFF1A73E8, 14));
            if (sensorManager != null && rotSensor != null) {
                sensorManager.registerListener(this, rotSensor, SensorManager.SENSOR_DELAY_GAME);
            }
            Toast.makeText(this, "Modo panorámico 360° activo (arrastra o mueve el teléfono)", Toast.LENGTH_SHORT).show();
        } else {
            zoomScale = 1.0f;
            panX = 0f;
            panY = 0f;
            mode360Btn.setBackground(roundRect(0x33FFFFFF, 14));
            if (sensorManager != null) sensorManager.unregisterListener(this);
        }
        applyVideoTransform();
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        if (!mode360 || event.sensor.getType() != Sensor.TYPE_ROTATION_VECTOR) return;
        float[] rm = new float[9];
        SensorManager.getRotationMatrixFromVector(rm, event.values);
        float[] ori = new float[3];
        SensorManager.getOrientation(rm, ori);
        panX = -ori[0] * dp(180);
        panY = ori[1] * dp(120);
        applyVideoTransform();
    }

    @Override public void onAccuracyChanged(Sensor sensor, int accuracy) {}

    private void applyVideoTransform() {
        if (surfaceView == null || rootFrame == null) return;
        int rw = rootFrame.getWidth();
        int rh = rootFrame.getHeight();
        if (rw <= 0 || rh <= 0 || videoW <= 0 || videoH <= 0) return;

        float targetRatio = videoW / (float) videoH;
        if (aspectMode == 3) targetRatio = 16f / 9f;
        else if (aspectMode == 4) targetRatio = 4f / 3f;

        int newW = rw, newH = rh;
        if (aspectMode == 0 || aspectMode == 3 || aspectMode == 4) { // Ajustar / 16:9 / 4:3
            if (rw / (float) rh > targetRatio) { newH = rh; newW = Math.round(rh * targetRatio); }
            else { newW = rw; newH = Math.round(rw / targetRatio); }
        } else if (aspectMode == 1) { // Rellenar / Recortar
            if (rw / (float) rh > targetRatio) { newW = rw; newH = Math.round(rw / targetRatio); }
            else { newH = rh; newW = Math.round(rh * targetRatio); }
        } else if (aspectMode == 5) { // Original
            newW = Math.min(videoW, rw * 2);
            newH = Math.min(videoH, rh * 2);
        }

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(newW, newH, Gravity.CENTER);
        surfaceView.setLayoutParams(lp);
        surfaceView.setScaleX(zoomScale);
        surfaceView.setScaleY(zoomScale);
        float maxPanX = Math.max(0f, (newW * zoomScale - rw) / 2f + (mode360 ? dp(120) : 0));
        float maxPanY = Math.max(0f, (newH * zoomScale - rh) / 2f + (mode360 ? dp(80) : 0));
        panX = Math.max(-maxPanX, Math.min(maxPanX, panX));
        panY = Math.max(-maxPanY, Math.min(maxPanY, panY));
        surfaceView.setTranslationX(panX);
        surfaceView.setTranslationY(panY);
    }

    private void applyAudio3d() {
        try {
            if (virtualizer != null) {
                virtualizer.setStrength((short) (audio3d ? 900 : prefs.getVirtualizer()));
                virtualizer.setEnabled(audio3d || prefs.getVirtualizer() > 0);
            }
            if (reverb != null) {
                reverb.setPreset((short) (audio3d ? 3 : 0));
                reverb.setEnabled(audio3d);
                if (player != null) {
                    if (audio3d) {
                        player.attachAuxEffect(reverb.getId());
                        player.setAuxEffectSendLevel(0.45f);
                    } else {
                        player.setAuxEffectSendLevel(0f);
                    }
                }
            }
        } catch (Exception ignored) {}
    }

    private void applySpeed() {
        if (useVlcEngine && vlcHelper != null) {
            vlcHelper.setRate(playbackSpeed);
            return;
        }
        if (player == null || !isPrepared) return;
        try {
            PlaybackParams pp = player.getPlaybackParams();
            pp.setSpeed(playbackSpeed);
            pp.setPitch(1.0f);
            player.setPlaybackParams(pp);
        } catch (Exception ignored) {}
    }

    private boolean vIsPlaying() {
        if (useVlcEngine) return vlcHelper != null && vlcHelper.isPlaying();
        return player != null && isPrepared && player.isPlaying();
    }

    private int vGetPos() {
        if (useVlcEngine) return vlcHelper != null ? vlcHelper.getCurrentPosition() : 0;
        return (player != null && isPrepared) ? player.getCurrentPosition() : 0;
    }

    private int vGetDur() {
        if (useVlcEngine) return vlcHelper != null ? vlcHelper.getDuration() : 0;
        return (player != null && isPrepared) ? player.getDuration() : 0;
    }

    private void vSeekTo(int ms) {
        if (useVlcEngine) {
            if (vlcHelper != null) vlcHelper.seekTo(ms);
            return;
        }
        if (player != null && isPrepared) player.seekTo(ms);
    }

    private void updateEngineChipLabel() {
        if (engineBtn == null) return;
        if (!useVlcEngine) {
            engineBtn.setText("HW");
            engineBtn.setBackground(roundRect(0x5534A853, 14));
        } else if (vlcHwDecode) {
            engineBtn.setText("VLC·HW");
            engineBtn.setBackground(roundRect(0x661A73E8, 14));
        } else {
            engineBtn.setText("VLC·SW");
            engineBtn.setBackground(roundRect(0x66F6AD55, 14));
        }
    }

    private void switchToNativeEngine() {
        int keepPos = vGetPos();
        if (keepPos > 2000) videoPosSp.edit().putInt("v_" + videoId, keepPos).apply();
        useVlcEngine = false;
        updateEngineChipLabel();
        if (surfaceHolder != null) initPlayer(surfaceHolder);
        Toast.makeText(this, "Motor nativo HW activado", Toast.LENGTH_SHORT).show();
    }

    private void switchToVlcEngine(boolean hwDecode) {
        int keepPos = vGetPos();
        if (keepPos <= 0) keepPos = videoPosSp.getInt("v_" + videoId, 0);
        releasePlayer();
        useVlcEngine = true;
        vlcHwDecode = hwDecode;
        updateEngineChipLabel();
        if (surfaceView == null) return;
        final int startPos = keepPos;
        try {
            vlcHelper = new VlcVideoHelper(this, new VlcVideoHelper.Listener() {
                @Override public void onPlaying() {
                    isPrepared = true;
                    if (playPauseBtn != null) playPauseBtn.setText("⏸");
                    int dur = vGetDur();
                    if (dur > 0 && totTimeTv != null) totTimeTv.setText(fmtMs(dur));
                    scheduleHide();
                }
                @Override public void onPaused() {
                    if (playPauseBtn != null) playPauseBtn.setText("▶");
                }
                @Override public void onEnded() {
                    if (playPauseBtn != null) playPauseBtn.setText("▶");
                    videoPosSp.edit().remove("v_" + videoId).apply();
                    setControlsVisible(true);
                }
                @Override public void onError(String message) {
                    if (vlcHwDecode) {
                        // Reintento automático a decodificación por software LibVLC
                        switchToVlcEngine(false);
                    } else {
                        Toast.makeText(VideoPlayerActivity.this, message, Toast.LENGTH_LONG).show();
                    }
                }
                @Override public void onVideoSize(int width, int height) {
                    videoW = width;
                    videoH = height;
                    applyVideoTransform();
                }
            });
            vlcHelper.play(surfaceView, videoPath, videoUri, startPos, playbackSpeed, hwDecode);
            Toast.makeText(this, hwDecode ? "LibVLC (HW) activado" : "LibVLC (SW multinúcleo) activado", Toast.LENGTH_SHORT).show();
        } catch (Throwable t) {
            Toast.makeText(this, "No se pudo iniciar LibVLC: " + t.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    @Override
    public void surfaceCreated(SurfaceHolder holder) {
        if (useVlcEngine) {
            if (vlcHelper == null) switchToVlcEngine(vlcHwDecode);
        } else {
            initPlayer(holder);
        }
    }

    @Override
    public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
        if (useVlcEngine && vlcHelper != null) vlcHelper.updateWindowSize(width, height);
        applyVideoTransform();
    }

    @Override
    public void surfaceDestroyed(SurfaceHolder holder) {
        saveVideoPos();
        if (!bgAudioMode) {
            releasePlayer();
        }
    }

    private void initPlayer(SurfaceHolder holder) {
        releasePlayer();
        try {
            player = new MediaPlayer();
            player.setDisplay(holder);
            player.setAudioStreamType(AudioManager.STREAM_MUSIC);
            if (videoUri != null) player.setDataSource(this, videoUri);
            else player.setDataSource(videoPath);
            player.setOnVideoSizeChangedListener(new MediaPlayer.OnVideoSizeChangedListener() {
                @Override
                public void onVideoSizeChanged(MediaPlayer mp, int width, int height) {
                    videoW = width;
                    videoH = height;
                    applyVideoTransform();
                }
            });
            player.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
                @Override
                public void onPrepared(MediaPlayer mp) {
                    isPrepared = true;
                    videoW = mp.getVideoWidth();
                    videoH = mp.getVideoHeight();
                    applyVideoTransform();
                    try {
                        int sid = mp.getAudioSessionId();
                        virtualizer = new Virtualizer(0, sid);
                        reverb = new PresetReverb(0, sid);
                        applyAudio3d();
                    } catch (Exception ignored) {}
                    int saved = videoPosSp.getInt("v_" + videoId, 0);
                    if (saved > 2000 && saved < mp.getDuration() - 3000) mp.seekTo(saved);
                    mp.start();
                    if (Math.abs(playbackSpeed - 1.0f) > 0.02f) applySpeed();
                    playPauseBtn.setText("⏸");
                    totTimeTv.setText(fmtMs(mp.getDuration()));
                    scheduleHide();
                }
            });
            player.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
                @Override
                public void onCompletion(MediaPlayer mp) {
                    playPauseBtn.setText("▶");
                    videoPosSp.edit().remove("v_" + videoId).apply();
                    setControlsVisible(true);
                }
            });
            player.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                @Override
                public boolean onError(MediaPlayer mp, int what, int extra) {
                    // Fallback automático transparente a LibVLC real (MKV AC3/DTS, AVI, M2TS...)
                    switchToVlcEngine(true);
                    return true;
                }
            });
            player.prepareAsync();
        } catch (Exception e) {
            // Intenta abrir directamente con LibVLC antes de rendirse
            switchToVlcEngine(true);
        }
    }

    private void togglePlayPause() {
        if (useVlcEngine && vlcHelper != null) {
            if (vlcHelper.isPlaying()) {
                vlcHelper.pause();
                saveVideoPos();
                playPauseBtn.setText("▶");
            } else {
                vlcHelper.resume();
                playPauseBtn.setText("⏸");
            }
            return;
        }
        if (player == null || !isPrepared) return;
        if (player.isPlaying()) {
            player.pause();
            saveVideoPos();
            playPauseBtn.setText("▶");
        } else {
            player.start();
            playPauseBtn.setText("⏸");
        }
    }

    private void updateProgressAndSubs() {
        if (!useVlcEngine && (player == null || !isPrepared)) return;
        if (useVlcEngine && vlcHelper == null) return;
        int pos = vGetPos();
        int dur = Math.max(1, vGetDur());
        if (!seeking) {
            seekBar.setMax(dur);
            seekBar.setProgress(pos);
            curTimeTv.setText(fmtMs(pos));
            totTimeTv.setText(fmtMs(dur));
        }
        if (!externalSubs.isEmpty()) {
            subtitleTv.setTextSize(prefs.getVideoSubFontSizeSp());
            String txt = SubtitleParser.getTextAt(externalSubs, pos + prefs.getVideoSubDelayMs() + prefs.getAudioDelayMs());
            if (!txt.isEmpty()) {
                subtitleTv.setText(txt);
                subtitleTv.setVisibility(View.VISIBLE);
            } else {
                subtitleTv.setVisibility(View.GONE);
            }
        } else {
            subtitleTv.setVisibility(View.GONE);
        }
    }

    private void setControlsVisible(boolean show) {
        controlsVisible = show;
        controlsOverlay.setVisibility(show ? View.VISIBLE : View.GONE);
    }

    private void scheduleHide() {
        handler.removeCallbacks(hideTask);
        handler.postDelayed(hideTask, 4000);
    }

    private void showSubtitleOptionsDialog() {
        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(18), dp(20), dp(14));
        box.setBackground(roundRect(0xFF1E242C, 16));

        TextView t = new TextView(this);
        t.setText("Subtítulos y pistas de audio");
        t.setTextColor(Color.WHITE);
        t.setTextSize(17);
        t.setTypeface(null, Typeface.BOLD);
        t.setPadding(0, 0, 0, dp(10));
        box.addView(t);

        // Ajuste rápido de tamaño y sincronía de subtítulos
        final TextView subStatus = new TextView(this);
        subStatus.setTextColor(0xFF9AA0A6);
        subStatus.setTextSize(12);
        subStatus.setPadding(0, 0, 0, dp(6));
        final Runnable refreshSubStatus = new Runnable() {
            @Override public void run() {
                int ms = prefs.getVideoSubDelayMs();
                subStatus.setText("Tamaño: " + prefs.getVideoSubFontSizeSp() + " sp  ·  Sincronía: "
                        + (ms > 0 ? "+" : "") + ms + " ms");
            }
        };
        refreshSubStatus.run();
        box.addView(subStatus);

        LinearLayout adjRow = new LinearLayout(this);
        adjRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams arLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        arLp.bottomMargin = dp(10);
        String[] labels = {"A−", "A+", "−100", "0ms", "+100"};
        final int[] acts = {-2, 2, -100, 0, 100};
        for (int k = 0; k < labels.length; k++) {
            final int idx = k;
            TextView b = makePill(labels[k], 0xFF2D3540);
            b.setGravity(Gravity.CENTER);
            b.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (idx < 2) {
                        prefs.setVideoSubFontSizeSp(prefs.getVideoSubFontSizeSp() + acts[idx]);
                        subtitleTv.setTextSize(prefs.getVideoSubFontSizeSp());
                    } else if (acts[idx] == 0) {
                        prefs.setVideoSubDelayMs(0);
                    } else {
                        prefs.setVideoSubDelayMs(prefs.getVideoSubDelayMs() + acts[idx]);
                    }
                    refreshSubStatus.run();
                }
            });
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (k < labels.length - 1) blp.rightMargin = dp(5);
            adjRow.addView(b, blp);
        }
        box.addView(adjRow, arLp);

        box.addView(makeDlgBtn("🌐  Descargar subtítulos en internet…", 0xFF137333, new View.OnClickListener() {
            @Override public void onClick(View v) {
                dlg.dismiss();
                showSubLanguageDialog();
            }
        }));

        box.addView(makeDlgBtn("📂  Cargar subtítulos (.srt / .ass)…", 0xFF1A73E8, new View.OnClickListener() {
            @Override public void onClick(View v) {
                dlg.dismiss();
                Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                i.setType("*/*");
                try { startActivityForResult(i, REQ_PICK_SUB); } catch (Exception ignored) {}
            }
        }));

        if (!externalSubs.isEmpty()) {
            box.addView(makeDlgBtn("✕  Desactivar subtítulos externos (" + externalSubs.size() + ")", 0xFFD93025, new View.OnClickListener() {
                @Override public void onClick(View v) {
                    externalSubs.clear();
                    subtitleTv.setVisibility(View.GONE);
                    dlg.dismiss();
                }
            }));
        }

        if (useVlcEngine && vlcHelper != null) {
            org.videolan.libvlc.MediaPlayer.TrackDescription[] aTracks = vlcHelper.getAudioTracks();
            if (aTracks != null) {
                for (final org.videolan.libvlc.MediaPlayer.TrackDescription td : aTracks) {
                    if (td == null || td.id < 0) continue;
                    box.addView(makeDlgBtn("🎧 Audio (VLC): " + td.name, 0xFF2D3540, new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            if (vlcHelper != null) vlcHelper.setAudioTrack(td.id);
                            Toast.makeText(VideoPlayerActivity.this, "Audio: " + td.name, Toast.LENGTH_SHORT).show();
                            dlg.dismiss();
                        }
                    }));
                }
            }
            org.videolan.libvlc.MediaPlayer.TrackDescription[] sTracks = vlcHelper.getSpuTracks();
            if (sTracks != null) {
                for (final org.videolan.libvlc.MediaPlayer.TrackDescription td : sTracks) {
                    if (td == null) continue;
                    String label = td.id == -1 ? "🚫 Subt. VLC: Desactivados" : "💬 Subt. VLC: " + td.name;
                    box.addView(makeDlgBtn(label, 0xFF2D3540, new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            if (vlcHelper != null) vlcHelper.setSpuTrack(td.id);
                            Toast.makeText(VideoPlayerActivity.this, td.id == -1 ? "Subtítulos VLC apagados" : "Subtítulos: " + td.name, Toast.LENGTH_SHORT).show();
                            dlg.dismiss();
                        }
                    }));
                }
            }
        } else if (player != null && isPrepared) {
            try {
                MediaPlayer.TrackInfo[] infos = player.getTrackInfo();
                for (int k = 0; k < infos.length; k++) {
                    final int idx = k;
                    int type = infos[k].getTrackType();
                    if (type == MediaPlayer.TrackInfo.MEDIA_TRACK_TYPE_AUDIO
                            || type == MediaPlayer.TrackInfo.MEDIA_TRACK_TYPE_TIMEDTEXT
                            || type == MediaPlayer.TrackInfo.MEDIA_TRACK_TYPE_SUBTITLE) {
                        String kind = (type == MediaPlayer.TrackInfo.MEDIA_TRACK_TYPE_AUDIO) ? "🎧 Audio" : "💬 Subtítulo";
                        String lang = infos[k].getLanguage();
                        box.addView(makeDlgBtn(kind + " #" + (k + 1) + (lang != null && !lang.isEmpty() ? " (" + lang + ")" : ""),
                                0xFF2D3540, new View.OnClickListener() {
                                    @Override public void onClick(View v) {
                                        try { player.selectTrack(idx); } catch (Exception ignored) {}
                                        Toast.makeText(VideoPlayerActivity.this, "Pista seleccionada", Toast.LENGTH_SHORT).show();
                                        dlg.dismiss();
                                    }
                                }));
                    }
                }
            } catch (Exception ignored) {}
        }

        dlg.setContentView(box);
        dlg.show();
    }

    private void showSubLanguageDialog() {
        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(18), dp(20), dp(14));
        box.setBackground(roundRect(0xFF1E242C, 16));

        TextView t = new TextView(this);
        t.setText("🌐 Elige el idioma del subtítulo");
        t.setTextColor(Color.WHITE);
        t.setTextSize(17);
        t.setTypeface(null, Typeface.BOLD);
        t.setPadding(0, 0, 0, dp(10));
        box.addView(t);

        for (int i = 0; i < SubtitleDownloader.LANG_LABELS.length; i++) {
            final String label = SubtitleDownloader.LANG_LABELS[i];
            final String code = SubtitleDownloader.LANG_CODES[i];
            box.addView(makeDlgBtn(label, 0xFF2D3540, new View.OnClickListener() {
                @Override public void onClick(View v) {
                    dlg.dismiss();
                    searchOnlineSubtitles(label, code);
                }
            }));
        }
        dlg.setContentView(box);
        dlg.show();
    }

    private void searchOnlineSubtitles(final String langLabel, final String langCode) {
        Toast.makeText(this, "Buscando subtítulos en " + langLabel + "…", Toast.LENGTH_SHORT).show();
        new Thread(new Runnable() {
            @Override
            public void run() {
                final List<SubtitleDownloader.SubOption> results = SubtitleDownloader.search(videoTitle, langCode);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (results.isEmpty()) {
                            Toast.makeText(VideoPlayerActivity.this,
                                    "No se encontraron subtítulos en " + langLabel + " para «" + videoTitle + "»",
                                    Toast.LENGTH_LONG).show();
                            return;
                        }
                        showSubResultsDialog(langLabel, results);
                    }
                });
            }
        }).start();
    }

    private void showSubResultsDialog(String langLabel, final List<SubtitleDownloader.SubOption> results) {
        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(18), dp(20), dp(14));
        box.setBackground(roundRect(0xFF1E242C, 16));

        TextView t = new TextView(this);
        t.setText("💬 Subtítulos encontrados (" + langLabel + ")");
        t.setTextColor(Color.WHITE);
        t.setTextSize(16);
        t.setTypeface(null, Typeface.BOLD);
        t.setPadding(0, 0, 0, dp(10));
        box.addView(t);

        ScrollView sv = new ScrollView(this);
        LinearLayout inner = new LinearLayout(this);
        inner.setOrientation(LinearLayout.VERTICAL);
        for (final SubtitleDownloader.SubOption opt : results) {
            String lbl = opt.fileName;
            if (!opt.rating.isEmpty() && !"0.0".equals(opt.rating)) lbl += "  ★" + opt.rating;
            inner.addView(makeDlgBtn(lbl, 0xFF2D3540, new View.OnClickListener() {
                @Override public void onClick(View v) {
                    dlg.dismiss();
                    downloadAndApplySubtitle(opt);
                }
            }));
        }
        sv.addView(inner);
        box.addView(sv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(260)));

        dlg.setContentView(box);
        dlg.show();
    }

    private void downloadAndApplySubtitle(final SubtitleDownloader.SubOption opt) {
        Toast.makeText(this, "Descargando subtítulo…", Toast.LENGTH_SHORT).show();
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    String srtText = SubtitleDownloader.downloadAndDecompress(opt);
                    SubtitleDownloader.saveSubToCache(VideoPlayerActivity.this, videoTitle, srtText);
                    java.io.ByteArrayInputStream bis = new java.io.ByteArrayInputStream(
                            srtText.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    final List<SubtitleParser.Cue> parsed = SubtitleParser.parseStream(bis, opt.fileName);
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            if (parsed != null && !parsed.isEmpty()) {
                                externalSubs = parsed;
                                Toast.makeText(VideoPlayerActivity.this,
                                        "¡Subtítulos cargados (" + parsed.size() + " líneas)! ✓",
                                        Toast.LENGTH_LONG).show();
                            } else {
                                Toast.makeText(VideoPlayerActivity.this,
                                        "El archivo descargado no contenía subtítulos válidos",
                                        Toast.LENGTH_LONG).show();
                            }
                        }
                    });
                } catch (final Exception e) {
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            Toast.makeText(VideoPlayerActivity.this,
                                    "Error descargando subtítulo: " + e.getMessage(),
                                    Toast.LENGTH_LONG).show();
                        }
                    });
                }
            }
        }).start();
    }

    private void showVideoOptionsDialog() {
        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(18), dp(20), dp(14));
        box.setBackground(roundRect(0xFF1E242C, 16));

        TextView t = new TextView(this);
        t.setText("Decodificación y sincronía");
        t.setTextColor(Color.WHITE);
        t.setTextSize(17);
        t.setTypeface(null, Typeface.BOLD);
        box.addView(t);

        String codecSummary = buildCodecSummary();
        TextView info = new TextView(this);
        info.setText("Resolución: " + videoW + "×" + videoH
                + "\nModo: " + (prefs.isHwDecodePreferred() ? "Hardware (HW)" : "Compatible (SW cuando exista)")
                + "\nSincronía audio: " + prefs.getAudioDelayMs() + " ms"
                + "\n\nDecodificadores del equipo:\n" + codecSummary
                + "\n\nNota: decodificación SW multinúcleo universal (MKV/AVI/DVD ISO) requiere integrar LibVLC/FFmpeg.");
        info.setTextColor(0xFFCFD4DC);
        info.setTextSize(12);
        info.setPadding(0, dp(8), 0, dp(10));
        box.addView(info);

        box.addView(makeDlgBtn("Cambiar modo HW / SW preferido", 0xFF1A73E8, new View.OnClickListener() {
            @Override public void onClick(View v) {
                prefs.setHwDecodePreferred(!prefs.isHwDecodePreferred());
                Toast.makeText(VideoPlayerActivity.this,
                        prefs.isHwDecodePreferred() ? "Preferencia: Hardware (HW)" : "Preferencia: Software (SW)",
                        Toast.LENGTH_SHORT).show();
                dlg.dismiss();
            }
        }));

        dlg.setContentView(box);
        dlg.show();
    }

    private String buildCodecSummary() {
        try {
            MediaCodecList list = new MediaCodecList(MediaCodecList.REGULAR_CODECS);
            int hw = 0, sw = 0;
            for (MediaCodecInfo c : list.getCodecInfos()) {
                if (c.isEncoder()) continue;
                String n = c.getName().toLowerCase(Locale.ROOT);
                if (n.contains("video") || n.contains("avc") || n.contains("hevc") || n.contains("vp9") || n.contains("mp4")) {
                    if (n.startsWith("omx.google") || n.startsWith("c2.android")) sw++;
                    else hw++;
                }
            }
            return hw + " HW · " + sw + " SW disponibles";
        } catch (Exception e) {
            return "Motor nativo Android";
        }
    }

    private void showCastDialog() {
        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(18), dp(20), dp(14));
        box.setBackground(roundRect(0xFF1E242C, 16));

        TextView t = new TextView(this);
        t.setText("Transmitir a TV / Segunda pantalla");
        t.setTextColor(Color.WHITE);
        t.setTextSize(17);
        t.setTypeface(null, Typeface.BOLD);
        t.setPadding(0, 0, 0, dp(10));
        box.addView(t);

        box.addView(makeDlgBtn("📺  Abrir pantalla inalámbrica / Cast del sistema", 0xFF1A73E8, new View.OnClickListener() {
            @Override public void onClick(View v) {
                dlg.dismiss();
                try {
                    startActivity(new Intent(Settings.ACTION_CAST_SETTINGS));
                } catch (Exception e) {
                    Toast.makeText(VideoPlayerActivity.this, "Activa Emitir / Cast en los ajustes rápidos de Android", Toast.LENGTH_LONG).show();
                }
            }
        }));

        box.addView(makeDlgBtn("📡  Buscar TV DLNA en mi Wi-Fi", 0xFF34A853, new View.OnClickListener() {
            @Override public void onClick(View v) {
                dlg.dismiss();
                castViaDlna();
            }
        }));

        dlg.setContentView(box);
        dlg.show();
    }

    private void castViaDlna() {
        Toast.makeText(this, "Buscando televisores DLNA en tu Wi-Fi…", Toast.LENGTH_SHORT).show();
        new Thread(new Runnable() {
            @Override public void run() {
                final List<DlnaClient.Device> tvs = DlnaClient.discoverRenderers(3000);
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (tvs.isEmpty()) {
                            Toast.makeText(VideoPlayerActivity.this,
                                    "No se encontraron TVs DLNA. Usa «Pantalla inalámbrica / Cast» del sistema.", Toast.LENGTH_LONG).show();
                            return;
                        }
                        final Dialog d = new Dialog(VideoPlayerActivity.this);
                        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
                        LinearLayout box = new LinearLayout(VideoPlayerActivity.this);
                        box.setOrientation(LinearLayout.VERTICAL);
                        box.setPadding(dp(18), dp(18), dp(18), dp(14));
                        box.setBackground(roundRect(0xFF1E242C, 16));
                        for (final DlnaClient.Device tv : tvs) {
                            box.addView(makeDlgBtn("📺  " + tv.name, 0xFF1A73E8, new View.OnClickListener() {
                                @Override public void onClick(View v) {
                                    d.dismiss();
                                    startLocalFileCast(tv);
                                }
                            }));
                        }
                        d.setContentView(box);
                        d.show();
                    }
                });
            }
        }).start();
    }

    private void startLocalFileCast(final DlnaClient.Device tv) {
        if (videoPath == null || videoPath.isEmpty()) return;
        final File f = new File(videoPath);
        if (!f.exists()) {
            Toast.makeText(this, "Archivo no accesible para enviar por DLNA", Toast.LENGTH_SHORT).show();
            return;
        }
        stopCastServer();
        castRunning = true;
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    castServer = new ServerSocket(8090);
                    RemoteServer helper = new RemoteServer(VideoPlayerActivity.this, null);
                    String url = "http://" + helper.getLocalIp() + ":8090/video.mp4";
                    final boolean ok = DlnaClient.castToRenderer(tv, url, videoTitle);
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            Toast.makeText(VideoPlayerActivity.this,
                                    ok ? "Enviando a " + tv.name + " ✓" : "La TV rechazó la reproducción directa",
                                    Toast.LENGTH_LONG).show();
                        }
                    });
                    while (castRunning && castServer != null) {
                        Socket s = castServer.accept();
                        try (InputStream fis = new FileInputStream(f); OutputStream os = s.getOutputStream()) {
                            String hdr = "HTTP/1.1 200 OK\r\nContent-Type: video/mp4\r\nContent-Length: "
                                    + f.length() + "\r\nConnection: close\r\n\r\n";
                            os.write(hdr.getBytes(StandardCharsets.UTF_8));
                            byte[] buf = new byte[16384];
                            int n;
                            while ((n = fis.read(buf)) > 0) os.write(buf, 0, n);
                        } catch (Exception ignored) {}
                        try { s.close(); } catch (Exception ignored) {}
                    }
                } catch (Exception ignored) {}
            }
        }).start();
    }

    private void stopCastServer() {
        castRunning = false;
        if (castServer != null) {
            try { castServer.close(); } catch (Exception ignored) {}
            castServer = null;
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PICK_SUB && resultCode == RESULT_OK && data != null && data.getData() != null) {
            try (InputStream is = getContentResolver().openInputStream(data.getData())) {
                List<SubtitleParser.Cue> parsed = SubtitleParser.parseStream(is, data.getData().getLastPathSegment());
                if (!parsed.isEmpty()) {
                    externalSubs = parsed;
                    Toast.makeText(this, "Subtítulos cargados (" + parsed.size() + " líneas) ✓", Toast.LENGTH_SHORT).show();
                } else {
                    Toast.makeText(this, "Archivo sin subtítulos SRT/ASS válidos", Toast.LENGTH_SHORT).show();
                }
            } catch (Exception e) {
                Toast.makeText(this, "No se pudo leer el subtítulo", Toast.LENGTH_SHORT).show();
            }
        }
    }

    private void saveVideoPos() {
        if (videoId >= 0) {
            try {
                int p = vGetPos();
                int d = vGetDur();
                if (p > 2000 && d > 0 && p < d - 3000) videoPosSp.edit().putInt("v_" + videoId, p).apply();
            } catch (Exception ignored) {}
        }
    }

    private void releasePlayer() {
        isPrepared = false;
        if (vlcHelper != null) { try { vlcHelper.release(); } catch (Exception ignored) {} vlcHelper = null; }
        if (virtualizer != null) { try { virtualizer.release(); } catch (Exception ignored) {} virtualizer = null; }
        if (reverb != null) { try { reverb.release(); } catch (Exception ignored) {} reverb = null; }
        if (player != null) { try { player.release(); } catch (Exception ignored) {} player = null; }
    }

    @Override
    protected void onPause() {
        saveVideoPos();
        if (sensorManager != null) sensorManager.unregisterListener(this);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacks(tickTask);
        handler.removeCallbacks(hideTask);
        stopCastServer();
        releasePlayer();
        super.onDestroy();
    }

    private TextView makePill(String text, int bg) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(12);
        tv.setTypeface(null, Typeface.BOLD);
        tv.setPadding(dp(10), dp(7), dp(10), dp(7));
        tv.setBackground(roundRect(bg, 14));
        return tv;
    }

    private TextView makeDlgBtn(String text, int bg, View.OnClickListener l) {
        TextView tv = makePill(text, bg);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(12), dp(12), dp(12), dp(12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(8);
        tv.setLayoutParams(lp);
        tv.setOnClickListener(l);
        return tv;
    }

    private LinearLayout.LayoutParams gapLeft(int dpVal) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(dpVal);
        return lp;
    }

    private GradientDrawable roundRect(int color, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(radiusDp));
        return d;
    }

    private int dp(int val) {
        return Math.round(val * getResources().getDisplayMetrics().density);
    }

    private String fmtMs(long ms) {
        long s = Math.max(0, ms / 1000L);
        long h = s / 3600L;
        long m = (s % 3600L) / 60L;
        long sec = s % 60L;
        if (h > 0) return String.format(Locale.US, "%d:%02d:%02d", h, m, sec);
        return String.format(Locale.US, "%d:%02d", m, sec);
    }

    private String fmtSpeed(float sp) {
        return Math.abs(sp - Math.round(sp)) < 0.01f
                ? String.format(Locale.US, "%.0fx", sp)
                : String.format(Locale.US, "%.2fx", sp).replace("0x", "x");
    }
}
