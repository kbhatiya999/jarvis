# 18. Connector and skill: each its own section in Settings

This page is the handover for one numbered plan. Every change has a number **x.y** and a heading below; a change is cited as `18/x.y` in commit messages, tests and the other handover pages it touches (rule in [AGENTS.md](../../AGENTS.md)).

Finding that drives it (owner, 2026-12-01): the Gemini connector and the Gemini skill were set up inside Settings, Gemini app (with the hand-off switches and links), and only summarised on Accounts. The owner wants a separate section for the connector setup and a separate one for the skill setup.

## Step 1: handover

### 1.1 Placeholders
This page and its README row, created before any code.

## Step 2: two sections

### 2.1 Settings gets a Gemini connector section and a Gemini skill section
Settings now reads: Essentials, Accounts, Jarvis, **Models and memory** (Models, Memory), **Gemini connector**, **Gemini skill**, **Gemini app**, People & language, Appearance, Help. The connector row opens screen `gemini-connector` and the skill row `gemini-skill`, both in `GeminiSetupScreens.kt` (routed in `MainActivity`). The connector page: state chip, the address to paste (`settings.mcpUrl`) and the name (`GeminiSkill.CONNECTOR_NAME`) as copy blocks, the Connectors link, the Always-allow hint, "I have added it" (flips `connectorAdded`; the app cannot see Gemini), a link to the picture wizard (Setup) and to Accounts. The skill page: state (not added, older than this app's `SkillText.SKILL_VERSION`, current) with the last test and "Run test", the name, description and instructions as copy blocks, the Skills link, update steps, "I have added it" (flips `skillAdded`), and a note that the instructions end with the SETUP part (Gemini sets the database up itself, see [03](03-skill-and-prompts.md); the planned page 17 was never written). The Settings rows show the same state in a summary and chip (`skillSummary`, `SkillChip`). Not unit tested: Compose screens have no tests in this repo; compiled, not yet looked at on the phone.

### 2.2 The Gemini app page keeps only the hand-offs
`GeminiAppScreen` lost the skill instructions block and its Connectors link: it now has two rows (connector, skill) that open the new pages, the Gemini chat link, the hand-off switches and the "good to know" note.

### 2.3 Accounts rows open the new pages
The Connector and Skill rows in `GeminiAppStatusRows` (Accounts, section "Google and Gemini") are now tappable and open `gemini-connector` and `gemini-skill`; the Gemini helper, last-test rows are unchanged.

## Added by page [30](30-speak-policy-and-graph-contract.md) Steps 6 and 7

The skill (version 12) gained Gemini-only sections on the contract handshake, the plan record, routines and the apply scripts; they are listed in [03](03-skill-and-prompts.md). The Gemini skill section of Settings shows the version Today compares against `Contract.EXPECTED_SKILL_VERSION`.

## Added by page [31](31-routines-para-and-goal-horizons.md) (skill 13)

The skill sections gained R1 to R5 (`charter.kinds`), the reorg charter, the rhythm fields and eight apply scripts plus the snapshot shape; see [03](03-skill-and-prompts.md) for the part ids and sizes.
