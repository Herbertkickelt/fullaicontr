package com.fullaicontr;

import org.junit.Test;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class EditorKeymapTest {
    @Test public void supportsConfigurableControlAndMetaPrimaryModifiers() {
        assertTrue(EditorKeymap.isPrimaryModifierPressed(true, false, "ctrl"));
        assertFalse(EditorKeymap.isPrimaryModifierPressed(false, true, "ctrl"));
        assertTrue(EditorKeymap.isPrimaryModifierPressed(false, true, "meta"));
        assertFalse(EditorKeymap.isPrimaryModifierPressed(true, false, "meta"));
        assertTrue(EditorKeymap.isPrimaryModifierPressed(true, false, "unknown"));
    }
}
