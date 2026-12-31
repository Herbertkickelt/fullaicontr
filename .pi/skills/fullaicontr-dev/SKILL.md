---
name: FullAiContr-dev
description: FullAiContr Android app development guide - architecture, protocols, data flow, build/test/CI commands, release checklist, and where each class lives. Use for any coding work in this repository.
---

# FullAiContr Development Guide

## Stack

Android-App (Java 8 syntax level), Single-Module `:app`, Package `com.fullaicontr`, compileSdk 36, minSdk 26. Dependencies: OkHttp 4.12 (HTTP/SSE), Material 1.11, RecyclerView, AppCompat, security-crypto 1.1.0-alpha06 (EncryptedSharedPreferences). Tests: JUnit 4 + echte org.json. Gradle 9.9.4 über Wrapper (`sh gradlew`), JDK 21 lokal und in CI.

## Befehle

```bash
sh gradlew testDebugUnitTest --console=plain   # Tests (blockierend in CI)
sh gradlew assembleDebug --console=plain       # Debug-APK
sh gradlew assembleRelease --console=plain     # Release-APK (unsigned, per Design)
python3 scripts/verify_catalog.py              # Katalog-Live-Check (CI: nur Warnung)
sh gradlew --stop                              # Daemons stoppen (Termux-RAM)
```

SDK fehlt → `export ANDROID_HOME=$HOME/android-sdk`. Test-Report: `app/build/reports/tests/testDebugUnitTest/`.

## Architektur & Datenfluss

Nachrichtfluss: `MainActivity` (UI/State) → `ApiClient` (wählt Provider+Protokoll, HTTP-Streaming) → Antwort-Events → `ChatMessage`/`ChatAdapter` (RecyclerView) → `CodeBlockParser` + `MarkdownFormatter` (Rendering: Code-Boxen mit Kopier-Button, Markdown).

### ApiClient (Herzstück)
- Provider-Register: `reg("Name", url, modell, protokoll, ...)`-Aufrufe; jeder im Katalog genutzte Provider muss hier registriert sein (Test prüft das).
- Protokolle: `openai` (OpenAI-kompatibel/SSE), `gemini` (nativ), `anthropic`, `llamacpp`, `uncensored` (Uncensored.ai, SSE reverse-engineered, Login email:passwort), `gradio` (HF-Spaces, keyless/anonym).
- No-Key-Auto-Route: Key-Provider ohne Key → lokaler llama.cpp-Server oder anonymer HF-Space, sofern erreichbar; Pollinations-Generation benötigt inzwischen einen API-Key.
- Stop-Button bricht laufende HTTP-Anfragen wirklich ab.

### ModelCatalog
- 144 Modelle, 40 Provider, 38 unzensierte Kategorie-Einträge; Kategorien (No Filter/Filtered), Gratis-Flags, Key-Links. Dropdown-Filter + Icons (🔞💻🧮🖼️🤖, 🆓).
- Wird von `scripts/verify_catalog.py` per Regex geparst → Format der Einträge nicht umbrechen (Parser + ModelCatalogTest hängen daran).

### Persistenz & Sicherheit
- `Prefs` + `CryptoHelper`: Einstellungen und API-Keys in EncryptedSharedPreferences (Android Keystore), kein Cloud-Backup.
- Geheim-Modus: Verlauf nie speichern, beim Aktivieren löschen. Auto-Löschen getestet (PrefsTest).
- HTTPS erzwungen außer localhost (`res/xml/network_security_config.xml`) – nie auf Weite-Cleartext aufweichen.

### Weitere Bausteine
- `PersonalityManager`: Persönlichkeiten (Name, Prompt, Temperatur, Provider), 10 vordefiniert, Serialisierung getestet.
- `CustomProvider` + `ProviderManagerDialog`: eigene Provider anlegen/bearbeiten/löschen mit Protokoll-Auswahl, Serialisierung getestet.
- `SettingsActivity`: Provider-Liste mit Key-Status, pro Provider EIN Dialog (Key/URL/Modell/Key-Link) statt Feldwand.

## Tests (7 Klassen, blockierend in CI)

`ApiClientTest` (Protokoll-URLs, Register-Konsistenz), `CodeBlockParserTest` (```/~~~ inkl. ungeschlossen), `CustomProviderTest`, `MarkdownFormatterTest`, `ModelCatalogTest`, `PersonalityManagerTest`, `PrefsTest`. Bugfix = erst failing Test. JVM-Tests brauchen die echte org.json-Dep (Stubs werfen „Stub!").

## CI (`android-ci.yml`)

Push auf alle Branches + PRs auf main + workflow_dispatch. Ablauf: verify_catalog (Warnung) → testDebugUnitTest (blockierend) → Report-Artefakt → assembleDebug → assembleRelease (tolerant) → APK-Artefakte. Status: `gh run list` / `gh run view <id> --log-failed`. Aktuelle Actions-Majors stehen in `.github/workflows/android-ci.yml`.

## Release-Checkliste

1. `python3 scripts/verify_catalog.py` → exit 0.
2. `sh gradlew testDebugUnitTest` → grün.
3. `version.txt` `<name>|<code>` BEIDE hochzählen (FIX #20; `app/build.gradle` liest daraus).
4. `sh gradlew assembleDebug assembleRelease` → APKs liegen in `app/build/outputs/apk/...`.
5. Commit im Repo-Stil (deutscher Topic-Präfix + Issue-Ref), Push löst CI aus (alle Branches).
6. CI-Run beobachten, Artefakte prüfen: `gh run watch` bzw. `gh run download <id>`.

## Sub-Agenten (agentScope "both")

`fullaicontr-tester` (Tests), `fullaicontr-builder` (Builds/CI), `catalog-verifier` (Katalog) — Details in `AGENTS.md`. Workflows: `/build`, `/test`, `/verify-catalog`, `/release-prep`.

## Known Clutter (nicht erweitern)

`d.sg`, `FullAiContr_final*.sh`, `fix_cryptohelper.sh`, `move_apk.sh`, `build.log`, `-`, `app/build.gradle.bak` — Altbestand; `app/build/`-Outputs niemals committen.
