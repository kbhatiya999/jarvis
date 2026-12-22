# 5 · Look, orbs and phone-only settings

Back to [the overview](README.md). These are Android preferences, outside the two settings classes.

| Setting | Stored (prefs file · key) | Macro | Low level |
|---|---|---|---|
| **Martin James voice** | `jarvis_voice` · `martin_voice` | Jarvis's own local voice instead of the phone's | `Speaker.selectedBackend` |
| **Voice engine** | `jarvis_voice` · `martin_voice_mode` | Small and fast, or converted and slow | `DirectVoice` or `MartinVoice`; falls back to `SystemVoice` |
| **Theme** | `jarvis_theme` | Colours | `ThemeStore`; a persona plugin's theme can override |
| **Stage motion** | `jarvis_memory` · `stage_motion` | Full, reduced or still persona | `StageEnvironment` |
| **Persona plugin** | `jarvis_memory` · `active_persona_plugin_id` | Who is on the stage and how lines sound | `PersonaPacks`, `LivingShell`, `Tools` |
| **Every day list** | `jarvis_essentials` · `ids` | Which settings show on the first page | `EssentialsStore` |
| **Orb positions and orbit** | `orb` · `spot_*`, `mode_*`, `orbit_*` | Where the two orbs and the line sit | `OrbSpot`, `ThumbOrbLayer`, `ModeOrb` |
| Weekly review step, "Plan tomorrow?", recent folders | `orb` | Resumes where you were | `ReviewStepper`, `CalendarPane`, `ThumbPages` |
| Log detail | `jarvis_log` · `level` | How much Logs keeps | `AppLog` |

## The orbs

```mermaid
flowchart TD
  o["Main orb"] -->|tap| talk["talk"]
  o -->|double tap| s["search"]
  o -->|hold 0.45 s| cap["capture"]
  o -->|hold 1.2 s, drag| mv["move the orb"]
  o -->|slide up| arc["verbs outside, places inside"]
  o -->|slide down| back["back"]
  o -->|slide sideways| along["next day, page or step"]
  arc -->|let go on X or on nothing| no["cancel"]
  sw["Show all switch"] -->|tap| panel["panel: every verb and daily setting"]
  m["Second orb"] -->|tap| card["quiet · listening · payment mode"]
  card --> q["QuietMode, ActiveSwitch, PaymentDialog"]
```

Code: `living/ThumbOrb.kt`, `living/ModeOrb.kt`, `living/OrbPanel.kt`, verbs and places in `LivingShell.kt` (`orbSectors`).
