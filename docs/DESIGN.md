# FullAiContr – Architektur (AI-Coding-Agent für Android)

Android-App: Chat + **Agent-Modus** mit Tool-Calling, Datei-Tools auf Workspace, Subagenten, Diff-Anzeige, Datei-Explorer.
Java, Single-Module `:app`, Package `com.fullaicontr`, minSdk 26, keine neuen Abhängigkeiten außer AndroidX-Bestand.

## Neue Bausteine

### 1. `Workspace.java` – Workspace-Verwaltung
- Root: `context.getExternalFilesDir(null)/workspace` (Fallback `getFilesDir()`).
- `File resolve(String relPath)` – normalisiert (`..`-Segment), wirft `IllegalArgumentException` bei Exit aus Root (Path-Traversal-Schutz).
- `List<String> listFiles(String relDir, boolean recursive, int maxEntries)` – sortiert (Dirs zuerst), capped.
- `String tree()` – kompakter Baum-Text (max. 200 Zeilen) für den System-Prompt.
- `readFile(relPath)` / `writeFile(relPath, content)` / `deleteFile(relPath)` / `exists/size`.

### 2. `tools.ToolResult.java` – Datensatz
`boolean success; String output; String diff;` (+ statische Helfer `ok(output)`, `fail(output)`).

### 3. `tools.FileTools.java` – Datei-Tools (alles statisch, workspace-gebunden)
| Tool | Argumente | Verhalten |
|---|---|---|
| `list_files` | `path` (default "."), `recursive` (bool, default false) | Verzeichnis-Listing, max 200 Einträge |
| `read_file` | `path`, `offset` (Zeile, optional), `limit` (Zeilen, default 400) | Text mit Zeilennummern-Präfix `N→` |
| `write_file` | `path`, `content` | Schreibt/überschreibt; Result.diff = Unified Diff gegen alten Stand |
| `edit_file` | `path`, `oldText`, `newText`, `replaceAll` (bool, default false) | str-replace; Fehler wenn `oldText` nicht eindeutig/nicht gefunden; diff im Result |
| `delete_file` | `path` | Löscht Datei; diff = entfernter Inhalt-Kennzeichnung |
| `search_files` | `query`, `path` (default "."), `regex` (bool) | Textsuche über Dateien (Case-insensitive), Treffer als `path:zeile: ausschnitt`, max 50 |
| `find_files` | `pattern`, `path` (default "."), `maxResults` (default 100, max 200) | Glob-Dateisuche (z. B. `**/*.java`), workspace-relative Treffer; Symlinks werden übersprungen |

Schemata als JSON (OpenAI-`parameters`-Stil, aus denen Anthropic `input_schema` und Gemini-Parameter abgeleitet werden).

### 4. `tools.ToolCall.java` – geparster Modell-Call
`String id; String name; String argsJson;` — Protokoll-neutral.

### 5. `tools.ToolRegistry.java`
- `static JSONObject schemasJson()` – `tools`-Array (openai-Format).
- `static List<ToolCall> parseToolCalls(String protocol, JSONObject response)` – extrahiert:
  - openai: `choices[0].message.tool_calls[]` (`id,function.name,function.arguments`)
  - anthropic: `content[]` Blöcke `type=="tool_use"` (`id,name,input`)
  - gemini: `candidates[0].content.parts[]` mit `functionCall` (`name,args`; id = generiert)
  - openai-Text-Fallback: Codefence `ooled…ooled` mit JSON `[{"name","arguments":{...}}]`
- `static ToolResult execute(ToolCall, Workspace)` – dispatch auf FileTools + `task` (Subagent) + `get_workspace_tree`.
- `static JSONArray toolResultsMessages(...)` – Protokoll-spezifische `tool`/`tool_result`/`functionResponse`-Nachrichten (in ApiClient verwendet).

### 6. `SubagentManager.java` – Subagent-System (Task-Tool)
- Rollen: `planner` (zerlegt Aufgabe, kein Schreiben), `explorer` (liest/analysiert), `coder` (implementiert), `reviewer` (prüft Ergebnis).
- `task`-Tool-Schema: `{role, prompt}`.
- Eigener Loop: frische Message-Liste = Rollen-Systemprompt + Workspace-Baum + Aufgabe; **keine** Verschachtelung > 2 (ThreadLocal-Tiefe); Ergebnis = finaler Text (max. 4000 Zeichen) → an Eltern-Loop als Tool-Result.
- Ruft `ApiClient.callSingleForAgent(...)` (gleiche Engine) – kein UI-Bezug, JVM-testbar.

### 7. `AgentLoop.java` – die Schleife
```
run(entry, prefs, history, userText, Listener):
  messages = [system: Basis-Agent-Prompt + tree()] + history + [user]
  bis maxIter (Prefs, default 12):
    resp = ApiClient.callSingleForAgent(entry, prefs, messages, toolsSchemas)
    wenn ToolCalls: Listener.onToolCall(name, args, status=RUNNING)
                    result = ToolRegistry.execute(...)
                    Listener.onToolResult(name, result)  // UI-Karte updaten
                    messages += [assistant(tool_calls), tool-results]
                    continue
    sonst: return finaler Text (Listener.onDone)
  Abbruch: maxIter erreicht → Hinweistext; Loop.cancel() über Generation-Guard + ApiClient.cancelActiveCall()
```
- `Listener` (Interface, UI-thread via Handler): `onToolCall(call)`, `onToolResult(call, result)`, `onText(chunk)` (in v1: finaler Text), `onDone(fullText)`, `onError(msg)`.
- Fehlertoleranz: einzelner Tool-Call-Exec-Fehler = `ToolResult.fail` zurück ans Modell (selbstheilend), nur Protokoll-Fehler beendet Loop.

### 8. `ApiClient`-Erweiterung
- `callSingleForAgent(entry, prefs, JSONArray messages, JSONObject tools)` → liefert rohen `JSONObject`-Body der Antwort (für `ToolRegistry.parseToolCalls`).
  - openai: `tools` + optional `tool_choice:"auto"` im Body; anthropic: `tools:[{name,input_schema}]`; gemini: `tools:[{functionDeclarations:[...]}]`.
  - llama.cpp/gradio/uai: keine Tool-Native → Text-Fallback-Parsing (Registry).
- Bestehende Chat-Pfade unverändert (Rückwärtskompatibilität der 62 Tests).

### 9. `DiffUtil.java` – Unified Diff
- `String unifiedDiff(String oldText, String newText, String path)` – LCS-Zeilen-Diff, Kontext 3, `---/+++`-Header, cap 2000 Zeilen (Danach `… (gekürzt)`).
- `boolean isDiff(String s)` – fürs Rendering.

### 10. `SyntaxHighlighter.java` – einfaches Highlighting (Spannable)
- Keywords für java/kotlin/python/js/ts/c/cpp/xml/html/css/sh/md (Tabellen), Strings, Zahlen, Kommentare (`// # /* <!--`).
- `Spannable highlight(String code, String lang)` – farblos bei unbekannter Sprache.

### 11. `FileExplorerActivity.java` – Datei-Browser
- RecyclerView-Baum (Verzeichnisse ein/ausklappbar), Aktionen: neue Datei, neuer Ordner, löschen, umbenennen (Dialog), antippen = Viewer.
- Viewer/Editor: `EditText` (monospace) mit `SyntaxHighlighter`-Vorschau-Toggle, Speichern-Button, Diff-Bestätigung beim Schließen mit Änderungen.
- Ergebnis an MainActivity (Agent-Kontext) optional als `@pfad`-Mention zurück.

### 12. UI-Anzeige des Loops (ChatAdapter/ChatMessage)
- `ChatMessage` erweitert: `TYPE_TOOL = 3`, Felder `toolName, toolArgsSummary, toolStatus (0=running,1=ok,2=fail), toolDetail (args+output), toolDiff`.
- `item_tool_call.xml`: Karte (MaterialCardView) – Kopfzeile `🛠 <name> <status-icon>`, Untertitel args-Zusammenfassung (z. B. `path=src/Main.java, 42 Zeilen`), einklappbar: Detail-TextView + Diff-Block (monospace, +/- grün/rot via Spannable).
- Diff-Kurzform in der Kopfzeile: `+12 −3`.

### 13. MainActivity-Verdrahtung
- Menü/Toggle **„Agent"** (SwitchCompat in Toolbar): an → `sendMessage()` startet `AgentLoop` statt Plain-Call; aus → bestehendes Verhalten.
- Toolbar-Button 📂 → `FileExplorerActivity`.
- Stop-Button: Generation++ + `Loop.cancel()` + `ApiClient.cancelActiveCall()`.
- Agent-Ergebnis-Texte (Schritt-Zusammenfassung) landen als normale Bot-Message mit Meta-Zeile `Agent · N Tools · Provider · Latenz`.

### 14. System-Prompt (Basis, deutsch+kompakt)
Rolle (Coding-Agent), Workspace-Regeln (nur relative Pfade), Arbeitsweise (erst lesen → planen → kleine Edits → Diffs erklären), Tool-Empfehlungen (read vor write; edit_file mit genug Kontext; explorer-Rolle für Recherche), Anti-Loop-Regel (max. 2 fehlgeschlagene identische Calls → neu planen).

### 15. Prefs (neu)
`agentModeEnabled (bool, default true)`, `agentMaxIter (int, 12)`, `agentAutoApprove (bool, default true)`, `agentVerbosity` (0=leise,1=normal).

## Tests (neu, JVM – Regel: echte org.json)
| Klasse | Deckt ab |
|---|---|
| `WorkspaceTest` | resolve-Containment (Traversal blockt), listFiles-Sortierung/Cache, tree-Cap |
| `FileToolsTest` | Datei-Tools inkl. edit_file-Eindeutigkeitsfehler, Zeilennummern-Read, search/Glob |
| `DiffUtilTest` | identisch → leer, insert/delete/replace, Kontextfenster, Cap |
| `ToolRegistryTest` | parseToolCalls für openai/anthropic/gemini + Text-Fallback, 15 eingebaute Schemas wohlgeformt |
| `AgentLoopTest` | Loop mit Fake-Engine: 2 Tool-Calls → Endtext; maxIter-Abbruch; Tool-Fail → Retry; Subagent-Task-Rolle |
| `SyntaxHighlighterTest` | Kommentar-/String-Span-Abdeckung, unbekannte Sprache = kein Crash |
| `SubagentManagerTest` | Rollen-Prompts enthalten Workspace-Baum; Rekursionslimit |

Bestehende 62 Tests müssen unverändert grün bleiben.
