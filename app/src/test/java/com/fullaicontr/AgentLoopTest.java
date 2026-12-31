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
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import static org.junit.Assert.*;

/** AgentLoop mit Fake-Engine: Tool-Ausführung, maxIter-Abbruch, _error-Pfad, Stop über CANCELLED. */
public class AgentLoopTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private Workspace ws;
    private RecordingListener listener;

    /** Fake-Engine: liefert vorbereitete Responses (letzte wird bei Erschöpfung wiederholt). */
    private static class FakeEngine implements Engine {
        private final List<Resp> suppliers;
        private final String protocol;
        JSONArray lastMessages;
        JSONArray lastTools;
        int firstCallMessages = -1;   // Nachrichtenzahl beim ERSTEN call (Array wird später mutiert)
        int calls = 0;

        FakeEngine(String protocol, Resp... suppliers) {
            this.protocol = protocol;
            this.suppliers = Arrays.asList(suppliers);
        }

        @Override
        public JSONObject call(JSONArray messages, JSONArray tools) {
            if (firstCallMessages < 0) firstCallMessages = messages.length();
            lastMessages = messages;
            lastTools = tools;
            calls++;
            try {
                return suppliers.get(Math.min(calls - 1, suppliers.size() - 1)).get();
            } catch (Exception e) { throw new RuntimeException(e); }
        }

        @Override
        public String protocol() { return protocol; }
    }

    /** Supplier-Variante mit throws, damit die Response-Bauer JSONException werfen dürfen. */
    private interface Resp { JSONObject get() throws Exception; }

    private static class RecordingListener implements AgentLoop.Listener {
        final List<ToolCall> toolCalls = new ArrayList<>();
        final List<ToolResult> toolResults = new ArrayList<>();
        final List<String> done = new ArrayList<>();
        final List<String> errors = new ArrayList<>();
        int doneToolCount = -1;
        int doneIterations = -1;

        @Override public void onToolCall(ToolCall c) { toolCalls.add(c); }
        @Override public void onToolResult(ToolCall c, ToolResult r) { toolResults.add(r); }
        @Override public void onDone(String finalText, int toolCalls, int iterations) {
            done.add(finalText);
            doneToolCount = toolCalls;
            doneIterations = iterations;
        }
        @Override public void onError(String msg) { errors.add(msg); }
    }

    @Before
    public void setUp() throws Exception {
        ws = new Workspace(tmp.getRoot());
        listener = new RecordingListener();
        AgentLoop.CANCELLED = false;
        ToolRegistry.APPROVAL = null;   // Isolation: kein Gate aus anderen Tests
    }

    private static Resp openAiToolCall(String id, String name, JSONObject args) {
        return () -> safe(() -> new JSONObject().put("choices", new JSONArray().put(new JSONObject()
                .put("message", new JSONObject()
                        .put("tool_calls", new JSONArray().put(new JSONObject()
                                .put("id", id).put("type", "function")
                                .put("function", new JSONObject().put("name", name)
                                        .put("arguments", args.toString()))))))));
    }

    private static Resp openAiText(String text) {
        return () -> safe(() -> new JSONObject().put("choices", new JSONArray().put(new JSONObject()
                .put("message", new JSONObject().put("content", text)))));
    }

    private static Resp errorBody(String msg) {
        return () -> safe(() -> new JSONObject().put("_error", msg));
    }

    private static JSONObject safe(SupplierThrows s) {
        try { return s.get(); } catch (Exception e) { throw new RuntimeException(e); }
    }

    private interface SupplierThrows { JSONObject get() throws Exception; }

    // ---------- Happy-Path ----------

    @Test
    public void loopExecutesToolCallThenFinishes() throws Exception {
        ws.writeFile(ws.resolve("existing.txt"), "alt");   // Workspace nicht leer

        FakeEngine engine = new FakeEngine("openai",
                openAiToolCall("c1", "write_file",
                        new JSONObject().put("path", "hello.txt").put("content", "Hallo Welt")),
                openAiText("Fertig! Datei geschrieben."));
        new AgentLoop(engine, ws, new AgentConfig().withMaxIter(5), null, null, listener)
                .run(new ArrayList<ChatMessage>(), "Schreibe hello.txt");

        assertEquals(1, listener.toolCalls.size());
        assertEquals("write_file", listener.toolCalls.get(0).name);
        assertEquals(1, listener.toolResults.size());
        assertTrue(listener.toolResults.get(0).success);
        assertEquals("Fertig! Datei geschrieben.", listener.done.get(0));
        assertTrue(listener.errors.isEmpty());
        assertEquals("Hallo Welt", ws.readFile(ws.resolve("hello.txt")));
        assertEquals(1, listener.doneToolCount);
        assertEquals(2, listener.doneIterations);
        assertEquals(2, engine.calls);
    }

    @Test
    public void loopBuildsCorrectMessagesAndAppendsToolResults() throws Exception {
        List<ChatMessage> history = new ArrayList<>();
        history.add(new ChatMessage(ChatMessage.TYPE_USER, "Vorherige Frage"));
        history.add(new ChatMessage(ChatMessage.TYPE_ASSISTANT, "Vorherige Antwort"));

        FakeEngine engine = new FakeEngine("openai",
                openAiToolCall("c1", "write_file", new JSONObject().put("path", "a.txt").put("content", "x")),
                openAiText("ok"));
        new AgentLoop(engine, ws, new AgentConfig(), null, null, listener).run(history, "Neue Aufgabe");

        // Erster Aufruf: [system, user, assistant, user] – count aus dem Snapshot des 1. calls
        assertEquals(4, engine.firstCallMessages);
        JSONObject system = engine.lastMessages.getJSONObject(0);
        assertEquals("system", system.optString("role"));
        assertTrue(system.optString("content").contains(AgentLoop.BASIS_SYSTEMPROMPT));
        assertTrue(system.optString("content").contains("Workspace:"));
        assertEquals("user", engine.lastMessages.getJSONObject(1).optString("role"));
        assertEquals("Vorherige Frage", engine.lastMessages.getJSONObject(1).optString("content"));
        assertEquals("assistant", engine.lastMessages.getJSONObject(2).optString("role"));
        assertEquals("Neue Aufgabe", engine.lastMessages.getJSONObject(3).optString("content"));

        // Tool-Schemata wurden mitgeschickt
        assertEquals(14, engine.lastTools.length());

        // Zweiter Aufruf: assistant(tool_calls) + tool-Ergebnis wurden angehängt -> 6 Nachrichten
        assertEquals(6, engine.lastMessages.length());
        JSONObject assistant = engine.lastMessages.getJSONObject(4);
        assertEquals("assistant", assistant.optString("role"));
        assertEquals("c1", assistant.getJSONArray("tool_calls").getJSONObject(0).optString("id"));
        JSONObject toolMsg = engine.lastMessages.getJSONObject(5);
        assertEquals("tool", toolMsg.optString("role"));
        assertEquals("c1", toolMsg.optString("tool_call_id"));
    }

    // ---------- maxIter ----------

    @Test
    public void maxIterReachedYieldsHintInsteadOfFinalText() throws Exception {
        ws.writeFile(ws.resolve("existing.txt"), "x");
        FakeEngine engine = new FakeEngine("openai",
                openAiToolCall("c", "read_file", new JSONObject().put("path", "existing.txt")));
        new AgentLoop(engine, ws, new AgentConfig().withMaxIter(3), null, null, listener)
                .run(new ArrayList<ChatMessage>(), "Dauer-Aufgabe");

        assertEquals(3, engine.calls);
        assertEquals(1, listener.done.size());
        assertTrue(listener.done.get(0), listener.done.get(0).contains("Maximale Iterationen"));
        assertTrue(listener.errors.isEmpty());
        assertEquals(3, listener.doneIterations);
    }

    // ---------- Fehler ----------

    @Test
    public void errorBodyTriggersOnError() throws Exception {
        FakeEngine engine = new FakeEngine("openai", errorBody("HTTP 500: kaputt"));
        new AgentLoop(engine, ws, new AgentConfig(), null, null, listener)
                .run(new ArrayList<ChatMessage>(), "beliebig");

        assertEquals(1, listener.errors.size());
        assertTrue(listener.errors.get(0), listener.errors.get(0).contains("HTTP 500"));
        assertTrue(listener.done.isEmpty());
    }

    @Test
    public void emptyFinalTextTriggersOnError() throws Exception {
        FakeEngine engine = new FakeEngine("openai", openAiText("   "));
        new AgentLoop(engine, ws, new AgentConfig(), null, null, listener)
                .run(new ArrayList<ChatMessage>(), "beliebig");
        assertEquals(1, listener.errors.size());
        assertTrue(listener.errors.get(0), listener.errors.get(0).contains("keinen Text"));
    }

    @Test
    public void disabledToolsRejectToolCallsWithoutExecutingThem() throws Exception {
        FakeEngine engine = new FakeEngine("openai",
                openAiToolCall("c1", "write_file",
                        new JSONObject().put("path", "blocked.txt").put("content", "must not exist")));

        new AgentLoop(engine, ws, new AgentConfig().withAllowTools(false), null, null, listener)
                .run(new ArrayList<ChatMessage>(), "Nur antworten");

        assertEquals(1, listener.errors.size());
        assertTrue(listener.errors.get(0).contains("Tools deaktiviert"));
        assertTrue(listener.toolCalls.isEmpty());
        assertFalse(ws.resolve("blocked.txt").exists());
        assertNull(engine.lastTools);
    }

    @Test
    public void nullConfigDisablesToolsByDefault() throws Exception {
        FakeEngine engine = new FakeEngine("openai", openAiText("Antwort"));

        new AgentLoop(engine, ws, null, null, null, listener)
                .run(new ArrayList<ChatMessage>(), "Frage");

        assertEquals(1, listener.done.size());
        assertEquals("Antwort", listener.done.get(0));
        assertNull(engine.lastTools);
    }

    // ---------- Abbruch ----------

    @Test
    public void cancelDuringEngineCallStopsLoopGracefully() throws Exception {
        FakeEngine engine = new FakeEngine("openai", () -> {
            AgentLoop.CANCELLED = true;   // simuliert Stop-Button während der Anfrage
            return openAiToolCall("c1", "write_file", new JSONObject().put("path", "x.txt").put("content", "x")).get();
        });
        new AgentLoop(engine, ws, new AgentConfig().withMaxIter(5), null, null, listener)
                .run(new ArrayList<ChatMessage>(), "Aufgabe");

        assertEquals(1, listener.done.size());
        assertEquals("(Abgebrochen)", listener.done.get(0));
        assertFalse(AgentLoop.CANCELLED);   // Flag wurde sauber zurückgesetzt
        assertEquals(0, listener.toolCalls.size());
    }

    @Test
    public void historyErrorsAndToolMessagesAreSkipped() throws Exception {
        FakeEngine engine = new FakeEngine("openai", openAiText("Antwort"));
        List<ChatMessage> history = new ArrayList<>();
        history.add(new ChatMessage(ChatMessage.TYPE_SYSTEM, "sys"));
        history.add(new ChatMessage(ChatMessage.TYPE_ASSISTANT, "kaputt", true));
        ChatMessage tool = new ChatMessage(ChatMessage.TYPE_TOOL, "sollte übersprungen werden");
        tool.toolName = "write_file";
        history.add(tool);
        history.add(new ChatMessage(ChatMessage.TYPE_USER, "echte Frage"));

        new AgentLoop(engine, ws, new AgentConfig(), null, null, listener).run(history, "weiter");
        // [system, user("echte Frage"), user("weiter")]
        assertEquals(3, engine.lastMessages.length());
        assertEquals("echte Frage", engine.lastMessages.getJSONObject(1).optString("content"));
    }

    // ---------- Parallele task-Calls (Feature: Claude-Code-Stil) ----------

    private static JSONObject openAiTextJson(String text) {
        return safe(() -> new JSONObject().put("choices", new JSONArray().put(new JSONObject()
                .put("message", new JSONObject().put("content", text)))));
    }

    /**
     * Deterministische Engine für den Parallel-Test: Subagent-Calls (Systemprompt enthält
     * "Subagent", genau 2 Nachrichten) antworten je nach Prompt-Inhalt ("A" → INNER-A,
     * "B" → INNER-B) – deshalb ist die Antwort unabhängig von der (parallelen) Aufruf-
     * reihenfolge. Der äußere Loop bekommt beim 1. Call zwei task-Calls, danach "OUTER".
     */
    private static class TaskDispatchEngine implements Engine {
        private final JSONObject firstOuter;
        int outerCalls = 0;
        int innerCalls = 0;
        JSONArray lastOuterMessages;
        final java.util.List<String> innerTexts = java.util.Collections.synchronizedList(new ArrayList<String>());

        TaskDispatchEngine(JSONObject firstOuter) { this.firstOuter = firstOuter; }

        @Override public synchronized JSONObject call(JSONArray messages, JSONArray tools) {
            try {
                String sys = messages.getJSONObject(0).optString("content");
                if (messages.length() == 2 && sys.contains("Subagent.")) {
                    String prompt = messages.getJSONObject(1).optString("content");
                    String text = prompt.contains("A") ? "INNER-A" : "INNER-B";
                    innerTexts.add(text);
                    innerCalls++;
                    return openAiTextJson(text);
                }
                outerCalls++;
                lastOuterMessages = messages;
                return outerCalls == 1 ? firstOuter : openAiTextJson("OUTER");
            } catch (Exception e) { throw new RuntimeException(e); }
        }

        @Override public String protocol() { return "openai"; }
    }

    @Test
    public void parallelTaskCallsRunAndResultsInOrder() throws Exception {
        ws.writeFile(ws.resolve("existing.txt"), "x");   // Workspace nicht leer
        JSONObject argsA = new JSONObject().put("role", "explorer").put("prompt", "Recherchiere A");
        JSONObject argsB = new JSONObject().put("role", "explorer").put("prompt", "Recherchiere B");
        // Erste Antwort enthält ZWEI task-Calls (ids n1/n2, unterschiedliche Prompts)
        JSONObject twoCalls = safe(() -> new JSONObject().put("choices", new JSONArray().put(new JSONObject()
                .put("message", new JSONObject()
                        .put("tool_calls", new JSONArray()
                                .put(new JSONObject().put("id", "n1").put("type", "function")
                                        .put("function", new JSONObject().put("name", "task")
                                                .put("arguments", argsA.toString())))
                                .put(new JSONObject().put("id", "n2").put("type", "function")
                                        .put("function", new JSONObject().put("name", "task")
                                                .put("arguments", argsB.toString()))))))));
        TaskDispatchEngine engine = new TaskDispatchEngine(twoCalls);

        new AgentLoop(engine, ws, new AgentConfig().withMaxIter(5), null, null, listener)
                .run(new ArrayList<ChatMessage>(), "Zwei Recherchen parallel");

        // Finaltext vom äußeren Loop
        assertEquals(1, listener.done.size());
        assertEquals("OUTER", listener.done.get(0));
        assertTrue(listener.errors.isEmpty());
        assertEquals(2, listener.doneToolCount);
        assertEquals(2, listener.doneIterations);

        // Beide Subagent-Runs lieferten INNER-A und INNER-B (Reihenfolge der Threads egal)
        assertEquals(2, engine.innerTexts.size());
        assertTrue(engine.innerTexts.contains("INNER-A"));
        assertTrue(engine.innerTexts.contains("INNER-B"));

        // onToolCall/onToolResult in ORIGINAL-Reihenfolge (n1 vor n2)
        assertEquals(2, listener.toolCalls.size());
        assertEquals("task", listener.toolCalls.get(0).name);
        assertEquals("n1", listener.toolCalls.get(0).id);
        assertEquals("task", listener.toolCalls.get(1).name);
        assertEquals("n2", listener.toolCalls.get(1).id);
        assertEquals(2, listener.toolResults.size());
        assertTrue(listener.toolResults.get(0).success);
        assertTrue(listener.toolResults.get(1).success);
        assertTrue(listener.toolResults.get(0).output, listener.toolResults.get(0).output.contains("INNER-A"));
        assertTrue(listener.toolResults.get(1).output, listener.toolResults.get(1).output.contains("INNER-B"));

        // Protokoll-Correlation: beim 2. äußeren Call müssen die tool-Nachrichten korrekt
        // zugeordnet sein (n1 → INNER-A, n2 → INNER-B) – der Kern der Reihenfolge-Garantie.
        assertEquals(2, engine.outerCalls);
        JSONArray msgs = engine.lastOuterMessages;
        assertEquals(5, msgs.length());   // [system, user, assistant(tool_calls n1,n2), tool(n1), tool(n2)]
        JSONObject assistant = msgs.getJSONObject(2);
        assertEquals("n1", assistant.getJSONArray("tool_calls").getJSONObject(0).optString("id"));
        assertEquals("n2", assistant.getJSONArray("tool_calls").getJSONObject(1).optString("id"));
        JSONObject tool1 = msgs.getJSONObject(3);
        assertEquals("n1", tool1.optString("tool_call_id"));
        assertTrue(tool1.optString("content"), tool1.optString("content").contains("INNER-A"));
        JSONObject tool2 = msgs.getJSONObject(4);
        assertEquals("n2", tool2.optString("tool_call_id"));
        assertTrue(tool2.optString("content"), tool2.optString("content").contains("INNER-B"));
    }

    /** Zwei task-Calls (ids n1/n2) in EINER Modell-Antwort bauen. */
    private static JSONObject twoTaskCalls(String id1, JSONObject a1, String id2, JSONObject a2) {
        return safe(() -> new JSONObject().put("choices", new JSONArray().put(new JSONObject()
                .put("message", new JSONObject()
                        .put("tool_calls", new JSONArray()
                                .put(new JSONObject().put("id", id1).put("type", "function")
                                        .put("function", new JSONObject().put("name", "task")
                                                .put("arguments", a1.toString())))
                                .put(new JSONObject().put("id", id2).put("type", "function")
                                        .put("function", new JSONObject().put("name", "task")
                                                .put("arguments", a2.toString()))))))));
    }

    // ---------- Fehlerbehandlung im Parallel-Batch ----------

    @Test
    public void parallelTaskFailureDoesNotKillIteration() throws Exception {
        ws.writeFile(ws.resolve("existing.txt"), "x");
        JSONObject argsA = new JSONObject().put("role", "explorer").put("prompt", "Explo-A");
        JSONObject argsB = new JSONObject().put("role", "explorer").put("prompt", "Explo-B");
        // Subagent-Call mit Prompt "Explo-A" wirft einen Error (kein Exception – umgeht
        // die catch(Exception)-Handler in runTask/ToolRegistry und landet so bei f.get());
        // "Explo-B" antwortet normal. Äußere Calls: 2 task-Calls, dann "OUTER".
        Engine engine = new Engine() {
            int outerCalls = 0;
            @Override public synchronized JSONObject call(JSONArray messages, JSONArray tools) {
                try {
                    String sys = messages.getJSONObject(0).optString("content");
                    if (messages.length() == 2 && sys.contains("Subagent.")) {
                        String prompt = messages.getJSONObject(1).optString("content");
                        if (prompt.contains("Explo-A")) throw new AssertionError("boom");
                        return openAiTextJson("INNER-B");
                    }
                    outerCalls++;
                    return outerCalls == 1 ? twoTaskCalls("n1", argsA, "n2", argsB) : openAiTextJson("OUTER");
                } catch (Exception e) { throw new RuntimeException(e); }
            }
            @Override public String protocol() { return "openai"; }
        };

        new AgentLoop(engine, ws, new AgentConfig().withMaxIter(5), null, null, listener)
                .run(new ArrayList<ChatMessage>(), "Ein Task wirft einen Error");

        // EIN task-Fehler verwirft NICHT die Iteration: kein onError, Loop liefert "OUTER"
        assertTrue(listener.errors.isEmpty());
        assertEquals(1, listener.done.size());
        assertEquals("OUTER", listener.done.get(0));

        // Fehlender Task = isoliertes fail-Ergebnis, der andere läuft normal
        assertEquals(2, listener.toolResults.size());
        assertFalse(listener.toolResults.get(0).success);
        assertTrue(listener.toolResults.get(0).output, listener.toolResults.get(0).output.contains("Task-Fehler"));
        assertTrue(listener.toolResults.get(0).output, listener.toolResults.get(0).output.contains("boom"));
        assertTrue(listener.toolResults.get(1).success);
        assertTrue(listener.toolResults.get(1).output, listener.toolResults.get(1).output.contains("INNER-B"));
    }

    // ---------- Approval-Gate im Parallel-Batch ----------

    @Test
    public void parallelTaskApprovalsAskedOnceUpfront() throws Exception {
        ws.writeFile(ws.resolve("existing.txt"), "x");
        final List<String> approvals = java.util.Collections.synchronizedList(new ArrayList<String>());
        ToolRegistry.APPROVAL = (toolName, summary) -> {
            approvals.add(toolName + "|" + summary);
            return !summary.contains("Recherchiere A");   // A ablehnen, B erlauben
        };
        try {
            JSONObject argsA = new JSONObject().put("role", "explorer").put("prompt", "Recherchiere A");
            JSONObject argsB = new JSONObject().put("role", "explorer").put("prompt", "Recherchiere B");
            TaskDispatchEngine engine = new TaskDispatchEngine(twoTaskCalls("n1", argsA, "n2", argsB));

            new AgentLoop(engine, ws, new AgentConfig().withMaxIter(5), null, null, listener)
                    .run(new ArrayList<ChatMessage>(), "Approval-Batch");

            // GENAU EIN approve() je Call, VORAB sequentiell (kein Race, keine Doppel-Frage
            // im Task-Thread – sonst ständen hier 4 Einträge)
            assertEquals(2, approvals.size());
            assertTrue(approvals.get(0), approvals.get(0).startsWith("task|") && approvals.get(0).contains("Recherchiere A"));
            assertTrue(approvals.get(1), approvals.get(1).startsWith("task|") && approvals.get(1).contains("Recherchiere B"));

            // Abgelehnter Call ohne Ausführung als fail gemeldet, erlaubter liefert INNER-B
            assertEquals(2, listener.toolResults.size());
            assertFalse(listener.toolResults.get(0).success);
            assertTrue(listener.toolResults.get(0).output, listener.toolResults.get(0).output.contains("Vom Nutzer abgelehnt"));
            assertTrue(listener.toolResults.get(1).success);
            assertTrue(listener.toolResults.get(1).output, listener.toolResults.get(1).output.contains("INNER-B"));
            assertFalse(engine.innerTexts.contains("INNER-A"));   // nie ausgeführt

            // Gate-Zustand wurde im finally restauriert
            assertNotNull(ToolRegistry.APPROVAL);
            assertTrue(listener.errors.isEmpty());
        } finally {
            ToolRegistry.APPROVAL = null;
        }
    }

    // ---------- Throwable-Fallback (Thread-Grenzen) ----------

    @Test
    public void throwableInEngineTriggersOnErrorInsteadOfCrash() {
        Engine engine = new Engine() {
            @Override public JSONObject call(JSONArray messages, JSONArray tools) { throw new StackOverflowError(); }
            @Override public String protocol() { return "openai"; }
        };
        // Vor dem Fix würde der Error den run()-Thread töten (App-Death) – jetzt onError:
        new AgentLoop(engine, ws, new AgentConfig(), null, null, listener)
                .run(new ArrayList<ChatMessage>(), "beliebig");

        assertEquals(1, listener.errors.size());
        assertEquals("Interner Fehler (StackOverflowError)", listener.errors.get(0));
        assertTrue(listener.done.isEmpty());
    }
}
