#!/bin/bash
# Installs OpenHands (formerly OpenDevin) into this Ubuntu environment. Safe to re-run.
set -uo pipefail

export DEBIAN_FRONTEND=noninteractive
export HOME=/root
export PATH="/root/.local/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin"
export UV_LINK_MODE=copy   # hard links are unreliable under proot
MARK=/root/.openhands-android/installed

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

step "Installing Python 3.12 and OpenHands (the long part)"
if uv tool list 2>/dev/null | grep -q '^openhands '; then
  uv tool upgrade --python 3.12 openhands || fail "Upgrading OpenHands failed."
elif ! uv tool install --python 3.12 openhands; then
  step "Retrying with compilers installed (some packages need building on this CPU)"
  apt-get install -y --no-install-recommends build-essential pkg-config libssl-dev libffi-dev \
    || fail "Installing compilers failed."
  uv tool install --python 3.12 openhands || fail "Installing OpenHands failed."
fi
command -v openhands >/dev/null 2>&1 || fail "OpenHands didn't install."

cat > /usr/local/bin/openhands-update <<'EOF'
#!/bin/bash
export UV_LINK_MODE=copy
exec /root/.local/bin/uv tool upgrade --python 3.12 openhands
EOF
chmod 755 /usr/local/bin/openhands-update

mkdir -p /root/workspace "$(dirname "$MARK")"
touch "$MARK"
step "OpenHands is installed"
echo "When it starts, pick your AI provider and model and paste your API key."
