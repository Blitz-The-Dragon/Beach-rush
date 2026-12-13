#!/bin/bash
# Entry point inside Pocket Coder's Ubuntu environment.
#   launch.sh                 interactive: first-run setup, then OpenCode
#   launch.sh selftest-basic  checks the environment works (used by the GitHub build)
#   launch.sh selftest-full   also installs OpenCode and asks a free model one question

MODE="${1:-interactive}"
DIR=/opt/pocket-coder
MARK=/root/.pocket-coder/opencode-installed

export HOME=/root
export PATH="/root/.opencode/bin:/root/.local/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin"
export LANG=C.UTF-8
export UV_LINK_MODE=copy
mkdir -p /root/workspace /root/.pocket-coder
grep -qs 'pocket-coder' /root/.bashrc || cat >> /root/.bashrc <<'RC'
# pocket-coder
export PATH="/root/.opencode/bin:/root/.local/bin:$PATH"
export UV_LINK_MODE=copy
RC
ln -sf "$DIR/install-opencode.sh" /usr/local/bin/update-opencode
ln -sf "$DIR/install-openhands.sh" /usr/local/bin/install-openhands

case "$MODE" in
  selftest-basic)
    exec bash "$DIR/selftest.sh"
    ;;
  selftest-logs)
    echo "--- OpenCode logs ---"
    ls -la /root/.local/share/opencode/log/ 2>&1 | tail -n 10
    for f in $(ls -t /root/.local/share/opencode/log/*.log 2>/dev/null | head -n 2); do
      echo "=== $f (errors/warnings) ==="
      grep -iE "error|warn|fail|timeout|exception" "$f" | tail -n 60
      echo "=== $f (last 120 lines) ==="
      tail -n 120 "$f"
    done
    exit 0
    ;;
  selftest-full)
    bash "$DIR/selftest.sh" || exit 1
    bash "$DIR/install-opencode.sh" || exit 2
    echo "opencode version: $(timeout 120 opencode --version 2>&1 | tail -n 1)"
    cd /root/workspace
    echo "--- opencode run with a free model ---"
    timeout 300 opencode run "Reply with only the word you get by reversing the letters of GNOP." \
      </dev/null >/tmp/opencode-run.txt 2>&1
    rc=$?
    tail -n 40 /tmp/opencode-run.txt
    if grep -q "PONG" /tmp/opencode-run.txt; then echo "OPENCODE_RUN_OK"; else echo "OPENCODE_RUN_FAILED rc=$rc"; fi
    # Do Bun timers (which OpenCode uses to submit a message) fire on their own here?
    echo "--- timer checks ---"
    BUN_BE_BUN=1 timeout 20 opencode -e 'const s=Date.now(); setTimeout(()=>setTimeout(()=>console.log("TIMER_PLAIN_MS", Date.now()-s),0),300)' 2>&1 | tail -n 3
    cat > /tmp/ttytimer.js <<'JS'
if (process.stdin.isTTY) process.stdin.setRawMode(true);
process.stdin.on("data", () => {});
const s = Date.now();
setTimeout(() => setTimeout(() => { console.log("TIMER_TTY_MS", Date.now() - s); process.exit(0); }, 0), 300);
JS
    BUN_BE_BUN=1 timeout 20 script -qec "opencode /tmp/ttytimer.js" /dev/null 2>&1 | tail -n 3
    echo "(timer checks done)"
    if command -v opencode >/dev/null && timeout 120 opencode --version >/dev/null 2>&1; then
      echo "OPENCODE_CLI_OK"
      exit 0
    fi
    exit 3
    ;;
esac

if [ ! -f "$MARK" ]; then
  printf '\033[1;33m%s\033[0m\n' "Welcome to Pocket Coder."
  echo "Setting up OpenCode in this phone's Ubuntu environment (first launch only,"
  echo "a few minutes). Keep the app open."
  if ! bash "$DIR/install-opencode.sh"; then
    echo
    echo "Setup didn't finish. Check your connection, then type: update-opencode"
    cd /root/workspace
    exec bash -l
  fi
fi

cd /root/workspace
opencode --log-level DEBUG
echo
echo "OpenCode closed. Type 'opencode' to start it again."
echo "Other commands: update-opencode, install-openhands"
exec bash -l
