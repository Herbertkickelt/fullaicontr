package com.fullaicontr;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.*;

/**
 * Tests fuer den Remote-Katalog-Refresh: CatalogRemote (parse/fetch/toJsonForSave) und
 * den Override-Merge in ModelCatalog (applyOverrides / getAll).
 * Remote-Overrides sind statisch -> JEDES Testziel setzt sie in @Before/@After zurueck,
 * damit ModelCatalogTest & Co. immer den unveraenderten Basis-Katalog sehen.
 */
public class CatalogRemoteTest {

    /** Kohere-Basis-URL wie im Katalog (registered in ApiClient). */
    private static final String COHERE_BASE = "https://api.cohere.ai/compatibility/v1";

    @Before public void reset() { ModelCatalog.clearRemote(); }
    @After  public void cleanup() { ModelCatalog.clearRemote(); }

    // ---- Hilfen ----

    private static ModelCatalog.ModelEntry e(String name, String prov, String id, String desc) {
        return new ModelCatalog.ModelEntry(name, prov, id, "Chat", "No Filter",
                desc, true, true, "https://x.example/v1");
    }

    private static int countBy(List<ModelCatalog.ModelEntry> list, String prov, String id) {
        int n = 0;
        for (ModelCatalog.ModelEntry e : list) if (e.provider.equals(prov) && e.modelId.equals(id)) n++;
        return n;
    }

    private static ModelCatalog.ModelEntry find(List<ModelCatalog.ModelEntry> list, String prov, String id) {
        for (ModelCatalog.ModelEntry e : list) if (e.provider.equals(prov) && e.modelId.equals(id)) return e;
        return null;
    }

    private static final String HAPPY_JSON =
            "{\"replace\":[{\"name\":\"Command A (Cohere)\",\"provider\":\"Cohere\","
            + "\"modelId\":\"command-a-03-2025\",\"category\":\"Reasoning\",\"filterType\":\"Filtered\","
            + "\"description\":\"Neu\",\"needsKey\":true,\"free\":false,"
            + "\"apiBase\":\"https://api.cohere.com/v2\"}]}";

    // ---- parse ----

    @Test public void parseHappyPathAlleFelder() {
        List<ModelCatalog.ModelEntry> out = CatalogRemote.parse(HAPPY_JSON);
        assertEquals(1, out.size());
        ModelCatalog.ModelEntry e = out.get(0);
        assertEquals("Command A (Cohere)", e.name);
        assertEquals("Cohere", e.provider);
        assertEquals("command-a-03-2025", e.modelId);
        assertEquals("Reasoning", e.category);
        assertEquals("Filtered", e.filterType);
        assertEquals("Neu", e.description);
        assertTrue(e.needsKey);
        assertFalse(e.free);
        assertEquals("https://api.cohere.com/v2", e.apiBase);
    }

    @Test public void parseDefaultsKonsistent() {
        String json = "{\"replace\":[{\"name\":\"N\",\"provider\":\"P\",\"modelId\":\"m\","
                + "\"apiBase\":\"https://x/v1\"}]}";
        ModelCatalog.ModelEntry e = CatalogRemote.parse(json).get(0);
        assertEquals("Chat", e.category);
        assertEquals("No Filter", e.filterType);
        assertTrue("needsKey default true", e.needsKey);
        assertFalse("free default false", e.free);
        assertEquals("", e.description);
    }

    @Test public void parseSkipsInvalid() {
        String json = "{\"replace\":["
                + "{\"provider\":\"P\",\"modelId\":\"m\",\"apiBase\":\"https://x/v1\"},"            // ohne name
                + "{\"name\":\"n\",\"provider\":\"P\",\"apiBase\":\"https://x/v1\"},"               // ohne modelId
                + "{\"name\":\"n\",\"provider\":\"P\",\"modelId\":\"m\"},"                          // ohne apiBase
                + "{\"name\":\" \",\"provider\":\"P\",\"modelId\":\"m\",\"apiBase\":\"https://x/v1\"}," // leerer name
                + "42,"                                                                             // kein Objekt
                + "{\"name\":\"gut\",\"provider\":\"P\",\"modelId\":\"m\",\"apiBase\":\"https://x/v1\"}"
                + "]}";
        List<ModelCatalog.ModelEntry> out = CatalogRemote.parse(json);
        assertEquals(1, out.size());
        assertEquals("gut", out.get(0).name);
    }

    @Test public void parseEmptyBrokenNull() {
        assertTrue(CatalogRemote.parse(null).isEmpty());
        assertTrue(CatalogRemote.parse("").isEmpty());
        assertTrue(CatalogRemote.parse("   ").isEmpty());
        assertTrue("Objekt ohne 'replace'", CatalogRemote.parse("{}").isEmpty());
        try {
            CatalogRemote.parse("definitiv { kein json");
            fail("Kaputtes JSON muss werfen");
        } catch (IllegalArgumentException expected) { }
    }

    // ---- applyOverrides / Merge ----

    @Test public void applyOverridesReplacesMatchKeepsOthersKeinDuplikat() {
        List<ModelCatalog.ModelEntry> basis = Arrays.asList(
                e("A", "ProvX", "m1", "alt"),
                e("B", "ProvY", "m2", "bleibt"));
        ModelCatalog.applyRemote(Collections.singletonList(e("A neu", "ProvX", "m1", "neu-desc")));

        List<ModelCatalog.ModelEntry> merged = ModelCatalog.applyOverrides(basis);
        assertEquals(2, merged.size());
        // Basis-Reihenfolge bleibt: uebrig gebliebener Basis-Eintrag zuerst, Override-Block hinten
        assertEquals("B bleibt unveraendert", "bleibt", merged.get(0).description);
        assertEquals("m1-neu ersetzt alten Eintrag", "neu-desc", merged.get(1).description);
        assertEquals("A neu", merged.get(1).name);
        assertEquals("kein Duplikat fuer ProvX+m1", 1, countBy(merged, "ProvX", "m1"));
        assertEquals("ProvY+m2 noch da", 1, countBy(merged, "ProvY", "m2"));
    }

    @Test public void applyOverridesAddsForeignProviderModel() {
        List<ModelCatalog.ModelEntry> basis = Arrays.asList(
                e("A", "ProvX", "m1", "alt"),
                e("B", "ProvY", "m2", "bleibt"));
        ModelCatalog.applyRemote(Collections.singletonList(e("Neu", "ProvZ", "m3", "zusaetzlich")));

        List<ModelCatalog.ModelEntry> merged = ModelCatalog.applyOverrides(basis);
        assertEquals("Fremder Override wird zusaetzlich aufgenommen", 3, merged.size());
        assertEquals(1, countBy(merged, "ProvZ", "m3"));
        assertEquals(1, countBy(merged, "ProvX", "m1"));
        assertEquals(1, countBy(merged, "ProvY", "m2"));
        assertEquals("Override-Block haengt hinten an", "zusaetzlich", merged.get(2).description);
    }

    @Test public void applyOverridesOhneOverridesBasisUnveraendert() {
        List<ModelCatalog.ModelEntry> basis = Arrays.asList(e("A", "ProvX", "m1", "a"), e("B", "ProvY", "m2", "b"));
        assertSame("Ohne Overrides keine Kopie", basis, ModelCatalog.applyOverrides(basis));
    }

    @Test public void applyRemoteDefensiveCopyUndClear() {
        List<ModelCatalog.ModelEntry> src = new ArrayList<>();
        src.add(e("A", "ProvX", "m1", "x"));
        ModelCatalog.applyRemote(src);
        assertEquals(1, ModelCatalog.getRemoteOverrides().size());
        src.clear(); // Quelle nachtraeglich aendern darf den Store nicht treffen
        assertEquals("Store ist eine Kopie", 1, ModelCatalog.getRemoteOverrides().size());
        try {
            ModelCatalog.getRemoteOverrides().add(e("X", "P", "i", ""));
            fail("Override-Liste ist immutable");
        } catch (UnsupportedOperationException expected) { }

        ModelCatalog.applyRemote(null); // null = leeren
        assertTrue(ModelCatalog.getRemoteOverrides().isEmpty());
        ModelCatalog.clearRemote();
        assertTrue(ModelCatalog.getRemoteOverrides().isEmpty());
    }

    // ---- getAll()-Merge (statischer Basis-Katalog) ----

    @Test public void getAllEnthaeltOverrideStattAltemModell() {
        // Basis enthaelt das Cohere-Modell
        assertTrue(countBy(ModelCatalog.getAll(), "Cohere", "command-a-03-2025") == 1);

        ModelCatalog.applyRemote(Collections.singletonList(new ModelCatalog.ModelEntry(
                "Command A (NEU)", "Cohere", "command-a-03-2025", "Chat", "No Filter",
                "ersetzt per Remote", true, false, COHERE_BASE)));
        assertEquals(1, ModelCatalog.getRemoteOverrides().size());

        List<ModelCatalog.ModelEntry> all = ModelCatalog.getAll();
        assertEquals("genau ein Eintrag fuer Cohere+command-a", 1, countBy(all, "Cohere", "command-a-03-2025"));
        assertEquals("Command A (NEU)", find(all, "Cohere", "command-a-03-2025").name);
        assertEquals("ersetzt per Remote", find(all, "Cohere", "command-a-03-2025").description);

        // Merge-Verhalten gilt auch fuer getByFilterType (leitet auf getAll() weiter)
        int mergedSize = all.size();
        int filterSize = ModelCatalog.getByFilterType("No Filter").size()
                + ModelCatalog.getByFilterType("Filtered").size();
        assertEquals("Override darf Filter-Relation nicht brechen", mergedSize, filterSize);
    }

    @Test public void getAllNachClearWiederBasis() {
        int baseSize = ModelCatalog.getAll().size();
        ModelCatalog.applyRemote(Collections.singletonList(e("Neu", "ProvZ", "m3", "x")));
        assertEquals(baseSize + 1, ModelCatalog.getAll().size());
        ModelCatalog.clearRemote();
        assertEquals(baseSize, ModelCatalog.getAll().size());
    }

    @Test public void getRemoteOverridesInGetAllEnthalten() {
        ModelCatalog.ModelEntry o = new ModelCatalog.ModelEntry(
                "Test Override", "ProvZ", "m9", "Chat", "No Filter", "d", true, true, "https://x.example/v1");
        ModelCatalog.applyRemote(Collections.singletonList(o));
        assertTrue(ModelCatalog.getAll().contains(o));
    }

    // ---- fetch / applyFromUrl (kein Live-HTTP) ----

    @Test public void fetchLehntNichtHttpAb() {
        for (String url : new String[]{"file:///etc/hosts", "ftp://example.com/cat.json",
                "content://irgendwas", "httpx://example.com"}) {
            try {
                CatalogRemote.fetch(url);
                fail("Sollte abgelehnt werden: " + url);
            } catch (IllegalArgumentException expected) { }
        }
        try { CatalogRemote.fetch(null); fail("null-URL muss werfen"); }
        catch (IllegalArgumentException expected) { }
    }

    @Test public void applyFromUrlWirftBeiUngueltigerUrl() {
        try {
            CatalogRemote.applyFromUrl("file:///tmp/catalog.json");
            fail("applyFromUrl mit file:// muss werfen");
        } catch (IllegalArgumentException expected) { }
        // Beim Fehlschlag darf nichts gemerged worden sein
        assertTrue(ModelCatalog.getRemoteOverrides().isEmpty());
    }

    // ---- toJsonForSave (lokale Spiegelung) ----

    @Test public void toJsonForSaveRoundtripVerlustfrei() {
        List<ModelCatalog.ModelEntry> in = CatalogRemote.parse(HAPPY_JSON);
        String json = CatalogRemote.toJsonForSave(in);
        assertTrue(json.contains("\"replace\""));

        List<ModelCatalog.ModelEntry> out = CatalogRemote.parse(json);
        assertEquals(in.size(), out.size());
        ModelCatalog.ModelEntry a = in.get(0), b = out.get(0);
        assertEquals(a.name, b.name);
        assertEquals(a.provider, b.provider);
        assertEquals(a.modelId, b.modelId);
        assertEquals(a.category, b.category);
        assertEquals(a.filterType, b.filterType);
        assertEquals(a.description, b.description);
        assertEquals(a.needsKey, b.needsKey);
        assertEquals(a.free, b.free);
        assertEquals(a.apiBase, b.apiBase);

        assertTrue("toJsonForSave(null) liefert gueltiges leeres JSON",
                !CatalogRemote.toJsonForSave(null).isEmpty());
    }
}
