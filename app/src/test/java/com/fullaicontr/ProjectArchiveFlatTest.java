package com.fullaicontr;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import static org.junit.Assert.*;

/**
 * importZipFlat (GitHub-Klon): GitHub-zipball-Archive haben einen Root-Ordner
 * "owner-repo-sha/" – beim Import als Projekt wird genau dieser Prefix gestrippt,
 * damit die Dateien direkt im Projekt-Root landen. ZIPs ohne Root-Ordner verhalten
 * sich wie importZip (Superset). Zip-Slip-Schutz bleibt unverändert wirksam.
 */
public class ProjectArchiveFlatTest {

    private File tmp;
    private Workspace ws;

    @Before
    public void setUp() throws Exception {
        tmp = Files.createTempDirectory("ghzip-test").toFile();
        File wsRoot = new File(tmp, "workspace");
        wsRoot.mkdirs();
        ws = new Workspace(wsRoot);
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

    /** ZIP aus Entry-Paaren (relativer Name -> Inhalt; null = Verzeichnis-Eintrag). */
    private static InputStream zip(String... nameContentPairs) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(bos)) {
            for (int i = 0; i < nameContentPairs.length; i += 2) {
                String name = nameContentPairs[i];
                String content = nameContentPairs[i + 1];
                zos.putNextEntry(new ZipEntry(name));
                if (content != null) zos.write(content.getBytes(StandardCharsets.UTF_8));
                zos.closeEntry();
            }
        }
        return new ByteArrayInputStream(bos.toByteArray());
    }

    private String read(String rel) throws Exception {
        return new String(Files.readAllBytes(new File(ws.getRoot(), rel).toPath()), StandardCharsets.UTF_8);
    }

    @Test
    public void stripsGithubRootPrefix() throws Exception {
        ProjectArchive.Stats st = ProjectArchive.importZipFlat(ws, zip(
                "Herbertkickelt-fullaicontr-abc123/", null,
                "Herbertkickelt-fullaicontr-abc123/README.md", "# Hi",
                "Herbertkickelt-fullaicontr-abc123/src/A.java", "class A {}"),
                "fullaicontr");
        assertEquals(2, st.files);
        assertTrue(ws.listProjects().contains("fullaicontr"));
        assertEquals("fullaicontr", ws.getActiveProject());
        assertEquals("# Hi", read("README.md"));
        assertEquals("class A {}", read("src/A.java"));
    }

    @Test
    public void zipWithoutPrefixImportsDirectly() throws Exception {
        ProjectArchive.Stats st = ProjectArchive.importZipFlat(ws, zip(
                "a.txt", "eins",
                "dir/b.txt", "zwei"),
                "Flach");
        assertEquals(2, st.files);
        assertEquals("eins", read("a.txt"));
        assertEquals("zwei", read("dir/b.txt"));
    }

    @Test
    public void zipSlipStillBlocked() throws Exception {
        ProjectArchive.Stats st = ProjectArchive.importZipFlat(ws, zip(
                "root/", null,
                "root/x.txt", "ok",
                "root/../../evil.txt", "böse",
                "root/../../evil2.txt", "böse2"),
                "Sicher");
        assertEquals(1, st.files);
        assertEquals(2, st.skipped);
        assertFalse(new File(tmp, "evil.txt").exists());
        assertFalse(new File(tmp, "evil2.txt").exists());
        assertEquals("ok", read("x.txt"));
    }

    @Test
    public void emptyRootOnlyZipGivesEmptyProject() throws Exception {
        ProjectArchive.Stats st = ProjectArchive.importZipFlat(ws, zip(
                "owner-repo-xyz/", null),
                "Leer");
        assertEquals(0, st.files);
        assertTrue(ws.listProjects().contains("Leer"));
    }

    @Test
    public void existingProjectRejected() throws Exception {
        ws.createProject("GibtsSchon");
        try (InputStream in = zip("root/a.txt", "x")) {
            ProjectArchive.importZipFlat(ws, in, "GibtsSchon");
            fail("IllegalStateException erwartet");
        } catch (IllegalStateException expected) { }
    }

    @Test
    public void invalidNameRejected() throws Exception {
        try (InputStream in = zip("root/a.txt", "x")) {
            ProjectArchive.importZipFlat(ws, in, "../böse");
            fail("IllegalArgumentException erwartet");
        } catch (IllegalArgumentException expected) { }
    }

    @Test
    public void mixedRootsFallbackNoStrip() throws Exception {
        // ohne Root-VERZEICHNIS-Eintrag (Endslash) wird NICHT gestrippt – Sicherheits-Fallback
        ProjectArchive.Stats st = ProjectArchive.importZipFlat(ws, zip(
                "root/a.txt", "1",
                "other/b.txt", "2"),
                "Mixed");
        assertEquals(2, st.files);
        assertEquals("1", read("root/a.txt"));
        assertEquals("2", read("other/b.txt"));
    }

    // =====================================================================================
    // updateZipFlat (GitHub-Pull): Repo-Stand in BESTEHENDES Projekt ziehen
    // =====================================================================================

    @Test
    public void updateOverwritesAndAddsKeepsLocalExtras() throws Exception {
        ws.createProject("Vorhanden");
        ws.setActiveProject("Vorhanden");
        File proj = new File(new File(ws.getWorkspaceRoot(), Workspace.PROJECTS_DIR), "Vorhanden");
        write(proj, "alt.txt", "alter Inhalt");
        write(proj, "extra.txt", "lokale Extra-Datei");

        ProjectArchive.Stats st = ProjectArchive.updateZipFlat(ws, zip(
                "owner-repo-abc/", null,
                "owner-repo-abc/alt.txt", "neuer Inhalt",
                "owner-repo-abc/frisch.txt", "vom Repo"),
                "Vorhanden");

        assertEquals(2, st.files);
        assertEquals("neuer Inhalt", read("alt.txt"));        // überschrieben
        assertEquals("vom Repo", read("frisch.txt"));          // neu angelegt
        assertEquals("lokale Extra-Datei", read("extra.txt")); // lokale Extras bleiben
        assertEquals("Vorhanden", ws.getActiveProject());      // Projekt bleibt aktiv
    }

    @Test
    public void updateRejectsMissingProject() throws Exception {
        try (InputStream in = zip("root/a.txt", "x")) {
            ProjectArchive.updateZipFlat(ws, in, "GibtsNicht");
            fail("IllegalStateException erwartet");
        } catch (IllegalStateException expected) { }
    }

    @Test
    public void updateZipSlipStillBlocked() throws Exception {
        ws.createProject("Sicher2");
        ws.setActiveProject("Sicher2");
        ProjectArchive.Stats st = ProjectArchive.updateZipFlat(ws, zip(
                "root/", null,
                "root/ok.txt", "ok",
                "root/../../boese.txt", "böse"),
                "Sicher2");
        assertEquals(1, st.files);
        assertEquals(1, st.skipped);
        assertFalse(new File(tmp, "boese.txt").exists());
    }

    private static void write(File proj, String rel, String content) throws Exception {
        File f = new File(proj, rel);
        f.getParentFile().mkdirs();
        try (java.io.OutputStream out = new java.io.FileOutputStream(f)) {
            out.write(content.getBytes(StandardCharsets.UTF_8));
        }
    }
}
