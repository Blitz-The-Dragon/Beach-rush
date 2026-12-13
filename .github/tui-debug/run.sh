#!/usr/bin/env bash
# Debug: when does Enter submit in the OpenCode TUI, and what is it waiting for?
set -uo pipefail
sudo apt-get update -qq >/dev/null && sudo apt-get install -y -qq tmux >/dev/null
curl -fsSL https://opencode.ai/install | bash 2>&1 | cat | tail -n 2
export PATH="$HOME/.opencode/bin:$PATH"
opencode --help 2>&1 | head -n 40
mkdir -p /tmp/ws
T0=$SECONDS
tmux new-session -d -s oc -x 80 -y 40 "cd /tmp/ws && TERM=xterm-256color opencode --log-level DEBUG"
sleep 25
tmux send-keys -t oc -l "Reply with the word PONG and nothing else"
sleep 1
tmux send-keys -t oc Enter
for t in 10 30 60 90 150 240; do
  sleep $(( t - ${prev:-0} )); prev=$t
  if tmux capture-pane -p -t oc | grep -q "PONG$\|^ *PONG"; then
    echo "===== answered by ${t}s after Enter ====="; tmux capture-pane -p -t oc | sed '/^\s*$/d' | tail -n 20; break
  fi
  echo "===== ${t}s after Enter: not answered ====="
  tmux capture-pane -p -t oc | sed '/^\s*$/d' | sed -n '6,9p'
done
echo "===== opencode log (TUI run) ====="
L=$(ls -t ~/.local/share/opencode/log/*.log | head -n 1)
grep -v "^\s*$" "$L" | sed -n '/creating instance/,$p' | cut -c1-260 | tail -n 120
# run 2
