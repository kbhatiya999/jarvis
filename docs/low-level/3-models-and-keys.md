# 3 · Models and keys

Back to [the overview](README.md). Screens: Settings › More › Models & keys (`ModelsScreen`).

```mermaid
flowchart TD
  r["request"] --> w{"inbox wall up?<br/>(default yes)"}
  w -- yes --> pool["fixed free pool order:<br/>Gemini, then Groq<br/>FreeRouter"]
  w -- no --> pw{"Run everything on this phone?"}
  pw -- yes --> all["every provider with a key"]
  pw -- no --> gm["Gemini only"]
  all & gm --> rank["ticked models, ranked<br/>by ModelRanker (pin first)"]
  pool & rank --> run["call"]
  run -- limit hit --> rot["rotateKey: next key of that provider"]
  run --> out["noteModelOutcome: health, rests, free count"]
  out --> rank
```

| Setting | Stored | Macro | Low level |
|---|---|---|---|
| **API keys** (several per provider) | `keys_<provider>`, `activekey_<provider>`, secrets `acct_key_*` | More keys from more accounts means fewer "limit reached" stops | `addKey`, `useKey`, `rotateKey`; a Gemini key in use also becomes the voice key (`setGeminiKey`) |
| **Same account as** | `kgrp_*` | Keys of one account are not rotated to | `keyGroup` |
| **Run everything on this phone** (locked by a code) | `powerful`, `power_unlocked` | Deeper answers and a night sort. It no longer decides which providers may answer ([page 11](11-decision-gates.md)) | `briefNow`, `nightSortAt` (2:30), `routeInput.toggle` when there is no Groq key |
| Inbox wall | in code, default on | The app only captures; only Gemini writes memory structure | `Memory.wall`: changes the provider set, the model order and which writes are allowed |
| **Allowed models** (quick / deep) | `chosen_LIGHT`, `chosen_HEAVY` | Which models may answer | `chosen`, `ranked`. With the wall up the pool's order is used instead |
| **Pin** | `pin_<class>` | That model is tried first | `setPinned` → `ModelRanker.order` |
| **My own model name** | `custom_<provider>` | Adds it to the list | `ModelCatalog.listed` |
| **Let provider see private notes** | `allow_private_<provider>` | Off: that provider never gets `private` items (`vault` never) | `allowPrivate`, checked before prompts are built |
| (learned) free allowance | `free_cap`, `free_used`, `free_until` | Background work stops at half of OpenRouter's daily allowance | `freeBlockedUntil`, `freeReserve` |
| (learned) Gemini pause | `gemini_quota_until` | Gemini is skipped until the limit lifts | `quotaHit`; `SpeakPolicy.Limits.quotaUntilMs` |

Every function for each property: [setting index](6-setting-index.md).
