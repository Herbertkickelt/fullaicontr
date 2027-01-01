package com.fullaicontr;

import org.json.JSONException;
import org.junit.Test;
import java.util.List;
import static org.junit.Assert.*;

public class AskOrthProviderCatalogTest {
    @Test
    public void normalizesAskOrthUrlsAndDiscoveryPaths() {
        assertEquals("https://www.askorth.com",
                AskOrthProviderCatalog.normalizeBase("https://www.askorth.com///"));
        assertEquals(4, AskOrthProviderCatalog.discoveryPaths().length);
        List<String> urls = AskOrthProviderCatalog.candidateUrls("https://www.askorth.com");
        assertEquals("https://www.askorth.com/api/providers", urls.get(0));
        assertEquals("https://www.askorth.com/api/models", urls.get(1));
    }

    @Test
    public void parsesProvidersAndOpenAiModels() throws Exception {
        List<AskOrthProviderCatalog.Entry> providers = AskOrthProviderCatalog.parse(
                "{\"providers\":[{\"name\":\"Orth Open\",\"model\":\"model-a\","
                        + "\"base_url\":\"https://api.example/v1\",\"free\":true}],"
                        + "\"models\":[{\"id\":\"model-b\",\"provider\":\"Orth Cloud\","
                        + "\"baseUrl\":\"https://cloud.example/v1\"}]}");
        assertEquals(2, providers.size());
        assertEquals("Orth Open", providers.get(0).name);
        assertEquals("model-a", providers.get(0).model);
        assertEquals("https://api.example/v1", providers.get(0).baseUrl);
        assertTrue(providers.get(0).keyless);
        assertEquals("model-b",
                providers.stream().filter(e -> e.name.equals("Orth Cloud")).findFirst().get().model);
    }

    @Test
    public void emptyOrMalformedDataIsSafe() throws Exception {
        assertTrue(AskOrthProviderCatalog.parse("").isEmpty());
        assertTrue(AskOrthProviderCatalog.parse("{}").isEmpty());
        assertThrows(JSONException.class,
                () -> AskOrthProviderCatalog.parse("{bad"));
    }
}
