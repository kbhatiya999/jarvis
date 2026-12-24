# What a 2027 assistant can do

Checked 2026-12-24 by the `ai-voice` agent from web pages read through summaries. Costs are estimates.

**Privacy first:** Google's [pricing page](https://aistudio.google.com/docs/pricing) says free-tier data is used to improve its products. Money, health and family words sent today fall under that, and the app should say so.

| Capability | State |
|---|---|
| [Live voice](https://aistudio.google.com/docs/live-api), tools, camera or screen | Works, free; small daily limits on some models |
| [A2UI in Compose](https://developer.android.com/develop/ui/compose/agentic) | Alpha, speaks 0.9.1 |
| Default assistant (side button, screen context) | Works on Android; the person must choose it |
| [On-phone speech](https://developers.google.com/ml-kit/genai/speech-recognition/android) | Beta; Hindi beta |
| [Gemini Nano](https://developers.google.com/ml-kit/genai/prompt/android) | Newer phones only; tools experimental |
| [FunctionGemma](https://gemma.ai/models/functiongemma/) | Experimental for us: needs fine-tuning |
| [AppFunctions](https://developer.android.com/ai/appfunctions) | Android 16+, testers only |
| Driving other apps through AppFunctions | Not available to us |

## Five boldest uses

1. **Press over anything.** On a school message, hold the button and say "deal with this": dates, fee and a reply appear; nothing is sent without a yes. One call, 2-4 s. Fallback: share to Jarvis.
2. **Show it and talk.** Point at a bill: "is this the one on my list?" A still photo is one call; live video drains battery, so default to the still.
3. **The page builds while you talk.** "Too much today": three things slide to tomorrow as you speak, each with take-back. The model picks from a few trusted blocks and item IDs; the app fills in the facts, so amounts cannot be invented. Rules draw it with no model.
4. **Private ears.** Airplane mode: "remind me about the tablets at eight" is saved on the phone. No calls. Indian-language quality untested.
5. **Jarvis without opening Jarvis.** Ask Gemini what you owe this week and Jarvis answers. Experimental; money, health and family off by default.

Order: 3, then 1, then the still-photo half of 2. Trial 4. Watch 5.

**Not verified:** free daily limits, whether the owner's phone runs Nano, and side-button behaviour. The code already has live voice and an offline wake word.
