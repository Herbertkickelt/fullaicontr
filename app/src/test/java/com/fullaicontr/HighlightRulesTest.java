package com.fullaicontr;

import org.junit.Test;
import java.util.List;
import static org.junit.Assert.*;

/**
 * Tests fuer die reine Highlight-Logik ({@link HighlightRules} – ohne Android-Klassen,
 * gleiche Trennung wie MarkdownFormatter). Der Spannable-Teil in SyntaxHighlighter ist
 * wie die ChatAdapter-Spans nicht JVM-testbar und bleibt hier ungetestet.
 */
public class HighlightRulesTest {

    private static int kindAt(List<HighlightRules.Token> tokens, int index) {
        return tokens.get(index).kind;
    }

    // ----- Sprach-Tabelle -----

    @Test public void keywordsNonEmptyForAllTypedLanguages() {
        String[] langs = {"java", "kotlin", "python", "javascript", "typescript", "c", "cpp", "css", "sh", "bash", "sql", "json"};
        for (String lang : langs) {
            assertTrue("Keywords fehlen für " + lang, HighlightRules.keywordsFor(lang).length > 0);
        }
    }

    @Test public void xmlAndMarkdownAreKnownWithoutKeywords() {
        assertTrue(HighlightRules.isKnownLanguage("xml"));
        assertTrue(HighlightRules.isKnownLanguage("html"));
        assertTrue(HighlightRules.isKnownLanguage("md"));
        assertEquals(0, HighlightRules.keywordsFor("xml").length);
        assertEquals(0, HighlightRules.keywordsFor("md").length);
    }

    @Test public void aliasesNormalizeToCanonicalLanguage() {
        assertEquals("kotlin", HighlightRules.canonical("KT"));
        assertEquals("python", HighlightRules.canonical("py"));
        assertEquals("js", HighlightRules.canonical("TypeScript"));
        assertEquals("c", HighlightRules.canonical("c++"));
        assertEquals("sh", HighlightRules.canonical("bash"));
        assertEquals("xml", HighlightRules.canonical("html"));
        assertEquals("md", HighlightRules.canonical("markdown"));
        assertEquals("java", HighlightRules.canonical(" Java "));
        assertTrue(HighlightRules.isKnownLanguage("sql"));
    }

    @Test public void unknownLanguageIsNotKnownAndHasNoKeywords() {
        assertFalse(HighlightRules.isKnownLanguage("brainfuck"));
        assertFalse(HighlightRules.isKnownLanguage(""));
        assertFalse(HighlightRules.isKnownLanguage(null));
        assertEquals(0, HighlightRules.keywordsFor("brainfuck").length);
    }

    // ----- Tokenizing: Keywords mit Wortgrenzen -----

    @Test public void javaKeywordsAndNumbers() {
        //              0123456789
        List<HighlightRules.Token> t = HighlightRules.tokenize("int x = 5;", "java");
        assertEquals(2, t.size());
        assertEquals(HighlightRules.KIND_KEYWORD, kindAt(t, 0));
        assertEquals(0, t.get(0).start);
        assertEquals(3, t.get(0).end);
        assertEquals(HighlightRules.KIND_NUMBER, kindAt(t, 1));
        assertEquals(8, t.get(1).start);
        assertEquals(9, t.get(1).end);
    }

    @Test public void keywordMustBeWholeWord() {
        // "intx" ist ein Identifier, kein Keyword (Wortgrenze)
        List<HighlightRules.Token> t = HighlightRules.tokenize("intx integer", "java");
        assertTrue(t.isEmpty());
    }

    @Test public void hexAndFloatNumbers() {
        List<HighlightRules.Token> t = HighlightRules.tokenize("0xFF 1.5f 42L", "java");
        assertEquals(3, t.size());
        for (HighlightRules.Token tok : t) assertEquals(HighlightRules.KIND_NUMBER, tok.kind);
        assertEquals(4, t.get(0).end - t.get(0).start);   // 0xFF
    }

    // ----- Strings -----

    @Test public void stringTokenWithQuotes() {
        //              012345678901234
        List<HighlightRules.Token> t = HighlightRules.tokenize("s = \"hi\" + x", "java");
        assertEquals(1, t.size());
        assertEquals(HighlightRules.KIND_STRING, kindAt(t, 0));
        assertEquals(4, t.get(0).start);
        assertEquals(8, t.get(0).end);
    }

    @Test public void escapedQuoteDoesNotEndString() {
        List<HighlightRules.Token> t = HighlightRules.tokenize("\"a\\\"b\"", "java");
        assertEquals(1, t.size());
        assertEquals(6, t.get(0).end);   // das ganze \"a\\\"b\" ist ein Token
    }

    @Test public void unterminatedStringEndsAtLineEnd() {
        List<HighlightRules.Token> t = HighlightRules.tokenize("x = \"abc\ny = 1", "python");
        assertEquals(2, t.size());   // String bis Zeilenende, dann die 1 als Zahl
        assertEquals(HighlightRules.KIND_STRING, kindAt(t, 0));
        assertEquals(HighlightRules.KIND_NUMBER, kindAt(t, 1));
    }

    // ----- Kommentare -----

    @Test public void slashSlashCommentInJava() {
        List<HighlightRules.Token> t = HighlightRules.tokenize("x; // rest", "java");
        assertEquals(1, t.size());
        assertEquals(HighlightRules.KIND_COMMENT, kindAt(t, 0));
        assertEquals(3, t.get(0).start);
        assertEquals(10, t.get(0).end);
    }

    @Test public void hashCommentInPythonButNotInJava() {
        assertEquals(HighlightRules.KIND_COMMENT, kindAt(HighlightRules.tokenize("# hinweis", "python"), 0));
        assertTrue(HighlightRules.tokenize("# hinweis", "java").isEmpty());
    }

    @Test public void hashInsideWordIsNoComment() {
        assertTrue(HighlightRules.tokenize("a#b", "python").isEmpty());
    }

    @Test public void sqlDashDashComment() {
        List<HighlightRules.Token> t = HighlightRules.tokenize("SELECT 1 -- alles", "sql");
        assertEquals(HighlightRules.KIND_KEYWORD, kindAt(t, 0));
        assertEquals(HighlightRules.KIND_NUMBER, kindAt(t, 1));
        assertEquals(HighlightRules.KIND_COMMENT, kindAt(t, 2));
    }

    @Test public void blockCommentInJava() {
        //              012345678901234567
        List<HighlightRules.Token> t = HighlightRules.tokenize("x /* mitte */ y", "java");
        assertEquals(1, t.size());
        assertEquals(HighlightRules.KIND_COMMENT, kindAt(t, 0));
        assertEquals(2, t.get(0).start);
        assertEquals(13, t.get(0).end);   // "x /* mitte */" = Indizes 0..12
    }

    @Test public void unterminatedBlockCommentRunsToEnd() {
        List<HighlightRules.Token> t = HighlightRules.tokenize("/* offen", "css");
        assertEquals(1, t.size());
        assertEquals(8, t.get(0).end);
    }

    @Test public void xmlBlockComment() {
        List<HighlightRules.Token> t = HighlightRules.tokenize("<!-- weg --> rest", "xml");
        assertEquals(1, t.size());
        assertEquals(HighlightRules.KIND_COMMENT, kindAt(t, 0));
        assertEquals(12, t.get(0).end);   // "<!-- weg -->" = Indizes 0..11
    }

    // ----- Unbekannte / leere Sprache: keine Keywords, aber Strings/Kommentare/Zahlen -----

    @Test public void unknownLanguageStillFindsStringCommentNumber() {
        List<HighlightRules.Token> t = HighlightRules.tokenize("# hinweis\nx = 'str' 123", "brainfuck");
        assertEquals(3, t.size());
        assertEquals(HighlightRules.KIND_COMMENT, kindAt(t, 0));
        assertEquals(HighlightRules.KIND_STRING, kindAt(t, 1));
        assertEquals(HighlightRules.KIND_NUMBER, kindAt(t, 2));
    }

    @Test public void emptyLanguageStillFindsStringsAndNumbers() {
        List<HighlightRules.Token> t = HighlightRules.tokenize("\"s\" 7", "");
        assertEquals(2, t.size());
        assertEquals(HighlightRules.KIND_STRING, kindAt(t, 0));
        assertEquals(HighlightRules.KIND_NUMBER, kindAt(t, 1));
    }

    // ----- Robustheit -----

    @Test public void nullAndEmptyAreSafe() {
        assertTrue(HighlightRules.tokenize(null, "java").isEmpty());
        assertTrue(HighlightRules.tokenize("", "java").isEmpty());
        assertEquals(0, HighlightRules.countLines(null));
        assertEquals(0, HighlightRules.countLines(""));
    }

    @Test public void countLinesCountsNewlines() {
        assertEquals(1, HighlightRules.countLines("a"));
        assertEquals(3, HighlightRules.countLines("a\nb\nc"));
        assertTrue(HighlightRules.MAX_LINES > 0);
    }

    @Test public void jsonTrueFalseNullAreKeywords() {
        List<HighlightRules.Token> t = HighlightRules.tokenize("{\"k\": true, \"n\": null}", "json");
        assertEquals(4, t.size());   // "k" / true / "n" / null
        assertEquals(HighlightRules.KIND_STRING, kindAt(t, 0));
        assertEquals(HighlightRules.KIND_KEYWORD, kindAt(t, 1));
        assertEquals(HighlightRules.KIND_STRING, kindAt(t, 2));
        assertEquals(HighlightRules.KIND_KEYWORD, kindAt(t, 3));
    }
}
