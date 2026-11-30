#!/usr/bin/env bash
set -euo pipefail

PROJ="$(cd "$(dirname "$0")" && pwd)"
if [ -n "${ANDROID_HOME:-}" ]; then
  SDK="$ANDROID_HOME"
elif [ -n "${ANDROID_SDK_ROOT:-}" ]; then
  SDK="$ANDROID_SDK_ROOT"
elif [ -d "$HOME/Library/Android/sdk" ]; then
  SDK="$HOME/Library/Android/sdk"
else
  SDK="$HOME/Android/Sdk"
fi
BT="$SDK/build-tools/34.0.0"
AJAR="$SDK/platforms/android-34/android.jar"
DIST="$PROJ/dist"
KEYSTORE="$PROJ/debug.keystore"

if [ -z "${JAVA_HOME:-}" ] && [ -x /usr/libexec/java_home ]; then
  JAVA_HOME="$(/usr/libexec/java_home -v 17)"
  export JAVA_HOME
fi
if [ -n "${JAVA_HOME:-}" ]; then export PATH="$JAVA_HOME/bin:$PATH"; fi
if ! command -v javac >/dev/null; then
  echo "JDK 17 is required. Set JAVA_HOME to its installation directory." >&2
  exit 1
fi
case "$(javac -version 2>&1)" in
  "javac 17"*) ;;
  *) echo "JDK 17 is required. Set JAVA_HOME to its installation directory." >&2; exit 1 ;;
esac
for ROKID_REQUIRED_TOOL in aapt2 d8 zipalign apksigner; do
  if [ ! -x "$BT/$ROKID_REQUIRED_TOOL" ]; then
    echo "Missing Android Build-Tools 34.0.0: $BT/$ROKID_REQUIRED_TOOL" >&2
    exit 1
  fi
done
if [ ! -f "$AJAR" ]; then
  echo "Missing Android SDK Platform 34. Set ANDROID_HOME to an installed SDK." >&2
  exit 1
fi

mkdir -p "$DIST"

if [ ! -f "$KEYSTORE" ]; then
  keytool -genkeypair -v -keystore "$KEYSTORE" -storepass android -alias androiddebugkey \
    -keypass android -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=Android Debug,O=Android,C=US" >/dev/null 2>&1
fi

build_apk() {
  local MOD_DIR="$1"
  local OUT_NAME="$2"
  local BUILD="$MOD_DIR/build"

  echo "=== Building $OUT_NAME ==="
  rm -rf "$BUILD"
  mkdir -p "$BUILD/res-compiled" "$BUILD/gen" "$BUILD/obj" "$BUILD/dex"

  "$BT/aapt2" compile --dir "$MOD_DIR/res" -o "$BUILD/res-compiled/res.zip"
  "$BT/aapt2" link \
    -o "$BUILD/unaligned.apk" \
    -I "$AJAR" \
    --manifest "$MOD_DIR/AndroidManifest.xml" \
    --java "$BUILD/gen" \
    "$BUILD/res-compiled/res.zip"

  local SRCS=()
  while IFS= read -r f; do SRCS+=("$f"); done < <(find "$MOD_DIR/src" "$PROJ/shared" "$BUILD/gen" -name '*.java')

  javac --release 11 -classpath "$AJAR" -d "$BUILD/obj" "${SRCS[@]}"

  local CLASSES=()
  while IFS= read -r f; do CLASSES+=("$f"); done < <(find "$BUILD/obj" -name '*.class')
  "$BT/d8" --lib "$AJAR" --min-api 31 --output "$BUILD/dex" "${CLASSES[@]}"

  (cd "$BUILD/dex" && zip -uj "$BUILD/unaligned.apk" classes.dex >/dev/null)
  "$BT/zipalign" -f -p 4 "$BUILD/unaligned.apk" "$BUILD/aligned.apk"
  "$BT/apksigner" sign \
    --v1-signing-enabled true --v2-signing-enabled true --v3-signing-enabled true \
    --ks "$KEYSTORE" --ks-pass pass:android --key-pass pass:android \
    --out "$DIST/$OUT_NAME" "$BUILD/aligned.apk"

  "$BT/apksigner" verify "$DIST/$OUT_NAME"
  echo "Signature verification passed"
  ls -lh "$DIST/$OUT_NAME"
}

build_apk "$PROJ/glasses-app" "rokid-gemini-glasses.apk"
build_apk "$PROJ/phone-app" "rokid-gemini-phone.apk"
echo "=== DONE ==="
