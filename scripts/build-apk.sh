#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
export PATH="$HOME/.cargo/bin:$PATH"
export ANDROID_HOME="${ANDROID_HOME:-/opt/android-sdk}"
export ANDROID_NDK_HOME="${ANDROID_NDK_HOME:-$ANDROID_HOME/ndk/27.2.12479018}"
export PATH="$ANDROID_HOME/cmdline-tools/latest/bin:$ANDROID_HOME/platform-tools:$PATH"

echo "[1/3] Compiling Rust core (libfluentflow_core.so)..."
mkdir -p "$ROOT_DIR/android/app/src/main/jniLibs"
cd "$ROOT_DIR/rust/fluentflow-core"
cargo ndk \
  -t arm64-v8a \
  -t armeabi-v7a \
  -t x86_64 \
  -o "$ROOT_DIR/android/app/src/main/jniLibs" \
  build --release

echo "[2/3] Generating Gradle wrapper if missing..."
cd "$ROOT_DIR/android"
if [ ! -x "./gradlew" ]; then
  if command -v gradle >/dev/null 2>&1; then
    gradle wrapper --gradle-version 8.10.2
  else
    mkdir -p /tmp/gradle-dl
    wget -q https://services.gradle.org/distributions/gradle-8.10.2-bin.zip -O /tmp/gradle-dl/g.zip
    unzip -qo /tmp/gradle-dl/g.zip -d /tmp/gradle-dl
    /tmp/gradle-dl/gradle-8.10.2/bin/gradle wrapper --gradle-version 8.10.2
    rm -rf /tmp/gradle-dl
  fi
fi

echo "sdk.dir=$ANDROID_HOME" > local.properties

echo "[3/3] Building minified release APK..."
./gradlew --no-daemon assembleRelease

APK="$ROOT_DIR/android/app/build/outputs/apk/release/app-release.apk"
ls -lh "$APK"
