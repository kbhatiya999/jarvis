# 4 · Memory and Gemini

Back to [the overview](README.md). Screens: Settings › Memory & data, and Gemini & accounts.

```mermaid
flowchart LR
  subgraph phone
    cfg["connectionMode, mcpUrl or neo4jUrl"] --> ok{"neo4jConfigured"}
    ok --> tested{"graphConnected, graphReady"}
    tested --> sync["refresh working set,<br/>send queued changes"]
    ho["hand over"] --> br{"Open Gemini in the browser?"}
  end
  sync --> neo[("Neo4j")]
  br -- yes --> web["Gemini web as googleEmail"]
  br -- no --> gapp["Gemini app, its own account"]
  web & gapp --> fill["Fill Gemini for me:<br/>paste · type · send"]
  fill --> neo
```

## Connection

| Setting | Stored | Macro | Low level |
|---|---|---|---|
| **Sign-in way** | `conn_mode` | Google-style sign-in, or a password | Changing it forgets the last database checks (`forgetGraphChecks`) |
| **Aura MCP address** | `mcp_url` | Which database, for phone and Gemini connector | A new address signs you out |
| **Neo4j address, user, database, password** | `neo4j_*` (password encrypted) | Same, for the password way | `connection()` → `Neo4jClient` |
| (results) | `graph_connected`, `graph_ready`, `graph_layout`, `schema_version` | Until ready, nothing syncs and there are no proactive talks | `graphReady` is checked at the top of most read and write paths |

## Gemini

| Setting | Stored | Macro | Low level |
|---|---|---|---|
| **Google accounts** | `google_email`, `google_emails` | Gemini and AI Studio pages open as that user | `webEmail`, `keyPage`; never sent to a model |
| **Fill Gemini for me** (experimental) | `gemini_fill` | You paste, it types, or it types and sends | `GeminiHandOff`; needs the accessibility helper |
| **Open Gemini in the browser** | `handoff_in_browser` | On: web, as your email. Off: the app's account | `GeminiHandOff`, `VoiceToolsOps`, `AttentionOps` |
| Skill, connector, test | `skill_added`, `connector_added`, `gemini_tested`, `skill_pending_verify` | What setup still asks for; "added" also enables hand-over without a database | `GeminiSkillState`, `PreflightUi`, `SetupOps` |
| Batch size for hand-over | not saved, default 100 (`handoverBatchSize`) | How much goes to Gemini at once | `HandoverPane`, `Memory` |

## Privacy and account records

| Setting | Stored | Macro | Low level |
|---|---|---|---|
| **Keep talk recordings** | `keep_talk_recordings` | Mic audio kept 30 days on the phone | `AndroidTalkAudio`; never uploaded to Neo4j |
| Finish-setup gate | `setup_gate` | A page blocks the app while a required permission is off | `MainActivity.onCreate` → `setupGateMissing` |
| Wake when opened | `wake_active_on_open` | Opening the app starts Active mode | `MainActivity.onResume` |
| **Payment mode** | `payment_mode`, `payment_until` and saved listening | Jarvis listens, posts and draws nothing | `PaymentSwitch`; `AndroidPlatform.payment` is checked by services, receivers and the mic |
