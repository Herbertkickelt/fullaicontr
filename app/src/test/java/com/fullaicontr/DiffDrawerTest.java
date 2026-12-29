package com.fullaicontr;

import org.junit.Assume;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import static org.junit.Assert.*;

/** DiffDrawer: Vergleich Checkpoint ↔ Projekt-Stand (geändert/entfernt/neu, Caps, SAME nicht
 *  gelistet, Symlink-Skip), summary- und render-Formate sowie CheckpointManager.restoreFile-
 *  Roundtrip (eine Datei aus dem Snapshot zurückholen). */
public class DiffDrawerTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private File wsRoot;
    private File projRoot;
    private CheckpointManager cm;

    @Before
    public void setUp() throws Exception {
        wsRoot = tmp.newFolder("ws");
        projRoot = new File(wsRoot, "projects/proj");
        assertTrue(projRoot.mkdirs());
        cm = new CheckpointManager(wsRoot);
    }

    // ---------- Helpers ----------

    private static void write(File root, String rel, String content) throws IOException {
        File f = new File(root, rel);
        File parent = f.getParentFile();
        if (parent != null) assertTrue(parent.isDirectory() || parent.mkdirs());
        Files.write(f.toPath(), content.getBytes(StandardCharsets.UTF_8));
    }

    private static String read(File root, String rel) throws IOException {
        return new String(Files.readAllBytes(new File(root, rel).toPath()), StandardCharsets.UTF_8);
    }

    private static List<String> pathsOf(List<DiffDrawer.FileChange> changes, String kind) {
        List<String> out = new ArrayList<>();
        for (DiffDrawer.FileChange c : changes)
            if (kind.equals(c.kind)) out.add(c.relPath);
        return out;
    }

    private static DiffDrawer.FileChange find(List<DiffDrawer.FileChange> changes, String rel) {
        for (DiffDrawer.FileChange c : changes)
            if (c.relPath.equals(rel)) return c;
        return null;
    }

    // ---------- compareWithCheckpoint ----------

    @Test
    public void compareChangedRemovedAdded() throws Exception {
        write(projRoot, "a.txt", "alt-a");
        write(projRoot, "sub/B.java", "identisch");
        write(projRoot, "weg.txt", "fliegt raus");
        cm.snapshot("proj", "cp1", projRoot);

        // Projekt verändern: geändert, unverändert gelassen, gelöscht, neu
        write(projRoot, "a.txt", "neu-a");
        new File(projRoot, "weg.txt").delete();
        write(projRoot, "neu/c.txt", "neu");

        List<DiffDrawer.FileChange> diff = DiffDrawer.compareWithCheckpoint(
                new File(wsRoot, ".checkpoints/proj/cp1"), projRoot, 50);

        List<String> changed = pathsOf(diff, DiffDrawer.KIND_CHANGED);
        assertEquals(1, changed.size());
        assertEquals("a.txt", changed.get(0));
        assertEquals(DiffDrawer.KIND_CHANGED, find(diff, "a.txt").kind);

        assertEquals(1, pathsOf(diff, DiffDrawer.KIND_REMOVED).size());
        assertEquals("weg.txt", pathsOf(diff, DiffDrawer.KIND_REMOVED).get(0));

        assertEquals(1, pathsOf(diff, DiffDrawer.KIND_ADDED).size());
        assertEquals("neu/c.txt", pathsOf(diff, DiffDrawer.KIND_ADDED).get(0));
    }

    @Test
    public void identicalFilesAreNotListed() throws Exception {
        write(projRoot, "a.txt", "x");
        write(projRoot, "sub/deep/B.java", "y");
        cm.snapshot("proj", "cp1", projRoot);

        List<DiffDrawer.FileChange> diff = DiffDrawer.compareWithCheckpoint(
                new File(wsRoot, ".checkpoints/proj/cp1"), projRoot, 50);
        assertTrue("identische Dateien dürfen nicht gelistet sein: " + diff, diff.isEmpty());
        assertEquals("keine Änderungen", DiffDrawer.summary(diff));
    }

    @Test
    public void maxPerKindCapsEachCategory() throws Exception {
        for (int i = 0; i < 3; i++) write(projRoot, "old" + i + ".txt", "cp" + i);
        cm.snapshot("proj", "cp1", projRoot);

        for (int i = 0; i < 3; i++) {
            write(projRoot, "old" + i + ".txt", "neu" + i);   // 3 geändert
            write(projRoot, "new" + i + ".txt", "n" + i);     // 3 neu
        }

        List<DiffDrawer.FileChange> capped = DiffDrawer.compareWithCheckpoint(
                new File(wsRoot, ".checkpoints/proj/cp1"), projRoot, 2);
        assertEquals("CHANGED gecappt auf 2", 2, pathsOf(capped, DiffDrawer.KIND_CHANGED).size());
        assertEquals("ADDED gecappt auf 2", 2, pathsOf(capped, DiffDrawer.KIND_ADDED).size());
        assertEquals("REMOVED bleibt 0", 0, pathsOf(capped, DiffDrawer.KIND_REMOVED).size());

        List<DiffDrawer.FileChange> full = DiffDrawer.compareWithCheckpoint(
                new File(wsRoot, ".checkpoints/proj/cp1"), projRoot, 0);
        assertEquals("cap<=0 = unbegrenzt: alle 3 geändert", 3, pathsOf(full, DiffDrawer.KIND_CHANGED).size());
        assertEquals("alle 3 neu", 3, pathsOf(full, DiffDrawer.KIND_ADDED).size());
    }

    @Test
    public void removedFilesAppearWhenCheckpointHasMore() throws Exception {
        write(projRoot, "a.txt", "a");
        write(projRoot, "sub/B.java", "b");
        cm.snapshot("proj", "cp1", projRoot);
        assertTrue(new File(projRoot, "sub/B.java").delete());

        List<DiffDrawer.FileChange> diff = DiffDrawer.compareWithCheckpoint(
                new File(wsRoot, ".checkpoints/proj/cp1"), projRoot, 50);
        assertEquals(1, diff.size());
        assertEquals(DiffDrawer.KIND_REMOVED, diff.get(0).kind);
        assertEquals("sub/B.java", diff.get(0).relPath);
    }

    @Test
    public void symlinksAreSkipped() throws Exception {
        write(projRoot, "a.txt", "a");
        cm.snapshot("proj", "cp1", projRoot);

        // Symlink im Projekt-Ordner (auf Datei AUSSERHALB) – würde ohne Schutz als "neu" gelten
        File outside = tmp.newFile("outside.txt");
        Files.write(outside.toPath(), "geheim".getBytes(StandardCharsets.UTF_8));
        try {
            Files.createSymbolicLink(new File(projRoot, "link.txt").toPath(), outside.toPath());
        } catch (UnsupportedOperationException | IOException e) {
            Assume.assumeNoException("Dateisystem unterstützt keine Symlinks", e);
        }
        // Symlink im Checkpoint (auf Datei im Projekt)
        try {
            Files.createSymbolicLink(new File(wsRoot, ".checkpoints/proj/cp1/cplink.txt").toPath(),
                    new File(projRoot, "a.txt").toPath());
        } catch (UnsupportedOperationException | IOException e) {
            Assume.assumeNoException("Dateisystem unterstützt keine Symlinks", e);
        }

        List<DiffDrawer.FileChange> diff = DiffDrawer.compareWithCheckpoint(
                new File(wsRoot, ".checkpoints/proj/cp1"), projRoot, 50);
        assertTrue("Symlinks dürfen weder als neu noch als entfernt erscheinen: " + diff, diff.isEmpty());
    }

    // ---------- summary ----------

    @Test
    public void summaryCountsAndOmitsZeroCategories() {
        List<DiffDrawer.FileChange> all = new ArrayList<>();
        all.add(new DiffDrawer.FileChange("a.txt", DiffDrawer.KIND_CHANGED));
        all.add(new DiffDrawer.FileChange("b.txt", DiffDrawer.KIND_CHANGED));
        all.add(new DiffDrawer.FileChange("src/C.java", DiffDrawer.KIND_CHANGED));
        all.add(new DiffDrawer.FileChange("weg.txt", DiffDrawer.KIND_REMOVED));
        all.add(new DiffDrawer.FileChange("neu1.txt", DiffDrawer.KIND_ADDED));
        all.add(new DiffDrawer.FileChange("neu2.txt", DiffDrawer.KIND_ADDED));
        assertEquals("3 geändert · 1 entfernt · 2 neu", DiffDrawer.summary(all));

        List<DiffDrawer.FileChange> onlyAdded = new ArrayList<>();
        onlyAdded.add(new DiffDrawer.FileChange("n1", DiffDrawer.KIND_ADDED));
        onlyAdded.add(new DiffDrawer.FileChange("n2", DiffDrawer.KIND_ADDED));
        assertEquals("0er-Kategorien entfallen", "2 neu", DiffDrawer.summary(onlyAdded));

        assertEquals("keine Änderungen", DiffDrawer.summary(new ArrayList<DiffDrawer.FileChange>()));
        assertEquals("null-sicher", "keine Änderungen", DiffDrawer.summary(null));
    }

    // ---------- render ----------

    @Test
    public void renderGroupsByCategory() {
        List<DiffDrawer.FileChange> changes = new ArrayList<>();
        changes.add(new DiffDrawer.FileChange("a.txt", DiffDrawer.KIND_CHANGED));
        changes.add(new DiffDrawer.FileChange("src/B.java", DiffDrawer.KIND_CHANGED));
        changes.add(new DiffDrawer.FileChange("old.txt", DiffDrawer.KIND_REMOVED));
        changes.add(new DiffDrawer.FileChange("c.txt", DiffDrawer.KIND_ADDED));

        String expected = "GEÄNDERT\n"
                + "  a.txt\n"
                + "  src/B.java\n"
                + "ENTFERNT\n"
                + "  old.txt\n"
                + "NEU\n"
                + "  c.txt";
        assertEquals(expected, DiffDrawer.render(changes));
        assertEquals("keine Änderungen", DiffDrawer.render(new ArrayList<DiffDrawer.FileChange>()));
    }

    @Test
    public void renderCapsAtTwentyAndShowsOverflow() {
        List<DiffDrawer.FileChange> changes = new ArrayList<>();
        for (int i = 0; i < 25; i++)
            changes.add(new DiffDrawer.FileChange("f" + i + ".txt", DiffDrawer.KIND_CHANGED));

        String out = DiffDrawer.render(changes);
        assertTrue(out.startsWith("GEÄNDERT\n"));
        for (int i = 0; i < 20; i++) assertTrue(out.contains("  f" + i + ".txt\n"));
        assertFalse("f20 darf nicht mehr gelistet sein", out.contains("  f20.txt"));
        assertTrue(out, out.endsWith("  … und 5 weitere"));
        assertEquals(20, out.split("\n  f", -1).length - 1);
    }

    // ---------- CheckpointManager.restoreFile ----------

    @Test
    public void restoreFileRoundTrip() throws Exception {
        write(projRoot, "a.txt", "v1-a");
        write(projRoot, "sub/c.txt", "v1-c");
        cm.snapshot("proj", "cp1", projRoot);

        // beide Dateien ändern (eine im Top-Level, eine verschachtelt)
        write(projRoot, "a.txt", "v2-a");
        write(projRoot, "sub/c.txt", "v2-c");

        CheckpointManager.Stats s1 = cm.restoreFile("proj", "cp1", "a.txt", projRoot);
        assertEquals("genau eine Datei restauriert", 1, s1.files);
        assertTrue(s1.bytes > 0);
        assertEquals("v1-a", read(projRoot, "a.txt"));
        assertEquals("andere Datei bleibt verändert", "v2-c", read(projRoot, "sub/c.txt"));

        CheckpointManager.Stats s2 = cm.restoreFile("proj", "cp1", "sub/c.txt", projRoot);
        assertEquals(1, s2.files);
        assertEquals("v1-c", read(projRoot, "sub/c.txt"));
    }

    @Test
    public void restoreFileRejectsMissingCheckpointAndTraversal() throws Exception {
        write(projRoot, "a.txt", "a");
        cm.snapshot("proj", "cp1", projRoot);
        write(projRoot, "a.txt", "verändert");

        try {
            cm.restoreFile("proj", "gibtsnicht", "a.txt", projRoot);
            fail("fehlender Checkpoint muss IllegalStateException werfen");
        } catch (IllegalStateException expected) { /* ok */ }

        try {
            cm.restoreFile("proj", "cp1", "nichtda.txt", projRoot);
            fail("fehlende Datei im Checkpoint muss IllegalStateException werfen");
        } catch (IllegalStateException expected) { /* ok */ }

        try {
            cm.restoreFile("proj", "cp1", "../other/secrets.txt", projRoot);
            fail("\"..\" muss abgelehnt werden");
        } catch (IllegalArgumentException expected) { /* ok */ }

        try {
            cm.restoreFile("proj", "cp1", "/etc/passwd", projRoot);
            fail("absoluter Pfad muss abgelehnt werden");
        } catch (IllegalArgumentException expected) { /* ok */ }

        assertEquals("nichts durfte überschrieben werden", "verändert", read(projRoot, "a.txt"));
    }
}
