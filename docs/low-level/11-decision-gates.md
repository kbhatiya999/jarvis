# 11 · Decisions have no shape: "Run everything on this phone" and the rest

**Decided 2026-12-27:** [ADR-045](../DECISIONS.md). The page below is the record of the discussion.

Back to [the overview](README.md). Written 2026-12-22 for discussion. agy mapped it; the facts below were checked in the code, not tried
on the phone. The speaking half is [page 10](10-speaking-gates.md).

## What the switch really does now

The inbox wall is always on (`inboxWall = true`, not saved, no screen). Behind it, `usableProviders` ignores the switch: Gemini, Groq,
OpenRouter and NVIDIA may answer whenever there is a key. What still depends on the switch:

- `briefNow` asks a deeper model, and `nightSortAt` plans a night sort.
- With no Groq key, `CaptureOps.input` uses it to decide between answering here and handing off.
- A caption says "powerful models on".
- The Allowed models screen still hides the other providers when it is off, which is not what happens.

So its name promises more than it does.

## The cause

Each caller reads flags and decides for itself. `powerful`, `inboxWall`, `offloadFirst` and the keys are combined differently in
`Memory`, `CaptureOps`, `QueueOps`, `WakePlanOps` and `ModelsScreen`. About 67 lines branch on the wall. `offloadFirst` and
`inboxWall` can only be `false` in tests (27 test files set them), so those branches never run in the app.

## The pattern proposed

**Callers ask; only a policy reads the settings.**

1. One snapshot of the inputs (settings, keys, limits, signals), built by an adapter.
2. A policy in the domain: an ordered list of small rules. It returns a typed decision **with its reason**.
3. Callers act on the decision. They never see the flags.

Two shapes are enough. A **choice** (run here, hand off, wait; speak, notify, drop): the first rule with an answer wins. A **filter**
(which providers may answer): each rule takes options away. A new rule is one function added to one list.

Not proposed: a rule language, a registry or priority numbers. The write wall stays where it is, at the storage port: it enforces, it
does not decide.

## Order

1. Remove the branches that cannot run. **Needs your yes**, and their tests with them.
2. Write the routing policy and point every caller at it.
3. Do speaking the same way (page 10).
