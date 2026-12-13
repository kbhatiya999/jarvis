# Plan 75: Persona Engine Foundation (Persona plugins, stage immersion, VIP Super-Coach handoff)

Written after the code (baseline checkpoint before the multi-module restructure, plan 76). Where this page and the code disagree, the code wins and this page is fixed.

## 75/1.1 Persona plugin contract and registry

> Since plan 76 (`76/2.1`) these two files live in the `core-persona` module, not in `shared/`; the package names are unchanged.

- **`core/persona/PersonaPlugin.kt`:** `PersonaPlugin` (id, displayName, badgeLabel, subtitle, voiceTriggers, theme, photo, audio, gifs, uiCopy, prompt, seedVideoNotes, builtIn), the spec types (`PersonaThemeSpec`, `PersonaPhotoSpec`, `PersonaAudioSpec`, `PersonaGifSpec`, `PersonaUiCopySpec`, `PersonaPromptSpec`, `VideoClipNote`), `PersonaGifPurpose` (six purposes: `wake_greeting`, `celebration_done`, `urgency_nudge`, `focus_rehearsal`, `calm_recovery`, `random_stage`), `VideoClipFocus`, `PersonaImportResult`, and `PersonaPluginRegistry` (ids `default` and `mj`, JSON pack parsing, name/phrase matching, switch-command matching, activation confirmation). Pure `commonMain`, no Android APIs, so the iOS targets still compile.
- Built-in plugins: `default` (the standard Jarvis) and `mj` (Michael Jackson, "MJ MODE"). Imported packs are JSON, at most 12 stored.

## 75/1.2 Active persona, switching, theme override

- **`core/memory/MemorySettings.kt`:** `activePersonaPluginId` (default `default`), `personaPluginPacks()`, `addPersonaPluginPack`, `removePersonaPluginPack` (removing the active pack falls back to `default`), `activePersonaPlugin()`, per-plugin SAF folders for photos, audio and GIFs, per-plugin audio trim (`personaAudioTrim`, `setPersonaAudioTrim`), and video notes (`personaVideoNotes`, `addPersonaVideoNote`, `removePersonaVideoNote`, at most 30 saved).
- **Voice and text switching:** `core/Tools.kt` adds the `set_persona_plugin` tool (`SET_PERSONA_PLUGIN`); `core/memory/Memory.kt` (`askNow`) matches typed switch commands on-device (no capture queued, answers `Answer.Replied`).
- **Live theme:** `core/Jarvis.kt` exposes `onPersonaPluginChanged`; `app/AndroidPlatform.kt` hooks it to `ThemeStore.applyPersonaTheme`; `app/Theme.kt` applies the persona theme as an override without overwriting the user's base theme choice.

## 75/1.3 VIP Super-Coach to Operational Coach handoff (prompt only)

- **`core/Prompts.kt` (`Prompts.personaInjection`):** when a non-default plugin has a prompt spec, the turn opens in 2-3 sentences as the persona ("VIP Super Coach") and then hands over to the Operational Jarvis Coach for crisp GTD/PARA next actions, cutoffs and schedules. Node codes (`TASK-xx`, `PROJECT-xx`, `ROUTINE-xx`) and verbatim `[said]` quotes stay untouched. The Super-Coach is a prompt structure plus UI chips, not a separate engine; it must never change what the Operational Coach picks.

## 75/2.1 Media vaults (runtime-fetched, nothing bundled)

> Changed by 84/9.7: nothing is fetched or cached any more, and the video vault and its clip notes screen are gone. The vaults read the user's
> own folders and imported packs only.

- **`app/PersonaPhotoRotator.kt`:** SAF folder first, then Wikimedia Commons (`filetype:bitmap`); cache `cache/persona_photos/<id>`, at most 12 files, 512 px.
- **`app/PersonaGifVault.kt`:** Wikimedia `filetype:gif` per purpose bucket plus SAF GIF folders; cache `cache/persona_gifs/<id>/<purpose>`, at most 5 per bucket, 4 MB each; animates through `ImageDecoder`, only when Battery Saver and low-RAM are off.
- **`app/PersonaAudioVault.kt`:** Internet Archive and Wikimedia audio, SAF audio folder with trim, TTS fallback; cache `cache/persona_audio/<id>`, at most 10 clips.
- **The video vault (removed in 84/9.7):** Internet Archive and Wikimedia video search for `VideoClipNote` targets; no cache.
- All four use the `JarvisAndroidApp/1.0` user agent. `assets/` holds no persona files yet (plan 77 adds bundled packs).

## 75/2.2 Screens

- **`app/PersonaPluginsScreen.kt`:** the Persona plugins settings page (reached from Settings or the "MJ MODE" pill; `vm.screen == "persona-plugins"` in `app/MainActivity.kt`) with persona list, stage visuals, audio vault and trim, and GIF vault controls. `PersonaTopBarBadge` is the avatar plus badge pill on Now, Review, Structure (ParaScreen (removed in 84/9.1)) and Chat.
- **Stage cards:** Now ("Showtime Ready" with Play quote and Stage alert), Chat ("MJ MODE" card with Hide stage and Shuffle GIF), Review ("Man in the Mirror" banner), and persona area copy on Structure; all hidden for the `default` plugin.
- **`app/QueueSheet.kt`:** the queue action label comes from the plugin (`uiCopy.queueActionLabel`, "Cueing..." while working), default "Process". The strip's urgency levels are unchanged here.
- **`app/SettingsScreen.kt`:** a "Persona plugins" row; `SettingsLayoutGuardTest` updated for the new page and row.

## 75/2.3 Stage Alert (lock screen)

- **`app/FullScreenPersonaAlertActivity.kt`:** shown over the lock screen (`showWhenLocked`, `turnScreenOn`, excluded from recents) with a purpose-matched GIF, title and text.
- **`app/AndroidProactive.kt`:** `notify(...)` takes `allowFullScreenStage` and an optional `explicitPurpose`; for a non-default plugin it adds a full-screen intent and alarm category; `inferStagePurpose` maps words (deadline, cutoff, overdue, due, morning, wake, done) to a gif purpose; the talk notification is the only caller that allows the full-screen stage.
- **`app/AndroidManifest.xml`:** `USE_FULL_SCREEN_INTENT` and the activity entry.

## 75/3.1 Tests and traps

- **Tests:** persona registry tests were added in `76/2.1` (`PersonaPluginRegistryTest` in `core-persona`). Still untested: `Prompts.personaInjection`, the media vaults, the screens and the Stage Alert.
- **Trap, captions:** the Persona plugins photo caption shows the raw Wikimedia file title (for example "George H W Bush with Michael Jacks"), which can name another person; plan 77 requires a curated caption and focus point per photo.
- **Trap, empty media:** a fresh install has no photos, GIFs or clips until fetched; the 2026-12-12 phone audit saw 11 photos, 0 audio clips and 0 Wake GIFs cached.
- **Trap, duplicated persona UI:** each screen draws its own persona piece; plan 76 replaces that with one shell-owned persona slot.
