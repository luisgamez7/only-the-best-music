#!/usr/bin/env bash
set -euo pipefail

# Only The Best Music — Automated Release Validator
# Checks: git hygiene/secrets, manifest vs APK versions, ABIs, SHA-256 signing cert,
# JVM unit tests (ParametricEqHelper, TitleTranslator, LyricsParser), and optional HTTP 200 URL checks.

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../../../.." && pwd)"
cd "$REPO_ROOT"

EXPECTED_CERT="89133bd01b314b58086b6ae5396a2b79f530399ad473bfd4fbaf6f0e359fa23e"
BUILD_TOOLS="${ANDROID_BUILD_TOOLS:-/opt/android-sdk/build-tools/35.0.0}"
CHECK_VER=""

while [[ $# -gt 0 ]]; do
  case "$1" in
    --check-urls)
      CHECK_VER="${2:-}"
      if [[ -z "$CHECK_VER" ]]; then
        echo "ERROR: --check-urls requires a version (e.g., 4.0)" >&2
        exit 2
      fi
      shift 2
      ;;
    -h|--help)
      echo "Usage: bash validate_release.sh [--check-urls <version>]"
      exit 0
      ;;
    *)
      echo "ERROR: Unknown argument: $1" >&2
      exit 2
      ;;
  esac
done

PASS_COUNT=0
FAIL_COUNT=0

ok()   { PASS_COUNT=$((PASS_COUNT + 1)); echo "PASS: $*"; }
fail() { FAIL_COUNT=$((FAIL_COUNT + 1)); echo "FAIL: $*" >&2; }

echo "=== 1) Git hygiene & secret check ==="
FORBIDDEN_TRACKED="$(git ls-files | grep -E '(\.jks$|\.keystore$|^build/|^libs_cache/)' || true)"
if [[ -z "$FORBIDDEN_TRACKED" ]]; then
  ok "No keystore, build/, or libs_cache/ files tracked in git"
else
  fail "Forbidden files tracked in git: $FORBIDDEN_TRACKED"
fi

SECRET_LEAKS="$(git grep -nE 'KEYSTORE_PASS\s*=\s*["'\''A-Za-z0-9]{4,}' -- ':!.agents/' || true)"
if [[ -z "$SECRET_LEAKS" ]]; then
  ok "No hardcoded KEYSTORE_PASS found in tracked files"
else
  fail "Possible hardcoded KEYSTORE_PASS found: $SECRET_LEAKS"
fi

echo "=== 2) Manifest version check ==="
M_VCODE="$(sed -n 's/.*android:versionCode="\([^"]*\)".*/\1/p' AndroidManifest.xml | head -n1)"
M_VNAME="$(sed -n 's/.*android:versionName="\([^"]*\)".*/\1/p' AndroidManifest.xml | head -n1)"
if [[ -n "$M_VCODE" && -n "$M_VNAME" ]]; then
  ok "AndroidManifest.xml declares versionCode=$M_VCODE versionName=$M_VNAME"
else
  fail "Could not read versionCode/versionName from AndroidManifest.xml"
fi

echo "=== 3) APK badging, ABI & signature check ==="
check_apk() {
  local apk="$1"
  local expected_abi="$2"
  if [[ ! -f "$apk" ]]; then
    fail "Missing APK: $apk"
    return
  fi
  if [[ ! -x "$BUILD_TOOLS/aapt2" || ! -x "$BUILD_TOOLS/apksigner" ]]; then
    fail "Android build-tools not found at $BUILD_TOOLS"
    return
  fi
  local badging vcode vname abi cert
  badging="$("$BUILD_TOOLS/aapt2" dump badging "$apk")"
  vcode="$(echo "$badging" | sed -n "s/.*versionCode='\([^']*\)'.*/\1/p" | head -n1)"
  vname="$(echo "$badging" | sed -n "s/.*versionName='\([^']*\)'.*/\1/p" | head -n1)"
  abi="$(echo "$badging" | grep '^native-code:' | head -n1 || true)"

  if [[ "$vcode" == "$M_VCODE" && "$vname" == "$M_VNAME" ]]; then
    ok "$apk matches version ($vcode / $vname)"
  else
    fail "$apk version mismatch: got ($vcode / $vname), expected ($M_VCODE / $M_VNAME)"
  fi

  if [[ "$abi" == *"'$expected_abi'"* ]]; then
    ok "$apk contains ABI $expected_abi ($abi)"
  else
    fail "$apk missing ABI $expected_abi (got: $abi)"
  fi

  cert="$("$BUILD_TOOLS/apksigner" verify --print-certs "$apk" 2>/dev/null | sed -n 's/.*SHA-256 digest: \([0-9a-fA-F]*\).*/\1/p' | head -n1 || true)"
  if [[ "$cert" == "$EXPECTED_CERT" ]]; then
    ok "$apk signature SHA-256 matches expected key"
  else
    fail "$apk signature mismatch: got $cert"
  fi
}

check_apk "OnlyTheBestMusic-arm64.apk" "arm64-v8a"
check_apk "OnlyTheBestMusic-armv7.apk" "armeabi-v7a"
if [[ -f "OnlyTheBestMusic.apk" ]]; then
  check_apk "OnlyTheBestMusic.apk" "arm64-v8a"
fi

echo "=== 4) JVM unit tests (PEQ, TitleTranslator, LyricsParser) ==="
ANDROID_JAR="$(ls /opt/android-sdk/platforms/android-*/android.jar 2>/dev/null | sort -V | tail -n1 || true)"
if [[ -z "$ANDROID_JAR" ]]; then
  fail "android.jar not found under /opt/android-sdk/platforms/"
else
  TMP_DIR="$(mktemp -d /tmp/otbm_val_XXXXXX)"
  trap 'rm -rf "$TMP_DIR"' EXIT
  cat <<'EOF' > "$TMP_DIR/OtbmValidatorTest.java"
import com.otbm.music.AudioConverter;
import com.otbm.music.AudioSplitDetector;
import com.otbm.music.CrashGuard;
import com.otbm.music.DownloadManagerStore;
import com.otbm.music.LinkAnalyzer;
import com.otbm.music.LyricsNoteHelper;
import com.otbm.music.LyricsParser;
import com.otbm.music.LyricsVoiceHelper;
import com.otbm.music.MediaClipEngine;
import com.otbm.music.Mp3TagEditor;
import com.otbm.music.NameCleaner;
import com.otbm.music.ParametricEqHelper;
import com.otbm.music.SafeVaultManager;
import com.otbm.music.SearchHelper;
import com.otbm.music.Song;
import com.otbm.music.TitleTranslator;
import com.otbm.music.YouTubeLinkHelper;
import java.util.Arrays;
import java.util.List;

public class OtbmValidatorTest {
    static int pass = 0, fail = 0;
    static void check(String name, boolean cond, String detail) {
        if (cond) { pass++; System.out.println("PASS: [unit] " + name); }
        else { fail++; System.out.println("FAIL: [unit] " + name + " (" + detail + ")"); }
    }

    public static void main(String[] args) {
        // --- ParametricEqHelper ---
        String apo =
            "# AutoEq sample\n" +
            "Preamp: -4.2 dB\n" +
            "Filter 1: ON LSC Fc 105 Hz Gain 4,5 dB Q 0,71\n" +
            "Filter 2: ON PK Fc 1000 Hz Gain -3.0 dB Q 1.5\n" +
            "Filter 3: ON HSC Fc 10000 Hz Gain 2.5 dB Q 0.70\n" +
            "Filter 4: OFF PK Fc 500 Hz Gain 10.0 dB Q 2.0\n" +
            "Filter 5: ON LS Fc 60 Hz Gain 1.5 dB\n";
        ParametricEqHelper.Profile p = ParametricEqHelper.parseAutoEqText(apo, "HP");
        check("PEQ parseAutoEqText", p != null && p.bands.size() == 5 && Math.abs(p.preampDb + 4.2f) < 0.01f, "parse failed");
        check("PEQ comma decimal & OFF filter", p != null && Math.abs(p.bands.get(0).gainDb - 4.5f) < 0.01f && !p.bands.get(3).enabled, "band flags");
        short[] curve = ParametricEqHelper.to10BandCurveMb(p);
        check("PEQ 10-band curve shape", curve[0] > 300 && curve[5] < -200 && Math.abs(curve[4]) < 150 && curve[9] > 150, "curve mismatch");
        ParametricEqHelper.Profile pAuto = ParametricEqHelper.parseAutoEqText("Filter 1: ON PK Fc 1000 Hz Gain +6.0 dB Q 1.0\n", "Boost");
        check("PEQ auto safe preamp", pAuto != null && pAuto.preampDb <= -5.5f && pAuto.preampDb >= -6.5f, "preamp");
        List<ParametricEqHelper.Profile> presets = ParametricEqHelper.getBuiltInPresets();
        boolean allBounds = presets.size() == 6;
        for (ParametricEqHelper.Profile pr : presets) {
            for (short v : ParametricEqHelper.to10BandCurveMb(pr)) if (v < -1200 || v > 1200) allBounds = false;
        }
        check("PEQ 6 presets within -12..+12 dB", allBounds, "bounds");

        // --- TitleTranslator ---
        check("TitleTranslator EN positive (simple)", TitleTranslator.isStrictlyEnglishTitle("Blinding Lights", "The Weeknd"), "false negative");
        check("TitleTranslator EN positive (phrase)", TitleTranslator.isStrictlyEnglishTitle("Waiting For The End (Official Video)", "Linkin Park"), "false negative");
        check("TitleTranslator ES negative (accents)", !TitleTranslator.isStrictlyEnglishTitle("Canción del Amor", "Artista"), "false positive");
        check("TitleTranslator ES negative (words)", !TitleTranslator.isStrictlyEnglishTitle("Te quiero mucho para siempre", "Artista"), "false positive");
        check("TitleTranslator mixed Spanglish negative", !TitleTranslator.isStrictlyEnglishTitle("Baby te quiero esta noche", "Artista"), "false positive");
        check("TitleTranslator numeric negative", !TitleTranslator.isStrictlyEnglishTitle("12345 - 2026", "DJ"), "false positive");

        // --- LyricsParser ---
        String lrc = "[00:05.00]<00:05.00>Hello <00:05.50>world\n[00:10.25]Second line\n";
        LyricsParser.Result lr = LyricsParser.parseLrcText(lrc, "test");
        check("LyricsParser synced + word timings", lr != null && lr.synced && lr.hasWordTimings && lr.lines.size() == 2, "lrc parse");
        check("LyricsParser active line index", LyricsParser.findActiveLineIndex(lr.lines, 11000L) == 1 && LyricsParser.findActiveLineIndex(lr.lines, 6000L) == 0, "active index");
        String baked = LyricsParser.toLrcText(lr, 1000L);
        check("LyricsParser offset bake (+1000ms advances earlier)", baked.contains("[00:04.00]") && baked.contains("<00:04.50>") && baked.contains("[00:09.25]"), "bake=" + baked);

        // --- SafeVaultManager (v4.1) ---
        String salt1 = SafeVaultManager.generateSaltHex();
        String salt2 = SafeVaultManager.generateSaltHex();
        String hash1 = SafeVaultManager.hashPin("4829", salt1);
        check("SafeVault random salts differ", !salt1.equals(salt2) && salt1.length() == 32, "salt=" + salt1);
        check("SafeVault PIN hash matches correct PIN", SafeVaultManager.verifyPinHash("4829", salt1, hash1), "verify failed");
        check("SafeVault PIN hash rejects wrong PIN", !SafeVaultManager.verifyPinHash("0000", salt1, hash1), "false accept");
        check("SafeVault PIN hash depends on salt", !hash1.equals(SafeVaultManager.hashPin("4829", salt2)), "salt ignored");

        // --- AudioConverter (v4.1) ---
        String cleanName = AudioConverter.sanitizeBaseName("Song: Best / Hit * 2026?");
        check("AudioConverter sanitizes illegal chars", !cleanName.contains(":") && !cleanName.contains("/") && !cleanName.contains("*") && !cleanName.contains("?"), "got=" + cleanName);
        check("AudioConverter handles blank name", "audio".equals(AudioConverter.sanitizeBaseName("   ")), "blank");

        // --- YouTubeLinkHelper (v4.3) ---
        check("YT extract watch?v=", "dQw4w9WgXcQ".equals(YouTubeLinkHelper.extractVideoId("https://www.youtube.com/watch?v=dQw4w9WgXcQ&list=RD1")), "watch");
        check("YT extract music.youtube.com", "dQw4w9WgXcQ".equals(YouTubeLinkHelper.extractVideoId("https://music.youtube.com/watch?v=dQw4w9WgXcQ&feature=share")), "ytm");
        check("YT extract youtu.be", "dQw4w9WgXcQ".equals(YouTubeLinkHelper.extractVideoId("https://youtu.be/dQw4w9WgXcQ?si=abc")), "short");
        check("YT extract bare ID", "dQw4w9WgXcQ".equals(YouTubeLinkHelper.extractVideoId("dQw4w9WgXcQ")), "bare");
        check("YT reject invalid URL", YouTubeLinkHelper.extractVideoId("https://example.com/song") == null, "invalid accepted");
        String q = YouTubeLinkHelper.buildCleanQuery("01 - My Song (Official Video) [MP3]", "fallback", "Artist Name");
        check("YT clean query strips prefix & junk", q.equals("My Song Artist Name"), "got=" + q);
        String sampleHtml =
            "\"videoRenderer\":{\"videoId\":\"aaaaaaaaaaa\",\"title\":{\"runs\":[{\"text\":\"Live Extended\"}]},\"ownerText\":{\"runs\":[{\"text\":\"Fan\"}]},\"lengthText\":{\"simpleText\":\"6:10\"}}," +
            "\"videoRenderer\":{\"videoId\":\"bbbbbbbbbbb\",\"title\":{\"runs\":[{\"text\":\"Official Audio\"}]},\"ownerText\":{\"runs\":[{\"text\":\"Band\"}]},\"lengthText\":{\"simpleText\":\"3:22\"}}";
        List<YouTubeLinkHelper.Candidate> cands = YouTubeLinkHelper.parseSearchCandidatesFromHtml(sampleHtml, 200_000L);
        check("YT html parser picks closest duration first", cands.size() == 2 && "bbbbbbbbbbb".equals(cands.get(0).videoId), "count=" + cands.size());

        // --- SearchHelper (v4.5) ---
        check("SearchHelper fast normalize accents/symbols", "cancion nino 2026".equals(SearchHelper.normalize("  ¡Canción!! Niño - 2026  ")), "norm");
        String snip = SearchHelper.findLyricSnippetPreNorm("Primera linea\nTu sonrisa me recuerda al mar\n", "sonrisa recuerda", new String[]{"sonrisa", "recuerda"});
        check("SearchHelper lyric snippet pre-norm", snip != null && snip.contains("Tu sonrisa"), "snip=" + snip);

        // --- LyricsNoteHelper (v4.6) ---
        String noteBody = "[00:02.00] Primer verso\n\n[00:06.50] Segundo verso\n";
        check("LyricsNote countNonEmptyLines", LyricsNoteHelper.countNonEmptyLines(noteBody) == 2, "count");
        check("LyricsNote hasLrcTimestamps true", LyricsNoteHelper.hasLrcTimestamps(noteBody), "lrc true");
        check("LyricsNote hasLrcTimestamps false", !LyricsNoteHelper.hasLrcTimestamps("Solo texto plano"), "lrc false");
        List<String> cl = LyricsNoteHelper.extractCleanLinesForSync(noteBody);
        check("LyricsNote strips timestamps for re-sync", cl.size() == 2 && "Primer verso".equals(cl.get(0)), "clean");
        check("LyricsNote preview line", "Primer verso".equals(LyricsNoteHelper.extractPreviewLine(noteBody)), "preview");
        String duetNote = "[00:02.00]{H}Hola amor\n[00:05.00]{M}Hola vida\n[00:08.00]{D}Juntos hoy";
        check("LyricsNote stripTimestampsOnly hides times & tags", "Hola amor\nHola vida\nJuntos hoy".equals(LyricsNoteHelper.stripTimestampsOnly(duetNote)), "strip");
        check("LyricsNote preview strips voice tag", "Hola amor".equals(LyricsNoteHelper.extractPreviewLine(duetNote)), "duet preview");

        // --- LyricsVoiceHelper (v4.7) ---
        check("Voice parse {H}/{M}/{D}", LyricsVoiceHelper.parseVoice("{H}Hola") == LyricsVoiceHelper.VOICE_MALE
                && LyricsVoiceHelper.parseVoice("{M}Hola") == LyricsVoiceHelper.VOICE_FEMALE
                && LyricsVoiceHelper.parseVoice("{D}Hola") == LyricsVoiceHelper.VOICE_BOTH, "parse braces");
        check("Voice parse legacy v1:/v2:/v3:", LyricsVoiceHelper.parseVoice("v1: Hey") == LyricsVoiceHelper.VOICE_MALE
                && LyricsVoiceHelper.parseVoice("v2: Hey") == LyricsVoiceHelper.VOICE_FEMALE
                && LyricsVoiceHelper.parseVoice("v3: Hey") == LyricsVoiceHelper.VOICE_BOTH, "parse v:");
        check("Voice parse plain is NONE", LyricsVoiceHelper.parseVoice("Solo verso") == LyricsVoiceHelper.VOICE_NONE, "plain");
        check("Voice stripVoiceTag", "Te amo".equals(LyricsVoiceHelper.stripVoiceTag("{M} Te amo"))
                && "Te amo".equals(LyricsVoiceHelper.stripVoiceTag("v1: Te amo")), "strip tag");
        check("Voice applyVoiceTag roundtrip", "{H}Te amo".equals(LyricsVoiceHelper.applyVoiceTag("{M}Te amo", LyricsVoiceHelper.VOICE_MALE))
                && "Te amo".equals(LyricsVoiceHelper.applyVoiceTag("{D}Te amo", LyricsVoiceHelper.VOICE_NONE)), "apply");
        String exportedClean = LyricsVoiceHelper.stripAllVoiceTagsForExport("[00:01.00]{H}Hola\n[00:04.00]{M}Que tal\n[00:07.00]{D}Bien");
        check("Voice stripAllVoiceTagsForExport", "[00:01.00]Hola\n[00:04.00]Que tal\n[00:07.00]Bien".equals(exportedClean), "export=" + exportedClean);

        // --- CrashGuard (v4.8) ---
        IllegalStateException sampleEx = new IllegalStateException("Servicio ocupado\nal iniciar");
        String sum = CrashGuard.firstLineSummary(sampleEx);
        check("CrashGuard firstLineSummary single-line", sum.startsWith("IllegalStateException: Servicio ocupado al iniciar") && !sum.contains("\n"), "sum=" + sum);
        String rep = CrashGuard.formatCrashReport("main", sampleEx, "4.8", "Infinix Hot 20 (Android 12)");
        check("CrashGuard formatCrashReport fields", rep.contains("v4.8") && rep.contains("Infinix Hot 20") && rep.contains("Hilo: main") && rep.contains("IllegalStateException"), "report");

        // --- NameCleaner (v5.0) ---
        NameCleaner.CleanResult r1 = NameCleaner.clean(
                "01 - bryan.adams - HEAVEN (Official Video) [320kbps].mp3", "", "",
                "01 - bryan.adams - HEAVEN (Official Video) [320kbps].mp3", null);
        check("NameCleaner exact Bryan Adams - Heaven",
                "Bryan Adams - Heaven".equals(r1.displayName) && "Bryan Adams".equals(r1.artist) && "Heaven".equals(r1.title),
                "got=" + r1.displayName);

        NameCleaner.CleanResult r1b = NameCleaner.clean(
                "01 - bryan.adams_HEAVEN (Official Video) [320kbps].mp3", "", "",
                "01 - bryan.adams_HEAVEN (Official Video) [320kbps].mp3", null);
        check("NameCleaner strips leading track without inventing artist",
                "".equals(r1b.artist) && "Bryan Adams Heaven".equals(r1b.displayName),
                "got=" + r1b.artist + " / " + r1b.displayName);

        NameCleaner.CleanResult r2 = NameCleaner.clean(
                "BRYAN ADAMS - PLEASE FOR GIVE ME (techo remix) [Audio Oficial] y2mate.com.mp3",
                "", "", "BRYAN ADAMS - PLEASE FOR GIVE ME (techo remix) [Audio Oficial] y2mate.com.mp3", null);
        check("NameCleaner exact remix preserved in Title Case",
                "Bryan Adams - Please For Give Me (Techo Remix)".equals(r2.displayName),
                "got=" + r2.displayName);

        NameCleaner.CleanResult r3 = NameCleaner.clean(
                "cancion_sin_artista_descargar_HD.mp3", "<unknown>", "",
                "cancion_sin_artista_descargar_HD.mp3", null);
        check("NameCleaner never invents unknown artist",
                "".equals(r3.artist) && "Cancion Sin Artista".equals(r3.displayName),
                "got=" + r3.artist + " / " + r3.displayName);

        NameCleaner.CleanResult r4 = NameCleaner.clean(
                "archivo_mal_nombrado.mp3", "bryan adams", "please for give me (techo remix)",
                "archivo_mal_nombrado.mp3", null);
        check("NameCleaner ID3 priority over filename",
                "Bryan Adams - Please For Give Me (Techo Remix)".equals(r4.displayName),
                "got=" + r4.displayName);

        NameCleaner.CleanResult r5 = NameCleaner.clean(
                "shakira - antologia DJ_PROMO_VIP (en vivo) [www.sitio.com].mp3", "", "",
                "shakira - antologia DJ_PROMO_VIP (en vivo) [www.sitio.com].mp3",
                Arrays.asList("DJ_PROMO_VIP"));
        check("NameCleaner custom rule & live variant",
                "Shakira - Antologia (En Vivo)".equals(r5.displayName),
                "got=" + r5.displayName);

        List<NameCleaner.DuplicateEntry> dList = NameCleaner.findPostCleanDuplicates(
                Arrays.asList("Bryan Adams - Heaven", "Queen - Radio Ga Ga", "bryan adams - heaven"),
                Arrays.asList(10L, 20L, 30L));
        check("NameCleaner detects post-clean duplicates without deleting",
                dList.size() == 1 && dList.get(0).songIds.size() == 2,
                "dups=" + dList.size());

        check("NameCleaner artist-then-title comparator",
                NameCleaner.compareByArtistThenTitle("Bryan Adams - Heaven", "Bryan Adams", "Bryan Adams - Summer", "Bryan Adams") < 0
                && NameCleaner.compareByArtistThenTitle("Adele - Hello", "Adele", "Bryan Adams - Heaven", "Bryan Adams") < 0,
                "sort order");

        String k1 = NameCleaner.buildStableSongKey("Bryan Adams - Heaven", 243123L);
        String k2 = NameCleaner.buildStableSongKey("bryan adams - heaven", 243900L);
        check("NameCleaner stable key survives ID change", k1.equals(k2), k1 + " vs " + k2);

        // --- Mp3TagEditor ID3v2.3 binary roundtrip (v5.0 Layer 2) ---
        try {
            byte[] fakeAudio = new byte[]{0x11, 0x22, 0x33, 0x44, 0x55, 0x66, 0x77, (byte) 0x88};
            byte[] written = Mp3TagEditor.writeArtistTitleBytes(fakeAudio, "Bryan Adams", "Please For Give Me (Techo Remix)");
            Mp3TagEditor.Id3Pair readBack = Mp3TagEditor.readId3ArtistTitle(written);
            boolean audioPreserved = true;
            for (int i = 0; i < fakeAudio.length; i++) {
                if (written[written.length - fakeAudio.length + i] != fakeAudio[i]) audioPreserved = false;
            }
            check("MP3 ID3v2.3 write/read roundtrip & intact audio",
                    readBack != null && "Bryan Adams".equals(readBack.artist)
                            && "Please For Give Me (Techo Remix)".equals(readBack.title) && audioPreserved,
                    "readBack=" + (readBack == null ? "null" : readBack.artist + " - " + readBack.title));
        } catch (Throwable t) {
            check("MP3 ID3v2.3 write/read roundtrip & intact audio", false, t.getMessage());
        }

        // --- v5.1 Regression: Streaming ID3v2 reader skips huge >3MB APIC cover frame ---
        try {
            byte[] hugeApic = new byte[3 * 1024 * 1024]; // 3 MB dummy cover
            hugeApic[0] = 0x00;
            hugeApic[1] = 'i';
            java.io.ByteArrayOutputStream tag = new java.io.ByteArrayOutputStream();
            java.io.ByteArrayOutputStream body = new java.io.ByteArrayOutputStream();
            // APIC frame first
            body.write(new byte[]{'A','P','I','C'});
            int al = hugeApic.length;
            body.write((al >> 24) & 0xFF); body.write((al >> 16) & 0xFF); body.write((al >> 8) & 0xFF); body.write(al & 0xFF);
            body.write(0); body.write(0);
            body.write(hugeApic);
            // TPE1 frame
            byte[] aBytes = "\u0003Queen".getBytes(java.nio.charset.StandardCharsets.UTF_8);
            body.write(new byte[]{'T','P','E','1',0,0,0,(byte)aBytes.length,0,0});
            body.write(aBytes);
            // TIT2 frame
            byte[] tBytes = "\u0003Radio Ga Ga".getBytes(java.nio.charset.StandardCharsets.UTF_8);
            body.write(new byte[]{'T','I','T','2',0,0,0,(byte)tBytes.length,0,0});
            body.write(tBytes);
            byte[] b = body.toByteArray();
            tag.write(new byte[]{'I','D','3',3,0,0,
                    (byte)((b.length >> 21) & 0x7F), (byte)((b.length >> 14) & 0x7F),
                    (byte)((b.length >> 7) & 0x7F), (byte)(b.length & 0x7F)});
            tag.write(b);
            java.io.File tmpMp3 = java.io.File.createTempFile("otbm_stream_test_", ".mp3");
            try (java.io.FileOutputStream fos = new java.io.FileOutputStream(tmpMp3)) {
                fos.write(tag.toByteArray());
                fos.write(new byte[]{1,2,3,4});
            }
            Mp3TagEditor.Id3Pair streamed = Mp3TagEditor.readId3ArtistTitle(tmpMp3);
            tmpMp3.delete();
            check("MP3 streaming reader skips 3MB APIC & reads TPE1/TIT2",
                    streamed != null && "Queen".equals(streamed.artist) && "Radio Ga Ga".equals(streamed.title),
                    "streamed=" + (streamed == null ? "null" : streamed.artist + " - " + streamed.title));
        } catch (Throwable t) {
            check("MP3 streaming reader skips 3MB APIC & reads TPE1/TIT2", false, t.getMessage());
        }

        // --- v5.1 Regression: NameCleaner never duplicates artist == title ---
        NameCleaner.CleanResult rSame = NameCleaner.clean("01.mp3", "01", "01", "01.mp3", null);
        check("NameCleaner avoids 01 - 01 duplicate",
                !"01 - 01".equals(rSame.displayName) && "01".equals(rSame.displayName),
                "got=" + rSame.displayName);
        NameCleaner.CleanResult rLongTrack = NameCleaner.clean("01. . . . . . . . . . . . . . !", "", "", "01. . . . . . . . . . . . . . !", null);
        check("NameCleaner handles repeated separators cleanly", rLongTrack.displayName != null && !rLongTrack.displayName.isEmpty(), "empty");

        // --- LinkAnalyzer (v5.2) ---
        check("LinkAnalyzer extractFirstUrl from shared text",
                "https://example.com/song.mp4".equals(LinkAnalyzer.extractFirstUrl("Mira este video https://example.com/song.mp4.")),
                "extractUrl");
        check("LinkAnalyzer direct media URL detection",
                LinkAnalyzer.looksLikeDirectMediaUrl("https://cdn.example.com/a.mp4?token=123")
                        && !LinkAnalyzer.looksLikeDirectMediaUrl("https://example.com/page.html"),
                "directMedia");
        String samplePage = "<html><head>"
                + "<meta property=\"og:title\" content=\"bryan_adams - heaven (Official Video)\"/>"
                + "<meta property=\"og:image\" content=\"https://example.com/thumb.jpg\"/>"
                + "<meta property=\"og:video:duration\" content=\"243\"/>"
                + "<meta property=\"og:video\" content=\"https://example.com/video.mp4\"/>"
                + "</head><body><video src=\"https://example.com/video.mp4\"></video></body></html>";
        LinkAnalyzer.AnalysisResult ar = LinkAnalyzer.analyzeHtmlContent("https://example.com/watch", samplePage);
        check("LinkAnalyzer parses HTML5 OG metadata & Title Case",
                ar.ok && "Bryan Adams - Heaven".equals(ar.cleanTitle) && ar.durationMs == 243000L
                        && !ar.options.isEmpty() && "https://example.com/video.mp4".equals(ar.options.get(0).url),
                "ar=" + ar.cleanTitle + " err=" + ar.errorFriendly);
        LinkAnalyzer.AnalysisResult ytBlocked = LinkAnalyzer.analyzeHtmlContent("https://www.youtube.com/watch?v=dQw4w9WgXcQ", "<html></html>");
        check("LinkAnalyzer explains YouTube cipher restriction cleanly in Spanish",
                !ytBlocked.ok && ytBlocked.errorFriendly.toLowerCase().contains("youtube"),
                "ytErr=" + ytBlocked.errorFriendly);
        LinkAnalyzer.AnalysisResult captchaBlocked = LinkAnalyzer.analyzeHtmlContent("https://example.com/p", "<html>verify you are human cf-turnstile</html>");
        check("LinkAnalyzer detects CAPTCHA wall cleanly",
                !captchaBlocked.ok && captchaBlocked.errorFriendly.toLowerCase().contains("captcha"),
                "captchaErr=" + captchaBlocked.errorFriendly);

        // --- MediaClipEngine helpers (v5.2) ---
        check("MediaClipEngine parseTimeToMs mm:ss & hh:mm:ss",
                MediaClipEngine.parseTimeToMs("1:30") == 90000L
                        && MediaClipEngine.parseTimeToMs("01:02:03") == 3723000L
                        && MediaClipEngine.parseTimeToMs("bad") == -1L,
                "parseTime");
        check("MediaClipEngine formatMs",
                "1:30".equals(MediaClipEngine.formatMs(90000L)) && "1:02:03".equals(MediaClipEngine.formatMs(3723000L)),
                "formatMs");
        long estM4a = MediaClipEngine.estimateOutputBytes(0, 120000L, 0, 60000L, false, "m4a", 192);
        long estWav = MediaClipEngine.estimateOutputBytes(0, 120000L, 0, 60000L, false, "wav", 0);
        check("MediaClipEngine output size estimate (WAV > M4A)", estWav > estM4a && estM4a > 100000L, "est");

        // --- AudioSplitDetector (v5.2) ---
        // Simulate 2 tracks separated by 2s of silence (window = 500ms)
        short[] rms = new short[120]; // 60s total
        for (int i = 0; i < 120; i++) rms[i] = 3500;
        for (int i = 56; i <= 60; i++) rms[i] = 50; // 2.5s silence around 29s
        List<AudioSplitDetector.Segment> splitSegs = AudioSplitDetector.findSilencesInPcm16(rms, 500L, 60000L, 400.0, 1500L, 10000L, "concierto vivo");
        check("AudioSplitDetector finds silence gap and splits into 2 Title Case tracks",
                splitSegs.size() == 2 && splitSegs.get(0).title.equals("Concierto Vivo (Parte 1)")
                        && splitSegs.get(1).title.equals("Concierto Vivo (Parte 2)"),
                "segs=" + splitSegs.size());

        // --- ID3v2.3 CHAP chapter parsing (v5.2) ---
        try {
            java.io.ByteArrayOutputStream chapBody = new java.io.ByteArrayOutputStream();
            chapBody.write("ch1\0".getBytes(java.nio.charset.StandardCharsets.ISO_8859_1));
            // start=0ms, end=120000ms, offsets=0xFFFFFFFF
            chapBody.write(new byte[]{0,0,0,0, 0,0x01,(byte)0xD4,(byte)0xC0, -1,-1,-1,-1, -1,-1,-1,-1});
            byte[] tsub = "\u0003intro en vivo".getBytes(java.nio.charset.StandardCharsets.UTF_8);
            chapBody.write(new byte[]{'T','I','T','2',0,0,0,(byte)tsub.length,0,0});
            chapBody.write(tsub);
            byte[] cb = chapBody.toByteArray();
            java.io.ByteArrayOutputStream tag = new java.io.ByteArrayOutputStream();
            tag.write(new byte[]{'C','H','A','P',0,0,0,(byte)cb.length,0,0});
            tag.write(cb);
            byte[] tb = tag.toByteArray();
            List<AudioSplitDetector.Segment> chs = AudioSplitDetector.parseId3ChapFrames(tb, tb.length, 3);
            check("AudioSplitDetector reads ID3v2.3 CHAP chapter title in Title Case",
                    chs.size() == 1 && "Intro En Vivo".equals(chs.get(0).title) && chs.get(0).endMs == 120000L,
                    "chs=" + chs.size());
        } catch (Throwable t) {
            check("AudioSplitDetector reads ID3v2.3 CHAP chapter title in Title Case", false, t.getMessage());
        }

        // --- DownloadManagerStore serialization (v5.2) ---
        DownloadManagerStore.DownloadTask dt = new DownloadManagerStore.DownloadTask(
                "t1", "https://example.com/a.mp4", "Bryan Adams - Heaven", "mp4", "m4a",
                "video/mp4", true, 192, true, 10000L, 40000L, 102400L);
        dt.downloadedBytes = 51200L;
        dt.status = DownloadManagerStore.STATUS_PAUSED;
        check("DownloadManagerStore progress percent", dt.progressPercent() == 50, "pct=" + dt.progressPercent());

        // --- v5.3 Specific text & smart attached-dash removal ---
        NameCleaner.CleanResult tMid = NameCleaner.removeSpecificText(
                "Bryan Adams - Topic - Heaven", "Bryan Adams - Topic", "Heaven", "", "topic", true, true);
        check("v5.3 removes Topic between dashes cleanly",
                tMid.changed && "Bryan Adams - Heaven".equals(tMid.displayName) && "Bryan Adams".equals(tMid.artist),
                "got=" + tMid.displayName + " / artist=" + tMid.artist);
        NameCleaner.CleanResult tEnd = NameCleaner.removeSpecificText(
                "Bryan Adams - Heaven - Topic", "Bryan Adams", "Heaven - Topic", "", "Topic", true, true);
        check("v5.3 removes trailing - Topic cleanly",
                tEnd.changed && "Bryan Adams - Heaven".equals(tEnd.displayName),
                "got=" + tEnd.displayName);
        NameCleaner.CleanResult tStart = NameCleaner.removeSpecificText(
                "Topic - Heaven", "", "Topic - Heaven", "", "topic", true, true);
        check("v5.3 removes leading Topic - cleanly",
                tStart.changed && "Heaven".equals(tStart.displayName),
                "got=" + tStart.displayName);
        NameCleaner.CleanResult tParen = NameCleaner.removeSpecificText(
                "Bryan Adams - Heaven (Topic)", "Bryan Adams", "Heaven", "", "Topic", true, true);
        check("v5.3 removes (Topic) empty parens cleanly",
                tParen.changed && "Bryan Adams - Heaven".equals(tParen.displayName),
                "got=" + tParen.displayName);
        NameCleaner.CleanResult tBeforeParen = NameCleaner.removeSpecificText(
                "Bryan Adams - Please For Give Me - Topic (Techo Remix)", "Bryan Adams", "Please For Give Me", "", "Topic", true, true);
        check("v5.3 removes - Topic before (Techo Remix) cleanly",
                tBeforeParen.changed && "Bryan Adams - Please For Give Me (Techo Remix)".equals(tBeforeParen.displayName),
                "got=" + tBeforeParen.displayName);
        NameCleaner.CleanResult tSafe = NameCleaner.removeSpecificText(
                "Luis - Hot Tropical Night", "Luis", "Hot Tropical Night", "", "Topic", true, true);
        NameCleaner.CleanResult tSafe2 = NameCleaner.removeSpecificText(
                "Luis - Topical Storm", "Luis", "Topical Storm", "", "Topic", true, true);
        check("v5.3 whole-word protects Topical/Tropical",
                !tSafe.changed && !tSafe2.changed,
                "got=" + tSafe.displayName + " / " + tSafe2.displayName);
        NameCleaner.CleanResult tRuleDash = NameCleaner.clean(
                "bryan_adams_-_topic_-_heaven.mp3", "", "", "bryan_adams_-_topic_-_heaven.mp3",
                Arrays.asList("Topic"));
        check("v5.3 custom rule Topic works inside full NameCleaner.clean",
                "Bryan Adams - Heaven".equals(tRuleDash.displayName),
                "got=" + tRuleDash.displayName);

        if (fail > 0) {
            System.out.println("UNIT SUMMARY: " + pass + " passed, " + fail + " failed");
            System.exit(1);
        }
        System.out.println("UNIT SUMMARY: " + pass + " passed, 0 failed");
    }
}
EOF
  if javac -sourcepath src -cp "$ANDROID_JAR" -d "$TMP_DIR" \
      src/com/otbm/music/AppLog.java \
      src/com/otbm/music/AudioConverter.java \
      src/com/otbm/music/AudioSplitDetector.java \
      src/com/otbm/music/CrashGuard.java \
      src/com/otbm/music/DownloadManagerStore.java \
      src/com/otbm/music/LinkAnalyzer.java \
      src/com/otbm/music/LyricsNoteHelper.java \
      src/com/otbm/music/LyricsVoiceHelper.java \
      src/com/otbm/music/MediaClipEngine.java \
      src/com/otbm/music/Mp3TagEditor.java \
      src/com/otbm/music/NameCleaner.java \
      src/com/otbm/music/ParametricEqHelper.java \
      src/com/otbm/music/SafeVaultManager.java \
      src/com/otbm/music/SearchHelper.java \
      src/com/otbm/music/Song.java \
      src/com/otbm/music/TitleTranslator.java \
      src/com/otbm/music/LyricsParser.java \
      src/com/otbm/music/YouTubeLinkHelper.java \
      "$TMP_DIR/OtbmValidatorTest.java" >/dev/null 2>"$TMP_DIR/javac.err"; then
    if java -cp "$TMP_DIR:$ANDROID_JAR" OtbmValidatorTest; then
      ok "All JVM unit tests passed"
    else
      fail "JVM unit tests failed"
    fi
  else
    fail "Failed to compile JVM unit tests: $(cat "$TMP_DIR/javac.err")"
  fi
fi

if [[ -n "$CHECK_VER" ]]; then
  echo "=== 5) Live GitHub URL check (v$CHECK_VER) ==="
  for pair in "arm64:OnlyTheBestMusic-arm64.apk" "armv7:OnlyTheBestMusic-armv7.apk"; do
    arch="${pair%%:*}"
    local_apk="${pair##*:}"
    url="https://github.com/luisgamez7/only-the-best-music/raw/main/descargas/OnlyTheBestMusic-v${CHECK_VER}-${arch}.apk"
    headers="$(curl -sI -L "$url" || true)"
    status="$(echo "$headers" | grep -iE '^HTTP/' | tail -n1 | awk '{print $2}' || true)"
    remote_len="$(echo "$headers" | grep -iE '^content-length:' | tail -n1 | tr -d '\r' | awk '{print $2}' || true)"
    local_len="$(stat -c%s "$local_apk" 2>/dev/null || echo "")"
    if [[ "$status" == "200" && -n "$remote_len" && "$remote_len" == "$local_len" ]]; then
      ok "URL v${CHECK_VER}-${arch} returned HTTP 200 and matches local size ($remote_len bytes)"
    elif [[ "$status" == "200" ]]; then
      fail "URL v${CHECK_VER}-${arch} returned HTTP 200 but size mismatch (remote=${remote_len:-?}, local=${local_len:-?})"
    else
      fail "URL v${CHECK_VER}-${arch} did not return HTTP 200 (status=${status:-error})"
    fi
  done
fi

echo "=== SUMMARY ==="
echo "Checks passed: $PASS_COUNT, failed: $FAIL_COUNT"
[[ "$FAIL_COUNT" -eq 0 ]]
