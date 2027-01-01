package com.fullaicontr;

import org.junit.Test;
import java.util.ArrayList;
import java.util.Arrays;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class EditorTabOrderTest {
    @Test public void movesTabsInBothDirectionsAndTracksSelectedIndex() {
        ArrayList<String> tabs = new ArrayList<>(Arrays.asList("a", "b", "c", "d"));
        assertTrue(EditorTabOrder.move(tabs, 1, 3));
        assertEquals(Arrays.asList("a", "c", "d", "b"), tabs);
        assertEquals(2, EditorTabOrder.movedIndex(3, 1, 3));
        assertTrue(EditorTabOrder.move(tabs, 3, 0));
        assertEquals(Arrays.asList("b", "a", "c", "d"), tabs);
        assertEquals(3, EditorTabOrder.movedIndex(2, 3, 0));
    }

    @Test public void rejectsInvalidAndNoOpMoves() {
        ArrayList<String> tabs = new ArrayList<>(Arrays.asList("a"));
        assertFalse(EditorTabOrder.move(tabs, 0, 0));
        assertFalse(EditorTabOrder.move(tabs, -1, 0));
        assertEquals(Arrays.asList("a"), tabs);
    }
}
