package com.otbm.music;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.PorterDuff;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaScannerConnection;
import android.media.RingtoneManager;
import android.media.audiofx.Equalizer;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.MediaStore;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;
import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Only The Best Music — Interfaz rápida estilo Google Files con:
 * - Explorador de canciones y carpetas locales (igual de limpio que Files).
 * - Biblioteca completa: Canciones, Álbumes, Artistas, Géneros, Carpetas, SD/USB, Listas M3U/PLS e Historial.
 * - Carátulas de álbum incrustadas en la biblioteca, mini-reproductor y reproductor grande.
 * - Casillas ✓ para marcar exactamente qué canciones reproducir (como VLC / Windows Media Player).
 * - Continuar donde iba, renombrar, ocultar/borrar, mover entre carpetas y ecualizador gráfico real.
 */
public class MainActivity extends Activity implements MusicService.PlaybackListener {

    private static final int REQ_STORAGE = 200;
    private static final int REQ_DELETE_FILES = 301;
    private static final int REQ_MOVE_FILES = 302;
    private static final int REQ_IMPORT_PLAYLIST = 303;
    private static final int REQ_EXPORT_PLAYLIST = 304;
    private static final int REQ_PICK_LRC = 305;
    private static final int REQ_PICK_SUB = 306;
    private static final int REQ_EXPORT_BACKUP = 307;
    private static final int REQ_IMPORT_BACKUP = 308;
    private static final int REQ_TRASH_FILES = 309;
    private static final int REQ_TRASH_VIDEOS = 310;
    private static final int REQ_PICK_TAG_COVER = 311;
    private static final int REQ_WRITE_TAG_PERM = 312;
    private static final int REQ_EXPORT_LRC = 315;
    private static final int REQ_IMPORT_AUTOEQ = 316;
    private static final int REQ_DELETE_VIDEOS = 317;
    private static final int REQ_VAULT_DELETE_ORIG_AUDIO = 318;
    private static final int REQ_VAULT_DELETE_ORIG_VIDEO = 319;
    private static final int REQ_CLEAN_WRITE_PERM = 320;
    private static final int REQ_OPEN_DOWNLOADS = 321;
    private List<CleanPreviewItem> pendingCleanItems = new ArrayList<>();
    private boolean extBackupCheckedOnce = false;
    private volatile boolean initialScanInProgress = false;
    private volatile boolean id3EnrichRunning = false;

    private static final int TAB_EXPLORE = 0;
    private static final int TAB_MARKED = 1;
    private static final int TAB_EQ = 2;

    private static final int MODE_AUDIO = 0;
    private static final int MODE_ALBUMS = 1;
    private static final int MODE_ARTISTS = 2;
    private static final int MODE_GENRES = 3;
    private static final int MODE_FOLDERS = 4;
    private static final int MODE_STORAGE = 5;
    private static final int MODE_PLAYLISTS = 6;
    private static final int MODE_HISTORY = 7;
    private static final int MODE_NETWORK = 8;
    private static final int MODE_VIDEOS = 9;

    // Paleta dinámica (Claro estilo Google Files / Oscuro cómodo)
    private int cBg, cSurface, cSurfaceAlt, cBorder, cText, cTextMuted, cPrimary, cPrimarySoft, cGreen, cGreenSoft;

    private Prefs prefs;
    private LibraryDb db;
    private RemoteServer remoteServer;
    private MusicService musicService;
    private boolean serviceBound = false;
    private boolean sessionRestoredOnce = false;

    private List<Song> rawDeviceSongs = new ArrayList<>();
    private List<Song> allSongs = new ArrayList<>();
    private Map<Long, Song> songById = new HashMap<>();
    private List<MusicScanner.FolderGroup> folders = new ArrayList<>();
    private List<MusicScanner.FolderGroup> albums = new ArrayList<>();
    private List<MusicScanner.FolderGroup> artists = new ArrayList<>();
    private List<MusicScanner.FolderGroup> genres = new ArrayList<>();
    private List<LibraryDb.PlaylistInfo> playlists = new ArrayList<>();
    private List<Long> markedIds = new ArrayList<>();
    private List<Long> hiddenIds = new ArrayList<>();

    private List<Song> pendingDeleteSongs = new ArrayList<>();
    private List<Song> pendingTrashSongs = new ArrayList<>();
    private List<VideoItem> pendingTrashVideos = new ArrayList<>();
    private List<VideoItem> pendingDeleteVideos = new ArrayList<>();
    private SafeVaultManager.VaultItem pendingVaultItem;
    private Song pendingVaultSong;
    private VideoItem pendingVaultVideo;
    private boolean vaultUnlockedSession = false;

    // v4.1 / v4.2: Memoria exacta de desplazamiento y cursor al siguiente elemento al renombrar/ver/borrar
    private long pendingScrollSongId = -1L;
    private int pendingScrollSongOffsetPx = -1;
    private long flashSongId = -1L;
    private int savedSongFirstPos = -1;
    private int savedSongTopOffset = 0;
    private int savedMarkedFirstPos = -1;
    private int savedMarkedTopOffset = 0;
    private long pendingScrollVideoId = -1L;
    private long flashVideoId = -1L;
    private int savedVideoScrollY = 0;
    private ScrollView activeVideoScrollView;
    private List<VideoItem> lastRenderedVideos = new ArrayList<>();
    private int cachedVideoCount = -1;
    private TextView exploreChipVideos;

    private Song pendingTagSong;
    private Mp3TagEditor.Tags pendingTagData;
    private byte[] pendingTagCoverBytes;
    private TextView tagCoverStatusTv;
    private List<Song> pendingMoveSongs = new ArrayList<>();
    private String pendingMoveDestRelPath = "";
    private List<Song> pendingExportSongs = new ArrayList<>();
    private String pendingExportFormat = "m3u";

    private int activeTab = TAB_EXPLORE;
    private int exploreMode = MODE_AUDIO;
    private String selectedFolderName = null;
    private String selectedGroupName = null;
    private long selectedPlaylistId = -1;
    private String selectedPlaylistName = null;
    private File currentStorageDir = null;
    private String searchQuery = "";
    private final Map<Long, String> lyricSnippetMatches = new HashMap<>();
    private volatile Map<Long, String> cachedLyricsIndex = null;
    private int searchGeneration = 0;
    private Runnable pendingSearchRunnable = null;

    private LinearLayout rootLayout;
    private FrameLayout contentFrame;
    private LinearLayout miniPlayer;
    private View miniTopAccent;
    private FrameLayout miniIconBox;
    private ImageView miniArtImage;
    private LiveBarsView miniLiveBars;
    private TextView miniTitle, miniSub, miniPlayBtn, miniNextBtn, miniLocateBtn;
    private SeekBar miniSeekBar;
    private TextView miniCurTime, miniTotTime;
    private boolean miniSeeking = false;
    private TextView activePlayingRowTimeTv;
    private long activePlayingRowSongId = -1;
    private String activePlayingRowExtra = "";
    private LinearLayout markedActionBar;
    private TextView markedActionText, markedPlayBtn;
    private LinearLayout bottomNav;
    private TextView[] navButtons = new TextView[3];

    private EditText searchInput;
    private TextView exploreChipMarked;
    private ListView activeListView;
    private BaseAdapter activeAdapter;
    private TextView emptyTextView;
    private View eqScrollView;

    // Referencias para actualizar el diálogo del reproductor completo
    private Dialog playerDialog;
    private TextView dlgTitle, dlgMeta, dlgCurTime, dlgTotTime, dlgPlayBtn, dlgFallbackIcon;
    private TextView dlgTranslateBtn, dlgTranslationTv, dlgYtBtn, dlgYtOpenBtn, dlgYtmOpenBtn;
    private long dlgTranslationSongId = -1L;
    private String dlgLastTranslationText = "";
    private boolean dlgTranslationShown = false;
    private LinearLayout dlgRoot;
    private long dlgPaletteSongId = -1L;
    private Uri pendingExternalAudioUri;
    private ImageView dlgArtImage;
    private TextView dlgOnlyMarkedBtn, dlgRepeatBtn, dlgShuffleBtn;
    private TextView dlgSpeedBtn, dlgSleepBtn, dlgCrossfadeBtn, dlgGestureHud;
    private TextView dlgAbBtn, dlgBookmarksBtn, dlgTrimBtn;
    private Dialog carModeDialog;
    private TextView carTitle, carArtist, carTime, carPlayBtn, carMarkBtn;
    // Referencias para el Modo DJ / Cabina de Pedidos (v3.6 — Bloque 6)
    private Dialog djModeDialog;
    private ImageView djArtImage;
    private TextView djFallbackIcon, djTitle, djArtist, djTime, djPlayBtn, djReqCountTv, djAutoPlayBtn;
    private SeekBar djSeekBar;
    private boolean djSeeking = false;
    private LinearLayout djLyricsContainer, djRequestsContainer;
    private ScrollView djLyricsScroll, djMainScroll;
    private View djLyricsCard, djRequestsCard;
    private List<DjRequest> djRequests = new ArrayList<>();
    private LyricsParser.Result djActiveLyrics;
    private List<TextView> djLyricLineViews = new ArrayList<>();
    private long djLoadedSongId = -1L;
    private int djActiveLyricIdx = -1;
    private boolean djLyricsLoading = false;
    private int djSplitMode = 0; // 0 = Ambos, 1 = Solo letra, 2 = Solo pedidos
    private boolean showQueueInMarkedTab = false;
    private SeekBar dlgSeekBar;
    private boolean dlgSeeking = false;

    // Referencias para el diálogo de letras sincronizadas (Bloque 4)
    private Dialog lyricsDialog;
    private LyricsParser.Result activeLyrics;
    private long activeLyricsSongId = -1;
    private long activeSyncNoteId = -1L;
    private int activeLyricLineIdx = -1;
    private ScrollView lyricsScrollView;
    private List<TextView> lyricsLineViews = new ArrayList<>();
    private final Map<Long, LyricsParser.Result> manualLyricsCache = new HashMap<>();
    private final Map<Long, String> rawLyricsTextCache = new HashMap<>();
    private final Map<Long, List<SubtitleParser.Cue>> manualSubCache = new HashMap<>();
    private long pendingPickerSongId = -1;
    // v3.7: Estado del sistema maestro de letras sincronizadas
    private final java.util.Set<Long> autoTriedLyricsIds = new java.util.HashSet<>();
    private long autoFetchingLyricsSongId = -1L;
    private long lastAutoLyricsCheckedSongId = -1L;
    private boolean lyricsFullscreenMode = false;
    private String lyricsActiveOrigin = LyricsStore.ORIGIN_MANUAL;
    private String lyricsActiveMatchInfo = "";
    private TextView lyricsOffsetValueTv;
    private TextView lyricsHeaderSubTv;
    private String pendingExportLrcText = "";

    // Referencias del ecualizador gráfico
    private Switch eqSwitch;
    private List<VerticalSlider> eqSliders = new ArrayList<>();
    private List<TextView> eqValueLabels = new ArrayList<>();
    private List<TextView> eqPresetChips = new ArrayList<>();
    private SeekBar bassSeekBar;
    private TextView bassValueLabel;
    private TextView eqStatusNote;

    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private final Runnable progressTicker = new Runnable() {
        @Override
        public void run() {
            updatePlayerProgress();
            uiHandler.postDelayed(this, 250);
        }
    };

    private final ServiceConnection conn = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            musicService = ((MusicService.LocalBinder) binder).getService();
            serviceBound = true;
            musicService.addListener(MainActivity.this);
            tryRestoreSessionIfReady();
            refreshCurrentView();
            updateMiniPlayer();
            updatePlayerDialogContent();
            if (activeTab == TAB_EQ) {
                renderEqualizerTab();
            }
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            serviceBound = false;
            musicService = null;
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        CrashGuard.install(this);
        try {
            prefs = new Prefs(this);
        } catch (Throwable t) {
            CrashGuard.recordHandledError(this, "Prefs", t);
        }
        try {
            db = LibraryDb.get(this);
            markedIds = prefs != null ? prefs.loadMarkedIds() : new ArrayList<Long>();
            hiddenIds = prefs != null ? prefs.loadHiddenIds() : new ArrayList<Long>();
            playlists = db != null ? db.loadPlaylists() : new ArrayList<LibraryDb.PlaylistInfo>();
        } catch (Throwable t) {
            CrashGuard.recordHandledError(this, "StartupDB", t);
            if (markedIds == null) markedIds = new ArrayList<>();
            if (hiddenIds == null) hiddenIds = new ArrayList<>();
            if (playlists == null) playlists = new ArrayList<>();
        }
        applyPalette();

        Intent serviceIntent = new Intent(this, MusicService.class);
        try {
            startService(serviceIntent);
        } catch (Throwable t) {
            CrashGuard.recordHandledError(this, "StartSvc", t);
        }
        try {
            bindService(serviceIntent, conn, Context.BIND_AUTO_CREATE);
        } catch (Throwable t) {
            CrashGuard.recordHandledError(this, "BindSvc", t);
        }

        buildShell();
        handleIncomingAudioIntent(getIntent());
        checkPermissionsAndLoad();
        uiHandler.postDelayed(new Runnable() {
            @Override public void run() {
                if (!isFinishing() && !isDestroyed()) {
                    checkAndShowLastCrashDialog();
                }
            }
        }, 650);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIncomingAudioIntent(intent);
        playPendingExternalAudioIfAny();
    }

    private void handleIncomingAudioIntent(Intent intent) {
        if (intent == null) return;
        if (Intent.ACTION_VIEW.equals(intent.getAction()) && intent.getData() != null) {
            String mime = intent.getType();
            if (mime != null && mime.startsWith("video/")) {
                Intent vi = new Intent(this, VideoPlayerActivity.class);
                vi.setAction(Intent.ACTION_VIEW);
                vi.setDataAndType(intent.getData(), mime);
                vi.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                startActivity(vi);
                return;
            }
            pendingExternalAudioUri = intent.getData();
        }
    }

    private boolean playPendingExternalAudioIfAny() {
        if (pendingExternalAudioUri == null || musicService == null) return false;
        Uri uri = pendingExternalAudioUri;
        pendingExternalAudioUri = null;
        try {
            String name = "Audio externo";
            android.database.Cursor c = getContentResolver().query(uri,
                    new String[]{android.provider.OpenableColumns.DISPLAY_NAME}, null, null, null);
            if (c != null) {
                try {
                    if (c.moveToFirst() && c.getString(0) != null && !c.getString(0).trim().isEmpty()) {
                        name = c.getString(0).trim();
                    }
                } finally {
                    c.close();
                }
            } else if (uri.getLastPathSegment() != null) {
                name = uri.getLastPathSegment();
            }
            String cleanTitle = name.replaceAll("(?i)\\.(mp3|flac|m4a|aac|ogg|opus|wav|wma|ape|wv|aiff)$", "");
            long tempId = -(Math.abs(uri.toString().hashCode()) + 1000L);
            Song ext = new Song(tempId, cleanTitle, "Archivo externo", "Externo", "Sin género", -1L,
                    "Externo", "", uri.toString(), uri, 0L, 0L, System.currentTimeMillis() / 1000L);
            List<Song> one = new ArrayList<>();
            one.add(ext);
            musicService.playQueue(one, 0);
            updateMiniPlayer();
            Toast.makeText(this, "Reproduciendo: " + cleanTitle, Toast.LENGTH_SHORT).show();
            return true;
        } catch (Throwable t) {
            Toast.makeText(this, "No se pudo abrir ese archivo de audio", Toast.LENGTH_SHORT).show();
            return false;
        }
    }

    private void tryRestoreSessionIfReady() {
        try {
            if (playPendingExternalAudioIfAny()) {
                sessionRestoredOnce = true;
                return;
            }
            if (sessionRestoredOnce || musicService == null || songById.isEmpty()) return;
            sessionRestoredOnce = true;
            if (musicService.getCurrentSong() == null) {
                uiHandler.postDelayed(new Runnable() {
                    @Override public void run() {
                        try {
                            if (musicService != null && musicService.getCurrentSong() == null && !songById.isEmpty()) {
                                musicService.restoreLastSession(songById);
                            }
                        } catch (Throwable t) {
                            CrashGuard.recordHandledError(MainActivity.this, "Restore", t);
                        }
                    }
                }, 350);
            }
        } catch (Throwable t) {
            CrashGuard.recordHandledError(this, "Restore", t);
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_DELETE_FILES) {
            List<Song> targets = new ArrayList<>(pendingDeleteSongs);
            pendingDeleteSongs.clear();
            if (resultCode == RESULT_OK && !targets.isEmpty()) {
                removeSongsFromMemoryAndQueue(targets);
                Toast.makeText(this,
                        targets.size() == 1
                                ? "Canción eliminada del teléfono"
                                : targets.size() + " canciones eliminadas del teléfono",
                        Toast.LENGTH_SHORT).show();
                loadSongsFromDevice();
            } else {
                Toast.makeText(this, "Eliminación cancelada", Toast.LENGTH_SHORT).show();
            }
        } else if (requestCode == REQ_MOVE_FILES) {
            List<Song> targets = new ArrayList<>(pendingMoveSongs);
            String dest = pendingMoveDestRelPath;
            pendingMoveSongs.clear();
            pendingMoveDestRelPath = "";
            if (resultCode == RESULT_OK && !targets.isEmpty() && !dest.isEmpty()) {
                executeMoveNow(targets, dest);
            } else {
                Toast.makeText(this, "Movimiento cancelado", Toast.LENGTH_SHORT).show();
            }
        } else if (requestCode == REQ_IMPORT_PLAYLIST && resultCode == RESULT_OK && data != null && data.getData() != null) {
            importPlaylistFromUri(data.getData());
        } else if (requestCode == REQ_EXPORT_PLAYLIST && resultCode == RESULT_OK && data != null && data.getData() != null) {
            exportPlaylistToUri(data.getData());
        } else if (requestCode == REQ_PICK_LRC && resultCode == RESULT_OK && data != null && data.getData() != null) {
            loadExternalLrcFromUri(data.getData(), pendingPickerSongId);
        } else if (requestCode == REQ_EXPORT_LRC && resultCode == RESULT_OK && data != null && data.getData() != null) {
            exportLrcToUri(data.getData());
        } else if (requestCode == REQ_IMPORT_AUTOEQ && resultCode == RESULT_OK && data != null && data.getData() != null) {
            importAutoEqFromUri(data.getData());
        } else if (requestCode == REQ_PICK_SUB && resultCode == RESULT_OK && data != null && data.getData() != null) {
            loadExternalSubtitleFromUri(data.getData(), pendingPickerSongId);
        } else if (requestCode == REQ_EXPORT_BACKUP && resultCode == RESULT_OK && data != null && data.getData() != null) {
            exportBackupToUri(data.getData());
        } else if (requestCode == REQ_IMPORT_BACKUP && resultCode == RESULT_OK && data != null && data.getData() != null) {
            importBackupFromUri(data.getData());
        } else if (requestCode == REQ_TRASH_FILES) {
            List<Song> targets = new ArrayList<>(pendingTrashSongs);
            pendingTrashSongs.clear();
            if (resultCode == RESULT_OK && !targets.isEmpty()) {
                removeSongsFromMemoryAndQueue(targets);
                Toast.makeText(this,
                        targets.size() == 1
                                ? "Enviada a la papelera ✓ (recuperable 30 días en Files)"
                                : targets.size() + " enviadas a la papelera ✓ (recuperables 30 días en Files)",
                        Toast.LENGTH_LONG).show();
                loadSongsFromDevice();
            } else {
                Toast.makeText(this, "Cancelado: no se envió a la papelera", Toast.LENGTH_SHORT).show();
            }
        } else if (requestCode == REQ_TRASH_VIDEOS) {
            List<VideoItem> targets = new ArrayList<>(pendingTrashVideos);
            pendingTrashVideos.clear();
            if (resultCode == RESULT_OK && !targets.isEmpty()) {
                Toast.makeText(this, "Video enviado a la papelera ✓ (recuperable 30 días en Files)", Toast.LENGTH_LONG).show();
                renderExploreTab();
            } else {
                pendingScrollVideoId = -1L;
                Toast.makeText(this, "Cancelado", Toast.LENGTH_SHORT).show();
            }
        } else if (requestCode == REQ_DELETE_VIDEOS) {
            List<VideoItem> targets = new ArrayList<>(pendingDeleteVideos);
            pendingDeleteVideos.clear();
            if (resultCode == RESULT_OK && !targets.isEmpty()) {
                Toast.makeText(this, "Video eliminado definitivamente ✓", Toast.LENGTH_LONG).show();
                renderExploreTab();
            } else {
                pendingScrollVideoId = -1L;
                Toast.makeText(this, "Cancelado: el video no se eliminó", Toast.LENGTH_SHORT).show();
            }
        } else if (requestCode == REQ_VAULT_DELETE_ORIG_AUDIO) {
            SafeVaultManager.VaultItem vi = pendingVaultItem;
            Song s = pendingVaultSong;
            pendingVaultItem = null;
            pendingVaultSong = null;
            if (resultCode == RESULT_OK && s != null) {
                List<Song> one = new ArrayList<>();
                one.add(s);
                removeSongsFromMemoryAndQueue(one);
                Toast.makeText(this, "🔒 Guardada en Carpeta Segura y oculta de Files ✓", Toast.LENGTH_LONG).show();
                loadSongsFromDevice();
            } else {
                if (vi != null) SafeVaultManager.rollbackVaultEntry(this, vi);
                pendingScrollSongId = -1L;
                Toast.makeText(this, "Cancelado: el archivo sigue en su carpeta original", Toast.LENGTH_SHORT).show();
            }
        } else if (requestCode == REQ_VAULT_DELETE_ORIG_VIDEO) {
            SafeVaultManager.VaultItem vi = pendingVaultItem;
            pendingVaultItem = null;
            pendingVaultVideo = null;
            if (resultCode == RESULT_OK) {
                Toast.makeText(this, "🔒 Video guardado en Carpeta Segura y oculto de Files ✓", Toast.LENGTH_LONG).show();
                renderExploreTab();
            } else {
                if (vi != null) SafeVaultManager.rollbackVaultEntry(this, vi);
                pendingScrollVideoId = -1L;
                Toast.makeText(this, "Cancelado: el video sigue en su carpeta original", Toast.LENGTH_SHORT).show();
            }
        } else if (requestCode == REQ_PICK_TAG_COVER && resultCode == RESULT_OK && data != null && data.getData() != null) {
            handlePickedTagCover(data.getData());
        } else if (requestCode == REQ_WRITE_TAG_PERM) {
            if (resultCode == RESULT_OK && pendingTagSong != null && pendingTagData != null) {
                executeMp3TagWrite(pendingTagSong, pendingTagData);
            } else {
                pendingTagSong = null;
                pendingTagData = null;
                Toast.makeText(this, "Edición cancelada (permiso denegado)", Toast.LENGTH_SHORT).show();
            }
        } else if (requestCode == REQ_CLEAN_WRITE_PERM) {
            List<CleanPreviewItem> batch = new ArrayList<>(pendingCleanItems);
            pendingCleanItems.clear();
            if (resultCode == RESULT_OK && !batch.isEmpty()) {
                executeCleanBatchWithProgress(batch, true);
            } else if (!batch.isEmpty()) {
                executeCleanBatchWithProgress(batch, false);
                Toast.makeText(this, "Sin permiso físico: se aplicó el nombre limpio en pantalla y respaldo externo", Toast.LENGTH_LONG).show();
            }
        } else if (requestCode == REQ_OPEN_DOWNLOADS && resultCode == RESULT_OK) {
            loadSongsFromDevice();
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        uiHandler.post(progressTicker);
    }

    @Override
    protected void onResume() {
        super.onResume();
        uiHandler.postDelayed(new Runnable() {
            @Override public void run() {
                if (!isFinishing() && !isDestroyed()) maybePromptClipboardDownload();
            }
        }, 500);
    }

    private void openDownloadScreen(String prefillUrl, boolean openLocal) {
        try {
            Intent i = new Intent(this, DownloadActivity.class);
            if (prefillUrl != null && !prefillUrl.isEmpty()) i.putExtra("prefill_url", prefillUrl);
            if (openLocal) i.putExtra("open_local_tab", true);
            startActivityForResult(i, REQ_OPEN_DOWNLOADS);
        } catch (Throwable ignored) {}
    }

    private void maybePromptClipboardDownload() {
        try {
            if (prefs == null) return;
            android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null || !cm.hasPrimaryClip()) return;
            android.content.ClipData cd = cm.getPrimaryClip();
            if (cd == null || cd.getItemCount() == 0 || cd.getItemAt(0).getText() == null) return;
            final String url = LinkAnalyzer.extractFirstUrl(cd.getItemAt(0).getText().toString());
            if (url == null || url.equals(prefs.getLastClipboardPromptUrl())) return;
            prefs.setLastClipboardPromptUrl(url);

            final Dialog dlg = new Dialog(this);
            dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
            LinearLayout box = new LinearLayout(this);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setPadding(dp(20), dp(18), dp(20), dp(14));
            box.setBackground(roundRect(cSurface, 18, cBorder, Math.max(1, dp(0.75f))));

            TextView t = new TextView(this);
            t.setText("⬇ ¿Descargar enlace copiado?");
            t.setTextSize(17);
            t.setTypeface(null, Typeface.BOLD);
            t.setTextColor(cText);
            box.addView(t);

            TextView sub = new TextView(this);
            sub.setText(url);
            sub.setTextSize(12);
            sub.setTextColor(cTextMuted);
            sub.setMaxLines(2);
            sub.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
            sub.setPadding(0, dp(6), 0, dp(12));
            box.addView(sub);

            TextView yes = makeMenuRow("⬇  Abrir en Descargar", Color.WHITE, new View.OnClickListener() {
                @Override public void onClick(View v) {
                    dlg.dismiss();
                    openDownloadScreen(url, false);
                }
            });
            yes.setGravity(Gravity.CENTER);
            yes.setBackground(roundRect(cGreen, 12, 0, 0));
            box.addView(yes);

            TextView no = new TextView(this);
            no.setText("Ahora no");
            no.setGravity(Gravity.CENTER);
            no.setTextColor(cTextMuted);
            no.setPadding(dp(10), dp(10), dp(10), dp(4));
            no.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { dlg.dismiss(); }
            });
            box.addView(no);
            showRoundedDialog(dlg, box);
        } catch (Throwable ignored) {}
    }

    @Override
    protected void onStop() {
        uiHandler.removeCallbacks(progressTicker);
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        if (remoteServer != null) {
            remoteServer.stop();
            remoteServer = null;
        }
        if (playerDialog != null && playerDialog.isShowing()) {
            playerDialog.dismiss();
        }
        if (serviceBound && musicService != null) {
            musicService.removeListener(this);
            unbindService(conn);
            serviceBound = false;
        }
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (activeTab == TAB_EXPLORE) {
            if (selectedFolderName != null) {
                selectedFolderName = null;
                renderExploreTab();
                return;
            }
            if (selectedGroupName != null) {
                selectedGroupName = null;
                renderExploreTab();
                return;
            }
            if (selectedPlaylistId >= 0) {
                selectedPlaylistId = -1;
                selectedPlaylistName = null;
                renderExploreTab();
                return;
            }
            if (exploreMode == MODE_STORAGE && currentStorageDir != null) {
                File parent = currentStorageDir.getParentFile();
                if (parent != null && parent.canRead() && !isStorageRootDir(currentStorageDir)) {
                    currentStorageDir = parent;
                } else {
                    currentStorageDir = null;
                }
                renderExploreTab();
                return;
            }
        }
        if (activeTab != TAB_EXPLORE) {
            switchTab(TAB_EXPLORE);
            return;
        }
        super.onBackPressed();
    }

    @Override
    public void onStateChanged() {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                updateMiniPlayer();
                updatePlayerDialogContent();
                if (activeAdapter != null) {
                    activeAdapter.notifyDataSetChanged();
                }
                if (activeTab == TAB_EQ && eqStatusNote != null) {
                    updateEqStatusLabel();
                }
            }
        });
    }

    @Override
    public void onPlaybackMessage(final String msg) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                Toast.makeText(MainActivity.this, msg, Toast.LENGTH_LONG).show();
            }
        });
    }

    // ---- Paleta de colores claro (Google Files) u oscuro ----
    private void applyPalette() {
        boolean dark = prefs.isDarkTheme();
        if (dark) {
            cBg = Color.parseColor("#111418");
            cSurface = Color.parseColor("#1A1F26");
            cSurfaceAlt = Color.parseColor("#242B35");
            cBorder = Color.parseColor("#2D3642");
            cText = Color.parseColor("#F1F3F4");
            cTextMuted = Color.parseColor("#9AA0A6");
            cPrimary = Color.parseColor("#669DF6");
            cPrimarySoft = Color.parseColor("#1C2E4A");
            cGreen = Color.parseColor("#5BB974");
            cGreenSoft = Color.parseColor("#1B3325");
        } else {
            cBg = Color.parseColor("#FFFFFF");
            cSurface = Color.parseColor("#FFFFFF");
            cSurfaceAlt = Color.parseColor("#F1F3F4");
            cBorder = Color.parseColor("#E0E3E7");
            cText = Color.parseColor("#202124");
            cTextMuted = Color.parseColor("#5F6368");
            cPrimary = Color.parseColor("#1A73E8");
            cPrimarySoft = Color.parseColor("#E8F0FE");
            cGreen = Color.parseColor("#188038");
            cGreenSoft = Color.parseColor("#E6F4EA");
        }

        Window w = getWindow();
        if (w != null) {
            w.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
            w.setStatusBarColor(cBg);
            w.setNavigationBarColor(cSurface);
            View decor = w.getDecorView();
            int flags = decor.getSystemUiVisibility();
            if (dark) {
                flags &= ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            } else {
                flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            }
            decor.setSystemUiVisibility(flags);
        }
    }

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private GradientDrawable roundRect(int fillColor, float radiusDp, int strokeColor, int strokePx) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fillColor);
        d.setCornerRadius(dp(radiusDp));
        if (strokePx > 0) d.setStroke(strokePx, strokeColor);
        return d;
    }

    // ---- Construcción de la estructura principal ----
    private void buildShell() {
        rootLayout = new LinearLayout(this);
        rootLayout.setOrientation(LinearLayout.VERTICAL);
        rootLayout.setBackgroundColor(cBg);

        contentFrame = new FrameLayout(this);
        rootLayout.addView(contentFrame, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Barra rápida estilo VLC / Files: aparece al marcar canciones con Reproducir, Compartir, Mover y Papelera
        markedActionBar = new LinearLayout(this);
        markedActionBar.setOrientation(LinearLayout.VERTICAL);
        markedActionBar.setPadding(dp(12), dp(8), dp(12), dp(8));
        markedActionBar.setBackgroundColor(cPrimarySoft);
        markedActionBar.setVisibility(View.GONE);

        LinearLayout mTopRow = new LinearLayout(this);
        mTopRow.setOrientation(LinearLayout.HORIZONTAL);
        mTopRow.setGravity(Gravity.CENTER_VERTICAL);

        markedActionText = new TextView(this);
        markedActionText.setTextColor(cPrimary);
        markedActionText.setTextSize(14);
        markedActionText.setTypeface(null, Typeface.BOLD);
        mTopRow.addView(markedActionText, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        markedPlayBtn = new TextView(this);
        markedPlayBtn.setText("▶ Reproducir marcadas");
        markedPlayBtn.setTextColor(Color.WHITE);
        markedPlayBtn.setTextSize(12);
        markedPlayBtn.setTypeface(null, Typeface.BOLD);
        markedPlayBtn.setPadding(dp(12), dp(7), dp(12), dp(7));
        markedPlayBtn.setBackground(roundRect(cPrimary, 18, 0, 0));
        markedPlayBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                playMarkedQueue(0);
            }
        });
        mTopRow.addView(markedPlayBtn);
        markedActionBar.addView(mTopRow);

        LinearLayout mQuickRow = new LinearLayout(this);
        mQuickRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams mqLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mqLp.topMargin = dp(6);

        TextView qShareBtn = new TextView(this);
        qShareBtn.setText("📤 Compartir");
        qShareBtn.setGravity(Gravity.CENTER);
        qShareBtn.setTextColor(cGreen);
        qShareBtn.setTextSize(12);
        qShareBtn.setTypeface(null, Typeface.BOLD);
        qShareBtn.setPadding(dp(8), dp(7), dp(8), dp(7));
        qShareBtn.setBackground(roundRect(cSurface, 14, cBorder, Math.max(1, dp(0.5f))));
        qShareBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { shareSongs(getMarkedSongs()); }
        });
        mQuickRow.addView(qShareBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView qMoveBtn = new TextView(this);
        qMoveBtn.setText("📁 Mover");
        qMoveBtn.setGravity(Gravity.CENTER);
        qMoveBtn.setTextColor(cPrimary);
        qMoveBtn.setTextSize(12);
        qMoveBtn.setTypeface(null, Typeface.BOLD);
        qMoveBtn.setPadding(dp(8), dp(7), dp(8), dp(7));
        qMoveBtn.setBackground(roundRect(cSurface, 14, cBorder, Math.max(1, dp(0.5f))));
        LinearLayout.LayoutParams qmLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        qmLp.leftMargin = dp(6);
        qMoveBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showMoveDialog(getMarkedSongs()); }
        });
        mQuickRow.addView(qMoveBtn, qmLp);

        TextView qTrashBtn = new TextView(this);
        qTrashBtn.setText("🗑 Papelera");
        qTrashBtn.setGravity(Gravity.CENTER);
        qTrashBtn.setTextColor(Color.parseColor("#D93025"));
        qTrashBtn.setTextSize(12);
        qTrashBtn.setTypeface(null, Typeface.BOLD);
        qTrashBtn.setPadding(dp(8), dp(7), dp(8), dp(7));
        qTrashBtn.setBackground(roundRect(cSurface, 14, cBorder, Math.max(1, dp(0.5f))));
        LinearLayout.LayoutParams qtLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        qtLp.leftMargin = dp(6);
        qTrashBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showDeleteDialog(getMarkedSongs()); }
        });
        mQuickRow.addView(qTrashBtn, qtLp);

        markedActionBar.addView(mQuickRow, mqLp);
        rootLayout.addView(markedActionBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Separador fino
        View sep1 = new View(this);
        sep1.setBackgroundColor(cBorder);
        rootLayout.addView(sep1, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(0.75f))));

        // Mini reproductor destacado con tiempo en vivo y barra arrastrable SIEMPRE visible
        miniPlayer = new LinearLayout(this);
        miniPlayer.setOrientation(LinearLayout.VERTICAL);
        miniPlayer.setBackgroundColor(cGreenSoft);
        miniPlayer.setVisibility(View.GONE);

        miniTopAccent = new View(this);
        miniTopAccent.setBackgroundColor(cGreen);
        miniPlayer.addView(miniTopAccent, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(3)));

        LinearLayout miniTopRow = new LinearLayout(this);
        miniTopRow.setOrientation(LinearLayout.HORIZONTAL);
        miniTopRow.setGravity(Gravity.CENTER_VERTICAL);
        miniTopRow.setPadding(dp(12), dp(8), dp(6), dp(2));
        miniTopRow.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openPlayerDialog();
            }
        });

        miniIconBox = new FrameLayout(this);
        miniIconBox.setBackground(roundRect(cGreen, 10, 0, 0));
        miniLiveBars = new LiveBarsView(this);
        miniLiveBars.setBarColor(Color.WHITE);
        miniIconBox.addView(miniLiveBars, new FrameLayout.LayoutParams(
                dp(26), dp(24), Gravity.CENTER));
        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(40), dp(40));
        iconLp.rightMargin = dp(10);
        miniTopRow.addView(miniIconBox, iconLp);

        LinearLayout miniTexts = new LinearLayout(this);
        miniTexts.setOrientation(LinearLayout.VERTICAL);
        miniTitle = new TextView(this);
        miniTitle.setTextColor(cText);
        miniTitle.setTextSize(14);
        miniTitle.setTypeface(null, Typeface.BOLD);
        miniTitle.setSingleLine(true);
        miniTitle.setEllipsize(TextUtils.TruncateAt.END);
        miniSub = new TextView(this);
        miniSub.setTextColor(cGreen);
        miniSub.setTextSize(11);
        miniSub.setTypeface(null, Typeface.BOLD);
        miniSub.setSingleLine(true);
        miniSub.setEllipsize(TextUtils.TruncateAt.END);
        miniTexts.addView(miniTitle);
        miniTexts.addView(miniSub);
        miniTopRow.addView(miniTexts, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        miniLocateBtn = makeIconTapButton("⌖", 20, cGreen);
        miniLocateBtn.setMinimumWidth(dp(38));
        miniLocateBtn.setContentDescription("Ir a la canción que suena");
        miniLocateBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                scrollToCurrentSong();
            }
        });
        miniTopRow.addView(miniLocateBtn);

        miniPlayBtn = makeIconTapButton("▶", 20, cGreen);
        miniPlayBtn.setMinimumWidth(dp(42));
        miniPlayBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (musicService != null) musicService.togglePlayPause();
            }
        });
        miniTopRow.addView(miniPlayBtn);

        miniNextBtn = makeIconTapButton("⏭", 19, cText);
        miniNextBtn.setMinimumWidth(dp(40));
        miniNextBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (musicService != null) musicService.playNext(false);
            }
        });
        miniTopRow.addView(miniNextBtn);
        miniPlayer.addView(miniTopRow);

        // Fila de tiempo en vivo + barra deslizable con el dedo (siempre visible)
        LinearLayout miniSeekRow = new LinearLayout(this);
        miniSeekRow.setOrientation(LinearLayout.HORIZONTAL);
        miniSeekRow.setGravity(Gravity.CENTER_VERTICAL);
        miniSeekRow.setPadding(dp(12), 0, dp(12), dp(8));

        miniCurTime = new TextView(this);
        miniCurTime.setText("0:00");
        miniCurTime.setTextSize(11);
        miniCurTime.setTypeface(null, Typeface.BOLD);
        miniCurTime.setTextColor(cGreen);
        miniCurTime.setMinWidth(dp(38));
        miniSeekRow.addView(miniCurTime);

        miniSeekBar = new SeekBar(this);
        miniSeekBar.setPadding(dp(10), dp(4), dp(10), dp(4));
        miniSeekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
                miniSeeking = true;
            }
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (fromUser && miniCurTime != null) {
                    miniCurTime.setText(formatMs(progress));
                }
            }
            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                miniSeeking = false;
                if (musicService != null) {
                    musicService.seekTo(seekBar.getProgress());
                    updatePlayerProgress();
                }
            }
        });
        miniSeekRow.addView(miniSeekBar, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        miniTotTime = new TextView(this);
        miniTotTime.setText("0:00");
        miniTotTime.setTextSize(11);
        miniTotTime.setTextColor(cTextMuted);
        miniTotTime.setMinWidth(dp(38));
        miniTotTime.setGravity(Gravity.END);
        miniSeekRow.addView(miniTotTime);

        miniPlayer.addView(miniSeekRow);

        rootLayout.addView(miniPlayer, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Barra inferior de navegación (estilo Google Files)
        View sep2 = new View(this);
        sep2.setBackgroundColor(cBorder);
        rootLayout.addView(sep2, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(0.75f))));

        bottomNav = new LinearLayout(this);
        bottomNav.setOrientation(LinearLayout.HORIZONTAL);
        bottomNav.setBackgroundColor(cSurface);
        bottomNav.setPadding(dp(4), dp(6), dp(4), dp(6));

        String[] labels = {"Explorar", "Marcadas", "Ecualizador"};
        String[] icons = {"📁", "✓", "≡"};
        for (int i = 0; i < 3; i++) {
            final int tabIdx = i;
            TextView tv = new TextView(this);
            tv.setText(icons[i] + "\n" + labels[i]);
            tv.setGravity(Gravity.CENTER);
            tv.setTextSize(12);
            tv.setPadding(dp(4), dp(6), dp(4), dp(6));
            tv.setLineSpacing(dp(2), 1f);
            tv.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    switchTab(tabIdx);
                }
            });
            navButtons[i] = tv;
            bottomNav.addView(tv, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        rootLayout.addView(bottomNav, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        setContentView(rootLayout);
        updateBottomNavStyles();
    }

    private TextView makeIconTapButton(String text, float sizeSp, int color) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(sizeSp);
        tv.setTextColor(color);
        tv.setGravity(Gravity.CENTER);
        tv.setMinimumWidth(dp(44));
        tv.setMinimumHeight(dp(44));
        tv.setPadding(dp(6), dp(4), dp(6), dp(4));
        return tv;
    }

    private void updateBottomNavStyles() {
        String[] icons = {"📁", "✓", "🎚"};
        String[] names = {
                "Explorar",
                markedIds.isEmpty() ? "Marcadas" : "Marcadas (" + markedIds.size() + ")",
                "Ecualizador"
        };
        for (int i = 0; i < 3; i++) {
            boolean active = (i == activeTab);
            navButtons[i].setText(icons[i] + "\n" + names[i]);
            navButtons[i].setTextColor(active ? cPrimary : cTextMuted);
            navButtons[i].setTypeface(null, active ? Typeface.BOLD : Typeface.NORMAL);
            navButtons[i].setBackground(active ? roundRect(cPrimarySoft, 14, 0, 0) : null);
        }
    }

    private void switchTab(int tab) {
        activeTab = tab;
        updateBottomNavStyles();
        refreshCurrentView();
    }

    private void refreshCurrentView() {
        updateMarkedActionBar();
        if (activeTab == TAB_EXPLORE) {
            renderExploreTab();
        } else if (activeTab == TAB_MARKED) {
            renderMarkedTab();
        } else {
            renderEqualizerTab();
        }
    }

    // ---- Permisos de lectura local (Android 8–12 Infinix Hot 20 y Android 13+) ----
    private boolean hasAudioPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return checkSelfPermission(Manifest.permission.READ_MEDIA_AUDIO) == PackageManager.PERMISSION_GRANTED;
        }
        return checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
    }

    private void checkPermissionsAndLoad() {
        if (hasAudioPermission()) {
            loadSongsFromDevice();
        } else {
            showPermissionScreen();
            requestAudioPermission();
        }
    }

    private void requestAudioPermission() {
        List<String> req = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            req.add(Manifest.permission.READ_MEDIA_AUDIO);
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                req.add(Manifest.permission.POST_NOTIFICATIONS);
            }
        } else {
            req.add(Manifest.permission.READ_EXTERNAL_STORAGE);
        }
        requestPermissions(req.toArray(new String[0]), REQ_STORAGE);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_STORAGE) {
            if (hasAudioPermission()) {
                loadSongsFromDevice();
            } else {
                showPermissionScreen();
            }
        }
    }

    private void showPermissionScreen() {
        contentFrame.removeAllViews();
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setPadding(dp(28), dp(28), dp(28), dp(28));

        TextView icon = new TextView(this);
        icon.setText("📁");
        icon.setTextSize(48);
        icon.setGravity(Gravity.CENTER);
        box.addView(icon);

        TextView title = new TextView(this);
        title.setText("Only The Best Music");
        title.setTextSize(22);
        title.setTypeface(null, Typeface.BOLD);
        title.setTextColor(cText);
        title.setGravity(Gravity.CENTER);
        title.setPadding(0, dp(12), 0, dp(8));
        box.addView(title);

        TextView msg = new TextView(this);
        msg.setText("Para mostrarte las mismas canciones que tienes guardadas en Files, necesitamos tu permiso para leer el audio del teléfono.\n\nEsta app no tiene internet ni anuncios: todo queda en tu teléfono.");
        msg.setTextSize(15);
        msg.setTextColor(cTextMuted);
        msg.setGravity(Gravity.CENTER);
        msg.setLineSpacing(dp(3), 1f);
        box.addView(msg);

        Button allowBtn = new Button(this);
        allowBtn.setText("Permitir acceso a mi música");
        allowBtn.setAllCaps(false);
        allowBtn.setTextColor(Color.WHITE);
        allowBtn.setTextSize(15);
        allowBtn.setTypeface(null, Typeface.BOLD);
        allowBtn.setBackground(roundRect(cPrimary, 24, 0, 0));
        allowBtn.setPadding(dp(24), dp(12), dp(24), dp(12));
        LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        btnLp.topMargin = dp(22);
        allowBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                requestAudioPermission();
            }
        });
        box.addView(allowBtn, btnLp);

        TextView settingsLink = new TextView(this);
        settingsLink.setText("Si no abre el permiso, tócalo aquí (Ajustes)");
        settingsLink.setTextSize(13);
        settingsLink.setTextColor(cPrimary);
        settingsLink.setPadding(dp(12), dp(16), dp(12), dp(12));
        settingsLink.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
                i.setData(Uri.fromParts("package", getPackageName(), null));
                startActivity(i);
            }
        });
        box.addView(settingsLink);

        contentFrame.addView(box);
    }

    private boolean bootRetryScheduled = false;

    private void loadSongsFromDevice() {
        try {
            BackupManager.maybeRunDailyAutoBackup(this, prefs, db);
        } catch (Throwable t) {
            CrashGuard.recordHandledError(this, "Backup", t);
        }
        initialScanInProgress = true;
        // Mostrar de inmediato la caché de SQLite si aún no tenemos canciones en memoria
        if (rawDeviceSongs.isEmpty() && db != null) {
            try {
                List<Song> cached = db.loadCachedSongs();
                if (cached != null && !cached.isEmpty()) {
                    rawDeviceSongs = cached;
                    rebuildVisibleSongs();
                } else {
                    refreshCurrentView();
                }
            } catch (Throwable ignored) {}
        }
        new Thread(new Runnable() {
            @Override
            public void run() {
                List<Song> tmp;
                try {
                    tmp = MusicScanner.scanAllSongs(MainActivity.this, prefs != null ? prefs.getSortMode() : Prefs.SORT_NAME);
                } catch (Throwable t) {
                    CrashGuard.recordHandledError(MainActivity.this, "ScanThread", t);
                    tmp = new ArrayList<>();
                }
                // Si el escaneo devolvió vacío pero hay canciones guardadas en SQLite, no vaciar la pantalla
                if (tmp.isEmpty() && db != null) {
                    try {
                        List<Song> cached = db.loadCachedSongs();
                        if (cached != null && !cached.isEmpty()) {
                            tmp = cached;
                            AppLog.log(MainActivity.this, "ScanFallback", "MediaStore vacío; mostrando " + cached.size() + " de caché SQLite");
                        }
                    } catch (Throwable ignored) {}
                }
                int vCount = -1;
                try {
                    boolean canReadVideo = Build.VERSION.SDK_INT < 33
                            || checkSelfPermission("android.permission.READ_MEDIA_VIDEO") == PackageManager.PERMISSION_GRANTED;
                    if (canReadVideo) {
                        vCount = VideoItem.scanAll(MainActivity.this).size();
                    }
                } catch (Throwable ignored) {}
                final List<Song> scanned = tmp;
                final int scannedVideoCount = vCount;

                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        initialScanInProgress = false;
                        if (isFinishing() || isDestroyed()) return;
                        try {
                            if (scannedVideoCount >= 0) cachedVideoCount = scannedVideoCount;
                            rawDeviceSongs = scanned;
                            Set<Long> deviceIds = new HashSet<>();
                            for (Song s : scanned) deviceIds.add(s.id);

                            // Conserva solo IDs ocultos que siguen existiendo en el teléfono
                            List<Long> validHidden = new ArrayList<>();
                            for (Long id : hiddenIds) {
                                if (deviceIds.contains(id)) validHidden.add(id);
                            }
                            if (validHidden.size() != hiddenIds.size()) {
                                hiddenIds = validHidden;
                                if (prefs != null) prefs.saveHiddenIds(hiddenIds);
                            }

                            rebuildVisibleSongs();

                            // Capa 2 (v5.1): enriquecer en segundo plano con ID3v2 en streaming SIN bloquear la lista
                            if (!scanned.isEmpty() && !id3EnrichRunning) {
                                id3EnrichRunning = true;
                                final List<Song> id3Snap = new ArrayList<>(scanned);
                                new Thread(new Runnable() {
                                    @Override public void run() {
                                        int updated = 0;
                                        try {
                                            updated = MusicScanner.enrichSongsFromId3Tags(MainActivity.this, id3Snap);
                                        } catch (Throwable ignored) {
                                        } finally {
                                            id3EnrichRunning = false;
                                        }
                                        if (updated > 0) {
                                            final int u = updated;
                                            runOnUiThread(new Runnable() {
                                                @Override public void run() {
                                                    if (isFinishing() || isDestroyed()) return;
                                                    try {
                                                        AppLog.log(MainActivity.this, "ID3", "Etiquetas limpias recuperadas: " + u);
                                                        rebuildVisibleSongs();
                                                    } catch (Throwable ignored) {}
                                                }
                                            });
                                        }
                                    }
                                }).start();
                            }

                            // Si el teléfono acaba de reiniciar y MediaStore aún no termina de indexar, reintenta 1 vez
                            if (scanned.isEmpty() && !bootRetryScheduled) {
                                bootRetryScheduled = true;
                                uiHandler.postDelayed(new Runnable() {
                                    @Override public void run() {
                                        if (!isFinishing() && !isDestroyed() && rawDeviceSongs.isEmpty()) {
                                            loadSongsFromDevice();
                                        }
                                    }
                                }, 2500);
                            }
                        } catch (Throwable t) {
                            CrashGuard.recordHandledError(MainActivity.this, "ScanUI", t);
                        }
                    }
                });
            }
        }).start();
    }

    private void rebuildVisibleSongs() {
        List<Song> visible = new ArrayList<>();
        Map<Long, Song> byId = new HashMap<>();
        for (Song s : rawDeviceSongs) {
            if (!hiddenIds.contains(Long.valueOf(s.id))) {
                visible.add(s);
                byId.put(s.id, s);
            }
        }
        allSongs = visible;
        songById = byId;
        folders = MusicScanner.groupByFolder(visible);
        albums = MusicScanner.groupByAlbum(visible);
        artists = MusicScanner.groupByArtist(visible);
        genres = MusicScanner.groupByGenre(visible);
        playlists = db.loadPlaylists();

        // Conserva solo marcas de canciones visibles
        List<Long> validMarked = new ArrayList<>();
        for (Long id : markedIds) {
            if (songById.containsKey(id)) validMarked.add(id);
        }
        if (validMarked.size() != markedIds.size()) {
            markedIds = validMarked;
            prefs.saveMarkedIds(markedIds);
        }

        tryRestoreSessionIfReady();
        updateBottomNavStyles();
        refreshCurrentView();
        updateMiniPlayer();
        maybePromptRestoreFromExternalBackup();
    }

    // ---- Lógica de marcar canciones (como VLC / Windows Media Player) ----
    private boolean isMarked(long songId) {
        return markedIds.contains(songId);
    }

    private void toggleMark(long songId) {
        Long idObj = Long.valueOf(songId);
        if (markedIds.contains(idObj)) {
            markedIds.remove(idObj);
        } else {
            markedIds.add(idObj);
        }
        prefs.saveMarkedIds(markedIds);
        BackupManager.scheduleExternalBackup(this, prefs, db, songById);
        updateBottomNavStyles();
        updateMarkedActionBar();
        if (exploreChipMarked != null) {
            exploreChipMarked.setText("Marcadas (" + markedIds.size() + ")");
        }
        if (musicService != null && prefs.isOnlyMarked()) {
            musicService.syncQueueWithoutInterrupt(getMarkedSongs());
        }
        if (activeAdapter != null) activeAdapter.notifyDataSetChanged();
    }

    private List<Song> getMarkedSongs() {
        List<Song> res = new ArrayList<>();
        for (Long id : markedIds) {
            Song s = songById.get(id);
            if (s != null) res.add(s);
        }
        return res;
    }

    private List<Song> buildEffectiveQueue() {
        if (prefs.isOnlyMarked() && !markedIds.isEmpty()) {
            return getMarkedSongs();
        }
        return new ArrayList<>(allSongs);
    }

    private void playMarkedQueue(int startIdx) {
        List<Song> queue = getMarkedSongs();
        if (queue.isEmpty()) {
            Toast.makeText(this, "Primero marca al menos una canción ✓", Toast.LENGTH_SHORT).show();
            return;
        }
        prefs.setOnlyMarked(true);
        if (musicService != null) {
            musicService.playQueue(queue, startIdx);
        }
    }

    private void updateMarkedActionBar() {
        if (markedActionBar == null) return;
        int count = markedIds.size();
        if (activeTab == TAB_EXPLORE && count > 0) {
            markedActionBar.setVisibility(View.VISIBLE);
            markedActionText.setText(count + (count == 1 ? " canción marcada" : " canciones marcadas"));
        } else {
            markedActionBar.setVisibility(View.GONE);
        }
    }

    // ---- PANTALLA 1: EXPLORAR (clon rápido y limpio de Google Files) ----
    private void renderExploreTab() {
        if (!hasAudioPermission()) {
            showPermissionScreen();
            return;
        }

        // v4.1: Guardar posición exacta antes de reconstruir la lista (evita saltar al inicio)
        if (activeListView != null && exploreMode != MODE_VIDEOS && exploreMode != MODE_NETWORK) {
            savedSongFirstPos = activeListView.getFirstVisiblePosition();
            View firstChild = activeListView.getChildAt(0);
            savedSongTopOffset = (firstChild != null) ? firstChild.getTop() : 0;
        }
        if (activeVideoScrollView != null && exploreMode == MODE_VIDEOS) {
            savedVideoScrollY = activeVideoScrollView.getScrollY();
        }

        contentFrame.removeAllViews();
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackgroundColor(cBg);
        // v4.2: Evitar que el buscador superior robe el foco y devuelva la lista al principio
        page.setFocusable(true);
        page.setFocusableInTouchMode(true);
        page.setDescendantFocusability(ViewGroup.FOCUS_BEFORE_DESCENDANTS);

        // Encabezado + Barra de búsqueda estilo Google Files
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(dp(12), dp(10), dp(12), dp(8));

        LinearLayout searchPill = new LinearLayout(this);
        searchPill.setOrientation(LinearLayout.HORIZONTAL);
        searchPill.setGravity(Gravity.CENTER_VERTICAL);
        searchPill.setBackground(roundRect(cSurfaceAlt, 24, 0, 0));
        searchPill.setPadding(dp(14), dp(2), dp(6), dp(2));

        TextView sIcon = new TextView(this);
        sIcon.setText("🔍");
        sIcon.setTextSize(15);
        sIcon.setPadding(0, 0, dp(8), 0);
        searchPill.addView(sIcon);

        searchInput = new EditText(this);
        searchInput.setHint("Buscar canción, artista o frase de letra…");
        searchInput.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        searchInput.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        searchInput.setText(searchQuery);
        searchInput.setSelection(searchQuery.length());
        searchInput.setSingleLine(true);
        searchInput.setBackground(null);
        searchInput.setTextSize(14);
        searchInput.setTextColor(cText);
        searchInput.setHintTextColor(cTextMuted);
        searchInput.setPadding(0, dp(10), 0, dp(10));
        searchPill.addView(searchInput, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final TextView clearBtn = new TextView(this);
        clearBtn.setText("✕");
        clearBtn.setTextSize(14);
        clearBtn.setTextColor(cTextMuted);
        clearBtn.setPadding(dp(10), dp(8), dp(10), dp(8));
        clearBtn.setVisibility(searchQuery.isEmpty() ? View.GONE : View.VISIBLE);
        clearBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                searchInput.setText("");
            }
        });
        searchPill.addView(clearBtn);

        topBar.addView(searchPill, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        // Botón rápido para cambiar Claro/Oscuro
        TextView themeBtn = makeIconTapButton(prefs.isDarkTheme() ? "☀" : "☾", 19, cText);
        themeBtn.setContentDescription("Cambiar tema");
        themeBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                prefs.setDarkTheme(!prefs.isDarkTheme());
                applyPalette();
                buildShell();
                refreshCurrentView();
                updateMiniPlayer();
            }
        });
        topBar.addView(themeBtn);

        TextView infoBtn = makeIconTapButton("ℹ", 19, cPrimary);
        infoBtn.setContentDescription("Información técnica y de la app");
        infoBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showAppInfoDialog();
            }
        });
        topBar.addView(infoBtn);

        // Botón para actualizar lista desde Files
        TextView refreshBtn = makeIconTapButton("↻", 20, cText);
        refreshBtn.setContentDescription("Actualizar canciones");
        refreshBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                loadSongsFromDevice();
                Toast.makeText(MainActivity.this, "Actualizando canciones…", Toast.LENGTH_SHORT).show();
            }
        });
        topBar.addView(refreshBtn);

        page.addView(topBar);

        // Tarjetas de resumen estilo Google Files (Categorías rápidas)
        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        titleRow.setPadding(dp(16), dp(4), dp(12), dp(6));

        LinearLayout titleWrap = new LinearLayout(this);
        titleWrap.setOrientation(LinearLayout.HORIZONTAL);
        titleWrap.setGravity(Gravity.CENTER_VERTICAL);

        TextView appTitle = new TextView(this);
        appTitle.setText("Only The Best Music");
        appTitle.setTextSize(17);
        appTitle.setTypeface(null, Typeface.BOLD);
        appTitle.setTextColor(cText);
        titleWrap.addView(appTitle);

        TextView verBadge = new TextView(this);
        verBadge.setText("v5.3");
        verBadge.setTextSize(10);
        verBadge.setTypeface(null, Typeface.BOLD);
        verBadge.setTextColor(cGreen);
        verBadge.setPadding(dp(7), dp(2), dp(7), dp(2));
        verBadge.setBackground(roundRect(cGreenSoft, 10, 0, 0));
        LinearLayout.LayoutParams vbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        vbLp.leftMargin = dp(7);
        titleWrap.addView(verBadge, vbLp);

        titleRow.addView(titleWrap, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView sortBtn = new TextView(this);
        int sm = prefs.getSortMode();
        sortBtn.setText(sm == Prefs.SORT_ARTIST_TITLE ? "⇅ Intérprete"
                : sm == Prefs.SORT_RECENT ? "⇅ Descarga" : "⇅ Título A–Z");
        sortBtn.setTextSize(12);
        sortBtn.setTypeface(null, Typeface.BOLD);
        sortBtn.setTextColor(cPrimary);
        sortBtn.setPadding(dp(10), dp(6), dp(10), dp(6));
        sortBtn.setBackground(roundRect(cPrimarySoft, 14, 0, 0));
        sortBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                int cur = prefs.getSortMode();
                int next = cur == Prefs.SORT_NAME ? Prefs.SORT_ARTIST_TITLE
                        : cur == Prefs.SORT_ARTIST_TITLE ? Prefs.SORT_RECENT
                        : Prefs.SORT_NAME;
                prefs.setSortMode(next);
                String label = next == Prefs.SORT_ARTIST_TITLE ? "Ordenado por Intérprete y Título"
                        : next == Prefs.SORT_RECENT ? "Ordenado por Fecha de descarga"
                        : "Ordenado por Título A–Z";
                Toast.makeText(MainActivity.this, label, Toast.LENGTH_SHORT).show();
                loadSongsFromDevice();
            }
        });
        titleRow.addView(sortBtn);
        page.addView(titleRow);

        // v4.9: Una sola fila limpia en el orden exacto pedido:
        // Audio (N) · Videos (N) · Carpetas (N) · Herramientas
        LinearLayout modeRow = new LinearLayout(this);
        modeRow.setOrientation(LinearLayout.HORIZONTAL);
        modeRow.setGravity(Gravity.CENTER_VERTICAL);
        modeRow.setPadding(dp(16), dp(2), dp(16), dp(10));

        addExploreModeChip(modeRow, "Audio (" + allSongs.size() + ")", MODE_AUDIO, false);

        String videosLabel = cachedVideoCount >= 0 ? "Videos (" + cachedVideoCount + ")" : "Videos";
        exploreChipVideos = makeFilterChip(videosLabel, exploreMode == MODE_VIDEOS);
        LinearLayout.LayoutParams vidLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        vidLp.leftMargin = dp(8);
        exploreChipVideos.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                exploreMode = MODE_VIDEOS;
                selectedFolderName = null;
                selectedGroupName = null;
                selectedPlaylistId = -1;
                selectedPlaylistName = null;
                renderExploreTab();
            }
        });
        modeRow.addView(exploreChipVideos, vidLp);

        addExploreModeChip(modeRow, "Carpetas (" + folders.size() + ")", MODE_FOLDERS, true);

        boolean inToolsSubView = (exploreMode == MODE_ALBUMS || exploreMode == MODE_ARTISTS
                || exploreMode == MODE_GENRES || exploreMode == MODE_STORAGE
                || exploreMode == MODE_PLAYLISTS || exploreMode == MODE_HISTORY
                || exploreMode == MODE_NETWORK);
        TextView toolsChip = makeFilterChip("Herramientas", inToolsSubView);
        LinearLayout.LayoutParams tlLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlLp.leftMargin = dp(8);
        toolsChip.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showToolsHubDialog(); }
        });
        modeRow.addView(toolsChip, tlLp);

        exploreChipMarked = null;

        HorizontalScrollView chipScroll = new HorizontalScrollView(this);
        chipScroll.setHorizontalScrollBarEnabled(false);
        chipScroll.addView(modeRow);
        page.addView(chipScroll);

        // Si el usuario abrió una vista secundaria desde Herramientas, mostrar un regreso claro
        if (inToolsSubView) {
            String subName = exploreMode == MODE_ALBUMS ? "Álbumes"
                    : exploreMode == MODE_ARTISTS ? "Artistas"
                    : exploreMode == MODE_GENRES ? "Géneros"
                    : exploreMode == MODE_STORAGE ? "SD / USB"
                    : exploreMode == MODE_PLAYLISTS ? "Listas"
                    : exploreMode == MODE_HISTORY ? "Historial"
                    : "Red / Radio";
            LinearLayout subNav = new LinearLayout(this);
            subNav.setOrientation(LinearLayout.HORIZONTAL);
            subNav.setGravity(Gravity.CENTER_VERTICAL);
            subNav.setPadding(dp(16), 0, dp(16), dp(8));

            TextView backToAudio = makeSmallPill("← Volver a Audio", cSurfaceAlt, cPrimary);
            backToAudio.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    exploreMode = MODE_AUDIO;
                    selectedFolderName = null;
                    selectedGroupName = null;
                    selectedPlaylistId = -1;
                    selectedPlaylistName = null;
                    renderExploreTab();
                }
            });
            subNav.addView(backToAudio);

            TextView subLabel = new TextView(this);
            subLabel.setText("  ·  " + subName);
            subLabel.setTextSize(13);
            subLabel.setTypeface(null, Typeface.BOLD);
            subLabel.setTextColor(cTextMuted);
            subNav.addView(subLabel);
            page.addView(subNav);
        }

        // Barra superior para modos especiales (Listas / Historial / SD-USB / Subvistas)
        final List<Song> currentSongList = getDisplayedExploreSongs();
        if (exploreMode == MODE_PLAYLISTS && selectedPlaylistId < 0) {
            LinearLayout plBar = new LinearLayout(this);
            plBar.setOrientation(LinearLayout.HORIZONTAL);
            plBar.setPadding(dp(16), dp(2), dp(16), dp(8));

            TextView newPlBtn = makeFilterChip("＋ Nueva lista", true);
            newPlBtn.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { showCreatePlaylistDialog(null); }
            });
            plBar.addView(newPlBtn);

            TextView importBtn = makeFilterChip("⭳ Importar M3U / PLS", false);
            LinearLayout.LayoutParams imLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            imLp.leftMargin = dp(8);
            importBtn.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { launchImportPlaylistPicker(); }
            });
            plBar.addView(importBtn, imLp);
            page.addView(plBar);
        } else if (exploreMode == MODE_HISTORY) {
            LinearLayout hBar = new LinearLayout(this);
            hBar.setOrientation(LinearLayout.HORIZONTAL);
            hBar.setGravity(Gravity.CENTER_VERTICAL);
            hBar.setPadding(dp(16), dp(4), dp(12), dp(6));
            hBar.setBackgroundColor(cSurfaceAlt);

            TextView hTitle = new TextView(this);
            hTitle.setText("Historial reciente (" + currentSongList.size() + ")");
            hTitle.setTextSize(14);
            hTitle.setTypeface(null, Typeface.BOLD);
            hTitle.setTextColor(cText);
            hBar.addView(hTitle, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            if (!currentSongList.isEmpty()) {
                TextView clearH = new TextView(this);
                clearH.setText("Limpiar");
                clearH.setTextSize(12);
                clearH.setTypeface(null, Typeface.BOLD);
                clearH.setTextColor(cPrimary);
                clearH.setPadding(dp(10), dp(6), dp(10), dp(6));
                clearH.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        db.clearHistory();
                        renderExploreTab();
                        Toast.makeText(MainActivity.this, "Historial limpiado", Toast.LENGTH_SHORT).show();
                    }
                });
                hBar.addView(clearH);
            }
            page.addView(hBar);
        } else if (selectedPlaylistId >= 0) {
            LinearLayout plHeader = new LinearLayout(this);
            plHeader.setOrientation(LinearLayout.HORIZONTAL);
            plHeader.setGravity(Gravity.CENTER_VERTICAL);
            plHeader.setPadding(dp(12), dp(6), dp(8), dp(6));
            plHeader.setBackgroundColor(cSurfaceAlt);

            TextView backBtn = new TextView(this);
            backBtn.setText("← " + selectedPlaylistName + " (" + currentSongList.size() + ")");
            backBtn.setTextSize(14);
            backBtn.setTypeface(null, Typeface.BOLD);
            backBtn.setTextColor(cText);
            backBtn.setSingleLine(true);
            backBtn.setEllipsize(TextUtils.TruncateAt.END);
            backBtn.setPadding(dp(4), dp(6), dp(8), dp(6));
            backBtn.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    selectedPlaylistId = -1;
                    selectedPlaylistName = null;
                    renderExploreTab();
                }
            });
            plHeader.addView(backBtn, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView optsBtn = makeIconTapButton("⋮", 20, cPrimary);
            optsBtn.setTypeface(null, Typeface.BOLD);
            optsBtn.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    showPlaylistOptionsDialog(selectedPlaylistId, selectedPlaylistName, currentSongList);
                }
            });
            plHeader.addView(optsBtn);
            page.addView(plHeader);
        } else if (selectedFolderName != null || selectedGroupName != null) {
            String activeLabel = selectedFolderName != null ? selectedFolderName : selectedGroupName;
            LinearLayout folderHeader = new LinearLayout(this);
            folderHeader.setOrientation(LinearLayout.HORIZONTAL);
            folderHeader.setGravity(Gravity.CENTER_VERTICAL);
            folderHeader.setPadding(dp(12), dp(6), dp(12), dp(6));
            folderHeader.setBackgroundColor(cSurfaceAlt);

            TextView backBtn = new TextView(this);
            backBtn.setText("← " + activeLabel + " (" + currentSongList.size() + ")");
            backBtn.setTextSize(14);
            backBtn.setTypeface(null, Typeface.BOLD);
            backBtn.setTextColor(cText);
            backBtn.setSingleLine(true);
            backBtn.setEllipsize(TextUtils.TruncateAt.END);
            backBtn.setPadding(dp(4), dp(6), dp(8), dp(6));
            backBtn.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    selectedFolderName = null;
                    selectedGroupName = null;
                    renderExploreTab();
                }
            });
            folderHeader.addView(backBtn, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView markFolderBtn = new TextView(this);
            boolean allInFolderMarked = !currentSongList.isEmpty() && areAllMarked(currentSongList);
            markFolderBtn.setText(allInFolderMarked ? "Desmarcar" : "Marcar todas");
            markFolderBtn.setTextSize(12);
            markFolderBtn.setTypeface(null, Typeface.BOLD);
            markFolderBtn.setTextColor(cPrimary);
            markFolderBtn.setPadding(dp(10), dp(6), dp(10), dp(6));
            markFolderBtn.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (areAllMarked(currentSongList)) {
                        for (Song s : currentSongList) markedIds.remove(Long.valueOf(s.id));
                    } else {
                        for (Song s : currentSongList) {
                            Long idObj = Long.valueOf(s.id);
                            if (!markedIds.contains(idObj)) markedIds.add(idObj);
                        }
                    }
                    prefs.saveMarkedIds(markedIds);
                    updateBottomNavStyles();
                    updateMarkedActionBar();
                    if (musicService != null && prefs.isOnlyMarked()) {
                        musicService.syncQueueWithoutInterrupt(getMarkedSongs());
                    }
                    renderExploreTab();
                }
            });
            folderHeader.addView(markFolderBtn);
            page.addView(folderHeader);
        } else if (exploreMode == MODE_STORAGE && currentStorageDir != null) {
            LinearLayout stHeader = new LinearLayout(this);
            stHeader.setOrientation(LinearLayout.HORIZONTAL);
            stHeader.setGravity(Gravity.CENTER_VERTICAL);
            stHeader.setPadding(dp(12), dp(6), dp(12), dp(6));
            stHeader.setBackgroundColor(cSurfaceAlt);

            TextView backBtn = new TextView(this);
            backBtn.setText("← " + currentStorageDir.getName());
            backBtn.setTextSize(14);
            backBtn.setTypeface(null, Typeface.BOLD);
            backBtn.setTextColor(cText);
            backBtn.setSingleLine(true);
            backBtn.setEllipsize(TextUtils.TruncateAt.END);
            backBtn.setPadding(dp(4), dp(6), dp(8), dp(6));
            backBtn.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    File parent = currentStorageDir.getParentFile();
                    if (parent != null && parent.canRead() && !isStorageRootDir(currentStorageDir)) {
                        currentStorageDir = parent;
                    } else {
                        currentStorageDir = null;
                    }
                    renderExploreTab();
                }
            });
            stHeader.addView(backBtn, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            page.addView(stHeader);
        }

        // ListView rápida (sin fastScroll para no interceptar toques en la casilla ✓)
        activeListView = new ListView(this);
        activeListView.setDivider(null);
        activeListView.setDividerHeight(0);
        activeListView.setFastScrollEnabled(false);
        activeListView.setPadding(0, dp(4), 0, dp(8));
        activeListView.setClipToPadding(false);

        emptyTextView = new TextView(this);
        emptyTextView.setTextColor(cTextMuted);
        emptyTextView.setTextSize(14);
        emptyTextView.setGravity(Gravity.CENTER);
        emptyTextView.setPadding(dp(24), dp(48), dp(24), dp(24));

        boolean searching = !searchQuery.trim().isEmpty();
        if (searching) {
            activeAdapter = new SongAdapter(currentSongList, false);
            activeListView.setAdapter(activeAdapter);
            emptyTextView.setText("No hay resultados para «" + searchQuery + "».");
            emptyTextView.setVisibility(currentSongList.isEmpty() ? View.VISIBLE : View.GONE);
        } else if (exploreMode == MODE_FOLDERS && selectedFolderName == null) {
            activeAdapter = new FolderAdapter(folders, MODE_FOLDERS);
            activeListView.setAdapter(activeAdapter);
            emptyTextView.setText("No se encontraron carpetas de audio.");
            emptyTextView.setVisibility(folders.isEmpty() ? View.VISIBLE : View.GONE);
        } else if (exploreMode == MODE_ALBUMS && selectedGroupName == null) {
            activeAdapter = new FolderAdapter(albums, MODE_ALBUMS);
            activeListView.setAdapter(activeAdapter);
            emptyTextView.setText("No se encontraron álbumes.");
            emptyTextView.setVisibility(albums.isEmpty() ? View.VISIBLE : View.GONE);
        } else if (exploreMode == MODE_ARTISTS && selectedGroupName == null) {
            activeAdapter = new FolderAdapter(artists, MODE_ARTISTS);
            activeListView.setAdapter(activeAdapter);
            emptyTextView.setText("No se encontraron artistas.");
            emptyTextView.setVisibility(artists.isEmpty() ? View.VISIBLE : View.GONE);
        } else if (exploreMode == MODE_GENRES && selectedGroupName == null) {
            activeAdapter = new FolderAdapter(genres, MODE_GENRES);
            activeListView.setAdapter(activeAdapter);
            emptyTextView.setText("No se encontraron géneros.");
            emptyTextView.setVisibility(genres.isEmpty() ? View.VISIBLE : View.GONE);
        } else if (exploreMode == MODE_STORAGE) {
            StorageAdapter stAdapter = new StorageAdapter(currentStorageDir);
            activeAdapter = stAdapter;
            activeListView.setAdapter(stAdapter);
            emptyTextView.setText("Esta carpeta no tiene subcarpetas ni archivos de audio.");
            emptyTextView.setVisibility(stAdapter.getCount() == 0 ? View.VISIBLE : View.GONE);
        } else if (exploreMode == MODE_PLAYLISTS && selectedPlaylistId < 0) {
            playlists = db.loadPlaylists();
            PlaylistAdapter plAdapter = new PlaylistAdapter(playlists);
            activeAdapter = plAdapter;
            activeListView.setAdapter(plAdapter);
            emptyTextView.setText("Aún no tienes listas guardadas.\nToca «＋ Nueva lista» o «⭳ Importar M3U / PLS».");
            emptyTextView.setVisibility(playlists.isEmpty() ? View.VISIBLE : View.GONE);
        } else if (exploreMode == MODE_NETWORK) {
            page.addView(buildNetworkPanel(), new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
            contentFrame.addView(page);
            return;
        } else if (exploreMode == MODE_VIDEOS) {
            page.addView(buildVideosPanel(), new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
            contentFrame.addView(page);
            return;
        } else {
            activeAdapter = new SongAdapter(currentSongList, false);
            activeListView.setAdapter(activeAdapter);
            if (exploreMode == MODE_HISTORY) {
                emptyTextView.setText("Aún no has reproducido canciones.\nAquí aparecerá tu historial automáticamente.");
            } else if (selectedPlaylistId >= 0) {
                emptyTextView.setText("Esta lista está vacía.\nUsa el menú ⋮ en cualquier canción para añadirla aquí.");
            } else {
                emptyTextView.setText(allSongs.isEmpty()
                        ? (initialScanInProgress
                            ? "Escaneando tu música…\nUn momento por favor."
                            : "No se encontraron canciones guardadas en el teléfono.")
                        : "No hay resultados para «" + searchQuery + "».");
            }
            emptyTextView.setVisibility(currentSongList.isEmpty() ? View.VISIBLE : View.GONE);
        }

        page.addView(emptyTextView);
        if (!searching && !initialScanInProgress && allSongs.isEmpty()
                && (exploreMode == MODE_AUDIO || exploreMode == MODE_FOLDERS
                || exploreMode == MODE_ALBUMS || exploreMode == MODE_ARTISTS || exploreMode == MODE_GENRES)) {
            LinearLayout emptyActions = new LinearLayout(this);
            emptyActions.setOrientation(LinearLayout.HORIZONTAL);
            emptyActions.setGravity(Gravity.CENTER);
            emptyActions.setPadding(dp(16), 0, dp(16), dp(12));
            TextView retryBtn = makeFilterChip("🔄 Reintentar escaneo", true);
            retryBtn.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    bootRetryScheduled = false;
                    loadSongsFromDevice();
                }
            });
            emptyActions.addView(retryBtn);
            TextView diagBtn = makeFilterChip("📋 Ver diagnóstico", false);
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            dlp.leftMargin = dp(8);
            diagBtn.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { showErrorLogDialog(); }
            });
            emptyActions.addView(diagBtn, dlp);
            page.addView(emptyActions);
        }
        page.addView(activeListView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // v4.2: Posicionar cursor exactamente en la canción siguiente (múltiples pasadas post-teclado/layout)
        if (pendingScrollSongId >= 0 && currentSongList != null && !currentSongList.isEmpty()) {
            int targetIdx = -1;
            for (int i = 0; i < currentSongList.size(); i++) {
                if (currentSongList.get(i).id == pendingScrollSongId) {
                    targetIdx = i;
                    break;
                }
            }
            if (targetIdx >= 0) {
                final int desiredOffset = (pendingScrollSongOffsetPx >= 0)
                        ? pendingScrollSongOffsetPx
                        : dp(64);
                flashSongId = pendingScrollSongId;
                scheduleScrollListToPosition(activeListView, targetIdx, desiredOffset);
                uiHandler.postDelayed(new Runnable() {
                    @Override public void run() {
                        flashSongId = -1L;
                        if (activeAdapter != null) activeAdapter.notifyDataSetChanged();
                    }
                }, 3200);
            }
            pendingScrollSongId = -1L;
            pendingScrollSongOffsetPx = -1;
        } else if (savedSongFirstPos > 0 || savedSongTopOffset != 0) {
            scheduleScrollListToPosition(activeListView, savedSongFirstPos, savedSongTopOffset);
        }

        // v4.5: Búsqueda ultrarrápida y fluida (debounce 160 ms en hilo secundario, sin trabar el teclado)
        final ListView boundListView = activeListView;
        final TextView boundEmptyView = emptyTextView;
        searchInput.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override public boolean onEditorAction(TextView v, int actionId, android.view.KeyEvent event) {
                if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH) {
                    if (pendingSearchRunnable != null) uiHandler.removeCallbacks(pendingSearchRunnable);
                    final int gen = ++searchGeneration;
                    final String qSnap = searchQuery;
                    runAsyncExploreSearch(gen, qSnap, boundListView, boundEmptyView);
                    hideKeyboard(v);
                    return true;
                }
                return false;
            }
        });
        searchInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void afterTextChanged(Editable s) {}
            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                searchQuery = s.toString();
                clearBtn.setVisibility(searchQuery.isEmpty() ? View.GONE : View.VISIBLE);
                if (pendingSearchRunnable != null) {
                    uiHandler.removeCallbacks(pendingSearchRunnable);
                    pendingSearchRunnable = null;
                }
                final int myGen = ++searchGeneration;
                final String qSnap = searchQuery;
                if (qSnap.trim().isEmpty()) {
                    // Restaurar lista al instante sin quitar foco del buscador
                    if (activeAdapter instanceof SongAdapter && activeListView == boundListView) {
                        List<Song> restored = getExploreBaseSongsSnapshot();
                        lyricSnippetMatches.clear();
                        ((SongAdapter) activeAdapter).replaceItems(restored);
                        activeAdapter.notifyDataSetChanged();
                        boundEmptyView.setVisibility(restored.isEmpty() ? View.VISIBLE : View.GONE);
                    } else {
                        renderExploreTab();
                    }
                    return;
                }
                pendingSearchRunnable = new Runnable() {
                    @Override public void run() {
                        runAsyncExploreSearch(myGen, qSnap, boundListView, boundEmptyView);
                    }
                };
                uiHandler.postDelayed(pendingSearchRunnable, 160);
            }
        });

        contentFrame.addView(page);
        page.requestFocus();
    }

    private void addExploreModeChip(LinearLayout row, String label, final int mode, boolean addGap) {
        boolean selected = (exploreMode == mode) && searchQuery.trim().isEmpty();
        TextView chip = makeFilterChip(label, selected);
        chip.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                exploreMode = mode;
                selectedFolderName = null;
                selectedGroupName = null;
                selectedPlaylistId = -1;
                selectedPlaylistName = null;
                savedSongFirstPos = -1;
                savedSongTopOffset = 0;
                pendingScrollSongId = -1L;
                savedVideoScrollY = 0;
                pendingScrollVideoId = -1L;
                if (mode != MODE_STORAGE) currentStorageDir = null;
                renderExploreTab();
            }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        if (addGap) lp.leftMargin = dp(8);
        row.addView(chip, lp);
    }

    private boolean isStorageRootDir(File dir) {
        if (dir == null) return true;
        for (StorageBrowser.StorageRoot r : StorageBrowser.getStorageRoots(this)) {
            if (r.dir.getAbsolutePath().equals(dir.getAbsolutePath())) return true;
        }
        return false;
    }

    private TextView makeFilterChip(String text, boolean selected) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(13);
        tv.setTypeface(null, Typeface.BOLD);
        tv.setTextColor(selected ? cPrimary : cTextMuted);
        tv.setPadding(dp(14), dp(8), dp(14), dp(8));
        tv.setBackground(roundRect(selected ? cPrimarySoft : cSurfaceAlt, 18,
                selected ? cPrimary : cBorder, selected ? dp(1) : 0));
        return tv;
    }

    private boolean areAllMarked(List<Song> list) {
        for (Song s : list) {
            if (!markedIds.contains(s.id)) return false;
        }
        return true;
    }

    private List<Song> getExploreBaseSongsSnapshot() {
        List<Song> base;
        if (selectedFolderName != null) {
            base = new ArrayList<>();
            for (Song s : allSongs) {
                if (selectedFolderName.equals(s.folder)) base.add(s);
            }
        } else if (selectedGroupName != null) {
            base = new ArrayList<>();
            for (Song s : allSongs) {
                if (exploreMode == MODE_ALBUMS && selectedGroupName.equals(s.album)) base.add(s);
                else if (exploreMode == MODE_ARTISTS && selectedGroupName.equals(s.artist)) base.add(s);
                else if (exploreMode == MODE_GENRES && selectedGroupName.equals(s.genre)) base.add(s);
            }
        } else if (selectedPlaylistId >= 0) {
            base = new ArrayList<>();
            for (Long id : db.loadPlaylistSongIds(selectedPlaylistId)) {
                Song s = songById.get(id);
                if (s != null) base.add(s);
            }
        } else if (exploreMode == MODE_HISTORY) {
            base = new ArrayList<>();
            for (LibraryDb.HistoryEntry h : db.loadHistory(100)) {
                Song s = songById.get(h.songId);
                if (s != null) base.add(s);
            }
        } else {
            base = new ArrayList<>(allSongs);
        }
        return base;
    }

    private Map<Long, String> getOrLoadLyricsIndex() {
        Map<Long, String> map = cachedLyricsIndex;
        if (map == null && db != null) {
            map = db.loadAllIndexedLyrics();
            cachedLyricsIndex = map;
        }
        return map != null ? map : new HashMap<Long, String>();
    }

    private void runAsyncExploreSearch(final int gen, final String rawQuery, final ListView targetLv, final TextView targetEmpty) {
        final String q = rawQuery == null ? "" : rawQuery.trim();
        final List<Song> baseSnap = getExploreBaseSongsSnapshot();
        AppExecutors.cpu(new Runnable() {
            @Override public void run() {
                if (gen != searchGeneration) return;
                final Map<Long, String> localSnippets = new HashMap<>();
                final List<Song> filtered = computeFilteredSongs(baseSnap, q, localSnippets, gen);
                if (gen != searchGeneration) return;
                AppExecutors.main(new Runnable() {
                    @Override public void run() {
                        if (isFinishing() || gen != searchGeneration || activeListView != targetLv) return;
                        lyricSnippetMatches.clear();
                        lyricSnippetMatches.putAll(localSnippets);
                        if (activeAdapter instanceof SongAdapter) {
                            ((SongAdapter) activeAdapter).replaceItems(filtered);
                            activeAdapter.notifyDataSetChanged();
                        } else {
                            activeAdapter = new SongAdapter(filtered, false);
                            targetLv.setAdapter(activeAdapter);
                        }
                        if (targetEmpty != null) {
                            targetEmpty.setText("No hay resultados para «" + rawQuery + "».");
                            targetEmpty.setVisibility(filtered.isEmpty() ? View.VISIBLE : View.GONE);
                        }
                    }
                });
            }
        });
    }

    private List<Song> computeFilteredSongs(List<Song> base, String qRaw, Map<Long, String> outSnippets, int expectedGen) {
        String q = qRaw == null ? "" : qRaw.trim();
        if (q.isEmpty()) return new ArrayList<>(base);
        String qNorm = SearchHelper.normalize(q);
        if (qNorm.isEmpty()) return new ArrayList<>(base);
        String[] qTokens = qNorm.split(" ");

        final Map<Long, Integer> scores = new HashMap<>();
        List<Song> res = new ArrayList<>();
        Set<Long> seen = new HashSet<>();

        for (Song s : base) {
            if (expectedGen >= 0 && expectedGen != searchGeneration) return res;
            int sc = SearchHelper.scoreSongPreNorm(s, qNorm, qTokens);
            if (sc > 0) {
                scores.put(s.id, sc);
                res.add(s);
                seen.add(s.id);
            }
        }

        // Búsqueda dentro de letras cacheadas en memoria (sin consultar SQLite en cada tecla)
        if (qNorm.length() >= 3) {
            Map<Long, String> lyricsMap = getOrLoadLyricsIndex();
            if (!lyricsMap.isEmpty()) {
                for (Song s : base) {
                    if (expectedGen >= 0 && expectedGen != searchGeneration) return res;
                    String lyr = lyricsMap.get(s.id);
                    if (lyr == null || lyr.isEmpty()) continue;
                    String snippet = SearchHelper.findLyricSnippetPreNorm(lyr, qNorm, qTokens);
                    if (snippet != null) {
                        outSnippets.put(s.id, snippet);
                        if (!seen.contains(s.id)) {
                            scores.put(s.id, 220);
                            res.add(s);
                            seen.add(s.id);
                        }
                    }
                }
            }
        }

        java.util.Collections.sort(res, new java.util.Comparator<Song>() {
            @Override
            public int compare(Song a, Song b) {
                int sa = scores.containsKey(a.id) ? scores.get(a.id) : 0;
                int sb = scores.containsKey(b.id) ? scores.get(b.id) : 0;
                if (sa != sb) return sb - sa;
                return Song.compareNatural(a.title, b.title);
            }
        });
        return res;
    }

    private List<Song> getDisplayedExploreSongs() {
        List<Song> base = getExploreBaseSongsSnapshot();
        String q = searchQuery.trim();
        lyricSnippetMatches.clear();
        if (q.isEmpty()) return base;
        return computeFilteredSongs(base, q, lyricSnippetMatches, -1);
    }

    // ---- PANTALLA 2: MARCADAS (tu lista estilo VLC / Windows Media Player) ----
    private void renderMarkedTab() {
        if (activeListView != null) {
            savedMarkedFirstPos = activeListView.getFirstVisiblePosition();
            View fc = activeListView.getChildAt(0);
            savedMarkedTopOffset = (fc != null) ? fc.getTop() : 0;
        }
        contentFrame.removeAllViews();
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackgroundColor(cBg);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.VERTICAL);
        header.setPadding(dp(16), dp(16), dp(16), dp(12));

        LinearLayout titleRowM = new LinearLayout(this);
        titleRowM.setOrientation(LinearLayout.HORIZONTAL);
        titleRowM.setGravity(Gravity.CENTER_VERTICAL);

        TextView title = new TextView(this);
        title.setText(showQueueInMarkedTab ? "Cola de reproducción" : "Canciones marcadas");
        title.setTextSize(22);
        title.setTypeface(null, Typeface.BOLD);
        title.setTextColor(cText);
        titleRowM.addView(title, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        header.addView(titleRowM);

        final List<Song> markedSongs = getMarkedSongs();
        final List<Song> activeQueue = musicService != null ? musicService.getQueue() : new ArrayList<Song>();

        // Selector Marcadas | Cola actual (editable y reordenable arrastrando)
        LinearLayout switcher = new LinearLayout(this);
        switcher.setOrientation(LinearLayout.HORIZONTAL);
        switcher.setPadding(0, dp(8), 0, dp(6));
        TextView swMarked = makeFilterChip("Marcadas (" + markedSongs.size() + ")", !showQueueInMarkedTab);
        swMarked.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showQueueInMarkedTab = false; renderMarkedTab(); }
        });
        switcher.addView(swMarked);

        TextView swQueue = makeFilterChip("Cola actual (" + activeQueue.size() + ")", showQueueInMarkedTab);
        LinearLayout.LayoutParams sqLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sqLp.leftMargin = dp(8);
        swQueue.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showQueueInMarkedTab = true; renderMarkedTab(); }
        });
        switcher.addView(swQueue, sqLp);
        header.addView(switcher);

        TextView sub = new TextView(this);
        if (showQueueInMarkedTab) {
            sub.setText(activeQueue.isEmpty()
                    ? "Tu cola está vacía. Usa ⋮ → Reproducir a continuación o Añadir a la cola."
                    : activeQueue.size() + " canciones en cola · Arrastra «≡» o usa ▲/▼ para reordenar.");
        } else {
            sub.setText(markedSongs.isEmpty()
                    ? "Arma tu lista marcando las casillas ✓ en Explorar."
                    : markedSongs.size() + (markedSongs.size() == 1 ? " canción · " : " canciones · ")
                    + formatTotalDuration(markedSongs));
        }
        sub.setTextSize(13);
        sub.setTextColor(cTextMuted);
        sub.setPadding(0, dp(2), 0, dp(10));
        header.addView(sub);

        if (!showQueueInMarkedTab && !markedSongs.isEmpty()) {
            LinearLayout btns = new LinearLayout(this);
            btns.setOrientation(LinearLayout.HORIZONTAL);

            TextView playAllBtn = new TextView(this);
            playAllBtn.setText("▶ Reproducir solo marcadas");
            playAllBtn.setGravity(Gravity.CENTER);
            playAllBtn.setTextColor(Color.WHITE);
            playAllBtn.setTextSize(14);
            playAllBtn.setTypeface(null, Typeface.BOLD);
            playAllBtn.setPadding(dp(16), dp(12), dp(16), dp(12));
            playAllBtn.setBackground(roundRect(cPrimary, 22, 0, 0));
            playAllBtn.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    playMarkedQueue(0);
                }
            });
            btns.addView(playAllBtn, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView clearBtn = new TextView(this);
            clearBtn.setText("Limpiar");
            clearBtn.setGravity(Gravity.CENTER);
            clearBtn.setTextColor(cTextMuted);
            clearBtn.setTextSize(14);
            clearBtn.setTypeface(null, Typeface.BOLD);
            clearBtn.setPadding(dp(16), dp(12), dp(16), dp(12));
            clearBtn.setBackground(roundRect(cSurfaceAlt, 22, 0, 0));
            LinearLayout.LayoutParams clLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clLp.leftMargin = dp(8);
            clearBtn.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    markedIds.clear();
                    prefs.saveMarkedIds(markedIds);
                    updateBottomNavStyles();
                    updateMarkedActionBar();
                    renderMarkedTab();
                }
            });
            btns.addView(clearBtn, clLp);
            header.addView(btns);

            // Fila rápida para mover, guardar como lista o eliminar marcadas
            LinearLayout batchRow = new LinearLayout(this);
            batchRow.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams brLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            brLp.topMargin = dp(8);

            TextView shareBatchBtn = new TextView(this);
            shareBatchBtn.setText("📤 Compartir");
            shareBatchBtn.setGravity(Gravity.CENTER);
            shareBatchBtn.setTextColor(cGreen);
            shareBatchBtn.setTextSize(11);
            shareBatchBtn.setTypeface(null, Typeface.BOLD);
            shareBatchBtn.setPadding(dp(4), dp(10), dp(4), dp(10));
            shareBatchBtn.setBackground(roundRect(cGreenSoft, 18, 0, 0));
            shareBatchBtn.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { shareSongs(new ArrayList<>(markedSongs)); }
            });
            batchRow.addView(shareBatchBtn, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView moveBatchBtn = new TextView(this);
            moveBatchBtn.setText("📁 Mover");
            moveBatchBtn.setGravity(Gravity.CENTER);
            moveBatchBtn.setTextColor(cPrimary);
            moveBatchBtn.setTextSize(11);
            moveBatchBtn.setTypeface(null, Typeface.BOLD);
            moveBatchBtn.setPadding(dp(4), dp(10), dp(4), dp(10));
            moveBatchBtn.setBackground(roundRect(cPrimarySoft, 18, 0, 0));
            LinearLayout.LayoutParams mvLp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            mvLp.leftMargin = dp(6);
            moveBatchBtn.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { showMoveDialog(new ArrayList<>(markedSongs)); }
            });
            batchRow.addView(moveBatchBtn, mvLp);

            TextView savePlBtn = new TextView(this);
            savePlBtn.setText("💾 Lista");
            savePlBtn.setGravity(Gravity.CENTER);
            savePlBtn.setTextColor(cPrimary);
            savePlBtn.setTextSize(11);
            savePlBtn.setTypeface(null, Typeface.BOLD);
            savePlBtn.setPadding(dp(4), dp(10), dp(4), dp(10));
            savePlBtn.setBackground(roundRect(cPrimarySoft, 18, 0, 0));
            LinearLayout.LayoutParams spLp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            spLp.leftMargin = dp(6);
            savePlBtn.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { showCreatePlaylistDialog(new ArrayList<>(markedSongs)); }
            });
            batchRow.addView(savePlBtn, spLp);

            TextView deleteBatchBtn = new TextView(this);
            deleteBatchBtn.setText("🗑 Papelera");
            deleteBatchBtn.setGravity(Gravity.CENTER);
            deleteBatchBtn.setTextColor(Color.parseColor("#D93025"));
            deleteBatchBtn.setTextSize(11);
            deleteBatchBtn.setTypeface(null, Typeface.BOLD);
            deleteBatchBtn.setPadding(dp(4), dp(10), dp(4), dp(10));
            deleteBatchBtn.setBackground(roundRect(prefs.isDarkTheme() ? Color.parseColor("#3B1D1B") : Color.parseColor("#FCE8E6"), 18, 0, 0));
            LinearLayout.LayoutParams dbLp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            dbLp.leftMargin = dp(6);
            deleteBatchBtn.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { showDeleteDialog(new ArrayList<>(markedSongs)); }
            });
            batchRow.addView(deleteBatchBtn, dbLp);
            header.addView(batchRow, brLp);
        }

        page.addView(header);

        View div = new View(this);
        div.setBackgroundColor(cBorder);
        page.addView(div, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(0.75f))));

        activeListView = new ListView(this);
        activeListView.setDivider(null);
        activeListView.setDividerHeight(0);
        if (showQueueInMarkedTab) {
            QueueAdapter qa = new QueueAdapter(activeQueue);
            activeAdapter = qa;
            activeListView.setOnTouchListener(qa.createListDragTouchListener(activeListView));
        } else {
            activeAdapter = new SongAdapter(markedSongs, true);
        }
        activeListView.setAdapter(activeAdapter);

        emptyTextView = new TextView(this);
        emptyTextView.setText(showQueueInMarkedTab
                ? "Tu cola de reproducción está vacía.\n\nReproduce una canción o usa ⋮ → Añadir a la cola."
                : "✓ Aún no tienes canciones marcadas.\n\nVe a «Explorar» y toca la casilla al lado de las canciones que quieras escuchar.");
        emptyTextView.setTextColor(cTextMuted);
        emptyTextView.setTextSize(14);
        emptyTextView.setGravity(Gravity.CENTER);
        emptyTextView.setLineSpacing(dp(3), 1f);
        emptyTextView.setPadding(dp(28), dp(48), dp(28), dp(24));
        emptyTextView.setVisibility((showQueueInMarkedTab ? activeQueue : markedSongs).isEmpty() ? View.VISIBLE : View.GONE);

        page.addView(emptyTextView);
        page.addView(activeListView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        List<Song> shownList = showQueueInMarkedTab ? activeQueue : markedSongs;
        if (pendingScrollSongId >= 0 && !shownList.isEmpty()) {
            int targetIdx = -1;
            for (int i = 0; i < shownList.size(); i++) {
                if (shownList.get(i).id == pendingScrollSongId) {
                    targetIdx = i;
                    break;
                }
            }
            if (targetIdx >= 0) {
                final int desiredOffset = (pendingScrollSongOffsetPx >= 0) ? pendingScrollSongOffsetPx : dp(64);
                flashSongId = pendingScrollSongId;
                scheduleScrollListToPosition(activeListView, targetIdx, desiredOffset);
                uiHandler.postDelayed(new Runnable() {
                    @Override public void run() {
                        flashSongId = -1L;
                        if (activeAdapter != null) activeAdapter.notifyDataSetChanged();
                    }
                }, 3200);
            }
            pendingScrollSongId = -1L;
            pendingScrollSongOffsetPx = -1;
        } else if (savedMarkedFirstPos > 0 || savedMarkedTopOffset != 0) {
            scheduleScrollListToPosition(activeListView, savedMarkedFirstPos, savedMarkedTopOffset);
        }

        contentFrame.addView(page);
    }

    private String formatTotalDuration(List<Song> list) {
        long ms = 0;
        for (Song s : list) ms += s.durationMs;
        long totalMin = ms / 60000L;
        if (totalMin < 60) return totalMin + " min";
        return (totalMin / 60) + " h " + (totalMin % 60) + " min";
    }

    // ---- PANTALLA 3: ECUALIZADOR GRÁFICO REAL ----
    private void renderEqualizerTab() {
        contentFrame.removeAllViews();
        eqSliders.clear();
        eqValueLabels.clear();
        eqPresetChips.clear();

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(cBg);
        eqScrollView = scroll;

        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(16), dp(16), dp(16), dp(24));

        // Encabezado con interruptor ON / OFF
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout titleBox = new LinearLayout(this);
        titleBox.setOrientation(LinearLayout.VERTICAL);
        TextView title = new TextView(this);
        title.setText("Ecualizador gráfico");
        title.setTextSize(22);
        title.setTypeface(null, Typeface.BOLD);
        title.setTextColor(cText);
        titleBox.addView(title);

        eqStatusNote = new TextView(this);
        eqStatusNote.setTextSize(12);
        eqStatusNote.setTextColor(cTextMuted);
        updateEqStatusLabel();
        titleBox.addView(eqStatusNote);
        header.addView(titleBox, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        eqSwitch = new Switch(this);
        eqSwitch.setChecked(prefs.isEqEnabled());
        eqSwitch.setOnCheckedChangeListener(null);
        eqSwitch.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                boolean enabled = eqSwitch.isChecked();
                if (musicService != null) {
                    musicService.setEqEnabled(enabled);
                } else {
                    prefs.setEqEnabled(enabled);
                }
                for (VerticalSlider s : eqSliders) s.setUiEnabled(enabled);
                if (bassSeekBar != null) bassSeekBar.setEnabled(enabled);
                updateEqStatusLabel();
            }
        });
        header.addView(eqSwitch);
        page.addView(header);

        // v3.0 — Perfil automático por salida (Altavoz / Audífonos / Bluetooth)
        final String outKey = musicService != null ? musicService.getCurrentOutputKey() : "speaker";
        final String outLabel = musicService != null ? musicService.getCurrentOutputLabel() : "Altavoz";
        LinearLayout profCard = new LinearLayout(this);
        profCard.setOrientation(LinearLayout.VERTICAL);
        profCard.setBackground(roundRect(cSurfaceAlt, 16, cBorder, Math.max(1, dp(0.75f))));
        profCard.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout.LayoutParams pcLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pcLp.topMargin = dp(12);
        pcLp.bottomMargin = dp(4);

        LinearLayout profTop = new LinearLayout(this);
        profTop.setOrientation(LinearLayout.HORIZONTAL);
        profTop.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout profTextBox = new LinearLayout(this);
        profTextBox.setOrientation(LinearLayout.VERTICAL);
        TextView profTitle = new TextView(this);
        profTitle.setText("🎧 Perfil automático por salida");
        profTitle.setTextSize(14);
        profTitle.setTypeface(null, Typeface.BOLD);
        profTitle.setTextColor(cText);
        profTextBox.addView(profTitle);

        boolean hasSavedProf = prefs.hasOutputProfile(outKey);
        TextView profSub = new TextView(this);
        profSub.setText("Salida activa: " + outLabel
                + (hasSavedProf ? " (perfil guardado ✓)" : " (sin perfil aún)"));
        profSub.setTextSize(12);
        profSub.setTextColor(hasSavedProf ? cGreen : cTextMuted);
        profTextBox.addView(profSub);
        profTop.addView(profTextBox, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final Switch profSw = new Switch(this);
        profSw.setChecked(prefs.isAutoOutputProfileEnabled());
        profSw.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                boolean on = profSw.isChecked();
                prefs.setAutoOutputProfileEnabled(on);
                Toast.makeText(MainActivity.this,
                        on ? "Perfil automático activado" : "Perfil automático desactivado",
                        Toast.LENGTH_SHORT).show();
                if (on && musicService != null) {
                    musicService.checkAudioOutputProfile(true);
                }
            }
        });
        profTop.addView(profSw);
        profCard.addView(profTop);

        TextView saveProfBtn = new TextView(this);
        saveProfBtn.setText("💾 Guardar este ajuste para " + outLabel);
        saveProfBtn.setTextSize(12);
        saveProfBtn.setTypeface(null, Typeface.BOLD);
        saveProfBtn.setTextColor(cPrimary);
        saveProfBtn.setGravity(Gravity.CENTER);
        saveProfBtn.setBackground(roundRect(cPrimarySoft, 12, 0, 0));
        saveProfBtn.setPadding(dp(12), dp(9), dp(12), dp(9));
        LinearLayout.LayoutParams spbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        spbLp.topMargin = dp(10);
        saveProfBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (musicService != null) {
                    musicService.saveCurrentAsOutputProfile(outKey);
                    Toast.makeText(MainActivity.this,
                            "Ajuste guardado para «" + outLabel + "» ✓", Toast.LENGTH_SHORT).show();
                    renderEqualizerTab();
                } else {
                    Toast.makeText(MainActivity.this,
                            "Reproduce una canción primero", Toast.LENGTH_SHORT).show();
                }
            }
        });
        profCard.addView(saveProfBtn, spbLp);
        page.addView(profCard, pcLp);

        // v3.1 (Bloque 1) — ReplayGain: igualar volumen entre canciones
        LinearLayout rgCard = new LinearLayout(this);
        rgCard.setOrientation(LinearLayout.VERTICAL);
        rgCard.setBackground(roundRect(cSurfaceAlt, 16, cBorder, Math.max(1, dp(0.75f))));
        rgCard.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout.LayoutParams rgLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rgLp.topMargin = dp(8);
        rgLp.bottomMargin = dp(4);

        TextView rgTitle = new TextView(this);
        rgTitle.setText("📊 ReplayGain — Igualar volumen");
        rgTitle.setTextSize(14);
        rgTitle.setTypeface(null, Typeface.BOLD);
        rgTitle.setTextColor(cText);
        rgCard.addView(rgTitle);

        int rgMode = prefs.getReplayGainMode();
        int rgCount = LibraryDb.get(this).countReplayGainEntries();
        TextView rgSub = new TextView(this);
        rgSub.setText("Usa etiquetas del archivo o análisis RMS · " + rgCount + " canciones listas"
                + (rgMode != Prefs.RG_OFF && prefs.getReplayGainPreampDb() != 0
                ? " · Preamplif. " + (prefs.getReplayGainPreampDb() > 0 ? "+" : "") + prefs.getReplayGainPreampDb() + " dB" : ""));
        rgSub.setTextSize(12);
        rgSub.setTextColor(rgMode != Prefs.RG_OFF ? cGreen : cTextMuted);
        rgSub.setPadding(0, dp(2), 0, dp(8));
        rgCard.addView(rgSub);

        LinearLayout rgRow = new LinearLayout(this);
        rgRow.setOrientation(LinearLayout.HORIZONTAL);
        String[] rgLabels = {"Apagado", "Por pista", "Por álbum"};
        for (int i = 0; i < 3; i++) {
            final int m = i;
            boolean sel = rgMode == m;
            TextView btn = new TextView(this);
            btn.setText(rgLabels[i]);
            btn.setTextSize(12);
            btn.setTypeface(null, Typeface.BOLD);
            btn.setGravity(Gravity.CENTER);
            btn.setTextColor(sel ? Color.WHITE : cText);
            btn.setBackground(roundRect(sel ? cGreen : cSurface, 12, sel ? 0 : cBorder, sel ? 0 : Math.max(1, dp(0.75f))));
            btn.setPadding(dp(6), dp(9), dp(6), dp(9));
            btn.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    prefs.setReplayGainMode(m);
                    if (musicService != null) musicService.refreshReplayGainAndVolume();
                    renderEqualizerTab();
                }
            });
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) blp.leftMargin = dp(6);
            rgRow.addView(btn, blp);
        }
        rgCard.addView(rgRow);

        LinearLayout rgToolsRow = new LinearLayout(this);
        rgToolsRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rgtLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rgtLp.topMargin = dp(8);

        TextView rgScanBtn = new TextView(this);
        rgScanBtn.setText("🔍 Analizar sin etiqueta");
        rgScanBtn.setTextSize(12);
        rgScanBtn.setTypeface(null, Typeface.BOLD);
        rgScanBtn.setGravity(Gravity.CENTER);
        rgScanBtn.setTextColor(cPrimary);
        rgScanBtn.setBackground(roundRect(cPrimarySoft, 12, 0, 0));
        rgScanBtn.setPadding(dp(10), dp(9), dp(10), dp(9));
        rgScanBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showReplayGainScanDialog();
            }
        });
        rgToolsRow.addView(rgScanBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView preampMinus = new TextView(this);
        preampMinus.setText("−1 dB");
        preampMinus.setTextSize(12);
        preampMinus.setTypeface(null, Typeface.BOLD);
        preampMinus.setGravity(Gravity.CENTER);
        preampMinus.setTextColor(cText);
        preampMinus.setBackground(roundRect(cSurface, 12, cBorder, Math.max(1, dp(0.75f))));
        preampMinus.setPadding(dp(10), dp(9), dp(10), dp(9));
        preampMinus.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                prefs.setReplayGainPreampDb(prefs.getReplayGainPreampDb() - 1);
                if (musicService != null) musicService.refreshReplayGainAndVolume();
                renderEqualizerTab();
            }
        });
        LinearLayout.LayoutParams pmLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pmLp.leftMargin = dp(6);
        rgToolsRow.addView(preampMinus, pmLp);

        TextView preampPlus = new TextView(this);
        preampPlus.setText("+1 dB");
        preampPlus.setTextSize(12);
        preampPlus.setTypeface(null, Typeface.BOLD);
        preampPlus.setGravity(Gravity.CENTER);
        preampPlus.setTextColor(cText);
        preampPlus.setBackground(roundRect(cSurface, 12, cBorder, Math.max(1, dp(0.75f))));
        preampPlus.setPadding(dp(10), dp(9), dp(10), dp(9));
        preampPlus.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                prefs.setReplayGainPreampDb(prefs.getReplayGainPreampDb() + 1);
                if (musicService != null) musicService.refreshReplayGainAndVolume();
                renderEqualizerTab();
            }
        });
        LinearLayout.LayoutParams ppLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ppLp.leftMargin = dp(6);
        rgToolsRow.addView(preampPlus, ppLp);

        rgCard.addView(rgToolsRow, rgtLp);
        page.addView(rgCard, rgLp);

        // v4.0 — EQ Paramétrico real / AutoEq + Cadena de audio en vivo
        LinearLayout peqCard = new LinearLayout(this);
        peqCard.setOrientation(LinearLayout.VERTICAL);
        peqCard.setBackground(roundRect(cSurfaceAlt, 16, cBorder, Math.max(1, dp(0.75f))));
        peqCard.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout.LayoutParams peqLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        peqLp.topMargin = dp(8);

        TextView peqTitle = new TextView(this);
        peqTitle.setText("🎛 EQ Paramétrico y AutoEq (v4.0)");
        peqTitle.setTextSize(14);
        peqTitle.setTypeface(null, Typeface.BOLD);
        peqTitle.setTextColor(cText);
        peqCard.addView(peqTitle);

        TextView chainTv = new TextView(this);
        chainTv.setText(buildLiveAudioChainText());
        chainTv.setTextSize(11);
        chainTv.setTextColor(cGreen);
        chainTv.setPadding(0, dp(4), 0, dp(8));
        peqCard.addView(chainTv);

        LinearLayout peqBtns = new LinearLayout(this);
        peqBtns.setOrientation(LinearLayout.HORIZONTAL);
        TextView openPeqBtn = makeSmallPill("🎛 Abrir Paramétrico / Presets", cPrimary, Color.WHITE);
        openPeqBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showParametricEqDialog(); }
        });
        peqBtns.addView(openPeqBtn, makePillLp(1.3f, dp(6)));

        TextView impAutoEqBtn = makeSmallPill("📂 Importar AutoEq", cGreenSoft, cGreen);
        impAutoEqBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { launchImportAutoEqPicker(); }
        });
        peqBtns.addView(impAutoEqBtn, makePillLp(1f, 0));
        peqCard.addView(peqBtns);
        page.addView(peqCard, peqLp);

        // v3.1 (Bloque 1) — Motor de audio universal (LibVLC)
        LinearLayout engCard = new LinearLayout(this);
        engCard.setOrientation(LinearLayout.HORIZONTAL);
        engCard.setGravity(Gravity.CENTER_VERTICAL);
        engCard.setBackground(roundRect(cSurfaceAlt, 16, cBorder, Math.max(1, dp(0.75f))));
        engCard.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout.LayoutParams engLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        engLp.topMargin = dp(8);
        engLp.bottomMargin = dp(4);

        LinearLayout engTexts = new LinearLayout(this);
        engTexts.setOrientation(LinearLayout.VERTICAL);
        TextView engTitle = new TextView(this);
        engTitle.setText("🎬 Motor LibVLC para todo");
        engTitle.setTextSize(14);
        engTitle.setTypeface(null, Typeface.BOLD);
        engTitle.setTextColor(cText);
        engTexts.addView(engTitle);

        TextView engSub = new TextView(this);
        boolean forceVlc = prefs.isForceLibVlc();
        engSub.setText(forceVlc
                ? "Activo: LibVLC reproduce todos los formatos"
                : "Automático: WMA, APE, WV y AIFF usan LibVLC; resto nativo (gapless exacto)");
        engSub.setTextSize(11);
        engSub.setTextColor(forceVlc ? cPrimary : cTextMuted);
        engTexts.addView(engSub);
        engCard.addView(engTexts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final Switch engSw = new Switch(this);
        engSw.setChecked(forceVlc);
        engSw.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                boolean on = engSw.isChecked();
                prefs.setForceLibVlc(on);
                Toast.makeText(MainActivity.this,
                        on ? "LibVLC activo para la próxima canción"
                                : "Modo automático: nativo + LibVLC para WMA/APE/WV/AIFF",
                        Toast.LENGTH_LONG).show();
                renderEqualizerTab();
            }
        });
        engCard.addView(engSw);
        page.addView(engCard, engLp);

        // v3.2 (Bloque 2) — Perfil de EQ automático por canción y por género
        LinearLayout sgCard = new LinearLayout(this);
        sgCard.setOrientation(LinearLayout.VERTICAL);
        sgCard.setBackground(roundRect(cSurfaceAlt, 16, cBorder, Math.max(1, dp(0.75f))));
        sgCard.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout.LayoutParams sgLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sgLp.topMargin = dp(8);
        sgLp.bottomMargin = dp(4);

        LinearLayout sgTop = new LinearLayout(this);
        sgTop.setOrientation(LinearLayout.HORIZONTAL);
        sgTop.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout sgTexts = new LinearLayout(this);
        sgTexts.setOrientation(LinearLayout.VERTICAL);
        TextView sgTitle = new TextView(this);
        sgTitle.setText("🎯 Perfil EQ por canción y género");
        sgTitle.setTextSize(14);
        sgTitle.setTypeface(null, Typeface.BOLD);
        sgTitle.setTextColor(cText);
        sgTexts.addView(sgTitle);

        Song curSongEq = musicService != null ? musicService.getCurrentSong() : null;
        int totalSavedProfiles = LibraryDb.get(this).listAllEqProfiles().size();
        String activeBadgeEq = musicService != null ? musicService.getActiveEqProfileBadge() : "";
        TextView sgSub = new TextView(this);
        sgSub.setText((!activeBadgeEq.isEmpty() ? "Aplicando: " + activeBadgeEq + " · " : "")
                + totalSavedProfiles + " perfil(es) guardado(s)");
        sgSub.setTextSize(11);
        sgSub.setTextColor(!activeBadgeEq.isEmpty() ? cGreen : cTextMuted);
        sgTexts.addView(sgSub);
        sgTop.addView(sgTexts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final Switch sgSw = new Switch(this);
        sgSw.setChecked(prefs.isAutoEqSongGenreEnabled());
        sgSw.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                prefs.setAutoEqSongGenreEnabled(sgSw.isChecked());
                Toast.makeText(MainActivity.this,
                        sgSw.isChecked() ? "Auto-EQ por canción/género activado" : "Auto-EQ desactivado",
                        Toast.LENGTH_SHORT).show();
            }
        });
        sgTop.addView(sgSw);
        sgCard.addView(sgTop);

        LinearLayout sgBtns = new LinearLayout(this);
        sgBtns.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams sgbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sgbLp.topMargin = dp(8);

        TextView saveSongBtn = new TextView(this);
        saveSongBtn.setText("💾 Esta canción");
        saveSongBtn.setTextSize(11);
        saveSongBtn.setTypeface(null, Typeface.BOLD);
        saveSongBtn.setGravity(Gravity.CENTER);
        saveSongBtn.setTextColor(cPrimary);
        saveSongBtn.setBackground(roundRect(cPrimarySoft, 12, 0, 0));
        saveSongBtn.setPadding(dp(8), dp(8), dp(8), dp(8));
        saveSongBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (musicService != null && musicService.saveEqProfileForCurrentSong()) {
                    Toast.makeText(MainActivity.this, "EQ guardado para esta canción ✓", Toast.LENGTH_SHORT).show();
                    renderEqualizerTab();
                } else {
                    Toast.makeText(MainActivity.this, "Reproduce una canción local primero", Toast.LENGTH_SHORT).show();
                }
            }
        });
        sgBtns.addView(saveSongBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView saveGenreBtn = new TextView(this);
        String gName = (curSongEq != null && curSongEq.genre != null && !curSongEq.genre.isEmpty())
                ? curSongEq.genre : "Género";
        if (gName.length() > 14) gName = gName.substring(0, 12) + "…";
        saveGenreBtn.setText("🎸 " + gName);
        saveGenreBtn.setTextSize(11);
        saveGenreBtn.setTypeface(null, Typeface.BOLD);
        saveGenreBtn.setGravity(Gravity.CENTER);
        saveGenreBtn.setTextColor(cGreen);
        saveGenreBtn.setBackground(roundRect(cGreenSoft, 12, 0, 0));
        saveGenreBtn.setPadding(dp(8), dp(8), dp(8), dp(8));
        saveGenreBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (musicService != null && musicService.saveEqProfileForCurrentGenre()) {
                    Toast.makeText(MainActivity.this,
                            "EQ guardado para género «" + musicService.getCurrentSong().genre + "» ✓",
                            Toast.LENGTH_SHORT).show();
                    renderEqualizerTab();
                } else {
                    Toast.makeText(MainActivity.this, "Reproduce una canción con género primero", Toast.LENGTH_SHORT).show();
                }
            }
        });
        LinearLayout.LayoutParams gblp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        gblp.leftMargin = dp(6);
        gblp.rightMargin = dp(6);
        sgBtns.addView(saveGenreBtn, gblp);

        TextView manageProfBtn = new TextView(this);
        manageProfBtn.setText("📋 Ver (" + totalSavedProfiles + ")");
        manageProfBtn.setTextSize(11);
        manageProfBtn.setTypeface(null, Typeface.BOLD);
        manageProfBtn.setGravity(Gravity.CENTER);
        manageProfBtn.setTextColor(cText);
        manageProfBtn.setBackground(roundRect(cSurface, 12, cBorder, Math.max(1, dp(0.75f))));
        manageProfBtn.setPadding(dp(8), dp(8), dp(8), dp(8));
        manageProfBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showSavedEqProfilesDialog(); }
        });
        sgBtns.addView(manageProfBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        sgCard.addView(sgBtns, sgbLp);
        page.addView(sgCard, sgLp);

        // Preajustes en español (10 bandas reales — Bloque 2)
        final String[] namedLabels = {"Plano", "Rock", "Pop", "Jazz", "Clásica", "Graves", "Electrónica", "Voz", "Metal", "Hip-Hop", "Acústico"};
        final short[][] namedCurves10 = {
                {0, 0, 0, 0, 0, 0, 0, 0, 0, 0},
                {500, 400, 200, -100, -150, 100, 300, 450, 500, 450},
                {-100, 100, 300, 450, 400, 200, 0, -50, 100, 150},
                {400, 300, 150, -150, -150, 150, 300, 400, 450, 400},
                {450, 350, 250, -100, -150, 0, 200, 350, 400, 350},
                {750, 650, 500, 250, 0, -100, -100, 0, 50, 0},
                {600, 500, 250, -100, -150, 150, 300, 450, 600, 550},
                {-250, -150, 100, 350, 500, 500, 350, 150, 0, -100},
                {600, 450, 100, -200, -150, 100, 350, 500, 550, 500},
                {700, 600, 400, 150, -50, 0, 200, 300, 400, 350},
                {350, 300, 200, 100, 50, 150, 250, 350, 350, 250}
        };

        TextView npLabel = new TextView(this);
        npLabel.setText("Preajustes (10 bandas)");
        npLabel.setTextSize(13);
        npLabel.setTypeface(null, Typeface.BOLD);
        npLabel.setTextColor(cTextMuted);
        npLabel.setPadding(0, dp(14), 0, dp(8));
        page.addView(npLabel);

        HorizontalScrollView nhScroll = new HorizontalScrollView(this);
        nhScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout namedRow = new LinearLayout(this);
        namedRow.setOrientation(LinearLayout.HORIZONTAL);
        String activeNamed = prefs.getNamedEqPreset();

        for (int i = 0; i < namedLabels.length; i++) {
            final String pName = namedLabels[i];
            final short[] pCurve10 = namedCurves10[i];
            final TextView chip = makeFilterChip(pName, pName.equals(activeNamed));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = dp(8);
            chip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (musicService != null) {
                        musicService.applyEq10BandPreset(pName, pCurve10);
                    } else {
                        prefs.setNamedEqPreset(pName);
                        prefs.saveEq10Bands(pCurve10);
                        short[] p5 = new short[5];
                        for (int k = 0; k < 5; k++) p5[k] = (short) ((pCurve10[k * 2] + pCurve10[k * 2 + 1]) / 2);
                        prefs.saveEqBands(p5);
                    }
                    renderEqualizerTab();
                }
            });
            eqPresetChips.add(chip);
            namedRow.addView(chip, lp);
        }

        // Preajuste guardado por el usuario ("Mi ajuste")
        final short[] customSaved10 = prefs.loadCustomSavedEq10Bands();
        final short[] customSaved5 = prefs.loadCustomSavedEqBands(5);
        if (customSaved10 != null || customSaved5 != null) {
            TextView myChip = makeFilterChip("★ Mi ajuste", "Mi ajuste".equals(activeNamed));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = dp(8);
            myChip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (customSaved10 != null) {
                        if (musicService != null) musicService.applyEq10BandPreset("Mi ajuste", customSaved10);
                        else prefs.saveEq10Bands(customSaved10);
                    } else if (customSaved5 != null) {
                        if (musicService != null) musicService.applyNamedPreset("Mi ajuste", customSaved5);
                        else prefs.saveEqBands(customSaved5);
                    }
                    prefs.setNamedEqPreset("Mi ajuste");
                    renderEqualizerTab();
                }
            });
            eqPresetChips.add(myChip);
            namedRow.addView(myChip, lp);
        }
        nhScroll.addView(namedRow);
        page.addView(nhScroll);

        // Modos rápidos del chip de audio del teléfono (si existen)
        final Equalizer eq = musicService != null ? musicService.getEqualizer() : null;
        int numPresets = 0;
        try {
            if (eq != null) numPresets = eq.getNumberOfPresets();
        } catch (Exception ignored) {}

        if (numPresets > 0) {
            TextView pLabel = new TextView(this);
            pLabel.setText("Modos del teléfono");
            pLabel.setTextSize(12);
            pLabel.setTypeface(null, Typeface.BOLD);
            pLabel.setTextColor(cTextMuted);
            pLabel.setPadding(0, dp(12), 0, dp(6));
            page.addView(pLabel);

            HorizontalScrollView hScroll = new HorizontalScrollView(this);
            hScroll.setHorizontalScrollBarEnabled(false);
            LinearLayout presetRow = new LinearLayout(this);
            presetRow.setOrientation(LinearLayout.HORIZONTAL);
            int currentPreset = prefs.getEqPreset();

            for (short p = 0; p < numPresets; p++) {
                final short presetIdx = p;
                String pName = "Modo " + (p + 1);
                try { pName = eq.getPresetName(p); } catch (Exception ignored) {}
                final TextView chip = makeFilterChip(pName, activeNamed.isEmpty() && p == currentPreset);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.rightMargin = dp(8);
                chip.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        if (musicService != null) {
                            musicService.applyPreset(presetIdx);
                            renderEqualizerTab();
                        }
                    }
                });
                eqPresetChips.add(chip);
                presetRow.addView(chip, lp);
            }
            hScroll.addView(presetRow);
            page.addView(hScroll);
        }

        // Tarjeta con las barras verticales del ecualizador gráfico (10 bandas + Preamp | 5 bandas)
        LinearLayout eqCard = new LinearLayout(this);
        eqCard.setOrientation(LinearLayout.VERTICAL);
        eqCard.setBackground(roundRect(cSurfaceAlt, 18, cBorder, Math.max(1, dp(0.75f))));
        eqCard.setPadding(dp(12), dp(14), dp(12), dp(16));
        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cardLp.topMargin = dp(14);

        final boolean mode10 = prefs.isEq10BandMode();
        final boolean eqOn = prefs.isEqEnabled();

        // Selector 10 bandas (Pro) / 5 bandas (Clásico)
        LinearLayout modeRow = new LinearLayout(this);
        modeRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams mrLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mrLp.bottomMargin = dp(10);

        TextView btn10 = new TextView(this);
        btn10.setText("10 bandas (Pro + Preamp)");
        btn10.setTextSize(12);
        btn10.setTypeface(null, Typeface.BOLD);
        btn10.setGravity(Gravity.CENTER);
        btn10.setTextColor(mode10 ? Color.WHITE : cTextMuted);
        btn10.setBackground(roundRect(mode10 ? cPrimary : cSurface, 12, mode10 ? 0 : cBorder, mode10 ? 0 : Math.max(1, dp(0.75f))));
        btn10.setPadding(dp(8), dp(8), dp(8), dp(8));
        btn10.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                prefs.setEq10BandMode(true);
                if (musicService != null) musicService.applySavedEq();
                renderEqualizerTab();
            }
        });
        modeRow.addView(btn10, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.3f));

        TextView btn5 = new TextView(this);
        btn5.setText("5 bandas (Clásico)");
        btn5.setTextSize(12);
        btn5.setTypeface(null, Typeface.BOLD);
        btn5.setGravity(Gravity.CENTER);
        btn5.setTextColor(!mode10 ? Color.WHITE : cTextMuted);
        btn5.setBackground(roundRect(!mode10 ? cPrimary : cSurface, 12, !mode10 ? 0 : cBorder, !mode10 ? 0 : Math.max(1, dp(0.75f))));
        btn5.setPadding(dp(8), dp(8), dp(8), dp(8));
        btn5.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                prefs.setEq10BandMode(false);
                if (musicService != null) musicService.applySavedEq();
                renderEqualizerTab();
            }
        });
        LinearLayout.LayoutParams b5Lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        b5Lp.leftMargin = dp(8);
        modeRow.addView(btn5, b5Lp);
        eqCard.addView(modeRow, mrLp);

        // Preamplificador (-12 dB .. +12 dB)
        if (mode10) {
            LinearLayout preHdr = new LinearLayout(this);
            preHdr.setOrientation(LinearLayout.HORIZONTAL);
            preHdr.setGravity(Gravity.CENTER_VERTICAL);
            TextView preTitle = new TextView(this);
            preTitle.setText("Preamplificador");
            preTitle.setTextSize(12);
            preTitle.setTypeface(null, Typeface.BOLD);
            preTitle.setTextColor(cText);
            preHdr.addView(preTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            final float curPre = prefs.getEqPreampDb();
            final TextView preVal = new TextView(this);
            preVal.setText(String.format(Locale.US, "%+.1f dB (toca para 0)", curPre));
            preVal.setTextSize(11);
            preVal.setTypeface(null, Typeface.BOLD);
            preVal.setTextColor(cPrimary);
            preHdr.addView(preVal);
            eqCard.addView(preHdr);

            final SeekBar preSeek = new SeekBar(this);
            preSeek.setMax(240); // -12.0 .. +12.0 dB en pasos de 0.1 dB
            preSeek.setProgress(Math.round((curPre + 12f) * 10f));
            preSeek.setEnabled(eqOn);
            preSeek.getProgressDrawable().setColorFilter(cPrimary, PorterDuff.Mode.SRC_IN);
            preSeek.getThumb().setColorFilter(cPrimary, PorterDuff.Mode.SRC_IN);
            preSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override
                public void onProgressChanged(SeekBar sb, int p, boolean fromUser) {
                    float db = (p - 120) / 10f;
                    preVal.setText(String.format(Locale.US, "%+.1f dB (toca para 0)", db));
                    if (fromUser) {
                        if (musicService != null) musicService.setEqPreampDb(db);
                        else prefs.setEqPreampDb(db);
                    }
                }
                @Override public void onStartTrackingTouch(SeekBar sb) {}
                @Override public void onStopTrackingTouch(SeekBar sb) {}
            });
            preVal.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    preSeek.setProgress(120);
                    if (musicService != null) musicService.setEqPreampDb(0f);
                    else prefs.setEqPreampDb(0f);
                }
            });
            LinearLayout.LayoutParams psLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            psLp.bottomMargin = dp(10);
            eqCard.addView(preSeek, psLp);
        }

        if (mode10) {
            HorizontalScrollView bandScroll = new HorizontalScrollView(this);
            bandScroll.setHorizontalScrollBarEnabled(false);
            LinearLayout bandsRow10 = new LinearLayout(this);
            bandsRow10.setOrientation(LinearLayout.HORIZONTAL);
            short[] b10 = prefs.loadEq10Bands();
            String[] fLabels10 = {"31", "62", "125", "250", "500", "1k", "2k", "4k", "8k", "16k"};

            for (int b = 0; b < 10; b++) {
                final int bandIdx = b;
                LinearLayout col = new LinearLayout(this);
                col.setOrientation(LinearLayout.VERTICAL);
                col.setGravity(Gravity.CENTER_HORIZONTAL);
                int curLevel = (b < b10.length) ? b10[b] : 0;

                final TextView valTv = new TextView(this);
                valTv.setText(formatDb(curLevel));
                valTv.setTextSize(10);
                valTv.setTypeface(null, Typeface.BOLD);
                valTv.setTextColor(cPrimary);
                valTv.setGravity(Gravity.CENTER);
                col.addView(valTv);
                eqValueLabels.add(valTv);

                VerticalSlider slider = new VerticalSlider(this);
                slider.setRange(-1200, 1200);
                slider.setValue(curLevel, false);
                slider.setColors(cBorder, cPrimary, cTextMuted, cPrimary);
                slider.setUiEnabled(eqOn);
                slider.setOnValueChangeListener(new VerticalSlider.OnValueChangeListener() {
                    @Override
                    public void onChanged(int value, boolean fromUser) {
                        valTv.setText(formatDb(value));
                        if (fromUser) {
                            if (musicService != null) {
                                musicService.setEq10BandLevel(bandIdx, (short) value);
                            } else {
                                short[] cur = prefs.loadEq10Bands();
                                cur[bandIdx] = (short) value;
                                prefs.saveEq10Bands(cur);
                            }
                            for (TextView chip : eqPresetChips) {
                                chip.setTextColor(cTextMuted);
                                chip.setBackground(roundRect(cSurfaceAlt, 18, cBorder, 0));
                            }
                        }
                    }
                });
                LinearLayout.LayoutParams slLp = new LinearLayout.LayoutParams(dp(44), dp(200));
                slLp.topMargin = dp(4);
                slLp.bottomMargin = dp(4);
                col.addView(slider, slLp);
                eqSliders.add(slider);

                TextView freqTv = new TextView(this);
                freqTv.setText(fLabels10[b]);
                freqTv.setTextSize(10);
                freqTv.setTextColor(cTextMuted);
                freqTv.setGravity(Gravity.CENTER);
                col.addView(freqTv);

                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(dp(44), ViewGroup.LayoutParams.WRAP_CONTENT);
                if (b > 0) clp.leftMargin = dp(2);
                bandsRow10.addView(col, clp);
            }
            bandScroll.addView(bandsRow10);
            eqCard.addView(bandScroll);
        } else {
            LinearLayout bandsRow = new LinearLayout(this);
            bandsRow.setOrientation(LinearLayout.HORIZONTAL);
            bandsRow.setGravity(Gravity.CENTER_VERTICAL);

            short numBands = 5;
            short minMb = -1500;
            short maxMb = 1500;
            int[] defaultFreqs = {60, 230, 910, 3600, 14000};
            if (eq != null) {
                try {
                    numBands = eq.getNumberOfBands();
                    short[] range = eq.getBandLevelRange();
                    minMb = range[0];
                    maxMb = range[1];
                } catch (Exception ignored) {}
            }
            short[] savedBands = prefs.loadEqBands(numBands);

            for (short b = 0; b < numBands; b++) {
                final short bandIdx = b;
                LinearLayout col = new LinearLayout(this);
                col.setOrientation(LinearLayout.VERTICAL);
                col.setGravity(Gravity.CENTER_HORIZONTAL);

                int curLevel = (b < savedBands.length) ? savedBands[b] : 0;
                if (eq != null) {
                    try { curLevel = eq.getBandLevel(b); } catch (Exception ignored) {}
                }

                final TextView valTv = new TextView(this);
                valTv.setText(formatDb(curLevel));
                valTv.setTextSize(11);
                valTv.setTypeface(null, Typeface.BOLD);
                valTv.setTextColor(cPrimary);
                valTv.setGravity(Gravity.CENTER);
                col.addView(valTv);
                eqValueLabels.add(valTv);

                VerticalSlider slider = new VerticalSlider(this);
                slider.setRange(minMb, maxMb);
                slider.setValue(curLevel, false);
                slider.setColors(cBorder, cPrimary, cTextMuted, cPrimary);
                slider.setUiEnabled(eqOn);
                slider.setOnValueChangeListener(new VerticalSlider.OnValueChangeListener() {
                    @Override
                    public void onChanged(int value, boolean fromUser) {
                        valTv.setText(formatDb(value));
                        if (fromUser) {
                            if (musicService != null) {
                                musicService.setBandLevel(bandIdx, (short) value);
                            }
                            for (TextView chip : eqPresetChips) {
                                chip.setTextColor(cTextMuted);
                                chip.setBackground(roundRect(cSurfaceAlt, 18, cBorder, 0));
                            }
                        }
                    }
                });
                LinearLayout.LayoutParams slLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, dp(200));
                slLp.topMargin = dp(4);
                slLp.bottomMargin = dp(4);
                col.addView(slider, slLp);
                eqSliders.add(slider);

                int hz = (b < defaultFreqs.length) ? defaultFreqs[b] : 1000;
                if (eq != null) {
                    try { hz = eq.getCenterFreq(b) / 1000; } catch (Exception ignored) {}
                }
                TextView freqTv = new TextView(this);
                freqTv.setText(hz >= 1000 ? String.format(Locale.US, "%.1fk", hz / 1000.0).replace(".0k", "k") : hz + " Hz");
                freqTv.setTextSize(11);
                freqTv.setTextColor(cTextMuted);
                freqTv.setGravity(Gravity.CENTER);
                col.addView(freqTv);

                bandsRow.addView(col, new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            }
            eqCard.addView(bandsRow);
        }

        LinearLayout eqBtnRow = new LinearLayout(this);
        eqBtnRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rLp.topMargin = dp(14);

        TextView savePresetBtn = new TextView(this);
        savePresetBtn.setText("★ Guardar «Mi ajuste»");
        savePresetBtn.setGravity(Gravity.CENTER);
        savePresetBtn.setTextSize(12);
        savePresetBtn.setTypeface(null, Typeface.BOLD);
        savePresetBtn.setTextColor(cGreen);
        savePresetBtn.setPadding(dp(10), dp(10), dp(10), dp(10));
        savePresetBtn.setBackground(roundRect(cGreenSoft, 14, 0, 0));
        savePresetBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                prefs.saveCustomSavedEq10Bands(prefs.loadEq10Bands());
                if (musicService != null) {
                    musicService.saveCurrentAsCustomPreset();
                } else {
                    prefs.saveCustomSavedEqBands(prefs.loadEqBands(5));
                    prefs.setNamedEqPreset("Mi ajuste");
                }
                Toast.makeText(MainActivity.this, "Guardado como «Mi ajuste» ✓", Toast.LENGTH_SHORT).show();
                renderEqualizerTab();
            }
        });
        eqBtnRow.addView(savePresetBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView resetBtn = new TextView(this);
        resetBtn.setText("Restablecer (0 dB)");
        resetBtn.setGravity(Gravity.CENTER);
        resetBtn.setTextSize(12);
        resetBtn.setTypeface(null, Typeface.BOLD);
        resetBtn.setTextColor(cPrimary);
        resetBtn.setPadding(dp(10), dp(10), dp(10), dp(10));
        resetBtn.setBackground(roundRect(cPrimarySoft, 14, 0, 0));
        LinearLayout.LayoutParams rbLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        rbLp.leftMargin = dp(8);
        resetBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (musicService != null) {
                    musicService.resetEqualizer();
                } else {
                    prefs.saveEqBands(new short[5]);
                    prefs.setBassBoost(0);
                    prefs.setVirtualizer(0);
                    prefs.setReverbPreset((short) 0);
                    prefs.setLoudnessGainMb(0);
                    prefs.setCompressorEnabled(false);
                    prefs.setEqPreset(-1);
                    prefs.setNamedEqPreset("Plano");
                }
                renderEqualizerTab();
            }
        });
        eqBtnRow.addView(resetBtn, rbLp);
        eqCard.addView(eqBtnRow, rLp);
        page.addView(eqCard, cardLp);

        // Tarjeta de Refuerzo de graves (Bass Boost) + Virtualizador 3D
        LinearLayout bassCard = new LinearLayout(this);
        bassCard.setOrientation(LinearLayout.VERTICAL);
        bassCard.setBackground(roundRect(cSurfaceAlt, 18, cBorder, Math.max(1, dp(0.75f))));
        bassCard.setPadding(dp(16), dp(14), dp(16), dp(14));
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bLp.topMargin = dp(14);

        LinearLayout bassRow = new LinearLayout(this);
        bassRow.setOrientation(LinearLayout.HORIZONTAL);
        TextView bassTitle = new TextView(this);
        bassTitle.setText("Refuerzo de graves (Bass Boost)");
        bassTitle.setTextSize(14);
        bassTitle.setTypeface(null, Typeface.BOLD);
        bassTitle.setTextColor(cText);
        bassRow.addView(bassTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        bassValueLabel = new TextView(this);
        int curBass = prefs.getBassBoost();
        bassValueLabel.setText(Math.round(curBass / 10.0f) + "%");
        bassValueLabel.setTextSize(13);
        bassValueLabel.setTypeface(null, Typeface.BOLD);
        bassValueLabel.setTextColor(cPrimary);
        bassRow.addView(bassValueLabel);
        bassCard.addView(bassRow);

        bassSeekBar = new SeekBar(this);
        bassSeekBar.setMax(1000);
        bassSeekBar.setProgress(curBass);
        bassSeekBar.setEnabled(eqOn);
        bassSeekBar.setPadding(dp(8), dp(10), dp(8), dp(10));
        bassSeekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                bassValueLabel.setText(Math.round(progress / 10.0f) + "%");
                if (fromUser && musicService != null) musicService.setBassBoostStrength(progress);
            }
        });
        bassCard.addView(bassSeekBar);

        LinearLayout virtRow = new LinearLayout(this);
        virtRow.setOrientation(LinearLayout.HORIZONTAL);
        virtRow.setPadding(0, dp(8), 0, 0);
        TextView virtTitle = new TextView(this);
        virtTitle.setText("Virtualizador / Espacialización 3D");
        virtTitle.setTextSize(14);
        virtTitle.setTypeface(null, Typeface.BOLD);
        virtTitle.setTextColor(cText);
        virtRow.addView(virtTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final TextView virtVal = new TextView(this);
        int curVirt = prefs.getVirtualizer();
        virtVal.setText(Math.round(curVirt / 10.0f) + "%");
        virtVal.setTextSize(13);
        virtVal.setTypeface(null, Typeface.BOLD);
        virtVal.setTextColor(cPrimary);
        virtRow.addView(virtVal);
        bassCard.addView(virtRow);

        SeekBar virtSeek = new SeekBar(this);
        virtSeek.setMax(1000);
        virtSeek.setProgress(curVirt);
        virtSeek.setEnabled(eqOn);
        virtSeek.setPadding(dp(8), dp(10), dp(8), dp(4));
        virtSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                virtVal.setText(Math.round(progress / 10.0f) + "%");
                if (fromUser) {
                    if (musicService != null) musicService.setVirtualizerStrength(progress);
                    else prefs.setVirtualizer(progress);
                }
            }
        });
        bassCard.addView(virtSeek);
        page.addView(bassCard, bLp);

        // Tarjeta de Filtros: Normalizador de volumen + Compresor + Reverberación
        LinearLayout fxCard = new LinearLayout(this);
        fxCard.setOrientation(LinearLayout.VERTICAL);
        fxCard.setBackground(roundRect(cSurfaceAlt, 18, cBorder, Math.max(1, dp(0.75f))));
        fxCard.setPadding(dp(16), dp(14), dp(16), dp(14));
        LinearLayout.LayoutParams fxLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        fxLp.topMargin = dp(14);

        TextView fxHeading = new TextView(this);
        fxHeading.setText("Filtros de audio");
        fxHeading.setTextSize(15);
        fxHeading.setTypeface(null, Typeface.BOLD);
        fxHeading.setTextColor(cText);
        fxHeading.setPadding(0, 0, 0, dp(8));
        fxCard.addView(fxHeading);

        LinearLayout loudRow = new LinearLayout(this);
        loudRow.setOrientation(LinearLayout.HORIZONTAL);
        TextView loudTitle = new TextView(this);
        loudTitle.setText("Normalizar / Refuerzo de volumen");
        loudTitle.setTextSize(13);
        loudTitle.setTypeface(null, Typeface.BOLD);
        loudTitle.setTextColor(cText);
        loudRow.addView(loudTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final TextView loudVal = new TextView(this);
        int curLoud = prefs.getLoudnessGainMb();
        loudVal.setText("+" + String.format(Locale.US, "%.1f dB", curLoud / 100f));
        loudVal.setTextSize(13);
        loudVal.setTypeface(null, Typeface.BOLD);
        loudVal.setTextColor(cGreen);
        loudRow.addView(loudVal);
        fxCard.addView(loudRow);

        SeekBar loudSeek = new SeekBar(this);
        loudSeek.setMax(1500);
        loudSeek.setProgress(curLoud);
        loudSeek.setEnabled(eqOn);
        loudSeek.setPadding(dp(8), dp(8), dp(8), dp(10));
        loudSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                loudVal.setText("+" + String.format(Locale.US, "%.1f dB", progress / 100f));
                if (fromUser) {
                    if (musicService != null) musicService.setLoudnessGainMb(progress);
                    else prefs.setLoudnessGainMb(progress);
                }
            }
        });
        fxCard.addView(loudSeek);

        LinearLayout compRow = new LinearLayout(this);
        compRow.setOrientation(LinearLayout.HORIZONTAL);
        compRow.setGravity(Gravity.CENTER_VERTICAL);
        compRow.setPadding(0, dp(6), 0, dp(10));
        LinearLayout compTexts = new LinearLayout(this);
        compTexts.setOrientation(LinearLayout.VERTICAL);
        TextView compTitle = new TextView(this);
        compTitle.setText("Compresor dinámico");
        compTitle.setTextSize(13);
        compTitle.setTypeface(null, Typeface.BOLD);
        compTitle.setTextColor(cText);
        compTexts.addView(compTitle);
        TextView compSub = new TextView(this);
        compSub.setText(Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                ? "Equilibra partes suaves y fuertes (limitador suave)"
                : "Requiere Android 9 o superior");
        compSub.setTextSize(11);
        compSub.setTextColor(cTextMuted);
        compTexts.addView(compSub);
        compRow.addView(compTexts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final Switch compSw = new Switch(this);
        compSw.setChecked(prefs.isCompressorEnabled());
        compSw.setEnabled(eqOn && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P);
        compSw.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (musicService != null) musicService.setCompressorEnabled(compSw.isChecked());
                else prefs.setCompressorEnabled(compSw.isChecked());
            }
        });
        compRow.addView(compSw);
        fxCard.addView(compRow);

        TextView revTitle = new TextView(this);
        revTitle.setText("Reverberación (acústica de sala)");
        revTitle.setTextSize(13);
        revTitle.setTypeface(null, Typeface.BOLD);
        revTitle.setTextColor(cText);
        revTitle.setPadding(0, dp(4), 0, dp(8));
        fxCard.addView(revTitle);

        HorizontalScrollView revScroll = new HorizontalScrollView(this);
        revScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout revRow = new LinearLayout(this);
        revRow.setOrientation(LinearLayout.HORIZONTAL);
        String[] revNames = {"Ninguna", "Cuarto peq.", "Cuarto med.", "Cuarto gr.", "Sala media", "Auditorio", "Placa"};
        short curRev = prefs.getReverbPreset();
        for (short r = 0; r < revNames.length; r++) {
            final short rIdx = r;
            TextView rc = makeFilterChip(revNames[r], r == curRev);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.rightMargin = dp(8);
            rc.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (musicService != null) musicService.setReverbPreset(rIdx);
                    else prefs.setReverbPreset(rIdx);
                    renderEqualizerTab();
                }
            });
            revRow.addView(rc, rlp);
        }
        revScroll.addView(revRow);
        fxCard.addView(revScroll);
        page.addView(fxCard, fxLp);

        // Tarjeta de Sincronía de audio (ms) para letras y video
        LinearLayout syncCard = new LinearLayout(this);
        syncCard.setOrientation(LinearLayout.VERTICAL);
        syncCard.setBackground(roundRect(cSurfaceAlt, 18, cBorder, Math.max(1, dp(0.75f))));
        syncCard.setPadding(dp(16), dp(14), dp(16), dp(14));
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sLp.topMargin = dp(14);

        LinearLayout syncHeader = new LinearLayout(this);
        syncHeader.setOrientation(LinearLayout.HORIZONTAL);
        TextView syncTitle = new TextView(this);
        syncTitle.setText("Sincronía de audio (adelanto / atraso)");
        syncTitle.setTextSize(14);
        syncTitle.setTypeface(null, Typeface.BOLD);
        syncTitle.setTextColor(cText);
        syncHeader.addView(syncTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final TextView syncVal = new TextView(this);
        int curDelay = prefs.getAudioDelayMs();
        syncVal.setText((curDelay > 0 ? "+" : "") + curDelay + " ms");
        syncVal.setTextSize(13);
        syncVal.setTypeface(null, Typeface.BOLD);
        syncVal.setTextColor(cPrimary);
        syncHeader.addView(syncVal);
        syncCard.addView(syncHeader);

        final SeekBar syncSeek = new SeekBar(this);
        syncSeek.setMax(1000); // 0 = -500ms, 500 = 0ms, 1000 = +500ms
        syncSeek.setProgress(curDelay + 500);
        syncSeek.setPadding(dp(8), dp(8), dp(8), dp(6));
        syncSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                int ms = progress - 500;
                syncVal.setText((ms > 0 ? "+" : "") + ms + " ms");
                if (fromUser) prefs.setAudioDelayMs(ms);
            }
        });
        syncCard.addView(syncSeek);

        LinearLayout syncBtns = new LinearLayout(this);
        syncBtns.setOrientation(LinearLayout.HORIZONTAL);
        int[] deltas = {-50, 0, 50};
        String[] dLabels = {"-50 ms", "0 ms (Normal)", "+50 ms"};
        for (int i = 0; i < 3; i++) {
            final int d = deltas[i];
            TextView b = new TextView(this);
            b.setText(dLabels[i]);
            b.setGravity(Gravity.CENTER);
            b.setTextSize(12);
            b.setTypeface(null, Typeface.BOLD);
            b.setTextColor(d == 0 ? cPrimary : cText);
            b.setPadding(dp(6), dp(8), dp(6), dp(8));
            b.setBackground(roundRect(cSurface, 12, cBorder, Math.max(1, dp(0.75f))));
            b.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    int next = (d == 0) ? 0 : Math.max(-500, Math.min(500, prefs.getAudioDelayMs() + d));
                    prefs.setAudioDelayMs(next);
                    syncSeek.setProgress(next + 500);
                }
            });
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) blp.leftMargin = dp(8);
            syncBtns.addView(b, blp);
        }
        syncCard.addView(syncBtns);
        page.addView(syncCard, sLp);

        scroll.addView(page);
        contentFrame.addView(scroll);
    }

    private void updateEqStatusLabel() {
        if (eqStatusNote == null) return;
        if (!prefs.isEqEnabled()) {
            eqStatusNote.setText("Apagado · Sonido original del archivo");
        } else if (musicService != null && musicService.getEqualizer() != null) {
            eqStatusNote.setText("Activo · Ecualizador, filtros y sonido 3D");
        } else {
            eqStatusNote.setText("Listo · Se activará al reproducir una canción");
        }
    }

    private String formatDb(int milliBels) {
        float db = milliBels / 100f;
        if (Math.abs(db) < 0.05f) return "0 dB";
        return String.format(Locale.US, "%+.0f", db) + " dB";
    }

    // ---- Mini reproductor y pantalla completa de reproducción ----
    private void updateMiniPlayer() {
        if (miniPlayer == null) return;
        Song current = musicService != null ? musicService.getCurrentSong() : null;
        if (current == null) {
            miniPlayer.setVisibility(View.GONE);
            if (miniLiveBars != null) miniLiveBars.setPlaying(false);
            return;
        }
        miniPlayer.setVisibility(View.VISIBLE);
        miniTitle.setText(current.title);
        boolean playing = musicService.isPlaying();
        String mode = prefs.isOnlyMarked() && !markedIds.isEmpty() ? "Solo marcadas" : "Todas";
        String sleepBadge = "";
        if (musicService.isSleepTimerEndOfTrack()) {
            sleepBadge = " · 🌙 Fin";
        } else if (musicService.getSleepTimerRemainingMs() > 0) {
            sleepBadge = " · 🌙 " + formatMs(musicService.getSleepTimerRemainingMs());
        }
        miniSub.setText((playing ? "● SONANDO · " : "⏸ EN PAUSA · ") + mode + " · " + current.artist + sleepBadge);
        miniSub.setTextColor(playing ? cGreen : cTextMuted);
        miniTopAccent.setBackgroundColor(playing ? cGreen : cPrimary);
        miniIconBox.setBackground(roundRect(playing ? cGreen : cPrimary, 10, 0, 0));
        miniLiveBars.setPlaying(playing);
        miniPlayBtn.setText(playing ? "⏸" : "▶");
        miniPlayBtn.setTextColor(playing ? cGreen : cPrimary);
        miniLocateBtn.setTextColor(playing ? cGreen : cPrimary);
        miniCurTime.setTextColor(playing ? cGreen : cPrimary);

        if (miniArtImage != null) {
            miniArtImage.setVisibility(View.GONE);
            ArtworkLoader.loadInto(this, current, dp(48), miniArtImage, new ArtworkLoader.Callback() {
                @Override
                public void onLoaded(android.graphics.Bitmap bmp) {
                    if (miniArtImage != null) {
                        miniArtImage.setVisibility(bmp != null ? View.VISIBLE : View.GONE);
                        miniArtImage.setAlpha(bmp != null ? 0.55f : 1.0f);
                    }
                }
            });
        }
        updatePlayerProgress();
    }

    private void scrollToCurrentSong() {
        if (musicService == null || musicService.getCurrentSong() == null) return;
        Song current = musicService.getCurrentSong();

        if (activeTab == TAB_MARKED) {
            if (showQueueInMarkedTab) {
                int qIdx = musicService.getCurrentIndex();
                if (qIdx >= 0 && activeListView != null) {
                    activeListView.setSelection(qIdx);
                    return;
                }
            } else {
                List<Song> marked = getMarkedSongs();
                for (int i = 0; i < marked.size(); i++) {
                    if (marked.get(i).id == current.id && activeListView != null) {
                        activeListView.setSelection(i);
                        return;
                    }
                }
            }
        }

        activeTab = TAB_EXPLORE;
        exploreMode = MODE_AUDIO;
        selectedFolderName = null;
        selectedGroupName = null;
        selectedPlaylistId = -1;
        selectedPlaylistName = null;
        searchQuery = "";
        updateBottomNavStyles();
        renderExploreTab();

        final List<Song> displayed = getDisplayedExploreSongs();
        int idx = -1;
        for (int i = 0; i < displayed.size(); i++) {
            if (displayed.get(i).id == current.id) {
                idx = i;
                break;
            }
        }
        final int targetIdx = idx;
        if (targetIdx >= 0 && activeListView != null) {
            activeListView.post(new Runnable() {
                @Override
                public void run() {
                    activeListView.smoothScrollToPositionFromTop(targetIdx, dp(64), 250);
                }
            });
        }
    }

    private void openPlayerDialog() {
        if (musicService == null || musicService.getCurrentSong() == null) return;
        if (playerDialog != null && playerDialog.isShowing()) return;

        playerDialog = new Dialog(this, android.R.style.Theme_DeviceDefault_NoActionBar);
        Window pdw = playerDialog.getWindow();
        if (pdw != null) {
            pdw.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
            pdw.setStatusBarColor(cBg);
            pdw.setNavigationBarColor(cBg);
            View pDecor = pdw.getDecorView();
            int pf = pDecor.getSystemUiVisibility();
            if (prefs.isDarkTheme()) {
                pf &= ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            } else {
                pf |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            }
            pDecor.setSystemUiVisibility(pf);
        }
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(cBg);
        root.setPadding(dp(20), dp(18), dp(20), dp(22));
        dlgRoot = root;
        dlgPaletteSongId = -1L;

        // Barra superior
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        TextView closeBtn = new TextView(this);
        closeBtn.setText("←");
        closeBtn.setTextSize(22);
        closeBtn.setTypeface(null, Typeface.BOLD);
        closeBtn.setTextColor(cText);
        closeBtn.setGravity(Gravity.CENTER);
        closeBtn.setBackground(roundRect(cSurfaceAlt, 20, 0, 0));
        closeBtn.setContentDescription("Cerrar reproductor");
        closeBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                playerDialog.dismiss();
            }
        });
        top.addView(closeBtn, new LinearLayout.LayoutParams(dp(42), dp(42)));

        TextView topTitle = new TextView(this);
        topTitle.setText("Reproduciendo");
        topTitle.setGravity(Gravity.CENTER);
        topTitle.setTextSize(15);
        topTitle.setTypeface(null, Typeface.BOLD);
        topTitle.setTextColor(cTextMuted);
        top.addView(topTitle, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView djBtn = new TextView(this);
        djBtn.setText("🎧 DJ");
        djBtn.setTextSize(12);
        djBtn.setTypeface(null, Typeface.BOLD);
        djBtn.setTextColor(Color.parseColor("#81C995"));
        djBtn.setGravity(Gravity.CENTER);
        djBtn.setBackground(roundRect(Color.parseColor("#1D3D2B"), 16, Color.parseColor("#2E5E42"), Math.max(1, dp(0.75f))));
        djBtn.setPadding(dp(10), dp(7), dp(10), dp(7));
        djBtn.setContentDescription("Modo DJ / Cabina de pedidos");
        LinearLayout.LayoutParams djBtnLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        djBtnLp.rightMargin = dp(8);
        djBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openDjModeDialog();
            }
        });
        top.addView(djBtn, djBtnLp);

        TextView carBtn = new TextView(this);
        carBtn.setText("🚗");
        carBtn.setTextSize(15);
        carBtn.setGravity(Gravity.CENTER);
        carBtn.setBackground(roundRect(cSurfaceAlt, 16, 0, 0));
        carBtn.setPadding(dp(10), dp(7), dp(10), dp(7));
        carBtn.setContentDescription("Modo Auto / Caminar");
        LinearLayout.LayoutParams carBtnLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        carBtnLp.rightMargin = dp(8);
        carBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openCarModeDialog();
            }
        });
        top.addView(carBtn, carBtnLp);

        TextView eqShortcut = new TextView(this);
        eqShortcut.setText("🎚 EQ");
        eqShortcut.setTextSize(13);
        eqShortcut.setTypeface(null, Typeface.BOLD);
        eqShortcut.setTextColor(cPrimary);
        eqShortcut.setPadding(dp(12), dp(8), dp(12), dp(8));
        eqShortcut.setBackground(roundRect(cPrimarySoft, 16, 0, 0));
        eqShortcut.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                playerDialog.dismiss();
                switchTab(TAB_EQ);
            }
        });
        top.addView(eqShortcut);
        root.addView(top);

        // Carátula de álbum con recorte exacto redondeado y gestos táctiles
        final FrameLayout centerArt = new FrameLayout(this);
        FrameLayout artBox = new FrameLayout(this);
        artBox.setBackground(roundRect(cPrimarySoft, 28, 0, 0));
        artBox.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override
            public void getOutline(View view, android.graphics.Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(28));
            }
        });
        artBox.setClipToOutline(true);

        dlgFallbackIcon = new TextView(this);
        dlgFallbackIcon.setText("♫");
        dlgFallbackIcon.setTextSize(72);
        dlgFallbackIcon.setTextColor(cPrimary);
        dlgFallbackIcon.setGravity(Gravity.CENTER);
        artBox.addView(dlgFallbackIcon, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        dlgArtImage = new ImageView(this);
        dlgArtImage.setScaleType(ImageView.ScaleType.CENTER_CROP);
        dlgArtImage.setVisibility(View.GONE);
        artBox.addView(dlgArtImage, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        centerArt.addView(artBox, new FrameLayout.LayoutParams(dp(220), dp(220), Gravity.CENTER));

        // Indicador flotante de gesto (Brillo / Volumen / Adelantar)
        dlgGestureHud = new TextView(this);
        dlgGestureHud.setTextSize(14);
        dlgGestureHud.setTypeface(null, Typeface.BOLD);
        dlgGestureHud.setTextColor(Color.WHITE);
        dlgGestureHud.setPadding(dp(16), dp(9), dp(16), dp(9));
        dlgGestureHud.setBackground(roundRect(0xCC111418, 20, 0, 0));
        dlgGestureHud.setVisibility(View.GONE);
        centerArt.addView(dlgGestureHud, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));

        final android.media.AudioManager am = (android.media.AudioManager) getSystemService(Context.AUDIO_SERVICE);
        final int maxVol = am != null ? am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC) : 15;
        final float[] gestureState = new float[5]; // [0]=startX, [1]=startY, [2]=startVal, [3]=mode(0=none,1=bright,2=vol,3=seek), [4]=targetSeekMs
        centerArt.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View v, android.view.MotionEvent ev) {
                int act = ev.getActionMasked();
                if (act == android.view.MotionEvent.ACTION_DOWN) {
                    gestureState[0] = ev.getX();
                    gestureState[1] = ev.getY();
                    gestureState[3] = 0;
                    return true;
                } else if (act == android.view.MotionEvent.ACTION_MOVE) {
                    float dx = ev.getX() - gestureState[0];
                    float dy = gestureState[1] - ev.getY(); // arriba = positivo
                    if (gestureState[3] == 0) {
                        if (Math.abs(dx) > dp(14) || Math.abs(dy) > dp(14)) {
                            if (Math.abs(dx) > Math.abs(dy)) {
                                gestureState[3] = 3; // Seek horizontal
                                gestureState[2] = musicService != null ? musicService.getCurrentPosition() : 0;
                            } else if (gestureState[0] < v.getWidth() / 2f) {
                                gestureState[3] = 1; // Brillo (izquierda)
                                Window dw = playerDialog != null ? playerDialog.getWindow() : null;
                                float curB = (dw != null && dw.getAttributes().screenBrightness >= 0)
                                        ? dw.getAttributes().screenBrightness : 0.5f;
                                gestureState[2] = curB;
                            } else {
                                gestureState[3] = 2; // Volumen (derecha)
                                gestureState[2] = am != null
                                        ? am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC) : 5;
                            }
                        }
                    }
                    int mode = (int) gestureState[3];
                    if (mode == 1) {
                        float delta = dy / Math.max(1f, v.getHeight() * 0.8f);
                        float nb = Math.max(0.05f, Math.min(1.0f, gestureState[2] + delta));
                        Window dw = playerDialog != null ? playerDialog.getWindow() : null;
                        if (dw != null) {
                            WindowManager.LayoutParams lp = dw.getAttributes();
                            lp.screenBrightness = nb;
                            dw.setAttributes(lp);
                        }
                        dlgGestureHud.setText("☀  Brillo " + Math.round(nb * 100) + "%");
                        dlgGestureHud.setVisibility(View.VISIBLE);
                    } else if (mode == 2 && am != null) {
                        float delta = (dy / Math.max(1f, v.getHeight() * 0.8f)) * maxVol;
                        int nv = Math.max(0, Math.min(maxVol, Math.round(gestureState[2] + delta)));
                        am.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, nv, 0);
                        dlgGestureHud.setText("🔊  Volumen " + Math.round((nv * 100f) / Math.max(1, maxVol)) + "%");
                        dlgGestureHud.setVisibility(View.VISIBLE);
                    } else if (mode == 3 && musicService != null) {
                        int dur = Math.max(1, musicService.getDuration());
                        int deltaMs = Math.round((dx / Math.max(1f, v.getWidth())) * 90_000f);
                        int target = Math.max(0, Math.min(dur, Math.round(gestureState[2]) + deltaMs));
                        gestureState[4] = target;
                        int deltaSec = Math.round(deltaMs / 1000f);
                        String sign = deltaSec >= 0 ? "+" : "";
                        dlgGestureHud.setText((deltaSec >= 0 ? "⏩  " : "⏪  ") + formatMs(target) + " (" + sign + deltaSec + "s)");
                        dlgGestureHud.setVisibility(View.VISIBLE);
                    }
                    return true;
                } else if (act == android.view.MotionEvent.ACTION_UP || act == android.view.MotionEvent.ACTION_CANCEL) {
                    if ((int) gestureState[3] == 3 && musicService != null) {
                        musicService.seekTo(Math.round(gestureState[4]));
                        updatePlayerProgress();
                    }
                    dlgGestureHud.setVisibility(View.GONE);
                    gestureState[3] = 0;
                    return true;
                }
                return false;
            }
        });

        root.addView(centerArt, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Título, botón renombrar y metadatos
        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);

        dlgTitle = new TextView(this);
        dlgTitle.setTextSize(22);
        dlgTitle.setTypeface(null, Typeface.BOLD);
        dlgTitle.setTextColor(cText);
        dlgTitle.setMaxLines(2);
        dlgTitle.setEllipsize(TextUtils.TruncateAt.END);
        titleRow.addView(dlgTitle, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        dlgTranslateBtn = new TextView(this);
        dlgTranslateBtn.setText("🌐 ES");
        dlgTranslateBtn.setTextSize(11);
        dlgTranslateBtn.setTypeface(null, Typeface.BOLD);
        dlgTranslateBtn.setTextColor(cPrimary);
        dlgTranslateBtn.setGravity(Gravity.CENTER);
        dlgTranslateBtn.setPadding(dp(8), dp(8), dp(8), dp(8));
        dlgTranslateBtn.setBackground(roundRect(cPrimarySoft, 14, 0, 0));
        dlgTranslateBtn.setContentDescription("Traducir título al español (opcional)");
        dlgTranslateBtn.setVisibility(View.GONE);
        LinearLayout.LayoutParams trLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(38));
        trLp.leftMargin = dp(6);
        dlgTranslateBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (musicService != null && musicService.getCurrentSong() != null) {
                    toggleTitleTranslationForPlayer(musicService.getCurrentSong());
                }
            }
        });
        titleRow.addView(dlgTranslateBtn, trLp);

        dlgYtBtn = new TextView(this);
        dlgYtBtn.setText("YT");
        dlgYtBtn.setTextSize(11);
        dlgYtBtn.setTypeface(null, Typeface.BOLD);
        dlgYtBtn.setTextColor(cTextMuted);
        dlgYtBtn.setGravity(Gravity.CENTER);
        dlgYtBtn.setPadding(dp(8), dp(8), dp(8), dp(8));
        dlgYtBtn.setBackground(roundRect(cPrimarySoft, 14, 0, 0));
        dlgYtBtn.setContentDescription("Enlace a YouTube y YouTube Music");
        LinearLayout.LayoutParams ytLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(38));
        ytLp.leftMargin = dp(6);
        dlgYtBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (musicService != null && musicService.getCurrentSong() != null) {
                    showYouTubeLinksDialog(musicService.getCurrentSong());
                }
            }
        });
        titleRow.addView(dlgYtBtn, ytLp);

        TextView dlgLyricsBtn = new TextView(this);
        dlgLyricsBtn.setText("📝");
        dlgLyricsBtn.setTextSize(18);
        dlgLyricsBtn.setGravity(Gravity.CENTER);
        dlgLyricsBtn.setBackground(roundRect(cPrimarySoft, 18, 0, 0));
        dlgLyricsBtn.setContentDescription("Letras sincronizadas");
        LinearLayout.LayoutParams lyLp = new LinearLayout.LayoutParams(dp(42), dp(42));
        lyLp.leftMargin = dp(8);
        dlgLyricsBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (musicService != null && musicService.getCurrentSong() != null) {
                    showLyricsDialog(musicService.getCurrentSong());
                }
            }
        });
        titleRow.addView(dlgLyricsBtn, lyLp);

        TextView dlgRenameBtn = new TextView(this);
        dlgRenameBtn.setText("⋮");
        dlgRenameBtn.setTextSize(22);
        dlgRenameBtn.setTypeface(null, Typeface.BOLD);
        dlgRenameBtn.setTextColor(cPrimary);
        dlgRenameBtn.setGravity(Gravity.CENTER);
        dlgRenameBtn.setBackground(roundRect(cPrimarySoft, 18, 0, 0));
        LinearLayout.LayoutParams rnLp = new LinearLayout.LayoutParams(dp(42), dp(42));
        rnLp.leftMargin = dp(10);
        dlgRenameBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (musicService != null && musicService.getCurrentSong() != null) {
                    showSongActionsDialog(musicService.getCurrentSong());
                }
            }
        });
        titleRow.addView(dlgRenameBtn, rnLp);
        root.addView(titleRow);

        dlgTranslationTv = new TextView(this);
        dlgTranslationTv.setTextSize(13);
        dlgTranslationTv.setTypeface(null, Typeface.ITALIC);
        dlgTranslationTv.setTextColor(cGreen);
        dlgTranslationTv.setPadding(0, dp(3), 0, dp(2));
        dlgTranslationTv.setVisibility(View.GONE);
        dlgTranslationTv.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                dlgTranslationShown = false;
                dlgTranslationTv.setVisibility(View.GONE);
                if (dlgTranslateBtn != null) dlgTranslateBtn.setText("🌐 ES");
            }
        });
        root.addView(dlgTranslationTv);

        dlgMeta = new TextView(this);
        dlgMeta.setTextSize(14);
        dlgMeta.setTextColor(cTextMuted);
        dlgMeta.setPadding(0, dp(4), 0, dp(10));
        root.addView(dlgMeta);

        // v4.4: Barra visible de acceso directo a YouTube y YouTube Music
        LinearLayout ytBar = new LinearLayout(this);
        ytBar.setOrientation(LinearLayout.HORIZONTAL);
        ytBar.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams ytBarLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ytBarLp.bottomMargin = dp(12);

        dlgYtOpenBtn = new TextView(this);
        dlgYtOpenBtn.setText("▶ YouTube");
        dlgYtOpenBtn.setTextSize(12);
        dlgYtOpenBtn.setTypeface(null, Typeface.BOLD);
        dlgYtOpenBtn.setGravity(Gravity.CENTER);
        dlgYtOpenBtn.setPadding(dp(10), dp(8), dp(10), dp(8));
        dlgYtOpenBtn.setTextColor(Color.WHITE);
        dlgYtOpenBtn.setBackground(roundRect(Color.parseColor("#CC0000"), 14, 0, 0));
        dlgYtOpenBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Song cur = musicService != null ? musicService.getCurrentSong() : null;
                if (cur == null) return;
                LibraryDb.YtLinkInfo info = (db != null && cur.id > 0) ? db.getYouTubeLink(cur.id) : null;
                if (info != null && info.hasDirectLink() && !info.getBestYouTubeUrl().isEmpty()) {
                    YouTubeLinkHelper.openUrlInPreferredApp(MainActivity.this, info.getBestYouTubeUrl(), false);
                } else {
                    showYouTubeLinksDialog(cur);
                }
            }
        });
        ytBar.addView(dlgYtOpenBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        dlgYtmOpenBtn = new TextView(this);
        dlgYtmOpenBtn.setText("🎵 YT Music");
        dlgYtmOpenBtn.setTextSize(12);
        dlgYtmOpenBtn.setTypeface(null, Typeface.BOLD);
        dlgYtmOpenBtn.setGravity(Gravity.CENTER);
        dlgYtmOpenBtn.setPadding(dp(10), dp(8), dp(10), dp(8));
        dlgYtmOpenBtn.setTextColor(Color.WHITE);
        dlgYtmOpenBtn.setBackground(roundRect(Color.parseColor("#B3261E"), 14, 0, 0));
        LinearLayout.LayoutParams ytmBtnLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        ytmBtnLp.leftMargin = dp(8);
        dlgYtmOpenBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Song cur = musicService != null ? musicService.getCurrentSong() : null;
                if (cur == null) return;
                LibraryDb.YtLinkInfo info = (db != null && cur.id > 0) ? db.getYouTubeLink(cur.id) : null;
                if (info != null && info.hasDirectLink() && !info.getBestYouTubeMusicUrl().isEmpty()) {
                    YouTubeLinkHelper.openUrlInPreferredApp(MainActivity.this, info.getBestYouTubeMusicUrl(), true);
                } else {
                    showYouTubeLinksDialog(cur);
                }
            }
        });
        ytBar.addView(dlgYtmOpenBtn, ytmBtnLp);

        TextView ytCfgBtn = new TextView(this);
        ytCfgBtn.setText("⚙");
        ytCfgBtn.setTextSize(15);
        ytCfgBtn.setTypeface(null, Typeface.BOLD);
        ytCfgBtn.setGravity(Gravity.CENTER);
        ytCfgBtn.setTextColor(Color.WHITE);
        ytCfgBtn.setBackground(roundRect(Color.parseColor("#4DFFFFFF"), 14, 0, 0));
        ytCfgBtn.setContentDescription("Gestionar enlace de YouTube y YT Music");
        LinearLayout.LayoutParams cfgLp = new LinearLayout.LayoutParams(dp(38), dp(34));
        cfgLp.leftMargin = dp(8);
        ytCfgBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Song cur = musicService != null ? musicService.getCurrentSong() : null;
                if (cur != null) showYouTubeLinksDialog(cur);
            }
        });
        ytBar.addView(ytCfgBtn, cfgLp);
        root.addView(ytBar, ytBarLp);

        // Barra de progreso
        dlgSeekBar = new SeekBar(this);
        dlgSeekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onStartTrackingTouch(SeekBar seekBar) { dlgSeeking = true; }
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (fromUser && dlgCurTime != null) {
                    dlgCurTime.setText(formatMs(progress));
                }
            }
            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                dlgSeeking = false;
                if (musicService != null) musicService.seekTo(seekBar.getProgress());
            }
        });
        root.addView(dlgSeekBar);

        LinearLayout times = new LinearLayout(this);
        times.setOrientation(LinearLayout.HORIZONTAL);
        times.setPadding(dp(4), dp(2), dp(4), dp(14));
        dlgCurTime = new TextView(this);
        dlgCurTime.setTextSize(12);
        dlgCurTime.setTextColor(cTextMuted);
        times.addView(dlgCurTime, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        dlgTotTime = new TextView(this);
        dlgTotTime.setTextSize(12);
        dlgTotTime.setTextColor(cTextMuted);
        times.addView(dlgTotTime);
        root.addView(times);

        // Botones grandes de control (con -10s y +10s para adelantar/retroceder fácil)
        LinearLayout ctrls = new LinearLayout(this);
        ctrls.setOrientation(LinearLayout.HORIZONTAL);
        ctrls.setGravity(Gravity.CENTER);
        ctrls.setPadding(0, dp(6), 0, dp(22));

        TextView rew10 = new TextView(this);
        rew10.setText("-10s");
        rew10.setTextSize(12);
        rew10.setTypeface(null, Typeface.BOLD);
        rew10.setTextColor(cTextMuted);
        rew10.setGravity(Gravity.CENTER);
        rew10.setBackground(roundRect(cSurfaceAlt, 22, 0, 0));
        rew10.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (musicService != null) {
                    musicService.seekTo(musicService.getCurrentPosition() - 10000);
                    updatePlayerProgress();
                }
            }
        });
        LinearLayout.LayoutParams r10Lp = new LinearLayout.LayoutParams(dp(44), dp(44));
        r10Lp.rightMargin = dp(10);
        ctrls.addView(rew10, r10Lp);

        TextView prev = new TextView(this);
        prev.setText("⏮");
        prev.setTextSize(24);
        prev.setTextColor(cText);
        prev.setGravity(Gravity.CENTER);
        prev.setBackground(roundRect(cSurfaceAlt, 26, 0, 0));
        prev.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { if (musicService != null) musicService.playPrevious(); }
        });
        ctrls.addView(prev, new LinearLayout.LayoutParams(dp(52), dp(52)));

        dlgPlayBtn = new TextView(this);
        dlgPlayBtn.setText("▶");
        dlgPlayBtn.setTextSize(28);
        dlgPlayBtn.setTextColor(Color.WHITE);
        dlgPlayBtn.setGravity(Gravity.CENTER);
        dlgPlayBtn.setBackground(roundRect(cPrimary, 36, 0, 0));
        LinearLayout.LayoutParams playLp = new LinearLayout.LayoutParams(dp(72), dp(72));
        playLp.leftMargin = dp(14);
        playLp.rightMargin = dp(14);
        dlgPlayBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { if (musicService != null) musicService.togglePlayPause(); }
        });
        ctrls.addView(dlgPlayBtn, playLp);

        TextView next = new TextView(this);
        next.setText("⏭");
        next.setTextSize(24);
        next.setTextColor(cText);
        next.setGravity(Gravity.CENTER);
        next.setBackground(roundRect(cSurfaceAlt, 26, 0, 0));
        next.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { if (musicService != null) musicService.playNext(false); }
        });
        ctrls.addView(next, new LinearLayout.LayoutParams(dp(52), dp(52)));

        TextView fwd10 = new TextView(this);
        fwd10.setText("+10s");
        fwd10.setTextSize(12);
        fwd10.setTypeface(null, Typeface.BOLD);
        fwd10.setTextColor(cTextMuted);
        fwd10.setGravity(Gravity.CENTER);
        fwd10.setBackground(roundRect(cSurfaceAlt, 22, 0, 0));
        fwd10.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (musicService != null) {
                    musicService.seekTo(musicService.getCurrentPosition() + 10000);
                    updatePlayerProgress();
                }
            }
        });
        LinearLayout.LayoutParams f10Lp = new LinearLayout.LayoutParams(dp(44), dp(44));
        f10Lp.leftMargin = dp(10);
        ctrls.addView(fwd10, f10Lp);
        root.addView(ctrls);

        // Controles rápidos Bloque 2: Velocidad | Temporizador dormir | Transición / Gapless
        LinearLayout quickRow = new LinearLayout(this);
        quickRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams qrLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        qrLp.bottomMargin = dp(10);

        dlgSpeedBtn = makeModeToggle();
        dlgSpeedBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showSpeedDialog();
            }
        });
        quickRow.addView(dlgSpeedBtn, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        dlgSleepBtn = makeModeToggle();
        LinearLayout.LayoutParams slLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        slLp.leftMargin = dp(8);
        slLp.rightMargin = dp(8);
        dlgSleepBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showSleepTimerDialog();
            }
        });
        quickRow.addView(dlgSleepBtn, slLp);

        dlgCrossfadeBtn = makeModeToggle();
        dlgCrossfadeBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showCrossfadeDialog();
            }
        });
        quickRow.addView(dlgCrossfadeBtn, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        root.addView(quickRow, qrLp);

        // Modos: Solo marcadas | Repetir | Aleatorio
        LinearLayout modes = new LinearLayout(this);
        modes.setOrientation(LinearLayout.HORIZONTAL);

        dlgOnlyMarkedBtn = makeModeToggle();
        dlgOnlyMarkedBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                boolean nextMode = !prefs.isOnlyMarked();
                prefs.setOnlyMarked(nextMode);
                if (musicService != null) {
                    musicService.syncQueueWithoutInterrupt(buildEffectiveQueue());
                }
                updatePlayerDialogContent();
            }
        });
        modes.addView(dlgOnlyMarkedBtn, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        dlgRepeatBtn = makeModeToggle();
        LinearLayout.LayoutParams repLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        repLp.leftMargin = dp(8);
        repLp.rightMargin = dp(8);
        dlgRepeatBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                int r = (prefs.getRepeatMode() + 1) % 3;
                prefs.setRepeatMode(r);
                updatePlayerDialogContent();
            }
        });
        modes.addView(dlgRepeatBtn, repLp);

        dlgShuffleBtn = makeModeToggle();
        dlgShuffleBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                prefs.setShuffle(!prefs.isShuffle());
                updatePlayerDialogContent();
            }
        });
        modes.addView(dlgShuffleBtn, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        root.addView(modes);

        // v3.0 — Bucle A–B | Marcadores con nota | Recortar / Tono
        LinearLayout v3Row = new LinearLayout(this);
        v3Row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams v3Lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        v3Lp.topMargin = dp(8);

        dlgAbBtn = makeModeToggle();
        dlgAbBtn.setText("A–B");
        dlgAbBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (musicService == null) return;
                String msg = musicService.toggleLoopAB();
                Toast.makeText(MainActivity.this, msg, Toast.LENGTH_SHORT).show();
                updateAbButtonLabel();
            }
        });
        v3Row.addView(dlgAbBtn, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        dlgBookmarksBtn = makeModeToggle();
        dlgBookmarksBtn.setText("🔖 Marcadores");
        dlgBookmarksBtn.setTextColor(cTextMuted);
        dlgBookmarksBtn.setBackground(roundRect(cSurfaceAlt, 14, 0, 0));
        LinearLayout.LayoutParams bmLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        bmLp.leftMargin = dp(8);
        bmLp.rightMargin = dp(8);
        dlgBookmarksBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (musicService != null && musicService.getCurrentSong() != null) {
                    showBookmarksDialog(musicService.getCurrentSong());
                }
            }
        });
        v3Row.addView(dlgBookmarksBtn, bmLp);

        dlgTrimBtn = makeModeToggle();
        dlgTrimBtn.setText("✂ Recortar");
        dlgTrimBtn.setTextColor(cTextMuted);
        dlgTrimBtn.setBackground(roundRect(cSurfaceAlt, 14, 0, 0));
        dlgTrimBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (musicService != null && musicService.getCurrentSong() != null) {
                    showTrimDialog(musicService.getCurrentSong());
                }
            }
        });
        v3Row.addView(dlgTrimBtn, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        root.addView(v3Row, v3Lp);

        playerDialog.setContentView(root);
        updatePlayerDialogContent();
        playerDialog.show();
    }

    private TextView makeModeToggle() {
        TextView tv = new TextView(this);
        tv.setGravity(Gravity.CENTER);
        tv.setTextSize(12);
        tv.setTypeface(null, Typeface.BOLD);
        tv.setPadding(dp(8), dp(11), dp(8), dp(11));
        tv.setSingleLine(true);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        return tv;
    }

    private TextView makeQuickActionPill(String label, int bg, int fg) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextSize(12);
        tv.setTypeface(null, Typeface.BOLD);
        tv.setTextColor(fg);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(11), dp(6), dp(11), dp(6));
        tv.setBackground(roundRect(bg, 14, cBorder, Math.max(1, dp(0.6f))));
        return tv;
    }

    private LinearLayout.LayoutParams makeQuickLp(int rightMarginPx) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = rightMarginPx;
        return lp;
    }

    private void applyDynamicPlayerTheme(Song song, android.graphics.Bitmap art) {
        if (dlgRoot == null || playerDialog == null || !playerDialog.isShowing() || song == null) return;
        if (dlgPaletteSongId == song.id) return;
        dlgPaletteSongId = song.id;

        PaletteHelper.ThemeColors tc = PaletteHelper.extractFromBitmap(art);
        Window pdw = playerDialog.getWindow();
        if (tc == null) {
            dlgRoot.setBackgroundColor(cBg);
            if (dlgTitle != null) dlgTitle.setTextColor(cText);
            if (dlgMeta != null) dlgMeta.setTextColor(cTextMuted);
            if (dlgCurTime != null) dlgCurTime.setTextColor(cTextMuted);
            if (dlgTotTime != null) dlgTotTime.setTextColor(cTextMuted);
            if (dlgPlayBtn != null) dlgPlayBtn.setBackground(roundRect(cPrimary, 36, 0, 0));
            if (Build.VERSION.SDK_INT >= 21 && dlgSeekBar != null) {
                dlgSeekBar.setProgressTintList(android.content.res.ColorStateList.valueOf(cPrimary));
                dlgSeekBar.setThumbTintList(android.content.res.ColorStateList.valueOf(cPrimary));
            }
            if (pdw != null && Build.VERSION.SDK_INT >= 21) {
                pdw.setStatusBarColor(cBg);
                pdw.setNavigationBarColor(cBg);
                View pDecor = pdw.getDecorView();
                int pf = pDecor.getSystemUiVisibility();
                if (prefs.isDarkTheme()) pf &= ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                else pf |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                pDecor.setSystemUiVisibility(pf);
            }
            return;
        }

        android.graphics.drawable.GradientDrawable gd = new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{tc.topColor, tc.midColor, tc.bottomColor});
        dlgRoot.setBackground(gd);

        if (dlgTitle != null) dlgTitle.setTextColor(Color.WHITE);
        if (dlgMeta != null) dlgMeta.setTextColor(Color.parseColor("#C9D1D9"));
        if (dlgCurTime != null) dlgCurTime.setTextColor(Color.parseColor("#B6C0CC"));
        if (dlgTotTime != null) dlgTotTime.setTextColor(Color.parseColor("#B6C0CC"));
        if (dlgPlayBtn != null) {
            dlgPlayBtn.setBackground(roundRect(tc.accentColor, 36, 0, 0));
        }
        if (Build.VERSION.SDK_INT >= 21 && dlgSeekBar != null) {
            dlgSeekBar.setProgressTintList(android.content.res.ColorStateList.valueOf(tc.accentColor));
            dlgSeekBar.setThumbTintList(android.content.res.ColorStateList.valueOf(Color.WHITE));
            dlgSeekBar.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(0x44FFFFFF));
        }
        if (pdw != null && Build.VERSION.SDK_INT >= 21) {
            pdw.setStatusBarColor(tc.topColor);
            pdw.setNavigationBarColor(tc.bottomColor);
            View pDecor = pdw.getDecorView();
            pDecor.setSystemUiVisibility(pDecor.getSystemUiVisibility() & ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
        }
    }

    private void updatePlayerDialogContent() {
        if (playerDialog == null || !playerDialog.isShowing() || musicService == null) return;
        Song s = musicService.getCurrentSong();
        if (s == null) return;
        dlgTitle.setText(s.title);
        updatePlayerYtButton(s);
        if (dlgTranslateBtn != null && dlgTranslationTv != null) {
            boolean showPill = prefs.isTitleTranslatorEnabled()
                    && TitleTranslator.isStrictlyEnglishTitle(s.title, s.artist);
            if (!showPill) {
                dlgTranslateBtn.setVisibility(View.GONE);
                dlgTranslationTv.setVisibility(View.GONE);
                dlgTranslationSongId = -1L;
                dlgTranslationShown = false;
            } else {
                dlgTranslateBtn.setVisibility(View.VISIBLE);
                if (dlgTranslationSongId != s.id) {
                    dlgTranslationSongId = s.id;
                    dlgLastTranslationText = "";
                    dlgTranslationShown = false;
                    dlgTranslationTv.setVisibility(View.GONE);
                    dlgTranslateBtn.setText("🌐 ES");
                } else {
                    dlgTranslateBtn.setText(dlgTranslationShown ? "ES ✓" : "🌐 ES");
                    dlgTranslationTv.setVisibility(dlgTranslationShown && !dlgLastTranslationText.isEmpty() ? View.VISIBLE : View.GONE);
                }
            }
        }
        String extTag = !s.extension.isEmpty() ? " · " + s.extension.toUpperCase(Locale.ROOT) : "";
        String engTag = musicService.isUsingVlcEngine() ? " · LibVLC" : "";
        String rgTag = "";
        if (prefs.getReplayGainMode() != Prefs.RG_OFF) {
            float db = musicService.getActiveReplayGainDb();
            if (Math.abs(db) >= 0.1f) {
                rgTag = String.format(Locale.US, " · RG %+.1fdB", db);
            }
        }
        dlgMeta.setText(s.artist + " · " + s.album + extTag + engTag + rgTag);
        dlgPlayBtn.setText(musicService.isPlaying() ? "⏸" : "▶");

        if (dlgArtImage != null && dlgFallbackIcon != null) {
            final Song fSong = s;
            android.graphics.Bitmap exactHd = ArtworkLoader.getExactCached(s, ArtworkLoader.BUCKET_LARGE);
            if (exactHd != null) {
                dlgArtImage.setTag(null);
                dlgArtImage.setImageBitmap(exactHd);
                dlgArtImage.setVisibility(View.VISIBLE);
                dlgFallbackIcon.setVisibility(View.GONE);
                applyDynamicPlayerTheme(s, exactHd);
            } else {
                android.graphics.Bitmap quickThumb = ArtworkLoader.getCached(s, ArtworkLoader.BUCKET_SMALL);
                if (quickThumb != null) {
                    dlgArtImage.setImageBitmap(quickThumb);
                    dlgArtImage.setVisibility(View.VISIBLE);
                    dlgFallbackIcon.setVisibility(View.GONE);
                    applyDynamicPlayerTheme(s, quickThumb);
                } else {
                    dlgArtImage.setVisibility(View.GONE);
                    dlgFallbackIcon.setVisibility(View.VISIBLE);
                    applyDynamicPlayerTheme(s, null);
                }
                ArtworkLoader.loadInto(this, s, ArtworkLoader.BUCKET_LARGE, true, dlgArtImage, new ArtworkLoader.Callback() {
                    @Override
                    public void onLoaded(android.graphics.Bitmap bmp) {
                        if (dlgArtImage != null && dlgFallbackIcon != null) {
                            dlgArtImage.setVisibility(bmp != null ? View.VISIBLE : View.GONE);
                            dlgFallbackIcon.setVisibility(bmp != null ? View.GONE : View.VISIBLE);
                        }
                        if (musicService != null && musicService.getCurrentSong() != null
                                && musicService.getCurrentSong().id == fSong.id) {
                            dlgPaletteSongId = -1L;
                            applyDynamicPlayerTheme(fSong, bmp);
                        }
                    }
                });
            }
        }

        if (dlgSpeedBtn != null) {
            float spd = musicService.getPlaybackSpeed();
            boolean customSpd = Math.abs(spd - 1.0f) > 0.02f;
            dlgSpeedBtn.setText("⚡ " + formatSpeed(spd));
            dlgSpeedBtn.setTextColor(customSpd ? cPrimary : cTextMuted);
            dlgSpeedBtn.setBackground(roundRect(customSpd ? cPrimarySoft : cSurfaceAlt, 14, 0, 0));
        }

        if (dlgCrossfadeBtn != null) {
            int cf = musicService.getCrossfadeSeconds();
            dlgCrossfadeBtn.setText(cf > 0 ? "⇄ Fundido " + cf + "s" : "⇄ Sin pausas");
            dlgCrossfadeBtn.setTextColor(cf > 0 ? cGreen : cTextMuted);
            dlgCrossfadeBtn.setBackground(roundRect(cf > 0 ? cGreenSoft : cSurfaceAlt, 14, 0, 0));
        }

        updateSleepButtonLabel();
        updateAbButtonLabel();

        boolean onlyM = prefs.isOnlyMarked();
        dlgOnlyMarkedBtn.setText(onlyM ? "✓ Solo marcadas" : "Todas");
        dlgOnlyMarkedBtn.setTextColor(onlyM ? cPrimary : cTextMuted);
        dlgOnlyMarkedBtn.setBackground(roundRect(onlyM ? cPrimarySoft : cSurfaceAlt, 14, 0, 0));

        int rep = prefs.getRepeatMode();
        String repLabel = rep == Prefs.REPEAT_ONE ? "↻ Repetir 1" : (rep == Prefs.REPEAT_ALL ? "↻ Repetir" : "↻ No repetir");
        dlgRepeatBtn.setText(repLabel);
        dlgRepeatBtn.setTextColor(rep != Prefs.REPEAT_OFF ? cPrimary : cTextMuted);
        dlgRepeatBtn.setBackground(roundRect(rep != Prefs.REPEAT_OFF ? cPrimarySoft : cSurfaceAlt, 14, 0, 0));

        boolean sh = prefs.isShuffle();
        dlgShuffleBtn.setText("⇄ Aleatorio");
        dlgShuffleBtn.setTextColor(sh ? cPrimary : cTextMuted);
        dlgShuffleBtn.setBackground(roundRect(sh ? cPrimarySoft : cSurfaceAlt, 14, 0, 0));

        updatePlayerProgress();
    }

    private void updateAbButtonLabel() {
        if (dlgAbBtn == null || musicService == null) return;
        int a = musicService.getLoopA();
        int b = musicService.getLoopB();
        if (a >= 0 && b > a) {
            dlgAbBtn.setText("🔁 " + formatMs(a) + "–" + formatMs(b));
            dlgAbBtn.setTextColor(cGreen);
            dlgAbBtn.setBackground(roundRect(cGreenSoft, 14, 0, 0));
        } else if (a >= 0) {
            dlgAbBtn.setText("A " + formatMs(a) + " → B?");
            dlgAbBtn.setTextColor(cPrimary);
            dlgAbBtn.setBackground(roundRect(cPrimarySoft, 14, 0, 0));
        } else {
            dlgAbBtn.setText("A–B");
            dlgAbBtn.setTextColor(cTextMuted);
            dlgAbBtn.setBackground(roundRect(cSurfaceAlt, 14, 0, 0));
        }
    }

    private String formatSpeed(float spd) {
        if (Math.abs(spd - Math.round(spd)) < 0.01f) {
            return String.format(Locale.US, "%.0fx", spd);
        }
        if (Math.abs(spd * 10f - Math.round(spd * 10f)) < 0.01f) {
            return String.format(Locale.US, "%.1fx", spd);
        }
        return String.format(Locale.US, "%.2fx", spd);
    }

    private void updateSleepButtonLabel() {
        if (dlgSleepBtn == null || musicService == null) return;
        boolean eot = musicService.isSleepTimerEndOfTrack();
        long rem = musicService.getSleepTimerRemainingMs();
        if (eot) {
            dlgSleepBtn.setText("🌙 Fin canción");
            dlgSleepBtn.setTextColor(cPrimary);
            dlgSleepBtn.setBackground(roundRect(cPrimarySoft, 14, 0, 0));
        } else if (rem > 0) {
            dlgSleepBtn.setText("🌙 " + formatMs(rem));
            dlgSleepBtn.setTextColor(cPrimary);
            dlgSleepBtn.setBackground(roundRect(cPrimarySoft, 14, 0, 0));
        } else {
            dlgSleepBtn.setText("🌙 Dormir");
            dlgSleepBtn.setTextColor(cTextMuted);
            dlgSleepBtn.setBackground(roundRect(cSurfaceAlt, 14, 0, 0));
        }
    }

    private void updatePlayerProgress() {
        if (musicService == null) return;
        Song cur = musicService.getCurrentSong();
        if (cur == null) return;

        int dur = Math.max(musicService.getDuration(), (int) cur.durationMs);
        int pos = Math.max(0, Math.min(musicService.getCurrentPosition(), Math.max(1, dur)));
        String posText = formatMs(pos);
        String durText = formatMs(dur);

        // Actualiza el mini-reproductor siempre visible
        if (miniSeekBar != null && !miniSeeking) {
            miniSeekBar.setMax(Math.max(1, dur));
            miniSeekBar.setProgress(pos);
            miniCurTime.setText(posText);
            miniTotTime.setText(durText);
        }

        // Actualiza el badge del temporizador en mini-reproductor
        if (miniSub != null) {
            boolean playing = musicService.isPlaying();
            String mode = prefs.isOnlyMarked() && !markedIds.isEmpty() ? "Solo marcadas" : "Todas";
            String sleepBadge = "";
            if (musicService.isSleepTimerEndOfTrack()) {
                sleepBadge = " · 🌙 Fin";
            } else if (musicService.getSleepTimerRemainingMs() > 0) {
                sleepBadge = " · 🌙 " + formatMs(musicService.getSleepTimerRemainingMs());
            }
            miniSub.setText((playing ? "● SONANDO · " : "⏸ EN PAUSA · ") + mode + " · " + cur.artist + sleepBadge);
        }

        // Actualiza el diálogo de pantalla completa si está abierto
        if (playerDialog != null && playerDialog.isShowing()) {
            if (!dlgSeeking) {
                dlgSeekBar.setMax(Math.max(1, dur));
                dlgSeekBar.setProgress(pos);
                dlgCurTime.setText(posText);
                dlgTotTime.setText(durText);
            }
            updateSleepButtonLabel();
            updateAbButtonLabel();
        }
        updateCarModeContent(cur, posText, durText);
        updateDjModeContent(cur, pos, dur, posText, durText);
        maybeAutoFetchLyricsOnPlay(cur);

        // Actualiza el tiempo en vivo directamente en la fila de la canción que suena
        if (activePlayingRowTimeTv != null && activePlayingRowSongId == cur.id) {
            activePlayingRowTimeTv.setText(posText + " / " + durText + activePlayingRowExtra);
        }

        if (lyricsDialog != null && lyricsDialog.isShowing()) {
            updateLiveLyricsHighlight(pos, cur.id);
        }
    }

    private void showSpeedDialog() {
        if (musicService == null) return;
        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(20), dp(20), dp(16));
        box.setBackground(roundRect(cSurface, 18, cBorder, Math.max(1, dp(0.75f))));

        TextView title = new TextView(this);
        title.setText("Velocidad de reproducción");
        title.setTextSize(18);
        title.setTypeface(null, Typeface.BOLD);
        title.setTextColor(cText);
        box.addView(title);

        TextView hint = new TextView(this);
        hint.setText("Cambia la velocidad manteniendo el tono natural de la voz (0.25x a 4x).");
        hint.setTextSize(12);
        hint.setTextColor(cTextMuted);
        hint.setPadding(0, dp(4), 0, dp(12));
        box.addView(hint);

        final TextView valueTv = new TextView(this);
        valueTv.setText(formatSpeed(musicService.getPlaybackSpeed()));
        valueTv.setTextSize(26);
        valueTv.setTypeface(null, Typeface.BOLD);
        valueTv.setTextColor(cPrimary);
        valueTv.setGravity(Gravity.CENTER);
        valueTv.setPadding(0, dp(4), 0, dp(8));
        box.addView(valueTv);

        // Barra continua de 0.25x (25) a 4.00x (400) en pasos de 0.05x
        final SeekBar sb = new SeekBar(this);
        sb.setMax(75); // (4.00 - 0.25) / 0.05 = 75
        int curStep = Math.round((musicService.getPlaybackSpeed() - 0.25f) / 0.05f);
        sb.setProgress(Math.max(0, Math.min(75, curStep)));
        sb.getProgressDrawable().setColorFilter(cPrimary, PorterDuff.Mode.SRC_IN);
        sb.getThumb().setColorFilter(cPrimary, PorterDuff.Mode.SRC_IN);
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                float spd = 0.25f + progress * 0.05f;
                valueTv.setText(formatSpeed(spd));
                if (fromUser && musicService != null) {
                    musicService.setPlaybackSpeed(spd);
                    updatePlayerDialogContent();
                }
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });
        box.addView(sb);

        float[] presets = new float[]{0.25f, 0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f, 3.0f, 4.0f};
        for (int rowIdx = 0; rowIdx < 3; rowIdx++) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.topMargin = dp(8);
            for (int col = 0; col < 3; col++) {
                final float p = presets[rowIdx * 3 + col];
                boolean isSel = Math.abs(musicService.getPlaybackSpeed() - p) < 0.02f;
                TextView btn = new TextView(this);
                btn.setText(formatSpeed(p));
                btn.setGravity(Gravity.CENTER);
                btn.setTextSize(13);
                btn.setTypeface(null, Typeface.BOLD);
                btn.setTextColor(isSel ? Color.WHITE : cText);
                btn.setPadding(dp(8), dp(11), dp(8), dp(11));
                btn.setBackground(roundRect(isSel ? cPrimary : cSurfaceAlt, 12, 0, 0));
                btn.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        musicService.setPlaybackSpeed(p);
                        updatePlayerDialogContent();
                        dlg.dismiss();
                    }
                });
                LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                if (col > 0) blp.leftMargin = dp(8);
                row.addView(btn, blp);
            }
            box.addView(row, rlp);
        }

        TextView close = new TextView(this);
        close.setText("Listo");
        close.setGravity(Gravity.CENTER);
        close.setTextSize(14);
        close.setTypeface(null, Typeface.BOLD);
        close.setTextColor(cPrimary);
        close.setPadding(dp(12), dp(14), dp(12), dp(4));
        close.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); }
        });
        box.addView(close);

        showRoundedDialog(dlg, box);
    }

    private void showSleepTimerDialog() {
        if (musicService == null) return;
        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(20), dp(20), dp(14));
        box.setBackground(roundRect(cSurface, 18, cBorder, Math.max(1, dp(0.75f))));

        TextView title = new TextView(this);
        title.setText("Temporizador para dormir");
        title.setTextSize(18);
        title.setTypeface(null, Typeface.BOLD);
        title.setTextColor(cText);
        box.addView(title);

        TextView status = new TextView(this);
        if (musicService.isSleepTimerEndOfTrack()) {
            status.setText("Activo: se detendrá al terminar esta canción.");
            status.setTextColor(cPrimary);
        } else if (musicService.getSleepTimerRemainingMs() > 0) {
            status.setText("Activo: se apaga en " + formatMs(musicService.getSleepTimerRemainingMs()) + " (con bajada suave).");
            status.setTextColor(cPrimary);
        } else {
            status.setText("Elige en cuánto tiempo apagar la música suavemente.");
            status.setTextColor(cTextMuted);
        }
        status.setTextSize(12);
        status.setPadding(0, dp(4), 0, dp(12));
        box.addView(status);

        int[] mins = new int[]{15, 30, 45, 60};
        for (final int m : mins) {
            box.addView(makeMenuRow("🌙  " + m + " minutos", cText, new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    musicService.startSleepTimerMinutes(m);
                    updatePlayerDialogContent();
                    updateMiniPlayer();
                    Toast.makeText(MainActivity.this, "Temporizador activado: " + m + " min", Toast.LENGTH_SHORT).show();
                    dlg.dismiss();
                }
            }));
        }

        box.addView(makeMenuRow("⏱  Personalizado (elegir minutos)…", cPrimary, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dlg.dismiss();
                showCustomSleepDialog();
            }
        }));

        box.addView(makeMenuRow("🎵  Al terminar la canción actual", cText, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                musicService.startSleepTimerEndOfTrack();
                updatePlayerDialogContent();
                updateMiniPlayer();
                Toast.makeText(MainActivity.this, "Se detendrá al terminar la canción", Toast.LENGTH_SHORT).show();
                dlg.dismiss();
            }
        }));

        if (musicService.isSleepTimerEndOfTrack() || musicService.getSleepTimerRemainingMs() > 0) {
            box.addView(makeMenuRow("✕  Desactivar temporizador", Color.parseColor("#D93025"), new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    musicService.cancelSleepTimer();
                    updatePlayerDialogContent();
                    updateMiniPlayer();
                    Toast.makeText(MainActivity.this, "Temporizador desactivado", Toast.LENGTH_SHORT).show();
                    dlg.dismiss();
                }
            }));
        }

        TextView close = new TextView(this);
        close.setText("Cerrar");
        close.setGravity(Gravity.CENTER);
        close.setTextSize(14);
        close.setTypeface(null, Typeface.BOLD);
        close.setTextColor(cTextMuted);
        close.setPadding(dp(12), dp(10), dp(12), dp(4));
        close.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); }
        });
        box.addView(close);

        showRoundedDialog(dlg, box);
    }

    private void showCustomSleepDialog() {
        if (musicService == null) return;
        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(20), dp(20), dp(16));
        box.setBackground(roundRect(cSurface, 18, cBorder, Math.max(1, dp(0.75f))));

        TextView title = new TextView(this);
        title.setText("Minutos para dormir");
        title.setTextSize(18);
        title.setTypeface(null, Typeface.BOLD);
        title.setTextColor(cText);
        box.addView(title);

        final EditText input = new EditText(this);
        input.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        input.setHint("Ej: 20");
        input.setText("20");
        input.setTextColor(cText);
        input.setHintTextColor(cTextMuted);
        input.setPadding(dp(14), dp(12), dp(14), dp(12));
        input.setBackground(roundRect(cSurfaceAlt, 12, cBorder, Math.max(1, dp(1))));
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ilp.topMargin = dp(12);
        ilp.bottomMargin = dp(14);
        box.addView(input, ilp);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        TextView cancel = new TextView(this);
        cancel.setText("Cancelar");
        cancel.setGravity(Gravity.CENTER);
        cancel.setTextSize(14);
        cancel.setTypeface(null, Typeface.BOLD);
        cancel.setTextColor(cTextMuted);
        cancel.setPadding(dp(12), dp(12), dp(12), dp(12));
        cancel.setBackground(roundRect(cSurfaceAlt, 12, 0, 0));
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); }
        });
        actions.addView(cancel, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView ok = new TextView(this);
        ok.setText("Activar");
        ok.setGravity(Gravity.CENTER);
        ok.setTextSize(14);
        ok.setTypeface(null, Typeface.BOLD);
        ok.setTextColor(Color.WHITE);
        ok.setPadding(dp(12), dp(12), dp(12), dp(12));
        ok.setBackground(roundRect(cPrimary, 12, 0, 0));
        LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        olp.leftMargin = dp(10);
        ok.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                try {
                    int min = Integer.parseInt(input.getText().toString().trim());
                    if (min < 1) min = 1;
                    if (min > 600) min = 600;
                    musicService.startSleepTimerMinutes(min);
                    updatePlayerDialogContent();
                    updateMiniPlayer();
                    Toast.makeText(MainActivity.this, "Temporizador activado: " + min + " min", Toast.LENGTH_SHORT).show();
                    dlg.dismiss();
                } catch (Exception e) {
                    Toast.makeText(MainActivity.this, "Escribe un número de minutos válido", Toast.LENGTH_SHORT).show();
                }
            }
        });
        actions.addView(ok, olp);
        box.addView(actions);

        showRoundedDialog(dlg, box);
    }

    private void showCrossfadeDialog() {
        if (musicService == null) return;
        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(20), dp(20), dp(14));
        box.setBackground(roundRect(cSurface, 18, cBorder, Math.max(1, dp(0.75f))));

        TextView title = new TextView(this);
        title.setText("Transición entre canciones");
        title.setTextSize(18);
        title.setTypeface(null, Typeface.BOLD);
        title.setTextColor(cText);
        box.addView(title);

        TextView hint = new TextView(this);
        hint.setText("0 s = Apagado (Reproducción sin pausas / Gapless).\n1 a 12 s = Fundido cruzado suave entre canciones.");
        hint.setTextSize(12);
        hint.setTextColor(cTextMuted);
        hint.setPadding(0, dp(4), 0, dp(10));
        box.addView(hint);

        final TextView valueTv = new TextView(this);
        int curCf = musicService.getCrossfadeSeconds();
        valueTv.setText(curCf == 0 ? "0 s (Sin pausas)" : curCf + " s (Fundido cruzado)");
        valueTv.setTextSize(18);
        valueTv.setTypeface(null, Typeface.BOLD);
        valueTv.setTextColor(cGreen);
        valueTv.setGravity(Gravity.CENTER);
        valueTv.setPadding(0, dp(4), 0, dp(8));
        box.addView(valueTv);

        final SeekBar sb = new SeekBar(this);
        sb.setMax(12);
        sb.setProgress(Math.max(0, Math.min(12, curCf)));
        sb.getProgressDrawable().setColorFilter(cGreen, PorterDuff.Mode.SRC_IN);
        sb.getThumb().setColorFilter(cGreen, PorterDuff.Mode.SRC_IN);
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                valueTv.setText(progress == 0 ? "0 s (Sin pausas)" : progress + " s (Fundido cruzado)");
                if (fromUser && musicService != null) {
                    musicService.setCrossfadeSeconds(progress);
                    updatePlayerDialogContent();
                }
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });
        box.addView(sb);

        int[] presets = new int[]{0, 2, 4, 6, 9, 12};
        for (int rowIdx = 0; rowIdx < 2; rowIdx++) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.topMargin = dp(8);
            for (int col = 0; col < 3; col++) {
                final int sec = presets[rowIdx * 3 + col];
                boolean isSel = curCf == sec;
                TextView btn = new TextView(this);
                btn.setText(sec == 0 ? "0s Sin pausas" : sec + " s");
                btn.setGravity(Gravity.CENTER);
                btn.setTextSize(12);
                btn.setTypeface(null, Typeface.BOLD);
                btn.setTextColor(isSel ? Color.WHITE : cText);
                btn.setPadding(dp(6), dp(11), dp(6), dp(11));
                btn.setBackground(roundRect(isSel ? cGreen : cSurfaceAlt, 12, 0, 0));
                btn.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        musicService.setCrossfadeSeconds(sec);
                        updatePlayerDialogContent();
                        Toast.makeText(MainActivity.this,
                                sec == 0 ? "Modo sin pausas (Gapless) activo" : "Fundido cruzado: " + sec + " s",
                                Toast.LENGTH_SHORT).show();
                        dlg.dismiss();
                    }
                });
                LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                if (col > 0) blp.leftMargin = dp(8);
                row.addView(btn, blp);
            }
            box.addView(row, rlp);
        }

        TextView close = new TextView(this);
        close.setText("Listo");
        close.setGravity(Gravity.CENTER);
        close.setTextSize(14);
        close.setTypeface(null, Typeface.BOLD);
        close.setTextColor(cPrimary);
        close.setPadding(dp(12), dp(14), dp(12), dp(4));
        close.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); }
        });
        box.addView(close);

        showRoundedDialog(dlg, box);
    }

    private String formatMs(long ms) {
        long totalSec = Math.max(0, ms / 1000L);
        long h = totalSec / 3600L;
        long m = (totalSec % 3600L) / 60L;
        long s = totalSec % 60L;
        if (h > 0) {
            return String.format(Locale.US, "%d:%02d:%02d", h, m, s);
        }
        return String.format(Locale.US, "%d:%02d", m, s);
    }

    // ---- Renombrar canción (solo visual dentro de la app, seguro para tu archivo en Files) ----
    private void showRenameDialog(final Song song) {
        if (song == null) return;
        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(20), dp(20), dp(16));
        box.setBackground(roundRect(cSurface, 18, cBorder, Math.max(1, dp(0.75f))));

        TextView heading = new TextView(this);
        heading.setText("Renombrar canción");
        heading.setTextSize(18);
        heading.setTypeface(null, Typeface.BOLD);
        heading.setTextColor(cText);
        box.addView(heading);

        TextView origLabel = new TextView(this);
        origLabel.setText("Original: " + song.originalTitle);
        origLabel.setTextSize(12);
        origLabel.setTextColor(cTextMuted);
        origLabel.setPadding(0, dp(4), 0, dp(10));
        origLabel.setMaxLines(2);
        origLabel.setEllipsize(TextUtils.TruncateAt.END);
        box.addView(origLabel);

        final EditText input = new EditText(this);
        input.setText(song.title);
        input.setSelectAllOnFocus(true);
        input.setSingleLine(true);
        input.setTextSize(15);
        input.setTextColor(cText);
        input.setHintTextColor(cTextMuted);
        input.setHint("Escribe el nuevo nombre");
        input.setPadding(dp(12), dp(10), dp(12), dp(10));
        input.setBackground(roundRect(cSurfaceAlt, 12, cBorder, dp(1)));
        box.addView(input, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView tip = new TextView(this);
        tip.setText("Tip: usa números como «01 - », «02 - » para ordenarlas como quieras. No altera tu archivo en Files.");
        tip.setTextSize(12);
        tip.setTextColor(cTextMuted);
        tip.setPadding(0, dp(8), 0, dp(14));
        tip.setLineSpacing(dp(2), 1f);
        box.addView(tip);

        // Botones
        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);

        TextView cancelBtn = new TextView(this);
        cancelBtn.setText("Cancelar");
        cancelBtn.setTextSize(14);
        cancelBtn.setTypeface(null, Typeface.BOLD);
        cancelBtn.setTextColor(cTextMuted);
        cancelBtn.setPadding(dp(14), dp(10), dp(14), dp(10));
        cancelBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dlg.dismiss();
            }
        });
        btnRow.addView(cancelBtn);

        TextView saveBtn = new TextView(this);
        saveBtn.setText("Guardar");
        saveBtn.setTextSize(14);
        saveBtn.setTypeface(null, Typeface.BOLD);
        saveBtn.setTextColor(Color.WHITE);
        saveBtn.setPadding(dp(18), dp(10), dp(18), dp(10));
        saveBtn.setBackground(roundRect(cPrimary, 18, 0, 0));
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sLp.leftMargin = dp(8);
        saveBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String typed = input.getText().toString().trim();
                if (typed.isEmpty()) {
                    Toast.makeText(MainActivity.this, "Escribe un nombre o toca Restaurar original", Toast.LENGTH_SHORT).show();
                    return;
                }
                hideKeyboard(input);
                dlg.dismiss();
                applySongRename(song, typed);
            }
        });
        btnRow.addView(saveBtn, sLp);
        box.addView(btnRow);

        if (song.isRenamed()) {
            TextView restoreBtn = new TextView(this);
            restoreBtn.setText("↺ Restaurar nombre original");
            restoreBtn.setTextSize(13);
            restoreBtn.setTypeface(null, Typeface.BOLD);
            restoreBtn.setTextColor(cPrimary);
            restoreBtn.setGravity(Gravity.CENTER);
            restoreBtn.setPadding(dp(10), dp(10), dp(10), dp(6));
            LinearLayout.LayoutParams rsLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rsLp.topMargin = dp(8);
            restoreBtn.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    hideKeyboard(input);
                    dlg.dismiss();
                    applySongRename(song, null);
                }
            });
            box.addView(restoreBtn, rsLp);
        }

        dlg.setContentView(box);
        Window dw = dlg.getWindow();
        if (dw != null) {
            dw.setBackgroundDrawableResource(android.R.color.transparent);
            dw.setLayout(Math.min(dp(340), getResources().getDisplayMetrics().widthPixels - dp(32)),
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            dw.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        }
        dlg.show();
        input.requestFocus();
    }

    private void applySongRename(Song target, String newTitle) {
        // v4.2: Capturar la canción inmediatamente debajo y su altura exacta en pantalla desde el adaptador visible
        final boolean canUpdateInPlace = (activeListView != null && activeAdapter instanceof SongAdapter);
        List<Song> visibleList = canUpdateInPlace
                ? new ArrayList<>(((SongAdapter) activeAdapter).items)
                : ((activeTab == TAB_MARKED) ? getMarkedSongs() : getDisplayedExploreSongs());
        long nextSongId = findNextSongId(visibleList, target.id);
        int rowTopPx = findVisibleRowTopPx(activeListView, visibleList, target.id);
        if (rowTopPx < 0) rowTopPx = dp(72);

        pendingScrollSongId = nextSongId;
        pendingScrollSongOffsetPx = rowTopPx;

        boolean restore = (newTitle == null || newTitle.trim().isEmpty()
                || newTitle.trim().equals(target.originalTitle));
        String finalTitle = restore ? target.originalTitle : newTitle.trim();

        prefs.setCustomTitle(target.id, restore ? null : finalTitle);
        if (!restore) {
            prefs.saveCleanHistoryEntry(target.id, target.originalTitle, finalTitle, target.artist);
        }
        if (db != null) db.updateSongTitle(target.id, finalTitle);
        BackupManager.scheduleExternalBackup(this, prefs, db, songById);

        Song canonical = songById.get(target.id);
        if (canonical != null) canonical.title = finalTitle;
        target.title = finalTitle;

        // Reordena al instante si estás en orden A-Z o por Intérprete/Título
        int sm = prefs.getSortMode();
        if (sm == Prefs.SORT_ARTIST_TITLE) {
            java.util.Collections.sort(allSongs, new java.util.Comparator<Song>() {
                @Override
                public int compare(Song a, Song b) {
                    return NameCleaner.compareByArtistThenTitle(a.title, a.artist, b.title, b.artist);
                }
            });
        } else if (sm == Prefs.SORT_NAME) {
            java.util.Collections.sort(allSongs, new java.util.Comparator<Song>() {
                @Override
                public int compare(Song a, Song b) {
                    return Song.compareNatural(a.title, b.title);
                }
            });
        }

        // Actualiza carpetas y cola activa sin cortar la música
        folders = MusicScanner.groupByFolder(allSongs);
        if (musicService != null) {
            Song cur = musicService.getCurrentSong();
            if (cur != null && cur.id == target.id) {
                cur.title = finalTitle;
            }
            if (prefs.isOnlyMarked()) {
                musicService.syncQueueWithoutInterrupt(getMarkedSongs());
            } else {
                musicService.syncQueueWithoutInterrupt(allSongs);
            }
        }

        updateMiniPlayer();
        updatePlayerDialogContent();

        if (canUpdateInPlace) {
            // v4.2: Actualizar la MISMA lista sin destruir el ListView ni disparar robo de foco del buscador
            List<Song> refreshedList = (activeTab == TAB_MARKED) ? getMarkedSongs() : getDisplayedExploreSongs();
            ((SongAdapter) activeAdapter).replaceItems(refreshedList);
            int targetIdx = -1;
            if (nextSongId >= 0) {
                for (int i = 0; i < refreshedList.size(); i++) {
                    if (refreshedList.get(i).id == nextSongId) {
                        targetIdx = i;
                        break;
                    }
                }
            }
            if (targetIdx >= 0) {
                flashSongId = nextSongId;
                activeAdapter.notifyDataSetChanged();
                scheduleScrollListToPosition(activeListView, targetIdx, rowTopPx);
                final long flashCopy = nextSongId;
                uiHandler.postDelayed(new Runnable() {
                    @Override public void run() {
                        if (flashSongId == flashCopy) {
                            flashSongId = -1L;
                            if (activeAdapter != null) activeAdapter.notifyDataSetChanged();
                        }
                    }
                }, 3200);
            } else {
                activeAdapter.notifyDataSetChanged();
            }
            pendingScrollSongId = -1L;
            pendingScrollSongOffsetPx = -1;
        } else {
            refreshCurrentView();
        }
        Toast.makeText(this, restore ? "Nombre original restaurado" : "Nombre guardado ✓ (siguiente marcada)", Toast.LENGTH_SHORT).show();
    }

    // ---- Menú de opciones estilo Google Files (⋮) para cada canción ----
    private void toggleTitleTranslationForPlayer(final Song song) {
        if (song == null || dlgTranslateBtn == null || dlgTranslationTv == null) return;
        if (dlgTranslationSongId == song.id && dlgTranslationShown) {
            dlgTranslationShown = false;
            dlgTranslationTv.setVisibility(View.GONE);
            dlgTranslateBtn.setText("🌐 ES");
            return;
        }
        dlgTranslationSongId = song.id;
        dlgTranslateBtn.setText("…");
        TitleTranslator.translateTitleAsync(this, db, song, new TitleTranslator.Callback() {
            @Override public void onResult(TitleTranslator.Result res) {
                if (playerDialog == null || !playerDialog.isShowing() || dlgTranslationSongId != song.id) return;
                String suffix = "local".equals(res.source) ? " (aprox. sin conexión)" : "";
                dlgLastTranslationText = "ES · «" + res.translated + "»" + suffix;
                dlgTranslationTv.setText(dlgLastTranslationText);
                dlgTranslationTv.setVisibility(View.VISIBLE);
                dlgTranslationShown = true;
                dlgTranslateBtn.setText("ES ✓");
            }
        });
    }

    private void showTitleTranslationDialog(final Song song) {
        if (song == null) return;
        Toast.makeText(this, "Traduciendo título…", Toast.LENGTH_SHORT).show();
        TitleTranslator.translateTitleAsync(this, db, song, new TitleTranslator.Callback() {
            @Override public void onResult(TitleTranslator.Result res) {
                final Dialog dlg = new Dialog(MainActivity.this);
                dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
                LinearLayout box = new LinearLayout(MainActivity.this);
                box.setOrientation(LinearLayout.VERTICAL);
                box.setPadding(dp(20), dp(18), dp(20), dp(14));
                box.setBackground(roundRect(cSurface, 18, cBorder, Math.max(1, dp(0.75f))));

                TextView h = new TextView(MainActivity.this);
                h.setText("🌐 Traducción del título (EN → ES)");
                h.setTextSize(16);
                h.setTypeface(null, Typeface.BOLD);
                h.setTextColor(cText);
                box.addView(h);

                TextView orig = new TextView(MainActivity.this);
                orig.setText(song.title);
                orig.setTextSize(17);
                orig.setTypeface(null, Typeface.BOLD);
                orig.setTextColor(cText);
                orig.setPadding(0, dp(10), 0, dp(4));
                box.addView(orig);

                TextView tr = new TextView(MainActivity.this);
                tr.setText("ES · «" + res.translated + "»");
                tr.setTextSize(16);
                tr.setTypeface(null, Typeface.ITALIC);
                tr.setTextColor(cGreen);
                tr.setPadding(0, dp(2), 0, dp(8));
                box.addView(tr);

                String srcNote = "local".equals(res.source)
                        ? "Traducción aproximada (sin conexión). El título y metadatos originales no se modifican."
                        : "cache".equals(res.source)
                        ? "Guardada localmente (funciona sin conexión). El título original no se modifica."
                        : "Guardada para ver sin conexión la próxima vez. El título original no se modifica.";
                TextView note = new TextView(MainActivity.this);
                note.setText(srcNote);
                note.setTextSize(11);
                note.setTextColor(cTextMuted);
                box.addView(note);

                TextView ok = makeSmallPill("Cerrar", cPrimarySoft, cPrimary);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.topMargin = dp(12);
                ok.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) { dlg.dismiss(); }
                });
                box.addView(ok, lp);
                showRoundedDialog(dlg, box);
            }
        });
    }

    private void showSongActionsDialog(final Song song) {
        if (song == null) return;
        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(18), dp(18), dp(14));
        box.setBackground(roundRect(cSurface, 18, cBorder, Math.max(1, dp(0.75f))));

        TextView heading = new TextView(this);
        heading.setText(song.title);
        heading.setTextSize(16);
        heading.setTypeface(null, Typeface.BOLD);
        heading.setTextColor(cText);
        heading.setMaxLines(2);
        heading.setEllipsize(TextUtils.TruncateAt.END);
        box.addView(heading);

        TextView sub = new TextView(this);
        String extTag = !song.extension.isEmpty() ? " · " + song.extension.toUpperCase(Locale.ROOT) : "";
        sub.setText(song.artist + " · " + song.folder + " · " + song.getFormattedDuration() + extTag);
        sub.setTextSize(12);
        sub.setTextColor(cTextMuted);
        sub.setPadding(0, dp(3), 0, dp(12));
        box.addView(sub);

        if (song.id > 0 && song.path != null && !song.path.startsWith("http://") && !song.path.startsWith("https://")) {
            LibraryDb.YtLinkInfo ytTopInfo = db != null ? db.getYouTubeLink(song.id) : null;
            String ytTopLabel = (ytTopInfo != null && ytTopInfo.hasDirectLink())
                    ? "▶  YouTube / YT Music (enlace ✓)"
                    : (ytTopInfo != null && ytTopInfo.notFound
                        ? "▶  YouTube / YT Music (no aparece)"
                        : "▶  YouTube / YT Music");
            box.addView(makeMenuRow(ytTopLabel, Color.parseColor("#EA4335"), new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    dlg.dismiss();
                    showYouTubeLinksDialog(song);
                }
            }));
        }

        if (prefs.isTitleTranslatorEnabled() && TitleTranslator.isStrictlyEnglishTitle(song.title, song.artist)) {
            box.addView(makeMenuRow("🌐  Traducir título (EN → ES)", cGreen, new View.OnClickListener() {
                @Override public void onClick(View v) {
                    dlg.dismiss();
                    showTitleTranslationDialog(song);
                }
            }));
        }

        box.addView(makeMenuRow(isMarked(song.id) ? "✓  Quitar marca" : "✓  Marcar para reproducir", cPrimary, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dlg.dismiss();
                toggleMark(song.id);
            }
        }));

        box.addView(makeMenuRow("⏭  Reproducir a continuación", cGreen, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dlg.dismiss();
                if (musicService != null) {
                    musicService.playNextInQueue(song);
                    Toast.makeText(MainActivity.this, "Sonará a continuación: " + song.title, Toast.LENGTH_SHORT).show();
                    if (activeTab == TAB_MARKED && showQueueInMarkedTab) renderMarkedTab();
                }
            }
        }));

        box.addView(makeMenuRow("＋  Añadir a la cola", cText, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dlg.dismiss();
                if (musicService != null) {
                    musicService.addToQueue(song);
                    Toast.makeText(MainActivity.this, "Añadida a la cola: " + song.title, Toast.LENGTH_SHORT).show();
                    if (activeTab == TAB_MARKED && showQueueInMarkedTab) renderMarkedTab();
                }
            }
        }));

        box.addView(makeMenuRow("＋  Añadir a lista de reproducción", cText, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dlg.dismiss();
                List<Song> one = new ArrayList<>();
                one.add(song);
                showAddToPlaylistDialog(one);
            }
        }));

        box.addView(makeMenuRow("📤  Compartir archivo con otra app", cGreen, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dlg.dismiss();
                List<Song> one = new ArrayList<>();
                one.add(song);
                shareSongs(one);
            }
        }));

        box.addView(makeMenuRow("🔍  Detalles técnicos del archivo", cText, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dlg.dismiss();
                showSongTechInfoDialog(song);
            }
        }));

        box.addView(makeMenuRow("📝  Letras sincronizadas (.lrc / ID3)", cPrimary, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dlg.dismiss();
                showLyricsDialog(song);
            }
        }));

        if (musicService != null && musicService.getCurrentSong() != null && musicService.getCurrentSong().id == song.id) {
            box.addView(makeMenuRow("🎧  Pista de audio", cText, new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    dlg.dismiss();
                    showAudioTrackDialog();
                }
            }));
        }

        box.addView(makeMenuRow("✎  Renombrar canción", cText, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dlg.dismiss();
                showRenameDialog(song);
            }
        }));

        if (song.path != null && !song.path.startsWith("http://") && !song.path.startsWith("https://")) {
            box.addView(makeMenuRow("🖼  Buscar carátula en internet", cPrimary, new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    dlg.dismiss();
                    showFindCoverDialog(song, null);
                }
            }));
        }

        if (song.path != null && song.path.toLowerCase(Locale.ROOT).endsWith(".mp3")) {
            box.addView(makeMenuRow("🏷  Editar etiquetas y portada (MP3)", cPrimary, new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    dlg.dismiss();
                    showMp3TagEditorDialog(song);
                }
            }));
        }

        if (song.id > 0 && song.path != null && !song.path.startsWith("http://") && !song.path.startsWith("https://")) {
            box.addView(makeMenuRow("🔖  Marcadores con nota", cText, new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    dlg.dismiss();
                    showBookmarksDialog(song);
                }
            }));

            box.addView(makeMenuRow("✂  Recortar / Tono de llamada", cGreen, new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    dlg.dismiss();
                    showTrimDialog(song);
                }
            }));

            box.addView(makeMenuRow("🔄  Convertir formato (M4A / WAV)", cPrimary, new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    dlg.dismiss();
                    showAudioConverterDialog(song);
                }
            }));

            box.addView(makeMenuRow("🔒  Mover a Carpeta Segura (PIN)", Color.parseColor("#E37400"), new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    dlg.dismiss();
                    confirmLockSongToVault(song);
                }
            }));
        }

        box.addView(makeMenuRow("📁  Mover a otra carpeta", cText, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dlg.dismiss();
                List<Song> one = new ArrayList<>();
                one.add(song);
                showMoveDialog(one);
            }
        }));

        box.addView(makeMenuRow("🗑  Enviar a papelera / Eliminar", Color.parseColor("#D93025"), new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dlg.dismiss();
                List<Song> one = new ArrayList<>();
                one.add(song);
                showDeleteDialog(one);
            }
        }));

        TextView cancel = new TextView(this);
        cancel.setText("Cerrar");
        cancel.setGravity(Gravity.CENTER);
        cancel.setTextSize(14);
        cancel.setTypeface(null, Typeface.BOLD);
        cancel.setTextColor(cTextMuted);
        cancel.setPadding(dp(12), dp(12), dp(12), dp(6));
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dlg.dismiss();
            }
        });
        box.addView(cancel);

        showRoundedDialog(dlg, box);
    }

    private void showAudioTrackDialog() {
        if (musicService == null) return;
        List<MusicService.TrackItem> tracks = musicService.getAudioTracks();
        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(20), dp(20), dp(14));
        box.setBackground(roundRect(cSurface, 18, cBorder, Math.max(1, dp(0.75f))));

        TextView title = new TextView(this);
        title.setText("Pistas de audio");
        title.setTextSize(18);
        title.setTypeface(null, Typeface.BOLD);
        title.setTextColor(cText);
        box.addView(title);

        if (tracks.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("Este archivo contiene una sola pista de audio estándar.");
            empty.setTextSize(13);
            empty.setTextColor(cTextMuted);
            empty.setPadding(0, dp(10), 0, dp(14));
            box.addView(empty);
        } else {
            int active = musicService.getSelectedAudioTrack();
            for (final MusicService.TrackItem ti : tracks) {
                boolean isSel = (ti.index == active);
                box.addView(makeMenuRow((isSel ? "✓  " : "🎧  ") + ti.label, isSel ? cGreen : cText, new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        boolean ok = musicService.selectAudioTrack(ti.index);
                        Toast.makeText(MainActivity.this,
                                ok ? "Pista cambiada: " + ti.label : "El archivo no permite cambiar esta pista",
                                Toast.LENGTH_SHORT).show();
                        dlg.dismiss();
                    }
                }));
            }
        }

        TextView close = new TextView(this);
        close.setText("Cerrar");
        close.setGravity(Gravity.CENTER);
        close.setTextSize(14);
        close.setTypeface(null, Typeface.BOLD);
        close.setTextColor(cTextMuted);
        close.setPadding(dp(12), dp(10), dp(12), dp(4));
        close.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); }
        });
        box.addView(close);

        showRoundedDialog(dlg, box);
    }

    // ---- Bloque 4 + v3.7: Sistema maestro de letras sincronizadas (.lrc / MP3 ID3v2 / LRCLIB / Manual / Karaoke) ----
    private void maybeAutoFetchLyricsOnPlay(final Song song) {
        if (song == null || song.id <= 0) return;
        if (song.id == lastAutoLyricsCheckedSongId) return;
        lastAutoLyricsCheckedSongId = song.id;
        if (!prefs.isAutoLyricsEnabled()) return;
        if (song.path == null || song.path.startsWith("http://") || song.path.startsWith("https://")) return;
        if (autoTriedLyricsIds.contains(song.id) || autoFetchingLyricsSongId == song.id) return;

        // Primero revisa memoria, .lrc local, MP3 incrustado (SYLT/USLT) y caché offline
        if (manualLyricsCache.containsKey(song.id)) return;
        final Song snap = song;
        autoFetchingLyricsSongId = song.id;
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    LyricsStore.Resolved local = LyricsStore.resolveLocal(MainActivity.this, snap);
                    if (local != null && local.result != null && !local.result.lines.isEmpty()) {
                        manualLyricsCache.put(snap.id, local.result);
                        rawLyricsTextCache.put(snap.id, local.rawText);
                        indexLyricsResult(snap.id, local.result);
                        return;
                    }
                    autoTriedLyricsIds.add(snap.id);
                    final LrclibClient.LrcResponse resp = LrclibClient.fetchForSong(snap);
                    if (resp == null || resp.bestText().trim().isEmpty()) return;
                    final String raw = resp.bestText();
                    final LyricsParser.Result parsed = LyricsParser.parseLrcText(
                            raw, resp.hasSynced() ? "Automática (LRCLIB)" : "Automática (texto LRCLIB)");
                    if (parsed == null || parsed.lines.isEmpty()) return;

                    LyricsStore.save(MainActivity.this, snap.id, raw, LyricsStore.ORIGIN_AUTO, resp.matchSummary);
                    manualLyricsCache.put(snap.id, parsed);
                    rawLyricsTextCache.put(snap.id, raw);
                    indexLyricsResult(snap.id, parsed);

                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            if (isFinishing() || isDestroyed()) return;
                            if (lyricsDialog != null && lyricsDialog.isShowing() && activeLyricsSongId == snap.id) {
                                showLyricsDialog(snap);
                            }
                            if (djModeDialog != null && djModeDialog.isShowing() && djLoadedSongId == snap.id) {
                                renderDjLyrics(snap, parsed);
                            }
                            String msg = (resp.hasSynced() ? "♪ Letra automática: " : "♪ Letra (sin tiempos): ")
                                    + (resp.matchSummary.isEmpty() ? snap.title : resp.matchSummary);
                            Toast.makeText(MainActivity.this, msg, Toast.LENGTH_LONG).show();
                        }
                    });
                } catch (Throwable ignored) {
                } finally {
                    if (autoFetchingLyricsSongId == snap.id) autoFetchingLyricsSongId = -1L;
                }
            }
        }).start();
    }

    private void indexLyricsResult(long songId, LyricsParser.Result res) {
        if (songId <= 0 || res == null || res.lines == null || res.lines.isEmpty()) return;
        StringBuilder sb = new StringBuilder();
        for (LyricsParser.Line l : res.lines) {
            if (l.text != null && !l.text.trim().isEmpty()) sb.append(l.text.trim()).append('\n');
        }
        if (sb.length() > 0) {
            db.saveLyricsIndex(songId, sb.toString(), res.source);
            cachedLyricsIndex = null;
            BackupManager.scheduleExternalBackup(this, prefs, db, songById);
        }
    }

    private void showLyricsDialog(final Song song) {
        if (song == null) return;
        if (lyricsDialog != null && lyricsDialog.isShowing()) {
            try { lyricsDialog.dismiss(); } catch (Exception ignored) {}
        }

        activeLyricsSongId = song.id;
        activeLyricLineIdx = -1;
        lyricsLineViews.clear();

        LyricsStore.Resolved resolved = LyricsStore.resolveLocal(this, song);
        LyricsParser.Result loaded;
        if (resolved != null) {
            loaded = resolved.result;
            lyricsActiveOrigin = resolved.origin;
            lyricsActiveMatchInfo = resolved.matchInfo;
            manualLyricsCache.put(song.id, loaded);
            rawLyricsTextCache.put(song.id, resolved.rawText);
        } else {
            loaded = manualLyricsCache.get(song.id);
            lyricsActiveOrigin = LyricsStore.ORIGIN_AUTO;
            lyricsActiveMatchInfo = "";
        }
        activeLyrics = loaded;
        if (loaded != null && !loaded.lines.isEmpty()) {
            indexLyricsResult(song.id, loaded);
        }

        final Dialog dlg = new Dialog(this, android.R.style.Theme_DeviceDefault_NoActionBar);
        lyricsDialog = dlg;
        Window lw = dlg.getWindow();
        if (lw != null) {
            lw.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            if (Build.VERSION.SDK_INT >= 21) {
                int bg = lyricsFullscreenMode ? Color.parseColor("#06080D") : cBg;
                lw.setStatusBarColor(bg);
                lw.setNavigationBarColor(bg);
            }
        }
        dlg.setOnDismissListener(new android.content.DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(android.content.DialogInterface dialog) {
                lyricsLineViews.clear();
                lyricsScrollView = null;
                lyricsOffsetValueTv = null;
                lyricsHeaderSubTv = null;
                activeLyrics = null;
                activeLyricLineIdx = -1;
            }
        });

        final int bgCol = lyricsFullscreenMode ? Color.parseColor("#06080D") : cBg;
        final int textCol = lyricsFullscreenMode ? Color.WHITE : cText;
        final int mutedCol = lyricsFullscreenMode ? Color.parseColor("#7D8A99") : cTextMuted;
        final int baseSp = prefs.getLyricsFontSizeSp();

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(bgCol);
        root.setPadding(dp(lyricsFullscreenMode ? 14 : 16), dp(lyricsFullscreenMode ? 14 : 18), dp(lyricsFullscreenMode ? 14 : 16), dp(12));

        // Encabezado: cerrar | título + origen/coincidencia | pantalla completa
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        TextView closeBtn = new TextView(this);
        closeBtn.setText("↓");
        closeBtn.setTextSize(22);
        closeBtn.setTypeface(null, Typeface.BOLD);
        closeBtn.setTextColor(textCol);
        closeBtn.setPadding(dp(8), dp(4), dp(12), dp(4));
        closeBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); }
        });
        top.addView(closeBtn);

        LinearLayout hdrTexts = new LinearLayout(this);
        hdrTexts.setOrientation(LinearLayout.VERTICAL);
        TextView hdrTitle = new TextView(this);
        hdrTitle.setText(song.title);
        hdrTitle.setTextSize(15);
        hdrTitle.setTypeface(null, Typeface.BOLD);
        hdrTitle.setTextColor(textCol);
        hdrTitle.setSingleLine(true);
        hdrTitle.setEllipsize(TextUtils.TruncateAt.END);
        hdrTexts.addView(hdrTitle);

        lyricsHeaderSubTv = new TextView(this);
        String originText;
        if (loaded != null && resolved != null) {
            originText = "Origen: " + resolved.originLabel();
            if (!resolved.matchInfo.isEmpty() && LyricsStore.ORIGIN_AUTO.equals(resolved.origin)) {
                originText += "\n" + resolved.matchInfo;
            }
        } else if (loaded != null) {
            originText = (loaded.synced ? "Sincronizada · " : "Texto · ") + loaded.source;
        } else {
            originText = "Sin letra todavía · Se busca sola en LRCLIB o cárgala abajo";
        }
        lyricsHeaderSubTv.setText(originText);
        lyricsHeaderSubTv.setTextSize(11);
        lyricsHeaderSubTv.setTextColor(loaded != null && loaded.synced ? cGreen : mutedCol);
        hdrTexts.addView(lyricsHeaderSubTv);
        top.addView(hdrTexts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView fsBtn = new TextView(this);
        fsBtn.setText(lyricsFullscreenMode ? "✕ Normal" : "⛶ Completa");
        fsBtn.setTextSize(11);
        fsBtn.setTypeface(null, Typeface.BOLD);
        fsBtn.setTextColor(Color.WHITE);
        fsBtn.setPadding(dp(10), dp(7), dp(10), dp(7));
        fsBtn.setBackground(roundRect(lyricsFullscreenMode ? cPrimary : Color.parseColor("#1D2634"), 12, 0, 0));
        fsBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                lyricsFullscreenMode = !lyricsFullscreenMode;
                showLyricsDialog(song);
            }
        });
        top.addView(fsBtn);
        root.addView(top);

        // Barra compacta de AJUSTE FINO DE SINCRONÍA (-100 | -10 | 0 ms | +10 | +100) + tamaño A-/A+
        LinearLayout syncRow = new LinearLayout(this);
        syncRow.setOrientation(LinearLayout.HORIZONTAL);
        syncRow.setGravity(Gravity.CENTER_VERTICAL);
        syncRow.setPadding(dp(6), dp(6), dp(6), dp(6));
        syncRow.setBackground(roundRect(lyricsFullscreenMode ? Color.parseColor("#111620") : cSurface, 12,
                lyricsFullscreenMode ? Color.parseColor("#222B3A") : cBorder, Math.max(1, dp(0.6f))));
        LinearLayout.LayoutParams srLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        srLp.topMargin = dp(8);
        srLp.bottomMargin = dp(6);

        final int[] deltas = new int[]{-100, -10, 0, 10, 100};
        final String[] dLabels = new String[]{"−100", "−10", "0 ms", "+10", "+100"};
        for (int i = 0; i < deltas.length; i++) {
            final int delta = deltas[i];
            TextView b = new TextView(this);
            b.setGravity(Gravity.CENTER);
            b.setTextSize(11);
            b.setTypeface(null, Typeface.BOLD);
            b.setPadding(dp(4), dp(7), dp(4), dp(7));
            if (delta == 0) {
                lyricsOffsetValueTv = b;
                updateLyricsOffsetLabel(song.id);
                b.setTextColor(cGreen);
                b.setBackground(roundRect(lyricsFullscreenMode ? Color.parseColor("#14281E") : cGreenSoft, 10, 0, 0));
            } else {
                b.setText(dLabels[i]);
                b.setTextColor(textCol);
                b.setBackground(roundRect(lyricsFullscreenMode ? Color.parseColor("#1B2330") : cSurfaceAlt, 10, 0, 0));
            }
            b.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    int next = (delta == 0) ? 0 : prefs.getLyricsOffsetMs(song.id) + delta;
                    prefs.setLyricsOffsetMs(song.id, next);
                    updateLyricsOffsetLabel(song.id);
                    if (musicService != null && musicService.getCurrentSong() != null
                            && musicService.getCurrentSong().id == song.id) {
                        activeLyricLineIdx = -1;
                        updateLiveLyricsHighlight(musicService.getCurrentPosition(), song.id);
                    }
                }
            });
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, delta == 0 ? 1.35f : 1f);
            if (i < deltas.length - 1) blp.rightMargin = dp(4);
            syncRow.addView(b, blp);
        }
        root.addView(syncRow, srLp);

        // En modo pantalla completa ocultamos botones secundarios para leer de lejos sin distracciones
        if (!lyricsFullscreenMode) {
            // Fila tamaño de letra + auto-búsqueda
            LinearLayout prefRow = new LinearLayout(this);
            prefRow.setOrientation(LinearLayout.HORIZONTAL);
            prefRow.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams prLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            prLp.bottomMargin = dp(6);

            TextView aMinus = makeSmallPill("A−", cSurfaceAlt, cText);
            aMinus.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    prefs.setLyricsFontSizeSp(prefs.getLyricsFontSizeSp() - 2);
                    showLyricsDialog(song);
                }
            });
            prefRow.addView(aMinus, makePillLp(0.75f, dp(6)));

            TextView aPlus = makeSmallPill("A+ (" + baseSp + ")", cSurfaceAlt, cText);
            aPlus.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    prefs.setLyricsFontSizeSp(prefs.getLyricsFontSizeSp() + 2);
                    showLyricsDialog(song);
                }
            });
            prefRow.addView(aPlus, makePillLp(1f, dp(6)));

            final boolean autoOn = prefs.isAutoLyricsEnabled();
            TextView autoBtn = makeSmallPill(autoOn ? "Auto LRCLIB: ON" : "Auto LRCLIB: OFF",
                    autoOn ? cGreenSoft : cSurfaceAlt, autoOn ? cGreen : cTextMuted);
            autoBtn.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    prefs.setAutoLyricsEnabled(!prefs.isAutoLyricsEnabled());
                    showLyricsDialog(song);
                }
            });
            prefRow.addView(autoBtn, makePillLp(1.4f, 0));
            root.addView(prefRow, prLp);

            // Fila 1 de acciones: Cargar .lrc | Exportar .lrc | Subtítulos SRT/ASS
            LinearLayout actions = new LinearLayout(this);
            actions.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams aLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            aLp.bottomMargin = dp(6);

            TextView pickLrcBtn = makeSmallPill("📂 Cargar .lrc", cPrimarySoft, cPrimary);
            pickLrcBtn.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    pendingPickerSongId = song.id;
                    Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                    intent.addCategory(Intent.CATEGORY_OPENABLE);
                    intent.setType("*/*");
                    try {
                        startActivityForResult(intent, REQ_PICK_LRC);
                    } catch (Exception e) {
                        Toast.makeText(MainActivity.this, "No se pudo abrir el selector", Toast.LENGTH_SHORT).show();
                    }
                }
            });
            actions.addView(pickLrcBtn, makePillLp(1f, dp(5)));

            final LyricsParser.Result fLoadedExp = loaded;
            TextView expLrcBtn = makeSmallPill("📤 Exportar .lrc", cSurfaceAlt, cText);
            expLrcBtn.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (fLoadedExp == null || fLoadedExp.lines.isEmpty()) {
                        Toast.makeText(MainActivity.this, "No hay letra para exportar todavía", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    launchExportLrc(song, fLoadedExp);
                }
            });
            actions.addView(expLrcBtn, makePillLp(1f, dp(5)));

            TextView pickSubBtn = makeSmallPill("💬 SRT/ASS", cGreenSoft, cGreen);
            pickSubBtn.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { showSubtitlesPreviewDialog(song); }
            });
            actions.addView(pickSubBtn, makePillLp(0.9f, 0));
            root.addView(actions, aLp);

            // Fila 2 de acciones: LRCLIB | Pegar y sincronizar | Editar líneas
            LinearLayout lrcActions2 = new LinearLayout(this);
            lrcActions2.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams a2Lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            a2Lp.bottomMargin = dp(6);

            TextView lrclibBtn = makeSmallPill("🌐 LRCLIB", cPrimary, Color.WHITE);
            lrclibBtn.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { fetchLyricsFromLrclib(song); }
            });
            lrcActions2.addView(lrclibBtn, makePillLp(0.9f, dp(5)));

            final LyricsParser.Result fLoadedMan = loaded;
            TextView pasteBtn = makeSmallPill("✍ Pegar y sinc.", cGreenSoft, cGreen);
            pasteBtn.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { showManualLyricSyncWizard(song, fLoadedMan); }
            });
            lrcActions2.addView(pasteBtn, makePillLp(1.25f, dp(5)));

            TextView editBtn = makeSmallPill("✎ Editar líneas", cSurfaceAlt, cText);
            editBtn.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (fLoadedMan == null || fLoadedMan.lines.isEmpty()) {
                        showManualLyricSyncWizard(song, null);
                    } else {
                        showEditLyricsLinesDialog(song, fLoadedMan);
                    }
                }
            });
            lrcActions2.addView(editBtn, makePillLp(1.1f, 0));
            root.addView(lrcActions2, a2Lp);

            // Fila 3 (MP3): Incrustar con vista previa | Quitar del MP3
            final boolean isMp3 = song.path != null && song.path.toLowerCase(Locale.ROOT).endsWith(".mp3");
            if (isMp3) {
                LinearLayout lrcActions3 = new LinearLayout(this);
                lrcActions3.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams a3Lp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                a3Lp.bottomMargin = dp(8);

                if (loaded != null && !loaded.lines.isEmpty()) {
                    final LyricsParser.Result fLoaded = loaded;
                    TextView embedBtn = makeSmallPill("💾 Incrustar en MP3 (vista previa)", cGreenSoft, cGreen);
                    embedBtn.setOnClickListener(new View.OnClickListener() {
                        @Override public void onClick(View v) { embedLyricsInMp3(song, fLoaded); }
                    });
                    lrcActions3.addView(embedBtn, makePillLp(1.6f, dp(6)));
                }
                TextView remBtn = makeSmallPill("🗑 Quitar del MP3", cSurfaceAlt, Color.parseColor("#D93025"));
                remBtn.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) { removeLyricsFromMp3(song); }
                });
                lrcActions3.addView(remBtn, makePillLp(1f, 0));
                root.addView(lrcActions3, a3Lp);
            }

            // v4.7: Fila de Color, Dueto (Hombre/Mujer) y Ocultar/Mostrar tiempos
            LinearLayout lrcActions4 = new LinearLayout(this);
            lrcActions4.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams a4Lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            a4Lp.bottomMargin = dp(6);

            TextView colorBtn = makeSmallPill("🎨 Color / Dueto", cPrimarySoft, cPrimary);
            colorBtn.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { showLyricsColorsDialog(song); }
            });
            lrcActions4.addView(colorBtn, makePillLp(1.25f, dp(6)));

            boolean showTs = prefs.isShowLyricsTimestamps();
            TextView tsToggleBtn = makeSmallPill(showTs ? "⏱ Tiempos: ON" : "⏱ Tiempos: OFF",
                    showTs ? cGreenSoft : cSurfaceAlt, showTs ? cGreen : cTextMuted);
            tsToggleBtn.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    prefs.setShowLyricsTimestamps(!prefs.isShowLyricsTimestamps());
                    showLyricsDialog(song);
                }
            });
            lrcActions4.addView(tsToggleBtn, makePillLp(1f, 0));
            root.addView(lrcActions4, a4Lp);
        } else {
            // En pantalla completa: mini barra A− / A+ / 🎨 Color discreta
            LinearLayout fsSizeRow = new LinearLayout(this);
            fsSizeRow.setOrientation(LinearLayout.HORIZONTAL);
            fsSizeRow.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams fslp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            fslp.bottomMargin = dp(6);
            TextView aMin = makeSmallPill("A−", Color.parseColor("#141923"), Color.WHITE);
            aMin.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    prefs.setLyricsFontSizeSp(prefs.getLyricsFontSizeSp() - 2);
                    showLyricsDialog(song);
                }
            });
            fsSizeRow.addView(aMin, makePillLp(1f, dp(6)));
            TextView aPls = makeSmallPill("A+ (" + baseSp + " sp)", Color.parseColor("#141923"), Color.WHITE);
            aPls.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    prefs.setLyricsFontSizeSp(prefs.getLyricsFontSizeSp() + 2);
                    showLyricsDialog(song);
                }
            });
            fsSizeRow.addView(aPls, makePillLp(1.2f, dp(6)));
            TextView fsColor = makeSmallPill("🎨 Color", Color.parseColor("#141923"), Color.WHITE);
            fsColor.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { showLyricsColorsDialog(song); }
            });
            fsSizeRow.addView(fsColor, makePillLp(1f, 0));
            root.addView(fsSizeRow, fslp);
        }

        // Leyenda discreta de dueto (solo si alguna línea tiene voz asignada)
        if (loaded != null && loaded.lines != null) {
            boolean hasDuet = false;
            for (LyricsParser.Line dl : loaded.lines) {
                if (LyricsVoiceHelper.parseVoice(dl.text) != LyricsVoiceHelper.VOICE_NONE) {
                    hasDuet = true;
                    break;
                }
            }
            if (hasDuet) {
                LinearLayout legend = new LinearLayout(this);
                legend.setOrientation(LinearLayout.HORIZONTAL);
                legend.setGravity(Gravity.CENTER);
                legend.setPadding(0, dp(2), 0, dp(6));
                legend.addView(makeDuetLegendChip("● Hombre", prefs.getDuetMaleColor()));
                legend.addView(makeDuetLegendChip("● Mujer", prefs.getDuetFemaleColor()));
                legend.addView(makeDuetLegendChip("● Juntos", prefs.getDuetBothColor()));
                root.addView(legend);
            }
        }

        // Lista desplazable de líneas (sin mostrar tiempos por defecto)
        lyricsScrollView = new ScrollView(this);
        LinearLayout linesCol = new LinearLayout(this);
        linesCol.setOrientation(LinearLayout.VERTICAL);
        linesCol.setPadding(dp(4), dp(14), dp(4), dp(90));
        final boolean showTimestamps = !lyricsFullscreenMode && prefs.isShowLyricsTimestamps();

        if (loaded == null || loaded.lines.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("Todavía no hay letra cargada para esta canción.\n\n"
                    + "Opciones rápidas:\n"
                    + "• Deja que «Auto LRCLIB: ON» la busque sola al sonar.\n"
                    + "• Toca «🌐 LRCLIB» para buscarla ahora mismo.\n"
                    + "• Toca «✍ Pegar y sinc.» para pegarla y marcar tiempos con el dedo.\n"
                    + "• O usa «📓 Bloc» en Explorar para escribir y sincronizar tus letras.");
            empty.setTextSize(14);
            empty.setTextColor(mutedCol);
            empty.setLineSpacing(dp(4), 1f);
            empty.setPadding(dp(12), dp(24), dp(12), dp(16));
            linesCol.addView(empty);
        } else {
            for (int i = 0; i < loaded.lines.size(); i++) {
                final LyricsParser.Line line = loaded.lines.get(i);
                int voice = LyricsVoiceHelper.parseVoice(line.text);
                String cleanText = LyricsVoiceHelper.stripVoiceTag(line.text);
                TextView tv = new TextView(this);
                if (showTimestamps && loaded.synced && line.timeMs >= 0) {
                    tv.setText(cleanText + "\n" + formatMs(line.timeMs));
                } else {
                    tv.setText(cleanText);
                }
                tv.setTextSize(baseSp);
                tv.setTextColor(resolveInactiveLyricColor(voice, mutedCol));
                tv.setPadding(dp(14), dp(9), dp(14), dp(9));
                tv.setGravity(Gravity.CENTER_HORIZONTAL);
                LinearLayout.LayoutParams lLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                lLp.bottomMargin = dp(4);
                if (loaded.synced && line.timeMs >= 0) {
                    tv.setOnClickListener(new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            if (musicService != null && musicService.getCurrentSong() != null
                                    && musicService.getCurrentSong().id == song.id) {
                                int off = prefs.getLyricsOffsetMs(song.id);
                                long target = Math.max(0L, line.timeMs - off);
                                musicService.seekTo((int) target);
                                updatePlayerProgress();
                            } else {
                                Toast.makeText(MainActivity.this, "Reproduce esta canción para saltar a ese verso", Toast.LENGTH_SHORT).show();
                            }
                        }
                    });
                }
                lyricsLineViews.add(tv);
                linesCol.addView(tv, lLp);
            }
        }

        lyricsScrollView.addView(linesCol);
        root.addView(lyricsScrollView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        dlg.setContentView(root);
        dlg.show();

        if (musicService != null && musicService.getCurrentSong() != null && musicService.getCurrentSong().id == song.id) {
            updateLiveLyricsHighlight(musicService.getCurrentPosition(), song.id);
        }
    }

    private TextView makeSmallPill(String text, int bg, int fg) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setGravity(Gravity.CENTER);
        tv.setTextSize(11);
        tv.setTypeface(null, Typeface.BOLD);
        tv.setTextColor(fg);
        tv.setPadding(dp(8), dp(8), dp(8), dp(8));
        tv.setBackground(roundRect(bg, 12, 0, 0));
        return tv;
    }

    private LinearLayout.LayoutParams makePillLp(float weight, int rightMarginPx) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, weight);
        lp.rightMargin = rightMarginPx;
        return lp;
    }

    private void updateLyricsOffsetLabel(long songId) {
        if (lyricsOffsetValueTv == null) return;
        int off = prefs.getLyricsOffsetMs(songId);
        if (off == 0) lyricsOffsetValueTv.setText("0 ms");
        else if (off > 0) lyricsOffsetValueTv.setText("+" + off + " ms");
        else lyricsOffsetValueTv.setText(off + " ms");
    }

    private void updateLiveLyricsHighlight(int posMs, long playingSongId) {
        if (activeLyrics == null || !activeLyrics.synced || playingSongId != activeLyricsSongId) return;
        if (lyricsLineViews.isEmpty()) return;

        int perSongOffset = prefs.getLyricsOffsetMs(playingSongId);
        long adjusted = Math.max(0L, posMs + perSongOffset);
        int idx = LyricsParser.findActiveLineIndex(activeLyrics.lines, adjusted);
        int baseSp = prefs.getLyricsFontSizeSp();
        int mutedCol = lyricsFullscreenMode ? Color.parseColor("#7D8A99") : cTextMuted;
        final boolean showTs = !lyricsFullscreenMode && prefs.isShowLyricsTimestamps();

        if (idx != activeLyricLineIdx) {
            if (activeLyricLineIdx >= 0 && activeLyricLineIdx < lyricsLineViews.size()) {
                TextView prev = lyricsLineViews.get(activeLyricLineIdx);
                LyricsParser.Line pl = activeLyrics.lines.get(activeLyricLineIdx);
                int pv = LyricsVoiceHelper.parseVoice(pl.text);
                String pClean = LyricsVoiceHelper.stripVoiceTag(pl.text);
                prev.setText((showTs && pl.timeMs >= 0) ? pClean + "\n" + formatMs(pl.timeMs) : pClean);
                prev.setTextColor(resolveInactiveLyricColor(pv, mutedCol));
                prev.setTypeface(null, Typeface.NORMAL);
                prev.setTextSize(baseSp);
                prev.setBackground(null);
            }
            activeLyricLineIdx = idx;
            if (idx >= 0 && idx < lyricsLineViews.size()) {
                final TextView cur = lyricsLineViews.get(idx);
                LyricsParser.Line cl = activeLyrics.lines.get(idx);
                int cv = LyricsVoiceHelper.parseVoice(cl.text);
                int activeCol = resolveActiveLyricColor(playingSongId, cv);
                int hiBg = LyricsVoiceHelper.withAlpha(activeCol, lyricsFullscreenMode ? 48 : 34);
                cur.setTextColor(activeCol);
                cur.setTypeface(null, Typeface.BOLD);
                cur.setTextSize(baseSp + 3);
                cur.setBackground(roundRect(hiBg, 14, 0, 0));
                if (lyricsScrollView != null) {
                    lyricsScrollView.post(new Runnable() {
                        @Override public void run() {
                            if (lyricsScrollView != null) {
                                int targetY = Math.max(0, cur.getTop() - lyricsScrollView.getHeight() / 3);
                                lyricsScrollView.smoothScrollTo(0, targetY);
                            }
                        }
                    });
                }
            }
        }

        // Karaoke palabra por palabra en vivo (cuando la línea trae tiempos <mm:ss.cc>)
        if (idx >= 0 && idx < activeLyrics.lines.size() && idx < lyricsLineViews.size()) {
            LyricsParser.Line curLine = activeLyrics.lines.get(idx);
            if (curLine.words != null && !curLine.words.isEmpty()) {
                TextView cur = lyricsLineViews.get(idx);
                int cv = LyricsVoiceHelper.parseVoice(curLine.text);
                int activeCol = resolveActiveLyricColor(playingSongId, cv);
                applyKaraokeSpan(cur, curLine, adjusted, showTs && curLine.timeMs >= 0,
                        activeCol, Color.WHITE, Color.parseColor("#6E7B8B"));
            }
        }
    }

    private void applyKaraokeSpan(TextView tv, LyricsParser.Line line, long adjustedMs,
                                  boolean includeTimeFooter, int sungCol, int activeWordCol, int pendingCol) {
        String cleanText = LyricsVoiceHelper.stripVoiceTag(line.text);
        int tagDelta = Math.max(0, line.text.length() - cleanText.length());
        String full = includeTimeFooter ? (cleanText + "\n" + formatMs(line.timeMs)) : cleanText;
        android.text.SpannableString ss = new android.text.SpannableString(full);
        int textLen = cleanText.length();
        // Color base pendiente
        ss.setSpan(new android.text.style.ForegroundColorSpan(pendingCol), 0, textLen, 0);
        int activeIdx = -1;
        for (int i = 0; i < line.words.size(); i++) {
            if (line.words.get(i).timeMs <= adjustedMs) activeIdx = i;
            else break;
        }
        for (int i = 0; i < line.words.size(); i++) {
            LyricsParser.WordTiming w = line.words.get(i);
            int s = Math.max(0, Math.min(textLen, w.startChar - tagDelta));
            int e = Math.max(s, Math.min(textLen, w.endChar - tagDelta));
            if (s >= e) continue;
            if (i < activeIdx) {
                ss.setSpan(new android.text.style.ForegroundColorSpan(sungCol), s, e, 0);
            } else if (i == activeIdx) {
                ss.setSpan(new android.text.style.ForegroundColorSpan(activeWordCol), s, e, 0);
                ss.setSpan(new android.text.style.StyleSpan(Typeface.BOLD), s, e, 0);
            }
        }
        if (includeTimeFooter && full.length() > textLen) {
            ss.setSpan(new android.text.style.ForegroundColorSpan(Color.parseColor("#7D8A99")), textLen, full.length(), 0);
        }
        tv.setText(ss);
    }

    private TextView makeDuetLegendChip(String text, int color) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(11);
        tv.setTypeface(null, Typeface.BOLD);
        tv.setTextColor(color);
        tv.setPadding(dp(9), dp(3), dp(9), dp(3));
        tv.setBackground(roundRect(LyricsVoiceHelper.withAlpha(color, 34), 12,
                LyricsVoiceHelper.withAlpha(color, 110), Math.max(1, dp(0.6f))));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(4);
        lp.rightMargin = dp(4);
        tv.setLayoutParams(lp);
        return tv;
    }

    private int resolveActiveLyricColor(long songId, int voice) {
        if (voice == LyricsVoiceHelper.VOICE_MALE) return prefs.getDuetMaleColor();
        if (voice == LyricsVoiceHelper.VOICE_FEMALE) return prefs.getDuetFemaleColor();
        if (voice == LyricsVoiceHelper.VOICE_BOTH) return prefs.getDuetBothColor();
        int perSong = prefs.getLyricsSongActiveColor(songId);
        if (perSong != 0) return perSong;
        int global = prefs.getLyricsActiveColor();
        if (global != 0) return global;
        return lyricsFullscreenMode ? Color.parseColor("#81C995") : cPrimary;
    }

    private int resolveInactiveLyricColor(int voice, int fallbackMuted) {
        if (voice == LyricsVoiceHelper.VOICE_MALE) {
            return LyricsVoiceHelper.withAlpha(prefs.getDuetMaleColor(), lyricsFullscreenMode ? 175 : 195);
        }
        if (voice == LyricsVoiceHelper.VOICE_FEMALE) {
            return LyricsVoiceHelper.withAlpha(prefs.getDuetFemaleColor(), lyricsFullscreenMode ? 175 : 195);
        }
        if (voice == LyricsVoiceHelper.VOICE_BOTH) {
            return LyricsVoiceHelper.withAlpha(prefs.getDuetBothColor(), lyricsFullscreenMode ? 175 : 195);
        }
        return fallbackMuted;
    }

    private static final int[] LYRICS_COLOR_PALETTE = new int[]{
            0xFF4FC3F7, // Azul celeste
            0xFF81C995, // Verde menta
            0xFFFFD54F, // Dorado
            0xFFFFB74D, // Naranja suave
            0xFFFF8A65, // Coral
            0xFFF48FB1, // Rosa
            0xFFCE93D8, // Morado suave
            0xFF4DD0E1, // Turquesa
            0xFFFF5252, // Rojo vivo
            0xFFFFFFFF  // Blanco puro
    };

    private void showLyricsColorsDialog(final Song song) {
        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        final boolean[] perSongScope = new boolean[]{prefs.getLyricsSongActiveColor(song.id) != 0};

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(16), dp(18), dp(14));
        box.setBackground(roundRect(cSurface, 18, cBorder, Math.max(1, dp(0.75f))));

        TextView title = new TextView(this);
        title.setText("🎨 Color de letras y dueto");
        title.setTextSize(17);
        title.setTypeface(null, Typeface.BOLD);
        title.setTextColor(cText);
        box.addView(title);

        TextView sub = new TextView(this);
        sub.setText("Elige el color del verso que suena, personaliza las voces de dueto y decide si quieres ver los tiempos.");
        sub.setTextSize(12);
        sub.setTextColor(cTextMuted);
        sub.setPadding(0, dp(3), 0, dp(10));
        box.addView(sub);

        // Selector de alcance: Todas vs Solo esta canción
        final LinearLayout scopeRow = new LinearLayout(this);
        scopeRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams scLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        scLp.bottomMargin = dp(8);
        final TextView scopeAll = makeSmallPill("Todas las canciones", cSurfaceAlt, cText);
        final TextView scopeOne = makeSmallPill("Solo esta canción", cSurfaceAlt, cText);
        scopeRow.addView(scopeAll, makePillLp(1f, dp(6)));
        scopeRow.addView(scopeOne, makePillLp(1f, 0));
        box.addView(scopeRow, scLp);

        final TextView previewTv = new TextView(this);
        previewTv.setText("♪ Vista previa del verso actual ♪");
        previewTv.setTextSize(15);
        previewTv.setTypeface(null, Typeface.BOLD);
        previewTv.setGravity(Gravity.CENTER);
        previewTv.setPadding(dp(12), dp(10), dp(12), dp(10));
        LinearLayout.LayoutParams pvLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pvLp.bottomMargin = dp(10);
        box.addView(previewTv, pvLp);

        final Runnable refreshScopeUi = new Runnable() {
            @Override public void run() {
                boolean one = perSongScope[0];
                scopeAll.setBackground(roundRect(!one ? cPrimarySoft : cSurfaceAlt, 12,
                        !one ? cPrimary : 0, !one ? Math.max(1, dp(0.8f)) : 0));
                scopeAll.setTextColor(!one ? cPrimary : cTextMuted);
                scopeOne.setBackground(roundRect(one ? cPrimarySoft : cSurfaceAlt, 12,
                        one ? cPrimary : 0, one ? Math.max(1, dp(0.8f)) : 0));
                scopeOne.setTextColor(one ? cPrimary : cTextMuted);
                int cur = resolveActiveLyricColor(song.id, LyricsVoiceHelper.VOICE_NONE);
                previewTv.setTextColor(cur);
                previewTv.setBackground(roundRect(LyricsVoiceHelper.withAlpha(cur, 34), 12,
                        LyricsVoiceHelper.withAlpha(cur, 110), Math.max(1, dp(0.7f))));
            }
        };
        scopeAll.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { perSongScope[0] = false; refreshScopeUi.run(); }
        });
        scopeOne.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { perSongScope[0] = true; refreshScopeUi.run(); }
        });

        // Dos filas de 5 muestras de color
        for (int rowIdx = 0; rowIdx < 2; rowIdx++) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rLp.bottomMargin = dp(7);
            for (int colIdx = 0; colIdx < 5; colIdx++) {
                final int color = LYRICS_COLOR_PALETTE[rowIdx * 5 + colIdx];
                View swatch = new View(this);
                swatch.setBackground(roundRect(color, 18, cBorder, Math.max(1, dp(0.9f))));
                LinearLayout.LayoutParams swLp = new LinearLayout.LayoutParams(0, dp(36), 1f);
                if (colIdx < 4) swLp.rightMargin = dp(7);
                swatch.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        if (perSongScope[0]) prefs.setLyricsSongActiveColor(song.id, color);
                        else prefs.setLyricsActiveColor(color);
                        refreshScopeUi.run();
                        dlg.dismiss();
                        showLyricsDialog(song);
                    }
                });
                row.addView(swatch, swLp);
            }
            box.addView(row, rLp);
        }

        TextView resetColorBtn = makeSmallPill("↺ Automático del tema", cSurfaceAlt, cText);
        resetColorBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (perSongScope[0]) prefs.setLyricsSongActiveColor(song.id, 0);
                else prefs.setLyricsActiveColor(0);
                refreshScopeUi.run();
                dlg.dismiss();
                showLyricsDialog(song);
            }
        });
        LinearLayout.LayoutParams rsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rsLp.bottomMargin = dp(12);
        box.addView(resetColorBtn, rsLp);

        // Sección de colores de dueto (Hombre / Mujer / Juntos)
        TextView duetLbl = new TextView(this);
        duetLbl.setText("Colores de Dueto (Hombre / Mujer / Juntos)");
        duetLbl.setTextSize(12);
        duetLbl.setTypeface(null, Typeface.BOLD);
        duetLbl.setTextColor(cTextMuted);
        duetLbl.setPadding(0, dp(2), 0, dp(6));
        box.addView(duetLbl);

        LinearLayout duetRow = new LinearLayout(this);
        duetRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dLp.bottomMargin = dp(10);

        final int maleCol = prefs.getDuetMaleColor();
        final int femaleCol = prefs.getDuetFemaleColor();
        final int bothCol = prefs.getDuetBothColor();

        TextView maleBtn = makeSmallPill("● Hombre", LyricsVoiceHelper.withAlpha(maleCol, 38), maleCol);
        maleBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                dlg.dismiss();
                showDuetPartColorPicker(song, LyricsVoiceHelper.VOICE_MALE);
            }
        });
        duetRow.addView(maleBtn, makePillLp(1f, dp(5)));

        TextView femaleBtn = makeSmallPill("● Mujer", LyricsVoiceHelper.withAlpha(femaleCol, 38), femaleCol);
        femaleBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                dlg.dismiss();
                showDuetPartColorPicker(song, LyricsVoiceHelper.VOICE_FEMALE);
            }
        });
        duetRow.addView(femaleBtn, makePillLp(1f, dp(5)));

        TextView bothBtn = makeSmallPill("● Juntos", LyricsVoiceHelper.withAlpha(bothCol, 38), bothCol);
        bothBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                dlg.dismiss();
                showDuetPartColorPicker(song, LyricsVoiceHelper.VOICE_BOTH);
            }
        });
        duetRow.addView(bothBtn, makePillLp(1f, 0));
        box.addView(duetRow, dLp);

        // Toggle directo de tiempos
        boolean showTs = prefs.isShowLyricsTimestamps();
        TextView tsBtn = makeSmallPill(
                showTs ? "⏱ Ver tiempos en letras: ON (toca para ocultar)" : "⏱ Ver tiempos en letras: OFF (recomendado)",
                showTs ? cGreenSoft : cSurfaceAlt, showTs ? cGreen : cText);
        tsBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                prefs.setShowLyricsTimestamps(!prefs.isShowLyricsTimestamps());
                dlg.dismiss();
                showLyricsDialog(song);
            }
        });
        box.addView(tsBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView close = new TextView(this);
        close.setText("Listo");
        close.setGravity(Gravity.CENTER);
        close.setTextSize(13);
        close.setTypeface(null, Typeface.BOLD);
        close.setTextColor(cPrimary);
        close.setPadding(dp(8), dp(12), dp(8), dp(2));
        close.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); }
        });
        box.addView(close);

        refreshScopeUi.run();
        showRoundedDialog(dlg, box);
    }

    private void showDuetPartColorPicker(final Song song, final int voice) {
        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(16), dp(18), dp(14));
        box.setBackground(roundRect(cSurface, 18, cBorder, Math.max(1, dp(0.75f))));

        TextView title = new TextView(this);
        title.setText("Color para " + LyricsVoiceHelper.getVoiceLabel(voice));
        title.setTextSize(16);
        title.setTypeface(null, Typeface.BOLD);
        title.setTextColor(cText);
        title.setPadding(0, 0, 0, dp(10));
        box.addView(title);

        for (int rowIdx = 0; rowIdx < 2; rowIdx++) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rLp.bottomMargin = dp(7);
            for (int colIdx = 0; colIdx < 5; colIdx++) {
                final int color = LYRICS_COLOR_PALETTE[rowIdx * 5 + colIdx];
                View swatch = new View(this);
                swatch.setBackground(roundRect(color, 18, cBorder, Math.max(1, dp(0.9f))));
                LinearLayout.LayoutParams swLp = new LinearLayout.LayoutParams(0, dp(38), 1f);
                if (colIdx < 4) swLp.rightMargin = dp(7);
                swatch.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        if (voice == LyricsVoiceHelper.VOICE_MALE) prefs.setDuetMaleColor(color);
                        else if (voice == LyricsVoiceHelper.VOICE_FEMALE) prefs.setDuetFemaleColor(color);
                        else if (voice == LyricsVoiceHelper.VOICE_BOTH) prefs.setDuetBothColor(color);
                        dlg.dismiss();
                        showLyricsColorsDialog(song);
                    }
                });
                row.addView(swatch, swLp);
            }
            box.addView(row, rLp);
        }

        TextView back = new TextView(this);
        back.setText("Volver");
        back.setGravity(Gravity.CENTER);
        back.setTextSize(13);
        back.setTextColor(cTextMuted);
        back.setPadding(dp(8), dp(8), dp(8), dp(2));
        back.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                dlg.dismiss();
                showLyricsColorsDialog(song);
            }
        });
        box.addView(back);
        showRoundedDialog(dlg, box);
    }

    private void launchExportLrc(Song song, LyricsParser.Result loaded) {
        int off = prefs.getLyricsOffsetMs(song.id);
        pendingExportLrcText = LyricsVoiceHelper.stripAllVoiceTagsForExport(LyricsParser.toLrcText(loaded, off));
        String base = song.title.replaceAll("[\\\\/:*?\"<>|]", "_").trim();
        if (base.isEmpty()) base = "letra";
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("text/plain");
        intent.putExtra(Intent.EXTRA_TITLE, base + ".lrc");
        try {
            startActivityForResult(intent, REQ_EXPORT_LRC);
        } catch (Exception e) {
            Toast.makeText(this, "No se pudo abrir el guardador de archivos", Toast.LENGTH_SHORT).show();
        }
    }

    private void exportLrcToUri(Uri uri) {
        if (pendingExportLrcText == null || pendingExportLrcText.isEmpty()) return;
        try (java.io.OutputStream os = getContentResolver().openOutputStream(uri)) {
            if (os != null) {
                os.write(pendingExportLrcText.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                os.flush();
                Toast.makeText(this, "Archivo .lrc exportado ✓", Toast.LENGTH_LONG).show();
            }
        } catch (Exception e) {
            Toast.makeText(this, "No se pudo exportar el archivo .lrc", Toast.LENGTH_SHORT).show();
        } finally {
            pendingExportLrcText = "";
        }
    }

    private void showManualLyricSyncWizard(final Song song, final LyricsParser.Result existing) {
        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(18), dp(18), dp(14));
        box.setBackground(roundRect(cSurface, 18, cBorder, Math.max(1, dp(0.75f))));

        TextView t = new TextView(this);
        t.setText("✍ Pegar y sincronizar letra");
        t.setTextSize(17);
        t.setTypeface(null, Typeface.BOLD);
        t.setTextColor(cText);
        box.addView(t);

        TextView sub = new TextView(this);
        sub.setText("Paso 1: Pega o escribe una línea por verso. Luego tocarás un botón al ritmo de la canción.");
        sub.setTextSize(12);
        sub.setTextColor(cTextMuted);
        sub.setPadding(0, dp(3), 0, dp(10));
        box.addView(sub);

        final EditText et = new EditText(this);
        et.setHint("Pega aquí la letra de «" + song.title + "»…\nCada salto de línea será un verso.");
        et.setTextSize(13);
        et.setTextColor(cText);
        et.setHintTextColor(cTextMuted);
        et.setGravity(Gravity.TOP | Gravity.START);
        et.setMinLines(8);
        et.setMaxLines(12);
        et.setPadding(dp(12), dp(10), dp(12), dp(10));
        et.setBackground(roundRect(cBg, 12, cBorder, Math.max(1, dp(0.75f))));
        if (existing != null && !existing.lines.isEmpty()) {
            StringBuilder pre = new StringBuilder();
            for (LyricsParser.Line l : existing.lines) {
                if (l.text != null && !l.text.trim().isEmpty()) pre.append(l.text.trim()).append('\n');
            }
            et.setText(pre.toString().trim());
        }
        int maxH = Math.min((int) (getResources().getDisplayMetrics().heightPixels * 0.42f), dp(280));
        box.addView(et, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, maxH));

        LinearLayout btns = new LinearLayout(this);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bLp.topMargin = dp(10);

        TextView savePlain = makeSmallPill("Guardar sin tiempos", cSurfaceAlt, cText);
        savePlain.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                String txt = et.getText() != null ? et.getText().toString().trim() : "";
                if (txt.isEmpty()) {
                    Toast.makeText(MainActivity.this, "Pega primero la letra", Toast.LENGTH_SHORT).show();
                    return;
                }
                LyricsParser.Result res = LyricsParser.parseLrcText(txt, "Manual");
                if (res != null && !res.lines.isEmpty()) {
                    LyricsStore.save(MainActivity.this, song.id, txt, LyricsStore.ORIGIN_MANUAL, "Pegada a mano");
                    manualLyricsCache.put(song.id, res);
                    rawLyricsTextCache.put(song.id, txt);
                    indexLyricsResult(song.id, res);
                    dlg.dismiss();
                    showLyricsDialog(song);
                    Toast.makeText(MainActivity.this, "Letra manual guardada ✓", Toast.LENGTH_SHORT).show();
                }
            }
        });
        btns.addView(savePlain, makePillLp(1f, dp(8)));

        TextView startTap = makeSmallPill("▶ Sincronizar tocando", cPrimary, Color.WHITE);
        startTap.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                String txt = et.getText() != null ? et.getText().toString() : "";
                List<String> lines = new ArrayList<>();
                for (String raw : txt.replace("\r\n", "\n").replace("\r", "\n").split("\n")) {
                    String s = raw.trim();
                    if (!s.isEmpty()) lines.add(s);
                }
                if (lines.isEmpty()) {
                    Toast.makeText(MainActivity.this, "Escribe al menos una línea", Toast.LENGTH_SHORT).show();
                    return;
                }
                dlg.dismiss();
                openTapSyncDialog(song, lines);
            }
        });
        btns.addView(startTap, makePillLp(1.25f, 0));
        box.addView(btns, bLp);

        TextView cancel = new TextView(this);
        cancel.setText("Cancelar");
        cancel.setGravity(Gravity.CENTER);
        cancel.setTextSize(13);
        cancel.setTextColor(cTextMuted);
        cancel.setPadding(dp(8), dp(10), dp(8), dp(2));
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); }
        });
        box.addView(cancel);

        showRoundedDialog(dlg, box);
    }

    private void openTapSyncDialog(final Song song, final List<String> lines) {
        if (musicService == null) {
            Toast.makeText(this, "Reproduce la canción primero", Toast.LENGTH_SHORT).show();
            return;
        }
        // Si no está sonando esta canción, la arrancamos desde 0:00
        if (musicService.getCurrentSong() == null || musicService.getCurrentSong().id != song.id) {
            List<Song> one = new ArrayList<>();
            one.add(song);
            musicService.playQueue(one, 0);
        } else {
            musicService.seekTo(0);
            if (!musicService.isPlaying()) musicService.togglePlayPause();
        }

        final int n = lines.size();
        final String[] cleanLines = new String[n];
        final int[] voices = new int[n];
        final boolean[] hasExplicitVoice = new boolean[n];
        for (int i = 0; i < n; i++) {
            int parsedV = LyricsVoiceHelper.parseVoice(lines.get(i));
            voices[i] = parsedV;
            hasExplicitVoice[i] = (parsedV != LyricsVoiceHelper.VOICE_NONE);
            cleanLines[i] = LyricsVoiceHelper.stripVoiceTag(lines.get(i));
        }
        final int[] selectedVoice = new int[]{n > 0 ? voices[0] : LyricsVoiceHelper.VOICE_NONE};

        final long[] stampedMs = new long[n];
        java.util.Arrays.fill(stampedMs, -1L);
        final int[] curIdx = new int[]{0};
        final boolean showTs = prefs.isShowLyricsTimestamps();

        final Dialog dlg = new Dialog(this, android.R.style.Theme_DeviceDefault_NoActionBar);
        Window w = dlg.getWindow();
        if (w != null) w.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor("#090C12"));
        root.setPadding(dp(18), dp(22), dp(18), dp(20));

        TextView hdr = new TextView(this);
        hdr.setText("Sincronización manual · " + song.title);
        hdr.setTextSize(14);
        hdr.setTypeface(null, Typeface.BOLD);
        hdr.setTextColor(Color.parseColor("#81C995"));
        hdr.setSingleLine(true);
        hdr.setEllipsize(TextUtils.TruncateAt.END);
        root.addView(hdr);

        final TextView progressTv = new TextView(this);
        progressTv.setTextSize(13);
        progressTv.setTextColor(Color.parseColor("#9BA7B4"));
        progressTv.setPadding(0, dp(6), 0, dp(18));
        root.addView(progressTv);

        final TextView prevTv = new TextView(this);
        prevTv.setTextSize(15);
        prevTv.setTextColor(Color.parseColor("#6E7B8B"));
        prevTv.setGravity(Gravity.CENTER);
        prevTv.setPadding(dp(8), dp(10), dp(8), dp(10));
        root.addView(prevTv);

        final TextView currTv = new TextView(this);
        currTv.setTextSize(23);
        currTv.setTypeface(null, Typeface.BOLD);
        currTv.setTextColor(Color.WHITE);
        currTv.setGravity(Gravity.CENTER);
        currTv.setPadding(dp(14), dp(22), dp(14), dp(22));
        currTv.setBackground(roundRect(Color.parseColor("#13261C"), 18, Color.parseColor("#2E5E42"), Math.max(1, dp(1))));
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        cLp.topMargin = dp(10);
        cLp.bottomMargin = dp(10);
        root.addView(currTv, cLp);

        final TextView nextTv = new TextView(this);
        nextTv.setTextSize(15);
        nextTv.setTextColor(Color.parseColor("#9BA7B4"));
        nextTv.setGravity(Gravity.CENTER);
        nextTv.setPadding(dp(8), dp(10), dp(8), dp(14));
        root.addView(nextTv);

        // Selector rápido de voz para dueto (Normal / Hombre / Mujer / Juntos)
        LinearLayout voiceRow = new LinearLayout(this);
        voiceRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams vrLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        vrLp.bottomMargin = dp(10);
        final int[] voiceIds = new int[]{
                LyricsVoiceHelper.VOICE_NONE,
                LyricsVoiceHelper.VOICE_MALE,
                LyricsVoiceHelper.VOICE_FEMALE,
                LyricsVoiceHelper.VOICE_BOTH
        };
        final TextView[] voiceBtns = new TextView[4];
        for (int vi = 0; vi < 4; vi++) {
            final int vCode = voiceIds[vi];
            voiceBtns[vi] = makeSmallPill(LyricsVoiceHelper.getVoiceLabel(vCode),
                    Color.parseColor("#1B2330"), Color.parseColor("#CBD5E1"));
            voiceBtns[vi].setTextSize(11);
            voiceRow.addView(voiceBtns[vi], makePillLp(1f, vi < 3 ? dp(5) : 0));
        }
        root.addView(voiceRow, vrLp);

        final Runnable refreshView = new Runnable() {
            @Override public void run() {
                int i = curIdx[0];
                int curV = i < n ? voices[i] : selectedVoice[0];
                if (showTs) {
                    int pos = musicService != null ? Math.max(0, musicService.getCurrentPosition()) : 0;
                    progressTv.setText("Línea " + Math.min(i + 1, n) + " de " + n
                            + "  ·  " + LyricsVoiceHelper.getVoiceLabel(curV)
                            + "  ·  " + formatMs(pos));
                    prevTv.setText(i > 0 ? "✓ " + cleanLines[i - 1]
                            + (stampedMs[i - 1] >= 0 ? " (" + formatMs(stampedMs[i - 1]) + ")" : "") : "");
                } else {
                    progressTv.setText("Línea " + Math.min(i + 1, n) + " de " + n
                            + "  ·  Voz: " + LyricsVoiceHelper.getVoiceLabel(curV));
                    prevTv.setText(i > 0 ? "✓ " + cleanLines[i - 1] : "");
                }
                if (i > 0) {
                    int pv = voices[i - 1];
                    int pCol = pv == LyricsVoiceHelper.VOICE_MALE ? prefs.getDuetMaleColor()
                            : pv == LyricsVoiceHelper.VOICE_FEMALE ? prefs.getDuetFemaleColor()
                            : pv == LyricsVoiceHelper.VOICE_BOTH ? prefs.getDuetBothColor()
                            : Color.parseColor("#6E7B8B");
                    prevTv.setTextColor(LyricsVoiceHelper.withAlpha(pCol, 185));
                }

                // Teñir borde y fondo de la línea actual según voz seleccionada
                int accent = curV == LyricsVoiceHelper.VOICE_MALE ? prefs.getDuetMaleColor()
                        : curV == LyricsVoiceHelper.VOICE_FEMALE ? prefs.getDuetFemaleColor()
                        : curV == LyricsVoiceHelper.VOICE_BOTH ? prefs.getDuetBothColor()
                        : Color.parseColor("#2E5E42");
                int cardBg = curV == LyricsVoiceHelper.VOICE_NONE ? Color.parseColor("#13261C")
                        : LyricsVoiceHelper.withAlpha(accent, 36);
                currTv.setBackground(roundRect(cardBg, 18, accent, Math.max(1, dp(1.2f))));
                currTv.setTextColor(curV == LyricsVoiceHelper.VOICE_NONE ? Color.WHITE : accent);

                if (i < n) {
                    currTv.setText(cleanLines[i]);
                } else {
                    currTv.setText("¡Todas las líneas marcadas!\nToca «💾 Guardar» abajo.");
                }
                nextTv.setText(i + 1 < n ? "Siguiente: " + cleanLines[i + 1] : "");

                // Actualizar estado visual de los botones de voz
                for (int vi = 0; vi < 4; vi++) {
                    int code = voiceIds[vi];
                    boolean active = (curV == code);
                    int vCol = code == LyricsVoiceHelper.VOICE_MALE ? prefs.getDuetMaleColor()
                            : code == LyricsVoiceHelper.VOICE_FEMALE ? prefs.getDuetFemaleColor()
                            : code == LyricsVoiceHelper.VOICE_BOTH ? prefs.getDuetBothColor()
                            : Color.parseColor("#94A3B8");
                    if (active) {
                        voiceBtns[vi].setBackground(roundRect(LyricsVoiceHelper.withAlpha(vCol, 55), 12,
                                vCol, Math.max(1, dp(1f))));
                        voiceBtns[vi].setTextColor(Color.WHITE);
                    } else {
                        voiceBtns[vi].setBackground(roundRect(Color.parseColor("#161D28"), 12, 0, 0));
                        voiceBtns[vi].setTextColor(Color.parseColor("#94A3B8"));
                    }
                }
            }
        };

        for (int vi = 0; vi < 4; vi++) {
            final int vCode = voiceIds[vi];
            voiceBtns[vi].setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    selectedVoice[0] = vCode;
                    if (curIdx[0] < n) {
                        voices[curIdx[0]] = vCode;
                        hasExplicitVoice[curIdx[0]] = true;
                    }
                    refreshView.run();
                }
            });
        }
        refreshView.run();

        // Botón gigante para marcar el segundo exacto de entrada de cada línea
        TextView tapBtn = new TextView(this);
        tapBtn.setText("⏺  MARCAR LÍNEA AQUÍ");
        tapBtn.setTextSize(20);
        tapBtn.setTypeface(null, Typeface.BOLD);
        tapBtn.setTextColor(Color.WHITE);
        tapBtn.setGravity(Gravity.CENTER);
        tapBtn.setBackground(roundRect(Color.parseColor("#1A73E8"), 20, 0, 0));
        tapBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (curIdx[0] >= n) return;
                long nowPos = musicService != null ? Math.max(0L, musicService.getCurrentPosition()) : 0L;
                stampedMs[curIdx[0]] = nowPos;
                curIdx[0]++;
                // Mantiene la misma voz para la siguiente línea salvo que ya trajera una voz guardada
                if (curIdx[0] < n) {
                    if (hasExplicitVoice[curIdx[0]]) {
                        selectedVoice[0] = voices[curIdx[0]];
                    } else {
                        voices[curIdx[0]] = selectedVoice[0];
                    }
                }
                refreshView.run();
            }
        });
        root.addView(tapBtn, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(88)));

        LinearLayout botRow = new LinearLayout(this);
        botRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams brLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        brLp.topMargin = dp(12);

        TextView undoBtn = makeSmallPill("⏪ Rehacer", Color.parseColor("#1B2330"), Color.WHITE);
        undoBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (curIdx[0] > 0) {
                    curIdx[0]--;
                    selectedVoice[0] = voices[curIdx[0]];
                    long rewind = stampedMs[curIdx[0]] > 1500 ? stampedMs[curIdx[0]] - 1500 : 0;
                    if (musicService != null) musicService.seekTo((int) rewind);
                    refreshView.run();
                }
            }
        });
        botRow.addView(undoBtn, makePillLp(1f, dp(6)));

        TextView ppBtn = makeSmallPill("⏯ Pausa/Seguir", Color.parseColor("#1B2330"), Color.WHITE);
        ppBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (musicService != null) musicService.togglePlayPause();
                refreshView.run();
            }
        });
        botRow.addView(ppBtn, makePillLp(1f, dp(6)));

        TextView saveBtn = makeSmallPill("💾 Guardar", Color.parseColor("#2E7D32"), Color.WHITE);
        saveBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                StringBuilder lrc = new StringBuilder();
                long lastT = 0;
                for (int i = 0; i < n; i++) {
                    long t = stampedMs[i] >= 0 ? stampedMs[i] : lastT + 2000L;
                    lastT = t;
                    String tagged = LyricsVoiceHelper.applyVoiceTag(cleanLines[i], voices[i]);
                    lrc.append('[').append(LyricsParser.formatLrcTime(t)).append(']').append(tagged).append('\n');
                }
                String raw = lrc.toString();
                LyricsParser.Result parsed = LyricsParser.parseLrcText(raw, "Manual (sincronizada a mano)");
                if (parsed != null && !parsed.lines.isEmpty()) {
                    LyricsStore.save(MainActivity.this, song.id, raw, LyricsStore.ORIGIN_MANUAL, "Sincronizada línea por línea");
                    prefs.setLyricsOffsetMs(song.id, 0);
                    manualLyricsCache.put(song.id, parsed);
                    rawLyricsTextCache.put(song.id, raw);
                    indexLyricsResult(song.id, parsed);
                    if (activeSyncNoteId > 0 && db != null) {
                        LibraryDb.LyricNote ln = db.getLyricNote(activeSyncNoteId);
                        if (ln != null) {
                            db.saveLyricNote(ln.id, ln.title, ln.artist, raw, song.id);
                        }
                        activeSyncNoteId = -1L;
                    }
                    Toast.makeText(MainActivity.this, "¡Letra sincronizada guardada en la canción y en el Bloc! ✓", Toast.LENGTH_LONG).show();
                }
                dlg.dismiss();
                showLyricsDialog(song);
            }
        });
        botRow.addView(saveBtn, makePillLp(1.1f, 0));
        root.addView(botRow, brLp);

        TextView exitBtn = new TextView(this);
        exitBtn.setText("Cancelar y salir");
        exitBtn.setGravity(Gravity.CENTER);
        exitBtn.setTextSize(13);
        exitBtn.setTextColor(Color.parseColor("#9BA7B4"));
        exitBtn.setPadding(dp(8), dp(12), dp(8), dp(2));
        exitBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { activeSyncNoteId = -1L; dlg.dismiss(); }
        });
        root.addView(exitBtn);

        dlg.setOnDismissListener(new android.content.DialogInterface.OnDismissListener() {
            @Override public void onDismiss(android.content.DialogInterface d) {
                activeSyncNoteId = -1L;
            }
        });
        dlg.setContentView(root);
        dlg.show();
    }

    private void showEditLyricsLinesDialog(final Song song, final LyricsParser.Result current) {
        final List<LyricsParser.Line> editable = new ArrayList<>();
        if (current != null && current.lines != null) {
            for (LyricsParser.Line l : current.lines) {
                editable.add(new LyricsParser.Line(l.timeMs, l.text, l.words));
            }
        }
        final boolean showTs = prefs.isShowLyricsTimestamps();
        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(16), dp(16), dp(12));
        box.setBackground(roundRect(cSurface, 18, cBorder, Math.max(1, dp(0.75f))));

        TextView t = new TextView(this);
        t.setText(showTs ? "✎ Editar líneas, voces y tiempos" : "✎ Editar líneas y voces (Dueto)");
        t.setTextSize(17);
        t.setTypeface(null, Typeface.BOLD);
        t.setTextColor(cText);
        box.addView(t);

        TextView sub = new TextView(this);
        sub.setText(showTs
                ? "Toca cualquier línea para cambiar su texto, voz (Hombre/Mujer/Juntos) o tiempo."
                : "Toca cualquier línea para cambiar su texto o asignar voz: 🔵 Hombre, 🌸 Mujer o 🟣 Juntos.");
        sub.setTextSize(12);
        sub.setTextColor(cTextMuted);
        sub.setPadding(0, dp(2), 0, dp(8));
        box.addView(sub);

        ScrollView sv = new ScrollView(this);
        final LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        sv.addView(col);
        int maxH = Math.min((int) (getResources().getDisplayMetrics().heightPixels * 0.56f), dp(400));
        box.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, maxH));

        final Runnable[] renderRef = new Runnable[1];
        renderRef[0] = new Runnable() {
            @Override public void run() {
                col.removeAllViews();
                for (int i = 0; i < editable.size(); i++) {
                    final int idx = i;
                    final LyricsParser.Line line = editable.get(i);
                    int voice = LyricsVoiceHelper.parseVoice(line.text);
                    String cleanText = LyricsVoiceHelper.stripVoiceTag(line.text);
                    String dot = voice == LyricsVoiceHelper.VOICE_MALE ? "● "
                            : voice == LyricsVoiceHelper.VOICE_FEMALE ? "● "
                            : voice == LyricsVoiceHelper.VOICE_BOTH ? "● " : "";
                    int vCol = voice == LyricsVoiceHelper.VOICE_MALE ? prefs.getDuetMaleColor()
                            : voice == LyricsVoiceHelper.VOICE_FEMALE ? prefs.getDuetFemaleColor()
                            : voice == LyricsVoiceHelper.VOICE_BOTH ? prefs.getDuetBothColor()
                            : cText;
                    TextView row = new TextView(MainActivity.this);
                    String ts = showTs
                            ? (line.timeMs >= 0 ? "[" + LyricsParser.formatLrcTime(line.timeMs) + "]  " : "[--:--.--]  ")
                            : "";
                    row.setText(dot + ts + cleanText);
                    row.setTextSize(13);
                    row.setTextColor(vCol);
                    row.setPadding(dp(10), dp(9), dp(10), dp(9));
                    int bg = voice == LyricsVoiceHelper.VOICE_NONE ? cBg : LyricsVoiceHelper.withAlpha(vCol, 28);
                    int bd = voice == LyricsVoiceHelper.VOICE_NONE ? cBorder : LyricsVoiceHelper.withAlpha(vCol, 110);
                    row.setBackground(roundRect(bg, 10, bd, Math.max(1, dp(0.6f))));
                    LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    rlp.bottomMargin = dp(5);
                    row.setOnClickListener(new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            showEditSingleLyricLineDialog(editable, idx, renderRef[0]);
                        }
                    });
                    col.addView(row, rlp);
                }
            }
        };
        renderRef[0].run();

        LinearLayout bot = new LinearLayout(this);
        bot.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bLp.topMargin = dp(10);

        TextView addBtn = makeSmallPill("+ Línea", cSurfaceAlt, cText);
        addBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                long tNew = editable.isEmpty() ? 0L : Math.max(0L, editable.get(editable.size() - 1).timeMs + 3000L);
                editable.add(new LyricsParser.Line(tNew, "Nueva línea"));
                renderRef[0].run();
                showEditSingleLyricLineDialog(editable, editable.size() - 1, renderRef[0]);
            }
        });
        bot.addView(addBtn, makePillLp(0.85f, dp(6)));

        TextView saveAll = makeSmallPill("💾 Guardar cambios", cPrimary, Color.WHITE);
        saveAll.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean hasSynced = false;
                for (LyricsParser.Line l : editable) {
                    if (l.timeMs >= 0) { hasSynced = true; break; }
                }
                LyricsParser.Result updated = new LyricsParser.Result(editable, hasSynced, "Manual (editada)");
                String raw = LyricsParser.toLrcText(updated, 0L);
                LyricsStore.save(MainActivity.this, song.id, raw, LyricsStore.ORIGIN_MANUAL, "Editada manualmente");
                manualLyricsCache.put(song.id, updated);
                rawLyricsTextCache.put(song.id, raw);
                indexLyricsResult(song.id, updated);
                dlg.dismiss();
                showLyricsDialog(song);
                Toast.makeText(MainActivity.this, "Cambios guardados en la letra ✓", Toast.LENGTH_SHORT).show();
            }
        });
        bot.addView(saveAll, makePillLp(1.4f, 0));
        box.addView(bot, bLp);

        TextView close = new TextView(this);
        close.setText("Cerrar");
        close.setGravity(Gravity.CENTER);
        close.setTextSize(13);
        close.setTextColor(cTextMuted);
        close.setPadding(dp(8), dp(8), dp(8), dp(2));
        close.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); }
        });
        box.addView(close);
        showRoundedDialog(dlg, box);
    }

    private void showEditSingleLyricLineDialog(final List<LyricsParser.Line> editable, final int idx, final Runnable onDone) {
        final LyricsParser.Line line = editable.get(idx);
        final int[] chosenVoice = new int[]{LyricsVoiceHelper.parseVoice(line.text)};
        final String initialClean = LyricsVoiceHelper.stripVoiceTag(line.text);
        final boolean showTs = prefs.isShowLyricsTimestamps();

        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(16), dp(18), dp(14));
        box.setBackground(roundRect(cSurface, 18, cBorder, Math.max(1, dp(0.75f))));

        TextView t = new TextView(this);
        t.setText("Editar línea #" + (idx + 1));
        t.setTextSize(16);
        t.setTypeface(null, Typeface.BOLD);
        t.setTextColor(cText);
        box.addView(t);

        // Selector de voz para dueto
        TextView vLbl = new TextView(this);
        vLbl.setText("¿Quién canta esta línea?");
        vLbl.setTextSize(12);
        vLbl.setTextColor(cTextMuted);
        vLbl.setPadding(0, dp(8), 0, dp(5));
        box.addView(vLbl);

        LinearLayout vRow = new LinearLayout(this);
        vRow.setOrientation(LinearLayout.HORIZONTAL);
        final int[] vCodes = new int[]{
                LyricsVoiceHelper.VOICE_NONE,
                LyricsVoiceHelper.VOICE_MALE,
                LyricsVoiceHelper.VOICE_FEMALE,
                LyricsVoiceHelper.VOICE_BOTH
        };
        final TextView[] vBtns = new TextView[4];
        for (int vi = 0; vi < 4; vi++) {
            final int vc = vCodes[vi];
            vBtns[vi] = makeSmallPill(LyricsVoiceHelper.getVoiceLabel(vc), cSurfaceAlt, cText);
            vBtns[vi].setTextSize(10);
            vRow.addView(vBtns[vi], makePillLp(1f, vi < 3 ? dp(4) : 0));
        }
        box.addView(vRow);

        final Runnable refreshVoiceBtns = new Runnable() {
            @Override public void run() {
                for (int vi = 0; vi < 4; vi++) {
                    int vc = vCodes[vi];
                    boolean active = (chosenVoice[0] == vc);
                    int col = vc == LyricsVoiceHelper.VOICE_MALE ? prefs.getDuetMaleColor()
                            : vc == LyricsVoiceHelper.VOICE_FEMALE ? prefs.getDuetFemaleColor()
                            : vc == LyricsVoiceHelper.VOICE_BOTH ? prefs.getDuetBothColor()
                            : cPrimary;
                    if (active) {
                        vBtns[vi].setBackground(roundRect(LyricsVoiceHelper.withAlpha(col, 42), 10, col, Math.max(1, dp(0.9f))));
                        vBtns[vi].setTextColor(col);
                    } else {
                        vBtns[vi].setBackground(roundRect(cSurfaceAlt, 10, 0, 0));
                        vBtns[vi].setTextColor(cTextMuted);
                    }
                }
            }
        };
        for (int vi = 0; vi < 4; vi++) {
            final int vc = vCodes[vi];
            vBtns[vi].setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { chosenVoice[0] = vc; refreshVoiceBtns.run(); }
            });
        }
        refreshVoiceBtns.run();

        final EditText timeEt = new EditText(this);
        timeEt.setText(line.timeMs >= 0 ? LyricsParser.formatLrcTime(line.timeMs) : "00:00.00");
        timeEt.setHint("mm:ss.cc (ej. 01:12.50)");
        timeEt.setTextSize(14);
        timeEt.setTextColor(cText);
        timeEt.setHintTextColor(cTextMuted);
        timeEt.setSingleLine(true);
        timeEt.setPadding(dp(10), dp(8), dp(10), dp(8));
        timeEt.setBackground(roundRect(cBg, 10, cBorder, Math.max(1, dp(0.75f))));
        final LinearLayout timeWrap = new LinearLayout(this);
        timeWrap.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tLp.topMargin = dp(10);
        timeWrap.addView(timeEt, tLp);

        // Atajos rápidos −100 / +100 ms
        LinearLayout nudge = new LinearLayout(this);
        nudge.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams nLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        nLp.topMargin = dp(6);
        final int[] nDeltas = new int[]{-500, -100, 100, 500};
        for (int i = 0; i < nDeltas.length; i++) {
            final int d = nDeltas[i];
            TextView nb = makeSmallPill((d > 0 ? "+" : "") + d + "ms", cSurfaceAlt, cText);
            nb.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    long base = LyricsParser.parseTimeStringMs(timeEt.getText().toString());
                    if (base < 0) base = Math.max(0L, line.timeMs);
                    timeEt.setText(LyricsParser.formatLrcTime(Math.max(0L, base + d)));
                }
            });
            nudge.addView(nb, makePillLp(1f, i < 3 ? dp(4) : 0));
        }
        timeWrap.addView(nudge, nLp);
        timeWrap.setVisibility(showTs ? View.VISIBLE : View.GONE);
        box.addView(timeWrap);

        final EditText textEt = new EditText(this);
        textEt.setText(initialClean);
        textEt.setHint("Texto de la línea");
        textEt.setTextSize(14);
        textEt.setTextColor(cText);
        textEt.setHintTextColor(cTextMuted);
        textEt.setPadding(dp(10), dp(8), dp(10), dp(8));
        textEt.setBackground(roundRect(cBg, 10, cBorder, Math.max(1, dp(0.75f))));
        LinearLayout.LayoutParams xLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        xLp.topMargin = dp(10);
        box.addView(textEt, xLp);

        LinearLayout bot = new LinearLayout(this);
        bot.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bLp.topMargin = dp(12);

        TextView delBtn = makeSmallPill("🗑 Borrar", cSurfaceAlt, Color.parseColor("#D93025"));
        delBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                editable.remove(idx);
                dlg.dismiss();
                if (onDone != null) onDone.run();
            }
        });
        bot.addView(delBtn, makePillLp(0.9f, dp(6)));

        TextView okBtn = makeSmallPill("Aplicar", cPrimary, Color.WHITE);
        okBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                long newMs = line.timeMs;
                if (showTs) {
                    long parsed = LyricsParser.parseTimeStringMs(timeEt.getText().toString());
                    if (parsed >= 0) newMs = parsed;
                }
                String newTxt = textEt.getText() != null ? textEt.getText().toString().trim() : "";
                if (newTxt.isEmpty()) newTxt = "♪";
                String tagged = LyricsVoiceHelper.applyVoiceTag(newTxt, chosenVoice[0]);
                editable.set(idx, new LyricsParser.Line(newMs, tagged, null));
                java.util.Collections.sort(editable, new java.util.Comparator<LyricsParser.Line>() {
                    @Override public int compare(LyricsParser.Line a, LyricsParser.Line b) {
                        return Long.compare(a.timeMs, b.timeMs);
                    }
                });
                dlg.dismiss();
                if (onDone != null) onDone.run();
            }
        });
        bot.addView(okBtn, makePillLp(1.3f, 0));
        box.addView(bot, bLp);
        showRoundedDialog(dlg, box);
    }

    private void loadExternalLrcFromUri(Uri uri, long songId) {
        try (InputStream is = getContentResolver().openInputStream(uri)) {
            LyricsParser.Result r = LyricsParser.parseFromStream(is, "Manual (.lrc)");
            if (r != null && !r.lines.isEmpty()) {
                String raw = LyricsParser.toLrcText(r, 0L);
                LyricsStore.save(this, songId, raw, LyricsStore.ORIGIN_MANUAL, ".lrc importado");
                manualLyricsCache.put(songId, r);
                rawLyricsTextCache.put(songId, raw);
                indexLyricsResult(songId, r);
                Toast.makeText(this, "Letras cargadas (" + r.lines.size() + " líneas) ✓", Toast.LENGTH_SHORT).show();
                Song s = songById.get(songId);
                if (s != null) showLyricsDialog(s);
            } else {
                Toast.makeText(this, "No se encontraron líneas válidas en ese archivo", Toast.LENGTH_SHORT).show();
            }
        } catch (Exception e) {
            Toast.makeText(this, "No se pudo leer el archivo .lrc", Toast.LENGTH_SHORT).show();
        }
    }

    private void loadExternalSubtitleFromUri(Uri uri, long songId) {
        try (InputStream is = getContentResolver().openInputStream(uri)) {
            List<SubtitleParser.Cue> cues = SubtitleParser.parseStream(is, uri.getLastPathSegment());
            if (cues != null && !cues.isEmpty()) {
                manualSubCache.put(songId, cues);
                Toast.makeText(this, "Subtítulos cargados (" + cues.size() + " frases) ✓", Toast.LENGTH_SHORT).show();
                Song s = songById.get(songId);
                if (s != null) showSubtitlesPreviewDialog(s);
            } else {
                Toast.makeText(this, "El archivo no contiene subtítulos SRT/ASS válidos", Toast.LENGTH_SHORT).show();
            }
        } catch (Exception e) {
            Toast.makeText(this, "No se pudo leer el archivo de subtítulos", Toast.LENGTH_SHORT).show();
        }
    }

    private void showSubtitlesPreviewDialog(final Song song) {
        if (song == null) return;
        List<SubtitleParser.Cue> cues = manualSubCache.get(song.id);
        if (cues == null) cues = SubtitleParser.findAndLoadForMedia(song.path);

        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(20), dp(20), dp(14));
        box.setBackground(roundRect(cSurface, 18, cBorder, Math.max(1, dp(0.75f))));

        TextView title = new TextView(this);
        title.setText("Subtítulos (SRT / ASS)");
        title.setTextSize(18);
        title.setTypeface(null, Typeface.BOLD);
        title.setTextColor(cText);
        box.addView(title);

        box.addView(makeMenuRow("📂  Cargar archivo .srt / .ass…", cPrimary, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dlg.dismiss();
                pendingPickerSongId = song.id;
                Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.setType("*/*");
                try {
                    startActivityForResult(intent, REQ_PICK_SUB);
                } catch (Exception e) {
                    Toast.makeText(MainActivity.this, "No se pudo abrir el selector", Toast.LENGTH_SHORT).show();
                }
            }
        }));

        if (cues != null && !cues.isEmpty()) {
            // Muestra vista previa con salto rápido al tocar
            ScrollView sv = new ScrollView(this);
            LinearLayout list = new LinearLayout(this);
            list.setOrientation(LinearLayout.VERTICAL);
            int limit = Math.min(80, cues.size());
            for (int i = 0; i < limit; i++) {
                final SubtitleParser.Cue cue = cues.get(i);
                TextView tv = new TextView(this);
                tv.setText(formatMs(cue.startMs) + "  " + cue.text);
                tv.setTextSize(13);
                tv.setTextColor(cText);
                tv.setPadding(dp(10), dp(8), dp(10), dp(8));
                tv.setBackground(roundRect(cSurfaceAlt, 10, 0, 0));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.bottomMargin = dp(6);
                tv.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        if (musicService != null && musicService.getCurrentSong() != null && musicService.getCurrentSong().id == song.id) {
                            musicService.seekTo((int) Math.max(0, cue.startMs - prefs.getAudioDelayMs()));
                            dlg.dismiss();
                        }
                    }
                });
                list.addView(tv, lp);
            }
            sv.addView(list);
            box.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(280)));
        } else {
            TextView empty = new TextView(this);
            empty.setText("No se encontraron subtítulos SRT/ASS junto a este archivo.\nLos videos también cargan subtítulos SRT/ASS incrustados o externos en el Bloque 6.");
            empty.setTextSize(13);
            empty.setTextColor(cTextMuted);
            empty.setPadding(0, dp(8), 0, dp(10));
            box.addView(empty);
        }

        TextView close = new TextView(this);
        close.setText("Cerrar");
        close.setGravity(Gravity.CENTER);
        close.setTextSize(14);
        close.setTypeface(null, Typeface.BOLD);
        close.setTextColor(cTextMuted);
        close.setPadding(dp(12), dp(12), dp(12), dp(4));
        close.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); }
        });
        box.addView(close);

        showRoundedDialog(dlg, box);
    }

    // ---- Bloque 5: Red y Streaming (Radio/HLS/DASH, UPnP/DLNA, FTP, SMB y Control Remoto Wi-Fi) ----
    private View buildNetworkPanel() {
        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(cBg);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(16), dp(8), dp(16), dp(28));

        // 1) Tarjeta Control Remoto Wi-Fi
        LinearLayout remCard = new LinearLayout(this);
        remCard.setOrientation(LinearLayout.VERTICAL);
        remCard.setBackground(roundRect(cSurfaceAlt, 18, cBorder, Math.max(1, dp(0.75f))));
        remCard.setPadding(dp(16), dp(14), dp(16), dp(14));

        LinearLayout remTop = new LinearLayout(this);
        remTop.setOrientation(LinearLayout.HORIZONTAL);
        remTop.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout remTexts = new LinearLayout(this);
        remTexts.setOrientation(LinearLayout.VERTICAL);
        TextView remTitle = new TextView(this);
        remTitle.setText("📱 Control remoto y envío por Wi-Fi");
        remTitle.setTextSize(15);
        remTitle.setTypeface(null, Typeface.BOLD);
        remTitle.setTextColor(cText);
        remTexts.addView(remTitle);

        boolean remOn = remoteServer != null && remoteServer.isRunning();
        TextView remSub = new TextView(this);
        remSub.setText(remOn
                ? "Abre en tu PC u otro teléfono: http://" + remoteServer.getLocalIp() + ":" + RemoteServer.PORT + "\nPIN: " + remoteServer.getPin() + " · Controla, sube y descarga canciones sin cables ni perder calidad."
                : "Apagado · Enciéndelo para controlar, subir o descargar canciones en calidad original por tu misma Wi-Fi.");
        remSub.setTextSize(12);
        remSub.setTextColor(remOn ? cGreen : cTextMuted);
        remTexts.addView(remSub);
        remTop.addView(remTexts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final Switch remSw = new Switch(this);
        remSw.setChecked(remOn);
        remSw.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (remSw.isChecked()) {
                    if (remoteServer == null) {
                        remoteServer = new RemoteServer(MainActivity.this, new RemoteServer.Controller() {
                            @Override public MusicService getMusicService() { return musicService; }
                            @Override
                            public void onRemoteCommand(final String cmd) {
                                runOnUiThread(new Runnable() {
                                    @Override
                                    public void run() {
                                        if (cmd != null && cmd.startsWith("uploaded:")) {
                                            String fn = cmd.substring(9);
                                            Toast.makeText(MainActivity.this,
                                                    "Recibida por Wi-Fi: " + fn + " ✓", Toast.LENGTH_LONG).show();
                                            loadSongsFromDevice();
                                        }
                                        updateMiniPlayer();
                                    }
                                });
                            }
                        });
                    }
                    remoteServer.start();
                    Toast.makeText(MainActivity.this,
                            "Control y envío Wi-Fi encendido (PIN: " + remoteServer.getPin() + ")", Toast.LENGTH_LONG).show();
                } else if (remoteServer != null) {
                    remoteServer.stop();
                    Toast.makeText(MainActivity.this, "Control remoto apagado", Toast.LENGTH_SHORT).show();
                }
                renderExploreTab();
            }
        });
        remTop.addView(remSw);
        remCard.addView(remTop);

        TextView syncBtn = new TextView(this);
        syncBtn.setText("🔄 Sincronizar solo canciones nuevas desde otro teléfono");
        syncBtn.setTextSize(12);
        syncBtn.setTypeface(null, Typeface.BOLD);
        syncBtn.setGravity(Gravity.CENTER);
        syncBtn.setTextColor(cPrimary);
        syncBtn.setBackground(roundRect(cPrimarySoft, 12, 0, 0));
        syncBtn.setPadding(dp(12), dp(10), dp(12), dp(10));
        LinearLayout.LayoutParams syLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        syLp.topMargin = dp(10);
        syncBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showWifiSyncDialog(); }
        });
        remCard.addView(syncBtn, syLp);

        col.addView(remCard);

        // 2) Tarjeta Red Local (UPnP/DLNA, FTP, SMB)
        LinearLayout lanCard = new LinearLayout(this);
        lanCard.setOrientation(LinearLayout.VERTICAL);
        lanCard.setBackground(roundRect(cSurfaceAlt, 18, cBorder, Math.max(1, dp(0.75f))));
        lanCard.setPadding(dp(16), dp(14), dp(16), dp(14));
        LinearLayout.LayoutParams lLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lLp.topMargin = dp(12);

        TextView lanTitle = new TextView(this);
        lanTitle.setText("🏠 Carpetas en red local / NAS");
        lanTitle.setTextSize(15);
        lanTitle.setTypeface(null, Typeface.BOLD);
        lanTitle.setTextColor(cText);
        lanTitle.setPadding(0, 0, 0, dp(10));
        lanCard.addView(lanTitle);

        lanCard.addView(makeMenuRow("📡  Buscar servidores UPnP / DLNA", cPrimary, new View.OnClickListener() {
            @Override public void onClick(View v) { scanAndShowDlnaServers(); }
        }));
        lanCard.addView(makeMenuRow("📂  Conectar servidor FTP", cText, new View.OnClickListener() {
            @Override public void onClick(View v) { showFtpConnectDialog(); }
        }));
        lanCard.addView(makeMenuRow("💻  Guardar ruta SMB (Windows / NAS)", cTextMuted, new View.OnClickListener() {
            @Override public void onClick(View v) { showAddStreamDialog("smb"); }
        }));
        col.addView(lanCard, lLp);

        // 3) Streams de Internet (Radio, HTTP/HTTPS, HLS .m3u8, DASH .mpd)
        LinearLayout stCard = new LinearLayout(this);
        stCard.setOrientation(LinearLayout.VERTICAL);
        stCard.setBackground(roundRect(cSurfaceAlt, 18, cBorder, Math.max(1, dp(0.75f))));
        stCard.setPadding(dp(16), dp(14), dp(16), dp(14));
        LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        stLp.topMargin = dp(12);

        LinearLayout stTop = new LinearLayout(this);
        stTop.setOrientation(LinearLayout.HORIZONTAL);
        stTop.setGravity(Gravity.CENTER_VERTICAL);
        TextView stTitle = new TextView(this);
        stTitle.setText("📻 Radio y Streams (HTTP / HLS / DASH)");
        stTitle.setTextSize(14);
        stTitle.setTypeface(null, Typeface.BOLD);
        stTitle.setTextColor(cText);
        stTop.addView(stTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView addBtn = makeFilterChip("＋ Añadir URL", true);
        addBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showAddStreamDialog("stream"); }
        });
        stTop.addView(addBtn);
        stCard.addView(stTop);

        List<LibraryDb.StreamItem> streams = db.loadStreams();
        if (streams.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("Aún no has guardado streams.\nPulsa «＋ Añadir URL» para pegar un enlace de radio por internet, audio HTTP/HTTPS, HLS (.m3u8) o DASH (.mpd).");
            empty.setTextSize(12);
            empty.setTextColor(cTextMuted);
            empty.setPadding(0, dp(10), 0, dp(4));
            stCard.addView(empty);
        } else {
            for (final LibraryDb.StreamItem item : streams) {
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setBackground(roundRect(cSurface, 12, cBorder, Math.max(1, dp(0.5f))));
                row.setPadding(dp(12), dp(10), dp(8), dp(10));
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rlp.topMargin = dp(8);

                LinearLayout info = new LinearLayout(this);
                info.setOrientation(LinearLayout.VERTICAL);
                TextView name = new TextView(this);
                String icon = "smb".equals(item.kind) ? "💻 " : ("ftp".equals(item.kind) ? "📂 " : "📻 ");
                name.setText(icon + item.name);
                name.setTextSize(14);
                name.setTypeface(null, Typeface.BOLD);
                name.setTextColor(cText);
                name.setSingleLine(true);
                name.setEllipsize(TextUtils.TruncateAt.END);
                info.addView(name);
                TextView urlTv = new TextView(this);
                urlTv.setText(item.url);
                urlTv.setTextSize(11);
                urlTv.setTextColor(cTextMuted);
                urlTv.setSingleLine(true);
                urlTv.setEllipsize(TextUtils.TruncateAt.END);
                info.addView(urlTv);
                info.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) { playStreamItem(item); }
                });
                row.addView(info, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                TextView shareStreamBtn = makeIconTapButton("📤", 16, cGreen);
                shareStreamBtn.setContentDescription("Compartir enlace");
                shareStreamBtn.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        shareStreamItem(item);
                    }
                });
                row.addView(shareStreamBtn);

                TextView delBtn = makeIconTapButton("🗑", 16, Color.parseColor("#D93025"));
                delBtn.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        db.deleteStream(item.id);
                        renderExploreTab();
                    }
                });
                row.addView(delBtn);
                stCard.addView(row, rlp);
            }
        }
        col.addView(stCard, stLp);
        sv.addView(col);
        return sv;
    }

    private void showAddStreamDialog(final String kind) {
        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(20), dp(20), dp(14));
        box.setBackground(roundRect(cSurface, 18, cBorder, Math.max(1, dp(0.75f))));

        TextView title = new TextView(this);
        title.setText("smb".equals(kind) ? "Guardar ruta SMB (Windows / NAS)" : "Añadir radio o stream");
        title.setTextSize(17);
        title.setTypeface(null, Typeface.BOLD);
        title.setTextColor(cText);
        box.addView(title);

        if ("smb".equals(kind)) {
            TextView note = new TextView(this);
            note.setText("Nota: SMB2/3 nativo requiere integrar LibVLC/jcifs-ng. Aquí puedes guardar la ruta smb:// y abrirla en apps compatibles, o usar UPnP/DLNA y FTP directamente desde la app.");
            note.setTextSize(11);
            note.setTextColor(cTextMuted);
            note.setPadding(0, dp(4), 0, dp(8));
            box.addView(note);
        }

        final EditText nameIn = new EditText(this);
        nameIn.setHint("smb".equals(kind) ? "Ej: Música PC" : "Ej: Radio favorita");
        nameIn.setTextColor(cText);
        nameIn.setHintTextColor(cTextMuted);
        nameIn.setPadding(dp(12), dp(10), dp(12), dp(10));
        nameIn.setBackground(roundRect(cSurfaceAlt, 12, cBorder, Math.max(1, dp(1))));
        LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        np.topMargin = dp(8);
        box.addView(nameIn, np);

        final EditText urlIn = new EditText(this);
        urlIn.setHint("smb".equals(kind) ? "smb://192.168.1.10/Musica" : "https://... (.mp3, .m3u8, .mpd)");
        urlIn.setTextColor(cText);
        urlIn.setHintTextColor(cTextMuted);
        urlIn.setPadding(dp(12), dp(10), dp(12), dp(10));
        urlIn.setBackground(roundRect(cSurfaceAlt, 12, cBorder, Math.max(1, dp(1))));
        LinearLayout.LayoutParams up = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        up.topMargin = dp(8);
        up.bottomMargin = dp(12);
        box.addView(urlIn, up);

        TextView saveBtn = makeMenuRow("✓  Guardar y listo", Color.WHITE, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String u = urlIn.getText().toString().trim();
                if (u.isEmpty()) {
                    Toast.makeText(MainActivity.this, "Pega una URL válida", Toast.LENGTH_SHORT).show();
                    return;
                }
                String n = nameIn.getText().toString().trim();
                db.addStream(n.isEmpty() ? u : n, u, kind);
                dlg.dismiss();
                renderExploreTab();
            }
        });
        saveBtn.setGravity(Gravity.CENTER);
        saveBtn.setBackground(roundRect(cPrimary, 12, 0, 0));
        box.addView(saveBtn);

        showRoundedDialog(dlg, box);
    }

    private void playStreamItem(LibraryDb.StreamItem item) {
        if ("smb".equals(item.kind) || item.url.startsWith("smb://")) {
            try {
                Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(item.url));
                startActivity(i);
            } catch (Exception e) {
                Toast.makeText(this, "Para abrir smb:// instala un gestor SMB o usa DLNA / FTP", Toast.LENGTH_LONG).show();
            }
            return;
        }
        playNetworkUrl(item.name, item.url, item.url.toLowerCase(Locale.ROOT).contains(".m3u8") ? "HLS" : "Stream");
    }

    private void playNetworkUrl(String title, String url, String tag) {
        if (musicService == null) {
            Toast.makeText(this, "Iniciando reproductor, intenta de nuevo...", Toast.LENGTH_SHORT).show();
            return;
        }
        Song s = new Song(-Math.abs(url.hashCode()) - 1000L, title, tag,
                "Red / Internet", "Streaming", 0L, "Red", "Red/", url, Uri.parse(url), 0L, 0L, System.currentTimeMillis());
        List<Song> one = new ArrayList<>();
        one.add(s);
        musicService.playQueue(one, 0);
        updateMiniPlayer();
        Toast.makeText(this, "Conectando: " + title + "…", Toast.LENGTH_SHORT).show();
    }

    private void scanAndShowDlnaServers() {
        Toast.makeText(this, "Buscando servidores UPnP/DLNA en tu Wi-Fi…", Toast.LENGTH_SHORT).show();
        new Thread(new Runnable() {
            @Override
            public void run() {
                final List<DlnaClient.Device> servers = DlnaClient.discoverMediaServers(3200);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        final Dialog dlg = new Dialog(MainActivity.this);
                        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
                        LinearLayout box = new LinearLayout(MainActivity.this);
                        box.setOrientation(LinearLayout.VERTICAL);
                        box.setPadding(dp(20), dp(20), dp(20), dp(14));
                        box.setBackground(roundRect(cSurface, 18, cBorder, Math.max(1, dp(0.75f))));

                        TextView t = new TextView(MainActivity.this);
                        t.setText("Servidores UPnP / DLNA");
                        t.setTextSize(17);
                        t.setTypeface(null, Typeface.BOLD);
                        t.setTextColor(cText);
                        t.setPadding(0, 0, 0, dp(10));
                        box.addView(t);

                        if (servers.isEmpty()) {
                            TextView empty = new TextView(MainActivity.this);
                            empty.setText("No se encontraron servidores DLNA activos en esta red Wi-Fi.\nAsegúrate de que tu PC, router o NAS tenga DLNA/UPnP activado.");
                            empty.setTextSize(13);
                            empty.setTextColor(cTextMuted);
                            empty.setPadding(0, dp(6), 0, dp(12));
                            box.addView(empty);
                        } else {
                            for (final DlnaClient.Device d : servers) {
                                box.addView(makeMenuRow("📡  " + d.name, cPrimary, new View.OnClickListener() {
                                    @Override
                                    public void onClick(View v) {
                                        dlg.dismiss();
                                        browseDlnaFolder(d, "0", d.name);
                                    }
                                }));
                            }
                        }
                        showRoundedDialog(dlg, box);
                    }
                });
            }
        }).start();
    }

    private void browseDlnaFolder(final DlnaClient.Device server, final String objectId, final String titleText) {
        Toast.makeText(this, "Cargando " + titleText + "…", Toast.LENGTH_SHORT).show();
        new Thread(new Runnable() {
            @Override
            public void run() {
                final List<DlnaClient.MediaEntry> list = DlnaClient.browse(server, objectId);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        final Dialog dlg = new Dialog(MainActivity.this);
                        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
                        LinearLayout box = new LinearLayout(MainActivity.this);
                        box.setOrientation(LinearLayout.VERTICAL);
                        box.setPadding(dp(18), dp(18), dp(18), dp(14));
                        box.setBackground(roundRect(cSurface, 18, cBorder, Math.max(1, dp(0.75f))));

                        TextView t = new TextView(MainActivity.this);
                        t.setText(titleText);
                        t.setTextSize(16);
                        t.setTypeface(null, Typeface.BOLD);
                        t.setTextColor(cText);
                        t.setPadding(0, 0, 0, dp(8));
                        box.addView(t);

                        ScrollView sv = new ScrollView(MainActivity.this);
                        LinearLayout inner = new LinearLayout(MainActivity.this);
                        inner.setOrientation(LinearLayout.VERTICAL);
                        for (final DlnaClient.MediaEntry e : list) {
                            String icon = e.isContainer ? "📁  " : "♫  ";
                            inner.addView(makeMenuRow(icon + e.title, e.isContainer ? cPrimary : cText, new View.OnClickListener() {
                                @Override
                                public void onClick(View v) {
                                    dlg.dismiss();
                                    if (e.isContainer) {
                                        browseDlnaFolder(server, e.id, e.title);
                                    } else if (musicService != null) {
                                        List<Song> dlnaQueue = new ArrayList<>();
                                        int startIdx = 0;
                                        for (DlnaClient.MediaEntry me : list) {
                                            if (me.isContainer || me.url == null || me.url.isEmpty()) continue;
                                            if (me == e) startIdx = dlnaQueue.size();
                                            dlnaQueue.add(new Song(-Math.abs(me.url.hashCode()) - 1000L,
                                                    me.title, server.name, "Red / DLNA", "Streaming", 0L,
                                                    titleText, "Red/", me.url, Uri.parse(me.url), 0L, 0L, System.currentTimeMillis()));
                                        }
                                        if (!dlnaQueue.isEmpty()) {
                                            prefs.setOnlyMarked(false);
                                            musicService.playQueue(dlnaQueue, startIdx);
                                            updateMiniPlayer();
                                            Toast.makeText(MainActivity.this, "Conectando: " + e.title + "…", Toast.LENGTH_SHORT).show();
                                        }
                                    }
                                }
                            }));
                        }
                        if (list.isEmpty()) {
                            TextView emp = new TextView(MainActivity.this);
                            emp.setText("Carpeta vacía.");
                            emp.setTextColor(cTextMuted);
                            inner.addView(emp);
                        }
                        sv.addView(inner);
                        box.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(340)));
                        showRoundedDialog(dlg, box);
                    }
                });
            }
        }).start();
    }

    private void showFtpConnectDialog() {
        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(20), dp(20), dp(14));
        box.setBackground(roundRect(cSurface, 18, cBorder, Math.max(1, dp(0.75f))));

        TextView t = new TextView(this);
        t.setText("Conectar servidor FTP");
        t.setTextSize(17);
        t.setTypeface(null, Typeface.BOLD);
        t.setTextColor(cText);
        box.addView(t);

        final EditText hostIn = makeSimpleInput("IP o servidor (ej: 192.168.1.10)");
        final EditText portIn = makeSimpleInput("Puerto (ej: 21)");
        portIn.setText("21");
        final EditText userIn = makeSimpleInput("Usuario (vacío = anonymous)");
        final EditText passIn = makeSimpleInput("Contraseña (opcional)");
        passIn.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        box.addView(hostIn);
        box.addView(portIn);
        box.addView(userIn);
        box.addView(passIn);

        TextView go = makeMenuRow("Conectar y explorar", Color.WHITE, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String h = hostIn.getText().toString().trim();
                if (h.isEmpty()) return;
                int p = 21;
                try { p = Integer.parseInt(portIn.getText().toString().trim()); } catch (Exception ignored) {}
                dlg.dismiss();
                browseFtpFolder(h, p, userIn.getText().toString().trim(), passIn.getText().toString(), "/");
            }
        });
        go.setGravity(Gravity.CENTER);
        go.setBackground(roundRect(cPrimary, 12, 0, 0));
        box.addView(go);
        showRoundedDialog(dlg, box);
    }

    private EditText makeSimpleInput(String hint) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setTextColor(cText);
        e.setHintTextColor(cTextMuted);
        e.setPadding(dp(12), dp(10), dp(12), dp(10));
        e.setBackground(roundRect(cSurfaceAlt, 12, cBorder, Math.max(1, dp(1))));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(8);
        e.setLayoutParams(lp);
        return e;
    }

    private void browseFtpFolder(final String host, final int port, final String user, final String pass, final String path) {
        Toast.makeText(this, "Conectando FTP " + host + path + "…", Toast.LENGTH_SHORT).show();
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    final List<FtpBrowser.Entry> entries = FtpBrowser.listDir(host, port, user, pass, path);
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            final Dialog dlg = new Dialog(MainActivity.this);
                            dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
                            LinearLayout box = new LinearLayout(MainActivity.this);
                            box.setOrientation(LinearLayout.VERTICAL);
                            box.setPadding(dp(18), dp(18), dp(18), dp(14));
                            box.setBackground(roundRect(cSurface, 18, cBorder, Math.max(1, dp(0.75f))));
                            TextView t = new TextView(MainActivity.this);
                            t.setText("FTP: " + path);
                            t.setTextSize(15);
                            t.setTypeface(null, Typeface.BOLD);
                            t.setTextColor(cText);
                            box.addView(t);

                            ScrollView sv = new ScrollView(MainActivity.this);
                            LinearLayout inner = new LinearLayout(MainActivity.this);
                            inner.setOrientation(LinearLayout.VERTICAL);
                            for (final FtpBrowser.Entry e : entries) {
                                inner.addView(makeMenuRow((e.isDir ? "📁  " : "♫  ") + e.name, e.isDir ? cPrimary : cText, new View.OnClickListener() {
                                    @Override
                                    public void onClick(View v) {
                                        dlg.dismiss();
                                        if (e.isDir) {
                                            browseFtpFolder(host, port, user, pass, e.fullPath);
                                        } else {
                                            playFtpFile(host, port, user, pass, e);
                                        }
                                    }
                                }));
                            }
                            sv.addView(inner);
                            box.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(340)));
                            showRoundedDialog(dlg, box);
                        }
                    });
                } catch (final Exception ex) {
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            Toast.makeText(MainActivity.this, "Error FTP: " + ex.getMessage(), Toast.LENGTH_LONG).show();
                        }
                    });
                }
            }
        }).start();
    }

    private void playFtpFile(final String host, final int port, final String user, final String pass, final FtpBrowser.Entry e) {
        Toast.makeText(this, "Descargando a caché para reproducir: " + e.name, Toast.LENGTH_SHORT).show();
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    File cache = new File(getCacheDir(), "ftp_" + e.name.replaceAll("[^a-zA-Z0-9._-]", "_"));
                    FtpBrowser.downloadToCache(host, port, user, pass, e.fullPath, cache);
                    final Song s = new Song(-Math.abs(e.fullPath.hashCode()) - 5000L, e.name,
                            "FTP " + host, "Red local", "FTP", 0L, host, e.fullPath,
                            cache.getAbsolutePath(), Uri.fromFile(cache), 0L, cache.length(), System.currentTimeMillis());
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (musicService != null) {
                                List<Song> one = new ArrayList<>();
                                one.add(s);
                                musicService.playQueue(one, 0);
                                updateMiniPlayer();
                            }
                        }
                    });
                } catch (final Exception ex) {
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            Toast.makeText(MainActivity.this, "No se pudo abrir archivo FTP: " + ex.getMessage(), Toast.LENGTH_LONG).show();
                        }
                    });
                }
            }
        }).start();
    }

    // ---- Bloque 6: Videos locales y soporte TV ----
    private View buildVideosPanel() {
        final ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(cBg);
        activeVideoScrollView = sv;
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(16), dp(8), dp(16), dp(28));

        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission("android.permission.READ_MEDIA_VIDEO") != PackageManager.PERMISSION_GRANTED) {
            TextView permBtn = makeMenuRow("🔓  Permitir leer videos locales", Color.WHITE, new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    requestPermissions(new String[]{"android.permission.READ_MEDIA_VIDEO"}, REQ_STORAGE);
                }
            });
            permBtn.setGravity(Gravity.CENTER);
            permBtn.setBackground(roundRect(cPrimary, 14, 0, 0));
            col.addView(permBtn);
            sv.addView(col);
            return sv;
        }

        List<VideoItem> videos = VideoItem.scanAll(this);
        boolean anyRenamed = false;
        for (VideoItem vi : videos) {
            String custom = prefs.getCustomVideoTitle(vi.id);
            if (custom != null && !custom.trim().isEmpty()) {
                vi.title = custom.trim();
                anyRenamed = true;
            }
        }
        if (prefs.getSortMode() == Prefs.SORT_NAME || anyRenamed) {
            java.util.Collections.sort(videos, new java.util.Comparator<VideoItem>() {
                @Override
                public int compare(VideoItem a, VideoItem b) {
                    return Song.compareNatural(a.title, b.title);
                }
            });
        }
        lastRenderedVideos = new ArrayList<>(videos);
        cachedVideoCount = videos.size();
        if (exploreChipVideos != null) {
            exploreChipVideos.setText("Videos (" + cachedVideoCount + ")");
        }

        LinearLayout hdrRow = new LinearLayout(this);
        hdrRow.setOrientation(LinearLayout.HORIZONTAL);
        hdrRow.setGravity(Gravity.CENTER_VERTICAL);
        hdrRow.setPadding(0, 0, 0, dp(10));

        TextView hdr = new TextView(this);
        hdr.setText("Videos locales (" + videos.size() + ") · miniaturas y orden natural");
        hdr.setTextSize(12);
        hdr.setTextColor(cTextMuted);
        hdrRow.addView(hdr, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView vVaultBtn = new TextView(this);
        vVaultBtn.setText("🔒 Segura");
        vVaultBtn.setTextSize(11);
        vVaultBtn.setTypeface(null, Typeface.BOLD);
        vVaultBtn.setTextColor(Color.parseColor("#FDD663"));
        vVaultBtn.setPadding(dp(9), dp(4), dp(9), dp(4));
        vVaultBtn.setBackground(roundRect(Color.parseColor("#3B2D1F"), 10, 0, 0));
        vVaultBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openSafeVaultDialog(); }
        });
        hdrRow.addView(vVaultBtn);
        col.addView(hdrRow);

        final Map<Long, View> rowViewsById = new HashMap<>();
        if (videos.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("No se encontraron videos en el teléfono.\nCuando tengas videos en Files (MP4, MKV, AVI, MOV, TS, M2TS o WebM), aparecerán aquí.");
            empty.setTextSize(14);
            empty.setTextColor(cTextMuted);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(dp(16), dp(36), dp(16), dp(20));
            col.addView(empty);
        } else {
            final int thumbW = dp(74);
            final int thumbH = dp(48);
            final float thumbR = dp(9);
            for (final VideoItem vItem : videos) {
                final boolean isFlash = (vItem.id == flashVideoId);
                final LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setBackground(isFlash
                        ? roundRect(cGreenSoft, 14, cGreen, dp(1.8f))
                        : roundRect(cSurfaceAlt, 14, cBorder, Math.max(1, dp(0.5f))));
                row.setPadding(dp(10), dp(8), dp(10), dp(8));
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rlp.bottomMargin = dp(8);
                rowViewsById.put(vItem.id, row);

                // Miniatura real del video con esquinas redondeadas y duración
                FrameLayout thumbWrap = new FrameLayout(this);
                thumbWrap.setBackground(roundRect(cPrimarySoft, 9, 0, 0));
                LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(thumbW, thumbH);
                tLp.rightMargin = dp(11);

                TextView fallbackIcon = new TextView(this);
                fallbackIcon.setText(vItem.isIso() ? "💿" : "🎬");
                fallbackIcon.setTextSize(20);
                fallbackIcon.setGravity(Gravity.CENTER);
                thumbWrap.addView(fallbackIcon, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

                ImageView thumbIv = new ImageView(this);
                thumbIv.setScaleType(ImageView.ScaleType.CENTER_CROP);
                thumbIv.setVisibility(View.GONE);
                thumbWrap.addView(thumbIv, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

                if (vItem.durationMs > 0) {
                    TextView durBadge = new TextView(this);
                    durBadge.setText(vItem.getFormattedDuration());
                    durBadge.setTextSize(9);
                    durBadge.setTypeface(null, Typeface.BOLD);
                    durBadge.setTextColor(Color.WHITE);
                    durBadge.setPadding(dp(4), dp(1), dp(4), dp(1));
                    durBadge.setBackground(roundRect(Color.parseColor("#B3000000"), 5, 0, 0));
                    FrameLayout.LayoutParams dLp = new FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                            Gravity.BOTTOM | Gravity.END);
                    dLp.rightMargin = dp(3);
                    dLp.bottomMargin = dp(3);
                    thumbWrap.addView(durBadge, dLp);
                }

                VideoThumbLoader.loadInto(this, vItem, thumbIv, fallbackIcon, thumbW, thumbH, thumbR);
                row.addView(thumbWrap, tLp);

                LinearLayout info = new LinearLayout(this);
                info.setOrientation(LinearLayout.VERTICAL);
                TextView title = new TextView(this);
                title.setText(vItem.title);
                title.setTextSize(14);
                title.setTypeface(null, Typeface.BOLD);
                title.setTextColor(isFlash ? cGreen : cText);
                title.setSingleLine(true);
                title.setEllipsize(TextUtils.TruncateAt.END);
                info.addView(title);

                String res = vItem.getResolutionLabel();
                String ext = vItem.extension.isEmpty() ? "" : " · " + vItem.extension.toUpperCase(Locale.ROOT);
                String renTag = (!vItem.title.equals(vItem.originalTitle)) ? " · ✎" : "";
                TextView meta = new TextView(this);
                meta.setText(vItem.folder + (res.isEmpty() ? "" : " · " + res) + ext + renTag);
                meta.setTextSize(11);
                meta.setTextColor(cTextMuted);
                meta.setSingleLine(true);
                meta.setEllipsize(TextUtils.TruncateAt.END);
                info.addView(meta);
                row.addView(info, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                TextView vShareBtn = makeIconTapButton("📤", 16, cGreen);
                vShareBtn.setContentDescription("Compartir video");
                vShareBtn.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) { shareVideoItem(vItem); }
                });
                row.addView(vShareBtn);

                TextView vMoreBtn = makeIconTapButton("⋮", 20, cTextMuted);
                vMoreBtn.setTypeface(null, Typeface.BOLD);
                vMoreBtn.setContentDescription("Opciones de video");
                vMoreBtn.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        savedVideoScrollY = sv.getScrollY();
                        showVideoActionsDialog(vItem);
                    }
                });
                row.addView(vMoreBtn);

                row.setOnLongClickListener(new View.OnLongClickListener() {
                    @Override public boolean onLongClick(View v) {
                        savedVideoScrollY = sv.getScrollY();
                        showVideoActionsDialog(vItem);
                        return true;
                    }
                });

                row.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        savedVideoScrollY = sv.getScrollY();
                        if (vItem.isIso()) {
                            Toast.makeText(MainActivity.this,
                                    "Los archivos ISO de DVD requieren integrar LibVLC para reproducir menús y video.",
                                    Toast.LENGTH_LONG).show();
                            return;
                        }
                        if (musicService != null && musicService.isPlaying()) musicService.pause();
                        Intent vi = new Intent(MainActivity.this, VideoPlayerActivity.class);
                        vi.putExtra("id", vItem.id);
                        vi.putExtra("title", vItem.title);
                        vi.putExtra("path", vItem.path);
                        vi.putExtra("uri", vItem.contentUri != null ? vItem.contentUri.toString() : "");
                        startActivity(vi);
                    }
                });
                col.addView(row, rlp);
            }
        }
        sv.addView(col);

        // v4.2: Restaurar posición exacta o posicionar cursor en el video de abajo (múltiples pasadas post-teclado)
        final long targetVid = pendingScrollVideoId;
        final int restoreY = savedVideoScrollY;
        pendingScrollVideoId = -1L;
        if (targetVid >= 0 && rowViewsById.containsKey(targetVid)) {
            final View targetRow = rowViewsById.get(targetVid);
            flashVideoId = targetVid;
            final Runnable applyVidScroll = new Runnable() {
                @Override public void run() {
                    if (isFinishing() || activeVideoScrollView != sv) return;
                    int y = Math.max(0, targetRow.getTop() - dp(72));
                    sv.scrollTo(0, y);
                    targetRow.setBackground(roundRect(cPrimarySoft, 14, cPrimary, dp(2f)));
                }
            };
            sv.post(applyVidScroll);
            uiHandler.postDelayed(applyVidScroll, 120);
            uiHandler.postDelayed(applyVidScroll, 320);
            uiHandler.postDelayed(new Runnable() {
                @Override public void run() {
                    if (flashVideoId == targetVid) flashVideoId = -1L;
                    if (activeVideoScrollView == sv) {
                        targetRow.setBackground(roundRect(cSurfaceAlt, 14, cBorder, Math.max(1, dp(0.5f))));
                    }
                }
            }, 3200);
        } else if (restoreY > 0) {
            final Runnable applyY = new Runnable() {
                @Override public void run() {
                    if (isFinishing() || activeVideoScrollView != sv) return;
                    sv.scrollTo(0, restoreY);
                }
            };
            sv.post(applyY);
            uiHandler.postDelayed(applyY, 120);
            uiHandler.postDelayed(applyY, 320);
        }
        return sv;
    }

    // ---- v2.7: Información técnica, Acerca de, Diagnóstico, Estadísticas, Copia de seguridad y Registro ----
    private void showSongTechInfoDialog(final Song song) {
        if (song == null) return;
        Toast.makeText(this, "Leyendo ficha técnica…", Toast.LENGTH_SHORT).show();
        new Thread(new Runnable() {
            @Override
            public void run() {
                final AudioTechInfo info = AudioTechInfo.inspect(MainActivity.this, song);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        final Dialog dlg = new Dialog(MainActivity.this);
                        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
                        LinearLayout box = new LinearLayout(MainActivity.this);
                        box.setOrientation(LinearLayout.VERTICAL);
                        box.setPadding(dp(20), dp(18), dp(20), dp(14));
                        box.setBackground(roundRect(cSurface, 18, cBorder, Math.max(1, dp(0.75f))));

                        TextView title = new TextView(MainActivity.this);
                        title.setText("Ficha técnica del archivo");
                        title.setTextSize(17);
                        title.setTypeface(null, Typeface.BOLD);
                        title.setTextColor(cText);
                        box.addView(title);

                        StringBuilder sb = new StringBuilder();
                        sb.append("Título: ").append(song.title).append('\n');
                        if (song.isRenamed()) sb.append("Original: ").append(song.originalTitle).append('\n');
                        sb.append("Artista: ").append(song.artist).append('\n');
                        sb.append("Álbum: ").append(song.album).append('\n');
                        if (!info.albumArtist.isEmpty()) sb.append("Artista del álbum: ").append(info.albumArtist).append('\n');
                        sb.append("Género: ").append(song.genre).append('\n');
                        if (!info.year.isEmpty()) sb.append("Año: ").append(info.year).append('\n');
                        if (!info.trackNumber.isEmpty()) sb.append("Pista: ").append(info.trackNumber).append('\n');
                        if (!info.discNumber.isEmpty()) sb.append("Disco: ").append(info.discNumber).append('\n');
                        if (!info.composer.isEmpty()) sb.append("Compositor: ").append(info.composer).append('\n');
                        sb.append("\nCALIDAD Y FORMATO\n");
                        sb.append("Códec: ").append(info.codecLabel).append('\n');
                        sb.append("MIME: ").append(info.mimeType).append('\n');
                        sb.append("Bitrate: ").append(info.bitrate).append('\n');
                        sb.append("Muestreo: ").append(info.sampleRate).append('\n');
                        if (!info.bitDepth.isEmpty()) sb.append("Profundidad: ").append(info.bitDepth).append('\n');
                        sb.append("Canales: ").append(info.channels).append('\n');
                        sb.append("Duración: ").append(song.getFormattedDuration()).append('\n');
                        sb.append("Reproducciones: ").append(song.playCount).append('\n');
                        sb.append("\nARCHIVO\n");
                        sb.append("Tamaño: ").append(info.fileSize).append('\n');
                        if (!info.lastModified.isEmpty()) sb.append("Modificado: ").append(info.lastModified).append('\n');
                        sb.append("Ruta: ").append(info.path.isEmpty() ? "No disponible" : info.path);

                        ScrollView sv = new ScrollView(MainActivity.this);
                        TextView body = new TextView(MainActivity.this);
                        body.setText(sb.toString());
                        body.setTextSize(13);
                        body.setTextColor(cText);
                        body.setLineSpacing(dp(3), 1f);
                        body.setPadding(0, dp(10), 0, dp(10));
                        body.setTextIsSelectable(true);
                        sv.addView(body);
                        box.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(320)));

                        if (!info.path.isEmpty()) {
                            box.addView(makeMenuRow("📋  Copiar ruta del archivo", cPrimary, new View.OnClickListener() {
                                @Override public void onClick(View v) {
                                    copyToClipboard("Ruta", info.path);
                                }
                            }));
                        }
                        TextView close = new TextView(MainActivity.this);
                        close.setText("Cerrar");
                        close.setGravity(Gravity.CENTER);
                        close.setTextSize(14);
                        close.setTypeface(null, Typeface.BOLD);
                        close.setTextColor(cTextMuted);
                        close.setPadding(dp(12), dp(8), dp(12), dp(4));
                        close.setOnClickListener(new View.OnClickListener() {
                            @Override public void onClick(View v) { dlg.dismiss(); }
                        });
                        box.addView(close);
                        showRoundedDialog(dlg, box);
                    }
                });
            }
        }).start();
    }

    private void showAppInfoDialog() {
        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(18), dp(20), dp(14));
        box.setBackground(roundRect(cSurface, 18, cBorder, Math.max(1, dp(0.75f))));

        String verName = "2.7";
        int verCode = 13;
        try {
            android.content.pm.PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            if (pi.versionName != null) verName = pi.versionName;
            verCode = pi.versionCode;
        } catch (Exception ignored) {}

        TextView title = new TextView(this);
        title.setText("Only The Best Music");
        title.setTextSize(19);
        title.setTypeface(null, Typeface.BOLD);
        title.setTextColor(cText);
        box.addView(title);

        TextView sub = new TextView(this);
        sub.setText("Versión " + verName + " (compilación " + verCode + ") · Gratis y sin anuncios\nCreada para luisgamez7 · GitHub público");
        sub.setTextSize(12);
        sub.setTextColor(cTextMuted);
        sub.setPadding(0, dp(3), 0, dp(12));
        box.addView(sub);

        ScrollView sv = new ScrollView(this);
        LinearLayout menu = new LinearLayout(this);
        menu.setOrientation(LinearLayout.VERTICAL);

        menu.addView(makeMenuRow("🔄  Buscar actualizaciones en GitHub", cGreen, new View.OnClickListener() {
            @Override public void onClick(View v) {
                dlg.dismiss();
                checkForUpdatesOnGitHub();
            }
        }));
        menu.addView(makeMenuRow("📊  Estadísticas y más escuchadas (Mes / Año)", cPrimary, new View.OnClickListener() {
            @Override public void onClick(View v) {
                dlg.dismiss();
                showListeningStatsDialog(0);
            }
        }));
        menu.addView(makeMenuRow("🩺  Diagnóstico del teléfono y caché", cText, new View.OnClickListener() {
            @Override public void onClick(View v) {
                dlg.dismiss();
                showDiagnosticsDialog();
            }
        }));
        menu.addView(makeMenuRow("♻  Copia automática y restauración (1 toque)", cGreen, new View.OnClickListener() {
            @Override public void onClick(View v) {
                dlg.dismiss();
                showAutoBackupDialog();
            }
        }));
        menu.addView(makeMenuRow("💾  Exportar copia de seguridad (.json)", cText, new View.OnClickListener() {
            @Override public void onClick(View v) {
                dlg.dismiss();
                launchExportBackup();
            }
        }));
        menu.addView(makeMenuRow("⭳  Restaurar copia de seguridad", cText, new View.OnClickListener() {
            @Override public void onClick(View v) {
                dlg.dismiss();
                launchImportBackup();
            }
        }));
        menu.addView(makeMenuRow("🛠  Registro interno de errores", cText, new View.OnClickListener() {
            @Override public void onClick(View v) {
                dlg.dismiss();
                showErrorLogDialog();
            }
        }));
        final boolean trOn = prefs.isTitleTranslatorEnabled();
        menu.addView(makeMenuRow(trOn ? "🌐  Traducir títulos en inglés: ACTIVO" : "🌐  Traducir títulos en inglés: APAGADO",
                trOn ? cGreen : cTextMuted, new View.OnClickListener() {
            @Override public void onClick(View v) {
                prefs.setTitleTranslatorEnabled(!prefs.isTitleTranslatorEnabled());
                Toast.makeText(MainActivity.this,
                        prefs.isTitleTranslatorEnabled()
                                ? "Botón «🌐 ES» activado para títulos en inglés"
                                : "Botón «🌐 ES» desactivado",
                        Toast.LENGTH_SHORT).show();
                dlg.dismiss();
                updatePlayerDialogContent();
            }
        }));
        menu.addView(makeMenuRow("📜  Historial de cambios (v1.0 → v5.3)", cText, new View.OnClickListener() {
            @Override public void onClick(View v) {
                dlg.dismiss();
                showAboutChangelogDialog();
            }
        }));
        menu.addView(makeMenuRow("🔒  Privacidad y permisos", cText, new View.OnClickListener() {
            @Override public void onClick(View v) {
                dlg.dismiss();
                showPrivacyInfoDialog();
            }
        }));
        menu.addView(makeMenuRow("🌐  Abrir página en GitHub", cPrimary, new View.OnClickListener() {
            @Override public void onClick(View v) {
                dlg.dismiss();
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW,
                            Uri.parse("https://github.com/luisgamez7/only-the-best-music/releases")));
                } catch (Exception e) {
                    copyToClipboard("GitHub", "https://github.com/luisgamez7/only-the-best-music/releases");
                }
            }
        }));

        sv.addView(menu);
        box.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(380)));

        TextView close = new TextView(this);
        close.setText("Cerrar");
        close.setGravity(Gravity.CENTER);
        close.setTextSize(14);
        close.setTypeface(null, Typeface.BOLD);
        close.setTextColor(cTextMuted);
        close.setPadding(dp(12), dp(10), dp(12), dp(4));
        close.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); }
        });
        box.addView(close);
        showRoundedDialog(dlg, box);
    }

    private void showLibraryStatsDialog() {
        long totalMs = 0L, totalBytes = 0L;
        Map<String, Integer> extCounts = new HashMap<>();
        for (Song s : rawDeviceSongs) {
            totalMs += s.durationMs;
            totalBytes += s.sizeBytes;
            String ext = s.extension.isEmpty() ? "OTRO" : s.extension.toUpperCase(Locale.ROOT);
            extCounts.put(ext, (extCounts.containsKey(ext) ? extCounts.get(ext) : 0) + 1);
        }
        long totalHours = totalMs / 3600000L;
        long totalMins = (totalMs % 3600000L) / 60000L;

        StringBuilder sb = new StringBuilder();
        sb.append("RESUMEN DE TU BIBLIOTECA\n");
        sb.append("• Canciones totales: ").append(rawDeviceSongs.size()).append('\n');
        sb.append("• Canciones visibles: ").append(allSongs.size()).append('\n');
        sb.append("• Marcadas ✓: ").append(markedIds.size()).append('\n');
        sb.append("• Ocultas: ").append(hiddenIds.size()).append('\n');
        sb.append("• Carpetas: ").append(folders.size()).append(" · Álbumes: ").append(albums.size()).append(" · Artistas: ").append(artists.size()).append('\n');
        sb.append("• Listas guardadas: ").append(playlists.size()).append('\n');
        sb.append("• Tiempo total: ").append(totalHours).append(" h ").append(totalMins).append(" min\n");
        sb.append("• Espacio ocupado: ").append(AudioTechInfo.formatBytes(totalBytes)).append("\n\n");

        sb.append("FORMATOS DETECTADOS\n");
        for (Map.Entry<String, Integer> e : extCounts.entrySet()) {
            sb.append("• ").append(e.getKey()).append(": ").append(e.getValue()).append('\n');
        }

        sb.append("\nTOP 10 MÁS ESCUCHADAS\n");
        List<LibraryDb.TopPlayedEntry> top = db.loadTopPlayed(10);
        if (top.isEmpty()) {
            sb.append("Aún no hay reproducciones registradas.");
        } else {
            int rank = 1;
            for (LibraryDb.TopPlayedEntry tp : top) {
                Song sg = songById.get(tp.songId);
                if (sg != null) {
                    sb.append(rank++).append(". ").append(sg.title)
                            .append(" (").append(tp.playCount).append(tp.playCount == 1 ? " vez)\n" : " veces)\n");
                }
            }
        }
        showScrollableTextDialog("📊 Estadísticas de tu música", sb.toString().trim());
    }

    private void showDiagnosticsDialog() {
        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(18), dp(20), dp(14));
        box.setBackground(roundRect(cSurface, 18, cBorder, Math.max(1, dp(0.75f))));

        TextView title = new TextView(this);
        title.setText("🩺 Diagnóstico y caché");
        title.setTextSize(17);
        title.setTypeface(null, Typeface.BOLD);
        title.setTextColor(cText);
        box.addView(title);

        long dbBytes = LibraryDb.getDatabaseSizeBytes(this);
        long cacheBytes = AudioTechInfo.folderSize(getCacheDir());
        String fxReport = musicService != null ? musicService.getAudioFxDiagnostics()
                : "Reproduce una canción primero para consultar el chip de audio.";

        StringBuilder sb = new StringBuilder();
        sb.append("TELÉFONO\n");
        sb.append("• Equipo: ").append(Build.MANUFACTURER).append(" ").append(Build.MODEL).append('\n');
        sb.append("• Android: ").append(Build.VERSION.RELEASE).append(" (API ").append(Build.VERSION.SDK_INT).append(")\n\n");
        sb.append("EFECTOS DE AUDIO SOPORTADOS\n").append(fxReport).append("\n\n");
        sb.append("ALMACENAMIENTO DE LA APP\n");
        sb.append("• Base de datos local: ").append(AudioTechInfo.formatBytes(dbBytes)).append('\n');
        sb.append("• Caché (carátulas/FTP): ").append(AudioTechInfo.formatBytes(cacheBytes));

        TextView body = new TextView(this);
        body.setText(sb.toString());
        body.setTextSize(13);
        body.setTextColor(cText);
        body.setLineSpacing(dp(3), 1f);
        body.setPadding(0, dp(10), 0, dp(12));
        box.addView(body);

        box.addView(makeMenuRow("🧹  Limpiar caché (" + AudioTechInfo.formatBytes(cacheBytes) + ")", cPrimary, new View.OnClickListener() {
            @Override public void onClick(View v) {
                AudioTechInfo.clearCacheDir(getCacheDir());
                ArtworkLoader.clearMemoryAndMissing();
                Toast.makeText(MainActivity.this, "Caché limpiada ✓ (tus canciones y listas siguen intactas)", Toast.LENGTH_SHORT).show();
                dlg.dismiss();
            }
        }));
        TextView close = new TextView(this);
        close.setText("Cerrar");
        close.setGravity(Gravity.CENTER);
        close.setTextSize(14);
        close.setTypeface(null, Typeface.BOLD);
        close.setTextColor(cTextMuted);
        close.setPadding(dp(12), dp(8), dp(12), dp(4));
        close.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); }
        });
        box.addView(close);
        showRoundedDialog(dlg, box);
    }

    private void checkAndShowLastCrashDialog() {
        final String report = CrashGuard.getPendingCrashReport(this);
        if (report == null || report.isEmpty()) return;

        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(18), dp(20), dp(14));
        box.setBackground(roundRect(cSurface, 18, cBorder, Math.max(1, dp(0.75f))));

        TextView title = new TextView(this);
        title.setText("⚠ Se detectó un cierre anterior");
        title.setTextSize(17);
        title.setTypeface(null, Typeface.BOLD);
        title.setTextColor(Color.parseColor("#D93025"));
        box.addView(title);

        TextView sub = new TextView(this);
        sub.setText("Tu reproductor guardó el detalle exacto para que podamos solucionarlo al instante. Toca «Copiar error» y pégamelo.");
        sub.setTextSize(12);
        sub.setTextColor(cTextMuted);
        sub.setPadding(0, dp(4), 0, dp(10));
        box.addView(sub);

        ScrollView sv = new ScrollView(this);
        TextView tv = new TextView(this);
        tv.setText(report);
        tv.setTextSize(10.5f);
        tv.setTypeface(Typeface.MONOSPACE);
        tv.setTextColor(cText);
        tv.setPadding(dp(10), dp(10), dp(10), dp(10));
        tv.setBackground(roundRect(cBg, 10, cBorder, Math.max(1, dp(0.5f))));
        sv.addView(tv);
        int maxH = Math.min((int) (getResources().getDisplayMetrics().heightPixels * 0.36f), dp(240));
        box.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, maxH));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rLp.topMargin = dp(12);

        TextView copyBtn = makeSmallPill("📋 Copiar error", cPrimary, Color.WHITE);
        copyBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                copyTextToClipboard("Reporte OTBM", report);
                Toast.makeText(MainActivity.this, "Reporte copiado ✓", Toast.LENGTH_SHORT).show();
            }
        });
        row.addView(copyBtn, makePillLp(1.2f, dp(6)));

        TextView logBtn = makeSmallPill("Ver registro", cSurfaceAlt, cText);
        logBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                CrashGuard.clearPendingCrashReport(MainActivity.this);
                dlg.dismiss();
                showErrorLogDialog();
            }
        });
        row.addView(logBtn, makePillLp(1f, 0));
        box.addView(row, rLp);

        TextView okBtn = new TextView(this);
        okBtn.setText("Entendido (borrar aviso)");
        okBtn.setGravity(Gravity.CENTER);
        okBtn.setTextSize(13);
        okBtn.setTypeface(null, Typeface.BOLD);
        okBtn.setTextColor(cTextMuted);
        okBtn.setPadding(dp(12), dp(10), dp(12), dp(2));
        okBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                CrashGuard.clearPendingCrashReport(MainActivity.this);
                dlg.dismiss();
            }
        });
        box.addView(okBtn);
        showRoundedDialog(dlg, box);
    }

    private void showErrorLogDialog() {
        final String text = AppLog.readAsText(this);
        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(18), dp(20), dp(14));
        box.setBackground(roundRect(cSurface, 18, cBorder, Math.max(1, dp(0.75f))));

        TextView title = new TextView(this);
        title.setText("🛠 Registro interno de errores");
        title.setTextSize(17);
        title.setTypeface(null, Typeface.BOLD);
        title.setTextColor(cText);
        box.addView(title);

        ScrollView sv = new ScrollView(this);
        TextView body = new TextView(this);
        body.setText(text);
        body.setTextSize(11);
        body.setTypeface(Typeface.MONOSPACE);
        body.setTextColor(cText);
        body.setPadding(0, dp(10), 0, dp(10));
        body.setTextIsSelectable(true);
        sv.addView(body);
        box.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(260)));

        box.addView(makeMenuRow("📋  Copiar registro", cPrimary, new View.OnClickListener() {
            @Override public void onClick(View v) { copyToClipboard("Registro OTBM", text); }
        }));
        box.addView(makeMenuRow("🧹  Limpiar registro", Color.parseColor("#D93025"), new View.OnClickListener() {
            @Override public void onClick(View v) {
                AppLog.clear(MainActivity.this);
                Toast.makeText(MainActivity.this, "Registro limpiado", Toast.LENGTH_SHORT).show();
                dlg.dismiss();
            }
        }));
        showRoundedDialog(dlg, box);
    }

    private void showAboutChangelogDialog() {
        String log = "v5.3 — Quitar texto específico (ej. Topic) con guión inteligente\n"
                + "• Nueva casilla rápida «🧹 Quitar texto específico» en Limpieza automática: escribe cualquier palabra o frase (ej. Topic, VEVO, Promo) y ve EN VIVO solo las canciones que la contienen (antes → después).\n"
                + "• Limpieza inteligente del guión pegado: aunque escribas solo «Topic» sin guión, borra automáticamente el «-» o «–» sobrante antes, después, en medio («Artista - Topic - Canción» → «Artista - Canción») o dentro de paréntesis.\n"
                + "• Protección opcional de «Palabra completa» (activa por defecto) para que «Topic» nunca corte palabras como «Tropical».\n"
                + "• Casilla opcional para guardarlo también como regla permanente (y respaldarlo en Descargas/OnlyTheBestMusic-Respaldo) y reutiliza vista previa con casillas, barra de progreso, archivo físico + MP3 ID3 y Deshacer.\n\n"
                + "v5.2 — Descargar, Recortar multi-segmento y Divisor automático\n"
                + "• Nueva pantalla «⬇ Descargar / Recortar» (en Herramientas, al compartir enlaces desde otras apps y con aviso automático si copiaste un enlace).\n"
                + "• Por enlace público: vista previa (miniatura, título, duración, formatos y tamaño), aviso de datos móviles, descarga completa o por fragmento (mm:ss y barra doble), cola con pausa/reanudar/cancelar (HTTP Range en segundo plano) e historial.\n"
                + "• Desde mi teléfono (100% offline): elige cualquier video o audio sin tocar el original; recorta con barra doble y vista previa de fotogramas, preescucha el fragmento, extrae audio (M4A AAC 128–320k / WAV / MP3 directo), aplica fundido entrada/salida, añade varios fragmentos en una sola sesión y detecta capítulos/silencios automáticamente.\n"
                + "• Carpeta visible configurable (respaldada en Descargas/OnlyTheBestMusic-Respaldo) y todo guardado ya con formato exacto Title Case y etiquetas internas.\n\n"
                + "v5.1 — Corrección urgente de biblioteca vacía\n"
                + "• Escaneo inicial otra vez instantáneo: se sacó la lectura de disco de etiquetas MP3 (ID3) fuera del escaneo principal para que toda tu música aparezca al abrir la app.\n"
                + "• Nuevo lector ID3v2 en streaming: lee únicamente intérprete/título y salta carátulas grandes (APIC) sin cargar megabytes en memoria, corriendo en segundo plano después de mostrar la lista.\n"
                + "• Escritura en lote O(N): se eliminaron miles de reescrituras JSON seguidas que podían trabar el primer arranque de la v5.0 con bibliotecas grandes.\n"
                + "• Protección por canción: si un archivo individual tiene datos raros, ya nunca detiene el escaneo del resto.\n"
                + "• Respaldo de caché SQLite, mensaje «Escaneando tu música…», botón «🔄 Reintentar escaneo», botón «📋 Ver diagnóstico» y conteo exacto en Registro de errores.\n"
                + "• Mejora en limpieza automática: se evita duplicar «01 - 01» cuando el artista es igual al título y se simplificó el filtro de números de pista.\n\n"
                + "v5.0 — Limpieza automática de nombres y Persistencia en 3 capas\n"
                + "• Formato exacto en toda palabra (Title Case estricto): «Bryan Adams - Heaven» y variantes/remixes entre paréntesis «Bryan Adams - Please For Give Me (Techo Remix)». Sin minúsculas sueltas, sin MAYÚSCULAS completas, sin guiones bajos ni puntos entre palabras.\n"
                + "• Limpieza automática al detectar canciones nuevas + botón «✨ Limpiar nombres ahora» con vista previa editable, barra de progreso, aviso de posibles duplicados (sin borrar nada) y «↩ Deshacer última limpieza».\n"
                + "• 2 modos en ajustes: (a) solo mostrar limpio en pantalla (por defecto) y (b) renombrar el archivo físico + escribir etiquetas ID3v2.3 (intérprete y título) respaldando antes las originales.\n"
                + "• Reglas personalizadas: agrega tus propias palabras/textos basura para eliminarlos siempre.\n"
                + "• Persistencia imposible de perder en 3 capas: (1) archivo físico renombrado, (2) etiquetas ID3v2 internas del MP3 que se leen primero al reinstalar, y (3) respaldo automático visible fuera de la app en Descargas/OnlyTheBestMusic-Respaldo/respaldo_otbm.json (renombrados, marcadas, listas, todas las letras, notas del Bloc, reglas y ajustes) con restauración en 1 toque al reinstalar.\n"
                + "• Orden alfabético por Intérprete → Título, Título A–Z y Fecha de descarga.\n\n"
                + "v4.9 — Pantalla Explorar ultralimpia\n"
                + "• Una sola fila clara y en el orden exacto que pediste: «Audio (N)» · «Videos (N)» · «Carpetas (N)» · «Herramientas» (con la cantidad real al lado de cada uno).\n"
                + "• Se quitó la segunda fila de botones y los demás chips de la portada para que se vea limpia y rápida como Files.\n"
                + "• Todo lo que se movió quedó reunido y ordenado en 3 secciones dentro de «Herramientas» (Biblioteca y vistas, Letras y accesos rápidos, y Organización y utilidades). No se eliminó ni una sola función.\n"
                + "• Al entrar a una vista secundaria desde Herramientas aparece un botón «← Volver a Audio» para regresar con un toque.\n\n"
                + "v4.8 — Anti-cierre al arrancar y Detector de fallos\n"
                + "• Blindaje total del arranque tras reiniciar el teléfono: protege startService(), bindService(), LibraryDb.syncSongs(), MusicScanner, MediaSession, MediaPlayer, efectos de audio (EQ, BassBoost, Virtualizer, Reverb, Loudness, DynamicsProcessing) y el widget contra errores del sistema.\n"
                + "• Reintento automático de escaneo si MediaStore aún está indexando archivos recién encendido el equipo (2,5 s).\n"
                + "• Evita arrancar LibVLC nativo silenciosamente al abrir la app (se carga en tu segundo exacto justo cuando tocas Play).\n"
                + "• Compatibilidad reforzada Android 13/14+ (RECEIVER_NOT_EXPORTED).\n"
                + "• Nuevo guardián global (CrashGuard): si ocurriera algún cierre inesperado, guarda el reporte exacto y lo muestra al volver a abrir con botón «📋 Copiar error».\n\n"
                + "v4.7 — Letras limpias sin tiempos, Colores y Modo Dueto\n"
                + "• Tiempos ocultos por defecto ([mm:ss.cc], «Tiempo actual» y «(0:12)») en letras, pantalla de sincronización, editor de líneas y Bloc de Letras, manteniendo toda la sincronización interna intacta. Botón «⏱ Tiempos: OFF / ON» si algún día deseas verlos.\n"
                + "• Nuevo botón «🎨 Color / Dueto» (también en pantalla completa) con paleta de 10 colores para cambiar el color del verso que suena (todas las canciones o solo una) y restaurar el color automático del tema.\n"
                + "• Modo Dueto completo: al sincronizar línea por línea o al editar líneas, elige con un toque «⚪ Normal», «🔵 Hombre», «🌸 Mujer» o «🟣 Juntos». Cada parte se pinta con su propio color personalizable (etiquetas internas invisibles {H}/{M}/{D}).\n"
                + "• Exportar .lrc limpia automáticamente las etiquetas de voz para máxima compatibilidad con cualquier reproductor externo.\n\n"
                + "v4.6 — Bloc de notas de letras (autoguardado + sincronizar)\n"
                + "• Nuevo acceso rápido «📓 Bloc» en Explorar y en ✨ Herramientas para guardar todas tus letras y borradores en un solo lugar (SQLite local, sin internet).\n"
                + "• Autoguardado automático mientras escribes (700 ms) para no perder ni un verso si cierras la app o recibes una llamada.\n"
                + "• Vincula cualquier nota a cualquier canción con buscador, reprodúcela desde el mismo editor y sincronízala tocando línea por línea («⏱ Sincronizar»); la letra sincronizada (.lrc) se guarda automáticamente en la canción y también de vuelta en tu nota.\n"
                + "• Comparte cualquier nota o letra y la incluye en tu copia de seguridad automática (.json).\n"
                + "• Mantiene intacto «✍ Pegar y sinc.» para que compares ambos y elijas tu favorito.\n\n"
                + "v4.5 — Buscador ultrafluido sin trabas al escribir\n"
                + "• Escribe títulos largos a toda velocidad sin congelamientos: cada letra aparece al instante (<1 ms).\n"
                + "• La búsqueda ahora corre en segundo plano (AppExecutors.cpu) con pausa inteligente de 160 ms y cancela búsquedas viejas automáticamente.\n"
                + "• Caché en memoria de letras indexadas (ya no lee SQLite en cada tecla), normalizador rápido sin regex en SearchHelper y actualización en el sitio (replaceItems) sin quitar foco del buscador.\n"
                + "• Teclado optimizado sin sugerencias pesadas y botón 🔍 Buscar en el teclado.\n\n"
                + "v4.4 — Botones de YouTube y YT Music bien visibles\n"
                + "• Dos botones grandes y claros («▶ YouTube» y «🎵 YT Music» + ⚙) justo debajo del título/artista dentro del reproductor grande; muestran ✓ cuando la canción tiene enlace directo guardado.\n"
                + "• Nuevo acceso rápido rojo «▶ YT / YTM» al principio de la franja superior en Explorar (para la canción que suena).\n"
                + "• La opción «▶ YouTube / YT Music» ahora aparece arriba del todo al tocar ⋮ en cualquier canción (sin tener que bajar en el menú).\n\n"
                + "v4.3 — Enlaces híbridos a YouTube y YouTube Music\n"
                + "• Nuevo botón discreto «YT» en el reproductor grande (se ilumina rojo con ✓ cuando la canción tiene enlace directo confirmado) y opción «▶ YouTube / YT Music» en el menú ⋮ de cada canción.\n"
                + "• Base de datos local SQLite (song_yt_links): guarda el enlace exacto de YouTube y YouTube Music por canción, o permite marcar «No aparece en YouTube».\n"
                + "• Enfoque híbrido gratis y 0 KB extra: búsqueda automática bajo demanda ordenada por cercanía de duración (con vista previa para confirmar), pegar enlace manual (youtube.com, music.youtube.com, youtu.be, Shorts o ID), y respaldo infalible de búsqueda directa limpiando el título original.\n"
                + "• Abre directo en la app de YouTube / YT Music instalada (o navegador) y permite copiar o compartir el enlace.\n\n"
                + "v4.2 — Corrección definitiva del salto al inicio al renombrar\n"
                + "• Renombrar canciones ya NO destruye ni reconstruye la lista: actualiza la misma vista en el sitio (SongAdapter.replaceItems) y evita que el buscador superior robe el foco.\n"
                + "• Cierra el teclado y el diálogo ANTES de desplazar, y re-aplica la posición en múltiples pasadas (inmediata, post, 120 ms y 320 ms) tras el ajuste del teclado (adjustResize).\n"
                + "• Captura el ID y la altura exacta en píxeles de la canción inmediatamente debajo desde las filas reales en pantalla, incluyendo ahora también la pestaña Marcadas y Videos.\n\n"
                + "v4.1 — Scroll Inteligente, Videos Pro, Convertidor y Carpeta Segura\n"
                + "• Cursor y scroll exacto: al renombrar, borrar, proteger o volver de un video, la lista NO regresa arriba; se queda abajo y apunta justo a la canción o video inmediatamente debajo (con resalte breve).\n"
                + "• Videos mejorados: miniaturas reales con esquinas redondeadas y duración al lado de cada nombre, opción «Renombrar video» (orden natural 01, 02, 10) y «Eliminar definitivamente» (además de Papelera 30 días).\n"
                + "• Convertidor de audio offline (0 MB extra): convierte canciones a M4A (AAC 128/192/256/320 kbps) o WAV (PCM sin pérdida) en Music/OTBM_Convertidas/ con barra de progreso y cancelar.\n"
                + "• Carpeta Segura con clave / PIN (SHA-256 + salt): mueve canciones y videos a una bóveda privada con .nomedia oculta de Files y Galería, con reproducción interna, restaurar y bloqueo inmediato.\n\n"
                + "v4.0 — EQ Paramétrico / AutoEq, Múltiples Colas (Musicolet) y Cadena de Audio\n"
                + "• EQ Paramétrico real con filtros biquad RBJ (PK, LSC, HSC: frecuencia, ganancia y Q) + 6 presets audiófilos listos.\n"
                + "• Importador de perfiles AutoEq / Equalizer APO (.txt desde Files o pegando el texto) con compensación automática de preamplificador.\n"
                + "• Múltiples colas simultáneas (📚 Colas): hasta 8 colas independientes (Principal, Gym, Viaje…) guardando canción y milisegundo exacto al cambiar.\n"
                + "• Cadena de audio en vivo en Ecualizador: Fuente → Motor → EQ → ReplayGain → Salida.\n\n"
                + "v3.9 — Rediseño visual dinámico, accesos rápidos y Video con LibVLC real\n"
                + "• Reproductor grande con degradado dinámico que toma el color de cada carátula (estilo Spotify/Symfonium) y tiñe el botón Play y la barra.\n"
                + "• Accesos rápidos a la vista en Explorar: 🎧 Modo DJ, 🧠 Inteligentes, 📊 Stats, ♻ Copia y 📝 Letras + insignia v3.9 arriba.\n"
                + "• Video híbrido con LibVLC 3.6.5 real (HW/SW): reproduce MKV con AC3/DTS, AVI, M2TS y pistas/subtítulos incrustados con botón HW/VLC y fallback automático.\n"
                + "• Opción 🎧 2.º plano en Video para seguir escuchando el audio del video al salir.\n\n"
                + "v3.8 — Integración Android, Video Pro, Traductor EN→ES y APK ligero por ABI\n"
                + "• Abrir archivos externos (ACTION_VIEW): toca cualquier audio o video desde Files, WhatsApp o Telegram para abrirlo directo aquí.\n"
                + "• Traductor opcional EN→ES bajo demanda («🌐 ES»): aparece solo en títulos estrictamente en inglés; conserva intactos título original, artista, álbum y letra; caché SQLite + glosario offline.\n"
                + "• Video Pro: Picture-in-Picture (PiP automático y botón ⧉), doble toque ±10 s, bloqueo táctil 🔒, mantén pulsado 2x, tamaño y sincronía ms de subtítulos.\n"
                + "• LibVLC actualizado a AAudio en Android 9+ (menor latencia), widget con carátula y APK separado por arquitectura (arm64 ~21 MB, casi la mitad de peso).\n"
                + "• Higiene técnica: AppExecutors acotado, network_security_config.xml y etiqueta honesta «Panor.».\n\n"
                + "v3.7 — Letras sincronizadas perfectas (Automática, Manual, Ajuste fino y Karaoke)\n"
                + "• Ajuste fino de sincronía por canción (−100 / −10 / 0 ms / +10 / +100 ms), en vivo y guardado para siempre.\n"
                + "• Letra automática en LRCLIB al reproducir (elige la versión que mejor coincide en duración, muestra cuál eligió y la guarda offline).\n"
                + "• Prioridad clara y etiqueta de origen: Manual, Incrustada (MP3 SYLT/USLT) o Automática (LRCLIB).\n"
                + "• Pegar y sincronizar tocando línea por línea mientras suena, editar cualquier línea/tiempo y exportar .lrc.\n"
                + "• Vista previa antes de incrustar en el MP3 (conserva audio, título, artista, álbum y portada) y opción de aplicar el ajuste ms.\n"
                + "• Karaoke palabra por palabra (Enhanced LRC), tamaño de letra ajustable (A−/A+) y modo pantalla completa solo letra.\n\n"
                + "v3.6 — Bloque 6: Modo DJ / Cabina de pedidos y karaoke\n"
                + "• Pantalla oscura siempre encendida con carátula grande, título y artista gigantes y barra de tiempo interactiva.\n"
                + "• Letra sincronizada corriendo en vivo (toca cualquier línea para saltar, o busca la letra con LRCLIB en 1 toque).\n"
                + "• Cola de pedidos visible: agrega canciones sin cortar la que suena (con nombre opcional de quien la pide), reordena arrastrando ≡ y marca ✓ Ya sonó.\n"
                + "• Botones gigantes de Anterior / Pausa-Sonar / Siguiente fijos abajo, sin tapar la carátula ni la letra.\n\n"
                + "v3.5 — Bloque 5: Estadísticas, listas inteligentes y copia automática\n"
                + "• Estadísticas de escucha del mes (30d), del año (365d) y total: horas, reproducciones, Top 5 artistas y Top 10 canciones tocables.\n"
                + "• Listas inteligentes automáticas: más escuchadas, olvidadas (+30 días), con letra, nuevas del mes, sin carátula y por década.\n"
                + "• Copia de seguridad automática rotativa (1 solo archivo de ~10–200 KB) y restauración con un toque.\n\n"
                + "v3.4 — Bloque 4: Huella de audio, etiquetas en lote, fundidos y sync Wi-Fi\n"
                + "• Detector de duplicados por huella de audio real (caza copias con otro nombre/calidad).\n"
                + "• Editor de etiquetas en lote para MP3, FLAC (Vorbis Comment) y M4A.\n"
                + "• Recortador con fundido de entrada y salida suave (0–5 s) para tonos perfectos.\n"
                + "• Sincronización Wi-Fi con PIN que baja SOLO las canciones nuevas entre dos teléfonos.\n\n"
                + "v3.3 — Bloque 3: Letras LRCLIB, carátulas y subtítulos automáticos\n"
                + "• Descarga real de letras sincronizadas desde LRCLIB (sin API key).\n"
                + "• Incrusta la letra (USLT + SYLT) dentro del archivo MP3 con opción de quitarla.\n"
                + "• Buscador automático de carátulas HD (600×600) con vista previa antes de aplicar/incrustar.\n"
                + "• Descarga de subtítulos .srt para videos con selector de idioma (Español, Inglés, etc.).\n\n"
                + "v3.2 — Bloque 2: EQ 10 bandas, perfiles y búsqueda inteligente\n"
                + "• Ecualizador real de 10 bandas (31 Hz–16 kHz) con Preamplificador (−12 a +12 dB).\n"
                + "• Perfiles de EQ automáticos por canción y por género (se aplican solos al reproducir).\n"
                + "• Búsqueda tolerante a errores de escritura y tildes (fuzzy search).\n"
                + "• Búsqueda dentro de la letra indexada (muestra la frase exacta coincidente).\n\n"
                + "v3.1 — Bloque 1: LibVLC, Gapless, Crossfade 0–12 s y ReplayGain\n"
                + "• Motor universal LibVLC 3.6.5 integrado: reproduce WMA, APE, WV, AIFF y más sin códecs aparte.\n"
                + "• Reproducción sin pausas (gapless) y fundido cruzado ajustable de 0 a 12 segundos.\n"
                + "• ReplayGain real (lee etiquetas MP3/FLAC/OGG/Opus/M4A + analizador RMS offline).\n"
                + "• Interruptor en Ecualizador para modo Automático o forzar LibVLC.\n\n"
                + "v3.0 — Perfiles por salida, bucle A–B, marcadores, modo Auto, recortador/tonos y Wi-Fi.\n"
                + "v2.10 — Duplicados, limpiar nombres, salud, auto-organizador y editor MP3.\n"
                + "v2.9 — Carátulas ultrarrápidas con caché RAM + disco sin pantallazo negro.\n"
                + "v2.8 — Papelera (30 días) y Compartir universal.\n"
                + "v2.7 — Información técnica y de la app\n"
                + "• Ficha técnica real (bitrate, kHz, canales, códec, año, ruta).\n"
                + "• Pantalla Acerca de, Buscar actualizaciones en GitHub y Privacidad.\n"
                + "• Diagnóstico de efectos de audio, tamaño BD/caché y Limpiar caché.\n"
                + "• Estadísticas, formatos y Top 10 más escuchadas.\n"
                + "• Exportar/restaurar copia de seguridad (.json) y registro de errores.\n\n"
                + "v2.6 — Continuidad automática universal desde cualquier vista/carpeta.\n"
                + "v2.5 — Bloque 6: Videos locales, 360°/3D, Cast TV y Android TV.\n"
                + "v2.4 — Bloque 5: Radio/Streams, UPnP/DLNA, FTP, SMB y Control Remoto Wi-Fi.\n"
                + "v2.3 — Bloque 4: Letras sincronizadas (.lrc / ID3v2) y subtítulos SRT/ASS.\n"
                + "v2.2 — Bloque 3: Preajustes ES, normalizador, compresor, reverb, 3D y sincronía ms.\n"
                + "v2.1 — Bloque 2: Velocidad, gapless/crossfade, dormir, gestos, widget y cola.\n"
                + "v2.0 — Bloque 1: Biblioteca SQLite, álbumes/artistas/géneros, SD/USB, carátulas y M3U/PLS.\n"
                + "v1.4 — Menú ⋮: ocultar/eliminar y mover canciones entre carpetas.\n"
                + "v1.3 — Canción activa resaltada, tiempo en vivo y barra deslizable.\n"
                + "v1.2 — Renombrar canciones dentro de la app con orden natural.\n"
                + "v1.1 — Casillas ✓ rápidas y confiables.\n"
                + "v1.0 — Primera versión estilo Google Files con ecualizador gráfico.";
        showScrollableTextDialog("📜 Historial de cambios", log);
    }

    private void showPrivacyInfoDialog() {
        String p = "Only The Best Music NO muestra anuncios, NO vende datos y NO envía tu música ni tu historial a ningún servidor.\n\n"
                + "PERMISOS QUE USA:\n"
                + "• Audio y Video locales: para leer y reproducir los archivos de tu teléfono.\n"
                + "• Segundo plano / Notificación: para seguir escuchando con la pantalla apagada.\n"
                + "• Ajustes de audio / Wake Lock: para ecualizador, bajos y no cortar la reproducción.\n"
                + "• Red / Wi-Fi (desde v2.4): solo cuando tú reproduces radios, buscas DLNA/FTP, transmites a TV, buscas actualizaciones o enciendes el Control Remoto Wi-Fi (con PIN).\n\n"
                + "Todo lo demás (marcas, listas, historial, letras y copias de seguridad) se guarda 100% en tu teléfono.";
        showScrollableTextDialog("🔒 Privacidad y permisos", p);
    }

    private void showScrollableTextDialog(String heading, String text) {
        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(18), dp(20), dp(14));
        box.setBackground(roundRect(cSurface, 18, cBorder, Math.max(1, dp(0.75f))));

        TextView t = new TextView(this);
        t.setText(heading);
        t.setTextSize(17);
        t.setTypeface(null, Typeface.BOLD);
        t.setTextColor(cText);
        box.addView(t);

        ScrollView sv = new ScrollView(this);
        TextView body = new TextView(this);
        body.setText(text);
        body.setTextSize(13);
        body.setTextColor(cText);
        body.setLineSpacing(dp(3), 1f);
        body.setPadding(0, dp(10), 0, dp(10));
        sv.addView(body);
        box.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(340)));

        TextView close = new TextView(this);
        close.setText("Cerrar");
        close.setGravity(Gravity.CENTER);
        close.setTextSize(14);
        close.setTypeface(null, Typeface.BOLD);
        close.setTextColor(cPrimary);
        close.setPadding(dp(12), dp(10), dp(12), dp(4));
        close.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); }
        });
        box.addView(close);
        showRoundedDialog(dlg, box);
    }

    private void checkForUpdatesOnGitHub() {
        Toast.makeText(this, "Buscando actualizaciones en GitHub…", Toast.LENGTH_SHORT).show();
        new Thread(new Runnable() {
            @Override
            public void run() {
                java.net.HttpURLConnection conn = null;
                try {
                    String current = "2.7";
                    try {
                        current = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
                    } catch (Exception ignored) {}
                    java.net.URL u = new java.net.URL("https://api.github.com/repos/luisgamez7/only-the-best-music/releases/latest");
                    conn = (java.net.HttpURLConnection) u.openConnection();
                    conn.setConnectTimeout(5000);
                    conn.setReadTimeout(5000);
                    conn.setRequestProperty("Accept", "application/vnd.github+json");
                    InputStream is = conn.getInputStream();
                    java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
                    byte[] buf = new byte[2048];
                    int n;
                    while ((n = is.read(buf)) > 0) bos.write(buf, 0, n);
                    org.json.JSONObject jo = new org.json.JSONObject(new String(bos.toByteArray(), java.nio.charset.StandardCharsets.UTF_8));
                    final String latestTag = jo.optString("tag_name", "").replaceFirst("^v", "");
                    final String htmlUrl = jo.optString("html_url", "https://github.com/luisgamez7/only-the-best-music/releases");
                    final String curVer = current;
                    final boolean newer = compareVersions(latestTag, curVer) > 0;
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (newer) {
                                final Dialog d = new Dialog(MainActivity.this);
                                d.requestWindowFeature(Window.FEATURE_NO_TITLE);
                                LinearLayout b = new LinearLayout(MainActivity.this);
                                b.setOrientation(LinearLayout.VERTICAL);
                                b.setPadding(dp(20), dp(18), dp(20), dp(14));
                                b.setBackground(roundRect(cSurface, 18, cBorder, Math.max(1, dp(0.75f))));
                                TextView tt = new TextView(MainActivity.this);
                                tt.setText("¡Nueva versión disponible: v" + latestTag + "!");
                                tt.setTextSize(17);
                                tt.setTypeface(null, Typeface.BOLD);
                                tt.setTextColor(cGreen);
                                b.addView(tt);
                                TextView m = new TextView(MainActivity.this);
                                m.setText("Tienes instalada la v" + curVer + ".\nPuedes descargar la nueva versión directamente desde GitHub.");
                                m.setTextSize(13);
                                m.setTextColor(cText);
                                m.setPadding(0, dp(8), 0, dp(12));
                                b.addView(m);
                                TextView dlBtn = makeMenuRow("⭳  Abrir descarga en GitHub", Color.WHITE, new View.OnClickListener() {
                                    @Override public void onClick(View v) {
                                        d.dismiss();
                                        startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(htmlUrl)));
                                    }
                                });
                                dlBtn.setGravity(Gravity.CENTER);
                                dlBtn.setBackground(roundRect(cPrimary, 12, 0, 0));
                                b.addView(dlBtn);
                                showRoundedDialog(d, b);
                            } else {
                                Toast.makeText(MainActivity.this,
                                        "¡Ya tienes la última versión (v" + curVer + ")! ✓", Toast.LENGTH_LONG).show();
                            }
                        }
                    });
                } catch (Exception e) {
                    AppLog.log(MainActivity.this, "Update", "Error buscando actualización: " + e.getMessage());
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            Toast.makeText(MainActivity.this,
                                    "No se pudo conectar a GitHub. Revisa tu internet.", Toast.LENGTH_SHORT).show();
                        }
                    });
                } finally {
                    if (conn != null) conn.disconnect();
                }
            }
        }).start();
    }

    private int compareVersions(String a, String b) {
        String[] pa = a.split("\\.");
        String[] pb = b.split("\\.");
        int len = Math.max(pa.length, pb.length);
        for (int i = 0; i < len; i++) {
            int na = 0, nb = 0;
            try { if (i < pa.length) na = Integer.parseInt(pa[i].replaceAll("[^0-9]", "")); } catch (Exception ignored) {}
            try { if (i < pb.length) nb = Integer.parseInt(pb[i].replaceAll("[^0-9]", "")); } catch (Exception ignored) {}
            if (na != nb) return Integer.compare(na, nb);
        }
        return 0;
    }

    private void launchExportBackup() {
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("application/json");
        i.putExtra(Intent.EXTRA_TITLE, "OnlyTheBestMusic-respaldo.json");
        try {
            startActivityForResult(i, REQ_EXPORT_BACKUP);
        } catch (Exception e) {
            Toast.makeText(this, "No se pudo abrir el selector para guardar", Toast.LENGTH_SHORT).show();
        }
    }

    private void launchImportBackup() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        try {
            startActivityForResult(i, REQ_IMPORT_BACKUP);
        } catch (Exception e) {
            Toast.makeText(this, "No se pudo abrir el selector de archivos", Toast.LENGTH_SHORT).show();
        }
    }

    private void exportBackupToUri(Uri uri) {
        try (OutputStream os = getContentResolver().openOutputStream(uri)) {
            String json = BackupManager.buildBackupJson(this, prefs, db);
            BackupManager.writeToStream(os, json);
            Toast.makeText(this, "Copia de seguridad guardada ✓", Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            AppLog.log(this, "Backup", "Error exportando: " + e.getMessage());
            Toast.makeText(this, "No se pudo guardar la copia de seguridad", Toast.LENGTH_SHORT).show();
        }
    }

    private void importBackupFromUri(Uri uri) {
        try (InputStream is = getContentResolver().openInputStream(uri)) {
            BackupManager.RestoreSummary sum = BackupManager.restoreFromStream(is, prefs, db, songById);
            markedIds = prefs.loadMarkedIds();
            hiddenIds = prefs.loadHiddenIds();
            applyPalette();
            loadSongsFromDevice();
            Toast.makeText(this,
                    "Restaurado ✓ (" + sum.markedCount + " marcadas, " + sum.titlesCount + " nombres, "
                            + sum.playlistsCount + " listas, " + sum.streamsCount + " streams)",
                    Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            AppLog.log(this, "Backup", "Error restaurando: " + e.getMessage());
            Toast.makeText(this, "Archivo de respaldo inválido o dañado", Toast.LENGTH_SHORT).show();
        }
    }

    private void copyToClipboard(String label, String text) {
        try {
            android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(android.content.ClipData.newPlainText(label, text));
                Toast.makeText(this, "Copiado al portapapeles ✓", Toast.LENGTH_SHORT).show();
            }
        } catch (Exception ignored) {}
    }

    // ---- v2.10 / v4.9: Centro único «Herramientas» con todas las vistas y utilidades ----
    private TextView makeToolsSectionHeader(String label, boolean topGap) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextSize(11);
        tv.setTypeface(null, Typeface.BOLD);
        tv.setTextColor(cTextMuted);
        tv.setPadding(dp(4), topGap ? dp(12) : dp(2), dp(4), dp(4));
        return tv;
    }

    private void openExploreSubMode(int mode) {
        exploreMode = mode;
        selectedFolderName = null;
        selectedGroupName = null;
        selectedPlaylistId = -1;
        selectedPlaylistName = null;
        renderExploreTab();
    }

    private void showToolsHubDialog() {
        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(18), dp(20), dp(14));
        box.setBackground(roundRect(cSurface, 18, cBorder, Math.max(1, dp(0.75f))));

        TextView t = new TextView(this);
        t.setText("Herramientas");
        t.setTextSize(18);
        t.setTypeface(null, Typeface.BOLD);
        t.setTextColor(cText);
        box.addView(t);

        TextView sub = new TextView(this);
        sub.setText("Todas las vistas extra, letras y utilidades reunidas en un solo lugar.");
        sub.setTextSize(12);
        sub.setTextColor(cTextMuted);
        sub.setPadding(0, dp(3), 0, dp(10));
        box.addView(sub);

        ScrollView sv = new ScrollView(this);
        LinearLayout menu = new LinearLayout(this);
        menu.setOrientation(LinearLayout.VERTICAL);

        // Sección 1: Biblioteca y vistas movidas desde Explorar
        menu.addView(makeToolsSectionHeader("BIBLIOTECA Y VISTAS", false));
        menu.addView(makeMenuRow("💿  Álbumes (" + albums.size() + ")", cText, new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); openExploreSubMode(MODE_ALBUMS); }
        }));
        menu.addView(makeMenuRow("🎤  Artistas (" + artists.size() + ")", cText, new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); openExploreSubMode(MODE_ARTISTS); }
        }));
        menu.addView(makeMenuRow("🎼  Géneros (" + genres.size() + ")", cText, new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); openExploreSubMode(MODE_GENRES); }
        }));
        menu.addView(makeMenuRow("💾  SD / USB", cText, new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); openExploreSubMode(MODE_STORAGE); }
        }));
        menu.addView(makeMenuRow("📋  Listas (" + playlists.size() + ")", cText, new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); openExploreSubMode(MODE_PLAYLISTS); }
        }));
        menu.addView(makeMenuRow("🕘  Historial", cText, new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); openExploreSubMode(MODE_HISTORY); }
        }));
        menu.addView(makeMenuRow("🌐  Red / Radio", cPrimary, new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); openExploreSubMode(MODE_NETWORK); }
        }));
        if (!hiddenIds.isEmpty()) {
            menu.addView(makeMenuRow("👁  Canciones ocultas (" + hiddenIds.size() + ")", cTextMuted, new View.OnClickListener() {
                @Override public void onClick(View v) { dlg.dismiss(); showHiddenSongsDialog(); }
            }));
        }

        // Sección 2: Accesos rápidos movidos desde la 2.ª fila
        menu.addView(makeToolsSectionHeader("LETRAS Y ACCESOS RÁPIDOS", true));
        menu.addView(makeMenuRow("⬇  Descargar / Recortar (enlace, video o audio)", cGreen, new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); openDownloadScreen(null, false); }
        }));
        menu.addView(makeMenuRow("📓  Bloc de notas de letras (autoguardado + sincronizar)", cPrimary, new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); showLyricsNotepadDialog(); }
        }));
        menu.addView(makeMenuRow("📝  Letras sincronizadas (canción actual)", cGreen, new View.OnClickListener() {
            @Override public void onClick(View v) {
                dlg.dismiss();
                if (musicService != null && musicService.getCurrentSong() != null) {
                    showLyricsDialog(musicService.getCurrentSong());
                } else {
                    Toast.makeText(MainActivity.this, "Reproduce una canción primero", Toast.LENGTH_SHORT).show();
                }
            }
        }));
        menu.addView(makeMenuRow("▶  YouTube / YT Music (canción actual)", Color.parseColor("#D93025"), new View.OnClickListener() {
            @Override public void onClick(View v) {
                dlg.dismiss();
                Song cur = musicService != null ? musicService.getCurrentSong() : null;
                if (cur != null) {
                    showYouTubeLinksDialog(cur);
                } else {
                    Toast.makeText(MainActivity.this, "Reproduce una canción primero o toca ⋮ → YouTube / YT Music", Toast.LENGTH_LONG).show();
                }
            }
        }));
        menu.addView(makeMenuRow("🔒  Carpeta Segura con clave (audios y videos)", Color.parseColor("#E37400"), new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); openSafeVaultDialog(); }
        }));
        menu.addView(makeMenuRow("🔄  Convertidor de audio (M4A / WAV offline)", cGreen, new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); showAudioConverterPickerDialog(); }
        }));
        menu.addView(makeMenuRow("📚  Múltiples colas simultáneas (Musicolet)", cPrimary, new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); showMultiQueueDialog(); }
        }));
        menu.addView(makeMenuRow("🎛  EQ Paramétrico / Importar AutoEq", cGreen, new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); showParametricEqDialog(); }
        }));
        menu.addView(makeMenuRow("🎧  Modo DJ / Cabina de pedidos (En vivo)", cGreen, new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); openDjModeDialog(); }
        }));
        menu.addView(makeMenuRow("📊  Estadísticas de escucha (Mes / Año)", cPrimary, new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); showListeningStatsDialog(0); }
        }));
        menu.addView(makeMenuRow("🧠  Listas inteligentes automáticas", cGreen, new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); showSmartPlaylistsDialog(); }
        }));
        menu.addView(makeMenuRow("♻  Copia automática (1 toque)", cPrimary, new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); showAutoBackupDialog(); }
        }));

        // Sección 3: Organización y utilidades
        menu.addView(makeToolsSectionHeader("ORGANIZACIÓN Y UTILIDADES", true));
        menu.addView(makeMenuRow("👯  Buscar canciones duplicadas", cPrimary, new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); showDuplicatesDialog(); }
        }));
        menu.addView(makeMenuRow("✨  Limpiar nombres ahora (auto + respaldo)", cGreen, new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); showCleanNamesDialog(); }
        }));
        menu.addView(makeMenuRow("🩺  Salud de tu biblioteca", cText, new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); showHealthScanDialog(); }
        }));
        menu.addView(makeMenuRow("🗂  Auto-organizar en carpetas", cText, new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); showAutoOrganizeDialog(); }
        }));
        menu.addView(makeMenuRow("🚗  Modo Auto / Caminar (botones gigantes)", cPrimary, new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); openCarModeDialog(); }
        }));
        menu.addView(makeMenuRow("✂  Recortar / Tono de llamada (canción actual)", cGreen, new View.OnClickListener() {
            @Override public void onClick(View v) {
                dlg.dismiss();
                if (musicService != null && musicService.getCurrentSong() != null) {
                    showTrimDialog(musicService.getCurrentSong());
                } else {
                    Toast.makeText(MainActivity.this, "Reproduce una canción primero", Toast.LENGTH_SHORT).show();
                }
            }
        }));
        menu.addView(makeMenuRow("📊  Analizar volumen (ReplayGain)", cPrimary, new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); showReplayGainScanDialog(); }
        }));
        menu.addView(makeMenuRow("📝  Indexar letras (buscar por frase)", cGreen, new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); showIndexLyricsDialog(); }
        }));
        menu.addView(makeMenuRow("🖼  Buscar carátulas faltantes", cPrimary, new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); showMissingCoversWizard(); }
        }));
        menu.addView(makeMenuRow("🎧  Duplicados por huella de audio", cPrimary, new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); showAudioFingerprintDuplicatesDialog(); }
        }));
        menu.addView(makeMenuRow("🏷  Editar etiquetas en lote (MP3/FLAC/M4A)", cGreen, new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); showBatchTagEditorDialog(getMarkedSongs()); }
        }));
        menu.addView(makeMenuRow("🔄  Sincronizar canciones nuevas por Wi-Fi", cText, new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); showWifiSyncDialog(); }
        }));

        sv.addView(menu);
        int maxH = Math.min((int) (getResources().getDisplayMetrics().heightPixels * 0.64f), dp(480));
        box.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, maxH));

        TextView close = new TextView(this);
        close.setText("Cerrar");
        close.setGravity(Gravity.CENTER);
        close.setTextSize(14);
        close.setTypeface(null, Typeface.BOLD);
        close.setTextColor(cTextMuted);
        close.setPadding(dp(12), dp(8), dp(12), dp(4));
        close.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); }
        });
        box.addView(close);
        showRoundedDialog(dlg, box);
    }

    private void showDuplicatesDialog() {
        final List<LibraryTools.DuplicateGroup> groups = LibraryTools.findDuplicates(allSongs);
        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(18), dp(18), dp(14));
        box.setBackground(roundRect(cSurface, 18, cBorder, Math.max(1, dp(0.75f))));

        TextView t = new TextView(this);
        t.setText("👯 Canciones duplicadas (" + groups.size() + ")");
        t.setTextSize(17);
        t.setTypeface(null, Typeface.BOLD);
        t.setTextColor(cText);
        box.addView(t);

        if (groups.isEmpty()) {
            TextView emp = new TextView(this);
            emp.setText("¡Tu biblioteca está limpia! No se detectaron canciones duplicadas.");
            emp.setTextSize(13);
            emp.setTextColor(cGreen);
            emp.setPadding(0, dp(14), 0, dp(14));
            box.addView(emp);
        } else {
            final List<Song> extraCopies = new ArrayList<>();
            ScrollView sv = new ScrollView(this);
            LinearLayout inner = new LinearLayout(this);
            inner.setOrientation(LinearLayout.VERTICAL);
            for (LibraryTools.DuplicateGroup g : groups) {
                TextView gh = new TextView(this);
                gh.setText(g.reason + ":");
                gh.setTextSize(12);
                gh.setTypeface(null, Typeface.BOLD);
                gh.setTextColor(cPrimary);
                gh.setPadding(0, dp(8), 0, dp(4));
                inner.addView(gh);
                for (Song s : g.songs) {
                    boolean keep = (s.id == g.bestToKeep.id);
                    if (!keep) extraCopies.add(s);
                    long kbps = LibraryTools.estimateBitrateKbps(s);
                    TextView row = new TextView(this);
                    row.setText((keep ? "★ CONSERVAR · " : "⚠ REPETIDA · ") + s.title
                            + "\n" + s.folder + " · " + s.extension.toUpperCase(Locale.ROOT)
                            + (kbps > 0 ? " ~" + kbps + " kbps" : "") + " · " + s.getFormattedSize());
                    row.setTextSize(12);
                    row.setTextColor(keep ? cGreen : cText);
                    row.setPadding(dp(10), dp(8), dp(10), dp(8));
                    row.setBackground(roundRect(keep ? cGreenSoft : cSurfaceAlt, 10, 0, 0));
                    LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    rlp.bottomMargin = dp(6);
                    inner.addView(row, rlp);
                }
            }
            sv.addView(inner);
            box.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(310)));

            if (!extraCopies.isEmpty()) {
                TextView trashAll = makeMenuRow("🗑  Enviar " + extraCopies.size() + " repetidas a la papelera", Color.WHITE, new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        dlg.dismiss();
                        requestTrashSongs(extraCopies);
                    }
                });
                trashAll.setGravity(Gravity.CENTER);
                trashAll.setBackground(roundRect(Color.parseColor("#E37400"), 12, 0, 0));
                box.addView(trashAll);
            }
        }
        TextView close = new TextView(this);
        close.setText("Cerrar");
        close.setGravity(Gravity.CENTER);
        close.setTextColor(cTextMuted);
        close.setTypeface(null, Typeface.BOLD);
        close.setPadding(dp(10), dp(8), dp(10), dp(4));
        close.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); }
        });
        box.addView(close);
        showRoundedDialog(dlg, box);
    }

    private static class CleanPreviewItem {
        final Song song;
        final String oldName;
        final NameCleaner.CleanResult clean;
        boolean selected = true;
        boolean isDuplicate = false;

        CleanPreviewItem(Song song, String oldName, NameCleaner.CleanResult clean) {
            this.song = song;
            this.oldName = oldName;
            this.clean = clean;
        }
    }

    private List<CleanPreviewItem> buildCleanPreviewList(List<Song> songs) {
        List<CleanPreviewItem> out = new ArrayList<>();
        if (songs == null) return out;
        List<String> rules = prefs.getCustomCleanRules();
        List<String> allCleanNames = new ArrayList<>();
        List<Long> allIds = new ArrayList<>();
        for (Song s : songs) {
            String id3A = s.artist;
            String id3T = s.originalTitle;
            if ("mp3".equals(s.extension) && s.path != null && !s.path.isEmpty()) {
                Mp3TagEditor.Id3Pair p = Mp3TagEditor.readId3ArtistTitle(new java.io.File(s.path));
                if (p != null) {
                    if (!NameCleaner.isUnknownArtist(p.artist)) id3A = p.artist;
                    if (!NameCleaner.isUnknownTitle(p.title)) id3T = p.title;
                }
            }
            NameCleaner.CleanResult cr = NameCleaner.clean(s.title, id3A, id3T, s.path, rules);
            allCleanNames.add(cr.displayName);
            allIds.add(s.id);
            if (cr.changed) {
                out.add(new CleanPreviewItem(s, s.title, cr));
            }
        }
        // Marca posibles duplicados tras la limpieza (sin borrar ni fusionar nada)
        List<NameCleaner.DuplicateEntry> dups = NameCleaner.findPostCleanDuplicates(allCleanNames, allIds);
        java.util.Set<Long> dupIds = new java.util.HashSet<>();
        for (NameCleaner.DuplicateEntry d : dups) dupIds.addAll(d.songIds);
        for (CleanPreviewItem item : out) {
            if (dupIds.contains(item.song.id)) item.isDuplicate = true;
        }
        return out;
    }

    private void showCleanNamesDialog() {
        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(18), dp(18), dp(14));
        box.setBackground(roundRect(cSurface, 18, cBorder, Math.max(1, dp(0.75f))));

        TextView t = new TextView(this);
        t.setText("✨ Limpieza automática de nombres");
        t.setTextSize(17);
        t.setTypeface(null, Typeface.BOLD);
        t.setTextColor(cText);
        box.addView(t);

        TextView fmtTv = new TextView(this);
        fmtTv.setText("Tu formato: «Bryan Adams - Heaven» · «Bryan Adams - Please For Give Me (Techo Remix)». Todo 100% local en tu celular.");
        fmtTv.setTextSize(11);
        fmtTv.setTextColor(cTextMuted);
        fmtTv.setPadding(0, dp(3), 0, dp(10));
        box.addView(fmtTv);

        // Selector de los 2 modos
        final boolean physical = prefs.isCleanRenamePhysical();
        LinearLayout modeRow = new LinearLayout(this);
        modeRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams mrLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mrLp.bottomMargin = dp(8);

        TextView modeVisual = makeSmallPill(
                !physical ? "✓ Solo pantalla" : "Solo pantalla",
                !physical ? cPrimarySoft : cSurfaceAlt, !physical ? cPrimary : cTextMuted);
        modeVisual.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                prefs.setCleanRenamePhysical(false);
                BackupManager.scheduleExternalBackup(MainActivity.this, prefs, db, songById);
                dlg.dismiss();
                showCleanNamesDialog();
            }
        });
        modeRow.addView(modeVisual, makePillLp(1f, dp(6)));

        TextView modePhys = makeSmallPill(
                physical ? "✓ Archivo + MP3 ID3" : "Archivo + MP3 ID3",
                physical ? cGreenSoft : cSurfaceAlt, physical ? cGreen : cTextMuted);
        modePhys.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                prefs.setCleanRenamePhysical(true);
                BackupManager.scheduleExternalBackup(MainActivity.this, prefs, db, songById);
                dlg.dismiss();
                showCleanNamesDialog();
            }
        });
        modeRow.addView(modePhys, makePillLp(1.15f, 0));
        box.addView(modeRow, mrLp);

        TextView modeInfo = new TextView(this);
        modeInfo.setText(physical
                ? "Modo activo: renombra el archivo físico en tu celular, escribe las etiquetas internas del MP3 (respaldando las originales) y guarda respaldo en Descargas/OnlyTheBestMusic-Respaldo."
                : "Modo activo: muestra los nombres limpios en pantalla sin tocar tus archivos físicos (por defecto). Siempre respalda los renombrados fuera de la app.");
        modeInfo.setTextSize(11);
        modeInfo.setTextColor(physical ? cGreen : cTextMuted);
        modeInfo.setPadding(dp(10), dp(7), dp(10), dp(7));
        modeInfo.setBackground(roundRect(cBg, 10, cBorder, Math.max(1, dp(0.5f))));
        LinearLayout.LayoutParams miLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        miLp.bottomMargin = dp(10);
        box.addView(modeInfo, miLp);

        // Toggle auto-limpieza de canciones nuevas
        final boolean autoOn = prefs.isAutoCleanEnabled();
        TextView autoBtn = makeMenuRow(
                autoOn ? "✓  Auto-limpiar canciones nuevas: ACTIVADO" : "○  Auto-limpiar canciones nuevas: APAGADO",
                autoOn ? cGreen : cTextMuted,
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        prefs.setAutoCleanEnabled(!prefs.isAutoCleanEnabled());
                        BackupManager.scheduleExternalBackup(MainActivity.this, prefs, db, songById);
                        dlg.dismiss();
                        showCleanNamesDialog();
                    }
                });
        box.addView(autoBtn);

        // Botón principal: Limpiar nombres ahora (con vista previa y barra de progreso)
        TextView cleanNowBtn = makeMenuRow("✨  Limpiar nombres ahora (vista previa)", Color.WHITE, new View.OnClickListener() {
            @Override public void onClick(View v) {
                dlg.dismiss();
                showCleanPreviewDialog();
            }
        });
        cleanNowBtn.setGravity(Gravity.CENTER);
        cleanNowBtn.setBackground(roundRect(cPrimary, 12, 0, 0));
        box.addView(cleanNowBtn);

        TextView specificBtn = makeMenuRow("🧹  Quitar texto específico (ej. Topic, VEVO…)", cGreen, new View.OnClickListener() {
            @Override public void onClick(View v) {
                dlg.dismiss();
                showRemoveSpecificTextDialog("");
            }
        });
        box.addView(specificBtn);

        // Deshacer última limpieza
        final boolean hasUndo = !prefs.getLastCleanUndoJson().isEmpty();
        TextView undoBtn = makeMenuRow(
                hasUndo ? "↩  Deshacer última limpieza" : "↩  Deshacer última limpieza (sin cambios aún)",
                hasUndo ? Color.parseColor("#E37400") : cTextMuted,
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        if (!hasUndo) {
                            Toast.makeText(MainActivity.this, "No hay una limpieza reciente para deshacer", Toast.LENGTH_SHORT).show();
                            return;
                        }
                        dlg.dismiss();
                        undoLastClean();
                    }
                });
        box.addView(undoBtn);

        // Reglas personalizadas
        int rulesCount = prefs.getCustomCleanRules().size();
        box.addView(makeMenuRow("⚙  Reglas personalizadas (" + rulesCount + " textos a quitar)", cText, new View.OnClickListener() {
            @Override public void onClick(View v) {
                dlg.dismiss();
                showCustomCleanRulesDialog();
            }
        }));

        // Posibles duplicados después de limpiar
        List<String> cn = new ArrayList<>();
        List<Long> cid = new ArrayList<>();
        for (Song s : allSongs) { cn.add(s.title); cid.add(s.id); }
        final int dupCount = NameCleaner.findPostCleanDuplicates(cn, cid).size();
        box.addView(makeMenuRow("⚠  Posibles duplicados tras limpiar (" + dupCount + ")",
                dupCount > 0 ? Color.parseColor("#D93025") : cTextMuted,
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        dlg.dismiss();
                        showPostCleanDuplicatesDialog();
                    }
                }));

        // Respaldo externo (Capa 3)
        box.addView(makeMenuRow("💾  Guardar respaldo en Descargas ahora", cGreen, new View.OnClickListener() {
            @Override public void onClick(View v) {
                new Thread(new Runnable() {
                    @Override public void run() {
                        try {
                            BackupManager.saveAutoBackup(MainActivity.this, prefs, db, songById);
                            runOnUiThread(new Runnable() {
                                @Override public void run() {
                                    Toast.makeText(MainActivity.this,
                                            "Respaldo guardado en Descargas/OnlyTheBestMusic-Respaldo ✓", Toast.LENGTH_LONG).show();
                                }
                            });
                        } catch (final Throwable ex) {
                            runOnUiThread(new Runnable() {
                                @Override public void run() {
                                    Toast.makeText(MainActivity.this, "Error al respaldar: " + ex.getMessage(), Toast.LENGTH_LONG).show();
                                }
                            });
                        }
                    }
                }).start();
            }
        }));

        box.addView(makeMenuRow("♻  Restaurar desde Descargas/OnlyTheBestMusic-Respaldo", cPrimary, new View.OnClickListener() {
            @Override public void onClick(View v) {
                dlg.dismiss();
                runExternalBackupRestore(false);
            }
        }));

        TextView close = new TextView(this);
        close.setText("Cerrar");
        close.setGravity(Gravity.CENTER);
        close.setTextColor(cTextMuted);
        close.setTypeface(null, Typeface.BOLD);
        close.setPadding(dp(10), dp(8), dp(10), dp(4));
        close.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); }
        });
        box.addView(close);
        showRoundedDialog(dlg, box);
    }

    private void showCleanPreviewDialog() {
        final List<CleanPreviewItem> list = buildCleanPreviewList(allSongs);
        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(18), dp(18), dp(14));
        box.setBackground(roundRect(cSurface, 18, cBorder, Math.max(1, dp(0.75f))));

        TextView t = new TextView(this);
        t.setText("✨ Vista previa (" + list.size() + " canciones)");
        t.setTextSize(17);
        t.setTypeface(null, Typeface.BOLD);
        t.setTextColor(cText);
        box.addView(t);

        if (list.isEmpty()) {
            TextView emp = new TextView(this);
            emp.setText("¡Tu biblioteca ya cumple tu formato exacto! No se encontraron nombres para limpiar.");
            emp.setTextSize(13);
            emp.setTextColor(cGreen);
            emp.setPadding(0, dp(14), 0, dp(14));
            box.addView(emp);
        } else {
            final boolean doPhysical = prefs.isCleanRenamePhysical();
            TextView hint = new TextView(this);
            hint.setText("Desmarca las que NO quieras cambiar. "
                    + (doPhysical ? "Se renombrará el archivo físico + etiquetas MP3 + respaldo."
                    : "Se actualizarán en pantalla + respaldo externo."));
            hint.setTextSize(11);
            hint.setTextColor(cTextMuted);
            hint.setPadding(0, dp(3), 0, dp(8));
            box.addView(hint);

            LinearLayout selRow = new LinearLayout(this);
            selRow.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams srLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            srLp.bottomMargin = dp(8);
            final List<TextView> rowViews = new ArrayList<>();

            TextView allBtn = makeSmallPill("✓ Marcar todas", cSurfaceAlt, cPrimary);
            TextView noneBtn = makeSmallPill("○ Ninguna", cSurfaceAlt, cTextMuted);
            selRow.addView(allBtn, makePillLp(1f, dp(6)));
            selRow.addView(noneBtn, makePillLp(1f, 0));
            box.addView(selRow, srLp);

            ScrollView sv = new ScrollView(this);
            LinearLayout inner = new LinearLayout(this);
            inner.setOrientation(LinearLayout.VERTICAL);
            for (final CleanPreviewItem item : list) {
                final TextView row = new TextView(this);
                final Runnable paint = new Runnable() {
                    @Override public void run() {
                        String dupTag = item.isDuplicate ? "  [⚠ Posible duplicado]" : "";
                        row.setText((item.selected ? "✓ " : "○ ") + item.oldName + "\n→ " + item.clean.displayName + dupTag);
                        row.setBackground(roundRect(item.selected ? (item.isDuplicate ? Color.parseColor("#3B2D1F") : cPrimarySoft) : cSurfaceAlt, 10, 0, 0));
                        row.setTextColor(item.isDuplicate && item.selected ? Color.parseColor("#FDD663") : cText);
                    }
                };
                paint.run();
                row.setTextSize(12);
                row.setPadding(dp(10), dp(8), dp(10), dp(8));
                row.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        item.selected = !item.selected;
                        paint.run();
                    }
                });
                rowViews.add(row);
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rlp.bottomMargin = dp(5);
                inner.addView(row, rlp);
            }
            allBtn.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    for (int i = 0; i < list.size(); i++) {
                        list.get(i).selected = true;
                        String dupTag = list.get(i).isDuplicate ? "  [⚠ Posible duplicado]" : "";
                        rowViews.get(i).setText("✓ " + list.get(i).oldName + "\n→ " + list.get(i).clean.displayName + dupTag);
                        rowViews.get(i).setBackground(roundRect(list.get(i).isDuplicate ? Color.parseColor("#3B2D1F") : cPrimarySoft, 10, 0, 0));
                    }
                }
            });
            noneBtn.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    for (int i = 0; i < list.size(); i++) {
                        list.get(i).selected = false;
                        String dupTag = list.get(i).isDuplicate ? "  [⚠ Posible duplicado]" : "";
                        rowViews.get(i).setText("○ " + list.get(i).oldName + "\n→ " + list.get(i).clean.displayName + dupTag);
                        rowViews.get(i).setBackground(roundRect(cSurfaceAlt, 10, 0, 0));
                    }
                }
            });
            sv.addView(inner);
            int maxH = Math.min((int) (getResources().getDisplayMetrics().heightPixels * 0.48f), dp(330));
            box.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, maxH));

            TextView apply = makeMenuRow("✨  Aplicar limpieza seleccionada", Color.WHITE, new View.OnClickListener() {
                @Override public void onClick(View v) {
                    List<CleanPreviewItem> chosen = new ArrayList<>();
                    for (CleanPreviewItem item : list) {
                        if (item.selected) chosen.add(item);
                    }
                    if (chosen.isEmpty()) {
                        Toast.makeText(MainActivity.this, "Marca al menos una canción", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    dlg.dismiss();
                    if (doPhysical && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        // Pedir permiso de escritura en lote una sola vez si el teléfono lo requiere
                        List<Uri> uris = new ArrayList<>();
                        for (CleanPreviewItem item : chosen) {
                            if (item.song.contentUri != null && "content".equals(item.song.contentUri.getScheme())) {
                                uris.add(item.song.contentUri);
                            }
                        }
                        if (!uris.isEmpty()) {
                            try {
                                pendingCleanItems = new ArrayList<>(chosen);
                                PendingIntent pi = MediaStore.createWriteRequest(getContentResolver(), uris);
                                startIntentSenderForResult(pi.getIntentSender(), REQ_CLEAN_WRITE_PERM, null, 0, 0, 0);
                                return;
                            } catch (Throwable ignored) {}
                        }
                    }
                    executeCleanBatchWithProgress(chosen, doPhysical);
                }
            });
            apply.setGravity(Gravity.CENTER);
            apply.setBackground(roundRect(cGreen, 12, 0, 0));
            LinearLayout.LayoutParams apLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            apLp.topMargin = dp(8);
            box.addView(apply, apLp);
        }

        TextView close = new TextView(this);
        close.setText("Volver");
        close.setGravity(Gravity.CENTER);
        close.setTextColor(cTextMuted);
        close.setTypeface(null, Typeface.BOLD);
        close.setPadding(dp(10), dp(8), dp(10), dp(4));
        close.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); showCleanNamesDialog(); }
        });
        box.addView(close);
        showRoundedDialog(dlg, box);
    }

    private void executeCleanBatchWithProgress(final List<CleanPreviewItem> batch, final boolean doPhysical) {
        final Dialog pDlg = new Dialog(this);
        pDlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        pDlg.setCancelable(false);
        LinearLayout pBox = new LinearLayout(this);
        pBox.setOrientation(LinearLayout.VERTICAL);
        pBox.setPadding(dp(22), dp(20), dp(22), dp(20));
        pBox.setBackground(roundRect(cSurface, 18, cBorder, Math.max(1, dp(0.75f))));

        TextView pTitle = new TextView(this);
        pTitle.setText(doPhysical ? "Limpiando nombres, archivos y etiquetas…" : "Limpiando nombres…");
        pTitle.setTextSize(15);
        pTitle.setTypeface(null, Typeface.BOLD);
        pTitle.setTextColor(cText);
        pBox.addView(pTitle);

        final ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(Math.max(1, batch.size()));
        bar.setProgress(0);
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bLp.topMargin = dp(12);
        bLp.bottomMargin = dp(8);
        pBox.addView(bar, bLp);

        final TextView pStatus = new TextView(this);
        pStatus.setText("0 / " + batch.size());
        pStatus.setTextSize(12);
        pStatus.setTextColor(cTextMuted);
        pBox.addView(pStatus);

        showRoundedDialog(pDlg, pBox);

        new Thread(new Runnable() {
            @Override public void run() {
                org.json.JSONArray undoArr = new org.json.JSONArray();
                int visualOk = 0;
                int physOk = 0;
                int tagOk = 0;

                for (int i = 0; i < batch.size(); i++) {
                    final CleanPreviewItem item = batch.get(i);
                    final int step = i + 1;
                    try {
                        // Guardar instantánea exacta para Deshacer
                        org.json.JSONObject uo = new org.json.JSONObject();
                        uo.put("song_id", item.song.id);
                        uo.put("old_title", item.oldName);
                        uo.put("orig_artist", item.song.artist);
                        uo.put("orig_path", item.song.path);
                        uo.put("uri", item.song.contentUri != null ? item.song.contentUri.toString() : "");
                        uo.put("did_physical", false);

                        prefs.setCustomTitle(item.song.id, item.clean.displayName);
                        prefs.saveCleanHistoryEntry(item.song.id, item.oldName, item.clean.displayName, item.clean.artist);
                        prefs.markSongAutoCleaned(item.song.id, true);
                        item.song.title = item.clean.displayName;
                        Song canon = songById.get(item.song.id);
                        if (canon != null) canon.title = item.clean.displayName;
                        if (db != null) db.updateSongTitle(item.song.id, item.clean.displayName);
                        visualOk++;

                        if (doPhysical) {
                            PhysicalRenamer.RenameResult rr = PhysicalRenamer.applyPhysicalAndTags(
                                    MainActivity.this, prefs, item.song,
                                    item.clean.artist, item.clean.title,
                                    item.clean.fileBaseName, true);
                            if (rr.physicalRenamed) {
                                physOk++;
                                uo.put("did_physical", true);
                                uo.put("new_path", rr.newPath);
                            }
                            if (rr.tagsWritten) tagOk++;
                        }
                        undoArr.put(uo);
                    } catch (Throwable ignored) {}

                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            bar.setProgress(step);
                            pStatus.setText(step + " / " + batch.size() + " · " + item.clean.displayName);
                        }
                    });
                }

                prefs.setLastCleanUndoJson(undoArr.toString());
                try {
                    BackupManager.saveAutoBackup(MainActivity.this, prefs, db, songById);
                } catch (Throwable ignored) {}

                final int fv = visualOk, fp = physOk, ft = tagOk;
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        try { pDlg.dismiss(); } catch (Throwable ignored) {}
                        if (doPhysical) {
                            loadSongsFromDevice();
                        } else {
                            refreshCurrentView();
                            updateMiniPlayer();
                        }
                        String msg = doPhysical
                                ? (fv + " limpiadas · " + fp + " archivos renombrados · " + ft + " MP3 etiquetados · Respaldo ✓")
                                : (fv + " nombres limpiados y respaldados en Descargas ✓");
                        Toast.makeText(MainActivity.this, msg, Toast.LENGTH_LONG).show();
                    }
                });
            }
        }).start();
    }

    private void undoLastClean() {
        final String undoRaw = prefs.getLastCleanUndoJson();
        if (undoRaw == null || undoRaw.isEmpty()) return;
        new Thread(new Runnable() {
            @Override public void run() {
                int count = 0;
                boolean anyPhys = false;
                try {
                    org.json.JSONArray arr = new org.json.JSONArray(undoRaw);
                    for (int i = 0; i < arr.length(); i++) {
                        org.json.JSONObject uo = arr.optJSONObject(i);
                        if (uo == null) continue;
                        long sid = uo.optLong("song_id", -1L);
                        String oldTitle = uo.optString("old_title", "");
                        if (sid <= 0 || oldTitle.isEmpty()) continue;
                        Song s = songById.get(sid);
                        if (oldTitle.equals(s != null ? s.originalTitle : "")) {
                            prefs.setCustomTitle(sid, null);
                        } else {
                            prefs.setCustomTitle(sid, oldTitle);
                        }
                        if (s != null) s.title = oldTitle;
                        if (db != null) db.updateSongTitle(sid, oldTitle);
                        if (uo.optBoolean("did_physical", false)) {
                            String uriStr = uo.optString("uri", "");
                            Uri u = uriStr.isEmpty() ? null : Uri.parse(uriStr);
                            if (PhysicalRenamer.restorePhysicalName(
                                    MainActivity.this, u, uo.optString("new_path", ""),
                                    uo.optString("orig_path", ""),
                                    uo.optString("orig_artist", ""), oldTitle)) {
                                anyPhys = true;
                            }
                        }
                        count++;
                    }
                    prefs.setLastCleanUndoJson("");
                    BackupManager.saveAutoBackup(MainActivity.this, prefs, db, songById);
                } catch (Throwable ignored) {}
                final int fc = count;
                final boolean fPhys = anyPhys;
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (fPhys) loadSongsFromDevice();
                        else { refreshCurrentView(); updateMiniPlayer(); }
                        Toast.makeText(MainActivity.this, "↩ Se restauraron " + fc + " nombres anteriores ✓", Toast.LENGTH_LONG).show();
                    }
                });
            }
        }).start();
    }

    private void showRemoveSpecificTextDialog(final String prefill) {
        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(18), dp(18), dp(14));
        box.setBackground(roundRect(cSurface, 18, cBorder, Math.max(1, dp(0.75f))));

        TextView t = new TextView(this);
        t.setText("🧹 Quitar texto específico");
        t.setTextSize(17);
        t.setTypeface(null, Typeface.BOLD);
        t.setTextColor(cText);
        box.addView(t);

        TextView sub = new TextView(this);
        sub.setText("Escribe la palabra o texto a quitar (ej. Topic). Ignora mayúsculas/minúsculas y elimina automáticamente el guión «-» pegado sin dañar el separador real «Artista - Canción».");
        sub.setTextSize(11);
        sub.setTextColor(cTextMuted);
        sub.setPadding(0, dp(3), 0, dp(8));
        box.addView(sub);

        final EditText etQuery = new EditText(this);
        etQuery.setHint("Ejemplos: Topic   ·   VEVO   ·   DJ Promo");
        etQuery.setText(prefill != null ? prefill : "");
        etQuery.setSingleLine(true);
        etQuery.setTextSize(14);
        etQuery.setTextColor(cText);
        etQuery.setHintTextColor(cTextMuted);
        etQuery.setPadding(dp(12), dp(10), dp(12), dp(10));
        etQuery.setBackground(roundRect(cBg, 12, cBorder, Math.max(1, dp(0.75f))));
        box.addView(etQuery, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Opciones: Palabra completa + Guardar regla permanente
        final boolean[] wholeWord = {true};
        final boolean[] saveRule = {true};
        final boolean[] doPhysical = {prefs.isCleanRenamePhysical()};

        LinearLayout optRow = new LinearLayout(this);
        optRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams orLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        orLp.topMargin = dp(8);

        final TextView wwPill = makeSmallPill("✓ Palabra completa", cPrimarySoft, cPrimary);
        final TextView srPill = makeSmallPill("✓ Guardar regla", cGreenSoft, cGreen);
        optRow.addView(wwPill, makePillLp(1f, dp(6)));
        optRow.addView(srPill, makePillLp(1f, 0));
        box.addView(optRow, orLp);

        // Selector rápido de modo (Solo pantalla / Archivo + MP3 ID3)
        LinearLayout modeRow = new LinearLayout(this);
        modeRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams mrLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mrLp.topMargin = dp(6);
        final TextView mVisPill = makeSmallPill(
                !doPhysical[0] ? "✓ Solo pantalla" : "Solo pantalla",
                !doPhysical[0] ? cPrimarySoft : cSurfaceAlt, !doPhysical[0] ? cPrimary : cTextMuted);
        final TextView mPhyPill = makeSmallPill(
                doPhysical[0] ? "✓ Archivo + MP3 ID3" : "Archivo + MP3 ID3",
                doPhysical[0] ? cGreenSoft : cSurfaceAlt, doPhysical[0] ? cGreen : cTextMuted);
        modeRow.addView(mVisPill, makePillLp(1f, dp(6)));
        modeRow.addView(mPhyPill, makePillLp(1.1f, 0));
        box.addView(modeRow, mrLp);

        final TextView countTv = new TextView(this);
        countTv.setTextSize(12);
        countTv.setTypeface(null, Typeface.BOLD);
        countTv.setTextColor(cPrimary);
        countTv.setPadding(0, dp(9), 0, dp(5));
        box.addView(countTv);

        LinearLayout selRow = new LinearLayout(this);
        selRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams slLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slLp.bottomMargin = dp(6);
        final TextView allBtn = makeSmallPill("✓ Marcar todas", cSurfaceAlt, cPrimary);
        final TextView noneBtn = makeSmallPill("○ Ninguna", cSurfaceAlt, cTextMuted);
        selRow.addView(allBtn, makePillLp(1f, dp(6)));
        selRow.addView(noneBtn, makePillLp(1f, 0));
        box.addView(selRow, slLp);

        ScrollView sv = new ScrollView(this);
        final LinearLayout listCol = new LinearLayout(this);
        listCol.setOrientation(LinearLayout.VERTICAL);
        sv.addView(listCol);
        int maxH = Math.min((int) (getResources().getDisplayMetrics().heightPixels * 0.36f), dp(250));
        box.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, maxH));

        final List<CleanPreviewItem> matched = new ArrayList<>();
        final List<TextView> rowViews = new ArrayList<>();

        final Runnable paintRows = new Runnable() {
            @Override public void run() {
                for (int i = 0; i < matched.size() && i < rowViews.size(); i++) {
                    CleanPreviewItem item = matched.get(i);
                    TextView rv = rowViews.get(i);
                    rv.setText((item.selected ? "✓ " : "○ ") + item.oldName + "\n→ " + item.clean.displayName);
                    rv.setBackground(roundRect(item.selected ? cPrimarySoft : cSurfaceAlt, 10, 0, 0));
                    rv.setTextColor(cText);
                }
            }
        };

        final Runnable refreshMatches = new Runnable() {
            @Override public void run() {
                matched.clear();
                rowViews.clear();
                listCol.removeAllViews();
                String q = etQuery.getText().toString().trim();
                if (q.isEmpty()) {
                    countTv.setText("Escribe una palabra o texto arriba para ver las canciones que coinciden.");
                    countTv.setTextColor(cTextMuted);
                    return;
                }
                for (Song s : allSongs) {
                    if (s == null) continue;
                    NameCleaner.CleanResult cr = NameCleaner.removeSpecificText(
                            s.title, s.artist, s.originalTitle, s.path, q, wholeWord[0], true);
                    if (cr.changed && !cr.displayName.isEmpty()) {
                        matched.add(new CleanPreviewItem(s, s.title, cr));
                    }
                }
                if (matched.isEmpty()) {
                    countTv.setText("0 canciones contienen «" + q + "».");
                    countTv.setTextColor(cTextMuted);
                    return;
                }
                countTv.setText(matched.size() + " canción(es) contienen «" + q + "» (desmarca si alguna es excepción):");
                countTv.setTextColor(cGreen);
                int previewCap = Math.min(matched.size(), 250);
                for (int i = 0; i < previewCap; i++) {
                    final CleanPreviewItem item = matched.get(i);
                    final TextView row = new TextView(MainActivity.this);
                    row.setTextSize(12);
                    row.setPadding(dp(10), dp(7), dp(10), dp(7));
                    row.setOnClickListener(new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            item.selected = !item.selected;
                            paintRows.run();
                        }
                    });
                    rowViews.add(row);
                    LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    rlp.bottomMargin = dp(5);
                    listCol.addView(row, rlp);
                }
                if (matched.size() > previewCap) {
                    TextView more = new TextView(MainActivity.this);
                    more.setText("… y " + (matched.size() - previewCap) + " canciones más (también se limpiarán al aplicar).");
                    more.setTextSize(11);
                    more.setTextColor(cTextMuted);
                    more.setPadding(dp(6), dp(4), dp(6), dp(4));
                    listCol.addView(more);
                }
                paintRows.run();
            }
        };

        wwPill.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                wholeWord[0] = !wholeWord[0];
                wwPill.setText(wholeWord[0] ? "✓ Palabra completa" : "○ Texto parcial");
                wwPill.setBackground(roundRect(wholeWord[0] ? cPrimarySoft : cSurfaceAlt, 14, 0, 0));
                wwPill.setTextColor(wholeWord[0] ? cPrimary : cTextMuted);
                refreshMatches.run();
            }
        });
        srPill.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                saveRule[0] = !saveRule[0];
                srPill.setText(saveRule[0] ? "✓ Guardar regla" : "○ Solo esta vez");
                srPill.setBackground(roundRect(saveRule[0] ? cGreenSoft : cSurfaceAlt, 14, 0, 0));
                srPill.setTextColor(saveRule[0] ? cGreen : cTextMuted);
            }
        });
        mVisPill.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                doPhysical[0] = false;
                prefs.setCleanRenamePhysical(false);
                mVisPill.setText("✓ Solo pantalla");
                mVisPill.setBackground(roundRect(cPrimarySoft, 14, 0, 0));
                mVisPill.setTextColor(cPrimary);
                mPhyPill.setText("Archivo + MP3 ID3");
                mPhyPill.setBackground(roundRect(cSurfaceAlt, 14, 0, 0));
                mPhyPill.setTextColor(cTextMuted);
            }
        });
        mPhyPill.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                doPhysical[0] = true;
                prefs.setCleanRenamePhysical(true);
                mVisPill.setText("Solo pantalla");
                mVisPill.setBackground(roundRect(cSurfaceAlt, 14, 0, 0));
                mVisPill.setTextColor(cTextMuted);
                mPhyPill.setText("✓ Archivo + MP3 ID3");
                mPhyPill.setBackground(roundRect(cGreenSoft, 14, 0, 0));
                mPhyPill.setTextColor(cGreen);
            }
        });
        allBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                for (CleanPreviewItem item : matched) item.selected = true;
                paintRows.run();
            }
        });
        noneBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                for (CleanPreviewItem item : matched) item.selected = false;
                paintRows.run();
            }
        });

        etQuery.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) { refreshMatches.run(); }
        });
        refreshMatches.run();

        TextView applyBtn = makeMenuRow("🧹  Quitar de las canciones marcadas", Color.WHITE, new View.OnClickListener() {
            @Override public void onClick(View v) {
                String q = etQuery.getText().toString().trim();
                if (q.isEmpty()) {
                    Toast.makeText(MainActivity.this, "Escribe primero la palabra o texto a quitar", Toast.LENGTH_SHORT).show();
                    return;
                }
                List<CleanPreviewItem> chosen = new ArrayList<>();
                for (CleanPreviewItem item : matched) {
                    if (item.selected) chosen.add(item);
                }
                if (saveRule[0]) {
                    List<String> rules = prefs.getCustomCleanRules();
                    boolean exists = false;
                    for (String r : rules) {
                        if (r.equalsIgnoreCase(q)) { exists = true; break; }
                    }
                    if (!exists) {
                        rules.add(q);
                        prefs.setCustomCleanRules(rules);
                        BackupManager.scheduleExternalBackup(MainActivity.this, prefs, db, songById);
                    }
                }
                if (chosen.isEmpty()) {
                    Toast.makeText(MainActivity.this,
                            saveRule[0] ? "Regla guardada para futuras canciones ✓ (no hubo marcadas)" : "No hay canciones marcadas para cambiar",
                            Toast.LENGTH_LONG).show();
                    if (saveRule[0]) dlg.dismiss();
                    return;
                }
                dlg.dismiss();
                if (doPhysical[0] && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    List<Uri> uris = new ArrayList<>();
                    for (CleanPreviewItem item : chosen) {
                        if (item.song.contentUri != null && "content".equals(item.song.contentUri.getScheme())) {
                            uris.add(item.song.contentUri);
                        }
                    }
                    if (!uris.isEmpty()) {
                        try {
                            pendingCleanItems = new ArrayList<>(chosen);
                            PendingIntent pi = MediaStore.createWriteRequest(getContentResolver(), uris);
                            startIntentSenderForResult(pi.getIntentSender(), REQ_CLEAN_WRITE_PERM, null, 0, 0, 0);
                            return;
                        } catch (Throwable ignored) {}
                    }
                }
                executeCleanBatchWithProgress(chosen, doPhysical[0]);
            }
        });
        applyBtn.setGravity(Gravity.CENTER);
        applyBtn.setBackground(roundRect(cGreen, 12, 0, 0));
        LinearLayout.LayoutParams apLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        apLp.topMargin = dp(8);
        box.addView(applyBtn, apLp);

        TextView back = new TextView(this);
        back.setText("Volver");
        back.setGravity(Gravity.CENTER);
        back.setTextColor(cTextMuted);
        back.setPadding(dp(8), dp(8), dp(8), dp(2));
        back.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); showCleanNamesDialog(); }
        });
        box.addView(back);
        showRoundedDialog(dlg, box);
    }

    private void showCustomCleanRulesDialog() {
        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(18), dp(18), dp(14));
        box.setBackground(roundRect(cSurface, 18, cBorder, Math.max(1, dp(0.75f))));

        TextView t = new TextView(this);
        t.setText("⚙ Reglas personalizadas");
        t.setTextSize(17);
        t.setTypeface(null, Typeface.BOLD);
        t.setTextColor(cText);
        box.addView(t);

        TextView sub = new TextView(this);
        sub.setText("Escribe una palabra o texto por línea. Ahora quita automáticamente el guión «-» pegado (ej. escribir solo «Topic» limpia «Artista - Topic - Canción» → «Artista - Canción») y respeta palabras completas.");
        sub.setTextSize(12);
        sub.setTextColor(cTextMuted);
        sub.setPadding(0, dp(3), 0, dp(8));
        box.addView(sub);

        final EditText et = new EditText(this);
        et.setHint("Ejemplos:\nTopic\nDJ Fulano Promo\nMiPaginaWeb.com\n(Exclusivo)");
        et.setText(prefs.getCustomCleanRulesRaw());
        et.setGravity(Gravity.TOP | Gravity.START);
        et.setTextSize(13);
        et.setTextColor(cText);
        et.setHintTextColor(cTextMuted);
        et.setMinLines(5);
        et.setMaxLines(9);
        et.setPadding(dp(12), dp(10), dp(12), dp(10));
        et.setBackground(roundRect(cBg, 12, cBorder, Math.max(1, dp(0.75f))));
        box.addView(et, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView save = makeMenuRow("💾  Guardar reglas", Color.WHITE, new View.OnClickListener() {
            @Override public void onClick(View v) {
                List<String> parsed = NameCleaner.parseCustomRules(et.getText().toString());
                prefs.setCustomCleanRules(parsed);
                BackupManager.scheduleExternalBackup(MainActivity.this, prefs, db, songById);
                dlg.dismiss();
                Toast.makeText(MainActivity.this, parsed.size() + " reglas guardadas y respaldadas ✓", Toast.LENGTH_SHORT).show();
                showCleanNamesDialog();
            }
        });
        save.setGravity(Gravity.CENTER);
        save.setBackground(roundRect(cGreen, 12, 0, 0));
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sLp.topMargin = dp(10);
        box.addView(save, sLp);

        TextView quickRemove = makeMenuRow("🧹  Quitar una palabra ahora (vista previa)", cPrimary, new View.OnClickListener() {
            @Override public void onClick(View v) {
                dlg.dismiss();
                showRemoveSpecificTextDialog("");
            }
        });
        box.addView(quickRemove);

        TextView back = new TextView(this);
        back.setText("Volver");
        back.setGravity(Gravity.CENTER);
        back.setTextColor(cTextMuted);
        back.setPadding(dp(8), dp(8), dp(8), dp(2));
        back.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); showCleanNamesDialog(); }
        });
        box.addView(back);
        showRoundedDialog(dlg, box);
    }

    private void showPostCleanDuplicatesDialog() {
        List<String> cn = new ArrayList<>();
        List<Long> cid = new ArrayList<>();
        for (Song s : allSongs) { cn.add(s.title); cid.add(s.id); }
        final List<NameCleaner.DuplicateEntry> dups = NameCleaner.findPostCleanDuplicates(cn, cid);

        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(18), dp(18), dp(14));
        box.setBackground(roundRect(cSurface, 18, cBorder, Math.max(1, dp(0.75f))));

        TextView t = new TextView(this);
        t.setText("⚠ Posibles duplicados (" + dups.size() + ")");
        t.setTextSize(17);
        t.setTypeface(null, Typeface.BOLD);
        t.setTextColor(cText);
        box.addView(t);

        if (dups.isEmpty()) {
            TextView ok = new TextView(this);
            ok.setText("¡No hay dos canciones con el mismo nombre limpio!");
            ok.setTextColor(cGreen);
            ok.setTextSize(13);
            ok.setPadding(0, dp(12), 0, dp(12));
            box.addView(ok);
        } else {
            TextView sub = new TextView(this);
            sub.setText("Nunca se borran ni se fusionan solas. Revísalas y decide tú:");
            sub.setTextSize(11);
            sub.setTextColor(cTextMuted);
            sub.setPadding(0, dp(3), 0, dp(8));
            box.addView(sub);

            ScrollView sv = new ScrollView(this);
            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            for (NameCleaner.DuplicateEntry d : dups) {
                StringBuilder sb = new StringBuilder();
                sb.append("• ").append(d.cleanName).append(" (").append(d.songIds.size()).append(" archivos)");
                for (Long id : d.songIds) {
                    Song sg = songById.get(id);
                    if (sg != null) {
                        sb.append("\n   ").append(sg.folder).append(" · ").append(sg.getFormattedDuration())
                                .append(" · ").append(AudioTechInfo.formatBytes(sg.sizeBytes));
                    }
                }
                TextView row = new TextView(this);
                row.setText(sb.toString());
                row.setTextSize(12);
                row.setTextColor(cText);
                row.setPadding(dp(10), dp(8), dp(10), dp(8));
                row.setBackground(roundRect(cBg, 10, cBorder, Math.max(1, dp(0.6f))));
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rlp.bottomMargin = dp(6);
                col.addView(row, rlp);
            }
            sv.addView(col);
            box.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(300)));
        }

        TextView close = new TextView(this);
        close.setText("Volver");
        close.setGravity(Gravity.CENTER);
        close.setTextColor(cTextMuted);
        close.setTypeface(null, Typeface.BOLD);
        close.setPadding(dp(10), dp(8), dp(10), dp(4));
        close.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); showCleanNamesDialog(); }
        });
        box.addView(close);
        showRoundedDialog(dlg, box);
    }

    private void maybePromptRestoreFromExternalBackup() {
        if (extBackupCheckedOnce || allSongs.isEmpty()) return;
        extBackupCheckedOnce = true;
        new Thread(new Runnable() {
            @Override public void run() {
                final BackupManager.ExternalBackupPreview prev = BackupManager.detectExternalBackup(MainActivity.this);
                if (prev == null) return;
                String handled = prefs.getExternalBackupHandledStamp();
                // Solo ofrecer restauración automática si es una instalación fresca o hay un respaldo nuevo sin aplicar
                boolean freshApp = markedIds.isEmpty() && playlists.isEmpty() && prefs.exportAllCustomTitles().isEmpty();
                if (!freshApp || prev.stamp.equals(handled)) return;
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (isFinishing() || isDestroyed()) return;
                        showRestoreExternalBackupDialog(prev);
                    }
                });
            }
        }).start();
    }

    private void showRestoreExternalBackupDialog(final BackupManager.ExternalBackupPreview prev) {
        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(18), dp(20), dp(14));
        box.setBackground(roundRect(cSurface, 18, cBorder, Math.max(1, dp(0.75f))));

        TextView t = new TextView(this);
        t.setText("♻ ¡Encontramos tu respaldo!");
        t.setTextSize(18);
        t.setTypeface(null, Typeface.BOLD);
        t.setTextColor(cGreen);
        box.addView(t);

        TextView info = new TextView(this);
        info.setText("Ubicación: " + prev.locationLabel + "\n\n"
                + "Contiene:\n"
                + "• " + prev.renamesCount + " nombres limpios\n"
                + "• " + prev.markedCount + " canciones marcadas\n"
                + "• " + prev.playlistsCount + " listas\n"
                + "• " + prev.lyricsCount + " letras sincronizadas\n"
                + "• " + prev.notesCount + " notas del Bloc\n"
                + "• " + prev.rulesCount + " reglas personalizadas\n\n"
                + "¿Quieres restaurarlo todo con un solo toque?");
        info.setTextSize(13);
        info.setTextColor(cText);
        info.setPadding(0, dp(8), 0, dp(12));
        box.addView(info);

        TextView okBtn = makeMenuRow("♻  Restaurar todo ahora", Color.WHITE, new View.OnClickListener() {
            @Override public void onClick(View v) {
                dlg.dismiss();
                runExternalBackupRestore(true);
            }
        });
        okBtn.setGravity(Gravity.CENTER);
        okBtn.setBackground(roundRect(cGreen, 12, 0, 0));
        box.addView(okBtn);

        TextView later = new TextView(this);
        later.setText("Ahora no");
        later.setGravity(Gravity.CENTER);
        later.setTextColor(cTextMuted);
        later.setPadding(dp(10), dp(10), dp(10), dp(2));
        later.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                prefs.setExternalBackupHandledStamp(prev.stamp);
                dlg.dismiss();
            }
        });
        box.addView(later);
        showRoundedDialog(dlg, box);
    }

    private void runExternalBackupRestore(final boolean autoTriggered) {
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    final BackupManager.RestoreSummary sum = BackupManager.restoreFromLatestAutoBackup(
                            MainActivity.this, prefs, db, songById);
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            markedIds = prefs.loadMarkedIds();
                            hiddenIds = prefs.loadHiddenIds();
                            playlists = db.loadPlaylists();
                            applyPalette();
                            loadSongsFromDevice();
                            Toast.makeText(MainActivity.this,
                                    "Restaurado ✓ (" + sum.renamesCount + " nombres, " + sum.markedCount
                                            + " marcadas, " + sum.playlistsCount + " listas, "
                                            + sum.lyricsCount + " letras, " + sum.notesCount + " notas)",
                                    Toast.LENGTH_LONG).show();
                        }
                    });
                } catch (final Throwable ex) {
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            if (!autoTriggered) {
                                Toast.makeText(MainActivity.this,
                                        "No se encontró respaldo en Descargas/OnlyTheBestMusic-Respaldo",
                                        Toast.LENGTH_LONG).show();
                            }
                        }
                    });
                }
            }
        }).start();
    }

    private void showHealthScanDialog() {
        final List<LibraryTools.HealthIssue> issues = LibraryTools.scanHealth(allSongs);
        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(18), dp(18), dp(14));
        box.setBackground(roundRect(cSurface, 18, cBorder, Math.max(1, dp(0.75f))));

        TextView t = new TextView(this);
        t.setText("🩺 Salud de tu biblioteca (" + issues.size() + ")");
        t.setTextSize(17);
        t.setTypeface(null, Typeface.BOLD);
        t.setTextColor(cText);
        box.addView(t);

        if (issues.isEmpty()) {
            TextView emp = new TextView(this);
            emp.setText("¡Excelente! No se encontraron archivos vacíos, dañados, muy cortos ni de muy baja calidad.");
            emp.setTextSize(13);
            emp.setTextColor(cGreen);
            emp.setPadding(0, dp(14), 0, dp(14));
            box.addView(emp);
        } else {
            final List<Song> badSongs = new ArrayList<>();
            ScrollView sv = new ScrollView(this);
            LinearLayout inner = new LinearLayout(this);
            inner.setOrientation(LinearLayout.VERTICAL);
            for (final LibraryTools.HealthIssue hi : issues) {
                badSongs.add(hi.song);
                TextView row = new TextView(this);
                row.setText("[" + hi.category + "] " + hi.song.title + "\n" + hi.detail);
                row.setTextSize(12);
                row.setTextColor(cText);
                row.setPadding(dp(10), dp(8), dp(10), dp(8));
                row.setBackground(roundRect(cSurfaceAlt, 10, 0, 0));
                row.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        List<Song> one = new ArrayList<>();
                        one.add(hi.song);
                        dlg.dismiss();
                        showDeleteDialog(one);
                    }
                });
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rlp.bottomMargin = dp(6);
                inner.addView(row, rlp);
            }
            sv.addView(inner);
            box.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(300)));

            TextView trashBtn = makeMenuRow("🗑  Enviar todos a la papelera (" + badSongs.size() + ")", Color.WHITE, new View.OnClickListener() {
                @Override public void onClick(View v) {
                    dlg.dismiss();
                    requestTrashSongs(badSongs);
                }
            });
            trashBtn.setGravity(Gravity.CENTER);
            trashBtn.setBackground(roundRect(Color.parseColor("#E37400"), 12, 0, 0));
            box.addView(trashBtn);
        }
        TextView close = new TextView(this);
        close.setText("Cerrar");
        close.setGravity(Gravity.CENTER);
        close.setTextColor(cTextMuted);
        close.setTypeface(null, Typeface.BOLD);
        close.setPadding(dp(10), dp(8), dp(10), dp(4));
        close.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); }
        });
        box.addView(close);
        showRoundedDialog(dlg, box);
    }

    private void showAutoOrganizeDialog() {
        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(18), dp(20), dp(14));
        box.setBackground(roundRect(cSurface, 18, cBorder, Math.max(1, dp(0.75f))));

        TextView t = new TextView(this);
        t.setText("🗂 Auto-organizar en carpetas");
        t.setTextSize(17);
        t.setTypeface(null, Typeface.BOLD);
        t.setTextColor(cText);
        box.addView(t);

        TextView sub = new TextView(this);
        sub.setText("Mueve automáticamente las canciones que tengan artista o álbum conocido a carpetas ordenadas dentro de Music/. Primero te mostraremos la vista previa.");
        sub.setTextSize(12);
        sub.setTextColor(cTextMuted);
        sub.setPadding(0, dp(4), 0, dp(12));
        box.addView(sub);

        box.addView(makeMenuRow("👤  Organizar por Artista (Music/Artista/)", cPrimary, new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); previewAutoOrganize(false); }
        }));
        box.addView(makeMenuRow("💿  Organizar por Álbum (Music/Álbum/)", cGreen, new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); previewAutoOrganize(true); }
        }));
        showRoundedDialog(dlg, box);
    }

    private void previewAutoOrganize(final boolean byAlbum) {
        final List<LibraryTools.MovePlanItem> plan = LibraryTools.buildAutoOrganizePlan(allSongs, byAlbum);
        if (plan.isEmpty()) {
            Toast.makeText(this, "No hay canciones con " + (byAlbum ? "álbum" : "artista") + " conocido pendientes de organizar.", Toast.LENGTH_LONG).show();
            return;
        }
        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(18), dp(18), dp(14));
        box.setBackground(roundRect(cSurface, 18, cBorder, Math.max(1, dp(0.75f))));

        TextView t = new TextView(this);
        t.setText("Vista previa (" + plan.size() + " movimientos)");
        t.setTextSize(16);
        t.setTypeface(null, Typeface.BOLD);
        t.setTextColor(cText);
        box.addView(t);

        ScrollView sv = new ScrollView(this);
        LinearLayout inner = new LinearLayout(this);
        inner.setOrientation(LinearLayout.VERTICAL);
        int showLim = Math.min(40, plan.size());
        for (int i = 0; i < showLim; i++) {
            LibraryTools.MovePlanItem mp = plan.get(i);
            TextView tv = new TextView(this);
            tv.setText(mp.song.title + "\n→ " + mp.destRelPath);
            tv.setTextSize(12);
            tv.setTextColor(cText);
            tv.setPadding(dp(8), dp(6), dp(8), dp(6));
            inner.addView(tv);
        }
        if (plan.size() > showLim) {
            TextView more = new TextView(this);
            more.setText("... y " + (plan.size() - showLim) + " canciones más.");
            more.setTextColor(cTextMuted);
            more.setPadding(dp(8), dp(6), dp(8), dp(6));
            inner.addView(more);
        }
        sv.addView(inner);
        box.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(260)));

        TextView ok = makeMenuRow("✓  Confirmar y organizar ahora", Color.WHITE, new View.OnClickListener() {
            @Override public void onClick(View v) {
                dlg.dismiss();
                int moved = 0;
                for (LibraryTools.MovePlanItem mp : plan) {
                    try {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && mp.song.contentUri != null) {
                            ContentValues cv = new ContentValues();
                            cv.put(MediaStore.MediaColumns.RELATIVE_PATH, mp.destRelPath);
                            int rows = getContentResolver().update(mp.song.contentUri, cv, null, null);
                            if (rows > 0) moved++;
                        }
                    } catch (Exception ignored) {}
                }
                Toast.makeText(MainActivity.this,
                        moved > 0 ? moved + " canciones organizadas ✓"
                                : "Android 12 exige permiso por lotes; usa «Mover» en Marcadas para conceder acceso.",
                        Toast.LENGTH_LONG).show();
                loadSongsFromDevice();
            }
        });
        ok.setGravity(Gravity.CENTER);
        ok.setBackground(roundRect(cPrimary, 12, 0, 0));
        box.addView(ok);
        showRoundedDialog(dlg, box);
    }

    private void showMp3TagEditorDialog(final Song song) {
        pendingTagCoverBytes = null;
        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(18), dp(20), dp(14));
        box.setBackground(roundRect(cSurface, 18, cBorder, Math.max(1, dp(0.75f))));

        TextView t = new TextView(this);
        t.setText("🏷 Editar etiquetas y portada (MP3)");
        t.setTextSize(17);
        t.setTypeface(null, Typeface.BOLD);
        t.setTextColor(cText);
        box.addView(t);

        TextView hint = new TextView(this);
        hint.setText("Se guarda DENTRO del archivo MP3 (ID3v2.3) para que viaje con su nombre y portada a otros teléfonos.");
        hint.setTextSize(11);
        hint.setTextColor(cTextMuted);
        hint.setPadding(0, dp(3), 0, dp(8));
        box.addView(hint);

        final EditText tiIn = makeSimpleInput("Título");
        tiIn.setText(song.title);
        final EditText arIn = makeSimpleInput("Artista");
        arIn.setText("Artista desconocido".equals(song.artist) ? "" : song.artist);
        final EditText alIn = makeSimpleInput("Álbum");
        alIn.setText("Álbum desconocido".equals(song.album) ? "" : song.album);
        final EditText geIn = makeSimpleInput("Género");
        geIn.setText("Sin género".equals(song.genre) ? "" : song.genre);
        final EditText yrIn = makeSimpleInput("Año (ej: 2026)");
        box.addView(tiIn);
        box.addView(arIn);
        box.addView(alIn);
        box.addView(geIn);
        box.addView(yrIn);

        tagCoverStatusTv = makeMenuRow("🖼  Elegir nueva foto de portada…", cPrimary, new View.OnClickListener() {
            @Override public void onClick(View v) {
                Intent pi = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                pi.addCategory(Intent.CATEGORY_OPENABLE);
                pi.setType("image/*");
                try {
                    startActivityForResult(pi, REQ_PICK_TAG_COVER);
                } catch (Exception e) {
                    Toast.makeText(MainActivity.this, "No se pudo abrir la galería", Toast.LENGTH_SHORT).show();
                }
            }
        });
        LinearLayout.LayoutParams covLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        covLp.topMargin = dp(10);
        covLp.bottomMargin = dp(8);
        box.addView(tagCoverStatusTv, covLp);

        TextView save = makeMenuRow("💾  Guardar dentro del MP3", Color.WHITE, new View.OnClickListener() {
            @Override public void onClick(View v) {
                Mp3TagEditor.Tags tags = new Mp3TagEditor.Tags();
                tags.title = tiIn.getText().toString().trim();
                tags.artist = arIn.getText().toString().trim();
                tags.album = alIn.getText().toString().trim();
                tags.genre = geIn.getText().toString().trim();
                tags.year = yrIn.getText().toString().trim();
                tags.coverJpeg = pendingTagCoverBytes;
                dlg.dismiss();
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && song.contentUri != null
                        && "content".equals(song.contentUri.getScheme())) {
                    try {
                        pendingTagSong = song;
                        pendingTagData = tags;
                        List<Uri> uris = new ArrayList<>();
                        uris.add(song.contentUri);
                        PendingIntent pi = MediaStore.createWriteRequest(getContentResolver(), uris);
                        startIntentSenderForResult(pi.getIntentSender(), REQ_WRITE_TAG_PERM, null, 0, 0, 0);
                        return;
                    } catch (Exception e) {
                        // Intenta escritura directa
                    }
                }
                executeMp3TagWrite(song, tags);
            }
        });
        save.setGravity(Gravity.CENTER);
        save.setBackground(roundRect(cGreen, 12, 0, 0));
        box.addView(save);

        showRoundedDialog(dlg, box);
    }

    private void handlePickedTagCover(Uri uri) {
        try (InputStream is = getContentResolver().openInputStream(uri)) {
            android.graphics.Bitmap bmp = android.graphics.BitmapFactory.decodeStream(is);
            if (bmp == null) return;
            int side = Math.min(600, Math.max(bmp.getWidth(), bmp.getHeight()));
            android.graphics.Bitmap scaled = android.graphics.Bitmap.createScaledBitmap(bmp, side, side, true);
            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
            scaled.compress(android.graphics.Bitmap.CompressFormat.JPEG, 86, bos);
            pendingTagCoverBytes = bos.toByteArray();
            if (tagCoverStatusTv != null) {
                tagCoverStatusTv.setText("✓  Nueva portada lista (" + AudioTechInfo.formatBytes(pendingTagCoverBytes.length) + ")");
                tagCoverStatusTv.setTextColor(cGreen);
            }
        } catch (Exception e) {
            Toast.makeText(this, "No se pudo leer la imagen", Toast.LENGTH_SHORT).show();
        }
    }

    private void executeMp3TagWrite(final Song song, final Mp3TagEditor.Tags tags) {
        Toast.makeText(this, "Guardando etiquetas en el MP3…", Toast.LENGTH_SHORT).show();
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    Mp3TagEditor.writeTagsToMp3(MainActivity.this, song, tags);
                    prefs.setCustomTitle(song.id, null); // Ahora el nombre real ya está dentro del archivo
                    ArtworkLoader.clearMemoryAndMissing();
                    if (song.path != null && !song.path.isEmpty()) {
                        MediaScannerConnection.scanFile(MainActivity.this, new String[]{song.path}, null, null);
                    }
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            Toast.makeText(MainActivity.this, "Etiquetas y portada guardadas en el MP3 ✓", Toast.LENGTH_LONG).show();
                            loadSongsFromDevice();
                        }
                    });
                } catch (final Exception e) {
                    AppLog.log(MainActivity.this, "MP3Tag", "Error: " + e.getMessage());
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            Toast.makeText(MainActivity.this, "No se pudo escribir el MP3: " + e.getMessage(), Toast.LENGTH_LONG).show();
                        }
                    });
                } finally {
                    pendingTagSong = null;
                    pendingTagData = null;
                    pendingTagCoverBytes = null;
                }
            }
        }).start();
    }

    // ---- v3.3 + v3.7: LRCLIB + incrustar con vista previa y ajuste fino / quitar letra MP3 ----
    private void fetchLyricsFromLrclib(final Song song) {
        if (song == null) return;
        Toast.makeText(this, "Buscando la mejor versión en LRCLIB…", Toast.LENGTH_SHORT).show();
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    final LrclibClient.LrcResponse resp = LrclibClient.fetchForSong(song);
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (resp == null) {
                                Toast.makeText(MainActivity.this,
                                        "No se encontró letra en LRCLIB para «" + song.title + "»",
                                        Toast.LENGTH_LONG).show();
                                return;
                            }
                            final String rawText = resp.bestText();
                            final LyricsParser.Result parsed = LyricsParser.parseLrcText(
                                    rawText, resp.hasSynced() ? "Automática (LRCLIB)" : "Automática (texto LRCLIB)");
                            if (parsed == null || parsed.lines.isEmpty()) {
                                Toast.makeText(MainActivity.this, "LRCLIB devolvió una letra vacía", Toast.LENGTH_SHORT).show();
                                return;
                            }
                            LyricsStore.save(MainActivity.this, song.id, rawText, LyricsStore.ORIGIN_AUTO, resp.matchSummary);
                            manualLyricsCache.put(song.id, parsed);
                            rawLyricsTextCache.put(song.id, rawText);
                            indexLyricsResult(song.id, parsed);
                            showLyricsDialog(song);
                            Toast.makeText(MainActivity.this,
                                    (resp.hasSynced() ? "Elegida: " : "Texto elegido: ")
                                            + (resp.matchSummary.isEmpty() ? song.title : resp.matchSummary),
                                    Toast.LENGTH_LONG).show();
                        }
                    });
                } catch (final Exception e) {
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            Toast.makeText(MainActivity.this,
                                    "Error consultando LRCLIB: " + e.getMessage(), Toast.LENGTH_LONG).show();
                        }
                    });
                }
            }
        }).start();
    }

    private void embedLyricsInMp3(final Song song, final LyricsParser.Result loaded) {
        if (song == null || loaded == null || loaded.lines.isEmpty()) return;
        final int offsetMs = prefs.getLyricsOffsetMs(song.id);
        final String previewText = LyricsParser.toLrcText(loaded, offsetMs);
        final List<LyricsParser.Line> bakedLines = new ArrayList<>();
        for (LyricsParser.Line l : loaded.lines) {
            long t = (loaded.synced && l.timeMs >= 0) ? Math.max(0L, l.timeMs - offsetMs) : l.timeMs;
            bakedLines.add(new LyricsParser.Line(t, l.text, l.words));
        }

        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(18), dp(18), dp(14));
        box.setBackground(roundRect(cSurface, 18, cBorder, Math.max(1, dp(0.75f))));

        TextView t = new TextView(this);
        t.setText("💾 Vista previa antes de incrustar");
        t.setTextSize(17);
        t.setTypeface(null, Typeface.BOLD);
        t.setTextColor(cText);
        box.addView(t);

        String info = "Archivo: " + song.title + ".mp3\n"
                + "Etiquetas: " + (loaded.synced ? "SYLT + USLT (sincronizada)" : "USLT (texto)") + "\n"
                + "✓ Conserva intactos el audio, título, artista, álbum y portada.";
        if (offsetMs != 0 && loaded.synced) {
            info += "\n✓ Se aplicará tu ajuste guardado (" + (offsetMs > 0 ? "+" : "") + offsetMs + " ms) dentro del archivo.";
        }
        TextView infoTv = new TextView(this);
        infoTv.setText(info);
        infoTv.setTextSize(12);
        infoTv.setTextColor(cTextMuted);
        infoTv.setPadding(0, dp(4), 0, dp(10));
        box.addView(infoTv);

        ScrollView sv = new ScrollView(this);
        TextView pv = new TextView(this);
        pv.setText(previewText.length() > 4000 ? previewText.substring(0, 4000) + "\n…" : previewText);
        pv.setTextSize(12);
        pv.setTextColor(cText);
        pv.setPadding(dp(10), dp(8), dp(10), dp(8));
        sv.setBackground(roundRect(cBg, 10, cBorder, Math.max(1, dp(0.6f))));
        sv.addView(pv);
        int maxH = Math.min((int) (getResources().getDisplayMetrics().heightPixels * 0.40f), dp(260));
        box.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, maxH));

        LinearLayout bot = new LinearLayout(this);
        bot.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bLp.topMargin = dp(12);

        TextView cancelBtn = makeSmallPill("Cancelar", cSurfaceAlt, cTextMuted);
        cancelBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); }
        });
        bot.addView(cancelBtn, makePillLp(1f, dp(8)));

        TextView confirmBtn = makeSmallPill("💾 Incrustar ahora", cPrimary, Color.WHITE);
        confirmBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                dlg.dismiss();
                Toast.makeText(MainActivity.this, "Incrustando letra dentro del MP3…", Toast.LENGTH_SHORT).show();
                new Thread(new Runnable() {
                    @Override public void run() {
                        try {
                            Mp3TagEditor.embedLyricsToMp3(MainActivity.this, song, previewText, bakedLines, loaded.synced);
                            runOnUiThread(new Runnable() {
                                @Override public void run() {
                                    if (offsetMs != 0 && loaded.synced) {
                                        prefs.setLyricsOffsetMs(song.id, 0);
                                    }
                                    LyricsStore.clear(MainActivity.this, song.id);
                                    manualLyricsCache.remove(song.id);
                                    rawLyricsTextCache.remove(song.id);
                                    Toast.makeText(MainActivity.this,
                                            "¡Letra incrustada en el MP3! ✓ Ahora viaja con el archivo.", Toast.LENGTH_LONG).show();
                                    showLyricsDialog(song);
                                }
                            });
                        } catch (final Exception e) {
                            AppLog.log(MainActivity.this, "LyricsEmbed", "Error: " + e.getMessage());
                            runOnUiThread(new Runnable() {
                                @Override public void run() {
                                    Toast.makeText(MainActivity.this,
                                            "No se pudo escribir en el MP3: " + e.getMessage()
                                                    + "\n(En Android 12 usa primero «Editar etiquetas» para dar permiso de escritura.)",
                                            Toast.LENGTH_LONG).show();
                                }
                            });
                        }
                    }
                }).start();
            }
        });
        bot.addView(confirmBtn, makePillLp(1.4f, 0));
        box.addView(bot, bLp);
        showRoundedDialog(dlg, box);
    }

    private void removeLyricsFromMp3(final Song song) {
        if (song == null) return;
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    final boolean removed = Mp3TagEditor.removeLyricsFromMp3(MainActivity.this, song);
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            manualLyricsCache.remove(song.id);
                            rawLyricsTextCache.remove(song.id);
                            if (removed) LyricsStore.clear(MainActivity.this, song.id);
                            Toast.makeText(MainActivity.this,
                                    removed ? "Letra quitada del archivo MP3 ✓" : "Este MP3 no tenía letras incrustadas",
                                    Toast.LENGTH_LONG).show();
                            showLyricsDialog(song);
                        }
                    });
                } catch (final Exception e) {
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            Toast.makeText(MainActivity.this,
                                    "No se pudo quitar la letra: " + e.getMessage(), Toast.LENGTH_LONG).show();
                        }
                    });
                }
            }
        }).start();
    }

    private void showMissingCoversWizard() {
        final List<Song> missing = new ArrayList<>();
        for (Song s : allSongs) {
            if (s != null && s.id > 0 && s.path != null
                    && !s.path.startsWith("http://") && !s.path.startsWith("https://")) {
                if (!ArtworkLoader.hasLocalCover(this, s)) {
                    missing.add(s);
                }
            }
        }
        if (missing.isEmpty()) {
            Toast.makeText(this, "¡Todas tus canciones cargadas ya tienen carátula! 🎉", Toast.LENGTH_LONG).show();
            return;
        }
        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(18), dp(20), dp(14));
        box.setBackground(roundRect(cSurface, 18, cBorder, Math.max(1, dp(0.75f))));

        TextView t = new TextView(this);
        t.setText("🖼 Canciones sin carátula (" + missing.size() + ")");
        t.setTextSize(17);
        t.setTypeface(null, Typeface.BOLD);
        t.setTextColor(cText);
        box.addView(t);

        TextView sub = new TextView(this);
        sub.setText("Toca una canción para descargar una vista previa HD (600×600) antes de aplicarla.");
        sub.setTextSize(12);
        sub.setTextColor(cTextMuted);
        sub.setPadding(0, dp(3), 0, dp(10));
        box.addView(sub);

        ScrollView sv = new ScrollView(this);
        LinearLayout inner = new LinearLayout(this);
        inner.setOrientation(LinearLayout.VERTICAL);
        int lim = Math.min(missing.size(), 40);
        for (int i = 0; i < lim; i++) {
            final Song s = missing.get(i);
            inner.addView(makeMenuRow("♫  " + s.title + " · " + s.artist, cText, new View.OnClickListener() {
                @Override public void onClick(View v) {
                    dlg.dismiss();
                    showFindCoverDialog(s, new Runnable() {
                        @Override public void run() { showMissingCoversWizard(); }
                    });
                }
            }));
        }
        if (missing.size() > lim) {
            TextView more = new TextView(this);
            more.setText("… y " + (missing.size() - lim) + " más.");
            more.setTextColor(cTextMuted);
            more.setPadding(dp(6), dp(6), dp(6), dp(6));
            inner.addView(more);
        }
        sv.addView(inner);
        box.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(280)));

        TextView close = new TextView(this);
        close.setText("Cerrar");
        close.setGravity(Gravity.CENTER);
        close.setTextSize(14);
        close.setTextColor(cTextMuted);
        close.setPadding(dp(12), dp(10), dp(12), dp(4));
        close.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); }
        });
        box.addView(close);
        showRoundedDialog(dlg, box);
    }

    private void showFindCoverDialog(final Song song, final Runnable onDone) {
        if (song == null) return;
        Toast.makeText(this, "Buscando carátula HD para «" + song.title + "»…", Toast.LENGTH_SHORT).show();
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    final CoverArtHelper.CoverResult res = CoverArtHelper.searchAndDownload(song);
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (res == null || res.jpegBytes == null) {
                                Toast.makeText(MainActivity.this,
                                        "No se encontró carátula para «" + song.title + "»", Toast.LENGTH_LONG).show();
                                return;
                            }
                            showCoverPreviewDialog(song, res, onDone);
                        }
                    });
                } catch (final Exception e) {
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            Toast.makeText(MainActivity.this,
                                    "Error buscando carátula: " + e.getMessage(), Toast.LENGTH_LONG).show();
                        }
                    });
                }
            }
        }).start();
    }

    private void showCoverPreviewDialog(final Song song, final CoverArtHelper.CoverResult res, final Runnable onDone) {
        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setPadding(dp(20), dp(18), dp(20), dp(14));
        box.setBackground(roundRect(cSurface, 18, cBorder, Math.max(1, dp(0.75f))));

        TextView t = new TextView(this);
        t.setText("🖼 Vista previa de carátula");
        t.setTextSize(17);
        t.setTypeface(null, Typeface.BOLD);
        t.setTextColor(cText);
        box.addView(t);

        ImageView iv = new ImageView(this);
        android.graphics.Bitmap bmp = android.graphics.BitmapFactory.decodeByteArray(
                res.jpegBytes, 0, res.jpegBytes.length);
        iv.setImageBitmap(bmp);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        LinearLayout.LayoutParams ivLp = new LinearLayout.LayoutParams(dp(220), dp(220));
        ivLp.topMargin = dp(12);
        ivLp.bottomMargin = dp(10);
        box.addView(iv, ivLp);

        TextView meta = new TextView(this);
        meta.setText(res.trackName + "\n" + res.artistName + " · " + res.albumName
                + "\n(" + (res.jpegBytes.length / 1024) + " KB · HD)");
        meta.setTextSize(12);
        meta.setTextColor(cTextMuted);
        meta.setGravity(Gravity.CENTER);
        meta.setPadding(0, 0, 0, dp(12));
        box.addView(meta);

        final boolean isMp3 = song.path != null && song.path.toLowerCase(Locale.ROOT).endsWith(".mp3");
        if (isMp3) {
            TextView embedBtn = makeMenuRow("✓  Incrustar en el archivo MP3", Color.WHITE, new View.OnClickListener() {
                @Override public void onClick(View v) {
                    dlg.dismiss();
                    new Thread(new Runnable() {
                        @Override public void run() {
                            ArtworkLoader.saveOverrideCover(MainActivity.this, song, res.jpegBytes);
                            String msg;
                            try {
                                Mp3TagEditor.embedCoverToMp3(MainActivity.this, song, res.jpegBytes);
                                msg = "¡Carátula incrustada en el MP3 y aplicada! ✓";
                            } catch (Exception e) {
                                msg = "Guardada en la app ✓ (no se pudo incrustar en MP3: " + e.getMessage() + ")";
                            }
                            final String fMsg = msg;
                            runOnUiThread(new Runnable() {
                                @Override public void run() {
                                    Toast.makeText(MainActivity.this, fMsg, Toast.LENGTH_LONG).show();
                                    updatePlayerDialogContent();
                                    updateMiniPlayer();
                                    if (activeAdapter != null) activeAdapter.notifyDataSetChanged();
                                    if (onDone != null) onDone.run();
                                }
                            });
                        }
                    }).start();
                }
            });
            embedBtn.setGravity(Gravity.CENTER);
            embedBtn.setBackground(roundRect(cGreen, 12, 0, 0));
            box.addView(embedBtn);
        }

        box.addView(makeMenuRow(isMp3 ? "💾  Solo guardar en la app (sin tocar archivo)" : "✓  Guardar como portada en la app",
                cPrimary, new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        dlg.dismiss();
                        ArtworkLoader.saveOverrideCover(MainActivity.this, song, res.jpegBytes);
                        Toast.makeText(MainActivity.this, "Carátula aplicada al instante ✓", Toast.LENGTH_SHORT).show();
                        updatePlayerDialogContent();
                        updateMiniPlayer();
                        if (activeAdapter != null) activeAdapter.notifyDataSetChanged();
                        if (onDone != null) onDone.run();
                    }
                }));

        TextView cancel = new TextView(this);
        cancel.setText("Descartar");
        cancel.setGravity(Gravity.CENTER);
        cancel.setTextSize(14);
        cancel.setTextColor(cTextMuted);
        cancel.setPadding(dp(12), dp(8), dp(12), dp(4));
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); }
        });
        box.addView(cancel);
        showRoundedDialog(dlg, box);
    }

    // ---- v3.2 (Bloque 2): Gestor de perfiles EQ por canción/género e indexador de letras ----
    private void showSavedEqProfilesDialog() {
        final List<LibraryDb.EqProfileEntry> list = db.listAllEqProfiles();
        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(18), dp(20), dp(14));
        box.setBackground(roundRect(cSurface, 18, cBorder, Math.max(1, dp(0.75f))));

        TextView t = new TextView(this);
        t.setText("🎯 Perfiles EQ guardados (" + list.size() + ")");
        t.setTextSize(17);
        t.setTypeface(null, Typeface.BOLD);
        t.setTextColor(cText);
        box.addView(t);

        if (list.isEmpty()) {
            TextView emp = new TextView(this);
            emp.setText("Aún no guardas perfiles.\nAjusta las 10 bandas a tu gusto y toca «💾 Esta canción» o «🎸 <Género>».");
            emp.setTextSize(13);
            emp.setTextColor(cTextMuted);
            emp.setPadding(0, dp(10), 0, dp(10));
            box.addView(emp);
        } else {
            ScrollView sv = new ScrollView(this);
            LinearLayout inner = new LinearLayout(this);
            inner.setOrientation(LinearLayout.VERTICAL);
            for (final LibraryDb.EqProfileEntry p : list) {
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setBackground(roundRect(cSurfaceAlt, 12, 0, 0));
                row.setPadding(dp(12), dp(10), dp(10), dp(10));
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rlp.topMargin = dp(6);

                TextView label = new TextView(this);
                label.setText((p.isSong ? "🎵 Canción: " : "🎸 Género: ") + p.label
                        + String.format(Locale.US, " (pre %+.1fdB)", p.preampDb));
                label.setTextSize(13);
                label.setTypeface(null, Typeface.BOLD);
                label.setTextColor(cText);
                row.addView(label, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                TextView del = new TextView(this);
                del.setText("🗑");
                del.setTextSize(16);
                del.setPadding(dp(10), dp(4), dp(4), dp(4));
                del.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        if (p.isSong) {
                            try { db.deleteSongEqProfile(Long.parseLong(p.key)); } catch (Exception ignored) {}
                        } else {
                            db.deleteGenreEqProfile(p.key);
                        }
                        dlg.dismiss();
                        showSavedEqProfilesDialog();
                        if (activeTab == TAB_EQ) renderEqualizerTab();
                    }
                });
                row.addView(del);
                inner.addView(row, rlp);
            }
            sv.addView(inner);
            box.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(240)));
        }

        TextView close = new TextView(this);
        close.setText("Cerrar");
        close.setGravity(Gravity.CENTER);
        close.setTextSize(14);
        close.setTypeface(null, Typeface.BOLD);
        close.setTextColor(cTextMuted);
        close.setPadding(dp(12), dp(12), dp(12), dp(4));
        close.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); }
        });
        box.addView(close);
        showRoundedDialog(dlg, box);
    }

    private void showIndexLyricsDialog() {
        final List<Song> snapshot = new ArrayList<>();
        for (Song s : allSongs) {
            if (s != null && s.id > 0 && s.path != null
                    && !s.path.startsWith("http://") && !s.path.startsWith("https://")) {
                snapshot.add(s);
            }
        }
        if (snapshot.isEmpty()) {
            Toast.makeText(this, "No hay canciones locales para indexar", Toast.LENGTH_SHORT).show();
            return;
        }
        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dlg.setCancelable(false);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(18), dp(20), dp(14));
        box.setBackground(roundRect(cSurface, 18, cBorder, Math.max(1, dp(0.75f))));

        TextView t = new TextView(this);
        t.setText("📝 Indexando letras locales");
        t.setTextSize(17);
        t.setTypeface(null, Typeface.BOLD);
        t.setTextColor(cText);
        box.addView(t);

        final TextView statusTv = new TextView(this);
        statusTv.setText("Buscando archivos .lrc y letras incrustadas (ID3v2) para buscar frases en el buscador…");
        statusTv.setTextSize(12);
        statusTv.setTextColor(cTextMuted);
        statusTv.setPadding(0, dp(4), 0, dp(10));
        box.addView(statusTv);

        final android.widget.ProgressBar pb = new android.widget.ProgressBar(
                this, null, android.R.attr.progressBarStyleHorizontal);
        pb.setMax(snapshot.size());
        box.addView(pb, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        final boolean[] cancelled = {false};
        final TextView actionBtn = makeMenuRow("Detener", Color.parseColor("#D93025"), new View.OnClickListener() {
            @Override public void onClick(View v) { cancelled[0] = true; dlg.dismiss(); }
        });
        actionBtn.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams abLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        abLp.topMargin = dp(12);
        actionBtn.setLayoutParams(abLp);
        box.addView(actionBtn);
        showRoundedDialog(dlg, box);

        new Thread(new Runnable() {
            @Override
            public void run() {
                int found = 0;
                for (int i = 0; i < snapshot.size(); i++) {
                    if (cancelled[0]) break;
                    final Song s = snapshot.get(i);
                    LyricsParser.Result r = LyricsParser.loadForSong(s);
                    if (r != null && r.lines != null && !r.lines.isEmpty()) {
                        StringBuilder sb = new StringBuilder();
                        for (LyricsParser.Line l : r.lines) {
                            if (l.text != null && !l.text.trim().isEmpty()) {
                                sb.append(l.text.trim()).append('\n');
                            }
                        }
                        if (sb.length() > 0) {
                            db.saveLyricsIndex(s.id, sb.toString(), r.source);
                            found++;
                        }
                    }
                    final int idx = i + 1;
                    final int fFound = found;
                    if (idx == 1 || idx % 5 == 0 || idx == snapshot.size()) {
                        runOnUiThread(new Runnable() {
                            @Override public void run() {
                                if (!dlg.isShowing()) return;
                                pb.setProgress(idx);
                                statusTv.setText(idx + " / " + snapshot.size() + " · Letras encontradas: " + fFound);
                            }
                        });
                    }
                }
                final int totalIdx = db.countIndexedLyrics();
                final int fFound = found;
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (!dlg.isShowing()) return;
                        dlg.setCancelable(true);
                        statusTv.setText((cancelled[0] ? "Indexado detenido." : "¡Indexado listo! ✓")
                                + "\n• Letras encontradas en esta pasada: " + fFound
                                + "\n• Total en el buscador: " + totalIdx + " canciones"
                                + "\n\nYa puedes escribir cualquier frase en el buscador de Explorar.");
                        actionBtn.setText("Listo");
                        actionBtn.setTextColor(Color.WHITE);
                        actionBtn.setBackground(roundRect(cGreen, 12, 0, 0));
                        actionBtn.setOnClickListener(new View.OnClickListener() {
                            @Override public void onClick(View v) { dlg.dismiss(); }
                        });
                    }
                });
            }
        }).start();
    }

    // ---- v3.1 (Bloque 1): Analizador offline de ReplayGain ----
    private void showReplayGainScanDialog() {
        final List<Song> snapshot = new ArrayList<>();
        for (Song s : allSongs) {
            if (s != null && s.id > 0 && s.path != null
                    && !s.path.startsWith("http://") && !s.path.startsWith("https://")) {
                snapshot.add(s);
            }
        }
        if (snapshot.isEmpty()) {
            Toast.makeText(this, "No hay canciones locales para analizar", Toast.LENGTH_SHORT).show();
            return;
        }

        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dlg.setCancelable(false);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(18), dp(20), dp(14));
        box.setBackground(roundRect(cSurface, 18, cBorder, Math.max(1, dp(0.75f))));

        TextView t = new TextView(this);
        t.setText("📊 Analizando volumen (ReplayGain)");
        t.setTextSize(17);
        t.setTypeface(null, Typeface.BOLD);
        t.setTextColor(cText);
        box.addView(t);

        final TextView statusTv = new TextView(this);
        statusTv.setText("Revisando etiquetas existentes y analizando canciones sin etiqueta…");
        statusTv.setTextSize(12);
        statusTv.setTextColor(cTextMuted);
        statusTv.setPadding(0, dp(4), 0, dp(10));
        box.addView(statusTv);

        final android.widget.ProgressBar pb = new android.widget.ProgressBar(
                this, null, android.R.attr.progressBarStyleHorizontal);
        pb.setMax(snapshot.size());
        pb.setProgress(0);
        box.addView(pb, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        final boolean[] cancelled = {false};
        final TextView actionBtn = makeMenuRow("Detener", Color.parseColor("#D93025"), new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                cancelled[0] = true;
                dlg.dismiss();
            }
        });
        actionBtn.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams abLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        abLp.topMargin = dp(12);
        actionBtn.setLayoutParams(abLp);
        box.addView(actionBtn);

        showRoundedDialog(dlg, box);

        new Thread(new Runnable() {
            @Override
            public void run() {
                final LibraryDb db = LibraryDb.get(MainActivity.this);
                int already = 0;
                int tagged = 0;
                int analyzed = 0;
                int skipped = 0;

                for (int i = 0; i < snapshot.size(); i++) {
                    if (cancelled[0]) break;
                    final int idx = i + 1;
                    final Song s = snapshot.get(i);
                    ReplayGainHelper.GainInfo existing = db.getReplayGain(s.id);
                    if (existing != null) {
                        already++;
                    } else {
                        ReplayGainHelper.GainInfo gi = ReplayGainHelper.readTags(MainActivity.this, s);
                        if (gi != null) {
                            db.saveReplayGain(s.id, gi);
                            tagged++;
                        } else {
                            gi = ReplayGainHelper.analyzeTrackLoudness(MainActivity.this, s);
                            if (gi != null) {
                                db.saveReplayGain(s.id, gi);
                                analyzed++;
                            } else {
                                skipped++;
                            }
                        }
                    }
                    final int fAlready = already, fTagged = tagged, fAnalyzed = analyzed;
                    if (idx == 1 || idx % 2 == 0 || idx == snapshot.size()) {
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                if (!dlg.isShowing()) return;
                                pb.setProgress(idx);
                                statusTv.setText(idx + " / " + snapshot.size() + " · " + s.title
                                        + "\nListas: " + fAlready + " · Etiquetas: " + fTagged + " · Analizadas: " + fAnalyzed);
                            }
                        });
                    }
                }

                final int fAlready = already, fTagged = tagged, fAnalyzed = analyzed, fSkipped = skipped;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (prefs.getReplayGainMode() == Prefs.RG_OFF && (fTagged + fAnalyzed) > 0) {
                            prefs.setReplayGainMode(Prefs.RG_TRACK);
                        }
                        if (musicService != null) musicService.refreshReplayGainAndVolume();
                        if (dlg.isShowing()) {
                            dlg.setCancelable(true);
                            statusTv.setText((cancelled[0] ? "Análisis detenido." : "¡Análisis completo! ✓")
                                    + "\n• Ya guardadas: " + fAlready
                                    + "\n• Con etiqueta ReplayGain: " + fTagged
                                    + "\n• Analizadas por RMS: " + fAnalyzed
                                    + (fSkipped > 0 ? "\n• Omitidas (formato sin decodificador RMS): " + fSkipped : ""));
                            actionBtn.setText("Listo");
                            actionBtn.setTextColor(Color.WHITE);
                            actionBtn.setBackground(roundRect(cGreen, 12, 0, 0));
                            actionBtn.setOnClickListener(new View.OnClickListener() {
                                @Override
                                public void onClick(View v) {
                                    dlg.dismiss();
                                    if (activeTab == TAB_EQ) renderEqualizerTab();
                                }
                            });
                        }
                    }
                });
            }
        }).start();
    }

    // ---- v3.0: Marcadores con nota en cada canción ----
    private void showBookmarksDialog(final Song song) {
        if (song == null || song.id <= 0) return;
        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(18), dp(20), dp(14));
        box.setBackground(roundRect(cSurface, 18, cBorder, Math.max(1, dp(0.75f))));

        TextView t = new TextView(this);
        t.setText("🔖 Marcadores · " + song.title);
        t.setTextSize(16);
        t.setTypeface(null, Typeface.BOLD);
        t.setTextColor(cText);
        t.setMaxLines(2);
        t.setEllipsize(TextUtils.TruncateAt.END);
        box.addView(t);

        final int curPosMs = (musicService != null && musicService.getCurrentSong() != null
                && musicService.getCurrentSong().id == song.id) ? Math.max(0, musicService.getCurrentPosition()) : 0;

        TextView sub = new TextView(this);
        sub.setText("Guarda momentos exactos (solo, coro, parte favorita) con una nota.");
        sub.setTextSize(12);
        sub.setTextColor(cTextMuted);
        sub.setPadding(0, dp(3), 0, dp(10));
        box.addView(sub);

        final EditText noteInput = new EditText(this);
        noteInput.setHint("Nota (ej: Coro favorito, minuto de guitarra…)");
        noteInput.setTextColor(cText);
        noteInput.setHintTextColor(cTextMuted);
        noteInput.setBackground(roundRect(cSurfaceAlt, 12, cBorder, Math.max(1, dp(0.75f))));
        noteInput.setPadding(dp(12), dp(10), dp(12), dp(10));
        noteInput.setSingleLine(true);
        box.addView(noteInput);

        TextView addBtn = makeMenuRow("＋  Guardar marcador en " + formatMs(curPosMs), Color.WHITE, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                int pos = (musicService != null && musicService.getCurrentSong() != null
                        && musicService.getCurrentSong().id == song.id)
                        ? Math.max(0, musicService.getCurrentPosition()) : curPosMs;
                String note = noteInput.getText() != null ? noteInput.getText().toString().trim() : "";
                if (note.isEmpty()) note = "Momento " + formatMs(pos);
                LibraryDb.get(MainActivity.this).addBookmark(song.id, pos, note);
                Toast.makeText(MainActivity.this, "Marcador guardado en " + formatMs(pos) + " ✓", Toast.LENGTH_SHORT).show();
                dlg.dismiss();
                showBookmarksDialog(song);
            }
        });
        addBtn.setGravity(Gravity.CENTER);
        addBtn.setBackground(roundRect(cPrimary, 12, 0, 0));
        LinearLayout.LayoutParams abLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        abLp.topMargin = dp(8);
        abLp.bottomMargin = dp(10);
        addBtn.setLayoutParams(abLp);
        box.addView(addBtn);

        List<LibraryDb.BookmarkItem> list = LibraryDb.get(this).loadBookmarks(song.id);
        if (list.isEmpty()) {
            TextView emp = new TextView(this);
            emp.setText("Todavía no hay marcadores en esta canción.");
            emp.setTextSize(13);
            emp.setTextColor(cTextMuted);
            emp.setPadding(0, dp(8), 0, dp(8));
            box.addView(emp);
        } else {
            ScrollView sv = new ScrollView(this);
            LinearLayout inner = new LinearLayout(this);
            inner.setOrientation(LinearLayout.VERTICAL);
            for (final LibraryDb.BookmarkItem bm : list) {
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setBackground(roundRect(cSurfaceAlt, 12, 0, 0));
                row.setPadding(dp(12), dp(10), dp(10), dp(10));
                LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rLp.bottomMargin = dp(6);

                TextView jumpTv = new TextView(this);
                jumpTv.setText("▶ " + formatMs(bm.posMs) + "  ·  " + bm.note);
                jumpTv.setTextSize(14);
                jumpTv.setTypeface(null, Typeface.BOLD);
                jumpTv.setTextColor(cPrimary);
                jumpTv.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        if (musicService != null) {
                            if (musicService.getCurrentSong() == null || musicService.getCurrentSong().id != song.id) {
                                List<Song> one = new ArrayList<>();
                                one.add(song);
                                musicService.playQueueAt(one, 0, bm.posMs, true);
                            } else {
                                musicService.seekTo(bm.posMs);
                                if (!musicService.isPlaying()) musicService.resume();
                            }
                            Toast.makeText(MainActivity.this, "Saltando a " + formatMs(bm.posMs), Toast.LENGTH_SHORT).show();
                        }
                        dlg.dismiss();
                    }
                });
                row.addView(jumpTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                TextView delTv = new TextView(this);
                delTv.setText("🗑");
                delTv.setTextSize(16);
                delTv.setPadding(dp(10), dp(4), dp(6), dp(4));
                delTv.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        LibraryDb.get(MainActivity.this).deleteBookmark(bm.id);
                        dlg.dismiss();
                        showBookmarksDialog(song);
                    }
                });
                row.addView(delTv);
                inner.addView(row, rLp);
            }
            sv.addView(inner);
            box.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(200)));
        }

        TextView close = new TextView(this);
        close.setText("Cerrar");
        close.setGravity(Gravity.CENTER);
        close.setTextSize(14);
        close.setTypeface(null, Typeface.BOLD);
        close.setTextColor(cTextMuted);
        close.setPadding(dp(12), dp(10), dp(12), dp(4));
        close.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); }
        });
        box.addView(close);
        showRoundedDialog(dlg, box);
    }

    // ---- v3.0: Modo Auto / Caminar (alto contraste y botones gigantes) ----
    private void openCarModeDialog() {
        if (musicService == null || musicService.getCurrentSong() == null) {
            Toast.makeText(this, "Reproduce una canción primero", Toast.LENGTH_SHORT).show();
            return;
        }
        if (carModeDialog != null && carModeDialog.isShowing()) return;

        carModeDialog = new Dialog(this, android.R.style.Theme_DeviceDefault_NoActionBar);
        Window cw = carModeDialog.getWindow();
        if (cw != null) {
            cw.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            cw.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
            int darkBg = Color.parseColor("#0B0E12");
            cw.setStatusBarColor(darkBg);
            cw.setNavigationBarColor(darkBg);
            View d = cw.getDecorView();
            d.setSystemUiVisibility(d.getSystemUiVisibility() & ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
        }

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor("#0B0E12"));
        root.setPadding(dp(18), dp(20), dp(18), dp(24));

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView badge = new TextView(this);
        badge.setText("🚗 MODO AUTO / CAMINAR");
        badge.setTextSize(14);
        badge.setTypeface(null, Typeface.BOLD);
        badge.setTextColor(Color.parseColor("#8AB4F8"));
        top.addView(badge, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView exitBtn = new TextView(this);
        exitBtn.setText("SALIR ✕");
        exitBtn.setTextSize(15);
        exitBtn.setTypeface(null, Typeface.BOLD);
        exitBtn.setTextColor(Color.WHITE);
        exitBtn.setBackground(roundRect(Color.parseColor("#252B33"), 16, 0, 0));
        exitBtn.setPadding(dp(16), dp(10), dp(16), dp(10));
        exitBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { carModeDialog.dismiss(); }
        });
        top.addView(exitBtn);
        root.addView(top);

        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        info.setGravity(Gravity.CENTER);
        carTitle = new TextView(this);
        carTitle.setTextSize(28);
        carTitle.setTypeface(null, Typeface.BOLD);
        carTitle.setTextColor(Color.WHITE);
        carTitle.setGravity(Gravity.CENTER);
        carTitle.setMaxLines(2);
        carTitle.setEllipsize(TextUtils.TruncateAt.END);
        info.addView(carTitle);

        carArtist = new TextView(this);
        carArtist.setTextSize(18);
        carArtist.setTextColor(Color.parseColor("#B0BAC5"));
        carArtist.setGravity(Gravity.CENTER);
        carArtist.setPadding(0, dp(8), 0, dp(12));
        carArtist.setSingleLine(true);
        carArtist.setEllipsize(TextUtils.TruncateAt.END);
        info.addView(carArtist);

        carTime = new TextView(this);
        carTime.setTextSize(22);
        carTime.setTypeface(null, Typeface.BOLD);
        carTime.setTextColor(Color.parseColor("#81C995"));
        carTime.setGravity(Gravity.CENTER);
        info.addView(carTime);

        root.addView(info, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Fila 1 de botones gigantes: Anterior | Siguiente
        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        TextView prevBtn = makeGiantCarBtn("⏮\nAnterior", Color.parseColor("#1E242C"), Color.WHITE);
        prevBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (musicService != null) musicService.playPrevious();
            }
        });
        LinearLayout.LayoutParams g1 = new LinearLayout.LayoutParams(0, dp(120), 1f);
        g1.rightMargin = dp(8);
        row1.addView(prevBtn, g1);

        TextView nextBtn = makeGiantCarBtn("⏭\nSiguiente", Color.parseColor("#1E242C"), Color.WHITE);
        nextBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (musicService != null) musicService.playNext(false);
            }
        });
        LinearLayout.LayoutParams g2 = new LinearLayout.LayoutParams(0, dp(120), 1f);
        g2.leftMargin = dp(8);
        row1.addView(nextBtn, g2);
        root.addView(row1);

        // Fila 2 de botones gigantes: Play/Pausa | Marcar
        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams r2Lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        r2Lp.topMargin = dp(14);

        carPlayBtn = makeGiantCarBtn("⏸\nPausa", Color.parseColor("#1A73E8"), Color.WHITE);
        carPlayBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (musicService != null) musicService.togglePlayPause();
                updatePlayerProgress();
            }
        });
        LinearLayout.LayoutParams g3 = new LinearLayout.LayoutParams(0, dp(140), 1.4f);
        g3.rightMargin = dp(8);
        row2.addView(carPlayBtn, g3);

        carMarkBtn = makeGiantCarBtn("✓\nMarcar", Color.parseColor("#1E242C"), Color.parseColor("#81C995"));
        carMarkBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (musicService != null && musicService.getCurrentSong() != null) {
                    toggleMark(musicService.getCurrentSong().id);
                    updatePlayerProgress();
                }
            }
        });
        LinearLayout.LayoutParams g4 = new LinearLayout.LayoutParams(0, dp(140), 1f);
        g4.leftMargin = dp(8);
        row2.addView(carMarkBtn, g4);
        root.addView(row2, r2Lp);

        carModeDialog.setContentView(root);
        carModeDialog.show();
        updatePlayerProgress();
    }

    private TextView makeGiantCarBtn(String text, int bg, int fg) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(22);
        tv.setTypeface(null, Typeface.BOLD);
        tv.setTextColor(fg);
        tv.setGravity(Gravity.CENTER);
        tv.setBackground(roundRect(bg, 26, Color.parseColor("#303842"), Math.max(1, dp(1))));
        return tv;
    }

    private void updateCarModeContent(Song cur, String posText, String durText) {
        if (carModeDialog == null || !carModeDialog.isShowing() || cur == null || musicService == null) return;
        if (carTitle != null) carTitle.setText(cur.title);
        if (carArtist != null) carArtist.setText(cur.artist + " · " + cur.album);
        if (carTime != null) carTime.setText(posText + "  /  " + durText);
        if (carPlayBtn != null) {
            boolean p = musicService.isPlaying();
            carPlayBtn.setText(p ? "⏸\nPausa" : "▶\nSonar");
        }
        if (carMarkBtn != null) {
            boolean mk = isMarked(cur.id);
            carMarkBtn.setText(mk ? "✓\nMarcada" : "○\nMarcar");
            carMarkBtn.setBackground(roundRect(mk ? Color.parseColor("#1D3D2B") : Color.parseColor("#1E242C"),
                    26, mk ? Color.parseColor("#81C995") : Color.parseColor("#303842"), Math.max(1, dp(1))));
        }
    }

    // ---- v4.6: Bloc de Notas de Letras (global, autoguardado, vincular y sincronizar con cualquier canción) ----
    private interface SongPickCallback {
        void onPicked(Song song);
    }

    private void showLyricsNotepadDialog() {
        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(16), dp(18), dp(14));
        box.setBackground(roundRect(cSurface, 18, cBorder, Math.max(1, dp(0.75f))));

        final List<LibraryDb.LyricNote> allNotes = db != null ? db.loadAllLyricNotes() : new ArrayList<LibraryDb.LyricNote>();

        LinearLayout hdr = new LinearLayout(this);
        hdr.setOrientation(LinearLayout.HORIZONTAL);
        hdr.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(this);
        title.setText("📓 Bloc de Letras (" + allNotes.size() + ")");
        title.setTextSize(18);
        title.setTypeface(null, Typeface.BOLD);
        title.setTextColor(cText);
        hdr.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView newBtn = new TextView(this);
        newBtn.setText("＋ Nueva nota");
        newBtn.setTextSize(12);
        newBtn.setTypeface(null, Typeface.BOLD);
        newBtn.setTextColor(Color.WHITE);
        newBtn.setPadding(dp(12), dp(7), dp(12), dp(7));
        newBtn.setBackground(roundRect(cPrimary, 14, 0, 0));
        newBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                dlg.dismiss();
                showLyricNoteEditorDialog(null);
            }
        });
        hdr.addView(newBtn);
        box.addView(hdr);

        TextView sub = new TextView(this);
        sub.setText("Guarda tus letras aquí con autoguardado, vincúlalas a cualquier canción y sincronízalas tocando línea por línea.");
        sub.setTextSize(12);
        sub.setTextColor(cTextMuted);
        sub.setPadding(0, dp(4), 0, dp(10));
        box.addView(sub);

        final EditText filterInput = new EditText(this);
        if (allNotes.size() >= 3) {
            filterInput.setHint("🔍 Filtrar notas…");
            filterInput.setSingleLine(true);
            filterInput.setTextSize(13);
            filterInput.setTextColor(cText);
            filterInput.setHintTextColor(cTextMuted);
            filterInput.setPadding(dp(12), dp(8), dp(12), dp(8));
            filterInput.setBackground(roundRect(cSurfaceAlt, 12, cBorder, dp(1)));
            LinearLayout.LayoutParams fiLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            fiLp.bottomMargin = dp(8);
            box.addView(filterInput, fiLp);
        }

        ScrollView sv = new ScrollView(this);
        final LinearLayout listCol = new LinearLayout(this);
        listCol.setOrientation(LinearLayout.VERTICAL);

        final Runnable[] renderNotes = new Runnable[1];
        renderNotes[0] = new Runnable() {
            @Override public void run() {
                listCol.removeAllViews();
                String q = (filterInput.getText() != null ? filterInput.getText().toString() : "").trim().toLowerCase(Locale.ROOT);
                int shown = 0;
                for (final LibraryDb.LyricNote n : allNotes) {
                    if (!q.isEmpty()) {
                        String hay = (n.title + " " + n.artist + " " + n.body).toLowerCase(Locale.ROOT);
                        if (!hay.contains(q)) continue;
                    }
                    shown++;
                    LinearLayout row = new LinearLayout(MainActivity.this);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setPadding(dp(12), dp(10), dp(8), dp(10));
                    row.setBackground(roundRect(cSurfaceAlt, 13, n.isSynced() ? cGreen : cBorder, Math.max(1, dp(0.75f))));
                    LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    rlp.bottomMargin = dp(8);

                    LinearLayout info = new LinearLayout(MainActivity.this);
                    info.setOrientation(LinearLayout.VERTICAL);
                    TextView nt = new TextView(MainActivity.this);
                    nt.setText(n.title + (n.artist.isEmpty() ? "" : " · " + n.artist));
                    nt.setTextSize(14);
                    nt.setTypeface(null, Typeface.BOLD);
                    nt.setTextColor(cText);
                    nt.setSingleLine(true);
                    nt.setEllipsize(TextUtils.TruncateAt.END);
                    info.addView(nt);

                    TextView prev = new TextView(MainActivity.this);
                    prev.setText(LyricsNoteHelper.extractPreviewLine(n.body));
                    prev.setTextSize(12);
                    prev.setTextColor(cTextMuted);
                    prev.setSingleLine(true);
                    prev.setEllipsize(TextUtils.TruncateAt.END);
                    prev.setPadding(0, dp(2), 0, dp(2));
                    info.addView(prev);

                    StringBuilder metaSb = new StringBuilder();
                    metaSb.append(n.getLineCount()).append(" líneas");
                    if (n.isSynced()) metaSb.append(" · ✓ Sincronizada");
                    if (n.isLinked()) {
                        Song ls = songById.get(n.songId);
                        metaSb.append(" · 🔗 ").append(ls != null ? ls.title : "Vinculada");
                    }
                    TextView mt = new TextView(MainActivity.this);
                    mt.setText(metaSb.toString());
                    mt.setTextSize(11);
                    mt.setTextColor(n.isSynced() ? cGreen : cPrimary);
                    mt.setSingleLine(true);
                    mt.setEllipsize(TextUtils.TruncateAt.END);
                    info.addView(mt);

                    row.addView(info, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                    TextView more = makeIconTapButton("⋮", 19, cTextMuted);
                    more.setOnClickListener(new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            new AlertDialog.Builder(MainActivity.this)
                                    .setTitle(n.title)
                                    .setItems(new String[]{
                                            "✎ Editar en el Bloc",
                                            "⏱ Sincronizar con una canción",
                                            "🔗 Vincular / cambiar canción",
                                            "📤 Compartir letra / .lrc",
                                            "🗑 Eliminar nota"
                                    }, new android.content.DialogInterface.OnClickListener() {
                                        @Override public void onClick(android.content.DialogInterface d, int which) {
                                            if (which == 0) {
                                                dlg.dismiss();
                                                showLyricNoteEditorDialog(n);
                                            } else if (which == 1) {
                                                dlg.dismiss();
                                                Song ls = n.isLinked() ? songById.get(n.songId) : null;
                                                launchSyncFromNote(n.id, n.title, n.artist, n.body, ls);
                                            } else if (which == 2) {
                                                showPickSongForNoteDialog(new SongPickCallback() {
                                                    @Override public void onPicked(Song chosen) {
                                                        if (db != null) db.saveLyricNote(n.id, n.title, n.artist, n.body, chosen.id);
                                                        dlg.dismiss();
                                                        showLyricsNotepadDialog();
                                                        Toast.makeText(MainActivity.this, "Vinculada a «" + chosen.title + "» ✓", Toast.LENGTH_SHORT).show();
                                                    }
                                                });
                                            } else if (which == 3) {
                                                Intent si = new Intent(Intent.ACTION_SEND);
                                                si.setType("text/plain");
                                                si.putExtra(Intent.EXTRA_SUBJECT, n.title);
                                                si.putExtra(Intent.EXTRA_TEXT, n.title + (n.artist.isEmpty() ? "" : " — " + n.artist) + "\n\n" + n.body);
                                                startActivity(Intent.createChooser(si, "Compartir letra"));
                                            } else if (which == 4) {
                                                if (db != null) db.deleteLyricNote(n.id);
                                                dlg.dismiss();
                                                showLyricsNotepadDialog();
                                                Toast.makeText(MainActivity.this, "Nota eliminada", Toast.LENGTH_SHORT).show();
                                            }
                                        }
                                    })
                                    .show();
                        }
                    });
                    row.addView(more);
                    row.setOnClickListener(new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            dlg.dismiss();
                            showLyricNoteEditorDialog(n);
                        }
                    });
                    listCol.addView(row, rlp);
                }
                if (shown == 0) {
                    TextView emp = new TextView(MainActivity.this);
                    emp.setText(allNotes.isEmpty()
                            ? "Aún no tienes notas guardadas.\nToca «＋ Nueva nota» para escribir o pegar la letra de cualquier canción."
                            : "No hay notas que coincidan con tu filtro.");
                    emp.setTextSize(13);
                    emp.setTextColor(cTextMuted);
                    emp.setGravity(Gravity.CENTER);
                    emp.setPadding(dp(12), dp(32), dp(12), dp(32));
                    listCol.addView(emp);
                }
            }
        };
        if (allNotes.size() >= 3) {
            filterInput.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
                @Override public void afterTextChanged(Editable s) {}
                @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                    renderNotes[0].run();
                }
            });
        }
        renderNotes[0].run();
        sv.addView(listCol);
        int maxH = Math.min((int) (getResources().getDisplayMetrics().heightPixels * 0.56f), dp(380));
        box.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, maxH));

        showRoundedDialog(dlg, box);
    }

    private void showLyricNoteEditorDialog(LibraryDb.LyricNote existing) {
        final long[] noteIdRef = new long[]{existing != null ? existing.id : -1L};
        final long[] linkedSongIdRef = new long[]{existing != null ? existing.songId : -1L};
        final String[] rawBodyRef = new String[]{existing != null ? existing.body : ""};
        final boolean initialSynced = LyricsNoteHelper.hasLrcTimestamps(rawBodyRef[0]);
        final boolean[] cleanModeRef = new boolean[]{initialSynced && !prefs.isShowLyricsTimestamps()};
        final Runnable[] autoSaveRef = new Runnable[1];

        final Dialog dlg = new Dialog(this, android.R.style.Theme_DeviceDefault_NoActionBar);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(cBg);
        root.setPadding(dp(16), dp(14), dp(16), dp(12));

        // Barra superior: volver | título del editor | compartir | eliminar
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(0, 0, 0, dp(8));

        TextView backBtn = makeIconTapButton("←", 22, cText);
        top.addView(backBtn);

        TextView topTitle = new TextView(this);
        topTitle.setText("📓 Nota de letra");
        topTitle.setTextSize(17);
        topTitle.setTypeface(null, Typeface.BOLD);
        topTitle.setTextColor(cText);
        topTitle.setPadding(dp(6), 0, 0, 0);
        top.addView(topTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final TextView statusTv = new TextView(this);
        statusTv.setText(existing != null ? "Guardado ✓" : "Borrador nuevo");
        statusTv.setTextSize(11);
        statusTv.setTextColor(cGreen);
        statusTv.setPadding(0, 0, dp(8), 0);
        top.addView(statusTv);

        TextView shareBtn = makeIconTapButton("📤", 17, cGreen);
        top.addView(shareBtn);

        TextView delBtn = makeIconTapButton("🗑", 17, Color.parseColor("#D93025"));
        top.addView(delBtn);
        root.addView(top);

        // Campos Título y Artista
        final EditText titleEt = new EditText(this);
        titleEt.setHint("Título de la canción o nota");
        titleEt.setText(existing != null ? existing.title : "");
        titleEt.setSingleLine(true);
        titleEt.setTextSize(15);
        titleEt.setTypeface(null, Typeface.BOLD);
        titleEt.setTextColor(cText);
        titleEt.setHintTextColor(cTextMuted);
        titleEt.setPadding(dp(12), dp(9), dp(12), dp(9));
        titleEt.setBackground(roundRect(cSurface, 12, cBorder, dp(1)));
        root.addView(titleEt, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        final EditText artistEt = new EditText(this);
        artistEt.setHint("Artista (opcional)");
        artistEt.setText(existing != null ? existing.artist : "");
        artistEt.setSingleLine(true);
        artistEt.setTextSize(13);
        artistEt.setTextColor(cText);
        artistEt.setHintTextColor(cTextMuted);
        artistEt.setPadding(dp(12), dp(8), dp(12), dp(8));
        artistEt.setBackground(roundRect(cSurface, 12, cBorder, dp(1)));
        LinearLayout.LayoutParams artLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        artLp.topMargin = dp(7);
        root.addView(artistEt, artLp);

        // Indicador de canción vinculada
        final TextView linkBadge = new TextView(this);
        linkBadge.setTextSize(12);
        linkBadge.setTypeface(null, Typeface.BOLD);
        linkBadge.setPadding(dp(10), dp(7), dp(10), dp(7));
        LinearLayout.LayoutParams lbLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lbLp.topMargin = dp(7);
        root.addView(linkBadge, lbLp);

        final Runnable updateLinkBadge = new Runnable() {
            @Override public void run() {
                Song ls = linkedSongIdRef[0] > 0 ? songById.get(linkedSongIdRef[0]) : null;
                if (ls != null) {
                    linkBadge.setText("🔗 Vinculada a: " + ls.title + " (" + ls.getFormattedDuration() + ")");
                    linkBadge.setTextColor(cGreen);
                    linkBadge.setBackground(roundRect(cGreenSoft, 10, cGreen, Math.max(1, dp(0.6f))));
                } else {
                    linkBadge.setText("🔗 Sin canción vinculada — toca «Vincular» para elegir una");
                    linkBadge.setTextColor(cTextMuted);
                    linkBadge.setBackground(roundRect(cSurfaceAlt, 10, cBorder, Math.max(1, dp(0.5f))));
                }
            }
        };
        updateLinkBadge.run();

        // v4.7: Fila discreta para ocultar/mostrar tiempos en notas ya sincronizadas
        final LinearLayout tsBar = new LinearLayout(this);
        tsBar.setOrientation(LinearLayout.HORIZONTAL);
        tsBar.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams tsBarLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tsBarLp.topMargin = dp(6);
        final TextView tsInfoTv = new TextView(this);
        tsInfoTv.setTextSize(11);
        tsInfoTv.setTextColor(cTextMuted);
        tsBar.addView(tsInfoTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        final TextView tsToggleBtn = makeSmallPill("⏱ Tiempos: OFF", cSurfaceAlt, cTextMuted);
        tsBar.addView(tsToggleBtn);
        tsBar.setVisibility(initialSynced ? View.VISIBLE : View.GONE);
        root.addView(tsBar, tsBarLp);

        // Vista limpia sin tiempos (con colores de dueto) para notas ya sincronizadas
        final ScrollView cleanScroll = new ScrollView(this);
        final LinearLayout cleanCol = new LinearLayout(this);
        cleanCol.setOrientation(LinearLayout.VERTICAL);
        cleanCol.setPadding(dp(14), dp(12), dp(14), dp(12));
        cleanScroll.setBackground(roundRect(cSurface, 14, cBorder, dp(1)));
        cleanScroll.addView(cleanCol);
        LinearLayout.LayoutParams csLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        csLp.topMargin = dp(8);
        csLp.bottomMargin = dp(8);
        root.addView(cleanScroll, csLp);

        // Área grande tipo bloc de notas (editable)
        final EditText bodyEt = new EditText(this);
        bodyEt.setHint("Escribe o pega aquí la letra de la canción…\nCada salto de línea será un verso listo para sincronizar.");
        bodyEt.setText(rawBodyRef[0]);
        bodyEt.setGravity(Gravity.TOP | Gravity.START);
        bodyEt.setTextSize(14);
        bodyEt.setTextColor(cText);
        bodyEt.setHintTextColor(cTextMuted);
        bodyEt.setLineSpacing(dp(4), 1f);
        bodyEt.setPadding(dp(14), dp(12), dp(14), dp(12));
        bodyEt.setBackground(roundRect(cSurface, 14, cBorder, dp(1)));
        LinearLayout.LayoutParams bdLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        bdLp.topMargin = dp(8);
        bdLp.bottomMargin = dp(8);
        root.addView(bodyEt, bdLp);

        final boolean[] suppressWatch = new boolean[]{false};
        final Runnable renderCleanPreview = new Runnable() {
            @Override public void run() {
                cleanCol.removeAllViews();
                String raw = rawBodyRef[0] == null ? "" : rawBodyRef[0];
                String[] lines = raw.replace("\r\n", "\n").replace('\r', '\n').split("\n");
                for (String ln : lines) {
                    String noTs = ln.replaceAll("\\[\\d{1,3}:\\d{2}(?:[.,:]\\d{1,3})?\\]", "").trim();
                    int v = LyricsVoiceHelper.parseVoice(noTs);
                    String clean = LyricsVoiceHelper.stripVoiceTag(noTs);
                    TextView row = new TextView(MainActivity.this);
                    if (clean.isEmpty()) {
                        row.setText(" ");
                        row.setTextSize(8);
                    } else {
                        String dot = v == LyricsVoiceHelper.VOICE_MALE ? "● "
                                : v == LyricsVoiceHelper.VOICE_FEMALE ? "● "
                                : v == LyricsVoiceHelper.VOICE_BOTH ? "● " : "";
                        int col = v == LyricsVoiceHelper.VOICE_MALE ? prefs.getDuetMaleColor()
                                : v == LyricsVoiceHelper.VOICE_FEMALE ? prefs.getDuetFemaleColor()
                                : v == LyricsVoiceHelper.VOICE_BOTH ? prefs.getDuetBothColor()
                                : cText;
                        row.setText(dot + clean);
                        row.setTextSize(15);
                        row.setTextColor(col);
                        row.setPadding(dp(2), dp(4), dp(2), dp(4));
                    }
                    cleanCol.addView(row);
                }
            }
        };

        final Runnable applyModeUi = new Runnable() {
            @Override public void run() {
                boolean syncedNow = LyricsNoteHelper.hasLrcTimestamps(rawBodyRef[0]);
                tsBar.setVisibility(syncedNow ? View.VISIBLE : View.GONE);
                if (cleanModeRef[0] && syncedNow) {
                    hideKeyboard(bodyEt);
                    renderCleanPreview.run();
                    cleanScroll.setVisibility(View.VISIBLE);
                    bodyEt.setVisibility(View.GONE);
                    tsInfoTv.setText("Vista limpia sin tiempos · tus tiempos y duetos siguen guardados");
                    tsToggleBtn.setText("⏱ Tiempos: OFF");
                    tsToggleBtn.setBackground(roundRect(cSurfaceAlt, 12, 0, 0));
                    tsToggleBtn.setTextColor(cTextMuted);
                } else {
                    cleanScroll.setVisibility(View.GONE);
                    bodyEt.setVisibility(View.VISIBLE);
                    suppressWatch[0] = true;
                    bodyEt.setText(rawBodyRef[0]);
                    suppressWatch[0] = false;
                    tsInfoTv.setText("Modo edición con tiempos (.lrc)");
                    tsToggleBtn.setText("⏱ Tiempos: ON");
                    tsToggleBtn.setBackground(roundRect(cGreenSoft, 12, 0, 0));
                    tsToggleBtn.setTextColor(cGreen);
                }
            }
        };

        tsToggleBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (!cleanModeRef[0] && bodyEt.getText() != null) {
                    rawBodyRef[0] = bodyEt.getText().toString();
                }
                cleanModeRef[0] = !cleanModeRef[0];
                prefs.setShowLyricsTimestamps(!cleanModeRef[0]);
                applyModeUi.run();
            }
        });

        // Guardado inmediato y autoguardado con debounce de 700 ms
        final Runnable saveNow = new Runnable() {
            @Override public void run() {
                if (db == null) return;
                String tVal = titleEt.getText() != null ? titleEt.getText().toString().trim() : "";
                String aVal = artistEt.getText() != null ? artistEt.getText().toString().trim() : "";
                if (!cleanModeRef[0] && bodyEt.getText() != null) {
                    rawBodyRef[0] = bodyEt.getText().toString();
                }
                String bVal = rawBodyRef[0] == null ? "" : rawBodyRef[0];
                if (tVal.isEmpty() && bVal.trim().isEmpty() && noteIdRef[0] <= 0) return;
                if (tVal.isEmpty()) tVal = LyricsNoteHelper.extractPreviewLine(bVal);
                noteIdRef[0] = db.saveLyricNote(noteIdRef[0], tVal, aVal, bVal, linkedSongIdRef[0]);
                int lines = LyricsNoteHelper.countNonEmptyLines(bVal);
                boolean synced = LyricsNoteHelper.hasLrcTimestamps(bVal);
                statusTv.setText("Guardado ✓ · " + lines + (synced ? " lín. (sinc.)" : " lín."));
            }
        };

        TextWatcher autoSaver = new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void afterTextChanged(Editable s) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (suppressWatch[0]) return;
                if (!cleanModeRef[0] && bodyEt.getText() != null) {
                    rawBodyRef[0] = bodyEt.getText().toString();
                }
                statusTv.setText("Guardando…");
                if (autoSaveRef[0] != null) uiHandler.removeCallbacks(autoSaveRef[0]);
                autoSaveRef[0] = saveNow;
                uiHandler.postDelayed(saveNow, 700);
            }
        };
        titleEt.addTextChangedListener(autoSaver);
        artistEt.addTextChangedListener(autoSaver);
        bodyEt.addTextChangedListener(autoSaver);

        applyModeUi.run();

        // Barra inferior de acciones rápidas
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER_VERTICAL);

        TextView linkBtn = makeSmallPill("🔗 Vincular", cPrimarySoft, cPrimary);
        linkBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                hideKeyboard(bodyEt);
                showPickSongForNoteDialog(new SongPickCallback() {
                    @Override public void onPicked(Song chosen) {
                        linkedSongIdRef[0] = chosen.id;
                        if (titleEt.getText().toString().trim().isEmpty()) titleEt.setText(chosen.title);
                        if (artistEt.getText().toString().trim().isEmpty() && !chosen.artist.isEmpty()) artistEt.setText(chosen.artist);
                        updateLinkBadge.run();
                        saveNow.run();
                        Toast.makeText(MainActivity.this, "Vinculada a «" + chosen.title + "» ✓", Toast.LENGTH_SHORT).show();
                    }
                });
            }
        });
        actions.addView(linkBtn, makePillLp(1f, dp(6)));

        TextView playBtn = makeSmallPill("▶ Oír", cSurfaceAlt, cText);
        playBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Song ls = linkedSongIdRef[0] > 0 ? songById.get(linkedSongIdRef[0]) : null;
                if (ls == null) {
                    Toast.makeText(MainActivity.this, "Primero vincula una canción", Toast.LENGTH_SHORT).show();
                    return;
                }
                if (musicService != null) {
                    List<Song> one = new ArrayList<>();
                    one.add(ls);
                    musicService.playQueue(one, 0);
                    Toast.makeText(MainActivity.this, "▶ Reproduciendo: " + ls.title, Toast.LENGTH_SHORT).show();
                }
            }
        });
        actions.addView(playBtn, makePillLp(0.75f, dp(6)));

        TextView syncBtn = makeSmallPill("⏱ Sincronizar", cGreen, Color.WHITE);
        syncBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                hideKeyboard(bodyEt);
                if (autoSaveRef[0] != null) uiHandler.removeCallbacks(autoSaveRef[0]);
                saveNow.run();
                String tVal = titleEt.getText().toString().trim();
                String aVal = artistEt.getText().toString().trim();
                String bVal = rawBodyRef[0] == null ? "" : rawBodyRef[0];
                Song ls = linkedSongIdRef[0] > 0 ? songById.get(linkedSongIdRef[0]) : null;
                dlg.dismiss();
                launchSyncFromNote(noteIdRef[0], tVal, aVal, bVal, ls);
            }
        });
        actions.addView(syncBtn, makePillLp(1.2f, dp(6)));

        TextView saveBtn = makeSmallPill("💾 Guardar", cPrimary, Color.WHITE);
        saveBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (autoSaveRef[0] != null) uiHandler.removeCallbacks(autoSaveRef[0]);
                saveNow.run();
                hideKeyboard(bodyEt);
                dlg.dismiss();
                showLyricsNotepadDialog();
            }
        });
        actions.addView(saveBtn, makePillLp(0.95f, 0));
        root.addView(actions);

        backBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (autoSaveRef[0] != null) uiHandler.removeCallbacks(autoSaveRef[0]);
                saveNow.run();
                hideKeyboard(bodyEt);
                dlg.dismiss();
                showLyricsNotepadDialog();
            }
        });
        shareBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                saveNow.run();
                String shareBody = cleanModeRef[0]
                        ? LyricsNoteHelper.stripTimestampsOnly(rawBodyRef[0])
                        : (rawBodyRef[0] == null ? "" : rawBodyRef[0]);
                Intent si = new Intent(Intent.ACTION_SEND);
                si.setType("text/plain");
                si.putExtra(Intent.EXTRA_SUBJECT, titleEt.getText().toString().trim());
                si.putExtra(Intent.EXTRA_TEXT, shareBody);
                startActivity(Intent.createChooser(si, "Compartir nota de letra"));
            }
        });
        delBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (autoSaveRef[0] != null) uiHandler.removeCallbacks(autoSaveRef[0]);
                if (noteIdRef[0] > 0 && db != null) db.deleteLyricNote(noteIdRef[0]);
                hideKeyboard(bodyEt);
                dlg.dismiss();
                showLyricsNotepadDialog();
                Toast.makeText(MainActivity.this, "Nota eliminada", Toast.LENGTH_SHORT).show();
            }
        });

        dlg.setOnDismissListener(new android.content.DialogInterface.OnDismissListener() {
            @Override public void onDismiss(android.content.DialogInterface d) {
                if (autoSaveRef[0] != null) uiHandler.removeCallbacks(autoSaveRef[0]);
            }
        });
        dlg.setContentView(root);
        dlg.show();
    }

    private void showPickSongForNoteDialog(final SongPickCallback cb) {
        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(16), dp(18), dp(14));
        box.setBackground(roundRect(cSurface, 18, cBorder, Math.max(1, dp(0.75f))));

        TextView head = new TextView(this);
        head.setText("🔗 Elegir canción");
        head.setTextSize(17);
        head.setTypeface(null, Typeface.BOLD);
        head.setTextColor(cText);
        head.setPadding(0, 0, 0, dp(8));
        box.addView(head);

        final EditText qEt = new EditText(this);
        qEt.setHint("🔍 Buscar canción o artista…");
        qEt.setSingleLine(true);
        qEt.setTextSize(13);
        qEt.setTextColor(cText);
        qEt.setHintTextColor(cTextMuted);
        qEt.setPadding(dp(12), dp(8), dp(12), dp(8));
        qEt.setBackground(roundRect(cSurfaceAlt, 12, cBorder, dp(1)));
        box.addView(qEt, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        ScrollView sv = new ScrollView(this);
        final LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);

        final Runnable populate = new Runnable() {
            @Override public void run() {
                list.removeAllViews();
                String raw = qEt.getText() != null ? qEt.getText().toString().trim() : "";
                String qn = SearchHelper.normalize(raw);
                String[] qt = qn.isEmpty() ? new String[0] : qn.split(" ");
                int shown = 0;
                for (final Song s : allSongs) {
                    if (s.id <= 0) continue;
                    if (!qn.isEmpty() && SearchHelper.scoreSongPreNorm(s, qn, qt) <= 0) continue;
                    list.addView(makeMenuRow("🎵  " + s.title + " · " + s.getFormattedDuration(), cText, new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            hideKeyboard(qEt);
                            dlg.dismiss();
                            if (cb != null) cb.onPicked(s);
                        }
                    }));
                    if (++shown >= 40) break;
                }
                if (shown == 0) {
                    TextView emp = new TextView(MainActivity.this);
                    emp.setText("No se encontraron canciones.");
                    emp.setTextColor(cTextMuted);
                    emp.setPadding(dp(8), dp(20), dp(8), dp(20));
                    list.addView(emp);
                }
            }
        };
        qEt.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void afterTextChanged(Editable s) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                populate.run();
            }
        });
        populate.run();
        sv.addView(list);
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(300));
        sLp.topMargin = dp(8);
        box.addView(sv, sLp);
        showRoundedDialog(dlg, box);
    }

    private void launchSyncFromNote(final long noteId, final String title, final String artist,
                                    final String body, final Song alreadyLinked) {
        final List<String> cleanLines = LyricsNoteHelper.extractCleanLinesForSync(body);
        if (cleanLines.isEmpty()) {
            Toast.makeText(this, "Escribe al menos un verso en la nota antes de sincronizar", Toast.LENGTH_LONG).show();
            return;
        }
        if (alreadyLinked != null) {
            activeSyncNoteId = noteId;
            openTapSyncDialog(alreadyLinked, cleanLines);
            return;
        }
        showPickSongForNoteDialog(new SongPickCallback() {
            @Override public void onPicked(Song chosen) {
                long finalId = noteId;
                if (db != null) {
                    finalId = db.saveLyricNote(noteId,
                            title.isEmpty() ? chosen.title : title,
                            artist.isEmpty() ? chosen.artist : artist,
                            body, chosen.id);
                }
                activeSyncNoteId = finalId;
                openTapSyncDialog(chosen, cleanLines);
            }
        });
    }

    // ---- v4.3 / v4.4: Enlaces híbridos a YouTube y YouTube Music ----
    private void updatePlayerYtButton(Song song) {
        if (song == null) return;
        LibraryDb.YtLinkInfo info = (db != null && song.id > 0) ? db.getYouTubeLink(song.id) : null;
        boolean hasLink = (info != null && info.hasDirectLink());
        boolean notFound = (info != null && info.notFound);
        if (dlgYtBtn != null) {
            if (hasLink) {
                dlgYtBtn.setText("YT ✓");
                dlgYtBtn.setTextColor(Color.WHITE);
                dlgYtBtn.setBackground(roundRect(Color.parseColor("#CC0000"), 14, 0, 0));
            } else if (notFound) {
                dlgYtBtn.setText("YT —");
                dlgYtBtn.setTextColor(cTextMuted);
                dlgYtBtn.setBackground(roundRect(cSurfaceAlt, 14, cBorder, Math.max(1, dp(0.5f))));
            } else {
                dlgYtBtn.setText("YT");
                dlgYtBtn.setTextColor(cTextMuted);
                dlgYtBtn.setBackground(roundRect(cPrimarySoft, 14, 0, 0));
            }
        }
        if (dlgYtOpenBtn != null && dlgYtmOpenBtn != null) {
            if (hasLink) {
                dlgYtOpenBtn.setText("▶ YouTube ✓");
                dlgYtOpenBtn.setTextColor(Color.WHITE);
                dlgYtOpenBtn.setBackground(roundRect(Color.parseColor("#CC0000"), 14, 0, 0));
                dlgYtmOpenBtn.setText("🎵 YT Music ✓");
                dlgYtmOpenBtn.setTextColor(Color.WHITE);
                dlgYtmOpenBtn.setBackground(roundRect(Color.parseColor("#B3261E"), 14, 0, 0));
            } else if (notFound) {
                dlgYtOpenBtn.setText("▶ YouTube (—)");
                dlgYtOpenBtn.setTextColor(Color.parseColor("#CCFFFFFF"));
                dlgYtOpenBtn.setBackground(roundRect(Color.parseColor("#33FFFFFF"), 14, Color.parseColor("#44FFFFFF"), Math.max(1, dp(0.8f))));
                dlgYtmOpenBtn.setText("🎵 YT Music (—)");
                dlgYtmOpenBtn.setTextColor(Color.parseColor("#CCFFFFFF"));
                dlgYtmOpenBtn.setBackground(roundRect(Color.parseColor("#33FFFFFF"), 14, Color.parseColor("#44FFFFFF"), Math.max(1, dp(0.8f))));
            } else {
                dlgYtOpenBtn.setText("▶ YouTube");
                dlgYtOpenBtn.setTextColor(Color.WHITE);
                dlgYtOpenBtn.setBackground(roundRect(Color.parseColor("#CC0000"), 14, Color.parseColor("#55FFFFFF"), Math.max(1, dp(0.8f))));
                dlgYtmOpenBtn.setText("🎵 YT Music");
                dlgYtmOpenBtn.setTextColor(Color.WHITE);
                dlgYtmOpenBtn.setBackground(roundRect(Color.parseColor("#B3261E"), 14, Color.parseColor("#55FFFFFF"), Math.max(1, dp(0.8f))));
            }
        }
    }

    private void showYouTubeLinksDialog(final Song song) {
        if (song == null) return;
        final LibraryDb.YtLinkInfo info = (db != null && song.id > 0) ? db.getYouTubeLink(song.id) : null;
        final boolean hasLink = (info != null && info.hasDirectLink());
        final String cleanQuery = YouTubeLinkHelper.buildCleanQuery(song.originalTitle, song.title, song.artist);

        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(18), dp(20), dp(14));
        box.setBackground(roundRect(cSurface, 18, cBorder, Math.max(1, dp(0.75f))));

        TextView head = new TextView(this);
        head.setText("▶ YouTube y YT Music");
        head.setTextSize(17);
        head.setTypeface(null, Typeface.BOLD);
        head.setTextColor(cText);
        box.addView(head);

        TextView sub = new TextView(this);
        if (hasLink) {
            sub.setText("Enlace directo confirmado para «" + song.title + "».");
            sub.setTextColor(cGreen);
        } else if (info != null && info.notFound) {
            sub.setText("Marcada como «No aparece en YouTube» para «" + song.title + "».");
            sub.setTextColor(cTextMuted);
        } else {
            sub.setText("«" + song.title + "» aún no tiene enlace guardado.\nBúsqueda limpia: " + cleanQuery);
            sub.setTextColor(cTextMuted);
        }
        sub.setTextSize(12);
        sub.setPadding(0, dp(4), 0, dp(10));
        box.addView(sub);

        if (hasLink) {
            final String ytUrl = info.getBestYouTubeUrl();
            final String ytmUrl = info.getBestYouTubeMusicUrl();
            if (!ytUrl.isEmpty()) {
                box.addView(makeMenuRow("▶  Abrir directo en YouTube", Color.parseColor("#EA4335"), new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        dlg.dismiss();
                        if (!YouTubeLinkHelper.openUrlInPreferredApp(MainActivity.this, ytUrl, false)) {
                            Toast.makeText(MainActivity.this, "No se pudo abrir el enlace", Toast.LENGTH_SHORT).show();
                        }
                    }
                }));
            }
            if (!ytmUrl.isEmpty()) {
                box.addView(makeMenuRow("🎵  Abrir directo en YouTube Music", Color.parseColor("#FF5252"), new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        dlg.dismiss();
                        if (!YouTubeLinkHelper.openUrlInPreferredApp(MainActivity.this, ytmUrl, true)) {
                            Toast.makeText(MainActivity.this, "No se pudo abrir YT Music", Toast.LENGTH_SHORT).show();
                        }
                    }
                }));
            }
            box.addView(makeMenuRow("📋  Copiar enlace(s)", cPrimary, new View.OnClickListener() {
                @Override public void onClick(View v) {
                    String text = (!ytmUrl.isEmpty() && !ytUrl.isEmpty())
                            ? "YouTube: " + ytUrl + "\nYT Music: " + ytmUrl
                            : (!ytUrl.isEmpty() ? ytUrl : ytmUrl);
                    copyTextToClipboard("Enlace YouTube", text);
                    dlg.dismiss();
                }
            }));
            box.addView(makeMenuRow("📤  Compartir enlace", cGreen, new View.OnClickListener() {
                @Override public void onClick(View v) {
                    dlg.dismiss();
                    Intent si = new Intent(Intent.ACTION_SEND);
                    si.setType("text/plain");
                    si.putExtra(Intent.EXTRA_TEXT, song.title + " — " + (!ytmUrl.isEmpty() ? ytmUrl : ytUrl));
                    startActivity(Intent.createChooser(si, "Compartir enlace de YouTube"));
                }
            }));
            box.addView(makeMenuRow("🔍  Buscar otra coincidencia", cText, new View.OnClickListener() {
                @Override public void onClick(View v) {
                    dlg.dismiss();
                    showYouTubeCandidateSearchDialog(song);
                }
            }));
            box.addView(makeMenuRow("✎  Editar enlace manual", cText, new View.OnClickListener() {
                @Override public void onClick(View v) {
                    dlg.dismiss();
                    showManualYouTubeLinkDialog(song, info);
                }
            }));
            box.addView(makeMenuRow("🗑  Quitar enlace guardado", Color.parseColor("#D93025"), new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (db != null) db.deleteYouTubeLink(song.id);
                    updatePlayerYtButton(song);
                    dlg.dismiss();
                    Toast.makeText(MainActivity.this, "Enlace quitado ✓", Toast.LENGTH_SHORT).show();
                }
            }));
        } else {
            box.addView(makeMenuRow("🔍  Buscar coincidencia exacta (gratis)", cPrimary, new View.OnClickListener() {
                @Override public void onClick(View v) {
                    dlg.dismiss();
                    showYouTubeCandidateSearchDialog(song);
                }
            }));
            box.addView(makeMenuRow("▶  Buscar directo en YouTube", Color.parseColor("#EA4335"), new View.OnClickListener() {
                @Override public void onClick(View v) {
                    dlg.dismiss();
                    YouTubeLinkHelper.openUrlInPreferredApp(MainActivity.this,
                            YouTubeLinkHelper.buildSearchUrl(cleanQuery, false), false);
                }
            }));
            box.addView(makeMenuRow("🎵  Buscar directo en YouTube Music", Color.parseColor("#FF5252"), new View.OnClickListener() {
                @Override public void onClick(View v) {
                    dlg.dismiss();
                    YouTubeLinkHelper.openUrlInPreferredApp(MainActivity.this,
                            YouTubeLinkHelper.buildSearchUrl(cleanQuery, true), true);
                }
            }));
            box.addView(makeMenuRow("✎  Pegar enlace manual (YT o YT Music)", cText, new View.OnClickListener() {
                @Override public void onClick(View v) {
                    dlg.dismiss();
                    showManualYouTubeLinkDialog(song, info);
                }
            }));
            if (song.id > 0) {
                if (info != null && info.notFound) {
                    box.addView(makeMenuRow("↺  Quitar marca «No aparece»", cGreen, new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            if (db != null) db.deleteYouTubeLink(song.id);
                            updatePlayerYtButton(song);
                            dlg.dismiss();
                            Toast.makeText(MainActivity.this, "Marca quitada ✓", Toast.LENGTH_SHORT).show();
                        }
                    }));
                } else {
                    box.addView(makeMenuRow("⊘  Marcar «No aparece en YouTube»", cTextMuted, new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            if (db != null) db.saveYouTubeLink(song.id, "", "", "", true);
                            updatePlayerYtButton(song);
                            dlg.dismiss();
                            Toast.makeText(MainActivity.this, "Marcada como «No aparece» ✓", Toast.LENGTH_SHORT).show();
                        }
                    }));
                }
            }
        }
        showRoundedDialog(dlg, box);
    }

    private void showYouTubeCandidateSearchDialog(final Song song) {
        final Dialog waitDlg = new Dialog(this);
        waitDlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout wBox = new LinearLayout(this);
        wBox.setOrientation(LinearLayout.VERTICAL);
        wBox.setPadding(dp(20), dp(18), dp(20), dp(18));
        wBox.setBackground(roundRect(cSurface, 18, cBorder, Math.max(1, dp(0.75f))));
        TextView wt = new TextView(this);
        wt.setText("🔍 Buscando coincidencias en YouTube…");
        wt.setTextSize(15);
        wt.setTypeface(null, Typeface.BOLD);
        wt.setTextColor(cText);
        wBox.addView(wt);
        TextView ws = new TextView(this);
        ws.setText(YouTubeLinkHelper.buildCleanQuery(song.originalTitle, song.title, song.artist));
        ws.setTextSize(12);
        ws.setTextColor(cTextMuted);
        ws.setPadding(0, dp(4), 0, 0);
        wBox.addView(ws);
        waitDlg.setContentView(wBox);
        Window ww = waitDlg.getWindow();
        if (ww != null) {
            ww.setBackgroundDrawableResource(android.R.color.transparent);
            ww.setLayout(Math.min(dp(340), getResources().getDisplayMetrics().widthPixels - dp(32)),
                    ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        waitDlg.show();

        YouTubeLinkHelper.findCandidatesAsync(song, new YouTubeLinkHelper.SearchCallback() {
            @Override public void onResult(final List<YouTubeLinkHelper.Candidate> candidates, String errorMessage) {
                try { waitDlg.dismiss(); } catch (Throwable ignored) {}
                if (isFinishing()) return;
                if (candidates == null || candidates.isEmpty()) {
                    String msg = (errorMessage != null && !errorMessage.isEmpty())
                            ? errorMessage
                            : "No se encontró coincidencia exacta.";
                    new AlertDialog.Builder(MainActivity.this)
                            .setTitle("Sin coincidencia automática")
                            .setMessage(msg)
                            .setPositiveButton("Buscar en YouTube", new android.content.DialogInterface.OnClickListener() {
                                @Override public void onClick(android.content.DialogInterface d, int w) {
                                    YouTubeLinkHelper.openUrlInPreferredApp(MainActivity.this,
                                            YouTubeLinkHelper.buildSearchUrl(
                                                    YouTubeLinkHelper.buildCleanQuery(song.originalTitle, song.title, song.artist), false), false);
                                }
                            })
                            .setNeutralButton("Pegar enlace", new android.content.DialogInterface.OnClickListener() {
                                @Override public void onClick(android.content.DialogInterface d, int w) {
                                    showManualYouTubeLinkDialog(song, db != null ? db.getYouTubeLink(song.id) : null);
                                }
                            })
                            .setNegativeButton("Cerrar", null)
                            .show();
                    return;
                }

                String[] labels = new String[candidates.size()];
                for (int i = 0; i < candidates.size(); i++) {
                    YouTubeLinkHelper.Candidate c = candidates.get(i);
                    String dur = c.getDurationLabel();
                    String ch = c.channel.isEmpty() ? "" : " · " + c.channel;
                    labels[i] = (i == 0 ? "★ " : "") + c.title + "\n" + (dur.isEmpty() ? "" : dur) + ch;
                }
                new AlertDialog.Builder(MainActivity.this)
                        .setTitle("Elige la versión correcta (" + song.getFormattedDuration() + ")")
                        .setItems(labels, new android.content.DialogInterface.OnClickListener() {
                            @Override public void onClick(android.content.DialogInterface d, int which) {
                                YouTubeLinkHelper.Candidate chosen = candidates.get(which);
                                if (db != null && song.id > 0) {
                                    db.saveYouTubeLink(song.id, chosen.videoId,
                                            YouTubeLinkHelper.buildVideoUrl(chosen.videoId),
                                            YouTubeLinkHelper.buildMusicUrl(chosen.videoId), false);
                                }
                                updatePlayerYtButton(song);
                                Toast.makeText(MainActivity.this, "Enlace guardado ✓ (YouTube y YT Music)", Toast.LENGTH_SHORT).show();
                                showYouTubeLinksDialog(song);
                            }
                        })
                        .setNeutralButton("Pegar manual", new android.content.DialogInterface.OnClickListener() {
                            @Override public void onClick(android.content.DialogInterface d, int w) {
                                showManualYouTubeLinkDialog(song, db != null ? db.getYouTubeLink(song.id) : null);
                            }
                        })
                        .setNegativeButton("Cancelar", null)
                        .show();
            }
        });
    }

    private void showManualYouTubeLinkDialog(final Song song, LibraryDb.YtLinkInfo existing) {
        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(18), dp(20), dp(16));
        box.setBackground(roundRect(cSurface, 18, cBorder, Math.max(1, dp(0.75f))));

        TextView head = new TextView(this);
        head.setText("✎ Pegar enlace de YouTube");
        head.setTextSize(17);
        head.setTypeface(null, Typeface.BOLD);
        head.setTextColor(cText);
        box.addView(head);

        TextView tip = new TextView(this);
        tip.setText("Pega un enlace de youtube.com, music.youtube.com, youtu.be, Shorts o el ID de 11 letras. Se generarán ambos enlaces (YouTube y YT Music).");
        tip.setTextSize(12);
        tip.setTextColor(cTextMuted);
        tip.setPadding(0, dp(4), 0, dp(10));
        box.addView(tip);

        final EditText input = new EditText(this);
        input.setHint("https://music.youtube.com/watch?v=...");
        if (existing != null && existing.hasDirectLink()) {
            String prev = !existing.ytmUrl.isEmpty() ? existing.ytmUrl : existing.getBestYouTubeUrl();
            input.setText(prev);
        }
        input.setSingleLine(true);
        input.setTextSize(14);
        input.setTextColor(cText);
        input.setHintTextColor(cTextMuted);
        input.setPadding(dp(12), dp(10), dp(12), dp(10));
        input.setBackground(roundRect(cSurfaceAlt, 12, cBorder, dp(1)));
        box.addView(input, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView save = makeMenuRow("💾  Guardar enlace directo", Color.WHITE, new View.OnClickListener() {
            @Override public void onClick(View v) {
                String raw = input.getText().toString().trim();
                String vid = YouTubeLinkHelper.extractVideoId(raw);
                if (vid == null) {
                    Toast.makeText(MainActivity.this, "Enlace no válido de YouTube / YT Music", Toast.LENGTH_SHORT).show();
                    return;
                }
                hideKeyboard(input);
                dlg.dismiss();
                if (db != null && song.id > 0) {
                    db.saveYouTubeLink(song.id, vid,
                            YouTubeLinkHelper.buildVideoUrl(vid),
                            YouTubeLinkHelper.buildMusicUrl(vid), false);
                }
                updatePlayerYtButton(song);
                Toast.makeText(MainActivity.this, "Enlace guardado ✓", Toast.LENGTH_SHORT).show();
            }
        });
        save.setGravity(Gravity.CENTER);
        save.setBackground(roundRect(cPrimary, 14, 0, 0));
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sLp.topMargin = dp(12);
        box.addView(save, sLp);

        showRoundedDialog(dlg, box);
    }

    private void copyTextToClipboard(String label, String text) {
        try {
            android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(android.content.ClipData.newPlainText(label, text));
                Toast.makeText(this, "Copiado al portapapeles ✓", Toast.LENGTH_SHORT).show();
            }
        } catch (Throwable ignored) {}
    }

    // ---- v4.1 / v4.2: Scroll inteligente, Videos (renombrar/borrar definitivo/miniaturas), Convertidor y Carpeta Segura ----
    private void hideKeyboard(View v) {
        try {
            android.view.inputmethod.InputMethodManager imm =
                    (android.view.inputmethod.InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null && v != null) {
                imm.hideSoftInputFromWindow(v.getWindowToken(), 0);
            }
        } catch (Throwable ignored) {}
    }

    private int findVisibleRowTopPx(ListView lv, List<Song> list, long targetId) {
        if (lv == null || list == null || list.isEmpty()) return -1;
        int first = lv.getFirstVisiblePosition();
        for (int i = 0; i < lv.getChildCount(); i++) {
            int pos = first + i;
            if (pos >= 0 && pos < list.size() && list.get(pos).id == targetId) {
                View child = lv.getChildAt(i);
                if (child != null) return Math.max(0, child.getTop());
            }
        }
        return -1;
    }

    private void scheduleScrollListToPosition(final ListView lv, final int pos, final int topPx) {
        if (lv == null || pos < 0) return;
        final Runnable apply = new Runnable() {
            @Override public void run() {
                if (isFinishing() || activeListView != lv) return;
                if (pos < lv.getCount()) {
                    lv.setSelectionFromTop(pos, topPx);
                }
            }
        };
        apply.run();
        lv.post(apply);
        uiHandler.postDelayed(apply, 120);
        uiHandler.postDelayed(apply, 320);
    }

    private long findNextSongId(List<Song> list, long targetId) {
        if (list == null || list.size() <= 1) return -1L;
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).id == targetId) {
                if (i + 1 < list.size()) return list.get(i + 1).id;
                if (i - 1 >= 0) return list.get(i - 1).id;
                return -1L;
            }
        }
        return -1L;
    }

    private long findNextVideoId(List<VideoItem> list, long targetId) {
        if (list == null || list.size() <= 1) return -1L;
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).id == targetId) {
                if (i + 1 < list.size()) return list.get(i + 1).id;
                if (i - 1 >= 0) return list.get(i - 1).id;
                return -1L;
            }
        }
        return -1L;
    }

    private void showRenameVideoDialog(final VideoItem vItem) {
        if (vItem == null) return;
        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(20), dp(20), dp(16));
        box.setBackground(roundRect(cSurface, 18, cBorder, Math.max(1, dp(0.75f))));

        TextView heading = new TextView(this);
        heading.setText("Renombrar video");
        heading.setTextSize(18);
        heading.setTypeface(null, Typeface.BOLD);
        heading.setTextColor(cText);
        box.addView(heading);

        TextView origLabel = new TextView(this);
        origLabel.setText("Original: " + vItem.originalTitle);
        origLabel.setTextSize(12);
        origLabel.setTextColor(cTextMuted);
        origLabel.setPadding(0, dp(4), 0, dp(10));
        origLabel.setMaxLines(2);
        origLabel.setEllipsize(TextUtils.TruncateAt.END);
        box.addView(origLabel);

        final EditText input = new EditText(this);
        input.setText(vItem.title);
        input.setSelectAllOnFocus(true);
        input.setSingleLine(true);
        input.setTextSize(15);
        input.setTextColor(cText);
        input.setHintTextColor(cTextMuted);
        input.setHint("Escribe el nuevo nombre");
        input.setPadding(dp(12), dp(10), dp(12), dp(10));
        input.setBackground(roundRect(cSurfaceAlt, 12, cBorder, dp(1)));
        box.addView(input, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView tip = new TextView(this);
        tip.setText("Tip: usa «01 - », «02 - » para ordenarlos a tu gusto. Al guardar, el cursor pasará al video de abajo sin volver arriba.");
        tip.setTextSize(12);
        tip.setTextColor(cTextMuted);
        tip.setPadding(0, dp(8), 0, dp(14));
        box.addView(tip);

        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);

        TextView cancelBtn = new TextView(this);
        cancelBtn.setText("Cancelar");
        cancelBtn.setTextSize(14);
        cancelBtn.setTypeface(null, Typeface.BOLD);
        cancelBtn.setTextColor(cTextMuted);
        cancelBtn.setPadding(dp(14), dp(10), dp(14), dp(10));
        cancelBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); }
        });
        btnRow.addView(cancelBtn);

        TextView saveBtn = new TextView(this);
        saveBtn.setText("Guardar");
        saveBtn.setTextSize(14);
        saveBtn.setTypeface(null, Typeface.BOLD);
        saveBtn.setTextColor(Color.WHITE);
        saveBtn.setPadding(dp(18), dp(10), dp(18), dp(10));
        saveBtn.setBackground(roundRect(cPrimary, 18, 0, 0));
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sLp.leftMargin = dp(8);
        saveBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                String typed = input.getText().toString().trim();
                if (typed.isEmpty()) {
                    Toast.makeText(MainActivity.this, "Escribe un nombre o toca Restaurar original", Toast.LENGTH_SHORT).show();
                    return;
                }
                hideKeyboard(input);
                dlg.dismiss();
                applyVideoRename(vItem, typed);
            }
        });
        btnRow.addView(saveBtn, sLp);
        box.addView(btnRow);

        if (!vItem.title.equals(vItem.originalTitle)) {
            TextView restoreBtn = new TextView(this);
            restoreBtn.setText("↺ Restaurar nombre original");
            restoreBtn.setTextSize(13);
            restoreBtn.setTypeface(null, Typeface.BOLD);
            restoreBtn.setTextColor(cPrimary);
            restoreBtn.setGravity(Gravity.CENTER);
            restoreBtn.setPadding(dp(10), dp(10), dp(10), dp(6));
            restoreBtn.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    hideKeyboard(input);
                    dlg.dismiss();
                    applyVideoRename(vItem, null);
                }
            });
            box.addView(restoreBtn);
        }

        dlg.setContentView(box);
        Window dw = dlg.getWindow();
        if (dw != null) {
            dw.setBackgroundDrawableResource(android.R.color.transparent);
            dw.setLayout(Math.min(dp(340), getResources().getDisplayMetrics().widthPixels - dp(32)),
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            dw.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        }
        dlg.show();
        input.requestFocus();
    }

    private void applyVideoRename(VideoItem target, String newTitle) {
        pendingScrollVideoId = findNextVideoId(lastRenderedVideos, target.id);
        boolean restore = (newTitle == null || newTitle.trim().isEmpty()
                || newTitle.trim().equals(target.originalTitle));
        String finalTitle = restore ? target.originalTitle : newTitle.trim();
        prefs.setCustomVideoTitle(target.id, restore ? null : finalTitle);
        target.title = finalTitle;
        renderExploreTab();
        Toast.makeText(this, restore ? "Nombre de video restaurado ✓" : "Video renombrado ✓ (cursor en el siguiente)", Toast.LENGTH_SHORT).show();
    }

    private void confirmPermanentDeleteVideo(final VideoItem vItem) {
        if (vItem == null) return;
        new AlertDialog.Builder(this)
                .setTitle("🔥 Eliminar definitivamente")
                .setMessage("¿Borrar para siempre «" + vItem.title + "»?\n\nEsta acción NO lo envía a la papelera de 30 días y no se puede deshacer.")
                .setPositiveButton("Eliminar para siempre", new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) {
                        pendingScrollVideoId = findNextVideoId(lastRenderedVideos, vItem.id);
                        requestPermanentDeleteVideo(vItem);
                    }
                })
                .setNegativeButton("Cancelar", null)
                .show();
    }

    private void requestPermanentDeleteVideo(VideoItem vItem) {
        if (vItem == null) return;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && vItem.contentUri != null) {
            try {
                List<Uri> uris = new ArrayList<>();
                uris.add(vItem.contentUri);
                pendingDeleteVideos.clear();
                pendingDeleteVideos.add(vItem);
                PendingIntent pi = MediaStore.createDeleteRequest(getContentResolver(), uris);
                startIntentSenderForResult(pi.getIntentSender(), REQ_DELETE_VIDEOS, null, 0, 0, 0);
                return;
            } catch (Exception e) {
                pendingDeleteVideos.clear();
            }
        }
        boolean deleted = false;
        if (vItem.contentUri != null) {
            try { deleted = getContentResolver().delete(vItem.contentUri, null, null) > 0; } catch (Throwable ignored) {}
        }
        if (!deleted && vItem.path != null && !vItem.path.isEmpty()) {
            try { File f = new File(vItem.path); deleted = !f.exists() || f.delete(); } catch (Throwable ignored) {}
        }
        if (deleted) {
            Toast.makeText(this, "Video eliminado definitivamente ✓", Toast.LENGTH_LONG).show();
            renderExploreTab();
        } else {
            pendingScrollVideoId = -1L;
            Toast.makeText(this, "No se pudo eliminar el video definitivamente", Toast.LENGTH_SHORT).show();
        }
    }

    // ---- Convertidor de audio nativo offline (M4A/AAC y WAV — 0 MB extra) ----
    private void showAudioConverterPickerDialog() {
        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(18), dp(18), dp(14));
        box.setBackground(roundRect(cSurface, 18, cBorder, Math.max(1, dp(0.75f))));

        TextView t = new TextView(this);
        t.setText("🔄 Convertidor de audio (offline)");
        t.setTextSize(17);
        t.setTypeface(null, Typeface.BOLD);
        t.setTextColor(cText);
        box.addView(t);

        TextView sub = new TextView(this);
        sub.setText("Elige la canción que deseas convertir a M4A (AAC) o WAV sin perder internet ni espacio en la app.");
        sub.setTextSize(12);
        sub.setTextColor(cTextMuted);
        sub.setPadding(0, dp(4), 0, dp(10));
        box.addView(sub);

        Song cur = musicService != null ? musicService.getCurrentSong() : null;
        if (cur != null && cur.id > 0 && cur.path != null && !cur.path.startsWith("http")) {
            final Song curFinal = cur;
            box.addView(makeMenuRow("▶  Canción actual: " + cur.title, cGreen, new View.OnClickListener() {
                @Override public void onClick(View v) { dlg.dismiss(); showAudioConverterDialog(curFinal); }
            }));
        }

        ScrollView sv = new ScrollView(this);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        int shown = 0;
        for (final Song s : allSongs) {
            if (s.id <= 0 || s.path == null || s.path.startsWith("http")) continue;
            String ext = !s.extension.isEmpty() ? s.extension.toUpperCase(Locale.ROOT) : "AUDIO";
            list.addView(makeMenuRow("🎵  " + s.title + "  (" + ext + ")", cText, new View.OnClickListener() {
                @Override public void onClick(View v) { dlg.dismiss(); showAudioConverterDialog(s); }
            }));
            if (++shown >= 40) break;
        }
        if (shown == 0) {
            TextView emp = new TextView(this);
            emp.setText("No hay canciones locales disponibles.");
            emp.setTextColor(cTextMuted);
            emp.setPadding(dp(8), dp(16), dp(8), dp(16));
            list.addView(emp);
        }
        sv.addView(list);
        box.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(290)));
        showRoundedDialog(dlg, box);
    }

    private void showAudioConverterDialog(final Song song) {
        if (song == null) return;
        final String[] options = {
            "M4A (AAC · 128 kbps · ligero para WhatsApp)",
            "M4A (AAC · 192 kbps · calidad equilibrada)",
            "M4A (AAC · 256 kbps · alta calidad)",
            "M4A (AAC · 320 kbps · máxima calidad AAC)",
            "WAV (PCM 16-bit · sin pérdida)"
        };
        final String[] fmts = {AudioConverter.FMT_M4A, AudioConverter.FMT_M4A, AudioConverter.FMT_M4A, AudioConverter.FMT_M4A, AudioConverter.FMT_WAV};
        final int[] brs = {128, 192, 256, 320, 0};

        new AlertDialog.Builder(this)
                .setTitle("Convertir: " + song.title)
                .setItems(options, new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int which) {
                        runAudioConversion(song, fmts[which], brs[which]);
                    }
                })
                .setNegativeButton("Cancelar", null)
                .show();
    }

    private void runAudioConversion(final Song song, final String fmt, final int bitrateKbps) {
        final java.util.concurrent.atomic.AtomicBoolean cancelled = new java.util.concurrent.atomic.AtomicBoolean(false);
        final Dialog pDlg = new Dialog(this);
        pDlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        pDlg.setCancelable(false);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(18), dp(20), dp(16));
        box.setBackground(roundRect(cSurface, 18, cBorder, Math.max(1, dp(0.75f))));

        TextView head = new TextView(this);
        head.setText("🔄 Convirtiendo audio…");
        head.setTextSize(16);
        head.setTypeface(null, Typeface.BOLD);
        head.setTextColor(cText);
        box.addView(head);

        final TextView statusTv = new TextView(this);
        statusTv.setText("Preparando «" + song.title + "»…");
        statusTv.setTextSize(13);
        statusTv.setTextColor(cTextMuted);
        statusTv.setPadding(0, dp(6), 0, dp(10));
        box.addView(statusTv);

        final ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        bar.setProgress(2);
        box.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView cancelBtn = new TextView(this);
        cancelBtn.setText("Cancelar");
        cancelBtn.setTextSize(14);
        cancelBtn.setTypeface(null, Typeface.BOLD);
        cancelBtn.setTextColor(Color.parseColor("#D93025"));
        cancelBtn.setGravity(Gravity.END);
        cancelBtn.setPadding(dp(8), dp(12), dp(4), dp(2));
        cancelBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                cancelled.set(true);
                statusTv.setText("Cancelando…");
            }
        });
        box.addView(cancelBtn);

        pDlg.setContentView(box);
        Window w = pDlg.getWindow();
        if (w != null) {
            w.setBackgroundDrawableResource(android.R.color.transparent);
            w.setLayout(Math.min(dp(340), getResources().getDisplayMetrics().widthPixels - dp(32)),
                    ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        pDlg.show();

        AudioConverter.convertAsync(this, song, fmt, bitrateKbps, cancelled, new AudioConverter.Callback() {
            @Override public void onProgress(int percent, String statusText) {
                bar.setProgress(percent);
                statusTv.setText(statusText);
            }
            @Override public void onDone(final Uri outputUri, String displayPath, long sizeBytes) {
                try { pDlg.dismiss(); } catch (Throwable ignored) {}
                String mb = String.format(Locale.US, "%.2f MB", sizeBytes / (1024.0 * 1024.0));
                loadSongsFromDevice();
                new AlertDialog.Builder(MainActivity.this)
                        .setTitle("✅ Conversión completada")
                        .setMessage("Guardado en:\n" + displayPath + "\nTamaño: " + mb + "\n\nNota: esta app usa el motor nativo de Android (M4A/AAC y WAV) sin añadir peso extra al APK.")
                        .setPositiveButton("Aceptar", null)
                        .setNeutralButton("Compartir", new android.content.DialogInterface.OnClickListener() {
                            @Override public void onClick(android.content.DialogInterface d, int which) {
                                if (outputUri != null) {
                                    Intent si = new Intent(Intent.ACTION_SEND);
                                    si.setType(AudioConverter.FMT_WAV.equals(fmt) ? "audio/x-wav" : "audio/mp4");
                                    si.putExtra(Intent.EXTRA_STREAM, outputUri);
                                    si.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                                    startActivity(Intent.createChooser(si, "Compartir audio convertido"));
                                }
                            }
                        })
                        .show();
            }
            @Override public void onError(String message) {
                try { pDlg.dismiss(); } catch (Throwable ignored) {}
                Toast.makeText(MainActivity.this, message, Toast.LENGTH_LONG).show();
            }
        });
    }

    // ---- Carpeta Segura (Bóveda privada con PIN SHA-256 + salt) ----
    private void openSafeVaultDialog() {
        if (!SafeVaultManager.hasPin(this)) {
            showVaultSetPinDialog(false);
        } else if (vaultUnlockedSession) {
            showVaultContentsDialog();
        } else {
            showVaultUnlockDialog();
        }
    }

    private void showVaultSetPinDialog(final boolean changing) {
        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(18), dp(20), dp(16));
        box.setBackground(roundRect(cSurface, 18, cBorder, Math.max(1, dp(0.75f))));

        TextView t = new TextView(this);
        t.setText(changing ? "🔑 Cambiar clave de Carpeta Segura" : "🔒 Crear Carpeta Segura");
        t.setTextSize(17);
        t.setTypeface(null, Typeface.BOLD);
        t.setTextColor(cText);
        box.addView(t);

        TextView warn = new TextView(this);
        warn.setText("Crea un PIN de al menos 4 dígitos o letras. Tus archivos privados se mueven dentro de la app para ocultarlos también de Files y Galería.\n⚠ Si desinstalas la app sin sacarlos antes, Android los borrará.");
        warn.setTextSize(12);
        warn.setTextColor(cTextMuted);
        warn.setPadding(0, dp(6), 0, dp(10));
        box.addView(warn);

        final EditText p1 = new EditText(this);
        p1.setHint("Nueva clave (mínimo 4 caracteres)");
        p1.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        p1.setTextColor(cText);
        p1.setHintTextColor(cTextMuted);
        p1.setPadding(dp(12), dp(10), dp(12), dp(10));
        p1.setBackground(roundRect(cSurfaceAlt, 12, cBorder, dp(1)));
        box.addView(p1, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        final EditText p2 = new EditText(this);
        p2.setHint("Repite la clave");
        p2.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        p2.setTextColor(cText);
        p2.setHintTextColor(cTextMuted);
        p2.setPadding(dp(12), dp(10), dp(12), dp(10));
        p2.setBackground(roundRect(cSurfaceAlt, 12, cBorder, dp(1)));
        LinearLayout.LayoutParams p2Lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p2Lp.topMargin = dp(8);
        box.addView(p2, p2Lp);

        TextView saveBtn = makeMenuRow("🔒  Guardar clave y abrir bóveda", Color.WHITE, new View.OnClickListener() {
            @Override public void onClick(View v) {
                String a = p1.getText().toString().trim();
                String b = p2.getText().toString().trim();
                if (a.length() < 4) {
                    Toast.makeText(MainActivity.this, "La clave debe tener al menos 4 caracteres", Toast.LENGTH_SHORT).show();
                    return;
                }
                if (!a.equals(b)) {
                    Toast.makeText(MainActivity.this, "Las dos claves no coinciden", Toast.LENGTH_SHORT).show();
                    return;
                }
                SafeVaultManager.setPin(MainActivity.this, a);
                vaultUnlockedSession = true;
                dlg.dismiss();
                Toast.makeText(MainActivity.this, "Carpeta Segura protegida ✓", Toast.LENGTH_SHORT).show();
                showVaultContentsDialog();
            }
        });
        saveBtn.setGravity(Gravity.CENTER);
        saveBtn.setBackground(roundRect(cPrimary, 14, 0, 0));
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sLp.topMargin = dp(12);
        box.addView(saveBtn, sLp);

        showRoundedDialog(dlg, box);
    }

    private void showVaultUnlockDialog() {
        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(18), dp(20), dp(16));
        box.setBackground(roundRect(cSurface, 18, cBorder, Math.max(1, dp(0.75f))));

        TextView t = new TextView(this);
        t.setText("🔒 Carpeta Segura bloqueada");
        t.setTextSize(17);
        t.setTypeface(null, Typeface.BOLD);
        t.setTextColor(cText);
        box.addView(t);

        TextView sub = new TextView(this);
        sub.setText("Escribe tu clave para ver y reproducir tus " + SafeVaultManager.getItemCount(this) + " archivos privados.");
        sub.setTextSize(12);
        sub.setTextColor(cTextMuted);
        sub.setPadding(0, dp(4), 0, dp(10));
        box.addView(sub);

        final EditText input = new EditText(this);
        input.setHint("Clave / PIN");
        input.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        input.setTextColor(cText);
        input.setHintTextColor(cTextMuted);
        input.setPadding(dp(12), dp(10), dp(12), dp(10));
        input.setBackground(roundRect(cSurfaceAlt, 12, cBorder, dp(1)));
        box.addView(input, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView openBtn = makeMenuRow("🔓  Desbloquear", Color.WHITE, new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (SafeVaultManager.checkPin(MainActivity.this, input.getText().toString())) {
                    vaultUnlockedSession = true;
                    dlg.dismiss();
                    showVaultContentsDialog();
                } else {
                    Toast.makeText(MainActivity.this, "Clave incorrecta", Toast.LENGTH_SHORT).show();
                }
            }
        });
        openBtn.setGravity(Gravity.CENTER);
        openBtn.setBackground(roundRect(cPrimary, 14, 0, 0));
        LinearLayout.LayoutParams oLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        oLp.topMargin = dp(12);
        box.addView(openBtn, oLp);

        showRoundedDialog(dlg, box);
    }

    private void showVaultContentsDialog() {
        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(16), dp(18), dp(14));
        box.setBackground(roundRect(cSurface, 18, cBorder, Math.max(1, dp(0.75f))));

        LinearLayout hdr = new LinearLayout(this);
        hdr.setOrientation(LinearLayout.HORIZONTAL);
        hdr.setGravity(Gravity.CENTER_VERTICAL);
        TextView t = new TextView(this);
        t.setText("🔓 Carpeta Segura");
        t.setTextSize(17);
        t.setTypeface(null, Typeface.BOLD);
        t.setTextColor(cText);
        hdr.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView lockNow = new TextView(this);
        lockNow.setText("🔒 Bloquear");
        lockNow.setTextSize(12);
        lockNow.setTypeface(null, Typeface.BOLD);
        lockNow.setTextColor(Color.parseColor("#FDD663"));
        lockNow.setPadding(dp(10), dp(5), dp(10), dp(5));
        lockNow.setBackground(roundRect(Color.parseColor("#3B2D1F"), 12, 0, 0));
        lockNow.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                vaultUnlockedSession = false;
                dlg.dismiss();
                Toast.makeText(MainActivity.this, "Carpeta Segura bloqueada 🔒", Toast.LENGTH_SHORT).show();
            }
        });
        hdr.addView(lockNow);
        box.addView(hdr);

        TextView note = new TextView(this);
        note.setText("Usa el menú ⋮ en cualquier canción o video para moverlo aquí. Los archivos guardados aquí están ocultos de Files y Galería.\n⚠ Saca tus archivos antes de desinstalar la app.");
        note.setTextSize(11);
        note.setTextColor(cTextMuted);
        note.setPadding(0, dp(4), 0, dp(10));
        box.addView(note);

        List<SafeVaultManager.VaultItem> items = SafeVaultManager.loadItems(this);
        ScrollView sv = new ScrollView(this);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);

        if (items.isEmpty()) {
            TextView emp = new TextView(this);
            emp.setText("Tu bóveda está vacía.\nToca ⋮ → «Mover a Carpeta Segura (PIN)» en cualquier canción o video.");
            emp.setTextSize(13);
            emp.setTextColor(cTextMuted);
            emp.setGravity(Gravity.CENTER);
            emp.setPadding(dp(12), dp(28), dp(12), dp(28));
            list.addView(emp);
        } else {
            for (final SafeVaultManager.VaultItem it : items) {
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(10), dp(9), dp(10), dp(9));
                row.setBackground(roundRect(cSurfaceAlt, 12, cBorder, Math.max(1, dp(0.5f))));
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rlp.bottomMargin = dp(7);

                FrameLayout iconWrap = new FrameLayout(this);
                iconWrap.setBackground(roundRect(cPrimarySoft, 8, 0, 0));
                TextView ic = new TextView(this);
                ic.setText(it.isVideo ? "🎬" : "🎵");
                ic.setTextSize(18);
                ic.setGravity(Gravity.CENTER);
                iconWrap.addView(ic, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                ImageView iv = new ImageView(this);
                iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
                iv.setVisibility(View.GONE);
                iconWrap.addView(iv, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                if (it.isVideo) {
                    VideoThumbLoader.loadVaultVideoInto(this, it.vaultPath, iv, ic, dp(52), dp(38), dp(8));
                }
                LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(52), dp(38));
                ilp.rightMargin = dp(10);
                row.addView(iconWrap, ilp);

                LinearLayout info = new LinearLayout(this);
                info.setOrientation(LinearLayout.VERTICAL);
                TextView tt = new TextView(this);
                tt.setText(it.title);
                tt.setTextSize(13);
                tt.setTypeface(null, Typeface.BOLD);
                tt.setTextColor(cText);
                tt.setSingleLine(true);
                tt.setEllipsize(TextUtils.TruncateAt.END);
                info.addView(tt);

                String mb = String.format(Locale.US, "%.1f MB", it.sizeBytes / (1024.0 * 1024.0));
                TextView mt = new TextView(this);
                mt.setText((it.isVideo ? "Video privado" : "Audio privado") + " · " + mb);
                mt.setTextSize(11);
                mt.setTextColor(cTextMuted);
                info.addView(mt);
                row.addView(info, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                TextView more = makeIconTapButton("⋮", 19, cTextMuted);
                more.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        new AlertDialog.Builder(MainActivity.this)
                                .setTitle(it.title)
                                .setItems(new String[]{
                                        "▶ Reproducir ahora",
                                        "📤 Sacar de Carpeta Segura (restaurar)",
                                        "🔥 Eliminar definitivamente"
                                }, new android.content.DialogInterface.OnClickListener() {
                                    @Override public void onClick(android.content.DialogInterface d, int w) {
                                        if (w == 0) {
                                            playVaultItem(it);
                                        } else if (w == 1) {
                                            boolean ok = SafeVaultManager.restoreItem(MainActivity.this, it);
                                            Toast.makeText(MainActivity.this,
                                                    ok ? "Restaurado en OTBM_Restauradas ✓" : "No se pudo restaurar",
                                                    Toast.LENGTH_LONG).show();
                                            dlg.dismiss();
                                            loadSongsFromDevice();
                                            showVaultContentsDialog();
                                        } else if (w == 2) {
                                            SafeVaultManager.deleteVaultItem(MainActivity.this, it);
                                            Toast.makeText(MainActivity.this, "Eliminado de la bóveda ✓", Toast.LENGTH_SHORT).show();
                                            dlg.dismiss();
                                            showVaultContentsDialog();
                                        }
                                    }
                                })
                                .show();
                    }
                });
                row.addView(more);
                row.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) { playVaultItem(it); }
                });
                list.addView(row, rlp);
            }
        }
        sv.addView(list);
        box.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(290)));

        TextView chPin = makeMenuRow("🔑  Cambiar clave / PIN", cPrimary, new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); showVaultSetPinDialog(true); }
        });
        chPin.setGravity(Gravity.CENTER);
        box.addView(chPin);

        showRoundedDialog(dlg, box);
    }

    private void playVaultItem(SafeVaultManager.VaultItem it) {
        if (it == null) return;
        File f = new File(it.vaultPath);
        if (!f.exists()) {
            Toast.makeText(this, "El archivo privado ya no existe", Toast.LENGTH_SHORT).show();
            return;
        }
        if (it.isVideo) {
            if (musicService != null && musicService.isPlaying()) musicService.pause();
            Intent vi = new Intent(this, VideoPlayerActivity.class);
            vi.putExtra("id", -1L);
            vi.putExtra("title", it.title);
            vi.putExtra("path", it.vaultPath);
            vi.putExtra("uri", Uri.fromFile(f).toString());
            startActivity(vi);
        } else if (musicService != null) {
            Song s = new Song(-Math.abs(it.id.hashCode() + 1L), it.title, it.artist.isEmpty() ? "Privado" : it.artist,
                    "Carpeta Segura", "Privado", -1L, "Carpeta Segura", "", it.vaultPath, Uri.fromFile(f),
                    it.durationMs, it.sizeBytes, it.addedAt);
            List<Song> one = new ArrayList<>();
            one.add(s);
            musicService.playQueue(one, 0);
            openPlayerDialog();
        }
    }

    private void confirmLockSongToVault(final Song song) {
        if (!SafeVaultManager.hasPin(this)) {
            Toast.makeText(this, "Primero crea la clave de tu Carpeta Segura", Toast.LENGTH_SHORT).show();
            showVaultSetPinDialog(false);
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("🔒 Mover a Carpeta Segura")
                .setMessage("Se guardará «" + song.title + "» en tu bóveda privada con PIN y se quitará de la carpeta pública.\n\n⚠ Saca tus archivos antes de desinstalar la app.")
                .setPositiveButton("Mover a bóveda", new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) {
                        List<Song> visibleList = (activeTab == TAB_MARKED) ? getMarkedSongs() : getDisplayedExploreSongs();
                        pendingScrollSongId = findNextSongId(visibleList, song.id);
                        SafeVaultManager.LockResult res = SafeVaultManager.lockSong(MainActivity.this, song);
                        if (!res.ok) {
                            pendingScrollSongId = -1L;
                            Toast.makeText(MainActivity.this, res.error != null ? res.error : "Error al proteger", Toast.LENGTH_LONG).show();
                            return;
                        }
                        if (res.needsSystemDeleteOriginal && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && song.contentUri != null) {
                            try {
                                pendingVaultItem = res.item;
                                pendingVaultSong = song;
                                List<Uri> uris = new ArrayList<>();
                                uris.add(song.contentUri);
                                PendingIntent pi = MediaStore.createDeleteRequest(getContentResolver(), uris);
                                startIntentSenderForResult(pi.getIntentSender(), REQ_VAULT_DELETE_ORIG_AUDIO, null, 0, 0, 0);
                                return;
                            } catch (Exception e) {
                                pendingVaultItem = null;
                                pendingVaultSong = null;
                            }
                        }
                        List<Song> one = new ArrayList<>();
                        one.add(song);
                        removeSongsFromMemoryAndQueue(one);
                        Toast.makeText(MainActivity.this, "🔒 Guardada en Carpeta Segura ✓", Toast.LENGTH_LONG).show();
                        loadSongsFromDevice();
                    }
                })
                .setNegativeButton("Cancelar", null)
                .show();
    }

    private void confirmLockVideoToVault(final VideoItem vItem) {
        if (!SafeVaultManager.hasPin(this)) {
            Toast.makeText(this, "Primero crea la clave de tu Carpeta Segura", Toast.LENGTH_SHORT).show();
            showVaultSetPinDialog(false);
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("🔒 Mover video a Carpeta Segura")
                .setMessage("Se guardará «" + vItem.title + "» en tu bóveda privada con PIN y se ocultará de Files y Galería.\n\n⚠ Saca tus archivos antes de desinstalar la app.")
                .setPositiveButton("Mover a bóveda", new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) {
                        pendingScrollVideoId = findNextVideoId(lastRenderedVideos, vItem.id);
                        SafeVaultManager.LockResult res = SafeVaultManager.lockVideo(MainActivity.this, vItem);
                        if (!res.ok) {
                            pendingScrollVideoId = -1L;
                            Toast.makeText(MainActivity.this, res.error != null ? res.error : "Error al proteger", Toast.LENGTH_LONG).show();
                            return;
                        }
                        if (res.needsSystemDeleteOriginal && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && vItem.contentUri != null) {
                            try {
                                pendingVaultItem = res.item;
                                pendingVaultVideo = vItem;
                                List<Uri> uris = new ArrayList<>();
                                uris.add(vItem.contentUri);
                                PendingIntent pi = MediaStore.createDeleteRequest(getContentResolver(), uris);
                                startIntentSenderForResult(pi.getIntentSender(), REQ_VAULT_DELETE_ORIG_VIDEO, null, 0, 0, 0);
                                return;
                            } catch (Exception e) {
                                pendingVaultItem = null;
                                pendingVaultVideo = null;
                            }
                        }
                        Toast.makeText(MainActivity.this, "🔒 Video guardado en Carpeta Segura ✓", Toast.LENGTH_LONG).show();
                        renderExploreTab();
                    }
                })
                .setNegativeButton("Cancelar", null)
                .show();
    }

    // ---- v4.0: Cadena de audio en vivo, EQ Paramétrico / AutoEq y Múltiples Colas (Musicolet) ----
    private String buildLiveAudioChainText() {
        if (musicService == null || musicService.getCurrentSong() == null) {
            return "Cadena: Reproduce una canción para ver el flujo en vivo (Fuente → Motor → EQ → Salida).";
        }
        Song cur = musicService.getCurrentSong();
        String fmt = !cur.extension.isEmpty() ? cur.extension.toUpperCase(Locale.ROOT) : "AUDIO";
        String eng = musicService.isUsingVlcEngine()
                ? (Build.VERSION.SDK_INT >= 28 ? "LibVLC/AAudio" : "LibVLC/OpenSL")
                : "Nativo";
        String eqLbl;
        if (!prefs.isEqEnabled()) {
            eqLbl = "EQ OFF";
        } else {
            String named = prefs.getNamedEqPreset();
            eqLbl = (named != null && !named.isEmpty()) ? named : (prefs.isEq10BandMode() ? "10 Bandas" : "5 Bandas");
        }
        String rgLbl = prefs.getReplayGainMode() == Prefs.RG_OFF
                ? "RG OFF"
                : String.format(Locale.US, "RG %+.1fdB", musicService.getActiveReplayGainDb());
        String outLbl = musicService.getCurrentOutputLabel();
        return fmt + " → " + eng + " → " + eqLbl + " → " + rgLbl + " → " + outLbl;
    }

    private void launchImportAutoEqPicker() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        try {
            startActivityForResult(intent, REQ_IMPORT_AUTOEQ);
        } catch (Exception e) {
            Toast.makeText(this, "No se pudo abrir el selector de archivos", Toast.LENGTH_SHORT).show();
        }
    }

    private void importAutoEqFromUri(Uri uri) {
        try (InputStream is = getContentResolver().openInputStream(uri)) {
            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = is.read(buf)) > 0) {
                bos.write(buf, 0, n);
                if (bos.size() > 256 * 1024) break;
            }
            String txt = new String(bos.toByteArray(), java.nio.charset.StandardCharsets.UTF_8);
            String label = uri.getLastPathSegment();
            if (label != null) {
                int sl = label.lastIndexOf('/');
                if (sl >= 0) label = label.substring(sl + 1);
                label = label.replaceAll("(?i)\\.txt$", "");
            } else {
                label = "AutoEq";
            }
            ParametricEqHelper.Profile p = ParametricEqHelper.parseAutoEqText(txt, label);
            if (p == null) {
                Toast.makeText(this, "No se encontraron filtros válidos (formato AutoEq / Equalizer APO .txt)", Toast.LENGTH_LONG).show();
                return;
            }
            applyParametricProfile(p);
            showParametricEqDialog();
        } catch (Exception e) {
            Toast.makeText(this, "No se pudo leer el perfil AutoEq", Toast.LENGTH_SHORT).show();
        }
    }

    private void applyParametricProfile(ParametricEqHelper.Profile p) {
        if (p == null) return;
        ParametricEqHelper.saveActive(this, p);
        short[] curve10 = ParametricEqHelper.to10BandCurveMb(p);
        prefs.setEqEnabled(true);
        prefs.setEq10BandMode(true);
        if (musicService != null) {
            musicService.setEqPreampDb(p.preampDb);
            musicService.applyEq10BandPreset(p.name, curve10);
        } else {
            prefs.setEqPreampDb(p.preampDb);
            prefs.setNamedEqPreset(p.name);
            prefs.saveEq10Bands(curve10);
        }
        Toast.makeText(this,
                "Aplicado: " + p.name + " (" + p.bands.size() + " filtros, Preamp "
                        + String.format(Locale.US, "%+.1f", p.preampDb) + " dB) ✓",
                Toast.LENGTH_LONG).show();
        if (activeTab == TAB_EQ) renderEqualizerTab();
    }

    private void showParametricEqDialog() {
        ParametricEqHelper.Profile loaded = ParametricEqHelper.loadActive(this);
        if (loaded == null) loaded = ParametricEqHelper.getBuiltInPresets().get(0);
        final ParametricEqHelper.Profile profile = loaded;

        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(18), dp(18), dp(14));
        box.setBackground(roundRect(cSurface, 18, cBorder, Math.max(1, dp(0.75f))));

        TextView t = new TextView(this);
        t.setText("🎛 EQ Paramétrico y AutoEq");
        t.setTextSize(18);
        t.setTypeface(null, Typeface.BOLD);
        t.setTextColor(cText);
        box.addView(t);

        final TextView sub = new TextView(this);
        sub.setText("Perfil: " + profile.name + "  ·  Preamp: "
                + String.format(Locale.US, "%+.1f dB", profile.preampDb)
                + "\n" + buildLiveAudioChainText());
        sub.setTextSize(11);
        sub.setTextColor(cGreen);
        sub.setPadding(0, dp(3), 0, dp(8));
        box.addView(sub);

        // Presets curados de 1 toque
        HorizontalScrollView pScroll = new HorizontalScrollView(this);
        pScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout pRow = new LinearLayout(this);
        pRow.setOrientation(LinearLayout.HORIZONTAL);
        pRow.setPadding(0, 0, 0, dp(8));
        for (final ParametricEqHelper.Profile preset : ParametricEqHelper.getBuiltInPresets()) {
            TextView ch = makeQuickActionPill(preset.name,
                    preset.name.equals(profile.name) ? cPrimary : cSurfaceAlt,
                    preset.name.equals(profile.name) ? Color.WHITE : cText);
            ch.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    applyParametricProfile(preset);
                    dlg.dismiss();
                    showParametricEqDialog();
                }
            });
            pRow.addView(ch, makeQuickLp(dp(6)));
        }
        pScroll.addView(pRow);
        box.addView(pScroll);

        // Acciones AutoEq
        LinearLayout impRow = new LinearLayout(this);
        impRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams irLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        irLp.bottomMargin = dp(8);
        TextView impBtn = makeSmallPill("📂 Importar .txt AutoEq", cPrimarySoft, cPrimary);
        impBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); launchImportAutoEqPicker(); }
        });
        impRow.addView(impBtn, makePillLp(1.2f, dp(6)));

        TextView pasteBtn = makeSmallPill("✍ Pegar AutoEq", cGreenSoft, cGreen);
        pasteBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); showPasteAutoEqDialog(); }
        });
        impRow.addView(pasteBtn, makePillLp(1f, 0));
        box.addView(impRow, irLp);

        // Lista editable de filtros paramétricos
        ScrollView sv = new ScrollView(this);
        final LinearLayout bandsCol = new LinearLayout(this);
        bandsCol.setOrientation(LinearLayout.VERTICAL);
        sv.addView(bandsCol);
        int maxH = Math.min((int) (getResources().getDisplayMetrics().heightPixels * 0.36f), dp(260));
        box.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, maxH));

        final Runnable[] renderBands = new Runnable[1];
        renderBands[0] = new Runnable() {
            @Override public void run() {
                bandsCol.removeAllViews();
                for (int i = 0; i < profile.bands.size(); i++) {
                    final int idx = i;
                    final ParametricEqHelper.Band b = profile.bands.get(i);
                    TextView row = new TextView(MainActivity.this);
                    String txt = (b.enabled ? "● " : "○ ") + b.type + "  "
                            + Math.round(b.freqHz) + " Hz  |  "
                            + String.format(Locale.US, "%+.1f dB", b.gainDb)
                            + "  |  Q " + String.format(Locale.US, "%.2f", b.q);
                    row.setText(txt);
                    row.setTextSize(13);
                    row.setTextColor(b.enabled ? cText : cTextMuted);
                    row.setPadding(dp(10), dp(8), dp(10), dp(8));
                    row.setBackground(roundRect(cBg, 10, cBorder, Math.max(1, dp(0.6f))));
                    LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    rlp.bottomMargin = dp(5);
                    row.setOnClickListener(new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            showEditParametricBandDialog(profile, idx, renderBands[0]);
                        }
                    });
                    bandsCol.addView(row, rlp);
                }
            }
        };
        renderBands[0].run();

        LinearLayout bot = new LinearLayout(this);
        bot.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bLp.topMargin = dp(10);

        TextView addBand = makeSmallPill("+ Filtro", cSurfaceAlt, cText);
        addBand.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                profile.bands.add(new ParametricEqHelper.Band(ParametricEqHelper.TYPE_PK, 1000f, 0f, 1.0f, true));
                renderBands[0].run();
                showEditParametricBandDialog(profile, profile.bands.size() - 1, renderBands[0]);
            }
        });
        bot.addView(addBand, makePillLp(0.85f, dp(6)));

        TextView applyBtn = makeSmallPill("✓ Aplicar al sonido", cPrimary, Color.WHITE);
        applyBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                profile.preampDb = ParametricEqHelper.computeSafePreampDb(profile);
                applyParametricProfile(profile);
                dlg.dismiss();
            }
        });
        bot.addView(applyBtn, makePillLp(1.4f, 0));
        box.addView(bot, bLp);

        TextView close = new TextView(this);
        close.setText("Cerrar");
        close.setGravity(Gravity.CENTER);
        close.setTextSize(13);
        close.setTextColor(cTextMuted);
        close.setPadding(dp(8), dp(8), dp(8), dp(2));
        close.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); }
        });
        box.addView(close);
        showRoundedDialog(dlg, box);
    }

    private void showEditParametricBandDialog(final ParametricEqHelper.Profile profile, final int idx, final Runnable onDone) {
        final ParametricEqHelper.Band b = profile.bands.get(idx);
        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(16), dp(18), dp(14));
        box.setBackground(roundRect(cSurface, 18, cBorder, Math.max(1, dp(0.75f))));

        TextView t = new TextView(this);
        t.setText("Editar filtro #" + (idx + 1));
        t.setTextSize(16);
        t.setTypeface(null, Typeface.BOLD);
        t.setTextColor(cText);
        box.addView(t);

        final String[] selType = new String[]{b.type};
        LinearLayout tRow = new LinearLayout(this);
        tRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams trLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        trLp.topMargin = dp(8);
        final String[] types = {ParametricEqHelper.TYPE_PK, ParametricEqHelper.TYPE_LSC, ParametricEqHelper.TYPE_HSC};
        final TextView[] tBtns = new TextView[3];
        for (int i = 0; i < 3; i++) {
            final String tp = types[i];
            tBtns[i] = makeSmallPill(tp, tp.equals(selType[0]) ? cPrimary : cSurfaceAlt,
                    tp.equals(selType[0]) ? Color.WHITE : cText);
            tBtns[i].setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    selType[0] = tp;
                    for (int j = 0; j < 3; j++) {
                        boolean s = types[j].equals(tp);
                        tBtns[j].setBackground(roundRect(s ? cPrimary : cSurfaceAlt, 12, 0, 0));
                        tBtns[j].setTextColor(s ? Color.WHITE : cText);
                    }
                }
            });
            tRow.addView(tBtns[i], makePillLp(1f, i < 2 ? dp(6) : 0));
        }
        box.addView(tRow, trLp);

        final EditText fEt = new EditText(this);
        fEt.setHint("Frecuencia Hz (20–20000)");
        fEt.setText(String.valueOf(Math.round(b.freqHz)));
        fEt.setTextColor(cText);
        fEt.setHintTextColor(cTextMuted);
        fEt.setSingleLine(true);
        fEt.setInputType(android.text.InputType.TYPE_CLASS_NUMBER | android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL);
        box.addView(fEt);

        final EditText gEt = new EditText(this);
        gEt.setHint("Ganancia dB (-15 a +15)");
        gEt.setText(String.format(Locale.US, "%.1f", b.gainDb));
        gEt.setTextColor(cText);
        gEt.setHintTextColor(cTextMuted);
        gEt.setSingleLine(true);
        gEt.setInputType(android.text.InputType.TYPE_CLASS_NUMBER | android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL | android.text.InputType.TYPE_NUMBER_FLAG_SIGNED);
        box.addView(gEt);

        final EditText qEt = new EditText(this);
        qEt.setHint("Q (0.2 a 12.0)");
        qEt.setText(String.format(Locale.US, "%.2f", b.q));
        qEt.setTextColor(cText);
        qEt.setHintTextColor(cTextMuted);
        qEt.setSingleLine(true);
        qEt.setInputType(android.text.InputType.TYPE_CLASS_NUMBER | android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL);
        box.addView(qEt);

        LinearLayout bot = new LinearLayout(this);
        bot.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bLp.topMargin = dp(10);

        TextView delBtn = makeSmallPill("🗑 Quitar", cSurfaceAlt, Color.parseColor("#D93025"));
        delBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                profile.bands.remove(idx);
                dlg.dismiss();
                if (onDone != null) onDone.run();
            }
        });
        bot.addView(delBtn, makePillLp(0.9f, dp(6)));

        TextView okBtn = makeSmallPill("Guardar", cPrimary, Color.WHITE);
        okBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                try {
                    float f = Float.parseFloat(fEt.getText().toString().replace(',', '.'));
                    float g = Float.parseFloat(gEt.getText().toString().replace(',', '.'));
                    float q = Float.parseFloat(qEt.getText().toString().replace(',', '.'));
                    profile.bands.set(idx, new ParametricEqHelper.Band(selType[0], f, g, q, true));
                } catch (Throwable ignored) {}
                dlg.dismiss();
                if (onDone != null) onDone.run();
            }
        });
        bot.addView(okBtn, makePillLp(1.3f, 0));
        box.addView(bot, bLp);
        showRoundedDialog(dlg, box);
    }

    private void showPasteAutoEqDialog() {
        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(18), dp(18), dp(14));
        box.setBackground(roundRect(cSurface, 18, cBorder, Math.max(1, dp(0.75f))));

        TextView t = new TextView(this);
        t.setText("✍ Pegar perfil AutoEq / Equalizer APO");
        t.setTextSize(16);
        t.setTypeface(null, Typeface.BOLD);
        t.setTextColor(cText);
        box.addView(t);

        final EditText nameEt = new EditText(this);
        nameEt.setHint("Nombre (ej. Mis Audífonos JBL)");
        nameEt.setTextColor(cText);
        nameEt.setHintTextColor(cTextMuted);
        nameEt.setSingleLine(true);
        box.addView(nameEt);

        final EditText et = new EditText(this);
        et.setHint("Preamp: -4.2 dB\nFilter 1: ON PK Fc 105 Hz Gain 3.1 dB Q 0.70\n...");
        et.setTextSize(12);
        et.setTextColor(cText);
        et.setHintTextColor(cTextMuted);
        et.setGravity(Gravity.TOP | Gravity.START);
        et.setMinLines(6);
        et.setPadding(dp(10), dp(8), dp(10), dp(8));
        et.setBackground(roundRect(cBg, 10, cBorder, Math.max(1, dp(0.6f))));
        box.addView(et, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(190)));

        LinearLayout bot = new LinearLayout(this);
        bot.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bLp.topMargin = dp(10);
        TextView cancel = makeSmallPill("Cancelar", cSurfaceAlt, cTextMuted);
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); }
        });
        bot.addView(cancel, makePillLp(1f, dp(6)));

        TextView apply = makeSmallPill("Importar y aplicar", cPrimary, Color.WHITE);
        apply.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                String n = nameEt.getText() != null ? nameEt.getText().toString().trim() : "";
                if (n.isEmpty()) n = "AutoEq";
                ParametricEqHelper.Profile p = ParametricEqHelper.parseAutoEqText(
                        et.getText() != null ? et.getText().toString() : "", n);
                if (p == null) {
                    Toast.makeText(MainActivity.this, "Formato inválido: usa líneas «Filter N: ON PK Fc ... Hz Gain ... dB Q ...»", Toast.LENGTH_LONG).show();
                    return;
                }
                dlg.dismiss();
                applyParametricProfile(p);
                showParametricEqDialog();
            }
        });
        bot.addView(apply, makePillLp(1.4f, 0));
        box.addView(bot, bLp);
        showRoundedDialog(dlg, box);
    }

    private void showMultiQueueDialog() {
        // Primero guarda la posición exacta de la cola actual
        if (musicService != null) {
            MultiQueueManager.snapshotCurrent(this, musicService.getQueue(),
                    musicService.getCurrentIndex(), musicService.getCurrentPosition());
        }
        final List<MultiQueueManager.SavedQueue> queues = MultiQueueManager.loadAll(this);
        final long activeId = MultiQueueManager.getActiveId(this);

        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(18), dp(18), dp(14));
        box.setBackground(roundRect(cSurface, 18, cBorder, Math.max(1, dp(0.75f))));

        TextView t = new TextView(this);
        t.setText("📚 Múltiples colas simultáneas");
        t.setTextSize(18);
        t.setTypeface(null, Typeface.BOLD);
        t.setTextColor(cText);
        box.addView(t);

        TextView sub = new TextView(this);
        sub.setText("Cambia entre colas independientes (Principal, Gym, Viaje…) sin perder el segundo exacto en ninguna.");
        sub.setTextSize(12);
        sub.setTextColor(cTextMuted);
        sub.setPadding(0, dp(3), 0, dp(10));
        box.addView(sub);

        ScrollView sv = new ScrollView(this);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        for (final MultiQueueManager.SavedQueue q : queues) {
            boolean isActive = (q.id == activeId);
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.HORIZONTAL);
            card.setGravity(Gravity.CENTER_VERTICAL);
            card.setPadding(dp(12), dp(10), dp(10), dp(10));
            card.setBackground(roundRect(isActive ? cPrimarySoft : cBg, 12,
                    isActive ? cPrimary : cBorder, Math.max(1, dp(isActive ? 1.1f : 0.7f))));
            LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cLp.bottomMargin = dp(7);

            LinearLayout info = new LinearLayout(this);
            info.setOrientation(LinearLayout.VERTICAL);
            TextView qn = new TextView(this);
            qn.setText((isActive ? "● " : "○ ") + q.name);
            qn.setTextSize(14);
            qn.setTypeface(null, Typeface.BOLD);
            qn.setTextColor(isActive ? cPrimary : cText);
            info.addView(qn);

            String detail = q.songIds.size() + (q.songIds.size() == 1 ? " canción" : " canciones");
            if (!q.songIds.isEmpty()) {
                detail += " · Pista #" + (q.currentIndex + 1) + " · " + formatMs(q.posMs);
            }
            TextView qd = new TextView(this);
            qd.setText(detail);
            qd.setTextSize(11);
            qd.setTextColor(cTextMuted);
            info.addView(qd);

            info.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (q.id == activeId) {
                        dlg.dismiss();
                        return;
                    }
                    if (musicService != null) {
                        MultiQueueManager.snapshotCurrent(MainActivity.this,
                                musicService.getQueue(), musicService.getCurrentIndex(), musicService.getCurrentPosition());
                    }
                    MultiQueueManager.setActiveId(MainActivity.this, q.id);
                    List<Song> restored = new ArrayList<>();
                    for (Long sid : q.songIds) {
                        Song s = songById.get(sid);
                        if (s != null) restored.add(s);
                    }
                    if (musicService != null && !restored.isEmpty()) {
                        int safeIdx = Math.max(0, Math.min(restored.size() - 1, q.currentIndex));
                        musicService.playQueueAt(restored, safeIdx, q.posMs, true);
                        updateMiniPlayer();
                    }
                    dlg.dismiss();
                    Toast.makeText(MainActivity.this,
                            "Cola activa: «" + q.name + "»" + (restored.isEmpty() ? " (vacía)" : " ✓"),
                            Toast.LENGTH_SHORT).show();
                }
            });
            card.addView(info, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            if (queues.size() > 1) {
                TextView del = new TextView(this);
                del.setText("🗑");
                del.setTextSize(15);
                del.setPadding(dp(8), dp(4), dp(4), dp(4));
                del.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        MultiQueueManager.deleteQueue(MainActivity.this, q.id);
                        dlg.dismiss();
                        showMultiQueueDialog();
                    }
                });
                card.addView(del);
            }
            col.addView(card, cLp);
        }
        sv.addView(col);
        int maxH = Math.min((int) (getResources().getDisplayMetrics().heightPixels * 0.45f), dp(320));
        box.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, maxH));

        LinearLayout bot = new LinearLayout(this);
        bot.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bLp.topMargin = dp(10);

        TextView newBtn = makeSmallPill("+ Nueva cola (" + queues.size() + "/" + MultiQueueManager.MAX_QUEUES + ")", cPrimary, Color.WHITE);
        newBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (queues.size() >= MultiQueueManager.MAX_QUEUES) {
                    Toast.makeText(MainActivity.this, "Máximo " + MultiQueueManager.MAX_QUEUES + " colas guardadas", Toast.LENGTH_SHORT).show();
                    return;
                }
                final Dialog nd = new Dialog(MainActivity.this);
                nd.requestWindowFeature(Window.FEATURE_NO_TITLE);
                LinearLayout nb = new LinearLayout(MainActivity.this);
                nb.setOrientation(LinearLayout.VERTICAL);
                nb.setPadding(dp(18), dp(16), dp(18), dp(14));
                nb.setBackground(roundRect(cSurface, 18, cBorder, Math.max(1, dp(0.75f))));
                TextView nt = new TextView(MainActivity.this);
                nt.setText("Nueva cola independiente");
                nt.setTextSize(16);
                nt.setTypeface(null, Typeface.BOLD);
                nt.setTextColor(cText);
                nb.addView(nt);
                final EditText net = new EditText(MainActivity.this);
                net.setHint("Ej. Gym, Viaje, Trabajo…");
                net.setTextColor(cText);
                net.setHintTextColor(cTextMuted);
                net.setSingleLine(true);
                nb.addView(net);
                TextView saveMarked = makeSmallPill("Crear con canciones marcadas (" + markedIds.size() + ")", cPrimary, Color.WHITE);
                LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                slp.topMargin = dp(10);
                saveMarked.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        String n = net.getText() != null ? net.getText().toString().trim() : "";
                        if (n.isEmpty()) n = "Cola " + (queues.size() + 1);
                        MultiQueueManager.createQueue(MainActivity.this, n, getMarkedSongs());
                        nd.dismiss();
                        dlg.dismiss();
                        showMultiQueueDialog();
                    }
                });
                nb.addView(saveMarked, slp);
                TextView saveAll = makeSmallPill("Crear copiando la cola actual", cGreenSoft, cGreen);
                LinearLayout.LayoutParams slp2 = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                slp2.topMargin = dp(6);
                saveAll.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        String n = net.getText() != null ? net.getText().toString().trim() : "";
                        if (n.isEmpty()) n = "Cola " + (queues.size() + 1);
                        List<Song> seed = musicService != null ? musicService.getQueue() : new ArrayList<Song>();
                        MultiQueueManager.createQueue(MainActivity.this, n, seed);
                        nd.dismiss();
                        dlg.dismiss();
                        showMultiQueueDialog();
                    }
                });
                nb.addView(saveAll, slp2);
                showRoundedDialog(nd, nb);
            }
        });
        bot.addView(newBtn, makePillLp(1.4f, dp(6)));

        TextView close = makeSmallPill("Cerrar", cSurfaceAlt, cTextMuted);
        close.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); }
        });
        bot.addView(close, makePillLp(0.8f, 0));
        box.addView(bot, bLp);

        showRoundedDialog(dlg, box);
    }

    // ---- v3.6 (Bloque 6): Modo DJ / Cabina de Pedidos y Karaoke ----
    private void openDjModeDialog() {
        if (djModeDialog != null && djModeDialog.isShowing()) return;
        djRequests = DjRequest.load(this, songById);
        djLoadedSongId = -1L;
        djActiveLyricIdx = -1;
        djActiveLyrics = null;
        djLyricLineViews.clear();

        djModeDialog = new Dialog(this, android.R.style.Theme_DeviceDefault_NoActionBar);
        Window dw = djModeDialog.getWindow();
        if (dw != null) {
            dw.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            if (Build.VERSION.SDK_INT >= 21) {
                dw.setStatusBarColor(Color.parseColor("#090C12"));
                dw.setNavigationBarColor(Color.parseColor("#0D1118"));
            }
        }
        djModeDialog.setOnDismissListener(new android.content.DialogInterface.OnDismissListener() {
            @Override public void onDismiss(android.content.DialogInterface dialog) {
                DjRequest.save(MainActivity.this, djRequests);
                djModeDialog = null;
            }
        });

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor("#090C12"));

        // 1) Barra superior compacta
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(dp(12), dp(12), dp(12), dp(8));

        TextView closeBtn = new TextView(this);
        closeBtn.setText("← Salir");
        closeBtn.setTextSize(13);
        closeBtn.setTypeface(null, Typeface.BOLD);
        closeBtn.setTextColor(Color.parseColor("#E6EDF3"));
        closeBtn.setPadding(dp(12), dp(7), dp(12), dp(7));
        closeBtn.setBackground(roundRect(Color.parseColor("#161B22"), 16, Color.parseColor("#2A3342"), Math.max(1, dp(0.75f))));
        closeBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { if (djModeDialog != null) djModeDialog.dismiss(); }
        });
        topBar.addView(closeBtn);

        TextView liveBadge = new TextView(this);
        liveBadge.setText("● MODO DJ");
        liveBadge.setTextSize(12);
        liveBadge.setTypeface(null, Typeface.BOLD);
        liveBadge.setTextColor(Color.parseColor("#81C995"));
        liveBadge.setGravity(Gravity.CENTER);
        topBar.addView(liveBadge, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView addTopBtn = new TextView(this);
        addTopBtn.setText("+ Pedido");
        addTopBtn.setTextSize(13);
        addTopBtn.setTypeface(null, Typeface.BOLD);
        addTopBtn.setTextColor(Color.WHITE);
        addTopBtn.setPadding(dp(13), dp(7), dp(13), dp(7));
        addTopBtn.setBackground(roundRect(Color.parseColor("#1A73E8"), 16, 0, 0));
        addTopBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showAddDjRequestPicker(); }
        });
        topBar.addView(addTopBtn);
        root.addView(topBar);

        // 2) Escenario principal: Carátula grande + Título y Artista en letras grandes + SeekBar
        LinearLayout headerCard = new LinearLayout(this);
        headerCard.setOrientation(LinearLayout.VERTICAL);
        headerCard.setPadding(dp(14), dp(12), dp(14), dp(10));
        headerCard.setBackground(roundRect(Color.parseColor("#121721"), 18, Color.parseColor("#242D3B"), Math.max(1, dp(0.75f))));
        LinearLayout.LayoutParams hLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hLp.leftMargin = dp(12);
        hLp.rightMargin = dp(12);

        LinearLayout infoRow = new LinearLayout(this);
        infoRow.setOrientation(LinearLayout.HORIZONTAL);
        infoRow.setGravity(Gravity.CENTER_VERTICAL);

        FrameLayout artFrame = new FrameLayout(this);
        artFrame.setBackground(roundRect(Color.parseColor("#1A2230"), 14, Color.parseColor("#2E3A4C"), Math.max(1, dp(0.75f))));
        if (Build.VERSION.SDK_INT >= 21) {
            artFrame.setOutlineProvider(android.view.ViewOutlineProvider.BACKGROUND);
            artFrame.setClipToOutline(true);
        }
        djFallbackIcon = new TextView(this);
        djFallbackIcon.setText("♪");
        djFallbackIcon.setTextSize(38);
        djFallbackIcon.setTextColor(Color.parseColor("#6E7B8B"));
        djFallbackIcon.setGravity(Gravity.CENTER);
        artFrame.addView(djFallbackIcon, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        djArtImage = new ImageView(this);
        djArtImage.setScaleType(ImageView.ScaleType.CENTER_CROP);
        djArtImage.setVisibility(View.GONE);
        artFrame.addView(djArtImage, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout.LayoutParams artLp = new LinearLayout.LayoutParams(dp(96), dp(96));
        artLp.rightMargin = dp(12);
        infoRow.addView(artFrame, artLp);

        LinearLayout textCol = new LinearLayout(this);
        textCol.setOrientation(LinearLayout.VERTICAL);

        djTitle = new TextView(this);
        djTitle.setText("Sin canción activa");
        djTitle.setTextSize(20);
        djTitle.setTypeface(null, Typeface.BOLD);
        djTitle.setTextColor(Color.WHITE);
        djTitle.setMaxLines(2);
        djTitle.setEllipsize(TextUtils.TruncateAt.END);
        textCol.addView(djTitle);

        djArtist = new TextView(this);
        djArtist.setText("Pulsa ▶ o agrega un pedido");
        djArtist.setTextSize(14);
        djArtist.setTextColor(Color.parseColor("#9BA7B4"));
        djArtist.setMaxLines(1);
        djArtist.setEllipsize(TextUtils.TruncateAt.END);
        djArtist.setPadding(0, dp(3), 0, dp(6));
        textCol.addView(djArtist);

        djTime = new TextView(this);
        djTime.setText("0:00  /  0:00");
        djTime.setTextSize(13);
        djTime.setTypeface(null, Typeface.BOLD);
        djTime.setTextColor(Color.parseColor("#81C995"));
        textCol.addView(djTime);

        infoRow.addView(textCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        headerCard.addView(infoRow);

        djSeekBar = new SeekBar(this);
        djSeekBar.setPadding(dp(4), dp(8), dp(4), dp(2));
        if (Build.VERSION.SDK_INT >= 21) {
            djSeekBar.setProgressTintList(android.content.res.ColorStateList.valueOf(Color.parseColor("#1A73E8")));
            djSeekBar.setThumbTintList(android.content.res.ColorStateList.valueOf(Color.parseColor("#81C995")));
            djSeekBar.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(Color.parseColor("#2A3342")));
        }
        djSeekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (fromUser && djTime != null && musicService != null) {
                    djTime.setText(formatMs(progress) + "  /  " + formatMs(Math.max(0, musicService.getDuration())));
                }
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) { djSeeking = true; }
            @Override public void onStopTrackingTouch(SeekBar seekBar) {
                djSeeking = false;
                if (musicService != null) musicService.seekTo(seekBar.getProgress());
            }
        });
        headerCard.addView(djSeekBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(headerCard, hLp);

        // 3) Chips rápidos para elegir vista: Ambos | Solo letra | Solo pedidos
        LinearLayout modeRow = new LinearLayout(this);
        modeRow.setOrientation(LinearLayout.HORIZONTAL);
        modeRow.setPadding(dp(12), dp(8), dp(12), dp(6));
        final TextView[] modeChips = new TextView[3];
        String[] modeLabels = new String[]{"Ambos", "Solo letra", "Solo pedidos"};
        for (int i = 0; i < 3; i++) {
            final int m = i;
            TextView ch = new TextView(this);
            ch.setText(modeLabels[i]);
            ch.setTextSize(12);
            ch.setTypeface(null, Typeface.BOLD);
            ch.setGravity(Gravity.CENTER);
            ch.setPadding(dp(8), dp(6), dp(8), dp(6));
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i < 2) clp.rightMargin = dp(6);
            modeChips[i] = ch;
            ch.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    djSplitMode = m;
                    applyDjSplitLayout(modeChips);
                }
            });
            modeRow.addView(ch, clp);
        }
        root.addView(modeRow);

        // 4) Área central flexible (weight=1): Letra sincronizada + Cola de pedidos (NUNCA tapada por botones)
        LinearLayout stageMid = new LinearLayout(this);
        stageMid.setOrientation(LinearLayout.VERTICAL);
        stageMid.setPadding(dp(12), 0, dp(12), dp(6));

        // 4A) Tarjeta de Letra sincronizada en vivo
        LinearLayout lyrCard = new LinearLayout(this);
        lyrCard.setOrientation(LinearLayout.VERTICAL);
        lyrCard.setPadding(dp(12), dp(8), dp(12), dp(8));
        lyrCard.setBackground(roundRect(Color.parseColor("#121721"), 16, Color.parseColor("#242D3B"), Math.max(1, dp(0.75f))));
        djLyricsCard = lyrCard;

        LinearLayout lyrHdr = new LinearLayout(this);
        lyrHdr.setOrientation(LinearLayout.HORIZONTAL);
        lyrHdr.setGravity(Gravity.CENTER_VERTICAL);
        TextView lyrTitle = new TextView(this);
        lyrTitle.setText("🎤 Letra sincronizada");
        lyrTitle.setTextSize(12);
        lyrTitle.setTypeface(null, Typeface.BOLD);
        lyrTitle.setTextColor(Color.parseColor("#81C995"));
        lyrHdr.addView(lyrTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView fetchLyrBtn = new TextView(this);
        fetchLyrBtn.setText("🌐 Buscar letra");
        fetchLyrBtn.setTextSize(11);
        fetchLyrBtn.setTypeface(null, Typeface.BOLD);
        fetchLyrBtn.setTextColor(Color.parseColor("#90CAF9"));
        fetchLyrBtn.setPadding(dp(8), dp(4), dp(8), dp(4));
        fetchLyrBtn.setBackground(roundRect(Color.parseColor("#192638"), 10, Color.parseColor("#2C4563"), Math.max(1, dp(0.6f))));
        fetchLyrBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (musicService != null && musicService.getCurrentSong() != null) {
                    fetchDjLyricsOnline(musicService.getCurrentSong());
                }
            }
        });
        lyrHdr.addView(fetchLyrBtn);
        lyrCard.addView(lyrHdr);

        djLyricsScroll = new ScrollView(this);
        djLyricsContainer = new LinearLayout(this);
        djLyricsContainer.setOrientation(LinearLayout.VERTICAL);
        djLyricsContainer.setPadding(0, dp(6), 0, dp(6));
        djLyricsScroll.addView(djLyricsContainer);
        lyrCard.addView(djLyricsScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout.LayoutParams lcLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        lcLp.bottomMargin = dp(8);
        stageMid.addView(lyrCard, lcLp);

        // 4B) Tarjeta de Cola de Pedidos (arrastrable ≡ + marcar ✓ Ya sonó)
        LinearLayout reqCard = new LinearLayout(this);
        reqCard.setOrientation(LinearLayout.VERTICAL);
        reqCard.setPadding(dp(12), dp(8), dp(12), dp(8));
        reqCard.setBackground(roundRect(Color.parseColor("#121721"), 16, Color.parseColor("#242D3B"), Math.max(1, dp(0.75f))));
        djRequestsCard = reqCard;

        LinearLayout reqHdr = new LinearLayout(this);
        reqHdr.setOrientation(LinearLayout.HORIZONTAL);
        reqHdr.setGravity(Gravity.CENTER_VERTICAL);
        reqHdr.setPadding(0, 0, 0, dp(6));

        djReqCountTv = new TextView(this);
        djReqCountTv.setText("🎵 Pedidos (0)");
        djReqCountTv.setTextSize(12);
        djReqCountTv.setTypeface(null, Typeface.BOLD);
        djReqCountTv.setTextColor(Color.parseColor("#F6AD55"));
        reqHdr.addView(djReqCountTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        djAutoPlayBtn = new TextView(this);
        djAutoPlayBtn.setTextSize(11);
        djAutoPlayBtn.setTypeface(null, Typeface.BOLD);
        djAutoPlayBtn.setPadding(dp(8), dp(4), dp(8), dp(4));
        LinearLayout.LayoutParams apLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        apLp.rightMargin = dp(6);
        djAutoPlayBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean next = !DjRequest.isAutoPlayRequests(MainActivity.this);
                DjRequest.setAutoPlayRequests(MainActivity.this, next);
                refreshDjAutoPlayChip();
                if (next) syncDjRequestsToPlaybackQueue();
            }
        });
        reqHdr.addView(djAutoPlayBtn, apLp);

        TextView clearPlayedBtn = new TextView(this);
        clearPlayedBtn.setText("Limpiar ✓");
        clearPlayedBtn.setTextSize(11);
        clearPlayedBtn.setTypeface(null, Typeface.BOLD);
        clearPlayedBtn.setTextColor(Color.parseColor("#9BA7B4"));
        clearPlayedBtn.setPadding(dp(8), dp(4), dp(8), dp(4));
        clearPlayedBtn.setBackground(roundRect(Color.parseColor("#1C222D"), 10, Color.parseColor("#2E3746"), Math.max(1, dp(0.6f))));
        clearPlayedBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                int removed = 0;
                for (int i = djRequests.size() - 1; i >= 0; i--) {
                    if (djRequests.get(i).played) {
                        djRequests.remove(i);
                        removed++;
                    }
                }
                if (removed > 0) {
                    DjRequest.save(MainActivity.this, djRequests);
                    renderDjRequestsList();
                    Toast.makeText(MainActivity.this, removed + " pedido(s) ya sonados limpiados", Toast.LENGTH_SHORT).show();
                } else {
                    Toast.makeText(MainActivity.this, "No hay pedidos marcados como sonados", Toast.LENGTH_SHORT).show();
                }
            }
        });
        reqHdr.addView(clearPlayedBtn);
        reqCard.addView(reqHdr);

        djMainScroll = new ScrollView(this);
        djRequestsContainer = new LinearLayout(this);
        djRequestsContainer.setOrientation(LinearLayout.VERTICAL);
        djMainScroll.addView(djRequestsContainer);
        reqCard.addView(djMainScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        stageMid.addView(reqCard, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1.15f));

        root.addView(stageMid, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // 5) Barra inferior FIJA con botones gigantes (NUNCA tapan la carátula ni la letra)
        LinearLayout ctrlBar = new LinearLayout(this);
        ctrlBar.setOrientation(LinearLayout.HORIZONTAL);
        ctrlBar.setGravity(Gravity.CENTER_VERTICAL);
        ctrlBar.setPadding(dp(12), dp(10), dp(12), dp(14));
        ctrlBar.setBackgroundColor(Color.parseColor("#0D1118"));

        TextView prevBtn = makeDjGiantBtn("⏮\nAnterior", Color.parseColor("#1A222E"), Color.WHITE);
        prevBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (musicService != null) musicService.playPrevious();
                updatePlayerProgress();
            }
        });
        LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(0, dp(72), 1f);
        pLp.rightMargin = dp(8);
        ctrlBar.addView(prevBtn, pLp);

        djPlayBtn = makeDjGiantBtn("⏸  Pausa", Color.parseColor("#1A73E8"), Color.WHITE);
        djPlayBtn.setTextSize(19);
        djPlayBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (musicService != null) {
                    if (musicService.getCurrentSong() == null && !djRequests.isEmpty()) {
                        playDjRequestAt(0);
                    } else {
                        musicService.togglePlayPause();
                    }
                }
                updatePlayerProgress();
            }
        });
        LinearLayout.LayoutParams ppLp = new LinearLayout.LayoutParams(0, dp(72), 1.65f);
        ppLp.rightMargin = dp(8);
        ctrlBar.addView(djPlayBtn, ppLp);

        TextView nextBtn = makeDjGiantBtn("⏭\nSiguiente", Color.parseColor("#1A222E"), Color.WHITE);
        nextBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                playNextFromDjMode();
            }
        });
        ctrlBar.addView(nextBtn, new LinearLayout.LayoutParams(0, dp(72), 1f));
        root.addView(ctrlBar);

        applyDjSplitLayout(modeChips);
        refreshDjAutoPlayChip();
        renderDjRequestsList();
        if (DjRequest.isAutoPlayRequests(this)) {
            syncDjRequestsToPlaybackQueue();
        }

        djModeDialog.setContentView(root);
        djModeDialog.show();
        updatePlayerProgress();
    }

    private TextView makeDjGiantBtn(String text, int bg, int fg) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(13);
        tv.setTypeface(null, Typeface.BOLD);
        tv.setTextColor(fg);
        tv.setGravity(Gravity.CENTER);
        tv.setBackground(roundRect(bg, 18, Color.parseColor("#303B4D"), Math.max(1, dp(0.9f))));
        return tv;
    }

    private void applyDjSplitLayout(TextView[] modeChips) {
        for (int i = 0; i < modeChips.length; i++) {
            boolean sel = (djSplitMode == i);
            modeChips[i].setTextColor(sel ? Color.WHITE : Color.parseColor("#9BA7B4"));
            modeChips[i].setBackground(roundRect(sel ? Color.parseColor("#1A73E8") : Color.parseColor("#141923"),
                    12, sel ? Color.parseColor("#1A73E8") : Color.parseColor("#242D3B"), Math.max(1, dp(0.6f))));
        }
        if (djLyricsCard != null) {
            djLyricsCard.setVisibility(djSplitMode == 2 ? View.GONE : View.VISIBLE);
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) djLyricsCard.getLayoutParams();
            lp.weight = (djSplitMode == 1) ? 1f : 1f;
            djLyricsCard.setLayoutParams(lp);
        }
        if (djRequestsCard != null) {
            djRequestsCard.setVisibility(djSplitMode == 1 ? View.GONE : View.VISIBLE);
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) djRequestsCard.getLayoutParams();
            lp.weight = (djSplitMode == 2) ? 1f : 1.15f;
            djRequestsCard.setLayoutParams(lp);
        }
    }

    private void refreshDjAutoPlayChip() {
        if (djAutoPlayBtn == null) return;
        boolean on = DjRequest.isAutoPlayRequests(this);
        djAutoPlayBtn.setText(on ? "Auto: ON" : "Auto: OFF");
        djAutoPlayBtn.setTextColor(on ? Color.parseColor("#81C995") : Color.parseColor("#9BA7B4"));
        djAutoPlayBtn.setBackground(roundRect(on ? Color.parseColor("#1D3D2B") : Color.parseColor("#1C222D"),
                10, on ? Color.parseColor("#2E5E42") : Color.parseColor("#2E3746"), Math.max(1, dp(0.6f))));
    }

    private void updateDjModeContent(Song cur, int posMs, int durMs, String posText, String durText) {
        if (djModeDialog == null || !djModeDialog.isShowing() || musicService == null) return;
        if (cur == null) return;

        if (djTitle != null) djTitle.setText(cur.title);
        if (djArtist != null) djArtist.setText(cur.artist + (cur.album != null && !cur.album.isEmpty() ? " · " + cur.album : ""));
        if (djTime != null && !djSeeking) djTime.setText(posText + "  /  " + durText);
        if (djSeekBar != null && !djSeeking) {
            djSeekBar.setMax(Math.max(1, durMs));
            djSeekBar.setProgress(posMs);
        }
        if (djPlayBtn != null) {
            boolean p = musicService.isPlaying();
            djPlayBtn.setText(p ? "⏸  Pausa" : "▶  Sonar");
        }

        // Cambió de canción: actualiza carátula, carga letra y marca automáticamente el primer pedido pendiente coincidente
        if (cur.id != djLoadedSongId) {
            djLoadedSongId = cur.id;
            djActiveLyricIdx = -1;
            loadDjArtwork(cur);
            loadDjLyricsForSong(cur);
            boolean autoMarked = false;
            for (DjRequest r : djRequests) {
                if (!r.played && r.songId == cur.id) {
                    r.played = true;
                    autoMarked = true;
                    break;
                }
            }
            if (autoMarked) {
                DjRequest.save(this, djRequests);
                renderDjRequestsList();
            }
        }

        // Resaltado y auto-scroll en vivo de la letra sincronizada (respeta ajuste fino ms + karaoke palabra)
        if (djActiveLyrics != null && djActiveLyrics.synced && !djLyricLineViews.isEmpty()) {
            long adjusted = Math.max(0L, posMs + prefs.getLyricsOffsetMs(cur.id));
            int idx = LyricsParser.findActiveLineIndex(djActiveLyrics.lines, adjusted);
            if (idx != djActiveLyricIdx && idx >= 0 && idx < djLyricLineViews.size()) {
                if (djActiveLyricIdx >= 0 && djActiveLyricIdx < djLyricLineViews.size()) {
                    TextView prev = djLyricLineViews.get(djActiveLyricIdx);
                    LyricsParser.Line pl = djActiveLyrics.lines.get(djActiveLyricIdx);
                    prev.setText(pl.text == null || pl.text.trim().isEmpty() ? "♪" : pl.text);
                    prev.setTextColor(Color.parseColor("#8C98A8"));
                    prev.setTextSize(14);
                    prev.setTypeface(null, Typeface.NORMAL);
                }
                TextView curr = djLyricLineViews.get(idx);
                curr.setTextColor(Color.parseColor("#81C995"));
                curr.setTextSize(17);
                curr.setTypeface(null, Typeface.BOLD);
                djActiveLyricIdx = idx;
                if (djLyricsScroll != null) {
                    final View target = curr;
                    djLyricsScroll.post(new Runnable() {
                        @Override public void run() {
                            if (djLyricsScroll == null) return;
                            int y = target.getTop() - (djLyricsScroll.getHeight() / 2) + (target.getHeight() / 2);
                            djLyricsScroll.smoothScrollTo(0, Math.max(0, y));
                        }
                    });
                }
            }
            if (idx >= 0 && idx < djActiveLyrics.lines.size() && idx < djLyricLineViews.size()) {
                LyricsParser.Line curLine = djActiveLyrics.lines.get(idx);
                if (curLine.words != null && !curLine.words.isEmpty()) {
                    applyKaraokeSpan(djLyricLineViews.get(idx), curLine, adjusted, false,
                            Color.parseColor("#81C995"), Color.WHITE, Color.parseColor("#6E7B8B"));
                }
            }
        }
    }

    private void loadDjArtwork(final Song s) {
        if (djArtImage == null || djFallbackIcon == null) return;
        android.graphics.Bitmap exactHd = ArtworkLoader.getExactCached(s, ArtworkLoader.BUCKET_LARGE);
        if (exactHd != null) {
            djArtImage.setImageBitmap(exactHd);
            djArtImage.setVisibility(View.VISIBLE);
            djFallbackIcon.setVisibility(View.GONE);
            return;
        }
        android.graphics.Bitmap thumb = ArtworkLoader.getCached(s, ArtworkLoader.BUCKET_SMALL);
        if (thumb != null) {
            djArtImage.setImageBitmap(thumb);
            djArtImage.setVisibility(View.VISIBLE);
            djFallbackIcon.setVisibility(View.GONE);
        } else {
            djArtImage.setVisibility(View.GONE);
            djFallbackIcon.setVisibility(View.VISIBLE);
        }
        ArtworkLoader.loadInto(this, s, ArtworkLoader.BUCKET_LARGE, true, djArtImage, new ArtworkLoader.Callback() {
            @Override public void onLoaded(android.graphics.Bitmap bmp) {
                if (djModeDialog == null || !djModeDialog.isShowing() || djLoadedSongId != s.id) return;
                if (bmp != null) {
                    djArtImage.setImageBitmap(bmp);
                    djArtImage.setVisibility(View.VISIBLE);
                    djFallbackIcon.setVisibility(View.GONE);
                }
            }
        });
    }

    private void loadDjLyricsForSong(final Song s) {
        if (djLyricsContainer == null) return;
        djLyricsContainer.removeAllViews();
        djLyricLineViews.clear();
        djActiveLyrics = null;
        djActiveLyricIdx = -1;

        LyricsParser.Result cached = manualLyricsCache.get(s.id);
        if (cached != null && !cached.lines.isEmpty()) {
            renderDjLyrics(s, cached);
            return;
        }

        TextView msg = new TextView(this);
        msg.setText("Cargando letra…");
        msg.setTextSize(13);
        msg.setTextColor(Color.parseColor("#8C98A8"));
        msg.setGravity(Gravity.CENTER);
        msg.setPadding(dp(8), dp(16), dp(8), dp(16));
        djLyricsContainer.addView(msg);

        new Thread(new Runnable() {
            @Override public void run() {
                final LyricsStore.Resolved res = LyricsStore.resolveLocal(MainActivity.this, s);
                final LyricsParser.Result loaded = res != null ? res.result : null;
                if (res != null && loaded != null) {
                    manualLyricsCache.put(s.id, loaded);
                    rawLyricsTextCache.put(s.id, res.rawText);
                }
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (djModeDialog == null || !djModeDialog.isShowing() || djLoadedSongId != s.id) return;
                        if (loaded != null && !loaded.lines.isEmpty()) {
                            renderDjLyrics(s, loaded);
                        } else {
                            djLyricsContainer.removeAllViews();
                            TextView empty = new TextView(MainActivity.this);
                            empty.setText("Sin letra guardada todavía.\nToca «🌐 Buscar letra» arriba para bajarla al instante.");
                            empty.setTextSize(13);
                            empty.setTextColor(Color.parseColor("#8C98A8"));
                            empty.setGravity(Gravity.CENTER);
                            empty.setPadding(dp(12), dp(18), dp(12), dp(18));
                            djLyricsContainer.addView(empty);
                        }
                    }
                });
            }
        }).start();
    }

    private void fetchDjLyricsOnline(final Song s) {
        if (djLyricsLoading) return;
        djLyricsLoading = true;
        Toast.makeText(this, "Buscando la mejor versión para «" + s.title + "»…", Toast.LENGTH_SHORT).show();
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    final LrclibClient.LrcResponse resp = LrclibClient.fetchForSong(s);
                    final String chosen = resp != null ? resp.bestText() : "";
                    final LyricsParser.Result parsed = (chosen != null && !chosen.trim().isEmpty())
                            ? LyricsParser.parseLrcText(chosen, "Automática (LRCLIB)") : null;
                    if (parsed != null && !parsed.lines.isEmpty() && resp != null) {
                        LyricsStore.save(MainActivity.this, s.id, chosen, LyricsStore.ORIGIN_AUTO, resp.matchSummary);
                        manualLyricsCache.put(s.id, parsed);
                        rawLyricsTextCache.put(s.id, chosen);
                        indexLyricsResult(s.id, parsed);
                    }
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            djLyricsLoading = false;
                            if (djModeDialog == null || !djModeDialog.isShowing() || djLoadedSongId != s.id) return;
                            if (parsed != null && !parsed.lines.isEmpty()) {
                                renderDjLyrics(s, parsed);
                                Toast.makeText(MainActivity.this,
                                        resp != null && !resp.matchSummary.isEmpty()
                                                ? "Elegida: " + resp.matchSummary
                                                : "Letra descargada ✓",
                                        Toast.LENGTH_LONG).show();
                            } else {
                                Toast.makeText(MainActivity.this, "No se encontró letra para esta canción", Toast.LENGTH_SHORT).show();
                            }
                        }
                    });
                } catch (final Exception e) {
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            djLyricsLoading = false;
                            Toast.makeText(MainActivity.this, "Sin conexión para buscar letra", Toast.LENGTH_SHORT).show();
                        }
                    });
                }
            }
        }).start();
    }

    private void renderDjLyrics(final Song s, LyricsParser.Result loaded) {
        if (djLyricsContainer == null) return;
        djLyricsContainer.removeAllViews();
        djLyricLineViews.clear();
        djActiveLyrics = loaded;
        djActiveLyricIdx = -1;

        for (final LyricsParser.Line line : loaded.lines) {
            TextView tv = new TextView(this);
            tv.setText(line.text == null || line.text.trim().isEmpty() ? "♪" : line.text);
            tv.setTextSize(14);
            tv.setTextColor(Color.parseColor("#8C98A8"));
            tv.setGravity(Gravity.CENTER_HORIZONTAL);
            tv.setPadding(dp(8), dp(6), dp(8), dp(6));
            if (line.timeMs >= 0) {
                tv.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        if (musicService != null && musicService.getCurrentSong() != null
                                && musicService.getCurrentSong().id == s.id) {
                            musicService.seekTo((int) line.timeMs);
                        }
                    }
                });
            }
            djLyricLineViews.add(tv);
            djLyricsContainer.addView(tv);
        }
        // Añade espacio final para centrar bien la última línea
        View spacer = new View(this);
        djLyricsContainer.addView(spacer, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(64)));
    }

    private void renderDjRequestsList() {
        if (djRequestsContainer == null) return;
        djRequestsContainer.removeAllViews();

        int pending = 0;
        for (DjRequest r : djRequests) {
            if (!r.played) pending++;
        }
        if (djReqCountTv != null) {
            djReqCountTv.setText("🎵 Pedidos · " + pending + " pend. / " + djRequests.size() + " total");
        }

        if (djRequests.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("La cola de pedidos está vacía.\nToca «+ Pedido» arriba para agregar canciones sin cortar la que suena.");
            empty.setTextSize(12);
            empty.setTextColor(Color.parseColor("#8C98A8"));
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(dp(12), dp(20), dp(12), dp(20));
            djRequestsContainer.addView(empty);
            return;
        }

        for (int i = 0; i < djRequests.size(); i++) {
            final DjRequest req = djRequests.get(i);
            final Song sg = songById.get(req.songId);
            if (sg == null) continue;

            final LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(8), dp(8), dp(6), dp(8));
            int rowBg = req.played ? Color.parseColor("#111A16") : Color.parseColor("#18202C");
            int rowBd = req.played ? Color.parseColor("#244432") : Color.parseColor("#273244");
            row.setBackground(roundRect(rowBg, 12, rowBd, Math.max(1, dp(0.6f))));
            LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rLp.bottomMargin = dp(6);
            row.setTag(req);

            // Tirador para arrastrar y reordenar (≡)
            TextView dragHandle = new TextView(this);
            dragHandle.setText("≡");
            dragHandle.setTextSize(20);
            dragHandle.setTypeface(null, Typeface.BOLD);
            dragHandle.setTextColor(Color.parseColor("#7D8A99"));
            dragHandle.setGravity(Gravity.CENTER);
            dragHandle.setPadding(dp(8), dp(4), dp(8), dp(4));
            attachDjDragListener(dragHandle, row, req);
            row.addView(dragHandle);

            // Botón marcar / desmarcar como "Ya sonó"
            TextView playedBtn = new TextView(this);
            playedBtn.setText(req.played ? "✓" : "○");
            playedBtn.setTextSize(15);
            playedBtn.setTypeface(null, Typeface.BOLD);
            playedBtn.setTextColor(req.played ? Color.parseColor("#81C995") : Color.parseColor("#F6AD55"));
            playedBtn.setGravity(Gravity.CENTER);
            playedBtn.setPadding(dp(7), dp(4), dp(7), dp(4));
            playedBtn.setContentDescription("Marcar como ya sonó");
            playedBtn.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    req.played = !req.played;
                    DjRequest.save(MainActivity.this, djRequests);
                    renderDjRequestsList();
                    if (DjRequest.isAutoPlayRequests(MainActivity.this)) syncDjRequestsToPlaybackQueue();
                }
            });
            row.addView(playedBtn);

            // Título + artista + quién la pidió (tocar reproduce de una vez)
            LinearLayout info = new LinearLayout(this);
            info.setOrientation(LinearLayout.VERTICAL);
            info.setPadding(dp(4), 0, dp(4), 0);
            TextView tTv = new TextView(this);
            tTv.setText(sg.title);
            tTv.setTextSize(13);
            tTv.setTypeface(null, Typeface.BOLD);
            tTv.setTextColor(req.played ? Color.parseColor("#81C995") : Color.WHITE);
            tTv.setMaxLines(1);
            tTv.setEllipsize(TextUtils.TruncateAt.END);
            info.addView(tTv);

            String subTxt = sg.artist;
            if (req.requester != null && !req.requester.isEmpty()) {
                subTxt = "🎤 " + req.requester + " · " + sg.artist;
            }
            if (req.played) {
                subTxt = "✓ Ya sonó · " + subTxt;
            }
            TextView sTv = new TextView(this);
            sTv.setText(subTxt);
            sTv.setTextSize(11);
            sTv.setTextColor(req.played ? Color.parseColor("#5C9972") : Color.parseColor("#9BA7B4"));
            sTv.setMaxLines(1);
            sTv.setEllipsize(TextUtils.TruncateAt.END);
            info.addView(sTv);

            info.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    int idx = djRequests.indexOf(req);
                    if (idx >= 0) playDjRequestAt(idx);
                }
            });
            row.addView(info, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            // Botón quitar pedido
            TextView rmBtn = new TextView(this);
            rmBtn.setText("✕");
            rmBtn.setTextSize(14);
            rmBtn.setTextColor(Color.parseColor("#9BA7B4"));
            rmBtn.setPadding(dp(8), dp(6), dp(8), dp(6));
            rmBtn.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    djRequests.remove(req);
                    DjRequest.save(MainActivity.this, djRequests);
                    renderDjRequestsList();
                    if (DjRequest.isAutoPlayRequests(MainActivity.this)) syncDjRequestsToPlaybackQueue();
                }
            });
            row.addView(rmBtn);

            djRequestsContainer.addView(row, rLp);
        }
    }

    private void attachDjDragListener(final View handle, final LinearLayout row, final DjRequest req) {
        final float[] lastY = new float[1];
        handle.setOnTouchListener(new View.OnTouchListener() {
            @Override public boolean onTouch(View v, android.view.MotionEvent ev) {
                if (djMainScroll == null || djRequestsContainer == null) return false;
                int action = ev.getActionMasked();
                if (action == android.view.MotionEvent.ACTION_DOWN) {
                    djMainScroll.requestDisallowInterceptTouchEvent(true);
                    lastY[0] = ev.getRawY();
                    row.setBackground(roundRect(Color.parseColor("#21344D"), 12, Color.parseColor("#1A73E8"), Math.max(1, dp(1.2f))));
                    if (Build.VERSION.SDK_INT >= 21) row.setElevation(dp(6));
                    return true;
                } else if (action == android.view.MotionEvent.ACTION_MOVE) {
                    float dy = ev.getRawY() - lastY[0];
                    int threshold = Math.max(dp(44), row.getHeight());
                    int idx = djRequests.indexOf(req);
                    if (idx < 0) return true;
                    if (dy > threshold && idx < djRequests.size() - 1) {
                        djRequests.remove(idx);
                        djRequests.add(idx + 1, req);
                        djRequestsContainer.removeView(row);
                        djRequestsContainer.addView(row, idx + 1);
                        lastY[0] = ev.getRawY();
                    } else if (dy < -threshold && idx > 0) {
                        djRequests.remove(idx);
                        djRequests.add(idx - 1, req);
                        djRequestsContainer.removeView(row);
                        djRequestsContainer.addView(row, idx - 1);
                        lastY[0] = ev.getRawY();
                    }
                    return true;
                } else if (action == android.view.MotionEvent.ACTION_UP || action == android.view.MotionEvent.ACTION_CANCEL) {
                    djMainScroll.requestDisallowInterceptTouchEvent(false);
                    if (Build.VERSION.SDK_INT >= 21) row.setElevation(0);
                    DjRequest.save(MainActivity.this, djRequests);
                    renderDjRequestsList();
                    if (DjRequest.isAutoPlayRequests(MainActivity.this)) syncDjRequestsToPlaybackQueue();
                    return true;
                }
                return false;
            }
        });
    }

    private void playDjRequestAt(int index) {
        if (musicService == null || index < 0 || index >= djRequests.size()) return;
        DjRequest req = djRequests.get(index);
        Song sg = songById.get(req.songId);
        if (sg == null) {
            Toast.makeText(this, "No se encontró el archivo de esta canción", Toast.LENGTH_SHORT).show();
            return;
        }
        req.played = true;
        DjRequest.save(this, djRequests);
        List<Song> queueToPlay = new ArrayList<>();
        queueToPlay.add(sg);
        if (DjRequest.isAutoPlayRequests(this)) {
            for (DjRequest other : djRequests) {
                if (!other.played && other != req) {
                    Song os = songById.get(other.songId);
                    if (os != null && os.id != sg.id) queueToPlay.add(os);
                }
            }
        }
        musicService.playQueue(queueToPlay, 0);
        renderDjRequestsList();
        updatePlayerProgress();
    }

    private void playNextFromDjMode() {
        if (musicService == null) return;
        if (DjRequest.isAutoPlayRequests(this)) {
            for (int i = 0; i < djRequests.size(); i++) {
                if (!djRequests.get(i).played) {
                    playDjRequestAt(i);
                    return;
                }
            }
        }
        musicService.playNext(false);
        updatePlayerProgress();
    }

    private void syncDjRequestsToPlaybackQueue() {
        if (musicService == null || djModeDialog == null || !djModeDialog.isShowing()) return;
        List<Song> pendingSongs = new ArrayList<>();
        Song cur = musicService.getCurrentSong();
        if (cur != null) pendingSongs.add(cur);
        for (DjRequest r : djRequests) {
            if (r.played) continue;
            Song sg = songById.get(r.songId);
            if (sg != null && (cur == null || sg.id != cur.id)) {
                pendingSongs.add(sg);
            }
        }
        if (pendingSongs.size() > 1) {
            musicService.syncQueueWithoutInterrupt(pendingSongs);
        }
    }

    private void showAddDjRequestPicker() {
        if (allSongs.isEmpty()) {
            Toast.makeText(this, "No hay canciones cargadas", Toast.LENGTH_SHORT).show();
            return;
        }
        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(16), dp(16), dp(12));
        box.setBackground(roundRect(Color.parseColor("#121721"), 18, Color.parseColor("#2A3342"), Math.max(1, dp(0.9f))));

        TextView t = new TextView(this);
        t.setText("+ Agregar a la cola de pedidos");
        t.setTextSize(17);
        t.setTypeface(null, Typeface.BOLD);
        t.setTextColor(Color.WHITE);
        box.addView(t);

        TextView sub = new TextView(this);
        sub.setText("No interrumpe la canción que está sonando.");
        sub.setTextSize(12);
        sub.setTextColor(Color.parseColor("#9BA7B4"));
        sub.setPadding(0, dp(2), 0, dp(8));
        box.addView(sub);

        final EditText whoEt = new EditText(this);
        whoEt.setHint("¿Quién la pide? (opcional, ej. Carlos)");
        whoEt.setTextSize(13);
        whoEt.setTextColor(Color.WHITE);
        whoEt.setHintTextColor(Color.parseColor("#6E7B8B"));
        whoEt.setSingleLine(true);
        whoEt.setPadding(dp(10), dp(8), dp(10), dp(8));
        whoEt.setBackground(roundRect(Color.parseColor("#0D1118"), 10, Color.parseColor("#2A3342"), Math.max(1, dp(0.75f))));
        LinearLayout.LayoutParams wLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        wLp.bottomMargin = dp(8);
        box.addView(whoEt, wLp);

        final EditText searchEt = new EditText(this);
        searchEt.setHint("🔍 Buscar canción o artista…");
        searchEt.setTextSize(13);
        searchEt.setTextColor(Color.WHITE);
        searchEt.setHintTextColor(Color.parseColor("#6E7B8B"));
        searchEt.setSingleLine(true);
        searchEt.setPadding(dp(10), dp(8), dp(10), dp(8));
        searchEt.setBackground(roundRect(Color.parseColor("#0D1118"), 10, Color.parseColor("#1A73E8"), Math.max(1, dp(0.75f))));
        box.addView(searchEt, wLp);

        final ScrollView sv = new ScrollView(this);
        final LinearLayout results = new LinearLayout(this);
        results.setOrientation(LinearLayout.VERTICAL);
        sv.addView(results);
        int maxH = Math.min((int) (getResources().getDisplayMetrics().heightPixels * 0.48f), dp(340));
        box.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, maxH));

        final Runnable fillResults = new Runnable() {
            @Override public void run() {
                results.removeAllViews();
                String q = searchEt.getText() != null ? searchEt.getText().toString().trim() : "";
                List<Song> matches = new ArrayList<>();
                if (q.isEmpty()) {
                    for (int i = 0; i < Math.min(40, allSongs.size()); i++) matches.add(allSongs.get(i));
                } else {
                    for (Song s : allSongs) {
                        if (SearchHelper.scoreSong(s, q) > 0) matches.add(s);
                        if (matches.size() >= 50) break;
                    }
                }
                if (matches.isEmpty()) {
                    TextView em = new TextView(MainActivity.this);
                    em.setText("Sin coincidencias para «" + q + "»");
                    em.setTextSize(13);
                    em.setTextColor(Color.parseColor("#8C98A8"));
                    em.setPadding(dp(8), dp(16), dp(8), dp(16));
                    results.addView(em);
                    return;
                }
                for (final Song s : matches) {
                    TextView row = new TextView(MainActivity.this);
                    row.setText("♪  " + s.title + "\n     " + s.artist);
                    row.setTextSize(13);
                    row.setTextColor(Color.WHITE);
                    row.setPadding(dp(10), dp(8), dp(10), dp(8));
                    row.setBackground(roundRect(Color.parseColor("#18202C"), 10, Color.parseColor("#242D3B"), Math.max(1, dp(0.6f))));
                    LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    rlp.bottomMargin = dp(5);
                    row.setOnClickListener(new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            String who = whoEt.getText() != null ? whoEt.getText().toString().trim() : "";
                            djRequests.add(new DjRequest(s.id, who, false, System.currentTimeMillis()));
                            DjRequest.save(MainActivity.this, djRequests);
                            renderDjRequestsList();
                            if (DjRequest.isAutoPlayRequests(MainActivity.this)) syncDjRequestsToPlaybackQueue();
                            Toast.makeText(MainActivity.this, "Pedido agregado: " + s.title + " ✓", Toast.LENGTH_SHORT).show();
                            dlg.dismiss();
                        }
                    });
                    results.addView(row, rlp);
                }
            }
        };
        fillResults.run();

        searchEt.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(android.text.Editable s) { fillResults.run(); }
        });

        TextView close = new TextView(this);
        close.setText("Cerrar");
        close.setGravity(Gravity.CENTER);
        close.setTextSize(14);
        close.setTypeface(null, Typeface.BOLD);
        close.setTextColor(Color.parseColor("#9BA7B4"));
        close.setPadding(dp(8), dp(10), dp(8), dp(2));
        close.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); }
        });
        box.addView(close);
        showRoundedDialog(dlg, box);
    }

    // ---- v3.5 (Bloque 5): Estadísticas (Mes/Año/Todo), Listas Inteligentes y Copia Automática ----
    private void showListeningStatsDialog(final int windowMode) {
        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(18), dp(18), dp(14));
        box.setBackground(roundRect(cSurface, 18, cBorder, Math.max(1, dp(0.75f))));

        TextView t = new TextView(this);
        t.setText("📊 Estadísticas de escucha");
        t.setTextSize(18);
        t.setTypeface(null, Typeface.BOLD);
        t.setTextColor(cText);
        box.addView(t);

        // Selector Mes / Año / Todo
        LinearLayout chips = new LinearLayout(this);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        chips.setPadding(0, dp(10), 0, dp(10));
        String[] labels = new String[]{"Mes (30d)", "Año (365d)", "Todo"};
        for (int i = 0; i < labels.length; i++) {
            final int mode = i;
            TextView ch = new TextView(this);
            ch.setText(labels[i]);
            ch.setTextSize(12);
            ch.setTypeface(null, Typeface.BOLD);
            ch.setGravity(Gravity.CENTER);
            ch.setPadding(dp(10), dp(7), dp(10), dp(7));
            boolean sel = (windowMode == mode);
            ch.setTextColor(sel ? Color.WHITE : cText);
            ch.setBackground(roundRect(sel ? cPrimary : cBg, 14, sel ? cPrimary : cBorder, Math.max(1, dp(0.75f))));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            lp.rightMargin = (i < 2) ? dp(6) : 0;
            ch.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (mode == windowMode) return;
                    dlg.dismiss();
                    showListeningStatsDialog(mode);
                }
            });
            chips.addView(ch, lp);
        }
        box.addView(chips);

        long nowMs = System.currentTimeMillis();
        long sinceMs = 0L;
        String periodLabel = "Todo el historial";
        if (windowMode == 0) {
            sinceMs = nowMs - 30L * 24L * 60L * 60L * 1000L;
            periodLabel = "Últimos 30 días";
        } else if (windowMode == 1) {
            sinceMs = nowMs - 365L * 24L * 60L * 60L * 1000L;
            periodLabel = "Últimos 365 días";
        }
        final LibraryDb.ListeningStats st = db.computeListeningStats(sinceMs);

        long listenHrs = st.totalListenMs / 3600000L;
        long listenMins = (st.totalListenMs % 3600000L) / 60000L;

        LinearLayout summaryCard = new LinearLayout(this);
        summaryCard.setOrientation(LinearLayout.VERTICAL);
        summaryCard.setPadding(dp(12), dp(10), dp(12), dp(10));
        summaryCard.setBackground(roundRect(cBg, 12, cBorder, Math.max(1, dp(0.75f))));

        TextView sMain = new TextView(this);
        sMain.setText("⏱ " + listenHrs + " h " + listenMins + " min  ·  ▶ " + st.totalPlays + (st.totalPlays == 1 ? " reproducción" : " reproducciones"));
        sMain.setTextSize(14);
        sMain.setTypeface(null, Typeface.BOLD);
        sMain.setTextColor(cText);
        summaryCard.addView(sMain);

        TextView sSub = new TextView(this);
        sSub.setText(periodLabel + " · " + rawDeviceSongs.size() + " canciones · " + markedIds.size() + " marcadas ✓");
        sSub.setTextSize(11);
        sSub.setTextColor(cTextMuted);
        sSub.setPadding(0, dp(3), 0, 0);
        summaryCard.addView(sSub);
        box.addView(summaryCard);

        ScrollView sv = new ScrollView(this);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(0, dp(10), 0, dp(6));

        // Top 5 Artistas
        TextView hArt = new TextView(this);
        hArt.setText("🎤 Artistas favoritos");
        hArt.setTextSize(13);
        hArt.setTypeface(null, Typeface.BOLD);
        hArt.setTextColor(cPrimary);
        hArt.setPadding(0, dp(2), 0, dp(6));
        body.addView(hArt);

        if (st.topArtists.isEmpty()) {
            TextView emptyA = new TextView(this);
            emptyA.setText("Todavía no hay suficientes reproducciones en este período.");
            emptyA.setTextSize(12);
            emptyA.setTextColor(cTextMuted);
            emptyA.setPadding(0, 0, 0, dp(10));
            body.addView(emptyA);
        } else {
            int rank = 1;
            for (LibraryDb.ArtistStat as : st.topArtists) {
                long am = Math.max(1L, as.listenMs / 60000L);
                TextView row = new TextView(this);
                row.setText(rank++ + ". " + as.artist + "  —  " + as.plays + "x (" + am + " min)");
                row.setTextSize(13);
                row.setTextColor(cText);
                row.setPadding(dp(4), dp(4), dp(4), dp(4));
                body.addView(row);
            }
        }

        // Top 10 Canciones (tocables para reproducir!)
        TextView hSongs = new TextView(this);
        hSongs.setText("🔥 Top canciones (toca para escuchar)");
        hSongs.setTextSize(13);
        hSongs.setTypeface(null, Typeface.BOLD);
        hSongs.setTextColor(cGreen);
        hSongs.setPadding(0, dp(12), 0, dp(6));
        body.addView(hSongs);

        final List<Song> topSongList = new ArrayList<>();
        for (LibraryDb.TopPlayedEntry tp : st.topSongs) {
            Song sg = songById.get(tp.songId);
            if (sg != null) topSongList.add(sg);
        }
        if (topSongList.isEmpty()) {
            TextView emptyS = new TextView(this);
            emptyS.setText("Escucha algunas canciones para ver tu ranking real aquí.");
            emptyS.setTextSize(12);
            emptyS.setTextColor(cTextMuted);
            body.addView(emptyS);
        } else {
            int rank = 1;
            for (final LibraryDb.TopPlayedEntry tp : st.topSongs) {
                final Song sg = songById.get(tp.songId);
                if (sg == null) continue;
                final int idx = topSongList.indexOf(sg);
                TextView row = new TextView(this);
                row.setText(rank++ + ". " + sg.title + "  (" + tp.playCount + (tp.playCount == 1 ? " vez)" : " veces)"));
                row.setTextSize(13);
                row.setTextColor(cText);
                row.setPadding(dp(10), dp(9), dp(10), dp(9));
                row.setBackground(roundRect(cBg, 10, cBorder, Math.max(1, dp(0.6f))));
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rlp.bottomMargin = dp(6);
                row.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        if (musicService != null && idx >= 0) {
                            musicService.playQueue(new ArrayList<>(topSongList), idx);
                            updateMiniPlayer();
                            dlg.dismiss();
                            Toast.makeText(MainActivity.this, "Reproduciendo Top: " + sg.title, Toast.LENGTH_SHORT).show();
                        }
                    }
                });
                body.addView(row, rlp);
            }
        }

        sv.addView(body);
        int maxH = Math.min((int) (getResources().getDisplayMetrics().heightPixels * 0.50f), dp(360));
        box.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, maxH));

        TextView techBtn = new TextView(this);
        techBtn.setText("Ver resumen técnico de biblioteca");
        techBtn.setGravity(Gravity.CENTER);
        techBtn.setTextSize(12);
        techBtn.setTypeface(null, Typeface.BOLD);
        techBtn.setTextColor(cPrimary);
        techBtn.setPadding(dp(8), dp(10), dp(8), dp(6));
        techBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                dlg.dismiss();
                showLibraryStatsDialog();
            }
        });
        box.addView(techBtn);

        TextView close = new TextView(this);
        close.setText("Cerrar");
        close.setGravity(Gravity.CENTER);
        close.setTextSize(14);
        close.setTypeface(null, Typeface.BOLD);
        close.setTextColor(cTextMuted);
        close.setPadding(dp(8), dp(4), dp(8), dp(2));
        close.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); }
        });
        box.addView(close);

        showRoundedDialog(dlg, box);
    }

    private void showSmartPlaylistsDialog() {
        if (allSongs.isEmpty()) {
            Toast.makeText(this, "No hay canciones cargadas", Toast.LENGTH_SHORT).show();
            return;
        }
        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(18), dp(18), dp(14));
        box.setBackground(roundRect(cSurface, 18, cBorder, Math.max(1, dp(0.75f))));

        TextView t = new TextView(this);
        t.setText("🧠 Listas inteligentes automáticas");
        t.setTextSize(18);
        t.setTypeface(null, Typeface.BOLD);
        t.setTextColor(cText);
        box.addView(t);

        TextView sub = new TextView(this);
        sub.setText("Se arman solas según tu música y cómo escuchas.");
        sub.setTextSize(12);
        sub.setTextColor(cTextMuted);
        sub.setPadding(0, dp(3), 0, dp(10));
        box.addView(sub);

        final ScrollView sv = new ScrollView(this);
        final LinearLayout listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        final TextView loading = new TextView(this);
        loading.setText("Calculando listas inteligentes…");
        loading.setTextSize(13);
        loading.setTextColor(cTextMuted);
        loading.setPadding(dp(6), dp(14), dp(6), dp(14));
        listBox.addView(loading);
        sv.addView(listBox);

        int maxH = Math.min((int) (getResources().getDisplayMetrics().heightPixels * 0.56f), dp(420));
        box.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, maxH));

        TextView close = new TextView(this);
        close.setText("Cerrar");
        close.setGravity(Gravity.CENTER);
        close.setTextSize(14);
        close.setTypeface(null, Typeface.BOLD);
        close.setTextColor(cTextMuted);
        close.setPadding(dp(8), dp(10), dp(8), dp(2));
        close.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); }
        });
        box.addView(close);
        showRoundedDialog(dlg, box);

        final List<Song> snapshot = new ArrayList<>(allSongs);
        new Thread(new Runnable() {
            @Override public void run() {
                final List<SmartPlaylistsHelper.SmartList> lists = SmartPlaylistsHelper.buildAll(MainActivity.this, snapshot, db);
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (isFinishing() || isDestroyed() || !dlg.isShowing()) return;
                        listBox.removeAllViews();
                        if (lists.isEmpty()) {
                            TextView em = new TextView(MainActivity.this);
                            em.setText("Aún no hay suficientes datos para generar listas.");
                            em.setTextSize(13);
                            em.setTextColor(cTextMuted);
                            em.setPadding(dp(4), dp(10), dp(4), dp(10));
                            listBox.addView(em);
                            return;
                        }
                        for (final SmartPlaylistsHelper.SmartList sl : lists) {
                            LinearLayout card = new LinearLayout(MainActivity.this);
                            card.setOrientation(LinearLayout.VERTICAL);
                            card.setPadding(dp(12), dp(10), dp(12), dp(10));
                            card.setBackground(roundRect(cBg, 12, cBorder, Math.max(1, dp(0.75f))));
                            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                            clp.bottomMargin = dp(8);

                            TextView ct = new TextView(MainActivity.this);
                            ct.setText(sl.title);
                            ct.setTextSize(14);
                            ct.setTypeface(null, Typeface.BOLD);
                            ct.setTextColor(cText);
                            card.addView(ct);

                            TextView cs = new TextView(MainActivity.this);
                            cs.setText(sl.subtitle);
                            cs.setTextSize(11);
                            cs.setTextColor(cTextMuted);
                            cs.setPadding(0, dp(2), 0, dp(8));
                            card.addView(cs);

                            LinearLayout btnRow = new LinearLayout(MainActivity.this);
                            btnRow.setOrientation(LinearLayout.HORIZONTAL);

                            TextView playBtn = new TextView(MainActivity.this);
                            playBtn.setText("▶ Reproducir (" + sl.songs.size() + ")");
                            playBtn.setTextSize(12);
                            playBtn.setTypeface(null, Typeface.BOLD);
                            playBtn.setGravity(Gravity.CENTER);
                            playBtn.setTextColor(Color.WHITE);
                            playBtn.setPadding(dp(10), dp(7), dp(10), dp(7));
                            playBtn.setBackground(roundRect(cPrimary, 10, cPrimary, 0));
                            playBtn.setOnClickListener(new View.OnClickListener() {
                                @Override public void onClick(View v) {
                                    if (musicService != null && !sl.songs.isEmpty()) {
                                        musicService.playQueue(new ArrayList<>(sl.songs), 0);
                                        updateMiniPlayer();
                                        dlg.dismiss();
                                        Toast.makeText(MainActivity.this, "Sonando: " + sl.title, Toast.LENGTH_SHORT).show();
                                    }
                                }
                            });
                            LinearLayout.LayoutParams blp1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                            blp1.rightMargin = dp(8);
                            btnRow.addView(playBtn, blp1);

                            TextView saveBtn = new TextView(MainActivity.this);
                            saveBtn.setText("💾 Guardar lista");
                            saveBtn.setTextSize(12);
                            saveBtn.setTypeface(null, Typeface.BOLD);
                            saveBtn.setGravity(Gravity.CENTER);
                            saveBtn.setTextColor(cGreen);
                            saveBtn.setPadding(dp(10), dp(7), dp(10), dp(7));
                            saveBtn.setBackground(roundRect(cSurface, 10, cGreen, Math.max(1, dp(0.75f))));
                            saveBtn.setOnClickListener(new View.OnClickListener() {
                                @Override public void onClick(View v) {
                                    String cleanName = sl.title.replaceAll("[^\\p{L}\\p{N}\\s\\-+]", "").trim();
                                    if (cleanName.isEmpty()) cleanName = "Lista inteligente";
                                    long pid = db.createPlaylist(cleanName);
                                    db.setPlaylistSongs(pid, sl.songs);
                                    playlists = db.loadPlaylists();
                                    if (activeTab == TAB_EXPLORE && exploreMode == MODE_PLAYLISTS) {
                                        renderExploreTab();
                                    }
                                    Toast.makeText(MainActivity.this, "Guardada en Listas: " + cleanName + " ✓", Toast.LENGTH_SHORT).show();
                                }
                            });
                            btnRow.addView(saveBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                            card.addView(btnRow);
                            listBox.addView(card, clp);
                        }
                    }
                });
            }
        }).start();
    }

    private void showAutoBackupDialog() {
        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(18), dp(18), dp(14));
        box.setBackground(roundRect(cSurface, 18, cBorder, Math.max(1, dp(0.75f))));

        TextView t = new TextView(this);
        t.setText("♻ Copia automática y restauración");
        t.setTextSize(18);
        t.setTypeface(null, Typeface.BOLD);
        t.setTextColor(cText);
        box.addView(t);

        TextView info = new TextView(this);
        info.setText("Guarda SOLO 1 archivo ligero (.json, aprox. 10–200 KB) que se sobrescribe cada 12 horas.\n"
                + "No copia tus canciones ni ocupa espacio extra: protege tus listas, marcadas, nombres, marcadores y ecualizador.");
        info.setTextSize(12);
        info.setTextColor(cTextMuted);
        info.setPadding(0, dp(6), 0, dp(12));
        box.addView(info);

        final TextView statusTv = new TextView(this);
        statusTv.setTextSize(12);
        statusTv.setTextColor(cText);
        statusTv.setPadding(dp(12), dp(10), dp(12), dp(10));
        statusTv.setBackground(roundRect(cBg, 12, cBorder, Math.max(1, dp(0.75f))));
        box.addView(statusTv);

        final TextView toggleBtn = new TextView(this);
        toggleBtn.setTextSize(13);
        toggleBtn.setTypeface(null, Typeface.BOLD);
        toggleBtn.setGravity(Gravity.CENTER);
        toggleBtn.setPadding(dp(12), dp(10), dp(12), dp(10));
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.topMargin = dp(10);
        box.addView(toggleBtn, tlp);

        final Runnable refreshState = new Runnable() {
            @Override public void run() {
                boolean enabled = prefs.isAutoBackupEnabled();
                toggleBtn.setText(enabled ? "✓ Copia automática ACTIVA (cada 12 h)" : "○ Copia automática APAGADA (toca para activar)");
                toggleBtn.setTextColor(enabled ? Color.WHITE : cText);
                toggleBtn.setBackground(roundRect(enabled ? cGreen : cBg, 12, enabled ? cGreen : cBorder, Math.max(1, dp(0.75f))));

                java.io.File f = BackupManager.getAutoBackupInternalFile(MainActivity.this);
                if (!f.exists() || f.length() < 10) f = BackupManager.getAutoBackupPublicFile();
                long lastMs = prefs.getLastAutoBackupMs();
                String dateStr = (lastMs > 0)
                        ? new java.text.SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault()).format(new java.util.Date(lastMs))
                        : "Aún no creada";
                String sizeStr = (f.exists() && f.length() > 0) ? AudioTechInfo.formatBytes(f.length()) : "0 KB";
                statusTv.setText("Última copia: " + dateStr
                        + "\nTamaño real del archivo: " + sizeStr
                        + "\nUbicación extra: Música/OnlyTheBestMusic_Backup/otbm_auto_backup.json");
            }
        };
        refreshState.run();

        toggleBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                prefs.setAutoBackupEnabled(!prefs.isAutoBackupEnabled());
                refreshState.run();
            }
        });

        TextView nowBtn = new TextView(this);
        nowBtn.setText("💾 Hacer copia automática ahora");
        nowBtn.setTextSize(13);
        nowBtn.setTypeface(null, Typeface.BOLD);
        nowBtn.setGravity(Gravity.CENTER);
        nowBtn.setTextColor(Color.WHITE);
        nowBtn.setPadding(dp(12), dp(10), dp(12), dp(10));
        nowBtn.setBackground(roundRect(cPrimary, 12, cPrimary, 0));
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        nlp.topMargin = dp(8);
        nowBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                new Thread(new Runnable() {
                    @Override public void run() {
                        try {
                            final java.io.File saved = BackupManager.saveAutoBackup(MainActivity.this, prefs, db);
                            runOnUiThread(new Runnable() {
                                @Override public void run() {
                                    if (isFinishing() || isDestroyed()) return;
                                    refreshState.run();
                                    Toast.makeText(MainActivity.this,
                                            "Copia guardada ✓ (" + AudioTechInfo.formatBytes(saved.length()) + ")",
                                            Toast.LENGTH_SHORT).show();
                                }
                            });
                        } catch (final Exception e) {
                            runOnUiThread(new Runnable() {
                                @Override public void run() {
                                    Toast.makeText(MainActivity.this, "Error guardando copia: " + e.getMessage(), Toast.LENGTH_SHORT).show();
                                }
                            });
                        }
                    }
                }).start();
            }
        });
        box.addView(nowBtn, nlp);

        TextView restoreBtn = new TextView(this);
        restoreBtn.setText("♻ Restaurar última copia (1 toque)");
        restoreBtn.setTextSize(13);
        restoreBtn.setTypeface(null, Typeface.BOLD);
        restoreBtn.setGravity(Gravity.CENTER);
        restoreBtn.setTextColor(cText);
        restoreBtn.setPadding(dp(12), dp(10), dp(12), dp(10));
        restoreBtn.setBackground(roundRect(cBg, 12, cPrimary, Math.max(1, dp(0.9f))));
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = dp(8);
        restoreBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                try {
                    BackupManager.RestoreSummary sum = BackupManager.restoreFromLatestAutoBackup(MainActivity.this, prefs, db, songById);
                    markedIds = prefs.loadMarkedIds();
                    hiddenIds = prefs.loadHiddenIds();
                    applyPalette();
                    loadSongsFromDevice();
                    dlg.dismiss();
                    Toast.makeText(MainActivity.this,
                            "Restaurado con 1 toque ✓ (" + sum.markedCount + " marcadas, " + sum.playlistsCount + " listas, "
                                    + sum.titlesCount + " nombres)",
                            Toast.LENGTH_LONG).show();
                } catch (Exception e) {
                    Toast.makeText(MainActivity.this, e.getMessage(), Toast.LENGTH_SHORT).show();
                }
            }
        });
        box.addView(restoreBtn, rlp);

        TextView exportBtn = new TextView(this);
        exportBtn.setText("📤 Exportar copia manual a otra carpeta (.json)");
        exportBtn.setTextSize(12);
        exportBtn.setTypeface(null, Typeface.BOLD);
        exportBtn.setGravity(Gravity.CENTER);
        exportBtn.setTextColor(cPrimary);
        exportBtn.setPadding(dp(8), dp(10), dp(8), dp(4));
        exportBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                dlg.dismiss();
                launchExportBackup();
            }
        });
        box.addView(exportBtn);

        TextView close = new TextView(this);
        close.setText("Cerrar");
        close.setGravity(Gravity.CENTER);
        close.setTextSize(14);
        close.setTypeface(null, Typeface.BOLD);
        close.setTextColor(cTextMuted);
        close.setPadding(dp(8), dp(6), dp(8), dp(2));
        close.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); }
        });
        box.addView(close);

        showRoundedDialog(dlg, box);
    }

    // ---- v3.4 (Bloque 4): Duplicados por huella de audio, etiquetas en lote y sync Wi-Fi ----
    private void showAudioFingerprintDuplicatesDialog() {
        if (allSongs.isEmpty()) {
            Toast.makeText(this, "No hay canciones cargadas", Toast.LENGTH_SHORT).show();
            return;
        }
        final Dialog prog = new Dialog(this);
        prog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        prog.setCancelable(false);
        LinearLayout pbox = new LinearLayout(this);
        pbox.setOrientation(LinearLayout.VERTICAL);
        pbox.setPadding(dp(20), dp(18), dp(20), dp(14));
        pbox.setBackground(roundRect(cSurface, 18, cBorder, Math.max(1, dp(0.75f))));

        TextView pt = new TextView(this);
        pt.setText("🎧 Comparando huellas de sonido");
        pt.setTextSize(17);
        pt.setTypeface(null, Typeface.BOLD);
        pt.setTextColor(cText);
        pbox.addView(pt);

        final TextView psub = new TextView(this);
        psub.setText("Analizando el audio real para detectar copias aunque tengan otro nombre o calidad…");
        psub.setTextSize(12);
        psub.setTextColor(cTextMuted);
        psub.setPadding(0, dp(4), 0, dp(10));
        pbox.addView(psub);

        final android.widget.ProgressBar pb = new android.widget.ProgressBar(
                this, null, android.R.attr.progressBarStyleHorizontal);
        pb.setMax(allSongs.size());
        pbox.addView(pb);

        final boolean[] cancelled = {false};
        TextView stop = makeMenuRow("Detener", Color.parseColor("#D93025"), new View.OnClickListener() {
            @Override public void onClick(View v) { cancelled[0] = true; prog.dismiss(); }
        });
        stop.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = dp(10);
        stop.setLayoutParams(slp);
        pbox.addView(stop);
        showRoundedDialog(prog, pbox);

        final List<Song> snap = new ArrayList<>(allSongs);
        new Thread(new Runnable() {
            @Override
            public void run() {
                final List<AudioFingerprintHelper.DuplicateMatch> matches = AudioFingerprintHelper.findAcousticDuplicates(
                        MainActivity.this, snap, cancelled, new AudioFingerprintHelper.ProgressListener() {
                            @Override public void onProgress(final int current, final int total, final String title) {
                                runOnUiThread(new Runnable() {
                                    @Override public void run() {
                                        if (!prog.isShowing()) return;
                                        pb.setMax(total);
                                        pb.setProgress(current);
                                        psub.setText(current + " / " + total + " · " + title);
                                    }
                                });
                            }
                        });
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (prog.isShowing()) prog.dismiss();
                        if (!cancelled[0]) showAcousticMatchesPreviewDialog(matches);
                    }
                });
            }
        }).start();
    }

    private void showAcousticMatchesPreviewDialog(final List<AudioFingerprintHelper.DuplicateMatch> matches) {
        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(18), dp(20), dp(14));
        box.setBackground(roundRect(cSurface, 18, cBorder, Math.max(1, dp(0.75f))));

        TextView t = new TextView(this);
        t.setText("🎧 Duplicados acústicos (" + matches.size() + ")");
        t.setTextSize(17);
        t.setTypeface(null, Typeface.BOLD);
        t.setTextColor(cText);
        box.addView(t);

        if (matches.isEmpty()) {
            TextView ok = new TextView(this);
            ok.setText("¡No se detectaron canciones repetidas por sonido! Tu biblioteca está muy limpia. ✓");
            ok.setTextSize(13);
            ok.setTextColor(cGreen);
            ok.setPadding(0, dp(12), 0, dp(12));
            box.addView(ok);
        } else {
            TextView hint = new TextView(this);
            hint.setText("Vista previa antes de borrar: se conserva la copia de mayor tamaño/calidad.");
            hint.setTextSize(12);
            hint.setTextColor(cTextMuted);
            hint.setPadding(0, dp(3), 0, dp(10));
            box.addView(hint);

            final List<Song> copiesToTrash = new ArrayList<>();
            ScrollView sv = new ScrollView(this);
            LinearLayout inner = new LinearLayout(this);
            inner.setOrientation(LinearLayout.VERTICAL);
            for (AudioFingerprintHelper.DuplicateMatch m : matches) {
                copiesToTrash.add(m.copy);
                TextView row = new TextView(this);
                row.setText("Similitud: " + m.similarityPct + "%\n"
                        + "✓ Conservar: " + m.keep.title + " (" + m.keep.getFormattedSize() + ")\n"
                        + "🗑 Copia: " + m.copy.title + " (" + m.copy.getFormattedSize() + ")");
                row.setTextSize(12);
                row.setTextColor(cText);
                row.setBackground(roundRect(cSurfaceAlt, 12, 0, 0));
                row.setPadding(dp(12), dp(10), dp(12), dp(10));
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rlp.bottomMargin = dp(8);
                inner.addView(row, rlp);
            }
            sv.addView(inner);
            box.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(240)));

            TextView trashBtn = makeMenuRow("🗑  Enviar " + copiesToTrash.size() + " copias a la papelera", Color.WHITE, new View.OnClickListener() {
                @Override public void onClick(View v) {
                    dlg.dismiss();
                    requestTrashSongs(copiesToTrash);
                }
            });
            trashBtn.setGravity(Gravity.CENTER);
            trashBtn.setBackground(roundRect(Color.parseColor("#D93025"), 12, 0, 0));
            box.addView(trashBtn);
        }

        TextView close = new TextView(this);
        close.setText("Cerrar");
        close.setGravity(Gravity.CENTER);
        close.setTextSize(14);
        close.setTextColor(cTextMuted);
        close.setPadding(dp(12), dp(8), dp(12), dp(4));
        close.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); }
        });
        box.addView(close);
        showRoundedDialog(dlg, box);
    }

    private void showBatchTagEditorDialog(final List<Song> targets) {
        if (targets == null || targets.isEmpty()) {
            Toast.makeText(this, "Primero marca al menos una canción con ✓ para editarlas en lote", Toast.LENGTH_LONG).show();
            return;
        }
        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(18), dp(20), dp(14));
        box.setBackground(roundRect(cSurface, 18, cBorder, Math.max(1, dp(0.75f))));

        TextView t = new TextView(this);
        t.setText("🏷 Etiquetas en lote (" + targets.size() + " canciones)");
        t.setTextSize(17);
        t.setTypeface(null, Typeface.BOLD);
        t.setTextColor(cText);
        box.addView(t);

        TextView sub = new TextView(this);
        sub.setText("Deja vacío cualquier campo que NO quieras cambiar.\nEscribe directo en MP3 y FLAC; actualiza biblioteca/MediaStore en M4A.");
        sub.setTextSize(12);
        sub.setTextColor(cTextMuted);
        sub.setPadding(0, dp(3), 0, dp(10));
        box.addView(sub);

        final EditText artistIn = makeBatchInput("Nuevo artista (opcional)");
        final EditText albumIn = makeBatchInput("Nuevo álbum (opcional)");
        final EditText genreIn = makeBatchInput("Nuevo género (opcional)");
        final EditText yearIn = makeBatchInput("Año (opcional, ej. 2024)");
        box.addView(artistIn);
        box.addView(albumIn);
        box.addView(genreIn);
        box.addView(yearIn);

        TextView applyBtn = makeMenuRow("✓  Aplicar a las " + targets.size() + " canciones", Color.WHITE, new View.OnClickListener() {
            @Override public void onClick(View v) {
                final UniversalTagEditor.BatchFields f = new UniversalTagEditor.BatchFields();
                f.artist = artistIn.getText().toString().trim();
                f.album = albumIn.getText().toString().trim();
                f.genre = genreIn.getText().toString().trim();
                f.year = yearIn.getText().toString().trim();
                if (f.artist.isEmpty() && f.album.isEmpty() && f.genre.isEmpty() && f.year.isEmpty()) {
                    Toast.makeText(MainActivity.this, "Escribe al menos un campo para cambiar", Toast.LENGTH_SHORT).show();
                    return;
                }
                dlg.dismiss();
                Toast.makeText(MainActivity.this, "Actualizando etiquetas en lote…", Toast.LENGTH_SHORT).show();
                new Thread(new Runnable() {
                    @Override public void run() {
                        int mp3Ok = 0, flacOk = 0, dbOk = 0, err = 0;
                        for (Song s : targets) {
                            try {
                                String mode = UniversalTagEditor.applyToSong(MainActivity.this, s, f);
                                if ("mp3".equals(mode)) mp3Ok++;
                                else if ("flac".equals(mode)) flacOk++;
                                else dbOk++;
                            } catch (Exception e) {
                                err++;
                                AppLog.log(MainActivity.this, "BatchTag", s.title + ": " + e.getMessage());
                            }
                        }
                        final String summary = "Listo ✓ · MP3: " + mp3Ok + " · FLAC: " + flacOk
                                + " · M4A/BD: " + dbOk + (err > 0 ? " · Fallos: " + err : "");
                        runOnUiThread(new Runnable() {
                            @Override public void run() {
                                Toast.makeText(MainActivity.this, summary, Toast.LENGTH_LONG).show();
                                loadSongsFromDevice();
                            }
                        });
                    }
                }).start();
            }
        });
        applyBtn.setGravity(Gravity.CENTER);
        applyBtn.setBackground(roundRect(cGreen, 12, 0, 0));
        box.addView(applyBtn);

        TextView cancel = new TextView(this);
        cancel.setText("Cancelar");
        cancel.setGravity(Gravity.CENTER);
        cancel.setTextColor(cTextMuted);
        cancel.setPadding(dp(12), dp(8), dp(12), dp(4));
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); }
        });
        box.addView(cancel);
        showRoundedDialog(dlg, box);
    }

    private EditText makeBatchInput(String hint) {
        EditText et = new EditText(this);
        et.setHint(hint);
        et.setTextColor(cText);
        et.setHintTextColor(cTextMuted);
        et.setSingleLine(true);
        et.setBackground(roundRect(cSurfaceAlt, 12, cBorder, Math.max(1, dp(0.75f))));
        et.setPadding(dp(12), dp(10), dp(12), dp(10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(8);
        et.setLayoutParams(lp);
        return et;
    }

    private void showWifiSyncDialog() {
        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(18), dp(20), dp(14));
        box.setBackground(roundRect(cSurface, 18, cBorder, Math.max(1, dp(0.75f))));

        TextView t = new TextView(this);
        t.setText("🔄 Sincronizar canciones nuevas por Wi-Fi");
        t.setTextSize(16);
        t.setTypeface(null, Typeface.BOLD);
        t.setTextColor(cText);
        box.addView(t);

        TextView sub = new TextView(this);
        sub.setText("En el otro teléfono enciende «Control remoto y envío por Wi-Fi» en 🌐 Red / Radio y escribe aquí su IP y PIN de 4 dígitos.\nSolo bajará las canciones que te falten, sin cables ni perder calidad.");
        sub.setTextSize(12);
        sub.setTextColor(cTextMuted);
        sub.setPadding(0, dp(4), 0, dp(10));
        box.addView(sub);

        final EditText ipIn = makeBatchInput("IP del otro teléfono (ej. 192.168.1.45)");
        final EditText pinIn = makeBatchInput("PIN de 4 dígitos (ej. 4821)");
        box.addView(ipIn);
        box.addView(pinIn);

        final TextView statusTv = new TextView(this);
        statusTv.setTextSize(12);
        statusTv.setTextColor(cPrimary);
        statusTv.setPadding(0, dp(4), 0, dp(8));
        box.addView(statusTv);

        final boolean[] cancelled = {false};
        final TextView goBtn = makeMenuRow("🔄  Empezar sincronización", Color.WHITE, null);
        goBtn.setGravity(Gravity.CENTER);
        goBtn.setBackground(roundRect(cPrimary, 12, 0, 0));
        goBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                final String ip = ipIn.getText().toString().trim();
                final String pin = pinIn.getText().toString().trim();
                if (ip.isEmpty() || pin.length() < 4) {
                    Toast.makeText(MainActivity.this, "Escribe la IP y el PIN de 4 dígitos", Toast.LENGTH_SHORT).show();
                    return;
                }
                goBtn.setEnabled(false);
                statusTv.setText("Conectando con " + ip + "…");
                final List<Song> snap = new ArrayList<>(allSongs);
                new Thread(new Runnable() {
                    @Override public void run() {
                        try {
                            final WifiSyncClient.SyncResult res = WifiSyncClient.syncNewSongs(
                                    MainActivity.this, ip, pin, snap, cancelled, new WifiSyncClient.SyncCallback() {
                                        @Override public void onProgress(final int done, final int total, final String fn) {
                                            runOnUiThread(new Runnable() {
                                                @Override public void run() {
                                                    statusTv.setText("Bajando " + done + " / " + total + ": " + fn);
                                                }
                                            });
                                        }
                                    });
                            runOnUiThread(new Runnable() {
                                @Override public void run() {
                                    goBtn.setEnabled(true);
                                    statusTv.setTextColor(cGreen);
                                    statusTv.setText("¡Sincronización lista! ✓\n• En otro teléfono: " + res.remoteTotal
                                            + "\n• Nuevas descargadas: " + res.downloaded
                                            + "\n• Ya las tenías (omitidas): " + res.skipped);
                                    if (res.downloaded > 0) loadSongsFromDevice();
                                }
                            });
                        } catch (final Exception e) {
                            runOnUiThread(new Runnable() {
                                @Override public void run() {
                                    goBtn.setEnabled(true);
                                    statusTv.setTextColor(Color.parseColor("#D93025"));
                                    statusTv.setText("Error: " + e.getMessage());
                                }
                            });
                        }
                    }
                }).start();
            }
        });
        box.addView(goBtn);

        TextView close = new TextView(this);
        close.setText("Cerrar");
        close.setGravity(Gravity.CENTER);
        close.setTextColor(cTextMuted);
        close.setPadding(dp(12), dp(8), dp(12), dp(4));
        close.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { cancelled[0] = true; dlg.dismiss(); }
        });
        box.addView(close);
        showRoundedDialog(dlg, box);
    }

    // ---- v3.0: Recortador de audio y creador de tonos de llamada offline ----
    private void showTrimDialog(final Song song) {
        if (song == null) return;
        final int totalMs = Math.max(2000, (int) song.durationMs);
        final int[] startMs = {0};
        final int[] endMs = {Math.min(totalMs, 30000)};

        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(18), dp(20), dp(14));
        box.setBackground(roundRect(cSurface, 18, cBorder, Math.max(1, dp(0.75f))));

        TextView t = new TextView(this);
        t.setText("✂ Recortar / Tono de llamada");
        t.setTextSize(17);
        t.setTypeface(null, Typeface.BOLD);
        t.setTextColor(cText);
        box.addView(t);

        TextView sub = new TextView(this);
        sub.setText(song.title + "\nSe guarda en Music/Ringtones sin borrar tu canción original.");
        sub.setTextSize(12);
        sub.setTextColor(cTextMuted);
        sub.setPadding(0, dp(3), 0, dp(12));
        box.addView(sub);

        final TextView rangeTv = new TextView(this);
        rangeTv.setTextSize(14);
        rangeTv.setTypeface(null, Typeface.BOLD);
        rangeTv.setTextColor(cPrimary);
        rangeTv.setGravity(Gravity.CENTER);
        rangeTv.setPadding(0, dp(4), 0, dp(8));
        box.addView(rangeTv);

        final Runnable refreshRange = new Runnable() {
            @Override
            public void run() {
                int len = Math.max(0, endMs[0] - startMs[0]);
                rangeTv.setText("Inicio: " + formatMs(startMs[0]) + "  →  Fin: " + formatMs(endMs[0])
                        + "  (" + (len / 1000) + " s)");
            }
        };
        refreshRange.run();

        final SeekBar startSeek = new SeekBar(this);
        startSeek.setMax(totalMs);
        startSeek.setProgress(startMs[0]);
        final SeekBar endSeek = new SeekBar(this);
        endSeek.setMax(totalMs);
        endSeek.setProgress(endMs[0]);

        TextView l1 = new TextView(this);
        l1.setText("Punto de inicio:");
        l1.setTextSize(12);
        l1.setTextColor(cTextMuted);
        box.addView(l1);
        startSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int p, boolean fromUser) {
                startMs[0] = Math.min(p, Math.max(0, endMs[0] - 1000));
                if (fromUser && p != startMs[0]) sb.setProgress(startMs[0]);
                refreshRange.run();
            }
            @Override public void onStartTrackingTouch(SeekBar sb) {}
            @Override public void onStopTrackingTouch(SeekBar sb) {}
        });
        box.addView(startSeek);

        TextView l2 = new TextView(this);
        l2.setText("Punto final:");
        l2.setTextSize(12);
        l2.setTextColor(cTextMuted);
        l2.setPadding(0, dp(8), 0, 0);
        box.addView(l2);
        endSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int p, boolean fromUser) {
                endMs[0] = Math.max(p, Math.min(totalMs, startMs[0] + 1000));
                if (fromUser && p != endMs[0]) sb.setProgress(endMs[0]);
                refreshRange.run();
            }
            @Override public void onStartTrackingTouch(SeekBar sb) {}
            @Override public void onStopTrackingTouch(SeekBar sb) {}
        });
        box.addView(endSeek);

        LinearLayout curBtns = new LinearLayout(this);
        curBtns.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams cbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cbLp.topMargin = dp(8);
        cbLp.bottomMargin = dp(12);

        TextView useCurA = makeModeToggle();
        useCurA.setText("Inicio = pos. actual");
        useCurA.setTextColor(cPrimary);
        useCurA.setBackground(roundRect(cPrimarySoft, 12, 0, 0));
        useCurA.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (musicService != null) {
                    int p = Math.min(musicService.getCurrentPosition(), Math.max(0, endMs[0] - 1000));
                    startMs[0] = Math.max(0, p);
                    startSeek.setProgress(startMs[0]);
                    refreshRange.run();
                }
            }
        });
        LinearLayout.LayoutParams u1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        u1.rightMargin = dp(6);
        curBtns.addView(useCurA, u1);

        TextView useCurB = makeModeToggle();
        useCurB.setText("Fin = pos. actual");
        useCurB.setTextColor(cPrimary);
        useCurB.setBackground(roundRect(cPrimarySoft, 12, 0, 0));
        useCurB.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (musicService != null) {
                    int p = Math.max(musicService.getCurrentPosition(), Math.min(totalMs, startMs[0] + 1000));
                    endMs[0] = Math.min(totalMs, p);
                    endSeek.setProgress(endMs[0]);
                    refreshRange.run();
                }
            }
        });
        LinearLayout.LayoutParams u2 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        u2.leftMargin = dp(6);
        curBtns.addView(useCurB, u2);
        box.addView(curBtns, cbLp);

        // v3.4 (Bloque 4): Fundido de entrada y salida suave (0–5 s)
        final int[] fadeInSec = {0};
        final int[] fadeOutSec = {0};
        final TextView fiLabel = new TextView(this);
        fiLabel.setText("Fundido de entrada: 0 s (sin fundido)");
        fiLabel.setTextSize(12);
        fiLabel.setTextColor(cTextMuted);
        box.addView(fiLabel);
        SeekBar fiSeek = new SeekBar(this);
        fiSeek.setMax(5);
        fiSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int p, boolean fromUser) {
                fadeInSec[0] = p;
                fiLabel.setText("Fundido de entrada: " + p + " s" + (p == 0 ? " (sin fundido)" : " (suave ✓)"));
            }
            @Override public void onStartTrackingTouch(SeekBar sb) {}
            @Override public void onStopTrackingTouch(SeekBar sb) {}
        });
        box.addView(fiSeek);

        final TextView foLabel = new TextView(this);
        foLabel.setText("Fundido de salida: 0 s (sin fundido)");
        foLabel.setTextSize(12);
        foLabel.setTextColor(cTextMuted);
        foLabel.setPadding(0, dp(6), 0, 0);
        box.addView(foLabel);
        SeekBar foSeek = new SeekBar(this);
        foSeek.setMax(5);
        foSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int p, boolean fromUser) {
                fadeOutSec[0] = p;
                foLabel.setText("Fundido de salida: " + p + " s" + (p == 0 ? " (sin fundido)" : " (suave ✓)"));
            }
            @Override public void onStartTrackingTouch(SeekBar sb) {}
            @Override public void onStopTrackingTouch(SeekBar sb) {}
        });
        LinearLayout.LayoutParams folp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        folp.bottomMargin = dp(10);
        box.addView(foSeek, folp);

        TextView cutBtn = makeMenuRow("✂  Guardar recorte en Music/Ringtones", Color.WHITE, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dlg.dismiss();
                Toast.makeText(MainActivity.this,
                        (fadeInSec[0] > 0 || fadeOutSec[0] > 0) ? "Recortando con fundido suave…" : "Recortando audio…",
                        Toast.LENGTH_SHORT).show();
                new Thread(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            final AudioTrimmer.TrimResult res = AudioTrimmer.trim(
                                    MainActivity.this, song, startMs[0], endMs[0], fadeInSec[0], fadeOutSec[0]);
                            runOnUiThread(new Runnable() {
                                @Override
                                public void run() {
                                    showTrimDoneDialog(res);
                                }
                            });
                        } catch (final Exception e) {
                            AppLog.log(MainActivity.this, "Trimmer", "Error: " + e.getMessage());
                            runOnUiThread(new Runnable() {
                                @Override
                                public void run() {
                                    Toast.makeText(MainActivity.this,
                                            "No se pudo recortar: " + e.getMessage(), Toast.LENGTH_LONG).show();
                                }
                            });
                        }
                    }
                }).start();
            }
        });
        cutBtn.setGravity(Gravity.CENTER);
        cutBtn.setBackground(roundRect(cGreen, 12, 0, 0));
        box.addView(cutBtn);

        TextView cancel = new TextView(this);
        cancel.setText("Cancelar");
        cancel.setGravity(Gravity.CENTER);
        cancel.setTextSize(14);
        cancel.setTextColor(cTextMuted);
        cancel.setPadding(dp(12), dp(8), dp(12), dp(4));
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); }
        });
        box.addView(cancel);
        showRoundedDialog(dlg, box);
    }

    private void showTrimDoneDialog(final AudioTrimmer.TrimResult res) {
        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(18), dp(20), dp(14));
        box.setBackground(roundRect(cSurface, 18, cBorder, Math.max(1, dp(0.75f))));

        TextView t = new TextView(this);
        t.setText("✓ Recorte listo");
        t.setTextSize(18);
        t.setTypeface(null, Typeface.BOLD);
        t.setTextColor(cGreen);
        box.addView(t);

        TextView sub = new TextView(this);
        sub.setText("Guardado en:\n" + res.displayPath);
        sub.setTextSize(13);
        sub.setTextColor(cTextMuted);
        sub.setPadding(0, dp(4), 0, dp(12));
        box.addView(sub);

        box.addView(makeMenuRow("🔔  Poner como tono de llamada", cPrimary, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.System.canWrite(MainActivity.this)) {
                    Toast.makeText(MainActivity.this,
                            "Activa «Modificar ajustes del sistema» y vuelve a intentarlo.", Toast.LENGTH_LONG).show();
                    try {
                        Intent i = new Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS);
                        i.setData(Uri.parse("package:" + getPackageName()));
                        startActivity(i);
                    } catch (Exception ignored) {}
                    return;
                }
                try {
                    RingtoneManager.setActualDefaultRingtoneUri(
                            MainActivity.this, RingtoneManager.TYPE_RINGTONE, res.uri);
                    Toast.makeText(MainActivity.this, "¡Tono de llamada configurado! 🔔", Toast.LENGTH_LONG).show();
                    dlg.dismiss();
                } catch (Exception e) {
                    Toast.makeText(MainActivity.this,
                            "No se pudo cambiar el tono: " + e.getMessage(), Toast.LENGTH_LONG).show();
                }
            }
        }));

        box.addView(makeMenuRow("📤  Compartir clip", cGreen, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dlg.dismiss();
                try {
                    Intent si = new Intent(Intent.ACTION_SEND);
                    si.setType(res.fileName.endsWith(".mp3") ? "audio/mpeg" : "audio/mp4");
                    si.putExtra(Intent.EXTRA_STREAM, res.uri);
                    si.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    startActivity(Intent.createChooser(si, "Compartir clip con…"));
                } catch (Exception e) {
                    Toast.makeText(MainActivity.this, "No se pudo compartir", Toast.LENGTH_SHORT).show();
                }
            }
        }));

        TextView close = new TextView(this);
        close.setText("Listo");
        close.setGravity(Gravity.CENTER);
        close.setTextSize(14);
        close.setTypeface(null, Typeface.BOLD);
        close.setTextColor(cTextMuted);
        close.setPadding(dp(12), dp(8), dp(12), dp(4));
        close.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); loadSongsFromDevice(); }
        });
        box.addView(close);
        showRoundedDialog(dlg, box);
    }

    private TextView makeMenuRow(String text, int color, View.OnClickListener listener) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(15);
        tv.setTypeface(null, Typeface.BOLD);
        tv.setTextColor(color);
        tv.setPadding(dp(14), dp(13), dp(14), dp(13));
        tv.setBackground(roundRect(cSurfaceAlt, 12, 0, 0));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(8);
        tv.setLayoutParams(lp);
        tv.setOnClickListener(listener);
        return tv;
    }

    private void showRoundedDialog(Dialog dlg, View content) {
        dlg.setContentView(content);
        Window dw = dlg.getWindow();
        if (dw != null) {
            dw.setBackgroundDrawableResource(android.R.color.transparent);
            dw.setLayout(Math.min(dp(348), getResources().getDisplayMetrics().widthPixels - dp(28)),
                    ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        dlg.show();
    }

    // ---- Papelera (recuperable 30 días en Files), ocultar o eliminar definitivamente + Compartir ----
    private void showDeleteDialog(final List<Song> targets) {
        if (targets == null || targets.isEmpty()) return;
        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(20), dp(20), dp(14));
        box.setBackground(roundRect(cSurface, 18, cBorder, Math.max(1, dp(0.75f))));

        TextView heading = new TextView(this);
        heading.setText(targets.size() == 1 ? "¿Qué deseas hacer?" : targets.size() + " canciones seleccionadas");
        heading.setTextSize(18);
        heading.setTypeface(null, Typeface.BOLD);
        heading.setTextColor(cText);
        box.addView(heading);

        TextView desc = new TextView(this);
        desc.setText(targets.size() == 1
                ? "«" + targets.get(0).title + "»\n\nRecomendado: envíala a la papelera (puedes recuperarla durante 30 días desde Files → Papelera)."
                : "Recomendado: envíalas a la papelera (podrás recuperarlas durante 30 días desde Files → Papelera).");
        desc.setTextSize(13);
        desc.setTextColor(cTextMuted);
        desc.setLineSpacing(dp(2), 1f);
        desc.setPadding(0, dp(8), 0, dp(14));
        box.addView(desc);

        box.addView(makeMenuRow("🗑  Enviar a la papelera (30 días)", Color.parseColor("#E37400"), new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dlg.dismiss();
                requestTrashSongs(targets);
            }
        }));

        box.addView(makeMenuRow("👁  Solo quitar del reproductor (seguro)", cPrimary, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dlg.dismiss();
                hideSongsLocally(targets);
            }
        }));

        box.addView(makeMenuRow("✕  Eliminar definitivamente", Color.parseColor("#D93025"), new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dlg.dismiss();
                requestDeleteFromDevice(targets);
            }
        }));

        TextView cancel = new TextView(this);
        cancel.setText("Cancelar");
        cancel.setGravity(Gravity.CENTER);
        cancel.setTextSize(14);
        cancel.setTypeface(null, Typeface.BOLD);
        cancel.setTextColor(cTextMuted);
        cancel.setPadding(dp(12), dp(10), dp(12), dp(6));
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); }
        });
        box.addView(cancel);

        showRoundedDialog(dlg, box);
    }

    private void requestTrashSongs(List<Song> targets) {
        if (targets == null || targets.isEmpty()) return;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                List<Uri> uris = new ArrayList<>();
                for (Song s : targets) {
                    if (s.contentUri != null && "content".equals(s.contentUri.getScheme())) {
                        uris.add(s.contentUri);
                    }
                }
                if (uris.isEmpty()) {
                    Toast.makeText(this, "Este archivo no está en MediaStore; usa «Solo quitar» o bórralo desde Files.", Toast.LENGTH_LONG).show();
                    return;
                }
                pendingTrashSongs = new ArrayList<>(targets);
                PendingIntent pi = MediaStore.createTrashRequest(getContentResolver(), uris, true);
                startIntentSenderForResult(pi.getIntentSender(), REQ_TRASH_FILES, null, 0, 0, 0);
            } catch (Exception e) {
                pendingTrashSongs.clear();
                AppLog.log(this, "Trash", "Error al enviar a papelera: " + e.getMessage());
                Toast.makeText(this, "No se pudo mover a la papelera: " + e.getMessage(), Toast.LENGTH_LONG).show();
            }
        } else {
            Toast.makeText(this,
                    "Tu versión de Android (<11) no tiene papelera del sistema. Se ocultará de forma segura del reproductor.",
                    Toast.LENGTH_LONG).show();
            hideSongsLocally(targets);
        }
    }

    private void shareSongs(List<Song> targets) {
        if (targets == null || targets.isEmpty()) {
            Toast.makeText(this, "Primero marca o elige al menos un archivo", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            if (targets.size() == 1) {
                Song s = targets.get(0);
                if (s.path != null && (s.path.startsWith("http://") || s.path.startsWith("https://"))) {
                    Intent tx = new Intent(Intent.ACTION_SEND);
                    tx.setType("text/plain");
                    tx.putExtra(Intent.EXTRA_TEXT, s.title + "\n" + s.path);
                    startActivity(Intent.createChooser(tx, "Compartir enlace con…"));
                    return;
                }
                Uri shareUri = ShareFileProvider.getShareableUri(this, s.contentUri, s.path);
                if (shareUri == null) {
                    Toast.makeText(this, "No se encontró el archivo para compartir", Toast.LENGTH_SHORT).show();
                    return;
                }
                Intent si = new Intent(Intent.ACTION_SEND);
                si.setType(ShareFileProvider.guessMimeType(s.path, "audio/*"));
                si.putExtra(Intent.EXTRA_STREAM, shareUri);
                si.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                startActivity(Intent.createChooser(si, "Compartir «" + s.title + "» con…"));
            } else {
                ArrayList<Uri> uris = new ArrayList<>();
                for (Song s : targets) {
                    if (s.path != null && (s.path.startsWith("http://") || s.path.startsWith("https://"))) continue;
                    Uri u = ShareFileProvider.getShareableUri(this, s.contentUri, s.path);
                    if (u != null) uris.add(u);
                }
                if (uris.isEmpty()) {
                    Toast.makeText(this, "No hay archivos locales disponibles para compartir", Toast.LENGTH_SHORT).show();
                    return;
                }
                Intent si = new Intent(Intent.ACTION_SEND_MULTIPLE);
                si.setType("audio/*");
                si.putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris);
                si.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                startActivity(Intent.createChooser(si, "Compartir " + uris.size() + " canciones con…"));
            }
        } catch (Exception e) {
            AppLog.log(this, "Share", "Error al compartir: " + e.getMessage());
            Toast.makeText(this, "No se pudo compartir: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void shareStreamItem(LibraryDb.StreamItem item) {
        if (item == null) return;
        try {
            Intent tx = new Intent(Intent.ACTION_SEND);
            tx.setType("text/plain");
            tx.putExtra(Intent.EXTRA_TEXT, item.name + "\n" + item.url);
            startActivity(Intent.createChooser(tx, "Compartir enlace con…"));
        } catch (Exception e) {
            Toast.makeText(this, "No hay apps disponibles para compartir", Toast.LENGTH_SHORT).show();
        }
    }

    private void shareVideoItem(VideoItem v) {
        if (v == null) return;
        try {
            Uri shareUri = ShareFileProvider.getShareableUri(this, v.contentUri, v.path);
            if (shareUri == null) {
                Toast.makeText(this, "No se pudo compartir este video", Toast.LENGTH_SHORT).show();
                return;
            }
            Intent si = new Intent(Intent.ACTION_SEND);
            si.setType(ShareFileProvider.guessMimeType(v.path, "video/*"));
            si.putExtra(Intent.EXTRA_STREAM, shareUri);
            si.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(si, "Compartir video con…"));
        } catch (Exception e) {
            AppLog.log(this, "ShareVideo", "Error: " + e.getMessage());
            Toast.makeText(this, "No se pudo compartir el video", Toast.LENGTH_SHORT).show();
        }
    }

    private void showVideoActionsDialog(final VideoItem vItem) {
        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(18), dp(20), dp(14));
        box.setBackground(roundRect(cSurface, 18, cBorder, Math.max(1, dp(0.75f))));

        TextView heading = new TextView(this);
        heading.setText(vItem.title);
        heading.setTextSize(16);
        heading.setTypeface(null, Typeface.BOLD);
        heading.setTextColor(cText);
        heading.setMaxLines(2);
        heading.setEllipsize(TextUtils.TruncateAt.END);
        heading.setPadding(0, 0, 0, dp(10));
        box.addView(heading);

        box.addView(makeMenuRow("▶  Reproducir video", cPrimary, new View.OnClickListener() {
            @Override public void onClick(View v) {
                dlg.dismiss();
                if (musicService != null && musicService.isPlaying()) musicService.pause();
                Intent vi = new Intent(MainActivity.this, VideoPlayerActivity.class);
                vi.putExtra("id", vItem.id);
                vi.putExtra("title", vItem.title);
                vi.putExtra("path", vItem.path);
                vi.putExtra("uri", vItem.contentUri != null ? vItem.contentUri.toString() : "");
                startActivity(vi);
            }
        }));
        box.addView(makeMenuRow("✎  Renombrar video", cText, new View.OnClickListener() {
            @Override public void onClick(View v) {
                dlg.dismiss();
                showRenameVideoDialog(vItem);
            }
        }));
        box.addView(makeMenuRow("📤  Compartir video con otra app", cGreen, new View.OnClickListener() {
            @Override public void onClick(View v) {
                dlg.dismiss();
                shareVideoItem(vItem);
            }
        }));
        box.addView(makeMenuRow("🔒  Mover a Carpeta Segura (PIN)", Color.parseColor("#E37400"), new View.OnClickListener() {
            @Override public void onClick(View v) {
                dlg.dismiss();
                confirmLockVideoToVault(vItem);
            }
        }));
        box.addView(makeMenuRow("🗑  Enviar a la papelera (30 días)", Color.parseColor("#E37400"), new View.OnClickListener() {
            @Override public void onClick(View v) {
                dlg.dismiss();
                pendingScrollVideoId = findNextVideoId(lastRenderedVideos, vItem.id);
                requestTrashVideo(vItem);
            }
        }));
        box.addView(makeMenuRow("🔥  Eliminar definitivamente", Color.parseColor("#D93025"), new View.OnClickListener() {
            @Override public void onClick(View v) {
                dlg.dismiss();
                confirmPermanentDeleteVideo(vItem);
            }
        }));
        showRoundedDialog(dlg, box);
    }

    private void requestTrashVideo(VideoItem vItem) {
        if (vItem == null || vItem.contentUri == null) return;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                List<Uri> uris = new ArrayList<>();
                uris.add(vItem.contentUri);
                pendingTrashVideos.clear();
                pendingTrashVideos.add(vItem);
                PendingIntent pi = MediaStore.createTrashRequest(getContentResolver(), uris, true);
                startIntentSenderForResult(pi.getIntentSender(), REQ_TRASH_VIDEOS, null, 0, 0, 0);
            } catch (Exception e) {
                pendingTrashVideos.clear();
                pendingScrollVideoId = -1L;
                Toast.makeText(this, "No se pudo mover el video a la papelera", Toast.LENGTH_SHORT).show();
            }
        } else {
            Toast.makeText(this, "Android < 11 no tiene papelera del sistema; usa «Eliminar definitivamente».", Toast.LENGTH_LONG).show();
        }
    }

    private void showStorageFileActionsDialog(final File f, final Song matchedSong) {
        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(18), dp(20), dp(14));
        box.setBackground(roundRect(cSurface, 18, cBorder, Math.max(1, dp(0.75f))));

        TextView heading = new TextView(this);
        heading.setText(f.getName());
        heading.setTextSize(16);
        heading.setTypeface(null, Typeface.BOLD);
        heading.setTextColor(cText);
        heading.setMaxLines(2);
        heading.setEllipsize(TextUtils.TruncateAt.END);
        heading.setPadding(0, 0, 0, dp(10));
        box.addView(heading);

        final Song target = matchedSong != null ? matchedSong
                : new Song(-Math.abs(f.getAbsolutePath().hashCode()), f.getName(), "Archivo local", "", "", 0,
                        f.getParentFile() != null ? f.getParentFile().getName() : "Audio",
                        "", f.getAbsolutePath(), Uri.fromFile(f), 0, f.length(), f.lastModified() / 1000L);

        box.addView(makeMenuRow("📤  Compartir archivo con otra app", cGreen, new View.OnClickListener() {
            @Override public void onClick(View v) {
                dlg.dismiss();
                List<Song> one = new ArrayList<>();
                one.add(target);
                shareSongs(one);
            }
        }));
        if (matchedSong != null) {
            box.addView(makeMenuRow("🗑  Enviar a la papelera (30 días)", Color.parseColor("#E37400"), new View.OnClickListener() {
                @Override public void onClick(View v) {
                    dlg.dismiss();
                    List<Song> one = new ArrayList<>();
                    one.add(matchedSong);
                    requestTrashSongs(one);
                }
            }));
            box.addView(makeMenuRow("🔍  Detalles técnicos", cPrimary, new View.OnClickListener() {
                @Override public void onClick(View v) {
                    dlg.dismiss();
                    showSongTechInfoDialog(matchedSong);
                }
            }));
        }
        showRoundedDialog(dlg, box);
    }

    private void hideSongsLocally(List<Song> targets) {
        for (Song s : targets) {
            Long idObj = Long.valueOf(s.id);
            if (!hiddenIds.contains(idObj)) hiddenIds.add(idObj);
        }
        prefs.saveHiddenIds(hiddenIds);
        removeSongsFromMemoryAndQueue(targets);
        rebuildVisibleSongs();
        Toast.makeText(this,
                targets.size() == 1
                        ? "Quitada del reproductor (sigue en Files)"
                        : targets.size() + " quitadas del reproductor (siguen en Files)",
                Toast.LENGTH_SHORT).show();
    }

    private void requestDeleteFromDevice(List<Song> targets) {
        if (targets.isEmpty()) return;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                List<Uri> uris = new ArrayList<>();
                for (Song s : targets) uris.add(s.contentUri);
                pendingDeleteSongs = new ArrayList<>(targets);
                PendingIntent pi = MediaStore.createDeleteRequest(getContentResolver(), uris);
                startIntentSenderForResult(pi.getIntentSender(), REQ_DELETE_FILES, null, 0, 0, 0);
            } catch (Exception e) {
                pendingDeleteSongs.clear();
                Toast.makeText(this, "No se pudo pedir permiso para borrar: " + e.getMessage(), Toast.LENGTH_LONG).show();
            }
        } else {
            int deleted = 0;
            List<Song> done = new ArrayList<>();
            for (Song s : targets) {
                try {
                    int n = getContentResolver().delete(s.contentUri, null, null);
                    if (n > 0) {
                        deleted++;
                        done.add(s);
                    }
                } catch (Exception ignored) {}
            }
            if (!done.isEmpty()) {
                removeSongsFromMemoryAndQueue(done);
                loadSongsFromDevice();
            }
            Toast.makeText(this,
                    deleted > 0 ? deleted + " eliminadas del teléfono" : "No se pudieron eliminar",
                    Toast.LENGTH_SHORT).show();
        }
    }

    private void removeSongsFromMemoryAndQueue(List<Song> removed) {
        Set<Long> remIds = new HashSet<>();
        for (Song s : removed) {
            remIds.add(s.id);
            markedIds.remove(Long.valueOf(s.id));
        }
        prefs.saveMarkedIds(markedIds);

        List<Song> remaining = new ArrayList<>();
        for (Song s : allSongs) {
            if (!remIds.contains(s.id)) remaining.add(s);
        }
        allSongs = remaining;

        if (musicService != null) {
            Song cur = musicService.getCurrentSong();
            List<Song> newQueue = buildEffectiveQueue();
            if (cur != null && remIds.contains(cur.id)) {
                if (newQueue.isEmpty()) {
                    musicService.stopAndHideNotification();
                    if (playerDialog != null && playerDialog.isShowing()) playerDialog.dismiss();
                } else {
                    musicService.playQueue(newQueue, 0);
                }
            } else {
                musicService.syncQueueWithoutInterrupt(newQueue);
            }
        }
    }

    // ---- Ver y restaurar canciones ocultas ----
    private void showHiddenSongsDialog() {
        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(18), dp(18), dp(14));
        box.setBackground(roundRect(cSurface, 18, cBorder, Math.max(1, dp(0.75f))));

        TextView heading = new TextView(this);
        heading.setText("Canciones ocultas (" + hiddenIds.size() + ")");
        heading.setTextSize(18);
        heading.setTypeface(null, Typeface.BOLD);
        heading.setTextColor(cText);
        box.addView(heading);

        TextView desc = new TextView(this);
        desc.setText("Siguen guardadas en Files. Toca una para volver a mostrarla en el reproductor.");
        desc.setTextSize(12);
        desc.setTextColor(cTextMuted);
        desc.setPadding(0, dp(4), 0, dp(10));
        box.addView(desc);

        ScrollView sc = new ScrollView(this);
        LinearLayout listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);

        for (final Song s : rawDeviceSongs) {
            if (!hiddenIds.contains(Long.valueOf(s.id))) continue;
            TextView row = makeMenuRow("↺  " + s.title, cText, new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    hiddenIds.remove(Long.valueOf(s.id));
                    prefs.saveHiddenIds(hiddenIds);
                    rebuildVisibleSongs();
                    dlg.dismiss();
                    if (!hiddenIds.isEmpty()) showHiddenSongsDialog();
                }
            });
            row.setTextSize(14);
            listBox.addView(row);
        }
        sc.addView(listBox);
        box.addView(sc, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(240)));

        LinearLayout footer = new LinearLayout(this);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setPadding(0, dp(10), 0, 0);

        TextView restoreAll = new TextView(this);
        restoreAll.setText("Mostrar todas");
        restoreAll.setGravity(Gravity.CENTER);
        restoreAll.setTextColor(Color.WHITE);
        restoreAll.setTextSize(13);
        restoreAll.setTypeface(null, Typeface.BOLD);
        restoreAll.setPadding(dp(12), dp(10), dp(12), dp(10));
        restoreAll.setBackground(roundRect(cPrimary, 16, 0, 0));
        restoreAll.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                hiddenIds.clear();
                prefs.saveHiddenIds(hiddenIds);
                rebuildVisibleSongs();
                dlg.dismiss();
                Toast.makeText(MainActivity.this, "Todas las canciones visibles de nuevo", Toast.LENGTH_SHORT).show();
            }
        });
        footer.addView(restoreAll, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView close = new TextView(this);
        close.setText("Cerrar");
        close.setGravity(Gravity.CENTER);
        close.setTextColor(cTextMuted);
        close.setTextSize(13);
        close.setTypeface(null, Typeface.BOLD);
        close.setPadding(dp(14), dp(10), dp(14), dp(10));
        close.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dlg.dismiss();
            }
        });
        footer.addView(close);
        box.addView(footer);

        showRoundedDialog(dlg, box);
    }

    // ---- Mover canciones reales entre carpetas (y crear carpeta nueva) ----
    private void showMoveDialog(final List<Song> targets) {
        if (targets == null || targets.isEmpty()) return;
        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(18), dp(18), dp(14));
        box.setBackground(roundRect(cSurface, 18, cBorder, Math.max(1, dp(0.75f))));

        TextView heading = new TextView(this);
        heading.setText(targets.size() == 1 ? "Mover canción a…" : "Mover " + targets.size() + " canciones a…");
        heading.setTextSize(18);
        heading.setTypeface(null, Typeface.BOLD);
        heading.setTextColor(cText);
        box.addView(heading);

        TextView desc = new TextView(this);
        desc.setText("Elige la carpeta destino (el archivo real también se mueve en Files).");
        desc.setTextSize(12);
        desc.setTextColor(cTextMuted);
        desc.setPadding(0, dp(4), 0, dp(10));
        box.addView(desc);

        // Construye lista de carpetas válidas sin duplicados
        Map<String, String> destMap = new java.util.LinkedHashMap<>();
        destMap.put("Music/", "Music");
        destMap.put("Download/", "Download");
        for (MusicScanner.FolderGroup g : folders) {
            if (MusicScanner.isSafeMoveDestination(g.relPath)) {
                destMap.put(g.relPath, g.name + "  (" + g.relPath.substring(0, g.relPath.length() - 1) + ")");
            }
        }

        ScrollView sc = new ScrollView(this);
        LinearLayout listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);

        // Botón para crear una carpeta nueva dentro de Music/
        TextView newFolderBtn = makeMenuRow("＋  Crear nueva carpeta (en Music)", cPrimary, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dlg.dismiss();
                showCreateFolderDialog(targets);
            }
        });
        newFolderBtn.setBackground(roundRect(cPrimarySoft, 12, 0, 0));
        listBox.addView(newFolderBtn);

        String singleCurrentRel = (targets.size() == 1) ? targets.get(0).relPath : "";
        for (Map.Entry<String, String> e : destMap.entrySet()) {
            final String destRel = e.getKey();
            final boolean isSame = !singleCurrentRel.isEmpty() && singleCurrentRel.equalsIgnoreCase(destRel);
            TextView row = makeMenuRow(
                    "📁  " + e.getValue() + (isSame ? "  (actual)" : ""),
                    isSame ? cTextMuted : cText,
                    new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            if (isSame) {
                                Toast.makeText(MainActivity.this, "Ya está en esa carpeta", Toast.LENGTH_SHORT).show();
                                return;
                            }
                            dlg.dismiss();
                            requestMoveToFolder(targets, destRel);
                        }
                    });
            row.setTextSize(14);
            listBox.addView(row);
        }
        sc.addView(listBox);
        box.addView(sc, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(280)));

        TextView cancel = new TextView(this);
        cancel.setText("Cancelar");
        cancel.setGravity(Gravity.CENTER);
        cancel.setTextSize(14);
        cancel.setTypeface(null, Typeface.BOLD);
        cancel.setTextColor(cTextMuted);
        cancel.setPadding(dp(12), dp(10), dp(12), dp(4));
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dlg.dismiss();
            }
        });
        box.addView(cancel);

        showRoundedDialog(dlg, box);
    }

    private void showCreateFolderDialog(final List<Song> targets) {
        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(20), dp(20), dp(16));
        box.setBackground(roundRect(cSurface, 18, cBorder, Math.max(1, dp(0.75f))));

        TextView heading = new TextView(this);
        heading.setText("Nueva carpeta de música");
        heading.setTextSize(18);
        heading.setTypeface(null, Typeface.BOLD);
        heading.setTextColor(cText);
        box.addView(heading);

        TextView tip = new TextView(this);
        tip.setText("Se creará dentro de Music/ (también la verás en Files).");
        tip.setTextSize(12);
        tip.setTextColor(cTextMuted);
        tip.setPadding(0, dp(4), 0, dp(10));
        box.addView(tip);

        final EditText input = new EditText(this);
        input.setHint("Ej. Salsa, Baladas, Favoritas");
        input.setSingleLine(true);
        input.setTextSize(15);
        input.setTextColor(cText);
        input.setHintTextColor(cTextMuted);
        input.setPadding(dp(12), dp(10), dp(12), dp(10));
        input.setBackground(roundRect(cSurfaceAlt, 12, cBorder, dp(1)));
        box.addView(input, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        btnRow.setPadding(0, dp(14), 0, 0);

        TextView cancel = new TextView(this);
        cancel.setText("Cancelar");
        cancel.setTextSize(14);
        cancel.setTypeface(null, Typeface.BOLD);
        cancel.setTextColor(cTextMuted);
        cancel.setPadding(dp(14), dp(10), dp(14), dp(10));
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); }
        });
        btnRow.addView(cancel);

        TextView createBtn = new TextView(this);
        createBtn.setText("Crear y mover");
        createBtn.setTextSize(14);
        createBtn.setTypeface(null, Typeface.BOLD);
        createBtn.setTextColor(Color.WHITE);
        createBtn.setPadding(dp(16), dp(10), dp(16), dp(10));
        createBtn.setBackground(roundRect(cPrimary, 18, 0, 0));
        createBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String clean = input.getText().toString().trim()
                        .replaceAll("[\\\\/:*?\"<>|]", " ").trim();
                if (clean.isEmpty()) {
                    Toast.makeText(MainActivity.this, "Escribe un nombre válido para la carpeta", Toast.LENGTH_SHORT).show();
                    return;
                }
                String destRel = "Music/" + clean + "/";
                dlg.dismiss();
                requestMoveToFolder(targets, destRel);
            }
        });
        btnRow.addView(createBtn);
        box.addView(btnRow);

        dlg.setContentView(box);
        Window dw = dlg.getWindow();
        if (dw != null) {
            dw.setBackgroundDrawableResource(android.R.color.transparent);
            dw.setLayout(Math.min(dp(340), getResources().getDisplayMetrics().widthPixels - dp(32)),
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            dw.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        }
        dlg.show();
        input.requestFocus();
    }

    private void requestMoveToFolder(List<Song> targets, String destRelPath) {
        if (targets.isEmpty()) return;
        String normDest = Song.normalizeRelPath(destRelPath);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                List<Uri> uris = new ArrayList<>();
                for (Song s : targets) uris.add(s.contentUri);
                pendingMoveSongs = new ArrayList<>(targets);
                pendingMoveDestRelPath = normDest;
                PendingIntent pi = MediaStore.createWriteRequest(getContentResolver(), uris);
                startIntentSenderForResult(pi.getIntentSender(), REQ_MOVE_FILES, null, 0, 0, 0);
            } catch (Exception e) {
                pendingMoveSongs.clear();
                pendingMoveDestRelPath = "";
                Toast.makeText(this, "No se pudo pedir permiso para mover: " + e.getMessage(), Toast.LENGTH_LONG).show();
            }
        } else {
            executeMoveNow(targets, normDest);
        }
    }

    private void executeMoveNow(List<Song> targets, String destRelPath) {
        final String normDest = Song.normalizeRelPath(destRelPath);
        final String newFolderName = MusicScanner.folderNameFromRelPath(normDest);
        int moved = 0;
        int failed = 0;

        for (Song s : targets) {
            boolean ok = false;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                try {
                    ContentValues values = new ContentValues();
                    values.put(MediaStore.MediaColumns.RELATIVE_PATH, normDest);
                    int updated = getContentResolver().update(s.contentUri, values, null, null);
                    ok = updated > 0;
                } catch (Exception ignored) {
                    ok = false;
                }
            } else {
                try {
                    if (!s.path.isEmpty()) {
                        File src = new File(s.path);
                        File destDir = new File(Environment.getExternalStorageDirectory(), normDest);
                        if (!destDir.exists()) destDir.mkdirs();
                        File dst = new File(destDir, src.getName());
                        if (src.exists() && src.renameTo(dst)) {
                            MediaScannerConnection.scanFile(this,
                                    new String[]{src.getAbsolutePath(), dst.getAbsolutePath()}, null, null);
                            ok = true;
                        }
                    }
                } catch (Exception ignored) {
                    ok = false;
                }
            }

            if (ok) {
                moved++;
                s.relPath = normDest;
                s.folder = newFolderName;
                Song canonical = songById.get(s.id);
                if (canonical != null) {
                    canonical.relPath = normDest;
                    canonical.folder = newFolderName;
                }
            } else {
                failed++;
            }
        }

        if (moved > 0) {
            if (musicService != null) {
                Song cur = musicService.getCurrentSong();
                if (cur != null) {
                    Song c = songById.get(cur.id);
                    if (c != null) {
                        cur.folder = c.folder;
                        cur.relPath = c.relPath;
                    }
                }
            }
            loadSongsFromDevice();
        }

        if (failed == 0) {
            Toast.makeText(this,
                    moved == 1
                            ? "Movida a «" + newFolderName + "» ✓"
                            : moved + " canciones movidas a «" + newFolderName + "» ✓",
                    Toast.LENGTH_SHORT).show();
        } else if (moved > 0) {
            Toast.makeText(this,
                    moved + " movidas · " + failed + " no se pudieron mover (carpeta protegida).",
                    Toast.LENGTH_LONG).show();
        } else {
            Toast.makeText(this,
                    "No se pudo mover (el archivo puede estar en una carpeta protegida del sistema).",
                    Toast.LENGTH_LONG).show();
        }
    }

    // ---- Listas de reproducción (M3U / PLS) ----
    private void showCreatePlaylistDialog(final List<Song> initialSongs) {
        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(20), dp(20), dp(16));
        box.setBackground(roundRect(cSurface, 18, cBorder, Math.max(1, dp(0.75f))));

        TextView heading = new TextView(this);
        heading.setText(initialSongs != null && !initialSongs.isEmpty()
                ? "Guardar " + initialSongs.size() + " canciones como lista"
                : "Nueva lista de reproducción");
        heading.setTextSize(17);
        heading.setTypeface(null, Typeface.BOLD);
        heading.setTextColor(cText);
        box.addView(heading);

        final EditText input = new EditText(this);
        input.setHint("Ej. Favoritas, Viaje, Ejercicio");
        input.setSingleLine(true);
        input.setTextSize(15);
        input.setTextColor(cText);
        input.setHintTextColor(cTextMuted);
        input.setPadding(dp(12), dp(10), dp(12), dp(10));
        input.setBackground(roundRect(cSurfaceAlt, 12, cBorder, dp(1)));
        LinearLayout.LayoutParams inLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        inLp.topMargin = dp(12);
        box.addView(input, inLp);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(14), 0, 0);

        TextView cancel = new TextView(this);
        cancel.setText("Cancelar");
        cancel.setTextColor(cTextMuted);
        cancel.setTextSize(14);
        cancel.setTypeface(null, Typeface.BOLD);
        cancel.setPadding(dp(14), dp(10), dp(14), dp(10));
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); }
        });
        row.addView(cancel);

        TextView save = new TextView(this);
        save.setText("Guardar");
        save.setTextColor(Color.WHITE);
        save.setTextSize(14);
        save.setTypeface(null, Typeface.BOLD);
        save.setPadding(dp(18), dp(10), dp(18), dp(10));
        save.setBackground(roundRect(cPrimary, 18, 0, 0));
        save.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String name = input.getText().toString().trim();
                if (name.isEmpty()) {
                    Toast.makeText(MainActivity.this, "Escribe un nombre para la lista", Toast.LENGTH_SHORT).show();
                    return;
                }
                long pid = db.createPlaylist(name);
                if (initialSongs != null && !initialSongs.isEmpty()) {
                    db.setPlaylistSongs(pid, initialSongs);
                }
                playlists = db.loadPlaylists();
                dlg.dismiss();
                Toast.makeText(MainActivity.this, "Lista «" + name + "» guardada ✓", Toast.LENGTH_SHORT).show();
                if (activeTab == TAB_EXPLORE && exploreMode == MODE_PLAYLISTS) {
                    renderExploreTab();
                }
            }
        });
        row.addView(save);
        box.addView(row);

        showRoundedDialog(dlg, box);
        input.requestFocus();
    }

    private void showAddToPlaylistDialog(final List<Song> toAdd) {
        playlists = db.loadPlaylists();
        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(18), dp(18), dp(14));
        box.setBackground(roundRect(cSurface, 18, cBorder, Math.max(1, dp(0.75f))));

        TextView heading = new TextView(this);
        heading.setText("Añadir a lista de reproducción");
        heading.setTextSize(17);
        heading.setTypeface(null, Typeface.BOLD);
        heading.setTextColor(cText);
        box.addView(heading);

        ScrollView sc = new ScrollView(this);
        LinearLayout listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);

        TextView createNew = makeMenuRow("＋  Crear nueva lista con esta canción", cPrimary, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dlg.dismiss();
                showCreatePlaylistDialog(toAdd);
            }
        });
        createNew.setBackground(roundRect(cPrimarySoft, 12, 0, 0));
        listBox.addView(createNew);

        for (final LibraryDb.PlaylistInfo pl : playlists) {
            TextView row = makeMenuRow("🎵  " + pl.name + "  (" + pl.songCount + ")", cText, new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    db.addSongsToPlaylist(pl.id, toAdd);
                    playlists = db.loadPlaylists();
                    dlg.dismiss();
                    Toast.makeText(MainActivity.this, "Añadida a «" + pl.name + "» ✓", Toast.LENGTH_SHORT).show();
                }
            });
            row.setTextSize(14);
            listBox.addView(row);
        }
        sc.addView(listBox);
        LinearLayout.LayoutParams scLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(240));
        scLp.topMargin = dp(10);
        box.addView(sc, scLp);

        TextView close = new TextView(this);
        close.setText("Cerrar");
        close.setGravity(Gravity.CENTER);
        close.setTextColor(cTextMuted);
        close.setTextSize(14);
        close.setTypeface(null, Typeface.BOLD);
        close.setPadding(dp(12), dp(10), dp(12), dp(4));
        close.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); }
        });
        box.addView(close);

        showRoundedDialog(dlg, box);
    }

    private void showPlaylistOptionsDialog(final long playlistId, final String playlistName, final List<Song> plSongs) {
        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(18), dp(18), dp(14));
        box.setBackground(roundRect(cSurface, 18, cBorder, Math.max(1, dp(0.75f))));

        TextView heading = new TextView(this);
        heading.setText(playlistName);
        heading.setTextSize(18);
        heading.setTypeface(null, Typeface.BOLD);
        heading.setTextColor(cText);
        heading.setPadding(0, 0, 0, dp(10));
        box.addView(heading);

        box.addView(makeMenuRow("▶  Reproducir lista", cPrimary, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dlg.dismiss();
                if (!plSongs.isEmpty() && musicService != null) {
                    musicService.playQueue(plSongs, 0);
                }
            }
        }));

        box.addView(makeMenuRow("⭱  Exportar como .M3U (VLC / WMP)", cText, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dlg.dismiss();
                launchExportPlaylist(playlistName, plSongs, "m3u");
            }
        }));

        box.addView(makeMenuRow("⭱  Exportar como .PLS", cText, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dlg.dismiss();
                launchExportPlaylist(playlistName, plSongs, "pls");
            }
        }));

        box.addView(makeMenuRow("✎  Renombrar lista", cText, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dlg.dismiss();
                showRenamePlaylistDialog(playlistId, playlistName);
            }
        }));

        box.addView(makeMenuRow("🗑  Eliminar lista", Color.parseColor("#D93025"), new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                db.deletePlaylist(playlistId);
                playlists = db.loadPlaylists();
                selectedPlaylistId = -1;
                selectedPlaylistName = null;
                dlg.dismiss();
                renderExploreTab();
                Toast.makeText(MainActivity.this, "Lista eliminada", Toast.LENGTH_SHORT).show();
            }
        }));

        showRoundedDialog(dlg, box);
    }

    private void showRenamePlaylistDialog(final long playlistId, String currentName) {
        final Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(20), dp(20), dp(16));
        box.setBackground(roundRect(cSurface, 18, cBorder, Math.max(1, dp(0.75f))));

        TextView heading = new TextView(this);
        heading.setText("Renombrar lista");
        heading.setTextSize(17);
        heading.setTypeface(null, Typeface.BOLD);
        heading.setTextColor(cText);
        box.addView(heading);

        final EditText input = new EditText(this);
        input.setText(currentName);
        input.setSelectAllOnFocus(true);
        input.setSingleLine(true);
        input.setTextColor(cText);
        input.setPadding(dp(12), dp(10), dp(12), dp(10));
        input.setBackground(roundRect(cSurfaceAlt, 12, cBorder, dp(1)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(10);
        box.addView(input, lp);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.END);
        row.setPadding(0, dp(12), 0, 0);

        TextView cancel = new TextView(this);
        cancel.setText("Cancelar");
        cancel.setTextColor(cTextMuted);
        cancel.setPadding(dp(12), dp(10), dp(12), dp(10));
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); }
        });
        row.addView(cancel);

        TextView save = new TextView(this);
        save.setText("Guardar");
        save.setTextColor(Color.WHITE);
        save.setTypeface(null, Typeface.BOLD);
        save.setPadding(dp(16), dp(10), dp(16), dp(10));
        save.setBackground(roundRect(cPrimary, 16, 0, 0));
        save.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String n = input.getText().toString().trim();
                if (!n.isEmpty()) {
                    db.renamePlaylist(playlistId, n);
                    selectedPlaylistName = n;
                    playlists = db.loadPlaylists();
                    renderExploreTab();
                }
                dlg.dismiss();
            }
        });
        row.addView(save);
        box.addView(row);
        showRoundedDialog(dlg, box);
    }

    private void launchImportPlaylistPicker() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        try {
            startActivityForResult(intent, REQ_IMPORT_PLAYLIST);
        } catch (Exception e) {
            Toast.makeText(this, "No se pudo abrir el selector de archivos", Toast.LENGTH_SHORT).show();
        }
    }

    private void importPlaylistFromUri(Uri uri) {
        InputStream in = null;
        try {
            in = getContentResolver().openInputStream(uri);
            if (in == null) return;
            List<Song> matched = PlaylistIo.parseAndMatch(in, rawDeviceSongs);
            if (matched.isEmpty()) {
                Toast.makeText(this, "No se encontraron canciones coincidentes en este archivo.", Toast.LENGTH_LONG).show();
                return;
            }
            String fileName = "Lista importada";
            String seg = uri.getLastPathSegment();
            if (seg != null) {
                int sl = seg.lastIndexOf('/');
                fileName = sl >= 0 ? seg.substring(sl + 1) : seg;
                int dot = fileName.lastIndexOf('.');
                if (dot > 0) fileName = fileName.substring(0, dot);
            }
            long pid = db.createPlaylist(fileName);
            db.setPlaylistSongs(pid, matched);
            playlists = db.loadPlaylists();
            renderExploreTab();
            Toast.makeText(this, "Importada «" + fileName + "» (" + matched.size() + " canciones) ✓", Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            Toast.makeText(this, "Error al importar lista: " + e.getMessage(), Toast.LENGTH_LONG).show();
        } finally {
            try { if (in != null) in.close(); } catch (Exception ignored) {}
        }
    }

    private void launchExportPlaylist(String name, List<Song> songs, String format) {
        if (songs == null || songs.isEmpty()) {
            Toast.makeText(this, "La lista está vacía", Toast.LENGTH_SHORT).show();
            return;
        }
        pendingExportSongs = new ArrayList<>(songs);
        pendingExportFormat = format;
        String safeName = name.replaceAll("[\\\\/:*?\"<>|]", "_") + "." + format;
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType(format.equals("pls") ? "audio/x-scpls" : "audio/x-mpegurl");
        intent.putExtra(Intent.EXTRA_TITLE, safeName);
        try {
            startActivityForResult(intent, REQ_EXPORT_PLAYLIST);
        } catch (Exception e) {
            Toast.makeText(this, "No se pudo abrir el diálogo para guardar", Toast.LENGTH_SHORT).show();
        }
    }

    private void exportPlaylistToUri(Uri uri) {
        OutputStream out = null;
        try {
            out = getContentResolver().openOutputStream(uri);
            if (out == null) return;
            if ("pls".equals(pendingExportFormat)) {
                PlaylistIo.writePls(out, pendingExportSongs);
            } else {
                PlaylistIo.writeM3u(out, pendingExportSongs);
            }
            Toast.makeText(this, "Lista exportada (." + pendingExportFormat.toUpperCase(Locale.ROOT) + ") ✓", Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(this, "Error al exportar: " + e.getMessage(), Toast.LENGTH_LONG).show();
        } finally {
            pendingExportSongs.clear();
            try { if (out != null) out.close(); } catch (Exception ignored) {}
        }
    }

    // ---- Adaptador de Listas guardadas ----
    private class PlaylistAdapter extends BaseAdapter {
        private final List<LibraryDb.PlaylistInfo> items;

        PlaylistAdapter(List<LibraryDb.PlaylistInfo> items) {
            this.items = items;
        }

        @Override public int getCount() { return items.size(); }
        @Override public Object getItem(int position) { return items.get(position); }
        @Override public long getItemId(int position) { return items.get(position).id; }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            final LibraryDb.PlaylistInfo pl = items.get(position);
            LinearLayout row = new LinearLayout(MainActivity.this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(16), dp(10), dp(12), dp(10));

            TextView icon = new TextView(MainActivity.this);
            icon.setText("🎵");
            icon.setTextSize(20);
            icon.setGravity(Gravity.CENTER);
            icon.setBackground(roundRect(cPrimarySoft, 12, 0, 0));
            LinearLayout.LayoutParams iLp = new LinearLayout.LayoutParams(dp(46), dp(46));
            iLp.rightMargin = dp(14);
            row.addView(icon, iLp);

            LinearLayout texts = new LinearLayout(MainActivity.this);
            texts.setOrientation(LinearLayout.VERTICAL);
            TextView t = new TextView(MainActivity.this);
            t.setText(pl.name);
            t.setTextSize(15);
            t.setTypeface(null, Typeface.BOLD);
            t.setTextColor(cText);
            texts.addView(t);

            TextView s = new TextView(MainActivity.this);
            s.setText(pl.songCount + (pl.songCount == 1 ? " canción" : " canciones"));
            s.setTextSize(12);
            s.setTextColor(cTextMuted);
            texts.addView(s);
            row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView more = makeIconTapButton("⋮", 19, cTextMuted);
            more.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    List<Song> list = new ArrayList<>();
                    for (Long id : db.loadPlaylistSongIds(pl.id)) {
                        Song song = songById.get(id);
                        if (song != null) list.add(song);
                    }
                    showPlaylistOptionsDialog(pl.id, pl.name, list);
                }
            });
            row.addView(more);

            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    selectedPlaylistId = pl.id;
                    selectedPlaylistName = pl.name;
                    renderExploreTab();
                }
            });
            return row;
        }
    }

    // ---- Adaptador directo de Almacenamiento (Interno, SD y USB OTG) ----
    private class StorageAdapter extends BaseAdapter {
        private final List<Object> entries = new ArrayList<>();

        StorageAdapter(File dir) {
            if (dir == null) {
                entries.addAll(StorageBrowser.getStorageRoots(MainActivity.this));
            } else {
                entries.addAll(StorageBrowser.listSubfolders(dir));
                entries.addAll(StorageBrowser.listAudioFiles(dir));
            }
        }

        @Override public int getCount() { return entries.size(); }
        @Override public Object getItem(int position) { return entries.get(position); }
        @Override public long getItemId(int position) { return position; }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            final Object obj = entries.get(position);
            LinearLayout row = new LinearLayout(MainActivity.this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(16), dp(10), dp(16), dp(10));

            TextView icon = new TextView(MainActivity.this);
            icon.setTextSize(20);
            icon.setGravity(Gravity.CENTER);
            icon.setBackground(roundRect(cPrimarySoft, 12, 0, 0));
            LinearLayout.LayoutParams iLp = new LinearLayout.LayoutParams(dp(44), dp(44));
            iLp.rightMargin = dp(12);
            row.addView(icon, iLp);

            LinearLayout texts = new LinearLayout(MainActivity.this);
            texts.setOrientation(LinearLayout.VERTICAL);
            TextView titleTv = new TextView(MainActivity.this);
            titleTv.setTextSize(14);
            titleTv.setTypeface(null, Typeface.BOLD);
            titleTv.setTextColor(cText);
            titleTv.setSingleLine(true);
            titleTv.setEllipsize(TextUtils.TruncateAt.END);
            texts.addView(titleTv);
            TextView subTv = new TextView(MainActivity.this);
            subTv.setTextSize(12);
            subTv.setTextColor(cTextMuted);
            texts.addView(subTv);
            row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            if (obj instanceof StorageBrowser.StorageRoot) {
                final StorageBrowser.StorageRoot r = (StorageBrowser.StorageRoot) obj;
                icon.setText(r.removable ? "💾" : "📱");
                titleTv.setText(r.label);
                subTv.setText(r.dir.getAbsolutePath());
                row.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        currentStorageDir = r.dir;
                        renderExploreTab();
                    }
                });
            } else if (obj instanceof File) {
                final File f = (File) obj;
                if (f.isDirectory()) {
                    icon.setText("📁");
                    titleTv.setText(f.getName());
                    subTv.setText("Carpeta");
                    row.setOnClickListener(new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            currentStorageDir = f;
                            renderExploreTab();
                        }
                    });
                } else {
                    icon.setText("♫");
                    titleTv.setText(f.getName());
                    String ext = Song.extractExtension(f.getName(), f.getName()).toUpperCase(Locale.ROOT);
                    subTv.setText(ext + " · " + new Song(0, f.getName(), "", "", "", 0, "", "", f.getAbsolutePath(), null, 0, f.length(), 0).getFormattedSize());
                    Song match = null;
                    for (Song s : rawDeviceSongs) {
                        if (f.getAbsolutePath().equalsIgnoreCase(s.path)) {
                            match = s;
                            break;
                        }
                    }
                    final Song matchedFinal = match;
                    TextView stShareBtn = makeIconTapButton("📤", 16, cGreen);
                    stShareBtn.setContentDescription("Compartir archivo");
                    stShareBtn.setOnClickListener(new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            Song t = matchedFinal != null ? matchedFinal
                                    : new Song(-Math.abs(f.getAbsolutePath().hashCode()), f.getName(), "Archivo local", "", "", 0,
                                            f.getParentFile() != null ? f.getParentFile().getName() : "Audio",
                                            "", f.getAbsolutePath(), Uri.fromFile(f), 0, f.length(), f.lastModified() / 1000L);
                            List<Song> one = new ArrayList<>();
                            one.add(t);
                            shareSongs(one);
                        }
                    });
                    row.addView(stShareBtn);

                    TextView stMoreBtn = makeIconTapButton("⋮", 20, cTextMuted);
                    stMoreBtn.setTypeface(null, Typeface.BOLD);
                    stMoreBtn.setContentDescription("Más opciones");
                    stMoreBtn.setOnClickListener(new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            showStorageFileActionsDialog(f, matchedFinal);
                        }
                    });
                    row.addView(stMoreBtn);

                    row.setOnLongClickListener(new View.OnLongClickListener() {
                        @Override public boolean onLongClick(View v) {
                            showStorageFileActionsDialog(f, matchedFinal);
                            return true;
                        }
                    });
                    row.setOnClickListener(new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            if (musicService == null) return;
                            List<Song> folderQueue = new ArrayList<>();
                            int startIdx = 0;
                            for (Object entry : entries) {
                                if (!(entry instanceof File)) continue;
                                File ef = (File) entry;
                                if (ef.isDirectory()) continue;
                                Song itemSong = null;
                                for (Song s : rawDeviceSongs) {
                                    if (ef.getAbsolutePath().equalsIgnoreCase(s.path)) {
                                        itemSong = s;
                                        break;
                                    }
                                }
                                if (itemSong == null) {
                                    itemSong = new Song(-Math.abs(ef.getAbsolutePath().hashCode()),
                                            ef.getName(), "Archivo local", "", "", 0,
                                            ef.getParentFile() != null ? ef.getParentFile().getName() : "Audio",
                                            "", ef.getAbsolutePath(),
                                            android.net.Uri.fromFile(ef), 0, ef.length(), ef.lastModified() / 1000L);
                                }
                                if (ef.getAbsolutePath().equalsIgnoreCase(f.getAbsolutePath())) {
                                    startIdx = folderQueue.size();
                                }
                                folderQueue.add(itemSong);
                            }
                            if (!folderQueue.isEmpty()) {
                                prefs.setOnlyMarked(false);
                                musicService.playQueue(folderQueue, startIdx);
                            }
                        }
                    });
                }
            }
            return row;
        }
    }

    // ---- Adaptador universal de Carpetas / Álbumes / Artistas / Géneros ----
    private class FolderAdapter extends BaseAdapter {
        private final List<MusicScanner.FolderGroup> items;
        private final int groupMode;

        FolderAdapter(List<MusicScanner.FolderGroup> items, int groupMode) {
            this.items = items;
            this.groupMode = groupMode;
        }

        @Override public int getCount() { return items.size(); }
        @Override public Object getItem(int position) { return items.get(position); }
        @Override public long getItemId(int position) { return position; }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            final MusicScanner.FolderGroup g = items.get(position);
            Song current = musicService != null ? musicService.getCurrentSong() : null;
            boolean hasCurrent = false;
            if (current != null) {
                if (groupMode == MODE_FOLDERS) hasCurrent = g.name.equals(current.folder);
                else if (groupMode == MODE_ALBUMS) hasCurrent = g.name.equals(current.album);
                else if (groupMode == MODE_ARTISTS) hasCurrent = g.name.equals(current.artist);
                else if (groupMode == MODE_GENRES) hasCurrent = g.name.equals(current.genre);
            }
            boolean isPlayingHere = hasCurrent && musicService.isPlaying();

            LinearLayout row = new LinearLayout(MainActivity.this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(hasCurrent ? dp(10) : dp(16), dp(10), dp(16), dp(10));
            if (hasCurrent) {
                row.setBackground(roundRect(cGreenSoft, 14, cGreen, dp(1.5f)));
            }

            if (hasCurrent) {
                View accent = new View(MainActivity.this);
                accent.setBackground(roundRect(cGreen, 3, 0, 0));
                LinearLayout.LayoutParams aLp = new LinearLayout.LayoutParams(dp(5), dp(42));
                aLp.rightMargin = dp(10);
                row.addView(accent, aLp);
            }

            FrameLayout iconBox = new FrameLayout(MainActivity.this);
            iconBox.setBackground(roundRect(hasCurrent ? cGreen : cPrimarySoft, 12, 0, 0));
            if (hasCurrent) {
                LiveBarsView bars = new LiveBarsView(MainActivity.this);
                bars.setBarColor(Color.WHITE);
                bars.setPlaying(isPlayingHere);
                iconBox.addView(bars, new FrameLayout.LayoutParams(dp(26), dp(24), Gravity.CENTER));
            } else if (groupMode == MODE_ALBUMS && !g.songs.isEmpty()) {
                final TextView fallback = new TextView(MainActivity.this);
                fallback.setText("💿");
                fallback.setTextSize(21);
                fallback.setGravity(Gravity.CENTER);
                iconBox.addView(fallback, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                final ImageView art = new ImageView(MainActivity.this);
                art.setScaleType(ImageView.ScaleType.CENTER_CROP);
                art.setVisibility(View.GONE);
                iconBox.addView(art, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                ArtworkLoader.loadInto(MainActivity.this, g.songs.get(0), dp(48), art, new ArtworkLoader.Callback() {
                    @Override
                    public void onLoaded(android.graphics.Bitmap bmp) {
                        if (bmp != null) {
                            art.setVisibility(View.VISIBLE);
                            fallback.setVisibility(View.GONE);
                        }
                    }
                });
            } else {
                TextView icon = new TextView(MainActivity.this);
                icon.setText(groupMode == MODE_ARTISTS ? "🎤" : (groupMode == MODE_GENRES ? "🏷" : "📁"));
                icon.setTextSize(21);
                icon.setGravity(Gravity.CENTER);
                iconBox.addView(icon, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            }
            LinearLayout.LayoutParams iLp = new LinearLayout.LayoutParams(dp(46), dp(46));
            iLp.rightMargin = dp(14);
            row.addView(iconBox, iLp);

            LinearLayout texts = new LinearLayout(MainActivity.this);
            texts.setOrientation(LinearLayout.VERTICAL);

            TextView titleTv = new TextView(MainActivity.this);
            titleTv.setText(g.name);
            titleTv.setTextSize(15);
            titleTv.setTypeface(null, Typeface.BOLD);
            titleTv.setTextColor(hasCurrent ? cGreen : cText);
            titleTv.setSingleLine(true);
            titleTv.setEllipsize(TextUtils.TruncateAt.END);
            texts.addView(titleTv);

            int markedInFolder = 0;
            for (Song s : g.songs) {
                if (markedIds.contains(s.id)) markedInFolder++;
            }
            TextView subTv = new TextView(MainActivity.this);
            String extra = markedInFolder > 0 ? " · " + markedInFolder + " marcadas" : "";
            String subPrefix = !g.subtitle.isEmpty() ? g.subtitle + " · " : "";
            String playPrefix = isPlayingHere ? "● SONANDO AQUÍ · " : (hasCurrent ? "⏸ EN PAUSA AQUÍ · " : "");
            subTv.setText(playPrefix + subPrefix + g.songs.size() + (g.songs.size() == 1 ? " canción" : " canciones") + extra);
            subTv.setTextSize(12);
            subTv.setTypeface(null, hasCurrent ? Typeface.BOLD : Typeface.NORMAL);
            subTv.setTextColor(hasCurrent ? cGreen : (markedInFolder > 0 ? cPrimary : cTextMuted));
            subTv.setSingleLine(true);
            subTv.setEllipsize(TextUtils.TruncateAt.END);
            texts.addView(subTv);
            row.addView(texts, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView arrow = new TextView(MainActivity.this);
            arrow.setText("›");
            arrow.setTextSize(22);
            arrow.setTextColor(hasCurrent ? cGreen : cTextMuted);
            row.addView(arrow);

            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (groupMode == MODE_FOLDERS) {
                        selectedFolderName = g.name;
                    } else {
                        selectedGroupName = g.name;
                    }
                    renderExploreTab();
                }
            });
            return row;
        }
    }

    // ---- Adaptador de Canciones con carátula, formato, reanudación y casilla ✓ ----
    private class SongAdapter extends BaseAdapter {
        private List<Song> items;
        private final boolean markedTabMode;

        SongAdapter(List<Song> items, boolean markedTabMode) {
            this.items = new ArrayList<>(items != null ? items : new ArrayList<Song>());
            this.markedTabMode = markedTabMode;
        }

        void replaceItems(List<Song> newItems) {
            this.items = new ArrayList<>(newItems != null ? newItems : new ArrayList<Song>());
        }

        @Override public int getCount() { return items.size(); }
        @Override public Object getItem(int position) { return items.get(position); }
        @Override public long getItemId(int position) { return items.get(position).id; }

        @Override
        public View getView(final int position, View convertView, ViewGroup parent) {
            final Song song = items.get(position);
            boolean marked = isMarked(song.id);
            Song current = musicService != null ? musicService.getCurrentSong() : null;
            boolean isCurrent = (current != null && current.id == song.id);
            boolean isPlaying = isCurrent && musicService.isPlaying();
            boolean isFlash = (!isCurrent && song.id == flashSongId);

            LinearLayout outerWrap = new LinearLayout(MainActivity.this);
            outerWrap.setOrientation(LinearLayout.VERTICAL);
            if (isCurrent || isFlash) {
                outerWrap.setPadding(dp(8), dp(4), dp(8), dp(4));
            }

            LinearLayout row = new LinearLayout(MainActivity.this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            if (isCurrent) {
                row.setPadding(dp(8), dp(10), dp(6), dp(10));
                row.setBackground(roundRect(cGreenSoft, 14, cGreen, dp(1.5f)));
            } else if (isFlash) {
                row.setPadding(dp(10), dp(10), dp(8), dp(10));
                row.setBackground(roundRect(cPrimarySoft, 14, cPrimary, dp(1.6f)));
            } else {
                row.setPadding(dp(14), dp(10), dp(10), dp(10));
                row.setBackgroundColor(marked && !markedTabMode ? cPrimarySoft : Color.TRANSPARENT);
            }

            // Barra vertical gruesa verde para distinguir de inmediato la canción que suena
            if (isCurrent) {
                View accentBar = new View(MainActivity.this);
                accentBar.setBackground(roundRect(cGreen, 3, 0, 0));
                LinearLayout.LayoutParams aLp = new LinearLayout.LayoutParams(dp(5), dp(46));
                aLp.rightMargin = dp(10);
                row.addView(accentBar, aLp);
            }

            // Carátula real del álbum (con barras animadas encima si es la que suena)
            FrameLayout iconBox = new FrameLayout(MainActivity.this);
            iconBox.setBackground(roundRect(isCurrent ? cGreen : cPrimarySoft, 12, 0, 0));
            final ImageView coverIv = new ImageView(MainActivity.this);
            coverIv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            coverIv.setVisibility(View.GONE);
            iconBox.addView(coverIv, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

            if (isCurrent) {
                LiveBarsView bars = new LiveBarsView(MainActivity.this);
                bars.setBarColor(Color.WHITE);
                bars.setPlaying(isPlaying);
                iconBox.addView(bars, new FrameLayout.LayoutParams(dp(26), dp(24), Gravity.CENTER));
            } else {
                final TextView icon = new TextView(MainActivity.this);
                icon.setText("♫");
                icon.setTextSize(19);
                icon.setGravity(Gravity.CENTER);
                icon.setTextColor(cPrimary);
                iconBox.addView(icon, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                ArtworkLoader.loadInto(MainActivity.this, song, dp(48), coverIv, new ArtworkLoader.Callback() {
                    @Override
                    public void onLoaded(android.graphics.Bitmap bmp) {
                        if (bmp != null) {
                            coverIv.setVisibility(View.VISIBLE);
                            icon.setVisibility(View.GONE);
                        }
                    }
                });
            }
            if (isCurrent) {
                ArtworkLoader.loadInto(MainActivity.this, song, dp(48), coverIv, new ArtworkLoader.Callback() {
                    @Override
                    public void onLoaded(android.graphics.Bitmap bmp) {
                        if (bmp != null) {
                            coverIv.setVisibility(View.VISIBLE);
                            coverIv.setAlpha(0.45f);
                        }
                    }
                });
            }

            LinearLayout.LayoutParams iLp = new LinearLayout.LayoutParams(dp(44), dp(44));
            iLp.rightMargin = dp(12);
            row.addView(iconBox, iLp);

            // Título + insignia SONANDO + tiempo en vivo / duración + formato + reanudación
            LinearLayout texts = new LinearLayout(MainActivity.this);
            texts.setOrientation(LinearLayout.VERTICAL);

            TextView titleTv = new TextView(MainActivity.this);
            titleTv.setText(song.title);
            titleTv.setTextSize(isCurrent ? 15 : 14);
            titleTv.setTypeface(null, (isCurrent || marked) ? Typeface.BOLD : Typeface.NORMAL);
            titleTv.setTextColor(isCurrent ? cGreen : cText);
            titleTv.setSingleLine(true);
            titleTv.setEllipsize(TextUtils.TruncateAt.END);
            texts.addView(titleTv);

            if (isCurrent) {
                LinearLayout badgeRow = new LinearLayout(MainActivity.this);
                badgeRow.setOrientation(LinearLayout.HORIZONTAL);
                badgeRow.setGravity(Gravity.CENTER_VERTICAL);
                LinearLayout.LayoutParams brLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                brLp.topMargin = dp(3);

                TextView pill = new TextView(MainActivity.this);
                pill.setText(isPlaying ? "● SONANDO" : "⏸ PAUSA");
                pill.setTextSize(10);
                pill.setTypeface(null, Typeface.BOLD);
                pill.setTextColor(Color.WHITE);
                pill.setPadding(dp(7), dp(2), dp(7), dp(2));
                pill.setBackground(roundRect(isPlaying ? cGreen : cTextMuted, 10, 0, 0));
                LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                pLp.rightMargin = dp(7);
                badgeRow.addView(pill, pLp);

                int dur = musicService != null ? Math.max(musicService.getDuration(), (int) song.durationMs) : (int) song.durationMs;
                int pos = musicService != null ? Math.max(0, Math.min(musicService.getCurrentPosition(), Math.max(1, dur))) : 0;
                TextView liveTimeTv = new TextView(MainActivity.this);
                String extra = " · " + song.folder;
                liveTimeTv.setText(formatMs(pos) + " / " + formatMs(dur) + extra);
                liveTimeTv.setTextSize(12);
                liveTimeTv.setTypeface(null, Typeface.BOLD);
                liveTimeTv.setTextColor(cGreen);
                liveTimeTv.setSingleLine(true);
                liveTimeTv.setEllipsize(TextUtils.TruncateAt.END);
                badgeRow.addView(liveTimeTv);

                activePlayingRowTimeTv = liveTimeTv;
                activePlayingRowSongId = song.id;
                activePlayingRowExtra = extra;

                texts.addView(badgeRow, brLp);
            } else {
                TextView subTv = new TextView(MainActivity.this);
                String extBadge = (!song.extension.isEmpty() && !song.extension.equals("mp3"))
                        ? song.extension.toUpperCase(Locale.ROOT) + " · " : "";
                String resumeHint = song.getResumeHint();
                String resumeSuffix = !resumeHint.isEmpty() ? " · " + resumeHint : "";
                subTv.setText(extBadge + song.folder + " · " + song.getFormattedDuration() + resumeSuffix);
                subTv.setTextSize(12);
                subTv.setTextColor(!resumeHint.isEmpty() ? cPrimary : cTextMuted);
                subTv.setSingleLine(true);
                subTv.setEllipsize(TextUtils.TruncateAt.END);
                texts.addView(subTv);
            }

            if (!searchQuery.trim().isEmpty()) {
                String lyrSnap = lyricSnippetMatches.get(song.id);
                if (lyrSnap != null && !lyrSnap.isEmpty()) {
                    TextView lyrTv = new TextView(MainActivity.this);
                    lyrTv.setText("♪ " + lyrSnap);
                    lyrTv.setTextSize(11);
                    lyrTv.setTypeface(null, Typeface.ITALIC);
                    lyrTv.setTextColor(cPrimary);
                    lyrTv.setSingleLine(true);
                    lyrTv.setEllipsize(TextUtils.TruncateAt.END);
                    lyrTv.setPadding(0, dp(2), 0, 0);
                    texts.addView(lyrTv);
                }
            }

            row.addView(texts, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            // Al tocar la fila, reproduce la canción
            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (musicService == null) return;
                    if (markedTabMode) {
                        playMarkedQueue(position);
                    } else {
                        prefs.setOnlyMarked(false);
                        musicService.playQueue(new ArrayList<>(items), position);
                    }
                }
            });

            // Pulsación larga: en Explorar marca/desmarca, en Marcadas abre el menú completo
            row.setOnLongClickListener(new View.OnLongClickListener() {
                @Override
                public boolean onLongClick(View v) {
                    v.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
                    if (markedTabMode) {
                        showSongActionsDialog(song);
                    } else {
                        toggleMark(song.id);
                    }
                    return true;
                }
            });

            if (markedTabMode) {
                // Botones rápidos ▲ ▼ para ordenar la cola de reproducción
                TextView upBtn = makeIconTapButton("▲", 14, position > 0 ? cTextMuted : cBorder);
                upBtn.setMinimumWidth(dp(34));
                upBtn.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        if (position <= 0) return;
                        long tmp = markedIds.get(position - 1);
                        markedIds.set(position - 1, markedIds.get(position));
                        markedIds.set(position, tmp);
                        prefs.saveMarkedIds(markedIds);
                        if (musicService != null && prefs.isOnlyMarked()) {
                            musicService.syncQueueWithoutInterrupt(getMarkedSongs());
                        }
                        renderMarkedTab();
                    }
                });
                row.addView(upBtn);

                TextView downBtn = makeIconTapButton("▼", 14, position < items.size() - 1 ? cTextMuted : cBorder);
                downBtn.setMinimumWidth(dp(34));
                downBtn.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        if (position >= markedIds.size() - 1) return;
                        long tmp = markedIds.get(position + 1);
                        markedIds.set(position + 1, markedIds.get(position));
                        markedIds.set(position, tmp);
                        prefs.saveMarkedIds(markedIds);
                        if (musicService != null && prefs.isOnlyMarked()) {
                            musicService.syncQueueWithoutInterrupt(getMarkedSongs());
                        }
                        renderMarkedTab();
                    }
                });
                row.addView(downBtn);

                TextView removeBtn = makeIconTapButton("✕", 16, cTextMuted);
                removeBtn.setMinimumWidth(dp(36));
                removeBtn.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        toggleMark(song.id);
                        renderMarkedTab();
                    }
                });
                row.addView(removeBtn);
            } else {
                // Botón ⋮ estilo Files (Renombrar, Mover a carpeta, Eliminar, Marcar)
                TextView moreBtn = makeIconTapButton("⋮", 20, song.isRenamed() ? cPrimary : cTextMuted);
                moreBtn.setTypeface(null, Typeface.BOLD);
                moreBtn.setMinimumWidth(dp(38));
                moreBtn.setFocusable(false);
                moreBtn.setFocusableInTouchMode(false);
                moreBtn.setContentDescription("Más opciones");
                moreBtn.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        showSongActionsDialog(song);
                    }
                });
                row.addView(moreBtn, new LinearLayout.LayoutParams(dp(40), dp(48)));

                // Casilla grande y confiable (48x52 dp) separada del borde del teléfono
                TextView check = new TextView(MainActivity.this);
                check.setText(marked ? "✓" : "");
                check.setTextSize(17);
                check.setTypeface(null, Typeface.BOLD);
                check.setTextColor(Color.WHITE);
                check.setGravity(Gravity.CENTER);
                check.setClickable(false);
                check.setFocusable(false);
                check.setBackground(marked
                        ? roundRect(cPrimary, 8, cPrimary, dp(2))
                        : roundRect(Color.TRANSPARENT, 8, cTextMuted, dp(2)));

                FrameLayout checkTouch = new FrameLayout(MainActivity.this);
                checkTouch.setClickable(true);
                checkTouch.setFocusable(false);
                checkTouch.setFocusableInTouchMode(false);
                checkTouch.setPadding(dp(4), dp(6), dp(12), dp(6));
                checkTouch.addView(check, new FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER));
                checkTouch.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        v.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);
                        toggleMark(song.id);
                    }
                });
                row.addView(checkTouch, new LinearLayout.LayoutParams(dp(48), dp(52)));
            }

            outerWrap.addView(row);
            return outerWrap;
        }
    }

    // ---- Adaptador de Cola de reproducción editable (arrastrar ≡, subir/bajar, quitar ✕) ----
    private class QueueAdapter extends BaseAdapter {
        private final List<Song> items;
        private int draggingPos = -1;

        QueueAdapter(List<Song> items) {
            this.items = new ArrayList<>(items);
        }

        @Override public int getCount() { return items.size(); }
        @Override public Object getItem(int position) { return items.get(position); }
        @Override public long getItemId(int position) {
            Song s = items.get(position);
            return s.id * 31L + position;
        }

        private void swapLocal(int from, int to) {
            if (from < 0 || to < 0 || from >= items.size() || to >= items.size() || from == to) return;
            Song moved = items.remove(from);
            items.add(to, moved);
            if (musicService != null) {
                musicService.moveQueueItem(from, to);
            }
            notifyDataSetChanged();
        }

        View.OnTouchListener createListDragTouchListener(final ListView listView) {
            return new View.OnTouchListener() {
                @Override
                public boolean onTouch(View v, android.view.MotionEvent ev) {
                    int action = ev.getActionMasked();
                    if (action == android.view.MotionEvent.ACTION_DOWN) {
                        if (ev.getX() <= dp(52)) {
                            int pos = listView.pointToPosition(Math.round(ev.getX()), Math.round(ev.getY()));
                            if (pos != AdapterView.INVALID_POSITION && pos >= 0 && pos < items.size()) {
                                draggingPos = pos;
                                listView.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
                                listView.requestDisallowInterceptTouchEvent(true);
                                notifyDataSetChanged();
                                return true;
                            }
                        }
                        return false;
                    } else if (action == android.view.MotionEvent.ACTION_MOVE && draggingPos >= 0) {
                        int localY = Math.round(ev.getY());
                        int edge = dp(42);
                        if (localY < edge) {
                            listView.smoothScrollBy(-dp(18), 40);
                        } else if (localY > listView.getHeight() - edge) {
                            listView.smoothScrollBy(dp(18), 40);
                        }
                        int target = listView.pointToPosition(
                                listView.getWidth() / 2,
                                Math.max(2, Math.min(listView.getHeight() - 2, localY)));
                        if (target != AdapterView.INVALID_POSITION && target >= 0 && target < items.size() && target != draggingPos) {
                            swapLocal(draggingPos, target);
                            draggingPos = target;
                        }
                        return true;
                    } else if ((action == android.view.MotionEvent.ACTION_UP || action == android.view.MotionEvent.ACTION_CANCEL) && draggingPos >= 0) {
                        listView.requestDisallowInterceptTouchEvent(false);
                        draggingPos = -1;
                        notifyDataSetChanged();
                        return true;
                    }
                    return false;
                }
            };
        }

        @Override
        public View getView(final int position, View convertView, ViewGroup parent) {
            final Song song = items.get(position);
            int curIdx = musicService != null ? musicService.getCurrentIndex() : -1;
            boolean isCurrent = (position == curIdx);
            boolean isPlaying = isCurrent && musicService != null && musicService.isPlaying();
            boolean isDragging = (position == draggingPos);

            LinearLayout outerWrap = new LinearLayout(MainActivity.this);
            outerWrap.setOrientation(LinearLayout.VERTICAL);
            if (isCurrent || isDragging) {
                outerWrap.setPadding(dp(8), dp(4), dp(8), dp(4));
            }

            LinearLayout row = new LinearLayout(MainActivity.this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            if (isDragging) {
                row.setPadding(dp(8), dp(10), dp(6), dp(10));
                row.setBackground(roundRect(cPrimarySoft, 14, cPrimary, dp(2)));
                row.setElevation(dp(4));
            } else if (isCurrent) {
                row.setPadding(dp(8), dp(10), dp(6), dp(10));
                row.setBackground(roundRect(cGreenSoft, 14, cGreen, dp(1.5f)));
            } else {
                row.setPadding(dp(8), dp(9), dp(6), dp(9));
                row.setBackgroundColor(Color.TRANSPARENT);
            }

            // Asa de arrastre ≡ para reordenar con el dedo (gestionada por ListView para no perder el toque)
            TextView dragHandle = new TextView(MainActivity.this);
            dragHandle.setText("≡");
            dragHandle.setTextSize(22);
            dragHandle.setTypeface(null, Typeface.BOLD);
            dragHandle.setGravity(Gravity.CENTER);
            dragHandle.setTextColor(isDragging ? cPrimary : cTextMuted);
            dragHandle.setContentDescription("Arrastrar para reordenar");
            row.addView(dragHandle, new LinearLayout.LayoutParams(dp(40), dp(48)));

            // Carátula / indicador animado
            FrameLayout iconBox = new FrameLayout(MainActivity.this);
            iconBox.setBackground(roundRect(isCurrent ? cGreen : cPrimarySoft, 10, 0, 0));
            final ImageView coverIv = new ImageView(MainActivity.this);
            coverIv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            coverIv.setVisibility(View.GONE);
            iconBox.addView(coverIv, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

            if (isCurrent) {
                LiveBarsView bars = new LiveBarsView(MainActivity.this);
                bars.setBarColor(Color.WHITE);
                bars.setPlaying(isPlaying);
                iconBox.addView(bars, new FrameLayout.LayoutParams(dp(22), dp(20), Gravity.CENTER));
                ArtworkLoader.loadInto(MainActivity.this, song, dp(42), coverIv, new ArtworkLoader.Callback() {
                    @Override
                    public void onLoaded(android.graphics.Bitmap bmp) {
                        if (bmp != null) {
                            coverIv.setVisibility(View.VISIBLE);
                            coverIv.setAlpha(0.45f);
                        }
                    }
                });
            } else {
                final TextView numTv = new TextView(MainActivity.this);
                numTv.setText(String.valueOf(position + 1));
                numTv.setTextSize(13);
                numTv.setTypeface(null, Typeface.BOLD);
                numTv.setGravity(Gravity.CENTER);
                numTv.setTextColor(cPrimary);
                iconBox.addView(numTv, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                ArtworkLoader.loadInto(MainActivity.this, song, dp(42), coverIv, new ArtworkLoader.Callback() {
                    @Override
                    public void onLoaded(android.graphics.Bitmap bmp) {
                        if (bmp != null) {
                            coverIv.setVisibility(View.VISIBLE);
                            numTv.setVisibility(View.GONE);
                        }
                    }
                });
            }
            LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(42), dp(42));
            iconLp.rightMargin = dp(10);
            row.addView(iconBox, iconLp);

            // Textos
            LinearLayout texts = new LinearLayout(MainActivity.this);
            texts.setOrientation(LinearLayout.VERTICAL);

            TextView title = new TextView(MainActivity.this);
            title.setText(song.title);
            title.setTextSize(14);
            title.setTypeface(null, isCurrent ? Typeface.BOLD : Typeface.NORMAL);
            title.setTextColor(isCurrent ? cGreen : cText);
            title.setSingleLine(true);
            title.setEllipsize(TextUtils.TruncateAt.END);
            texts.addView(title);

            TextView sub = new TextView(MainActivity.this);
            sub.setTextSize(11);
            sub.setSingleLine(true);
            sub.setEllipsize(TextUtils.TruncateAt.END);
            if (isCurrent) {
                int pos = musicService != null ? musicService.getCurrentPosition() : 0;
                int dur = musicService != null ? Math.max(musicService.getDuration(), (int) song.durationMs) : (int) song.durationMs;
                String extra = " · " + (isPlaying ? "SONANDO" : "EN PAUSA");
                sub.setText(formatMs(pos) + " / " + formatMs(dur) + extra);
                sub.setTextColor(cGreen);
                sub.setTypeface(null, Typeface.BOLD);
                activePlayingRowTimeTv = sub;
                activePlayingRowSongId = song.id;
                activePlayingRowExtra = extra;
            } else {
                sub.setText(song.artist + " · " + song.getFormattedDuration());
                sub.setTextColor(cTextMuted);
            }
            texts.addView(sub);

            LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            texts.setLayoutParams(tLp);
            texts.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (musicService != null) {
                        musicService.playQueue(new ArrayList<>(items), position);
                        updateMiniPlayer();
                        notifyDataSetChanged();
                    }
                }
            });
            row.addView(texts);

            // Botones ▲ / ▼ / ✕ para accesibilidad y edición rápida
            TextView upBtn = makeIconTapButton("▲", 12, position > 0 ? cTextMuted : cBorder);
            upBtn.setMinimumWidth(dp(30));
            upBtn.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (position > 0) swapLocal(position, position - 1);
                }
            });
            row.addView(upBtn);

            TextView downBtn = makeIconTapButton("▼", 12, position < items.size() - 1 ? cTextMuted : cBorder);
            downBtn.setMinimumWidth(dp(30));
            downBtn.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (position < items.size() - 1) swapLocal(position, position + 1);
                }
            });
            row.addView(downBtn);

            TextView remBtn = makeIconTapButton("✕", 15, cTextMuted);
            remBtn.setMinimumWidth(dp(32));
            remBtn.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (musicService != null) {
                        musicService.removeFromQueue(position);
                    }
                    renderMarkedTab();
                }
            });
            row.addView(remBtn);

            outerWrap.addView(row);
            return outerWrap;
        }
    }
}
