---
description: Release vorbereiten - Katalog-Check, Tests, Version-Bump, Build, Commit vorbereiten
---
Bereite eine FullAiContr-Release vor (nichts pushen ohne Bestätigung):

1. `python3 scripts/verify_catalog.py` → muss exit 0 sein (sonst zuerst fixen).
2. `sh gradlew testDebugUnitTest --console=plain` → muss grün sein.
3. `version.txt` lesen, `<name>|<code>` BEIDE um 1 erhöhen (FIX #20 – niemals versionCode hart in build.gradle setzen).
4. `sh gradlew assembleDebug assembleRelease --console=plain` → APK-Pfade + Größen melden.
5. Commit im Repo-Stil vorbereiten (deutscher Topic-Präfix, ggf. Issue-Ref; nur die beabsichtigten Dateien stagen). Commit-Nachricht als Vorschlag zeigen und auf Bestätigung warten.
6. Hinweis: Push löst die CI auf allen Branches aus (Tests blockierend, APK-Artefakte).

Änderungen für die Commit-Nachricht: $@
