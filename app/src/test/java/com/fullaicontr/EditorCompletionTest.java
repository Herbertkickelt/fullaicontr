package com.fullaicontr;

import java.util.Arrays;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class EditorCompletionTest {
    @Test public void suggestsDistinctPrefixMatchesAcrossOpenBuffers() {
        List<String> matches = EditorCompletion.suggestions(
                Arrays.asList("class Main { printValue(); private String primary; }",
                        "printValue(); private String project;"),
                "pri", 3, 10);
        assertEquals(Arrays.asList("primary", "printValue", "private"), matches);
    }

    @Test public void replacesOnlyTheIdentifierPrefixBeforeCursor() {
        EditorCompletion.Result result = EditorCompletion.complete("priValue();", 3, "print");
        assertEquals("printValue();", result.text);
        assertEquals(5, result.cursor);
    }

    @Test public void emptyPrefixAndNoMatchesReturnNoSuggestions() {
        assertTrue(EditorCompletion.suggestions(Arrays.asList("alpha beta"), "", 0, 10).isEmpty());
        assertTrue(EditorCompletion.suggestions(Arrays.asList("alpha beta"), "zzz", 3, 10).isEmpty());
    }

    @Test public void resultCountIsBounded() {
        assertEquals(1, EditorCompletion.suggestions(Arrays.asList("alpha alpine algebra"),
                "al", 2, 1).size());
    }
}
