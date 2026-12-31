package com.fullaicontr.tools;

import com.fullaicontr.Workspace;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Lädt Nutzer-definierte Custom-Tools aus {@code <Arbeits-Root>/.fullaicontr/tools.json}
 * – Erweiterbarkeit ohne App-Update. Format:
 * <pre>
 * {"tools":[{"name":"count_lines","description":"Zählt Zeilen",
 *            "command":"wc -l {path}","params":{"path":"string"},"gated":true}]}
 * </pre>
 *
 * <p>Robustheit: Datei fehlt oder ist kaputt → leere Liste; einzelne ungültige Einträge
 * (Name verletzt {@code [a-z0-9_]{1,32}}, {@code {param}}-Platzhalter passen nicht zu
 * {@code params}, Name kollidiert mit einem eingebauten Tool) werden übersprungen.</p>
 *
 * <p><b>Sicherheit:</b> Custom-Tools werden über {@code run_command} ( {@link RunTools} )
 * ausgeführt: sie unterliegen derselben Blocklist (destruktive Befehle) und dem
 * Shell-Nesting-Verbot, und ToolRegistry behandelt sie pauschal als gated (Approval-Gate),
 * unabhängig vom {@code gated}-Flag in der JSON. Es findet KEIN Shell-Quoting statt –
 * {@link #substitute} setzt Argument-Werte direkt in den Befehls-String ein.</p>
 */
public class CustomToolLoader {

    /** Eingebaute Tool-Namen: Custom-Tools mit gleichem Namen werden übersprungen (kein Shadowing). */
    private static final Set<String> RESERVED = Collections.unmodifiableSet(new java.util.HashSet<>(java.util.Arrays.asList(
            "list_files", "read_file", "write_file", "edit_file", "delete_file", "search_files", "find_files",
            "task", "get_workspace_tree", "web_fetch", "run_command", "run_tests",
            "checkpoint_save", "checkpoint_restore", "github_push")));

    /** Liest tools.json aus dem Arbeits-Root; fehlt/kaputt/leer → leere Liste (wirft nie). */
    public static List<CustomTool> load(Workspace ws) {
        List<CustomTool> out = new ArrayList<>();
        if (ws == null) return out;
        try {
            File f = ws.resolve(".fullaicontr/tools.json");
            if (!f.isFile()) return out;
            String text = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
            JSONArray arr = new JSONObject(text).optJSONArray("tools");
            if (arr == null) return out;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                CustomTool t = parse(o);
                if (t != null) out.add(t);
            }
        } catch (Exception ignored) {
            // kaputtes tools.json: bestehende gültige Einträge behalten, Rest überspringen
        }
        return out;
    }

    /** Validiert einen JSON-Eintrag; ungültig (Name/Platzhalter/reserviert) → null. */
    static CustomTool parse(JSONObject o) {
        String name = o.optString("name", "").trim();
        if (!CustomTool.isValidName(name)) return null;
        if (RESERVED.contains(name)) return null;
        String command = o.optString("command", "").trim();
        if (command.isEmpty()) return null;

        Map<String, String> params = new LinkedHashMap<>();
        JSONObject rawParams = o.optJSONObject("params");
        if (rawParams != null) {
            for (java.util.Iterator<String> it = rawParams.keys(); it.hasNext(); ) {
                String key = it.next();
                if (key == null || key.trim().isEmpty()) continue;
                params.put(key.trim(), rawParams.optString(key, "string"));
            }
        }
        // Platzhalter im Command müssen exakt zu params passen (bidirektional)
        if (!placeholdersMatch(command, params.keySet())) return null;

        String description = o.optString("description", "").trim();
        boolean gated = o.optBoolean("gated", true); // default: gated (sicherer)
        return new CustomTool(name, description, command, params, gated);
    }

    /** Jeder {@code {x}}-Platzhalter im Command muss Param-Key sein und umgekehrt. */
    static boolean placeholdersMatch(String command, Set<String> paramKeys) {
        java.util.Set<String> found = new java.util.HashSet<>();
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\{([A-Za-z0-9_]+)\\}").matcher(command);
        while (m.find()) found.add(m.group(1));
        return found.equals(paramKeys);
    }

    /**
     * Ersetzt {@code {param}} im Command durch die Argument-Werte. Fehlt ein Pflicht-Parameter
     * (alle deklarierten params sind Pflicht) oder ist args null → IllegalArgumentException,
     * noch VOR jeglicher Ausführung. Es findet bewusst KEIN Shell-Quoting statt (siehe
     * Klassen-Javadoc) – Werte werden direkt substituiert.
     */
    public static String substitute(CustomTool t, JSONObject args) throws IllegalArgumentException {
        if (t == null) throw new IllegalArgumentException("Custom-Tool fehlt");
        JSONObject a = args == null ? new JSONObject() : args;
        String cmd = t.command;
        for (Map.Entry<String, String> e : t.params.entrySet()) {
            String key = e.getKey();
            if (!a.has(key) || a.isNull(key)) {
                throw new IllegalArgumentException("Fehlender Parameter \"" + key + "\" für Custom-Tool \"" + t.name + "\"");
            }
            String value = a.optString(key, "");
            cmd = cmd.replace("{" + key + "}", value);
        }
        return cmd;
    }
}
