# 147 Setup and serve

Owner request 2026-12-26: devops ensures there is a `setup` and a `serve`; `serve` starts the Tilt server and Tilt then serves everything else (the Gollum notes wiki and the Gradio Persona Studio). Environment: mix mise `[env]` for plain flags with fnox for secrets.

## 1.1 `mise run setup`: one idempotent first-time setup, cited as 147/1.1

- The old hidden Android task `setup` is now `setup:android` (all 17 `depends` follow). The public `setup` runs it first, then `scripts/setup.sh`: `mise install`, the `.tilt-inputs/logs` folder, the Gollum gem into `.tilt-inputs/gems`, `uv sync --frozen` for the Persona Studio virtualenv, and `fnox check` (it only says whether the config resolves and whether `fnox.local.toml` exists; it never prints secret values).
- **Not run yet:** it installs and downloads packages (tools, the gem, Python packages), so it waits for the owner's word. Syntax checked with `bash -n` only.

## 1.2 `mise run serve`: start Tilt, Tilt serves Gollum and the Studio, cited as 147/1.2

- `scripts/serve.sh` runs `JARVIS_SERVE=1 tilt up --stream=true` in the terminal (Ctrl-C stops Tilt and what it serves). The Tiltfile reads `JARVIS_SERVE`: with it, the `gollum` and `studio` resources start by themselves (`auto_init`); started by any `tilt:*` task they stay off until pressed, as before. A fresh `serve` also removes `.tilt-inputs/studio-profile`, so it is always the owner profile.
- **If Tilt is already running** (a `tilt:*` task started it in the background), `serve` restarts nothing, because a restart would kill a Studio that may be training; it only starts Gollum and the Studio if they are not up. Tested on that path: both answered, nothing was restarted.
- `serve` is `raw = true` so `tilt up` owns the terminal and Ctrl-C reaches Tilt. `mise tasks` parses all tasks with no error and `lint` and `setup` depend on `setup:android` (no `depends = ["setup"]` is left).
- **Not tested:** the fresh start path (`tilt up` with `JARVIS_SERVE=1`), because Tilt is running with the Studio on this Mac.
- `CLAUDE.md` now names `setup` and `serve`. The word "gallium" in the owner's request was read as Gollum, the notes wiki that Tilt already serves; correct me if it meant something else.

## 1.3 Environment: mise `[env]` plus fnox, cited as 147/1.3

- Already the setup: plain flags live in `mise.toml` `[env]` (`JARVIS_LIVE_EVAL`, `JARVIS_SKIP_TESTS`, with `get_env` defaults), and secrets live in `fnox.toml` / `fnox.local.toml`, which the scripts read through `fnox exec`. `fnox` is already a mise tool; mise is 2026.12.7.
- The mise-native `[secrets.fnox]` block and per-task `secrets = [...]` (from the owner's pasted note) are valid and available here (they need mise 2026.10.4 or later and `experimental = true`), but `serve` needs no secrets (Gollum and the Studio use none), and the scripts already get theirs through `fnox exec`, so it is not added now. Add it per task only when a task needs one secret and nothing else; mise does not redact output for `raw` or `interactive` tasks, and `tilt up` is one.

## 1.4 Always-on Tilt on the contract port, cited as 147/1.4

- Jarvis's Tilt moves from 10350 (Tilt's default, which belongs to no project) to **10897** = 10400 + sha256("jarvis")[:8] % 500. `mise.toml` `[env]` sets `TILT_PORT` (overridable from the shell); `tilt up` and every `tilt get/trigger/logs` read it, so no script needed a flag (checked: `tilt get` against another `TILT_PORT` fails to find the server). URLs in `README.md`, `scripts/serve.sh`, `scripts/tilt-serve.sh`, `Tiltfile` and the `serve` description follow.
- **Cutover:** a Tilt started before this change still listens on 10350, and a `tilt:*` task would then not see it and start a second one on 10897. Restart Tilt once (stop it, then `mise run serve`); the Studio restarts with it.
- The login services that start this Tilt at boot (opsdash on 7777, the hub on 10349, this Tilt on 10897) live in the owner's dotfiles repo, branch `kbhatiya999/services-login`: nothing is applied to the Mac yet.

## 1.5 Services label, cited as 147/1.5

- `gollum` and `studio` (the long-running services) sit under the Tilt label `services` and start with Tilt (`auto_init`); the `JARVIS_SERVE` switch from 1.2 is gone, since they always start. Turn one off or on live with the toggle beside its name in the Tilt sidebar, or `tilt disable <name>` / `tilt enable <name>`. Disabling the Studio stops it and anything it started, so not during training. The `studio-*` buttons stay under `persona`.
- A Tiltfile change reloads every running Tilt; here it also restarted the Studio once. Stop the old Tilt on 10350 first when changing port.

## 1.6 On/off dropdown for the services in Tilt, cited as 147/1.6

- Under the label `services`, the `gollum` and `studio` resources each carry a dropdown and a "Set" button (Tiltfile `cmd_button` with `choice_input`; owner's pick, 2026-12-25, instead of a separate task or a public link). `gollum`: `on` / `off` (Tilt's own enable/disable). `studio`: `owner` (full Studio), `beta` (Review-only workshop, 146/1.2), `off` (stops it and everything it started). The buttons run `scripts/service-set.sh <service> "$STATE"`.
- The Studio is never changed while a voice training runs (`pgrep -f piper`), and choosing the profile it already runs in does nothing ("Studio is already on"). `owner` and `beta` restart the Studio, so open sessions end.
- Checked on the live Tilt (10897): both buttons load with the right choices; Gollum off then on worked (port 4567 closed, then back); `studio owner` when already on answers "already on". Not clicked in the Tilt web page itself, and `studio off` and `studio beta` not run (they stop the Studio).
- Public sharing was dropped (146/1.11): the Studio stays on 127.0.0.1.

## 1.7 Stale switch notes are cleared whenever Tilt starts, cited as 147/1.7

- Found by the reviewer agent (2026-12-26): the beta, Wi-Fi and public-link switches are note files in `.tilt-inputs/` (`studio-profile`, `studio-bind`, `studio-live`). `serve.sh` removed only `studio-profile`, and `tilt-ensure.sh` (the start behind every `tilt:*` task) removed none, so a Tilt crash, a reboot or a `tilt:*` start could bring the beta Studio back with a `gradio.live` link nobody had just asked for (the password still applied).
- Now both start paths (`scripts/serve.sh` fresh start and `scripts/tilt-ensure.sh` background start) delete all three notes before `tilt up`. They run only when Tilt is not running, so no live Studio is touched. A Tilt that is already running keeps its notes: pressing the dropdown still survives a Tiltfile reload.
- The leftover `.tilt-inputs/studio-share` (from the removed public-link task, read by nothing) was deleted; it is git-ignored.
- Checked: `bash -n` on both scripts. Not run: a cold start (it would stop the running beta Studio). The notes `studio-live`=on and `studio-profile`=beta that exist now were left, because the owner's running Studio uses them.
- Still open (plan 148, not built): one list for ports and modes (148/1.1F idea), the dropdowns through a `tilt:` task, and a visible "PUBLIC LINK IS ON" line.

## 1.8 `mise run worker`: the third command every project answers, cited as 147/1.8

- The owner's dotfiles (branch `main`, `workers` command) treat every project as answering three tasks: `setup`, `serve` and `worker`. Jarvis had the first two; `mise run worker` now exists and only prints that Jarvis has no background jobs yet, then exits 0. `workers check jarvis` therefore passes, and `workers run jarvis` returns at once.
- No queue consumer is built: voice training and the other long jobs still run only through the `tilt:*` tasks. When a real consumer exists it replaces this body and wraps each job in `workers awake jarvis <label> -- <command>` so the Mac stays awake only while the job runs.
- Checked: `mise tasks` lists `worker`; `mise run worker` prints the line. Nothing else changed.

## 1.9 Jarvis runs without the owner's dotfiles, cited as 147/1.9

- **Rule:** nothing in this repo may need the owner's dotfiles. On a machine with only mise, `mise run setup` once and `mise run serve` are enough; it runs while that terminal is open. The dotfiles only add start at login, the Projects page (hub, 10349) and the workers sleep switch.
- `mise.toml` now lists `node`: `bru` (the Studio's pack flow) needs it, and it only worked because the dotfiles installed a Node for the whole machine.
- The dotfiles list a project by themselves when its `mise.toml` has a `[tasks.serve]` line, and read `TILT_PORT` from it, so keep both as plain text in that file.
- Checked on 2026-12-26: login service stopped, the dotfiles' mise config hidden and a bare PATH, then `mise run serve`: Tilt, the Studio and Gollum answered after about 19 s and Ctrl-C (sent as a signal) stopped them. That run used tools already on disk: `mise run setup` on an empty machine was not tried. Gollum's own start failed in that run, because a Gollum left over from the stopped login service still held 4567 and was the one answering. The dotfiles' stop now lets Tilt end it first, and after that Gollum and the Studio both start as `ok` under the login service.

## 1.10 `mise run stop`: stop everything serve started, cited as 147/1.10

- `mise run stop` (`scripts/stop.sh`) is the opposite of `serve` and needs nothing outside this repo. It notes every process Tilt started, sends Tilt the same signal as Ctrl-C, ends whatever is left after that, and exits 1 naming the processes if any survive. A Tilt that quits can leave the Studio and Gollum running, which then hold their ports.
- It refuses while a voice training runs (`scripts/training-running.sh`, see 1.12; the same check as the Tilt dropdowns), and when the port belongs to something that is not Tilt. Anything else Tilt is running, such as an Android build, ends with it.
- `tilt:down` now runs the same script: `tilt down` never stopped Tilt itself.
- The owner's dotfiles call this task first in `workers stop jarvis` and `workers stop all`, and leave Jarvis running when it refuses.
- Checked on 2026-12-26: a stop of a Jarvis started by the login service closed 10897, 7860 and 4567 and it did not come back in 14 s; with a stand-in process named piper both `mise run stop` and `workers stop all` refused and everything stayed up; a second run says "Jarvis is not running." No real training was used.

## 1.11 The runbook with Run buttons (opsdash), cited as 147/1.11

- `docs/runbook.md` holds the everyday commands. The Tilt service `runbook` (label `services`, starts with Tilt, on/off dropdown like Gollum) serves it on http://127.0.0.1:7778 with a Run button per command and a terminal per section. From a terminal: `mise run tilt:runbook`. On GitHub it reads as an ordinary page.
- The program is [opsdash](https://github.com/kbhatiya999/opsdash), the owner's own tool, installed by mise's `github` backend from its release; `mise.toml` pins `0.1.0` and adds `tmux`, which it needs. Port 7777 is the same tool in the owner's dotfiles, showing the Mac guide; this repo does not depend on it.
- **Never go below 0.1.0.** Before that release opsdash accepted terminal connections from any website open in the browser, which could then run commands on the Mac. It has no password, so it must stay on 127.0.0.1.
- mise hides a release from `latest` for a while after it is published (`minimum_release_age`), so a new opsdash is taken by changing the pinned number.
- Commands marked `<!-- confirm -->` in the file (stop, setup, phone install, Studio restart) ask first. Keep that mark on anything that stops work, downloads a lot or changes the phone.
- The terminals live in tmux sessions named `jarvis-*`. They outlive the page and `mise run stop`; `tmux kill-session -t <name>` ends one.
- Checked on 2026-12-26: the page loads, Run on `mise run tilt:status` printed the list in the browser, a connection claiming to come from another website gets 403 (tried on 7777, the same build), and `mise run stop` closed 7778 with the rest. The other buttons were not pressed.

## 1.12 The training check looks for a real training, cited as 147/1.12

- `scripts/training-running.sh` is the one check behind `mise run stop` and the Studio dropdowns. It matches a Python running `distill_piper.py train` or `export`, which is how `core/distill.py` starts them.
- Before, both looked for the word "piper" in any command, so an open log or a search for it blocked a stop with "a voice training seems to be running". That happened on 2026-12-26 during a restart of the owner's Mac.
- A refused `mise run stop` names the process, how long it has run, where to see it and the `kill` that ends it, so a wrong refusal has a way out.
- **If the way training is started changes, change this pattern too.** A miss would let a stop end hours of training.
- Checked on 2026-12-26 with stand-in processes: a command line like the real one (also with a space in the path) makes `mise run stop` refuse; a log viewer and a search that mention piper do not match. No real training was used.
