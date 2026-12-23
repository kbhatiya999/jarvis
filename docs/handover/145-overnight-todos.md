# Plan 145: to-dos built overnight, 2026-12-23

The owner asked for the work to be complete by morning. Built from [the to-do list](../design-v2/todos.md): items that need no owner answer,
no phone step and remove nothing. Android and shared only. No tests, installs or pushes. Each section says whether it was compiled.

---

### 145/2.1 A direct change no longer skips review for the whole talk

[T23](../design-v2/todos.md#t23). a talk with a direct change still holds its other suggestions for review (OutboxReview.planHold).
- **Not done:** if every suggestion is about the directly changed item nothing is held; appointment and date changes themselves are T45.
- **Not compiled when committed, not tested.**

### 145/3.1 'What can I do now?' matches you

[T30](../design-v2/todos.md#t30). errands is an accepted context everywhere; Time and Energy filters show only when something carries a value.
- **Not done:** nothing writes minutes or energy yet; the skill text changed, so paste it into Gemini again (owner step).
- **Not compiled when committed, not tested.**

### 145/4.1 One rule for a stalled project

[T31](../design-v2/todos.md#t31). a project with a waiting-for or an upcoming appointment is not stalled, decided in one place (StalledProjects).
- **Not done:** the Gemini skill's own audit query and the Area screen are unchanged.
- **Not compiled when committed, not tested.**
