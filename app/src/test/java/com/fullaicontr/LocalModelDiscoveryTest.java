package com.fullaicontr;

import org.junit.Test;
import java.util.List;
import static org.junit.Assert.*;

public class LocalModelDiscoveryTest {
    @Test
    public void parsesOllamaAndOpenAiModelLists() throws Exception {
        List<String> ollama = LocalModelDiscovery.parseNative("Ollama",
                "{\"models\":[{\"name\":\"qwen3:8b\"},{\"name\":\"deepseek-r1:7b\"}]}");
        assertEquals(2, ollama.size());
        assertEquals("qwen3:8b", ollama.get(0));

        List<String> lmStudio = LocalModelDiscovery.parseOpenAiModels(
                "{\"data\":[{\"id\":\"qwen/qwen3-8b\"},{\"id\":\"gemma-4-4b\"}]}");
        assertEquals(2, lmStudio.size());
        assertEquals("gemma-4-4b", lmStudio.get(1));
    }

    @Test
    public void buildsRuntimeSpecificOpenAiBases() {
        assertEquals("http://127.0.0.1:11434/v1",
                LocalModelDiscovery.openAiBase("Ollama", "http://127.0.0.1:11434"));
        assertEquals("http://127.0.0.1:1234/v1",
                LocalModelDiscovery.openAiBase("LM Studio", "http://127.0.0.1:1234"));
        assertEquals("http://127.0.0.1:8080",
                LocalModelDiscovery.openAiBase("llama.cpp", "http://127.0.0.1:8080"));
    }

    @Test
    public void recognizesOnlyLoopbackAsLocalHost() {
        assertTrue(LocalModelDiscovery.isLocalHost("127.0.0.1"));
        assertTrue(LocalModelDiscovery.isLocalHost("localhost"));
        assertFalse(LocalModelDiscovery.isLocalHost("192.168.1.20"));
        assertFalse(LocalModelDiscovery.isLocalHost("example.com"));
    }

    @Test
    public void permitsCleartextOnlyForLoopbackModelServers() {
        assertEquals("http://127.0.0.1:11434",
                LocalModelDiscovery.validateBaseUrl("http://127.0.0.1:11434/"));
        assertEquals("https://models.example.com:11434",
                LocalModelDiscovery.validateBaseUrl("https://models.example.com:11434/"));
        assertThrows(IllegalArgumentException.class,
                () -> LocalModelDiscovery.validateBaseUrl("http://192.168.1.20:11434"));
        assertThrows(IllegalArgumentException.class,
                () -> LocalModelDiscovery.validateBaseUrl("https://user:pass@models.example.com"));
        assertThrows(IllegalArgumentException.class,
                () -> LocalModelDiscovery.validateBaseUrl("https://models.example.com?key=value"));
        assertThrows(IllegalArgumentException.class,
                () -> LocalModelDiscovery.validateBaseUrl("https://models.example.com:65536"));
    }

    @Test
    public void remoteEndpointUsesValidatedHttpsBase() {
        String base = LocalModelDiscovery.validateBaseUrl("https://models.example.com/ollama");
        assertEquals("https://models.example.com/ollama/v1",
                LocalModelDiscovery.openAiBase("Ollama", base));
    }
}
