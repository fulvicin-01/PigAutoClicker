#!/usr/bin/env bash
set -euo pipefail

PROJECT_DIR="$(cd "$(dirname "$0")" && pwd)"
SDK="${ANDROID_HOME:-/opt/android-sdk}"
BUILD_TOOLS="$SDK/build-tools/35.0.0"
PLATFORM="$SDK/platforms/android-35/android.jar"

SRC_DIR="$PROJECT_DIR/app/src/main/java"
RES_DIR="$PROJECT_DIR/app/src/main/res"
ASSETS_DIR="$PROJECT_DIR/app/src/main/assets"
MANIFEST="$PROJECT_DIR/app/src/main/AndroidManifest.xml"

OUT="$PROJECT_DIR/build"
GEN="$OUT/gen"
CLASSES="$OUT/classes"
DEX="$OUT/dex"
KEYSTORE="$PROJECT_DIR/debug.keystore"
UNSIGNED_APK="$OUT/unsigned.apk"
ALIGNED_APK="$OUT/aligned.apk"
FINAL_APK="$PROJECT_DIR/PigAutoClicker.apk"

rm -rf "$OUT"
mkdir -p "$GEN" "$CLASSES" "$DEX"

echo "[1/6] Compiling resources with aapt2..."
"$BUILD_TOOLS/aapt2" compile --dir "$RES_DIR" -o "$OUT/res.zip"

echo "[2/6] Linking resources and manifest..."
"$BUILD_TOOLS/aapt2" link \
  -I "$PLATFORM" \
  --manifest "$MANIFEST" \
  --min-sdk-version 24 \
  --target-sdk-version 35 \
  --version-code 3 \
  --version-name "1.2.0" \
  -A "$ASSETS_DIR" \
  --java "$GEN" \
  -o "$UNSIGNED_APK" \
  "$OUT/res.zip"

echo "[3/6] Compiling Java sources..."
find "$SRC_DIR" "$GEN" -name "*.java" > "$OUT/sources.txt"
javac \
  -encoding UTF-8 \
  --release 8 \
  -cp "$PLATFORM" \
  -d "$CLASSES" \
  @"$OUT/sources.txt"

echo "[4/6] Dexing bytecode with d8..."
find "$CLASSES" -name "*.class" > "$OUT/classes.txt"
"$BUILD_TOOLS/d8" \
  --lib "$PLATFORM" \
  --min-api 24 \
  --release \
  --output "$DEX" \
  $(cat "$OUT/classes.txt")

echo "[5/6] Packaging and aligning APK..."
(
  cd "$DEX"
  zip -u -0 "$UNSIGNED_APK" classes.dex
)
"$BUILD_TOOLS/zipalign" -f -p 4 "$UNSIGNED_APK" "$ALIGNED_APK"

echo "[6/6] Signing and verifying APK..."
if [ ! -f "$KEYSTORE" ]; then
  keytool -genkeypair \
    -v \
    -keystore "$KEYSTORE" \
    -alias androiddebugkey \
    -keyalg RSA \
    -keysize 2048 \
    -validity 10000 \
    -storepass android \
    -keypass android \
    -dname "CN=PigAutoClicker,O=Local,C=CN" >/dev/null 2>&1
fi

"$BUILD_TOOLS/apksigner" sign \
  --ks "$KEYSTORE" \
  --ks-key-alias androiddebugkey \
  --ks-pass pass:android \
  --key-pass pass:android \
  --v1-signing-enabled true \
  --v2-signing-enabled true \
  --v3-signing-enabled true \
  --out "$FINAL_APK" \
  "$ALIGNED_APK"

"$BUILD_TOOLS/apksigner" verify --print-certs "$FINAL_APK"
ls -lh "$FINAL_APK"
echo "SUCCESS: $FINAL_APK"
