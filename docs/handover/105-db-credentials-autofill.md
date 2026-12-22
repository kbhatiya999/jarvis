# 105 Database credentials auto-fill

Owner, 2026-12-21: for the database-password way in, ask for nothing but the credentials file Aura gives when an instance is created. Paste its text, or pick the `.txt` file, and fill the form by itself.

### 105/1.1 Paste or pick the Aura credentials file

On the database-password screen (Memory login, "Database password"; reached from setup by "Use database password instead"), two buttons sit above the form:

- **Choose the .txt file** opens the system file picker (`OpenDocument`) on Aura's `Neo4j-<id>-Created-<date>.txt`. Only the first 20,000 characters are read.
- **Paste copied text** reads the clipboard's text.

Either way the text goes to `AuraCredentials.parse` (`core/memory/AuraCredentials.kt`, `AuraCredentialsTest`). It reads `NEO4J_URI`, `NEO4J_USERNAME`, `NEO4J_PASSWORD` and `NEO4J_DATABASE` lines (`#` comments, blank lines, quotes, spaces, BOM and Windows line ends tolerated), fills the Address, User, Password and Database fields, and ignores the other keys. Text with none of the four keys is refused with a message. Nothing is saved until "Test the connection" or "Set up memory" is tapped, as before; the password is still stored encrypted. The values are never shown in a message or logged, and the screen reports only "Filled in".

Trap: the clipboard is read only when "Paste copied text" is tapped, never on its own. Not checked on a phone yet.

### 105/1.2 The connector address comes from the file; a copy can be saved to Drive

**Connector address.** The Aura MCP address (`https://<id>.mcp-instances.neo4j.io`) shares the instance id with the database address (`neo4j+s://<id>.databases.neo4j.io`), so it is never asked for now. `AuraCredentials.mcpUrlFor` works it out (only for `*.databases.neo4j.io` hosts; `AURA_INSTANCEID` is the fallback). On the database-password screen it is shown as a note and saved into `MemorySettings.mcpUrl` together with the rest when "Test the connection" or "Set up memory" is tapped. In setup, the "copy the MCP address" step fills `mcpUrl` itself when a database address is already saved (the Gemini connector steps read `mcpUrl`). The paste box stays as a fallback for the Aura sign-in path. This does not change `connectionMode`.

**Save a copy.** "Save a copy (Google Drive)…" shows once an address and password are filled. A warning dialog says the file holds the password in plain text, then the system "save as" picker (`CreateDocument`, `jarvis-neo4j-credentials.txt`) opens, where the owner picks Google Drive or any folder. The app uses no Drive login or upload code of its own and writes only where the owner chose. The copy is rebuilt from the four fields (`AuraCredentials.toFileText`), so it can be pasted or picked back in.

Tests: `AuraCredentialsTest`. Not checked on a phone: the picker, and whether Drive appears in it.
