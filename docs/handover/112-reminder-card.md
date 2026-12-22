# 112 Reminder card with a persona combo

Owner, 2026-12-22: reminders show over whatever is open, with the persona moving and speaking from the stored assets.

### 112/1.1 The reminder card

A reminder (appointment or deadline alarm, and Jarvis offering to talk) now also shows a card over the app in use.

| Combo | From |
|---|---|
| Picture with a recording | pack stills and animated clips, the personal GIF folder; pack audio, the personal audio folder |
| Video with its own sound | pack `.mp4` clips |
| Picture with a spoken line | the persona's stored lines, spoken by its voice |

- `core-persona/.../persona/combo/PersonaCombo.kt`: the three kinds, pure. They take turns; rules about what plays when come later.
- `app/.../ReminderCard.kt`: the window, with Snooze 15m, Open and Close. It closes by itself after 20 s, or a little after the sound ends.
- No card in Payment mode (it is removed if the mode starts), on a locked or dark screen, without the permission, or when the persona has no
  stored pictures or videos. The notification is posted as before in every case.
- Sound is held back by the same gate as speaking up (`sensesForCard`, without needing active mode), by Quiet, a ringer not on ring, or
  anything already playing. The card then offers **Hear it**.
- Permission: **Permissions → Show over other apps**. Try it: **Persona plugins → Preview reminder card**.
- Built, not installed or seen on a phone. Not checked: how the card sits under Android's own heads-up notice.
