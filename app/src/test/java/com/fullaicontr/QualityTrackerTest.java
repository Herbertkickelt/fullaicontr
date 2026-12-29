package com.fullaicontr;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/** Unit-Tests für QualityTracker (Daumen-Qualitäts-Tracking) + StatsPanel.qualitySummary,
 *  JVM mit echter org.json (#16). */
public class QualityTrackerTest {

    @Test
    public void recordAndCounts() {
        QualityTracker qt = new QualityTracker("{}");
        qt.record("Pollinations", true);
        qt.record("Pollinations", true);
        qt.record("Pollinations", false);
        assertEquals(2, qt.good("Pollinations"));
        assertEquals(1, qt.bad("Pollinations"));
        assertEquals(0, qt.good("Z.ai"));
        assertEquals(0, qt.bad("Z.ai"));

        // Null/leerer Provider wird ignoriert (kein Crash, kein Eintrag)
        qt.record(null, true);
        qt.record("", false);
        assertEquals(0, qt.good(null));
        assertEquals(0, qt.bad(""));
    }

    @Test
    public void ratingThresholds() {
        QualityTracker qt = new QualityTracker("{}");
        assertEquals("keine Daten", qt.rating("Unbekannt"));

        // 3/4 = 0.75 >= 0.6 → gut
        for (int i = 0; i < 3; i++) qt.record("Pollinations", true);
        qt.record("Pollinations", false);
        assertEquals("gut (3/4)", qt.rating("Pollinations"));

        // 1/2 = 0.5 < 0.6 → schlecht
        qt.record("Z.ai", true);
        qt.record("Z.ai", false);
        assertEquals("schlecht (1/2)", qt.rating("Z.ai"));

        // Grenzfall exakt 0.6 (3/5) → noch gut
        QualityTracker edge = new QualityTracker("{}");
        for (int i = 0; i < 3; i++) edge.record("X", true);
        for (int i = 0; i < 2; i++) edge.record("X", false);
        assertEquals("gut (3/5)", edge.rating("X"));

        // Nur 👎 → schlecht
        QualityTracker onlyBad = new QualityTracker("{}");
        onlyBad.record("Y", false);
        onlyBad.record("Y", false);
        assertEquals("schlecht (0/2)", onlyBad.rating("Y"));
    }

    @Test
    public void roundTrip() {
        QualityTracker qt = new QualityTracker("{}");
        qt.record("Pollinations", true);
        qt.record("Pollinations", true);
        qt.record("Pollinations", true);
        qt.record("Pollinations", false);
        qt.record("Z.ai", false);
        qt.record("Z.ai", false);

        String json = qt.toJson();
        assertTrue(json.contains("providers"));
        assertTrue(json.contains("Pollinations"));
        assertTrue(json.contains("\"good\":3"));

        QualityTracker reloaded = new QualityTracker(json);
        assertEquals(3, reloaded.good("Pollinations"));
        assertEquals(1, reloaded.bad("Pollinations"));
        assertEquals(0, reloaded.good("Z.ai"));
        assertEquals(2, reloaded.bad("Z.ai"));
        assertEquals("gut (3/4)", reloaded.rating("Pollinations"));
        assertEquals("schlecht (0/2)", reloaded.rating("Z.ai"));
    }

    @Test
    public void rankedSorting() {
        QualityTracker qt = new QualityTracker("{}");
        // Quote 0.75
        for (int i = 0; i < 3; i++) qt.record("Pollinations", true);
        qt.record("Pollinations", false);
        // Quote 0.5, 2 Bewertungen
        qt.record("Groq", true);
        qt.record("Groq", false);
        // Quote 0.0
        qt.record("Z.ai", false);
        qt.record("Z.ai", false);

        // Gleichstand Quote 0.5: mehr Bewertungen zuerst (3/6 vor 1/2)
        QualityTracker tie = new QualityTracker("{}");
        tie.record("A", true);
        tie.record("A", false);
        tie.record("B", true);
        tie.record("B", false);
        tie.record("B", true);
        tie.record("B", false);
        tie.record("B", true);
        tie.record("B", false);

        List<String[]> ranked = qt.ranked();
        assertEquals(3, ranked.size());
        assertEquals("Pollinations", ranked.get(0)[0]);
        assertEquals("3/4 gut", ranked.get(0)[1]);
        assertEquals("Groq", ranked.get(1)[0]);
        assertEquals("1/2 schlecht", ranked.get(1)[1]);   // 0.5 < 0.6
        assertEquals("Z.ai", ranked.get(2)[0]);
        assertEquals("0/2 schlecht", ranked.get(2)[1]);

        List<String[]> tieRanked = tie.ranked();
        assertEquals(2, tieRanked.size());
        assertEquals("B", tieRanked.get(0)[0]);   // 3/6: gleiche Quote, mehr Bewertungen
        assertEquals("3/6 schlecht", tieRanked.get(0)[1]);
        assertEquals("A", tieRanked.get(1)[0]);
        assertEquals("1/2 schlecht", tieRanked.get(1)[1]);
    }

    @Test
    public void corruptStateSafe() {
        // Garbage-JSON, null, falsche Struktur → leerer State, kein Crash
        for (String broken : new String[]{"{kaputt", null, "", "   ", "{\"providers\":\"keinObjekt\"}"}) {
            QualityTracker qt = new QualityTracker(broken);
            assertEquals(0, qt.good("Pollinations"));
            assertEquals(0, qt.bad("Pollinations"));
            assertEquals("keine Daten", qt.rating("Pollinations"));
            assertTrue(qt.ranked().isEmpty());
            assertEquals("{\"providers\":{}}", qt.toJson());
        }
        // Zahlen-Override an falscher Stelle darf den State nicht lahmlegen
        QualityTracker partial = new QualityTracker("{\"providers\":{\"P\":{\"good\":2,\"bad\":1},\"Q\":5}}");
        assertEquals(2, partial.good("P"));
        assertEquals(1, partial.bad("P"));
    }

    // ---- StatsPanel.qualitySummary ----

    @Test
    public void qualitySummaryEmptySafe() {
        // Null-Tracker und leerer Tracker: kein Crash, "keine Bewertungen"
        String s = StatsPanel.qualitySummary(null);
        assertNotNull(s);
        assertTrue(s.contains("Bewertungen"));
        assertTrue(s.contains("keine Bewertungen"));

        String s2 = StatsPanel.qualitySummary(new QualityTracker("{}"));
        assertNotNull(s2);
        assertTrue(s2.contains("keine Bewertungen"));
        assertFalse(s2.contains("· "));
    }

    @Test
    public void qualitySummaryContainsRanked() {
        QualityTracker qt = new QualityTracker("{}");
        for (int i = 0; i < 3; i++) qt.record("Pollinations", true);
        qt.record("Pollinations", false);
        qt.record("Z.ai", false);
        qt.record("Z.ai", false);

        String s = StatsPanel.qualitySummary(qt);
        assertTrue(s.contains("Bewertungen:"));
        assertTrue(s.contains("· Pollinations: 3/4 gut"));
        assertTrue(s.contains("· Z.ai: 0/2 schlecht"));
        // Reihenfolge: bessere Quote zuerst
        assertTrue(s.indexOf("Pollinations") < s.indexOf("Z.ai"));
        assertFalse(s.contains("keine Bewertungen"));
    }
}
