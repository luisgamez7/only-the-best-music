#!/usr/bin/env bash
set -euo pipefail

PROJECT_DIR="/home/antigravity/only_the_best_music"
SDK="/opt/android-sdk"
BT="$SDK/build-tools/35.0.0"
PLATFORM="$SDK/platforms/android-35/android.jar"
BUILD="$PROJECT_DIR/build"
KEYSTORE="$PROJECT_DIR/otbm_keystore.jks"
OUT_APK="$PROJECT_DIR/OnlyTheBestMusic.apk"

rm -rf "$BUILD"
mkdir -p "$BUILD/res_compiled" "$BUILD/gen" "$BUILD/obj" "$BUILD/dex" "$BUILD/apk"

echo "1) Compilando recursos..."
"$BT/aapt2" compile --dir "$PROJECT_DIR/res" -o "$BUILD/res_compiled/res.zip"

echo "2) Enlazando recursos y AndroidManifest.xml..."
"$BT/aapt2" link \
  -I "$PLATFORM" \
  --manifest "$PROJECT_DIR/AndroidManifest.xml" \
  -o "$BUILD/apk/unsigned.apk" \
  --java "$BUILD/gen" \
  --auto-add-overlay \
  "$BUILD/res_compiled/res.zip"

echo "3) Compilando código Java..."
javac \
  -encoding UTF-8 \
  --release 8 \
  -classpath "$PLATFORM" \
  -d "$BUILD/obj" \
  "$BUILD/gen/com/otbm/music/R.java" \
  "$PROJECT_DIR/src/com/otbm/music/"*.java

echo "4) Convirtiendo a formato Android (DEX)..."
"$BT/d8" \
  --lib "$PLATFORM" \
  --min-api 26 \
  --output "$BUILD/dex" \
  $(find "$BUILD/obj" -name '*.class')

echo "5) Empaquetando APK..."
cp "$BUILD/apk/unsigned.apk" "$BUILD/apk/with_dex.apk"
(cd "$BUILD/dex" && zip -q "$BUILD/apk/with_dex.apk" classes.dex)

echo "6) Optimizando alineación (zipalign)..."
"$BT/zipalign" -f -p 4 "$BUILD/apk/with_dex.apk" "$BUILD/apk/aligned.apk"

echo "7) Firmando la app (100% propia)..."
KS_PASS="${KEYSTORE_PASS:-}"
if [ -z "$KS_PASS" ]; then
  echo "Define KEYSTORE_PASS antes de firmar el APK."
  exit 1
fi
if [ ! -f "$KEYSTORE" ]; then
  keytool -genkeypair \
    -v -keystore "$KEYSTORE" \
    -storepass "$KS_PASS" \
    -keypass "$KS_PASS" \
    -alias otbm \
    -keyalg RSA \
    -keysize 2048 \
    -validity 10000 \
    -dname "CN=Only The Best Music, OU=Personal, O=Local, L=Venezuela, ST=VE, C=VE" >/dev/null 2>&1
fi

"$BT/apksigner" sign \
  --ks "$KEYSTORE" \
  --ks-pass "pass:$KS_PASS" \
  --key-pass "pass:$KS_PASS" \
  --out "$OUT_APK" \
  "$BUILD/apk/aligned.apk"

echo "8) Verificando firma..."
"$BT/apksigner" verify --verbose "$OUT_APK" | head -n 10
ls -lh "$OUT_APK"
