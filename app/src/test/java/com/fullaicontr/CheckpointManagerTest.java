package com.fullaicontr;

import org.junit.Assume;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.List;
import static org.junit.Assert.*;

/** CheckpointManager: Snapshot/Restore-Roundtrip, Überschreiben gleicher ID, Listen/Löschen,
 *  Traversal-Schutz (ungültige IDs/Projektnamen) und MAX_FILES-Cap. */
public class CheckpointManagerTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private Workspace ws;
    private File wsRoot;
    private File projRoot;
    private CheckpointManager cm;

    @Before
    public void setUp() throws Exception {
        wsRoot = tmp.newFolder("ws");
        ws = new Workspace(wsRoot);
        ws.createProject("proj");
        ws.setActiveProject("proj");
        projRoot = ws.getRoot();
        cm = new CheckpointManager(wsRoot);
    }

    // ---------- Snapshot -> Restore Roundtrip ----------

    @Test
    public void snapshotAndRestoreRoundTrip() throws Exception {
        ws.writeFile(ws.resolve("a.txt"), "v1-a");
        ws.writeFile(ws.resolve("b.txt"), "v1-b");
        ws.writeFile(ws.resolve("sub/c.txt"), "v1-c");

        CheckpointManager.Stats s = cm.snapshot("proj", "cp1", projRoot);
        // Checkpoint muss OUTSIDE des Arbeits-Roots liegen: direkt unter wsRoot/.checkpoints
        assertTrue("Checkpoint-Lager unter wsRoot/.checkpoints/proj/cp1",
                new File(wsRoot, ".checkpoints/proj/cp1").isDirectory());
        assertEquals("Ordner zählen mit: 3 Dateien + Ordner sub", 4, s.files);
        assertTrue("Bytes müssen gezählt werden", s.bytes > 0);
        assertTrue("keine Fehler erwartet: " + s.errors, s.errors.isEmpty());
        assertTrue("Summary muss Dateien nennen: " + s.summary(), s.summary().contains("4 Dateien"));

        // Arbeits-Ordner verändern: ändern, löschen, neu anlegen
        ws.writeFile(ws.resolve("a.txt"), "v2-a");
        ws.deleteFile(ws.resolve("b.txt"));
        ws.writeFile(ws.resolve("d.txt"), "neu");

        CheckpointManager.Stats r = cm.restore("proj", "cp1", projRoot);
        assertEquals(4, r.files);
        assertEquals("a.txt zurück auf Snapshot-Stand", "v1-a", ws.readFile(ws.resolve("a.txt")));
        assertEquals("b.txt muss wieder da sein", "v1-b", ws.readFile(ws.resolve("b.txt")));
        assertEquals("Unterordner-Inhalt unverändert", "v1-c", ws.readFile(ws.resolve("sub/c.txt")));
        assertFalse("Nach restore angelegte Datei muss weg sein", ws.resolve("d.txt").exists());
        // COPY-FIRST: kein Staging-Rest darf überleben
        assertFalse("Staging-Ordner muss aufgeräumt sein",
                new File(wsRoot, ".checkpoints/proj/cp1" + CheckpointManager.RESTORE_TMP_SUFFIX).exists());
    }

    /** COPY-FIRST: Ist der Checkpoint nicht lesbar, darf projectRoot NICHT angerührt werden. */
    @Test
    public void restoreKeepsOldStateWhenCheckpointUnreadable() throws Exception {
        ws.writeFile(ws.resolve("a.txt"), "v1");
        cm.snapshot("proj", "cp1", projRoot);
        File unreadable = new File(wsRoot, ".checkpoints/proj/cp1/a.txt");
        Assume.assumeTrue("chmod wird auf diesem FS nicht erzwungen – Test nicht prüfbar",
                unreadable.setReadable(false, false) && !unreadable.canRead());

        // Neuer "aktueller" Zustand, der NICHT verloren gehen darf
        ws.writeFile(ws.resolve("a.txt"), "v2-aktuell");
        ws.writeFile(ws.resolve("wichtig.txt"), "bleibt");

        assertThrows(IOException.class, () -> cm.restore("proj", "cp1", projRoot));
        assertEquals("alter Zustand muss erhalten bleiben (COPY-FIRST)",
                "v2-aktuell", ws.readFile(ws.resolve("a.txt")));
        assertTrue("es darf nichts gelöscht worden sein", ws.resolve("wichtig.txt").exists());
    }

    /** Stale Staging-Reste (Prozess-Kill mitten im Restore) werden gereinigt und nicht als Checkpoint gelistet. */
    @Test
    public void restoreCleansStaleStagingDir() throws Exception {
        ws.writeFile(ws.resolve("a.txt"), "v1");
        cm.snapshot("proj", "cp1", projRoot);

        File stale = new File(wsRoot, ".checkpoints/proj/cp1" + CheckpointManager.RESTORE_TMP_SUFFIX);
        assertTrue(new File(stale, "muell.txt").getParentFile().mkdirs());
        assertTrue(new File(stale, "muell.txt").createNewFile());

        assertFalse("Staging-Rest darf nicht als Checkpoint gelistet werden",
                cm.listCheckpoints("proj").contains("cp1" + CheckpointManager.RESTORE_TMP_SUFFIX));

        ws.writeFile(ws.resolve("a.txt"), "v2");
        cm.restore("proj", "cp1", projRoot);
        assertEquals("v1", ws.readFile(ws.resolve("a.txt")));
        assertFalse("Staging muss nach Restore weg sein (finally)", stale.exists());
    }

    /** Symlinks werden beim Snapshot übersprungen und beim Restore-Löschen nicht abgestiegen. */
    @Test
    public void snapshotSkipsSymlinksAndRestoreDoesNotFollowThem() throws Exception {
        File outside = tmp.newFolder("outside");
        File marker = new File(outside, "marker.txt");
        assertTrue(marker.createNewFile());
        File link = new File(projRoot, "link.txt");
        try {
            Files.createSymbolicLink(link.toPath(), outside.toPath());
        } catch (UnsupportedOperationException | IOException notSupported) {
            Assume.assumeNoException("Dateisystem erlaubt keine Symlinks – nicht prüfbar", notSupported);
        }
        ws.writeFile(ws.resolve("normal.txt"), "n");

        CheckpointManager.Stats s = cm.snapshot("proj", "cp1", projRoot);
        boolean reported = false;
        for (String e : s.errors) if (e.contains("link.txt")) reported = true;
        assertTrue("Symlink-Skip muss in errors stehen: " + s.errors, reported);
        assertFalse("Checkpoint darf den Symlink nicht enthalten",
                new File(wsRoot, ".checkpoints/proj/cp1/link.txt").exists());

        CheckpointManager.Stats r = cm.restore("proj", "cp1", projRoot);
        assertTrue("Fehler-Sammlung muss Symlink-Skip enthalten: " + r.errors,
                !r.errors.isEmpty());
        assertEquals("normale Datei muss restored sein", "n", ws.readFile(ws.resolve("normal.txt")));
        assertFalse("Symlink im Projekt muss als Link gelöscht sein", link.exists());
        assertTrue("Symlink-ZIEL darf beim Löschen nicht angerührt werden", marker.exists());
    }

    /** Rekursionstiefe > MAX_DEPTH wird abgebrochen und als Fehler gemeldet. */
    @Test
    public void snapshotStopsAtDepthLimit() throws Exception {
        File deep = projRoot;
        for (int i = 0; i <= CheckpointManager.MAX_DEPTH; i++) {   // MAX_DEPTH+1 Ebenen
            deep = new File(deep, "e" + i);
            assertTrue(deep.mkdir());
        }
        CheckpointManager.Stats s = cm.snapshot("proj", "cpdeep", projRoot);
        boolean depthError = false;
        for (String e : s.errors) if (e.contains("zu tief")) depthError = true;
        assertTrue("Tiefen-Fehler muss gemeldet werden: " + s.errors, depthError);
    }

    // ---------- Überschreiben mit gleicher ID ----------

    @Test
    public void snapshotOverwritesSameId() throws Exception {
        ws.writeFile(ws.resolve("f.txt"), "v1");
        ws.writeFile(ws.resolve("old.txt"), "alte");
        cm.snapshot("proj", "cp1", projRoot);

        ws.deleteFile(ws.resolve("old.txt"));
        ws.writeFile(ws.resolve("f.txt"), "v2");
        CheckpointManager.Stats s2 = cm.snapshot("proj", "cp1", projRoot); // überschreibt cp1
        assertEquals(1, s2.files); // alter Stand komplett ersetzt, nicht gemischt

        ws.writeFile(ws.resolve("f.txt"), "v3"); // abweichen lassen
        cm.restore("proj", "cp1", projRoot);

        assertEquals("Restore muss v2 liefern (letzte Snapshot-Version)", "v2", ws.readFile(ws.resolve("f.txt")));
        assertFalse("Gelöschte Datei darf nach Überschreiben nicht wieder auftauchen", ws.resolve("old.txt").exists());
    }

    // ---------- List / Delete ----------

    @Test
    public void listAndDelete() throws Exception {
        ws.writeFile(ws.resolve("x.txt"), "x");
        cm.snapshot("proj", "cpB", projRoot);
        cm.snapshot("proj", "cpA", projRoot);

        List<String> ids = cm.listCheckpoints("proj");
        assertEquals(2, ids.size());
        assertEquals("alphabetisch sortiert", java.util.Arrays.asList("cpA", "cpB"), ids);

        assertTrue("deleteCheckpoint muss true liefern", cm.deleteCheckpoint("proj", "cpB"));
        assertEquals(java.util.Collections.singletonList("cpA"), cm.listCheckpoints("proj"));
        assertFalse("zweites Löschen -> false", cm.deleteCheckpoint("proj", "cpB"));

        try {
            cm.restore("proj", "cpB", projRoot);
            fail("restore nach delete muss IllegalStateException werfen");
        } catch (IllegalStateException expected) { /* ok */ }

        assertEquals("usedBytes muss Dateigrößen summieren",
                new File(projRoot, "x.txt").length(), cm.usedBytes("proj"));
    }

    // ---------- Traversal-Schutz ----------

    @Test
    public void invalidIdRejected() throws Exception {
        ws.writeFile(ws.resolve("a.txt"), "a");

        assertThrows(IllegalArgumentException.class,
                () -> cm.snapshot("proj", "../evil", projRoot));
        assertThrows(IllegalArgumentException.class,
                () -> cm.snapshot("proj", "a/b", projRoot));
        assertThrows(IllegalArgumentException.class,
                () -> cm.restore("proj", "..", projRoot));
        assertThrows(IllegalArgumentException.class,
                () -> cm.deleteCheckpoint("proj", "../evil"));
        assertThrows(IllegalArgumentException.class,
                () -> cm.snapshot("../evil", "ok", projRoot));
        assertThrows(IllegalArgumentException.class,
                () -> cm.listCheckpoints(null));

        assertFalse("checkpointManager.isValidId(\"..\")", CheckpointManager.isValidId(".."));
        assertFalse(CheckpointManager.isValidId("."));
        assertFalse(CheckpointManager.isValidId("a/b"));
        assertFalse(CheckpointManager.isValidId(null));
        assertFalse("max 64 Zeichen", CheckpointManager.isValidId(new String(new char[65]).replace('\0', 'a')));
        assertTrue(CheckpointManager.isValidId("ok-id_1"));
        assertTrue(CheckpointManager.isValidId(new String(new char[64]).replace('\0', 'a')));

        assertEquals("kein Checkpoint durch ungültige IDs entstanden", 0, cm.listCheckpoints("proj").size());
    }

    // ---------- MAX_FILES-Cap ----------

    @Test
    public void capWorks() throws Exception {
        int total = CheckpointManager.MAX_FILES + 5; // 3005 kleine Dateien
        StringBuilder name = new StringBuilder();
        for (int i = 0; i < total; i++) {
            name.setLength(0);
            name.append("many/f").append(i).append(".txt");
            ws.writeFile(ws.resolve(name.toString()), "x");
        }
        CheckpointManager.Stats s = cm.snapshot("proj", "cpbig", projRoot);
        assertTrue("Cap muss truncated setzen", s.truncated);
        assertEquals("genau MAX_FILES Dateien kopiert", CheckpointManager.MAX_FILES, s.files);
        assertTrue("Cap-Hinweis muss in errors stehen", !s.errors.isEmpty());
        assertTrue("Summary muss Unvollständigkeit melden: " + s.summary(),
                s.summary().contains("unvollständig"));
    }
}
