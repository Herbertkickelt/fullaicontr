package com.fullaicontr;

import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class EditorFormattingTest {
    @Test public void formatsJsonObjectsAndLeavesValidPrimitivesValid() throws Exception {
        String formatted = EditorFormatting.formatJson("{\"name\":\"Ada\",\"enabled\":true}");
        assertTrue(formatted.contains("\n  "));
        assertTrue(formatted.contains("\"name\": \"Ada\""));
        assertTrue(formatted.contains("\"enabled\": true"));
        assertEquals("\"text\"", EditorFormatting.formatJson("\"text\""));
    }

    @Test(expected = IllegalArgumentException.class)
    public void rejectsJsonWithTrailingContent() throws Exception {
        EditorFormatting.formatJson("{\"ok\":true} trailing");
    }

    @Test public void formatsXmlAndPreservesWhetherDeclarationWasPresent() throws Exception {
        String formatted = EditorFormatting.formatXml("<root><item>value</item></root>");
        assertEquals("<root>\n  <item>value</item>\n</root>", formatted);
        String declared = EditorFormatting.formatXml(
                "<?xml version=\"1.0\"?><root><item/></root>");
        assertEquals(true, declared.startsWith("<?xml"));
    }

    @Test(expected = Exception.class)
    public void rejectsXmlDocumentTypes() throws Exception {
        EditorFormatting.formatXml("<!DOCTYPE root SYSTEM 'file:///missing'><root/>");
    }

    @Test public void removesTrailingWhitespaceAndKeepsLineEndingStyle() {
        assertEquals("first\r\nsecond\r\n",
                EditorFormatting.formatWhitespace("first  \r\nsecond\t\r\n \r\n"));
        assertEquals("", EditorFormatting.formatWhitespace(" \t\r\n"));
    }
}
