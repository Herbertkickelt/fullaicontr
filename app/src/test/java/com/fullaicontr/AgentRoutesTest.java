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

    private static List<String> names(List<ModelCatalog.ModelEntry> l) {
        List<String> out = new ArrayList<>();
        for (ModelCatalog.ModelEntry e : l) out.add(e.name);
        return out;
    }
}
