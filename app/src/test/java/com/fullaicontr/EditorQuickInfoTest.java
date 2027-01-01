package com.fullaicontr;

import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class EditorQuickInfoTest {
    @Test public void findsIdentifierAtOrImmediatelyBeforeCursor() {
        assertEquals("method", EditorQuickInfo.identifierAt("method()", 3));
        assertEquals("method", EditorQuickInfo.identifierAt("method()", 6));
        assertEquals("", EditorQuickInfo.identifierAt("()", 1));
    }

    @Test public void returnsLocalSignatureAndAdjacentJavadoc() {
        String source = "/** Run the task. */\npublic void runTask(int count) {\n}\n";
        String info = EditorQuickInfo.lookup(source, source.indexOf("runTask"), "");
        assertTrue(info.contains("Run the task."));
        assertTrue(info.contains("public void runTask(int count)"));
    }

    @Test public void doesNotReportDeclarationWhenSymbolIsNotLocallyDefined() {
        assertTrue(EditorQuickInfo.lookup("runTask();", 2, "")
                .contains("Keine lokale Deklaration gefunden"));
    }
}
