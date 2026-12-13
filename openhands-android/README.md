# OpenHands Mobile (unofficial)

An Android app that runs [OpenHands](https://github.com/OpenHands/OpenHands) (formerly OpenDevin)
on your phone, inside its own small Ubuntu Linux environment. No Termux, no root, no PC needed.

This is not an official OpenHands project.

## Install

1. Open the repo's **Releases** page on your phone and download
   `OpenHands-Mobile-arm64-v8a.apk` from the newest "OpenHands Mobile build".
2. Open the file. Android will ask you to allow installs from your browser; allow it.
   Play Protect may warn that the app was built for an older Android version. Tap
   **More details → Install anyway** (see "Why targetSdk 28" below).
3. Open **OpenHands Mobile**. The first launch unpacks Ubuntu (about a minute), then
   downloads Python and OpenHands (several hundred MB, 10–20 minutes). Stay on Wi-Fi and
   keep the app open.
4. OpenHands then asks for your AI provider, model and API key. Copy your key in another
   app, come back, and tap **PASTE**.

You need about 3 GB of free space and a 64-bit phone (almost every phone since 2017).

## Using it

- The agent works in `/root/workspace` inside the Ubuntu environment. It can't see your
  photos or other apps' files.
- The bottom row has keys phone keyboards lack: ESC, TAB, CTRL, ALT, arrows, PASTE.
  CTRL then a letter sends Ctrl+letter (Ctrl+C stops a running command).
- Pinch, or **A− / A+**, to change the text size. It starts small enough to fit OpenHands' screens.
- The app keeps running in the background (look for the "OpenHands is running"
  notification). Use the notification's **Stop** button to end it.
- When OpenHands exits you get a normal Linux shell. Type `openhands` to start it again,
  and `openhands-update` to update it.

## AI models

The OpenHands agents are free and open source, but they need an AI model to think with.
Phones are too small to run good models, so you'll want either a provider's API key
(several have free tiers) or a model running on a computer on your Wi-Fi (for example with
Ollama), entered as an OpenAI-compatible endpoint.

## Known limits

- **No Docker.** OpenHands normally isolates the agent in a Docker container, which Android
  can't run. Here the agent runs directly inside the Ubuntu environment (proot). That keeps
  it away from the rest of your phone's files, but it is not a security boundary.
- **Android 12+ process limits.** Android may kill apps that start many background
  processes. If the agent dies mid-task, turn on *Developer options → Disable child process
  restrictions* (Android 14+), or on Android 12–13 run from a computer:
  `adb shell device_config put activity_manager max_phantom_processes 2147483647`
- **Web browsing** tools may not work; they need a Chromium build that may not run under proot.
- Everything runs through proot, so it is slower than the same work on a PC.

## Why targetSdk 28

Like Termux, the app runs programs it unpacks into its own storage. Android blocks that
for apps targeting Android 10 (API 29) or newer, so the app targets API 28. That's why the
Play Store wouldn't accept it and why Play Protect shows a warning.

## Building

Every push to the `openhands-android` branch builds the APK with GitHub Actions
(`.github/workflows/openhands-android.yml`), tests it on an Android emulator, and publishes
a release.

**In GitHub Codespaces:** create a codespace on the `openhands-android` branch and pick the
*OpenHands Mobile (Android APK build)* configuration. It installs the Android SDK and builds
`openhands-android/OpenHands-Mobile-arm64-v8a.apk` automatically. To rebuild, run
`bash openhands-android/scripts/codespace-build.sh`.

**By hand:** with JDK 17 and the Android SDK installed, from this folder:

```bash
bash scripts/fetch-deps.sh arm64-v8a
./gradlew assembleDebug -Poha.abi=arm64-v8a
```

## How it works

- `scripts/fetch-deps.sh` downloads proot and libtalloc from Termux's package repository
  and the Ubuntu 24.04 base system from cdimage.ubuntu.com, and puts them in the APK.
- On first launch, `UbuntuEnv.kt` unpacks Ubuntu into the app's private storage and fixes
  it up for proot (DNS, stand-ins for hidden /proc files).
- The terminal is Termux's terminal-view library. It runs proot, which starts
  `/opt/openhands-android/launch.sh` inside Ubuntu. On first run that calls `install.sh`
  (uv, Python 3.12, `uv tool install openhands`), then starts the OpenHands CLI.

## Licenses

- proot: GPL-2.0. Source: <https://github.com/termux/proot>
- Termux terminal-emulator and terminal-view libraries: Apache-2.0
- Ubuntu base system: Canonical and the Ubuntu package licenses
- OpenHands: MIT, installed from PyPI on your phone at first launch
