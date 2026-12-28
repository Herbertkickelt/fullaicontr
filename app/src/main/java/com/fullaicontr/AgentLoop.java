package com.fullaicontr;

import com.fullaicontr.tools.ToolCall;
import com.fullaicontr.tools.ToolRegistry;
import com.fullaicontr.tools.ToolResult;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.List;

/**
 * Die Agent-Schleife (DESIGN.md §7): Modell aufrufen -> Tool-Calls parsen -> ausführen ->
 * Ergebnisse zurück in den Kontext -> wiederholen, bis das Modell einen Finaltext liefert
 * oder maxIter erreicht ist. Synchron – der Aufrufer startet einen eigenen Thread.
 */
public class AgentLoop {

    public interface Listener {
        /** Direkt bevor ein Tool ausgeführt wird (UI-Karte "läuft"). */
        void onToolCall(ToolCall c);
        /** Nach der Ausführung (UI-Karte updaten, Status ✅/❌ + Diff). */
        void onToolResult(ToolCall c, ToolResult r);
        /** Finaler Text der Runde (auch bei Abbruch/maxIter-Hinweis). */
        void onDone(String finalText, int toolCalls, int iterations);
        /** Protokoll-/Netzwerkfehler – Loop beendet. */
        void onError(String msg);
    }

    /** Statisch für den Stop-Button: true = graceful Abbruch beim nächsten Loop-Kopf. */
    public static volatile boolean CANCELLED = false;

    public static final String BASIS_SYSTEMPROMPT =
            "Du bist ein Coding-Agent und arbeitest direkt im Workspace der App (Datei-Tools).\n"
            + "Regeln:\n"
            + "- Nur relative Pfade verwenden; der Workspace-Root ist die Basis (Pfade außerhalb werden blockiert).\n"
            + "- Erst lesen, dann schreiben: vor write_file/edit_file die Zieldatei mit read_file ansehen.\n"
            + "- edit_file: oldText muss EINDEUTIG sein – genug umliegenden Kontext mitliefern; kleine Edits statt Ganzdatei-Rewrites.\n"
            + "- Nach jedem Schreiben den Diff kurz erklären (was und warum).\n"
            + "- search_files für Recherche über mehrere Dateien, get_workspace_tree für den Überblick.\n"
            + "- task-Tool für Recherche/Review-Delegation nutzen (Rollen: planner/explorer/coder/reviewer) – das schont den Kontext.\n"
            + "- Wenn ein Tool-Aufruf zweimal identisch fehlschlägt: neu planen statt es erneut zu versuchen.\n"
            + "- Wenn Du KEINE Datei-Tools nutzen kannst (keine Tool-Calls möglich): gib Dateien im Text aus –\n"
            + "  jede Datei mit einer eigenen Zeile '=== DATEI: relativer/pfad/name.ext ===' direkt gefolgt vom\n"
            + "  vollständigen Inhalt in einem Codeblock (``` ). Die App legt die Dateien dann automatisch an.\n"
            + "- Am Ende eine kurze Zusammenfassung der getätigten Änderungen geben.";

    private final Engine engine;
    private final Workspace ws;
    private final AgentConfig cfg;
    private final Prefs prefs;
    private final ModelCatalog.ModelEntry entry;
    private final Listener listener;

    public AgentLoop(Engine engine, Workspace ws, AgentConfig cfg, Prefs prefs,
                     ModelCatalog.ModelEntry entry, Listener listener) {
        this.engine = engine;
        this.ws = ws;
        this.cfg = cfg;
        this.prefs = prefs;
        this.entry = entry;
        this.listener = listener;
    }

    /** Führt die Schleife synchron aus (Aufrufer startet den Thread). */
    public void run(List<ChatMessage> history, String userText) {
        CANCELLED = false;   // Stop-Flag beim Start zuruecksetzen
        // Kontext-Kompression: ist der Verlauf länger als das Fenster, wird der ältere Teil
        // still (ohne Listener-Aufrufe) zu einer Zusammenfassung verdichtet.
        List<ChatMessage> effHistory = history;
        if (prefs != null && prefs.isContextCompression() && history != null
                && history.size() > Math.max(4, prefs.getHistoryWindow())) {
            effHistory = ContextCompressor.compress(history, Math.max(4, prefs.getHistoryWindow()),
                    joined -> summarizeWithEngine(joined));
        }
        int toolCalls = 0;
        int iterations = 0;
        try {
            JSONArray messages = new JSONArray();
            String sys = BASIS_SYSTEMPROMPT;
            if (cfg != null && cfg.systemExtra != null && !cfg.systemExtra.trim().isEmpty()) sys += "\n\n" + cfg.systemExtra;
            sys += "\n\nWorkspace:\n" + (ws == null ? "" : ws.tree());
            messages.put(new JSONObject().put("role", "system").put("content", sys));
            if (effHistory != null) {
                for (ChatMessage m : effHistory) {
                    if (m == null || m.text == null || m.isError) continue;
                    if (m.type == ChatMessage.TYPE_USER) {
                        messages.put(new JSONObject().put("role", "user").put("content", m.text));
                    } else if (m.type == ChatMessage.TYPE_ASSISTANT) {
                        messages.put(new JSONObject().put("role", "assistant").put("content", m.text));
                    } else if (ContextCompressor.isSummary(m)) {
                        // Zusammenfassung als system-Rolle aufnehmen: die anthropic/gemini-
                        // Body-Builder bündeln das ins "system"-Feld bzw. system_instruction.
                        messages.put(new JSONObject().put("role", "system").put("content", m.text));
                    }
                    // sonstiges TYPE_SYSTEM steckt schon im Systemprompt, TYPE_TOOL gehört nicht in den Verlauf
                }
            }
            messages.put(new JSONObject().put("role", "user").put("content", userText == null ? "" : userText));

            int maxIter = cfg == null ? 12 : cfg.maxIter;
            while (iterations < maxIter) {
                if (CANCELLED) { doneCancelled(toolCalls, iterations); return; }
                iterations++;
                JSONObject resp = engine.call(messages, ToolRegistry.schemasJson());
                if (resp != null && resp.has("_error")) {
                    listener.onError(resp.optString("_error", "Unbekannter Fehler"));
                    return;
                }
                List<ToolCall> calls = ToolRegistry.parseToolCalls(engine.protocol(), resp);
                if (calls.isEmpty()) {
                    String finalText = SubagentManager.extractFinalText(engine.protocol(), resp);
                    if (finalText == null || finalText.trim().isEmpty()) listener.onError("Modell lieferte keinen Text");
                    else listener.onDone(finalText, toolCalls, iterations);
                    return;
                }
                List<ToolResult> results = new ArrayList<>();
                for (ToolCall c : calls) {
                    if (CANCELLED) { doneCancelled(toolCalls, iterations); return; }
                    listener.onToolCall(c);
                    ToolResult r = ToolRegistry.execute(c, ws, engine, entry, cfg, prefs);
                    listener.onToolResult(c, r);
                    results.add(r);
                    toolCalls++;
                }
                SubagentManager.appendToolResults(engine.protocol(), messages, calls, results);
            }
            // maxIter ohne Finaltext erreicht
            listener.onDone("(Maximale Iterationen erreicht – Aufgabe noch nicht abgeschlossen. 'Weiter' schreiben.)",
                    toolCalls, iterations);
        } catch (Exception e) {
            listener.onError(e.getMessage() != null ? e.getMessage() : e.toString());
        }
    }

    /**
     * Stille Kontext-Kompression: den älteren Verlauf vom Modell zusammenfassen lassen
     * (keine Listener-Aufrufe, kein CANCELLED-Handling). Liefert null bei Fehler, leerem
     * oder fehlendem Text – ContextCompressor nutzt dann seinen Fallback-Text.
     */
    private String summarizeWithEngine(String joined) {
        try {
            JSONArray messages = new JSONArray();
            messages.put(new JSONObject().put("role", "user").put("content",
                    "Fasse den bisherigen Gesprächsverlauf für einen Coding-Agenten zusammen: "
                    + "getroffene Entscheidungen, geänderte/erstellte Dateien (Pfade!), offene Punkte. "
                    + "Maximal 200 Wörter, Stichpunkte.\n\n" + joined));
            JSONObject resp = engine.call(messages, null);
            if (resp == null || resp.has("_error")) return null;
            String text = SubagentManager.extractFinalText(engine.protocol(), resp);
            if (text == null || text.trim().isEmpty()) return null;
            return text;
        } catch (Exception e) {
            return null;
        }
    }

    private void doneCancelled(int toolCalls, int iterations) {
        CANCELLED = false;
        listener.onDone("(Abgebrochen)", toolCalls, iterations);
    }
}
