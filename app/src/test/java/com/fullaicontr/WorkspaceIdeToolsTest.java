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
    public void repoMapListsHeuristicSymbolsWithLocationsAndBoundsResults() throws Exception {
        Workspace ws = new Workspace(tmp.getRoot());
        ws.writeFile(ws.resolve("src/Service.java"),
                "public class Service {\n  public void connect() {}\n  private int count() { return 1; }\n}\n");

        String map = WorkspaceIdeTools.repoMap(ws, 1);
        assertTrue(map, map.contains("kein LSP"));
        assertTrue(map, map.contains("src/Service.java:1  Service"));
        assertTrue(map, map.contains("Symbolindex gekürzt"));
    }

    @Test
    public void formatterOnlyNormalizesWhitespaceAndTemplatesAreAvailable() {
        assertEquals("one\ntwo\n", WorkspaceIdeTools.formatWhitespace("one  \r\ntwo\t\n\n"));
        assertTrue(WorkspaceIdeTools.template("web").contains("<!doctype html>"));
        assertEquals(3, WorkspaceIdeTools.templateIds().size());
    }

    @Test
    public void starterTemplatesProvideSafeMultiFileProjectLayouts() {
        assertEquals(4, WorkspaceIdeTools.starterTemplateIds().size());
        java.util.Map<String, String> javaFiles = WorkspaceIdeTools.starterTemplateFiles("java-gradle");
        assertTrue(javaFiles.get("src/main/java/Main.java").contains("class Main"));
        assertTrue(javaFiles.get("build.gradle").contains("application"));

        java.util.Map<String, String> pythonFiles = WorkspaceIdeTools.starterTemplateFiles("python-package");
        assertTrue(pythonFiles.containsKey("tests/test_smoke.py"));
        assertTrue(pythonFiles.get("pyproject.toml").contains("starter-python"));

        java.util.Map<String, String> webFiles = WorkspaceIdeTools.starterTemplateFiles("web-app");
        assertTrue(webFiles.get("index.html").contains("href=\"styles.css\""));
        assertTrue(webFiles.get("index.html").contains("src=\"app.js\""));
        assertTrue(webFiles.containsKey("styles.css"));
        assertTrue(webFiles.containsKey("app.js"));

        java.util.Map<String, String> nodeFiles = WorkspaceIdeTools.starterTemplateFiles("node-cli");
        assertTrue(nodeFiles.get("package.json").contains("\"start\""));
        assertTrue(nodeFiles.containsKey("src/index.js"));

        for (String id : WorkspaceIdeTools.starterTemplateIds()) {
            for (String path : WorkspaceIdeTools.starterTemplateFiles(id).keySet()) {
                assertFalse(path.startsWith("/"));
                assertFalse(path.contains(".."));
            }
        }
        try {
            WorkspaceIdeTools.starterTemplateFiles("unknown");
            fail("unknown template IDs must be rejected");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("Unbekannte"));
        }
    }

    @Test
    public void mergeConflictResolverKeepsLocalOrIncomingChanges() throws Exception {
        String conflict = "<<<<<<< HEAD\nlocal line\n=======\nincoming line\n>>>>>>> branch\nlast\n";
        assertEquals("local line\nlast\n", GitWorkspaceTools.resolveConflict(conflict, true));
        assertEquals("incoming line\nlast\n", GitWorkspaceTools.resolveConflict(conflict, false));
    }

    @Test
    public void conflictScanReturnsFileAndLine() throws Exception {
        Workspace ws = new Workspace(tmp.getRoot());
        ws.writeFile(ws.resolve("Conflict.java"),
                "before\n<<<<<<< HEAD\nlocal\n=======\nremote\n>>>>>>> main\n");
        List<GitWorkspaceTools.Conflict> conflicts = GitWorkspaceTools.findConflicts(ws);
        assertEquals(1, conflicts.size());
        assertEquals("Conflict.java", conflicts.get(0).path);
        assertEquals(2, conflicts.get(0).startLine);
        assertEquals(1, conflicts.get(0).conflictCount);
    }

    @Test
    public void editorRecoveryStoreRoundTripsPerProjectAndClearsEmptyDrafts() throws Exception {
        EditorRecoveryStore store = new EditorRecoveryStore(tmp.getRoot());
        List<EditorRecoveryStore.Draft> drafts = new java.util.ArrayList<>();
        drafts.add(new EditorRecoveryStore.Draft("src/Main.java", "original", "unsaved"));
        store.save("demo", drafts);

        List<EditorRecoveryStore.Draft> restored = store.load("demo");
        assertEquals(1, restored.size());
        assertEquals("src/Main.java", restored.get(0).path);
        assertEquals("original", restored.get(0).original);
        assertEquals("unsaved", restored.get(0).content);
        assertTrue(store.load("other-project").isEmpty());

        store.save("demo", new java.util.ArrayList<>());
        assertTrue(store.load("demo").isEmpty());
    }

    @Test
    public void editorRecoveryStoreRejectsOversizedDraft() throws Exception {
        EditorRecoveryStore store = new EditorRecoveryStore(tmp.getRoot());
        char[] chars = new char[512 * 1024 + 1];
        java.util.Arrays.fill(chars, 'x');
        List<EditorRecoveryStore.Draft> drafts = new java.util.ArrayList<>();
        drafts.add(new EditorRecoveryStore.Draft("large.txt", "", new String(chars)));
        try {
            store.save("demo", drafts);
            fail("oversized draft must be rejected");
        } catch (java.io.IOException expected) {
            assertTrue(expected.getMessage().contains("Dateigrößenlimit"));
        }
    }

    @Test
    public void dependencyOverviewReadsDeclaredNamesAndVersionsOffline() throws Exception {
        Workspace ws = new Workspace(tmp.getRoot());
        ws.writeFile(ws.resolve("package.json"),
                "{\"dependencies\":{\"alpha\":\"^1.2.3\"},\"devDependencies\":{\"lint\":\"~2.0\"}}");
        ws.writeFile(ws.resolve("requirements.txt"), "requests>=2.31.0\n# ignored\npytest==8.0.0\n");
        ws.writeFile(ws.resolve("build.gradle.kts"),
                "dependencies {\n    implementation(\"org.example:sample:3.4.5\")\n}\n");

        List<String> dependencies = WorkspaceIdeTools.dependencyOverview(ws);
        assertTrue(dependencies.contains("package.json · dependencies · alpha@^1.2.3"));
        assertTrue(dependencies.contains("package.json · devDependencies · lint@~2.0"));
        assertTrue(dependencies.contains("requirements.txt · requests · >=2.31.0"));
        assertTrue(dependencies.contains("requirements.txt · pytest · ==8.0.0"));
        assertTrue(dependencies.contains("build.gradle.kts · implementation · org.example:sample:3.4.5"));
        assertEquals(5, dependencies.size());
    }

    @Test
    public void invalidPackageManifestIsReported() throws Exception {
        Workspace ws = new Workspace(tmp.getRoot());
        ws.writeFile(ws.resolve("package.json"), "{not valid");
        try {
            WorkspaceIdeTools.dependencyOverview(ws);
            fail("invalid manifest must not be silently ignored");
        } catch (java.io.IOException expected) {
            assertTrue(expected.getMessage().contains("Ungültiges package.json"));
        }
    }

    @Test
    public void projectProfilesSaveLoadReplaceAndDelete() throws Exception {
        String saved = ProjectProfileManager.save("", "Android", "Demo", "python main.py");
        saved = ProjectProfileManager.save(saved, "Web", "", "python serve.py");

        assertEquals(java.util.Arrays.asList("Android", "Web"),
                ProjectProfileManager.names(saved));
        ProjectProfileManager.Profile android = ProjectProfileManager.load(saved, "Android");
        assertEquals("Demo", android.project);
        assertEquals("python main.py", android.runCommand);

        saved = ProjectProfileManager.save(saved, "Android", "Demo2", "./gradlew test");
        android = ProjectProfileManager.load(saved, "Android");
        assertEquals("Demo2", android.project);
        assertEquals("./gradlew test", android.runCommand);

        saved = ProjectProfileManager.remove(saved, "Web");
        assertEquals(java.util.Arrays.asList("Android"), ProjectProfileManager.names(saved));
    }

    @Test
    public void formatterStructuresJsonObjectsArraysAndXml() throws Exception {
        String json = WorkspaceIdeTools.formatFileContent("config.json", "{\"enabled\":true,\"items\":[1,2]}");
        assertTrue(json.contains("\n  \"enabled\": true"));
        assertTrue(json.contains("\n  \"items\": ["));
        assertTrue(WorkspaceIdeTools.formatFileContent("values.json", "[1,2]").contains("\n  1,"));

        String xml = WorkspaceIdeTools.formatFileContent("layout.xml", "<root><child id=\"x\"/></root>");
        assertTrue(xml.contains("<root>"));
        assertTrue(xml.contains("  <child id=\"x\"/>"));
    }

    @Test
    public void formatterRejectsInvalidJsonAndXmlExternalEntities() throws Exception {
        try {
            WorkspaceIdeTools.formatFileContent("broken.json", "{bad");
            fail("malformed JSON should fail");
        } catch (java.io.IOException expected) {
            assertTrue(expected.getMessage().contains("Ungültiges JSON"));
        }

        String xxe = "<!DOCTYPE root [<!ENTITY x SYSTEM \"file:///etc/passwd\">]><root>&x;</root>";
        try {
            WorkspaceIdeTools.formatFileContent("unsafe.xml", xxe);
            fail("DOCTYPE must be rejected");
        } catch (java.io.IOException expected) {
            assertTrue(expected.getMessage().contains("XML-Formatierung fehlgeschlagen"));
        }
    }

    @Test
    public void diagnosticsLintAndCallReferencesUseLocalFiles() throws Exception {
        Workspace ws = new Workspace(tmp.getRoot());
        ws.writeFile(ws.resolve("src/Main.java"),
                "class Main {\n  void run() { }  \n  void call() { run(); }\n// TODO: add test\n");
        ws.writeFile(ws.resolve("config.json"), "{bad");

        List<WorkspaceIdeTools.Match> diagnostics = WorkspaceIdeTools.diagnostics(ws, 50);
        assertFalse(diagnostics.isEmpty());
        assertTrue(diagnostics.stream().anyMatch(m -> m.text.contains("TODO")));
        assertTrue(diagnostics.stream().anyMatch(m -> m.text.contains("ungültiges JSON")));

        List<WorkspaceIdeTools.Match> references = WorkspaceIdeTools.callReferences(ws, "run", 20);
        assertFalse(references.isEmpty());

        List<String> lint = WorkspaceIdeTools.lintSummary(ws);
        assertTrue(lint.get(0).contains("Linter-Übersicht"));
    }

    @Test
    public void exactRenamePreviewUsesReplaceSafety() throws Exception {
        Workspace ws = new Workspace(tmp.getRoot());
        ws.writeFile(ws.resolve("Main.java"), "class Main { void run() {} void call(){ run(); }}");
        List<WorkspaceIdeTools.Replacement> preview =
                WorkspaceIdeTools.previewReplace(ws, "run", "execute");
        assertEquals(1, preview.size());
        assertTrue(preview.get(0).after.contains("execute"));
        assertEquals(2, preview.get(0).occurrences);
    }
}
