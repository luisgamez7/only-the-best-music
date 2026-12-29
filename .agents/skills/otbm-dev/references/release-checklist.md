# Only The Best Music — Release Checklist

1. **Pre-build**
   - Increment `android:versionCode` (+1) and update `android:versionName` in `AndroidManifest.xml`.
   - Update top badge string and `showAboutChangelogDialog()` in `MainActivity.java` (remember: single-chunk sequential edit).
   - Update `README.md` with the new version notes and download links (`OnlyTheBestMusic-v<VER>-arm64.apk`, `OnlyTheBestMusic-v<VER>-armv7.apk`).

2. **Build**
   ```bash
   KEYSTORE_PASS="$OTBM_KS_PASS" bash build.sh
   ```
   Produces:
   - `OnlyTheBestMusic-arm64.apk` (~22 MB — recommended for Infinix Hot 20 & modern Android)
   - `OnlyTheBestMusic-armv7.apk` (~20 MB — 32-bit fallback)
   - `OnlyTheBestMusic.apk` (~41 MB — universal)

3. **Validate locally**
   ```bash
   bash .agents/skills/otbm-dev/scripts/validate_release.sh
   ```
   Must exit `0` with:
   - Clean hygiene (no `.jks`, `build/`, `libs_cache/`, or hardcoded passwords tracked)
   - Exact `versionCode`/`versionName` and ABI match on both APKs
   - Exact signing certificate SHA-256: `89133bd01b314b58086b6ae5396a2b79f530399ad473bfd4fbaf6f0e359fa23e`
   - All JVM unit tests passed (`ParametricEqHelper`, `TitleTranslator`, `LyricsParser`)

4. **Stage, commit & push**
   ```bash
   cp OnlyTheBestMusic-arm64.apk descargas/OnlyTheBestMusic-v<VER>-arm64.apk
   cp OnlyTheBestMusic-armv7.apk descargas/OnlyTheBestMusic-v<VER>-armv7.apk
   cp OnlyTheBestMusic.apk descargas/OnlyTheBestMusic.apk
   git status --short
   git add <tracked files>
   git commit -m "v<VER>: <short summary>"
   git push origin main
   ```

5. **Publish GitHub release**
   Always use a single-quoted `<<'EOF'` heredoc so bash does not expand backticks or `$` inside release notes:
   ```bash
   gh release create v<VER> \
     --title "v<VER> — <Title>" \
     --notes "$(cat <<'EOF'
   ...
   EOF
   )"
   ```
   *(Note: `uploads.github.com` is not used in this environment; APKs are served from `https://github.com/luisgamez7/only-the-best-music/raw/main/descargas/...`.)*

6. **Verify live URLs**
   ```bash
   bash .agents/skills/otbm-dev/scripts/validate_release.sh --check-urls <VER>
   ```
   Confirm both `arm64` and `armv7` URLs return `HTTP 200` and match local APK sizes.
