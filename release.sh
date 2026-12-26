#!/usr/bin/env bash
# Publish a Prizora release to GitHub so the in-app updater can find it.
#
#   ./release.sh 0.2.7 "What changed in this version"
#
# What it does:
#   1. Checks AndroidManifest.xml versionName matches the version given.
#   2. Runs the tests and builds build/Prizora.apk (same signing key).
#   3. Commits any pending source changes, pushes main, tags vX.Y.Z.
#   4. Creates the GitHub Release with the APK asset named Prizora.apk.
#
# The updater in the app reads:
#   https://api.github.com/repos/Retrozcube/prizora/releases/latest
# and expects a tag like v0.2.7 and an asset named Prizora.apk.
# Requires: gh CLI logged in to the Retrozcube account (gh auth status).
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "$ROOT"

VERSION="${1:?Usage: ./release.sh X.Y.Z \"release notes\"}"
NOTES="${2:-Prizora $VERSION}"
TAG="v$VERSION"
REPO="Retrozcube/prizora"

MANIFEST_VERSION="$(sed -n 's/.*android:versionName="\([^"]*\)".*/\1/p' AndroidManifest.xml | head -1)"
if [ "$MANIFEST_VERSION" != "$VERSION" ]; then
  echo "Manifest versionName is $MANIFEST_VERSION, not $VERSION. Bump it (and versionCode) first." >&2
  exit 1
fi

# Privacy scan: personal names/details must never ship in public
# copy, code, tests or docs. The names themselves live in an
# untracked local file (.privacy-names, one word per line) so the
# list never enters the repo it protects. Generic personal-email
# patterns are always checked. Tracked AND untracked-but-not-
# ignored files are scanned (batch 10): the commit below is
# `git add -A`, so a brand-new file was exactly the one the old
# tracked-only scan never saw before it was pushed.
# Only files that exist (batch 10): a pending deletion is still
# in the index, grep errors on the missing path, and that error
# exit used to mask a real hit in the same scan.
scan_files() {
  git ls-files -z --cached --others --exclude-standard |
  while IFS= read -r -d '' f; do
    [ -f "$f" ] && printf '%s\0' "$f"
  done
}
if [ -f .privacy-names ]; then
  if scan_files | xargs -0 -r grep -I -i -w -f .privacy-names >/dev/null 2>&1; then
    echo "Refusing: a personal name from .privacy-names appears in files to be committed:" >&2
    scan_files | xargs -0 -r grep -I -i -w -n -f .privacy-names >&2 || true
    exit 1
  fi
fi
if scan_files | xargs -0 -r grep -I -E '[A-Za-z0-9._%+-]+@(gmail|yahoo|hotmail|outlook|icloud)\.com' >/dev/null 2>&1; then
  echo "Refusing: a personal email address appears in tracked files." >&2
  exit 1
fi

# Never let a signing key or APK slip into git.
if git ls-files | grep -E '\.(keystore|jks|apk|aab)$' >/dev/null; then
  echo "Refusing: a keystore or APK is tracked by git." >&2
  exit 1
fi

gh auth status >/dev/null
# Refuse early, before tests/build/commit (batch 10): a tag that
# already exists pointing somewhere else, or a release that
# already exists, used to be discovered only after main was
# pushed -- or worse, the old tag was pushed and released as if
# it were this version.
if git rev-parse -q --verify "refs/tags/$TAG" >/dev/null; then
  # Only a clean rerun of the exact tagged commit may proceed;
  # anything else would release code the tag does not name.
  if [ "$(git rev-list -n 1 "$TAG")" != "$(git rev-parse HEAD)" ] \
     || [ -n "$(git status --porcelain)" ]; then
    echo "Refusing: tag $TAG already exists and is not exactly this" >&2
    echo "clean HEAD. Bump the version instead of reusing $VERSION." >&2
    exit 1
  fi
fi
if gh release view "$TAG" --repo "$REPO" >/dev/null 2>&1; then
  echo "Refusing: GitHub release $TAG already exists. Bump the version." >&2
  exit 1
fi
node tests/prizora.test.js
./build.sh

# The APK must be signed with the one key every installed Prizora
# trusts. The certificate fingerprint is public (it is in every APK),
# so it lives in the repo; the key itself never does. A mismatch here
# means the wrong or a regenerated keystore, and releasing it would
# strand every user behind an uninstall.
EXPECTED="$(tr -d '[:space:]:' < signing-fingerprint.txt | tr 'A-F' 'a-f')"
ACTUAL="$(export JAVA_HOME="$ROOT/toolchain/jdk" PATH="$ROOT/toolchain/jdk/bin:$PATH"; \
  "$ROOT/toolchain/sdk/build-tools/34.0.0/apksigner" verify --print-certs build/Prizora.apk \
  | sed -n 's/.*certificate SHA-256 digest: *//p' | head -1 | tr -d '[:space:]:' | tr 'A-F' 'a-f')"
if [ -z "$EXPECTED" ] || [ "$ACTUAL" != "$EXPECTED" ]; then
  echo "Refusing to release: signing certificate does not match signing-fingerprint.txt." >&2
  echo "  expected: $EXPECTED" >&2
  echo "  actual:   ${ACTUAL:-<none>}" >&2
  echo "An APK signed with a different key cannot update installed Prizora." >&2
  echo "Restore the original debug.keystore and build again." >&2
  exit 1
fi
echo "Signing certificate matches signing-fingerprint.txt."

if [ -n "$(git status --porcelain)" ]; then
  git add -A
  git commit -m "Prizora $VERSION"
fi
git push origin main
git tag -a "$TAG" -m "Prizora $VERSION" 2>/dev/null || echo "Tag $TAG already exists locally."
git push origin "$TAG"

gh release create "$TAG" "build/Prizora.apk#Prizora.apk" \
  --repo "$REPO" --title "Prizora $VERSION" --notes "$NOTES"

echo "Released: https://github.com/$REPO/releases/tag/$TAG"
