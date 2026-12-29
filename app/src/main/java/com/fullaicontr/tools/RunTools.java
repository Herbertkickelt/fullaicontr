package com.fullaicontr.tools;

import com.fullaicontr.Workspace;
import java.io.BufferedReader;
import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * run_command-Tool: führt einen Befehl im Workspace-Arbeits-Root aus (Android: toybox,
 * JVM-Tests: echtes OS). Destruktive Befehle werden per Token-Scan blockiert (auch als
 * weiteres Token, also "echo x && rm y" wird abgefangen). stdout/stderr kombiniert,
 * Output-Cap 10k Zeichen, Timeout mit destroyForcibly. Reine java.lang.ProcessBuilder-Logik –
 * JVM-testbar.
 */
public class RunTools {

    /** Destruktive Befehle: wenn IRGENDEIN Token (nach Basisname-/Quote-Normalisierung) exakt
     *  passt, wird nicht ausgeführt. */
    private static final Set<String> BLOCKED = new HashSet<>(Arrays.asList(
            "rm", "rmdir", "dd", "mkfs", "reboot", "poweroff", "shutdown", "mount",
            "unlink", "chmod", "chown", "kill", "pkill", "umount"));

    /** Shell-Nesting pauschal blockiert: "sh -c '…'" o.ä. umgeht den Token-Scan komplett. */
    private static final Set<String> SHELLS = new HashSet<>(Arrays.asList(
            "sh", "bash", "zsh", "su"));

    static final int DEFAULT_TIMEOUT_MS = 20_000;
    static final int MAX_TIMEOUT_MS = 60_000;
    /** Gespeicherte Ausgabe-Zeichen; darüber hinaus wird weiter gelesen (Pipe-Entlastung), aber verworfen. */
    static final int MAX_OUTPUT_CHARS = 10_000;

    /**
     * Führt den Befehl aus. args: command (Pflicht; String wird an Whitespace zerlegt, keine
     * Quotes-Logik – oder Array von Strings), timeoutMs (default 20000, cap 60000),
     * cwd (relativ zum Arbeits-Root, default ".").
     */
    public static ToolResult run(Workspace ws, JSONObject args) {
        try {
            if (args == null) return ToolResult.fail("run_command braucht 'command'");
            List<String> cmds = parseCommand(args);
            if (cmds == null || cmds.isEmpty()) {
                return ToolResult.fail("run_command braucht 'command' (String oder Array von Strings)");
            }
            // Shell-Nesting pauschal failen (Bypass-Kanal für die Blocklist)
            if (SHELLS.contains(normalizeToken(cmds.get(0)))) {
                return ToolResult.fail("Blockiert: Shell-Nesting (sh/bash/zsh/su -c nicht erlaubt)");
            }
            // Blocklist: Token-Scan des gesamten Befehls (fängt auch "… && rm …" ab);
            // Token werden vorher normalisiert (Quotes + Basisname), damit "/system/bin/rm"
            // oder "'rm" nicht durchrutschen.
            for (String token : cmds) {
                String normalized = normalizeToken(token);
                if (BLOCKED.contains(normalized)) {
                    return ToolResult.fail("Blockiert: destruktiver Befehl (" + normalized + ")");
                }
            }
            long timeoutMs = args.optLong("timeoutMs", DEFAULT_TIMEOUT_MS);
            if (timeoutMs <= 0) timeoutMs = DEFAULT_TIMEOUT_MS;
            if (timeoutMs > MAX_TIMEOUT_MS) timeoutMs = MAX_TIMEOUT_MS;
            String cwd = args.optString("cwd", ".").trim();
            if (cwd.isEmpty()) cwd = ".";
            File dir;
            try {
                dir = ws.resolve(cwd);
            } catch (IllegalArgumentException e) {
                return ToolResult.fail("Ungültiges cwd: " + e.getMessage());
            }
            if (!dir.isDirectory()) return ToolResult.fail("cwd existiert nicht: " + cwd);

            Process process;
            try {
                process = new ProcessBuilder(cmds)
                        .directory(dir)
                        .redirectErrorStream(true)
                        .start();
            } catch (Exception e) {
                return ToolResult.fail("Befehl konnte nicht gestartet werden: "
                        + (e.getMessage() != null ? e.getMessage() : e.toString()));
            }
            try {
                StringBuilder out = new StringBuilder();
                Thread reader = new Thread(() -> drain(process.getInputStream(), out));
                reader.setDaemon(true);
                reader.start();
                boolean finished = process.waitFor(timeoutMs, TimeUnit.MILLISECONDS);
                if (!finished) {
                    process.destroyForcibly();
                    try { process.waitFor(2, TimeUnit.SECONDS); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); }
                    reader.join(500);
                    String sofar = "";
                    if (!reader.isAlive()) {   // nur lesen, wenn der Reader-Thread sicher beendet ist
                        String full = out.toString();
                        sofar = full.length() > 2000 ? full.substring(0, 2000) + "…" : full;
                    }
                    return ToolResult.fail("Timeout nach " + timeoutMs + "ms"
                            + (sofar.isEmpty() ? "" : "; Ausgabe: " + sofar));
                }
                reader.join(1000);
                int code = process.exitValue();
                String text = "exit=" + code + "\n" + out;
                return code == 0 ? ToolResult.ok(text) : ToolResult.fail(text);
            } finally {
                process.destroyForcibly(); // no-op falls bereits beendet
            }
        } catch (Exception e) {
            return ToolResult.fail("run_command fehlgeschlagen: "
                    + (e.getMessage() != null ? e.getMessage() : e.toString()));
        }
    }

    /**
     * Token für den Blocklist-Vergleich normalisieren: umgebende Quote-Zeichen strippen
     * (auch einzeln/unpaar: "'rm" → "rm"), dann Basisname (letztes '/'/'\') strippen
     * ("/system/bin/rm" → "rm"), dann erneut Quotes strippen ("'/bin/rm'" → "rm").
     */
    static String normalizeToken(String token) {
        String t = stripQuotes(token.trim());
        t = baseName(t).trim();
        return stripQuotes(t);
    }

    /** Basisname: alles bis zum letzten '/' bzw. '\\' entfernen ("/system/bin/rm" → "rm"). */
    static String baseName(String token) {
        int idx = Math.max(token.lastIndexOf('/'), token.lastIndexOf('\\'));
        return idx >= 0 ? token.substring(idx + 1) : token;
    }

    /** Umgebende Quote-Zeichen '" / strippen – auch unpaarig (Shell-Split hinter Leerzeichen). */
    static String stripQuotes(String token) {
        int b = 0, e = token.length();
        while (b < e && isQuoteChar(token.charAt(b))) b++;
        while (e > b && isQuoteChar(token.charAt(e - 1))) e--;
        return token.substring(b, e);
    }

    private static boolean isQuoteChar(char c) {
        return c == '"' || c == '\'' || c == '`';
    }

    /** command als String (Whitespace-Split) oder als Array von Strings. */
    private static List<String> parseCommand(JSONObject args) {
        Object raw = args.opt("command");
        if (raw instanceof String) {
            String s = ((String) raw).trim();
            if (s.isEmpty()) return null;
            return new ArrayList<>(Arrays.asList(s.split("\\s+")));
        }
        if (raw instanceof JSONArray) {
            JSONArray arr = (JSONArray) raw;
            List<String> cmds = new ArrayList<>();
            for (int i = 0; i < arr.length(); i++) {
                Object t = arr.opt(i);
                if (t == null) continue;
                String token = String.valueOf(t).trim();
                if (!token.isEmpty()) cmds.add(token);
            }
            return cmds;
        }
        return null;
    }

    /** Liest bis EOF; speichert max MAX_OUTPUT_CHARS, danach werden Restdaten nur noch verworfen. */
    private static void drain(InputStream in, StringBuilder out) {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            char[] buf = new char[2048];
            int n;
            while ((n = reader.read(buf)) != -1) {
                if (out.length() < MAX_OUTPUT_CHARS) {
                    out.append(buf, 0, Math.min(n, MAX_OUTPUT_CHARS - out.length()));
                }
            }
        } catch (Exception ignored) {
            // Prozess beendet / Stream geschlossen – gespeicherte Ausgabe reicht.
        }
    }
}
