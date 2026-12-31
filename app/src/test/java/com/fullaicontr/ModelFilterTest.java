package com.fullaicontr;

import org.junit.Test;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import static org.junit.Assert.*;

/** AND-Filter-Semantik für das Modell-Dropdown (Nutzer-Beispiele aus der Anforderung). */
public class ModelFilterTest {

    private static ModelCatalog.ModelEntry m(String name, String category, String filterType,
                                             boolean needsKey, boolean free, String apiBase) {
        return new ModelCatalog.ModelEntry(name, "Prov", "model-id", category, filterType, "Beschreibung",
                needsKey, free, apiBase);
    }

    private static final String ANON_HOST = "https://mxderncultxre-gemma4-31b-uncensored-assistant.hf.space";

    private static List<ModelCatalog.ModelEntry> fixtures() {
        return new ArrayList<>(Arrays.asList(
                m("GPT-5.4 Nano (Pollinations)", "Chat", "Filtered", true, false, "https://gen.pollinations.ai/v1"),
                m("Cydonia 24B", "Uncensored", "No Filter", true, false, "https://openrouter.ai/api/v1"),
                m("Dolphin Venice", "Uncensored", "No Filter", true, false, "https://venice.ai"),
                m("Gemma 4 31B Unzensiert (HF Space, ANONYM)", "Uncensored", "No Filter", false, true, ANON_HOST),
                m("GPT-4o", "Chat", "Filtered", true, false, "https://api.openai.com/v1"),
                m("DeepSeek R1 (OpenRouter :free)", "Reasoning", "Filtered", true, true, "https://openrouter.ai/api/v1")
        ));
    }

    @Test public void noFiltersActiveReturnsEverything() {
        List<ModelCatalog.ModelEntry> in = fixtures();
        assertSame(in, ModelFilter.apply(in, false, false, false, false, false));
    }

    @Test public void paidOnlyShowsOnlyNonFree() {
        for (ModelCatalog.ModelEntry e : ModelFilter.apply(fixtures(), true, false, false, false, false))
            assertTrue(e.name, !e.free);
    }

    @Test public void freeOnlyShowsOnlyFree() {
        for (ModelCatalog.ModelEntry e : ModelFilter.apply(fixtures(), false, true, false, false, false))
            assertTrue(e.name, e.free);
    }

    @Test public void freeAndPaidShowNothing() {
        // "wenn kostenlos und kostenpflichtig ausgewahlt dann nichts anzeigen" (kein Modell ist beides)
        assertTrue(ModelFilter.apply(fixtures(), true, true, false, false, false).isEmpty());
    }

    @Test public void filterlessAndAnonymShowsOnlyAnonymousUncensored() {
        // "filterlose und anonym auf an alles andere auf aus -> nur filterlose und anonyme modelle"
        List<ModelCatalog.ModelEntry> out = ModelFilter.apply(fixtures(), false, false, true, true, false);
        assertEquals(1, out.size());
        assertTrue(out.get(0).name, ModelFilter.isAnonymous(out.get(0)));
        assertEquals("No Filter", out.get(0).filterType);
    }

    @Test public void paidAndFilterlessShowsPaidNoFilterOnes() {
        // "wenn kostenpflichtig und filterlos ausgewahlt ist dann alle kostenpflichtigen [No-Filter] anzeigen"
        List<ModelCatalog.ModelEntry> out = ModelFilter.apply(fixtures(), true, false, false, true, false);
        assertEquals(2, out.size());
        for (ModelCatalog.ModelEntry e : out) {
            assertTrue(e.name, !e.free);
            assertEquals(e.name, "No Filter", e.filterType);
        }
    }

    @Test public void uncensoredOnlyFiltersByCategory() {
        List<ModelCatalog.ModelEntry> out = ModelFilter.apply(fixtures(), false, false, false, false, true);
        assertEquals(3, out.size());
        for (ModelCatalog.ModelEntry e : out) assertEquals(e.name, "Uncensored", e.category);
    }

    @Test public void anonymOnlyMatchesAnonymousEntries() {
        List<ModelCatalog.ModelEntry> out = ModelFilter.apply(fixtures(), false, false, true, false, false);
        assertEquals(1, out.size());
        assertTrue(ModelFilter.isAnonymous(out.get(0)));
    }

    @Test public void isAnonymousIsCaseInsensitiveAndNullSafe() {
        assertTrue(ModelFilter.isAnonymous(m("gemma anonym test", "Uncensored", "No Filter", false, true, ANON_HOST)));
        assertFalse(ModelFilter.isAnonymous(m("GPT-4o", "Chat", "Filtered", true, false, "https://x")));
        assertFalse(ModelFilter.isAnonymous(null));
    }

    @Test public void customProvidersPassThroughFilterLikeCatalogEntries() {
        // Eigene Provider werden wie Katalog-Einträge gefiltert (gleiche Felder)
        List<ModelCatalog.ModelEntry> in = new ArrayList<>();
        in.add(new ModelCatalog.ModelEntry("Mein Bot", "Mein Bot", "x", "Custom", "No Filter", "Eigener Provider", true, false, "https://x"));
        assertTrue(ModelFilter.apply(in, false, true, false, false, false).isEmpty());
        assertEquals(1, ModelFilter.apply(in, true, false, false, false, false).size());
    }
}
