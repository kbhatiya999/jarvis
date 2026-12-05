# 03. Takeaways for Jarvis

The outside evidence mostly agrees with [primer 05](../primer/05-para.md). Points where it adds to or
challenges it:

1. **Type vs place are separate.** Obsidian's `type:` property plus a link property is the same split as our
   "content type vs home". Independent confirmation.
2. **Archive as a flag, not a container.** The Notion relation-loss and Capacities archive-leak pitfalls both
   come from treating Archive as a place. Model it as a status or timestamp.
3. **Project-to-Area link is optional in Forte's own view.** He prefers project-to-goal links. Decide whether
   Jarvis requires `Project -[:SERVES]-> Area` or allows it to be empty.
4. **Areas too early distort projects.** Let Areas emerge; don't pre-define a taxonomy.
5. **Active project cap of about 10 to 15** is a useful soft limit for an agent to surface.
6. **Inbox is common in practice** even though it is not in the acronym.
7. **No ready-made PARA graph schema exists.** Ours would be novel; closest prior art is scoped notes in
   `okolovmark/kb` and the propose/approve flow in `knowledge-os`.

## Open questions

- Resolved: see [04](04-neo4j-repo-schemas.md). Neither repo has container nodes; scope is a string in kb.
- Does Jarvis need Forte's Resources at all, or does a topic/interest node cover it?
