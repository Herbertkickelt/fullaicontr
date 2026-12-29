package com.fullaicontr;

import com.fullaicontr.tools.FileTools;
import com.fullaicontr.tools.ToolCall;
import com.fullaicontr.tools.ToolRegistry;
import com.fullaicontr.tools.ToolResult;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.List;

/**
 * Subagent-System (DESIGN.md §6): das task-Tool startet einen eigenen Loop mit Rollen-Prompt
 * (planner/explorer/coder/reviewer) und frischem Kontext; das Ergebnis fliesst als Text an den
 * Eltern-Loop zurueck. Verschachtelung > 2 Ebenen wird ueber ein ThreadLocal blockiert.
 */
public class SubagentManager {

    /** Aktuelle Verschachtelungstiefe des task-Tools (0 = Haupt-Loop). */
    public static final ThreadLocal<Integer> DEPTH = ThreadLocal.withInitial(() -> 0);

    public static final int MAX_DEPTH = 2;
    public static final int MAX_ITER = 8;
    public static final int MAX_RESULT_CHARS = 4000;

    // =====================================================================================
    // Rollen-Systemprompts (deutsch, kompakt)
    // =====================================================================================
    public static String rolePrompt(String role) {
        if (role == null) return rolePrompt("");
        switch (role) {
            case "planner":
                return "Du bist ein Planungs-Subagent. Analysiere die Aufgabe und zerlege sie in nummerierte Teilschritte. "
                        + "Du schreibst KEINE Dateien und rufst keine Schreib-Tools auf; zur Recherche darfst du "
                        + "list_files/read_file/search_files nutzen. Antworte mit einer klaren, nummerierten Schrittliste.";
            case "explorer":
                return "Du bist ein Recherche-Subagent. Durchsuche den Workspace mit list_files, read_file und search_files. "
                        + "Liefere am Ende Fakten, Zeilenbelege und konkrete Dateipfade – du aenderst KEINE Dateien.";
            case "coder":
                return "Du bist ein Implementierungs-Subagent. Nimm nur kleine, fokussierte Aenderungen mit write_file/edit_file "
                        + "vor – erst lesen, dann aendern. Erklaere am Ende kurz deine Diffs (was und warum).";
            case "reviewer":
                return "Du bist ein Review-Subagent. Pruefe die genannten Dateien auf Fehler, Bugs und Stilprobleme und liste "
                        + "deine Befunde mit Datei und Zeile auf. Du aenderst KEINE Dateien.";
            default:
                return "Du bist ein hilfreicher Coding-Subagent und arbeitest im Workspace der App.";
        }
    }

    /**
     * Rollen-Prompt mit Custom-Override (Feature: editierbare Rollen-Prompts): custom nicht-leer
     * → Custom-Prompt, sonst eingebauter rolePrompt(role). Rein funktional (Prefs selbst ist
     * Android-gebunden und im JVM-Test nicht instanziierbar) – daher als String-Parameter testbar.
     */
    public static String resolveRolePrompt(String role, String custom) {
        if (custom != null && !custom.trim().isEmpty()) return custom;
        return rolePrompt(role);
    }

    /** Custom-Prompt für eine Rolle aus Prefs ("" wenn nicht gesetzt oder prefs == null, z. B. in Tests). */
    static String customRolePrompt(String role, Prefs prefs) {
        if (prefs == null) return "";
        if ("planner".equals(role)) return prefs.getRolePromptPlanner();
        if ("explorer".equals(role)) return prefs.getRolePromptExplorer();
        if ("coder".equals(role)) return prefs.getRolePromptCoder();
        if ("reviewer".equals(role)) return prefs.getRolePromptReviewer();
        return "";
    }

    // =====================================================================================
    // task-Tool-Einstieg
    // =====================================================================================
    public static ToolResult runTask(String role, String prompt, Engine engine, ModelCatalog.ModelEntry entry,
                                     AgentConfig cfg, Prefs prefs, Workspace ws) {
        int d = DEPTH.get() == null ? 0 : DEPTH.get();
        if (d >= MAX_DEPTH) return ToolResult.fail("Subagent-Verschachtelung zu tief (max " + MAX_DEPTH + ")");
        if (engine == null) return ToolResult.fail("Keine Engine für Subagent verfügbar");
        if (role == null || role.trim().isEmpty()) return ToolResult.fail("Parameter 'role' fehlt");
        if (prompt == null || prompt.trim().isEmpty()) return ToolResult.fail("Parameter 'prompt' fehlt");
        // Per-Rolle-Modellwahl: ist für diese Rolle eine eigene Engine konfiguriert
        // (AgentConfig.withRoleEngine, befüllt aus Prefs "role_model_<rolle>"), wird sie
        // statt der Loop-Engine verwendet – inkl. Protokoll und verschachtelten Tool-Calls.
        Engine runEngine = engine;
        if (cfg != null && cfg.roleEngines != null && cfg.roleEngines.containsKey(role)
                && cfg.roleEngines.get(role) != null) {
            runEngine = cfg.roleEngines.get(role);
        }
        // 🔇 Subagent-Zwischentexte nicht live streamen (nur der Haupt-Agent streamt)
        java.util.function.Consumer<String> prevChunk = ApiClient.TEXT_CHUNK;
        ApiClient.TEXT_CHUNK = null;
        DEPTH.set(d + 1);
        try {
            JSONArray messages = new JSONArray();
            // Rollen-Prompt: Prefs-Override (role_prompt_<rolle>) gewinnt, sonst eingebauter Prompt
            messages.put(new JSONObject().put("role", "system")
                    .put("content", resolveRolePrompt(role, customRolePrompt(role, prefs))
                            + "\n\nWorkspace:\n" + (ws == null ? "" : ws.tree())));
            messages.put(new JSONObject().put("role", "user").put("content", prompt));
            String protocol = runEngine.protocol();
            for (int iter = 0; iter < MAX_ITER; iter++) {
                if (AgentLoop.CANCELLED) return ToolResult.fail("(Abgebrochen)");   // FIX: Stop auch im Subagent-Loop
                JSONObject resp = runEngine.call(messages, ToolRegistry.schemasJson());
                if (resp != null && resp.has("_error")) {
                    return ToolResult.fail("Subagent-Fehler: " + resp.optString("_error", "unbekannt"));
                }
                List<ToolCall> calls = ToolRegistry.parseToolCalls(protocol, resp);
                if (calls.isEmpty()) {
                    String text = extractFinalText(protocol, resp);
                    if (text == null || text.trim().isEmpty()) text = "(Subagent lieferte keinen Text)";
                    return ToolResult.ok(cap(text, MAX_RESULT_CHARS));
                }
                List<ToolResult> results = new ArrayList<>();
                for (ToolCall c : calls) {
                    results.add(ToolRegistry.execute(c, ws, runEngine, entry, cfg, prefs));
                }
                appendToolResults(protocol, messages, calls, results);
            }
            return ToolResult.ok("(Subagent hat nach " + MAX_ITER + " Iterationen keinen Abschluss geliefert)");
        } catch (Exception e) {
            return ToolResult.fail("Subagent-Fehler: " + (e.getMessage() == null ? e.toString() : e.getMessage()));
        } finally {
            ApiClient.TEXT_CHUNK = prevChunk;   // 🔇 Streaming-Flag wiederherstellen
            DEPTH.set(d);
            if (d == 0) DEPTH.remove();   // Hygiene: Top-Level-Task hinterlässt keinen ThreadLocal-Eintrag;
                                          // bei d>0 nur zuruecksetzen (remove() wuerde die Eltern-Tiefe loeschen,
                                          // Geschwister-Tasks liefen dann mit Tiefe 0 statt d)
        }
    }

    // =====================================================================================
    // Reviewer-Gate (Feature: Team-Workflow): EIN reviewer-Run + FREIGABE/ABLEHNUNG-Auswertung
    // =====================================================================================

    /**
     * Fuehrt EINEN reviewer-Subagent-Run zur letzten Aenderung/Aufgabe aus und bewertet den
     * Finaltext: enthaelt er "FREIGABE" (aber nicht "ABLEHNUNG") → ok(text), sonst
     * fail("Review abgelehnt: …") – fail-closed, d. h. Engine-Fehler/Abbruch blockieren ebenso.
     * Was bei fail passiert (z. B. Loop mit dem Feedback weiterlaufen lassen), entscheidet der
     * Aufrufer. runTask wendet hierbei automatisch den Custom-Reviewer-Prompt aus Prefs an.
     *
     * @param taskSummary Zusammenfassung der zu prüfenden Änderung/Aufgabe (auf 2000 Zeichen gekürzt)
     */
    public static ToolResult runReview(String taskSummary, Engine engine, ModelCatalog.ModelEntry entry,
                                       AgentConfig cfg, Prefs prefs, Workspace ws) {
        String summary = taskSummary == null ? "" : cap(taskSummary.trim(), 2000);
        String prompt = "Prüfe die letzte Änderung/Aufgabe: " + summary
                + "\n\nPrüfe die betroffenen Dateien im Workspace (read_file/list_files) und liste deine "
                + "Befunde auf – je Befund 'OK' oder 'PROBLEM: <Beschreibung>'. "
                + "Antworte final mit 'FREIGABE' oder 'ABLEHNUNG: <Grund>'.";
        ToolResult review = runTask("reviewer", prompt, engine, entry, cfg, prefs, ws);
        String text = review == null || review.output == null ? "" : review.output;
        if (text.contains("FREIGABE") && !text.contains("ABLEHNUNG")) {
            return ToolResult.ok(cap(text, MAX_RESULT_CHARS));
        }
        return ToolResult.fail("Review abgelehnt: " + cap(text, 2000));
    }

    // =====================================================================================
    // Protokoll-spezifisches Anhaengen der Tool-Ergebnisse (auch vom AgentLoop genutzt)
    // =====================================================================================
    public static JSONArray appendToolResults(String protocol, JSONArray messages, List<ToolCall> calls, List<ToolResult> results) {
        try {
            if ("anthropic".equals(protocol)) {
                JSONArray content = new JSONArray();
                for (ToolCall c : calls) {
                    content.put(new JSONObject().put("type", "tool_use").put("id", str(c.id)).put("name", str(c.name))
                            .put("input", parseArgs(c.argsJson)));
                }
                messages.put(new JSONObject().put("role", "assistant").put("content", content));
                JSONArray tr = new JSONArray();
                for (int i = 0; i < calls.size(); i++) {
                    tr.put(new JSONObject().put("type", "tool_result").put("tool_use_id", str(calls.get(i).id))
                            .put("content", resultContent(results, i)));
                }
                messages.put(new JSONObject().put("role", "user").put("content", tr));
            } else if ("gemini".equals(protocol)) {
                JSONArray callParts = new JSONArray();
                for (ToolCall c : calls) {
                    callParts.put(new JSONObject().put("functionCall", new JSONObject()
                            .put("name", str(c.name)).put("args", parseArgs(c.argsJson))));
                }
                messages.put(new JSONObject().put("role", "model").put("parts", callParts));
                JSONArray respParts = new JSONArray();
                for (int i = 0; i < calls.size(); i++) {
                    respParts.put(new JSONObject().put("functionResponse", new JSONObject()
                            .put("name", str(calls.get(i).name))
                            .put("response", new JSONObject().put("result", resultContent(results, i)))));
                }
                messages.put(new JSONObject().put("role", "user").put("parts", respParts));
            } else if ("text".equals(protocol)) {
                JSONArray arr = new JSONArray();
                for (ToolCall c : calls) {
                    JSONObject o = new JSONObject().put("name", str(c.name)).put("arguments", parseArgs(c.argsJson));
                    if (c.id != null) o.put("id", c.id);
                    arr.put(o);
                }
                messages.put(new JSONObject().put("role", "assistant").put("content", "```json\n" + arr + "\n```"));
                JSONArray resArr = new JSONArray();
                for (int i = 0; i < calls.size(); i++) {
                    resArr.put(new JSONObject().put("id", str(calls.get(i).id)).put("name", str(calls.get(i).name))
                            .put("ok", results != null && i < results.size() && results.get(i) != null && results.get(i).success)
                            .put("content", resultContent(results, i)));
                }
                messages.put(new JSONObject().put("role", "user").put("content", "TOOL RESULTS:\n" + resArr));
            } else {   // openai
                JSONArray toolCalls = new JSONArray();
                for (ToolCall c : calls) {
                    toolCalls.put(new JSONObject().put("id", str(c.id)).put("type", "function")
                            .put("function", new JSONObject().put("name", str(c.name))
                                    .put("arguments", c.argsJson == null ? "{}" : c.argsJson)));
                }
                messages.put(new JSONObject().put("role", "assistant").put("tool_calls", toolCalls));
                for (int i = 0; i < calls.size(); i++) {
                    messages.put(new JSONObject().put("role", "tool")
                            .put("tool_call_id", str(calls.get(i).id))
                            .put("content", resultContent(results, i)));
                }
            }
        } catch (Exception ignored) {
            // Protokoll-Fehler beim Anhaengen: besteffort – der Loop bricht bei der naechsten Antwort normal zusammen
        }
        return messages;
    }

    // =====================================================================================
    // Finalen Antworttext je Protokoll extrahieren (public, auch für AgentLoop)
    // =====================================================================================
    public static String extractFinalText(String protocol, JSONObject resp) {
        if (resp == null) return "";
        try {
            if ("anthropic".equals(protocol)) {
                StringBuilder sb = new StringBuilder();
                JSONArray content = resp.optJSONArray("content");
                if (content != null) {
                    for (int i = 0; i < content.length(); i++) {
                        JSONObject b = content.optJSONObject(i);
                        if (b != null && "text".equals(b.optString("type"))) sb.append(b.optString("text", ""));
                    }
                }
                return sb.toString();
            }
            if ("gemini".equals(protocol)) {
                StringBuilder sb = new StringBuilder();
                JSONArray candidates = resp.optJSONArray("candidates");
                if (candidates != null && candidates.length() > 0) {
                    JSONObject content = candidates.getJSONObject(0).optJSONObject("content");
                    JSONArray parts = content == null ? null : content.optJSONArray("parts");
                    if (parts != null) {
                        for (int i = 0; i < parts.length(); i++) {
                            JSONObject part = parts.optJSONObject(i);
                            if (part != null && part.has("text")) sb.append(part.optString("text", ""));
                        }
                    }
                }
                return sb.toString();
            }
            if ("openai".equals(protocol)) {
                JSONArray choices = resp.optJSONArray("choices");
                if (choices != null && choices.length() > 0) {
                    JSONObject msg = choices.getJSONObject(0).optJSONObject("message");
                    if (msg != null && msg.has("content")) return msg.optString("content", "");
                }
                return resp.optString("content", "");
            }
            // "text"-Protokoll: unser Wrapper legt den Fliesstext in content/text ab
            String t = resp.has("content") ? resp.optString("content", "") : resp.optString("text", "");
            return t == null ? "" : t;
        } catch (Exception e) {
            return "";
        }
    }

    // =====================================================================================
    // Helfer
    // =====================================================================================

    private static String str(String s) { return s == null ? "" : s; }

    private static String resultContent(List<ToolResult> results, int i) {
        if (results == null || i >= results.size() || results.get(i) == null) return "";
        String content = results.get(i).output == null ? "" : results.get(i).output;
        if (results.get(i).diff != null && !results.get(i).diff.isEmpty()) content += "\n\n" + results.get(i).diff;
        return cap(content, 8000);
    }

    private static JSONObject parseArgs(String argsJson) {
        try {
            if (argsJson != null && !argsJson.trim().isEmpty()) return new JSONObject(argsJson);
        } catch (Exception ignored) { }
        return new JSONObject();
    }

    static String cap(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max) + "… (gekürzt)";
    }
}
