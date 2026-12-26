#!/usr/bin/env bash
# 147/1.6 The on/off dropdown beside each service in Tilt runs this:  scripts/service-set.sh <gollum|runbook|studio> <on|off|owner|beta>
#   gollum on|off     Tilt's own enable/disable of the notes wiki
#   studio off        stop the Persona Studio and everything it started
#   studio owner      the full Studio (restarts it if it was off or in beta)
#   studio beta       the Review-only workshop for trusted listeners, this Mac only (restarts it)
#   studio beta-network  the same, visible to other devices on your Wi-Fi with the password (not public, no Gradio share link)
#   live on|off       (the switch on the studio-beta page) beta workshop with / without a public gradio.live link (GRADIO_SHARE); keeps the network flag
# The Studio is never changed while a voice training runs, because stopping it ends the training.
set -euo pipefail
cd "$(dirname "$0")/.."
svc="${1:-}"; state="${2:-}"
[ -n "$svc" ] && [ -n "$state" ] || { echo "Pick a value in the dropdown first." >&2; exit 2; }
studio_up() { curl -fsS http://127.0.0.1:7860 >/dev/null 2>&1; }
profile() {
  if [ "$(cat .tilt-inputs/studio-profile 2>/dev/null || true)" = beta ]; then
    [ "$(cat .tilt-inputs/studio-bind 2>/dev/null || true)" = network ] && echo beta-network || echo beta
  else echo owner; fi
}
guard() {
  if scripts/training-running.sh >/dev/null; then
    echo "A voice training seems to be running. The Studio is left alone; stop the training first." >&2; exit 1
  fi
}
case "$svc:$state" in
  gollum:on)  tilt enable gollum && echo "Gollum is on: http://localhost:4567" ;;
  gollum:off) tilt disable gollum && echo "Gollum is off" ;;
  runbook:on)  tilt enable runbook && echo "Runbook is on: http://127.0.0.1:7778" ;;
  runbook:off) tilt disable runbook && echo "Runbook is off" ;;
  studio:off) guard; scripts/studio.sh stop; echo "Studio is off" ;;
  studio:owner) if studio_up && [ "$(profile)" = owner ]; then echo "Studio is already on (owner)"; else guard; scripts/studio.sh restart; fi ;;
  studio:beta)  if studio_up && [ "$(profile)" = beta ]; then echo "Studio is already on (beta)"; else guard; scripts/studio.sh beta; fi ;;
  studio:beta-network) if studio_up && [ "$(profile)" = beta-network ]; then echo "Studio is already on (beta, network)"; else guard; scripts/studio.sh beta network; fi; echo "On your Wi-Fi open: http://$(ipconfig getifaddr en0 2>/dev/null || echo '<this Mac address>'):7860 (user beta, password in .tilt-inputs/beta-password)" ;;
  live:on|live:off)
    guard
    flags=(); [ "$(cat .tilt-inputs/studio-bind 2>/dev/null || true)" = network ] && flags+=(network)
    [ "$state" = on ] && flags+=(live)
    scripts/studio.sh beta ${flags[@]+"${flags[@]}"}
    if [ "$state" = on ]; then
      echo "Live link on (public, password still required). Waiting for the address..."
      for _ in $(seq 1 60); do
        url="$(grep -o 'https://[a-z0-9-]*\.gradio\.live' .tilt-inputs/logs/studio.log 2>/dev/null | tail -1 || true)"
        [ -n "$url" ] && { echo "Live link: $url   (user beta; password in .tilt-inputs/beta-password; lasts about a week)"; exit 0; }
        sleep 2
      done
      echo "No link yet: see mise run tilt:logs studio (the first time Gradio downloads its tunnel helper)."
    else echo "Live link off: the beta workshop is back on this Mac / your Wi-Fi only"; fi ;;
  *) echo "Unknown choice: $svc $state" >&2; exit 2 ;;
esac
