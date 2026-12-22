# Jarvis low level: what each setting changes

Drawn from the code on 2026-12-22 (commit `7b6167b`). The four living docs stay the source of truth for rules
([ARCHITECTURE](../ARCHITECTURE.md), [BEHAVIOR_SPEC](../BEHAVIOR_SPEC.md), [SCHEMA](../SCHEMA.md), [DECISIONS](../DECISIONS.md));
these pages are a map from a setting to the code. Nothing checks them against the code, so trust the code where they differ.

## Read in this order

| Page | What it answers |
|---|---|
| [1 · The parts](1-parts.md) | Which module and class does what, and how a talk, a wake-up and a write travel through them |
| [2 · Speaking and listening](2-speaking-and-listening.md) | Why Jarvis spoke, stayed quiet, or listened |
| [3 · Models and keys](3-models-and-keys.md) | Which model answers, and what it costs from the free limits |
| [4 · Memory and Gemini](4-memory-and-gemini.md) | Where your data goes and how Gemini is opened |
| [5 · Look, orbs and phone-only settings](5-look-and-phone.md) | Screen, voice engine, orbs, logs |
| [6 · Setting index](6-setting-index.md) | Every stored property and each function that reads or writes it (generated) |

"Macro" means what you notice. "Low level" means which function behaves differently.

## Found while tracing (read from the code, not tried on the phone)

1. **"Speak aloud: Notifications only" can still speak through headphones.** Its caption says Jarvis never speaks aloud. The flag for
   that, `SpeakAloud.aloudAtAll` in `SettingsMerged.kt`, is read nowhere. The one gate, `AndroidProactive.senses`, blocks only when
   there are **no** headphones and speaker speech is off.
2. **Persona coach sounds are switched off in code.** `MemorySettings.stageSound` is always `false`, so `CueAudio.play` returns at once.
3. **Only the first quiet range counts** for the values derived from quiet hours (evening time, ask hours, sleep length):
   `MergedChoices.quiet` takes `firstOrNull()`.
4. [ARCHITECTURE](../ARCHITECTURE.md) section 3 still describes the dock and top bar, which the orb replaced.
