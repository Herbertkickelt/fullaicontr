package com.fullaicontr;

import org.junit.Test;
import static org.junit.Assert.assertEquals;

public class EditorInputTest {
    @Test public void tabReplacesSelectionAndLeavesCursorAfterIndent() {
        EditorInput.Edit edit = EditorInput.insertIndent("abXYcd", 2, 4, 4);
        assertEquals("ab    cd", edit.text);
        assertEquals(6, edit.cursor);
    }

    @Test public void enterCopiesLeadingWhitespaceFromCurrentLine() {
        EditorInput.Edit edit = EditorInput.insertNewlineWithIndent("class A {\n    run();", 20, 20);
        assertEquals("class A {\n    run();\n    ", edit.text);
        assertEquals(edit.text.length(), edit.cursor);
    }

    @Test public void enterHandlesFirstLineAndReversedSelection() {
        EditorInput.Edit first = EditorInput.insertNewlineWithIndent("abc", 1, 1);
        assertEquals("a\nbc", first.text);
        assertEquals(2, first.cursor);

        EditorInput.Edit reversed = EditorInput.insertIndent("abcd", 3, 1, 2);
        assertEquals("a  d", reversed.text);
        assertEquals(3, reversed.cursor);
    }

    @Test public void tabModeSupportsTabsAndAlternateIndentSizes() {
        EditorInput.Edit tabs = EditorInput.insertIndent("x", 1, 1, 4, false);
        assertEquals("x\t", tabs.text);
        assertEquals(2, tabs.cursor);

        EditorInput.Edit two = EditorInput.insertIndent("a", 1, 1, 2, true);
        assertEquals("a  ", two.text);
        assertEquals(3, two.cursor);
    }
}
