#!/bin/bash
# Installs OpenHands (formerly OpenDevin) into this Ubuntu environment. Safe to re-run.
set -uo pipefail

export DEBIAN_FRONTEND=noninteractive
export HOME=/root
export PATH="/root/.local/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin"
export UV_LINK_MODE=copy   # hard links are unreliable under proot
MARK=/root/.openhands-android/installed
mkdir -p /root/.openhands-android

step() { printf '\n\033[1;36m==> %s\033[0m\n' "$*"; }
fail() { printf '\n\033[1;31m%s\033[0m\n' "$*"; exit 1; }

step "Updating Ubuntu package lists"
apt-get update || fail "Couldn't reach Ubuntu's servers. Check your internet connection."

step "Installing basic tools (git, curl, tmux…)"
apt-get install -y --no-install-recommends \
  ca-certificates curl git tmux procps less nano \
  || fail "Installing basic tools failed."

step "Installing uv (Python manager)"
if ! command -v uv >/dev/null 2>&1; then
  curl -LsSf https://astral.sh/uv/install.sh | env UV_NO_MODIFY_PATH=1 sh \
    || fail "Couldn't download uv."
fi
command -v uv >/dev/null 2>&1 || fail "uv didn't install."

# Python packages OpenHands imports but its current release forgets to list.
EXTRAS=(authlib)
with_args() { local a=(); for p in "${EXTRAS[@]}"; do a+=(--with "$p"); done; echo "${a[@]}"; }

step "Installing Python 3.12 and OpenHands (the long part)"
# shellcheck disable=SC2046
if ! uv tool install --force --python 3.12 openhands $(with_args); then
  step "Retrying with compilers installed (some packages need building on this CPU)"
  apt-get install -y --no-install-recommends build-essential pkg-config libssl-dev libffi-dev \
    || fail "Installing compilers failed."
  # shellcheck disable=SC2046
  uv tool install --force --python 3.12 openhands $(with_args) || fail "Installing OpenHands failed."
fi
command -v openhands >/dev/null 2>&1 || fail "OpenHands didn't install."

step "Checking that OpenHands starts"
for attempt in 1 2 3 4 5 6; do
  if out="$(timeout 300 openhands --help 2>&1)"; then
    echo "OpenHands starts correctly."
    break
  fi
  mod="$(printf '%s\n' "$out" | sed -n "s/.*No module named '\([^'.]*\).*/\1/p" | tail -n 1)"
  if [ -z "$mod" ] || [ "$attempt" = 6 ]; then
    printf '%s\n' "$out" | tail -n 25
    fail "OpenHands is installed but won't start."
  fi
  case "$mod" in
    yaml) pkg=pyyaml ;;
    PIL) pkg=pillow ;;
    cv2) pkg=opencv-python-headless ;;
    bs4) pkg=beautifulsoup4 ;;
    dateutil) pkg=python-dateutil ;;
    *) pkg="$mod" ;;
  esac
  echo "OpenHands needs the Python package '$pkg', which its release left out. Adding it."
  EXTRAS+=("$pkg")
  # shellcheck disable=SC2046
  uv tool install --force --python 3.12 openhands $(with_args) || fail "Adding $pkg failed."
done
printf '%s\n' "${EXTRAS[@]}" > /root/.openhands-android/extras

cat > /usr/local/bin/openhands-update <<'EOF'
#!/bin/bash
export UV_LINK_MODE=copy
exec /root/.local/bin/uv tool upgrade openhands
EOF
chmod 755 /usr/local/bin/openhands-update

mkdir -p /root/workspace
touch "$MARK"
step "OpenHands is installed"
echo "When it starts, pick your AI provider and model and paste your API key."
