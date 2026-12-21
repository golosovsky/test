#!/usr/bin/env bash
# One command to get a fresh Linux machine (or a new Claude Code cloud session) to the exact toolchain the
# Crops tests, builds and benchmarks were run with. Idempotent: run it at the start of every session.
#
#   crops/tools/setup.sh            # everything below
#   crops/tools/setup.sh ffmpeg     # only the desktop FFmpeg 9.1
#
# What it puts where (all outside git, see crops/.gitignore):
#   JDK 21                      apt (openjdk-21-jdk-headless), if `java` is missing
#   Android SDK                 $ANDROID_SDK_ROOT (default /opt/android-sdk): cmdline-tools 19.0 (13114758),
#                               platforms;android-37.2, build-tools;37.0.0, platform-tools; local.properties
#   FFmpeg 9.1 (desktop)        crops/.tools/ffmpeg/bin: the same FFmpeg release the phone runs (FFmpegKit 3.0.0),
#                               conda-forge build gpl_h6aad29e_902 with libx264 164.3095 and libx265 3.5, installed
#                               from the exact lock file tools/env/ffmpeg-9.1-linux-64.lock (every package + md5)
#   hyperfine, perf             apt, for tools/profile.py (optional: failures only warn)
#   reference videos            crops/testdata/*.mp4: see crops/DEVICE.md ("Reference clips") for where they come
#                               from; the script checks their md5s and says which are missing
#
# Gradle picks crops/.tools/ffmpeg/bin and crops/testdata/20261220_210543.mp4 up by itself (app/build.gradle.kts),
# so afterwards plain `./gradlew testDebugUnitTest` runs the whole suite, FFmpeg tests included.
set -euo pipefail
cd "$(dirname "$0")/.."          # crops/
ROOT=$PWD
WHAT=${1:-all}
SDK=${ANDROID_SDK_ROOT:-/opt/android-sdk}
say() { printf '\033[1m[setup]\033[0m %s\n' "$*"; }

need_apt() { command -v apt-get >/dev/null || { say "no apt-get: install $* by hand"; return 1; }; }
apt_install() {
  need_apt "$*" || return 1
  apt-get install -y -q "$@" >/dev/null 2>&1 || { apt-get update -q >/dev/null 2>&1 && apt-get install -y -q "$@" >/dev/null 2>&1; }
}

jdk() {
  if java -version 2>&1 | grep -q 'version "21'; then say "JDK 21: present"; return; fi
  say "JDK 21: installing"; apt_install openjdk-21-jdk-headless
}

android_sdk() {
  if [ -f "$SDK/platforms/android-37.2/android.jar" ] && [ -d "$SDK/build-tools/37.0.0" ]; then
    say "Android SDK: present at $SDK"
  else
    say "Android SDK: installing to $SDK"
    mkdir -p "$SDK" && cd "$SDK"
    if [ ! -x cmdline-tools/latest/bin/sdkmanager ]; then
      curl -sSfL -o clt.zip https://dl.google.com/android/repository/commandlinetools-linux-13114758_latest.zip
      rm -rf cmdline-tools.tmp && mkdir cmdline-tools.tmp && unzip -q clt.zip -d cmdline-tools.tmp
      mkdir -p cmdline-tools && rm -rf cmdline-tools/latest && mv cmdline-tools.tmp/cmdline-tools cmdline-tools/latest
      rm -rf cmdline-tools.tmp clt.zip
    fi
    yes | cmdline-tools/latest/bin/sdkmanager --sdk_root="$SDK" --licenses >/dev/null 2>&1 || true
    cmdline-tools/latest/bin/sdkmanager --sdk_root="$SDK" 'platforms;android-37.2' 'build-tools;37.0.0' 'platform-tools' >/dev/null
    cd "$ROOT"
  fi
  [ -f local.properties ] && grep -q '^sdk.dir=' local.properties || echo "sdk.dir=$SDK" >> local.properties
}

ffmpeg91() {
  local dir=$ROOT/.tools/ffmpeg
  if [[ $("$dir/bin/ffmpeg" -hide_banner -version 2>/dev/null) == "ffmpeg version 9.1 "* ]]; then
    say "FFmpeg 9.1: present at $dir/bin"; return
  fi
  say "FFmpeg 9.1: installing to $dir (conda-forge, from the lock file; ~700 MB)"
  local mm=$ROOT/.tools/micromamba
  mkdir -p "$mm"
  if [ ! -x "$mm/bin/micromamba" ]; then
    curl -sSfL -o "$mm/mm.tar.bz2" https://conda.anaconda.org/conda-forge/linux-64/micromamba-2.10.0-0.tar.bz2
    echo "9a97976244929bbae28fb1fae504e74a3e7e6d1932870e3a03321f01b7fbd07b  $mm/mm.tar.bz2" | sha256sum -c --quiet
    tar xjf "$mm/mm.tar.bz2" -C "$mm" bin/micromamba && rm "$mm/mm.tar.bz2"
  fi
  rm -rf "$dir"
  MAMBA_ROOT_PREFIX=$mm/root "$mm/bin/micromamba" create -y -q -p "$dir" --file tools/env/ffmpeg-9.1-linux-64.lock >/dev/null
  rm -rf "$mm/root/pkgs"   # the download cache: ~same size again
  local enc; enc=$("$dir/bin/ffmpeg" -hide_banner -encoders 2>/dev/null)
  for e in libx264 libx265 png; do grep -q " $e " <<<"$enc" || { say "FFmpeg 9.1 lacks the $e encoder"; exit 1; }; done
  say "FFmpeg: $("$dir/bin/ffmpeg" -hide_banner -version | sed -n 1p)"
}

profiling() {
  command -v hyperfine >/dev/null && say "hyperfine: present" || { say "hyperfine/perf: installing"; apt_install hyperfine linux-tools-common linux-tools-generic || say "hyperfine/perf: not installed (tools/profile.py needs hyperfine)"; }
}

testdata() {
  mkdir -p testdata
  local missing=0
  while read -r md5 name; do
    if [ -f "testdata/$name" ] && echo "$md5  testdata/$name" | md5sum -c --quiet 2>/dev/null; then say "testdata/$name: ok"
    else say "testdata/$name: MISSING (see DEVICE.md, Reference clips)"; missing=1; fi
  done <<'EOF'
26035ecc53c41bed8f8063337d0832bc 20261220_210543.mp4
a5d9272f4345e9993b7bc121e3959de9 20261221_102538.mp4
6bd0644e7c01680447e69effc3d58167 20261221_102546.mp4
EOF
  [ $missing = 0 ] || say "without testdata/20261220_210543.mp4 the FFmpeg/UI tests are skipped (assumeTrue), not failed"
}

case $WHAT in
  ffmpeg) ffmpeg91 ;;
  all) jdk; android_sdk; ffmpeg91; profiling; testdata ;;
  *) echo "usage: $0 [all|ffmpeg]"; exit 2 ;;
esac
say "done. Tests: cd crops && ./gradlew testDebugUnitTest   APK: ./gradlew assembleRelease"
