package com.fullaicontr;

import com.fullaicontr.tools.FileTools;
import com.fullaicontr.tools.ToolResult;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.io.File;
import static org.junit.Assert.*;

/** Datei-Tools: Happy-Paths, Fehlerfälle (edit eindeutig/nicht gefunden), Zeilennummern, Suche/Glob. */
public class FileToolsTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private Workspace ws;

    @Before
    public void setUp() {
        ws = new Workspace(tmp.getRoot());
    }

    // ---------- list_files ----------

    @Test
    public void listFilesShowsDirsSlashAndFileSizes() throws Exception {
        ws.writeFile(ws.resolve("a.txt"), "Hallo");
        ws.writeFile(ws.resolve("src/Main.java"), "class Main {}");
        ToolResult r = FileTools.listFiles(ws, new JSONObject().put("path", "."));
        assertTrue(r.success);
        assertTrue(r.output, r.output.contains("src/\n"));
        assertTrue(r.output, r.output.contains("a.txt (5 B)"));
        assertFalse(r.output, r.output.contains("Main.java"));   // nicht rekursiv
    }

    @Test
    public void listFilesRecursiveAndMissingDir() throws Exception {
        ws.writeFile(ws.resolve("src/Main.java"), "x");
        ToolResult r = FileTools.listFiles(ws, new JSONObject().put("path", ".").put("recursive", true));
        assertTrue(r.output, r.output.contains("src/Main.java"));

        ToolResult missing = FileTools.listFiles(ws, new JSONObject().put("path", "gibtsnicht"));
        assertFalse(missing.success);
    }

    // ---------- read_file ----------

    @Test
    public void readFileNumbersLinesAndHonoursDefaultLimit() throws Exception {
        StringBuilder sb = new StringBuilder();
        for (int i = 1; i <= 500; i++) sb.append("Zeile ").append(i).append('\n');
        ws.writeFile(ws.resolve("gross.txt"), sb.toString());
        ToolResult r = FileTools.readFile(ws, new JSONObject().put("path", "gross.txt"));
        assertTrue(r.success);
        String[] lines = r.output.split("\n");
        assertEquals(400, lines.length);
        assertTrue(lines[0].startsWith("1→Zeile 1"));
        assertEquals("400→Zeile 400", lines[399]);
    }

    @Test
    public void readFileOffsetAndLimit() throws Exception {
        StringBuilder sb = new StringBuilder();
        for (int i = 1; i <= 500; i++) sb.append("Zeile ").append(i).append('\n');
        ws.writeFile(ws.resolve("gross.txt"), sb.toString());
        ToolResult r = FileTools.readFile(ws, new JSONObject().put("path", "gross.txt").put("offset", 480).put("limit", 30));
        assertTrue(r.success);
        String[] lines = r.output.split("\n");
        assertEquals(21, lines.length);   // 480..500
        assertTrue(lines[0].startsWith("480→Zeile 480"));
        assertEquals("500→Zeile 500", lines[20]);
    }

    @Test
    public void readFileCapsAt60000Chars() throws Exception {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 100; i++) sb.append(new String(new char[2000]).replace('\0', 'x')).append('\n');
        ws.writeFile(ws.resolve("riesig.txt"), sb.toString());
        ToolResult r = FileTools.readFile(ws, new JSONObject().put("path", "riesig.txt"));
        assertTrue(r.success);
        assertTrue(r.output, r.output.contains("gekürzt, erneut mit offset/limit lesen"));
        assertTrue(r.output.length() <= 60_500);
    }

    @Test
    public void readFileMissingPathAndMissingFileFail() throws Exception {
        assertFalse(FileTools.readFile(ws, new JSONObject()).success);
        assertFalse(FileTools.readFile(ws, new JSONObject().put("path", "nope.txt")).success);
    }

    /** FIX: offset hinter dem Dateiende ist ein Fehler statt einer stillen Leer-Antwort. */
    @Test
    public void readFileOffsetBeyondEndFails() throws Exception {
        ws.writeFile(ws.resolve("klein.txt"), "eins\nzwei");
        ToolResult r = FileTools.readFile(ws, new JSONObject().put("path", "klein.txt").put("offset", 10));
        assertFalse(r.success);
        assertTrue(r.output, r.output.contains("offset über Dateiende"));
        assertTrue(r.output, r.output.contains("2"));   // Zeilenzahl wird genannt
    }

    // ---------- write_file ----------

    @Test
    public void writeNewFileHasNoDiffAndCountsAddedLines() throws Exception {
        ToolResult r = FileTools.writeFile(ws, new JSONObject().put("path", "neu.txt").put("content", "a\nb"));
        assertTrue(r.success);
        assertTrue(r.output, r.output.startsWith("Geschrieben: neu.txt (2 Zeilen, +2 −0)"));
        assertNull(r.diff);   // neue Datei: kein Diff gegen Altstand
        assertEquals("a\nb", ws.readFile(ws.resolve("neu.txt")));
    }

    @Test
    public void overwriteProducesUnifiedDiff() throws Exception {
        ws.writeFile(ws.resolve("f.txt"), "a\nb");
        ToolResult r = FileTools.writeFile(ws, new JSONObject().put("path", "f.txt").put("content", "a\nc"));
        assertTrue(r.success);
        assertNotNull(r.diff);
        assertTrue(r.diff, r.diff.contains("-b"));
        assertTrue(r.diff, r.diff.contains("+c"));
        assertTrue(r.output, r.output.contains("(2 Zeilen, +1 −1)"));
    }

    @Test
    public void writeIdenticalContentIsNoop() throws Exception {
        ws.writeFile(ws.resolve("f.txt"), "gleich");
        ToolResult r = FileTools.writeFile(ws, new JSONObject().put("path", "f.txt").put("content", "gleich"));
        assertTrue(r.success);
        assertTrue(r.output, r.output.contains("+0 −0"));
    }

    @Test
    public void writeWithoutContentFails() throws Exception {
        assertFalse(FileTools.writeFile(ws, new JSONObject().put("path", "x.txt")).success);
        assertFalse(FileTools.writeFile(ws, new JSONObject()).success);
    }

    // ---------- edit_file ----------

    @Test
    public void editUniqueMatchReplacesAndReturnsDiff() throws Exception {
        ws.writeFile(ws.resolve("code.txt"), "public class A {\n    int x;\n}");
        ToolResult r = FileTools.editFile(ws, new JSONObject()
                .put("path", "code.txt").put("oldText", "int x;").put("newText", "int y = 1;"));
        assertTrue(r.success);
        assertTrue(r.output, r.output.startsWith("Editiert: code.txt (+1 −1)"));
        assertNotNull(r.diff);
        assertEquals("public class A {\n    int y = 1;\n}", ws.readFile(ws.resolve("code.txt")));
    }

    @Test
    public void editZeroMatchesFails() throws Exception {
        ws.writeFile(ws.resolve("f.txt"), "a\nb");
        ToolResult r = FileTools.editFile(ws, new JSONObject()
                .put("path", "f.txt").put("oldText", "zzz").put("newText", "y"));
        assertFalse(r.success);
        assertTrue(r.output, r.output.contains("nicht gefunden"));
    }

    @Test
    public void editAmbiguousMatchFails() throws Exception {
        ws.writeFile(ws.resolve("f.txt"), "a\nb\nc\nb\nd");
        ToolResult r = FileTools.editFile(ws, new JSONObject()
                .put("path", "f.txt").put("oldText", "b").put("newText", "X"));
        assertFalse(r.success);
        assertTrue(r.output, r.output.contains("nicht eindeutig (2 Treffer)"));
        assertEquals("a\nb\nc\nb\nd", ws.readFile(ws.resolve("f.txt")));   // unverändert
    }

    @Test
    public void editReplaceAllReplacesEveryOccurrence() throws Exception {
        ws.writeFile(ws.resolve("f.txt"), "a\nb\nc\nb\nd");
        ToolResult r = FileTools.editFile(ws, new JSONObject()
                .put("path", "f.txt").put("oldText", "b").put("newText", "X").put("replaceAll", true));
        assertTrue(r.success);
        assertEquals("a\nX\nc\nX\nd", ws.readFile(ws.resolve("f.txt")));
    }

    @Test
    public void editMissingParamsFail() throws Exception {
        ws.writeFile(ws.resolve("f.txt"), "a");
        assertFalse(FileTools.editFile(ws, new JSONObject().put("path", "f.txt").put("oldText", "a")).success);
        assertFalse(FileTools.editFile(ws, new JSONObject().put("path", "f.txt").put("newText", "b")).success);
    }

    // ---------- delete_file ----------

    /** FIX: Workspace-Root ("." oder "") darf nicht gelöscht werden. */
    @Test
    public void deleteFileRefusesWorkspaceRoot() throws Exception {
        ws.writeFile(ws.resolve("behalt.txt"), "x");
        ToolResult dot = FileTools.deleteFile(ws, new JSONObject().put("path", "."));
        assertFalse(dot.success);
        assertTrue(dot.output, dot.output.contains("Workspace-Root"));

        ToolResult empty = FileTools.deleteFile(ws, new JSONObject().put("path", ""));
        assertFalse(empty.success);
        assertTrue(empty.output, empty.output.contains("Workspace-Root"));

        // Root (und Inhalt) überlebt den Versuch
        assertTrue(ws.getRoot().isDirectory());
        assertTrue(ws.resolve("behalt.txt").isFile());
    }

    @Test
    public void deleteExistingFileAndMissingFile() throws Exception {
        ws.writeFile(ws.resolve("weg.txt"), "x");
        ToolResult r = FileTools.deleteFile(ws, new JSONObject().put("path", "weg.txt"));
        assertTrue(r.success);
        assertTrue(r.output, r.output.startsWith("Gelöscht: weg.txt"));
        assertFalse(ws.resolve("weg.txt").exists());
        assertFalse(FileTools.deleteFile(ws, new JSONObject().put("path", "weg.txt")).success);
    }

    // ---------- search_files ----------

    @Test
    public void searchIsCaseInsensitiveWithLineNumbers() throws Exception {
        ws.writeFile(ws.resolve("a.txt"), "Hallo Welt\netwas anderes\nWELT ruft");
        ws.writeFile(ws.resolve("b.txt"), "hier nichts");
        ToolResult r = FileTools.searchFiles(ws, new JSONObject().put("query", "welt"));
        assertTrue(r.success);
        assertTrue(r.output, r.output.contains("a.txt:1: Hallo Welt"));
        assertTrue(r.output, r.output.contains("a.txt:3: WELT ruft"));
        assertFalse(r.output, r.output.contains("b.txt"));
    }

    @Test
    public void searchWithRegexAndRegexFailure() throws Exception {
        ws.writeFile(ws.resolve("n.txt"), "Preis: 42 Euro\nkeine Zahl hier\nZahl 7 auch");
        ToolResult r = FileTools.searchFiles(ws, new JSONObject().put("query", "\\d+ Euro").put("regex", true));
        assertTrue(r.success);
        assertTrue(r.output, r.output.contains("n.txt:1: Preis: 42 Euro"));

        ToolResult bad = FileTools.searchFiles(ws, new JSONObject().put("query", "(").put("regex", true));
        assertFalse(bad.success);
        assertTrue(bad.output, bad.output.contains("Regex"));
    }

    @Test
    public void searchSkipsBinaryFiles() throws Exception {
        ws.writeFile(ws.resolve("text.txt"), "Suchwort hier");
        File bin = ws.resolve("bin.dat");
        java.io.FileOutputStream out = new java.io.FileOutputStream(bin);
        out.write(new byte[]{0, 1, 2, 'S', 'u'});
        out.close();
        ToolResult r = FileTools.searchFiles(ws, new JSONObject().put("query", "Suchwort|Su").put("regex", true));
        assertTrue(r.success);
        assertTrue(r.output, r.output.contains("text.txt:1"));
        assertFalse(r.output, r.output.contains("bin.dat"));
    }

    @Test
    public void searchNoHitsAndMissingQuery() throws Exception {
        ToolResult none = FileTools.searchFiles(ws, new JSONObject().put("query", "nirgends"));
        assertTrue(none.success);
        assertTrue(none.output, none.output.contains("Keine Treffer"));
        assertFalse(FileTools.searchFiles(ws, new JSONObject()).success);
    }

    @Test
    public void searchLiteralDotsAreNotRegexWildcards() throws Exception {
        ws.writeFile(ws.resolve("v.txt"), "a.b\naxb");
        ToolResult r = FileTools.searchFiles(ws, new JSONObject().put("query", "a.b"));
        assertTrue(r.success);
        assertTrue(r.output, r.output.contains("a.b"));
        assertFalse(r.output, r.output.contains("axb"));
    }

    // ---------- search_files: Backtracking-/SOE-Schutz ----------

    /** FIX: katastrophaler Regex wird zu sauberem fail (catch Throwable) statt SOE/Hang.
     *  Der kleine explizite Thread-Stack simuliert die knappen ART-Thread-Stacks der App –
     *  auf Desktop-JVMs mit riesigen Stacks grindet der Regex sonst "nur" exponentiell. */
    @Test(timeout = 20_000)
    public void searchWithCatastrophicRegexFailsCleanly() throws Exception {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 5_000; i++) sb.append('a');
        ws.writeFile(ws.resolve("bomb.txt"), sb + "\nzeile ohne Bombe");
        final JSONObject bombArgs = new JSONObject().put("query", "(a|aa)+b").put("regex", true);
        final ToolResult[] holder = new ToolResult[1];
        Thread bomb = new Thread(null, () -> holder[0] = FileTools.searchFiles(ws, bombArgs), "regex-bomb", 128 * 1024);
        bomb.start();
        bomb.join(15_000);
        assertFalse("Regex-Bombe muss schnell abgefangen werden (kein Hang)", bomb.isAlive());
        ToolResult r = holder[0];
        assertNotNull(r);
        assertFalse(r.success);
        assertTrue(r.output, r.output.contains("Regex zu komplex"));
    }

    /** FIX: Zeilen werden vor dem Match auf 4096 Zeichen gecappt (Treffer dahinter zählt nicht). */
    @Test
    public void searchCapsVeryLongLinesBeforeMatching() throws Exception {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 10_000; i++) sb.append('x');
        sb.append("TREFFER");
        ws.writeFile(ws.resolve("lang.txt"), sb + "\nkurze Zeile mit TREFFER");
        ToolResult r = FileTools.searchFiles(ws, new JSONObject().put("query", "TREFFER"));
        assertTrue(r.success);
        assertTrue(r.output, r.output.contains("lang.txt:2"));
        assertFalse(r.output, r.output.contains("lang.txt:1"));   // gecappte Zeile: kein Match mehr
    }

    // ---------- find_files ----------

    @Test
    public void findFilesUsesGlobFromWorkspaceRootAndScopedDirectory() throws Exception {
        ws.writeFile(ws.resolve("Main.java"), "class Main {}");
        ws.writeFile(ws.resolve("src/Agent.java"), "class Agent {}");
        ws.writeFile(ws.resolve("src/test/AgentTest.java"), "class AgentTest {}");
        ws.writeFile(ws.resolve("src/readme.txt"), "not java");

        ToolResult all = FileTools.findFiles(ws, new JSONObject().put("pattern", "**/*.java"));
        assertTrue(all.output, all.success);
        assertTrue(all.output, all.output.contains("Main.java"));
        assertTrue(all.output, all.output.contains("src/Agent.java"));
        assertTrue(all.output, all.output.contains("src/test/AgentTest.java"));
        assertFalse(all.output, all.output.contains("readme.txt"));

        ToolResult scoped = FileTools.findFiles(ws,
                new JSONObject().put("path", "src").put("pattern", "*.java"));
        assertTrue(scoped.output, scoped.success);
        assertTrue(scoped.output, scoped.output.contains("src/Agent.java"));
        assertFalse(scoped.output, scoped.output.contains("AgentTest.java"));
    }

    @Test
    public void findFilesRejectsInvalidInputAndWorkspaceEscape() throws Exception {
        assertFalse(FileTools.findFiles(ws, new JSONObject()).success);
        assertFalse(FileTools.findFiles(ws, new JSONObject().put("pattern", "[")).success);
        assertFalse(FileTools.findFiles(ws, new JSONObject().put("pattern", "**").put("path", "../outside")).success);
    }

    @Test
    public void findFilesHonorsResultLimit() throws Exception {
        ws.writeFile(ws.resolve("A.java"), "class A {}");
        ws.writeFile(ws.resolve("B.java"), "class B {}");
        ToolResult result = FileTools.findFiles(ws,
                new JSONObject().put("pattern", "*.java").put("maxResults", 1));
        assertTrue(result.output, result.success);
        assertTrue(result.output, result.output.contains("Trefferlimit 1 erreicht"));
        assertEquals(2, result.output.trim().split("\n").length);
    }

    @Test public void listFilesUnknownDirShowsRootEntriesHint() throws Exception {
        ws.writeFile(ws.resolve("existing.txt"), "x");
        org.json.JSONObject args = new org.json.JSONObject().put("path", "Projekt");
        com.fullaicontr.tools.ToolResult r = FileTools.listFiles(ws, args);
        assertFalse(r.success);
        assertTrue(r.output, r.output.contains("Wurzel-Einträge"));
        assertTrue(r.output, r.output.contains("existing.txt"));
    }
}
