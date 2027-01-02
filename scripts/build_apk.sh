#!/usr/bin/env bash
# Reproducible ARM64 Debug + Release APK builder for PocketPC X (com.pocketpcx.desktop)
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
SDK="${ANDROID_HOME:-/opt/android-sdk}"
BT="$SDK/build-tools/35.0.0"
PLATFORM="$SDK/platforms/android-35"
ANDROID_JAR="$PLATFORM/android.jar"
OUT="$ROOT/build-apk"
APP="$ROOT/app/src/main"

[[ -f "$ANDROID_JAR" ]] || { echo "Missing $ANDROID_JAR" >&2; exit 1; }
[[ -d "$BT" ]] || { echo "Missing build-tools $BT" >&2; exit 1; }

# Ensure native core library exists
if [[ ! -f "$APP/jniLibs/arm64-v8a/libpocketpcx_core.so" ]]; then
  echo "[apk] Building libpocketpcx_core.so..."
  NDK="${ANDROID_NDK_HOME:-$SDK/ndk/27.2.12479018}"
  cmake -S "$ROOT/native" -B /tmp/ppcx_android_build -G Ninja \
    -DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake" \
    -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-29 -DCMAKE_BUILD_TYPE=Release
  cmake --build /tmp/ppcx_android_build
  mkdir -p "$APP/jniLibs/arm64-v8a"
  cp /tmp/ppcx_android_build/libpocketpcx_core.so "$APP/jniLibs/arm64-v8a/"
fi

# Ensure debug keystore exists
KS="${POCKETPCX_KEYSTORE:-$HOME/.android/debug.keystore}"
if [[ ! -f "$KS" ]]; then
  mkdir -p "$(dirname "$KS")"
  keytool -genkeypair -v -keystore "$KS" -storepass android -alias androiddebugkey \
    -keypass android -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=PocketPC X Debug,O=PocketPCX,C=US" >/dev/null 2>&1
fi

build_variant() {
  local mode="$1" # debug or release
  local vdir="$OUT/$mode"
  rm -rf "$vdir"
  mkdir -p "$vdir/res" "$vdir/gen" "$vdir/classes" "$vdir/dex" "$vdir/pkg/lib/arm64-v8a" "$vdir/pkg/assets"

  echo "[apk:$mode] Compiling resources..."
  "$BT/aapt2" compile --dir "$APP/res" -o "$vdir/res/compiled.zip"
  local dbg_flag=()
  [[ "$mode" == "debug" ]] && dbg_flag=(--debug-mode)
  "$BT/aapt2" link -o "$vdir/base.apk" -I "$ANDROID_JAR" \
    --manifest "$APP/AndroidManifest.xml" --java "$vdir/gen" \
    -0 mp4 \
    "${dbg_flag[@]}" "$vdir/res/compiled.zip"

  echo "[apk:$mode] Compiling Java sources (JDK 17 target)..."
  javac --release 17 -Xlint:deprecation -classpath "$ANDROID_JAR" -d "$vdir/classes" \
    $(find "$APP/java" "$vdir/gen" -name '*.java')

  echo "[apk:$mode] Dexing with d8..."
  "$BT/d8" --release --min-api 26 --lib "$ANDROID_JAR" --output "$vdir/dex" \
    $(find "$vdir/classes" -name '*.class')

  echo "[apk:$mode] Packaging ARM64 native libraries & Windows guest assets..."
  cp -a "$APP/jniLibs/arm64-v8a/"*.so "$vdir/pkg/lib/arm64-v8a/" 2>/dev/null || true
  cp -a "$APP/assets/"* "$vdir/pkg/assets/" 2>/dev/null || true

  cp "$vdir/base.apk" "$vdir/unsigned.apk"
  (cd "$vdir/dex" && zip -q -X "$vdir/unsigned.apk" classes.dex)
  (cd "$vdir/pkg" && zip -q -X -r "$vdir/unsigned.apk" lib assets)

  echo "[apk:$mode] Zipaligning & signing..."
  "$BT/zipalign" -f -p 4 "$vdir/unsigned.apk" "$vdir/aligned.apk"
  local out_apk="$OUT/PocketPCX-${mode}-arm64.apk"
  local sign_args=(--ks "$KS")
  if [[ -n "${POCKETPCX_KEY_ALIAS:-}" ]]; then
    sign_args+=(--ks-key-alias "$POCKETPCX_KEY_ALIAS")
  fi
  if [[ -n "${POCKETPCX_KEYSTORE:-}" ]]; then
    if [[ -z "${POCKETPCX_KS_PASS:-}" ]]; then
      echo "[ERROR] POCKETPCX_KEYSTORE is set, but POCKETPCX_KS_PASS is empty. Refusing to use a default password." >&2
      exit 1
    fi
    sign_args+=(--ks-pass "env:POCKETPCX_KS_PASS")
    if [[ -n "${POCKETPCX_KEY_PASS:-}" ]]; then
      sign_args+=(--key-pass "env:POCKETPCX_KEY_PASS")
    fi
  else
    sign_args+=(--ks-pass "pass:android")
    if [[ "$mode" == "release" ]]; then
      echo "[apk:release] WARNING: No POCKETPCX_KEYSTORE configured; signed with local debug keystore (NOT for production release)."
    fi
  fi
  "$BT/apksigner" sign "${sign_args[@]}" --out "$out_apk" "$vdir/aligned.apk"

  echo "[apk:$mode] Verifying signature & manifest..."
  "$BT/apksigner" verify --verbose "$out_apk" | head -n 5
  ls -lh "$out_apk"
}

build_variant debug
build_variant release
echo "[apk] ALL BUILDS VERIFIED!"
