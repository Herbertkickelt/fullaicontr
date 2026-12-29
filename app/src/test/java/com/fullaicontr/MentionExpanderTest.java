package com.fullaicontr;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.io.File;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.Assert.*;

/** MentionExpander: Block-Format, Fehlertoleranz, Cache, Limits und Gesamt-Cap. */
public class MentionExpanderTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private Workspace ws;

    @Before
    public void setUp() {
        ws = new Workspace(tmp.getRoot());
    }

    private void write(String relPath, String content) throws Exception {
        ws.writeFile(ws.resolve(relPath), content);
    }

    /** Einfacher In-Memory-FileSource mit Read-Zähler. */
    private static class CountingSource implements MentionExpander.FileSource {
        final Map<String, String> files = new LinkedHashMap<>();
        final AtomicInteger reads = new AtomicInteger();

        @Override
        public String read(String relPath) {
            reads.incrementAndGet();
            return files.get(relPath); // null = nicht lesbar
        }
    }

    // ---------- expandiert Block-Format ----------

    @Test
    public void expandsFileContent() throws Exception {
        write("src/Main.java", "public class Main {}");
        String out = MentionExpander.expand("Schau @src/Main.java bitte",
                MentionExpander.forWorkspace(ws));
        assertTrue(out.contains("Schau "));
        assertTrue(out.contains(" bitte"));
        assertTrue(out.contains("[Datei: src/Main.java]"));
        assertTrue(out.contains("public class Main {}"));
        assertTrue(out.contains("[Ende: src/Main.java]"));
        // Block-Zusammensetzung exakt
        assertTrue(out.contains("[Datei: src/Main.java]\npublic class Main {}\n[Ende: src/Main.java]"));
        assertFalse(out.contains("@src/Main.java"));
    }

    // ---------- nicht existierende Datei bleibt roh ----------

    @Test
    public void nonExistentStaysUntouched() {
        String out = MentionExpander.expand("Lies @gibts/nicht.txt heute",
                MentionExpander.forWorkspace(ws));
        assertEquals("Lies @gibts/nicht.txt heute", out);
    }

    // ---------- doppelte Mention: nur 1 read, beide ersetzt ----------

    @Test
    public void duplicateMentionExpandedOnceCached() {
        CountingSource src = new CountingSource();
        src.files.put("a.txt", "Inhalt A");
        String out = MentionExpander.expand("x @a.txt y @a.txt z", src);
        assertFalse(out.contains("@a.txt"));
        assertEquals(2, countOccurrences(out, "[Datei: a.txt]"));
        assertEquals(2, countOccurrences(out, "Inhalt A"));
        assertEquals(2, countOccurrences(out, "[Ende: a.txt]"));
        // read wirklich nur 1× aufgerufen (Cache-Wirkung)
        assertEquals(1, src.reads.get());
    }

    // ---------- maxPerPrompt-Limit ----------

    @Test
    public void maxPerPromptLimit() {
        CountingSource src = new CountingSource();
        src.files.put("1.txt", "EINS");
        src.files.put("2.txt", "ZWEI");
        src.files.put("3.txt", "DREI");
        String out = MentionExpander.expand("@1.txt @2.txt @3.txt", src, 2);
        assertTrue(out.contains("EINS"));
        assertTrue(out.contains("ZWEI"));
        assertFalse(out.contains("DREI"));
        assertTrue(out.contains("@3.txt")); // dritte bleibt roh
    }

    // ---------- ohne Extension kein Match ----------

    @Test
    public void noExtensionNotMatched() {
        CountingSource src = new CountingSource();
        src.files.put("ordner", "X");
        assertEquals("Siehe @ordner bitte", MentionExpander.expand("Siehe @ordner bitte", src));
        assertEquals(0, src.reads.get());
    }

    // ---------- Gesamt-Cap 60000 ----------

    @Test
    public void totalCap() {
        CountingSource src = new CountingSource();
        StringBuilder big = new StringBuilder();
        for (int i = 0; i < 13000; i++) big.append('x');
        String bigStr = big.toString(); // wird pro Datei auf 12000 gekappt
        src.files.put("a.txt", bigStr);
        src.files.put("b.txt", bigStr);
        src.files.put("c.txt", bigStr);
        src.files.put("d.txt", bigStr);
        src.files.put("e.txt", bigStr);
        src.files.put("f.txt", "klein");
        String out = MentionExpander.expand("@a.txt @b.txt @c.txt @d.txt @e.txt @f.txt", src, 6);
        assertTrue("Output muss unter Gesamt-Cap bleiben, war: " + out.length(),
                out.length() <= MentionExpander.MAX_TOTAL_CHARS);
        // 4 Dateien à 12000-Zeichen-Blöcke passen; der 5. sprengt das Budget →
        // dieser und alle restlichen Mentions bleiben roh ("Rest unverändert")
        assertFalse(out.contains("klein"));
        assertTrue(out.contains("@e.txt"));
        assertTrue(out.contains("@f.txt"));
        assertEquals(4, countOccurrences(out, "[Datei:"));
    }

    // ---------- Default maxPerPrompt = 8 ----------

    @Test
    public void defaultLimitIsEight() {
        CountingSource src = new CountingSource();
        for (int i = 0; i < 10; i++) src.files.put(i + ".txt", "T" + i);
        StringBuilder p = new StringBuilder();
        for (int i = 0; i < 10; i++) p.append('@').append(i).append(".txt ");
        String out = MentionExpander.expand(p.toString(), src);
        assertEquals(8, countOccurrences(out, "[Datei:"));
        assertEquals(1, countOccurrences(out, "@8.txt"));
        assertEquals(1, countOccurrences(out, "@9.txt"));
    }

    // ---------- read wirft Exception → Mention bleibt roh ----------

    @Test
    public void throwingSourceStaysUntouched() {
        MentionExpander.FileSource bomb = relPath -> { throw new IllegalStateException("boom"); };
        assertEquals("Halte @a.txt fest", MentionExpander.expand("Halte @a.txt fest", bomb));
    }

    // ---------- Hilfen ----------

    private static int countOccurrences(String haystack, String needle) {
        int count = 0;
        int idx = 0;
        while ((idx = haystack.indexOf(needle, idx)) >= 0) { count++; idx += needle.length(); }
        return count;
    }
}
