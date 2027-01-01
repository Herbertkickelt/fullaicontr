package com.fullaicontr;

import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class EditorMinimapModelTest {
    @Test public void barsAreBoundedAndPreserveRelativeLineWidths() {
        float[] bars = EditorMinimapModel.bars("a\nlonger\n\nb", 4);
        assertEquals(4, bars.length);
        assertTrue(bars[0] > 0f);
        assertEquals(1f, bars[1], 0f);
        assertEquals(400, EditorMinimapModel.bars(repeat("x\n", 800), 400).length);
    }

    @Test public void lineCountAndTapMappingHandleBoundaries() {
        assertEquals(1, EditorMinimapModel.lineCount(""));
        assertEquals(3, EditorMinimapModel.lineCount("a\nb\n"));
        assertEquals(0, EditorMinimapModel.lineForY(-1, 100, 10));
        assertEquals(9, EditorMinimapModel.lineForY(100, 100, 10));
        assertEquals(0, EditorMinimapModel.lineForY(50, 0, 10));
    }

    private static String repeat(String value, int times) {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < times; i++) text.append(value);
        return text.toString();
    }
}
