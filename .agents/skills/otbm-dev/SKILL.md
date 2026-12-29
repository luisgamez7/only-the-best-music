---
name: otbm-dev
description: Development rules, architecture map, and automated release validator for Only The Best Music (com.otbm.music), a pure Android SDK music and video player built without Gradle, Kotlin, or AndroidX. Use when implementing new features, fixing bugs, running unit tests, building signed ABI-split APKs, or publishing GitHub releases for luisgamez7/only-the-best-music.
---

# Only The Best Music — Agent Skill

Follow these rules whenever modifying, testing, building, or releasing **Only The Best Music** (`com.otbm.music`).

## Golden Rules (Non-Negotiable)
1. **Additive only:** Never remove, hide, or break existing features (`v1.0` through the latest release). Every version strictly adds or improves.
2. **$0 cost, no ads, no trackers:** Zero paid APIs, zero analytics, zero telemetry, zero unnecessary dependencies.
3. **Pure Android SDK stack:** Build exclusively with `build.sh` (`aapt2`, `javac`, `d8`, `zipalign`, `apksigner`). **Never** introduce Gradle, Kotlin, or AndroidX.
4. **Preserve signing identity:** Always sign with `otbm_keystore.jks` (SHA-256 `89133bd01b314b58086b6ae5396a2b79f530399ad473bfd4fbaf6f0e359fa23e`) so users update without uninstalling.
5. **Protect secrets & clean git:** Never commit `*.jks`, `*.keystore`, passwords, `build/`, or `libs_cache/`. Never print or hardcode `KEYSTORE_PASS` in tracked files.
6. **Never edit `MainActivity.java` in parallel:** `MainActivity.java` is ~14,100 lines; always make sequential single-chunk edits to it.
7. **Target user & device:** Luis (Venezuela, beginner-friendly Spanish, zero unnecessary jargon) on **Infinix Hot 20 (Android 12, API 31, `arm64-v8a`)**. Always recommend the lightweight `arm64-v8a` APK (~22 MB) first and also ship `armeabi-v7a` (~20 MB).
8. **Honest limitations:** Clearly state when a feature has platform limits (e.g., Android/TikTok Live mic injection, SMB2/3 native share mounting, M4A direct atom editing).

## Workflow
1. Read [references/architecture.md](references/architecture.md) only when locating modules or checking existing helpers before creating new classes.
2. Implement changes cleanly in dedicated helper classes under `src/com/otbm/music/` whenever possible to keep `MainActivity.java` from growing unnecessarily.
3. Bump `android:versionCode` (+1) and `android:versionName` in `AndroidManifest.xml`, update the top version badge and `showAboutChangelogDialog()` in `MainActivity.java`, and update `README.md`.
4. Build APKs:
   ```bash
   KEYSTORE_PASS="$OTBM_KS_PASS" bash build.sh
   ```
5. Run the automated validator **before** committing or publishing:
   ```bash
   bash .agents/skills/otbm-dev/scripts/validate_release.sh
   ```
   After pushing APKs to `descargas/` and creating the release, re-run with URL verification:
   ```bash
   bash .agents/skills/otbm-dev/scripts/validate_release.sh --check-urls <version>
   ```
   *(e.g., `--check-urls 4.0`)*
6. Follow [references/release-checklist.md](references/release-checklist.md) for staging, pushing, and `gh release create` (always using single-quoted `<<'EOF'` heredocs so backticks never execute in bash).
