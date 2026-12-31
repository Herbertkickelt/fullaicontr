> **Aktualisiert 31.12.2026:** Diese ältere Roadmap ist teilweise überschrieben durch
> [`COMPETITIVE_ROADMAP_2027.md`](COMPETITIVE_ROADMAP_2027.md), die 30 große Themen,
> 50 kleine Themen und den Vergleich mit zehn führenden Coding-Umgebungen enthält.

# FullAiContr – Wettbewerbsvergleich & Roadmap

Vergleich mit Top-Referenzen (Stand 2026), Gap-Analyse in 20 Kategorien (je ≥10 Punkte), dann
Roadmap mit priorisierter Sinnhaftigkeitsprüfung. Legende je Punkt: ✅ = vorhanden, 🟡 = teilweise,
❌ = fehlt. P0..P3 = Roadmap-Priorität (P0 = als nächstes, P3 = später/optional).

## Referenzprodukte

| Bereich | Top 3 | Stärkste Eigenschaft |
|---|---|---|
| **Agent-Systeme** | Claude Code, OpenHands, Devin | Lange autonome Loops, Selbstkorrektur, Sandbox-Tests |
| **Subagent-Systeme** | Claude Code Task/Subagents, OpenAI Agents SDK, CrewAI/LangGraph | Isolierte Kontexte, Parallelität, strukturierte Hand-offs |
| **Coding-Clients** | Cursor, Windsurf, Cline | Apply-Modell für Multi-File-Edits, Repo-Kontext, Checkpoints |
| **AI-Clients** | ChatGPT, Claude App, Gemini | Streaming-UX, Multimodal, Konversations-Persistenz, Teilen |

---

## K1 – Agent-Kern (Loop, Planung, Selbstkorrektur)
| # | Punkt | FullAiContr | P |
|---|---|---|---|
| 1 | Tool-Calling-Loop mit Iterationslimit | ✅ (maxIter) | – |
| 2 | Task-Zerlegung (Plan → Schritte → Ausführung) | 🟡 (planner-Rolle, kein festgehaltener Plan) | P1 |
| 3 | Selbstkorrektur nach Tool-Fehlern (Retry mit Kontext) | ✅ (fail → zurück ans Modell) | – |
| 4 | Anti-Loop-Regel (2× identischer Fehler → neu planen) | ✅ (Systemprompt) | – |
| 5 | Ziel-Checkpointing (Plan zwischen Iterationen persistieren) | ❌ | P2 |
| 6 | Aufgaben-Abbruch mit Zwischenstand („Was wurde getan") | ✅ (Lauf-Summary + Timeline-Karten) | – |
| 7 | Fortschritts-Prozent/Meilensteine im Loop | 🟡 (TaskDashboard: Schritte live, kein %-Satz) | P2 |
| 8 | Resume nach Abbruch („Weiter” nimmt letzten Stand auf) | ✅ (AgentRunState + Fortsetzen-Dialog) | – |
| 9 | Multi-Task-Warteschlange (mehrere Aufgaben nacheinander) | ❌ | P2 |
| 10 | Erfolgskriterien prüfen (Definition-of-Done vor Loop-Ende) | ❌ | P2 |
| 11 | Hintergrund-Ausführung (Loop läuft, App-Hintergrund überlebt) | ✅ (AgentForegroundService + Wake-Lock) | – |
| 12 | Watchdog (hängender Request → Timeout + Route-Wechsel) | 🟡 (HTTP-Timeouts, kein Loop-Watchdog) | P2 |

## K2 – Tool-Ökosystem
| # | Punkt | FullAiContr | P |
|---|---|---|---|
| 1 | Datei-Tools (list/read/write/edit/delete/search) | ✅ | – |
| 2 | Task-Tool (Subagenten) + Workspace-Baum | ✅ | – |
| 3 | Shell/Befehls-Tool (sandboxed) | ✅ (run_command: Blocklist+Timeout, Approval) | – |
| 4 | Web-Fetch/HTTP-Tool (Doku lesen, APIs testen) | ✅ (web_fetch, SSRF-Schutz) | – |
| 5 | Git-Tool (status/diff/commit/log) | ❌ | P1 |
| 6 | Tool-Whitelist/Blacklist pro Projekt | ❌ | P2 |
| 7 | Tool-Argument-Validierung mit verständlichen Fehlern | ✅ (resolve/edit_file) | – |
| 8 | Tool-Ausführungs-Zeitlimit ( watchdog pro Tool) | ❌ | P2 |
| 9 | Benutzerspezifische Tools (Skills/ macros) | ✅ (Custom-Tools `.fullaicontr/tools.json`) | – |
| 10 | MCP-Client-Support | ❌ | P3 |
| 11 | Tool-Ergebnis-Cache (identische reads nicht doppelt) | ❌ | P3 |
| 12 | Batch-Tool-Calls in einer Iteration (parallel) | 🟡 (task-Calls parallel, Rest sequentiell) | P2 |

## K3 – Subagenten/Orchestrierung
| # | Punkt | FullAiContr | P |
|---|---|---|---|
| 1 | Rollen (planner/explorer/coder/reviewer) | ✅ | – |
| 2 | Isolierte Kontexte + Rekursionslimit | ✅ (DEPTH 2) | – |
| 3 | **Parallele Subagenten** (mehrere tasks gleichzeitig) | ✅ (≥2 task-Calls je Iteration parallel) | – |
| 4 | Strukturierter Hand-off (Ergebnis-Schema: Befunde/Pfade/Status) | 🟡 (freier Text) | P1 |
| 5 | Subagent-Fortschritt im UI sichtbar (live) | ✅ (Subagent-Live-Stream in task-Karten) | – |
| 6 | Abbruch propagiert in Subagenten | ✅ (CANCELLED-Check) | – |
| 7 | Rollen-Prompts vom Nutzer editierbar | ❌ | P2 |
| 8 | Subagent-Kosten/Token-Budget | ❌ | P2 |
| 9 | Team-Workflows (reviewer muss coder-Ergebnis freigeben) | ❌ | P2 |
| 10 | Subagent-Ergebnis-Cache (doppelte explorer-Fragen) | ❌ | P3 |
| 11 | Per-Rolle Modellwahl (explorer=gratis, coder=stark) | ✅ (AgentConfig.withRoleEngine, Prefs `role_model_<rolle>`) | – |

## K4 – Kontext-Management
| # | Punkt | FullAiContr | P |
|---|---|---|---|
| 1 | Verlaufs-Fenster (letzte N Nachrichten) | ✅ | – |
| 2 | Workspace-Baum im Systemprompt | ✅ | – |
| 3 | Kontext-Kompression (alte Nachrichten zusammenfassen) | ✅ (ContextCompressor) | – |
| 4 | Repo-Map (Dateien+Signaturen statt Volltext) | 🟡 (tree, keine Signaturen) | P1 |
| 5 | @-Mentions für Dateien im Prompt | ✅ (MentionExpander) | – |
| 6 | Token-Zähler/Anzeige (Kontextauslastung) | ✅ (StatsPanel, „Tokens (geschätzt)”) | – |
| 7 | Auto-Truncation vor Provider-Limit (statt Fehler) | ✅ (ApiClient) | – |
| 8 | Relevant-Datei-Auswahl (geänderte Dateien priorisieren) | ❌ | P2 |
| 9 | Persistente Notizen/Memory über Sessions | ✅ (AGENT.md via ContextInjector) | – |
| 10 | Prompt-Vorlagen (wiederverwendbare Aufgaben) | 🟡 (Persönlichkeiten) | P2 |
| 11 | Kontext-Editor (manuell entfernen/anpinnen) | ❌ | P2 |

## K5 – Modell-/Provider-Abstraktion
| # | Punkt | FullAiContr | P |
|---|---|---|---|
| 1 | 39 Provider, 142 Modelle, 6 Protokolle | ✅ | – |
| 2 | Native Tool-Calls (openai/anthropic/gemini) + Text-Fallback | ✅ | – |
| 3 | Multi-Route-Failover + ∞-Modus + IP-Rotation | ✅ (Alleinstellungsmerkmal) | – |
| 4 | Cooldown-Erkennung aus Limit-Text | ✅ | – |
| 5 | Provider-Test-Suite + nur-getestete-Anzeige | ✅ | – |
| 6 | Kosten-Anzeige pro Anfrage (Token×Preis) | ✅ (BudgetManager + StatsPanel) | – |
| 7 | Modell-Empfehlung nach Aufgabe (coding vs. cheap) | ❌ | P2 |
| 8 | Per-Route Modellbudget (max Requests/Provider/Tag) | ❌ | P2 |
| 9 | Antwort-Qualitäts-Tracking (welche Route war gut) | ✅ (QualityTracker) | – |
| 10 | Neue Provider ohne App-Update (Remote-Katalog) | ✅ (CatalogRemote) | – |
| 11 | Streaming der Antworten (SSE Token-für-Token) | ✅ (alle 6 Protokolle, Chat+Agent) | – |

## K6 – Datei-Operationen & Workspace
| # | Punkt | FullAiContr | P |
|---|---|---|---|
| 1 | Workspace + Projekte + Containment | ✅ | – |
| 2 | Auto-Dateien (Marker-Parser, modellunabhängig) | ✅ (Alleinstellungsmerkmal) | – |
| 3 | edit_file mit Eindeutigkeitsprüfung + Diff | ✅ | – |
| 4 | Projekt-Backup/Export (ZIP) | ✅ (FileExplorer: SAF-Export/Import) | – |
| 5 | Datei-Historie (Versionen pro Datei, Rollback) | ❌ | P1 |
| 6 | Vor jedem Write Datei-Snapshot (undo) | 🟡 (nur Lauf-Summary) | P1 |
| 7 | Binär-Dateien erkennen/schützen | 🟡 (search skip) | P2 |
| 8 | Projekt-Templates (Android/Python/Web Grundgerüst) | ❌ | P2 |
| 9 | Externe Ordner öffnen (SAF) | ❌ | P2 |
| 10 | Großdatei-Streaming (read offset/limit vorhanden ✓) | ✅ | – |
| 11 | Suche im Projekt mit Vorschau | ✅ (search_files) | – |
| 12 | Datei-Vergleich (zwei Versionen Diff) | 🟡 (nur write/edit-Diffs) | P2 |

## K7 – Shell/Prozess-Ausführung
| # | Punkt | FullAiContr | P |
|---|---|---|---|
| 1 | Shell-Tool in App-Sandbox (toybox: ls/grep/…) | ❌ | P2 |
| 2 | Termux-Integration (Runs in Termux-Umgebung) | 🟡 (llama.cpp-Server-Steuerung) | P2 |
| 3 | Approval-Gate vor Befehlen | ❌ | P1 |
| 4 | Befehls-Historie + Ausgabe-Anzeige | ❌ | P2 |
| 5 | Gefahrliche Befehle blocken (rm -rf, curl | sh) | ❌ | P1 |
| 6 | Python/Script-Runner (Datei ausführen, Ausgabe zurück) | ❌ | P2 |
| 7 | Test-Runner-Tool (gradlew/npm test → Ergebnis ins Loop) | ❌ | P1 |
| 8 | Exit-Code/Stdout/Stderr getrennt | ❌ | P2 |
| 9 | Long-Running-Prozesse (Server starten/stoppen) | 🟡 (llama.cpp) | P2 |
| 10 | Command-Caching/Idempotenz | ❌ | P3 |

## K8 – Code-Intelligenz
| # | Punkt | FullAiContr | P |
|---|---|---|---|
| 1 | Syntax-Highlighting 11 Sprachen | ✅ | – |
| 2 | Datei-Baum-Icons nach Extension | ✅ | – |
| 3 | Code-Faltung/Zeilennummern im Editor | ❌ | P2 |
| 4 | Fehler-Unterstreichung/Lint-Anzeige | ❌ | P3 |
| 5 | Go-to-Definition/Symbol-Suche | ❌ | P3 |
| 6 | Auto-Vervollständigung im Editor | ❌ | P3 |
| 7 | Formatierung (dart format/java tidy) | ❌ | P3 |
| 8 | Refactor-Assist (Rename über Dateien) | ❌ | P3 |
| 9 | Sprache aus Extension ableiten für Highlighting | ✅ | – |
| 10 | Große Dateien performant (Cap/Streaming) | 🟡 (Highlight-Cap 5000 Zeilen) | P2 |

## K9 – Chat-UX
| # | Punkt | FullAiContr | P |
|---|---|---|---|
| 1 | Markdown + Code-Boxen mit Copy | ✅ | – |
| 2 | Tool-Karten kollabierbar + Diff farbig | ✅ | – |
| 3 | Alles kopierbar (Long-Press überall) | ✅ | – |
| 4 | Streaming-Anzeige (Antwort wächst live) | ❌ | P1 |
| 5 | Teilen-Button (Antwort teilen) | ❌ | P1 |
| 6 | Sprachausgabe (TTS) der Antworten | ❌ | P3 |
| 7 | Spracheingabe (STT) | ❌ | P3 |
| 8 | Nachrichten-Suche im Verlauf | ❌ | P2 |
| 9 | Antwort-Regenerieren/Varianten | ❌ | P2 |
| 10 | Markdown-Export (Chat als MD/PDF) | ❌ | P2 |
| 11 | Bild-Highlighting/Screenshot-Anzeige | ❌ | P3 |
| 12 | Enter-Verhalten einstellbar (send vs. newline) | ❌ | P2 |

## K10 – Ansichten/Dashboards
| # | Punkt | FullAiContr | P |
|---|---|---|---|
| 1 | Ansicht-Filter (Alle/Agent/Subagenten/Antworten) | ✅ | – |
| 2 | Clean-Vordergrund-Modus | ✅ | – |
| 3 | Projekt-Dashboard (Dateien, letzte Änderungen, Status) | 🟡 (Explorer + Summary) | P1 |
| 4 | Task-Übersicht (laufende/abgeschlossene Aufgaben) | ❌ | P2 |
| 5 | Route-/Provider-Status-Panel (welche ∞-Route aktiv) | 🟡 (failLog) | P1 |
| 6 | Aktivitäts-Verlauf (Zeitachse aller Läufe) | ❌ | P2 |
| 7 | Statistiken (Tokens, Requests, Kosten pro Tag) | ❌ | P2 |
| 8 | Diff-Zentralansicht (alle Diffs eines Laufs) | ❌ | P2 |
| 9 | Dark/Light + Schriftgröße | ✅ | – |
| 10 | Widget/Quick-Tile (Agent auf Aufgabe setzen) | ❌ | P3 |

## K11 – Datei-Explorer/Editor
| # | Punkt | FullAiContr | P |
|---|---|---|---|
| 1 | Baum, Viewer, Editor, Neu/Löschen/Umbenennen | ✅ | – |
| 2 | Projekte (wechseln/anlegen/löschen) + Containment | ✅ | – |
| 3 | Suche im Explorer (Dateiname filtern) | ❌ | P1 |
| 4 | Mehrere Tabs (offene Dateien) | ❌ | P2 |
| 5 | Undo/Redo im Editor | ❌ | P2 |
| 6 | Git-Status-Icons (geändert/neu) | ❌ | P2 |
| 7 | Suche-und-Ersetze im Editor | ❌ | P2 |
| 8 | Pin/favoriten | ❌ | P3 |
| 9 | Drag&Drop-Umsortieren | ❌ | P3 |
| 10 | Extern öffnen (Intent an andere Apps) | ❌ | P2 |
| 11 | Datei-Metadaten (Größe/Datum) | ✅ (Liste) | – |

## K12 – Git/VCS
| # | Punkt | FullAiContr | P |
|---|---|---|---|
| 1 | git-Tool für den Agent (status/add/commit/diff) | 🟡 (anders gelöst: Checkpoints + github_push) | – |
| 2 | Auto-Commit nach jedem Lauf (Checkpoint) | ✅ (Auto-Push „Agent: <Aufgabe>“ + Checkpoints) | – |
| 3 | Branch-Verwaltung (Experiment-Branches) | ✅ | – |
| 4 | Rollback auf Lauf-Start (Checkpoint-Restore) | ✅ | – |
| 5 | Git-Log-Ansicht | ✅ (Commit-Log in GitHubActivity) | – |
| 6 | Remote push/pull (GitHub-Token) | ✅ | – |
| 7 | .gitignore-Bewusstsein | ✅ | – |
| 8 | Diff-Ansicht pro Commit | ✅ (Commit-Diff mit Patch in GitHubActivity) | – |
| 9 | JGit einbetten (kein Shell-nötig) | ❌ (bewusst REST statt JGit) | – |
| 10 | Conflict-Anzeige/Resolve-Assist | ❌ | P3 |

## K13 – Sicherheit & Privacy
| # | Punkt | FullAiContr | P |
|---|---|---|---|
| 1 | Keys in EncryptedSharedPreferences | ✅ | – |
| 2 | Key-Sicherung überlebt Deinstallation (SAF+Auto-Sync) | ✅ | – |
| 3 | Pfad-Containment (Traversal/Symlinks) | ✅ (Canonical) | – |
| 4 | Root-Lösch-Schutz | ✅ | – |
| 5 | Approval-Modus für Schreib-Operationen | 🟡 (Flag vorhanden, kein Gate-UI) | **P0** |
| 6 | Secret-Redaction in Logs/Diffs (Keys nie anzeigen) | ❌ | P1 |
| 7 | Audit-Log (wer hat wann was geändert) | 🟡 (Tool-Karten) | P2 |
| 8 | Kein Cloud-Backup der Prefs | ✅ | – |
| 9 | HTTPS-Erzwingung (außer localhost) | ✅ | – |
| 10 | Geheim-Modus (kein Verlauf) | ✅ | – |
| 11 | Passwort/Biometrie-Sperre für die App | ❌ | P2 |
| 12 | Export mit Verschlüsselung (passwortgeschützt) | ❌ | P2 |

## K14 – Persistenz & Sync
| # | Punkt | FullAiContr | P |
|---|---|---|---|
| 1 | Chat-Historie + Auto-Löschen | ✅ | – |
| 2 | Key-Backup/Restore (SAF) | ✅ | – |
| 3 | Session-Speicherung (Agent-Lauf pausieren/fortsetzen) | ✅ (AgentRunState + Fortsetzen-Dialog) | – |
| 4 | Projekt-Export/Import (ZIP via SAF) | ✅ (FileExplorer) | – |
| 5 | Multi-Device-Sync (Datei-basiert) | ❌ | P3 |
| 6 | Einstellungs-Export (alles außer Keys) | ❌ | P2 |
| 7 | Automatische Backups (täglich, rotierend) | ❌ | P2 |
| 8 | Verlauf-Suche über Sessions | ❌ | P2 |
| 9 | Migrationstool (alte App-Daten übernehmen) | ❌ | P3 |
| 10 | Crash-Recovery (offener Lauf wird fortgesetzt) | ✅ (crashed-Erkennung + Fortsetzen) | – |

## K15 – Kosten-/Quota-Management
| # | Punkt | FullAiContr | P |
|---|---|---|---|
| 1 | Multi-Route-Failover, ∞-Modus, Cooldown | ✅ | – |
| 2 | Provider-Test-Suite | ✅ | – |
| 3 | Budget-Limit (max Requests/Tag/Provider, nutzbar setzbar) | ✅ (BudgetManager + UI) | – |
| 4 | Token-/Kostenschätzung pro Anfrage | ✅ (BudgetManager.estimateTokens) | – |
| 5 | Kosten-Statistik (Tag/Woche, pro Provider) | ❌ | P2 |
| 6 | „Billig-Modus“ (nur gratis Routen erzwingen) | ✅ (BudgetManager) | – |
| 7 | Rate-Limit-Kalender (wann wieder verfügbar) | ❌ | P2 |
| 8 | Quota-Status-Anzeige pro Provider im UI | ❌ | P2 |
| 9 | Kostenwarnung (Schwellwert) | ❌ | P2 |
| 10 | Preis-Tabelle im Katalog (pro Modell) | ❌ | P2 |

## K16 – Fehlerbehandlung/Robustheit
| # | Punkt | FullAiContr | P |
|---|---|---|---|
| 1 | Root-Cause-Fehlermeldungen (friendlyHttpError) | ✅ | – |
| 2 | Ausweichen einstellbar (Fallback an/aus) | ✅ | – |
| 3 | Provider-Test → Ursache statt Rätselraten | ✅ | – |
| 4 | Generation-Guard + Stop überall | ✅ | – |
| 5 | Crash-Handling (App-Kill während Lauf) | ✅ (AgentRunState/crashed + CrashLog) | – |
| 6 | Netzwerk-Wechsel-Resilienz (WLAN→Mobil im Lauf) | 🟡 (Retry in Route) | P2 |
| 7 | Konsistente Error-Typen (statt Text-Sniffing überall) | 🟡 | P2 |
| 8 | Wiederherstellen nach halbgeschriebenem File (Atomic-Write) | ✅ (Temp-Datei + rename in Workspace.writeFile) | – |
| 9 | Health-Check der aktiven Route | 🟡 (Provider-Test manuell) | P2 |
| 10 | Telemetrie lokal (Fehler-Statistik) | ❌ | P3 |

## K17 – Erweiterbarkeit (MCP/Skills/Plugins)
| # | Punkt | FullAiContr | P |
|---|---|---|---|
| 1 | MCP-Client (stdio/HTTP) für externe Tools | ❌ | P3 |
| 2 | Skill-/Prompt-Bibliothek (lokal erweiterbar) | ✅ (`.fullaicontr/skills/*.md` via ContextInjector) | – |
| 3 | Custom-Provider ohne Update | ✅ (UI) | – |
| 4 | Plugin-Hooks (vor/nach Tool-Call) | ❌ | P3 |
| 5 | Script-Trigger (bei Datei-Änderung X ausführen) | ❌ | P3 |
| 6 | Web-Hook/REST-Server (App als Backend) | ❌ | P3 |
| 7 | Import/Export von Skill-Packs | ❌ | P3 |
| 8 | Tool-Schema-Editor (eigene Tools definieren) | ❌ | P3 |
| 9 | Remote-Katalog (Provider-Liste updaten) | ✅ (CatalogRemote) | – |
| 10 | App-Intents („Agent, mache X" von außen) | ❌ | P2 |

## K18 – Multimodalität
| # | Punkt | FullAiContr | P |
|---|---|---|---|
| 1 | Bild-Generierung (DALL·E/Imagen) | ✅ | – |
| 2 | Bild-Eingabe (Screenshot/Error-Foto an Modell) | ✅ (Chat-Pfad, Vision) | – |
| 3 | Datei-Anhang (PDF/Text ins Modell) | ❌ | P2 |
| 4 | TTS-Ausgabe | ✅ (TtsManager) | – |
| 5 | STT-Eingabe | ❌ | P3 |
| 6 | Screen-Context (aktueller Bildschirm mitteilen) | ❌ | P3 |
| 7 | Kamera-Direkteingabe | ❌ | P3 |
| 8 | Audio-Transkription (Whisper-kompatibel) | ❌ | P3 |
| 9 | Vision-Modell-Routing (nur vision-fähige wählen) | ❌ | P2 |
| 10 | Bild-Beschreibung/OCR-Pipeline | ❌ | P3 |

## K19 – Testing/QA-Integration
| # | Punkt | FullAiContr | P |
|---|---|---|---|
| 1 | 660 JVM-Tests, CI blockierend | ✅ | – |
| 2 | Agent führt Projekt-Tests aus (Tool) | ✅ (run_tests: Gradle/npm/pytest, Approval) | – |
| 3 | Test-first-Workflow (Agent schreibt Tests zuerst) | 🟡 (Prompt-Richtlinie) | P2 |
| 4 | Lint/Format-Check nach Edits | ❌ | P2 |
| 5 | Verifizierungs-Schritt vor Loop-Ende (reviewer-Pflicht) | 🟡 (Rolle optional) | P2 |
| 6 | Regression-Schutz (Datei-Hash vor/nach) | 🟡 (Snapshot-Summary) | P2 |
| 7 | CI-Integration (GitHub Actions auslösen) | ❌ | P3 |
| 8 | Smoke-Test-Modus (App startet, Kernpfade ok) | 🟡 | P2 |
| 9 | Fuzzing der Parser (AutoApply/CodeBlock) | ❌ | P2 |
| 10 | Release-Checkliste automatisiert | ❌ | P3 |

## K20 – Performance/Ressourcen (Mobile)
| # | Punkt | FullAiContr | P |
|---|---|---|---|
| 1 | Schlanker Stack (kein WebView/JS) | ✅ | – |
| 2 | Foreground-Service für lange Läufe | ❌ | **P0** |
| 3 | Wake-Lock während Agent-Lauf | ❌ | **P0** |
| 4 | RecyclerView-Paging bei sehr langen Chats | ❌ | P2 |
| 5 | Antwort-Caching (gleiche Anfrage) | ❌ | P3 |
| 6 | Parallele Requests throttlen (Netz) | 🟡 | P2 |
| 7 | Akku-Schonmodus (Pausen im ∞-Modus) | ✅ (15 s Pause) | – |
| 8 | Arbeitsspeicher-Guards (Caps überall) | ✅ | – |
| 9 | Startzeit-Optimierung (lazy Katalog) | 🟡 | P3 |
| 10 | Hintergrund-Restriktionen respektieren (Doze) | ❌ | P1 |

---

## Roadmap (priorisiert, mit Sinnhaftigkeitsprüfung)

### P0 – Sofort (hoher Nutzen, vertretbarer Aufwand)
| # | Maßnahme | Kategorie | Warum (Sinnhaftigkeit) | Verworfene Alternative |
|---|---|---|---|---|
| 1 | **Foreground-Service + Wake-Lock** für Agent-Läufe | K20/K1 | Ohne das stirbt ∞-Modus bei Bildschirm-Aus/Doze – Kernversprechen „läuft im Hintergrund" bricht. Höchster Nutzen für bestehende Features. | Nur „Bildschirm anlassen"-Hinweis: unzuverlässig, Nutzer-Ärger |
| 2 | **Approval-Gate** (Schreib-Operationen bestätigen, Cline-Stil) | K13/K7 | Steuerungsversprechen des Nutzers („steuerbar"); `agentAutoApprove`-Flag existiert schon, nur UI fehlt. Geringer Aufwand, große Sicherheitswirkung. | Alles immer auto: Riskant bei Agent im falschen Projekt |
| 3 | **Atomic-Write** (Temp-Datei + rename) in Workspace.writeFile | K16/K6 | Verhindert korrupte Dateien bei Abbruch – Grundlage für Vertrauen in Auto-Dateien. Mini-Aufwand. | Multipart-Sync: Overkill |
| 4 | **Projekt-Export/Import (ZIP via SAF)** | K14/K6 | Portabilität = Nutzervertrauen (wie Key-Backup schon); macht Projekte teilbar/backupbar. | Voll-Sync (Cloud): P3, zu komplex jetzt |
| 5 | **Kontext-Kompression** (alten Verlauf zusammenfassen statt abschneiden) | K4 | Größter Effektivitätsgewinn bei langen Aufgaben; ohne sie verliert der Agent frühe Entscheidungen. | Nur Fenster vergrößern: kostet Token, löst nichts |

### P1 – Nächste Etappe (Wettbewerbs-relevant)
| # | Maßnahme | Kategorie | Warum | Verworfen |
|---|---|---|---|---|
| 6 | Parallele Subagenten (2–3 tasks concurrently) | K3 | Cline/Claude-Code-Standard; spart massiv Zeit bei Recherche+Review. DEPTH ist ThreadLocal → pro Thread ok. | Unbegrenzt parallel: Mobile-RAM/Netz |
| 7 | Per-Rolle Modellwahl (coder=stark, explorer=gratis) | K3/K5 | Verbindet Subagenten mit ∞-Routen = einzigartig kosteneffizient | Feste Zuordnung: zu unflexibel |
| 8 | Streaming-Anzeige (SSE Chunk-Callback) | K9/K5 | UX-Standard bei allen Top-Clients; blockierend wirkt „alt". Umfangreichster Umbau (alle Protokolle) – deshalb P1 nicht P0. | Ganze Antwort puffern: Status quo |
| 9 | Git-Tool + Auto-Checkpoint-Commits + Rollback | K12/K6 | Cursor/Cline-Kernfeature (Checkpoints); Rollback senkt Angst vor Agent-Edits drastisch | JGit sofort: erst Tool-Design klären |
| 10 | Web-Fetch-Tool (Doku/APIs lesen) | K2 | Agent kann Doku/Endpoints prüfen → weniger Halluzination | Browser-Tool: zu komplex auf Mobile |
| 11 | Budget-Limit + „Billig-Modus" + Kosten-/Token-Anzeige | K15 | Kontrolle + Transparenz (Steuerbarkeit); ∞-Modus ohne Budget-Zähler = blind | Harte Kostenabrechnung: keine Preis-APIs verlässlich |
| 12 | Session-Resume + Crash-Recovery (Lauf-State persistieren) | K14/K1 | „Weiter" funktioniert dann wirklich; Foreground-Service ergänzt dies | Kompletter State-Serialisierung: P2 |
| 13 | Bild-Eingabe (Screenshot an Vision-Modelle) | K18 | Massives Coding-Argument (Error-Screenshots); OpenAI/Gemini-Protokolle unterstützen es | OCR-Pipeline: Qualität fraglich |
| 14 | Test-Runner-Tool (gradlew/test ausführen → Ergebnis ins Loop) | K19/K7 | Selbstverifikation = Qualitäts-Sprung; Termux-Pfad vorhanden | CI-Trigger: braucht Remote-Repo-Setup |
| 15 | @-Mentions + Token-Zähler + Auto-Truncation | K4 | Kontext-Kontrolle (Steuerbarkeit), verhindert Provider-Limit-Fehler | Embedding-Retrieval: P3, schwer auf Mobile |
| 16 | Explorer-Suche + Project-Dashboard + Route-Status-Panel | K11/K10 | Alltagseffizienz; Status-Panel macht ∞-Modus beobachtbar | Widgets: P3 |

### P2 – Ausbau

> **Stand Dez 2026 (Reality-Sync):** P0 vollständig umgesetzt; P1 komplett erledigt – inkl. #14 Test-Runner (`run_tests`) und #6/#8/#12 (task-Parallelität, Streaming, Session-Resume). Offen geblieben: P2-/P3-Reste pro Kategorie sowie K1 #9 (Warteschlange), K1 #12 (Loop-Watchdog), K2 #6 (Tool-Whitelist), K4 #4 (Repo-Map-Signaturen).
Multi-Task-Warteschlange, Task-Dashboard, Aktivitäts-Zeitachse, Statistiken, Diff-Zentralansicht, Rolle-Prompts editierbar, Hand-off-Schema, Shell-Tool (sandboxed, approval-gated), Datei-Historie/Rollback ohne Git, Templates, SAF-externe Ordner, Tabs/Undo/Suche-ersetze im Editor, Git-Branches/Log/Remote, Audit-Log, Biometrie-Sperre, Backup-Rotation, Token-Statistiken, Quota-Kalender, Streaming-Metadata, Konsistente Error-Typen, Health-Checks, Skills-Bibliothek, App-Intents, Datei-Anhänge, Vision-Routing, Lint-Gate, Fuzzing-Parser, RecyclerView-Paging, Projekt-Diff-Ansicht.

### P3 – Optional/Später
MCP-Client, Plugin-Hooks, Script-Trigger, REST-Server, Remote-Katalog, Antwort-Qualitäts-Tracking, Tool-Cache, TTS/STT, Screen-Context, Kamera, Audio-Transkription, Multi-Device-Sync, Migrationstool, Widgets, Telemetrie, Auto-Vervollständigung/LSP, Refactor-Assist, Release-Automation, CI-Trigger, Antwort-Caching.

### Bewusst verworfen (Sinnhaftigkeitsprüfung negativ)
| Idee | Grund der Verwerfung |
|---|---|
| Lokales LLM als Standard-Route (On-Device-Inferenz) | RAM/Qualität auf Median-Geräten unzureichend; llama.cpp bleibt Opt-in-Feature |
| Eigene IDE-Engine (Voll-Editor wie Cursor) | Aufwand/Nutzen für Mobile unbalanciert – Ziel bleibt „Agent-first, Viewer/Editor leicht" |
| Cloud-Account/Server-Sync als Pflicht | Widerspricht Privacy-Versprechen (lokal-first) |
| Vollautomatisches Pushen in fremde Repos | Sicherheitsrisiko ohne Approval-Konzept (P1-Gate zuerst) |
| Eigene Tokenizer-Implementierung | Existing-Libraries/Provider-Zählung genügt; Wartungslast ohne Nutzen |

## Effektivitäts-/UX-Gewinne in einer Zeile pro P0/P1
1. Foreground-Service → „∞-Modus überlebt den Homescreen" (Kernversprechen).
2. Approval-Gate → „Der Agent macht nur, was ich freigebe" (Vertrauen).
3. Atomic-Write → „Nie wieder halbe Dateien" (Zuverlässigkeit).
4. Projekt-ZIP → „Mein Projekt gehört mir, nicht der App" (Portabilität).
5. Kontext-Kompression → „Lange Aufgaben bleiben kohärent" (Effektivität).
6. Parallele Subagenten + Rollen-Modelle → „Schneller und trotzdem gratis" (Effizienz).
7. Git-Checkpoints → „Jeder Lauf ist rückgängig machbar" (Sicherheit).
8. Streaming → „Fühlt sich wie ChatGPT, arbeitet wie Claude Code" (UX).
