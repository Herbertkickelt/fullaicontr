package com.fullaicontr;

import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class EditorHistoryTest {
    @Test public void undoRedoAndNewEditsDiscardRedoBranch() {
        EditorHistory history = new EditorHistory("a");
        history.record("ab");
        history.record("abc");

        assertTrue(history.canUndo());
        assertEquals("ab", history.undo());
        assertTrue(history.canRedo());
        assertEquals("abc", history.redo());
        assertEquals("ab", history.undo());
        history.record("ax");
        assertFalse(history.canRedo());
        assertEquals("ab", history.undo());
    }

    @Test public void historyIsBoundedForLargeBufferEdits() {
        EditorHistory history = new EditorHistory(repeat('a', 150_000));
        history.record(repeat('b', 150_000));
        assertFalse(history.canUndo());
        assertEquals(repeat('b', 150_000), history.undo());
    }

    private static String repeat(char value, int count) {
        char[] chars = new char[count];
        java.util.Arrays.fill(chars, value);
        return new String(chars);
    }
}
