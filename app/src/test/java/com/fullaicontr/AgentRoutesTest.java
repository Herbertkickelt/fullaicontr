package com.fullaicontr;

import org.junit.Test;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import static org.junit.Assert.*;

/** Multi-Route-Kandidaten: Nutzer-Wahl -> keyless -> Free-Tier mit Key; Dedupe pro Provider. */
public class AgentRoutesTest {

    private static ModelCatalog.ModelEntry m(String name, String provider, boolean needsKey, boolean free, String category) {
        return new ModelCatalog.ModelEntry(name, provider, "id", category, "No Filter", "d", needsKey, free, "https://x");
    }

    private static final ModelCatalog.ModelEntry USER_PICK = m("GPT-4o", "OpenAI", true, false, "Chat");
    private static final ModelCatalog.ModelEntry HF_ANON = m("Gemma 4 31B Unzensiert (HF Space, ANONYM)", "Gemma 4 Unzensiert (HF Space)", false, true, "Uncensored");
    private static final ModelCatalog.ModelEntry POLLINATIONS = m("Pollinations openai-fast", "Pollinations", false, true, "Chat");
    private static final ModelCatalog.ModelEntry OPENROUTER_FREE = m("DeepSeek R1 :free", "OpenRouter", true, true, "Reasoning");
    private static final ModelCatalog.ModelEntry GROQ_FREE = m("Llama 3.3 70B", "Groq", true, true, "Chat");
    private static final ModelCatalog.ModelEntry PAID_NO_KEY = m("Cydonia 24B", "OpenRouter2", true, false, "Uncensored");
    private static final ModelCatalog.ModelEntry IMAGE = m("DALL-E 3", "OpenAI", true, false, "Image");

    private static List<ModelCatalog.ModelEntry> catalog() {
        return new ArrayList<>(Arrays.asList(USER_PICK, HF_ANON, POLLINATIONS, OPENROUTER_FREE, GROQ_FREE, PAID_NO_KEY, IMAGE));
    }

    @Test public void userPickFirstThenKeylessThenFreeWithKey() {
        Set<String> withKey = new HashSet<>(Arrays.asList("OpenRouter", "Groq"));
        List<ModelCatalog.ModelEntry> c = AgentRoutes.candidates(USER_PICK, catalog(), withKey::contains);
        // Reihenfolge: Nutzer-Wahl, keyless (Katalog-Reihenfolge), free mit Key
        assertEquals(USER_PICK, c.get(0));
        assertEquals(HF_ANON, c.get(1));
        assertEquals(POLLINATIONS, c.get(2));
        assertEquals(OPENROUTER_FREE, c.get(3));
        assertEquals(GROQ_FREE, c.get(4));
        assertEquals(5, c.size());
    }

    @Test public void paidWithoutKeyIsExcluded() {
        List<ModelCatalog.ModelEntry> c = AgentRoutes.candidates(null, catalog(), p -> false);
        // keyless only: HF_ANON + POLLINATIONS (OpenAI-Image ausgeschlossen, PAID_NO_KEY kein Key)
        assertEquals(Arrays.asList(HF_ANON, POLLINATIONS), c);
    }

    @Test public void imageCategoryNeverRouted() {
        ModelCatalog.ModelEntry imgPick = m("DALL-E 3", "OpenAI", true, false, "Image");
        List<ModelCatalog.ModelEntry> c = AgentRoutes.candidates(imgPick, catalog(), p -> false);
        assertFalse(c.stream().anyMatch(e -> "Image".equalsIgnoreCase(e.category)));
    }

    @Test public void providerDeduplicatedKeepingFirst() {
        List<ModelCatalog.ModelEntry> cat = new ArrayList<>(Arrays.asList(
                m("A1", "ProvX", false, true, "Chat"),
                m("A2", "ProvX", true, true, "Chat"),      // zweiter ProvX-Eintrag: nur erster kommt durch
                m("B1", "ProvY", true, true, "Chat")));
        List<ModelCatalog.ModelEntry> c = AgentRoutes.candidates(null, cat, p -> true);
        assertEquals(Arrays.asList("ProvX", "ProvY"), Arrays.asList(c.get(0).provider, c.get(1).provider));
        assertEquals("A1", c.get(0).name);
    }

    @Test public void nullCurrentIsFine() {
        List<ModelCatalog.ModelEntry> c = AgentRoutes.candidates(null, catalog(), p -> false);
        assertEquals(2, c.size());
    }

    // ---------- candidatesAll (∞-Modus: Modell-Pool ohne Provider-Dedupe) ----------

    @Test public void candidatesAllRotatesEveryModelOfFreeProvider() {
        Set<String> withKey = new HashSet<>(Arrays.asList("OpenRouter"));
        List<ModelCatalog.ModelEntry> cat = new ArrayList<>(Arrays.asList(
                m("Free1", "OpenRouter", true, true, "Chat"),
                m("Free2", "OpenRouter", true, true, "Reasoning"),
                m("Free3", "OpenRouter", true, true, "Coding"),
                m("Paid", "OpenRouter", true, false, "Chat"),
                m("Anon", "HF-Space", false, true, "Uncensored")));
        List<ModelCatalog.ModelEntry> c = AgentRoutes.candidatesAll(null, cat, withKey::contains);
        // keyless zuerst, dann ALLE :free-OpenRouter-Modelle (Modell-Rotation!)
        assertEquals(4, c.size());
        assertEquals(Arrays.asList("Anon", "Free1", "Free2", "Free3"), names(c));
    }

    @Test public void candidatesAllStillNoPaidWithoutKeyAndNoImage() {
        List<ModelCatalog.ModelEntry> c = AgentRoutes.candidatesAll(null, catalog(), p -> false);
        assertEquals(Arrays.asList(HF_ANON, POLLINATIONS), c);
    }

    // ---------- reorderByQuality (ROADMAP K5: Qualitäts-informiertes Routing) ----------

    @Test public void reorderQualityFirst() {
        ModelCatalog.ModelEntry a = m("A", "ProvA", false, true, "Chat");
        ModelCatalog.ModelEntry b = m("B", "ProvB", false, true, "Chat");
        ModelCatalog.ModelEntry c = m("C", "ProvC", false, true, "Chat");
        List<ModelCatalog.ModelEntry> routes = new ArrayList<>(Arrays.asList(a, b, c));
        java.util.Map<String, Integer> scores = new java.util.HashMap<>();
        scores.put("ProvC", 2);
        scores.put("ProvA", 1);
        // C (2) zuerst, dann A (1), dann B (fehlend = 0)
        assertEquals(Arrays.asList("C", "A", "B"), names(AgentRoutes.reorderByQuality(routes, scores)));
    }

    @Test public void reorderStableWithoutScores() {
        List<ModelCatalog.ModelEntry> routes = new ArrayList<>(
                Arrays.asList(USER_PICK, HF_ANON, POLLINATIONS, OPENROUTER_FREE, GROQ_FREE));
        // Leere Scores: Original-Reihenfolge bleibt unverändert (stabil)
        assertEquals(routes, AgentRoutes.reorderByQuality(routes, new java.util.HashMap<>()));
        assertEquals(names(routes), names(AgentRoutes.reorderByQuality(routes, null)));
    }

    @Test public void qualityTrackerScoresMap() {
        QualityTracker qt = new QualityTracker("{}");
        qt.record("Pollinations", true);
        qt.record("Pollinations", true);
        qt.record("Pollinations", false);
        // good(2) - bad(1) = 1
        assertEquals(1, qt.scores().get("Pollinations").intValue());
    }

    private static List<String> names(List<ModelCatalog.ModelEntry> l) {
        List<String> out = new ArrayList<>();
        for (ModelCatalog.ModelEntry e : l) out.add(e.name);
        return out;
    }

    // ---------- testedFreeFirst (Start immer mit getestetem Gratis-Anbieter) ----------

    @Test public void testedFreeFirstStartsWithPollinationsThenKeylessThenFree() {
        Set<String> withKey = new HashSet<>(Arrays.asList("OpenRouter", "Groq"));
        Set<String> tested = new HashSet<>(Arrays.asList("Groq"));
        List<ModelCatalog.ModelEntry> c = AgentRoutes.testedFreeFirst(catalog(), withKey::contains, tested);
        assertEquals("Gemma 4 Unzensiert (HF Space)", c.get(0).provider);            // Route 1: ungefiltert + anonym
        assertEquals("Pollinations", c.get(1).provider);            // Route 2: live getestet
        assertEquals("Groq", c.get(2).provider);                    // Route 3: getesteter Free-Tier
        assertEquals("OpenRouter", c.get(3).provider);              // Route 4: ungetesteter Free-Tier
        assertEquals(4, c.size());                                  // kein Paid/OpenAI
    }

    @Test public void testedFreeFirstIgnoresPaidUserPick() {
        // "starte IMMER mit einem getesteten gratis Anbieter" – paid Nutzer-Wahl kommt NICHT vorn
        List<ModelCatalog.ModelEntry> c = AgentRoutes.testedFreeFirst(catalog(), p -> false, null);
        assertFalse(c.contains(USER_PICK));
    }

    @Test public void testedFreeFirstWithoutKeyOrTestsStillOrdersKeylessFirst() {
        List<ModelCatalog.ModelEntry> c = AgentRoutes.testedFreeFirst(catalog(), p -> true, new HashSet<>());
        // ungefiltert-anonym zuerst (Gemma), dann Pollinations, dann free-mit-Key
        assertEquals("Gemma 4 Unzensiert (HF Space)", c.get(0).provider);
        assertEquals("Pollinations", c.get(1).provider);
        assertTrue(c.get(2).provider.equals("OpenRouter") || c.get(2).provider.equals("Groq"));
    }

    // ---------- prioritizeUncensored (Uncensored-Routen zuerst) ----------

    @Test public void prioritizeUncensoredSortsStable() {
        // Beide Uncensored-Entries zuerst (HF_ANON vor PAID_NO_KEY = Original-Reihenfolge),
        // danach alle übrigen in ursprünglicher Reihenfolge (stabil, nichts gefiltert)
        List<ModelCatalog.ModelEntry> out = AgentRoutes.prioritizeUncensored(catalog());
        assertEquals(Arrays.asList(HF_ANON, PAID_NO_KEY, USER_PICK, POLLINATIONS,
                OPENROUTER_FREE, GROQ_FREE, IMAGE), out);
        // Kategorien nicht verändert (nur umsortiert)
        assertEquals("Uncensored", out.get(0).category);
        assertEquals("Uncensored", out.get(1).category);
    }

    @Test public void prioritizeUncensoredWithoutUncensoredUnchanged() {
        List<ModelCatalog.ModelEntry> routes = new ArrayList<>(
                Arrays.asList(USER_PICK, POLLINATIONS, GROQ_FREE));
        assertEquals(routes, AgentRoutes.prioritizeUncensored(routes));
    }
}
