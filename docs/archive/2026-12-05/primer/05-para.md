# 05. PARA

**PARA** is a method for organising personal information, created by Tiago Forte (*Building a Second Brain*, 2022).
It is the basis of one of Jarvis's two candidate ontologies.

## The four categories

| | Definition (Forte) | Example for Sam |
|---|---|---|
| **Projects** | A short-term effort with a goal and an end | "Ship ticket TICKET-123 by Friday"; "Plan a birthday party" |
| **Areas** | An ongoing responsibility with a standard to keep, and no end date | Health; Home; Money; Work |
| **Resources** | A topic of ongoing interest, no responsibility attached | Graph databases; photography |
| **Archives** | Anything inactive from the other three | A finished project; an area you no longer look after |

## The core idea: organise by actionability

Most people file by *topic* ("this is about cooking"). PARA files by *how soon you'll act on it*:

```
most actionable  →  Projects  →  Areas  →  Resources  →  Archives  →  least actionable
```

The question isn't "what is this about?" but **"where will I use this next?"** A cooking tip goes in the Project
you need it for now; if none, in the Area it supports; if none, in a Resource; when it stops mattering, in the
Archive.

## Things move

Placement reflects *current* actionability, not a permanent property:
- A Resource becomes a Project when you decide to act (an interest in cameras → "buy a camera by March").
- A Project's material moves to the Archive when the project ends.
- An Area can be archived when the responsibility ends (you move out of a flat).

## Projects serve Areas

Every project moves some area forward: "renew passport" serves Admin, "fix the leaky tap" serves Home. This link is
the backbone of the method. Areas say what you care about keeping up; projects are the bursts of effort that keep
it up.

## How to tell Area from Resource

The most common confusion. A useful test: **if you ignored this for a month, would some standard in your life
slip?** Yes → Area (a responsibility). No → Resource (an interest).

## The rest of Forte's method

- **CODE:** Capture, Organise, Distil, Express. Capture freely; organise later; distil to the essence; use it.
- **Just-in-time organisation:** don't file carefully at capture time; sort when you actually need it.
- **Progressive summarisation:** refine notes in layers (highlight, then highlight the highlights) as you reuse them.
- **Intermediate packets:** small reusable building blocks (a checklist, a summary, a template) that you assemble
  into bigger outputs.
- **Keep it shallow:** four top-level categories, few levels below.

## What PARA is not

- **Not a task manager.** PARA organises notes and information. Forte keeps actions in a separate task app. So PARA
  has no native idea of tasks, routines, obstacles or events.
- **Not a type system.** "Resource" isn't a kind of note; it's a place where notes live. Making "Resource" compete
  with "Note" as a type is the most common bug when people turn PARA into a data model.
- **Folder-based.** Each item lives in exactly one place. A graph can link an item to many things, which raises the
  question of whether the single home is still needed (see primer 09).

## Turning PARA into an ontology

The usual translation:
- Projects, Areas and Resources become **container nodes** with their own properties (outcome, deadline, standard).
- Archive becomes a **state** (a timestamp), not a container.
- Content types (what something *is*: a task, a note, a how-to) are a separate question from where it lives.
- Each content item gets **one home** relationship, plus optional cross-links.
- New captures with no home yet form an **inbox**, to be sorted later.

An important nuance: inside PARA, "where it lives" really means "**how actionable it is**". Moving a note from a
Project to a Resource changes its urgency and lifecycle, not just its shelf.

## Key takeaways

- Projects (goal + end), Areas (standard, no end), Resources (interest), Archives (inactive).
- Organise by actionability, not topic; placement changes as actionability changes.
- Every project serves an area; the "would a standard slip?" test separates Areas from Resources.
- PARA organises information, not actions or people; a full assistant needs more than PARA alone.
