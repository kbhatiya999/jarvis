# A note and a press (round 8, 2026-12-24)

[Pictures](14-revolution-mockups.html), invented data. Rethought from [11-requirements.md](11-requirements.md) alone. It does not build on [12-whole-app.md](12-whole-app.md), which stays for comparison. Not judged, not built, nothing removed.

## The claim

A 2027 helper is not an app you visit and manage. It is someone who **leaves you a note, comes when you press, and has already started the job.**

No home screen of parts, no tabs, no lists to maintain, no bar, no settings pages.

## Five ideas

**1. The note.** One page written to you, in a few sentences. It is what you see on the cover screen, the lock screen and when you open Jarvis. It changes while you are not looking. Touch an underlined word to act on it. Swipe a sentence away when it is done.

**2. The press.** Hold the side button, over anything, and talk. That is capture, asking, correcting and settings. There is nothing to navigate to first.

**3. Half done.** Nothing arrives as a bare to-do. A debt arrives with the message written. A fee arrives with the school app one touch away. A buying list arrives sorted by shop. A school circular you photograph arrives as dates and reminders. You say yes; sending and paying stay yours.

**4. Ink, not dialogs.** A change is written into the note: old words struck through, new ones in **pencil** until you have seen them. Touch struck words to bring them back. This is Undo, "where did it go", "what changed" and the owner's "temporary until reviewed", in one look.

**5. The fold is the depth.** Closed is the note. Opened like a book, the left page is "behind this": the whole story of whatever you touch. Half open on a table, it is a big quiet page to talk to while your hands are busy.

## Where everything went

| You used to | Now |
|---|---|
| Browse projects, areas, reference, archive | Ask "what am I carrying?". The page is written then: four short paragraphs, every name touchable. |
| Open a project | Ask, or touch its name: a story. What done looks like, what is next, who we await, what was said. |
| Process an inbox | Jarvis files as it hears and shows its guess in pencil. Only doubts are asked, one at a time, in the note. "Show me what you couldn't place" walks all of them. |
| Weekly review | A Sunday letter you answer aloud, paragraph by paragraph. It remembers where you stopped. |
| To-do lists and filters | "What fits ten minutes?" "What do I need from the chemist?" The answer is a short page, then gone. |
| Checklists | A page you touch to tick; "reset the packing list". |
| Settings, set-up, repair | Say it ("don't talk before eight"). A fault is one sentence in the note with its fix. "Models and keys" writes that page. |
| Calendar | "Show me next week." |

The foot of every page has three words, each one tap: **Breathe · Help · Hush.**

## Requirements

| Needs | Met by |
|---|---|
| H1, H2, H5, H10 | Morning and night notes; warnings written days ahead; family named. |
| H3, H4, H15 | The press; answers as dated quotes; the struck old fact. |
| H6, H7, H8 | Work-hours note (home folded unless urgent); five-minute and by-shop pages. |
| H9 | "Anil owes you 500 since 2 March. Message written. Read it?" and "You owe the painter a reply." |
| H11, H13, H14 | "Too much today. Shall I move these three?"; a story page with one step; the Sunday letter. |
| H12 | A gentle line in the Sunday letter, after a yes; things and chores only. |
| G1, G2, G22 | The press; "empty my head" asks prompts aloud; no questions unless wanted. |
| G3-G6 | Pencil filing with correction; doubts asked one at a time; a project's story will not call itself started without a next action and what done looks like. |
| G7-G11, G14, G15, G23 | Composed pages on asking: every project and true count, by place, waiting, maybe later, reference, checklists, quiet areas. |
| G9, G12, G18, G19, G20 | Only timed things appear on days; deferred ones return to the note and can be sent off again; the Sunday letter on your day covers collect, sort, dates, actions, waiting, projects, checklists, maybe later, new ideas. |
| G13, G16, G17, G21, G28 | Story page holds notes and files; change anything by saying or touching; "nothing next on the loft" appears at once; "what now?" offers two or three with time and effort (guesses in pencil); "not synced" and "not read yet" written beside the line. |
| P1, P2, P4, P6 | Press, share or photograph; Jarvis says where in pencil; "move it to Family"; a folder appears only when something goes in it. |
| P3, P5, P7, P8, P16 | Story page: outcome and date, edit, "finish", "drop", "bring back", after "keep anything?". |
| P9, P10, P14, P18, P24 | Ask anything; no area needed; four paragraphs; old results grey, lower, with former home; no status needed to keep. |
| P15, P17, P22, P23 | Ink line with where it went; "seven I couldn't place" weekly; one level, empty folders removed; no tags. |
| W1, W2 | "Saved on this phone, not read yet", later "read now"; one small thing with smaller, other, not now, stop. |
| W3, W4 | "Can't miss" and "missed" lines; worries kept, sorted only if you accept. |
| W5-W7 | Breathe, Help, Hush. Danger words open Help by themselves; only people and numbers you set. |
| W8-W11 | Check-ins after a yes, as a line in the note; "what do you know about me?" is a page with forget; lock screen shows nothing private; no diagnosing or "you should"; Help lists real people. |
| Also asked | Persona full screen and clips come as before, outside the note; songs by asking; keys by asking. |

## What breaks something you asked for, or a method

| Bold idea | What it breaks | Fallback |
|---|---|---|
| Jarvis files for you | GTD says the person clarifies; G4-G6 become "Jarvis proposes, you correct". Wrong guesses can hide in plain sight. | Ask before filing anything with a date, money or a person. |
| Jarvis takes the side button | Gemini loses that press. Gemini hand-off still works by opening it; Google Home wake stays. | A tile and the lock screen widget. |
| No tabs, no browsing places | The proxy wanted a box and a way home that never move, and ordinary screens for browsing. Here the press and Back are all there is. | Keep one "Contents" page. |
| Prose instead of lists | Slower to scan when swamped. The biggest gamble. | Under six sentences; lists for shops and checklists. |
| No settings pages | Some things are hard to discover by voice. | "What can I change?" writes them out. |
| On-device voices, subtitles | Nothing broken: both voices stay; spoken words appear as they are said, at the foot of the note. | |

## Today or later

| Idea | State |
|---|---|
| Note inside the app; ink; story pages | Today. Our own drawing; sentences from fixed patterns. |
| Lock screen widget | Android 16 QPR2 has [phone lock widgets](https://www.androidauthority.com/android-16-qpr2-lock-screen-widgets-pixel-phones-how-use-3621781/). Needs that version and the person adding it. |
| All-day note as a Live Update | **Not allowed in spirit**: [Live Updates](https://developer.android.com/develop/ui/views/notifications/live-update) are for an activity in progress. Use only for "on the way, leave by 8:10". |
| Side button | Android lets an app be the default assistant, set by the person. Jarvis declares none today. Confirm on the phone. |
| Messages and forms half done | Today: open the other app filled in; you press send. Acting inside other apps: later. |
| Photograph a circular | Today, one model call with a picture. |
| Offline speech | Android has an on-device recogniser; quality in your languages untested. |
| Fold as depth, table mode | Today (window posture). |
| Free on-phone model | Later: [Google's on-device prompt API](https://developers.google.com/ml-kit/genai) lists newer phones; your Pixel not confirmed. |
| Sticker by the door (tap for the leaving note) | Today, needs an NFC sticker and an unlocked phone. |
| Note read into earbuds; face down means hush | Later: needs background listening to the phone's sensors or headset. |
| "You're near the chemist" | Later, opt-in, needs location. |

## Cost and offline

The note is written by rules from stored facts: **no model call**. A press costs one call to read the words (about 1,500 tokens in, 100 out, as estimated in [9-redraw.md](9-redraw.md)); ask for filing, effort guess and any draft message in that same reply. A photo or the Sunday letter costs a call each. Offline or out of quota: the note, ink, touching, checklists, word search, Breathe, Help and Hush all work; new words are kept and marked unread; drafts fall back to plain patterns.

## How to try it cheaply

1. The note alone, read only, beside today's app for a week.
2. Ink: capture changes the note, touch to take back.
3. One half-done kind: the written message for money owed.
4. The press.
5. Story pages and "what am I carrying?". Only then judge what old screens are still missed.
