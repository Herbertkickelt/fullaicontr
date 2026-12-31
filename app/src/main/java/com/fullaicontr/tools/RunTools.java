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

    // =====================================================================================
    // run_tests (K19 #2): Test-Suite des Projekts ausführen (Gradle/npm/pytest)
    // =====================================================================================

    /** Tests brauchen länger als Einzelbefehle (Gradle-Daemon, npm-Startup, …). */
    static final int TEST_DEFAULT_TIMEOUT_MS = 240_000;
    static final int TEST_MAX_TIMEOUT_MS = 300_000;
    /** Test-Ausgaben (Stacktraces!) brauchen mehr Raum als gewöhnliche Befehlsausgaben. */
    static final int MAX_TEST_OUTPUT_CHARS = 30_000;

    /** Zusammenfassung einer Test-Suite-Ausgabe (rein, testbar). */
    public static class TestSummary {
        public final int total, failed;
        public final List<String> failingNames;
        TestSummary(int total, int failed, List<String> failingNames) {
            this.total = total; this.failed = failed; this.failingNames = failingNames;
        }
    }

    public static final class TestRunResult {
        public final ToolResult result;
        public final TestSummary summary;
        public final List<String> command;
        public final boolean completedSuccessfully;
        TestRunResult(ToolResult result, TestSummary summary, List<String> command,
                      boolean completedSuccessfully) {
            this.result = result;
            this.summary = summary;
            this.command = command == null ? new ArrayList<>() : new ArrayList<>(command);
            this.completedSuccessfully = completedSuccessfully;
        }
    }

    /**
     * run_tests: führt die Test-Suite des AKTIVEN Projekts aus – Befehl wird automatisch aus
     * dem Projekt-Setup erkannt (gradlew → ./gradlew test, package.json → npm test,
     * pytest-Marker → python -m pytest -q), Working-Dir = Projekt-Root. Längeres Timeout
     * (default 240s, cap 300s) und größerer Output-Cap als run_command. Exit != 0 → fail mit
     * zusammengefassten Fehlschlägen + Output-Schwanz; exit = 0 → ok mit Zusammenfassung.
     */
    public static ToolResult runTests(Workspace ws, JSONObject args) {
        return runTestsDetailed(ws, args).result;
    }

    /** Same safe test runner with machine-readable command, counts and failed test names. */
    public static TestRunResult runTestsDetailed(Workspace ws, JSONObject args) {
        try {
            if (ws == null) return testRunFailure("run_tests braucht einen Workspace", null);
            File root = ws.getRoot();
            if (root == null || !root.isDirectory())
                return testRunFailure("Kein aktives Projekt – run_tests läuft im Projekt-Root", null);
            java.util.Map<String, String> env = parseEnvironment(args);
            if (env == null)
                return testRunFailure("Ungültige Umgebungsvariablen", null);
            List<String> cmd = detectTestCommand(root);
            if (cmd == null)
                return testRunFailure("Kein Test-Setup erkannt (erwartet: gradlew, package.json "
                        + "mit scripts.test oder pytest-Marker). Mit run_command manuell ausführen "
                        + "und das Ergebnis berichten.", null);
            String testFilter = args == null ? "" : args.optString("testFilter", "").trim();
            if (!testFilter.isEmpty()) {
                cmd = withTestFilter(cmd, testFilter);
                if (cmd == null)
                    return testRunFailure("Gezielte Testfilter werden für npm nicht automatisch "
                            + "unterstützt. Bitte den Framework-Befehl manuell mit run_command ausführen.", null);
            }
            long timeoutMs = args == null ? TEST_DEFAULT_TIMEOUT_MS : args.optLong("timeoutMs", TEST_DEFAULT_TIMEOUT_MS);
            if (timeoutMs <= 0) timeoutMs = TEST_DEFAULT_TIMEOUT_MS;
            if (timeoutMs > TEST_MAX_TIMEOUT_MS) timeoutMs = TEST_MAX_TIMEOUT_MS;
            ToolResult raw = exec(root, cmd, timeoutMs, MAX_TEST_OUTPUT_CHARS, env);
            if (raw == null) return testRunFailure("run_tests fehlgeschlagen", cmd);
            boolean ok = raw.success && raw.output.startsWith("exit=0\n");
            String body = raw.output.startsWith("exit=")
                    ? raw.output.substring(raw.output.indexOf('\n') + 1) : raw.output;
            TestSummary s = summarizeTests(body);
            String head = (ok ? "✅ " : "❌ ") + testSummaryText(s, body, joinCmd(cmd));
            ToolResult result = ok ? ToolResult.ok(head + "\n" + tail(body, 1500))
                    : ToolResult.fail(head + "\n" + failingList(s) + tail(body, 2000));
            return new TestRunResult(result, s, cmd, ok);
        } catch (Exception e) {
            return testRunFailure("run_tests fehlgeschlagen: "
                    + (e.getMessage() != null ? e.getMessage() : e.toString()), null);
        }
    }

    private static TestRunResult testRunFailure(String message, List<String> command) {
        return new TestRunResult(ToolResult.fail(message),
                new TestSummary(0, 0, new ArrayList<>()), command, false);
    }

    /** Test-Befehl je Projekt-Setup (rein, JVM-testbar): null = nichts erkannt. */
    public static List<String> detectTestCommand(File dir) {
        if (dir == null || !dir.isDirectory()) return null;
        boolean windows = File.separatorChar == '\\';
        if (new File(dir, windows ? "gradlew.bat" : "gradlew").isFile())
            return Arrays.asList(windows ? "gradlew.bat" : "./gradlew", "test", "--console=plain");
        if (new File(dir, "package.json").isFile())
            return Arrays.asList("npm", "test", "--silent");
        if (hasPytestMarker(dir)) return Arrays.asList("python", "-m", "pytest", "-q");
        return null;
    }

    /** Adds a framework-native test selector without invoking a shell. Null means unsupported. */
    public static List<String> withTestFilter(List<String> command, String filter) {
        if (command == null || command.isEmpty()) return null;
        if (filter == null || filter.trim().isEmpty()) return new ArrayList<>(command);
        String value = filter.trim();
        if (value.length() > 160 || value.matches(".*[\\p{Cntrl}].*"))
            throw new IllegalArgumentException("Testfilter darf höchstens 160 Zeichen ohne Steuerzeichen enthalten");
        List<String> selected = new ArrayList<>(command);
        String executable = selected.get(0);
        boolean gradle = executable.equals("./gradlew") || executable.equals("gradlew.bat");
        boolean pytest = selected.size() >= 3 && executable.equals("python")
                && selected.get(1).equals("-m") && selected.get(2).equals("pytest");
        if (gradle) {
            selected.add("--tests");
            selected.add(value);
            return selected;
        }
        if (pytest) {
            selected.add("-k");
            selected.add(value);
            return selected;
        }
        return null;
    }

    /** pytest-Indizien: pytest.ini / conftest.py / test_*.py im Root oder tests/conftest.py. */
    static boolean hasPytestMarker(File dir) {
        if (new File(dir, "pytest.ini").isFile()) return true;
        File[] ch = dir.listFiles();
        if (ch != null)
            for (File f : ch) {
                if (!f.isFile()) continue;
                String n = f.getName();
                if ("conftest.py".equals(n) || (n.startsWith("test_") && n.endsWith(".py"))) return true;
            }
        return new File(new File(dir, "tests"), "conftest.py").isFile();
    }

    /** Wählt den passenden Parser anhand typischer Muster in der Ausgabe (rein, testbar). */
    public static TestSummary summarizeTests(String out) {
        if (out == null || out.isEmpty()) return new TestSummary(0, 0, new ArrayList<>());
        if (out.contains(" tests completed")) return parseGradle(out);
        if (out.contains(" passed") && out.contains(" in ")) return parsePytest(out);
        if (out.contains(" passing") || out.contains(" failing")) return parseMocha(out);
        return new TestSummary(0, 0, new ArrayList<>());
    }

    /** Gradle: "649 tests completed, 1 failed" + "Klasse > testName FAILED"-Zeilen. */
    static TestSummary parseGradle(String out) {
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("(\\d+) tests completed(?:, (\\d+) failed)?").matcher(out);
        int total = 0, failed = 0;
        if (m.find()) {
            total = Integer.parseInt(m.group(1));
            failed = m.group(2) == null ? 0 : Integer.parseInt(m.group(2));
        }
        List<String> names = new ArrayList<>();
        for (String line : out.split("\\n")) {
            String t = line.trim();
            if (t.endsWith(" FAILED")) {
                names.add(t.substring(0, t.length() - " FAILED".length()).trim());
                if (names.size() >= 10) break;
            }
        }
        return new TestSummary(total, failed, names);
    }

    /** pytest: "2 failed, 12 passed in 3.4s" + "FAILED tests/x.py::test_y"-Zeilen. */
    static TestSummary parsePytest(String out) {
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("(\\d+) failed(?:, (\\d+) passed)?|(?<!\\d)(\\d+) passed").matcher(out);
        int failed = 0, passed = 0;
        if (m.find()) {
            if (m.group(1) != null) {
                failed = Integer.parseInt(m.group(1));
                if (m.group(2) != null) passed = Integer.parseInt(m.group(2));
            } else if (m.group(3) != null) passed = Integer.parseInt(m.group(3));
        }
        List<String> names = new ArrayList<>();
        for (String line : out.split("\\n")) {
            String t = line.trim();
            if (t.startsWith("FAILED ") || t.startsWith("ERROR ")) {
                names.add(t.replaceAll(" - .*", "").trim());
                if (names.size() >= 10) break;
            }
        }
        return new TestSummary(failed + passed, failed, names);
    }

    /** mocha/npm: "  3 passing" / "  1 failing" + nummerierte Fail-Liste (bis 10). */
    static TestSummary parseMocha(String out) {
        java.util.regex.Matcher mp = java.util.regex.Pattern.compile("(\\d+) passing").matcher(out);
        java.util.regex.Matcher mf = java.util.regex.Pattern.compile("(\\d+) failing").matcher(out);
        int passed = mp.find() ? Integer.parseInt(mp.group(1)) : 0;
        int failed = mf.find() ? Integer.parseInt(mf.group(1)) : 0;
        List<String> names = new ArrayList<>();
        if (failed > 0) {
            boolean inFails = false;
            for (String line : out.split("\\n")) {
                String t = line.trim();
                if (t.matches("\\d+\\) .*")) { inFails = true; names.add(t); if (names.size() >= 10) break; }
                else if (inFails && t.isEmpty()) break;
            }
        }
        return new TestSummary(passed + failed, failed, names);
    }

    /** "✅ 649 Tests bestanden (Gradle)" bzw. "❌ 2/649 fehlgeschlagen (pytest)". */
    static String testSummaryText(TestSummary s, String body, String cmd) {
        String runner = body.contains(" tests completed") || body.contains("BUILD ") ? "Gradle"
                : (body.contains(" passed") || body.contains("FAILED ") || body.contains("::") ? "pytest" : "npm");
        if (s.failed == 0 && s.total > 0) return s.total + " Tests bestanden (" + runner + ")";
        if (s.total > 0) return s.failed + "/" + s.total + " fehlgeschlagen (" + runner + ")";
        return "Test-Lauf " + (body.contains("BUILD SUCCESSFUL") || body.trim().isEmpty() ? "ok" : "mit Fehlern")
                + " (" + runner + ", " + cmd + ")";
    }

    private static String joinCmd(List<String> cmd) { return String.join(" ", cmd); }

    /** Letzte n Zeichen mit Trenner; leerer Body → "". */
    private static String tail(String body, int n) {
        if (body == null || body.trim().isEmpty()) return "";
        String t = body.length() > n ? "…" + body.substring(body.length() - n) : body;
        return "\n—— Ausgabe (Schwanz) ——\n" + t;
    }

    /** Fehlschlags-Liste (max 10, wie vom Parser gefüllt). */
    private static String failingList(TestSummary s) {
        if (s.failingNames.isEmpty()) return "";
        StringBuilder sb = new StringBuilder("\nFehlschläge:");
        for (String n : s.failingNames) sb.append("\n• ").append(n);
        return sb.toString();
    }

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
            java.util.Map<String, String> env = parseEnvironment(args);
            if (env == null)
                return ToolResult.fail("Ungültige Umgebungsvariable: nur [A-Za-z_][A-Za-z0-9_]* und kurze Werte");
            String cwd = args.optString("cwd", ".").trim();
            if (cwd.isEmpty()) cwd = ".";
            File dir;
            try {
                dir = ws.resolve(cwd);
            } catch (IllegalArgumentException e) {
                return ToolResult.fail("Ungültiges cwd: " + e.getMessage());
            }
            if (!dir.isDirectory()) return ToolResult.fail("cwd existiert nicht: " + cwd);
            return exec(dir, cmds, timeoutMs, MAX_OUTPUT_CHARS, env);
        } catch (Exception e) {
            return ToolResult.fail("run_command fehlgeschlagen: "
                    + (e.getMessage() != null ? e.getMessage() : e.toString()));
        }
    }

    /** Prozess-Ausführung mit Timeout + Output-Cap (von run_command und run_tests genutzt). */
    private static ToolResult exec(File dir, List<String> cmds, long timeoutMs, int maxOutputChars)
            throws InterruptedException {
        Process process;
        try {
            return exec(dir, cmds, timeoutMs, maxOutputChars, null);
        } catch (Exception e) {
            return ToolResult.fail("Befehl konnte nicht gestartet werden: "
                    + (e.getMessage() != null ? e.getMessage() : e.toString()));
        }
    }

    private static ToolResult exec(File dir, List<String> cmds, long timeoutMs, int maxOutputChars,
                                   java.util.Map<String, String> env)
            throws InterruptedException {
        Process process;
        try {
            ProcessBuilder builder = new ProcessBuilder(cmds)
                    .directory(dir)
                    .redirectErrorStream(true);
            if (env != null) {
                java.util.Map<String, String> processEnv = builder.environment();
                processEnv.putAll(env);
            }
            process = builder.start();
        } catch (Exception e) {
            return ToolResult.fail("Befehl konnte nicht gestartet werden: "
                    + (e.getMessage() != null ? e.getMessage() : e.toString()));
        }
        try {
            StringBuilder out = new StringBuilder();
            Thread reader = new Thread(() -> drain(process.getInputStream(), out, maxOutputChars));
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

    /** Validierte Prozessumgebung für run_command/run_tests, ohne Shell-Auswertung. */
    static java.util.Map<String, String> parseEnvironment(JSONObject args) {
        if (args == null || !args.has("env") || args.opt("env") == JSONObject.NULL)
            return new java.util.LinkedHashMap<>();
        Object raw = args.opt("env");
        if (!(raw instanceof JSONObject)) return null;
        JSONObject env = (JSONObject) raw;
        java.util.Map<String, String> result = new java.util.LinkedHashMap<>();
        java.util.Iterator<String> keys = env.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            if (!key.matches("[A-Za-z_][A-Za-z0-9_]*")) return null;
            String value = env.opt(key) instanceof String ? env.optString(key) : null;
            if (value == null || value.length() > 4096 || value.matches(".*[\\p{Cntrl}].*"))
                return null;
            result.put(key, value);
        }
        return result;
    }

    /** Liest bis EOF; speichert max maxChars, danach werden Restdaten nur noch verworfen. */
    private static void drain(InputStream in, StringBuilder out, int maxChars) {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            char[] buf = new char[2048];
            int n;
            while ((n = reader.read(buf)) != -1) {
                if (out.length() < maxChars) {
                    out.append(buf, 0, Math.min(n, maxChars - out.length()));
                }
            }
        } catch (Exception ignored) {
            // Prozess beendet / Stream geschlossen – gespeicherte Ausgabe reicht.
        }
    }
}
