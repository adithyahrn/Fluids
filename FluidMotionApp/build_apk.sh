#!/usr/bin/env bash
set -euo pipefail

PROJECT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
BUILD_DIR="$PROJECT_DIR/build"
ANDROID_SDK="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-/opt/android-sdk}}"
SDK_PLATFORM="${SDK_PLATFORM:-$ANDROID_SDK/platforms/android-35/android.jar}"
BUILD_TOOLS="${BUILD_TOOLS:-$ANDROID_SDK/build-tools/35.0.0}"
AAPT2="$BUILD_TOOLS/aapt2"
D8="$BUILD_TOOLS/d8"
ZIPALIGN="$BUILD_TOOLS/zipalign"
APKSIGNER="$BUILD_TOOLS/apksigner"

KEYSTORE="${KEYSTORE:-$PROJECT_DIR/fluidia-debug.jks}"
KEY_ALIAS="${KEY_ALIAS:-fluidia}"
KEY_PASS="${KEY_PASS:-android}"
OUT_APK="${OUT_APK:-$PROJECT_DIR/../Fluidia.apk}"

rm -rf "$BUILD_DIR"
mkdir -p "$BUILD_DIR/compiled_res" "$BUILD_DIR/gen" "$BUILD_DIR/classes" "$BUILD_DIR/dex"

echo "==> 1. Compiling resources with aapt2"
"$AAPT2" compile --dir "$PROJECT_DIR/res" -o "$BUILD_DIR/compiled_res.zip"

echo "==> 2. Linking resources and generating R.java"
"$AAPT2" link \
  -o "$BUILD_DIR/unaligned.apk" \
  -I "$SDK_PLATFORM" \
  --manifest "$PROJECT_DIR/AndroidManifest.xml" \
  --java "$BUILD_DIR/gen" \
  --auto-add-overlay \
  "$BUILD_DIR/compiled_res.zip"

echo "==> 3. Compiling Java sources"
find "$PROJECT_DIR/src" "$BUILD_DIR/gen" -name "*.java" > "$BUILD_DIR/sources.txt"
javac -source 17 -target 17 \
  -Xlint:-options -Xlint:deprecation \
  -cp "$SDK_PLATFORM" \
  -d "$BUILD_DIR/classes" \
  @"$BUILD_DIR/sources.txt"

echo "==> 4. Converting bytecode to DEX with d8"
find "$BUILD_DIR/classes" -name "*.class" > "$BUILD_DIR/classes.txt"
"$D8" --min-api 24 --lib "$SDK_PLATFORM" --output "$BUILD_DIR/dex" $(cat "$BUILD_DIR/classes.txt")

echo "==> 5. Packaging classes.dex into APK"
(
  cd "$BUILD_DIR/dex"
  zip -q "$BUILD_DIR/unaligned.apk" classes.dex
)

echo "==> 6. Aligning APK with zipalign"
"$ZIPALIGN" -f -p 4 "$BUILD_DIR/unaligned.apk" "$BUILD_DIR/aligned.apk"

echo "==> 7. Signing APK with apksigner"
if [ ! -f "$KEYSTORE" ]; then
  keytool -genkeypair -v \
    -keystore "$KEYSTORE" \
    -alias "$KEY_ALIAS" \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -storepass "$KEY_PASS" -keypass "$KEY_PASS" \
    -dname "CN=Fluidia,O=FluidMotion,C=US" >/dev/null 2>&1
fi

"$APKSIGNER" sign \
  --ks "$KEYSTORE" \
  --ks-key-alias "$KEY_ALIAS" \
  --ks-pass "pass:$KEY_PASS" \
  --key-pass "pass:$KEY_PASS" \
  --out "$OUT_APK" \
  "$BUILD_DIR/aligned.apk"

echo "==> 8. Verifying APK"
"$APKSIGNER" verify --verbose "$OUT_APK" | head -n 12
ls -lh "$OUT_APK"
echo "BUILD SUCCESS: $OUT_APK"
