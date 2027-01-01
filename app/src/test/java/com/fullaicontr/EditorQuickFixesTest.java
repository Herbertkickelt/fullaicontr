package com.fullaicontr;

import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class EditorQuickFixesTest {
    @Test public void removesOnlyCurrentLineTrailingSpacesAndTabs() {
        EditorQuickFixes.Fix fix = EditorQuickFixes.removeTrailingWhitespace(
                "first  \nsecond\t \nthird", 12);

        assertEquals("first  \nsecond\nthird", fix.text);
        assertEquals(12, fix.cursor);
    }

    @Test public void clampsCursorWhenItWasInsideRemovedWhitespace() {
        EditorQuickFixes.Fix fix = EditorQuickFixes.removeTrailingWhitespace("line   \nnext", 6);

        assertEquals("line\nnext", fix.text);
        assertEquals(4, fix.cursor);
    }

    @Test public void reportsNoFixWhenCurrentLineHasNoTrailingWhitespace() {
        assertNull(EditorQuickFixes.removeTrailingWhitespace("line  \nnext", 9));
    }
}
