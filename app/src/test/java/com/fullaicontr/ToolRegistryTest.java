package com.fullaicontr;

import com.fullaicontr.tools.ToolCall;
import com.fullaicontr.tools.ToolRegistry;
import com.fullaicontr.tools.ToolResult;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.util.List;
import static org.junit.Assert.*;

/** parseToolCalls für alle Protokolle, Schemas wohlgeformt (8 Tools), execute-Dispatch. */
public class ToolRegistryTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private Workspace ws;

    @Before
    public void setUp() throws Exception {
        ws = new Workspace(tmp.getRoot());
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
    public void schemasContainAllEightWellFormedTools() throws Exception {
        JSONArray tools = ToolRegistry.schemasJson();
        assertEquals(8, tools.length());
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
        assertEquals(8, names.size());
        assertTrue(names.contains("list_files"));
        assertTrue(names.contains("read_file"));
        assertTrue(names.contains("write_file"));
        assertTrue(names.contains("edit_file"));
        assertTrue(names.contains("delete_file"));
        assertTrue(names.contains("search_files"));
        assertTrue(names.contains(ToolRegistry.TOOL_TASK));
        assertTrue(names.contains(ToolRegistry.TOOL_TREE));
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
}
