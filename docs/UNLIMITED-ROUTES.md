# Kostenlose und keyless Routen

Der Multi-Route-/∞-Modus wechselt bei Fehlern zwischen verfügbaren Modellen. Er garantiert
weder unbegrenzte Nutzung noch kostenlose Antworten: Anbieter-Quoten, Preise und Login-Regeln
können sich jederzeit ändern.

## Ohne Anmeldung und API-Key

- **HF Space: Gemma 4 31B Uncensored** war zuletzt am 2026-12-28 anonym erreichbar und ohne
  HF-Token nutzbar. Die erneute Prüfung am 2026-12-31 scheiterte an DNS-Auflösung; der aktuelle
  Betriebszustand und das anonyme Kontingent sind deshalb nicht bestätigt. Die App kennzeichnet
  den Eintrag mit dem letzten Prüfdatum.
- **LocalLLM / llama.cpp** benötigt weder Konto noch API-Key. Ein lokaler llama.cpp-Server und
  ein selbst heruntergeladenes Modell müssen eingerichtet sein; Hardware und Modell bestimmen
  die Geschwindigkeit.

Es wurde kein weiterer gehosteter, ungefilterter Keyless-Anbieter aufgenommen: Dafür war keine
aktuelle, unabhängige Verfügbarkeitsprüfung möglich.

## Pollinations: nicht mehr keyless

Die aktuelle offizielle [Pollinations-API-Dokumentation](https://gen.pollinations.ai/docs)
verlangt für Modellaufrufe einen geheimen `sk_`-API-Key. Nur die Modellverzeichnisse sind ohne
Authentifizierung lesbar. Pollinations gehört deshalb nicht mehr in die anonymen oder kostenlosen
Routen. Die App verwendet den dokumentierten OpenAI-kompatiblen Endpunkt und fordert einen Key
an; Preis und Guthaben hängen vom Anbieter-Konto und Modell ab.

## Anbieter mit Gratis-Kontingent

OpenRouter, Groq, Google AI Studio und andere Provider können Gratis-Kontingente anbieten, brauchen
aber einen eigenen Account oder API-Key. Sie erscheinen in den Routen nur, wenn der Katalog das
Modell als kostenlos kennzeichnet und ein passender Key hinterlegt ist. Kontingente und Modell-IDs
werden mit `python3 scripts/verify_catalog.py` gegen die erreichbaren Live-APIs überprüft; ein
Netzwerkfehler ist kein Verfügbarkeitsnachweis.

## Routenfolge

Bei „Immer mit getestetem Gratis-Anbieter starten“ kommen verfügbare keyless ungefilterte Modelle
zuerst, danach andere keyless Routen und anschließend kostenlose Provider mit hinterlegtem Key.
Bei normalem Routing bleibt die Nutzerwahl vorn. Der ∞-Modus respektiert dieselben Key- und
Kostenangaben und kann bei Anbieterlimits warten oder zum nächsten Kandidaten wechseln.
