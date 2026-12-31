package com.otbm.music;

import android.app.Activity;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaMetadataRetriever;
import android.media.MediaPlayer;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.VideoView;
import java.io.InputStream;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Pantalla unificada «Descargar / Recortar» (v5.2):
 * - Tab 0: 🔗 Por enlace (URL pública directa / HTML5, cola HTTP Range, historial, aviso datos móviles).
 * - Tab 1: 📱 Desde mi teléfono (Video o Audio local offline, vista previa de fotogramas, multi-segmento,
 *          fade in/out, detección automática de capítulos/silencios).
 * - Tab 2: ⚙ Carpeta y cola (carpeta visible configurable, pausa/reanudar/cancelar, historial).
 */
public class DownloadActivity extends Activity implements DownloadService.QueueListener {

    private static final int REQ_PICK_LOCAL_VIDEO = 410;
    private static final int REQ_PICK_LOCAL_AUDIO = 411;

    private Prefs prefs;
    private boolean dark;
    private int cBg, cSurface, cSurfaceAlt, cBorder, cText, cTextMuted, cPrimary, cPrimarySoft, cGreen, cRed, cOrange;

    private int activeTab = 0; // 0=Enlace, 1=Teléfono, 2=Cola/Carpeta
    private LinearLayout rootContent;
    private TextView tabLinkBtn, tabPhoneBtn, tabQueueBtn;
    private final Handler uiHandler = new Handler(Looper.getMainLooper());

    // Estado Tab Enlace
    private String linkUrlInput = "";
    private LinkAnalyzer.AnalysisResult lastAnalysis;
    private int selectedStreamIdx = 0;
    private boolean linkFragmentMode = false;
    private long linkStartMs = 0L, linkEndMs = 30_000L;
    private boolean linkExtractAudio = false;
    private int linkBitrateKbps = 192;
    private String linkCustomTitle = "";
    private Bitmap linkThumbBmp;

    // Estado Tab Teléfono (video o audio local)
    private Uri localUri;
    private String localName = "";
    private String localExt = "";
    private boolean localIsVideo = false;
    private long localDurationMs = 0L;
    private long localSizeBytes = 0L;
    private boolean localFragmentMode = true;
    private long localStartMs = 0L, localEndMs = 30_000L;
    private boolean localExtractAudio = false;
    private String localAudioFmt = "m4a"; // "mp3", "m4a", "wav"
    private int localBitrateKbps = 192;
    private int localFadeInSec = 0, localFadeOutSec = 0;
    private String localCustomTitle = "";
    private Bitmap localThumbStart, localThumbEnd;
    private final List<AudioSplitDetector.Segment> localSegments = new ArrayList<>();

    // Vista previa de audio
    private MediaPlayer previewMp;
    private Runnable previewStopper;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        CrashGuard.install(this);
        prefs = new Prefs(this);
        applyThemePalette();
        buildShell();

        handleIncomingIntent(getIntent());
        DownloadService.addListener(this);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIncomingIntent(intent);
    }

    @Override
    protected void onDestroy() {
        DownloadService.removeListener(this);
        stopAudioPreview();
        super.onDestroy();
    }

    private void handleIncomingIntent(Intent intent) {
        if (intent == null) {
            renderActiveTab();
            return;
        }
        String shared = null;
        if (Intent.ACTION_SEND.equals(intent.getAction())) {
            shared = intent.getStringExtra(Intent.EXTRA_TEXT);
        } else if (intent.hasExtra("prefill_url")) {
            shared = intent.getStringExtra("prefill_url");
        }
        if (shared != null) {
            String url = LinkAnalyzer.extractFirstUrl(shared);
            if (url != null) {
                linkUrlInput = url;
                activeTab = 0;
                renderActiveTab();
                analyzeLinkAsync(url);
                return;
            }
        }
        if (intent.getBooleanExtra("open_local_tab", false)) {
            activeTab = 1;
        } else if (intent.getBooleanExtra("open_queue_tab", false)) {
            activeTab = 2;
        }
        renderActiveTab();
    }

    private void applyThemePalette() {
        dark = prefs.isDarkTheme();
        if (dark) {
            cBg = Color.parseColor("#121316");
            cSurface = Color.parseColor("#1E2025");
            cSurfaceAlt = Color.parseColor("#2A2D34");
            cBorder = Color.parseColor("#353942");
            cText = Color.parseColor("#F1F3F4");
            cTextMuted = Color.parseColor("#9AA0A6");
            cPrimary = Color.parseColor("#8AB4F8");
            cPrimarySoft = Color.parseColor("#1F324D");
            cGreen = Color.parseColor("#81C995");
            cRed = Color.parseColor("#F28B82");
            cOrange = Color.parseColor("#FDD663");
        } else {
            cBg = Color.parseColor("#F8F9FA");
            cSurface = Color.WHITE;
            cSurfaceAlt = Color.parseColor("#EDF2F7");
            cBorder = Color.parseColor("#DADCE0");
            cText = Color.parseColor("#202124");
            cTextMuted = Color.parseColor("#5F6368");
            cPrimary = Color.parseColor("#1A73E8");
            cPrimarySoft = Color.parseColor("#E8F0FE");
            cGreen = Color.parseColor("#188038");
            cRed = Color.parseColor("#D93025");
            cOrange = Color.parseColor("#E37400");
        }
    }

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private GradientDrawable roundRect(int fill, float radiusDp, int stroke, int strokePx) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(fill);
        gd.setCornerRadius(dp(radiusDp));
        if (strokePx > 0) gd.setStroke(strokePx, stroke);
        return gd;
    }

    private void buildShell() {
        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setBackgroundColor(cBg);

        // Barra superior
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(12), dp(12), dp(14), dp(10));
        header.setBackgroundColor(cSurface);

        TextView back = new TextView(this);
        back.setText("←");
        back.setTextSize(22);
        back.setTextColor(cText);
        back.setPadding(dp(10), dp(4), dp(14), dp(4));
        back.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });
        header.addView(back);

        LinearLayout titleBox = new LinearLayout(this);
        titleBox.setOrientation(LinearLayout.VERTICAL);
        TextView title = new TextView(this);
        title.setText("Descargar y Recortar");
        title.setTextSize(18);
        title.setTypeface(null, Typeface.BOLD);
        title.setTextColor(cText);
        titleBox.addView(title);
        TextView sub = new TextView(this);
        sub.setText("100% local · Carpeta: " + prefs.getMediaOutputRelPath());
        sub.setTextSize(11);
        sub.setTextColor(cTextMuted);
        sub.setSingleLine(true);
        sub.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        titleBox.addView(sub);
        header.addView(titleBox, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        outer.addView(header);

        // Pestañas
        LinearLayout tabs = new LinearLayout(this);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        tabs.setPadding(dp(12), dp(8), dp(12), dp(8));
        tabs.setBackgroundColor(cSurface);

        tabLinkBtn = makeTabPill("🔗 Enlace", 0);
        tabPhoneBtn = makeTabPill("📱 Teléfono", 1);
        tabQueueBtn = makeTabPill("⚙ Cola", 2);

        tabs.addView(tabLinkBtn, tabLp(dp(6)));
        tabs.addView(tabPhoneBtn, tabLp(dp(6)));
        tabs.addView(tabQueueBtn, tabLp(0));
        outer.addView(tabs);

        View div = new View(this);
        div.setBackgroundColor(cBorder);
        outer.addView(div, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(0.75f))));

        ScrollView sv = new ScrollView(this);
        rootContent = new LinearLayout(this);
        rootContent.setOrientation(LinearLayout.VERTICAL);
        rootContent.setPadding(dp(14), dp(14), dp(14), dp(28));
        sv.addView(rootContent);
        outer.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(outer);
    }

    private LinearLayout.LayoutParams tabLp(int rightMargin) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.rightMargin = rightMargin;
        return lp;
    }

    private TextView makeTabPill(String label, final int idx) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setGravity(Gravity.CENTER);
        tv.setTextSize(13);
        tv.setTypeface(null, Typeface.BOLD);
        tv.setPadding(dp(8), dp(9), dp(8), dp(9));
        tv.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                activeTab = idx;
                renderActiveTab();
            }
        });
        return tv;
    }

    private void updateTabStyles() {
        TextView[] arr = {tabLinkBtn, tabPhoneBtn, tabQueueBtn};
        int qCount = DownloadService.getQueueSnapshot(this).size();
        tabQueueBtn.setText(qCount > 0 ? "⚙ Cola (" + qCount + ")" : "⚙ Cola");
        for (int i = 0; i < arr.length; i++) {
            boolean sel = (i == activeTab);
            arr[i].setTextColor(sel ? cPrimary : cTextMuted);
            arr[i].setBackground(roundRect(sel ? cPrimarySoft : cSurfaceAlt, 14, sel ? cPrimary : 0, sel ? dp(1) : 0));
        }
    }

    private void renderActiveTab() {
        stopAudioPreview();
        updateTabStyles();
        rootContent.removeAllViews();
        if (activeTab == 0) renderLinkTab();
        else if (activeTab == 1) renderPhoneTab();
        else renderQueueAndSettingsTab();
    }

    // ==================== TAB 0: POR ENLACE ====================
    private void renderLinkTab() {
        LinearLayout card = makeCard();
        card.addView(makeSectionTitle("Pegar enlace de video o audio público"));
        card.addView(makeMutedNote("Acepta enlaces directos (MP4, MP3, M4A, WebM, WAV, FLAC) y páginas públicas con video HTML5. Nunca enviamos tus enlaces a servidores externos."));

        final EditText etUrl = makeInput("https://ejemplo.com/video.mp4", linkUrlInput);
        card.addView(etUrl);

        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setPadding(0, dp(8), 0, 0);

        Button pasteBtn = makeActionBtn("📋 Pegar", cSurfaceAlt, cText);
        pasteBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                String clip = readClipboardText();
                String u = LinkAnalyzer.extractFirstUrl(clip);
                if (u != null) {
                    linkUrlInput = u;
                    etUrl.setText(u);
                    analyzeLinkAsync(u);
                } else {
                    Toast.makeText(DownloadActivity.this, "No hay ningún enlace válido copiado", Toast.LENGTH_SHORT).show();
                }
            }
        });
        btnRow.addView(pasteBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        View gap = new View(this);
        btnRow.addView(gap, new LinearLayout.LayoutParams(dp(8), 1));

        Button goBtn = makeActionBtn("🔍 Analizar enlace", cPrimary, Color.WHITE);
        goBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                linkUrlInput = etUrl.getText().toString().trim();
                analyzeLinkAsync(linkUrlInput);
            }
        });
        btnRow.addView(goBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.4f));
        card.addView(btnRow);
        rootContent.addView(card);

        if (lastAnalysis == null) return;

        if (!lastAnalysis.ok) {
            LinearLayout errCard = makeCard();
            TextView et = new TextView(this);
            et.setText("⚠ " + lastAnalysis.errorFriendly);
            et.setTextColor(cOrange);
            et.setTextSize(13);
            et.setLineSpacing(dp(2), 1f);
            errCard.addView(et);
            Button goLocal = makeActionBtn("📱 Usar video o audio de mi teléfono", cGreen, Color.WHITE);
            LinearLayout.LayoutParams glLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            glLp.topMargin = dp(10);
            goLocal.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { activeTab = 1; renderActiveTab(); }
            });
            errCard.addView(goLocal, glLp);
            rootContent.addView(errCard);
            return;
        }

        // Vista previa del enlace analizado
        LinearLayout infoCard = makeCard();
        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);
        if (linkThumbBmp != null) {
            ImageView iv = new ImageView(this);
            iv.setImageBitmap(linkThumbBmp);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            iv.setBackground(roundRect(cSurfaceAlt, 8, 0, 0));
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(86), dp(58));
            ilp.rightMargin = dp(10);
            topRow.addView(iv, ilp);
        }
        LinearLayout metaCol = new LinearLayout(this);
        metaCol.setOrientation(LinearLayout.VERTICAL);
        TextView tvOrig = new TextView(this);
        tvOrig.setText(lastAnalysis.title);
        tvOrig.setTextColor(cText);
        tvOrig.setTypeface(null, Typeface.BOLD);
        tvOrig.setTextSize(14);
        metaCol.addView(tvOrig);
        String durTxt = lastAnalysis.durationMs > 0 ? MediaClipEngine.formatMs(lastAnalysis.durationMs) : "Duración por detectar";
        TextView tvMeta = new TextView(this);
        tvMeta.setText(durTxt + " · " + lastAnalysis.options.size() + " formato(s)");
        tvMeta.setTextColor(cTextMuted);
        tvMeta.setTextSize(12);
        metaCol.addView(tvMeta);
        topRow.addView(metaCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        infoCard.addView(topRow);

        infoCard.addView(makeSmallLabel("Nombre limpio final (formato exacto Title Case):"));
        final EditText etCleanName = makeInput("Bryan Adams - Heaven", linkCustomTitle);
        infoCard.addView(etCleanName);

        // Selector de opciones/calidades disponibles
        infoCard.addView(makeSmallLabel("Formato / calidad detectada:"));
        for (int i = 0; i < lastAnalysis.options.size(); i++) {
            final int idx = i;
            LinkAnalyzer.StreamOption opt = lastAnalysis.options.get(i);
            boolean sel = (i == selectedStreamIdx);
            TextView pill = new TextView(this);
            pill.setText((sel ? "● " : "○ ") + opt.label + (opt.supportsRange ? "  [Pausa/Reanudar ✓]" : ""));
            pill.setTextColor(sel ? cPrimary : cText);
            pill.setTextSize(13);
            pill.setPadding(dp(12), dp(8), dp(12), dp(8));
            pill.setBackground(roundRect(sel ? cPrimarySoft : cSurfaceAlt, 10, sel ? cPrimary : 0, sel ? dp(1) : 0));
            LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            plp.bottomMargin = dp(6);
            pill.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    linkCustomTitle = etCleanName.getText().toString();
                    selectedStreamIdx = idx;
                    renderActiveTab();
                }
            });
            infoCard.addView(pill, plp);
        }

        // Elegir guardar como MP4 o solo Audio
        final LinkAnalyzer.StreamOption selOpt = lastAnalysis.options.get(Math.min(selectedStreamIdx, lastAnalysis.options.size() - 1));
        if (selOpt.isVideo) {
            infoCard.addView(makeSmallLabel("Guardar como:"));
            LinearLayout fmtRow = new LinearLayout(this);
            fmtRow.setOrientation(LinearLayout.HORIZONTAL);
            TextView fVid = makeTogglePill("🎬 Video MP4", !linkExtractAudio);
            fVid.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { linkCustomTitle = etCleanName.getText().toString(); linkExtractAudio = false; renderActiveTab(); }
            });
            TextView fAud = makeTogglePill("🎵 Solo Audio (M4A)", linkExtractAudio);
            fAud.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { linkCustomTitle = etCleanName.getText().toString(); linkExtractAudio = true; renderActiveTab(); }
            });
            fmtRow.addView(fVid, tabLp(dp(6)));
            fmtRow.addView(fAud, tabLp(0));
            infoCard.addView(fmtRow);
        }

        if (linkExtractAudio || !selOpt.isVideo) {
            infoCard.addView(makeSmallLabel("Calidad de audio (M4A AAC nativo):"));
            infoCard.addView(makeBitrateRow(linkBitrateKbps, new BitratePick() {
                @Override public void onPick(int kbps) { linkCustomTitle = etCleanName.getText().toString(); linkBitrateKbps = kbps; renderActiveTab(); }
            }));
        }

        // Completo vs Fragmento
        infoCard.addView(makeSmallLabel("¿Cuánto quieres descargar?"));
        LinearLayout partRow = new LinearLayout(this);
        partRow.setOrientation(LinearLayout.HORIZONTAL);
        TextView pFull = makeTogglePill("Completo", !linkFragmentMode);
        pFull.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { linkCustomTitle = etCleanName.getText().toString(); linkFragmentMode = false; renderActiveTab(); }
        });
        TextView pFrag = makeTogglePill("Solo fragmento", linkFragmentMode);
        pFrag.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { linkCustomTitle = etCleanName.getText().toString(); linkFragmentMode = true; renderActiveTab(); }
        });
        partRow.addView(pFull, tabLp(dp(6)));
        partRow.addView(pFrag, tabLp(0));
        infoCard.addView(partRow);

        final EditText[] rangeInputs = new EditText[2];
        if (linkFragmentMode) {
            long durRef = lastAnalysis.durationMs > 1000 ? lastAnalysis.durationMs : Math.max(120_000L, linkEndMs + 10_000L);
            LinearLayout rBox = buildFragmentControls(durRef, linkStartMs, linkEndMs, rangeInputs, new RangeSeekBar.OnRangeChangeListener() {
                @Override public void onRangeChanging(long s, long e, boolean ds) {
                    linkStartMs = s; linkEndMs = e;
                    rangeInputs[0].setText(MediaClipEngine.formatMs(s));
                    rangeInputs[1].setText(MediaClipEngine.formatMs(e));
                }
                @Override public void onRangeChanged(long s, long e, boolean ds) {
                    linkStartMs = s; linkEndMs = e;
                }
            });
            infoCard.addView(rBox);
            infoCard.addView(makeMutedNote("El fragmento se recorta automáticamente en tu teléfono al bajarlo (sin servidores externos)."));
        }

        if (isOnMobileData()) {
            TextView warn = new TextView(this);
            warn.setText("⚠ Estás usando datos móviles (sin Wi-Fi). Tamaño estimado: "
                    + LinkAnalyzer.formatApproxSize(selOpt.sizeBytes));
            warn.setTextColor(cOrange);
            warn.setTextSize(12);
            warn.setPadding(0, dp(8), 0, 0);
            infoCard.addView(warn);
        }

        Button dlBtn = makeActionBtn("⬇ Agregar a cola y descargar", cGreen, Color.WHITE);
        LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dLp.topMargin = dp(12);
        dlBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                String desired = NameCleaner.clean(etCleanName.getText().toString(), "", "", lastAnalysis.title, null).displayName;
                if (desired.isEmpty()) desired = lastAnalysis.cleanTitle;
                long sMs = linkStartMs, eMs = linkEndMs;
                if (linkFragmentMode && rangeInputs[0] != null) {
                    long ps = MediaClipEngine.parseTimeToMs(rangeInputs[0].getText().toString());
                    long pe = MediaClipEngine.parseTimeToMs(rangeInputs[1].getText().toString());
                    if (ps < 0 || pe <= ps + 500) {
                        Toast.makeText(DownloadActivity.this, "Revisa inicio y fin en formato mm:ss", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    sMs = ps; eMs = pe;
                }
                String outExt = linkExtractAudio ? "m4a" : selOpt.ext;
                DownloadManagerStore.DownloadTask task = new DownloadManagerStore.DownloadTask(
                        "dl_" + System.currentTimeMillis(),
                        selOpt.url, desired, selOpt.ext, outExt, selOpt.mime,
                        linkExtractAudio, linkBitrateKbps, linkFragmentMode, sMs, eMs, selOpt.sizeBytes);
                DownloadService.enqueueTask(DownloadActivity.this, task);
                Toast.makeText(DownloadActivity.this, "Descarga iniciada en segundo plano ✓", Toast.LENGTH_SHORT).show();
                activeTab = 2;
                renderActiveTab();
            }
        });
        infoCard.addView(dlBtn, dLp);
        rootContent.addView(infoCard);
    }

    private void analyzeLinkAsync(final String rawUrl) {
        final String url = LinkAnalyzer.extractFirstUrl(rawUrl);
        if (url == null) {
            Toast.makeText(this, "Pega un enlace válido (https://...)", Toast.LENGTH_SHORT).show();
            return;
        }
        linkThumbBmp = null;
        final Dialog wait = showBusyDialog("Analizando enlace…");
        new Thread(new Runnable() {
            @Override public void run() {
                final LinkAnalyzer.AnalysisResult res = LinkAnalyzer.analyzeUrl(url);
                Bitmap bmp = null;
                if (res.ok && res.thumbUrl != null && !res.thumbUrl.isEmpty()) {
                    try (InputStream is = new URL(res.thumbUrl).openStream()) {
                        bmp = BitmapFactory.decodeStream(is);
                    } catch (Throwable ignored) {}
                }
                final Bitmap fb = bmp;
                uiHandler.post(new Runnable() {
                    @Override public void run() {
                        try { wait.dismiss(); } catch (Throwable ignored) {}
                        if (isFinishing() || isDestroyed()) return;
                        lastAnalysis = res;
                        linkThumbBmp = fb;
                        selectedStreamIdx = 0;
                        linkCustomTitle = res.cleanTitle != null && !res.cleanTitle.isEmpty() ? res.cleanTitle : res.title;
                        linkExtractAudio = !res.options.isEmpty() && !res.options.get(0).isVideo;
                        if (res.durationMs > 1000) {
                            linkStartMs = 0L;
                            linkEndMs = Math.min(res.durationMs, 30_000L);
                        }
                        renderActiveTab();
                    }
                });
            }
        }).start();
    }

    // ==================== TAB 1: DESDE MI TELÉFONO (VIDEO / AUDIO OFFLINE) ====================
    private void renderPhoneTab() {
        LinearLayout pickCard = makeCard();
        pickCard.addView(makeSectionTitle("Desde mi teléfono (100% sin internet)"));
        pickCard.addView(makeMutedNote("Tu archivo original NUNCA se modifica ni se borra. Todo se guarda en copia dentro de " + prefs.getMediaOutputRelPath() + " con formato exacto Title Case."));

        LinearLayout pRow = new LinearLayout(this);
        pRow.setOrientation(LinearLayout.HORIZONTAL);
        Button bVid = makeActionBtn("🎬 Elegir video", cPrimary, Color.WHITE);
        bVid.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { launchLocalPicker("video/*", REQ_PICK_LOCAL_VIDEO); }
        });
        Button bAud = makeActionBtn("🎵 Elegir audio", cGreen, Color.WHITE);
        bAud.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { launchLocalPicker("audio/*", REQ_PICK_LOCAL_AUDIO); }
        });
        pRow.addView(bVid, tabLp(dp(6)));
        pRow.addView(bAud, tabLp(0));
        pickCard.addView(pRow);
        rootContent.addView(pickCard);

        if (localUri == null) return;

        LinearLayout card = makeCard();
        TextView nameTv = new TextView(this);
        nameTv.setText((localIsVideo ? "🎬 " : "🎵 ") + localName);
        nameTv.setTextColor(cText);
        nameTv.setTypeface(null, Typeface.BOLD);
        nameTv.setTextSize(15);
        card.addView(nameTv);

        TextView metaTv = new TextView(this);
        metaTv.setText("Duración: " + MediaClipEngine.formatMs(localDurationMs) + "  ·  Tamaño original: "
                + LinkAnalyzer.formatApproxSize(localSizeBytes));
        metaTv.setTextColor(cTextMuted);
        metaTv.setTextSize(12);
        metaTv.setPadding(0, dp(2), 0, dp(8));
        card.addView(metaTv);

        if (localIsVideo) {
            LinearLayout thumbs = new LinearLayout(this);
            thumbs.setOrientation(LinearLayout.HORIZONTAL);
            thumbs.setGravity(Gravity.CENTER);
            thumbs.setPadding(0, 0, 0, dp(8));
            ImageView ivS = new ImageView(this);
            ivS.setScaleType(ImageView.ScaleType.CENTER_CROP);
            ivS.setBackground(roundRect(cSurfaceAlt, 8, 0, 0));
            if (localThumbStart != null) ivS.setImageBitmap(localThumbStart);
            ImageView ivE = new ImageView(this);
            ivE.setScaleType(ImageView.ScaleType.CENTER_CROP);
            ivE.setBackground(roundRect(cSurfaceAlt, 8, 0, 0));
            if (localThumbEnd != null) ivE.setImageBitmap(localThumbEnd);
            thumbs.addView(ivS, makeThumbLp(dp(8)));
            thumbs.addView(ivE, makeThumbLp(0));
            card.addView(thumbs);

            card.addView(makeSmallLabel("Guardar como:"));
            LinearLayout fRow = new LinearLayout(this);
            fRow.setOrientation(LinearLayout.HORIZONTAL);
            TextView tVid = makeTogglePill("🎬 Video MP4", !localExtractAudio);
            tVid.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { localExtractAudio = false; renderActiveTab(); }
            });
            TextView tAud = makeTogglePill("🎵 Extraer audio", localExtractAudio);
            tAud.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { localExtractAudio = true; renderActiveTab(); }
            });
            fRow.addView(tVid, tabLp(dp(6)));
            fRow.addView(tAud, tabLp(0));
            card.addView(fRow);
        }

        boolean showAudioOpts = !localIsVideo || localExtractAudio;
        if (showAudioOpts) {
            card.addView(makeSmallLabel("Formato de salida (offline nativo):"));
            LinearLayout afRow = new LinearLayout(this);
            afRow.setOrientation(LinearLayout.HORIZONTAL);
            if (!localIsVideo && "mp3".equalsIgnoreCase(localExt)) {
                TextView pMp3 = makeTogglePill("MP3 directo", "mp3".equals(localAudioFmt));
                pMp3.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) { localAudioFmt = "mp3"; renderActiveTab(); }
                });
                afRow.addView(pMp3, tabLp(dp(6)));
            }
            TextView pM4a = makeTogglePill("M4A (AAC)", "m4a".equals(localAudioFmt));
            pM4a.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { localAudioFmt = "m4a"; renderActiveTab(); }
            });
            TextView pWav = makeTogglePill("WAV (Sin pérdida)", "wav".equals(localAudioFmt));
            pWav.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { localAudioFmt = "wav"; renderActiveTab(); }
            });
            afRow.addView(pM4a, tabLp(dp(6)));
            afRow.addView(pWav, tabLp(0));
            card.addView(afRow);
            card.addView(makeMutedNote("Nota honesta: crear un MP3 nuevo desde FLAC/MP4 requiere incluir una librería externa pesada (LAME). M4A (AAC) suena igual o mejor con menor peso y funciona en tu reproductor y cualquier celular."));

            if ("m4a".equals(localAudioFmt)) {
                card.addView(makeSmallLabel("Calidad AAC:"));
                card.addView(makeBitrateRow(localBitrateKbps, new BitratePick() {
                    @Override public void onPick(int kbps) { localBitrateKbps = kbps; renderActiveTab(); }
                }));
            }
            if (!localIsVideo) {
                card.addView(makeSmallLabel("Fundido suave (entrada / salida):"));
                LinearLayout fadeRow = new LinearLayout(this);
                fadeRow.setOrientation(LinearLayout.HORIZONTAL);
                int[] fades = {0, 2, 3, 5};
                for (int i = 0; i < fades.length; i++) {
                    final int f = fades[i];
                    TextView fp = makeTogglePill(f == 0 ? "Sin fundido" : f + " s", localFadeInSec == f);
                    fp.setOnClickListener(new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            localFadeInSec = f;
                            localFadeOutSec = f;
                            if (f > 0 && "mp3".equals(localAudioFmt)) localAudioFmt = "wav";
                            renderActiveTab();
                        }
                    });
                    fadeRow.addView(fp, tabLp(i < fades.length - 1 ? dp(6) : 0));
                }
                card.addView(fadeRow);
            }
        }

        // Modo completo vs fragmento
        card.addView(makeSmallLabel("Nombre limpio del archivo de salida:"));
        final EditText etOutName = makeInput("Bryan Adams - Heaven", localCustomTitle);
        card.addView(etOutName);

        card.addView(makeSmallLabel("¿Cuánto quieres guardar?"));
        LinearLayout mRow = new LinearLayout(this);
        mRow.setOrientation(LinearLayout.HORIZONTAL);
        TextView mFull = makeTogglePill("Archivo completo", !localFragmentMode);
        mFull.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { localCustomTitle = etOutName.getText().toString(); localFragmentMode = false; renderActiveTab(); }
        });
        TextView mFrag = makeTogglePill("Recortar fragmento(s)", localFragmentMode);
        mFrag.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { localCustomTitle = etOutName.getText().toString(); localFragmentMode = true; renderActiveTab(); }
        });
        mRow.addView(mFull, tabLp(dp(6)));
        mRow.addView(mFrag, tabLp(0));
        card.addView(mRow);

        final EditText[] rInputs = new EditText[2];
        if (localFragmentMode && localDurationMs > 1000) {
            LinearLayout rBox = buildFragmentControls(localDurationMs, localStartMs, localEndMs, rInputs,
                    new RangeSeekBar.OnRangeChangeListener() {
                        @Override public void onRangeChanging(long s, long e, boolean ds) {
                            localStartMs = s; localEndMs = e;
                            rInputs[0].setText(MediaClipEngine.formatMs(s));
                            rInputs[1].setText(MediaClipEngine.formatMs(e));
                        }
                        @Override public void onRangeChanged(long s, long e, boolean ds) {
                            localStartMs = s; localEndMs = e;
                            if (localIsVideo) refreshLocalThumbAsync(ds ? s : e, ds);
                        }
                    });
            card.addView(rBox);

            // Botones de vista previa y añadir segmento (multi-segmento en una sesión)
            LinearLayout actRow = new LinearLayout(this);
            actRow.setOrientation(LinearLayout.HORIZONTAL);
            actRow.setPadding(0, dp(8), 0, 0);
            Button prevBtn = makeActionBtn(localIsVideo ? "▶ Ver fragmento" : "▶ Escuchar fragmento", cSurfaceAlt, cPrimary);
            prevBtn.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    long ps = MediaClipEngine.parseTimeToMs(rInputs[0].getText().toString());
                    long pe = MediaClipEngine.parseTimeToMs(rInputs[1].getText().toString());
                    if (ps < 0 || pe <= ps + 500) {
                        Toast.makeText(DownloadActivity.this, "Revisa los tiempos mm:ss", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    localStartMs = ps; localEndMs = pe;
                    if (localIsVideo) showVideoFragmentPreview(localUri, ps, pe);
                    else playAudioFragmentPreview(localUri, ps, pe);
                }
            });
            actRow.addView(prevBtn, tabLp(dp(6)));

            Button addSegBtn = makeActionBtn("＋ Añadir fragmento", cPrimary, Color.WHITE);
            addSegBtn.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    long ps = MediaClipEngine.parseTimeToMs(rInputs[0].getText().toString());
                    long pe = MediaClipEngine.parseTimeToMs(rInputs[1].getText().toString());
                    if (ps < 0 || pe <= ps + 500) {
                        Toast.makeText(DownloadActivity.this, "Revisa los tiempos mm:ss", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    String base = NameCleaner.clean(etOutName.getText().toString(), "", "", localName, null).displayName;
                    String segTitle = base + " (Parte " + (localSegments.size() + 1) + ")";
                    localSegments.add(new AudioSplitDetector.Segment(ps, pe, segTitle));
                    Toast.makeText(DownloadActivity.this, "Fragmento añadido (" + localSegments.size() + " en cola)", Toast.LENGTH_SHORT).show();
                    renderActiveTab();
                }
            });
            actRow.addView(addSegBtn, tabLp(0));
            card.addView(actRow);

            // Detección automática de capítulos o silencios (para audios largos / conciertos)
            if (!localIsVideo) {
                Button autoSplitBtn = makeActionBtn("✂ Detectar capítulos / silencios automáticamente", cSurfaceAlt, cGreen);
                LinearLayout.LayoutParams asLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                asLp.topMargin = dp(8);
                autoSplitBtn.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) { runAutoSplitAsync(); }
                });
                card.addView(autoSplitBtn, asLp);
            }
        }

        // Estimación de tamaño y aviso si es pesado
        long estBytes = MediaClipEngine.estimateOutputBytes(
                localSizeBytes, localDurationMs, localStartMs, localEndMs,
                localIsVideo && !localExtractAudio, localAudioFmt, localBitrateKbps);
        TextView estTv = new TextView(this);
        String estTxt = "Tamaño estimado: " + LinkAnalyzer.formatApproxSize(estBytes);
        if (estBytes > 100L * 1024L * 1024L) estTxt += "  (⚠ archivo pesado, verifica tu espacio libre)";
        estTv.setText(estTxt);
        estTv.setTextColor(estBytes > 100L * 1024L * 1024L ? cOrange : cTextMuted);
        estTv.setTextSize(12);
        estTv.setPadding(0, dp(8), 0, 0);
        card.addView(estTv);

        // Lista de segmentos marcados en esta sesión
        if (localFragmentMode && !localSegments.isEmpty()) {
            card.addView(makeSmallLabel("Fragmentos en esta sesión (" + localSegments.size() + "):"));
            for (int i = 0; i < localSegments.size(); i++) {
                final int idx = i;
                final AudioSplitDetector.Segment sg = localSegments.get(i);
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(10), dp(6), dp(8), dp(6));
                row.setBackground(roundRect(cSurfaceAlt, 8, 0, 0));
                TextView st = new TextView(this);
                st.setText((sg.selected ? "✓ " : "○ ") + sg.title + "\n"
                        + MediaClipEngine.formatMs(sg.startMs) + " → " + MediaClipEngine.formatMs(sg.endMs));
                st.setTextColor(cText);
                st.setTextSize(12);
                st.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) { sg.selected = !sg.selected; renderActiveTab(); }
                });
                row.addView(st, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                TextView del = new TextView(this);
                del.setText("✕");
                del.setTextColor(cRed);
                del.setPadding(dp(10), dp(6), dp(8), dp(6));
                del.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) { localSegments.remove(idx); renderActiveTab(); }
                });
                row.addView(del);
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rlp.bottomMargin = dp(5);
                card.addView(row, rlp);
            }
        }

        Button saveBtn = makeActionBtn(
                (!localSegments.isEmpty() && localFragmentMode)
                        ? "💾 Guardar todos los fragmentos (" + countSelectedSegments() + ")"
                        : "💾 Procesar y guardar ahora",
                cGreen, Color.WHITE);
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sLp.topMargin = dp(12);
        saveBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                localCustomTitle = etOutName.getText().toString();
                if (localFragmentMode && rInputs[0] != null) {
                    long ps = MediaClipEngine.parseTimeToMs(rInputs[0].getText().toString());
                    long pe = MediaClipEngine.parseTimeToMs(rInputs[1].getText().toString());
                    if (ps >= 0 && pe > ps + 500) { localStartMs = ps; localEndMs = pe; }
                }
                executeLocalBatch();
            }
        });
        card.addView(saveBtn, sLp);
        rootContent.addView(card);
    }

    private int countSelectedSegments() {
        int c = 0;
        for (AudioSplitDetector.Segment s : localSegments) if (s.selected) c++;
        return c;
    }

    private void runAutoSplitAsync() {
        final Dialog wait = showBusyDialog("Buscando capítulos o silencios claros…");
        new Thread(new Runnable() {
            @Override public void run() {
                final List<AudioSplitDetector.Segment> found = AudioSplitDetector.detectAutoSplitPoints(
                        DownloadActivity.this, localUri, "", localDurationMs, localCustomTitle);
                uiHandler.post(new Runnable() {
                    @Override public void run() {
                        try { wait.dismiss(); } catch (Throwable ignored) {}
                        if (found.size() < 2) {
                            Toast.makeText(DownloadActivity.this, "No se detectaron silencios claros o capítulos suficientes. Puedes marcar los fragmentos manualmente.", Toast.LENGTH_LONG).show();
                            return;
                        }
                        showConfirmAutoSplitDialog(found);
                    }
                });
            }
        }).start();
    }

    private void showConfirmAutoSplitDialog(final List<AudioSplitDetector.Segment> found) {
        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(16), dp(18), dp(14));
        box.setBackground(roundRect(cSurface, 16, cBorder, Math.max(1, dp(0.75f))));
        box.addView(makeSectionTitle("Se detectaron " + found.size() + " pistas"));
        box.addView(makeMutedNote("Confirma o desmarca las que quieras cargar antes de guardar:"));

        ScrollView sv = new ScrollView(this);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        final List<EditText> edits = new ArrayList<>();
        final List<CheckBox> checks = new ArrayList<>();
        for (AudioSplitDetector.Segment sg : found) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            CheckBox cb = new CheckBox(this);
            cb.setChecked(true);
            row.addView(cb);
            checks.add(cb);
            EditText et = makeInput("Nombre", sg.title);
            row.addView(et, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            edits.add(et);
            TextView tm = new TextView(this);
            tm.setText(" " + MediaClipEngine.formatMs(sg.startMs) + "–" + MediaClipEngine.formatMs(sg.endMs));
            tm.setTextSize(11);
            tm.setTextColor(cTextMuted);
            row.addView(tm);
            list.addView(row);
        }
        sv.addView(list);
        box.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(280)));

        Button ok = makeActionBtn("✓ Cargar pistas seleccionadas", cGreen, Color.WHITE);
        ok.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                localSegments.clear();
                for (int i = 0; i < found.size(); i++) {
                    if (checks.get(i).isChecked()) {
                        AudioSplitDetector.Segment sg = found.get(i);
                        sg.title = NameCleaner.clean(edits.get(i).getText().toString(), "", "", sg.title, null).displayName;
                        sg.selected = true;
                        localSegments.add(sg);
                    }
                }
                dlg.dismiss();
                renderActiveTab();
            }
        });
        box.addView(ok);
        dlg.setContentView(box);
        if (dlg.getWindow() != null) dlg.getWindow().setLayout((int) (getResources().getDisplayMetrics().widthPixels * 0.92f), ViewGroup.LayoutParams.WRAP_CONTENT);
        dlg.show();
    }

    private void executeLocalBatch() {
        final List<AudioSplitDetector.Segment> jobs = new ArrayList<>();
        if (localFragmentMode && !localSegments.isEmpty()) {
            for (AudioSplitDetector.Segment sg : localSegments) if (sg.selected) jobs.add(sg);
        } else {
            String base = NameCleaner.clean(localCustomTitle, "", "", localName, null).displayName;
            jobs.add(new AudioSplitDetector.Segment(
                    localFragmentMode ? localStartMs : 0L,
                    localFragmentMode ? localEndMs : localDurationMs,
                    base.isEmpty() ? localName : base));
        }
        if (jobs.isEmpty()) {
            Toast.makeText(this, "Marca al menos un fragmento", Toast.LENGTH_SHORT).show();
            return;
        }

        final AtomicBoolean cancelled = new AtomicBoolean(false);
        final Dialog pd = new Dialog(this);
        pd.requestWindowFeature(Window.FEATURE_NO_TITLE);
        pd.setCancelable(false);
        LinearLayout pBox = new LinearLayout(this);
        pBox.setOrientation(LinearLayout.VERTICAL);
        pBox.setPadding(dp(20), dp(18), dp(20), dp(16));
        pBox.setBackground(roundRect(cSurface, 16, cBorder, Math.max(1, dp(0.75f))));
        final TextView pTitle = new TextView(this);
        pTitle.setText("Procesando 1 de " + jobs.size() + "…");
        pTitle.setTextColor(cText);
        pTitle.setTypeface(null, Typeface.BOLD);
        pBox.addView(pTitle);
        final ProgressBar pb = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        pb.setMax(100);
        LinearLayout.LayoutParams pbLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pbLp.topMargin = dp(10); pbLp.bottomMargin = dp(10);
        pBox.addView(pb, pbLp);
        Button cancelBtn = makeActionBtn("Cancelar", cSurfaceAlt, cRed);
        cancelBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { cancelled.set(true); }
        });
        pBox.addView(cancelBtn);
        pd.setContentView(pBox);
        if (pd.getWindow() != null) pd.getWindow().setLayout((int) (getResources().getDisplayMetrics().widthPixels * 0.9f), ViewGroup.LayoutParams.WRAP_CONTENT);
        pd.show();

        final String outFolder = prefs.getMediaOutputRelPath();
        new Thread(new Runnable() {
            @Override public void run() {
                int okCount = 0;
                String lastErr = "";
                for (int i = 0; i < jobs.size(); i++) {
                    if (cancelled.get()) break;
                    final int step = i + 1;
                    final AudioSplitDetector.Segment seg = jobs.get(i);
                    uiHandler.post(new Runnable() {
                        @Override public void run() { pTitle.setText("Procesando " + step + " de " + jobs.size() + ": " + seg.title); pb.setProgress(0); }
                    });
                    try {
                        MediaClipEngine.ProgressListener pl = new MediaClipEngine.ProgressListener() {
                            @Override public void onProgress(final int percent, final String label) {
                                uiHandler.post(new Runnable() {
                                    @Override public void run() { pb.setProgress(percent); }
                                });
                            }
                        };
                        if (localIsVideo && !localExtractAudio) {
                            MediaClipEngine.trimVideoMp4(DownloadActivity.this, localUri, "",
                                    seg.title, seg.startMs, seg.endMs, !localFragmentMode, outFolder, cancelled, pl);
                        } else {
                            MediaClipEngine.processAudio(DownloadActivity.this, localUri, "", localExt,
                                    localDurationMs, seg.title, seg.startMs, seg.endMs, !localFragmentMode,
                                    localAudioFmt, localBitrateKbps, localFadeInSec, localFadeOutSec, outFolder, cancelled, pl);
                        }
                        okCount++;
                    } catch (Throwable t) {
                        lastErr = t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName();
                    }
                }
                final int saved = okCount;
                final String err = lastErr;
                uiHandler.post(new Runnable() {
                    @Override public void run() {
                        try { pd.dismiss(); } catch (Throwable ignored) {}
                        if (saved > 0) {
                            setResult(RESULT_OK);
                            Toast.makeText(DownloadActivity.this,
                                    saved + " archivo(s) guardados en " + outFolder + " ✓", Toast.LENGTH_LONG).show();
                            localSegments.clear();
                            renderActiveTab();
                        } else {
                            Toast.makeText(DownloadActivity.this, "No se pudo procesar: " + err, Toast.LENGTH_LONG).show();
                        }
                    }
                });
            }
        }).start();
    }

    // ==================== TAB 2: CARPETA VISIBLE, COLA E HISTORIAL ====================
    private void renderQueueAndSettingsTab() {
        LinearLayout folderCard = makeCard();
        folderCard.addView(makeSectionTitle("Carpeta visible de destino"));
        String cur = prefs.getMediaOutputRelPath();
        String[] folders = {
                "Music/OnlyTheBestMusic",
                "Download/OnlyTheBestMusic",
                "Music/OTBM_Descargas",
                "Music/Ringtones"
        };
        for (final String f : folders) {
            boolean sel = f.equals(cur);
            TextView tv = new TextView(this);
            tv.setText((sel ? "✓ " : "○ ") + f);
            tv.setTextColor(sel ? cPrimary : cText);
            tv.setPadding(dp(12), dp(9), dp(12), dp(9));
            tv.setBackground(roundRect(sel ? cPrimarySoft : cSurfaceAlt, 10, sel ? cPrimary : 0, sel ? dp(1) : 0));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(6);
            tv.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    prefs.setMediaOutputRelPath(f);
                    buildShell();
                    renderActiveTab();
                }
            });
            folderCard.addView(tv, lp);
        }
        rootContent.addView(folderCard);

        // Cola activa
        List<DownloadManagerStore.DownloadTask> q = DownloadService.getQueueSnapshot(this);
        LinearLayout qCard = makeCard();
        qCard.addView(makeSectionTitle("Cola de descargas (" + q.size() + ")"));
        if (q.isEmpty()) {
            qCard.addView(makeMutedNote("No hay descargas activas en este momento."));
        } else {
            for (final DownloadManagerStore.DownloadTask t : q) {
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.VERTICAL);
                row.setPadding(dp(10), dp(8), dp(10), dp(8));
                row.setBackground(roundRect(cSurfaceAlt, 10, 0, 0));
                TextView nt = new TextView(this);
                nt.setText(t.title + " (" + t.outExt.toUpperCase(Locale.ROOT) + ")");
                nt.setTextColor(cText);
                nt.setTypeface(null, Typeface.BOLD);
                row.addView(nt);
                TextView st = new TextView(this);
                st.setText(t.statusLabel());
                st.setTextColor(cTextMuted);
                st.setTextSize(12);
                row.addView(st);
                ProgressBar pb = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
                pb.setMax(100);
                pb.setProgress(t.progressPercent());
                row.addView(pb);
                LinearLayout btns = new LinearLayout(this);
                btns.setOrientation(LinearLayout.HORIZONTAL);
                if (t.status == DownloadManagerStore.STATUS_RUNNING || t.status == DownloadManagerStore.STATUS_PENDING) {
                    TextView p = makeTogglePill("⏸ Pausar", false);
                    p.setOnClickListener(new View.OnClickListener() {
                        @Override public void onClick(View v) { DownloadService.sendControl(DownloadActivity.this, DownloadService.ACTION_PAUSE, t.id); }
                    });
                    btns.addView(p, tabLp(dp(6)));
                } else {
                    TextView r = makeTogglePill("▶ Reanudar", true);
                    r.setOnClickListener(new View.OnClickListener() {
                        @Override public void onClick(View v) { DownloadService.sendControl(DownloadActivity.this, DownloadService.ACTION_RESUME, t.id); }
                    });
                    btns.addView(r, tabLp(dp(6)));
                }
                TextView c = makeTogglePill("✕ Cancelar", false);
                c.setTextColor(cRed);
                c.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) { DownloadService.sendControl(DownloadActivity.this, DownloadService.ACTION_CANCEL, t.id); }
                });
                btns.addView(c, tabLp(0));
                row.addView(btns);
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rlp.bottomMargin = dp(8);
                qCard.addView(row, rlp);
            }
        }
        rootContent.addView(qCard);

        // Historial
        List<DownloadManagerStore.DownloadTask> hist = DownloadService.getHistorySnapshot(this);
        LinearLayout hCard = makeCard();
        hCard.addView(makeSectionTitle("Historial descargado (" + hist.size() + ")"));
        if (hist.isEmpty()) {
            hCard.addView(makeMutedNote("Aquí aparecerá lo que vayas descargando."));
        } else {
            for (final DownloadManagerStore.DownloadTask t : hist) {
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.VERTICAL);
                row.setPadding(dp(10), dp(8), dp(10), dp(8));
                row.setBackground(roundRect(cSurfaceAlt, 10, 0, 0));
                TextView nt = new TextView(this);
                nt.setText("✓ " + t.title);
                nt.setTextColor(cText);
                nt.setTypeface(null, Typeface.BOLD);
                row.addView(nt);
                TextView st = new TextView(this);
                st.setText(t.savedPath + " · " + LinkAnalyzer.formatApproxSize(t.totalBytes));
                st.setTextColor(cTextMuted);
                st.setTextSize(11);
                row.addView(st);
                LinearLayout btns = new LinearLayout(this);
                btns.setOrientation(LinearLayout.HORIZONTAL);
                btns.setPadding(0, dp(6), 0, 0);
                TextView play = makeTogglePill("▶ Abrir", true);
                play.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) { openDownloadedTask(t); }
                });
                TextView share = makeTogglePill("📤 Compartir", false);
                share.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) { shareDownloadedTask(t); }
                });
                TextView del = makeTogglePill("🗑 Borrar", false);
                del.setTextColor(cRed);
                del.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) { DownloadService.removeHistoryItem(DownloadActivity.this, t.id, true); }
                });
                btns.addView(play, tabLp(dp(6)));
                btns.addView(share, tabLp(dp(6)));
                btns.addView(del, tabLp(0));
                row.addView(btns);
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rlp.bottomMargin = dp(8);
                hCard.addView(row, rlp);
            }
        }
        rootContent.addView(hCard);
    }

    @Override
    public void onQueueUpdated(List<DownloadManagerStore.DownloadTask> queue,
                               List<DownloadManagerStore.DownloadTask> history) {
        if (isFinishing() || isDestroyed()) return;
        updateTabStyles();
        if (activeTab == 2) renderActiveTab();
    }

    // ==================== PICKERS Y VISTAS PREVIAS ====================
    private void launchLocalPicker(String mime, int reqCode) {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType(mime);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try {
            startActivityForResult(i, reqCode);
        } catch (Throwable t) {
            Toast.makeText(this, "No se pudo abrir el selector de archivos", Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        if (requestCode == REQ_PICK_LOCAL_VIDEO || requestCode == REQ_PICK_LOCAL_AUDIO) {
            localUri = data.getData();
            localIsVideo = (requestCode == REQ_PICK_LOCAL_VIDEO);
            try {
                getContentResolver().takePersistableUriPermission(localUri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (Throwable ignored) {}
            probeLocalMediaMeta(localUri);
            localSegments.clear();
            localExtractAudio = false;
            localFadeInSec = 0; localFadeOutSec = 0;
            localAudioFmt = (!localIsVideo && "mp3".equalsIgnoreCase(localExt)) ? "mp3" : "m4a";
            localCustomTitle = NameCleaner.clean(localName, "", "", localName, null).displayName;
            localStartMs = 0L;
            localEndMs = Math.max(1000L, Math.min(localDurationMs, 30_000L));
            localFragmentMode = true;
            if (localIsVideo) {
                refreshLocalThumbAsync(localStartMs, true);
                refreshLocalThumbAsync(localEndMs, false);
            }
            activeTab = 1;
            renderActiveTab();
        }
    }

    private void probeLocalMediaMeta(Uri uri) {
        localName = "Archivo";
        localSizeBytes = 0L;
        localDurationMs = 0L;
        Cursor c = null;
        try {
            c = getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE}, null, null, null);
            if (c != null && c.moveToFirst()) {
                String n = c.getString(0);
                if (n != null && !n.trim().isEmpty()) localName = n.trim();
                localSizeBytes = c.getLong(1);
            }
        } catch (Throwable ignored) {
        } finally {
            if (c != null) try { c.close(); } catch (Throwable ignored) {}
        }
        int dot = localName.lastIndexOf('.');
        localExt = (dot > 0 && dot + 1 < localName.length()) ? localName.substring(dot + 1).toLowerCase(Locale.ROOT) : (localIsVideo ? "mp4" : "mp3");
        MediaMetadataRetriever mmr = new MediaMetadataRetriever();
        try {
            mmr.setDataSource(this, uri);
            String d = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
            if (d != null) localDurationMs = Long.parseLong(d);
        } catch (Throwable ignored) {
        } finally {
            try { mmr.release(); } catch (Throwable ignored) {}
        }
    }

    private void refreshLocalThumbAsync(final long timeMs, final boolean isStart) {
        if (localUri == null) return;
        new Thread(new Runnable() {
            @Override public void run() {
                MediaMetadataRetriever mmr = new MediaMetadataRetriever();
                Bitmap bmp = null;
                try {
                    mmr.setDataSource(DownloadActivity.this, localUri);
                    bmp = mmr.getFrameAtTime(timeMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
                } catch (Throwable ignored) {
                } finally {
                    try { mmr.release(); } catch (Throwable ignored) {}
                }
                final Bitmap fb = bmp;
                uiHandler.post(new Runnable() {
                    @Override public void run() {
                        if (isFinishing() || isDestroyed()) return;
                        if (isStart) localThumbStart = fb;
                        else localThumbEnd = fb;
                        renderActiveTab();
                    }
                });
            }
        }).start();
    }

    private void playAudioFragmentPreview(Uri uri, final long startMs, final long endMs) {
        stopAudioPreview();
        try {
            previewMp = new MediaPlayer();
            previewMp.setDataSource(this, uri);
            previewMp.prepare();
            previewMp.seekTo((int) startMs);
            previewMp.start();
            Toast.makeText(this, "Reproduciendo fragmento (" + MediaClipEngine.formatMs(startMs) + " → " + MediaClipEngine.formatMs(endMs) + ")", Toast.LENGTH_SHORT).show();
            previewStopper = new Runnable() {
                @Override public void run() { stopAudioPreview(); }
            };
            uiHandler.postDelayed(previewStopper, Math.max(500L, endMs - startMs));
        } catch (Throwable t) {
            Toast.makeText(this, "No se pudo preescuchar este fragmento", Toast.LENGTH_SHORT).show();
        }
    }

    private void stopAudioPreview() {
        if (previewStopper != null) {
            uiHandler.removeCallbacks(previewStopper);
            previewStopper = null;
        }
        if (previewMp != null) {
            try { previewMp.stop(); } catch (Throwable ignored) {}
            try { previewMp.release(); } catch (Throwable ignored) {}
            previewMp = null;
        }
    }

    private void showVideoFragmentPreview(Uri uri, final long startMs, final long endMs) {
        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundColor(Color.BLACK);
        final VideoView vv = new VideoView(this);
        vv.setVideoURI(uri);
        box.addView(vv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(240)));
        Button close = makeActionBtn("Cerrar vista previa", cSurfaceAlt, cText);
        close.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); }
        });
        box.addView(close);
        final Runnable stopRun = new Runnable() {
            @Override public void run() {
                try { vv.pause(); } catch (Throwable ignored) {}
            }
        };
        vv.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
            @Override public void onPrepared(MediaPlayer mp) {
                vv.seekTo((int) startMs);
                vv.start();
                uiHandler.postDelayed(stopRun, Math.max(500L, endMs - startMs));
            }
        });
        dlg.setOnDismissListener(new android.content.DialogInterface.OnDismissListener() {
            @Override public void onDismiss(android.content.DialogInterface d) {
                uiHandler.removeCallbacks(stopRun);
                try { vv.stopPlayback(); } catch (Throwable ignored) {}
            }
        });
        dlg.setContentView(box);
        if (dlg.getWindow() != null) dlg.getWindow().setLayout((int) (getResources().getDisplayMetrics().widthPixels * 0.94f), ViewGroup.LayoutParams.WRAP_CONTENT);
        dlg.show();
    }

    private void openDownloadedTask(DownloadManagerStore.DownloadTask t) {
        try {
            Uri u = Uri.parse(t.savedUri);
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(u, LinkAnalyzer.isVideoExtension(t.outExt) ? "video/*" : "audio/*");
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(i);
        } catch (Throwable ignored) {
            Toast.makeText(this, "No se pudo abrir el archivo", Toast.LENGTH_SHORT).show();
        }
    }

    private void shareDownloadedTask(DownloadManagerStore.DownloadTask t) {
        try {
            Intent i = new Intent(Intent.ACTION_SEND);
            i.setType(LinkAnalyzer.isVideoExtension(t.outExt) ? "video/*" : "audio/*");
            i.putExtra(Intent.EXTRA_STREAM, Uri.parse(t.savedUri));
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(i, "Compartir " + t.title));
        } catch (Throwable ignored) {}
    }

    // ==================== HELPERS UI ====================
    private LinearLayout buildFragmentControls(long maxMs, long startMs, long endMs,
                                               final EditText[] outInputs,
                                               RangeSeekBar.OnRangeChangeListener l) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, dp(8), 0, dp(4));

        RangeSeekBar rsb = new RangeSeekBar(this);
        rsb.setColors(cSurfaceAlt, cPrimary, Color.WHITE);
        rsb.setDurationAndRange(maxMs, startMs, endMs);
        rsb.setOnRangeChangeListener(l);
        box.addView(rsb, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44)));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        EditText etS = makeInput("0:00", MediaClipEngine.formatMs(startMs));
        EditText etE = makeInput("0:30", MediaClipEngine.formatMs(endMs));
        outInputs[0] = etS;
        outInputs[1] = etE;
        LinearLayout cs = new LinearLayout(this); cs.setOrientation(LinearLayout.VERTICAL);
        cs.addView(makeSmallLabel("Inicio (mm:ss):")); cs.addView(etS);
        LinearLayout ce = new LinearLayout(this); ce.setOrientation(LinearLayout.VERTICAL);
        ce.addView(makeSmallLabel("Fin (mm:ss):")); ce.addView(etE);
        row.addView(cs, tabLp(dp(8)));
        row.addView(ce, tabLp(0));
        box.addView(row);
        return box;
    }

    private interface BitratePick { void onPick(int kbps); }
    private View makeBitrateRow(int cur, final BitratePick pick) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        int[] brs = {128, 192, 256, 320};
        for (int i = 0; i < brs.length; i++) {
            final int b = brs[i];
            TextView tv = makeTogglePill(b + "k", cur == b);
            tv.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { pick.onPick(b); }
            });
            row.addView(tv, tabLp(i < brs.length - 1 ? dp(6) : 0));
        }
        return row;
    }

    private LinearLayout.LayoutParams makeThumbLp(int rightMargin) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(88), 1f);
        lp.rightMargin = rightMargin;
        return lp;
    }

    private LinearLayout makeCard() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(14), dp(14), dp(14), dp(14));
        c.setBackground(roundRect(cSurface, 14, cBorder, Math.max(1, dp(0.75f))));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(12);
        c.setLayoutParams(lp);
        return c;
    }

    private TextView makeSectionTitle(String txt) {
        TextView tv = new TextView(this);
        tv.setText(txt);
        tv.setTextSize(15);
        tv.setTypeface(null, Typeface.BOLD);
        tv.setTextColor(cText);
        tv.setPadding(0, 0, 0, dp(4));
        return tv;
    }

    private TextView makeSmallLabel(String txt) {
        TextView tv = new TextView(this);
        tv.setText(txt);
        tv.setTextSize(12);
        tv.setTypeface(null, Typeface.BOLD);
        tv.setTextColor(cTextMuted);
        tv.setPadding(0, dp(10), 0, dp(4));
        return tv;
    }

    private TextView makeMutedNote(String txt) {
        TextView tv = new TextView(this);
        tv.setText(txt);
        tv.setTextSize(12);
        tv.setTextColor(cTextMuted);
        tv.setLineSpacing(dp(1.5f), 1f);
        tv.setPadding(0, dp(2), 0, dp(6));
        return tv;
    }

    private EditText makeInput(String hint, String value) {
        EditText et = new EditText(this);
        et.setHint(hint);
        et.setText(value != null ? value : "");
        et.setSingleLine(true);
        et.setTextSize(13);
        et.setTextColor(cText);
        et.setHintTextColor(cTextMuted);
        et.setPadding(dp(10), dp(9), dp(10), dp(9));
        et.setBackground(roundRect(cBg, 10, cBorder, Math.max(1, dp(0.75f))));
        return et;
    }

    private Button makeActionBtn(String text, int bg, int fg) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextColor(fg);
        b.setTextSize(13);
        b.setTypeface(null, Typeface.BOLD);
        b.setBackground(roundRect(bg, 12, 0, 0));
        b.setPadding(dp(12), dp(10), dp(12), dp(10));
        return b;
    }

    private TextView makeTogglePill(String text, boolean selected) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setGravity(Gravity.CENTER);
        tv.setTextSize(12);
        tv.setTypeface(null, Typeface.BOLD);
        tv.setTextColor(selected ? cPrimary : cTextMuted);
        tv.setPadding(dp(8), dp(8), dp(8), dp(8));
        tv.setBackground(roundRect(selected ? cPrimarySoft : cSurfaceAlt, 10, selected ? cPrimary : 0, selected ? dp(1) : 0));
        return tv;
    }

    private Dialog showBusyDialog(String msg) {
        Dialog d = new Dialog(this);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        d.setCancelable(false);
        LinearLayout b = new LinearLayout(this);
        b.setOrientation(LinearLayout.HORIZONTAL);
        b.setGravity(Gravity.CENTER_VERTICAL);
        b.setPadding(dp(20), dp(18), dp(20), dp(18));
        b.setBackground(roundRect(cSurface, 14, cBorder, Math.max(1, dp(0.75f))));
        b.addView(new ProgressBar(this));
        TextView tv = new TextView(this);
        tv.setText("   " + msg);
        tv.setTextColor(cText);
        b.addView(tv);
        d.setContentView(b);
        d.show();
        return d;
    }

    private String readClipboardText() {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null && cm.hasPrimaryClip()) {
                ClipData cd = cm.getPrimaryClip();
                if (cd != null && cd.getItemCount() > 0 && cd.getItemAt(0).getText() != null) {
                    return cd.getItemAt(0).getText().toString();
                }
            }
        } catch (Throwable ignored) {}
        return "";
    }

    private boolean isOnMobileData() {
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return false;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                Network nw = cm.getActiveNetwork();
                if (nw == null) return false;
                NetworkCapabilities nc = cm.getNetworkCapabilities(nw);
                return nc != null && nc.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
                        && !nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI);
            }
        } catch (Throwable ignored) {}
        return false;
    }
}
