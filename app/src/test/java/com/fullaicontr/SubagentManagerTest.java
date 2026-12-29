package com.fullaicontr;

import com.fullaicontr.tools.ToolCall;
import com.fullaicontr.tools.ToolResult;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.util.Arrays;
import java.util.Collections;
import static org.junit.Assert.*;

/** Rollen-Prompts, Verschachtelungs-Limit (DEPTH), extractFinalText, appendToolResults. */
public class SubagentManagerTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private Workspace ws;

    private static class FakeEngine implements Engine {
        private final java.util.function.Supplier<JSONObject>[] suppliers;
        private final String protocol;
        JSONArray lastMessages;
        int calls = 0;

        @SafeVarargs
        FakeEngine(String protocol, java.util.function.Supplier<JSONObject>... suppliers) {
            this.protocol = protocol;
            this.suppliers = suppliers;
        }

        @Override
        public JSONObject call(JSONArray messages, JSONArray tools) {
            lastMessages = messages;
            calls++;
            return suppliers[Math.min(calls - 1, suppliers.length - 1)].get();
        }

        @Override
        public String protocol() { return protocol; }
    }

    private static JSONObject openAiText(String text) {
        try {
            return new JSONObject().put("choices", new JSONArray().put(new JSONObject()
                    .put("message", new JSONObject().put("content", text))));
        } catch (Exception e) { throw new RuntimeException(e); }
    }

    private static JSONObject openAiError(String msg) {
        try { return new JSONObject().put("_error", msg); } catch (Exception e) { throw new RuntimeException(e); }
    }

    @Before
    public void setUp() throws Exception {
        ws = new Workspace(tmp.getRoot());
        SubagentManager.DEPTH.set(0);
    }

    @After
    public void tearDown() throws Exception {
        SubagentManager.DEPTH.set(0);
    }

    // ---------- Rollen ----------

    @Test
    public void rolePromptsAreNonEmptyAndRoleSpecific() throws Exception {
        String planner = SubagentManager.rolePrompt("planner");
        String explorer = SubagentManager.rolePrompt("explorer");
        String coder = SubagentManager.rolePrompt("coder");
        String reviewer = SubagentManager.rolePrompt("reviewer");
        assertTrue(planner, planner.contains("nummerierte"));
        assertTrue(planner, planner.contains("KEINE Dateien"));
        assertTrue(explorer, explorer.contains("list_files"));
        assertTrue(coder, coder.contains("write_file"));
        assertTrue(reviewer, reviewer.contains("Befunde"));
        // Unbekannte Rolle: kein Crash, generischer Prompt
        assertFalse(SubagentManager.rolePrompt("chef").isEmpty());
        assertFalse(SubagentManager.rolePrompt(null).isEmpty());
    }

    // ---------- Rollen-Prompt-Override (Feature: editierbare Rollen-Prompts) ----------

    @Test
    public void resolveRolePromptCustomWins() {
        assertEquals("mein prompt", SubagentManager.resolveRolePrompt("coder", "mein prompt"));
        assertEquals("Planer-Regeln",
                SubagentManager.resolveRolePrompt("planner", "Planer-Regeln"));
    }

    @Test
    public void resolveRolePromptEmptyOrNullFallsBackToBuiltin() {
        // Leer (oder null) = kein Override → eingebauter Prompt mit bekanntem Stichwort
        String builtin = SubagentManager.resolveRolePrompt("coder", "");
        assertEquals(SubagentManager.rolePrompt("coder"), builtin);
        assertTrue(builtin, builtin.contains("write_file"));
        assertEquals(SubagentManager.rolePrompt("explorer"), SubagentManager.resolveRolePrompt("explorer", null));
        // Whitespace-only gilt ebenfalls als "nicht gesetzt"
        assertEquals(SubagentManager.rolePrompt("reviewer"), SubagentManager.resolveRolePrompt("reviewer", "   "));
        // Unbekannte Rolle: kein Crash, generischer Prompt
        assertFalse(SubagentManager.resolveRolePrompt(null, "").isEmpty());
        assertFalse(SubagentManager.resolveRolePrompt("chef", "").isEmpty());
    }

    @Test
    public void builtinRolePromptsAllNonEmpty() {
        for (String role : new String[]{"planner", "explorer", "coder", "reviewer"}) {
            String p = SubagentManager.rolePrompt(role);
            assertTrue(role, p != null && !p.trim().isEmpty());
            assertEquals("Leerer Override muss den eingebauten Prompt liefern", p,
                    SubagentManager.resolveRolePrompt(role, ""));
        }
    }

    // ---------- Reviewer-Gate (Feature: runReview) ----------

    @Test
    public void runReviewFreesWhenFreigabe() {
        FakeEngine engine = new FakeEngine("openai", () -> openAiText("FREIGABE – alles ok"));
        ToolResult r = SubagentManager.runReview("Schreibe Main.java", engine, null, new AgentConfig(), null, ws);
        assertTrue(r.output, r.success);
        assertTrue(r.output, r.output.contains("FREIGABE"));
        assertEquals(1, engine.calls);
        assertEquals(0, SubagentManager.DEPTH.get().intValue());   // sauber zurückgesetzt
    }

    @Test
    public void runReviewFailsWhenAblehnung() {
        FakeEngine engine = new FakeEngine("openai", () -> openAiText("PROBLEM: NPE möglich\nABLEHNUNG: Bug in Main.java"));
        ToolResult r = SubagentManager.runReview("Schreibe Main.java", engine, null, new AgentConfig(), null, ws);
        assertFalse(r.output, r.success);
        assertTrue(r.output, r.output.contains("Review abgelehnt"));
        assertTrue("Grund muss durchgereicht werden", r.output.contains("Bug in Main.java"));
    }

    /** Fail-closed: ohne explizites FREIGABE (z. B. nur Anmerkungen) bleibt das Gate zu. */
    @Test
    public void runReviewFailsClosedWithoutExplicitFreigabe() {
        FakeEngine engine = new FakeEngine("openai", () -> openAiText("Sieht gut aus, kleine Anmerkung zum Namensstil."));
        ToolResult r = SubagentManager.runReview("Refactor", engine, null, new AgentConfig(), null, ws);
        assertFalse(r.output, r.success);
        assertTrue(r.output, r.output.contains("Review abgelehnt"));
    }

    @Test
    public void runReviewUsesReviewerRolePromptAndSummary() throws Exception {
        FakeEngine engine = new FakeEngine("openai", () -> openAiText("FREIGABE"));
        ToolResult r = SubagentManager.runReview("Änderung an Prefs.java", engine, null, new AgentConfig(), null, ws);
        assertTrue(r.output, r.success);
        JSONArray msgs = engine.lastMessages;
        assertEquals("system", msgs.getJSONObject(0).optString("role"));
        assertTrue("reviewer-Loop muss den Review-Rollen-Prompt tragen",
                msgs.getJSONObject(0).optString("content").contains("Review-Subagent"));
        String user = msgs.getJSONObject(1).optString("content");
        assertTrue(user, user.contains("Prüfe die letzte Änderung/Aufgabe"));
        assertTrue(user, user.contains("Änderung an Prefs.java"));
        assertTrue(user, user.contains("FREIGABE"));   // Antwortformat-Instruktion
    }

    @Test
    public void runReviewTruncatesLongSummaryTo2000Chars() throws Exception {
        StringBuilder big = new StringBuilder();
        for (int i = 0; i < 3000; i++) big.append('x');
        FakeEngine engine = new FakeEngine("openai", () -> openAiText("FREIGABE"));
        ToolResult r = SubagentManager.runReview(big.toString(), engine, null, new AgentConfig(), null, ws);
        assertTrue(r.output, r.success);
        String user = engine.lastMessages.getJSONObject(1).optString("content");
        assertTrue("Summary muss auf 2000 Zeichen gekürzt sein", user.contains("(gekürzt)"));
        assertTrue(user, user.length() < 3000);
    }

    // ---------- Verschachtelungs-Limit ----------

    @Test
    public void depthLimitBlocksNestedTasks() throws Exception {
        SubagentManager.DEPTH.set(2);
        FakeEngine engine = new FakeEngine("openai", () -> openAiText("darf nie gefragt werden"));
        ToolResult r = SubagentManager.runTask("explorer", "x", engine, null, null, null, ws);
        assertFalse(r.success);
        assertTrue(r.output, r.output.contains("zu tief"));
        assertEquals(0, engine.calls);
        assertEquals(2, SubagentManager.DEPTH.get().intValue());   // nicht dekrementiert (nicht inkrementiert)
    }

    @Test
    public void depthIsRestoredAfterRun() throws Exception {
        FakeEngine engine = new FakeEngine("openai", () -> openAiText("Ergebnis"));
        ToolResult r = SubagentManager.runTask("explorer", "Analysiere", engine, null, null, null, ws);
        assertTrue(r.success);
        assertEquals("Ergebnis", r.output);
        assertEquals(0, SubagentManager.DEPTH.get().intValue());
    }

    @Test
    public void siblingTaskAfterNestedTaskKeepsParentDepth() throws Exception {
        // Regression: Der verschachtelte Task (d=1) entfernte die DEPTH-Markierung im finally
        // komplett – ein Geschwister-Task sah danach Tiefe 0 statt 1 (Verschachtelungs-Limit aufweichend).
        java.util.List<Integer> depthsAtEngineCall = new java.util.ArrayList<>();
        FakeEngine engine = new FakeEngine("openai",
                // #1 (aeußerer Subagent, Tiefe 1): delegiert an verschachtelten Task
                () -> { depthsAtEngineCall.add(SubagentManager.DEPTH.get()); return toolCallResp("n1", taskArgs("explorer", "verschachtelt")); },
                // #2 (verschachtelter Task, Tiefe 2): liefert Finaltext
                () -> { depthsAtEngineCall.add(SubagentManager.DEPTH.get()); return openAiText("INNER"); },
                // #3 (aeußerer Subagent wieder, Tiefe 1): startet Geschwister-Task
                () -> { depthsAtEngineCall.add(SubagentManager.DEPTH.get()); return toolCallResp("s1", taskArgs("explorer", "geschwister")); },
                // #4 (Geschwister-Task): MUSS Tiefe 1 sehen (im Kontext des aeuseren Subagents)
                () -> { depthsAtEngineCall.add(SubagentManager.DEPTH.get()); return openAiText("PROBE"); },
                // #5 (aeußerer Subagent): Abschluss
                () -> { depthsAtEngineCall.add(SubagentManager.DEPTH.get()); return openAiText("OUTER"); });
        ToolResult r = SubagentManager.runTask("planner", "top", engine, null, null, null, ws);
        assertTrue(r.success);
        assertTrue(r.output, r.output.contains("OUTER"));
        // Erwartete Tiefen pro Engine-Call: [1, 2, 1, 2, 1]
        //  #1 aeusserer Subagent = 1, #2 verschachtelt = 2, #3 aeusserer wieder = 1,
        //  #4 Geschwister = 2 (BUG vorher: 0 bzw. 1 – remove() loeschte die Eltern-Tiefe), #5 aeusserer = 1
        assertEquals(1, depthsAtEngineCall.get(0).intValue());
        assertEquals(2, depthsAtEngineCall.get(1).intValue());
        assertEquals("Nach verschachteltem Task muss der Eltern-Loop wieder Tiefe 1 sehen",
                1, depthsAtEngineCall.get(2).intValue());
        assertEquals("Geschwister-Task nach verschachteltem Task muss als Tiefe-2-Nested gelten",
                2, depthsAtEngineCall.get(3).intValue());
        assertEquals(1, depthsAtEngineCall.get(4).intValue());
        assertEquals(0, SubagentManager.DEPTH.get().intValue());
    }

    private static JSONObject taskArgs(String role, String prompt) {
        try { return new JSONObject().put("role", role).put("prompt", prompt); }
        catch (Exception e) { throw new RuntimeException(e); }
    }

    // Exakt die getestete Struktur aus AgentLoopTest.openAiToolCall (openai-Format)
    private static JSONObject toolCallResp(String id, JSONObject args) {
        try {
            return new JSONObject().put("choices", new JSONArray().put(new JSONObject()
                    .put("message", new JSONObject()
                            .put("tool_calls", new JSONArray().put(new JSONObject()
                                    .put("id", id).put("type", "function")
                                    .put("function", new JSONObject().put("name", "task")
                                            .put("arguments", args.toString())))))));
        } catch (Exception e) { throw new RuntimeException(e); }
    }

    @Test
    public void nullEngineFailsCleanly() throws Exception {
        ToolResult r = SubagentManager.runTask("explorer", "x", null, null, null, null, ws);
        assertFalse(r.success);
    }

    // ---------- Per-Rolle-Modellwahl (Feature: roleEngines) ----------

    @Test
    public void roleEngineIsPreferredOverDefaultEngine() throws Exception {
        FakeEngine defaultEngine = new FakeEngine("openai", () -> openAiText("DEFAULT-ANTWORT"));
        FakeEngine coderEngine = new FakeEngine("openai", () -> openAiText("CODER-ANTWORT"));
        AgentConfig cfg = new AgentConfig().withRoleEngine("coder", coderEngine);
        // Withers dürfen die bestehende Instanz nicht verändern (immutable)
        assertEquals(1, cfg.roleEngines.size());
        assertSame(coderEngine, cfg.roleEngines.get("coder"));

        ToolResult r = SubagentManager.runTask("coder", "Baue etwas", defaultEngine, null, cfg, null, ws);
        assertTrue(r.success);
        assertTrue(r.output, r.output.contains("CODER-ANTWORT"));
        assertEquals("Rollen-Engine muss genutzt werden", 1, coderEngine.calls);
        assertEquals("Default-Engine darf bei Rollen-Override nicht laufen", 0, defaultEngine.calls);
    }

    @Test
    public void unknownRoleFallsBackToDefaultEngine() throws Exception {
        FakeEngine defaultEngine = new FakeEngine("openai", () -> openAiText("DEFAULT-ANTWORT"));
        FakeEngine coderEngine = new FakeEngine("openai", () -> openAiText("CODER-ANTWORT"));
        AgentConfig cfg = new AgentConfig().withRoleEngine("coder", coderEngine);

        // "reviewer" hat keinen roleEngines-Eintrag → Default-Engine
        ToolResult r = SubagentManager.runTask("reviewer", "Prüfe etwas", defaultEngine, null, cfg, null, ws);
        assertTrue(r.success);
        assertTrue(r.output, r.output.contains("DEFAULT-ANTWORT"));
        assertEquals(0, coderEngine.calls);
        assertEquals(1, defaultEngine.calls);

        // Ohne roleEngines ganz (cfg == null) ebenfalls Default
        ToolResult r2 = SubagentManager.runTask("coder", "Nochwas", defaultEngine, null, null, null, ws);
        assertTrue(r2.success);
        assertTrue(r2.output, r2.output.contains("DEFAULT-ANTWORT"));
        assertEquals(0, coderEngine.calls);
        assertEquals(2, defaultEngine.calls);
    }

    // ---------- eigener Loop ----------

    @Test
    public void runTaskExecutesToolCallsAndReturnsFinalText() throws Exception {
        ws.writeFile(ws.resolve("a.txt"), "x");
        // 1. Antwort: list_files-Call, 2. Antwort: Finaltext
        JSONObject callResp = new JSONObject().put("choices", new JSONArray().put(new JSONObject()
                .put("message", new JSONObject().put("tool_calls", new JSONArray().put(new JSONObject()
                        .put("id", "c1").put("type", "function")
                        .put("function", new JSONObject().put("name", "list_files")
                                .put("arguments", new JSONObject().put("path", ".").toString())))))));
        FakeEngine engine = new FakeEngine("openai", () -> callResp, () -> openAiText("2 Einträge gefunden: a.txt"));

        ToolResult r = SubagentManager.runTask("explorer", "Liste den Workspace", engine, null,
                new AgentConfig(), null, ws);
        assertTrue(r.success);
        assertTrue(r.output, r.output.contains("a.txt"));
        assertEquals(2, engine.calls);
        assertEquals(0, SubagentManager.DEPTH.get().intValue());

        // Systemprompt des Subagenten enthält Rolle + Workspace-Baum; Tool-Ergebnis wurde angehängt
        JSONArray msgs = engine.lastMessages;
        assertEquals("system", msgs.getJSONObject(0).optString("role"));
        assertTrue(msgs.getJSONObject(0).optString("content").contains("Recherche-Subagent"));
        assertTrue(msgs.getJSONObject(0).optString("content").contains("Workspace:"));
        assertEquals("Liste den Workspace", msgs.getJSONObject(1).optString("content"));
        assertEquals("tool", msgs.getJSONObject(3).optString("role"));
    }

    /** FIX: Abbruch-Flag wird am Schleifenkopf geprüft – engine wird höchstens 1× gerufen. */
    @Test
    public void runTaskAbortsWhenCancelledAtLoopHead() throws Exception {
        ws.writeFile(ws.resolve("a.txt"), "x");
        JSONObject callResp = new JSONObject().put("choices", new JSONArray().put(new JSONObject()
                .put("message", new JSONObject().put("tool_calls", new JSONArray().put(new JSONObject()
                        .put("id", "c1").put("type", "function")
                        .put("function", new JSONObject().put("name", "list_files")
                                .put("arguments", new JSONObject().put("path", ".").toString())))))));
        FakeEngine engine = new FakeEngine("openai", () -> {
            AgentLoop.CANCELLED = true;   // erster call setzt das Abbruch-Flag
            return callResp;
        });
        try {
            ToolResult r = SubagentManager.runTask("explorer", "Liste den Workspace", engine, null,
                    new AgentConfig(), null, ws);
            assertFalse(r.success);
            assertEquals("(Abgebrochen)", r.output);
            assertTrue("engine zu oft gerufen: " + engine.calls, engine.calls <= 1);
        } finally {
            AgentLoop.CANCELLED = false;   // Test-Cleanup
        }
    }

    @Test
    public void runTaskErrorBodyFails() throws Exception {
        FakeEngine engine = new FakeEngine("openai", () -> openAiError("HTTP 401"));
        ToolResult r = SubagentManager.runTask("explorer", "x", engine, null, null, null, ws);
        assertFalse(r.success);
        assertTrue(r.output, r.output.contains("HTTP 401"));
    }

    @Test
    public void resultIsCappedAt4000Chars() {
        StringBuilder big = new StringBuilder();
        for (int i = 0; i < 6000; i++) big.append('x');
        FakeEngine engine = new FakeEngine("openai", () -> openAiText(big.toString()));
        ToolResult r = SubagentManager.runTask("explorer", "x", engine, null, null, null, ws);
        assertTrue(r.success);
        assertTrue(r.output.length() <= SubagentManager.MAX_RESULT_CHARS + 20);
    }

    // ---------- extractFinalText ----------

    @Test
    public void extractFinalTextForAllProtocols() throws Exception {
        JSONObject openai = new JSONObject().put("choices", new JSONArray().put(new JSONObject()
                .put("message", new JSONObject().put("content", "OpenAI-Antwort"))));
        assertEquals("OpenAI-Antwort", SubagentManager.extractFinalText("openai", openai));

        JSONObject anthropic = new JSONObject().put("content", new JSONArray()
                .put(new JSONObject().put("type", "text").put("text", "A"))
                .put(new JSONObject().put("type", "tool_use").put("id", "t").put("name", "n").put("input", new JSONObject()))
                .put(new JSONObject().put("type", "text").put("text", "B")));
        assertEquals("AB", SubagentManager.extractFinalText("anthropic", anthropic));

        JSONObject gemini = new JSONObject().put("candidates", new JSONArray().put(new JSONObject()
                .put("content", new JSONObject().put("parts", new JSONArray()
                        .put(new JSONObject().put("text", "Gemini-"))
                        .put(new JSONObject().put("text", "Antwort"))))));
        assertEquals("Gemini-Antwort", SubagentManager.extractFinalText("gemini", gemini));

        assertEquals("Text", SubagentManager.extractFinalText("text", new JSONObject().put("content", "Text")));
        assertEquals("", SubagentManager.extractFinalText("openai", new JSONObject()));
        assertEquals("", SubagentManager.extractFinalText("openai", null));
    }

    // ---------- appendToolResults ----------

    @Test
    public void appendOpenAiProducesToolMessagesWithCallIds() throws Exception {
        JSONArray messages = new JSONArray().put(new JSONObject().put("role", "user").put("content", "hi"));
        ToolCall call = new ToolCall("c9", "read_file", new JSONObject().put("path", "a.txt").toString());
        ToolResult result = ToolResult.ok("1→x");

        JSONArray out = SubagentManager.appendToolResults("openai", messages, Collections.singletonList(call),
                Collections.singletonList(result));
        assertSame(messages, out);
        assertEquals(3, out.length());

        JSONObject assistant = out.getJSONObject(1);
        assertEquals("assistant", assistant.optString("role"));
        assertEquals("c9", assistant.getJSONArray("tool_calls").getJSONObject(0).optString("id"));
        assertEquals("function", assistant.getJSONArray("tool_calls").getJSONObject(0).optString("type"));
        assertEquals("read_file", assistant.getJSONArray("tool_calls").getJSONObject(0)
                .getJSONObject("function").optString("name"));

        JSONObject toolMsg = out.getJSONObject(2);
        assertEquals("tool", toolMsg.optString("role"));
        assertEquals("c9", toolMsg.optString("tool_call_id"));
        assertTrue(toolMsg.optString("content").contains("1→x"));
    }

    @Test
    public void appendAnthropicProducesToolResultBlocks() throws Exception {
        JSONArray messages = new JSONArray();
        ToolCall call = new ToolCall("tu1", "list_files", "{}");
        JSONArray out = SubagentManager.appendToolResults("anthropic", messages,
                Collections.singletonList(call), Collections.singletonList(ToolResult.ok("a.txt")));
        JSONObject assistant = out.getJSONObject(0);
        assertEquals("assistant", assistant.optString("role"));
        assertEquals("tool_use", assistant.getJSONArray("content").getJSONObject(0).optString("type"));
        JSONObject user = out.getJSONObject(1);
        assertEquals("user", user.optString("role"));
        assertEquals("tool_result", user.getJSONArray("content").getJSONObject(0).optString("type"));
        assertEquals("tu1", user.getJSONArray("content").getJSONObject(0).optString("tool_use_id"));
    }

    @Test
    public void appendGeminiProducesFunctionResponseParts() throws Exception {
        JSONArray messages = new JSONArray();
        ToolCall call = new ToolCall("g0", "list_files", new JSONObject().put("path", ".").toString());
        JSONArray out = SubagentManager.appendToolResults("gemini", messages,
                Collections.singletonList(call), Collections.singletonList(ToolResult.ok("a.txt")));
        JSONObject model = out.getJSONObject(0);
        assertEquals("model", model.optString("role"));
        assertEquals("list_files", model.getJSONArray("parts").getJSONObject(0)
                .getJSONObject("functionCall").optString("name"));
        JSONObject user = out.getJSONObject(1);
        assertEquals("user", user.optString("role"));
        assertEquals("list_files", user.getJSONArray("parts").getJSONObject(0)
                .getJSONObject("functionResponse").optString("name"));
        assertEquals("a.txt", user.getJSONArray("parts").getJSONObject(0)
                .getJSONObject("functionResponse").getJSONObject("response").optString("result"));
    }

    @Test
    public void appendTextProducesFenceAndToolResultsBlock() throws Exception {
        JSONArray messages = new JSONArray();
        ToolCall call = new ToolCall("t0", "read_file", "{}");
        JSONArray out = SubagentManager.appendToolResults("text", messages,
                Collections.singletonList(call), Collections.singletonList(ToolResult.ok("inhalt")));
        assertTrue(out.getJSONObject(0).optString("content").startsWith("```json"));
        String userContent = out.getJSONObject(1).optString("content");
        assertTrue(userContent, userContent.startsWith("TOOL RESULTS:"));
        assertTrue(userContent, userContent.contains("read_file"));
        assertTrue(userContent, userContent.contains("inhalt"));
    }

    @Test
    public void appendDiffIsIncludedInToolContent() throws Exception {
        JSONArray messages = new JSONArray();
        ToolCall call = new ToolCall("c1", "write_file", "{}");
        ToolResult result = ToolResult.ok("Geschrieben: f.txt (+1 −1)", "--- a/f.txt\n+++ b/f.txt\n@@ -1 +1 @@\n-a\n+b");
        JSONArray out = SubagentManager.appendToolResults("openai", messages,
                Collections.singletonList(call), Collections.singletonList(result));
        assertTrue(out.getJSONObject(1).optString("content").contains("--- a/f.txt"));
    }
}
