package com.fullaicontr;

import org.junit.Test;
import java.util.List;
import static org.junit.Assert.*;

public class EditorInlayHintsTest {
    @Test
    public void declarationAndCallHintsAreBoundedAndLineAware() {
        String source = "class Demo {\n"
                + "  void run(String name, int count) { }\n"
                + "  int value = 42;\n"
                + "  void test() { run(\"x\", 2); }\n}";
        List<EditorInlayHints.Hint> hints = EditorInlayHints.hints(source);
        assertFalse(hints.isEmpty());
        assertTrue(hints.stream().anyMatch(h -> h.line == 3 && h.text.contains("value")));
        assertTrue(hints.stream().anyMatch(h -> h.line == 4 && h.text.contains("run")));
        assertTrue(hints.size() <= 100);
    }

    @Test
    public void oversizedInputIsSafelyTruncated() {
        String source = "int value = 1;\n" + repeat('x', 1_000_001);
        List<EditorInlayHints.Hint> hints = EditorInlayHints.hints(source);
        assertNotNull(hints);
        assertTrue(hints.size() <= 100);
    }

    private static String repeat(char value, int count) {
        char[] chars = new char[count];
        java.util.Arrays.fill(chars, value);
        return new String(chars);
    }
}
