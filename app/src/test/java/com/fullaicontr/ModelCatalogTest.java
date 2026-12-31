package com.fullaicontr;

import org.junit.Test;
import java.util.*;
import static org.junit.Assert.*;

/**
 * #16: Konsistenz-Tests fuer den Modell-Katalog und den Provider-Register in ApiClient.
 * Diese Tests pruefen, was vorher nur manuell auffiel: falsche URLs, Providers ohne Register-Eintrag,
 * doppelte Namen, "keyless" bei Providern die doch einen Key brauchen.
 */
public class ModelCatalogTest {

    private static final Set<String> CATEGORIES = new HashSet<>(Arrays.asList("Chat", "Coding", "Reasoning", "Image", "Uncensored"));
    private static final Set<String> FILTERS = new HashSet<>(Arrays.asList("No Filter", "Filtered"));

    @Test public void catalogIsSubstantial() {
        assertTrue("Katalog zu klein: " + ModelCatalog.getAll().size(), ModelCatalog.getAll().size() >= 100);
    }

    @Test public void entryNamesAreUnique() {
        Set<String> seen = new HashSet<>();
        for (ModelCatalog.ModelEntry e : ModelCatalog.getAll()) {
            assertTrue("Doppelter Name: " + e.name, seen.add(e.name));
        }
    }

    @Test public void everyEntryHasHttpBaseAndValidEnums() {
        for (ModelCatalog.ModelEntry e : ModelCatalog.getAll()) {
            assertTrue(e.name + ": apiBase keine URL: " + e.apiBase, e.apiBase.startsWith("http://") || e.apiBase.startsWith("https://"));
            assertTrue(e.name + ": category " + e.category, CATEGORIES.contains(e.category));
            assertTrue(e.name + ": filterType " + e.filterType, FILTERS.contains(e.filterType));
            assertNotNull(e.name + ": description null", e.description);
            if (!"LocalLLM".equals(e.provider)) assertFalse(e.name + ": modelId leer", e.modelId.isEmpty());
        }
    }

    @Test public void keylessOnlyForAnonymousProviders() {
        for (ModelCatalog.ModelEntry e : ModelCatalog.getAll()) {
            if (!e.needsKey) assertTrue("keyless nicht erlaubt fuer " + e.provider,
                    e.provider.equals("LocalLLM") || e.provider.equals(ApiClient.HF_GEMMA));
        }
        // Anonym unzensiert ohne Key: der HF-Space (Netz) + Lexi (lokal) - genau diese beiden
        long anonUncensored = ModelCatalog.getAll().stream().filter(e -> !e.needsKey && "Uncensored".equals(e.category)).count();
        assertEquals(2, anonUncensored);
        assertTrue(ModelCatalog.getAll().stream().anyMatch(e -> ApiClient.HF_GEMMA.equals(e.provider) && !e.needsKey && e.free));
    }

    @Test public void pollinationsIsNotAdvertisedAsFreeOrAnonymous() {
        ModelCatalog.ModelEntry entry = ModelCatalog.getAll().stream()
                .filter(e -> "Pollinations".equals(e.provider)).findFirst().orElse(null);
        assertNotNull(entry);
        assertTrue(entry.needsKey);
        assertFalse(entry.free);
    }

    @Test public void uncensoredEntriesAreAlwaysNoFilter() {
        for (ModelCatalog.ModelEntry e : ModelCatalog.getAll()) {
            if ("Uncensored".equals(e.category)) assertEquals(e.name, "No Filter", e.filterType);
        }
        assertTrue(ModelCatalog.getByFilterType("No Filter").stream().filter(e -> "Uncensored".equals(e.category)).count() >= 20);
    }

    @Test public void uncensoredSortedFirstThenFree() {
        List<ModelCatalog.ModelEntry> noFilter = ModelCatalog.getByFilterType("No Filter");
        assertFalse(noFilter.isEmpty());
        assertEquals("Uncensored", noFilter.get(0).category);
        // Innerhalb der Nicht-Uncensored-Blocke kommen Gratis-Modelle vor Bezahl-Modellen
        boolean sawPaid = false;
        for (ModelCatalog.ModelEntry e : noFilter) {
            if ("Uncensored".equals(e.category)) continue;
            if (!e.free) sawPaid = true;
            else assertFalse("Gratis-Modell nach Bezahlt-Modell: " + e.name, sawPaid);
        }
    }

    @Test public void filterTypesAreDisjoint() {
        Set<String> noFilter = new HashSet<>(), filtered = new HashSet<>();
        for (ModelCatalog.ModelEntry e : ModelCatalog.getByFilterType("No Filter")) noFilter.add(e.name);
        for (ModelCatalog.ModelEntry e : ModelCatalog.getByFilterType("Filtered")) filtered.add(e.name);
        noFilter.retainAll(filtered);
        assertTrue(noFilter.isEmpty());
        assertEquals(ModelCatalog.getAll().size(), ModelCatalog.getByFilterType("No Filter").size() + ModelCatalog.getByFilterType("Filtered").size());
    }

    @Test public void everyCatalogProviderIsRegisteredInApiClient() {
        for (String p : ModelCatalog.getProviders()) {
            assertNotNull("Provider fehlt im ApiClient-Register: " + p, ApiClient.getBuiltin(p));
        }
    }

    @Test public void catalogBaseUrlsMatchRegisterDefaults() {
        // Katalog-URL (normalisiert) muss dem Default-Endpunkt des Registers entsprechen - sonst ruft die App
        // je nach Weg (Spinner vs. Fallback) unterschiedliche Endpunkte auf.
        for (ModelCatalog.ModelEntry e : ModelCatalog.getAll()) {
            ProviderInfo b = ApiClient.getBuiltin(e.provider);
            assertNotNull(e.provider, b);
            assertEquals(e.name, ApiClient.normalizeUrl(b.baseUrl, b.type), ApiClient.normalizeUrl(e.apiBase, b.type));
        }
    }

    @Test public void categoriesListedCorrectly() {
        List<String> cats = ModelCatalog.getAllCategories("No Filter");
        assertTrue(cats.contains("Uncensored"));
        assertTrue(cats.contains("Chat"));
        assertTrue(cats.contains("Coding"));
        assertTrue(cats.contains("Reasoning"));
        assertTrue(ModelCatalog.getAllCategories("Filtered").contains("Image"));
    }
}
