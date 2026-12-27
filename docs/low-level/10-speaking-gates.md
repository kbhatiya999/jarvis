# 10 · Why there are so many checks before Jarvis speaks

**Decided 2026-12-27:** [ADR-045](../DECISIONS.md). The page below is the record of the discussion.

Back to [the overview](README.md). Written 2026-12-22 for discussion. agy mapped 35 places that decide whether Jarvis may sound, speak or
notify; the points below marked "checked" were confirmed in the code. None of this was tried on the phone.

## The cause (checked)

Since 86/2.1 (2026-12-14) the rule is **ask first**: `ActiveModeService.speak` returns `false` for anything Jarvis starts itself and for
timed reminders, so they arrive as notifications. The rule was added as one early return on top of the old voice checks, which stayed.
So much of the checking behind it can no longer run, and the paths around it were missed. That is the patch smell.

## What still goes wrong

| Problem | Checked |
|---|---|
| With active mode's service stopped, `startTalkFromBackground` can still start a spoken talk, against "ask first" | Yes |
| That path never reads `voiceOk`, so a private item can be said aloud | Yes |
| `VoiceEditOps` allows a private item on headphones even when you chose "never aloud" | Yes |
| Incoming messages and app-opened talks ignore "Headphones only" | Yes |
| `A11yReminders` uses its own fixed quiet time, 22:30 to 07:00, not yours | Yes |
| The "changes ready" notice skips the shared gate (`admit`) | Yes |
| Chimes, stage sounds and coach lines each check a different set of conditions | Reported |

## The pattern proposed

- **One policy, in the domain:** a pure function from (what wants out, the phone's signals, your choices, what was already sent) to one
  decision with its reason: voice, sound, notify, defer or nothing.
- **One way out:** speaking, chimes and talk sessions accept only that decision, so a new path cannot skip it.
- Payment mode's microphone switch-off, turn-taking timers and Android permission checks stay outside it.

`SpeakPolicy` is already half of this. It is bypassed because it is tied to the ledger and memory types.

## Order

1. Remove what "ask first" made dead. **Needs your yes.** Less to unify.
2. Close the privacy and background-talk holes.
3. Write the one policy from what is left, then send every path through it.
