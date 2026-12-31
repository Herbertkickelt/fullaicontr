package com.fullaicontr;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import static org.junit.Assert.*;

/** Provider-Test-Suite: Klassifizierung, Vorab-Manifest, Ergebnis-Speicherung. */
public class ProviderTesterTest {

    @Test public void classifyMapsResultsCorrectly() {
        assertEquals(ProviderTester.OK, ProviderTester.classify(false, "Hallo!"));
        assertEquals(ProviderTester.NO_KEY, ProviderTester.classify(true, "Kein API-Key für Z.ai – Ausweichen ist deaktiviert"));
        assertTrue(ProviderTester.LIMIT.equals(ProviderTester.classify(true,
                "Fehler (HF Space): anonymes HF-GPU-Kontingent erreicht (180 s/Tag pro IP)"))
                || ProviderTester.LIMIT.equals(ProviderTester.classify(true, "Fehler: HTTP 429 rate limit")));
        assertEquals(ProviderTester.ERROR, ProviderTester.classify(true, "Fehler 401: token expired or incorrect"));
        assertEquals(ProviderTester.ERROR, ProviderTester.classify(true, null));
    }

    @Test public void manifestListsAllProvidersWithModelsSorted() throws Exception {
        List<ModelCatalog.ModelEntry> cat = Arrays.asList(
                new ModelCatalog.ModelEntry("GLM 4.5 Flash (Z.ai, gratis)", "Z.ai", "glm-4.5-flash", "Chat", "No Filter", "gratis", true, true, "https://z.ai"),
                new ModelCatalog.ModelEntry("GLM 5.3 (Z.ai)", "Z.ai", "glm-5.3", "Chat", "No Filter", "flagship", true, false, "https://z.ai"),
                new ModelCatalog.ModelEntry("Llama (Groq)", "Groq", "llama-3.3-70b", "Chat", "No Filter", "schnell", true, true, "https://groq"),
                new ModelCatalog.ModelEntry("DALL-E 3", "OpenAI", "dall-e-3", "Image", "Filtered", "bild", true, false, "https://openai"));
        String json = ProviderTester.buildManifest(cat, Arrays.asList("MeinBot"));
        JSONArray arr = new JSONArray(json);
        assertEquals(3, arr.length());   // Image ausgeschlossen (OpenAI) + CustomProvider ergänzt
        // Alphabetisch: Groq, MeinBot, Z.ai
        assertEquals("Groq", arr.getJSONObject(0).getString("provider"));
        assertEquals("MeinBot", arr.getJSONObject(1).getString("provider"));
        assertEquals("Z.ai", arr.getJSONObject(2).getString("provider"));
        // Z.ai hat beide Modelle
        assertEquals(2, arr.getJSONObject(2).getJSONArray("models").length());
        assertEquals("glm-5.3", arr.getJSONObject(2).getJSONArray("models").getJSONObject(1).getString("model"));
    }

    @Test public void resultsRoundTripAndOkMap() throws Exception {
        List<ProviderTester.TestEntry> results = Arrays.asList(
                new ProviderTester.TestEntry("Z.ai", ProviderTester.ERROR, "Fehler 401: token expired or incorrect", 812, "glm-4.5-flash", 1L),
                new ProviderTester.TestEntry("Pollinations", ProviderTester.OK, "Antwort: hi", 950, "openai/gpt-5.4-nano", 2L),
                new ProviderTester.TestEntry("HF-Space", ProviderTester.LIMIT, "Kontingent", 1200, "gemma", 3L),
                new ProviderTester.TestEntry("Groq", ProviderTester.NO_KEY, "Kein API-Key für Groq", 0, "llama", 4L));
        String json = ProviderTester.buildResultsJson(results);
        JSONArray arr = new JSONArray(json);
        assertEquals(4, arr.length());
        assertFalse(arr.getJSONObject(0).getBoolean("ok"));
        assertTrue(arr.getJSONObject(1).getBoolean("ok"));

        Map<String, Boolean> okMap = ProviderTester.parseOkMap(json);
        assertEquals(Boolean.FALSE, okMap.get("Z.ai"));
        assertEquals(Boolean.TRUE, okMap.get("Pollinations"));
        assertEquals(Boolean.FALSE, okMap.get("Groq"));
        assertFalse(okMap.containsKey("Unbekannt"));
    }

    @Test public void parseHandlesBrokenJson() {
        assertTrue(ProviderTester.parseOkMap("kaputt").isEmpty());
        assertTrue(ProviderTester.parseOkMap(null).isEmpty());
        assertEquals("[]", ProviderTester.buildResultsJson(new ArrayList<>()));
    }
}
