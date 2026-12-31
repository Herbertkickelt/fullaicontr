package com.fullaicontr;

/**
 * Beschreibt einen Provider: Endpunkt, Standard-Modell, Protokoll-Typ und wie man an einen Key kommt.
 *
 * Protokoll-Typen (type):
 *   openai    = OpenAI-kompatibel (/chat/completions)
 *   gemini    = Google Gemini nativ (:generateContent)
 *   anthropic = Anthropic Messages API
 *   local     = llama.cpp-Server (/completion)
 *   uai       = uncensored.ai (Supabase Edge-Funktion, SSE-Stream, Login per Email+Passwort)
 */
public class ProviderInfo {
    public String name, baseUrl, model, type;
    public boolean needsKey;   // false = kein Key noetig (LocalLLM, anonyme Gradio-Spaces)
    public String keyHint;     // Platzhalter-Text fuer das Key-Feld (z.B. "email:passwort")
    public String keyUrl;      // wo holt man den Key? (leer = kein Key noetig)
    public String freeInfo;    // "Gratis: ..." bzw. Preis-Hinweis

    public ProviderInfo(String name, String baseUrl, String model, String type) {
        this(name, baseUrl, model, type, !"local".equals(type), "", "", "");
    }

    public ProviderInfo(String name, String baseUrl, String model, String type, boolean needsKey,
                        String keyHint, String keyUrl, String freeInfo) {
        this.name = name; this.baseUrl = baseUrl; this.model = model; this.type = type;
        this.needsKey = needsKey; this.keyHint = keyHint; this.keyUrl = keyUrl; this.freeInfo = freeInfo;
    }
}
