package com.fullaicontr;

import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class EditorFoldingTest {
    @Test public void findsInnermostMultilineBlockAndCollapsesItsBody() {
        String text = "class A {\n  void f() {\n    run();\n  }\n}\n";
        int cursor = text.indexOf("run");
        EditorFolding.FoldRange range = EditorFolding.findRange(text, cursor);
        assertTrue(range != null);
        assertEquals(text.indexOf('{', text.indexOf("void")), range.open);
        assertEquals(text.indexOf('}', text.indexOf("run")), range.close);
        assertEquals("class A {\n  void f() { … 2 Zeilen gefaltet … }\n}\n",
                EditorFolding.collapse(text, range));
    }

    @Test public void ignoresBracesInsideStringsAndComments() {
        String text = "void f() {\n  String s = \"}\"; // {\n  run();\n}\n";
        EditorFolding.FoldRange range = EditorFolding.findRange(text, text.indexOf("run"));
        assertTrue(range != null);
        assertEquals(text.lastIndexOf('}'), range.close);
    }

    @Test public void doesNotFoldSingleLineOrUnmatchedBlocks() {
        assertNull(EditorFolding.findRange("call();", 0));
        assertNull(EditorFolding.findRange("void f() {\n  run();", 12));
    }
}
