# FullAiContr – Projekt-Anweisungen für Coding-Agents

AI-Coding-Agent-App (Java, Single-Module `:app`, Package `com.fullaicontr`). Globale Regeln liegen in `~/.pi/agent/AGENTS.md`; diese Datei hat im Konfliktfall Vorrang.

## Befehle (Termux)

```bash
sh gradlew testDebugUnitTest --console=plain   # Unit-Tests (JVM, blockierend in CI)
sh gradlew assembleDebug --console=plain       # Debug-APK
sh gradlew assembleRelease --console=plain     # Release-APK (unsigned)
python3 scripts/verify_catalog.py              # Modell-Katalog gegen Live-APIs prüfen
```

- Kein globales Gradle: immer `sh gradlew` (Wrapper läuft über JDK 21 lokal, JDK 17 in CI – beides ok).
- SDK-Probleme: `export ANDROID_HOME=$HOME/android-sdk`. RAM: `gradle.properties` setzt `-Xmx2048m`; Daemon-Leichen mit `sh gradlew --stop` killen.
- Test-Report: `app/build/reports/tests/testDebugUnitTest/`.

## Konventionen

- **Version**: zentral in `version.txt`, Format `<name>|<code>` (aktuell `1|1`). Bei Release BEIDE Werte zusammen hochzählen (FIX #20) – versionCode/Name liest `app/build.gradle` daraus.
- **Commits**: deutscher Topic-Präfix + ggf. Issue-Nummer, z. B. `#16 Unit-Tests: ...` oder `Unzensiert OHNE Key: ...`. Keine Conventional-Commits-Prefixe erfinden.
- **Tests**: JUnit 4 + echte `org.json`-Implementierung (`testImplementation 'org.json:json'`), weil Android-Stubs im JVM-Test „Stub!"-Exceptions werfen (#16). Bugfix = erst failing Test, dann Fix. CI läuft Tests **blockierend** vor dem APK-Bau.
- **Sicherheit**: niemals API-Keys/Token committen. Keys gehören in `EncryptedSharedPreferences` (CryptoHelper). Cleartext/HTTP nur für localhost (`network_security_config.xml`). Kein Cloud-Backup der Prefs. Secret-Redaction: Keys/Token werden NIE in Tool-Outputs, Diffs, Chat- oder Agent-Antworten ausgegeben (`SecretRedactor`, zentral in `ToolRegistry.execute`; Auto-Dateien behalten das Original).
- **Kein Jetifier** (#17) – ausschließlich AndroidX-Libs; keine Support-Library einbauen.

## CI (`.github/workflows/android-ci.yml`)

- Trigger: **Push auf alle Branches**, PRs auf main, manuell (`workflow_dispatch`).
- Schritte: Checkout → JDK 17 → Gradle-Cache → `verify_catalog.py` (**continue-on-error**, nur Warnung) → `testDebugUnitTest` (blockierend) → Test-Report-Artefakt → signierte Debug-APK + Signaturprüfung bei jedem Push → Release-APK (unsigned, continue-on-error) → beide APKs als Artefakte (`fullaicontr-debug-APK`, `fullaicontr-release-APK`, `fullaicontr-unit-test-report`).
- CI-Status via gh: `gh run list`, `gh run view <id> --log-failed`, `gh run download <id>`.
- **Geparkte Warnungen – NICHT eigenmächtig bumpen** (nur auf ausdrücklichen Wunsch des Nutzers): `actions/checkout@v4`, `setup-java@v4` (v5 verfügbar), `upload-artifact@v4`, `gradle/actions/setup-gradle@v4` (Node 20 deprecated).

## Architektur (Kurzreferenz)

| Baustein | Datei(en) | Aufgabe |
|---|---|---|
| Agent-Loop | `AgentLoop`, `Engine`, `AgentConfig` | Tool-Calling-Schleife (nativ openai/anthropic/gemini + text-Fallback), Listener-API, CANCELLED-Flag |
| Subagenten | `SubagentManager` | Task-Tool: Rollen planner/explorer/coder/reviewer, eigener Loop, DEPTH-Limit 2 |
| Datei-Tools | `tools/FileTools`, `tools/ToolRegistry`, `tools/ToolCall`, `tools/ToolResult` | list/read/write/edit/delete/search auf `Workspace`, 9 Schemas + github_push, parseToolCalls |
| Workspace | `Workspace` | App-Workspace-Root, `resolve()` mit Path-Traversal-Schutz, `tree()`, Singleton `forContext` |
| Diffs | `DiffUtil` | LCS-Unified-Diff (Kontext 3, Cap 2000), `isDiff` |
| Agent-UI | `ChatAdapter` (TYPE_TOOL-Karten), `MainActivity.runAgent()`, Toolbar-Switch „Agent“, Menü 📂 | Timeline mit Status ⏳/✅/❌, Diff-Blöcken (+grün/−rot), Stop bricht Loop+HTTP ab |
| Explorer/Highlighting | `FileExplorerActivity`, `SyntaxHighlighter`, `HighlightRules` | Baum, Viewer/Editor, Spannable-Highlighting (11 Sprachen; Rules JVM-testbar) |
| Chat-UI | `MainActivity`, `ChatAdapter`, `ChatMessage` | RecyclerView-Chat, Senden/Stop, Langen-Druck-Kopieren; Agent-Modus togglebar |
| Provider-Engine | `ApiClient` | Provider-Register (`reg(...)`), Protokolle: `openai`, `gemini`, `anthropic`, `llamacpp`, `uncensored`, `gradio`; No-Key-Auto-Route; `callSingleRaw`/`engineFor`/`build*AgentBody` für Tool-Calls; Live-Streaming überall: Chat (openai/anthropic/gemini/gradio) + Agent (openai/anthropic/gemini/gradio) |
| Modell-Katalog | `ModelCatalog` | 142 Modelle, 39 Provider, Gratis/Unzensiert-Filter; wird von `verify_catalog.py` geparst |
| Darstellung | `CodeBlockParser`, `MarkdownFormatter` | Code-Boxen (```/~~~, auch ungeschlossen), Markdown, Kopier-Button |
| Persistenz | `Prefs`, `CryptoHelper` | Einstellungen, Keys verschlüsselt, Geheim-Modus; Agent-Prefs: `isAgentMode` (default true), `getAgentMaxIter` (12), `isAgentAutoApprove` |
| Secret-Redaction | `SecretRedactor` | Provider-Keys/GitHub-Token/Custom-Keys maskieren in Tool-Output+Diff (zentral `ToolRegistry.execute`), Chat-/Agent-Antworten; längste zuerst, Mindestlänge 8 |
| Eigene Provider | `CustomProvider`, `ProviderManagerDialog` | Anlegen/Bearbeiten/Löschen, Serialisierung |
| GitHub | `GitHubApi`, `GitHubActivity`, `PushSnapshot`, `ProjectArchive.importZipFlat/updateZipFlat`, `tools/GitHubTools` | PAT-Login (verschlüsselt, gemerkt), Repo-Liste + Commit-Log, Klonen (zipball), Pull ins bestehende Projekt, Push via Git-Data-API als EIN Commit (Ref→Tree→Blobs→Tree→Commit→Ref, tree-basierter Diff mit lokalen git-blob-SHAs, Initial-Commit für leere Repos), Projekt↔Repo-Verknüpfung in Prefs, github_push Agent-Tool (approval-gated, CANCELLED-Checks), Auto-Push nach Agent-Lauf (Opt-in, still bei fehlenden Voraussetzungen/synchron), Offline-Status via Snapshot |
| Persönlichkeiten | `PersonalityManager` | 10 vordefiniert + eigene (Name, Prompt, Temperatur, Provider) |
| Einstellungen | `SettingsActivity` | Provider-Liste mit Key-Status, pro Provider ein Dialog |

Invarianten, die Tests absichern: CodeBlockParser/MarkdownFormatter-Rendering, ModelCatalog↔ApiClient-Konsistenz (jeder Katalog-Provider muss im Register sein), URL-Normalisierung aller Protokolle, CustomProvider-/Persönlichkeits-Serialisierung, Auto-Löschen, Agent-Loop (Fake-Engine, auch parallele task-Batches), Workspace-Containment, edit_file-Eindeutigkeit, Diff-Format, Agent-Body-Bau, Agent-SSE-Parsing (openai-Fragment-Merge + anthropic/gemini-Reader + Chat-Verkettung), GitHub-Parser/Snapshot-Diff/zipball-Flat-Import/Git-Data-Body-Bau/github_push-Preconditions/Auto-Push-Message, Secret-Redaction (Maskierung/Überlappung/ToolResult), HighlightRules-Tokenizing. **621 JVM-Tests, alle blockierend in CI.**

## Sub-Agenten

Beim `subagent`-Tool **immer `agentScope: "both"`** übergeben – projekt-lokale Agenten liegen in `.pi/agents/`:

- `fullaicontr-tester` – Unit-Tests laufen lassen/erweitern (failing-test-first)
- `fullaicontr-builder` – Gradle-Builds, APK-Artefakte, CI-Analyse
- `catalog-verifier` – `verify_catalog.py` auswerten, ModelCatalog korrigieren
- Plus global: scout, planner, worker, reviewer, tester, android-builder, git-ops

Projekt-Workflows: `/build`, `/test`, `/verify-catalog`, `/release-prep` (in `.pi/prompts/`).

## Repo-Hygiene

Bekannter Altbestand (nicht erweitern, nicht ungefragt löschen): `d.sg`, `ghostmax_final.sh`, `ghostmax_final_v2.sh`, `fix_cryptohelper.sh`, `move_apk.sh`, `build.log`, `-`, `app/build.gradle.bak`. Build-Outputs (`app/build/`, APKs, Reports) nie committen.
