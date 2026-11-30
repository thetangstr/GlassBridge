#!/usr/bin/env bash
# Builds a test-only target flavor without modifying production sources or outputs.
set -euo pipefail
source "$(dirname "$0")/test-build-common.sh"
ROKID_BUILD="$(mktemp -d "$ROKID_PROJECT/tests/build/target.XXXXXX")"
mkdir -p "$ROKID_BUILD/classes" "$ROKID_BUILD/dex" "$ROKID_BUILD/gen" "$ROKID_BUILD/res"
python3 "$ROKID_PROJECT/tests/tools/merge-scenario-manifest.py" \
  "$ROKID_PROJECT/phone-app/AndroidManifest.xml" "$ROKID_PROJECT/tests/target-manifest.xml" "$ROKID_BUILD/AndroidManifest.xml"
"$ROKID_TOOLS/aapt2" compile --dir "$ROKID_PROJECT/phone-app/res" -o "$ROKID_BUILD/res/resources.zip"
"$ROKID_TOOLS/aapt2" link -I "$ROKID_ANDROID_JAR" --manifest "$ROKID_BUILD/AndroidManifest.xml" \
  --java "$ROKID_BUILD/gen" "$ROKID_BUILD/res/resources.zip" -o "$ROKID_BUILD/unaligned.apk"
ROKID_SOURCES=()
while IFS= read -r file; do ROKID_SOURCES+=("$file"); done < <(find \
  "$ROKID_PROJECT/phone-app/src" "$ROKID_PROJECT/shared" "$ROKID_PROJECT/tests/target-support" \
  "$ROKID_PROJECT/tests/common" "$ROKID_BUILD/gen" -name '*.java')
"$ROKID_JAVA_BIN/javac" --release 11 -classpath "$ROKID_ANDROID_JAR" -d "$ROKID_BUILD/classes" "${ROKID_SOURCES[@]}"
rokid_finish_apk "$ROKID_BUILD" "$ROKID_PROJECT/dist/rokid-gemini-phone-scenario.apk"
echo 'Built test-only scenario target: dist/rokid-gemini-phone-scenario.apk'
