#!/usr/bin/env bash
# Prizora APK — manual, Gradle-free build.
#   aapt2 (resources+assets) -> javac -> d8 -> zipalign -> apksigner
# Output: build/Prizora.apk. Set PRIZORA_PUBLISH_DIR to also copy it elsewhere.
# Toolchain lives in ./toolchain (Temurin JDK 17 + Android SDK 34 / build-tools 34.0.0).
# JVM heaps are capped so the build works on small machines.
set -euo pipefail
# Reproducible builds (batch 10): same source, same APK bytes, so
# anyone can rebuild a release and compare hashes with the one
# published. Locale pinned (sort order), source/class lists
# sorted (find order is filesystem order), javac told the source
# encoding instead of the machine's, the dex timestamp pinned,
# and v1 signing explicitly off below. SOURCE_DATE_EPOCH may
# override the pinned dex time; values before 1980 clamp to the
# zip epoch aapt2 already uses for every other entry.
export LC_ALL=C
export TZ=UTC
SOURCE_DATE_EPOCH="${SOURCE_DATE_EPOCH:-315532800}"
case "$SOURCE_DATE_EPOCH" in *[!0-9]*|'') SOURCE_DATE_EPOCH=315532800;; esac
[ "$SOURCE_DATE_EPOCH" -ge 315532800 ] || SOURCE_DATE_EPOCH=315532800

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

echo "== made-app shell =="
# The blank app Make APK fills in on the phone (0.99.76), built
# from shell/ every time and packed in as one asset. Never a
# checked-in .apk: the repo refuses those, and a stale binary
# would drift from its source.
mkdir -p "$WORK/assets"
cp -R "$ROOT/assets/." "$WORK/assets/"
"$ROOT/tools/build-shell.sh" "$WORK/assets/shell.bin"

echo "== aapt2 compile + link =="
"$BT/aapt2" compile --dir "$ROOT/res" -o "$WORK/res.zip"
"$BT/aapt2" link \
  -I "$ANDROID_JAR" \
  --manifest "$ROOT/AndroidManifest.xml" \
  -A "$WORK/assets" \
  --java "$WORK/gen" \
  -o "$WORK/unsigned.apk" \
  "$WORK/res.zip"

echo "== javac =="
# Java 8 bytecode against android.jar only: no AndroidX, no desugaring needed.
mapfile -t SOURCES < <(find "$ROOT/src" "$WORK/gen" -name '*.java' | LC_ALL=C sort)
javac -J"$HEAP" -encoding UTF-8 -source 8 -target 8 -Xlint:-options \
  -bootclasspath "$ANDROID_JAR" \
  -d "$WORK/classes" "${SOURCES[@]}"

echo "== d8 =="
mapfile -t CLASSES < <(find "$WORK/classes" -name '*.class' | LC_ALL=C sort)
"$BT/d8" -JXmx512m --release --min-api 26 --lib "$ANDROID_JAR" \
  --output "$WORK/dex" "${CLASSES[@]}"

echo "== package + zipalign =="
# Pin the dex entry time (batch 10): it was the build clock, the
# one entry that made two builds of the same source differ.
touch -d "@$SOURCE_DATE_EPOCH" "$WORK/dex/classes.dex"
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
# v1 explicitly off (batch 10): minSdk 26 verifies v2/v3, and
# apksigner otherwise still writes timestamped META-INF files
# that verify as unused -- 4 KB and the last clock in the APK.
"$BT/apksigner" -JXmx512m sign \
  --v1-signing-enabled false \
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
