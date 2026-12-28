package com.fullaicontr;

import org.junit.Test;
import java.util.List;
import static org.junit.Assert.*;

/** #16: Tests fuer den Code-Block-Parser, der die Code-Boxen in Bot-Antworten erzeugt. */
public class CodeBlockParserTest {

    private static List<CodeBlockParser.Segment> parse(String s) { return CodeBlockParser.parse(s); }
    private static void assertSegment(CodeBlockParser.Segment s, boolean isCode, String text, String lang) {
        assertEquals("isCode", isCode, s.isCode);
        assertEquals("text", text, s.text);
        assertEquals("lang", lang, s.lang);
    }

    @Test public void plainTextWithoutCode() {
        List<CodeBlockParser.Segment> s = parse("Hallo Welt");
        assertEquals(1, s.size());
        assertSegment(s.get(0), false, "Hallo Welt", "");
    }

    @Test public void fencedBlockWithLanguage() {
        List<CodeBlockParser.Segment> s = parse("Hier ist Code:\n```java\nint x = 1;\nSystem.out.println(x);\n```\nUnd danach Text.");
        assertEquals(3, s.size());
        assertSegment(s.get(0), false, "Hier ist Code:", "");
        assertSegment(s.get(1), true, "int x = 1;\nSystem.out.println(x);", "java");
        assertSegment(s.get(2), false, "Und danach Text.", "");
    }

    @Test public void unclosedFenceRestIsCode() {
        // LLMs brechen oft mitten im Code ab - der Rest darf nicht als Fließtext verschwinden
        List<CodeBlockParser.Segment> s = parse("Vorweg: ```python\nprint(1)\n\nprint(2)");
        assertEquals(2, s.size());
        assertSegment(s.get(0), false, "Vorweg:", "");
        assertSegment(s.get(1), true, "print(1)\n\nprint(2)", "python");
    }

    @Test public void tildeFence() {
        // Nachricht beginnt direkt mit dem Zaun: kein fuehrendes Text-Segment
        List<CodeBlockParser.Segment> s = parse("~~~js\nlet a = 2;\n~~~\nende");
        assertEquals(2, s.size());
        assertSegment(s.get(0), true, "let a = 2;", "js");
        assertSegment(s.get(1), false, "ende", "");
    }

    @Test public void inlineCodeIsNotABlock() {
        String t = "Nur `inline` und a ```b``` c, kein Block";
        List<CodeBlockParser.Segment> s = parse(t);
        assertEquals(1, s.size());
        assertFalse(s.get(0).isCode);
        assertEquals(t, s.get(0).text);
        assertFalse(CodeBlockParser.containsCode(t));
    }

    @Test public void fenceMidLineKeepsTextBefore() {
        List<CodeBlockParser.Segment> s = parse("So geht's: ```bash\nls -la\n```");
        assertEquals(2, s.size());
        assertSegment(s.get(0), false, "So geht's:", "");
        assertSegment(s.get(1), true, "ls -la", "bash");
    }

    @Test public void windowsLineEndings() {
        List<CodeBlockParser.Segment> s = parse("A\r\n```\r\nx = 1;\r\n```\r\nB");
        assertEquals(3, s.size());
        assertSegment(s.get(0), false, "A", "");
        assertSegment(s.get(1), true, "x = 1;", "");
        assertSegment(s.get(2), false, "B", "");
    }

    @Test public void multipleBlocksAlternate() {
        List<CodeBlockParser.Segment> s = parse("a\n```\n1\n```\nb\n```\n2\n```\nc");
        assertEquals(5, s.size());
        assertFalse(s.get(0).isCode); assertTrue(s.get(1).isCode); assertFalse(s.get(2).isCode);
        assertTrue(s.get(3).isCode); assertFalse(s.get(4).isCode);
        assertEquals("1", s.get(1).text);
        assertEquals("2", s.get(3).text);
        assertEquals("b", s.get(2).text);
    }

    @Test public void emptyCodeBlock() {
        List<CodeBlockParser.Segment> s = parse("```\n```");
        assertEquals(1, s.size());
        assertTrue(s.get(0).isCode);
        assertEquals("", s.get(0).text);
    }

    @Test public void languageIsTrimmed() {
        assertEquals("python", parse("```  python  \nx\n```").get(0).lang);
    }

    @Test public void codeKeepsBlankLinesAndIndentation() {
        String code = "def f():\n    if True:\n\n        return 1";
        assertEquals(code, parse("```\n" + code + "\n```").get(0).text);
    }

    @Test public void nullAndEmpty() {
        assertTrue(parse(null).isEmpty());
        assertTrue(parse("").isEmpty());
    }

    @Test public void textSegmentsAreTrimmed() {
        List<CodeBlockParser.Segment> s = parse("\n\nText\n\n```\nx\n```\n\n");
        assertSegment(s.get(0), false, "Text", "");
        assertEquals(2, s.size());
    }

    @Test public void containsCode() {
        assertFalse(CodeBlockParser.containsCode("nix"));
        assertTrue(CodeBlockParser.containsCode("```\nx\n```"));
        assertTrue(CodeBlockParser.containsCode("a\n```"));
    }
}
