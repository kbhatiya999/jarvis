# Voice support helper (idea, not built)

## What the owner asked for (chat, 2026-12-24)

- No all-at-once tutorial; nobody finishes one.
- A separate voice system that knows the app: it sees the current screen, says what each thing is for, answers questions, and teaches by doing what the person is really doing.
- When the person says what they want to do, it teaches them and guides them to the right screen and spot.
- It spends tokens, so the person starts it and stops it on purpose. It is a support bot.

## What the proxy needs from it (imagined use)

1. Get me through what I asked, on the screen I am on, one short step at a time; show the spot and notice whether it worked. Say when it does not know.
2. Never do anything for me without asking.
3. Be obviously on or off; one tap ends it. Before it starts, say what it sees and where that goes. It must not be confused with "● Listening".

It must match what is on screen right now, and say when it cannot see (phone settings, another app).

## One way to do it (to be designed and checked, not decided)

Jarvis draws its own screens, so it could tell the helper in words what is showing instead of sending pictures, and draw its own highlight on the spot. That is likely cheaper and more exact. Words from the screen can still hold plans and an email address, so it is not private just because no picture is sent. Outside Jarvis it would have to say it cannot see.

## What others do (web, 2026-12-24; pages read, nothing tried)

| Product | What its page says |
|---|---|
| [Gemini Live](https://blog.google/innovation-and-ai/products/gemini-app/new-gemini-live-agent/) | Talks about a shared screen or camera. Nothing about pointing at things on the phone screen |
| [ChatGPT voice](https://openai.com/index/introducing-gpt-live-1-2/) | Screen sharing on phones for paid plans. Nothing about highlighting |
| [Copilot Vision](https://support.microsoft.com/en-us/microsoft-365-copilot/get-started-vision-microsoft-365-copilot) | Camera only on phones; on computers may highlight, will not click |
| [Zynnex TARS](https://zynnex.in/sdk) | Claims an in-app helper that reads the screen, speaks and highlights: the closest match. A sales page with no evidence of use |

No evidence was found that Android apps in general have replaced tutorials with this.

## Open before building

- **Free tier (D-130).** The [Live API](https://aistudio.google.com/docs/live-api) takes audio and frames and can call functions. Its free limits were not confirmed: search snippets disagree, one showing only 20 requests a day. Check the limits shown for the real key.
- What the app already has for live voice has not been looked at for this.
- The unclear result card (W52) still needs fixing: the helper does not replace it.
