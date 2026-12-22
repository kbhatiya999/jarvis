# 8 · Architecture flaws (open register)

Back to [the overview](README.md). Opened 2026-12-22. Read from the code; an entry stays until we agree it is fixed or not a flaw.

**The rule we hold it to:** hexagonal architecture. The domain sits in the middle and depends on nothing. Databases, models, Android and the
screens are adapters that depend on the domain, through ports the domain defines.

## Open flaws

| # | Flaw | Evidence | Why it hurts | Status |
|---|---|---|---|---|
| A1 | **The domain is not protected at the core** | `core-coach`, where the rules live, depends on `freellm`, Ktor and cryptography, and holds `Neo4jClient`, `McpOAuth` and Gemini code. 91 of its files mention Gemini, 26 Neo4j | A vendor change reaches into the rules; the rules cannot be read or changed alone | Open |
| A2 | **No domain model of its own** | 35 of 100 files in `core-coach/.../memory` handle `JsonObject`; the vocabulary is strings in `Contract` | The shape of storage is the shape of the rules | Open |
| A3 | **The storage port leaks** | `GraphStore.run(statement, params: JsonObject, write)` takes Cypher. Callers write database queries | Not a port: swapping or faking the store means understanding Cypher | Open |
| A4 | **One object does everything** | `Memory.kt` is 2,345 lines, with about 350 `fun Memory.x` extensions in 19 files | No boundary between use cases; any part can touch any state | Open |
| A5 | **Screens reach inside** | 51 files in `app` call `Memory` or its settings directly. The new `OrbPanel` does too | No application layer; each screen repeats the rule | Open |
| A6 | **Speaking has no single way out** | The voice checks sit in `senses`, `cantSpeak`, `allowedNow` and `startTalkFromBackground` | One path gets missed: "Headphones only" does not hold reminders | Open |
| A7 | **Tests pin the text of the code** | 41 test files read source files as strings | Moving code to fix A1 to A5 fails tests although behaviour is the same | Open |

## What is already right

`NowPicker`, `Methodology` and `AttentionDetector` import no HTTP, database or vendor code. Ports exist (`Platform`, `KeyValueStore`,
`Scheduler`, `ProactiveHost`, `HandOffHost`). The work is to finish the boundary, not to start again.

## A direction to discuss (not agreed)

```text
  app (Compose, Android)   neo4j   gemini   freellm        adapters
            \                |       |        /
             application: use cases, and the ports they need
                              |
             domain: GTD, PARA, coaching rules, own types   (no Ktor, no JSON, no vendor)
```

First step would be a `domain` module with no dependencies, starting with `NowPicker` and its types. The compiler then keeps the boundary.

## Questions open with you

1. What counts as the domain: GTD, PARA and coaching only, or also the memory rules (what Gemini may write, what is private)?
