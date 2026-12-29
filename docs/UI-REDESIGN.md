# FullAiContr v2 – UI-Redesign-Plan

Vergleich der Oberflächen der Top-5 und Design eines neuen, besseren UI. Grundlage: aktuelle
App (Chat + Ansichten + Explorer + Settings-Karten) und die Top-5-Referenzen.

## 1. Top-5-Vergleich: Was die Konkurrenz besser macht

| # | App | UI-Stärken (für uns relevant) | Was wir übernehmen |
|---|---|---|---|
| 1 | **ChatGPT-App** | Konversationsliste mit Zeit-Gruppierung (Heute/Gestern/Älter), per-Nachricht Overflow-Menü (Kopieren/Teilen/Regenerieren), Scroll-to-bottom-FAB, Composer mit Anhängen-Zeile | Konversationsverwaltung (uns fehlt Multi-Chat!), Overflow pro Nachricht, Scroll-FAB |
| 2 | **Claude-App** | Artifacts-Panel (Ergebnisse in separatem, vollem Panel), Modell-Picker direkt im Composer, ruhige Typografie, klare Dark/Light-Politur | Composer-Card mit eingebautem Modell-Chip, Artifacts-artige Vollansicht für Code |
| 3 | **Gemini-App** | Material-You (dynamische Farben), große freundliche Start-Eingabe, Vorschlags-Chips, saubere Typografie-Skala | Material-3-Migration + dynamische Farben (Android 12+), Vorschlags-Chips für wiederkehrende Aufgaben |
| 4 | **Cursor/Windsurf** | Composer getrennt vom Agent, Diff-Review mit Accept/Reject pro Datei, @-Kontext-Chips, Datei-Tree + Chat geteilt | Diff-Zentralansicht mit Accept/Reject (auf Checkpoint-Basis), @-Mentions-Chip im Composer |
| 5 | **Cline** | Agent-Timeline mit einklappbaren Schritten, prominenter Plan/Act-Toggle, Approval inline, Kostenanzeige sichtbar | Timeline haben wir ✓; Plan/Act-artiger Agent-Toggle bereits ✓; Kosten sichtbar machen (Budget in Status-Leiste) |

Gemeinsame Erkenntnis: **Alle Top-5 haben saubere Navigation zwischen Übersicht und Arbeitsansicht** –
uns fehlt vor allem (1) Konversationsverwaltung, (2) per-Nachrichten-Aktionen, (3) Material-3-Politur.

## 2. Neue Informationsarchitektur (4 Screens + Composer)

```
┌────────────────────────────────────────────────┐
│ Bottom-Navigation:  [Chats] [Agent] [Dateien] [Einstellungen] │
└────────────────────────────────────────────────┘
```

**Screen 1 – Chats (neu)**: Liste aller Konversationen, gruppiert (Heute/Gestern/Älter), jede Zeile:
Titel (erste Nutzer-Frage, gekürzt) · Datum · Provider-Badge · Anzahl Nachrichten. Aktionen:
Swipe rechts = Löschen, Long-Press = Umbenennen/Pinnen. FAB „+" = neue Konversation. Suche oben.

**Screen 2 – Agent (bisheriger Chat, Haupt-Screen)**:
- Status-Zeile (Projekt · Modell · Route) — bleibt
- Nachrichten-Timeline: Tool-Karten + Antworten wie bisher; NEU pro Nachricht ein „⋮"-Overflow:
  Kopieren / Teilen / Neu generieren / Bewerten (👍👎) / Löschen
- Scroll-to-bottom-FAB (erscheint beim Hochscrollen)
- Diff-Review-Drawer: nach Agent-Läufen öffnet sich unten ein Drawer „Änderungen (N)" mit
  Accept/Reject pro Datei (Accept = übernehmen, Reject = Checkpoint-Restore der Datei)
- Composer-Card (angehoben, wie Cursor/Claude): Zeile 1 = Bild-Chips; Zeile 2 = Eingabe (mehrzeilig
  bis 6 Zeilen, dann scroll); Zeile 3 = [🖼] [@Datei] [Modell-Chip] [Agent-Toggle] [Send/Stop]
- Task-Dashboard-Karte: während des Laufs eine Checkliste (geplante Schritte ✓/⏳/○) oben eingeklappt

**Screen 3 – Dateien (Explorer v2)**: Tabs oben: „Dateien" (Baum+Suche+Dashboard wie jetzt),
„Versionen" (Checkpoint-Liste mit Diff-Vergleich – P2-Features strukturiert), „Diffs" (zentral).

**Screen 4 – Einstellungen**: eigene Activity (rotationssicher statt Dialog), Liste der 5 Karten →
jede öffnet einen Unter-Screen (Claude-App-Stil). Toolbar mit Suchfeld für Einstellungen.

## 3. Design-System

- **Material 3** (Theme.Material3.*, material 1.11 enthält es) mit **dynamicColor** (Android 12+
  nutzt Wallpaper-Palette; darunter Fallback-Palette: Blau wie heute)
- **Typo-Skala**: Titel 20sp/600, Body 15sp/400, Meta 11sp/500 (Farbe neutral)
- **Spacing-Tokens**: 4/8/12/16dp, Radius: Karten 12dp, Bubbles 16dp, Composer 24dp
- **Emoji-Reduktion**: Status-Icons (✓/⏳/✗) nur in Tool-Karten; überall sonst Text/Farbe
- **Farb-Rollen**: Surface (Karten), Primary (Aktionen), Tertiary (Route/Budget-Akzente), Error

## 4. Stückliste (Dateien, Aufwand, Reihenfolge)

| Phase | Was | Dateien | Aufwand |
|---|---|---|---|
| **A1** | Material-3-Theme + dynamicColor + Farb-Rollen | styles.xml, values-night/, MainActivity/Explorer-Themes | M |
| **A2** | Multi-Konversationen: `ChatSessions.java` (JSON-Store), Konversationen-Screen, Wechsel/Laden | neu + MainActivity + ChatAdapter (Session-Wechsel) | L |
| **A3** | Composer-Card-Umbau (Zeilen-Layout, Modell-Chip, @-Chip, Enter-Pref-Anschluss) | activity_main.xml, MainActivity | M |
| **A4** | Per-Nachricht-Overflow (⋮-Menü: Copy/Share/Regen/Rate/Löschen) + Scroll-FAB | ChatAdapter, MainActivity, item-Layouts | M |
| **A5** | Diff-Review-Drawer mit Accept/Reject (Checkpoint-Restore je Datei) | neu `DiffDrawer` (BottomSheet), CheckpointManager (Datei-Restore) | M |
| **A6** | Task-Dashboard-Karte (Schritte aus Tool-Calls aggregiert, ✓/⏳/○) | ChatAdapter/MainActivity | M |
| **A7** | Explorer-Tabs (Dateien/Versionen/Diffs) | FileExplorerActivity + Layouts | S/M |
| **A8** | Settings-Activity mit Suche (ersetzt Dialog) | neu SettingsActivity, MainActivity-Aufruf | M |
| **A9** | Vorschlags-Chips (leerer Chat: „Recherche zu X", „Refactor Y" …) | MainActivity (leerer Zustand) | S |

Reihenfolge-Begründung: A1 zuerst (alles baut auf dem Theme auf), dann A2 (größter UX-Sprung),
danach A3/A4 (täglich sichtbar), dann A5-A9.

## 5. Sinnhaftigkeitsprüfung (Verworfenes)

| Idee | Verwerfen, weil |
|---|---|
| Split-Screen Chat+Dateien (Tablet) | Erst wenn Phone-UX steht; Fragment-Architektur-Umbau ohne Tablet-Basis = doppelter Aufwand |
| Custom-Animationen/Transitions-Set | Material 3 Defaults sind gut; eigener Motion-System = Pflegekosten ohne Funktionsgewinn |
| Selbst gezeichnete Bottom-Sheet-Frameworks | BottomSheetDialog aus Material reicht |
| Kompletter Neustart auf Compose | Java-Stack, 472 Tests, 39 Provider-Logik – Rewrite-Risiko unverhältnismäßig; M3 geht mit bestehendem View-System |

## 6. Offene Design-Entscheidungen (Fragen an den Nutzer)

1. Bottom-Navigation mit 4 Tabs – oder Chats als Home und Dateien/Einstellungen als Icons in der Toolbar?
2. Konversationen: Wie viele parallel behalten (unbegrenzt empfohlen, ältere archivierbar)?
3. Diff-Drawer: Auto-öffnen nach jedem Agent-Lauf oder nur per Badge-Klick? (Empfehlung: Badge-Klick)
