package com.fullaicontr;

import org.junit.Test;
import java.util.List;
import static org.junit.Assert.*;

public class EditorParameterHelpTest {
    @Test
    public void parameterHelpTracksCommaPosition() {
        String source = "void run(String name, int count) { }\nvoid test() { run(\"x\", ";
        String hint = EditorParameterHelp.lookup(source, source.length());
        assertTrue(hint, hint.startsWith("run(String name, int count)"));
        assertTrue(hint, hint.contains("Aktiver Parameter 2/2"));
        assertTrue(hint, hint.contains("int count"));
        assertEquals(java.util.Arrays.asList("String name", "int count"),
                EditorParameterHelp.parameterNames(source, "run"));
    }

    @Test
    public void parameterHelpRejectsUnknownMethodAndEmptySignature() {
        assertTrue(EditorParameterHelp.lookup("void other() {}\nother()", 20).contains("keine"));
        assertEquals("", EditorParameterHelp.lookup("plain text", 5));
    }
}
