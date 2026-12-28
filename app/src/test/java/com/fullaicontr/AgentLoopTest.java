package com.fullaicontr;

import com.fullaicontr.tools.ToolCall;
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
        assertEquals(8, engine.lastTools.length());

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
}
