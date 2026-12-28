---
description: FullAiContr Unit-Tests laufen lassen (testDebugUnitTest) und Ergebnis zusammenfassen
---
Führe die FullAiContr-Unit-Tests aus:

1. `sh gradlew testDebugUnitTest --console=plain` im Repo-Root (ggf. vorher `sh gradlew --stop` bei Daemon-Problemen).
2. Bei Fehlern: `app/build/test-results/testDebugUnitTest/*.xml` und den Reporter-Output auswerten; fehlgeschlagene Tests mit Testklasse und Ursache auflisten (NICHT selbst fixen, außer $@ enthält "fix").
3. Bei "fix": failing-test-first über den Sub-Agenten `fullaicontr-tester` (agentScope "both") oder direkt: failing Test reproduzieren → minimalen Fix in der Implementierung → Suite erneut ausführen.
4. Melde: passed/failed/skipped, Laufzeit, und bei Fixes die geänderten Dateien.

Aufgabe/Parameter: $@
