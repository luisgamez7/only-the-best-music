#!/usr/bin/env bash
set -euo pipefail

PROJECT_DIR="/home/antigravity/only_the_best_music"
SDK="/opt/android-sdk"
BT="$SDK/build-tools/35.0.0"
PLATFORM="$SDK/platforms/android-35/android.jar"
BUILD="$PROJECT_DIR/build"
KEYSTORE="$PROJECT_DIR/otbm_keystore.jks"
OUT_APK="$PROJECT_DIR/OnlyTheBestMusic.apk"
LIBS_CACHE="$PROJECT_DIR/libs_cache"
VLC_VER="3.6.5"
VLC_AAR="$LIBS_CACHE/libvlc-all-$VLC_VER.aar"
VLC_URL="https://repo1.maven.org/maven2/org/videolan/android/libvlc-all/$VLC_VER/libvlc-all-$VLC_VER.aar"

mkdir -p "$LIBS_CACHE"
if [ ! -f "$VLC_AAR" ]; then
  echo "0) Descargando LibVLC $VLC_VER..."
  curl -L -s -o "$VLC_AAR" "$VLC_URL"
fi

rm -rf "$BUILD"
mkdir -p "$BUILD/res_compiled" "$BUILD/gen" "$BUILD/obj" "$BUILD/dex" "$BUILD/apk" "$BUILD/vlc"

echo "0) Extrayendo LibVLC $VLC_VER (arm64-v8a + armeabi-v7a)..."
unzip -q "$VLC_AAR" classes.jar 'jni/arm64-v8a/*' 'jni/armeabi-v7a/*' -d "$BUILD/vlc"
mv "$BUILD/vlc/jni" "$BUILD/vlc/lib"
VLC_JAR="$BUILD/vlc/classes.jar"

# Quitamos únicamente los 2 helpers no usados que dependen de androidx.* (DisplayManager y RendererDiscoverer)
# para mantener el proyecto libre de dependencias pesadas externas.
mkdir -p "$BUILD/vlc/jar_work"
(cd "$BUILD/vlc/jar_work" && jar xf "$VLC_JAR" && rm -rf org/videolan/libvlc/RendererDiscoverer*.class org/videolan/libvlc/util/DisplayManager*.class && jar cf "$BUILD/vlc/libvlc_clean.jar" .)
VLC_JAR="$BUILD/vlc/libvlc_clean.jar"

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
  -classpath "$PLATFORM:$VLC_JAR" \
  -d "$BUILD/obj" \
  "$BUILD/gen/com/otbm/music/R.java" \
  "$PROJECT_DIR/src/com/otbm/music/"*.java

echo "4) Convirtiendo a formato Android (DEX)..."
"$BT/d8" \
  --lib "$PLATFORM" \
  --min-api 26 \
  --output "$BUILD/dex" \
  $(find "$BUILD/obj" -name '*.class') \
  "$VLC_JAR"

echo "5) Empaquetando APK con librerías nativas LibVLC..."
cp "$BUILD/apk/unsigned.apk" "$BUILD/apk/with_dex.apk"
(cd "$BUILD/dex" && zip -q "$BUILD/apk/with_dex.apk" classes*.dex)
(cd "$BUILD/vlc" && zip -q -r "$BUILD/apk/with_dex.apk" lib)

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
