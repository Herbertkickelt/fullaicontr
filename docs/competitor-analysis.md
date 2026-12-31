# Konkurrenzanalyse: Top 5 AI-Coding-Agenten (Stand der Technik)

Zweck: Vergleichsmaßstab für den Umbau von GhostMax (Chat-App) → **FullAiContr** (AI-Coding-Agent-App für Android).

## Die 5 Referenzprodukte

| # | Produkt | Typ | Kern-Mechanik | Stärken relevant für uns |
|---|---|---|---|---|
| 1 | **Claude Code** (Anthropic) | CLI-Agent | Agent-Loop mit nativen Tool-Calls (Read/Write/Edit/Bash/Glob/Grep), **Subagenten (Task-Tool, isolierter Kontext)**, Skills/Hooks, Streaming | Tool-Loop-Architektur, str-replace-`edit_file` statt Ganzdatei-Rewrite, Subagent-Delegation |
| 2 | **Cursor** | IDE-Agent | Composer/Agent-Modus, Multi-File-Edits mit Apply-Modell, @-Kontext-Referenzen, Checkpoints | Kontext-Auswahl (@-Dateien), Diff-Review vor/nach Apply |
| 3 | **Aider** | CLI-Pair-Programmer | Repo-Map (Baum+Signaturen im Prompt), **diff-basierte Edits**, Git-Auto-Commit pro Schritt | Unified-Diff-Anzeige jeder Änderung, Repo-Kontext komprimieren |
| 4 | **Cline** | VS-Code-Extension | **Plan/Act-Modi**, Human-in-the-Loop-Freigabe (Approval) vor jedem File-Write/Befehl, Checkpoints, MCP | Anzeige des Agent-Loops als kollabierbare Timeline (Tool-Karten mit Status), Approval-Gate |
| 5 | **OpenHands / Replit Agent** | Autonomer Cloud-Agent | Sandbox (Shell+Editor+Browser), Event-Stream-Architektur, Iteration bis Ziel | Event-Stream-UI (jeder Agent-Schritt = Event), Workspace-Konzept |

## Gemeinsame Stand-der-Technik-Merkmale (müssen wir haben)

1. **Tool-Calling-Loop**: Modell bekommt Tool-Schemata, antwortet mit strukturierten Calls, App führt aus, Ergebnis zurück in den Kontext, iterieren bis Endantwort (Claude Code / Cline / OpenHands).
2. **Datei-Operationen als Tools** mit Workspace-Root und Pfad-Sicherheit: `list_files`, `find_files` (Glob), `read_file`, `write_file`, `edit_file` (str-replace), `delete_file`, `search_files` (Claude Code).
3. **Subagenten/Delegation**: Task-Tool startet Sub-Loop mit eigenem (kleinerem) Kontext und Rollen-Prompt (Planung/Exploration/Coding/Review); Ergebnis fließt als Text zurück (Claude Code).
4. **Transparenz im UI**: jeder Tool-Call als eigene Karte (Name, Argumente-Zusammenfassung, Status ⏳/✅/❌, Ergebnis einklappbar) – keine „Magie" (Cline).
5. **Diff-Sichtbarkeit**: jede Datei-Änderung wird als Unified Diff angezeigt (Aider/Cursor/Cline).
6. **Human-in-the-Loop**: optionaler Approval-Modus (Schreib-Operationen bestätigen lassen) (Cline).
7. **Streaming/Progress**: sofortiges Feedback pro Schritt, Stop bricht die ganze Loop ab.
8. **Kontext-Management**: Verlaufs-Fenster + Workspace-Baum im Systemkontext, nicht den ganzen Katalog.

## Was FullAiContr daraus baut (Mapping)

| Merkmal | Umsetzung in FullAiContr |
|---|---|
| Tool-Loop | `AgentLoop` über bestehende Provider-Engine (openai/anthropic/gemini nativ; Fallback: JSON-in-Text-Parsing) |
| Datei-Tools | `tools.FileTools` auf App-Workspace (`getExternalFilesDir`), Pfad-Containment erzwungen; Glob-Suche capped und ohne Symlink-Abstieg |
| Subagenten | `SubagentManager` mit Rollen `planner`/`explorer`/`coder`/`reviewer` (max. 2 Rekursionsebenen) |
| Tool-Karten-UI | Neuer ViewType im `ChatAdapter`, kollabierbar, Status-Icons |
| Diffs | `DiffUtil` (LCS-unified-diff), Anzeige in der Tool-Karte von `write_file`/`edit_file` |
| Approval | `Prefs`-Schalter „Auto-Modus" (Default: auto, wie Chat-App-Erwartung) |
| Explorer/Viewer | `FileExplorerActivity` (Baum, Viewer mit Syntax-Highlighting, Editor, neu/löschen) |
| Stop | Generation-Guard + `cancelActiveCall()` bricht Loop **und** HTTP ab |

## Bewusste Grenzen
- Interaktive Browser-/DOM-Automation und MCP-Server sind nicht enthalten; `web_fetch` ist absichtlich auf öffentliche Text-Inhalte begrenzt.
- Semantische Repo-Maps/Embedding-Retrieval bleiben spätere Erweiterungen; Workspace-Baum, Glob- und Textsuche bilden den aktuellen Kontextzugriff.
