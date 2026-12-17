#!/usr/bin/env bash
# Prizora APK — manual, Gradle-free build.
#   aapt2 (resources+assets) -> javac -> d8 -> zipalign -> apksigner
# Output: build/Prizora.apk. Set PRIZORA_PUBLISH_DIR to also copy it elsewhere.
# Toolchain lives in ./toolchain (Temurin JDK 17 + Android SDK 34 / build-tools 34.0.0).
# JVM heaps are capped so the build works on small machines.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
export JAVA_HOME="$ROOT/toolchain/jdk"
export PATH="$JAVA_HOME/bin:$PATH"
SDK="$ROOT/toolchain/sdk"
BT="$SDK/build-tools/34.0.0"
ANDROID_JAR="$SDK/platforms/android-34/android.jar"
WORK="$ROOT/build/work"
OUT="$ROOT/build/Prizora.apk"
KEYSTORE="$ROOT/debug.keystore"
HEAP="-Xmx512m"

for f in "$JAVA_HOME/bin/javac" "$ANDROID_JAR" "$BT/aapt2" "$BT/d8" "$BT/apksigner" "$BT/zipalign"; do
  [ -e "$f" ] || { echo "Missing toolchain piece: $f" >&2; exit 1; }
done
[ -f "$ROOT/assets/index.html" ] || { echo "Missing assets/index.html" >&2; exit 1; }

echo "== clean =="
rm -rf "$WORK"
mkdir -p "$WORK/gen" "$WORK/classes" "$WORK/dex" "$ROOT/build"

echo "== aapt2 compile + link =="
"$BT/aapt2" compile --dir "$ROOT/res" -o "$WORK/res.zip"
"$BT/aapt2" link \
  -I "$ANDROID_JAR" \
  --manifest "$ROOT/AndroidManifest.xml" \
  -A "$ROOT/assets" \
  --java "$WORK/gen" \
  -o "$WORK/unsigned.apk" \
  "$WORK/res.zip"

echo "== javac =="
# Java 8 bytecode against android.jar only: no AndroidX, no desugaring needed.
mapfile -t SOURCES < <(find "$ROOT/src" "$WORK/gen" -name '*.java')
javac -J"$HEAP" -source 8 -target 8 -Xlint:-options \
  -bootclasspath "$ANDROID_JAR" \
  -d "$WORK/classes" "${SOURCES[@]}"

echo "== d8 =="
mapfile -t CLASSES < <(find "$WORK/classes" -name '*.class')
"$BT/d8" -JXmx512m --release --min-api 26 --lib "$ANDROID_JAR" \
  --output "$WORK/dex" "${CLASSES[@]}"

echo "== package + zipalign =="
(cd "$WORK/dex" && zip -q -X "$WORK/unsigned.apk" classes.dex)
"$BT/zipalign" -f -p 4 "$WORK/unsigned.apk" "$WORK/aligned.apk"

if [ ! -f "$KEYSTORE" ]; then
  # A missing keystore used to be silently replaced with a brand-new
  # key -- and an APK signed with a different key cannot update an
  # installed Prizora, so every user's chats would be stranded behind
  # an uninstall. Refuse, loudly, unless a new key is really meant.
  if [ "${PRIZORA_CREATE_NEW_KEY:-}" != "1" ] && [ "${1:-}" != "--create-new-key" ]; then
    echo "Refusing to build: $KEYSTORE is missing." >&2
    echo "Prizora updates only install over the top when signed with the" >&2
    echo "SAME key. Restore the original debug.keystore (and its backup)" >&2
    echo "before building. If you are starting a genuinely new app that" >&2
    echo "will never update an existing install, say so explicitly:" >&2
    echo "  ./build.sh --create-new-key" >&2
    exit 1
  fi
  echo "== generating a NEW keystore, as explicitly asked (sideload only) =="
  echo "WARNING: APKs signed with this key cannot update existing installs." >&2
  keytool -J"$HEAP" -genkeypair -v \
    -keystore "$KEYSTORE" -alias prizora-debug \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -storepass android -keypass android \
    -dname "CN=Prizora Debug, O=Retrozcube, C=US"
fi

echo "== apksigner =="
"$BT/apksigner" -JXmx512m sign \
  --ks "$KEYSTORE" --ks-key-alias prizora-debug \
  --ks-pass pass:android --key-pass pass:android \
  --out "$OUT" "$WORK/aligned.apk"

echo "== verify =="
# sed, not head: head + pipefail = SIGPIPE exit 141 on a good build
"$BT/apksigner" -JXmx512m verify --verbose "$OUT" | sed -n '1,12p'
"$BT/aapt2" dump badging "$OUT" | sed -n '1,12p'

if [ -n "${PRIZORA_PUBLISH_DIR:-}" ]; then
  mkdir -p "$PRIZORA_PUBLISH_DIR"
  cp "$OUT" "$PRIZORA_PUBLISH_DIR/Prizora.apk"
  echo "Published: $PRIZORA_PUBLISH_DIR/Prizora.apk"
fi
echo "Built: $OUT ($(du -h "$OUT" | cut -f1))"
