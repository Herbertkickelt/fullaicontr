package com.fullaicontr;

import org.json.JSONObject;
import org.junit.Test;
import java.util.*;
import static org.junit.Assert.*;

/** #16: Persoenlichkeiten - Round-Trip, Vollstaendigkeit und Abgleich mit dem Provider-Register. */
public class PersonalityManagerTest {

    @Test public void defaultsAreComplete() {
        List<PersonalityManager.Personality> defs = PersonalityManager.getDefaultPersonalities();
        assertTrue("Sinnvolle Grundauswahl fehlt", defs.size() >= 30);
        Set<String> names = new HashSet<>();
        for (PersonalityManager.Personality p : defs) {
            assertTrue("Name leer", p.name != null && !p.name.isEmpty());
            assertTrue("Duplikat: " + p.name, names.add(p.name));
            assertFalse("Prompt leer: " + p.name, p.systemPrompt.trim().isEmpty());
            assertFalse("Icon leer: " + p.name, p.icon.isEmpty());
            assertTrue("Temperatur ausserhalb 0..2: " + p.name, p.temperature >= 0 && p.temperature <= 2);
            assertTrue("maxTokens <= 0: " + p.name, p.maxTokens > 0);
        }
    }

    @Test public void defaultProvidersExistInRegister() {
        // Sonst meldet die UI beim Waehlen der Persoenlichkeit "Provider nicht gefunden"
        for (PersonalityManager.Personality p : PersonalityManager.getDefaultPersonalities()) {
            if (p.provider == null || p.provider.isEmpty()) continue;
            assertNotNull("Persoenlichkeit " + p.name + " verweist auf unbekannten Provider " + p.provider,
                    ApiClient.getBuiltin(p.provider));
        }
    }

    @Test public void roundTrip() {
        PersonalityManager.Personality p = new PersonalityManager.Personality(
                "Test", "Beschreibung", "Du bist ein Test.", "Groq", 0.42, 2048, "🧪");
        PersonalityManager.Personality back = PersonalityManager.Personality.fromJson(p.toJson());
        assertNotNull(back);
        assertEquals(p.name, back.name);
        assertEquals(p.description, back.description);
        assertEquals(p.systemPrompt, back.systemPrompt);
        assertEquals(p.provider, back.provider);
        assertEquals(p.temperature, back.temperature, 1e-9);
        assertEquals(p.maxTokens, back.maxTokens);
        assertEquals(p.icon, back.icon);
    }

    @Test public void fromJsonIsLenientOnMissingFields() throws Exception {
        assertNull(PersonalityManager.Personality.fromJson(new JSONObject().put("name", "unvollständig")));
        assertNull(PersonalityManager.Personality.fromJson(new JSONObject()));
    }

    @Test public void defaultsSurviveRoundTrip() {
        for (PersonalityManager.Personality p : PersonalityManager.getDefaultPersonalities()) {
            PersonalityManager.Personality back = PersonalityManager.Personality.fromJson(p.toJson());
            assertNotNull(p.name, back);
            assertEquals(p.name, back.name);
            assertEquals(p.systemPrompt, back.systemPrompt);
            assertEquals(p.provider, back.provider);
        }
    }

    @Test public void defaultsCoverCodingAndGeneralRoles() {
        List<PersonalityManager.Personality> defs = PersonalityManager.getDefaultPersonalities();
        Set<String> names = new HashSet<>();
        for (PersonalityManager.Personality personality : defs) names.add(personality.name);

        assertTrue(names.contains("Coding-Architekt"));
        assertTrue(names.contains("Implementierungs-Coder"));
        assertTrue(names.contains("Code-Reviewer"));
        assertTrue(names.contains("Debug-Spezialist"));
        assertTrue(names.contains("Test-Engineer"));
        assertTrue(names.contains("Security-Engineer"));
        assertTrue(names.contains("Android-Experte"));
        assertTrue(names.contains("Privacy-Experte"));
        assertTrue(names.contains("Übersetzer"));
        assertTrue(names.contains("Lokaler Offline-Assistent"));
    }

    @Test public void legacyNamesResolveToRelevantDefaults() {
        assertEquals("Implementierungs-Coder",
                PersonalityManager.findByName("Coding-Profi", null).name);
        assertEquals("Kreativer Autor",
                PersonalityManager.findByName("Kreativer Kopf", null).name);
        assertEquals("Übersetzer",
                PersonalityManager.findByName("Sprachkünstler & Übersetzer", null).name);
        assertEquals("Zukunftsanalyst",
                PersonalityManager.findByName("Futuristischer Visionär", null).name);
    }
}
