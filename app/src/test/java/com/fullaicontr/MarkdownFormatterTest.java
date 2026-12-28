package com.fullaicontr;

import org.junit.Test;
import java.util.List;
import static org.junit.Assert.*;

/** #16: Tests fuer die Minimal-Markdown-Formatierung von Fließtext. */
public class MarkdownFormatterTest {

    private static void assertRange(List<int[]> ranges, int idx, int start, int end) {
        assertTrue("Range " + idx + " fehlt", ranges.size() > idx);
        assertEquals("start", start, ranges.get(idx)[0]);
        assertEquals("end", end, ranges.get(idx)[1]);
    }

    @Test public void boldMarkersRemovedAndRangeRecorded() {
        MarkdownFormatter.Result r = MarkdownFormatter.format("Ich bin **wichtig** hier.");
        assertEquals("Ich bin wichtig hier.", r.text);
        assertEquals(1, r.bold.size());
        assertRange(r.bold, 0, 8, 15);   // "wichtig"
        assertTrue(r.mono.isEmpty());
    }

    @Test public void inlineCodeMarkersRemoved() {
        MarkdownFormatter.Result r = MarkdownFormatter.format("Nutze `printf` hier");
        assertEquals("Nutze printf hier", r.text);
        assertEquals(1, r.mono.size());
        assertRange(r.mono, 0, 6, 12);   // "printf"
    }

    @Test public void headingIsBoldWithoutHashes() {
        MarkdownFormatter.Result r = MarkdownFormatter.format("## Titel\nText");
        assertEquals("Titel\nText", r.text);
        assertEquals(1, r.bold.size());
        assertRange(r.bold, 0, 0, 5);
    }

    @Test public void bulletsAndNumbers() {
        assertEquals("• a\n• b", MarkdownFormatter.format("- a\n- b").text);
        assertEquals("1. x\n2. y", MarkdownFormatter.format("  1. x\n   2. y").text);
    }

    @Test public void noMarkersMeansNoSpans() {
        MarkdownFormatter.Result r = MarkdownFormatter.format("Ganz normaler Text ohne Formatierung.");
        assertEquals("Ganz normaler Text ohne Formatierung.", r.text);
        assertFalse(r.hasSpans());
    }

    @Test public void unterminatedMarkersStayVerbatim() {
        MarkdownFormatter.Result r = MarkdownFormatter.format("a ** b und ` c");
        assertEquals("a ** b und ` c", r.text);
        assertFalse(r.hasSpans());
    }

    @Test public void boldAndMonoOnSameLineHaveCorrectIndices() {
        MarkdownFormatter.Result r = MarkdownFormatter.format("**A** und `b` und **c**");
        assertEquals("A und b und c", r.text);
        assertEquals(2, r.bold.size());
        assertRange(r.bold, 0, 0, 1);    // "A"
        assertRange(r.bold, 1, 12, 13);  // "c"
        assertEquals(1, r.mono.size());
        assertRange(r.mono, 0, 6, 7);    // "b": A(0) + " und "(1-5) + b(6)
    }

    @Test public void nullAndEmpty() {
        assertEquals("", MarkdownFormatter.format(null).text);
        assertEquals("", MarkdownFormatter.format("").text);
    }

    @Test public void shebangLineIsNotAHeading() {
        MarkdownFormatter.Result r = MarkdownFormatter.format("#!/bin/sh\necho hi");
        assertEquals("#!/bin/sh\necho hi", r.text);
        assertTrue(r.bold.isEmpty());
    }

    @Test public void multipleInlineCodes() {
        MarkdownFormatter.Result r = MarkdownFormatter.format("`a` und `bb`");
        assertEquals("a und bb", r.text);
        assertEquals(2, r.mono.size());
        assertRange(r.mono, 0, 0, 1);    // "a"
        assertRange(r.mono, 1, 6, 8);    // "bb": a(0) + " und "(1-5)
    }
}
