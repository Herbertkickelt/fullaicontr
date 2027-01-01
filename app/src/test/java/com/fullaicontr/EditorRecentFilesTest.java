package com.fullaicontr;

import org.junit.Test;
import java.util.Arrays;
import static org.junit.Assert.assertEquals;

public class EditorRecentFilesTest {
    @Test public void movesNewestPathFirstWithoutDuplicatesAndHonorsLimit() {
        assertEquals(Arrays.asList("b.java", "a.java", "c.java"),
                EditorRecentFiles.add(Arrays.asList("a.java", "b.java", "c.java"), "b.java", 3));
    }

    @Test public void ignoresBlankPathsAndHandlesNonPositiveLimit() {
        assertEquals(Arrays.asList("a.java"),
                EditorRecentFiles.add(Arrays.asList("", "a.java"), " ", 4));
        assertEquals(0, EditorRecentFiles.add(Arrays.asList("a.java"), "b.java", 0).size());
    }
}
