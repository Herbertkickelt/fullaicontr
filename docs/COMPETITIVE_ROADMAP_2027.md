# FullAiContr – Wettbewerbs-Roadmap 2027

Stand: 31.12.2026

Diese Roadmap erweitert die bestehende Android-Coding-Umgebung um 30 große Themen und
50 kleinere, essenzielle Details. Die Priorität folgt Nutzen, Sicherheit und Umsetzbarkeit
auf Android. „Wettbewerb besser" bezeichnet beobachtbare Produktfähigkeiten, nicht das
Behaupten einer allgemeinen Überlegenheit des Vergleichsprodukts.

## Referenzumfeld: Top 10

| Rang | Produkt | Was diese Umgebung besser macht | Relevante Quelle |
|---|---|---|---|
| 1 | GitHub Copilot / Coding Agent | GitHub-native PR-, Issue-, Review-, Agent- und Repository-Integration; Enterprise-Policies; VS Code/JetBrains/GitHub/CLI-Abdeckung | https://docs.github.com/copilot |
| 2 | Cursor | Schneller Multi-File-Apply, Composer-/Agent-Workflows, @-Kontext, Repo-Index und Checkpoints; starke Tab-Completion und Editor-UX | https://docs.cursor.com |
| 3 | Claude Code | Claude-Cli-Agent mit Read/Write/Edit/Bash/Glob/Grep, Subagents, Hooks/Skills, Plan-Modus, Langlauf-Tool-Loops | https://docs.anthropic.com/en/docs/claude-code/overview |
| 4 | Windsurf | Cascade-Flow über Workspace, Terminal und Browser; Memories; MCP; starke „Agent + Editor"-Kopplung | https://docs.windsurf.com |
| 5 | Aider | Git-nativer Pair-Programmierer: Repo-Map, diff-basierte Edits, Git-Commits, mehrere Modelle, Watch-/Voice-Varianten | https://aider.chat/docs/ |
| 6 | Cline | VS-Code-Plan/Act-Modi, Checkpoints, Browser-/Terminal-/MCP-Tools und menschliche Freigabe pro Risikoaktion | https://github.com/cline/cline |
| 7 | Continue | Offene IDE-Erweiterung, lokale Konfiguration, Context-Provider, MCP/Rules/Prompts und breite VS-Code-/JetBrains-Nutzung | https://www.continue.dev/docs |
| 8 | JetBrains AI / Junie | Tiefes PSI-Refactoring, Code-Inspections, Debugger, Run-Konfigurationen, IDE-Projektmodell und UI | https://www.jetbrains.com/ai/ |
| 9 | VS Code Agent Mode / Copilot | Reifstes Extension-/LSP-/Terminal-/Git-/Task-/Debug-/MCP-Ökosystem und sehr breiter Sprachsupport | https://code.visualstudio.com/docs/copilot/chat/chat-agent-mode |
| 10 | Zed AI | Sehr schnelle native Editing-Engine, Kollaboration/CRDT, Multi-Buffer/Terminal-Integration und geringe Latenz | https://zed.dev/docs/ai/overview |

## Wettbewerbsprofil: FullAiContr ist besser oder anders

FullAiContr besitzt zwei klare Differenzierungen: lokaler Android-Workspace mit
verschlüsselten Einstellungen und eine flexible Multi-Provider-/IP-/Gratis-Routen-Engine.
Beibehaltene Stärken:

- Kein Anbieter ist hart erforderlich; lokaler Workspace, keyless und kostenlose Provider bleiben nutzbar.
- Multi-Route-Failover, ∞-Modus, Budgets, Cooldowns und Qualitäts-Tracking sind integriert.
- Pfad-Containment, Secret-Redaction, Secret-Scanning und atomare Writes schützen den Workspace.
- 40 spezialisierte Persönlichkeiten decken Coding-, Review-, Security-, Data-, Produkt- und andere Rollen ab.
- Projektprofile, Checkpoints, GitHub-Push/Pull, ZIP-Import/Export und Offline-Autosave sind vorhanden.
- Multi-Datei-Editor, Split-Ansicht, Terminal, Tests, Diagnose, Diffs, Befehlspalette und Projektprofile existieren.

## 30 große Themen

| # | Großthema | Priorität | Warum essenziell | Aktueller FullAiContr-Stand | Vergleichsvorteil der Konkurrenz |
|---|---|---|---|---|---|
| G1 | Echter Language Server | P0 | Diagnostik, Completion, Definition, Refactor und Quick-Fixes brauchen semantische Daten. | Heuristische Textdiagnostik vorhanden. | JetBrains/VS Code/Cursor/Zed liefern tiefe native LSP-/IDE-Semantik. |
| G2 | Laufzeit-Debugger | P0 | Breakpoints allein sind kein Debugger. | Breakpoints persistieren, kein Live-Debug-Runtime. | JetBrains/VS Code/Cursor unterstützen Breakpoints, Watches, Step, Call Stack und Debug-Console. |
| G3 | Repo-Map/Symbol-Index | P0 | Große Projekte brauchen Signaturen statt kompletter Dateiinhalte. | Tree-Ansicht, Symboltextsuche. | Aider nutzt Repo-Maps; Cursor/Claude Code nutzen umfassende Workspace-/Symbolkontexte. |
| G4 | Semantische Projektsuche | P1 | Schnelles Finden von Definition, Referenz und verwandtem Code. | Text-/Symbolheurstik. | JetBrains/VS Code/Cursor bieten Language-Server-Symbolik. |
| G5 | Tabs/Split/Arbeitsflächen | P1 | Mehrere Dateien müssen gleichzeitig editierbar bleiben. | Tabs + Split vorhanden. | Cursor/VS Code/JetBrains/Zed bieten reifere Workbench-/Group-Layouts. |
| G6 | Desktop-reifer Editor | P1 | Undo/Redo, Faltung, Cursormodell und Fallbacks sind Kernarbeit. | Basic-Editor vorhanden. | VS Code/JetBrains/Zed/Cursor haben mature Editier-Infrastruktur. |
| G7 | Native Git-Hunks | P0 | Teilweise Staging, Commit-Auswahl und Hunk-Diffs sind sicherer als ganze Dateien. | Lokaler Hunk-/Staging-Vorschlag. | Aider/Cline/Cursor/VS Code bieten native Hunk-/Index-Workflows. |
| G8 | Branch/Rebase/Cherry-Pick | P1 | Entwicklungsströme brauchen echte VCS-Operationen. | GitHub-Branches/Push/Pull vorhanden. | Git-native IDE-/CLI-Produkte sind deutlich vollständiger. |
| G9 | Three-Way-Merge | P1 | Merge-Konflikte müssen semantisch und visuell lösbar sein. | Marker-Resolver lokal/remote. | VS Code/JetBrains/Cursor bieten 3-Wege-Editoren und Out-of-the-box-Merge. |
| G10 | MCP-/Tool-Gateway | P1 | Externe Tools, Datenquellen und lokale Services sollten standardisiert anschließbar sein. | Custom-Tools lokal. | Claude Code/Cline/Cursor/VS Code/Continue bieten MCP. |
| G11 | Streaming-PTY-Terminal | P1 | Live-Prozesse, Pipes, Tests und Server benötigen echtes Terminalverhalten. | Begrenzter nicht-interaktiver Befehlslauf. | Claude Code/Cline/VS Code/JetBrains bieten echte interaktive Terminals. |
| G12 | Test-Explorer | P1 | Testlisten, Einzeltests, Filter und Fehlernavigation beschleunigen QA. | Gradle/npm/pytest-Summary. | VS Code/JetBrains/Cursor-AI haben strukturierte Test-Explorer und Debug-Jump. |
| G13 | CI/CD-Ausführung | P2 | Lokaler Build allein reicht nicht für PR-/Release-Schutz. | GitHub-Status/Actions vorhanden, keine App-Ausführung. | Copilot/GitHub/VS Code/Cursor integrieren PR-/CI-Status direkt. |
| G14 | Run-Profile/Environment | P1 | Startbefehle müssen Argumente, Variablen und Profile trennen. | Gespeicherter Befehl; Umgebungsvariablen pro Start. | JetBrains/VS Code/Cursor/Claude besitzen umfangreiche Run-Konfigurationen. |
| G15 | Schwachstellen-/Lizenzscan | P1 | Supply-Chain-Risiken müssen vor Push sichtbar sein. | Secret-/Lizenzdatei-Scan. | Copilot/GitHub/VS Code bieten Code-, Secret- und Dependency-Scanning. |
| G16 | Approval-/Sandbox-/Audit | P0 | Freigaben müssen nachvollziehbar und riskobezogen sein. | Tool-/Auto-Approve existiert, kein vollständiges Audit-Sandboxing. | Cline/Cursor/Claude Code/Copilot bieten Risk-/Approval-Modelle. |
| G17 | Lauf-Checkpoints/Replay | P1 | Jeder Agent-Lauf braucht Snapshot, Wiederholung und Zielzustand. | AgentRunState/Checkpoints teilweise. | Cursor/Cline/Claude Code bieten Checkpoints oder Sitzungs-Replay. |
| G18 | Aufgabenwarteschlange | P2 | Mehrere Aufgaben brauchen Priorität, Pause, Wiederholung. | Einzelner Agent-Lauf. | Copilot/Cline/Cursor unterstützen parallelere Session-/Task-UX. |
| G19 | Robuster Hintergrund-Agent | P0 | Mobile Arbeit darf nicht beim Hintergrundwechsel sterben. | Foreground-Service/Wake-Lock vorhanden. | Copilot/Cursor/Claude Cloud bieten Server-/Remote-Hintergrundläufe. |
| G20 | Verschlüsselter Multi-Device-Sync | P2 | Projekte und Einstellungen brauchen optionales portables Sync. | Zip/SAF/Key-Backup lokal. | Cursor/Copilot/Zed/JetBrains bieten Konto-/Geräte-Sync. |
| G21 | Kontext-Budget | P0 | Modell-Limits müssen vorher berechnet und sichtbar bleiben. | Kontextkompression/Token-Näherung. | Claude/Cursor/Aider/Continue bieten moderne Kontextranking-/Compaction-Muster. |
| G22 | Intelligenter Modell-Router | P1 | Auswahl, Kosten und Fähigkeiten müssen zusammenpassen. | Multi-Route/∞/Qualität vorhanden. | Cursor/VS Copilot/Copilot-Clients nutzen Aufgaben-/Modell-Routing. |
| G23 | Skills-/Prompt-Packs | P2 | Wiederholbare Teamstandards müssen teilbar sein. | Skills, Persönlichkeiten, Custom-Tools. | Claude Skills/Hooks, Continue Rules/Prompts, Cursor Rules sind stärker verteilt. |
| G24 | Onboarding/Projektvorlagen | P1 | Neue Projekte müssen in wenigen Schritten startklar sein. | Einzeldatei- und Mehrdatei-Starter. | Cursor/VS Code/JetBrains bieten umfassende Templates, Wizards und Guided Setup. |
| G25 | Team-/Review-Zusammenarbeit | P2 | Review, Kommentare und gemeinsamer Zustand gehören in den Agent-Lauf. | GitHub-Review-/Commit-Verknüpfung. | GitHub Copilot/Cursor/VS Code/Zed haben native Collaboration. |
| G26 | Lokale Offline-Modelle | P2 | Privater Betrieb muss ohne Netz funktionieren. | Ollama, LM Studio und llama.cpp lokal; PC-/LAN-Modelle über HTTPS. | Continue/Cursor/VS Code/JetBrains können lokale Modelle oder Remote-Backends integrieren. |
| G27 | Mobile-first Workbench | P1 | Touch, Tablet, Tastatur und kleinere Screens brauchen eigene Interaktionen. | Android-Native UI. | Mobil ist bei allen Desktop-Produkten schwächer; FullAiContr hat hier Differenzierungspotenzial. |
| G28 | Accessibility | P1 | Codework muss Tastatur, TalkBack und hohe Kontraste unterstützen. | Teilweise accessible controls. | Desktop-IDEs bieten reifere Tastatur-/Screenreader-/Zoom-Muster. |
| G29 | Plugin-/Extension-SDK | P2 | Drittanbieter müssen UI, Tools und Kontext erweitern können. | Custom-Tools/Custom-Provider. | VS Code/JetBrains/Cursor/Continue haben erheblich reifere Ökosysteme. |
| G30 | Releases/Updates/Telemetrie | P1 | Signierte Releases, Rollback und Crash-Diagnostik sind für Vertrauen nötig. | CI/APK-Signaturprüfung/CrashLog. | GitHub/JetBrains/VS Code/Cursor verfügen über reife Update-/Crash-/Telemetry-Pipelines. |

## 50 kleine Themen

| # | Kleines Thema | Priorität | Ziel |
|---|---|---|---|
| K1 | Zeilennummern und Go-to-Line | P1 | Schnelle Navigation |
| K2 | Codefaltung | P1 | Große Dateien lesbarer |
| K3 | Minimap | P2 | Dateiübersicht |
| K4 | Auto-Vervollständigung | P0 | Produktive Text-/API-Eingabe |
| K5 | Snippets und Tab-Stops | P2 | Wiederkehrende Muster |
| K6 | JSON/XML/Whitespace-Formatierung | P2 | Strukturierte Formate |
| K7 | Quick-Fixes | P1 | Ein-Klick-Korrekturen |
| K8 | Dateisymbol-/Klassenübersicht | P1 | Schnelle Struktur |
| K9 | Breadcrumb-Navigation | P2 | Pfad-/Symbolnavigation |
| K10 | Projektweite Textsuche | P1 | Texttreffer |
| K11 | Suchen/Ersetzen | P1 | Globale Änderungen |
| K12 | Regex-Suche | P2 | Präzise Treffer |
| K13 | Unified-Diff-Ansicht | P1 | Änderungssicht |
| K14 | Merge-Konfliktmarker | P1 | Konfliktbearbeitung |
| K15 | Git-Blame | P2 | Herkunft |
| K16 | Git-Stash | P2 | Temporäre Änderungen |
| K17 | Changed/New/Deleted-Status | P1 | Git-Zustand |
| K18 | Branch-Auswahl | P1 | Arbeitsstrang |
| K19 | Dateien wieder öffnen | P2 | Sitzungsfortsetzung |
| K20 | Encoding-Auswahl | P2 | Dateikompatibilität |
| K21 | Zeilenenden-Auswahl | P2 | Cross-Platform-Diffs |
| K22 | Einrückungs-/Tab-Einstellungen | P1 | Sprache/Teamkonvention |
| K23 | Klammertreffer | P2 | Lesbarkeit |
| K24 | Hover-Dokumentation | P1 | Schnellinfos |
| K25 | Parameter-Hilfe | P2 | API-Signaturen |
| K26 | Inlay-Hints | P2 | Typ-/Paraminfos |
| K27 | Favoriten | P3 | Schnellzugriff |
| K28 | Angeheftete Tabs | P2 | Arbeitskontext |
| K29 | Drag-and-Drop-Tabs | P3 | Layout |
| K30 | Multi-Cursor | P2 | Schnelles Editieren |
| K31 | Gefilterte Befehlspalette | P1 | Aktionssuche |
| K32 | Tastaturkürzel | P1 | Mobile-Hardware-Tastatur |
| K33 | Konfigurierbare Keymaps | P2 | Nutzerprofil |
| K34 | Hell-/Dunkel-/Kontrastthemen | P1 | Sichtbarkeit |
| K35 | Schrift-/Zoom-Einstellungen | P1 | Barrierefreiheit |
| K36 | Statuszeile | P2 | Lauf-/Dateizustand |
| K37 | Aktion-/Fehler-Benachrichtigungen | P1 | Rückmeldung |
| K38 | Pfad kopieren/öffnen | P2 | Arbeitsübergabe |
| K39 | Datei in externer App öffnen | P2 | Interoperabilität |
| K40 | Dateisystem-Watcher | P1 | Externe Änderungen |
| K41 | Debounced Autosave | P1 | Verlustschutz |
| K42 | Crash-/Session-Recovery | P0 | Lauf- und Editor-Recovery |
| K43 | Netzwerk-Reconnect | P1 | Unterbrochene Requests |
| K44 | Einzelnen Test erneut ausführen | P1 | Schnelles QA |
| K45 | Testfilter | P2 | Große Suites |
| K46 | Run-Environment-Variablen | P1 | Profile |
| K47 | Secret-Redaction | P0 | Datenschutz |
| K48 | Lokale Aktivitätslogs | P1 | Diagnose |
| K49 | Update-/Rollback-Hinweise | P2 | Safe Releases |
| K50 | Workspacespeicher-Übersicht | P2 | Ressourcensteuerung |

## Empfohlene Umsetzung in Wellen

### Umsetzungsstand

- **K1 Zeilennummern und Go-to-Line:** im Multi-Datei-Editor umgesetzt; Go-to-Line prüft
  den Zeilenbereich und der Zeilengutter folgt dem vertikalen Editor-Scroll.
- **K17 Geändert/Neu/Gelöscht:** im Workbench und in der Befehlspalette als Dateiliste
  verfügbar. Der Vergleich nutzt ausdrücklich den letzten gespeicherten GitHub-Push-Snapshot,
  nicht den lokalen Git-Index.
- **K44/K45 Einzeltest und Filter:** gezieltes erneutes Ausführen per Gradle `--tests` und
  pytest `-k`; npm bleibt ohne generische Filterannahme und benötigt dort einen manuellen Befehl.
- **G16 Freigabe-Gate:** `checkpoint_restore` ist jetzt ebenfalls genehmigungspflichtig;
  der Freigabetext zeigt die konkrete Checkpoint-ID, bevor Dateien ersetzt werden.
  Automatische Freigabe ist für Neuinstallationen standardmäßig aus und wird in den
  Einstellungen ausdrücklich als unsicher gekennzeichnet.
- **G3 Repo-Map/Symbolindex:** Agenten können einen auf 300 Symbole/6000 Zeichen begrenzten,
  heuristischen Datei-/Zeilenindex abfragen. Er ersetzt ausdrücklich kein semantisches LSP.
- **G21 Kontextbudget:** Die Nachrichten-Trunkierung hält nun auch bei sehr kleinem Budget die
  Zeichengrenze exakt ein, priorisiert aktuelle Nutzereingabe vor dem Systemkontext und verhindert
  die Duplizierung einer einzelnen übergroßen Systemnachricht.
- **G14/K46 Run-Umgebungen:** `run_command` und `run_tests` akzeptieren validierte,
  zusätzlich gesetzte Umgebungsvariablen; Werte und Namen werden geprüft und ohne Shell-Auswertung
  an den Prozess übergeben.
- **G30 CI-Artefakte:** Jeder Push erstellt und prüft eine signierte Debug-APK. Die separate
  Release-APK wird derzeit ohne persistenten Release-Key gebaut und ist deshalb nicht signiert.
- **K50 Workspace-Speicherübersicht:** Das Datei-Explorer-Dashboard zeigt Datei-/Ordnerzahl,
  Gesamtgröße und den Zeitpunkt der letzten Änderung.
- **G6 Editor-Ausbau:** Der Multi-Datei-Editor bietet Undo/Redo mit pro-Datei-Verlauf,
  begrenztem Speicherverbrauch und verworfener Redo-Historie nach neuen Änderungen. Hardware-Tastatur
  unterstützt Tab-Einrückung, Einrückungsübernahme bei Enter sowie Ctrl+Z/Y/Shift+Z/S.
  Heuristische Codefaltung klappt mehrzeilige Klammerblöcke am Cursor ein und wieder aus; Inhalte
  in häufigen Kommentar- und Stringformen werden nicht als Blockgrenzen gewertet. Weitere
  Desktop-Editor-Funktionen bleiben offen.
- **K3 Minimap:** Eine schmale, auf 400 Balken begrenzte Editor-Übersicht zeigt Zeilenlängen,
  markiert den sichtbaren Bereich und navigiert per Tippen zur passenden Quellzeile.
- **K22 Einrückungs-/Tab-Einstellungen:** Die Einstellungen bieten 2-, 4- und 8-Leerzeichen
  sowie echte Tab-Zeichen. Der Editor verwendet die gespeicherte Einstellung für Tab-Einrückung.
- **K4 Auto-Vervollständigung:** Manuelle, bounded Wortvorschläge matchen Bezeichner aus den
  geöffneten Editor-Tabs. Die Funktion ist rein lokal und heuristisch; sie ersetzt kein LSP.
- **K5 Snippets und Tab-Stops:** Der Editor kann Java-`if`, `for`, Methoden- und `try/catch`-
  Vorlagen einfügen. Tab/Shift+Tab navigiert Platzhalter; die Einrückung folgt den Editor-Einstellungen.
- **K6 JSON/XML/Whitespace-Formatierung:** Der Editor formatiert JSON und XML lokal und bereinigt
  nachgestellte Whitespace-Zeichen. Ungültige strukturierte Eingaben werden nicht ersetzt;
  XML-Formatierung blockiert DTDs und externe Entitäten.
- **K7 Quick-Fixes:** Ein bestätigungspflichtiger Quick-Fix entfernt nachgestellte Leerzeichen
  ausschließlich in der aktuellen Zeile.
- **K8 Dateisymbolübersicht:** Eine lokale zeilenbasierte Java-Heuristik listet Typen und Methoden
  mit Körper und springt im aktiven Tab zur Deklaration; sie ist kein vollständiger Parser.
- **K9 Breadcrumb-Navigation:** Der aktive Dateipfad erscheint als horizontal scrollbare
  Breadcrumb-Leiste; Ordnersegmente öffnen den jeweiligen Ordnerpicker für direkte Navigation.
- **K12 Regex-Suche:** Die Coding-Workbench bietet projektweite reguläre Ausdrücke über die
  bereits begrenzte Textsuche, einschließlich Regex-Fehlerbehandlung und Schutz langer Zeilen.
- **K23 Klammertreffer:** Die Editoraktion springt zwischen passenden `()`, `[]` und `{}`.
  Strings und Kommentare werden wie bei der Codefaltung beim Abgleich ignoriert.
- **K18 Branch-Auswahl:** Die GitHub-Ansicht listet Branches, markiert den gewählten Branch,
  erlaubt das Anlegen neuer Branches und unterstützt den Repository-Standardbranch.
- **K19 Dateien wieder öffnen:** Der Multi-Datei-Editor speichert pro Projekt bis zu zwölf
  zuletzt geöffnete Pfade und bietet sie nach einem Neustart als Schnellwahl an.
- **K28 Angeheftete Tabs:** Angeheftete Tabs bleiben projektbezogen gespeichert, werden links
  gruppiert und können erst nach dem Lösen per langem Druck geschlossen werden.
- **K24/K25 Lokale Symbolinfo:** Die Info-Aktion zeigt Javadoc und Methodensignaturen heuristisch
  aus dem aktiven Puffer; kein Netzwerkzugriff oder LSP erforderlich.
- **K27 Favoriten:** Bis zu 100 Dateipfade lassen sich pro Projekt dauerhaft markieren und erneut
  öffnen.
- **K36 Statuszeile:** Der Editor zeigt Dateipfad, Speicherzustand, Zeile, Spalte und Pufferlänge.
- **K38 Pfad kopieren:** Der aktive Workspace-relative Dateipfad kann in die Zwischenablage
  kopiert werden.
- **K34/K35 Editor-Optik und Zoom:** Hell-, Dunkel- und Hochkontrastfarben sowie 10–24-sp
  Editor-Schriftgröße sind über die Einstellungen speicherbar.
- **K39 Extern öffnen:** Dateien werden nur über einen privaten, leseberechtigten FileProvider
  an externe Viewer übergeben; es wird kein frei zugänglicher Dateipfad exportiert.
- **K40 Dateisystem-Watcher:** Offene Dateien werden auf externe Schreib-, Ersetzungs- und
  Löschereignisse geprüft. Änderungen bleiben gepuffert, bis der Nutzer explizit neu lädt.
- **K29 Drag-and-drop-Tabs:** Tabs lassen sich über langes Ziehen innerhalb ihrer angehefteten
  oder regulären Gruppe neu ordnen; Schließen erfolgt separat über das ×-Symbol.
- **K20/K21 Codierung und Zeilenenden:** Der Editor dekodiert BOMs, erlaubt striktes erneutes
  Laden als UTF-8/UTF-16/Latin-1 und speichert optional UTF-8-BOM sowie LF/CRLF/CR atomar.
  Nicht darstellbare Zeichen brechen das Schreiben mit Fehler ab.
- **K33 Keymap-Konfiguration:** Der Editor erlaubt die Wahl zwischen Ctrl- und Meta/Cmd-
  Primärmodifier für seine bestehenden Undo/Redo-, Speichern-, Öffnen- und Speichern-Alle-
  Kürzel; weitere individuelle Aktionen bleiben offen.
- **K48 Aktivitätsprotokoll:** Ein app-privates, auf 200 Einträge begrenztes Protokoll erfasst
  ausgewählte Editoraktionen ohne Dateipfade oder Inhalte und kann in den Einstellungen angezeigt
  oder gelöscht werden.
- **K30 Mehrfachbearbeitung:** Eine ausgewählte Textstelle kann nach Bestätigung im ganzen aktiven
  Dokument durch einen Ersatztext ausgetauscht werden. Das beschleunigt gleichlautende Änderungen,
  bietet aber noch keine unabhängig beweglichen Carets.
- **K49 Release-/Rollback-Hinweise:** Die Einstellungen zeigen stabile GitHub-Releases und öffnen
  nur geprüfte offizielle Release-Links. Die App installiert nichts automatisch und weist auf
  Workspace-Backup sowie Android-Signaturbedingungen bei Downgrades hin.
- **G24 Projektvorlagen:** Neben Einzeldateien gibt es Mehrdatei-Starter für Java/Gradle,
  Python mit Smoke-Test, Web (HTML/CSS/JS) und Node.js. Die Anlage verlangt einen neuen,
  relativen Projektordner; ein geführtes Setup für Abhängigkeiten und Build-Tools bleibt offen.
- **K15 Git-Dateiverlauf:** Die GitHub-Ansicht kann Commits zu einem eingegebenen Dateipfad im
  ausgewählten Branch laden und deren vorhandene Diffs öffnen. Zeilen-Blame ist per GitHub
  GraphQL für bis zu 100 Bereiche abrufbar; Merge-Commits werden durch ihre Elternzahl kenntlich
  gemacht. Lokale Offline-Herkunft und größere Blame-Ausgaben bleiben offen.
- **K16 Workspace-Stash:** Der Versions-Tab kann einen vollständigen Projekt-Snapshot als Stash
  sichern; das Sichern verändert den Arbeitsstand nicht. Vor jeder Wiederherstellung wird der
  aktuelle Zustand ebenfalls vollständig gesichert. Das ist kein Git-Index-Stash und leert den
  Arbeitsbaum nicht automatisch.
- **K43 Netzwerk-Reconnect:** GitHub-GETs wiederholen bei Verbindungsfehlern vor der Antwort
  sowie ausgewählten transienten 5xx-Antworten einmal mit kurzer Pause. Schreibende Requests und
  429-Rate-Limit-Antworten werden nicht automatisch wiederholt.
- **G28 Accessibility:** Editor-Aktionsbuttons erhalten explizite TalkBack-Beschreibungen;
  Tabs, Schließen-Aktionen, Pfadsegmente und Commit-Einträge ergänzen zugängliche Beschriftungen.
  Vollständige TalkBack-, Kontrast- und Hardware-Tastatur-Prüfung bleibt offen.
- **K25/K26 Parameterhilfe und Inlay-Hints:** Der Editor bietet eine lokale Signatur-/Parameter-
  Anzeige am Aufrufcursor sowie begrenzte Java-heurstische Hints für Deklarationen und Aufrufe.
  Das ersetzt kein LSP und bleibt auf sichtbare, lokale Java-/ähnliche Textmuster beschränkt.
- **K32 Hardware-Tastatur:** Zusätzliche Primärmodifier-Kürzel öffnen Parameterhilfe, Go-to-Line
  und lokale Vorschläge; F2 zeigt Quick-Info. Bestehende Ctrl-/Meta-Keymap-Einstellungen gelten
  weiter.
- **K37 Hintergrund-Aktionsmeldungen:** Workbench-Aktionen informieren bei Abschluss oder Fehler
  per Android-Benachrichtigung, wenn der Datei-Explorer nicht im Vordergrund ist. Inhalte und
  Fehlerdetails werden nicht in der Benachrichtigung ausgegeben; Runtime-Permission und
  Benachrichtigungskanal werden beachtet.
- **G14/K46 Run-Umgebung:** Die lokale Run-Konfiguration akzeptiert optionale `NAME=Wert`-
  Zeilen, validiert Namen/Werte und übergibt sie direkt an `ProcessBuilder` ohne Shell-Auswertung.
  Sie werden nur für den Start verwendet, nicht gespeichert und bei ausreichender Länge aus der
  Befehlsausgabe redigiert; Umgebungsprofile bleiben offen.
- **AskOrth-Web-/Provider-Integration:** Das Hauptmenü öffnet eine native AskOrth-Webansicht mit
  Reload-, Anbieter-Erkennungs- und Provider-Verwaltungsaktionen. Eine DNS-/Netzwerkblockade wird
  als klare lokale Fehlermeldung angezeigt; erkannte Providerdaten werden ohne Annahme unbekannter
  API-Schlüssel oder Endpunkte dargestellt.
- **K44/K45 Testverlauf:** Der Workbench speichert bis zu zehn kurze Testläufe lokal und erlaubt
  das Wiederholen des letzten Filters. Ausgabe-, Pfad- und Filterdaten werden nicht dauerhaft
  ausführlich gespeichert.
- **G13 GitHub-CI-Status:** Das Repo-Panel lädt die letzten GitHub-Actions-Läufe und zeigt
  Workflowname, Status, Branch, Commit-SHA und Erstellungszeit. Ein Lauf lässt sich direkt auf
  GitHub öffnen; lokale Workflow-Ausführung und PR-Check-Steuerung bleiben offen.
- **G17 Lauf-Recovery:** Unterbrochene Agent-Läufe werden beim App-Start aus einem laufenden
  Zustand in einen abgestürzten Zustand überführt und können mit einem Klick zurück ins
  Eingabefeld gesetzt werden.
- **G23 Projekt-Skills:** Der Coding-Workbench verwaltet `.fullaicontr/skills/*.md` mit erstellen,
  anzeigen, ersetzen und löschen. Skills werden weiterhin begrenzt und alphabetisch injiziert.
- **G25 Pull-Request-Zusammenarbeit:** Das GitHub-Repo-Panel listet offene Pull Requests mit
  Nummer, Titel, Branchpaar und Autor; die GitHub-Seite lässt sich gezielt öffnen.
- **G26 Lokale Modelle:** Ollama, LM Studio und llama.cpp werden als keylose Laufzeiten geführt.
  Die Providerverwaltung erkennt Laufzeiten auf dem Gerät über Ollama `/api/tags` bzw. OpenAI-
  kompatible `/v1/models`. PC-/LAN-Modellserver können nach HTTPS-URL-Eingabe geprüft und
  ausgewählt werden; unverschlüsseltes HTTP bleibt auf Loopback beschränkt.
- **Eigene-App-Self-Mirror:** Das Datei-Explorer-Projektmenü kann `Herbertkickelt/fullaicontr`
  als isoliertes Projekt spiegeln. Import und Ausgangs-Checkpoint müssen vollständig sein;
  Fehler lösen Bereinigung und Rückkehr zum vorherigen Projekt aus. Schreib-, Lauf-, Restore-
  und Push-Werkzeuge benötigen dort trotz globaler Auto-Approve-Einstellung eine einzelne
  Nutzerfreigabe.
- **Roadmap-Status:** Themen verwenden stabile IDs statt Listenindizes. Unbekannte Themen
  starten als „geplant“; nur vorhandene Funktionen sind standardmäßig erledigt oder in Arbeit.
  Frühere indexbasierte Statuswerte bleiben gespeichert, werden aber nicht mehr auf andere
  Themen übertragen.

### Welle 1 – Sicherheit und Agent-Kern
G16, G19, G21, G7, G10, G11, G17, G30 sowie K42, K47, K43, K48.

### Welle 2 – Editor und Sprache
G1, G2, G3, G4, G5, G6 sowie K1-K14, K22-K26, K31-K35.

### Welle 3 – Git und QA
G7-G9, G12-G14 sowie K15-K18, K44-K46.

### Welle 4 – Team und Erweiterbarkeit
G10, G20, G22-G25, G29 sowie K27-K30, K36-K40, K49-K50.

### Welle 5 – Plattformzukunft
G26-G28 sowie Hintergrund-, Offline- und Accessibility-Tests auf realen Geräten.

## Bewusst nicht als sofortige Pflicht

- Vollständiges Desktop-LSP auf allen Android-SDKs ist ohne Runtime-/Server-Architektur nicht realistisch.
- Ein echter Hardware-Debugger ist nur mit Prozess-/ADB-/JVM-/Native-Adapter sinnvoll.
- Cloud-Sync bleibt opt-in; Datenschutz und lokaler Workspace bleiben Standard.
- Kein Auto-Push oder destructive Git-/Shell-Operationen ohne explizite Freigabe.
