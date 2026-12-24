# The result card (W52) and the voice helper (W53)

Mockups: [23-card-and-helper.html](23-card-and-helper.html). Drawn, not rendered, built or tried. D-137.

## Card: what changed
- One job: "Keep your plan on this phone". Gemini's failure and its reason are one line under it. This changes the W47/W49 headings.
- Before typing: a box, "Keep on phone" (off until there are words), "No plan to keep" (was Dismiss).
- The reminder is one chip, off until tapped; no "Use ..." beside "Keep reminder".
- After keeping: "Kept on this phone", the plan, "Change", "Stop reminder", "Delete plan", "Done, plan stays".
- "Set up memory" appears only after keeping, as "Set up Gemini's memory (needs a database)".
- "Keep a plan" is hidden while the box is open.
- Cannot check (offline) says "may have saved it", never "not saved".

## Removals that need the owner's yes
- "Where it opens" when the Gemini app is not installed.
- "Try Gemini web/app" on the card while memory is not set up.

## Helper
- "What is this screen?" on each Jarvis screen. It never starts by itself.
- Told control names and states only, never typed words or email. So it cannot answer "what does my plan say?".
- Points with a violet ring; cannot press, type, save or delete. One step at a time.
- While on: violet panel, "Help is on", Jarvis's own listening paused (one owner of the microphone).
- Leaving Jarvis pauses it, with a notification to stop. Nothing is drawn over other apps.
- Stops on "Stop help", a minute of quiet, or Payment mode.
- Without allowance, key or consent: fixed written help; the phone's voice only on tap.
- Needs: microphone permission; notification permission for the paused notice.

## Still unsure
- Free Live API limits: no official number found. Check the real key's quota page before building.
- [Google's terms](https://aistudio.google.com/docs/terms) (read 2026-12-24): free use may be used to improve products and read by people; do
  not send personal information; 18+. Paid-service data terms apply in the EEA, UK and Switzerland. Speech itself can be private
  whatever the notice says. D-137 says: if "no" plus fixed help cannot be offered, do not build it.
- Whether naming controls (no screenshot) is enough for useful answers. Needs a trial.
- Whether "Read aloud" uses an on-device voice on every phone.
- Whether the proxy reads "No plan to keep" as safe, and finds "What is this screen?".

## Proxy's judgement of the drawings (2026-12-24, from the pictures only)

Card: much clearer. Before building: (1) "No plan to keep" must say what happens to typed words and never lose them by a slip; (2) a kept card shows all the words, not just the first.
Helper: would try it when stuck. Before building: "Jarvis is not listening" confuses while talking to it; no visible way to stop it; "your plans are not sent" is untrue if spoken aloud. Stopping and the no-allowance screen were not judged (picture cut off).
Removals: the proxy says yes to hiding "Where it opens" with no Gemini app and "try Gemini again" when memory is not set up. **Not removed until the owner says yes.** Also to check with the owner: the drawing drops "Use exact time".
