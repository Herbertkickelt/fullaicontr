package com.fullaicontr;

import org.json.JSONObject;
import org.junit.Test;
import static org.junit.Assert.*;

/** #16: Serialisierung der eigenen Provider - inkl. Protokoll-Typ und Abwaertskompatibilitaet. */
public class CustomProviderTest {

    @Test public void roundTripWithAllFields() throws Exception {
        CustomProvider cp = new CustomProvider("Mein Server", "https://api.example.com/v1", "sk-123", "llama-3", "coding", "gemini");
        CustomProvider back = CustomProvider.fromJson(cp.toJson());
        assertEquals(cp.name, back.name);
        assertEquals(cp.baseUrl, back.baseUrl);
        assertEquals(cp.apiKey, back.apiKey);
        assertEquals(cp.model, back.model);
        assertEquals("coding", back.category);
        assertEquals("gemini", back.type);
        assertTrue(back.toJson().has("type"));
    }

    @Test public void oldConstructorDefaultsToOpenAI() {
        assertEquals("openai", new CustomProvider("a", "b", "c", "d", "chat").type);
        assertEquals("openai", new CustomProvider("a", "b", "c", "d", "chat", null).type);
        assertEquals("openai", new CustomProvider("a", "b", "c", "d", "chat", "").type);
    }

    @Test public void legacyJsonWithoutTypeStillLoads() throws Exception {
        JSONObject legacy = new JSONObject().put("name", "Alt").put("baseUrl", "https://x/v1").put("model", "m");
        CustomProvider cp = CustomProvider.fromJson(legacy);
        assertEquals("Alt", cp.name);
        assertEquals("openai", cp.type);
        assertEquals(CustomProvider.CATEGORY_CHAT, cp.category);
        assertEquals("", cp.apiKey);
    }

    @Test public void nullCategoryBecomesChat() {
        assertEquals("chat", new CustomProvider("a", "b", "c", "d", null, "openai").category);
    }

    @Test public void imageProviderFlag() {
        assertTrue(new CustomProvider("img", "u", "k", "dall-e-3", CustomProvider.CATEGORY_IMAGE).isImageProvider());
        assertFalse(new CustomProvider("txt", "u", "k", "m", CustomProvider.CATEGORY_CHAT).isImageProvider());
    }
}
