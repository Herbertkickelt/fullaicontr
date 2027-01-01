package com.fullaicontr;

import org.junit.Assume;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.io.File;
import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import static org.junit.Assert.*;

/** Workspace: Pfad-Containment, Sortierung, Baum-Cap und read/write round-trip. */
public class WorkspaceTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private Workspace ws;

    @Before
    public void setUp() {
        ws = new Workspace(tmp.getRoot());
    }

    // ---------- resolve / Traversal-Schutz ----------

    @Test
    public void traversalViaDotDotIsBlocked() {
        assertThrows(IllegalArgumentException.class, () -> ws.resolve("../outside.txt"));
        assertThrows(IllegalArgumentException.class, () -> ws.resolve("a/../../b"));
        assertThrows(IllegalArgumentException.class, () -> ws.resolve(".."));
        assertThrows(IllegalArgumentException.class, () -> ws.resolve("sub/../../../x"));
    }

    @Test
    public void absolutePathOutsideRootIsBlocked() {
        assertThrows(IllegalArgumentException.class, () -> ws.resolve("/etc/passwd"));
        assertThrows(IllegalArgumentException.class, () -> ws.resolve("/.."));
        // "/" ist laut Spezifikation das Root selbst (kein Fehler)
        assertSame(ws.getRoot(), ws.resolve("/"));
    }

    @Test
    public void resolveNormalizesDotSegments() {
        File r = ws.getRoot();
        assertEquals(new File(r, "a/c").getAbsolutePath(), ws.resolve("a/./b/../c").getAbsolutePath());
        assertEquals(r.getAbsolutePath(), ws.resolve("a/b/../../").getAbsolutePath());
        assertEquals(r.getAbsolutePath(), ws.resolve("").getAbsolutePath());
        assertSame(r, ws.resolve("."));
        assertSame(r, ws.resolve("/"));
        assertEquals(new File(r, "x.txt").getAbsolutePath(), ws.resolve("x.txt").getAbsolutePath());
    }

    /** FIX: "./sub/../../x" verlässt den Root -> blockiert; "sub/../x" bleibt und wird normalisiert. */
    @Test
    public void resolveWithLeadingDotSlashBlocksEscapeAndNormalizesInside() {
        File r = ws.getRoot();
        assertThrows(IllegalArgumentException.class, () -> ws.resolve("./sub/../../x"));
        assertEquals(new File(r, "x").getAbsolutePath(), ws.resolve("./sub/../x").getAbsolutePath());
        assertThrows(IllegalArgumentException.class, () -> ws.resolve("./../../x"));
    }

    /** FIX: Containment auch über CanonicalFile – Symlink-Escape wird erkannt (falls FS Symlinks hat). */
    @Test
    public void resolveBlocksEscapeViaSymlink() throws Exception {
        // Workspace in Unterordner, damit das Symlink-Ziel (tmp/raus) außerhalb des Roots liegt
        File wsRoot = new File(tmp.getRoot(), "ws");
        Workspace w = new Workspace(wsRoot);
        File outside = tmp.newFolder("raus");
        File link = new File(wsRoot, "link");
        try {
            java.nio.file.Files.createSymbolicLink(link.toPath(), outside.toPath());
        } catch (UnsupportedOperationException | IOException notSupported) {
            return;   // Dateisystem ohne Symlink-Support: Canonical-Check allein ist dort nicht prüfbar
        }
        assertThrows(IllegalArgumentException.class, () -> w.resolve("link"));
        assertThrows(IllegalArgumentException.class, () -> w.resolve("link/geheim.txt"));
        // normaler Pfad innerhalb des Roots funktioniert weiter
        assertEquals(new File(wsRoot, "x.txt").getAbsolutePath(), w.resolve("x.txt").getAbsolutePath());
    }

    @Test
    public void rootConstructorCreatesMissingDirectory() {
        File missing = new File(tmp.getRoot(), "neu/unter");
        assertFalse(missing.exists());
        Workspace w = new Workspace(missing);
        assertTrue(missing.isDirectory());
        assertEquals(missing, w.getRoot());
    }

    // ---------- listFiles ----------

    @Test
    public void listFilesSortsDirsFirstThenFiles() throws Exception {
        ws.writeFile(ws.resolve("z.txt"), "z");
        ws.writeFile(ws.resolve("a.txt"), "a");
        ws.writeFile(ws.resolve("adir/inner.txt"), "i");
        new File(ws.getRoot(), "bdir").mkdirs();

        List<File> flat = ws.listFiles(ws.getRoot(), false, 100);
        assertEquals(4, flat.size());   // 2 Dirs + 2 Dateien
        assertEquals("adir", flat.get(0).getName());
        assertEquals("bdir", flat.get(1).getName());
        assertEquals("a.txt", flat.get(2).getName());
        assertEquals("z.txt", flat.get(3).getName());

        List<File> rec = ws.listFiles(ws.getRoot(), true, 100);
        assertEquals(5, rec.size());
        assertEquals("adir", rec.get(0).getName());
        assertEquals("inner.txt", rec.get(1).getName());
        assertEquals("bdir", rec.get(2).getName());
        assertEquals("a.txt", rec.get(3).getName());
        assertEquals("z.txt", rec.get(4).getName());
    }

    @Test
    public void listFilesCapsEntries() throws Exception {
        for (int i = 0; i < 8; i++) ws.writeFile(ws.resolve("f" + i + ".txt"), "x");
        assertEquals(3, ws.listFiles(ws.getRoot(), false, 3).size());
        assertEquals(8, ws.listFiles(ws.getRoot(), false, 100).size());
        assertEquals(0, ws.listFiles(ws.getRoot(), false, 0).size());
    }

    // ---------- tree ----------

    @Test
    public void treeUsesAsciiBranchesAndDirSlash() throws Exception {
        ws.writeFile(ws.resolve("a.txt"), "a");
        ws.writeFile(ws.resolve("src/Main.java"), "class Main {}");
        String tree = ws.tree();
        assertTrue(tree, tree.contains("├── src/"));
        assertTrue(tree, tree.contains("│   └── Main.java"));
        assertTrue(tree, tree.contains("└── a.txt"));
    }

    @Test
    public void treeCapsLinesWithMarker() throws Exception {
        for (int i = 0; i < 10; i++) ws.writeFile(ws.resolve("datei" + i + ".txt"), "x");
        String capped = ws.tree(3);
        assertTrue(capped, capped.contains("gekürzt"));
        // Root-Zeile + 2 Einträge (Cap 3 gesamt) + Marker
        assertEquals(4, capped.split("\n").length);
        assertEquals(11, ws.tree().split("\n").length);
    }

    // ---------- read/write/delete ----------

    @Test
    public void writeReadRoundTripWithUmlautsAndSubdirs() throws Exception {
        String content = "Hällö Wörld\nZeile 2 ✓\n";
        File f = ws.resolve("tief/verschachtelt/datei.txt");
        ws.writeFile(f, content);
        assertEquals(content, ws.readFile(f));
        assertTrue(f.isFile());
    }

    @Test
    public void deleteFileRemovesDirectoriesRecursively() throws Exception {
        ws.writeFile(ws.resolve("ordner/sub/x.txt"), "x");
        File dir = ws.resolve("ordner");
        ws.deleteFile(dir);
        assertFalse(dir.exists());
        // fehlende Datei -> IOException
        assertThrows(IOException.class, () -> ws.deleteFile(ws.resolve("gibtsnicht.txt")));
    }

    // ===================== cleanupTempFiles / Symlink-Sicherheit =====================

    /** cleanupTempFiles löscht Atomic-Write-Reste (<name>.tmp<nanoTime>) rekursiv, normale Dateien bleiben. */
    @Test
    public void cleanupTempFilesRemovesTmpRestes() throws Exception {
        ws.writeFile(ws.resolve("normal.txt"), "bleibt");
        ws.writeFile(ws.resolve("sub/inner.txt"), "bleibt-auch");
        File tmpRest = new File(ws.getRoot(), "kaputt.tmp123456789012");       // NanoTime-Suffix (12 Stellen)
        assertTrue(tmpRest.createNewFile());
        File tmpRestDeep = new File(ws.getRoot(), "sub/kaputt2.tmp987654321"); // 9 Stellen
        assertTrue(tmpRestDeep.createNewFile());

        ws.cleanupTempFiles();

        assertFalse("Temp-Rest im Root muss weg sein", tmpRest.exists());
        assertFalse("Temp-Rest in Unterordnern muss weg sein", tmpRestDeep.exists());
        assertTrue("normale Datei muss bleiben", ws.resolve("normal.txt").exists());
        assertTrue("normale Datei in Unterordnern muss bleiben", ws.resolve("sub/inner.txt").exists());
    }

    /** Symlink-Zyklus (a/loop -> a) darf beim deleteFile keinen StackOverflowError werfen. */
    @Test
    public void deleteFileSurvivesSymlinkCycle() throws Exception {
        File a = tmp.newFolder("a");
        ws.writeFile(ws.resolve("a/inhalt.txt"), "x");
        File loop = new File(a, "loop");
        try {
            java.nio.file.Files.createSymbolicLink(loop.toPath(), a.toPath());
        } catch (UnsupportedOperationException | IOException notSupported) {
            Assume.assumeTrue("Dateisystem erlaubt keine Symlinks – Zyklus nicht prüfbar", false);
            return;
        }
        try {
            ws.deleteFile(a);   // alt: StackOverflowError; neu: Link wird gelöscht, nicht abgestiegen
        } catch (Throwable t) {
            if (t instanceof Error) fail("deleteFile darf bei Symlink-Zyklus keinen Error werfen: " + t);
            throw t;
        }
        assertFalse("Zyklus-Ordner muss gelöscht sein", a.exists());
    }

    // ===================== Projekte (Arbeits-Ordner) =====================

    @Test public void createAndListProjects() {
        ws.createProject("Projekt A");
        ws.createProject("proj-b");
        assertTrue(ws.projectExists("Projekt A"));
        assertTrue(ws.projectExists("  proj-b  "));
        assertFalse(ws.projectExists("missing"));
        // CASE_INSENSITIVE_ORDER: "proj-b" kommt vor "Projekt A" ('-' < 'e' im Vergleich)
        assertEquals(Arrays.asList("proj-b", "Projekt A"), ws.listProjects());
        assertTrue(Workspace.isValidProjectName("Mein App (v2)"));
        assertTrue(Workspace.isValidProjectName("  trim  "));
        assertFalse(Workspace.isValidProjectName(""));
        assertFalse(Workspace.isValidProjectName("  "));
        assertFalse(Workspace.isValidProjectName(null));
        assertFalse(Workspace.isValidProjectName("../evil"));
        assertFalse(Workspace.isValidProjectName("a/b"));
        assertFalse(Workspace.isValidProjectName("a..b"));
        assertFalse(Workspace.isValidProjectName("."));
    }

    @Test public void duplicateProjectNameFails() {
        ws.createProject("X");
        assertThrows(IllegalStateException.class, () -> ws.createProject("X"));
        assertThrows(IllegalStateException.class, () -> ws.createProject("  X  "));   // trim-normalisiert
    }

    @Test public void activeProjectBecomesWorkingRoot() throws Exception {
        ws.createProject("alpha");
        ws.setActiveProject("alpha");
        assertEquals("alpha", ws.getActiveProject());
        assertEquals(new File(ws.getWorkspaceRoot(), "projects/alpha"), ws.getRoot());
        // resolve liefert Pfade INNERHALB des Projekts
        File f = ws.resolve("src/Main.java");
        assertTrue(f.getAbsolutePath().startsWith(new File(ws.getWorkspaceRoot(), "projects/alpha").getAbsolutePath()));
        // Schreiben/Lesen im Projekt
        ws.writeFile(f, "hallo");
        assertEquals("hallo", ws.readFile(f));
        // tree() zeigt nur das Projekt
        String t = ws.tree();
        assertTrue(t, t.contains("alpha/"));
        assertTrue(t, t.contains("src/"));
        assertFalse(t, t.contains("projects/"));
    }

    @Test public void projectContainmentBlocksEscape() throws Exception {
        ws.createProject("jail");
        ws.setActiveProject("jail");
        // Escape aus dem Projekt blockiert ...
        assertThrows(IllegalArgumentException.class, () -> ws.resolve("../outside.txt"));
        assertThrows(IllegalArgumentException.class, () -> ws.resolve("../../root.txt"));
        // ... auch absolute Pfade
        assertThrows(IllegalArgumentException.class, () -> ws.resolve("/etc/passwd"));
        // INSIDE das Projekt geht – auch via "."
        ws.writeFile(ws.resolve("./a/b.txt"), "x");
        assertTrue(ws.resolve("a/b.txt").exists());
    }

    @Test public void otherProjectsAreInvisibleWhileJailed() throws Exception {
        ws.createProject("a");
        ws.createProject("b");
        ws.setActiveProject("a");
        ws.writeFile(ws.resolve("in-a.txt"), "a");
        ws.setActiveProject("b");
        // Sicht in Projekt b: a nicht erreichbar (Traversal blockiert) und nicht im Baum
        assertThrows(IllegalArgumentException.class, () -> ws.resolve("../a/in-a.txt"));
        assertFalse(ws.tree().contains("in-a.txt"));
    }

    @Test public void clearProjectRestoresWorkspaceRoot() throws Exception {
        ws.createProject("tmp");
        ws.setActiveProject("tmp");
        ws.clearActiveProject();
        assertNull(ws.getActiveProject());
        assertEquals(ws.getWorkspaceRoot(), ws.getRoot());
        // kein Projekt: workspace-root als Arbeits-Ordner, Escape weiterhin blockiert
        assertThrows(IllegalArgumentException.class, () -> ws.resolve("../../etc"));
    }

    @Test public void setActiveProjectRequiresExistingProject() {
        assertThrows(IllegalStateException.class, () -> ws.setActiveProject("gibtsnicht"));
        assertThrows(IllegalArgumentException.class, () -> ws.setActiveProject("../evil"));
        ws.setActiveProject("");          // leer = abwählen, kein Fehler
        assertNull(ws.getActiveProject());
        ws.setActiveProject(null);
        assertNull(ws.getActiveProject());
    }

    @Test public void deleteProjectRemovesFolderAndDeselects() throws Exception {
        ws.createProject("gone");
        ws.setActiveProject("gone");
        ws.writeFile(ws.resolve("f.txt"), "x");
        ws.deleteProject("gone");
        assertFalse(new File(ws.getWorkspaceRoot(), "projects/gone").exists());
        assertNull(ws.getActiveProject());
        assertThrows(IOException.class, () -> ws.deleteProject("gone"));
    }
}
