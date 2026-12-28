---
description: Modell-Katalog gegen Live-APIs verifizieren und Abweichungen melden oder fixen
---
Verifiziere den FullAiContr-Modell-Katalog:

1. `python3 scripts/verify_catalog.py` ausführen (Netzwerk nötig).
2. Exit 0 → kurz bestätigen. Exit 1 → jede Abweichung auflisten: fehlendes OpenRouter-Modell, falsches free-Label, fehlende apiBase-URL, nicht registrierter Provider, 0 Einträge.
3. Bei "fix" in $@ oder wenn der Nutzer Korrektur will: über den Sub-Agenten `catalog-verifier` (agentScope "both") oder direkt ModelCatalog.java/ApiClient.java minimal korrigieren, Skript bis exit 0 wiederholen, danach `sh gradlew testDebugUnitTest --console=plain` (ModelCatalogTest muss grün bleiben).
4. Melde: Exit-Codes vorher/nachher, Korrekturen je Modell/Provider, Testergebnis.

Aufgabe/Parameter: $@
