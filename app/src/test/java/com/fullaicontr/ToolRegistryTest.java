package com.fullaicontr;

import com.fullaicontr.tools.CustomTool;
import com.fullaicontr.tools.ToolCall;
import com.fullaicontr.tools.ToolRegistry;
import com.fullaicontr.tools.ToolResult;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import static org.junit.Assert.*;

/** parseToolCalls für alle Protokolle, Schemas wohlgeformt (15 Tools), execute-Dispatch. */
public class ToolRegistryTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private Workspace ws;

    @Before
    public void setUp() throws Exception {
        ToolRegistry.APPROVAL = null; // statisches Feld: sonst beeinflussen sich Tests gegenseitig
        ToolRegistry.setCustomTools(Collections.<CustomTool>emptyList()); // Custom-Tools neutralisieren
        ws = new Workspace(tmp.getRoot());
    }

    @After
    public void tearDown() {
        ToolRegistry.APPROVAL = null; // statisches Feld immer zurücksetzen
        ToolRegistry.setCustomTools(Collections.<CustomTool>emptyList());
    }

    // ---------- Approval-Gate ----------

    /** Engine mit Aufruf-Zähler, um zu prüfen, dass task beim Reject NICHT ausgeführt wird. */
    private static class CountingEngine implements Engine {
        int calls = 0;

        @Override public JSONObject call(JSONArray messages, JSONArray tools) {
            calls++;
            return new JSONObject();
        }

        @Override public String protocol() { return "openai"; }
    }

    @Test
    public void approvalRejectBlocksWriteFile() throws Exception {
        ToolRegistry.APPROVAL = (toolName, summary) -> false;
        ToolResult r = ToolRegistry.execute(new ToolCall("c1", "write_file",
                new JSONObject().put("path", "d.txt").put("content", "hi").toString()),
                ws, null, null, null, null);
        assertFalse(r.success);
        assertTrue(r.output, r.output.contains("abgelehnt"));
        assertFalse("Datei darf bei Ablehnung nicht entstehen", ws.resolve("d.txt").exists());
    }

    @Test
    public void approvalAcceptAllowsWriteFile() throws Exception {
        ToolRegistry.APPROVAL = (toolName, summary) -> true;
        ToolResult r = ToolRegistry.execute(new ToolCall("c1", "write_file",
                new JSONObject().put("path", "d.txt").put("content", "hi").toString()),
                ws, null, null, null, null);
        assertTrue(r.output, r.success);
        assertTrue(ws.resolve("d.txt").isFile());
    }

    @Test
    public void approvalAppliesToEditAndDelete() throws Exception {
        ws.writeFile(ws.resolve("e.txt"), "Alpha Beta");
        ToolRegistry.APPROVAL = (toolName, summary) -> false;

        ToolResult edit = ToolRegistry.execute(new ToolCall("c1", "edit_file",
                new JSONObject().put("path", "e.txt").put("oldText", "Alpha").put("newText", "Gamma").toString()),
                ws, null, null, null, null);
        assertFalse(edit.success);
        assertTrue(edit.output, edit.output.contains("abgelehnt"));
        assertEquals("Datei muss unverändert bleiben", "Alpha Beta", ws.readFile(ws.resolve("e.txt")));

        ToolResult del = ToolRegistry.execute(new ToolCall("c2", "delete_file",
                new JSONObject().put("path", "e.txt").toString()), ws, null, null, null, null);
        assertFalse(del.success);
        assertTrue(del.output, del.output.contains("abgelehnt"));
        assertTrue("Datei muss bei Ablehnung erhalten bleiben", ws.resolve("e.txt").exists());
    }

    @Test
    public void approvalRejectsCheckpointRestoreAndShowsCheckpointId() throws Exception {
        final List<String> seen = new ArrayList<>();
        ToolRegistry.APPROVAL = (toolName, summary) -> { seen.add(toolName + "|" + summary); return false; };
        ToolResult result = ToolRegistry.execute(new ToolCall("c1", "checkpoint_restore",
                new JSONObject().put("id", "before-change").toString()), ws, null, null, null, null);
        assertFalse(result.success);
        assertTrue(result.output, result.output.contains("abgelehnt"));
        assertEquals(Collections.singletonList("checkpoint_restore|id=before-change"), seen);
    }

    @Test
    public void approvalSummaryContainsPath() throws Exception {
        final List<String> seen = new ArrayList<>();
        ToolRegistry.APPROVAL = (toolName, summary) -> { seen.add(toolName + "|" + summary); return true; };
        ToolResult r = ToolRegistry.execute(new ToolCall("c1", "write_file",
                new JSONObject().put("path", "gui/Main.java").put("content", "x").toString()),
                ws, null, null, null, null);
        assertTrue(r.output, r.success);
        assertEquals(1, seen.size());
        assertTrue(seen.get(0), seen.get(0).startsWith("write_file|"));
        assertTrue(seen.get(0), seen.get(0).contains("path="));
        assertTrue(seen.get(0), seen.get(0).contains("Main.java"));
    }

    @Test
    public void approvalTaskGate() throws Exception {
        CountingEngine engine = new CountingEngine();
        ToolRegistry.APPROVAL = (toolName, summary) -> false;
        ToolResult r = ToolRegistry.execute(new ToolCall("c1", ToolRegistry.TOOL_TASK,
                new JSONObject().put("role", "coder").put("prompt", "schreibe eine Datei").toString()),
                ws, engine, null, null, null);
        assertFalse(r.success);
        assertTrue(r.output, r.output.contains("abgelehnt"));
        assertEquals("Engine darf bei Ablehnung nicht aufgerufen werden", 0, engine.calls);
    }

    // ---------- openai ----------

    @Test
    public void parsesOpenAIToolCalls() throws Exception {
        JSONObject resp = new JSONObject().put("choices", new JSONArray().put(new JSONObject()
                .put("message", new JSONObject()
                        .put("content", JSONObject.NULL)
                        .put("tool_calls", new JSONArray()
                                .put(new JSONObject().put("id", "call_1").put("type", "function")
                                        .put("function", new JSONObject().put("name", "write_file")
                                                .put("arguments", new JSONObject()
                                                        .put("path", "a.txt").put("content", "hi").toString())))
                                .put(new JSONObject().put("id", "call_2").put("type", "function")
                                        .put("function", new JSONObject().put("name", "get_workspace_tree")
                                                .put("arguments", "{}")))))));
        List<ToolCall> calls = ToolRegistry.parseToolCalls("openai", resp);
        assertEquals(2, calls.size());
        assertEquals("call_1", calls.get(0).id);
        assertEquals("write_file", calls.get(0).name);
        assertTrue(calls.get(0).argsJson.contains("a.txt"));
        assertEquals("get_workspace_tree", calls.get(1).name);
    }

    // ---------- anthropic ----------

    @Test
    public void parsesAnthropicToolUseBlocks() throws Exception {
        JSONObject resp = new JSONObject().put("content", new JSONArray()
                .put(new JSONObject().put("type", "text").put("text", "Ich schreibe die Datei."))
                .put(new JSONObject().put("type", "tool_use").put("id", "toolu_1").put("name", "read_file")
                        .put("input", new JSONObject().put("path", "x/y.txt"))));
        List<ToolCall> calls = ToolRegistry.parseToolCalls("anthropic", resp);
        assertEquals(1, calls.size());
        assertEquals("toolu_1", calls.get(0).id);
        assertEquals("read_file", calls.get(0).name);
        assertEquals(new JSONObject().put("path", "x/y.txt").toString(), calls.get(0).argsJson);
    }

    // ---------- gemini ----------

    @Test
    public void parsesGeminiFunctionCallsWithGeneratedIds() throws Exception {
        JSONObject resp = new JSONObject().put("candidates", new JSONArray().put(new JSONObject()
                .put("content", new JSONObject().put("parts", new JSONArray()
                        .put(new JSONObject().put("text", "Los."))
                        .put(new JSONObject().put("functionCall", new JSONObject()
                                .put("name", "list_files")
                                .put("args", new JSONObject().put("path", "."))))))));
        List<ToolCall> calls = ToolRegistry.parseToolCalls("gemini", resp);
        assertEquals(1, calls.size());
        assertEquals("g0", calls.get(0).id);
        assertEquals("list_files", calls.get(0).name);
        assertEquals(new JSONObject().put("path", ".").toString(), calls.get(0).argsJson);
    }

    // ---------- Text-Fallback ----------

    @Test
    public void parsesTextFallbackCodefenceWithObjectArguments() throws Exception {
        JSONObject entry = new JSONObject().put("name", "write_file")
                .put("arguments", new JSONObject().put("path", "a.txt").put("content", "x"));
        JSONObject resp = new JSONObject().put("content",
                "Ich lege die Datei an:\n```json\n" + new JSONArray().put(entry).toString() + "\n```\nFertig.");
        List<ToolCall> calls = ToolRegistry.parseToolCalls("text", resp);
        assertEquals(1, calls.size());
        assertEquals("t0", calls.get(0).id);
        assertEquals("write_file", calls.get(0).name);
        assertEquals(new JSONObject().put("path", "a.txt").put("content", "x").toString(), calls.get(0).argsJson);
    }

    @Test
    public void parsesTextFallbackRawArrayAndStringArguments() throws Exception {
        // arguments als JSON-String statt Objekt, Codefence fehlt (rohes Array)
        JSONObject entry = new JSONObject().put("name", "get_workspace_tree")
                .put("arguments", "{}");
        JSONObject resp = new JSONObject().put("content", new JSONArray().put(entry).toString());
        List<ToolCall> calls = ToolRegistry.parseToolCalls("text", resp);
        assertEquals(1, calls.size());
        assertEquals("get_workspace_tree", calls.get(0).name);
    }

    @Test
    public void textFallbackWithoutToolJsonYieldsEmptyList() throws Exception {
        assertEquals(0, ToolRegistry.parseToolCalls("text", new JSONObject().put("content", "Einfach nur Text.")).size());
    }

    // ---------- Robustheit ----------

    @Test
    public void malformedResponsesNeverThrow() throws Exception {
        assertEquals(0, ToolRegistry.parseToolCalls("openai", null).size());
        assertEquals(0, ToolRegistry.parseToolCalls("openai", new JSONObject()).size());
        assertEquals(0, ToolRegistry.parseToolCalls("anthropic", new JSONObject().put("content", "kein array")).size());
        // Eintrag ohne function.name wird übersprungen, der gültige bleibt
        JSONObject resp = new JSONObject().put("choices", new JSONArray().put(new JSONObject()
                .put("message", new JSONObject().put("tool_calls", new JSONArray()
                        .put(new JSONObject().put("id", "x").put("type", "function"))
                        .put(new JSONObject().put("id", "y").put("type", "function")
                                .put("function", new JSONObject().put("name", "list_files").put("arguments", "{}")))))));
        List<ToolCall> calls = ToolRegistry.parseToolCalls("openai", resp);
        assertEquals(1, calls.size());
        assertEquals("list_files", calls.get(0).name);
    }

    // ---------- schemasJson ----------

    @Test
    public void schemasContainAllFifteenWellFormedTools() throws Exception {
        JSONArray tools = ToolRegistry.schemasJson();
        assertEquals(15, tools.length());
        java.util.Set<String> names = new java.util.HashSet<>();
        for (int i = 0; i < tools.length(); i++) {
            JSONObject t = tools.getJSONObject(i);
            assertEquals("function", t.optString("type"));
            JSONObject fn = t.getJSONObject("function");
            names.add(fn.optString("name"));
            assertFalse(fn.optString("name"), fn.optString("description").isEmpty());
            assertEquals("object", fn.getJSONObject("parameters").optString("type"));
            assertTrue(fn.optString("name"), fn.getJSONObject("parameters").has("properties"));
        }
        assertEquals(15, names.size());
        assertTrue(names.contains("list_files"));
        assertTrue(names.contains("read_file"));
        assertTrue(names.contains("write_file"));
        assertTrue(names.contains("edit_file"));
        assertTrue(names.contains("delete_file"));
        assertTrue(names.contains("search_files"));
        assertTrue(names.contains("find_files"));
        assertTrue(names.contains(ToolRegistry.TOOL_TASK));
        assertTrue(names.contains(ToolRegistry.TOOL_TREE));
        assertTrue(names.contains("web_fetch"));
        assertTrue(names.contains("run_command"));
        assertTrue(names.contains("run_tests"));
    }

    @Test
    public void taskSchemaHasEnumAndRequired() throws Exception {
        JSONArray tools = ToolRegistry.schemasJson();
        for (int i = 0; i < tools.length(); i++) {
            JSONObject fn = tools.getJSONObject(i).getJSONObject("function");
            if (!ToolRegistry.TOOL_TASK.equals(fn.optString("name"))) continue;
            JSONObject role = fn.getJSONObject("parameters").getJSONObject("properties").getJSONObject("role");
            JSONArray enumVals = role.getJSONArray("enum");
            assertEquals(4, enumVals.length());
            JSONArray required = fn.getJSONObject("parameters").getJSONArray("required");
            assertEquals(2, required.length());
        }
    }

    @Test
    public void writeSchemaRequiresPathAndContent() throws Exception {
        JSONArray tools = ToolRegistry.schemasJson();
        for (int i = 0; i < tools.length(); i++) {
            JSONObject fn = tools.getJSONObject(i).getJSONObject("function");
            if ("write_file".equals(fn.optString("name"))) {
                JSONArray required = fn.getJSONObject("parameters").getJSONArray("required");
                assertEquals("path", required.getString(0));
                assertEquals("content", required.getString(1));
            }
        }
    }

    @Test
    public void findFilesSchemaRequiresPattern() throws Exception {
        JSONArray tools = ToolRegistry.schemasJson();
        for (int i = 0; i < tools.length(); i++) {
            JSONObject fn = tools.getJSONObject(i).getJSONObject("function");
            if ("find_files".equals(fn.optString("name"))) {
                assertEquals("pattern", fn.getJSONObject("parameters").getJSONArray("required").getString(0));
                assertTrue(fn.getJSONObject("parameters").getJSONObject("properties").has("maxResults"));
                return;
            }
        }
        fail("find_files schema fehlt");
    }

    // ---------- execute ----------

    @Test
    public void executeWritesFileAndReportsTree() throws Exception {
        ToolResult w = ToolRegistry.execute(new ToolCall("c1", "write_file",
                new JSONObject().put("path", "neu/x.txt").put("content", "Inhalt").toString()), ws, null, null, null, null);
        assertTrue(w.success);
        assertTrue(ws.resolve("neu/x.txt").isFile());

        ToolResult t = ToolRegistry.execute(new ToolCall("c2", "get_workspace_tree", "{}"), ws, null, null, null, null);
        assertTrue(t.success);
        assertTrue(t.output, t.output.contains("x.txt"));
    }

    @Test
    public void executeFindFilesUsesGlobSchemaAndDispatch() throws Exception {
        ws.writeFile(ws.resolve("src/Main.java"), "class Main {}");
        ToolRegistry.APPROVAL = (toolName, summary) -> false;
        ToolResult result = ToolRegistry.execute(new ToolCall("c1", "find_files",
                new JSONObject().put("pattern", "**/*.java").toString()), ws, null, null, null, null);
        assertTrue(result.output, result.success);
        assertTrue(result.output, result.output.contains("src/Main.java"));
    }

    @Test
    public void executeUnknownToolAndBadArgsFail() throws Exception {
        ToolResult unknown = ToolRegistry.execute(new ToolCall("x", "does_not_exist", "{}"), ws, null, null, null, null);
        assertFalse(unknown.success);
        assertTrue(unknown.output, unknown.output.contains("Unbekanntes Tool"));
        ToolResult badArgs = ToolRegistry.execute(new ToolCall("x", "read_file", "kein json"), ws, null, null, null, null);
        assertFalse(badArgs.success);
    }

    @Test
    public void executeTraversalPathFailsInsteadOfThrowing() throws Exception {
        ToolResult r = ToolRegistry.execute(new ToolCall("x", "read_file",
                new JSONObject().put("path", "../outside.txt").toString()), ws, null, null, null, null);
        assertFalse(r.success);
    }

    @Test
    public void executeTaskWithoutRoleOrPromptFails() throws Exception {
        ToolResult r = ToolRegistry.execute(new ToolCall("x", "task",
                new JSONObject().put("role", "explorer").toString()), ws, null, null, null, null);
        assertFalse(r.success);
    }

    // ---------- web_fetch / run_command ----------

    @Test
    public void schemasOfWebFetchAndRunCommandAreWellFormed() throws Exception {
        JSONArray tools = ToolRegistry.schemasJson();
        JSONObject webFetch = null;
        JSONObject runCommand = null;
        for (int i = 0; i < tools.length(); i++) {
            JSONObject fn = tools.getJSONObject(i).getJSONObject("function");
            if ("web_fetch".equals(fn.optString("name"))) webFetch = fn;
            if ("run_command".equals(fn.optString("name"))) runCommand = fn;
        }
        assertNotNull("web_fetch-Schema fehlt", webFetch);
        assertNotNull("run_command-Schema fehlt", runCommand);

        assertEquals("url", webFetch.getJSONObject("parameters").getJSONArray("required").getString(0));
        JSONObject webProps = webFetch.getJSONObject("parameters").getJSONObject("properties");
        assertTrue(webProps.has("url"));
        assertTrue(webProps.has("maxChars"));

        assertEquals("command", runCommand.getJSONObject("parameters").getJSONArray("required").getString(0));
        JSONObject runProps = runCommand.getJSONObject("parameters").getJSONObject("properties");
        assertTrue(runProps.has("command"));
        assertTrue(runProps.has("timeoutMs"));
        assertTrue(runProps.has("cwd"));
    }

    @Test
    public void executeRunCommandBlocklistFailsWithoutApprovalHandler() throws Exception {
        ToolRegistry.APPROVAL = null; // Blocklist greift OHNE Approval-Handler
        ToolResult r = ToolRegistry.execute(new ToolCall("c1", "run_command",
                new JSONObject().put("command", "rm irgendwas.txt").toString()), ws, null, null, null, null);
        assertFalse(r.success);
        assertTrue(r.output, r.output.contains("Blockiert"));
    }

    @Test
    public void approvalRejectBlocksRunCommand() throws Exception {
        ToolRegistry.APPROVAL = (toolName, summary) -> false;
        ToolResult r = ToolRegistry.execute(new ToolCall("c1", "run_command",
                new JSONObject().put("command", "echo sollte-nicht-laufen").toString()), ws, null, null, null, null);
        assertFalse(r.success);
        assertTrue(r.output, r.output.contains("abgelehnt"));
    }

    @Test
    public void approvalAcceptRunsCommandAndSummaryShowsCmd() throws Exception {
        final List<String> seen = new ArrayList<>();
        ToolRegistry.APPROVAL = (toolName, summary) -> { seen.add(summary); return true; };
        ToolResult r = ToolRegistry.execute(new ToolCall("c1", "run_command",
                new JSONObject().put("command", "echo gate-ok").toString()), ws, null, null, null, null);
        assertTrue(r.output, r.success);
        assertTrue(r.output, r.output.startsWith("exit=0"));
        assertTrue(r.output, r.output.contains("gate-ok"));
        assertEquals(1, seen.size());
        assertTrue(seen.get(0), seen.get(0).startsWith("cmd="));
        assertTrue(seen.get(0), seen.get(0).contains("gate-ok"));
    }

    @Test
    public void webFetchIsNotGatedAndValidatesSchemeInDispatch() throws Exception {
        ToolRegistry.APPROVAL = (toolName, summary) -> false; // web_fetch NICHT gated → Handler wird ignoriert
        ToolResult r = ToolRegistry.execute(new ToolCall("c1", "web_fetch",
                new JSONObject().put("url", "file:///etc/passwd").toString()), ws, null, null, null, null);
        assertFalse(r.success);
        assertFalse("web_fetch darf das Approval-Gate nicht durchlaufen", r.output.contains("abgelehnt"));
        assertTrue(r.output, r.output.contains("Nur http/https"));
    }

    // ---------- Custom-Tools (.fullaicontr/tools.json via CustomToolLoader) ----------

    /** Echo-Test-Tool: "echo {text}" mit Pflicht-Param text. */
    private static CustomTool echoTool() {
        return new CustomTool("echo_test", "Gibt den Text zurück", "echo {text}",
                Collections.singletonMap("text", "string"), true);
    }

    @Test
    public void customToolAppearsInSchemas() throws Exception {
        ToolRegistry.setCustomTools(Arrays.asList(new CustomTool("count_lines", "Zählt Zeilen",
                "wc -l {path}", Collections.singletonMap("path", "string"), true)));
        JSONArray tools = ToolRegistry.schemasJson();
        assertEquals("15 eingebaute + 1 Custom", 16, tools.length());
        JSONObject fn = tools.getJSONObject(tools.length() - 1).getJSONObject("function");
        assertEquals("count_lines", fn.optString("name"));
        assertTrue(fn.optString("description"), fn.optString("description").contains("Zählt Zeilen"));
        JSONObject parameters = fn.getJSONObject("parameters");
        assertEquals("object", parameters.optString("type"));
        JSONObject path = parameters.getJSONObject("properties").getJSONObject("path");
        assertEquals("string", path.optString("type"));
        assertEquals("path", parameters.getJSONArray("required").getString(0));
    }

    @Test
    public void customToolWithoutParamsHasSchemaWithoutRequired() throws Exception {
        ToolRegistry.setCustomTools(Arrays.asList(
                new CustomTool("no_args", "ohne Parameter", "date", Collections.<String, String>emptyMap(), true)));
        JSONArray tools = ToolRegistry.schemasJson();
        JSONObject fn = tools.getJSONObject(tools.length() - 1).getJSONObject("function");
        assertEquals("no_args", fn.optString("name"));
        assertFalse("kein required bei leerer params-Map", fn.getJSONObject("parameters").has("required"));
    }

    @Test
    public void customToolIsAlwaysGatedAndRejectWorks() throws Exception {
        ToolRegistry.setCustomTools(Arrays.asList(echoTool()));
        ToolRegistry.APPROVAL = (toolName, summary) -> false;
        ToolResult r = ToolRegistry.execute(new ToolCall("c1", "echo_test",
                new JSONObject().put("text", "hallo").toString()), ws, null, null, null, null);
        assertFalse(r.success);
        assertTrue(r.output, r.output.contains("abgelehnt"));
    }

    @Test
    public void customToolGatedEvenIfToolFlagFalse() throws Exception {
        // gated=false in tools.json zählt NICHT: Custom-Tools sind pauschal gated
        ToolRegistry.setCustomTools(Arrays.asList(new CustomTool("echo_free", "x", "echo {text}",
                Collections.singletonMap("text", "string"), false)));
        ToolRegistry.APPROVAL = (toolName, summary) -> false;
        ToolResult r = ToolRegistry.execute(new ToolCall("c1", "echo_free",
                new JSONObject().put("text", "hi").toString()), ws, null, null, null, null);
        assertFalse(r.success);
        assertTrue(r.output, r.output.contains("abgelehnt"));
    }

    @Test
    public void customToolExecutesThroughRunToolsWithSubstitution() throws Exception {
        ToolRegistry.setCustomTools(Arrays.asList(echoTool()));
        ToolRegistry.APPROVAL = null; // Auto-Approve
        ToolResult r = ToolRegistry.execute(new ToolCall("c1", "echo_test",
                new JSONObject().put("text", "hallo").toString()), ws, null, null, null, null);
        assertTrue(r.output, r.success);
        assertTrue(r.output, r.output.startsWith("exit=0"));
        assertTrue("substituierter Text in der Ausgabe", r.output.contains("hallo"));
    }

    @Test
    public void customToolMissingParamFailsCleanlyBeforeExecution() throws Exception {
        ToolRegistry.setCustomTools(Arrays.asList(echoTool()));
        ToolResult r = ToolRegistry.execute(new ToolCall("c1", "echo_test", "{}"), ws, null, null, null, null);
        assertFalse(r.success);
        assertTrue(r.output, r.output.contains("echo_test"));
        assertTrue(r.output, r.output.contains("text"));
    }

    @Test
    public void customToolApprovalSummaryShowsSubstitutedCommand() throws Exception {
        ToolRegistry.setCustomTools(Arrays.asList(echoTool()));
        final List<String> seen = new ArrayList<>();
        ToolRegistry.APPROVAL = (toolName, summary) -> { seen.add(summary); return true; };
        ToolResult r = ToolRegistry.execute(new ToolCall("c1", "echo_test",
                new JSONObject().put("text", "gate-view").toString()), ws, null, null, null, null);
        assertTrue(r.output, r.success);
        assertEquals(1, seen.size());
        assertTrue(seen.get(0), seen.get(0).startsWith("cmd="));
        assertTrue(seen.get(0), seen.get(0).contains("echo gate-view"));
    }

    @Test
    public void customToolApprovalSummaryFallsBackWhenSubstitutionFails() throws Exception {
        ToolRegistry.setCustomTools(Arrays.asList(echoTool()));
        final List<String> seen = new ArrayList<>();
        ToolRegistry.APPROVAL = (toolName, summary) -> { seen.add(summary); return false; };
        ToolResult r = ToolRegistry.execute(new ToolCall("c1", "echo_test", "{}"), ws, null, null, null, null);
        assertFalse(r.success);
        assertEquals(1, seen.size());
        assertTrue("Fallback auf argsJson", seen.get(0).contains("{}"));
    }

    @Test
    public void customToolUnderliesRunCommandBlocklist() throws Exception {
        // Custom-Tools laufen über RunTools: destruktive Befehle bleiben blockiert
        ToolRegistry.setCustomTools(Arrays.asList(new CustomTool("remove_it", "x", "rm {path}",
                Collections.singletonMap("path", "string"), true)));
        ToolRegistry.APPROVAL = (toolName, summary) -> true; // sogar mit Freigabe
        ToolResult r = ToolRegistry.execute(new ToolCall("c1", "remove_it",
                new JSONObject().put("path", "wichtig.txt").toString()), ws, null, null, null, null);
        assertFalse(r.success);
        assertTrue(r.output, r.output.contains("Blockiert"));
    }

    @Test
    public void unknownToolStillFailsWhenNoCustomMatches() throws Exception {
        ToolRegistry.setCustomTools(Arrays.asList(echoTool()));
        ToolResult r = ToolRegistry.execute(new ToolCall("x", "does_not_exist", "{}"), ws, null, null, null, null);
        assertFalse(r.success);
        assertTrue(r.output, r.output.contains("Unbekanntes Tool"));
    }

    @Test
    public void customToolLoaderEndToEndViaWorkspaceFile() throws Exception {
        File dir = new File(ws.getRoot(), ".fullaicontr");
        assertTrue(dir.mkdirs() || dir.isDirectory());
        ws.writeFile(new File(dir, "tools.json"),
                "{\"tools\":[{\"name\":\"count_lines\",\"description\":\"Zählt Zeilen\","
                        + "\"command\":\"wc -l {path}\",\"params\":{\"path\":\"string\"},\"gated\":true}]}");
        ToolRegistry.setCustomTools(com.fullaicontr.tools.CustomToolLoader.load(ws));
        assertEquals(16, ToolRegistry.schemasJson().length());
        ToolRegistry.APPROVAL = (toolName, summary) -> true;
        ws.writeFile(ws.resolve("zahlen.txt"), "eins\nzwei\n");
        ToolResult r = ToolRegistry.execute(new ToolCall("c1", "count_lines",
                new JSONObject().put("path", "zahlen.txt").toString()), ws, null, null, null, null);
        assertTrue(r.output, r.success);
        assertTrue(r.output, r.output.contains("zahlen.txt"));
    }
}
