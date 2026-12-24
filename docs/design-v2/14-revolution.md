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

## Second verdict (simulated again, not a real user)

**Would try a week. Keeps it only if no dated thing slips and small facts are found.**

| Said | Now |
|---|---|
| Talking, not only photos: did it stay or go? What cannot be hidden? | Every capture says so at once, in plain words (below). |
| "Family words stay here" is unclear, and forgets health and money. | Three plain choices naming all three. |
| "Everything" means two things. | Sizes are **Short · Usual · Long**; the button is **See all 53**. |
| A one-line answer must say whose and where from, and never be confidently wrong. | Owner, source and date on every answer; two matches are both shown. |
| Fix an unconfirmed date where it rings. | **Yes** and **Wrong date** on the reminder itself. |
| A stuck thing can be told "not until January". | **Not until...** is always there. |
| "For calm" and why pick a trusted person are not understood. | The foot says **Calm me · Get help · Quiet**; each screen says what it is for. |

## The idea

**Jarvis leaves you a note, comes when you call, and has already chewed everything. You only say yes, fix it, or drop it.**

1. **The note.** One page written to you. Touch anything to ask what it is, and act from there ([What is this?](#what-is-this-every-thing-has-a-back-2026-12-24)).
2. **Faint and dark.** Whatever it hears or sees arrives **already worked out, in faint dotted writing**. It turns dark only when you say Yes, never by waiting. Touch any one faint word to fix just that. A changed fact is written over the struck old one.
3. **Talk, type or photograph** from the note, its notification's reply box, one tile or the widget. Typing finds as you type.
4. **Size of the day.** Short (one sentence), Usual, Long. Choosing hides reading and moves nothing.
5. **Load can leave you.** **Ask Meera** writes the message; you send it. **Not doing it** strikes it and keeps it. **Put it down** takes a worry away until the time you choose.
6. **The fold is the depth.** Closed is the note; open like a book, the story behind what you touched.

## How it looks: white, composed for the moment (2026-12-24, not yet judged)

**White by default**; dark only if you choose it. Large heavy headlines, soft rounded blocks, one floating bar for Write, Calm me, Get help, Quiet.

**The AI composes the page inside a fence**: A2UI-shaped messages over our own blocks (headline, block, faint proposal, comparison, draft, wheel, photo stop, count). Rules first place what must show; the model only orders, words and shapes the rest by item number, and the app fills in names, dates and amounts. A page missing a must-show item or using an unknown block is thrown away for the rules' page, which is also the offline page. The model never writes lock screen or notice words and never sees hidden things. Nothing rearranges while you read. A composed morning page is one call (estimate 2,000 tokens in, 500 out).

## Proxy verdict on gestures and notices (imagined, not tested)

**Loved:** strike-through with Undo; hold-and-speak if it shows what it heard; three answers and a receipt with Undo; the leave-on-time countdown; widget tick boxes.

**Rejected:** tracing to accept (not discoverable); the amount slider; dragging onto a time or person; six notice shapes (three is enough); weekly questions arriving unasked; full screen unless set by you; the name "Look Up"; the wallpaper note; drawing over apps.

**Must:** leave-by still alerts loudly if "Start getting ready" is never tapped.

Reworked below and not judged again.

## Past the button

You handle the thing itself. Buttons stay as the second way, not the only one.

| Move | What it does | Tap and screen reader way |
|---|---|---|
| Strike through a line | Done, with Undo beside it | Tap its circle: Done. A custom action. |
| Hold a finger and speak | Shows "I heard: make it Friday" and waits for Yes | Say its name |
| Turn a time like a wheel (not judged) | New time, notches you feel | Named steps or typing; announced as a slider |
| A card changes to its receipt | Three answers, then receipt with Undo | The new state is announced |
| Slide a knob to the end (not judged) | Delete for good only | Two-step confirm |

Accepting a proposal is **Yes**. Amounts are **said or typed**. A line's times and people are on its back. Tracing, the amount slider and dragging onto things were rejected and are gone.

**Rules that stop accidents** (from [WCAG pointer cancellation](https://www.w3.org/WAI/WCAG22/Understanding/pointer-cancellation.html) and [dragging movements](https://www.w3.org/WAI/WCAG22/Understanding/dragging-movements)): nothing happens on touch-down; lift to act, slide back to cancel; every drag has a single-tap way; every change has Undo. Jarvis never sends or pays: a gesture only opens the draft or your app. Get help is tap only.

**Finding them:** a draggable word is underlined, and the first one of each kind moves once by itself. A missed gesture costs nothing, since the tap is there.

**Feel:** ticks on each notch and at the point where letting go will act, using Android's [standard feedback](https://developer.android.com/develop/ui/views/haptics/haptics-apis), which follows the phone's touch setting. Screen readers get [custom actions](https://developer.android.com/develop/ui/compose/accessibility/semantics). Reduced motion stops the movement, not the function. Not tested on any person or phone.

## Three notices, and no more

| Shape | What it carries | Done without opening |
|---|---|---|
| **Today**: silent, stays | Everything without a time, including "your Sunday letter is ready" and waiting yeses | Type a reply, talk, open |
| **Rings**: needs you now | Leave-by, a timed thing, an unconfirmed date, a fault that stops reminders, a sign reset | At most three answers, then a receipt with Undo in the same card |
| **Running**: something you started | Countdown, trip with a filling bar, microphone, calm minute (music uses the phone's own player) | Done, 5 more, skip, stop |

The weekly questions are asked only when you open the letter. There is no separate conversation or proposal notice.

**Leave-by never depends on a tap.** A loud exact-time ring 15 minutes before ("Start getting ready · 5 more") and another at the leaving time ("Leave now"), repeating until you answer, on the alarm volume so silent mode does not mute it. Starting the countdown does not cancel the second ring. Do Not Disturb settings can still block alarms. If you turn on Quiet while a leave-time is due, it asks once whether that one may still ring. Exact alarms are already declared by the app; none of this is tried on a phone.

**Full screen** is used only for a thing you yourself set to ring that way. Otherwise it is a pop-up, even when locked.

At most one rings at a time; only timed things make a sound. Checked against [18-surfaces.md](18-surfaces.md):

- **No dragging or animation inside a notice.** Three actions at most, a reply box counting as one. A tall custom card is guaranteed only 48, 88 and 252 dp (closed, popped up, open) and can never be a live one.
- **Live notices** are only for something you started that is under way: not a reminder of a coming event, a nudge, a chat or a custom look. So leave-by arrives as an ordinary card, and counts down live only once you tap Start. A shopping trip may not count as time-sensitive; then it is an ordinary stays-put card with the same bar.
- **Countdown numbers** need Android 17 (plain card below). The bar needs Android 16.
- **Full screen** is granted by default only to call and alarm apps, so Jarvis must ask.
- Locked, a safe stand-in version of each notice is shown, and private ones are not sent to a watch.

**Other places, used without any overlay:**

| Place | Use | Catch |
|---|---|---|
| Widget with tick boxes | Tick the shopping, say Yes, on the home screen | No dragging or typing in it; neutral words on the lock screen |
| Quick tile that opens a small window | Write or talk from the shade, even locked | Unlock to see anything |
| Screen saver while charging | Tonight's and tomorrow's note by the bed | Anyone can read it: nothing private |
| **Keep this** in the menu on selected text | Select words in any app and keep them | Text only; apps with their own menu may not show it |

Refused: picture-in-picture (meant for video), an accessibility overlay (an AI may not act through it).

## Over other apps: not in the design

The proxy said no to drawing over apps, so the edge handle, time pill and overlay panel are gone. Over other apps you get the ordinary pop-up, **Keep this**, and a bubble only if you make one.

**Still the owner's choice:** the persona views over an app in use (ADR-034) need the draw-over permission. The owner may want to keep it, or more. It would be a sensitive permission, off at first, that banking apps may object to, bringing back Payment mode or knowing which app is in front.

## Nothing goes missing

- What must show is placed by rules from what is stored, so a model cannot leave it out.
- Its last line always reads like "5 here. **See all 53**."
- **See all** unrolls the note into one long page: every thing, one line each, in sentences' order (today, coming, waiting, not yet decided, stuck, saved, finished), with typing to jump. No tabs or filters. It is honestly a list; the worry is worth it.
- **A faint date still rings**, marked "not confirmed", with **Yes** and **Wrong date** on the reminder itself; the new date can be typed right there. Locked, it says only "Important reminder, not confirmed". Waiting for your Yes must never cost a date. A date in words not yet read cannot ring, and the note says so.

## Small facts

"Where is the passport?", "What did Ravi charge?" get **one line in large writing** that says **whose** it is and **where it came from** ("you said, 2 March", "school letter, photo"). Four paragraphs appear only for "what am I carrying?".

It is never confidently wrong: the line is quoted from what is stored, never composed by a model. Two possible answers are both shown and you pick. A fact not yet confirmed is faint and says so. An old one says how old. Nothing found says "Nothing I can show here." (see Only for me).

## Stuck things

They never swipe away, and they do not sit unchanged. Say or touch **Not until...** ("not until January") and it sleeps till then, still counted in See all. At most one a day comes forward, worded afresh with a different way out: a smaller first step, ask someone, a date, or not doing it. No "behind", no count of days failed.

## Inside, and put off (2026-12-24, after both verdicts, not judged)

Owner: "I shift something parent then still child objects chase me." [Pictures](14-revolution-mockups.html#inside).

**Seeing it.** A thing you can finish is one outlined card with its **jobs** inside the line. Nothing outside the line belongs to it. There are only two levels: a side of life that never ends (Home, Car) is a small word above, and a job holds nothing. A job seen elsewhere carries its thing's name under it. Closed, the card shows edges stacked beneath and "7 jobs". The words parent, child, project and next action never appear.

**Proxy's verdict on this section (imagined, not tested): gets it, would use it.** Fixed dates and bills do ring. Its changes are applied below and not judged again.

**Putting it off: fold it, once.** Say "not the repaint till March", or touch **Not until...** on the card. A vague answer is fine: "after Easter" shows the day it picked, faint, to fix; "when we have money" gets no invented date and is asked about in the weekly letter. The card folds shut and its jobs go with it. **Anything that would still cost you sticks out of the fold**, in orange, before you lift or say Yes. Then one line and Undo, and the shut card reads "**Back in March. 2 still ringing**". No question per job.

**Does a fixed appointment or a bill inside still ring? Yes**, with its usual early warnings. Putting a thing off never cancels what someone else expects of you.

**Orange lines say what you must do, and never look sorted.** "Dave is still booked for the 14th. Ring him?" No tick, no calm colour: folding dealt with the thing, not with Dave. Each is answered there: **Keep it**, **I've cancelled it** (or **Paid**), or the call or draft. Unanswered ones stay orange. When there are none it says "**Nothing I know of still needs you**", never "nothing to do".

| Inside the folded thing | What happens |
|---|---|
| Appointment at a set time; someone coming to the house; bill, renewal or form with a due date; anything that expires; a deposit you paid; money owed to you; medicine | **Sticks out and rings.** |
| A date read but not confirmed | Sticks out; rings marked "not confirmed". |
| Anything for family or a pet | Sticks out before your Yes, even if it has no date. |
| Something another thing needs | Sticks out with the reason ("Mum's stay needs the paint dry"); quiet until you touch **Keep it**. |
| Other waiting on someone | Quiet; **Keep chasing** keeps it. |
| Your own jobs, days and habits | Quiet. |

If the rules cannot tell which it is, it rings. You can quiet one, one at a time, told what it may cost. Silencing does not cancel anything; Jarvis can draft the message.

**A reply does not wake it all.** When you tell Jarvis, or share the message, that someone answered, one line says so ("Ravi's quote came. Repaint stays till March") and only that job is open to you. Jarvis does not read your messages by itself.

**Quiet is worked out, never written.** No job's date or state is changed. A job is quiet because what holds it is folded, checked again at the moment anything would ring or show. So a job added later is quiet too ("Added inside Repaint, asleep till March. Wake it?"), and Undo is exact. Already-showing notices and widget lines for those jobs go at once. A copy of a date in another app, such as a calendar, will still remind.

**Every quiet thing says why:** "Quiet because Repaint sleeps till 2 March. **Bring it all back · Bring back just this**." A job with its own later date keeps it after the thing wakes.

**From a notice.** "Not until..." on one job puts off that job only, and the receipt offers **All of Repaint too** and Undo. This is where the chasing usually starts.

**Waking.** A few days before, one silent line on the note: "Repaint comes back Tuesday. Still right?" Then on the day one line, not seven notices: "Repaint is back. Start with: measure two walls." A day of your own that passed while it slept is shown as "was 12 January", never late. This is how the dates "move with it" without being rewritten.

**Never lost.** See all counts it as one line with its number inside, and the weekly letter names what is asleep, including things folded with no date. **Finished** and **Not doing it** fold the same way, with the same orange lines, after a skippable "keep anything?".

**Disagreement settled here:** the method expert wants what still costs shown before confirming; the proxy wants one line and Undo. The fold shows them while you choose the date, so there is no extra step.

**Today's code does not do this** (code finding, not rechecked here): a change is copied once onto direct children and each alarm checks only its own state.

## What is this? Every thing has a back (2026-12-24)

Owner's feedback, edited by the owner's proxy: "Sometimes the app shows me something and I don't know what it is." [Pictures](14-revolution-mockups.html#whats).

**Proxy's verdict (imagined, not tested).** "Yes, by 20 Jan" and the "Inside:" path work well. Its changes are applied below and not judged again.

| Proxy said | Now |
|---|---|
| Keep one-tap tick. | The circle ticks; the words turn over. |
| Get rid must be safe. | Undo right there, a bin you can find, and "this also gets rid of 3 things". |
| "Yes, no date" must not be big or naggy. | Small plain writing. |
| "You haven't decided" grates. | **Up to you**. |
| Wrong: let me just say what is wrong. | Say or type it. No picking which line. |
| Too many buttons. | **Done · Not now · Ask**; Wrong and Get rid sit under **More**. |
| Keep Done on notices. | **Done** stays beside **What's this?** |

**Touch the words and it turns over.** A line, a ring, a warning, an idea, a heading, a mark: touching it shows its back, and **touching words never changes anything**. No icon to find, because touching what puzzles you is what you do anyway. A thing you can finish also has a **circle** (a tick box on the widget): one tap there is Done, with Undo.

**The back is three lines, biggest first:**

1. **Must you?** One of **Yes, by 20 January**, a small **Yes, no date**, **No**, or **Up to you** (not decided).
2. **What it is, and what it is part of,** the whole chain: "A bill. Inside: Hall repaint, Home."
3. **Where it came from, and why now:** "You said, 2 March: 'scaffold, four two, by the twentieth'. Showing: due in 3 days."

| Shown thing | Its back says |
|---|---|
| Something you said or typed | Your exact words and the day |
| From a photo or a shared message | "From a school letter you showed, 4 March", and **not confirmed** until your Yes |
| A warning | Which rule raised it, in plain words, and what it is about |
| Jarvis's idea | "**No.** My idea, not yours." Written "Idea:", never in a thing's outline, no date, never rings until you take it |
| A sleeping job | "Quiet because Hall repaint sleeps till 2 March" is its why-now |
| A headline Jarvis worded | "Worded by AI from these two things. Nothing to do." |
| A word or mark ("faint", "still ringing") | One fixed line from a built-in word list |
| Something it cannot explain | "**I don't know** where this came from. It was here before I kept that." Never a guess |

**A rule for all of this design:** a word or mark that cannot be explained in one line is not shown.

**Ready, not thought up.** The exact words and how it arrived are kept the moment the thing is made, since they cannot be got back later. "Why now" is rewritten whenever its rule or date changes, by the same rule that shows the thing. Templates fill the lines; no model is needed, so it opens at once and offline.

**Right there on the back**

| Action | What happens |
|---|---|
| **Done** (or **Yes**, **Paid**) | When there is something to finish or confirm. |
| **Not now** | The same **Not until...** as everywhere. |
| **Ask** | Speak or type about this one thing. |
| **More: Wrong** | Just say or type what is wrong. It shows the fix and waits for Yes, written over the struck old one. Your quoted words are never rewritten. |
| **More: Get rid** | Gone from your days, with **Undo** right there and, if it holds others, "**This also gets rid of 3 things**". It goes to the **bin**: a "Bin" line at the end of See all, or say "what did I get rid of?"; **Bring back** from there. A warning: "**Warning off. The bill is still due on the 20th.**" Anything that still costs you shows in orange, as in the fold. |

**Hold** is the other half: hold any thing and talk, and your words are about it ("why the 20th?", "move it to Friday"; a change waits for Yes).

**Ask** can use a model. Its reply sits below in its own block, "**Extra, worded by AI. May be wrong**", with where the words went. It never writes or changes the three lines. With no signal: "I can't answer more without signal. What's above is what I know."

**On a notice** the three lines are already in the opened card, and one of its three answers is **What's this?** where there was Open; **Done** or **Paid** stays beside it. **Widget:** touching a row opens a small window with its back. **By voice,** "what's this?" means what just rang; if two did, it names both. **Screen reader:** activating a thing reads the three lines.

**Private.** Kept words are as private as the thing: locked, the back says only "Unlock to see what this is"; hidden things follow your sign; **forget** and delete for good erase the words too; money and health are not read aloud.

**What it costs:** a circle on each thing you can finish, Wrong and Get rid are one tap further in (you asked for them right there), and your exact words are stored.

## Weekly

A short letter: a sentence each for what Jarvis already checked (past fortnight, next four weeks, to do, waiting, projects, checklists, maybe, new ideas), and **about three questions**, answered by touch. Any sentence opens to walk through it. This carries the whole review more lightly than G20 asks: judge it in use.

## What you are sending

Google [says](https://aistudio.google.com/docs/pricing) free-tier data is used to improve its products.

- **First run, one question, about family, health and money:**
  - **Send nothing I say.** Only the phone's own rules read it (dates and times; much weaker).
  - **Keep family, health and money on this phone.** The phone spots these by word lists and names, and **will miss some**.
  - **Send it, names and amounts swapped.**
- **At the moment of speaking or typing**, one line under the words says which happened: "**Stayed on this phone**" or "**Sent to Google**". When sent, it says what could not be hidden: that there is a child, a parent's medicine, a bank matter. Swapping a name does not hide the subject, and what is sent cannot be called back.
- **To keep one thing here**, touch **Keep this here** before you speak.
- **Voice:** to keep sound on the phone it must be turned into words here. Where on-phone speech cannot (Hindi is beta, mixed speech untested), it says "I cannot hear this here. Type it, or send it?" and waits.
- **Before any photo leaves**, a stop: the picture, **cover parts** with your thumb, and **Send the words only** (read on the phone by [on-device text recognition](https://developers.google.com/ml-kit/vision/text-recognition/v2), names hidden), **Send the picture**, or **Keep on phone**. Handwriting reads badly on the phone.
- Words sent have known names and amounts swapped for stand-ins. It does not catch everything.
- "Keep this here" sends nothing. Live talk sends your voice whole, so it is off until you turn it on.
- The note, search, reminders, Calm me, Get help and Quiet never need to leave the phone.

## Only for me: your sign

The owner's idea. **There is no lock icon, no hidden folder and no password box. The note simply has a second side that only your sign brings out.**

**Proxy's verdict (imagined, not tested): wants it, "fine".** It accepts that counts show less, and that the sign hides without scrambling. Four changes, made below and not judged again:

| Must change | Now |
|---|---|
| Moving to a new phone on purpose must carry hidden things; only a lost or broken one may lose them. Say so at first hide. | Move to a new phone; "only on this phone" at first hide. |
| Family know the phone's lock and could reset the sign. | A big **Stop** on a notice that keeps coming back. |
| When hiding, say if it has gone or will still go to Google. | One line on every hide. |
| Practise the shape when setting it. | Three tries with the line showing. |

**In one plain sentence, said once when you set it up:** "This hides things from anyone looking at Jarvis; it does not scramble them."

**Setting the sign.** Draw it, then draw it twice more with your line showing and "that's it" or "try again". After that no line ever shows.

**Hiding.** Touch **Only for me** on any sentence, or say it as you type. You can also let the phone hide money and health by word lists (it will miss some). At the first hide: "**Hidden things live only on this phone.** Moving to a new phone takes them. Losing or breaking this one loses them." Every hide then says which is true: "**Never sent to Google**", "**Was waiting to be sent: stopped**", or "**Already sent to Google. Hiding cannot call it back.**" A hidden thing is never sent afterwards.

**Moving to a new phone, on purpose.** With the old phone in hand, draw your sign and choose **Move to a new phone**. The new phone takes everything, hidden things and sign included, using a one-time code the old one shows; nothing is left on a server. It is new work, needs both phones working, and on newer Android may need permission to reach the other phone. Android's own phone-to-phone copy can be set to include these files and leave them out of cloud backup, but whether it works for an app installed this way is not checked, so it is not relied on.

**Opening.** Press on **Write** (always in the same place), and without lifting draw your own small shape. No trail shows. A wrong shape does exactly what no shape does: nothing, no message. Hidden lines then appear in their own places, marked with a thin edge. They close when the screen turns off, the phone is folded or put face down, you leave, after 30 seconds untouched, or with one tap. Screenshots and the recent-apps picture are blocked while open. If you cannot draw, a secret word typed in Write does the same.

**Why not the fingerprint:** every finger enrolled on the phone passes, perhaps a child's or a partner's. It is offered only with that warning.

| Place | Without your sign |
|---|---|
| Note, widget, story pages, weekly letter, drafts | Hidden things are simply not there. |
| Reminder (locked or not) | It still rings at its time and says only "Reminder". No date slips. |
| Typing or asking | "**Nothing I can show here.**" The same words whether it is hidden or never existed, so it neither leaks nor lies. |
| See all and counts | Count only what is shown. With the sign: "53, and 4 only for me". |
| Voice | Never speaks a hidden thing, even when open. |
| Get help, Calm me, Quiet | **Never need the sign.** Get help says "Call my person", with no name until tapped. |

**Forgetting it.** Ask for a new sign with the phone's own lock. Family may know that lock, so it takes effect only **a day later**, and until then a notice stays on the lock screen and in the shade with a big **Stop**. Swipe it away and it comes back. Stop needs no unlock and cancels at once, then says "Someone asked for a new sign at 15:10". If Jarvis's notices are turned off, the reset does not go ahead. Nothing is ever deleted by forgetting or by wrong tries.

**How strong, honestly: it is hiding, not a safe.**

- **Stops:** a glance over your shoulder at a closed note, a borrowed phone, a child tapping about.
- **Does not stop:** someone watching you draw; someone who has your phone and its lock for a whole day while you do not see the notice; spyware; a computer with debugging access (whether this build allows that is not checked); someone who makes you open it.
- **Not covered:** the original photo in your gallery, the messages app after you send, the phone's own call log after Get help, and anything already sent to Google or the database before you marked it.
- **To be true to this**, hidden things are left out of the database copy, exports, logs and cloud backup. So **a lost or broken phone loses them**; a planned move does not.

## Calm, help, quiet

**Write** on the left; **Calm me · Get help · Quiet** under the thumb, same place, offline. Calm me is a minute of slow breathing on screen; vibration only if you choose it. You pick a trusted person so that on a bad day one tap on Get help can ring them; without one it shows calm words only. A crisis day turns plain: trusted person, emergency line, breathe, and only what truly cannot wait. You choose the person, and the screen says: **nothing is ever sent or called unless you tap.**

## The first week

No check-ins, one sound per timed thing, no "offer" of anything new. Only the note and photos.

## The phone around the note: nothing kept by default

Each part was asked "do we need this at all?". Counted from the code. **Every removal needs the owner's yes.**

| Today | Proposed | What you lose |
|---|---|---|
| 2 app icons | 1 | Keep "Jarvis Talk" until the Google Home wake works without it. |
| Modes: Active, Always listening, Payment, Accessibility | None. **Quiet**, and "answer to my name", off until you say | Always listening. |
| Payment mode | Gone with its cause: no accessibility service, no drawing over apps | Gemini being driven for you ([15](15-revolution-code.md)). Until then it stays. |
| 2 shortcuts | Write, Calm me, Get help | |
| 5 quick tiles | Talk, Quiet | |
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
| W1-W11 | Offline truth; one small thing; missed and cannot-miss always shown; worries put down; Calm me, Get help, Quiet; check-ins after a yes and never in week one; "what do you know about me?" with forget; lock screen says only "Important reminder" for money, health, family; no diagnosis or "you should". |
| Also asked | Persona and clips outside the note; songs and keys by asking. |

## Today or later, and cost

Today: the note, faint writing, the photo stop, on-phone text reading for print, widget, tile, reply box, fold. Later: [A2UI in Compose](https://developer.android.com/develop/ui/compose/agentic) (alpha), good on-phone speech (Hindi [beta](https://developers.google.com/ml-kit/genai/speech-recognition/android)), an on-phone model. The note costs no call; capture one (about 1,500 tokens in, 100 out, estimated in [9-redraw.md](9-redraw.md)); photo and weekly letter one each. Free daily limits not verified.

## What we took from 2027 Android, and refused

| Seen | Took | Refused |
|---|---|---|
| [A2UI 1.0](https://developers.googleblog.com/en/a2ui-10-build-delightful-fast-reliable-agentic-experiences/), 11 Nov 2026 | Message shape and component fence | Its [Compose library](https://developer.android.com/jetpack/androidx/releases/a2ui-compose) for now: alpha, still 0.9.1 |
| [Material 3 Expressive](https://blog.google/products-and-platforms/platforms/android/material-3-expressive-android-wearos-launch/) (2025) | Springy motion, shape morphing, haptics on snapping, live notices | Blur (battery, half-shown private words), wallpaper colours, shapes with no meaning |
| [Metric style](https://developer.android.com/develop/ui/views/notifications/metric-style), Android 17 | The leave-by countdown | Using it for the all-day note |
| [App bubbles](https://android-developers.googleblog.com/2026/06/Android-17.html) | Jarvis over apps with no permission | |
| [Best of Play 2026](https://blog.google/products-and-platforms/platforms/google-play/best-of-play-awards-2026) (summaries only): Wispr Flow, Notability | Speak from anywhere; a page you write on | Streaks and daily puzzles |

## What still breaks something asked for

Phone as the record reverses ADR-001; no modes or overlay reverses ADR-023 and ADR-034; the proxy once wanted ordinary browsing screens. Each needs the owner's yes.

## Try for one week

The note (with See all), small facts and the school photo, beside today's app. **It fails on one missed date, one wrong or unfound fact, or one early nag.**
