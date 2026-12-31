package com.fullaicontr.tools;

import com.fullaicontr.AgentConfig;
import com.fullaicontr.ApprovalHandler;
import com.fullaicontr.Engine;
import com.fullaicontr.ModelCatalog;
import com.fullaicontr.Prefs;
import com.fullaicontr.SecretRedactor;
import com.fullaicontr.SubagentManager;
import com.fullaicontr.Workspace;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Tool-Registry (DESIGN.md §5): Schemata im OpenAI-Format, protokollspezifisches Parsen der
 * Modell-Antworten und Ausfuehrung (Dispatch auf FileTools + task + get_workspace_tree).
 * Alles robust: fehlende Felder werden uebersprungen, keine Exception nach au�en.
 */
public class ToolRegistry {

    public static final String TOOL_TASK = "task";
    public static final String TOOL_TREE = "get_workspace_tree";

    /**
     * Approval-Gate (Cline-Stil): Schreib-Tools (write_file/edit_file/delete_file), task und
     * checkpoint_restore müssen vor der Ausführung bestätigt werden, wenn ein Handler registriert ist.
     * null = Auto-Approve (Standard); die UI setzt den Handler je nach prefs.isAgentAutoApprove().
     */
    public static volatile ApprovalHandler APPROVAL;

    /** Tools, die den Workspace verändern bzw. gefährlich sind (task indirekt via Subagent) → Approval-Gate. */
    private static final Set<String> GATED_TOOLS =
            new HashSet<>(Arrays.asList("write_file", "edit_file", "delete_file", TOOL_TASK,
                    "run_command", "run_tests", "checkpoint_restore", "github_push"));

    /** True when a built-in or custom tool requires an approval decision. */
    public static boolean requiresApproval(String name) {
        return name != null && (GATED_TOOLS.contains(name) || customTool(name) != null);
    }

    /** Requests one approval using the same summary and gating rules as normal dispatch. */
    public static boolean requestApproval(ToolCall call, ApprovalHandler handler) {
        if (call == null || handler == null || !requiresApproval(call.name)) return true;
        JSONObject args = new JSONObject();
        if (call.argsJson != null && !call.argsJson.trim().isEmpty()) {
            try {
                args = new JSONObject(call.argsJson);
            } catch (Exception ignored) {
                // Execution will reject malformed arguments after any approval decision.
            }
        }
        return handler.approve(call.name, approvalSummary(call.name, args, call.argsJson));
    }

    /**
     * Custom-Tools aus {@code .fullaicontr/tools.json} (geladen via {@link CustomToolLoader},
     * gesetzt vom Runner vor dem Loop). Immutable Liste; Custom-Tools sind pauschal gated.
     */
    private static volatile List<CustomTool> customTools = new ArrayList<>();

    /** Setzt die Custom-Tools (immutable Kopie); null → keine. Thread-safe via volatile. */
    public static void setCustomTools(List<CustomTool> l) {
        customTools = l == null
                ? new ArrayList<CustomTool>()
                : Collections.unmodifiableList(new ArrayList<>(l));
    }

    /** Custom-Tool mit diesem Namen (oder null); Fehler-sicher bei null-Liste. */
    private static CustomTool customTool(String name) {
        List<CustomTool> list = customTools;
        if (list == null || name == null) return null;
        for (CustomTool t : list) {
            if (t != null && name.equals(t.name)) return t;
        }
        return null;
    }

    // =====================================================================================
    // Schemata (OpenAI-Format) – Datei-Tools, task, Workspace, Web, Shell, Tests und Checkpoints
    // =====================================================================================
    public static JSONArray schemasJson() {
        try {
            JSONArray tools = new JSONArray();
            tools.put(fn("list_files",
                    "Listet den Inhalt eines Workspace-Verzeichnisses auf (Verzeichnisse zuerst, dann Dateien, max 200 Einträge).",
                    props()
                            .put("path", new JSONObject().put("type", "string").put("description", "Relativer Pfad zum Verzeichnis, default '.'"))
                            .put("recursive", new JSONObject().put("type", "boolean").put("description", "Unterverzeichnisse mit einbeziehen, default false")),
                    null));
            tools.put(fn("read_file",
                    "Liest eine Textdatei mit Zeilennummern-Präfix 'N→'. Optional offset (Startzeile, 1-basiert) und limit (default 400 Zeilen).",
                    props()
                            .put("path", new JSONObject().put("type", "string").put("description", "Relativer Pfad zur Datei"))
                            .put("offset", new JSONObject().put("type", "integer").put("description", "Startzeile (1-basiert), optional"))
                            .put("limit", new JSONObject().put("type", "integer").put("description", "Anzahl Zeilen, default 400")),
                    null));
            tools.put(fn("write_file",
                    "Schreibt oder überschreibt eine Datei (UTF-8). Antwort enthält die Änderungsstatistik (+X −Y).",
                    props()
                            .put("path", new JSONObject().put("type", "string").put("description", "Relativer Zielpfad"))
                            .put("content", new JSONObject().put("type", "string").put("description", "Kompletter neuer Dateiinhalt")),
                    new String[]{"path", "content"}));
            tools.put(fn("edit_file",
                    "Ersetzt oldText durch newText in einer Datei (String-Ersetzen). oldText muss eindeutig sein, sonst Fehler.",
                    props()
                            .put("path", new JSONObject().put("type", "string").put("description", "Relativer Pfad zur Datei"))
                            .put("oldText", new JSONObject().put("type", "string").put("description", "Zu ersetzender Text (muss eindeutig sein, genug Kontext mitgeben)"))
                            .put("newText", new JSONObject().put("type", "string").put("description", "Ersatztext (auch leer erlaubt)"))
                            .put("replaceAll", new JSONObject().put("type", "boolean").put("description", "Alle Vorkommen ersetzen, default false")),
                    new String[]{"path", "oldText", "newText"}));
            tools.put(fn("delete_file",
                    "Löscht eine Datei (bei Verzeichnissen rekursiv).",
                    props().put("path", new JSONObject().put("type", "string").put("description", "Relativer Pfad")),
                    new String[]{"path"}));
            tools.put(fn("search_files",
                    "Case-insensitive Textsuche über Textdateien des Workspace; Treffer als 'relpath:zeile: ausschnitt', max 50.",
                    props()
                            .put("query", new JSONObject().put("type", "string").put("description", "Suchtext oder regulärer Ausdruck"))
                            .put("path", new JSONObject().put("type", "string").put("description", "Startverzeichnis, default '.'"))
                            .put("regex", new JSONObject().put("type", "boolean").put("description", "query als regulären Ausdruck interpretieren, default false")),
                    new String[]{"query"}));
            tools.put(fn("find_files",
                    "Findet Dateien mit einem Glob-Muster relativ zum Startpfad (z. B. '**/*.java'); Treffer sind workspace-relative, Symlinks werden übersprungen. Max. 200 Treffer, 20000 geprüfte Einträge und 20000 Ausgabezeichen.",
                    props()
                            .put("pattern", new JSONObject().put("type", "string").put("description", "Relatives Glob-Muster, z. B. '**/*.kt' oder 'src/*Test.java'"))
                            .put("path", new JSONObject().put("type", "string").put("description", "Startverzeichnis, default '.'"))
                            .put("maxResults", new JSONObject().put("type", "integer").put("description", "Maximale Trefferzahl, default 100, max 200")),
                    new String[]{"pattern"}));
            tools.put(fn(TOOL_TASK,
                    "Delegiert eine Teilaufgabe an einen Subagenten mit eigenem Kontext (max. 2 Verschachtelungen). Nutzen für Recherche und Review.",
                    props()
                            .put("role", new JSONObject().put("type", "string")
                                    .put("enum", new JSONArray().put("planner").put("explorer").put("coder").put("reviewer"))
                                    .put("description", "planner=Schrittliste, explorer=Recherche mit Dateipfaden, coder=kleine Implementierung, reviewer=Prüfbefunde"))
                            .put("prompt", new JSONObject().put("type", "string").put("description", "Selbstständige Aufgabenbeschreibung für den Subagenten")),
                    new String[]{"role", "prompt"}));
            tools.put(fn(TOOL_TREE,
                    "Gibt den Workspace als kompakten ASCII-Baum zurück (max. 200 Zeilen).",
                    props(), null));
            tools.put(fn("web_fetch",
                    "Ruft eine http(s)-URL ab und liefert den Text-Inhalt (HTML wird zu Text umgewandelt). Nur öffentliche Adressen (localhost/Intranet blockiert), Ports 80/443, max 20000 Zeichen.",
                    props()
                            .put("url", new JSONObject().put("type", "string").put("description", "Abzurufende http(s)-URL"))
                            .put("maxChars", new JSONObject().put("type", "integer").put("description", "Maximale Zeichen im Ergebnis, default 20000")),
                    new String[]{"url"}));
            tools.put(fn("run_command",
                    "Führt einen Shell-Befehl (toybox) im Workspace aus; destruktive Befehle sind blockiert. String wird an Whitespace zerlegt (keine Quotes-Logik), stdout/stderr kombiniert, Output max 10000 Zeichen. Benötigt Freigabe.",
                    props()
                            .put("command", new JSONObject().put("type", "string").put("description", "Befehl als String (Whitespace-Split) oder Array von Strings"))
                            .put("timeoutMs", new JSONObject().put("type", "integer").put("description", "Timeout in ms, default 20000, max 60000"))
                            .put("cwd", new JSONObject().put("type", "string").put("description", "Arbeitsverzeichnis relativ zum Workspace, default '.'")),
                    new String[]{"command"}));
            tools.put(fn("run_tests",
                    "Führt die Test-Suite des aktiven Projekts aus (Android-Gradle → testDebugUnitTest, sonst gradlew → test; package.json → npm test; pytest-Marker → python -m pytest -q) und fasst das Ergebnis zusammen (bestanden/fehlgeschlagen + failing Tests). Timeout default 240s, Ausgabe max 30000 Zeichen. Zur Selbstverifikation nach Änderungen – vor Loop-Ende aufrufen. Benötigt Freigabe.",
                    props()
                            .put("timeoutMs", new JSONObject().put("type", "integer").put("description", "Timeout in ms, default 240000, max 300000")),
                    null));
            tools.put(fn("checkpoint_save",
                    "Speichert einen Schnappschuss des gesamten aktiven Projekts (Rollback-Punkt). Args: id (kurzer Name, z.B. vor-refactor).",
                    props()
                            .put("id", new JSONObject().put("type", "string").put("description", "Name des Checkpoints (A-Z, 0-9, _ -, max 64)")),
                    new String[]{"id"}));
            tools.put(fn("checkpoint_restore",
                    "Stellt einen früheren Projekt-Schnappschuss wieder her – ALLE aktuellen Dateien werden ersetzt! Benötigt Freigabe. Args: id.",
                    props()
                            .put("id", new JSONObject().put("type", "string").put("description", "Name des wiederherzustellenden Checkpoints")),
                    new String[]{"id"}));
            tools.put(fn("github_push",
                    "Pusht das aktive Projekt als EINEN Commit ins verknüpfte GitHub-Repo (Git-Data-API, auf den gewählten Projekt-Branch – Standard = Repo-Standard-Branch): neue/geänderte Dateien werden committet, remote fehlende gelöscht. Voraussetzung: GitHub-Token + Projekt↔Repo-Verknüpfung (Einstellungen 🐙 GitHub) – fehlt etwas, sagt die Fehlermeldung wo. Benötigt Freigabe.",
                    props()
                            .put("message", new JSONObject().put("type", "string").put("description", "Commit-Message (default: Update von FullAiContr)")),
                    null));
            // Custom-Tools (aus .fullaicontr/tools.json) ans Ende anhängen
            for (CustomTool t : customTools) {
                if (t == null || !CustomTool.isValidName(t.name)) continue;
                JSONObject properties = new JSONObject();
                JSONArray required = new JSONArray();
                for (String p : t.params.keySet()) {
                    properties.put(p, new JSONObject().put("type", "string"));
                    required.put(p);
                }
                JSONObject parameters = new JSONObject().put("type", "object").put("properties", properties);
                if (required.length() > 0) parameters.put("required", required);
                tools.put(new JSONObject().put("type", "function")
                        .put("function", new JSONObject()
                                .put("name", t.name)
                                .put("description", t.description)
                                .put("parameters", parameters)));
            }
            return tools;
        } catch (Exception e) {
            return new JSONArray();
        }
    }

    private static JSONObject props() { return new JSONObject(); }

    private static JSONObject fn(String name, String desc, JSONObject properties, String[] required) throws JSONException {
        JSONObject parameters = new JSONObject().put("type", "object").put("properties", properties);
        if (required != null && required.length > 0) {
            JSONArray req = new JSONArray();
            for (String r : required) req.put(r);
            parameters.put("required", req);
        }
        return new JSONObject().put("type", "function")
                .put("function", new JSONObject().put("name", name).put("description", desc).put("parameters", parameters));
    }

    // =====================================================================================
    // Parsen der Modell-Antworten (protokollspezifisch)
    // =====================================================================================
    public static List<ToolCall> parseToolCalls(String protocol, JSONObject response) {
        List<ToolCall> out = new ArrayList<>();
        if (response == null) return out;
        try {
            if ("anthropic".equals(protocol)) parseAnthropic(response, out);
            else if ("gemini".equals(protocol)) parseGemini(response, out);
            else if ("text".equals(protocol)) parseText(response, out);
            else parseOpenAI(response, out);
        } catch (Exception ignored) {
            // best-effort: was bislang geparst wurde, bleibt erhalten
        }
        return out;
    }

    /** openai: choices[0].message.tool_calls[] mit id/function.name/function.arguments. */
    private static void parseOpenAI(JSONObject response, List<ToolCall> out) throws JSONException {
        JSONArray choices = response.optJSONArray("choices");
        if (choices == null || choices.length() == 0) return;
        JSONObject message = choices.optJSONObject(0) == null ? null : choices.getJSONObject(0).optJSONObject("message");
        if (message == null) return;
        JSONArray toolCalls = message.optJSONArray("tool_calls");
        if (toolCalls == null) return;
        for (int i = 0; i < toolCalls.length(); i++) {
            JSONObject tc = toolCalls.optJSONObject(i);
            if (tc == null) continue;
            JSONObject fn = tc.optJSONObject("function");
            String name = fn == null ? null : fn.optString("name", null);
            if (name == null || name.trim().isEmpty()) continue;
            out.add(new ToolCall(tc.optString("id", "t" + out.size()), name, fn.optString("arguments", "{}")));
        }
    }

    /** anthropic: content[]-Blöcke mit type=="tool_use" (id/name/input). */
    private static void parseAnthropic(JSONObject response, List<ToolCall> out) throws JSONException {
        JSONArray content = response.optJSONArray("content");
        if (content == null) return;
        for (int i = 0; i < content.length(); i++) {
            JSONObject block = content.optJSONObject(i);
            if (block == null || !"tool_use".equals(block.optString("type"))) continue;
            String name = block.optString("name", null);
            if (name == null || name.trim().isEmpty()) continue;
            out.add(new ToolCall(block.optString("id", "t" + out.size()), name,
                    block.optJSONObject("input") == null ? "{}" : block.getJSONObject("input").toString()));
        }
    }

    /** gemini: candidates[0].content.parts[] mit functionCall (name/args), id = "g"+Index. */
    private static void parseGemini(JSONObject response, List<ToolCall> out) throws JSONException {
        JSONArray candidates = response.optJSONArray("candidates");
        if (candidates == null || candidates.length() == 0) return;
        JSONObject content = candidates.optJSONObject(0) == null ? null : candidates.getJSONObject(0).optJSONObject("content");
        JSONArray parts = content == null ? null : content.optJSONArray("parts");
        if (parts == null) return;
        for (int i = 0; i < parts.length(); i++) {
            JSONObject part = parts.optJSONObject(i);
            if (part == null) continue;
            JSONObject call = part.optJSONObject("functionCall");
            String name = call == null ? null : call.optString("name", null);
            if (name == null || name.trim().isEmpty()) continue;
            JSONObject args = call.optJSONObject("args");
            out.add(new ToolCall("g" + out.size(), name, args == null ? "{}" : args.toString()));
        }
    }

    /** Text-Fallback: Codefence mit JSON-Array [{"name","arguments":{...}}] (arguments evtl. als String). */
    private static void parseText(JSONObject response, List<ToolCall> out) throws JSONException {
        String content = response.has("content") ? response.optString("content", "")
                : response.optString("text", "");
        if (content == null || content.trim().isEmpty()) return;
        String candidate = null;
        int fence = content.indexOf("```");
        if (fence >= 0) {
            String body = content.substring(fence + 3);
            if (body.startsWith("json")) body = body.substring(4);
            else if (body.startsWith("\njson\n")) body = body.substring(5);
            int end = body.indexOf("```");
            if (end >= 0) body = body.substring(0, end);
            candidate = body;
        } else {
            String trimmed = content.trim();
            if (trimmed.startsWith("[")) candidate = trimmed;
        }
        if (candidate == null) return;
        int start = candidate.indexOf('[');
        int end = candidate.lastIndexOf(']');
        if (start < 0 || end <= start) return;
        JSONArray arr = new JSONArray(candidate.substring(start, end + 1));
        for (int i = 0; i < arr.length(); i++) {
            JSONObject entry = arr.optJSONObject(i);
            if (entry == null) continue;
            String name = entry.optString("name", null);
            if (name == null || name.trim().isEmpty()) continue;
            String args = entry.optJSONObject("arguments") != null
                    ? entry.getJSONObject("arguments").toString()
                    : (entry.optString("arguments", "{}").isEmpty() ? "{}" : entry.optString("arguments", "{}"));
            out.add(new ToolCall("t" + out.size(), name, args));
        }
    }

    // =====================================================================================
    // Ausfuehrung
    // =====================================================================================
    public static ToolResult execute(ToolCall call, Workspace ws, Engine engine, ModelCatalog.ModelEntry entry,
                                     AgentConfig cfg, Prefs prefs) {
        if (call == null || call.name == null) return ToolResult.fail("Unbekanntes Tool");
        try {
            JSONObject args = new JSONObject();
            if (call.argsJson != null && !call.argsJson.trim().isEmpty()) {
                try {
                    args = new JSONObject(call.argsJson);
                } catch (Exception e) {
                    return ToolResult.fail("Ungültige Tool-Argumente (kein JSON-Objekt): " + call.name);
                }
            }
            // Approval-Gate: schreibende Tools, task UND alle Custom-Tools nur nach Nutzer-Freigabe
            if (APPROVAL != null && requiresApproval(call.name)
                    && !APPROVAL.approve(call.name, approvalSummary(call.name, args, call.argsJson))) {
                return ToolResult.fail("Vom Nutzer abgelehnt: " + call.name);
            }
            ToolResult result;
            switch (call.name) {
                case "list_files": result = FileTools.listFiles(ws, args); break;
                case "read_file": result = FileTools.readFile(ws, args); break;
                case "write_file": result = FileTools.writeFile(ws, args); break;
                case "edit_file": result = FileTools.editFile(ws, args); break;
                case "delete_file": result = FileTools.deleteFile(ws, args); break;
                case "search_files": result = FileTools.searchFiles(ws, args); break;
                case "find_files": result = FileTools.findFiles(ws, args); break;
                case TOOL_TASK: {
                    String role = args.optString("role", "");
                    String prompt = args.optString("prompt", "");
                    if (role.isEmpty() || prompt.isEmpty()) { result = ToolResult.fail("task braucht 'role' und 'prompt'"); break; }
                    result = SubagentManager.runTask(role, prompt, engine, entry, cfg, prefs, ws);
                    break;
                }
                case TOOL_TREE: result = ToolResult.ok(ws.tree()); break;
                case "web_fetch": result = WebTools.fetch(ws, args, "FullAiContr/1.0"); break;
                case "run_command": result = RunTools.run(ws, args); break;
                case "run_tests": result = RunTools.runTests(ws, args); break;
                case "checkpoint_save": result = checkpointTool(ws, args, false); break;
                case "checkpoint_restore": result = checkpointTool(ws, args, true); break;
                case "github_push":
                    result = GitHubTools.push(ws, prefs, args.optString("message", ""));
                    break;
                default: {
                    // Custom-Tool-Dispatch: Command substituieren und über run_command ausführen
                    // (gleiche Blocklist/Timeout wie run_command; pauschal gated, siehe oben).
                    CustomTool t = customTool(call.name);
                    result = t == null ? ToolResult.fail("Unbekanntes Tool: " + call.name)
                            : runCustomTool(ws, t, args);
                }
            }
            // 🔒 Secret-Redaction (K13 #6): Provider-Keys/GitHub-Token NIE in Tool-Output/Diff –
            // schützt Modell-Kontext, Timeline-Karten und gespeicherten Verlauf gleichermaßen.
            return SecretRedactor.apply(result, prefs);
        } catch (Exception e) {
            return ToolResult.fail(e.getMessage() != null ? e.getMessage() : e.toString());
        }
    }

    // =====================================================================================
    // Approval-Gate: Zusammenfassung für den Bestätigungsdialog
    // =====================================================================================

    /** Menschenlesbare Kurzfassung des Calls (Pfad bzw. oldText→newText bzw. role+prompt). */
    private static String approvalSummary(String name, JSONObject args, String argsJson) {
        try {
            // Custom-Tools: substituierter Befehl anzeigen (Fehler → JSON-Fallback unten)
            CustomTool t = customTool(name);
            if (t != null) return "cmd=" + trunc(CustomToolLoader.substitute(t, args), 80);
            switch (name) {
                case "write_file":
                case "delete_file":
                    return "path=" + args.optString("path", "?");
                case "edit_file":
                    return "path=" + args.optString("path", "?")
                            + " " + trunc(args.optString("oldText", ""), 40)
                            + "→" + trunc(args.optString("newText", ""), 40);
                case TOOL_TASK:
                    return "role=" + args.optString("role", "?") + ": " + trunc(args.optString("prompt", ""), 60);
                case "checkpoint_restore":
                    return "id=" + args.optString("id", "?");
                case "run_command": {
                    Object cmd = args.opt("command");
                    String cmdText = cmd instanceof JSONArray ? ((JSONArray) cmd).join(" ") : String.valueOf(cmd);
                    return "cmd=" + trunc(cmdText, 80);
                }
                case "github_push":
                    return "message=" + trunc(args.optString("message", "Update von FullAiContr"), 80);
                default:
                    return trunc(argsJson == null ? "" : argsJson, 120);
            }
        } catch (Exception e) {
            return trunc(argsJson == null ? "" : argsJson, 120);
        }
    }

    private static String trunc(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max) + "…";
    }

    /** Custom-Tool ausführen: Platzhalter substituieren (fehlende Params → clean fail) und
     *  den fertigen Befehl über RunTools laufen lassen (Blocklist/Timeout/Output-Cap gelten). */
    private static ToolResult runCustomTool(Workspace ws, CustomTool t, JSONObject args) {
        try {
            String command = CustomToolLoader.substitute(t, args);
            return RunTools.run(ws, new JSONObject().put("command", command));
        } catch (IllegalArgumentException e) {
            return ToolResult.fail("Custom-Tool \"" + t.name + "\": " + e.getMessage());
        } catch (Exception e) {
            return ToolResult.fail("Custom-Tool \"" + t.name + "\" fehlgeschlagen: "
                    + (e.getMessage() != null ? e.getMessage() : e.toString()));
        }
    }

    /** checkpoint_save / checkpoint_restore: CheckpointManager im aktiven Projekt. */
    private static ToolResult checkpointTool(com.fullaicontr.Workspace ws, JSONObject args, boolean restore) {
        try {
            String project = ws.getActiveProject();
            if (project == null) return ToolResult.fail("Kein Projekt aktiv – Checkpoints brauchen ein gewähltes Projekt.");
            String id = args == null ? "" : args.optString("id", "").trim();
            if (!com.fullaicontr.CheckpointManager.isValidId(id))
                return ToolResult.fail("Ungültige Checkpoint-ID: \"" + id + "\" (erlaubt: A-Z, 0-9, _ -, max 64)");
            com.fullaicontr.CheckpointManager cm = new com.fullaicontr.CheckpointManager(ws.getWorkspaceRoot());
            if (restore) {
                com.fullaicontr.CheckpointManager.Stats st = cm.restore(project, id, ws.getRoot());
                return ToolResult.ok("Wiederhergestellt: " + st.summary());
            }
            com.fullaicontr.CheckpointManager.Stats st = cm.snapshot(project, id, ws.getRoot());
            return ToolResult.ok("Checkpoint gespeichert: " + id + " – " + st.summary());
        } catch (IllegalArgumentException | IllegalStateException e) {
            return ToolResult.fail(e.getMessage());
        } catch (Exception e) {
            return ToolResult.fail("Checkpoint-Fehler: " + (e.getMessage() == null ? e.toString() : e.getMessage()));
        }
    }
}
