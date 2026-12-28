---
description: FullAiContr bauen - assembleDebug/assembleRelease via gradlew und Ergebnis melden
---
Baue FullAiContr mit dem Sub-Agent-Tool (agentScope "both") oder direkt:

1. Führe aus: `sh gradlew assembleDebug --console=plain` (und `sh gradlew assembleRelease --console=plain`, wenn Release gewünscht oder $@ release enthält; bei "test" zuerst `sh gradlew testDebugUnitTest --console=plain`).
2. Bei Fehlern: Root-Cause analysieren (SDK → `export ANDROID_HOME=$HOME/android-sdk`; OOM → `sh gradlew --stop`, einmal wiederholen), kleinste Lösung, Task erneut ausführen.
3. Melde: Exit-Codes, APK-Pfade + Größen aus `app/build/outputs/apk/`, aufgetretene Warnungen.

Aufgabe/Parameter: $@
