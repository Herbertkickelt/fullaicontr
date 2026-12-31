package com.fullaicontr;

import org.junit.Test;
import static org.junit.Assert.assertEquals;

public class EditorLineNumbersTest {
    @Test public void rendersLineNumbersIncludingEmptyAndTrailingLines() {
        assertEquals("1", EditorLineNumbers.gutterText(""));
        assertEquals("1\n2\n3", EditorLineNumbers.gutterText("one\ntwo\n"));
        assertEquals(3, EditorLineNumbers.lineCount("one\ntwo\n"));
    }

    @Test public void resolvesLineOffsetsAndRejectsOutOfRangeLines() {
        assertEquals(0, EditorLineNumbers.offsetForLine("one\ntwo", 1));
        assertEquals(4, EditorLineNumbers.offsetForLine("one\ntwo", 2));
        assertEquals(-1, EditorLineNumbers.offsetForLine("one\ntwo", 3));
        assertEquals(8, EditorLineNumbers.offsetForLine("one\ntwo\n", 3));
        assertEquals(-1, EditorLineNumbers.offsetForLine("one\ntwo", 0));
        assertEquals(-1, EditorLineNumbers.offsetForLine("one\ntwo", 4));
    }
}
