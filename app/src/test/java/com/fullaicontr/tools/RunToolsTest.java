package com.fullaicontr.tools;

import com.fullaicontr.Workspace;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/** run_command: echo/exit/Blocklist/Timeout/cwd – läuft auf JVM (und toybox) ohne Shell-Wrapper. */
public class RunToolsTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private Workspace ws;

    @Before
    public void setUp() throws Exception {
        ws = new Workspace(tmp.getRoot());
    }

    private ToolResult run(String command) throws Exception {
        return RunTools.run(ws, new JSONObject().put("command", command));
    }

    private ToolResult run(String command, int timeoutMs) throws Exception {
        return RunTools.run(ws, new JSONObject().put("command", command).put("timeoutMs", timeoutMs));
    }

    // ---------- Normalfall ----------

    @Test
    public void echoSucceedsWithExitZeroAndOutput() throws Exception {
        ToolResult r = run("echo hallo-welt");
        assertTrue(r.output, r.success);
        assertTrue(r.output, r.output.startsWith("exit=0"));
        assertTrue(r.output, r.output.contains("hallo-welt"));
    }

    @Test
    public void stderrIsCombinedIntoOutput() throws Exception {
        ToolResult r = run("ls /does-not-exist-fullaicontr");
        assertFalse(r.success);
        assertTrue(r.output, r.output.startsWith("exit="));
        assertTrue(r.output, r.output.contains("does-not-exist-fullaicontr"));
    }

    @Test
    public void commandAsArrayIsAccepted() throws Exception {
        ToolResult r = RunTools.run(ws, new JSONObject()
                .put("command", new JSONArray().put("echo").put("arr").put("form")));
        assertTrue(r.output, r.success);
        assertTrue(r.output, r.output.contains("arr form"));
    }

    // ---------- Blocklist ----------

    @Test
    public void blockedCommandsFailWithoutExecution() throws Exception {
        java.io.File keep = tmp.newFile("keep.txt");
        ToolResult r = run("rm keep.txt");
        assertFalse(r.success);
        assertTrue(r.output, r.output.contains("Blockiert"));
        assertTrue("Datei darf bei Blocklist NICHT gelöscht werden", keep.exists());
    }

    @Test
    public void blockedTokenInsideChainIsBlocked() throws Exception {
        // Token-Scan des gesamten Strings: auch als weiteres Token blockiert
        ToolResult r = run("echo alles && rm -rf wichtig");
        assertFalse(r.success);
        assertTrue(r.output, r.output.contains("Blockiert"));
    }

    @Test
    public void wholeBlocklistIsRejected() throws Exception {
        for (String cmd : new String[]{"rmdir x", "dd if=/dev/zero", "mkfs /dev/x", "reboot",
                "poweroff", "shutdown now", "mount /dev/x /mnt"}) {
            ToolResult r = run(cmd);
            assertFalse("erwartet blockiert: " + cmd, r.success);
            assertTrue(cmd + " → " + r.output, r.output.contains("Blockiert"));
        }
    }

    // ---------- Blocklist-Bypass-Fixes (Basisname + Quotes) ----------

    /** FIX: "/system/bin/rm" hat Token "rm" nicht exakt matchiert – Basisname wird jetzt gestrippt. */
    @Test
    public void absolutePathToBlockedBinaryIsBlockedViaBasename() throws Exception {
        java.io.File keep = tmp.newFile("keep2.txt");
        ToolResult r = run("/system/bin/rm keep2.txt");
        assertFalse(r.success);
        assertTrue(r.output, r.output.contains("Blockiert"));
        assertTrue("Datei darf NICHT gelöscht werden", keep.exists());
    }

    /** FIX: Backslash-Pfade (Windows-artig) werden genauso über den Basisnamen erkannt. */
    @Test
    public void backslashPathToBlockedBinaryIsBlockedViaBasename() throws Exception {
        ToolResult r = run("C:\\temp\\rm x");
        assertFalse(r.success);
        assertTrue(r.output, r.output.contains("Blockiert"));
    }

    /** FIX: umgebende Quotes (auch unpaarig) werden vor dem Token-Vergleich gestrippt. */
    @Test
    public void quotedTokensAreNormalizedBeforeBlocklist() throws Exception {
        assertFalse(run("'rm -rf x").success);            // unpaariges Quote: Token "'rm"
        assertFalse(run("echo x && \"rm\" y").success);   // gepaarte Doppel-Quotes
        assertFalse(run("echo x && `rm` y").success);     // Backticks
        assertFalse(run("echo x && '/bin/rm' y").success); // Quotes + Pfad kombiniert
    }

    // ---------- Shell-Nesting-Block ----------

    /** FIX: sh/bash/zsh/su -c umgeht den Token-Scan komplett – wird jetzt pauschal gefailt. */
    @Test
    public void shellNestingIsBlockedPauschal() throws Exception {
        for (String cmd : new String[]{"sh -c 'rm x'", "bash -c 'echo hi'", "zsh -c 'ls'",
                "su -c rm", "/bin/sh -c 'echo x'", "\"bash\" -c x"}) {
            ToolResult r = run(cmd);
            assertFalse("erwartet blockiert: " + cmd, r.success);
            assertTrue(cmd + " → " + r.output, r.output.contains("Shell-Nesting"));
        }
    }

    // ---------- Erweiterte Blocklist ----------

    /** FIX: unlink/chmod/chown/kill/pkill/umount ergänzt (auch mit Pfad). */
    @Test
    public void extendedBlocklistEntriesAreBlocked() throws Exception {
        for (String cmd : new String[]{"unlink f", "chmod 777 f", "chown root f", "kill 1",
                "pkill java", "umount /mnt", "/system/bin/chmod 000 f", "/bin/kill -9 1"}) {
            ToolResult r = run(cmd);
            assertFalse("erwartet blockiert: " + cmd, r.success);
            assertTrue(cmd + " → " + r.output, r.output.contains("Blockiert"));
        }
    }

    // ---------- Timeout ----------

    @Test
    public void timeoutDestroysProcessAndReports() throws Exception {
        long start = System.currentTimeMillis();
        ToolResult r = run("sleep 60", 500);   // 60s: selbst unter Geräte-Last greift destroyForcibly vor dem Sleep-Ende
        long elapsed = System.currentTimeMillis() - start;
        assertFalse(r.success);
        assertTrue(r.output, r.output.contains("Timeout"));
        assertTrue(r.output, r.output.contains("500"));
        // Grenze 5000ms: Kern-Invariante ist, dass der Prozess NICHT die vollen 5s schläft
        // (destroyForcibly greift) – Spawn-Jitter unter Last soll den Test nicht flackern lassen.
        assertTrue("Timeout soll den Prozess stoppen (war " + elapsed + "ms)", elapsed < 20000);   // Last-Toleranz
    }

    @Test
    public void zeroOrNegativeTimeoutFallsBackToDefault() throws Exception {
        ToolResult r = RunTools.run(ws, new JSONObject().put("command", "echo schnell").put("timeoutMs", 0));
        assertTrue(r.output, r.success);
    }

    // ---------- cwd ----------

    @Test
    public void cwdIsUsedRelativeToWorkspaceRoot() throws Exception {
        tmp.newFolder("sub");
        tmp.newFile("sub/inner.txt");
        ToolResult r = RunTools.run(ws, new JSONObject().put("command", "ls").put("cwd", "sub"));
        assertTrue(r.output, r.success);
        assertTrue(r.output, r.output.contains("inner.txt"));
    }

    @Test
    public void cwdOutsideWorkspaceFailsInsteadOfThrowing() throws Exception {
        ToolResult r = RunTools.run(ws, new JSONObject().put("command", "ls").put("cwd", "../outside"));
        assertFalse(r.success);
        assertTrue(r.output, r.output.contains("cwd"));
    }

    @Test
    public void environmentVariablesReachTheProcessWithoutShellExpansion() throws Exception {
        JSONObject env = new JSONObject().put("FULLAI_TEST_VALUE", "hallo welt");
        ToolResult r = RunTools.run(ws, new JSONObject()
                .put("command", "sh -c 'echo $FULLAI_TEST_VALUE'")
                .put("env", env));
        // Shell-Nesting bleibt bewusst blockiert; die Env-Validierung darf das nicht umgehen.
        assertFalse(r.success);
        assertTrue(r.output, r.output.contains("Shell-Nesting"));

        ToolResult direct = RunTools.run(ws, new JSONObject()
                .put("command", new JSONArray().put("printenv").put("FULLAI_TEST_VALUE"))
                .put("env", env));
        assertTrue(direct.output, direct.success);
        assertTrue(direct.output, direct.output.contains("hallo welt"));
    }

    @Test
    public void invalidEnvironmentKeysFailValidation() throws Exception {
        JSONObject env = new JSONObject().put("BAD-NAME", "x");
        ToolResult r = RunTools.run(ws, new JSONObject()
                .put("command", "echo x")
                .put("env", env));
        assertFalse(r.success);
        assertTrue(r.output, r.output.contains("Umgebungsvariable"));
    }

    @Test
    public void missingCwdDirectoryFails() throws Exception {
        ToolResult r = RunTools.run(ws, new JSONObject().put("command", "ls").put("cwd", "gibtsnicht"));
        assertFalse(r.success);
    }

    // ---------- Robustheit ----------

    @Test
    public void missingCommandFails() throws Exception {
        ToolResult r = RunTools.run(ws, new JSONObject());
        assertFalse(r.success);
        assertTrue(r.output, r.output.contains("command"));
    }

    @Test
    public void nonExistingBinaryFailsGracefully() throws Exception {
        ToolResult r = run("fullaicontr-existiert-nicht --x");
        assertFalse(r.success);
        assertFalse(r.output, r.output.isEmpty());
    }

    @Test
    public void outputIsCappedAtMaxOutputChars() throws Exception {
        ToolResult r = run("seq 1 20000");
        assertTrue(r.output, r.success);
        assertTrue("Output cap " + r.output.length(),
                r.output.length() <= RunTools.MAX_OUTPUT_CHARS + "exit=0\n".length());
    }

    // ---------- run_tests (K19 #2): Erkennung + Parser ----------

    @Test
    public void detectGradleBeforeNpmAndPytest() throws Exception {
        java.io.File dir = tmp.newFolder();
        // alle drei Marker → Gradle gewinnt (Reihenfolge der Checks)
        new java.io.File(dir, "gradlew").createNewFile();
        new java.io.File(dir, "package.json").createNewFile();
        new java.io.File(dir, "pytest.ini").createNewFile();
        java.util.List<String> cmd = RunTools.detectTestCommand(dir);
        assertEquals(java.util.Arrays.asList("./gradlew", "test", "--console=plain"), cmd);
    }

    @Test
    public void detectNpmAndPytestAndNothing() throws Exception {
        java.io.File npm = tmp.newFolder();
        new java.io.File(npm, "package.json").createNewFile();
        assertEquals(java.util.Arrays.asList("npm", "test", "--silent"), RunTools.detectTestCommand(npm));

        java.io.File py = tmp.newFolder();
        new java.io.File(py, "pytest.ini").createNewFile();
        assertEquals(java.util.Arrays.asList("python", "-m", "pytest", "-q"), RunTools.detectTestCommand(py));

        java.io.File conftest = tmp.newFolder();
        java.io.File testsDir = new java.io.File(conftest, "tests");
        assertTrue(testsDir.mkdirs());
        new java.io.File(testsDir, "conftest.py").createNewFile();
        assertEquals(java.util.Arrays.asList("python", "-m", "pytest", "-q"), RunTools.detectTestCommand(conftest));

        java.io.File none = tmp.newFolder();
        assertNull(RunTools.detectTestCommand(none));
        assertNull(RunTools.detectTestCommand(null));
        assertNull(RunTools.detectTestCommand(new java.io.File(none, "gibtsnicht")));
    }

    @Test
    public void testFilterUsesNativeGradleAndPytestArguments() {
        assertEquals(java.util.Arrays.asList("./gradlew", "test", "--console=plain",
                        "--tests", "com.example.LoginTest.login"),
                RunTools.withTestFilter(java.util.Arrays.asList("./gradlew", "test", "--console=plain"),
                        "com.example.LoginTest.login"));
        assertEquals(java.util.Arrays.asList("python", "-m", "pytest", "-q", "-k", "login works"),
                RunTools.withTestFilter(java.util.Arrays.asList("python", "-m", "pytest", "-q"),
                        "login works"));
        assertNull(RunTools.withTestFilter(java.util.Arrays.asList("npm", "test", "--silent"), "login"));
    }

    @Test
    public void testFilterRejectsControlCharactersAndExcessiveLength() {
        try {
            RunTools.withTestFilter(java.util.Arrays.asList("./gradlew", "test"), "a\nb");
            fail("Control characters must be rejected");
        } catch (IllegalArgumentException expected) { }
        try {
            RunTools.withTestFilter(java.util.Arrays.asList("./gradlew", "test"), repeat('a', 161));
            fail("Oversized filters must be rejected");
        } catch (IllegalArgumentException expected) { }
    }

    private static String repeat(char c, int count) {
        char[] chars = new char[count];
        java.util.Arrays.fill(chars, c);
        return new String(chars);
    }

    @Test
    public void gradleSummaryFromRealOutput() {
        String out = "> Task :app:testDebugUnitTest\n\n"
                + "com.fullaicontr.GitHubApiGitDataTest > branchNamesParsed FAILED\n"
                + "649 tests completed, 1 failed, 1 skipped\n\nBUILD FAILED in 1m 30s\n";
        RunTools.TestSummary s = RunTools.summarizeTests(out);
        assertEquals(649, s.total);
        assertEquals(1, s.failed);
        assertEquals(1, s.failingNames.size());
        assertTrue(s.failingNames.get(0).contains("branchNamesParsed"));
        // Erfolg ohne failed-Teil
        s = RunTools.summarizeTests("666 tests completed\nBUILD SUCCESSFUL");
        assertEquals(666, s.total);
        assertEquals(0, s.failed);
    }

    @Test
    public void pytestSummaryFromRealOutput() {
        String out = "tests/test_a.py F.\n"
                + "FAILED tests/test_a.py::test_b - assert 1 == 2\n"
                + "ERROR tests/test_c.py::test_d - ImportError\n"
                + "1 failed, 12 passed in 2.5s\n";
        RunTools.TestSummary s = RunTools.summarizeTests(out);
        assertEquals(13, s.total);
        assertEquals(1, s.failed);
        assertEquals(2, s.failingNames.size());
        assertEquals("FAILED tests/test_a.py::test_b", s.failingNames.get(0));
        // alles grün
        s = RunTools.summarizeTests("12 passed in 1.0s");
        assertEquals(12, s.total);
        assertEquals(0, s.failed);
    }

    @Test
    public void mochaSummaryFromRealOutput() {
        String out = "  Login\n    ✔ loggt ein\n\n  3 passing (2s)\n  2 failing\n\n"
                + "  1) Login meldet Fehler:\n  2) Logout wirft:\n";
        RunTools.TestSummary s = RunTools.summarizeTests(out);
        assertEquals(5, s.total);
        assertEquals(2, s.failed);
        assertEquals(2, s.failingNames.size());
        assertTrue(s.failingNames.get(0).startsWith("1)"));
    }

    @Test
    public void emptyAndUnknownOutputGiveEmptySummary() {
        RunTools.TestSummary s = RunTools.summarizeTests(null);
        assertEquals(0, s.total);
        assertEquals(0, s.failed);
        s = RunTools.summarizeTests("irgendwas ohne muster");
        assertEquals(0, s.total);
    }

    @Test
    public void summaryTextNamesRunner() {
        RunTools.TestSummary ok = new RunTools.TestSummary(649, 0, new java.util.ArrayList<>());
        assertEquals("649 Tests bestanden (Gradle)",
                RunTools.testSummaryText(ok, "649 tests completed", "./gradlew test"));
        RunTools.TestSummary fail = new RunTools.TestSummary(13, 1, new java.util.ArrayList<>());
        assertEquals("1/13 fehlgeschlagen (pytest)",
                RunTools.testSummaryText(fail, "1 failed, 12 passed in 2s", "python -m pytest -q"));
    }

    @Test
    public void runTestsWithoutSetupFailsWithHint() throws Exception {
        // leeres Workspace-Root: kein Test-Setup → klarer Fail mit run_command-Fallback
        ToolResult r = RunTools.runTests(ws, new JSONObject());
        assertFalse(r.success);
        assertTrue(r.output, r.output.contains("Kein Test-Setup erkannt"));
        assertTrue(r.output, r.output.contains("run_command"));

        RunTools.TestRunResult detailed = RunTools.runTestsDetailed(ws, new JSONObject());
        assertFalse(detailed.completedSuccessfully);
        assertTrue(detailed.command.isEmpty());
        assertEquals(0, detailed.summary.total);
        assertEquals(r.output, detailed.result.output);
    }
}
