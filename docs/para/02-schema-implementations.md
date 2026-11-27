# 02. How people implemented PARA as a schema

Searched for Neo4j / property-graph PARA schemas first. **None found.** What exists falls into three groups.

## A. Relational-style tools (the common case)

### Notion: linked databases
- Separate databases for Projects, Areas, Resources, Tasks, Notes, joined by **relation properties**.
- Typical guidance: create an Areas database, link it to Projects with a relation, so each Area page shows its
  related projects, tasks and notes.
- Thomas Frank's template allows Areas to contain both Projects and Resources.
- **Pitfall:** moving a page between databases loses its relations. That is a real cost of "Archive as a
  different database"; a status flag avoids it.
- **Pitfall (practitioner report):** defining Areas too early, before seeing your Projects, pigeonholes the
  projects.

### Obsidian: frontmatter plus Dataview
- Convention: `type: project | area | resource` on every note, plus link properties such as
  `project: "[[Project Alpha]]"` and `status`.
- Dashboards come from Dataview queries over frontmatter. Without consistent properties, queries silently
  return incomplete results.
- A Teslasoft vault skill lists a canonical frontmatter schema for PARA types (page not fully readable;
  field names unverified).
- No single canonical schema exists; the `type` + link-property pattern is inferred from several sources.

### Tana and Capacities: object / supertag models
- Tana: a supertag says what something *is* (`task`, `project`); fields hold relations; stacking tags merges
  fields. Tana's site says PARA suits it. No dedicated PARA template was found.
- Capacities: object types for each PARA bucket. One user found **archived notes still showing in other
  sections**, so archive filtering must be explicit.

## B. Neo4j personal-knowledge projects (none mention PARA)

| Project | Relevance |
|---|---|
| [okolovmark/kb](https://github.com/okolovmark/kb) | Notes, tasks and session history in one Neo4j graph. Items have a **scope**: global, personal, or a project directory. Closest in spirit to Projects vs Areas. |
| [sm010422/personal-knowledge-graph-mcp](https://github.com/sm010422/personal-knowledge-graph-mcp) | MCP server giving Claude long-term memory in Neo4j 5 Community. Same shape as our setup. |
| [LeeChanJu/knowledge-os](https://github.com/LeeChanJu/knowledge-os) | Governance flow: Proposal, then Approval, then canonical graph. Relevant if the agent should propose rather than write. |
| [shivamshinde123/personal-knowledge-graph-agent](https://github.com/shivamshinde123/personal-knowledge-graph-agent) | SQLite + Chroma + Neo4j with a LangGraph agent. Heavier multi-store design. |

Two of these were later read in detail: see [04-neo4j-repo-schemas.md](04-neo4j-repo-schemas.md).

## C. General Neo4j modelling guidance

- Define node types, relationship types, properties, unique keys and constraints before writing Cypher.
- Use directed, verb-style relationship names (`EMPLOYS`, `REPORTS_TO`).
- OWL ontologies can be imported with neosemantics (n10s) if a formal ontology is wanted.
- One unverified suggestion from the search: four labels (Project, Area, Resource, Archive) with
  `BELONGS_TO`, `PART_OF`, `ARCHIVED_FROM`. No source backs this layout, and it contradicts our primer's
  point that Archive should be a state, not a container.

## Sources

- [Notion PARA guide (oriol-sesac)](https://oriol-sesac.notion.site/Using-the-PARA-Method-with-Notion-4b2db4748001449cb83b2774c5ccef7f)
- [Thomas Frank PARA template for Notion](https://thomasjfrank.com/para)
- [Obsidian forum: PARA/Zettelkasten vault template](https://forum.obsidian.md/t/para-zettelkasten-vault-template-powerful-organization-task-tracking-and-focus-tools-all-in-one/91380/14)
- [Obsidian forum: PPV vault system](https://forum.obsidian.md/t/help-me-to-find-a-method-like-ppv-vault-system/24130)
- [Tana supertags](https://tana.inc/docs/supertags)
- [PARA in Capacities (Medium)](https://medium.com/@tj.ferrell/how-to-set-up-para-in-capacities-de8741d35daa)
- [Capacities: creating PARA](https://docs.capacities.io/tutorials/creating-para)
- [Designing a Knowledge Graph with Neo4j (Medium)](https://medium.com/@vdondeti.naidu/designing-a-knowledge-graph-with-neo4j-ontology-data-modeling-and-real-world-graph-thinking-77b29a02a217)
