#!/usr/bin/env bash
# Builds the phone (arm64) APK inside a GitHub Codespace. Runs automatically when the
# "OpenHands Mobile" dev container is created; you can also run it by hand.
set -euo pipefail
cd "$(dirname "$0")/.."

SDK="${ANDROID_HOME:-$HOME/android-sdk}"
export ANDROID_HOME="$SDK" ANDROID_SDK_ROOT="$SDK"

if [ ! -x "$SDK/cmdline-tools/latest/bin/sdkmanager" ]; then
  echo "Installing the Android SDK command-line tools…"
  command -v unzip >/dev/null || { sudo apt-get update && sudo apt-get install -y unzip; }
  mkdir -p "$SDK/cmdline-tools"
  curl -fsSL -o /tmp/cmdline-tools.zip \
    https://dl.google.com/android/repository/commandlinetools-linux-11076708_latest.zip
  rm -rf /tmp/cmdline-tools && unzip -q /tmp/cmdline-tools.zip -d /tmp/cmdline-tools
  mv /tmp/cmdline-tools/cmdline-tools "$SDK/cmdline-tools/latest"
fi
yes | "$SDK/cmdline-tools/latest/bin/sdkmanager" --licenses >/dev/null || true
"$SDK/cmdline-tools/latest/bin/sdkmanager" "platform-tools" "platforms;android-35" "build-tools;35.0.0"
echo "sdk.dir=$SDK" > local.properties

bash scripts/fetch-deps.sh arm64-v8a
./gradlew --no-daemon assembleDebug -Poha.abi=arm64-v8a
cp app/build/outputs/apk/debug/app-debug.apk OpenHands-Mobile-arm64-v8a.apk
echo
echo "APK ready: openhands-android/OpenHands-Mobile-arm64-v8a.apk"
echo "Right-click it in the Explorer and choose Download."
