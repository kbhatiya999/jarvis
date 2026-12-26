# Jarvis runbook

The everyday commands, each with a Run button and a real terminal beside it: http://127.0.0.1:7778 while Jarvis is running. On GitHub it is an ordinary page. All long work also shows on the [Tilt page](http://localhost:10897).

## Start and stop

What is on, and how each step last went:

```bash
mise run tilt:status
```

Start everything that isn't up yet. It restarts nothing:

```bash
mise run serve
```

Stop everything Jarvis runs, this page too. It refuses while a voice training runs:

<!-- confirm -->
```bash
mise run stop
```

First time on a machine, or after new tools were added. It can download a lot:

<!-- confirm -->
```bash
mise run setup
```

## Check and build the app

Run the unit tests:

```bash
mise run tilt:test
```

Build the signed APK. This is also the "does it compile" check:

```bash
mise run tilt:build
```

Look for code problems:

```bash
mise run tilt:lint
```

## Phone

Connect to the paired phone over Wi-Fi:

```bash
mise run tilt:phone-connect
```

Build and install on the connected phone. It replaces the Jarvis that is on it:

<!-- confirm -->
```bash
mise run tilt:install
```

What Jarvis on the phone has been doing:

```bash
mise run tilt:phone-logs
```

## Voice workshop

Start it if it is off, then open http://127.0.0.1:7860:

```bash
mise run tilt:studio
```

Its log:

```bash
mise run tilt:logs studio
```

Restart it with the current code. This ends anything it is doing, a voice training too:

<!-- confirm -->
```bash
mise run tilt:studio-restart
```

Who may open it (only you, a password page for listeners, your Wi-Fi, or a public link) is the dropdown on the [Studio's Tilt page](http://localhost:10897/r/studio/overview).

## Notes

Browse every note in this repo at http://localhost:4567. Start the notes wiki if it is off:

```bash
mise run tilt:gollum
```

## All commands

```bash
mise tasks
```
