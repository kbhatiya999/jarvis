# A note and a press (round 8, 2026-12-24)

[Pictures](14-revolution-mockups.html), invented data. Rethought from [11-requirements.md](11-requirements.md) alone; [12-whole-app.md](12-whole-app.md) stays for comparison. Takes in the experts' gaps and wishes, [what the phone can do](16-revolution-ai.md) and [the code rethought](15-revolution-code.md). Not judged, not built, nothing removed.

## The claim

A 2027 helper is not an app you visit and manage. It **leaves you a note, comes when you press, and has already chewed everything. You only rule on it.**

## Six ideas

**1. The note.** One page written to you, on the cover, the lock screen and when you open Jarvis. Touch underlined words to act.

**2. Pencil and ink.** Hearing something is not deciding it. Whatever Jarvis hears or sees arrives **already chewed, in pencil**: where it goes, when, the first step, the message to send. It becomes ink only when you say so, and never by waiting. You never file; you rule: **Yes, Not that, Let it go.** A changed fact is written over the struck old one, which you can touch to bring back.

**3. The press.** Talk or write from wherever you are: the note on your lock screen, a reply box in its notification, one tile, or (if you choose it) the side button. Show the camera a bill. Touch **Write** to be silent: typing finds as you type.

**4. The size of your day.** Drag the note down with your thumb and it gets shorter, down to one sentence; drag up to see more (or say "small day"). Shrinking hides reading, never moves anything. What cannot be missed always stays, and one line says truly how much else is safe.

**5. Load can leave you.** On any sentence: **Ask Meera** writes the message and, once you send it, waits for her. **Let it go** strikes it with no reason asked. **Put it down** takes a worry away until the time you choose.

**6. The fold is the depth.** Closed is the note. Open like a book, the left side is the story behind what you touched. Half open on a table, big words for busy hands.

## What the note will not do

- **Swipe away something stuck or overdue.** A swipe means "done" only. Those sentences spring back until you rule: done, a new day, ask someone, or let go.
- **Hide how much there is.** The last line counts what waits (pencil, waiting for a first step, overdue). Touch a count to walk through every one, one sentence at a time, "2 of 3".
- **Say "behind", or move while you read.** While you talk, the words you named are struck and rewritten on their own line and new writing goes underneath. Anything else waits until you look away.
- **Remove an empty part of your life.** Ongoing areas stay. Only an emptied folder of saved info goes, with a line.
- **Show money, health or family on a locked phone.** It says "Important reminder".

At the foot of every screen, in the same place: **Write** on the left; **Breathe · Help · Hush** under the thumb. All four work offline.

## Hard days

- **Breathe** also works without looking: the phone swells and fades in your hand, screen off.
- **Help**, or words of danger, turns the whole day plain: trusted person, emergency line, breathe. Nothing else, unless one thing truly cannot wait. No person or number set: calm words only.

## The phone around the note: nothing kept by default

Each part was asked "do we need this at all?". Counted from the code on 2026-12-24, not from the phone. **Every removal needs the owner's yes.**

| Today | Proposed | Why | What you lose |
|---|---|---|---|
| 2 app icons (Jarvis, Jarvis Talk) | **1** | A second icon is a mode in disguise. | "Hey Google, open Jarvis Talk" may need it: keep it until the Google Home wake works without. |
| Modes: Active, Always listening, Payment, Accessibility | **No modes.** One state, **Hush**, and one choice, "answer to my name", off until you say. | You should not manage the app. | Always listening. |
| Payment mode | **Removed with its cause**: no accessibility service, no drawing over apps. | Banking apps object to those two, so do not have them. | Gemini being driven for you (needs [15](15-revolution-code.md)). Until then Payment mode stays. |
| 2 long-press shortcuts (start a mode) | **Write, Breathe, Help** | Shortcuts are for needs, not modes. | Nothing once modes go. |
| 5 quick tiles | **2: Talk, Hush** | Breathe and Help are on the widget and icon. | Tile toggles. |
| About 15 notification channels | **2: The note** (silent) and **Ring** (timed). Android adds its own while the microphone runs. | Two kinds of interruption are understood; fifteen are not. | Fine-grained silencing. |
| No widgets | **1: the note**, home and lock screen | The page without opening anything. | Home screen space. |
| Draw over other apps (reminder card) | **Removed.** A heads-up notice, full screen when locked, and a bubble you make yourself. | One less frightening permission. | Persona views over an app **in use**, which you chose (ADR-034). If you want them, keep the permission for that alone, asked only with Fan extras on. |

## What the phone offers, and what Android allows

| Phone part | Really? | Permission | You give up |
|---|---|---|---|
| A note that never goes | **No, not quite.** Since [Android 14](https://developer.android.com/about/versions/14/behavior-changes-all) an ongoing notice can be swiped away when unlocked; it stays while locked and survives "Clear all". Call and media notices are exempt; we will not fake either. | Notifications | A line in the shade. Swiped means "not until tomorrow": no reposting. |
| Reply box in the note | Yes, long-standing. | Notifications | On a locked phone, unlock first. |
| Widget, also [on the lock screen](https://www.androidauthority.com/android-16-qpr2-lock-screen-widgets-pixel-phones-how-use-3621781/) | Yes from Android 16 QPR2; you place it. | None | Lock screen space; it shows no private words. |
| Full screen when locked | Yes, but [limited](https://source.android.com/docs/core/permissions/fsi-limits) to alarm and calling apps; others must be allowed. | Full-screen notifications | Ask once; may be refused. |
| [Bubbles for any app](https://android-developers.googleblog.com/2026/06/Android-17.html) | Android 17: long-press the icon. Is your phone on it? Not checked. | None | A floating dot you made and can flick away. |
| Side button as assistant | Yes. **You removed it once** (ADR-021) because Gemini lost the button. Offered again, never required. | You pick Jarvis as digital assistant | Gemini on the hold. |
| Screen under your finger ("deal with this") | Only as assistant; otherwise Share. | Same | Jarvis sees that screen. |
| Live voice and camera | Live voice works, with small daily limits. A still photo can use the camera app. | Microphone; none for a still | Sound and pictures go to Google. |
| Name a helper ("Ask Meera") | Android 17 [contact picker](https://android-developers.googleblog.com/2026/06/Android-17.html): only the one you pick. | None | Nothing else of your contacts. |
| Spoken reminders in the background | Android 17 restricts background sound; alarm sound is exempt. | None | Chimes must be alarms or silent. |
| Agents calling Jarvis (AppFunctions) | [Private preview](https://android-developers.googleblog.com/2026/06/Android-17.html) with Gemini. Later. | None | Other assistants could read what you allow. |
| Near-shop nudge | Possible, **not proposed**. | Location all the time | Where you are. |
| Reading your texts and notices for bills | Possible, **not proposed**. | Notification access | Everything others send you. |

The notification access Jarvis already holds for the Google Home wake is the same broad kind; it goes if that wake is ever dropped.

## Where everything went

| You used to | Now |
|---|---|
| Browse the four kinds of thing | "What am I carrying?": four short paragraphs, every name touchable. |
| Process an inbox | Rule on pencil, one at a time. |
| Weekly review | A Sunday letter of judgments only, answered aloud; keeps your place. |
| Filters | Describe the moment: "ten minutes, tired, at home" gives two or three. |
| Waiting-for list | Touch a name: **Chase** (written), **Got it**, **Change**, **Take back**. |
| Checklists, settings, repair, calendar | Ask; the page is written then. A fault is one sentence with its fix. |

## Requirements

| Needs | Met by |
|---|---|
| H1, H2, H5, H10 | Morning and night notes; warnings days ahead; family named. |
| H3, H4, H15, G1, G22 | The press and Write; dated quotes; struck old facts; nothing asked at capture. |
| H6-H8 | Home folds at work unless urgent; describe the moment; ask by shop. |
| H9, G10 | Money and replies both ways, chase dates, the four waiting actions. |
| H11, H13, H14 | Size of the day; one step of a big job; the Sunday letter. |
| H12 | In the letter, after a yes, things and chores only. |
| G2, P1 | "Empty my head" prompts aloud, or typed; files and photos by share. |
| G3-G6 | Pencil waits for a verdict; counts and one-at-a-time walk; do now, hand off, date, next step; a project is not ink without a first step and what done looks like. |
| G7, G8, G11, G14, G15, G23 | Pages written on asking; true counts; places you name; maybe later; saved info; checklists; quiet areas. |
| G9, G12, G17-G21 | Only timed things on days; deferred ones return in pencil and can be sent off again; "nothing next" at once; your weekly day; the letter covers collect, pencil, dates, to do, waiting, projects, checklists, maybe, new ideas; time and effort as pencil guesses. |
| G13, G16, G28 | Story page holds notes and files; change by saying or touching; "not synced", "not read yet" beside the line. |
| P2-P9 | Pencil names the folder; "move it to Family"; story page sets outcome and date, finishes, drops, brings back, after "keep anything?". |
| P10, P14-P18, P22-P24 | No area needed; four paragraphs; where it went, with take back; "7 in pencil"; old results grey with former home; one level; no tags or status. |
| W1-W3 | "Saved on this phone, not read yet"; one small thing with smaller, other, not now, stop; "can't miss" and "missed" never shrink away. |
| W4, W5-W7 | A worry is put down, never made a task; sorted (mine, someone's, nothing now) only if you accept. Breathe, Help, Hush. |
| W8-W11 | Check-ins after a yes; "what do you know about me?" with forget; lock rule; no diagnosis, advice on medicine or diet, or "you should"; real people first. |
| Also asked | Persona full screens and clips outside the note; songs by asking; keys by asking. |

## What never leaves the phone

Google [says](https://aistudio.google.com/docs/pricing) free-tier data is used to improve its products. So:

- The note, pencil kept from earlier, search, reminders, Breathe, Help and Hush stay on the phone.
- "Keep this here" (said, or a lock beside Write) sends nothing: saved, not read, set the time yourself.
- Before sending words, the phone swaps known names and amounts for stand-ins. This reduces what is sent; it does not catch everything.
- Live talk and photos are sent whole. The app says so the first time.
- Better later: [on-phone speech](https://developers.google.com/ml-kit/genai/speech-recognition/android) (beta, Hindi beta) and an on-phone model (newer phones).

## What breaks something asked for

| Bold idea | What it breaks | Fallback |
|---|---|---|
| Side button (optional) | Reverses ADR-021: you did not want Gemini to lose that press. | Tile, widget, reply box, share. |
| No modes, no overlay | ADR-023 (Payment mode), ADR-034 (persona over apps). | Keep either one alone. |
| No browsing places | The proxy wanted ordinary screens for browsing. | One "Contents" page. |
| Prose | Slower to scan. The biggest gamble. | Small day; shops and checklists stay as plain lines. |
| Drag to shrink | A gesture can be missed. | "Smaller" written under the date. |
| Phone as the truth ([15](15-revolution-code.md)) | Reverses ADR-001; needs the owner's yes. | Design runs on today's store, weaker offline. |
| Name stand-ins and on-phone speech | Weaker reading, especially mixed Hindi and English. | Ask when unsure. |

## Today or later

| Idea | State |
|---|---|
| Note, pencil, size of day, story pages, fold | Today, our own drawing. A2UI in Compose is [alpha](https://developer.android.com/develop/ui/compose/agentic); later. |
| Note changing while you talk | Live voice works, free, with small daily limits. Without it, rules redraw after each sentence. |
| Side button, "deal with this" | Only if chosen as assistant (ADR-021 removed it); share works today. |
| Camera glance | A still photo, one call. Live video drains battery. |
| Breathing you can feel | Today (vibration). |
| Lock screen widget | [Android 16 QPR2](https://www.androidauthority.com/android-16-qpr2-lock-screen-widgets-pixel-phones-how-use-3621781/). [Live Updates](https://developer.android.com/develop/ui/views/notifications/live-update) only for a journey, not all day. |
| Ask Gemini, Jarvis answers | Experimental; money, health, family off. |

## Cost

The note is written by rules: no call. A press is one call (about 1,500 tokens in, 100 out, as estimated in [9-redraw.md](9-redraw.md)) that returns pencil place, step, effort and draft together. Photo and Sunday letter: one each. Free daily limits are not verified. Out of quota or offline: new words are kept unread; everything written stays usable.

## Try it in this order

1. The note with size of day, read only, beside today's app for a week.
2. Pencil and ink: speak, watch it change, rule on it.
3. The press, then "deal with this", then the still photo.
4. Story pages and "what am I carrying?". Only then judge which old screens are missed.
