# PARA research notes

Web research (2026-11-27) on the PARA methodology and how people model it as a schema or graph.

| Note | What it covers |
|---|---|
| [01-para-summary.md](01-para-summary.md) | What PARA is, per the web sources; where sources disagree with each other |
| [02-schema-implementations.md](02-schema-implementations.md) | How people actually implemented PARA as a schema (Notion, Obsidian, Tana, Capacities, Neo4j projects) |
| [03-takeaways-for-jarvis.md](03-takeaways-for-jarvis.md) | Patterns worth borrowing, pitfalls, open questions |
| [04-neo4j-repo-schemas.md](04-neo4j-repo-schemas.md) | Actual labels, relationships and patterns from `okolovmark/kb` and `knowledge-os` |
| [05-para-graph-schema-draft.md](05-para-graph-schema-draft.md) | Draft PARA graph schema for Jarvis: containers, content types, edges, lifecycle, check script, mapping to D′.1 |
| [06-comparison-with-d1.md](06-comparison-with-d1.md) | Primer 09 comparison of the PARA draft against D′.1: ten real messages, gaps found, recommendation |

Our own primer already explains PARA in depth: [../primer/05-para.md](../primer/05-para.md). These notes add
the outside evidence and do not repeat it.

**Headline finding:** no published PARA-specific Neo4j / property-graph schema turned up. PARA schemas in the
wild are Notion relations, Obsidian frontmatter, and Tana/Capacities supertags. Graph-DB projects exist for
personal knowledge but none name PARA. A PARA graph schema is therefore our own design work.
