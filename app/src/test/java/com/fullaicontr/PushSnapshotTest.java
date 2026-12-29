package com.fullaicontr;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import static org.junit.Assert.*;

/**
 * Push-Snapshot: sha256-Hashes der Projektdateien relativ zum Projekt-Root,
 * Diff gegen den letzten Push (neu/geändert/gelöscht) und JSON-Store in
 * <workspace>/.ghpush/<projekt>.json (außerhalb des Projekt-Ordners – wird
 * weder gezippt noch vom Agent gesehen).
 */
public class PushSnapshotTest {

    private File tmp;
    private File wsRoot;
    private Workspace ws;
    private File projDir;

    @Before
    public void setUp() throws Exception {
        tmp = Files.createTempDirectory("ghpush-test").toFile();
        wsRoot = new File(tmp, "workspace");
        wsRoot.mkdirs();
        ws = new Workspace(wsRoot);
        ws.createProject("Testprojekt");
        projDir = new File(new File(wsRoot, "projects"), "Testprojekt");
    }

    @After
    public void tearDown() {
        deleteRecursive(tmp);
    }

    private static void deleteRecursive(File f) {
        File[] c = f.listFiles();
        if (c != null) for (File x : c) deleteRecursive(x);
        f.delete();
    }

    private void writeFile(String rel, String content) throws Exception {
        File f = new File(projDir, rel);
        f.getParentFile().mkdirs();
        try (OutputStream out = new FileOutputStream(f)) {
            out.write(content.getBytes(StandardCharsets.UTF_8));
        }
    }

    // =====================================================================================
    // Snapshot: scanden + ignorieren
    // =====================================================================================

    @Test
    public void scanHashesAllProjectFiles() throws Exception {
        writeFile("README.md", "# Test");
        writeFile("src/A.java", "class A {}");
        writeFile("src/deep/B.java", "class B {}");
        Map<String, String> snap = PushSnapshot.scan(ws, "Testprojekt");
        assertEquals(3, snap.size());
        assertTrue(snap.containsKey("README.md"));
        assertTrue(snap.containsKey("src/A.java"));
        assertTrue(snap.containsKey("src/deep/B.java"));
        // deterministisch: gleicher Inhalt -> exakt der sha256 des Inhalts
        assertEquals(sha256("class A {}"), snap.get("src/A.java"));
        assertEquals(sha256("class B {}"), snap.get("src/deep/B.java"));
        assertNotEquals(snap.get("README.md"), snap.get("src/A.java"));
    }

    private static String sha256(String s) throws Exception {
        java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
        StringBuilder sb = new StringBuilder();
        for (byte b : md.digest(s.getBytes(java.nio.charset.StandardCharsets.UTF_8)))
            sb.append(String.format("%02x", b));
        return sb.toString();
    }

    @Test
    public void scanSkipsCheckpointsAndTempReste() throws Exception {
        writeFile("a.txt", "a");
        writeFile(".checkpoints/run1/a.txt", "x");
        writeFile("a.txt.tmp123456789", "tmp");   // Atomic-Write-Reste (RegExp .tmp\d{9,})
        writeFile(".gitignore", "build/");          // Punkt-Dateien wie .gitignore SIND Push-Kandidaten
        Map<String, String> snap = PushSnapshot.scan(ws, "Testprojekt");
        assertTrue(snap.containsKey("a.txt"));
        assertTrue(snap.containsKey(".gitignore"));
        assertFalse(snap.containsKey(".checkpoints/run1/a.txt"));
        assertFalse(snap.containsKey("a.txt.tmp123456789"));
        assertEquals(2, snap.size());
    }

    @Test
    public void scanEmptyProjectIsEmpty() {
        assertTrue(PushSnapshot.scan(ws, "Testprojekt").isEmpty());
    }

    // =====================================================================================
    // Diff
    // =====================================================================================

    @Test
    public void diffDetectsAddedChangedDeleted() {
        Map<String, String> old = new LinkedHashMap<>();
        old.put("gleich.txt", "h1");
        old.put("geaendert.txt", "alt");
        old.put("geloescht.txt", "weg");
        Map<String, String> neu = new LinkedHashMap<>();
        neu.put("gleich.txt", "h1");
        neu.put("geaendert.txt", "neu");
        neu.put("neu.txt", "frisch");

        PushSnapshot.Diff d = PushSnapshot.diff(old, neu);
        assertEquals(1, d.added.size());
        assertEquals("neu.txt", d.added.get(0));
        assertEquals(1, d.changed.size());
        assertEquals("geaendert.txt", d.changed.get(0));
        assertEquals(1, d.deleted.size());
        assertEquals("geloescht.txt", d.deleted.get(0));
        assertFalse(d.isEmpty());
    }

    @Test
    public void diffIdenticalIsEmpty() {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("x", "1");
        assertTrue(PushSnapshot.diff(m, new LinkedHashMap<>(m)).isEmpty());
        assertTrue(PushSnapshot.diff(new LinkedHashMap<>(), new LinkedHashMap<>()).isEmpty());
    }

    @Test
    public void diffNullOldMeansEverythingAdded() {
        Map<String, String> neu = new LinkedHashMap<>();
        neu.put("a", "1");
        neu.put("b", "2");
        PushSnapshot.Diff d = PushSnapshot.diff(null, neu);
        assertEquals(2, d.added.size());
        assertEquals(0, d.deleted.size());
    }

    // =====================================================================================
    // JSON-Store (Round-Trip über .ghpush/<projekt>.json)
    // =====================================================================================

    @Test
    public void storeLoadRoundTrip() throws Exception {
        Map<String, String> snap = new LinkedHashMap<>();
        snap.put("a.txt", "hash-a");
        snap.put("sub/b.txt", "hash-b");
        PushSnapshot.store(ws, "Testprojekt", snap);

        File stored = new File(new File(wsRoot, PushSnapshot.GHPUSH_DIR), "Testprojekt.json");
        assertTrue(stored.exists());

        Map<String, String> loaded = PushSnapshot.load(ws, "Testprojekt");
        assertEquals(snap, loaded);
    }

    @Test
    public void loadMissingReturnsNull() {
        assertNull(PushSnapshot.load(ws, "Testprojekt"));
    }

    @Test
    public void loadBrokenJsonReturnsNull() throws Exception {
        File dir = new File(wsRoot, PushSnapshot.GHPUSH_DIR);
        dir.mkdirs();
        try (OutputStream out = new FileOutputStream(new File(dir, "Testprojekt.json"))) {
            out.write("kein json".getBytes(StandardCharsets.UTF_8));
        }
        assertNull(PushSnapshot.load(ws, "Testprojekt"));
    }

    // =====================================================================================
    // summary()
    // =====================================================================================

    @Test
    public void summaryCounts() {
        PushSnapshot.Diff d = new PushSnapshot.Diff();
        d.added.add("a");
        d.changed.add("b");
        d.changed.add("c");
        d.deleted.add("d");
        assertEquals("1 neu, 2 geändert, 1 gelöscht", d.summary());
        assertEquals("nichts zu tun", new PushSnapshot.Diff().summary());
    }

    // =====================================================================================
    // .gitignore-Bewusstsein (K12 #7)
    // =====================================================================================

    @Test
    public void gitignoreExcludesFilesButIsItselfPushed() throws Exception {
        writeFile(".gitignore", "*.log\nbuild/\n");
        writeFile("app.txt", "hallo");
        writeFile("debug.log", "x");
        writeFile("src/sub.log", "x");
        writeFile("build/out.txt", "x");
        PushSnapshot.ScanResult r = PushSnapshot.scanGitFull(ws, "Testprojekt");
        assertTrue(r.files.containsKey(".gitignore"));   // die Regeln selbst MUSS ins Repo
        assertTrue(r.files.containsKey("app.txt"));
        assertFalse(r.files.containsKey("debug.log"));
        assertFalse(r.files.containsKey("src/sub.log"));
        assertFalse(r.files.containsKey("build/out.txt"));
        assertEquals(3, r.ignored);                      // debug.log + src/sub.log + build/ (Ordner zählt 1)
    }

    @Test
    public void reincludePatternWorksInScan() throws Exception {
        // build/* ignoriert nur die KINDER von build (nicht den Ordner) → keep.log kommt zurück
        writeFile(".gitignore", "build/*\n!build/keep.log\n");
        writeFile("build/keep.log", "x");
        writeFile("build/other.txt", "x");
        PushSnapshot.ScanResult r = PushSnapshot.scanGitFull(ws, "Testprojekt");
        assertTrue(r.files.containsKey("build/keep.log"));
        assertFalse(r.files.containsKey("build/other.txt"));
    }

    @Test
    public void subDirectoryGitignoreWins() throws Exception {
        writeFile(".gitignore", "*.log\n");
        writeFile("src/debug.log", "x");
        writeFile("src/.gitignore", "!debug.log\n");
        writeFile("src/other.log", "x");
        writeFile("top.log", "x");
        PushSnapshot.ScanResult r = PushSnapshot.scanGitFull(ws, "Testprojekt");
        assertTrue(r.files.containsKey("src/debug.log")); // Re-Include der tieferen Datei
        assertFalse(r.files.containsKey("src/other.log"));
        assertFalse(r.files.containsKey("top.log"));
        assertTrue(r.files.containsKey("src/.gitignore"));
    }

    @Test
    public void gitDirNeverPushed() throws Exception {
        writeFile(".git/config", "x");
        writeFile("a.txt", "x");
        PushSnapshot.ScanResult r = PushSnapshot.scanGitFull(ws, "Testprojekt");
        assertFalse(r.files.containsKey(".git/config"));
        assertTrue(r.files.containsKey("a.txt"));
    }

    @Test
    public void oldMapApiStaysCompatible() throws Exception {
        writeFile(".gitignore", "*.log\n");
        writeFile("a.txt", "x");
        writeFile("b.log", "x");
        Map<String, String> m = PushSnapshot.scanGit(ws, "Testprojekt");
        assertFalse(m.containsKey("b.log"));
        assertTrue(m.containsKey("a.txt"));
        assertTrue(m.containsKey(".gitignore"));
    }
}
