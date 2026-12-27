# 13 · App-wide switches, such as Payment mode

**Decided 2026-12-27:** [ADR-045](../DECISIONS.md). The page below is the record of the discussion.

Back to [the overview](README.md). Written 2026-12-22 for discussion. agy mapped it; the points marked "checked" were confirmed in code.

## Today

There is **no central mechanism** (checked). `AndroidPlatform.payment` is a global flag, and each feature has to remember to read it.
agy counted 74 checks in 22 files. A new feature obeys only if its author thinks of it, and no rule or compiler catches the miss.

| Switch at this level | Stops |
|---|---|
| Payment mode | Listening, speaking, notices, screen reading |
| Quiet | Sounds and unasked speech |
| Listening off / Active / Hyper | The microphone and waking |
| Setup gate | The app, until permissions are on |
| Inbox wall (always on) | Direct writes to memory |
| Model limit, or no API key | Model calls |

**Where Payment mode is not checked** (checked): the quarter-hour background job still flushes writes, refreshes memory, tests models and
polls the relay; sharing text into Jarvis and replying from a notification are still accepted. I found no case where it listens.

## The pattern proposed

- The domain names **capabilities**: microphone, speaker, notify, read screen, network in background, call a model, write memory.
- A **mode** says which capabilities it takes away. Several modes add up.
- Each capability is used through **one port**, and the port asks. Features never check flags.
- A new feature is covered because it cannot reach the microphone or notifications any other way. That is only true once the raw Android
  calls sit in a module features cannot import (step D7).

Payment mode and Quiet are modes. The speaking and routing policies (pages 10, 11) decide **inside** what the modes leave open.

**Smallest first step:** microphone and notifications behind their ports, with Payment mode and Quiet.
