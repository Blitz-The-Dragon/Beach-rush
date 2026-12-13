#!/usr/bin/env bash
# Installs the APK on a running emulator, runs the in-app self-test, then opens the app
# normally and takes screenshots. Usage: emulator-test.sh <apk> [basic|full] [output-dir]
set -uo pipefail

APK="$1"
MODE="${2:-basic}"
OUT="${3:-test-output}"
PKG="dev.blitz.openhandsmobile"
mkdir -p "$OUT"

if [ "$MODE" = "full" ]; then LIMIT=2700; else LIMIT=600; fi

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
adb exec-out screencap -p > "$OUT/1-selftest-screen.png" || true

echo "===== self-test log (last 150 lines) ====="
tail -n 150 "$OUT/selftest.log"

# Open the app the way a person would and see what the screen shows.
adb shell am force-stop "$PKG"
adb shell am start -W -n "$PKG/.MainActivity"
sleep 45
adb exec-out screencap -p > "$OUT/2-app-after-45s.png" || true
sleep 75
adb exec-out screencap -p > "$OUT/3-app-after-120s.png" || true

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
echo "===== app log lines (non-selftest) ====="
grep -E "OHA|TerminalSession|AndroidRuntime|FATAL" "$OUT/logcat-full.txt" | grep -v "I/OHA" | tail -n 60 || true

if [ "$rc" != "0" ]; then
  echo "Self-test FAILED (rc=${rc:-timeout})"
  exit 1
fi
grep -q "PROOT_OK" "$OUT/selftest.log" || { echo "PROOT_OK missing"; exit 1; }
if [ "$MODE" = "full" ]; then
  grep -q "OPENHANDS_CLI_OK" "$OUT/selftest.log" || { echo "OPENHANDS_CLI_OK missing"; exit 1; }
fi
echo "Self-test PASSED"
