package com.fullaicontr;

import com.fullaicontr.tools.ToolCall;
import com.fullaicontr.tools.ToolRegistry;
import com.fullaicontr.tools.ToolResult;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import java.util.Collections;
import static org.junit.Assert.*;

/** Agent-Body-Builder: tools korrekt eingebettet, system-Move bei Anthropic, functionDeclarations bei Gemini. */
public class ApiClientAgentBodyTest {

    private static JSONArray messages() throws Exception {
        return new JSONArray()
                .put(new JSONObject().put("role", "system").put("content", "sys prompt"))
                .put(new JSONObject().put("role", "user").put("content", "hallo"))
                .put(new JSONObject().put("role", "assistant").put("content", "guten tag"));
    }

    // ---------- openai ----------

    @Test
    public void openAiBodyEmbedsMessagesAndTools() throws Exception {
        JSONArray tools = ToolRegistry.schemasJson();
        JSONObject body = ApiClient.buildOpenAIAgentBody("mein-modell", messages(), tools, 0.7, 4096);
        assertEquals("mein-modell", body.optString("model"));
        assertEquals(3, body.optJSONArray("messages").length());
        assertEquals(12, body.optJSONArray("tools").length());
        assertEquals(0.7, body.optDouble("temperature"), 1e-9);
        assertEquals(4096, body.optInt("max_tokens"));
        // OpenAI-Format bleibt unangetastet
        assertEquals("function", body.optJSONArray("tools").getJSONObject(0).optString("type"));
        assertEquals("list_files", body.optJSONArray("tools").getJSONObject(0)
                .getJSONObject("function").optString("name"));
    }

    @Test
    public void openAiBodyWithoutToolsOmitsKey() throws Exception {
        JSONObject body = ApiClient.buildOpenAIAgentBody("m", messages(), null, 0.5, 1000);
        assertFalse(body.has("tools"));
        assertEquals(1000, body.optInt("max_tokens"));
    }

    // ---------- anthropic ----------

    @Test
    public void anthropicBodyMovesSystemAndFlattensTools() throws Exception {
        JSONArray tools = ToolRegistry.schemasJson();
        JSONObject body = ApiClient.buildAnthropicAgentBody("claude-x", messages(), tools, 0.9, 4096);
        assertEquals("claude-x", body.optString("model"));
        assertEquals("sys prompt", body.optString("system"));
        assertEquals(4096, body.optInt("max_tokens"));
        assertEquals(0.9, body.optDouble("temperature"), 1e-9);   // <= 1 wird durchgereicht

        JSONArray msgs = body.optJSONArray("messages");
        assertEquals(2, msgs.length());   // system ist raus
        assertEquals("user", msgs.getJSONObject(0).optString("role"));
        assertEquals("assistant", msgs.getJSONObject(1).optString("role"));

        JSONArray t = body.optJSONArray("tools");
        assertEquals(12, t.length());
        JSONObject first = t.getJSONObject(0);
        assertEquals("list_files", first.optString("name"));
        assertTrue(first.has("description"));
        assertTrue(first.has("input_schema"));
        assertEquals("object", first.getJSONObject("input_schema").optString("type"));
    }

    @Test
    public void anthropicTemperatureIsClampedToOne() throws Exception {
        JSONObject body = ApiClient.buildAnthropicAgentBody("m", messages(), null, 1.8, 100);
        assertEquals(1.0, body.optDouble("temperature"), 1e-9);
    }

    @Test
    public void anthropicWithoutSystemKeepsAllMessages() throws Exception {
        JSONArray msgs = new JSONArray()
                .put(new JSONObject().put("role", "user").put("content", "frage"));
        JSONObject body = ApiClient.buildAnthropicAgentBody("m", msgs, null, 0.5, 100);
        assertFalse(body.has("system"));
        assertEquals(1, body.optJSONArray("messages").length());
    }

    // ---------- gemini ----------

    @Test
    public void geminiBodyMapsRolesAndFunctionDeclarations() throws Exception {
        JSONArray tools = ToolRegistry.schemasJson();
        JSONObject body = ApiClient.buildGeminiAgentBody(messages(), tools, 0.5, 4096);

        assertEquals("sys prompt", body.optJSONObject("system_instruction")
                .getJSONArray("parts").getJSONObject(0).optString("text"));

        JSONArray contents = body.optJSONArray("contents");
        assertEquals(2, contents.length());
        assertEquals("user", contents.getJSONObject(0).optString("role"));
        assertEquals("hallo", contents.getJSONObject(0).getJSONArray("parts").getJSONObject(0).optString("text"));
        assertEquals("model", contents.getJSONObject(1).optString("role"));

        JSONArray t = body.optJSONArray("tools");
        assertEquals(1, t.length());
        JSONArray decls = t.getJSONObject(0).optJSONArray("functionDeclarations");
        assertEquals(12, decls.length());
        assertEquals("list_files", decls.getJSONObject(0).optString("name"));
        assertTrue(decls.getJSONObject(0).has("description"));
        assertEquals("object", decls.getJSONObject(0).getJSONObject("parameters").optString("type"));

        JSONObject gen = body.optJSONObject("generationConfig");
        assertEquals(0.5, gen.optDouble("temperature"), 1e-9);
        assertEquals(4096, gen.optInt("maxOutputTokens"));
    }

    /** FIX: Tool-Runden (parts mit functionCall/functionResponse) dürfen im Body nicht zu Text schrumpfen. */
    @Test
    public void geminiBodyKeepsFunctionCallAndResponsePartsFromToolRounds() throws Exception {
        JSONArray messages = new JSONArray()
                .put(new JSONObject().put("role", "user").put("content", "Liste den Workspace"));
        ToolCall call = new ToolCall("g1", "list_files", new JSONObject().put("path", ".").toString());
        ToolResult result = ToolResult.ok("a.txt\nsrc/");
        SubagentManager.appendToolResults("gemini", messages,
                Collections.singletonList(call), Collections.singletonList(result));

        JSONObject body = ApiClient.buildGeminiAgentBody(messages, null, 0.5, 100);
        JSONArray contents = body.optJSONArray("contents");
        assertEquals(3, contents.length());

        // 2. Content (model): functionCall-Part ist erhalten
        JSONObject modelContent = contents.getJSONObject(1);
        assertEquals("model", modelContent.optString("role"));
        assertEquals("list_files", modelContent.getJSONArray("parts").getJSONObject(0)
                .getJSONObject("functionCall").optString("name"));

        // 3. Content (user): functionResponse-Part mit dem Result-Text
        JSONObject userContent = contents.getJSONObject(2);
        assertEquals("user", userContent.optString("role"));
        JSONObject fr = userContent.getJSONArray("parts").getJSONObject(0).getJSONObject("functionResponse");
        assertEquals("list_files", fr.optString("name"));
        assertEquals("a.txt\nsrc/", fr.getJSONObject("response").optString("result"));
    }

    @Test
    public void geminiBodyWithoutSystemHasNoSystemInstruction() throws Exception {
        JSONArray msgs = new JSONArray().put(new JSONObject().put("role", "user").put("content", "nur frage"));
        JSONObject body = ApiClient.buildGeminiAgentBody(msgs, null, 0.5, 100);
        assertFalse(body.has("system_instruction"));
        assertFalse(body.has("tools"));
        assertEquals(1, body.optJSONArray("contents").length());
    }

    // ---------- Protokoll-Mapping ----------

    @Test
    public void agentProtocolMapping() throws Exception {
        assertEquals("openai", ApiClient.agentProtocol("openai"));
        assertEquals("anthropic", ApiClient.agentProtocol("anthropic"));
        assertEquals("gemini", ApiClient.agentProtocol("gemini"));
        assertEquals("text", ApiClient.agentProtocol("uai"));
        assertEquals("text", ApiClient.agentProtocol("gradio"));
        assertEquals("text", ApiClient.agentProtocol("local"));
        assertEquals("text", ApiClient.agentProtocol(null));
    }
}
