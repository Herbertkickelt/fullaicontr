package com.fullaicontr;

import org.json.JSONObject;
import org.junit.Test;
import java.util.LinkedHashMap;
import java.util.Map;
import static org.junit.Assert.*;

/** Key-/Konfigurations-Sicherung (überlebt App-Deinstallation): JSON-Bau/-Parse. */
public class KeyBackupTest {

    @Test public void roundTripPreservesKeysAndArrays() {
        Map<String, String> prefs = new LinkedHashMap<>();
        prefs.put("key_OpenAI", "sk-test");
        prefs.put("key_OpenRouter", "or-free-key");
        prefs.put("url_Pollinations", "https://text.pollinations.ai");
        prefs.put("model_Groq", "llama-3.3-70b");
        String json = KeyBackup.buildJson(prefs, "[{\"name\":\"MyBot\"}]", "[{\"name\":\"P1\"}]");

        assertEquals("sk-test", KeyBackup.parsePrefs(json).get("key_OpenAI"));
        assertEquals("or-free-key", KeyBackup.parsePrefs(json).get("key_OpenRouter"));
        assertEquals("https://text.pollinations.ai", KeyBackup.parsePrefs(json).get("url_Pollinations"));
        assertEquals("llama-3.3-70b", KeyBackup.parsePrefs(json).get("model_Groq"));
        assertEquals("[{\"name\":\"MyBot\"}]", KeyBackup.parseCustomProviders(json));
        assertEquals("[{\"name\":\"P1\"}]", KeyBackup.parsePersonalities(json));
    }

    @Test public void jsonIsWellFormedAndVersioned() throws Exception {
        String json = KeyBackup.buildJson(new LinkedHashMap<>(), null, null);
        JSONObject o = new JSONObject(json);
        assertEquals("fullaicontr", o.getString("app"));
        assertEquals(KeyBackup.VERSION, o.getInt("version"));
        assertTrue(o.has("prefs"));
    }

    @Test public void parseRejectsForeignOrBrokenJson() {
        assertTrue(KeyBackup.parsePrefs("{\"app\":\"other-app\",\"prefs\":{\"key_x\":\"y\"}}").isEmpty());
        assertTrue(KeyBackup.parsePrefs("kein json").isEmpty());
        assertTrue(KeyBackup.parsePrefs(null).isEmpty());
        assertNull(KeyBackup.parseCustomProviders("kaputt"));
        assertNull(KeyBackup.parsePersonalities(null));
    }

    @Test public void onlyKeyUrlModelPrefsAreRestored() {
        String json = KeyBackup.buildJson(new LinkedHashMap<String, String>() {{
            put("key_A", "1"); put("evil", "2"); put("url_B", "3"); put("model_C", "4"); put("dark_mode", "5");
        }}, null, null);
        Map<String, String> restored = KeyBackup.parsePrefs(json);
        assertEquals(3, restored.size());
        assertTrue(restored.containsKey("key_A"));
        assertTrue(restored.containsKey("url_B"));
        assertTrue(restored.containsKey("model_C"));
        assertFalse(restored.containsKey("evil"));
        assertFalse(restored.containsKey("dark_mode"));
    }
}
