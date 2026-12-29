#!/usr/bin/env bash
# Build the blank made-app shell (shell/) into one unsigned .apk.
#
#   tools/build-shell.sh <output.apk>
#
# The shell is the app Prizora fills in on the phone when it makes
# an .apk from an HTML reply (0.99.76): build.sh runs this and
# packs the result into Prizora as an asset; ApkMaker then injects
# the page, rewrites package/label in the compiled manifest, and
# signs it on-device. Unsigned here on purpose -- signing happens
# per made app, with the user's own made-app key.
# Reproducible like build.sh: pinned times, sorted sources.
set -euo pipefail
export LC_ALL=C
export TZ=UTC
SOURCE_DATE_EPOCH="${SOURCE_DATE_EPOCH:-315532800}"
case "$SOURCE_DATE_EPOCH" in *[!0-9]*|'') SOURCE_DATE_EPOCH=315532800;; esac
[ "$SOURCE_DATE_EPOCH" -ge 315532800 ] || SOURCE_DATE_EPOCH=315532800

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
OUT="${1:?Usage: tools/build-shell.sh <output.apk>}"
case "$OUT" in /*) ;; *) OUT="$PWD/$OUT";; esac
export JAVA_HOME="$ROOT/toolchain/jdk"
export PATH="$JAVA_HOME/bin:$PATH"
SDK="$ROOT/toolchain/sdk"
BT="$SDK/build-tools/34.0.0"
ANDROID_JAR="$SDK/platforms/android-34/android.jar"
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT
mkdir -p "$WORK/gen" "$WORK/classes" "$WORK/dex" "$(dirname "$OUT")"

"$BT/aapt2" compile --dir "$ROOT/shell/res" -o "$WORK/res.zip"
"$BT/aapt2" link \
  -I "$ANDROID_JAR" \
  --manifest "$ROOT/shell/AndroidManifest.xml" \
  -A "$ROOT/shell/assets" \
  --java "$WORK/gen" \
  -o "$WORK/unsigned.apk" \
  "$WORK/res.zip"

mapfile -t SOURCES < <(find "$ROOT/shell/src" "$WORK/gen" -name '*.java' | LC_ALL=C sort)
javac -J-Xmx512m -encoding UTF-8 -source 8 -target 8 -Xlint:-options \
  -bootclasspath "$ANDROID_JAR" \
  -d "$WORK/classes" "${SOURCES[@]}"

mapfile -t CLASSES < <(find "$WORK/classes" -name '*.class' | LC_ALL=C sort)
"$BT/d8" -JXmx512m --release --min-api 26 --lib "$ANDROID_JAR" \
  --output "$WORK/dex" "${CLASSES[@]}"
touch -d "@$SOURCE_DATE_EPOCH" "$WORK/dex/classes.dex"
(cd "$WORK/dex" && zip -q -X "$WORK/unsigned.apk" classes.dex)
cp "$WORK/unsigned.apk" "$OUT"
echo "Built shell: $OUT ($(du -h "$OUT" | cut -f1))"
