package com.fullaicontr;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Protokoll-neutrale Engine-Schnittstelle für AgentLoop und SubagentManager (DESIGN.md §6/§7).
 * Produktions-Implementierung: ApiClient.engineFor(...) (nutzt callSingleRaw und die gemeinsame
 * ACTIVE_CALL-Registrierung, damit der Stop-Button Agent-Anfragen mit abbricht).
 * In JVM-Tests durch Fake-Engines ersetzt.
 */
public interface Engine {

    /**
     * Fuehrt eine Anfrage aus. messages im offenen {role, content}-Format (role: system/user/
     * assistant – plus protokollspezifische Tool-Nachrichten), tools als OpenAI-Schemata
     * (ToolRegistry.schemasJson()). Fehler werden NICHT geworfen, sondern als
     * {"_error": "..."}-Body gemeldet.
     */
    JSONObject call(JSONArray messages, JSONArray tools) throws Exception;

    /** Protokoll-Kennung: "openai" | "anthropic" | "gemini" | "text" (Codefence-Fallback). */
    String protocol();
}
