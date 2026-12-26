#!/usr/bin/env bash
# 147/1.10 Stop Tilt and everything it started (Studio, Gollum, a running build).
#   mise run stop
# Refuses while a voice training runs. Needs nothing outside this repo.
set -euo pipefail
cd "$(dirname "$0")/.."
port="${TILT_PORT:-10897}"

if found="$(scripts/training-running.sh)"; then
  echo "Not stopped: a voice training is running, and stopping would end it ($(echo "$found" | paste -sd';' -))." >&2
  echo "See how far it is on http://127.0.0.1:7860. If you don't need it, end it with: kill $(echo "$found" | sed 's/^process \([0-9]*\).*/\1/' | xargs)  and stop again." >&2
  exit 1
fi
pid="$(lsof -nP -tiTCP:"$port" -sTCP:LISTEN 2>/dev/null | head -1)" || true
if [ -z "$pid" ]; then echo "Jarvis is not running."; exit 0; fi
case "$(ps -o comm= -p "$pid")" in
  *tilt) ;;
  *) echo "Not stopped: port $port is used by something that is not Tilt (process $pid)." >&2; exit 1 ;;
esac

# Everything Tilt started, noted before it quits: Tilt can exit without ending its services.
# Kept as "pid start-time", so a reused pid is never touched.
kids="$(ps -axo pid=,ppid=,lstart= | awk -v root="$pid" '
  {p=$1; parent[p]=$2; $1=""; $2=""; sub(/^ +/, ""); born[p]=$0}
  END {for (p in parent) {q=p; n=0; while (q in parent && q!=root && n++<50) q=parent[q]; if (q==root && p!=root) print p, born[p]}}')"
left() {
  printf '%s\n' "$kids" | while read -r p born; do
    [ -n "$p" ] && [ "$(ps -o lstart= -p "$p" 2>/dev/null | xargs)" = "$(echo "$born" | xargs)" ] && echo "$p"
  done
  return 0
}

kill -INT "$pid"   # the same as Ctrl-C in its terminal
for _ in $(seq 1 60); do kill -0 "$pid" 2>/dev/null || break; sleep 0.5; done
for try in $(seq 1 30); do
  rest="$(left)"
  if [ -z "$rest" ] && ! kill -0 "$pid" 2>/dev/null; then
    echo "Jarvis is stopped. Start it again with: mise run serve"; exit 0
  fi
  if [ "$try" -eq 4 ] && [ -n "$rest" ]; then kill -TERM $rest 2>/dev/null || true; fi
  sleep 0.5
done
echo "Not everything stopped. Still running: $(echo $pid $rest)" >&2
exit 1
