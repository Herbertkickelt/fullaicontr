package com.fullaicontr;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** Unit-Tests für TaskDashboard (Phase A6): Aggregat-Zeile der Agent-Schritte – reine JVM-Logik. */
public class TaskDashboardTest {

    @Test
    public void addAndComplete() {
        TaskDashboard d = new TaskDashboard();
        d.add("read_file", "src/A.java");
        assertEquals(1, d.size());
        assertTrue(d.render().contains("read_file src/A.java ⏳"));

        d.complete("read_file", "src/A.java", true);
        assertEquals(1, d.size());
        // kein ⏳ mehr für diesen Schritt, stattdessen ✓
        assertFalse(d.render().contains("⏳"));
        assertTrue(d.render().contains("read_file src/A.java ✓"));
    }

    @Test
    public void completeCreatesFailedEntry() {
        TaskDashboard d = new TaskDashboard();
        // nichts läuft → complete hängt neuen ✗-Eintrag an
        d.complete("write_file", "src/B.java", false);
        assertEquals(1, d.size());
        assertTrue(d.render().contains("write_file src/B.java ✗"));
        assertFalse(d.render().contains("⏳"));

        // Fehlerfall bei laufendem Schritt: ⏳ → ✗ (kein neuer Eintrag)
        TaskDashboard d2 = new TaskDashboard();
        d2.add("edit_file", "a.txt");
        d2.complete("edit_file", "a.txt", false);
        assertEquals(1, d2.size());
        assertTrue(d2.render().contains("edit_file a.txt ✗"));
    }

    @Test
    public void capOldest() {
        TaskDashboard d = new TaskDashboard();
        for (int i = 1; i <= 10; i++) d.add("tool" + i, "arg" + i);
        assertEquals(8, d.size());   // Cap

        String r = d.render();
        // älteste (tool1, tool2) rausgeflogen, Reihenfolge der Reste erhalten
        assertFalse(r.contains("tool1 arg1"));
        assertFalse(r.contains("tool2 arg2"));
        assertTrue(r.contains("tool3 arg3 ⏳"));
        assertTrue(r.contains("tool10 arg10 ⏳"));
        assertTrue(r.indexOf("tool3") < r.indexOf("tool10"));

        // complete eines unter den Cap gefallenen Schritts → laut Vertrag Fallback "letzter ⏳"
        // (Neu-Anhängen nur, wenn gar kein ⏳ mehr läuft, siehe completeCreatesFailedEntry)
        d.complete("tool1", "arg1", true);
        assertEquals(8, d.size());
        assertTrue(d.render().contains("tool10 arg10 ✓"));
        assertFalse(d.render().contains("tool1 arg1"));
    }

    @Test
    public void renderEmpty() {
        assertEquals("", new TaskDashboard().render());
        assertEquals(0, new TaskDashboard().size());
    }

    @Test
    public void renderFormat() {
        TaskDashboard d = new TaskDashboard();
        d.add("read_file", "src/A.java");
        d.add("write_file", "src/B.java");
        d.add("task", "coder");
        d.complete("read_file", "src/A.java", true);

        assertEquals("Schritte: read_file src/A.java ✓ · write_file src/B.java ⏳ · task coder ⏳",
                d.render());
    }

    @Test
    public void completeMatchtNachArgSummary() {
        TaskDashboard d = new TaskDashboard();
        d.add("read_file", "src/A.java");
        d.add("read_file", "src/B.java");   // gleicher Name, andere Args

        // nur der letzte ⏳ mit GLEICHEM name + argSummary wird abgeschlossen
        d.complete("read_file", "src/B.java", true);
        String r = d.render();
        assertTrue(r.contains("read_file src/A.java ⏳"));
        assertTrue(r.contains("read_file src/B.java ✓"));

        // danach trifft complete den älteren, noch laufenden A-Eintrag
        d.complete("read_file", "src/A.java", true);
        assertFalse(d.render().contains("⏳"));
    }

    @Test
    public void completeFallsBackToLastRunning() {
        TaskDashboard d = new TaskDashboard();
        d.add("read_file", "src/A.java");
        d.add("write_file", "src/B.java");
        // name+arg passt zu keinem ⏳ → Fallback: letzter ⏳ überhaupt
        d.complete("unknown_tool", "sonstwo", true);
        String r = d.render();
        assertTrue(r.contains("read_file src/A.java ⏳"));
        assertTrue(r.contains("write_file src/B.java ✓"));
        assertFalse(r.contains("unknown_tool"));   // kein Extra-Eintrag, weil Fallback griff
    }
}
