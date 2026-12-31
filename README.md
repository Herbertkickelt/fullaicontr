# FullAiContr – AI-Coding-Agent für Android

**Chat-Client + Coding-Agent in einer App: 39 Provider (142 Modelle), nativer Tool-Calling-Loop, Datei-Tools auf Workspace, Subagent-System, Unified-Diff-Anzeige, Datei-Explorer mit Syntax-Highlighting.**

[![Android CI](https://github.com/Herbertkickelt/fullaicontr/actions/workflows/android-ci.yml/badge.svg)](https://github.com/Herbertkickelt/fullaicontr/actions/workflows/android-ci.yml)

## Was ist FullAiContr?

Vollständiger Neubau von [AiExInMax/GhostMax](https://github.com/Herbertkickelt/AiExInMax) (Chat-App) zu einem **AI-Coding-Agent** – der Architektur-Maßstab sind Claude Code, Cursor, Aider, Cline und OpenHands (siehe [docs/competitor-analysis.md](docs/competitor-analysis.md)). Zwei Modi:

- **Chat-Modus** (wie GhostMax): 39 Provider, 20 mit Gratis-Tier, unzensierte Modelle, Code-Boxen mit Kopier-Button, Persönlichkeiten, Geheim-Modus, Tor-Support, lokaler llama.cpp.
- 🧠 **Persönlichkeiten**: umfangreicher professioneller Grundbestand für Coding, Architektur, Review, Debugging, Testing, Security, DevOps, Android, Datenbanken, Produkt, Recherche, Sprache, Lernen, Datenschutz und Kreativarbeit; bestehende benutzerdefinierte Persönlichkeiten bleiben erhalten und alte Standardnamen werden auf passende neue Rollen migriert.
- **Agent-Modus** (neu): das Modell bekommt Tools und arbeitet selbstständig im Workspace – Dateien lesen/schreiben/bearbeiten, suchen, Diffs erklären, Aufgaben an Subagenten delegieren.

## Agent-Modus (Stand der Technik)

- 🔁 **Tool-Calling-Loop**: iteriert bis zur Endlösung (max. 12 Iterationen, konfigurierbar) – nativ für **OpenAI** (`tool_calls`), **Anthropic** (`tool_use`) und **Gemini** (`functionCall`); alle anderen Provider via JSON-in-Codefence-Fallback
- 🗂️ **Datei-Tools** auf App-Workspace: `list_files`, `read_file` (Zeilennummern, Offset/Limit), `write_file`, `edit_file` (str-replace mit Eindeutigkeitsprüfung), `delete_file`, `search_files` (case-insensitive/Regex) – mit Path-Traversal-Schutz
- 🤖 **Subagenten (Task-Tool)**: Rollen `planner`/`explorer`/`coder`/`reviewer` mit eigenen Kontexten (max. Rekursionstiefe 2), Ergebnis fließt als Tool-Result zurück
- 📊 **Agent-Timeline-UI**: jeder Tool-Call als kollabierbare Karte (Status ⏳/✅/❌, Args-Zusammenfassung, Output, **Unified Diff** mit +grün/−rot, `+X −Y`-Statistik im Kopf)
- 📂 **Datei-Explorer**: Workspace-Baum, Viewer mit **Syntax-Highlighting** (11 Sprachen: java, kotlin, python, js/ts, c/cpp, xml, css, sh, sql, json, md), Editor mit Speichern, Erstellen/Löschen/Umbenennen
- 🛠 **Coding-Workbench**: Multi-Datei-Editor mit Tabs/geteilter Ansicht und Konfliktabfrage beim Speichern, projektweite Suche und Ersetzung mit Vorschau, heuristische Symbolsuche, lokale Befehle/Tests, gespeicherte Run-Konfigurationen, sichere Markdown-/HTML-Vorschau, Vorlagen, strukturierte JSON-/XML-Formatierung (XML ohne externe Entitäten) plus Whitespace-Formatierung, lokale Paket-/Versionsübersicht (npm, pip-Requirements, Gradle), Lizenzdateiübersicht und redigierter Geheimnis-Scan. Der Befehl-Runner bleibt durch dieselben Shell-/Destruktiv-Befehlssperren begrenzt wie das Agent-Tool.
- 🖥 **Terminal & Debug-/Git-Arbeitsabläufe**: lokales, begrenztes Terminal, persistente Breakpoints pro Projektdatei sowie Datei-Hunks und Staging-Auswahl gegen den letzten Push-Snapshot. Merge-Konfliktmarker werden gefunden und können lokal oder remote aufgelöst werden.
- 📝 **Offline-Wiederherstellung**: der Multi-Datei-Editor sichert geänderte Puffer lokal und atomar; beim nächsten Öffnen können Entwürfe wiederhergestellt oder verworfen werden. Abweichungen zur gespeicherten Datei bleiben als Konflikt erkennbar.
- ⌘ **Befehlspalette & Tastatur**: gefilterte IDE-Aktionen per Ctrl+Shift+P/K; im Editor Ctrl+O, Ctrl+S und Ctrl+Shift+S.
- 🧪 **Test-Explorer**: strukturierte Testläufe zeigen erkannte Testanzahl, Fehlerzahl, fehlgeschlagene Testnamen und den redigierten Ausgabeauszug.
- 🗂 **Projektprofile**: benannte Profile speichern aktives Projekt und Run-Befehl; Laden aktiviert das Projekt, stellt die Konfiguration wieder her und Löschen entfernt das Profil.
- 🔏 **APK-Signierung**: Debug-APKs sind mit dem Android-Debugschlüssel signiert und CI verifiziert die APK-Signatur. Release-APKs werden nur mit dem persönlichen Keystore (`FULLAICONTR_KEYSTORE_PATH`, `FULLAICONTR_KEYSTORE_PASSWORD`, `FULLAICONTR_KEY_ALIAS`, `FULLAICONTR_KEY_PASSWORD`) signiert; ohne diesen bleibt der Release-Build absichtlich unsigniert, damit kein nicht updatefähiger Zufallsschlüssel entsteht.
- 🗺 **Coding-Roadmap**: projektbezogene Übersicht mit 30 großen und 50 kleinen Themen, Suche, Statuswechsel und Fortschrittsanzeige; tatsächlich verfügbare Punkte werden als erledigt geführt.
- 🧭 **Erweiterte Wettbewerbs-Roadmap 2027**: 30 große und 50 kleine Themen, priorisiert nach Nutzen und Android-Machbarkeit, mit Vergleich zu GitHub Copilot, Cursor, Claude Code, Windsurf, Aider, Cline, Continue, JetBrains AI, VS Code Agent und Zed. Siehe [`docs/COMPETITIVE_ROADMAP_2027.md`](docs/COMPETITIVE_ROADMAP_2027.md).
- ✅ **Roadmap-Abschluss**: Alle 21 Punkte besitzen in der Android-App einen integrierten lokalen oder bestehenden GitHub-/Agent-Workflow. Echtes Language-Server-Protokoll und Laufzeit-Debugging bleiben bewusst als Android-/Heuristikgrenzen gekennzeichnet statt als vollständige Desktop-IDE-Funktionen ausgegeben zu werden.
- 🔄 **Automatischer IP-Wechsel** (optional, Einstellungen): bei aufgebrauchten Anfragen pro IP (ZeroGPU-Kontingent des anonymen HF-Space, 429/Rate-Limit) wechselt die App zyklisch den Pfad direkt ↔ Tor/Orbot (127.0.0.1:9050) ↔ eigene Proxys und versucht es erneut (HF-Space: 1 Retry, Fallback-Ketten: Rotation vor dem nächsten Kandidaten) – nur bei keyless-Providern, da Key-Provider Account-Limits haben
- ♾️ **Multi-Route-Betrieb (Hintergrund)**: bei Limit/Quota automatisch über weitere Modelle/Provider rotieren (Nutzer-Wahl → keyless → Free-Tier mit hinterlegtem Key), inkl. IP-Wechsel; optional **∞-Modus** (Runden mit 15 s Pause bis Erfolg oder Stop). **Clean-Vordergrund**: nur Frage/Antwort/Code/Dateien – Agent-Events/Tool-Karten nur über die Ansicht-Buttons
- 📁 **Auto-Dateien (modell-/provider-unabhängig)**: Datei-Marker in Antworten (`=== DATEI: pfad ===`, ```lang pfad, `// file: pfad`) werden automatisch im aktiven Projekt angelegt – auch mit Modellen ohne natives Tool-Calling; **vor erster Datei-Erstellung wird bei fehlendem Projekt nach dem Projektnamen gefragt**
- 🧪 **Provider-Test-Suite**: „Alle Provider & Modelle testen“ speichert vorab einen Manifest aller Provider+Modelle, sendet je Provider eine Mini-Anfrage mit dem hinterlegten Key und zeigt **die echte Fehlerursache** (z. B. Z.ai: „token expired or incorrect“) statt stiller Ausweiche; Ergebnisse werden gespeichert, optional filtert „✅ Nur positiv getestete anzeigen“ das Dropdown. Ausweichen (Fallback) ist einstellbar: AUS = Fehler direkt anzeigen
- ⏹️ **Stop** bricht Loop **und** laufende HTTP-Requests ab (Generation-Guard + OkHttp-Cancel)
- 🔒 Sicherheit: API-Keys in `EncryptedSharedPreferences` (+ Sicherung überlebt App-Deinstallation), nur relative Pfade innerhalb des App-Workspaces, Approval-Gate für Schreib-Operationen, **Secret-Redaction** (Keys/Token erscheinen nie in Tool-Outputs, Diffs oder Antworten – nur als `•••[secret]`)
- 🛠 **Tools**: list/read/write/edit/delete/search, run_command (Blocklist+Approval), **run_tests** (führt die Test-Suite des aktiven Projekts aus – Auto-Erkennung Gradle/npm/pytest – und fasst bestanden/fehlgeschlagen + Fehlschläge zusammen), web_fetch (SSRF-Schutz), task (Subagenten), checkpoints, github_push (aktives Projekt als EIN Commit ins verknüpfte Repo – Git-Data-API, Approval-gated), Custom-Tools ohne App-Update (`.fullaicontr/tools.json`)
- 🐙 **GitHub-Integration**: Login per Personal Access Token (verschlüsselt gespeichert, wird gemerkt), Repo-Liste mit Commit-Log (**Commit antippen → Datei-Diff**: ✚/✎/🗑 + Zeilen-Statistik, Patch farbig als unified diff – K12 #8), Repos als Projekt klonen, Repo-Stand ins verknüpfte Projekt **ziehen (Pull/Update)** und das aktive Projekt auf GitHub **pushen** – Diff gegen den Remote-Tree (lokale git-blob-SHAs), Übertragung via Git-Data-API als **EIN Commit pro Push** (Blobs→Tree→Commit→Ref, auch Initial-Commit für leere Repos), Projekt↔Repo-Verknüpfung pro Projekt, **github_push Agent-Tool** (approval-gated) und **Auto-Push** nach Agent-Läufen (Opt-in) + Offline-Status „Dateien seit letztem Push“ + **Branch-Verwaltung** pro Projekt (⑂ Remote-Branches im Dialog wählen, neue Experiment-Branches anlegen – entstehen beim nächsten Push via Git-Data-API; leer = Repo-Standard) + **.gitignore-Bewusstsein** beim Push: ausgeschlossene Dateien/Ordner (build-Artefakte, Logs, .env …) landen nie im Repo – hierarchische .gitignore-Regeln (tiefe Dateien gewinnen, Negation, Globs), die .gitignore selbst und der Push-Status zeigen „N Pfade ausgeschlossen“
- 🧠 **Projekt-Memory**: `AGENT.md` + `.fullaicontr/skills/*.md` werden automatisch in den Systemprompt geladen
- ♾️ **Multi-Route + ∞-Modus + IP-Rotation + Cooldown**: dauerhaft kostenlos laufen (siehe docs/UNLIMITED-ROUTES.md), Qualitäts-Tracking (Daumen) beeinflusst die Route-Reihenfolge
- 🔍 **Chat**: Streaming (OpenAI-kompatibel, Anthropic, Gemini, Gradio), Verlauf-Suche, Teilen, Markdown-Export, Regenerieren, Ansichten (Alle/Agent/Subagenten/Antworten), TTS, Statistik-Panel, Bild-Eingabe, Share-In
- 🗂 **Explorer**: Projekte, Checkpoint-Historie mit Diff-Vergleich, Suche, Dashboard, Remote-Katalog-Refresh


## Architektur

```
app/src/main/java/com/fullaicontr/
  AgentLoop.java            Tool-Loop: Modell ↔ Tools ↔ Endtext (Listener-API)
  Engine.java               Protokoll-Adapter-Interface (testbar, Fake-Engine in Tests)
  SubagentManager.java      Task-Tool: 4 Rollen, eigener Loop, DEPTH-Limit
  AgentConfig.java          maxIter, Temperatur, maxTokens
  Workspace.java            Workspace-Root, resolve() mit Containment, tree()
  tools/                    ToolCall/ToolResult/FileTools/ToolRegistry (8 Tools)
  DiffUtil.java             LCS-Unified-Diff (Kontext 3, Cap 2000)
  SyntaxHighlighter.java    Spannable-Highlighting (HighlightRules = JVM-testbar)
  ApiClient.java            Provider-Engine: callSingleRaw/engineFor + bestehender Chat
  ChatAdapter/MainActivity  Tool-Karten, Agent-Toggle, Timeline
  FileExplorerActivity      Baum, Coding-Workbench, Suche/Ersetzen und Vorschau
  MultiFileEditorActivity   Multi-Datei-Editor mit Tabs/Split-Ansicht und Save-Konfliktprüfung
  WorkspaceIdeTools         Begrenzte lokale Suche, Symbole, Ersetzungen, Vorlagen und Geheimnis-Scan
  TerminalActivity          Sicheres lokales Befehls-Terminal
  RoadmapActivity           Projekt-Roadmap mit Status und Fortschritt
  EditorRecoveryStore       Atomare, app-private Wiederherstellung ungespeicherter Puffer
  ModelCatalog.java         142 Modelle, 39 Provider
docs/DESIGN.md              Vollständige Architektur-Spezifikation
docs/competitor-analysis.md Top-5-Vergleich (Claude Code, Cursor, Aider, Cline, OpenHands)
```

**Abgrenzung:** Es ist kein vollständiger Desktop-IDE-Ersatz: Ein echter Debugger, Language-Server-Protokoll/Quick-Fixes, Hunk-Staging und ein interaktives Streaming-Terminal benötigen Laufzeit-/VCS-Komponenten, die die Android-App derzeit nicht mitbringt. Die Symbolsuche und Formatierung sind bewusst als heuristische bzw. einfache lokale Helfer ausgewiesen.

## Installation
CI baut bei jedem Push Debug- und Release-APK: **[Actions → neuester Run → Artifacts](https://github.com/Herbertkickelt/fullaicontr/actions)** → `fullaicontr-debug-APK` laden und installieren („Unbekannte Quellen" erlauben).

## Lokal bauen (Termux)
```bash
pkg install openjdk-21 android-sdk
export ANDROID_HOME=$HOME/android-sdk
sh gradlew assembleDebug --console=plain
```

## Tests
172 JVM-Unit-Tests (JUnit 4 + echte `org.json:json`), in CI **blockierend** vor dem APK-Bau:

| Testklasse | Deckt ab |
|---|---|
| `AgentLoopTest` | Loop mit Fake-Engine: Tool-Call→Ausführen→Endtext, maxIter, Fehler |
| `SubagentManagerTest` | Rollen-Prompts, Rekursionslimit, Protokoll-Serialisierung |
| `ToolRegistryTest` | parseToolCalls openai/anthropic/gemini/text-Fallback, 8 Schemas |
| `FileToolsTest` / `WorkspaceTest` | 6 Datei-Tools, Traversal-Schutz, Sortierung/Caps |
| `DiffUtilTest` | LCS-Diff: insert/delete/replace, Kontext, Cap |
| `ApiClientAgentBodyTest` | Agent-Request-Bodies (tools-Einbettung, system-Move, functionDeclarations) |
| `HighlightRulesTest` | Tokenizer: Keywords, Strings, Kommentare, Zahlen (11 Sprachen) |
| `ModelCatalogTest`, `ApiClientTest`, `CodeBlockParserTest`, `MarkdownFormatterTest`, `CustomProviderTest`, `PersonalityManagerTest`, `PrefsTest` | Bestand (Chat-Modus) |

## Versionierung
`version.txt` im Format `<versionName>|<versionCode>` (aktuell `1|1`), gelesen von `app/build.gradle`.

## Herkunft & Lizenz-Hinweis
Neu aufgebaut auf Basis von [AiExInMax](https://github.com/Herbertkickelt/AiExInMax) – Provider-Engine, Modell-Katalog und Chat-Modus stammen daraus; Agent-Modus, Workspace, Subagenten, Explorer und Diffs sind Neuentwicklung.
