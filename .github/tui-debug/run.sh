#!/usr/bin/env bash
# Debug: does Enter submit in the OpenCode TUI natively, and under proot?
set -uo pipefail
sudo apt-get update -qq >/dev/null && sudo apt-get install -y -qq proot tmux >/dev/null
proot --version 2>&1 | head -2

send_and_capture() { # session label
  local s="$1"
  sleep 25
  echo "===== $s: before typing ====="; tmux capture-pane -p -t "$s" | sed '/^\s*$/d' | tail -n 25
  tmux send-keys -t "$s" -l "Reply with the word PONG and nothing else"
  sleep 1
  tmux send-keys -t "$s" Enter
  sleep 25
  echo "===== $s: 25s after Enter ====="; tmux capture-pane -p -t "$s" | sed '/^\s*$/d' | tail -n 30
}

# 1. Native
curl -fsSL https://opencode.ai/install | bash 2>&1 | cat | tail -n 2
export PATH="$HOME/.opencode/bin:$PATH"
mkdir -p /tmp/ws
tmux new-session -d -s native -x 70 -y 40 "cd /tmp/ws && TERM=xterm-256color opencode"
send_and_capture native

# 2. Under proot, set up like the app
BASE=https://cdimage.ubuntu.com/ubuntu-base/releases/24.04/release
F=$(curl -fsSL "$BASE/" | grep -oE "ubuntu-base-24\.04(\.[0-9]+)?-base-amd64\.tar\.gz" | sort -uV | tail -n 1)
curl -fsSL "$BASE/$F" -o /tmp/rootfs.tgz
ROOT=/tmp/rootfs; mkdir -p $ROOT
tar -xzf /tmp/rootfs.tgz -C $ROOT --exclude='./dev/*' 2>/dev/null
rm -f $ROOT/etc/resolv.conf; printf 'nameserver 8.8.8.8\n' > $ROOT/etc/resolv.conf
printf 'APT::Sandbox::User "root";\n' > $ROOT/etc/apt/apt.conf.d/99pc
mkdir -p $ROOT/opt/pocket-coder $ROOT/root/workspace
cp openhands-android/app/src/main/assets/scripts/*.sh $ROOT/opt/pocket-coder/
P="proot --kill-on-exit --link2symlink -0 -r $ROOT -b /dev -b /proc -b /sys -w /root /usr/bin/env -i HOME=/root USER=root LANG=C.UTF-8 TERM=xterm-256color TMPDIR=/tmp PATH=/root/.opencode/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin"
$P bash /opt/pocket-coder/install-opencode.sh 2>&1 | tail -n 3
tmux new-session -d -s proot -x 70 -y 40 "$P bash -c 'cd /root/workspace && opencode --log-level DEBUG'"
send_and_capture proot
echo "===== proot opencode log ====="
tail -n 40 $ROOT/root/.local/share/opencode/log/*.log 2>/dev/null
