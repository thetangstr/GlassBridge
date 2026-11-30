#!/usr/bin/env bash
set -euo pipefail
source "$(dirname "$0")/test-build-common.sh"
ROKID_BUILD="$(mktemp -d "$ROKID_PROJECT/tests/build/driver.XXXXXX")"
mkdir -p "$ROKID_BUILD/classes" "$ROKID_BUILD/dex"
"$ROKID_TOOLS/aapt2" link -I "$ROKID_ANDROID_JAR" \
  --manifest "$ROKID_PROJECT/tests/android/AndroidManifest.xml" \
  -A "$ROKID_PROJECT/tests/android/assets" -o "$ROKID_BUILD/unaligned.apk"
ROKID_SOURCES=()
while IFS= read -r file; do ROKID_SOURCES+=("$file"); done < <(find "$ROKID_PROJECT/tests/android/src" "$ROKID_PROJECT/tests/common" -name '*.java')
"$ROKID_JAVA_BIN/javac" --release 11 -classpath "$ROKID_ANDROID_JAR" -d "$ROKID_BUILD/classes" "${ROKID_SOURCES[@]}"
rokid_finish_apk "$ROKID_BUILD" "$ROKID_PROJECT/dist/rokid-flow-tests.apk"
echo 'Built independent, self-targeted scenario driver: dist/rokid-flow-tests.apk'
