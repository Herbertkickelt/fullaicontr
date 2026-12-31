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
            + "- Bei Grüßen, Smalltalk oder einfachen Fragen OHNE Aufgabe (z.B. \"hi\"): antworte direkt und kurz —\n"
            + "  OHNE Tools, OHNE Workspace-Zugriff, OHNE Subagenten. Tools nur bei echten Workspace-Aufgaben.\n"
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
                boolean allowTools = cfg != null && cfg.allowTools;
                JSONObject resp = engine.call(messages, allowTools ? ToolRegistry.schemasJson() : null);
                if (resp != null && resp.has("_error")) {
                    listener.onError(resp.optString("_error", "Unbekannter Fehler"));
                    return;
                }
                List<ToolCall> calls = ToolRegistry.parseToolCalls(engine.protocol(), resp);
                if (!allowTools && !calls.isEmpty()) {
                    listener.onError("Modell lieferte Tool-Aufrufe, obwohl Tools deaktiviert sind");
                    return;
                }
                if (calls.isEmpty()) {
                    String finalText = SubagentManager.extractFinalText(engine.protocol(), resp);
                    if (finalText == null || finalText.trim().isEmpty()) listener.onError("Modell lieferte keinen Text");
                    else listener.onDone(finalText, toolCalls, iterations);
                    return;
                }
                List<ToolResult> results = new ArrayList<>();
                int taskCount = 0;
                for (ToolCall c : calls) if (ToolRegistry.TOOL_TASK.equals(c.name)) taskCount++;
                if (taskCount >= 2 && calls.size() >= 2) {
                    // Feature: Parallele task-Calls (Claude-Code-Stil). UI-Karten für ALLE Calls
                    // in Original-Reihenfolge anlegen, dann die task-Calls parallel ausführen
                    // (max 3 Threads); Datei-Tools bleiben sequentiell.
                    for (ToolCall c : calls) listener.onToolCall(c);
                    results = executeTasksParallel(calls, taskCount);
                    for (int i = 0; i < calls.size(); i++) {
                        listener.onToolResult(calls.get(i), results.get(i));
                        toolCalls++;
                    }
                    // CANCELLED bewusst NICHT hier abbrechen: parallele Tasks melden selbst
                    // "(Abgebrochen)"-Ergebnisse, der Schleifenkopf der nächsten Iteration
                    // macht den Abschluss.
                } else {
                    for (ToolCall c : calls) {
                        if (CANCELLED) { doneCancelled(toolCalls, iterations); return; }
                        listener.onToolCall(c);
                        ToolResult r = ToolRegistry.execute(c, ws, engine, entry, cfg, prefs);
                        listener.onToolResult(c, r);
                        results.add(r);
                        toolCalls++;
                    }
                }
                SubagentManager.appendToolResults(engine.protocol(), messages, calls, results);
            }
            // maxIter ohne Finaltext erreicht
            listener.onDone("(Maximale Iterationen erreicht – Aufgabe noch nicht abgeschlossen. 'Weiter' schreiben.)",
                    toolCalls, iterations);
        } catch (Throwable t) {
            // Letzter Fallback: Errors (StackOverflowError/OutOfMemoryError) duerfen die App
            // nicht toeten (Thread-Grenzen) – melden statt crashen.
            listener.onError(fallbackMsg(t));
        }
    }

    /** Fehlermeldung fuer den aeusseren Catch: Errors nie als getMessage(null) durchreichen. */
    private static String fallbackMsg(Throwable t) {
        if (t instanceof Error) return "Interner Fehler (" + t.getClass().getSimpleName() + ")";
        return t.getMessage() != null ? t.getMessage() : t.toString();
    }

    /**
     * Parallele Ausführung einer Iteration mit ≥2 task-Calls (Feature: Claude-Code-Stil):
     * task-Calls laufen in einem lokalen Fixed-Pool (max 3 Threads) parallel, alle anderen
     * Tools sequentiell im Aufrufer-Thread (beim Einsammeln). Die Ergebnisliste kommt
     * GARANTIERT in der Original-Reihenfolge der Calls zurück – Pflicht für
     * appendToolResults (Protokoll-Correlation via Call-Id) und die UI-Zuordnung.
     *
     * DEPTH (SubagentManager-ThreadLocal) wird je Pool-Thread vom Eltern-Wert auf den
     * Startwert gesetzt und im finally restauriert (Defense-in-Depth: Pool-Threads werden
     * wiederverwendet; runTask räumt selbst auf, hier nur Absicherung).
     *
     * Approval-Gate: task-Calls laufen ggf. mit einem APPROVAL-Handler – würden bis zu 3
     * Threads GLEICHZEITIG approve() aufrufen, käme es zu gestapelten Dialogen. Deshalb
     * werden ALLE Freigaben VORAB sequentiell im Aufrufer-Thread eingeholz; während des
     * Batches ist ToolRegistry.APPROVAL null (Task-Threads und Subagent-intern fragen
     * nicht erneut), im finally wird der vorherige Stand restauriert. Gleichzeitige
     * Chat-Threads sind ausgeschlossen (isProcessing-Guard der UI).
     *
     * Per-Task-Fehlerbehandlung: ein geworfener Throwable in EINEM task-Call erzeugt nur
     * für diesen ein fail-Ergebnis – die übrigen Ergebnisse der Iteration bleiben erhalten.
     * CANCELLED prüft jedes runTask selbst (fail "(Abgebrochen)"); sequentielle Datei-Tools
     * werden nach Abbruch nicht mehr ausgeführt, sondern als fail-Ergebnis gemeldet.
     */
    private List<ToolResult> executeTasksParallel(List<ToolCall> calls, int taskCount) throws Exception {
        // Freigaben für alle gated task-Calls VORAB und sequentiell einholen (kein Race)
        ApprovalHandler prevApproval = ToolRegistry.APPROVAL;   // Top-Level-Interface, gleiches Package
        Boolean[] approved = new Boolean[calls.size()];
        for (int i = 0; i < calls.size(); i++) {
            ToolCall c = calls.get(i);
            if (ToolRegistry.TOOL_TASK.equals(c.name) && prevApproval != null) {
                approved[i] = prevApproval.approve(c.name, taskApprovalSummary(c));
            }
        }
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors
                .newFixedThreadPool(Math.max(1, Math.min(3, taskCount)));
        try {
            ToolRegistry.APPROVAL = null;   // Gate während des Batches aus (vorab entschieden)
            Integer parentDepthBoxed = SubagentManager.DEPTH.get();
            final int parentDepth = parentDepthBoxed == null ? 0 : parentDepthBoxed;
            // null = Marker für sequentielle Ausführung (Datei-Tools)
            List<java.util.concurrent.Future<ToolResult>> futures = new ArrayList<>(calls.size());
            for (int i = 0; i < calls.size(); i++) {
                final ToolCall c = calls.get(i);
                if (ToolRegistry.TOOL_TASK.equals(c.name)) {
                    final boolean allowed = approved[i] == null || approved[i];
                    futures.add(pool.submit(() -> {
                        if (!allowed) return ToolResult.fail("Vom Nutzer abgelehnt: " + c.name);
                        SubagentManager.DEPTH.set(parentDepth);
                        try {
                            return ToolRegistry.execute(c, ws, engine, entry, cfg, prefs);
                        } finally {
                            SubagentManager.DEPTH.set(parentDepth);   // restaurieren (Thread-Wiederverwendung)
                        }
                    }));
                } else {
                    futures.add(null);
                }
            }
            List<ToolResult> results = new ArrayList<>(calls.size());
            for (int i = 0; i < calls.size(); i++) {
                java.util.concurrent.Future<ToolResult> f = futures.get(i);
                if (f == null) {
                    results.add(CANCELLED
                            ? ToolResult.fail("(Abgebrochen)")
                            : ToolRegistry.execute(calls.get(i), ws, engine, entry, cfg, prefs));
                } else {
                    // Per-Call-Fehlerbehandlung: EIN task-Fehler verwirft nicht die ganze Iteration
                    try {
                        results.add(f.get());
                    } catch (java.util.concurrent.ExecutionException e) {
                        Throwable cause = e.getCause();
                        results.add(ToolResult.fail("Task-Fehler: " + (cause == null ? "unbekannt"
                                : (cause.getMessage() != null ? cause.getMessage() : cause.toString()))));
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        results.add(ToolResult.fail("(Abgebrochen)"));
                    }
                }
            }
            return results;
        } finally {
            ToolRegistry.APPROVAL = prevApproval;   // Gate-Zustand restaurieren
            pool.shutdownNow();   // lokaler Pool: hängt nichts in der Session
        }
    }

    /** Menschenlesbare Kurzfassung eines task-Calls für das Approval-Dialog-Fenster. */
    private static String taskApprovalSummary(ToolCall c) {
        try {
            JSONObject args = c.argsJson != null && !c.argsJson.trim().isEmpty()
                    ? new JSONObject(c.argsJson) : new JSONObject();
            String s = "role=" + args.optString("role", "?") + ": " + args.optString("prompt", "");
            return s.length() > 80 ? s.substring(0, 80) + "…" : s;
        } catch (Exception e) {
            return c.argsJson == null ? "" : c.argsJson;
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
