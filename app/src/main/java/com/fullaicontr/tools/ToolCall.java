package com.fullaicontr.tools;

/**
 * Geparster Modell-Tool-Call (DESIGN.md §4) – Protokoll-neutral. argsJson ist immer ein
 * String mit einem JSON-Objekt (bei Anthropic/Gemini aus dem input-Objekt serialisiert,
 * bei OpenAI direkt der arguments-String, beim Text-Fallback synthetisch).
 */
public class ToolCall {
    public final String id;
    public final String name;
    public final String argsJson;

    public ToolCall(String id, String name, String argsJson) {
        this.id = id;
        this.name = name;
        this.argsJson = argsJson;
    }
}
