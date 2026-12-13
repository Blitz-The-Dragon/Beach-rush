# Pocket Coder (unofficial)

An Android app that runs the [OpenCode](https://opencode.ai) 2 CLI on your phone, inside its own
small Ubuntu Linux environment. It uses OpenCode's free models, so there's no account or
API key to set up. No Termux, no root, no PC needed.

Pocket Coder is not made by or affiliated with the OpenCode team.

## Install

1. Open the repo's **Releases** page on your phone and download
   `Pocket-Coder-arm64-v8a.apk` from the newest "Pocket Coder build".
2. Open the file and allow installs from your browser when Android asks.
   Play Protect may warn that the app was built for an older Android version. Tap
   **More details → Install anyway** (see "Why targetSdk 28" below).
3. Open **Pocket Coder**. The first launch unpacks Linux (about a minute) and installs
   OpenCode (a few minutes). Stay on Wi-Fi and keep the app open.
4. OpenCode starts on its free models. Type in the message box at the bottom and tap the
   send button.

You need about 1 GB of free space and a 64-bit phone (almost every phone since 2017).

## Using it

The top of the screen is OpenCode's own interface, exactly as on a computer. Below it:

- **Message box:** type normally (autocorrect, voice typing and paste all work), then tap
  the send button. Starting a message with `/` runs an OpenCode command, e.g. `/models`.
  Sending an empty message presses Enter, to confirm a choice in an OpenCode menu.
- **Keys row:** Esc (stops OpenCode's reply), Tab (switches between the Build and Plan
  agents), arrows (move through OpenCode's menus), Ctrl, `/models`, `/new`, and ⌨ to type
  straight into the terminal.
- **⋯ menu:** choose a model, new or past sessions, undo, Ctrl+C, text size, help.
- Tap things in OpenCode's interface to select them, swipe to scroll, pinch to zoom.
- **Your files:** OpenCode works in a folder called `workspace`. It shows up as
  **Pocket Coder** in Android's Files app (and in any app's "open file" screen). Tap
  **Files** in the keys row, or *Open files folder* in the ⋯ menu, to go there. From there
  you can open, share, or copy anything OpenCode made to Downloads. OpenCode can't see your
  photos or other apps' files.
- The app keeps running in the background (look for the "OpenCode is running"
  notification). Use its **Stop** button to end it.
- When OpenCode exits you get a Linux shell. `opencode` starts it again, `update-opencode`
  updates it, and `install-openhands` installs OpenHands (formerly OpenDevin) as well.

## Free models

OpenCode includes free models that need no account. The list changes over time; `/models`
shows the current one. They have daily and per-IP limits. When you hit one, OpenCode tells
you; wait, switch models, or connect your own provider with `/connect`.

## Known limits

- **Android 12+ process limits.** Android may kill apps that start many background
  processes. If OpenCode dies mid-task, turn on *Developer options → Disable child process
  restrictions* (Android 14+), or on Android 12–13 run from a computer:
  `adb shell device_config put activity_manager max_phantom_processes 2147483647`
- Everything runs through proot, so it is slower than the same work on a PC.
- The Linux environment keeps OpenCode away from your phone's files, but it is not a
  security boundary.

## Why targetSdk 28

Like Termux, the app runs programs it unpacks into its own storage. Android blocks that
for apps targeting Android 10 (API 29) or newer, so the app targets API 28. That's why the
Play Store wouldn't accept it and why Play Protect shows a warning.

## Building

Every push to the `openhands-android` branch builds the APK with GitHub Actions
(`.github/workflows/openhands-android.yml`), tests it on an Android emulator (including
typing a message and getting a reply), and publishes a release.

**In GitHub Codespaces:** create a codespace on the `openhands-android` branch and pick the
*Pocket Coder (Android APK build)* configuration. It installs the Android SDK and builds
`openhands-android/Pocket-Coder-arm64-v8a.apk` automatically. To rebuild, run
`bash openhands-android/scripts/codespace-build.sh`.

**By hand:** with JDK 17 and the Android SDK installed, from this folder:

```bash
bash scripts/fetch-deps.sh arm64-v8a
./gradlew assembleDebug -Poha.abi=arm64-v8a
```

## How it works

- `scripts/fetch-deps.sh` downloads proot and its libraries from Termux's package
  repository, the Ubuntu 24.04 base system from cdimage.ubuntu.com, and the JetBrains Mono
  font, and puts them in the APK.
- On first launch, `UbuntuEnv.kt` unpacks Ubuntu into the app's private storage and fixes
  it up for proot (DNS, stand-ins for hidden /proc files).
- The terminal is Termux's terminal-view library. It runs proot, which starts
  `/opt/pocket-coder/launch.sh` inside Ubuntu. On first run that calls
  `install-opencode.sh` (OpenCode's official OpenCode 2 installer), then starts OpenCode.
- `WorkspaceDocumentsProvider.kt` shows the workspace in Android's Files app.

## Licenses

- proot: GPL-2.0. Source: <https://github.com/termux/proot>
- Termux terminal-emulator and terminal-view libraries: Apache-2.0
- JetBrains Mono: SIL Open Font License 1.1
- Ubuntu base system: Canonical and the Ubuntu package licenses
- OpenCode: MIT, downloaded from opencode.ai at first launch
