# Stalled ideas: details to revisit later

Status: **written 2026-11-27, before the code was removed.** Two ideas are parked, not rejected: the **MCP bridge**
(Gemini app speaks through Jarvis) and the **SurrealDB person-model store**. This file holds enough to rebuild or
reconsider either one without the code.

Why parked: decision of 2026-11-27 ([00-spec.md](00-spec.md)): v3 uses **the Jarvis skill + Neo4j**, with **no
bridge**. When a powerful model is needed, the app hands the request to the skill in the Gemini app, unless the
"powerful models" toggle runs everything in the Android client. The bridge was already on hold since 2026-11-25.

Attachments in [stalled-ideas/](stalled-ideas/):

| File | What it is |
|---|---|
| [bridge-ngrok-uncommitted.patch](stalled-ideas/bridge-ngrok-uncommitted.patch) | The working-tree changes that were never committed (ngrok tunnel wiring, SurrealDB env vars). It **also** contains unrelated removals of the otterwiki / gitit / gitea / forgejo / leafwiki Tilt tasks; ignore those hunks if you reapply it |
| [cloud-setup/cloud-setup.md](stalled-ideas/cloud-setup/cloud-setup.md) | The contributor guide for Cloudflare, SurrealDB Cloud and ngrok, with its 13 screenshots in `cloud-setup/images/` |

**Getting the removed code back.** The bridge was committed in `2e38318` ("Gemini bridge") and is still in history.
Examples (nothing here depends on this folder):

```bash
git show 0bffda2:bridge/src/bridge.js          # any file, as of the last commit
git checkout 0bffda2 -- bridge scripts/bridge-check.sh scripts/bridge-configure.sh scripts/bridge-deploy.sh \
  scripts/bridge-logs.sh scripts/bridge-serve.sh scripts/bridge-setup.sh scripts/cloudflare.sh \
  .github/workflows/bridge-deploy.yml app/src/main/java/com/kbhatiya999/jarvis/GeminiScreen.kt
```

---

## Part 1. The MCP bridge

### 1.1 What it was for

Let the **Gemini app** (the user's own, with their connectors) do a long task, then **speak the result through the
phone's Jarvis**. Gemini called one MCP tool, `tell_jarvis`; the bridge forwarded the text, end-to-end encrypted, to
Jarvis, which said it aloud as a message from a contact named "Gemini". It was the *return channel* from Gemini to
the phone. Without it, results of a handed-off task live only in Gemini and in the Neo4j graph (v3 relies on the
graph as the sync point: [03-android-thin-client.md](03-android-thin-client.md)).

### 1.2 Architecture

```
Gemini app (Connectors > + Custom)          Cloudflare Worker (stateless)              ntfy.sh            Phone
   |  POST https://<bridge>/mcp/<token>        |                                          |                 |
   |  JSON-RPC: initialize / tools/list /      |  parse token -> {to, from, key}          |                 |
   |  tools/call tell_jarvis {text}  --------> |  encrypt text for Jarvis (ECDH+HKDF+GCM) |                 |
   |                                           |  POST ntfy.sh/<jarvis topic>  ---------> |  stream/poll -> |  decrypt, say aloud
   | <-- "Delivered. Jarvis will say it." ---  |                                          |                 |
```

- **Stateless.** Nothing stored on the bridge. The link `https://<bridge>/mcp/<token>` carries everything.
- **Token** = `base64url(JSON {v:1, to, from, k})`: `to` = the user's Jarvis address, `from` = a fresh detached
  address for the bridge, `k` = that detached identity's **private key** (PKCS#8 DER, base64url). Anyone with the link
  can make Jarvis speak as "Gemini". "New link" removes the Gemini contact, which kills the old link at once.
- **Address** = `jarvis:<topic>.<public key SPKI DER base64url>`; topic matches `jv_[A-Za-z0-9_-]{16,40}`.
- **Message crypto** (same as Jarvis-to-Jarvis messaging, `core/Identity.kt`): ECDH P-256 shared secret -> HKDF-SHA256
  (salt 32 zero bytes, info `jarvis-message-v1`) -> AES-256-GCM, 12-byte random IV, AAD = `"<from address>><to topic>"`.
  Envelope `{v:1, from, iv, ct}`; payload `{name:"Gemini", text, t}`; text cut to **1500 UTF-8 bytes** (ntfy turns
  bodies over 4096 bytes into attachments Jarvis cannot read).
- **Relay**: `https://ntfy.sh`, keeps messages ~12 h; Jarvis holds a live stream or polls.
- **MCP surface**: hand-written JSON-RPC over HTTP POST. `initialize` (protocol versions `2025-06-18`, `2025-03-26`,
  `2024-11-05`), `ping`, `tools/list`, `tools/call`. Notifications get 202. GET -> 405, DELETE -> 204, bad token -> 404.
  One tool, `tell_jarvis {text, request_id?}`, with a description telling Gemini to write 1 to 3 plain spoken sentences.
- **Logging**: only "tell_jarvis sent" / "failed"; never text or tokens.
- **Runs anywhere** that has `fetch`, `Request/Response` and WebCrypto: Cloudflare Workers (default), Node 20+
  (`src/node.js`), Docker (`node:24-alpine`, port 8787), Deno, Bun.

### 1.3 Files that existed

| Path | Role |
|---|---|
| `bridge/src/bridge.js` (223 lines) | the whole server: `handle(request)` |
| `bridge/src/cloudflare.js`, `node.js`, `Dockerfile`, `wrangler.toml`, `package.json` | entry points and config (`name = "jarvis-bridge"`, `compatibility_date = "2026-10-01"`, `workers_dev = true`) |
| `bridge/test/*` | 10 tests (protocol versions, notifications, tool list, encrypted delivery, relay failure, bad input, token round-trip, UTF-8 cut) and `make-fixture.js` which writes the Kotlin test fixture |
| `shared/.../core/GeminiBridge.kt` | pairing: makes the detached identity, adds contact "Gemini", builds the link; `GEM_INSTRUCTION` text |
| `shared/.../core/Relay.kt` `Inbox.deliver` | the `isBridge` branch that says Gemini messages aloud |
| `shared/.../core/Tools.kt` | refuses `send_message` to the bridge contact (it cannot receive) |
| `shared/.../androidUnitTest/.../BridgeTest.kt`, `WireFormatTest.kt`, `resources/bridge-fixture.json` | cross-language check that Kotlin decrypts what JS encrypts |
| `app/.../GeminiScreen.kt`, `MainActivity.kt` menu item "Connect Gemini" | Settings > Connect Gemini UI (copy link, new link, disconnect, custom bridge address) |
| `app/build.gradle.kts`, `scripts/build.sh` | `BuildConfig.BRIDGE_URL` from env `BRIDGE_URL` (via fnox) |
| `ios/Jarvis/Views.swift` `GeminiView`, `CheckIn.swift`, `JarvisApp.swift`, `ios/project.yml` `JARVIS_BRIDGE_URL`, `scripts/ios-build.sh` | the iOS twin |
| `scripts/bridge-*.sh`, `scripts/cloudflare.sh` | setup, check, deploy, serve (dev / tunnel), logs |
| `.github/workflows/bridge-deploy.yml` | manual deploy on GitHub |
| `mise.toml`, `Tiltfile`, `fnox.toml` | tools (`node`, `npm:wrangler`, `http:ngrok`), `tilt:bridge-*` tasks, env vars |

**What was left in place on 2026-11-27** (because AGENTS.md says iOS is on hold and the iOS Swift code calls
`jarvis.bridge`): `GeminiBridge.kt`, the `Inbox`/`Tools` bridge branches, `BridgeTest.kt`, `WireFormatTest.kt` and the
fixture, plus the iOS files. These are dead on Android. Removing them needs the iOS views edited too; decide when the
iOS hold is lifted or the shared bridge is dropped deliberately. See the open questions in [00-spec.md](00-spec.md).

`shared/src/androidUnitTest/resources/bridge-fixture.json` is a static file now: its generator,
`bridge/test/make-fixture.js`, was removed with the folder. To regenerate it (only if the wire format changes), restore
`bridge/` from history first. Checks run after the removal: `:app:compileDebugKotlin` and `mise run tilt:test` both pass.

### 1.4 Commands that existed (all via mise; never raw tilt)

`tilt:bridge-setup` (once: Cloudflare token to `fnox.local.toml`), `tilt:bridge-check`, `tilt:bridge-test`,
`tilt:bridge-dev` (local, http://localhost:8787, `/health`), `tilt:bridge-tunnel` (ngrok on a reserved domain),
`tilt:bridge-deploy` (tests, `wrangler deploy`, checks `/health`, saves `BRIDGE_URL`), `tilt:bridge-deploy-ci`,
`tilt:bridge-logs` (`wrangler tail`).

### 1.5 Setup recipe, to redo it

1. **Cloudflare** (free, no card): sign up; create an API token from the **Edit Cloudflare Workers** template for your
   account; register a `workers.dev` name. The bridge lands at `https://jarvis-bridge.<name>.workers.dev`.
   Needs `CLOUDFLARE_API_TOKEN` (secret), `CLOUDFLARE_ACCOUNT_ID`, then `BRIDGE_URL`. Free tier: 100k requests/day.
2. **Deploy**: `wrangler deploy` from `bridge/` (tests first); poll `/health` until it answers (a new workers.dev
   address can take seconds).
3. **ngrok** (dev only, to test the real Gemini against a local bridge): free account (verify the email), copy the
   authtoken and your free static dev domain; run `ngrok http --url https://<domain> 8787`. Needs `NGROK_AUTHTOKEN`
   (secret), `NGROK_DOMAIN`. mise fetched the binary through the `http:ngrok` backend (URLs for macos-arm64/x64,
   linux-x64/arm64 on `bin.equinox.io`, version 3). Free: one permanent domain, one tunnel at a time.
4. **In the app**: Settings > Connect Gemini > copy link. **In Gemini**: Settings > Connectors > + Custom > paste the
   link as MCP Server URL > leave Client ID / secret empty > Next. Optionally save `GEM_INSTRUCTION` in a Gem: "When you
   finish a task I started from Jarvis, or when I ask you to tell Jarvis something, call tell_jarvis with a short
   summary written to be spoken: one to three plain sentences, no markdown or links."
5. **Test**: ask Gemini "Tell my Jarvis hello"; Active mode must be on to hear it.

Secrets rule that applied: every real token goes only in `fnox.local.toml` (gitignored).

### 1.6 Known limits and open points

- Needs Active mode on to speak the result; iOS only receives while open (background polling is up to iOS).
- No OAuth: the secret URL is the credential. Planned later: OAuth instead of the secret URL.
- Only one tool; no way for Gemini to *read* Jarvis state through it (the Neo4j connector does that now).
- Cloud accounts and a deployed Worker were never fully set up (setup was on hold at the ngrok step).

### 1.7 Why we might revisit

- A **spoken result** on the phone when a Gemini task finishes (the one thing the graph cannot do: the graph
  has the result but does not wake the phone). Cheaper alternative to test first: Jarvis polls the graph for new
  Events/Moves written by the skill, or the skill writes a `pending speech` node the app speaks.
- Hands-free "Hey Google, use the jarvis skill" flows that need a push back.
- Revisit trigger: the router hands off often and the user asks "tell me when it's done".

---

## Part 2. SurrealDB person-model store

### 2.1 What it was meant to be

The person model's store in the **original Jarvis plan** (`.scratch/core-architecture.md`, now summarised in
`.scratch/notes.md` section 2): **SurrealDB Cloud, Earth Free tier**, using its **Agent Memory** use case: graph +
vector + keyword recall + job tables, serverless on the Cloudflare network (~10 GB, scales to zero and keeps the data).
Embeddings: `@cf/baai/bge-m3` (1024-dim) on Cloudflare Workers AI, called from the bridge Worker. A version bump on
the server would invalidate the phone cache. Heavy reflection was to be offloaded to the user's Gemini app through the
bridge (copy-paste prompt, DB-backed job tools).

### 2.2 State when parked

- **Never wired into code.** Only env declarations existed in `fnox.toml` ("Provisional until a slice wires the
  client") and the setup guide. No client, no schema, no data.
- Env vars: `SURREAL_URL` (the instance endpoint, wss or https), `SURREAL_NS` (default `jarvis`), `SURREAL_DB` (default
  `person`), `SURREAL_TOKEN` (secret API key). They were in the uncommitted patch, never in a commit.
- Setup recipe (screens in `stalled-ideas/cloud-setup/images/`): app.surrealdb.com > Start free > sign in > "What are you
  looking for?" choose **Agent Memory** > name the organisation > Deploy a context (e.g. `jarvis`, default region,
  **Earth (Free)**) > copy the URL from the context dashboard > API keys > Create key (secret shown once).

### 2.3 What replaced it

The memory graph runs on **Neo4j AuraDB Free** (instance `customAiMemory`) via the **Jarvis Memory** MCP connector, and
the schema targets Neo4j ([../schema/01-model.md](../schema/01-model.md)). The `port` subcommand of the Claude
skill `jarvis-memory` was meant to map the verified Neo4j labels/edges to SurrealDB once the freeze criteria were met; it
was never run. Handover notes: `~/Downloads/handoff.md`, `~/Downloads/jarvis-memory-SKILL.md`.

### 2.4 Why we might revisit

- **Vector recall on-device or server-side:** Aura Free's vector support was "to check first"; Gemini cannot embed.
  If Neo4j vectors are unavailable or too limited, SurrealDB's combined graph + vector store is the fallback.
- **Embedded or offline use:** SurrealDB can run embedded; Neo4j Aura needs the network (see the thin client's
  degraded-mode rules).
- **Single store for jobs/queue** if the Gemini hand-off ever needs durable jobs.
- Cost of switching later: the D′.1 query catalogue (81 templates) is Cypher; a port means rewriting it in SurrealQL.

### 2.5 Related parked items (from `.scratch/notes.md`)

- In-app calls between Jarvis users with a cloned-voice "autopilot"; group channels over ntfy.
- A user-visible, editable prompt (persona + extra instructions + read-only full prompt; serves charter line U3).
- Embedding model choice `@cf/baai/bge-m3` (1024-dim) on Workers AI (depends on Cloudflare, so tied to the bridge
  Worker; would need another host if the Worker goes).
- Ledger (phase 2): `Transaction` rows, EMI instalments materialised (gap G15).
