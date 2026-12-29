# Only The Best Music — Architecture Reference

- **Package:** `com.otbm.music`
- **SDK:** `minSdkVersion="26"` (Android 8.0), `targetSdkVersion="34"`, compiled with SDK 35 (`/opt/android-sdk/build-tools/35.0.0`).
- **Repository:** `luisgamez7/only-the-best-music` (branch `main`).
- **Total source:** ~27,400 lines pure Java across 46 files in `src/com/otbm/music/`.

## Core Files (Largest)
| File | Lines | Responsibility |
| --- | ---: | --- |
| `MainActivity.java` | ~14,103 | Single-activity UI shell: Explorar, Marcadas, Ecualizador, Tools Hub, Modo DJ, Full/Mini player, dialogs, changelog. **Edit sequentially only.** |
| `MusicService.java` | ~2,097 | Background audio service, MediaPlayer + LibVLC switch, gapless/crossfade, ReplayGain, 10-band EQ (`DynamicsProcessing`), Bluetooth/output profiles, MediaSession, notification, queue state. |
| `VideoPlayerActivity.java` | ~1,606 | Dedicated video player: HW / VLC·HW / VLC·SW hybrid playback, PiP, double-tap `±10s`, touch lock, hold-to-2x, zoom/panoramic 360°, subtitles (`.srt`/`.ass`), DLNA Cast, background audio mode. |
| `LibraryDb.java` | ~984 | SQLite local database: songs, albums, artists, genres, playlists, play history, listening stats, streams, title translations cache (`title_translations`), lyrics search index. |
| `Prefs.java` | ~549 | SharedPreferences wrappers for playback settings, EQ presets, output profiles, per-song/genre EQ, crossfade, theme, feature toggles. |

## Feature Modules (Helpers)
- **Audio & EQ:**
  - `ParametricEqHelper.java` (`v4.0`) — RBJ biquad evaluation (`PK`, `LSC`, `HSC`) onto 10 bands (`31.25–16000 Hz`), AutoEq / Equalizer APO `.txt` parser, safe preamp compensation, 6 built-in presets.
  - `ReplayGainHelper.java` — Reads `REPLAYGAIN_*` / `R128_TRACK_GAIN` tags and runs offline RMS analysis.
  - `VlcAudioBridge.java` — LibVLC 3.6.5 audio backend (`AAudio` on API 28+) for WMA/APE/WV/AIFF and forced VLC mode.
  - `AudioTechInfo.java` — Technical metadata inspection (bitrate, sample rate, bit depth, channels, codec/MIME).
  - `AudioTrimmer.java` — Offline MP3/M4A/WAV ringtone trimmer with cosine fade-in/out (`0–5 s`).
- **Queues, Library & Smart Features:**
  - `MultiQueueManager.java` (`v4.0`) — Up to 8 independent named queues persisted with exact song index and millisecond position (`otbm_multi_queues_v1`).
  - `SmartPlaylistsHelper.java` — Dynamic rule-based playlists (most played, unplayed +30d, with lyrics, recent, no cover, by decade).
  - `SearchHelper.java` — Accent/punctuation-insensitive fuzzy search and inside-lyrics snippet search.
  - `MusicScanner.java`, `StorageBrowser.java`, `PlaylistIo.java` — MediaStore scanner, SD/USB browsing, M3U/M3U8/PLS import & export.
  - `DjRequest.java` — Persistent DJ / Karaoke request queue model.
  - `BackupManager.java` — Single rolling auto-backup JSON (`~10–200 KB`) + 1-tap restore.
- **Lyrics, Covers & Translation:**
  - `LyricsParser.java` — `.lrc` parser, Enhanced LRC word-by-word karaoke (`<mm:ss.cc>`), MP3 `SYLT`/`USLT` reading, offset baking.
  - `LyricsStore.java` — Per-song fine sync offset (`−100/−10/0/+10/+100 ms`), offline cache, origin priority (`Manual → Embedded → Auto LRCLIB`).
  - `LrclibClient.java` — Free LRCLIB API client choosing closest duration match.
  - `ArtworkLoader.java`, `CoverArtHelper.java`, `PaletteHelper.java` — 24 MB RAM + disk cover cache, fast `loadThumbnail`, online HD cover preview, dynamic full-player album-art gradient.
  - `TitleTranslator.java` — Strict English-only title detector (`isStrictlyEnglishTitle`), offline glossary + SQLite cache + MyMemory fallback.
- **Tagging, Duplicates & Utilities:**
  - `Mp3TagEditor.java`, `UniversalTagEditor.java` — ID3v2.3 MP3 tag/cover/lyrics writer, FLAC Vorbis Comment writer, batch editor (M4A updates MediaStore/DB).
  - `AudioFingerprintHelper.java` — 3-window normalized PCM duplicate audio detector.
  - `LibraryTools.java`, `ShareFileProvider.java`, `AppExecutors.java`, `AppLog.java`.
- **Video & Network:**
  - `VlcVideoHelper.java` — Hybrid LibVLC 3.6.5 video helper (auto fallback on MKV AC3/DTS/AVI/M2TS, audio/SPU track selector).
  - `SubtitleParser.java`, `SubtitleDownloader.java`, `VideoItem.java`.
  - `DlnaClient.java`, `FtpBrowser.java`, `RemoteServer.java`, `WifiSyncClient.java` — UPnP/DLNA, FTP, Wi-Fi PIN remote/transfer/sync server.
- **UI Widgets:**
  - `MusicWidgetProvider.java` (home screen widget with album art), `LiveBarsView.java`, `VerticalSlider.java`.

## Open Roadmap (`v4.1+`)
- Android Auto (`MediaBrowserService`)
- Real SMB2/3 browsing/playback via LibVLC
- Direct MP4/M4A atom tag editing
- Progressive modularization of `MainActivity.java`
- Keeping git history lean if `descargas/` APKs grow too large
