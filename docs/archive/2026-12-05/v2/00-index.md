# Jarvis v2: start here

Status: **draft, 2026-11-27.** Scope is not final. Nothing here is applied to any graph.

v2 is built **from one use case at a time**. Each use case lists what the user needs; the schema grows only
as far as the use cases require. Anything a use case doesn't need is listed as deferred, not designed.

| Doc | What it is |
|---|---|
| [01-usecase-day-went-sideways.md](01-usecase-day-went-sideways.md) | Use case 1, written from kb's side: what he says and what he needs back |
| [02-schema-basic.md](02-schema-basic.md) | The smallest **PARA-backbone** schema that serves use case 1 |
| [02b-schema-basic-want-backbone.md](02b-schema-basic-want-backbone.md) | The earlier alternative (one `Want` type, Area only), kept for comparison |

Background (not part of v2, still the reference): [../schema/01-model.md](../schema/01-model.md) (D′.1),
[../usecases/](../usecases/00-index.md) (the six full dry runs), [../para/](../para/00-index.md) (PARA research and
comparison).

## Decisions taken for this draft (change freely)

1. **One use case first**, the most common shape in the real export. Others are added one by one.
2. **Backbone: PARA** (`Project`, `Area`, `Resource` containers, one `IN` home per item), as you asked. The PARA
   comparison favoured the other backbone ([../para/06-comparison-with-d1.md](../para/06-comparison-with-d1.md));
   its gaps are fixed in 02 with a shared `:Want` label. The alternative is kept as 02b.
3. **Android only, shared logic in `commonMain`** ([../../AGENTS.md](../../AGENTS.md)); no iOS work.

## Open scope questions

- Which of the other five use cases are phase 1? (02 bed trap, 03 critical ticket, 04 money, 05 people, 06 saying no)
- Is the person model (patterns, predictions, lessons) in v2 or later?
- Who writes the graph on each turn: a cheap on-device model or a bigger one? (This decides how small the
  vocabularies must stay.)
