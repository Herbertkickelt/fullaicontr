package com.fullaicontr;

import org.junit.Test;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.*;
import static org.junit.Assert.*;

/** #16: Provider-Register und URL-Normalisierung - die Logik, die jede Anfrage durchlaeuft. */
public class ApiClientTest {

    private static final Set<String> TYPES = new HashSet<>(Arrays.asList("openai", "gemini", "anthropic", "local", "uai", "gradio"));

    // ---------- normalizeUrl ----------

    // ---------- textResult (Fehler-Erkennung im Agent-Text-Fallback) ----------

    /** FIX: echte Modell-Antworten mit "Kein Problem, ..." dürfen nicht als Fehler gelten. */
    @Test public void textResultTreatsNormalAnswerAsContent() {
        JSONObject r = ApiClient.textResult("Kein Problem, hier ist die Lösung");
        assertFalse("Echte Antwort wurde als Fehler markiert", r.has("_error"));
        assertEquals("Kein Problem, hier ist die Lösung", r.optString("content"));
    }

    /** Die eigenen, exakt erzeugten Fehlerformate bleiben Fehler. */
    @Test public void textResultRecognisesOwnErrorPrefixes() {
        assertTrue(ApiClient.textResult("Kein API-Key für Anthropic").has("_error"));
        assertTrue(ApiClient.textResult("Kein gueltiger Key: token expired").has("_error"));
        assertTrue(ApiClient.textResult("Fehler 500: boom").has("_error"));
        assertTrue(ApiClient.textResult("Verbindungsfehler: timeout").has("_error"));
        assertTrue(ApiClient.textResult("Proxy nicht erreichbar: 127.0.0.1:8118").has("_error"));
        assertTrue(ApiClient.textResult("Parsing-Fehler: bad json").has("_error"));
    }

    // ---------- textResult Ende ----------

    @Test public void openaiBaseGetsEndpointAppended() {
        assertEquals("https://api.example.com/v1/chat/completions", ApiClient.normalizeUrl("https://api.example.com/v1", "openai"));
        assertEquals("https://api.example.com/v1/chat/completions", ApiClient.normalizeUrl("https://api.example.com/v1/", "openai"));
    }

    @Test public void openaiFullUrlUnchanged() {
        String u = "https://openrouter.ai/api/v1/chat/completions";
        assertEquals(u, ApiClient.normalizeUrl(u, "openai"));
    }

    @Test public void geminiBaseGetsGenerateContent() {
        assertEquals("https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent",
                ApiClient.normalizeUrl("https://generativelanguage.googleapis.com/v1beta", "gemini"));
        // bereits vollstaendig: unveraendert
        String full = "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent";
        assertEquals(full, ApiClient.normalizeUrl(full, "gemini"));
    }

    @Test public void anthropicBaseGetsMessages() {
        assertEquals("https://api.anthropic.com/v1/messages", ApiClient.normalizeUrl("https://api.anthropic.com/v1", "anthropic"));
        assertEquals("https://api.anthropic.com/v1/messages", ApiClient.normalizeUrl("https://api.anthropic.com/v1/messages", "anthropic"));
    }

    @Test public void localBaseGetsCompletion() {
        assertEquals("http://127.0.0.1:8080/completion", ApiClient.normalizeUrl("http://127.0.0.1:8080", "local"));
        assertEquals("http://127.0.0.1:8080/chat/completions", ApiClient.normalizeUrl("http://127.0.0.1:8080/chat/completions", "local"));
    }

    @Test public void uaiBaseIsReducedToProjectRoot() {
        String root = "https://xpasfhcxsldtjymqemey.supabase.co";
        assertEquals(root, ApiClient.normalizeUrl(root, "uai"));
        assertEquals(root, ApiClient.normalizeUrl(root + "/functions/v1", "uai"));
        assertEquals(root, ApiClient.normalizeUrl(root + "/functions/v1/chat-streaming", "uai"));
    }

    @Test public void nullAndEmptyPassThrough() {
        assertNull(ApiClient.normalizeUrl(null, "openai"));
        assertEquals("", ApiClient.normalizeUrl("   ", "openai"));
    }

    @Test public void gradioBaseKeepsHostOnly() {
        assertEquals(ApiClient.HF_GEMMA_HOST, ApiClient.normalizeUrl(ApiClient.HF_GEMMA_HOST + "/", "gradio"));
        assertEquals(ApiClient.HF_GEMMA_HOST, ApiClient.normalizeUrl(ApiClient.HF_GEMMA_HOST + "/gradio_api", "gradio"));
        assertFalse(ApiClient.normalizeUrl(ApiClient.HF_GEMMA_HOST, "gradio").contains("chat/completions"));
    }

    // ---------- Register ----------

    @Test public void registerHasExpectedSize() {
        assertTrue(ApiClient.ALL_PROVIDERS.length >= 39);
        assertEquals(ApiClient.ALL_PROVIDERS.length, ApiClient.getBuiltinNames().size());
    }

    @Test public void anonymousHfSpaceIsKeyless() {
        ProviderInfo hf = ApiClient.getBuiltin(ApiClient.HF_GEMMA);
        assertNotNull(hf);
        assertEquals("gradio", hf.type);
        assertFalse(hf.needsKey);
        assertTrue(hf.baseUrl.endsWith(".hf.space"));
        assertTrue(hf.freeInfo.toLowerCase(Locale.GERMAN).contains("anonym"));
        assertTrue(hf.freeInfo.toLowerCase(Locale.GERMAN).contains("unzensiert"));   // steuert die Fallback-Reihenfolge bei Uncensored
        // optionaler HF-Token -> Key-Link muss vorhanden sein, damit der Dialog ihn anbieten kann
        assertTrue(hf.keyUrl.contains("huggingface.co/settings/tokens"));
    }

    @Test public void gradioHelpers() throws Exception {
        // JSON per org.json aufbauen - keine Escapes im Quelltext
        String gemma = new JSONArray().put(new JSONObject().put("reasoning", "").put("content", "Hallo")).toString();
        assertEquals("Hallo", ApiClient.extractGradioText(gemma));
        assertEquals("Text", ApiClient.extractGradioText(new JSONArray().put("Text").toString()));
        assertEquals("Tief", ApiClient.extractGradioText(new JSONArray().put(new JSONArray().put(new JSONObject().put("text", "Tief"))).toString()));
        assertTrue(ApiClient.extractGradioText(new JSONArray().put(new JSONObject().put("error", "kaputt")).toString()).startsWith("Fehler"));
        String quota = new JSONObject().put("error", "You have exceeded your ZeroGPU quota (180s requested vs. 159s left). Try again in 23:58:04. Authenticate").toString();
        String q = ApiClient.gradioErrorText(quota);
        assertTrue(q, q.contains("Kontingent") && q.contains("23:58:04"));
        assertTrue(ApiClient.gradioErrorText("null").startsWith("unbekannter"));
        assertTrue(ApiClient.gradioErrorText("No GPU was available after 60s").contains("kein GPU"));
        // Verlauf wird als Text eingebettet, Fehlermeldungen und System-Zeilen uebersprungen
        List<ChatMessage> h = new ArrayList<>();
        h.add(new ChatMessage(ChatMessage.TYPE_SYSTEM, "sys", false));
        h.add(new ChatMessage(ChatMessage.TYPE_USER, "Hallo", false));
        h.add(new ChatMessage(ChatMessage.TYPE_ASSISTANT, "Fehler: x", true));
        h.add(new ChatMessage(ChatMessage.TYPE_ASSISTANT, "Hi!", false));
        String ctx = ApiClient.buildContextText(h, "Weiter", 6);
        assertEquals("User: Hallo", ctx.split("\n\n")[0]);
        assertEquals("Assistent: Hi!", ctx.split("\n\n")[1]);
        assertTrue(ctx.endsWith("User: Weiter"));
        assertEquals("Solo", ApiClient.buildContextText(null, "Solo", 6));
    }

    @Test public void noKeyHintNamesAnonymousAlternative() {
        assertTrue(ApiClient.noKeyHint("NoFilter").toLowerCase(Locale.GERMAN).contains("kein anonymer"));
        assertTrue(ApiClient.noKeyHint("NoFilter").contains(ApiClient.HF_GEMMA));
        assertTrue(ApiClient.noKeyHint("Uncensored.ai").contains("email:passwort"));
        assertTrue(ApiClient.noKeyHint("Groq").contains("console.groq.com"));
    }

    @Test public void registerEntriesAreComplete() {
        for (String name : ApiClient.ALL_PROVIDERS) {
            ProviderInfo p = ApiClient.getBuiltin(name);
            assertNotNull(name, p);
            assertEquals(name, p.name);
            assertTrue(name + ": baseUrl leer", p.baseUrl.startsWith("http://") || p.baseUrl.startsWith("https://"));
            assertTrue(name + ": type " + p.type, TYPES.contains(p.type));
            assertTrue(name + ": freeInfo leer", p.freeInfo != null && !p.freeInfo.isEmpty());
            if (!"LocalLLM".equals(name)) assertFalse(name + ": model leer", p.model.isEmpty());
            if (p.needsKey) {
                assertTrue(name + ": keyHint leer", p.keyHint != null && !p.keyHint.isEmpty());
                assertTrue(name + ": keyUrl leer", p.keyUrl != null && !p.keyUrl.isEmpty());
            } else {
                assertTrue(name + " braucht keinen Key, hat aber einen Typ mit Key-Pflicht: " + p.type,
                        p.type.equals("openai") || p.type.equals("local") || p.type.equals("gradio"));
                if (!"gradio".equals(p.type)) assertEquals(name + ": keyUrl sollte leer sein", "", p.keyUrl);
            }
        }
    }

    @Test public void protocolTypesAreConsistent() {
        assertEquals("openai", ApiClient.getBuiltin("OpenRouter").type);
        assertEquals("gemini", ApiClient.getBuiltin("Google").type);
        assertEquals("gemini", ApiClient.getBuiltin("Gemini").type);
        assertEquals("anthropic", ApiClient.getBuiltin("Anthropic").type);
        assertEquals("local", ApiClient.getBuiltin("LocalLLM").type);
        assertEquals("uai", ApiClient.getBuiltin("Uncensored.ai").type);
        assertTrue(ApiClient.getBuiltin("Pollinations").needsKey);
        assertFalse(ApiClient.getBuiltin("LocalLLM").needsKey);
        assertEquals("email:passwort", ApiClient.getBuiltin("Uncensored.ai").keyHint);
    }

    @Test public void pollinationsUsesCurrentAuthenticatedApi() {
        ProviderInfo pollinations = ApiClient.getBuiltin("Pollinations");
        assertNotNull(pollinations);
        assertTrue(pollinations.needsKey);
        assertEquals("https://gen.pollinations.ai/v1/chat/completions", pollinations.baseUrl);
        assertEquals("openai/gpt-5.4-nano", pollinations.model);
        assertEquals("https://enter.pollinations.ai/keys", pollinations.keyUrl);

        ModelCatalog.ModelEntry entry = ModelCatalog.getAll().stream()
                .filter(e -> "Pollinations".equals(e.provider)).findFirst().orElse(null);
        assertNotNull(entry);
        assertTrue(entry.needsKey);
        assertFalse(entry.free);
        assertEquals("Filtered", entry.filterType);
    }

    @Test public void freeProvidersAreMarkedFree() {
        for (String p : new String[]{"OpenRouter", "Groq", "GitHub Models", "NVIDIA NIM", "HuggingFace",
                "SambaNova", "Z.ai", "DashScope", "ModelScope", "SiliconFlow", "Chutes", "Glama", "Synthetic",
                "Inference.net", "Venice AI", "Featherless", "ElectronHub", "NagaAI", "Cerebras", "Mistral", "Cohere", "Scaleway"}) {
            ProviderInfo b = ApiClient.getBuiltin(p);
            assertNotNull(p, b);
            assertTrue(p + ": freeInfo sollte 'Gratis' enthalten: " + b.freeInfo, b.freeInfo.toLowerCase(Locale.GERMAN).contains("gratis"));
        }
    }

    @Test public void defaultsDelegateToRegister() {
        for (String name : ApiClient.ALL_PROVIDERS) {
            assertEquals(ApiClient.getBuiltin(name).baseUrl, ApiClient.getDefaultUrl(name));
            assertEquals(ApiClient.getBuiltin(name).model, ApiClient.getDefaultModel(name));
        }
        assertEquals("", ApiClient.getDefaultUrl("Gibt es nicht"));
    }

    @Test public void everyCatalogProviderIsRegistered() {
        for (String p : ModelCatalog.getProviders()) assertTrue("nicht registriert: " + p, Arrays.asList(ApiClient.ALL_PROVIDERS).contains(p));
    }

    // ---------- Gradio-Fixes (Anonym-Fallback, {"data":...}-Wrapper + Inline-Error) ----------

    @Test public void gradioStartBodyWrapsDataObject() throws Exception {
        org.json.JSONObject b = ApiClient.gradioStartBody("Nutzer: Hallo", 256, "sys", 0.7);
        assertTrue("Body muss ein Objekt mit data-Array sein (422-Fix)", b.has("data"));
        org.json.JSONArray d = b.getJSONArray("data");
        assertEquals(11, d.length());
        assertEquals("Nutzer: Hallo", d.getString(0));
        assertTrue(d.isNull(1));
        assertEquals(0, d.getJSONArray(2).length());
        assertEquals(false, d.getBoolean(3));
        assertEquals(256, d.getInt(4));      // max_new_tokens
        assertEquals(560, d.getInt(5));      // image_token_budget
        assertEquals("sys", d.getString(6));
        assertEquals(0.7, d.getDouble(7), 1e-9);
        assertEquals(0.9, d.getDouble(8), 1e-9);
        assertEquals(40, d.getInt(9));
        assertEquals(1.0, d.getDouble(10), 1e-9);
    }

    @Test public void gradioStartBodyClampsMinTokens() throws Exception {
        org.json.JSONObject b = ApiClient.gradioStartBody("x", 5, "s", 0.7);
        assertEquals(64, b.getJSONArray("data").getInt(4));   // Minimum 64
    }

    @Test public void gradioInlineErrorDetectsZeroGpuQuotaField() {
        String data = "[{\"reasoning\":\"\",\"content\":\"\",\"error\":\"You have exceeded your ZeroGPU runs limit. Authenticate with a Hugging Face token for more quota - https://huggingface.co/settings/tokens\"}]";
        String err = ApiClient.gradioInlineError(data);
        assertNotNull(err);
        assertTrue(err.contains("ZeroGPU"));
        // Deutsche Uebersetzung greift (enthaelt 'quota'):
        String de = ApiClient.gradioErrorText(err);
        assertTrue(de, de.contains("Kontingent"));
    }

    @Test public void gradioInlineErrorNullOnNormalChunks() {
        assertNull(ApiClient.gradioInlineError("[{\"reasoning\":\"\",\"content\":\"Hallo\"}]"));
        assertNull(ApiClient.gradioInlineError("[{\"reasoning\":\"\",\"content\":\"\",\"error\":\"\"}]"));  // leer = kein Fehler
        assertNull(ApiClient.gradioInlineError("null"));
        assertNull(ApiClient.gradioInlineError("kein json"));
    }
}
