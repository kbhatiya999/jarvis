# 15. Speak freely: a talk that waits for you to finish, words kept when a talk is cut, and the mode and Gemini switches by voice

This page is the handover for one numbered plan. Every change has a number **x.y** and a heading below; a change is cited as `15/x.y` in commit messages, tests and the other handover pages it touches (rule in [AGENTS.md](../../AGENTS.md)).

Findings that drive it (owner, 2026-11-30, from the "Jarvis Android client is not allowing me to rant" design-review note in memory):
- A long speech to Jarvis is cut short: the talk ends while the person is still speaking, and what was said so far is not kept as said.
- The owner wants no "rant mode": speaking is always allowed to finish, the microphone is not stopped in between, and if a talk is cut anyway nothing already said is lost.
- The owner wants to change the listening mode (off, active, hyper) and the Gemini target (the app or the web) by voice, like the two buttons on the bars.

What was found in the code (before the change): `ActiveModeService.listenTimeout` ended a talk about ten seconds after the answer window even while the person was still talking (loudness only counted up to `MAX_VOICE_WAIT_MS`); the 3-minute `endSession` cap ended it whatever was happening; `LiveSession` called a turn over after 900 ms of silence, so a pause to think handed the turn to Jarvis; and the words of a turn that never completed were logged only at `turnComplete`, so a cut talk lost them (the local conversation had them, memory did not).

## Step 1: handover

### 1.1 Placeholders
This page and its README row, created before any code.

## Step 2: a talk that waits for you to finish

### 2.1 The talk does not end while you speak
`SpeechHold` (`core/SpeechHold.kt`) is the rule: someone is speaking when the microphone heard speech in the last 1.5 s (`LiveSession.lastVoiceAt`, loudness) or the transcript grew in the last 4 s (`LiveSession.lastUserTextAt`, new: the transcript lags the voice). `SpeechHold.mayEnd(now, lastVoiceAt, lastUserTextAt, talkStartedAt)` is true when nobody is speaking, or the talk is older than `CEILING_MS` (15 minutes), so a noisy room cannot hold a talk open for ever. Both timers of the active-mode service ask it: `listenTimeout` (the answer window; the old ten-second loudness cap and its constants are gone) and `endSession` (the 3-minute cap, now `sessionCapReached`, which looks again every 500 ms while the person speaks). The goodbye timers (`endAfterGoodbye`) and "power down" are not held. Tests: `SpeakFreelyTest` (`aTalkStaysOpenWhileTheMicHearsSpeechOrTheTranscriptGrows`, `aTimerMayEndATalkOnlyWhenNobodyIsSpeakingOrItRanPastTheCeiling`). Not changed: with "Interrupt: never" the mic still sends silence while Jarvis itself speaks (`LiveSession.holdMic`, to keep its own voice out); the owner's words said over a reply are lost in that setting, as before.

### 2.2 A longer pause is not the end of your turn
`LiveSession.activityDetection()` (the `automaticActivityDetection` of the setup message): start-of-speech sensitivity low as before, **end-of-speech sensitivity low** (new) and `SILENCE_MS` **2000** (was 900), so a breath or a pause to think in the middle of a long speech does not end the turn and make Jarvis answer or cut in. Cost: a normal short request is answered about a second later. If that is too slow, `SILENCE_MS` is the one number to lower. Test: `SpeakFreelyTest.theLiveSessionWaitsForARealSilenceBeforeCallingATurnOver`.

### 2.3 Words already said are kept when a talk is cut
When a `LiveSession` closes with the user's words of a turn that never completed (`userTurn` not empty: a timer, the network, a power-down or the phone ended it), it calls `onSpeechKept` once with them. `Jarvis.createSession` wires that to `Memory.keepSaid`, which writes them as a raw `said` Event exactly as spoken, through the same `capture` as any spoken request (`verbatim = true`, so the last conversation line is not used instead; the graph, or the offline queue when it cannot be reached). Not when the memory feature is off. A turn that completed is untouched: the turn itself handled it. Tests: `SpeakFreelyTest` (`whatWasSaidInATurnThatNeverCompletedIsKeptOnceWhenTheSessionCloses`, `aTurnThatCompletedHasNothingLeftToKeep`, `aSessionWithNoSpeechKeepsNothing`). The write itself (`Memory.keepSaid` into the graph) is not unit tested.

## Step 3: the switches by voice

### 3.1 Off, active or hyper by voice
Voice tool `set_listen_mode(mode)` (`Tools.SET_LISTEN_MODE`): a free call, offered with or without memory. `ListenMode.parse` reads off (also stop, none), active (also on) and hyper. It asks `Jarvis.listenModeHost` (`ListenModeHost`, set by `AndroidPlatform.jarvis` to `AndroidListenMode`): active and hyper set `active.hyper` and `active.enabled` like the mode button (`ActiveSwitch`) and start the service or refresh its listener; **without the microphone permission it refuses and says so** (only the app screen can ask for it); off clears hyper and calls `ActiveModeService.stopAfterTalk`, so the talk that is going finishes (the goodbye is said) and then the service stops and clears `enabled` (`stopWhenTalkEnds`, `ACTION_STOP_AFTER_TALK`). A mode the model got wrong, no host, or a refusal changes nothing and says "Nothing changed". Tests: `SpeakFreelyTest` (`modesAreReadFromTheWordsTheVoiceModelUses`, `theModeAndTargetToolsAreOfferedWithoutMemoryAndTheirDescriptionsKeepThemApart`, `setListenModeAsksThePhoneAndOnlyClaimsWhatItDid`, `anUnknownModeTheMissingPhoneSupportOrARefusalChangesNothingAndSaysSo`). The Android class `AndroidListenMode` is not unit tested.

### 3.2 The Gemini app or the Gemini web by voice
Voice tool `set_gemini_target(target)` (`Tools.SET_GEMINI_TARGET`): `app` or `web` (also "gemini web", "browser", "gemini.google.com") sets `MemorySettings.handOffInBrowser`, the same setting the Gemini switch on the bars flips (14/9.2). It only changes the setting: it does not open Gemini or hand anything over (that is `hand_to_gemini`; the two descriptions say so). Anything else changes nothing. Tests: `SpeakFreelyTest` (`theGeminiTargetFollowsTheWordsAndMatchesTheButtonsSetting`, `anUnknownGeminiTargetChangesNothing`).

## Step 4: checks

### 4.1 Try it on the phone
> IN PROGRESS

Built and tested (685 tests, lint, shared iOS targets compile) but **not tried on a phone or with the real Live model**. To check, with the owner's word and the live phone rules (check the foreground app before every tap): a speech of two minutes with pauses of one to two seconds; a speech cut by turning the network off, then look for the `said` Event; "turn hyper mode on" / "turn active mode off" and the icon on the bars; "use the Gemini web" and the Gemini switch.
