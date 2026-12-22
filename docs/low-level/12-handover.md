# 12 · Hand-over: a real conversation instead of copy and paste

Back to [the overview](README.md). Written 2026-12-22 for discussion. agy mapped it; code facts were checked, outside facts are marked.
Nothing is built. The inbox's role is the next discussion.

## Today

The words are put on the clipboard, Gemini's app or website is opened, and an accessibility helper types and presses send. It is **one
way**: reading the answer is switched off in code (`geminiReadReply` is always `false`), and Jarvis learns the outcome by polling the
database. The web opens a new tab each time (no `EXTRA_APPLICATION_ID` anywhere).

**Choices that should go:** "Paste myself / Type it, I send / Type and send"; "Open App / Open Web / Copy"; "Open Gemini in the browser";
and four flags that can only have one value (`geminiReadReply`, `geminiSendUnreadable`, `geminiSpeakForMe`, `switchAccount`).

## What you want

Talk, and Jarvis (as voice coach) sorts it. It goes into one temporary conversation, Gemini answers in the same place, back and forth,
fast, and the conversation is deleted once settled.

## What can carry that

| | Drive the Gemini app or website | Jarvis holds the session, over the Gemini API |
|---|---|---|
| Back and forth | Scraped from the screen; breaks when the page changes | Real turns |
| Create, share, delete a chat | No public API found | Ours to create and delete |
| Speed | Switching apps and tabs | No switching |
| Loses | Reliability; automating the screen may break Google's terms (not verified by us) | The Gemini app's own history and subscription features |

**Proposed: Jarvis holds the session**, and runs the memory tools itself (function calls it executes against the store). That does not
depend on Google running our database connector, and it keeps the store replaceable.

```text
domain port:  open(topic) · send(turn) · replies() · settle() · delete()
states:       queued → sent → answered → (you reply) → settled → deleted
```

## Two catches to settle first

1. **Privacy on the free tier.** Google's API terms (2025 versions we found; check the current page) say unpaid content may be used to
   improve products and read by reviewers, and ask you not to send personal information. With billing on, it is not used that way. Your
   voice talks already go through an API key.
2. **Remote connectors by model.** Google's docs say the API's own remote MCP does not yet work with Gemini 3 models. Running the tools
   ourselves avoids this.

Sources: [API terms, 2025-09-25](https://ai.google.dev/gemini-api/terms-archive/terms_09_25_25) ·
[Interactions API](https://ai.google.dev/gemini-api/docs/interactions-overview)
