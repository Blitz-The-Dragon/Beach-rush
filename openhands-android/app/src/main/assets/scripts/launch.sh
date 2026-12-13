#!/bin/bash
# Entry point inside the OpenHands Mobile Ubuntu environment.
#   launch.sh                 interactive: first-run setup, then OpenHands
#   launch.sh selftest-basic  checks the environment works (used by the GitHub build)
#   launch.sh selftest-full   also installs OpenHands and checks the CLI starts

MODE="${1:-interactive}"
OHA=/opt/openhands-android
MARK=/root/.openhands-android/installed

export HOME=/root
export PATH="/root/.local/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin"
export UV_LINK_MODE=copy
export LANG=C.UTF-8
mkdir -p /root/workspace /root/.openhands-android
grep -qs 'openhands-mobile' /root/.bashrc || cat >> /root/.bashrc <<'RC'
# openhands-mobile
export PATH="/root/.local/bin:$PATH"
export UV_LINK_MODE=copy
RC

case "$MODE" in
  selftest-basic)
    exec bash "$OHA/selftest.sh"
    ;;
  selftest-full)
    bash "$OHA/selftest.sh" || exit 1
    bash "$OHA/install.sh" || exit 2
    echo "--- openhands --help ---"
    timeout 300 openhands --help 2>&1 | head -n 40
    if command -v openhands >/dev/null && timeout 300 openhands --help >/dev/null 2>&1; then
      echo "OPENHANDS_CLI_OK"
      exit 0
    fi
    echo "OPENHANDS_CLI_FAILED"
    exit 3
    ;;
esac

if [ ! -f "$MARK" ]; then
  printf '\033[1;33m%s\033[0m\n' "Welcome to OpenHands Mobile."
  echo "First launch: installing Python and OpenHands into this phone's Ubuntu environment."
  echo "This downloads several hundred MB and can take 10-20 minutes. Keep the app open"
  echo "and stay on Wi-Fi."
  if ! bash "$OHA/install.sh"; then
    echo
    echo "Setup didn't finish. Check your connection, then type:"
    echo "  bash $OHA/install.sh"
    cd /root/workspace
    exec bash -l
  fi
fi

cd /root/workspace
printf '\033[H\033[2J'
printf '\033[1;33m%s\033[0m\n' "OpenHands Mobile"
echo "Workspace: /root/workspace   Update OpenHands: openhands-update"
echo "Tips: PASTE pastes your clipboard (API keys). CTRL then a letter sends Ctrl+letter."
echo
openhands
echo
echo "OpenHands closed. Type 'openhands' to start it again."
exec bash -l
