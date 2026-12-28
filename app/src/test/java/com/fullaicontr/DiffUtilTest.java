package com.fullaicontr;

import org.junit.Test;
import static org.junit.Assert.*;

/** Unified Diff: LCS, Kontextfenster 3, GNU-Range-Format, Cap 2000 Zeilen. */
public class DiffUtilTest {

    @Test
    public void identicalTextsYieldEmptyDiff() throws Exception {
        assertEquals("", DiffUtil.unifiedDiff("a\nb", "a\nb", "f.txt"));
        assertEquals("", DiffUtil.unifiedDiff("", "", "f.txt"));
        assertEquals("", DiffUtil.unifiedDiff(null, "", "f.txt"));
    }

    @Test
    public void insertShowsPlusLineAndContext() throws Exception {
        String diff = DiffUtil.unifiedDiff("a\nb", "a\nX\nb", "f.txt");
        assertTrue(diff, diff.startsWith("--- a/f.txt\n+++ b/f.txt\n"));
        assertTrue(diff, diff.contains("@@ -1,2 +1,3 @@"));
        assertTrue(diff, diff.contains("+X"));
        assertTrue(diff, diff.contains(" a\n"));
        assertFalse(diff, diff.contains("-a"));
    }

    @Test
    public void deleteShowsMinusLine() throws Exception {
        String diff = DiffUtil.unifiedDiff("a\nb\nc", "a\nc", "f.txt");
        assertTrue(diff, diff.contains("-b"));
        assertTrue(diff, diff.contains("@@ -1,3 +1,2 @@"));
        // keine einzigen Einfügezeilen (nur die +++-Headerzeile darf mit + beginnen)
        for (String line : diff.split("\n")) {
            assertFalse(line, line.startsWith("+") && !line.startsWith("+++"));
        }
    }

    @Test
    public void replaceSingleLineWithThreeContextLines() throws Exception {
        String oldText = "1\n2\n3\n4\n5\n6\n7\n8";
        String newText = oldText.replace("5", "5x");
        String diff = DiffUtil.unifiedDiff(oldText, newText, "f.txt");
        // Änderung in Zeile 5, Kontext 3 -> Zeilen 2..8
        assertTrue(diff, diff.contains("@@ -2,7 +2,7 @@"));
        assertTrue(diff, diff.contains("-5\n+5x"));
        assertTrue(diff, diff.contains(" 2\n"));
        assertTrue(diff, diff.contains(" 8"));
    }

    @Test
    public void emptyOldTextIsPureInsert() throws Exception {
        String diff = DiffUtil.unifiedDiff("", "a\nb\nc", "neu.txt");
        assertTrue(diff, diff.contains("@@ -0,0 +1,3 @@"));
        assertTrue(diff, diff.contains("+a"));
        assertTrue(diff, diff.contains("+c"));
    }

    @Test
    public void emptyNewTextIsPureDelete() throws Exception {
        String diff = DiffUtil.unifiedDiff("a\nb", "", "f.txt");
        assertTrue(diff, diff.contains("@@ -1,2 +0,0 @@"));
        assertTrue(diff, diff.contains("-a"));
        assertTrue(diff, diff.contains("-b"));
    }

    @Test
    public void trailingNewlineDoesNotCreateGhostLine() throws Exception {
        String diff = DiffUtil.unifiedDiff("a\n", "a\nb\n", "f.txt");
        assertTrue(diff, diff.contains("+b"));
        // GNU-Format: Einzellänge wird ohne ",1" geschrieben
        assertTrue(diff, diff.contains("@@ -1 +1,2 @@"));
    }

    @Test
    public void multipleChangesProduceSeparateHunks() throws Exception {
        String oldText = "x\n1\n2\n3\n4\n5\n6\n7\n8\n9\nx";
        String newText = "x\n1\nA\n3\n4\n5\n6\n7\nB\n9\nx";
        String diff = DiffUtil.unifiedDiff(oldText, newText, "f.txt");
        assertTrue(diff, diff.contains("-2\n+A"));
        assertTrue(diff, diff.contains("-8\n+B"));
    }

    @Test
    public void hugeDiffIsCappedAt2000Lines() {
        StringBuilder oldSb = new StringBuilder();
        StringBuilder newSb = new StringBuilder();
        for (int i = 0; i < 1500; i++) {
            oldSb.append("alt").append(i).append('\n');
            newSb.append("neu").append(i).append('\n');
        }
        String diff = DiffUtil.unifiedDiff(oldSb.toString(), newSb.toString(), "gross.txt");
        String[] lines = diff.split("\n");
        assertTrue(diff, diff.contains("gekürzt"));
        assertEquals(2001, lines.length);   // 2000 Cap-Zeilen + Marker
    }

    @Test
    public void isDiffDetectsDiffFormat() throws Exception {
        String diff = DiffUtil.unifiedDiff("a", "b", "f");
        assertTrue(DiffUtil.isDiff(diff));
        assertFalse(DiffUtil.isDiff("normaler Text\nohne Diff"));
        assertFalse(DiffUtil.isDiff(null));
    }

    @Test
    public void crlfIsNormalized() throws Exception {
        String diff = DiffUtil.unifiedDiff("a\r\nb", "a\r\nc", "f.txt");
        assertTrue(diff, diff.contains("-b"));
        assertTrue(diff, diff.contains("+c"));
        assertFalse(diff, diff.contains("\r"));
    }
}
