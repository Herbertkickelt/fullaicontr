package com.fullaicontr.tools;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.fullaicontr.Workspace;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.io.File;
import java.util.List;

/** CustomToolLoader: tools.json parsen, Validierung (Name/Platzhalter/reserviert), substitute. */
public class CustomToolLoaderTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private Workspace ws;

    @Before
    public void setUp() throws Exception {
        ws = new Workspace(tmp.getRoot());
    }

    private File writeToolsJson(String json) throws Exception {
        File dir = new File(ws.getRoot(), ".fullaicontr");
        assertTrue(dir.mkdirs() || dir.isDirectory());
        File f = new File(dir, "tools.json");
        ws.writeFile(f, json);
        return f;
    }

    // ---------- load ----------

    @Test
    public void loadReadsValidToolsJson() throws Exception {
        writeToolsJson("{\"tools\":[{\"name\":\"count_lines\",\"description\":\"Zählt Zeilen\","
                + "\"command\":\"wc -l {path}\",\"params\":{\"path\":\"string\"},\"gated\":true}]}");
        List<CustomTool> tools = CustomToolLoader.load(ws);
        assertEquals(1, tools.size());
        CustomTool t = tools.get(0);
        assertEquals("count_lines", t.name);
        assertEquals("Zählt Zeilen", t.description);
        assertEquals("wc -l {path}", t.command);
        assertEquals(1, t.params.size());
        assertEquals("string", t.params.get("path"));
        assertTrue(t.gated);
    }

    @Test
    public void missingOrBrokenFileYieldsEmptyList() {
        assertEquals(0, CustomToolLoader.load(ws).size());
    }

    @Test
    public void brokenJsonYieldsEmptyList() throws Exception {
        writeToolsJson("{tools: kaputt");
        assertEquals(0, CustomToolLoader.load(ws).size());
    }

    @Test
    public void wrongRootShapeYieldsEmptyList() throws Exception {
        writeToolsJson("{\"note\":\"kein tools-Array\"}");
        assertEquals(0, CustomToolLoader.load(ws).size());
    }

    @Test
    public void invalidEntriesAreSkippedValidOnesKept() throws Exception {
        writeToolsJson("{\"tools\":["
                + "{\"name\":\"Bad-Name\",\"description\":\"x\",\"command\":\"echo {t}\",\"params\":{\"t\":\"string\"}},"
                + "{\"name\":\"zu_lang_mehr_alldreiunddreissig_zeichen_xx\",\"description\":\"x\",\"command\":\"echo {t}\",\"params\":{\"t\":\"string\"}},"
                + "{\"name\":\"read_file\",\"description\":\"shadowing\",\"command\":\"echo {t}\",\"params\":{\"t\":\"string\"}},"
                + "{\"name\":\"find_files\",\"description\":\"shadowing\",\"command\":\"echo {t}\",\"params\":{\"t\":\"string\"}},"
                + "{\"name\":\"run_tests\",\"description\":\"shadowing\",\"command\":\"echo {t}\",\"params\":{\"t\":\"string\"}},"
                + "{\"name\":\"github_push\",\"description\":\"shadowing\",\"command\":\"echo {t}\",\"params\":{\"t\":\"string\"}},"
                + "{\"name\":\"no_cmd\",\"description\":\"x\"},"
                + "{\"name\":\"mismatch\",\"description\":\"x\",\"command\":\"wc -l {file}\",\"params\":{\"path\":\"string\"}},"
                + "{\"name\":\"good_tool\",\"description\":\"ok\",\"command\":\"echo {text}\",\"params\":{\"text\":\"string\"},\"gated\":false}"
                + "]}");
        List<CustomTool> tools = CustomToolLoader.load(ws);
        assertEquals(1, tools.size());
        assertEquals("good_tool", tools.get(0).name);
        assertFalse(tools.get(0).gated);
    }

    @Test
    public void gatedDefaultsToTrue() throws Exception {
        writeToolsJson("{\"tools\":[{\"name\":\"plain\",\"description\":\"x\",\"command\":\"echo {t}\",\"params\":{\"t\":\"string\"}}]}");
        List<CustomTool> tools = CustomToolLoader.load(ws);
        assertEquals(1, tools.size());
        assertTrue(tools.get(0).gated);
    }

    @Test
    public void paramsWithoutPlaceholdersAreRejected() throws Exception {
        // Param deklariert, aber nie im Command substituierbar → überspringen
        writeToolsJson("{\"tools\":[{\"name\":\"unused_param\",\"description\":\"x\","
                + "\"command\":\"echo hallo\",\"params\":{\"t\":\"string\"}}]}");
        assertEquals(0, CustomToolLoader.load(ws).size());
    }

    // ---------- substitute ----------

    @Test
    public void substituteReplacesAllPlaceholders() throws Exception {
        CustomTool t = new CustomTool("grep_all", "sucht", "grep -rn {query} {path}",
                CustomToolLoaderTest.params("query", "path"), true);
        JSONObject args = new JSONObject().put("query", "TODO").put("path", "src");
        assertEquals("grep -rn TODO src", CustomToolLoader.substitute(t, args));
    }

    @Test
    public void substituteMissingParamThrows() {
        CustomTool t = new CustomTool("echo_it", "x", "echo {text}",
                CustomToolLoaderTest.params("text"), true);
        try {
            CustomToolLoader.substitute(t, new JSONObject());
            throw new AssertionError("IllegalArgumentException erwartet");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("text"));
        }
    }

    @Test
    public void substituteNullArgsThrows() {
        CustomTool t = new CustomTool("echo_it", "x", "echo {text}",
                CustomToolLoaderTest.params("text"), true);
        try {
            CustomToolLoader.substitute(t, null);
            throw new AssertionError("IllegalArgumentException erwartet");
        } catch (IllegalArgumentException expected) {
            // ok
        }
    }

    @Test
    public void substituteDirectInsertWithoutQuoting() throws Exception {
        // Dokumentiertes Verhalten: KEIN Shell-Quoting – Werte kommen direkt in den String
        CustomTool t = new CustomTool("echo_it", "x", "echo {text}",
                CustomToolLoaderTest.params("text"), true);
        JSONObject args = new JSONObject().put("text", "a b; rm x");
        assertEquals("echo a b; rm x", CustomToolLoader.substitute(t, args));
    }

    @Test
    public void validNames() {
        assertTrue(CustomTool.isValidName("count_lines"));
        assertTrue(CustomTool.isValidName("a"));
        assertTrue(CustomTool.isValidName("x9_"));
        assertFalse(CustomTool.isValidName(null));
        assertFalse(CustomTool.isValidName(""));
        assertFalse(CustomTool.isValidName("Count"));
        assertFalse(CustomTool.isValidName("mit-bindestrich"));
        assertFalse(CustomTool.isValidName("mit leer"));
        assertFalse(CustomTool.isValidName(new String(new char[33]).replace('\0', 'a')));
        assertTrue(CustomTool.isValidName(new String(new char[32]).replace('\0', 'a')));
    }

    /** Kleiner Helper: Params-Map mit je einem "string"-Typ. */
    private static java.util.Map<String, String> params(String... keys) {
        java.util.Map<String, String> m = new java.util.LinkedHashMap<>();
        for (String k : keys) m.put(k, "string");
        return m;
    }
}
