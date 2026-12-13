#!/usr/bin/env bash
# Installs the APK on a running emulator, runs the in-app self-test, then uses the app the
# way a person would: open it, type a message in the message box, send it, and take
# screenshots of OpenCode's reply. Usage: emulator-test.sh <apk> [basic|full] [output-dir]
set -uo pipefail

APK="$1"
MODE="${2:-basic}"
OUT="${3:-test-output}"
PKG="dev.blitz.openhandsmobile"
mkdir -p "$OUT"

if [ "$MODE" = "full" ]; then LIMIT=2700; else LIMIT=600; fi

shot() { adb exec-out screencap -p > "$OUT/$1.png" || true; }

adb install -r "$APK" || { echo "adb install failed"; exit 1; }
adb logcat -c
adb logcat -v time -s OHA:V > "$OUT/selftest.log" 2>&1 &
LOGCAT_PID=$!

adb shell am start -W -n "$PKG/.MainActivity" --es selftest "$MODE"

start=$SECONDS
rc=""
while (( SECONDS - start < LIMIT )); do
  sleep 20
  if grep -q "OHA_SELFTEST_DONE" "$OUT/selftest.log"; then
    rc="$(grep -o 'OHA_SELFTEST_DONE rc=[-0-9]*' "$OUT/selftest.log" | tail -n 1 | cut -d= -f2)"
    break
  fi
  echo "[$((SECONDS - start))s] $(tail -n 1 "$OUT/selftest.log" | cut -c1-160)"
done

echo "===== self-test log (last 120 lines) ====="
tail -n 120 "$OUT/selftest.log"

# Use the app like a person.
adb shell am force-stop "$PKG"
adb shell am start -W -n "$PKG/.MainActivity"
sleep 60
shot 1-opencode-start
adb shell input text "Reply%swith%sa%sshort%sfriendly%sgreeting"
sleep 2
shot 2-message-typed
adb shell input keyevent 66
sleep 10
shot 3a-after-10s
sleep 30
shot 3-opencode-reply
adb shell input keyevent 4   # back: hide the keyboard if it's up
sleep 3
shot 4-reply-no-keyboard
# A slash command typed in the message box should open OpenCode's model picker.
adb shell input text "/models"
adb shell input keyevent 66
sleep 6
adb shell input keyevent 4
sleep 3
shot 5-models-command

# The workspace as a location in Android's Files app (should list hello.py).
adb shell am start -a android.intent.action.VIEW \
  -d "content://dev.blitz.openhandsmobile.documents/root/workspace" -t "vnd.android.document/root"
sleep 6
shot 6-files-app

# OpenCode's own logs from inside the app's Linux environment.
adb shell am force-stop "$PKG"
adb shell am start -W -n "$PKG/.MainActivity" --es selftest logs
sleep 25
echo "===== OpenCode logs ====="
sed -n '/--- OpenCode logs ---/,$p' "$OUT/selftest.log" | tail -n 400

kill "$LOGCAT_PID" 2>/dev/null || true
adb logcat -d > "$OUT/logcat-full.txt" 2>&1 || true

# Put the screenshots in the job log too, for tools that can read logs but not artifacts.
for png in "$OUT"/*.png; do
  [ -s "$png" ] || continue
  echo "BEGIN_PNG $(basename "$png")"
  base64 -w 0 "$png"
  echo
  echo "END_PNG"
done
echo "===== app warnings/errors ====="
grep -E " (E|W)/(OHA|AndroidRuntime|TerminalSession|TerminalView)|FATAL" "$OUT/logcat-full.txt" | tail -n 40 || true

if [ "$rc" != "0" ]; then
  echo "Self-test FAILED (rc=${rc:-timeout})"
  exit 1
fi
grep -q "PROOT_OK" "$OUT/selftest.log" || { echo "PROOT_OK missing"; exit 1; }
if [ "$MODE" = "full" ]; then
  grep -q "OPENCODE_CLI_OK" "$OUT/selftest.log" || { echo "OPENCODE_CLI_OK missing"; exit 1; }
  grep -q "AGENT_FILE_OK" "$OUT/selftest.log" && echo "Agent created hello.py." || echo "Note: the agent didn't create hello.py."
  grep -q "OPENCODE_RUN_OK" "$OUT/selftest.log" \
    && echo "Free model answered." \
    || echo "Note: the free-model check didn't get an answer from this CI machine."
fi
echo "Self-test PASSED"
