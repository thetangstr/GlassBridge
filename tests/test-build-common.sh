#!/usr/bin/env bash
# Sourced only by the SDK-only scenario build scripts.
set -euo pipefail
ROKID_PROJECT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
ROKID_SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Library/Android/sdk}}"
ROKID_TOOLS="$ROKID_SDK/build-tools/34.0.0"
ROKID_ANDROID_JAR="$ROKID_SDK/platforms/android-34/android.jar"
if [[ -n "${JAVA_HOME:-}" ]]; then
  ROKID_JAVA_BIN="$JAVA_HOME/bin"
elif [[ -x /usr/libexec/java_home ]]; then
  ROKID_JAVA_BIN="$(/usr/libexec/java_home -v 17)/bin"
else
  ROKID_JAVA_BIN="$(dirname "$(command -v javac)")"
fi
ROKID_KEYSTORE="${ROKID_TEST_KEYSTORE:-$ROKID_PROJECT/debug.keystore}"
mkdir -p "$ROKID_PROJECT/tests/build" "$ROKID_PROJECT/dist"
if [[ ! -f "$ROKID_ANDROID_JAR" || ! -x "$ROKID_TOOLS/aapt2" ]]; then
  echo 'Android SDK platform android-34 and build-tools 34.0.0 are required.' >&2; exit 1
fi
if [[ ! -f "$ROKID_KEYSTORE" ]]; then
  "$ROKID_JAVA_BIN/keytool" -genkeypair -keystore "$ROKID_KEYSTORE" -storepass android \
    -alias androiddebugkey -keypass android -keyalg RSA -keysize 2048 -validity 10000 \
    -dname 'CN=Android Debug,O=Android,C=US' >/dev/null 2>&1
fi
rokid_finish_apk() {
  local build_dir="$1" output="$2"
  local class_files=()
  while IFS= read -r file; do class_files+=("$file"); done < <(find "$build_dir/classes" -name '*.class')
  "$ROKID_TOOLS/d8" --lib "$ROKID_ANDROID_JAR" --min-api 31 --output "$build_dir/dex" "${class_files[@]}"
  (cd "$build_dir/dex" && zip -uj "$build_dir/unaligned.apk" classes.dex >/dev/null)
  "$ROKID_TOOLS/zipalign" -f -p 4 "$build_dir/unaligned.apk" "$build_dir/aligned.apk"
  "$ROKID_TOOLS/apksigner" sign --ks "$ROKID_KEYSTORE" --ks-pass pass:android --key-pass pass:android \
    --out "$output" "$build_dir/aligned.apk"
  "$ROKID_TOOLS/apksigner" verify "$output"
}
