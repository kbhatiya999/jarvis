# A note and a press (round 8, 2026-12-24)

[Pictures](14-revolution-mockups.html), invented data. Rethought from [11-requirements.md](11-requirements.md) alone; [12-whole-app.md](12-whole-app.md) stays for comparison. Takes in the experts' gaps and wishes, [what the phone can do](16-revolution-ai.md), [the code rethought](15-revolution-code.md) and the proxy's verdict below. Revised after the verdict and not judged again. Nothing built, nothing removed.

## Verdict (the `human` proxy, simulated: not a test with a real user)

**Would try it for a week:** yes, for the letter and the school photo. **Deletes it after** one missed date or early nagging.

| Judged | What it said | Now |
|---|---|---|
| Loved | The one letter. Talk, type or photo, faint until Yes. "Not that" must fix one wrong date without restarting. | Kept; every faint word is fixed on its own. |
| Weak | Drag to shrink would never be found. | Three written words: **Small · Usual · Everything**. |
| Weak | "Let it go" sounds lost for good. | **Not doing it**, then "Kept. Bring back". |
| Weak | Stuck things sit for weeks and stop being seen. | They change (below). |
| Weak | Four paragraphs to find one dentist time. | One fact gets one line. |
| Weak | Sunday letter only if about three questions, and no talking aloud near family. | Three questions, answered by touch. |
| Weak | Silent against loud notices half understood. | Said plainly: **it only makes a sound when something has a time.** |
| Weak | Throbbing phone for Breathe. | Off unless chosen. |
| Weak | Must choose the trusted person and know nothing contacts them. | Chosen on a screen that says so. |
| Rejected | Side button at first. | Offered once after some weeks, or never. |
| Rejected | Words and whole photos going to Google. | A stop before every photo; words only by default. |
| Worry | Children's and parents' details leaving. | One early choice: family words can stay on the phone. |
| Worry | Something silently missing from the letter. | **Everything** on every note, with a count that adds up. |
| Worry | Finding small facts: a paper, a price, a promise. | Ask or type; the answer is the fact. |

## The idea

**Jarvis leaves you a note, comes when you call, and has already chewed everything. You only say yes, fix it, or drop it.**

1. **The note.** One page written to you. Touch underlined words to act.
2. **Faint and dark.** Whatever it hears or sees arrives **already worked out, in faint dotted writing**. It turns dark only when you say Yes, never by waiting. Touch any one faint word to fix just that. A changed fact is written over the struck old one.
3. **Talk, type or photograph** from the note, its notification's reply box, one tile or the widget. Typing finds as you type.
4. **Size of the day.** Small (one sentence), Usual, Everything. Choosing hides reading and moves nothing.
5. **Load can leave you.** **Ask Meera** writes the message; you send it. **Not doing it** strikes it and keeps it. **Put it down** takes a worry away until the time you choose.
6. **The fold is the depth.** Closed is the note; open like a book, the story behind what you touched.

## Nothing goes missing

- The note is written by rules from what is stored, not by a model, so a model cannot leave something out.
- Its last line always reads like "53 things kept. 5 here. **Everything**."
- **Everything** unrolls the note into one long page: every thing, one line each, in sentences' order (today, coming, waiting, not yet decided, stuck, saved, finished), with typing to jump. No tabs or filters. It is honestly a list; the worry is worth it.
- **A faint date still rings**, marked "not confirmed". Waiting for your Yes must never cost a date. A date in words not yet read cannot ring, and the note says so.

## Small facts

"Where is the passport?", "What did Ravi charge?", "Did I promise Meera anything?" get **one line in large writing**, with who said it and when. Four paragraphs appear only for "what am I carrying?".

## Stuck things

They never swipe away, and they do not sit unchanged. At most one a day comes forward, worded afresh with a different way out: a smaller first step, ask someone, a date, or not doing it. No "behind", no count of days failed.

## Weekly

A short letter: a sentence each for what Jarvis already checked (past fortnight, next four weeks, to do, waiting, projects, checklists, maybe, new ideas), and **about three questions**, answered by touch. Any sentence opens to walk through it. This carries the whole review more lightly than G20 asks: judge it in use.

## What you are sending

Google [says](https://aistudio.google.com/docs/pricing) free-tier data is used to improve its products.

- **First run, one question:** may words about your family be sent to be read? No means they are kept and handled only by the phone's own rules (dates and times; weaker).
- **Before any photo leaves**, a stop: the picture, **cover parts** with your thumb, and **Send the words only** (read on the phone by [on-device text recognition](https://developers.google.com/ml-kit/vision/text-recognition/v2), names hidden), **Send the picture**, or **Keep on phone**. Handwriting reads badly on the phone.
- Words sent have known names and amounts swapped for stand-ins. It does not catch everything.
- "Keep this here" sends nothing. Live talk sends your voice whole, so it is off until you turn it on.
- The note, search, reminders, Breathe, Help and Hush never need to leave the phone.

## Calm, help, quiet

**Write** on the left; **Breathe · Help · Hush** under the thumb, same place, offline. Breathing is on screen; vibration only if you choose it. A crisis day turns plain: trusted person, emergency line, breathe, and only what truly cannot wait. You choose the person, and the screen says: **nothing is ever sent or called unless you tap.**

## The first week

No check-ins, one sound per timed thing, no "offer" of anything new. Only the note and photos.

## The phone around the note: nothing kept by default

Each part was asked "do we need this at all?". Counted from the code. **Every removal needs the owner's yes.**

| Today | Proposed | What you lose |
|---|---|---|
| 2 app icons | 1 | Keep "Jarvis Talk" until the Google Home wake works without it. |
| Modes: Active, Always listening, Payment, Accessibility | None. **Hush**, and "answer to my name", off until you say | Always listening. |
| Payment mode | Gone with its cause: no accessibility service, no drawing over apps | Gemini being driven for you ([15](15-revolution-code.md)). Until then it stays. |
| 2 shortcuts | Write, Breathe, Help | |
| 5 quick tiles | Talk, Hush | |
| About 15 notification kinds | The note (no sound) and time (sound) | Fine silencing. |
| No widgets | The note | |
| Drawing over apps | A notice, full screen when locked, your own bubble | Persona over an app in use (ADR-034); keep the permission for that alone if wanted. |

| Phone part | Allowed? | You give up |
|---|---|---|
| A notice that never goes | **Not quite:** [swipeable when unlocked](https://developer.android.com/about/versions/14/behavior-changes-all), stays when locked and through "Clear all". Swiped means until tomorrow. | A line in the shade. |
| Widget on the [lock screen](https://www.androidauthority.com/android-16-qpr2-lock-screen-widgets-pixel-phones-how-use-3621781/) | Android 16 QPR2, you place it. Shows nothing private. | Space. |
| Full screen when locked | [Limited](https://source.android.com/docs/core/permissions/fsi-limits); may need your yes. | |
| [Bubble for any app](https://android-developers.googleblog.com/2026/06/Android-17.html) | Android 17; your phone not checked. | |
| Side button | Possible; you removed it once (ADR-021). Later, if ever. | Gemini on the hold. |
| Pick a helper | Android 17 contact picker: only the one you choose. | |
| Sound in the background | Android 17 restricts it; alarm sound is exempt. | |
| Location all the time, reading your texts | Possible, **not proposed**. | Where you are; others' words. |

## Requirements

| Needs | Met by |
|---|---|
| H1-H3, H5, H10 | Morning and night notes, family named, warnings ahead, capture. |
| H4, H15, P9, P18 | One-line answers, struck old facts, finished things marked and lower. |
| H6-H9, G10, G21 | Home folds at work unless urgent; describe the moment; ask by shop; money and replies both ways: chase, got it, change, take back. |
| H11-H14 | Small day; one step; three questions; stuck things brought forward. |
| G1-G6, G22, P1-P4 | Capture decides nothing; faint until Yes; prompts to empty your head; walk the undecided one at a time. |
| G7-G9, G11-G20, G23 | Everything and pages written on asking, true counts; only timed things on days; deferred return faint; weekly letter. |
| G13, G16, G28, P5-P8, P10, P14-P17, P22-P24 | Story page; change by saying or touching; finish, drop, bring back after "keep anything?"; no area or status needed; empty areas stay. |
| W1-W11 | Offline truth; one small thing; missed and cannot-miss always shown; worries put down; Breathe, Help, Hush; check-ins after a yes and never in week one; "what do you know about me?" with forget; lock screen says only "Important reminder" for money, health, family; no diagnosis or "you should". |
| Also asked | Persona and clips outside the note; songs and keys by asking. |

## Today or later, and cost

Today: the note, faint writing, the photo stop, on-phone text reading for print, widget, tile, reply box, fold. Later: [A2UI in Compose](https://developer.android.com/develop/ui/compose/agentic) (alpha), good on-phone speech (Hindi [beta](https://developers.google.com/ml-kit/genai/speech-recognition/android)), an on-phone model. The note costs no call; capture one (about 1,500 tokens in, 100 out, estimated in [9-redraw.md](9-redraw.md)); photo and weekly letter one each. Free daily limits not verified.

## What still breaks something asked for

Phone as the record reverses ADR-001; no modes or overlay reverses ADR-023 and ADR-034; the proxy once wanted ordinary browsing screens. Each needs the owner's yes.

## Try for one week

The note (with Everything) and the school photo, beside today's app. **It fails on one missed date or one early nag.**
