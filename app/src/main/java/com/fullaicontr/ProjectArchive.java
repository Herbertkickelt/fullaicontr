package com.fullaicontr;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * Projekt-Export/Import als ZIP (reine java.util.zip/java.io-Logik, JVM-testbar):
 * <ul>
 *   <li><b>Export</b>: zippt ALLES im Arbeits-Root ({@link Workspace#getRoot()}, also das
 *       aktive Projekt bzw. den Workspace-Root) rekursiv; Eintraege mit relativen
 *       Pfaden ({@code ws.relPath()}, '/'-Trenner). Ohne aktives Projekt wird der Export
 *       abgelehnt (IllegalStateException – sonst würde der ganze Workspace gezippt).
 *       Atomic-Write-Temp-Reste mit Name {@code <datei>.tmp<nanoTime>} (RegExp
 *       {@code .*\.tmp\d{9,}}) werden uebersprungen; Verzeichnis-Eintraege mit
 *       Endslash bleiben erhalten (auch leere Ordner). Cap {@value #MAX_FILES} Dateien.</li>
 *   <li><b>Import</b> legt IMMER ein NEUES Projekt an (Name wird normalisiert+validiert,
 *       existiert es schon -> IllegalStateException), aktiviert es und entpackt die ZIP
 *       1:1 hinein. Zip-Slip-Schutz: absolute Pfade und ".."-Segmente werden uebersprungen,
 *       ws.resolve()-Containment wird pro Eintrag geprueft.</li>
 * </ul>
 */
public final class ProjectArchive {

    /** Max. Anzahl Dateien pro Export/Import (danach Abbruch mit Statistik-Hinweis). */
    public static final int MAX_FILES = 5000;

    private ProjectArchive() {}

    /** Statistik eines Export-/Import-Laufs. */
    public static class Stats {
        /** Anzahl exportierter/importierter Dateien. */
        public int files;
        /** Summe der gelesenen/geschriebenen Datei-Bytes (ohne ZIP-Overhead). */
        public long bytes;
        /** Uebersprungene Eintraege (Zip-Slip, ".tmp"-Reste). */
        public int skipped;
        /** Nicht- fataler Fehler pro Eintrag (Import/Export lief weiter). */
        public final List<String> errors = new ArrayList<>();
        /** true, wenn wegen {@link #MAX_FILES}-Cap vorzeitig abgebrochen wurde. */
        public boolean truncated;

        /** "N Dateien, X KB" (+ optionale Hinweise). */
        public String summary() {
            long kb = (bytes + 1023) / 1024;
            StringBuilder sb = new StringBuilder();
            sb.append(files).append(" Dateien, ").append(kb).append(" KB");
            if (skipped > 0) sb.append(", ").append(skipped).append(" übersprungen");
            if (truncated) sb.append(" (unvollständig, Cap ").append(MAX_FILES).append(")");
            return sb.toString();
        }
    }

    // =====================================================================================
    // Export: Arbeits-Root -> ZIP
    // =====================================================================================

    /** Zippt den Arbeits-Root von ws in die Datei outZip (überschreibt sie). */
    public static Stats exportZip(Workspace ws, File outZip) throws IOException {
        File parent = outZip.getParentFile();
        if (parent != null && !parent.exists()) parent.mkdirs();
        try (OutputStream out = new FileOutputStream(outZip)) {
            return exportZip(ws, out);
        }
    }

    /**
     * Zippt den Arbeits-Root von ws in den gegebenen OutputStream (SAF-tauglich, z.B.
     * {@code contentResolver.openOutputStream(uri)}). Der Stream bleibt Eigentum des
     * Aufrufers: Diese Methode schreibt nur den Zip-Inhalt (inkl. zentralem Index via
     * {@code finish()}) und schliesst den Stream NICHT selbst.
     */
    public static Stats exportZip(Workspace ws, OutputStream out) throws IOException {
        // Root-Guard: ohne aktives Projekt wäre der Arbeits-Root der ganze Workspace
        // (inkl. projects/ aller anderen Projekte + .checkpoints/) – nichts davon zippen.
        if (ws.getActiveProject() == null)
            throw new IllegalStateException("Kein Projekt aktiv – Export würde den ganzen Workspace (inkl. projects/ + .checkpoints/) zippen.");
        Stats stats = new Stats();
        ZipOutputStream zip = new ZipOutputStream(out);
        walkExport(ws, ws.getRoot(), zip, stats);
        zip.finish();   // zentraler Zip-Index; close() überlässt der Aufruf-Seite
        return stats;
    }

    /** Rekursive Export-Walk; Rückgabe false = Cap erreicht, Abbruch. */
    private static boolean walkExport(Workspace ws, File dir, ZipOutputStream zip, Stats stats) throws IOException {
        File[] children = dir.listFiles();
        if (children == null) return true;
        // Sortiert (Dirs zuerst) fuer reproduzierbare Zip-Reihenfolge
        List<File> dirs = new ArrayList<>(), files = new ArrayList<>();
        for (File c : children) (c.isDirectory() ? dirs : files).add(c);
        dirs.sort((a, b) -> a.getName().compareToIgnoreCase(b.getName()));
        files.sort((a, b) -> a.getName().compareToIgnoreCase(b.getName()));

        for (File d : dirs) {
            // Defense-in-Depth: .checkpoints/ und projects/ gehören NICHT ins aktive Projekt –
            // direkt unter dem Arbeits-Root werden sie sicherheitshalber nie mitgezippt.
            if (dir.getAbsolutePath().equals(ws.getRoot().getAbsolutePath())
                    && (Workspace.PROJECTS_DIR.equals(d.getName()) || CheckpointManager.CHECKPOINTS_DIR.equals(d.getName()))) {
                stats.skipped++;
                continue;
            }
            if (stats.files >= MAX_FILES) { markTruncated(stats); return false; }
            zipEntrySafe(ws, d, true, null, zip, stats);
            if (!walkExport(ws, d, zip, stats)) return false;
        }
        for (File f : files) {
            if (stats.files >= MAX_FILES) { markTruncated(stats); return false; }
            String name = f.getName();
            if (name.matches(".*\\.tmp\\d{9,}")) { stats.skipped++; continue; }  // Atomic-Temp-Reste (.tmp<nanoTime>)
            try (InputStream in = new FileInputStream(f)) {
                zipEntrySafe(ws, f, false, in, zip, stats);
                stats.bytes += f.length();
            } catch (IOException e) {
                stats.errors.add(ws.relPath(f) + ": " + e.getMessage());
            }
        }
        return true;
    }

    /** Schreibt einen Zip-Eintrag (Datei mit Inhalt-Stream oder Verzeichnis mit Endslash). */
    private static void zipEntrySafe(Workspace ws, File f, boolean isDir, InputStream content,
                                     ZipOutputStream zip, Stats stats) throws IOException {
        String rel = ws.relPath(f);
        if (".".equals(rel)) return;    // Root selbst bekommt keinen Eintrag
        ZipEntry entry = new ZipEntry(isDir ? rel + "/" : rel);
        entry.setTime(f.lastModified());
        zip.putNextEntry(entry);
        if (!isDir && content != null) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = content.read(buf)) > 0) zip.write(buf, 0, n);
        }
        zip.closeEntry();
        if (!isDir) stats.files++;
    }

    private static void markTruncated(Stats stats) {
        if (!stats.truncated) {
            stats.truncated = true;
            stats.errors.add("Cap von " + MAX_FILES + " Dateien erreicht – Export/Import unvollständig.");
        }
    }

    // =====================================================================================
    // Import: ZIP -> NEUES Projekt (immer neu angelegt, wird aktiv)
    // =====================================================================================

    /**
     * Entpackt die ZIP aus {@code in} als NEUES Projekt {@code projectName} in den Workspace
     * und aktiviert es. Wirft IllegalArgumentException bei ungueltigem Namen und
     * IllegalStateException("Projekt existiert bereits: …"), wenn es schon existiert.
     * Einzelne Eintrag-Fehler (IO) werden in {@link Stats#errors} gesammelt, der Import
     * laeuft weiter. Der InputStream wird vom Aufrufer geschlossen.
     */
    public static Stats importZip(Workspace ws, InputStream in, String projectName) throws IOException {
        String name = Workspace.normalizeProjectName(projectName);
        if (!Workspace.isValidProjectName(name))
            throw new IllegalArgumentException("Ungültiger Projektname: \"" + projectName + "\"");
        if (ws.listProjects().contains(name))
            throw new IllegalStateException("Projekt existiert bereits: " + name);
        ws.createProject(name);
        ws.setActiveProject(name);

        Stats stats = new Stats();
        byte[] buf = new byte[8192];
        try (ZipInputStream zip = new ZipInputStream(in)) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (stats.files >= MAX_FILES) { markTruncated(stats); break; }
                importEntry(ws, entry, zip, stats, buf);
                zip.closeEntry();
            }
        }
        return stats;
    }

    /**
     * GitHub-Import (zipball): wie {@link #importZip}, aber der Root-Ordner des Archivs
     * (GitHub-zipball heißt er "owner-repo-sha/") wird ERKANNT und GESTRIPPET, damit die
     * Dateien direkt im Projekt-Root landen. Erkennung: der ERSTE Eintrag ist ein Verzeichnis
     * mit Endslash (GitHub schickt ihn immer zuerst). ZIPs ohne solchen Root-Verzeichnis-
     * Eintrag werden unverändert (wie importZip) importiert. Zip-Slip-Schutz identisch.
     */
    public static Stats importZipFlat(Workspace ws, InputStream in, String projectName) throws IOException {
        String name = Workspace.normalizeProjectName(projectName);
        if (!Workspace.isValidProjectName(name))
            throw new IllegalArgumentException("Ungültiger Projektname: \"" + projectName + "\"");
        if (ws.listProjects().contains(name))
            throw new IllegalStateException("Projekt existiert bereits: " + name);
        ws.createProject(name);
        ws.setActiveProject(name);

        Stats stats = new Stats();
        byte[] buf = new byte[8192];
        try (ZipInputStream zip = new ZipInputStream(in)) {
            ZipEntry entry;
            String rootPrefix = null;   // "owner-repo-sha/" – wird vom ersten Verzeichnis-Eintrag gesetzt
            while ((entry = zip.getNextEntry()) != null) {
                if (stats.files >= MAX_FILES) { markTruncated(stats); break; }
                String raw = entry.getName().replace('\\', '/');
                if (rootPrefix == null && raw.endsWith("/") && raw.length() > 1) {
                    rootPrefix = raw;   // erster Eintrag ist der Root-Ordner -> strippen
                }
                String rel = raw;
                if (rootPrefix != null && raw.startsWith(rootPrefix)) {
                    rel = raw.substring(rootPrefix.length());
                }
                if (!rel.isEmpty()) {
                    importEntry(ws, new ZipEntry(rel), zip, stats, buf);
                }
                zip.closeEntry();
            }
        }
        return stats;
    }

    /**
     * GitHub-Pull (Repo-Stand in BESTEHENDES Projekt): wie importZipFlat (Root-Ordner wird
     * gestrippt), aber das Projekt muss bereits existieren und bleibt unverändert aktiv –
     * Dateien werden ÜBERSCHRIEBEN/ergänzt; lokale Dateien, die im Repo fehlen, bleiben
     * erhalten (kein Löschen – "Pull = übernehmen, Extras behalten"). Zip-Slip-Schutz aktiv.
     */
    public static Stats updateZipFlat(Workspace ws, InputStream in, String projectName) throws IOException {
        String name = Workspace.normalizeProjectName(projectName);
        if (!Workspace.isValidProjectName(name))
            throw new IllegalArgumentException("Ungültiger Projektname: \"" + projectName + "\"");
        if (!ws.listProjects().contains(name))
            throw new IllegalStateException("Projekt existiert nicht: " + name);
        ws.setActiveProject(name);   // resolve() landet im Projekt-Root

        Stats stats = new Stats();
        byte[] buf = new byte[8192];
        try (ZipInputStream zip = new ZipInputStream(in)) {
            ZipEntry entry;
            String rootPrefix = null;
            while ((entry = zip.getNextEntry()) != null) {
                if (stats.files >= MAX_FILES) { markTruncated(stats); break; }
                String raw = entry.getName().replace('\\', '/');
                if (rootPrefix == null && raw.endsWith("/") && raw.length() > 1) {
                    rootPrefix = raw;
                }
                String rel = raw;
                if (rootPrefix != null && raw.startsWith(rootPrefix)) {
                    rel = raw.substring(rootPrefix.length());
                }
                if (!rel.isEmpty()) {
                    importEntry(ws, new ZipEntry(rel), zip, stats, buf);
                }
                zip.closeEntry();
            }
        }
        return stats;
    }

    /** Verarbeitet einen Zip-Eintrag: Verzeichnis -> mkdirs, Datei -> containment-geprueft schreiben. */
    private static void importEntry(Workspace ws, ZipEntry entry, ZipInputStream zip,
                                    Stats stats, byte[] buf) throws IOException {
        // Zip-Slip-Normalisierung: Backslash -> Slash, "."-Segmente raus
        String raw = entry.getName().replace('\\', '/');
        String[] rawSegs = raw.split("/");
        List<String> segs = new ArrayList<>();
        boolean malicious = raw.startsWith("/");
        for (String seg : rawSegs) {
            if (seg.isEmpty() || ".".equals(seg)) continue;
            if ("..".equals(seg)) malicious = true;
            else segs.add(seg);
        }
        if (malicious) { stats.skipped++; return; }          // absolut oder ".." -> skip
        if (segs.isEmpty()) return;                          // leerer/"."-Eintrag: nichts zu tun
        String rel = String.join("/", segs);

        File target;
        try {
            target = ws.resolve(rel);                        // harte Containment-Prüfung (inkl. Canonical)
        } catch (IllegalArgumentException escape) {
            stats.skipped++;                                 // verlaesst den Projekt-Root
            return;
        }

        try {
            if (entry.isDirectory()) {
                if (!target.exists() && !target.mkdirs())
                    throw new IOException("Konnte Verzeichnis nicht anlegen: " + rel);
                return;
            }
            File parent = target.getParentFile();
            if (parent != null && !parent.exists() && !parent.mkdirs())
                throw new IOException("Konnte Eltern-Verzeichnis nicht anlegen: " + rel);
            // Binaersicher via Stream-Kopie (Dateien koennen gross sein), atomar vorausgesetzt:
            // Files.copy ersetzt die Zieldatei komplett (REPLACE_EXISTING).
            long copied = Files.copy(zip, target.toPath(), StandardCopyOption.REPLACE_EXISTING);
            stats.files++;
            stats.bytes += copied > 0 ? copied : 0;
        } catch (IOException e) {
            stats.errors.add(rel + ": " + e.getMessage());   // Eintrag-Fehler, Import laeuft weiter
        }
    }
}
