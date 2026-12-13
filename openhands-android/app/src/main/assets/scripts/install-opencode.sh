#!/bin/bash
# Installs OpenCode 2 (the current OpenCode CLI) into this Ubuntu environment.
# Safe to re-run; it also updates. (opencode.ai/install still gives the legacy 1.x line.)
set -uo pipefail

export DEBIAN_FRONTEND=noninteractive
export HOME=/root
export PATH="/root/.opencode/bin:/root/.local/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin"
MARK=/root/.pocket-coder/opencode2-installed
mkdir -p /root/.pocket-coder /root/workspace

step() { printf '\n\033[1;36m==> %s\033[0m\n' "$*"; }
fail() { printf '\n\033[1;31m%s\033[0m\n' "$*"; exit 1; }

if ! command -v curl >/dev/null 2>&1 || ! command -v git >/dev/null 2>&1 || ! command -v rg >/dev/null 2>&1; then
  step "Updating Ubuntu package lists"
  apt-get update || fail "Couldn't reach Ubuntu's servers. Check your internet connection."
  step "Installing basic tools (git, curl, ripgrep…)"
  apt-get install -y --no-install-recommends \
    ca-certificates curl git ripgrep unzip tar less nano procps \
    || fail "Installing basic tools failed."
fi

step "Installing OpenCode"
echo "Downloading OpenCode (about 50 MB)…"
# Piped through cat so the installer prints plain lines instead of a progress bar,
# which doesn't draw well on a narrow phone screen.
curl -fsSL https://opencode.ai/v2/install | bash 2>&1 | cat || fail "Couldn't download OpenCode."
hash -r
command -v opencode >/dev/null 2>&1 || fail "OpenCode didn't install."
ln -sf "$(command -v opencode)" /usr/local/bin/opencode

mkdir -p /root/.config/opencode
touch "$MARK"
step "OpenCode $(opencode --version 2>/dev/null | tail -n 1) is installed"
