package com.fullaicontr;

import org.json.JSONArray;
import org.json.JSONObject;
import com.fullaicontr.tools.ToolCall;
import com.fullaicontr.tools.ToolRegistry;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import static org.junit.Assert.*;

/**
 * Agent-SSE für Anthropic + Gemini (Live-Streaming, Fortsetzung der openai-SSE-Serie):
 * readAnthropicAgentSse/readGeminiAgentSse konsumieren zeilenweise data:-Payloads und
 * liefern ein synthetisches Response-JSON im jeweiligen NON-Streaming-Normalformat –
 * kompatibel zu ToolRegistry.parseToolCalls und SubagentManager.extractFinalText.
 */
public class AgentSseProtocolTest {

    @Before
    public void sinkOn() {
        // Streams laufen nur mit aktivem Sink (Stop = alle Sinks null); leerer Consumer = "running"
        ApiClient.TEXT_CHUNK = s -> { };
        ApiClient.SUB_TEXT_CHUNK = null;
    }

    @After
    public void sinkOff() {
        ApiClient.TEXT_CHUNK = null;
        ApiClient.SUB_TEXT_CHUNK = null;
    }

    private static StringReader sse(String... lines) {
        StringBuilder sb = new StringBuilder();
        for (String l : lines) sb.append(l).append('\n');
        return new StringReader(sb.toString());
    }

    // =====================================================================================
    // Anthropic: content_block_delta (text_delta / input_json_delta), content_block_start
    // =====================================================================================

    @Test
    public void anthropicTextDeltasAccumulate() throws Exception {
        JSONObject resp = ApiClient.readAnthropicAgentSse(sse(
                "event: message_start",
                "data: {\"type\":\"message_start\",\"message\":{\"role\":\"assistant\"}}",
                "",
                "event: content_block_start",
                "data: {\"type\":\"content_block_start\",\"index\":0,\"content_block\":{\"type\":\"text\",\"text\":\"\"}}",
                "data: {\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"text_delta\",\"text\":\"Hallo \"}}",
                "data: {\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"text_delta\",\"text\":\"Welt\"}}",
                "data: {\"type\":\"content_block_stop\",\"index\":0}",
                "data: {\"type\":\"message_stop\"}"));
        JSONArray content = resp.getJSONArray("content");
        assertEquals(1, content.length());
        assertEquals("text", content.getJSONObject(0).getString("type"));
        assertEquals("Hallo Welt", content.getJSONObject(0).getString("text"));
        assertEquals("Hallo Welt", SubagentManager.extractFinalText("anthropic", resp));
        assertTrue(ToolRegistry.parseToolCalls("anthropic", resp).isEmpty());
    }

    @Test
    public void anthropicToolUseJsonDeltasMerge() throws Exception {
        JSONObject resp = ApiClient.readAnthropicAgentSse(sse(
                "data: {\"type\":\"content_block_start\",\"index\":1,\"content_block\":{\"type\":\"tool_use\",\"id\":\"toolu_01\",\"name\":\"read_file\"}}",
                "data: {\"type\":\"content_block_delta\",\"index\":1,\"delta\":{\"type\":\"input_json_delta\",\"partial_json\":\"{\\\"pa\"}}",
                "data: {\"type\":\"content_block_delta\",\"index\":1,\"delta\":{\"type\":\"input_json_delta\",\"partial_json\":\"th\\\": \\\"src/A.java\\\"}\"}}",
                "data: {\"type\":\"content_block_stop\",\"index\":1}",
                "data: {\"type\":\"message_stop\"}"));
        List<ToolCall> calls = ToolRegistry.parseToolCalls("anthropic", resp);
        assertEquals(1, calls.size());
        assertEquals("read_file", calls.get(0).name);
        assertEquals("toolu_01", calls.get(0).id);
        assertEquals(new JSONObject("{\"path\":\"src/A.java\"}").toString(),
                new JSONObject(calls.get(0).argsJson).toString());
    }

    @Test
    public void anthropicTextAndToolMixedKeepOrder() throws Exception {
        JSONObject resp = ApiClient.readAnthropicAgentSse(sse(
                "data: {\"type\":\"content_block_start\",\"index\":0,\"content_block\":{\"type\":\"text\",\"text\":\"\"}}",
                "data: {\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"text_delta\",\"text\":\"Ich lese die Datei.\"}}",
                "data: {\"type\":\"content_block_start\",\"index\":1,\"content_block\":{\"type\":\"tool_use\",\"id\":\"toolu_02\",\"name\":\"list_files\"}}",
                "data: {\"type\":\"content_block_delta\",\"index\":1,\"delta\":{\"type\":\"input_json_delta\",\"partial_json\":\"{\\\"path\\\":\\\".\\\"}\"}}",
                "data: {\"type\":\"message_stop\"}"));
        JSONArray content = resp.getJSONArray("content");
        assertEquals(2, content.length());
        assertEquals("text", content.getJSONObject(0).getString("type"));
        assertEquals("tool_use", content.getJSONObject(1).getString("type"));
        assertEquals("Ich lese die Datei.", SubagentManager.extractFinalText("anthropic", resp));
        List<ToolCall> calls = ToolRegistry.parseToolCalls("anthropic", resp);
        assertEquals(1, calls.size());
        assertEquals("list_files", calls.get(0).name);
    }

    @Test
    public void anthropicIgnoresUnknownEventsAndBrokenLines() throws Exception {
        JSONObject resp = ApiClient.readAnthropicAgentSse(sse(
                "event: ping",
                "data: {\"type\":\"ping\"}",
                "data: kaputtes json",
                "data: {\"type\":\"message_delta\",\"delta\":{\"stop_reason\":\"end_turn\"}}",
                "data: {\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"text_delta\",\"text\":\"ok\"}}",
                "data: {\"type\":\"message_stop\"}"));
        assertEquals("ok", SubagentManager.extractFinalText("anthropic", resp));
        assertEquals("end_turn", resp.optString("stop_reason", ""));
    }

    @Test
    public void anthropicEmptyStreamYieldsEmptyContent() throws Exception {
        JSONObject resp = ApiClient.readAnthropicAgentSse(sse(
                "data: {\"type\":\"message_start\",\"message\":{}}",
                "data: {\"type\":\"message_stop\"}"));
        assertEquals("", SubagentManager.extractFinalText("anthropic", resp));
        assertTrue(ToolRegistry.parseToolCalls("anthropic", resp).isEmpty());
    }

    @Test
    public void anthropicBrokenToolJsonGivesEmptyInput() throws Exception {
        // partial_json-Fragmente, die kein gültiges JSON ergeben -> input = {} (kein Crash)
        JSONObject resp = ApiClient.readAnthropicAgentSse(sse(
                "data: {\"type\":\"content_block_start\",\"index\":0,\"content_block\":{\"type\":\"tool_use\",\"id\":\"t\",\"name\":\"search_files\"}}",
                "data: {\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"input_json_delta\",\"partial_json\":\"{kaputt\"}}"));
        List<ToolCall> calls = ToolRegistry.parseToolCalls("anthropic", resp);
        assertEquals(1, calls.size());
        assertEquals("{}", new JSONObject(calls.get(0).argsJson).toString());
    }

    @Test
    public void anthropicStopBreaksStreamGracefully() throws Exception {
        // Stop nach dem ersten Delta (Sink wird null) -> bisheriger Stand, kein Crash
        List<String> seen = new ArrayList<>();
        ApiClient.TEXT_CHUNK = s -> {
            seen.add(s);
            ApiClient.TEXT_CHUNK = null;   // simuliert Stop
        };
        JSONObject resp = ApiClient.readAnthropicAgentSse(sse(
                "data: {\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"text_delta\",\"text\":\"Erster\"}}",
                "data: {\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"text_delta\",\"text\":\" Zweiter\"}}"));
        assertEquals("Erster", SubagentManager.extractFinalText("anthropic", resp));
    }

    // =====================================================================================
    // Gemini: streamGenerateContent?alt=sse – Chunks mit candidates[0].content.parts
    // =====================================================================================

    @Test
    public void geminiTextPartsAccumulate() throws Exception {
        JSONObject resp = ApiClient.readGeminiAgentSse(sse(
                "data: {\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"Hallo \"}]}}]}",
                "data: {\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"Welt\"}]}}]}",
                "data: {\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"!\"}]}}]}"));
        assertEquals("Hallo Welt!", SubagentManager.extractFinalText("gemini", resp));
        assertTrue(ToolRegistry.parseToolCalls("gemini", resp).isEmpty());
    }

    @Test
    public void geminiFunctionCallPartCollected() throws Exception {
        JSONObject resp = ApiClient.readGeminiAgentSse(sse(
                "data: {\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"Ich suche.\"}]}}]}",
                "data: {\"candidates\":[{\"content\":{\"parts\":[{\"functionCall\":{\"name\":\"search_files\",\"args\":{\"query\":\"Agent\"}}}]}}]}"));
        List<ToolCall> calls = ToolRegistry.parseToolCalls("gemini", resp);
        assertEquals(1, calls.size());
        assertEquals("search_files", calls.get(0).name);
        assertEquals(new JSONObject("{\"query\":\"Agent\"}").toString(),
                new JSONObject(calls.get(0).argsJson).toString());
        assertEquals("Ich suche.", SubagentManager.extractFinalText("gemini", resp));
    }

    @Test
    public void geminiMultipleFunctionCallsKeptInOrder() throws Exception {
        JSONObject resp = ApiClient.readGeminiAgentSse(sse(
                "data: {\"candidates\":[{\"content\":{\"parts\":[{\"functionCall\":{\"name\":\"read_file\",\"args\":{\"path\":\"a\"}}}]}}]}",
                "data: {\"candidates\":[{\"content\":{\"parts\":[{\"functionCall\":{\"name\":\"list_files\",\"args\":{\"path\":\".\"}}}]}}]}"));
        List<ToolCall> calls = ToolRegistry.parseToolCalls("gemini", resp);
        assertEquals(2, calls.size());
        assertEquals("read_file", calls.get(0).name);
        assertEquals("list_files", calls.get(1).name);
    }

    @Test
    public void geminiIgnoresBrokenLinesAndNonCandidates() throws Exception {
        JSONObject resp = ApiClient.readGeminiAgentSse(sse(
                "data: {\"error\":\"quota\"}",
                "data: kaputt",
                "event: irgendwas",
                "data: {\"candidates\":[]}",
                "data: {\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"ok\"}]}}]}"));
        assertEquals("ok", SubagentManager.extractFinalText("gemini", resp));
    }

    @Test
    public void geminiEmptyStreamYieldsEmptyText() throws Exception {
        JSONObject resp = ApiClient.readGeminiAgentSse(sse(
                "data: {\"candidates\":[{\"content\":{\"parts\":[]}}]}",
                "data: {}"));
        assertEquals("", SubagentManager.extractFinalText("gemini", resp));
        assertTrue(ToolRegistry.parseToolCalls("gemini", resp).isEmpty());
    }

    @Test
    public void geminiStopBreaksStreamGracefully() throws Exception {
        ApiClient.TEXT_CHUNK = s -> { ApiClient.TEXT_CHUNK = null; };
        JSONObject resp = ApiClient.readGeminiAgentSse(sse(
                "data: {\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"A\"}]}}]}",
                "data: {\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"B\"}]}}]}"));
        assertEquals("A", SubagentManager.extractFinalText("gemini", resp));
    }

    // =====================================================================================
    // Stream-URL-Bau (Gemini): :generateContent -> :streamGenerateContent?alt=sse
    // =====================================================================================

    @Test
    public void geminiStreamUrlBuiltFromGenerateContent() {
        assertEquals("https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:streamGenerateContent?alt=sse",
                ApiClient.geminiStreamUrl(
                        "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent"));
    }

    @Test
    public void geminiStreamUrlUnchangedWhenNoGenerateContentSuffix() {
        // Custom-URL ohne :generateContent -> unverändert (Aufrufer entscheidet, kein Streaming)
        String custom = "https://example.com/v1/foo";
        assertEquals(custom, ApiClient.geminiStreamUrl(custom));
    }

    // =====================================================================================
    // Chat-Streaming-Verkettung: SSE-Reader -> Gesamttext (Chat-Modus, String-Rückgabe)
    // =====================================================================================

    @Test
    public void anthropicChatTextAccumulatesAndStreams() throws Exception {
        List<String> deltas = new ArrayList<>();
        ApiClient.TEXT_CHUNK = deltas::add;
        String text = ApiClient.anthropicChatText(sse(
                "data: {\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"text_delta\",\"text\":\"Hallo \"}}",
                "data: {\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"text_delta\",\"text\":\"Welt\"}}"));
        assertEquals("Hallo Welt", text);
        assertEquals(Arrays.asList("Hallo ", "Welt"), deltas);   // live gestreamt
    }

    @Test
    public void geminiChatTextAccumulatesAndStreams() throws Exception {
        List<String> deltas = new ArrayList<>();
        ApiClient.TEXT_CHUNK = deltas::add;
        String text = ApiClient.geminiChatText(sse(
                "data: {\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"Eins \"}]}}]}",
                "data: {\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"Zwei\"}]}}]}"));
        assertEquals("Eins Zwei", text);
        assertEquals(Arrays.asList("Eins ", "Zwei"), deltas);
    }

    @Test
    public void chatTextEmptyStreamGivesEmpty() throws Exception {
        assertEquals("", ApiClient.anthropicChatText(sse("data: {\"type\":\"message_stop\"}")));
        assertEquals("", ApiClient.geminiChatText(sse("data: {}")));
    }
}
