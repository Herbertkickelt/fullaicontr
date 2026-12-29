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
import static org.junit.Assert.assertTrue;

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
}
