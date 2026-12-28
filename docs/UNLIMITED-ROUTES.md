# Unendliche Routen (∞-Modus) – getestete Wege für kostenlose Dauer-Ausführung

Der ∞-Modus (⚙️ Einstellungen → „∞ Unbegrenzt") rotiert automatisch über Routen, bis die Aufgabe
fertig ist oder der Stop-Button gedrückt wird. Eine **∞-Route** ist eine Kombination aus
keyless/Free-Provider + Limit-Umgehung (IP-Wechsel, Modell-Pool-Rotation oder Cooldown).

## Route 1: Pollinations keyless + Cooldown (LIVE GETESTET ✅)
- **Test (2026-12-28, live)**: `POST https://text.pollinations.ai/openai` mit `{"model":"openai-fast","messages":[…]}` **ohne Key** → `200` + gültige Antwort (`"content":"ROUTE1-OK"`).
- **Limit live bestätigt**: unmittelbarer Zweit-Request → `"Free limit reached: 1 reply every 45 seconds per network. Please wait 41 seconds …"`.
- **App-Verhalten**: Limit-Text wird als Quota-Signal erkannt → **Cooldown-Pause (aus dem Text gelesene Wartezeit, cap 120 s) → gleiche Route erneut** („∞ ohne Wechsel"); zusätzlich IP-Wechsel (direct ↔ Tor) als Beschleunigung möglich.
- Ergebnis: 1 Antwort/45 s pro IP dauerhaft, automatisch.

## Route 2: Anonymes HF-Space (ZeroGPU) + IP-Wechsel (LIVE GETESTET ✅)
- **Test (live)**: `POST …/gradio_api/call/chat` mit `{"data":[…]}` → `event_id` ✓; SSE-Antwort bei erschöpftem Kontingent: `"error": "'You have exceeded your ZeroGPU runs limit. Authenticate with a Hugging Face token for more quota …'"`.
- **App-Verhalten**: Quota-Signal erkannt → **automatischer IP-Wechsel (direct ↔ Tor/Orbot ↔ eigene Proxys) → 1 Retry**; anschließend geht es in der Multi-Route-Kette beim nächsten keyless-Provider weiter.
- Gratis-HF-Token (optional hinterlegbar) = deutlich mehr ZeroGPU-Kontingent pro IP.

## Route 3: OpenRouter :free-Pool + Modell-Rotation (Mechanik getestet ✅, Unit-Tests)
- Gratis-Account (kostenlos, keine Karte) → ein Key; das Rate-Limit gilt **pro :free-Modell** (~50 Anfragen/Tag je Modell), nicht pro Account.
- **App-Verhalten (∞-Modus)**: `AgentRoutes.candidatesAll()` rotiert über **alle** :free-Modelle des Katalogs (DeepSeek-R1, Llama, Qwen, GLM, Mistral …) – Pool-Größe × 50/Tag = praktisch unendlich; danach Runde mit Cooldown/IP-Wechsel.
- Unit-Test: `AgentRoutesTest.candidatesAllRotatesEveryModelOfFreeProvider`.

## Route 4: Gratis-Key-Provider-Pool + Modell-Rotation (Mechanik getestet ✅)
- Kostenlose Keys (Account ohne Kosten): **Groq** (sehr schnell, Tageslimit), **Cerebras**, **Mistral**, **GitHub Models** (GitHub-PAT), **NVIDIA NIM**, **SambaNova**, **Cohere**, **Google AI Studio/Gemini** (Free-Tier).
- **App-Verhalten**: Keys einmal in ⚙️ hinterlegen (und mit 💾-Sicherung persistent machen) → Multi-Route rotiert bei Limit über Provider **und** deren Modelle (`candidatesAll`).

## Kettenschaltung (wie die App die Routen kombiniert)
```
Nutzer-Wahl → keyless (HF-Space, Pollinations) → Free-Tier mit Key (alle Modelle)
     ↑                                                      │
     └──── IP-Wechsel (direct↔Tor↔Proxy) + 15 s Pause ←─────┘   (∞-Runden bis Erfolg/Stop)
```
- Quota-Signal-Erkennung: ZeroGPU-Meldung, deutsche Kontingent-Meldung, HTTP 429, `rate limit`, `limit reached`, `free limit`, `please wait` (alle live verifizierten Texte sind in Unit-Tests abgesichert).
- Stop-Button beendet die ∞-Kette jederzeit; Ansicht „💬 Antworten" hält den Vordergrund clean.
