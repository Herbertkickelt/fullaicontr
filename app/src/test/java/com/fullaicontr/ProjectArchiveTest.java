package com.fullaicontr;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import static org.junit.Assert.*;

/** ProjectArchive: ZIP-Export/Import-Roundtrip, Zip-Slip-Schutz, Projekt-Kollision,
 *  atomarers Schreiben (Workspace.writeFile) und ".tmp"-Skip beim Export. */
public class ProjectArchiveTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private Workspace ws;

    @Before
    public void setUp() throws Exception {
        // Workspace in eigenem Unterordner, damit exportierte ZIPs (im tmp-Root) nicht
        // versehentlich mitgezippt werden, wenn kein Projekt aktiv ist
        ws = new Workspace(tmp.newFolder("ws"));
    }

    // ---------- Export -> Import Roundtrip ----------

    @Test
    public void exportImportRoundTrip() throws Exception {
        // Workspace A mit aktivem Projekt "Alpha": 3 Dateien, verschachtelt
        ws.createProject("Alpha");
        ws.setActiveProject("Alpha");
        ws.writeFile(ws.resolve("src/Main.java"), "class Main {}\n");
        ws.writeFile(ws.resolve("src/util/Helper.java"), "class Helper {}\n");
        ws.writeFile(ws.resolve("README.md"), "# Alpha\n");

        File zip = tmp.newFile("alpha.zip");
        ProjectArchive.Stats es = ProjectArchive.exportZip(ws, zip);
        assertEquals(3, es.files);
        assertTrue(es.bytes > 0);
        assertTrue("keine Export-Fehler, aber: " + es.errors, es.errors.isEmpty());
        assertTrue("Summary muss Dateien nennen: " + es.summary(), es.summary().contains("3 Dateien"));

        // NEUE Workspace B (anderes tmp-Dir) -> importZip als Projekt "Beta"
        Workspace b = new Workspace(tmp.newFolder("wsB"));
        ProjectArchive.Stats is;
        try (InputStream in = new FileInputStream(zip)) {
            is = ProjectArchive.importZip(b, in, "Beta");
        }
        assertEquals(3, is.files);
        assertTrue(is.errors.isEmpty());
        assertEquals("Import aktiviert das neue Projekt", "Beta", b.getActiveProject());
        assertEquals("class Main {}\n", b.readFile(b.resolve("src/Main.java")));
        assertEquals("class Helper {}\n", b.readFile(b.resolve("src/util/Helper.java")));
        assertEquals("# Alpha\n", b.readFile(b.resolve("README.md")));
    }

    // ---------- Zip-Slip-Schutz ----------

    /** Handgebaute ZIP mit "../evil.txt" und "/abs.txt" – beides darf nichts schreiben. */
    @Test
    public void zipSlipBlocked() throws Exception {
        File rootDir = tmp.newFolder("slipRoot");
        Workspace slipWs = new Workspace(rootDir);

        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        ZipOutputStream zos = new ZipOutputStream(bos);
        zos.putNextEntry(new ZipEntry("../evil.txt"));
        zos.write("evil".getBytes(StandardCharsets.UTF_8));
        zos.closeEntry();
        zos.putNextEntry(new ZipEntry("/abs.txt"));
        zos.write("abs".getBytes(StandardCharsets.UTF_8));
        zos.closeEntry();
        zos.finish();
        zos.close();

        ProjectArchive.Stats stats;
        try (InputStream in = new ByteArrayInputStream(bos.toByteArray())) {
            stats = ProjectArchive.importZip(slipWs, in, "Slip");
        }
        assertTrue("skipped >= 2, war " + stats.skipped, stats.skipped >= 2);
        assertEquals(0, stats.files);

        // Nichts ausserhalb des Workspace-Roots geschrieben (tmp-Root-Parent prüfen)
        File parent = rootDir.getParentFile();
        assertFalse(new File(parent, "evil.txt").exists());
        assertFalse(new File(parent, "abs.txt").exists());
        assertFalse(new File(rootDir, "evil.txt").exists());
        assertFalse(new File(rootDir, "abs.txt").exists());
    }

    // ---------- Import als NEUES Projekt ----------

    @Test
    public void importRejectsExistingProject() throws Exception {
        ws.createProject("x");
        // leere ZIP (der Fehler muss VOR dem Lesen/Der Projekt-Anlage kommen)
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        ZipOutputStream zos = new ZipOutputStream(bos);
        zos.finish();
        zos.close();

        try (InputStream in = new ByteArrayInputStream(bos.toByteArray())) {
            IllegalStateException e = assertThrows(IllegalStateException.class,
                    () -> ProjectArchive.importZip(ws, in, " x "));
            assertTrue(e.getMessage(), e.getMessage().contains("existiert bereits"));
        }
        assertNull("Fehlerfall darf das aktive Projekt nicht ändern", ws.getActiveProject());
        // ungültiger Name -> IllegalArgumentException
        try (InputStream in = new ByteArrayInputStream(bos.toByteArray())) {
            assertThrows(IllegalArgumentException.class,
                    () -> ProjectArchive.importZip(ws, in, "../hacker"));
        }
    }

    // ---------- Atomic-Write (Workspace.writeFile) ----------

    @Test
    public void atomicWriteKeepsContent() throws Exception {
        File f = ws.resolve("deep/dir/a.txt");
        ws.writeFile(f, "erste Version");
        assertEquals("erste Version", ws.readFile(f));

        // Überschreiben (2x) muss korrekt bleiben
        ws.writeFile(f, "zweite Version mit deutlich mehr Inhalt");
        assertEquals("zweite Version mit deutlich mehr Inhalt", ws.readFile(f));
        ws.writeFile(f, "");
        assertEquals("", ws.readFile(f));

        // Keine .tmp-Reste im Verzeichnis nach writeFile
        File[] rest = f.getParentFile().listFiles();
        assertNotNull(rest);
        List<String> tmpReste = new ArrayList<>();
        for (File r : rest) if (r.getName().contains(".tmp")) tmpReste.add(r.getName());
        assertTrue("Temp-Reste: " + tmpReste, tmpReste.isEmpty());
    }

    // ---------- Export ohne aktives Projekt wird abgelehnt ----------

    /** MAJOR-Fix: ohne aktives Projekt wäre getRoot() der ganze Workspace (inkl. projects/ + .checkpoints/). */
    @Test
    public void exportZipWithoutActiveProjectThrows() throws Exception {
        // Kein Projekt aktiv: datei.txt läge direkt im Workspace-Root
        ws.writeFile(new File(ws.getWorkspaceRoot(), "datei.txt"), "geheim");
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> ProjectArchive.exportZip(ws, tmp.newFile("nope.zip")));
        assertTrue(e.getMessage(), e.getMessage().contains("Kein Projekt aktiv"));

        // Auch die Stream-Variante lehnt ab (gleicher Code-Pfad)
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        assertThrows(IllegalStateException.class, () -> ProjectArchive.exportZip(ws, bos));
        assertEquals("Im Fehlerfall darf keine ZIP geschrieben werden", 0, bos.size());
    }

    // ---------- Export überspringt .tmp-Dateien ----------

    @Test
    public void exportSkipsTmpFiles() throws Exception {
        ws.createProject("Alpha");
        ws.setActiveProject("Alpha");
        ws.writeFile(ws.resolve("ok.txt"), "hallo");
        // Atomic-Temp-Rest wie writeFile ihn hinterlassen würde: <name>.tmp<nanoTime>
        File tmpRest = new File(ws.getRoot(), "foo.tmp123456789012");
        assertTrue(tmpRest.createNewFile());
        // Zu kurzer Suffix ist KEIN NanoTime-Rest -> wird als normale Datei exportiert
        File shortTmp = new File(ws.getRoot(), "foo.tmp123");
        assertTrue(shortTmp.createNewFile());

        File zip = tmp.newFile("out.zip");
        ProjectArchive.Stats s = ProjectArchive.exportZip(ws, zip);
        assertEquals("nur ok.txt + kurz-Suffix zählen als Dateien", 2, s.files);
        assertTrue("NanoTime-Temp-Reste werden als übersprungen gezählt", s.skipped >= 1);

        // Und die ZIP enthält den NanoTime-Rest wirklich nicht
        List<String> names = new ArrayList<>();
        try (InputStream in = new FileInputStream(zip); ZipInputStream zis = new ZipInputStream(in)) {
            ZipEntry e;
            while ((e = zis.getNextEntry()) != null) names.add(e.getName());
        }
        for (String n : names)
            assertFalse("NanoTime-Temp-Eintrag in ZIP: " + n, n.matches(".*\\.tmp\\d{9,}"));
        assertTrue(names.contains("ok.txt"));
        assertTrue("zu kurzer Suffix bleibt normale Datei", names.contains("foo.tmp123"));
    }

    // ---------- Defense-in-Depth: projects/ + .checkpoints/ im Arbeits-Root werden nie gezippt ----------

    @Test
    public void exportSkipsCheckpointsAndProjectsDirsInRoot() throws Exception {
        ws.createProject("Alpha");
        ws.setActiveProject("Alpha");
        ws.writeFile(ws.resolve("ok.txt"), "ok");
        // Unexpected (Defensive): diese Ordner dürfen NIE direkt unter dem Arbeits-Root liegen
        assertTrue(new File(ws.getRoot(), Workspace.PROJECTS_DIR).mkdirs());
        assertTrue(new File(ws.getRoot(), Workspace.PROJECTS_DIR + "/leak.txt").createNewFile());
        assertTrue(new File(ws.getRoot(), CheckpointManager.CHECKPOINTS_DIR).mkdirs());
        assertTrue(new File(ws.getRoot(), CheckpointManager.CHECKPOINTS_DIR + "/leak.txt").createNewFile());

        File zip = tmp.newFile("out.zip");
        ProjectArchive.Stats s = ProjectArchive.exportZip(ws, zip);

        List<String> names = new ArrayList<>();
        try (InputStream in = new FileInputStream(zip); ZipInputStream zis = new ZipInputStream(in)) {
            ZipEntry e;
            while ((e = zis.getNextEntry()) != null) names.add(e.getName());
        }
        for (String n : names) {
            assertFalse("projects/-Eintrag in ZIP: " + n, n.startsWith(Workspace.PROJECTS_DIR + "/"));
            assertFalse(".checkpoints/-Eintrag in ZIP: " + n, n.startsWith(CheckpointManager.CHECKPOINTS_DIR + "/"));
        }
        assertTrue(names.contains("ok.txt"));
        assertTrue("beide Ordner müssen als übersprungen zählen, war " + s.skipped, s.skipped >= 2);
    }
}
