#!/usr/bin/env bash
# Publish an APK: every test and the release build side by side, and only if both are fine Crops.apk is replaced,
# committed with everything else and pushed.
#
#   tools/release.sh "Crops 0.21.2: what is new" [lines for the end of the commit message]
#   tools/release.sh --check      the same without publishing anything
#
# First bump versionCode and versionName, and write the version into README.md, CHANGELOG.md, STATE.md and CompressUiTest.
# Tests take over what FFmpeg made before if nothing it depends on changed (Known.kt); CROPS_FRESH=1 has it all made again.
set -euo pipefail # so no "| grep -q" below: it stops reading early, which fails the command before it
cd "$(dirname "$0")/.."
CERT=9745b2426053847c4680504f9c6451aca655a5c73bf0de014ef8f8f10c93b82c # any other key can't install over the phone's copy
SDK=$(sed -n 's/^sdk.dir=//p' local.properties)
LOG=app/build/release.log; mkdir -p app/build
fail() { echo "NOT published: $*" >&2; exit 1; }

version=$(sed -nE 's/.*versionName = "([^"]+)".*/\1/p' app/build.gradle.kts)
code=$(sed -nE 's/.*versionCode = ([0-9]+).*/\1/p' app/build.gradle.kts)
for f in README.md STATE.md CHANGELOG.md app/src/test/java/dev/crops/CompressUiTest.kt; do grep -qF "$version" $f || fail "$f doesn't mention $version"; done
if [ "${1:-}" != --check ]; then
  [ -n "${1:-}" ] || fail "say what is new"
  was=$("$SDK/build-tools/37.0.0/aapt2" dump badging Crops.apk | sed -nE "1s/.*versionCode='([0-9]+)'.*/\1/p")
  [ "$code" -gt "$was" ] || fail "versionCode $code: the published APK has $was already"
fi

start=$SECONDS
fresh=(); [ -n "${CROPS_FRESH:-}" ] && fresh=(--rerun) # else Gradle may skip tests that passed on this very code
if ! ./gradlew testDebugUnitTest "${fresh[@]}" assembleRelease >$LOG 2>&1; then
  grep -aE "^e:|^[A-Za-z]+ > .* FAILED|tests completed|What went wrong" -A3 $LOG | head -60 >&2; fail "see $LOG"
fi
apk=app/build/outputs/apk/release/app-release.apk
"$SDK/build-tools/37.0.0/apksigner" verify --print-certs $apk 2>/dev/null | grep "$CERT" >/dev/null || fail "wrong certificate"
"$SDK/build-tools/37.0.0/aapt2" dump badging $apk | grep "versionCode='$code' versionName='$version'" >/dev/null || fail "the APK isn't $version"
echo "Crops $version ($code): $(cat app/build/test-results/testDebugUnitTest/*.xml | grep -c '<testcase ') tests passed, $(stat -c %s $apk) bytes, $((SECONDS - start)) s"
[ "$1" = --check ] && exit

cp $apk Crops.apk
git add -A . && git commit -qm "$1${2:+

$2}"
git push -q origin HEAD && git status -sb | head -1 && git log --oneline -1
