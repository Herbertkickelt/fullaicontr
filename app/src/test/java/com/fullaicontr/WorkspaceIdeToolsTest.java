package com.fullaicontr;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.io.File;
import java.util.List;
import static org.junit.Assert.*;

public class WorkspaceIdeToolsTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    @Test
    public void searchReplacePreviewAndApplyStayInsideWorkspace() throws Exception {
        Workspace ws = new Workspace(tmp.getRoot());
        File file = ws.resolve("src/Main.java");
        ws.writeFile(file, "class Main {\n  String value = \"old\";\n}\n");

        List<WorkspaceIdeTools.Match> matches = WorkspaceIdeTools.search(ws, "old", 20);
        assertEquals(1, matches.size());
        assertEquals("src/Main.java:2", matches.get(0).path + ":" + matches.get(0).line);

        List<WorkspaceIdeTools.Replacement> preview =
                WorkspaceIdeTools.previewReplace(ws, "old", "new");
        assertEquals(1, preview.size());
        assertTrue(ws.readFile(file).contains("\"old\""));
        assertEquals(1, WorkspaceIdeTools.applyReplacements(ws, preview));
        assertTrue(ws.readFile(file).contains("\"new\""));
    }

    @Test
    public void replacementRejectsStalePreview() throws Exception {
        Workspace ws = new Workspace(tmp.getRoot());
        File file = ws.resolve("a.txt");
        ws.writeFile(file, "old");
        List<WorkspaceIdeTools.Replacement> preview =
                WorkspaceIdeTools.previewReplace(ws, "old", "new");
        ws.writeFile(file, "changed");
        try {
            WorkspaceIdeTools.applyReplacements(ws, preview);
            fail("stale preview must not overwrite newer edits");
        } catch (java.io.IOException expected) {
            assertTrue(expected.getMessage().contains("geändert"));
        }
        assertEquals("changed", ws.readFile(file));
    }

    @Test
    public void symbolIndexAndSecretScanReturnLocationsWithoutCredentialValues() throws Exception {
        Workspace ws = new Workspace(tmp.getRoot());
        ws.writeFile(ws.resolve("src/Service.java"),
                "public class Service {\n  public void connect() {}\n  String api_key = \"test_value_12345_dummy\";\n}\n");

        List<WorkspaceIdeTools.Match> symbols = WorkspaceIdeTools.findSymbols(ws, "connect", 20);
        assertEquals(1, symbols.size());
        assertEquals("connect", symbols.get(0).text);

        List<WorkspaceIdeTools.Match> findings = WorkspaceIdeTools.scanSecrets(ws, 20);
        assertEquals(1, findings.size());
        assertFalse(findings.get(0).text.contains("test_value_12345_dummy"));
        assertTrue(findings.get(0).text.contains("[REDACTED]"));
    }

    @Test
    public void formatterOnlyNormalizesWhitespaceAndTemplatesAreAvailable() {
        assertEquals("one\ntwo\n", WorkspaceIdeTools.formatWhitespace("one  \r\ntwo\t\n\n"));
        assertTrue(WorkspaceIdeTools.template("web").contains("<!doctype html>"));
        assertEquals(3, WorkspaceIdeTools.templateIds().size());
    }
}
