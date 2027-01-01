package com.fullaicontr;

import org.junit.Test;
import static org.junit.Assert.assertEquals;

public class EditorMultiEditTest {
    @Test public void replacesAllLiteralNonOverlappingMatches() {
        EditorMultiEdit.Result result = EditorMultiEdit.replaceAll("cat catapult cat", "cat", "dog");
        assertEquals("dog dogapult dog", result.text);
        assertEquals(3, result.replacements);
        assertEquals(3, result.cursor);
    }

    @Test public void emptyTargetDoesNotModifyText() {
        EditorMultiEdit.Result result = EditorMultiEdit.replaceAll("unchanged", "", "x");
        assertEquals("unchanged", result.text);
        assertEquals(0, result.replacements);
        assertEquals(0, EditorMultiEdit.countOccurrences("text", ""));
    }
}
