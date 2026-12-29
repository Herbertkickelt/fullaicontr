package com.fullaicontr;

import java.io.File;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Checkpoint-Manager: binärsichere Snapshots eines Projekt-Ordners. Checkpoints liegen
 * bewusst OUTSIDE des Arbeits-Roots – unter {@code <workspaceRoot>/.checkpoints/<projectName>/<checkpointId>/…} –
 * damit der Agent sie nicht via list_files sieht und restore() sie nicht versehentlich mitlöscht.
 * Reine java.io/nio-Logik – JVM-testbar (kein Android-Import).
 */
public class CheckpointManager {

    /** Checkpoints liegen direkt unter dem Workspace-Root (aber außerhalb von projects/<name>). */
    public static final String CHECKPOINTS_DIR = ".checkpoints";
    /** Max. Anzahl Dateien pro Snapshot; danach Abbruch mit truncated-Markierung. */
    public static final int MAX_FILES = 3000;
    /** Max. Rekursionstiefe – Schutz vor Symlink-Zyklen und zu tiefen Strukturen. */
    public static final int MAX_DEPTH = 200;
    /** Suffix des temporären Staging-Ordners, den restore() für COPY-FIRST nutzt. */
    public static final String RESTORE_TMP_SUFFIX = ".restore-tmp";

    private final File workspaceRoot;
    private final File checkpointsRoot;

    /** Checkpoint-Lager: {@code .checkpoints} liegt direkt unter workspaceRoot. */
    public CheckpointManager(File workspaceRoot) {
        this.workspaceRoot = workspaceRoot;
        this.checkpointsRoot = new File(workspaceRoot, CHECKPOINTS_DIR);
    }

    /** Gültige Checkpoint-ID: [A-Za-z0-9_-]{1,64}, nicht "." / ".." (enthält damit kein '/'). */
    public static boolean isValidId(String id) {
        if (id == null) return false;
        if (".".equals(id) || "..".equals(id)) return false;
        return id.matches("[A-Za-z0-9_-]{1,64}");
    }

    // ===================== Snapshot / Restore =====================

    /**
     * Kopiert ALLE Dateien von projectRoot rekursiv nach {@code .checkpoints/<project>/<id>}.
     * Ein bestehender Checkpoint gleicher ID wird zuerst komplett gelöscht (komplett ersetzt).
     * Fehler pro Datei werden in {@link Stats#errors} gesammelt, der Lauf läuft weiter.
     * Bei Überschreiten von {@link #MAX_FILES} wird abgebrochen und {@link Stats#truncated} gesetzt.
     */
    public Stats snapshot(String projectName, String checkpointId, File projectRoot) throws IOException {
        String proj = validProject(projectName);
        String id = validId(checkpointId);
        if (projectRoot == null || !projectRoot.isDirectory())
            throw new IllegalArgumentException("Projekt-Ordner nicht gefunden: " + projectRoot);

        File target = checkpointDir(proj, id);
        Stats stats = new Stats();
        if (target.exists()) deleteRecursively(target, stats.errors);
        if (!target.isDirectory() && !target.mkdirs())
            throw new IOException("Konnte Checkpoint-Ordner nicht anlegen: " + target.getAbsolutePath());

        copyTree(projectRoot, target, "", 0, stats);
        return stats;
    }

    /**
     * Stellt die Inhalte des Checkpoints in projectRoot wieder her (COPY-FIRST, transaktionssicher):
     * <ol>
     *   <li>Checkpoint in den Temp-Ordner {@code <checkpointsRoot>/<project>/<id>.restore-tmp} kopieren
     *       (vorher löschen, falls von einem abgebrochenen Lauf vorhanden);</li>
     *   <li>erst DANACH die Kinder von projectRoot löschen (.checkpoints-Root bleibt geschützt);</li>
     *   <li>Temp-Inhalt per Files.move in projectRoot einsetzen (ATOMIC_MOVE mit Fallback wie
     *       {@link Workspace#writeFile});</li>
     *   <li>{@code finally}: Temp-Ordner löschen.</li>
     * </ol>
     * Fehler beim Kopieren (Schritt 1) brechen ab, BEVOR projectRoot angetastet wird – der alte
     * Zustand bleibt komplett erhalten. Fehler beim Löschen/Einsetzen (Schritt 2/3) werden in
     * {@link Stats#errors} gesammelt, der alte Zustand bleibt soweit möglich bestehen.
     * Fehlender Checkpoint → {@link IllegalStateException}.
     */
    public Stats restore(String projectName, String checkpointId, File projectRoot) throws IOException {
        String proj = validProject(projectName);
        String id = validId(checkpointId);
        File src = checkpointDir(proj, id);
        if (!src.isDirectory())
            throw new IllegalStateException("Checkpoint nicht gefunden: " + proj + "/" + id);
        if (projectRoot == null)
            throw new IllegalArgumentException("Projekt-Ordner ist null");
        if (!projectRoot.isDirectory() && !projectRoot.mkdirs())
            throw new IOException("Konnte Projekt-Ordner nicht anlegen: " + projectRoot.getAbsolutePath());

        Stats stats = new Stats();
        // Schritt 1: COPY-FIRST – Checkpoint in Staging-Ordner neben dem Checkpoint kopieren
        File staging = new File(new File(checkpointsRoot, proj), id + RESTORE_TMP_SUFFIX);
        if (staging.exists()) deleteRecursively(staging, stats.errors);
        if (!staging.isDirectory() && !staging.mkdirs())
            throw new IOException("Konnte Restore-Staging-Ordner nicht anlegen: " + staging.getAbsolutePath());
        try {
            copyTree(src, staging, "", 0, stats);
            if (!stats.errors.isEmpty())
                throw new IOException("Checkpoint nicht vollständig kopierbar – Projekt-Ordner wurde nicht verändert: "
                        + stats.errors.get(0));

            // Schritt 2: erst JETZT den Arbeits-Ordner leeren. Schutz: liegt .checkpoints
            // (unexpected) IM projectRoot, wird es nicht mitgelöscht (normal ist es außerhalb).
            File[] children = projectRoot.listFiles();
            if (children != null) {
                for (File c : children) {
                    if (isCheckpointsRoot(c)) continue;
                    deleteRecursively(c, stats.errors);
                }
            }

            // Schritt 3: Staging-Inhalt atomar (wenn möglich) in projectRoot einsetzen
            File[] staged = staging.listFiles();
            if (staged != null) {
                for (File s : staged) {
                    File target = new File(projectRoot, s.getName());
                    try {
                        try {
                            Files.move(s.toPath(), target.toPath(),
                                    StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                        } catch (AtomicMoveNotSupportedException e) {
                            // Dateisystem unterstützt kein ATOMIC_MOVE -> normaler Move reicht auch
                            Files.move(s.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
                        }
                    } catch (IOException e) {
                        stats.errors.add(s.getName() + ": Konnte nicht eingesetzt werden: " + e.getMessage());
                    }
                }
            }
            return stats;
        } finally {
            // Schritt 4: Staging aufräumen (auch im Fehlerfall)
            try {
                if (staging.exists()) deleteRecursively(staging, stats.errors);
            } catch (IOException cleanupFailed) {
                stats.errors.add(staging.getName() + ": Temp-Ordner konnte nicht gelöscht werden: "
                        + cleanupFailed.getMessage());
            }
        }
    }

    /**
     * Stellt NUR DIESE EINE Datei ({@code relPath}) aus dem Checkpoint wieder her – für den
     * Diff-Review-Drawer ("einzelne Datei wiederherstellen"). Binärsicher via
     * {@code Files.copy(REPLACE_EXISTING)} (Überschreiben erlaubt), Ziel-Parent-Ordner werden
     * angelegt. relPath wird normalisiert und gegen Path-Traversal geschützt (kein "..", kein
     * absoluter Pfad, Canonical-Path muss in projectRoot bleiben).
     * Fehlender Checkpoint oder fehlende Datei im Checkpoint → {@link IllegalStateException}.
     * Liefert {@link Stats} mit {@code files=1}.
     */
    public Stats restoreFile(String projectName, String checkpointId, String relPath, File projectRoot) throws IOException {
        String proj = validProject(projectName);
        String id = validId(checkpointId);
        File cpDir = checkpointDir(proj, id);
        if (!cpDir.isDirectory())
            throw new IllegalStateException("Checkpoint nicht gefunden: " + proj + "/" + id);

        String normalized = normalizeRelPath(relPath);
        File srcFile = new File(cpDir, normalized.replace('/', File.separatorChar));
        if (!srcFile.isFile())
            throw new IllegalStateException("Datei nicht im Checkpoint gefunden: " + proj + "/" + id + "/" + normalized);

        if (projectRoot == null)
            throw new IllegalArgumentException("Projekt-Ordner ist null");
        if (!projectRoot.isDirectory() && !projectRoot.mkdirs())
            throw new IOException("Konnte Projekt-Ordner nicht anlegen: " + projectRoot.getAbsolutePath());

        File target = containedTarget(projectRoot, normalized);
        File parent = target.getParentFile();
        if (!parent.isDirectory() && !parent.mkdirs())
            throw new IOException("Konnte Ziel-Ordner nicht anlegen: " + parent.getAbsolutePath());
        Files.copy(srcFile.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);

        Stats stats = new Stats();
        stats.files = 1;
        stats.bytes = target.length();
        return stats;
    }

    /** Alle Checkpoint-IDs dieses Projekts, alphabetisch sortiert. */
    public List<String> listCheckpoints(String projectName) {
        String proj = validProject(projectName);
        List<String> out = new ArrayList<>();
        File[] children = new File(checkpointsRoot, proj).listFiles();
        if (children != null) {
            for (File c : children)
                // Staging-Reste eines abgebrochenen Restore sind keine Checkpoints
                if (c.isDirectory() && !c.getName().endsWith(RESTORE_TMP_SUFFIX)) out.add(c.getName());
            Collections.sort(out);
        }
        return out;
    }

    /** Löscht einen Checkpoint; true wenn er existierte und entfernt wurde. */
    public boolean deleteCheckpoint(String projectName, String checkpointId) throws IOException {
        String proj = validProject(projectName);
        String id = validId(checkpointId);
        File dir = checkpointDir(proj, id);
        if (!dir.exists()) return false;
        deleteRecursively(dir, null);
        return true;
    }

    /** Summe aller Datei-Bytes aller Checkpoints dieses Projekts. */
    public long usedBytes(String projectName) {
        String proj = validProject(projectName);
        return dirSize(new File(checkpointsRoot, proj), 0);
    }

    // ===================== Stats (ProjectArchive-Stil) =====================

    public static class Stats {
        /** Anzahl kopierter Dateien. */
        public int files;
        /** Summe der kopierten Datei-Bytes. */
        public long bytes;
        /** Nicht-fatale Fehler pro Eintrag (Snapshot/Restore lief weiter). */
        public final List<String> errors = new ArrayList<>();
        /** true, wenn wegen {@link #MAX_FILES}-Cap vorzeitig abgebrochen wurde. */
        public boolean truncated;

        /** "N Dateien, X KB" (+ optionale Hinweise). */
        public String summary() {
            long kb = (bytes + 1023) / 1024;
            StringBuilder sb = new StringBuilder();
            sb.append(files).append(" Dateien, ").append(kb).append(" KB");
            if (!errors.isEmpty()) sb.append(", ").append(errors.size()).append(" Fehler");
            if (truncated) sb.append(" (unvollständig, Cap ").append(MAX_FILES).append(")");
            return sb.toString();
        }
    }

    // ===================== intern =====================

    /** Projektname validieren (Traversal-Schutz) – nutzt Workspace-Regeln (gleiches Package). */
    private static String validProject(String projectName) {
        String n = Workspace.normalizeProjectName(projectName);
        if (!Workspace.isValidProjectName(n))
            throw new IllegalArgumentException("Ungültiger Projektname: \"" + projectName + "\"");
        return n;
    }

    /** Checkpoint-ID validieren (Traversal-Schutz: kein '/', kein '..'). */
    private static String validId(String checkpointId) {
        if (!isValidId(checkpointId))
            throw new IllegalArgumentException("Ungültige Checkpoint-ID: \"" + checkpointId + "\" (erlaubt: A-Z a-z 0-9 _ - , max. 64 Zeichen)");
        return checkpointId;
    }

    private File checkpointDir(String proj, String id) {
        return new File(new File(checkpointsRoot, proj), id);
    }

    /**
     * relPath normalisieren (Traversal-Schutz für {@link #restoreFile}): Segmente werden per
     * '/' getrennt, "." und Leer-Segmente fallen weg, ".." und absolute Pfade werden
     * abgelehnt. Ergebnis ist ein sauberer relativer Pfad ohne "..".
     */
    private static String normalizeRelPath(String relPath) {
        if (relPath == null || relPath.trim().isEmpty())
            throw new IllegalArgumentException("relPath ist leer");
        String p = relPath.trim().replace('\\', '/');
        if (p.startsWith("/"))
            throw new IllegalArgumentException("Absoluter Pfad nicht erlaubt: \"" + relPath + "\"");
        StringBuilder sb = new StringBuilder();
        for (String seg : p.split("/")) {
            if (seg.isEmpty() || ".".equals(seg)) continue;
            if ("..".equals(seg))
                throw new IllegalArgumentException("Pfad verlässt den Projekt-Ordner (\"..\"): \"" + relPath + "\"");
            if (sb.length() > 0) sb.append('/');
            sb.append(seg);
        }
        if (sb.length() == 0)
            throw new IllegalArgumentException("relPath ist leer: \"" + relPath + "\"");
        return sb.toString();
    }

    /**
     * Ziel-File unter projectRoot für einen normalisierten relPath bauen – mit Canonical-Path-
     * Gegenprobe (auch bestehende Symlinks im Ziel-Ordner dürfen nicht aus projectRoot führen).
     */
    private static File containedTarget(File projectRoot, String normalized) throws IOException {
        File target = new File(projectRoot, normalized.replace('/', File.separatorChar));
        String canonRoot = projectRoot.getCanonicalFile().getPath();
        String canonTarget = target.getCanonicalFile().getPath();
        if (!canonTarget.equals(canonRoot) && !canonTarget.startsWith(canonRoot + File.separator))
            throw new IllegalArgumentException("Pfad verlässt den Projekt-Ordner: \"" + normalized + "\"");
        return target;
    }

    /**
     * Kopiert src-Rekursiv nach dst. Dateien binärsicher via Files.copy(REPLACE_EXISTING),
     * Ordner via mkdirs. Fehler pro Eintrag sammeln und weiterlaufen; Cap MAX_FILES
     * (Dateien UND Ordner zählen) und Tiefe {@link #MAX_DEPTH} beachten. Symlinks werden
     * übersprungen (Zyklus-/Escape-Schutz), gemeldet in {@code stats.errors}.
     */
    private void copyTree(File src, File dst, String relPrefix, int depth, Stats stats) {
        if (depth > MAX_DEPTH) {
            stats.errors.add((relPrefix.isEmpty() ? src.getName() : relPrefix)
                    + "/: Struktur zu tief (Max. " + MAX_DEPTH + " Ebenen) – übersprungen");
            return;
        }
        File[] children = src.listFiles();
        if (children == null) return;
        for (File c : children) {
            if (stats.truncated) return;
            String rel = relPrefix.isEmpty() ? c.getName() : relPrefix + "/" + c.getName();
            if (Files.isSymbolicLink(c.toPath())) {
                stats.errors.add(rel + ": Symlink übersprungen");
                continue;
            }
            if (c.isDirectory()) {
                if (stats.files >= MAX_FILES) {
                    stats.truncated = true;
                    stats.errors.add("Cap " + MAX_FILES + " erreicht – ab " + rel + " wurden weitere Einträge übersprungen");
                    return;
                }
                File nd = new File(dst, c.getName());
                if (!nd.isDirectory() && !nd.mkdirs()) {
                    stats.errors.add(rel + "/: Konnte Ordner nicht anlegen");
                    continue;
                }
                stats.files++;   // Ordner zählen gegen MAX_FILES
                copyTree(c, nd, rel, depth + 1, stats);
            } else if (c.isFile()) {
                if (stats.files >= MAX_FILES) {
                    stats.truncated = true;
                    stats.errors.add("Cap " + MAX_FILES + " erreicht – ab " + rel + " wurden weitere Einträge übersprungen");
                    return;
                }
                try {
                    Files.copy(c.toPath(), new File(dst, c.getName()).toPath(), StandardCopyOption.REPLACE_EXISTING);
                    stats.files++;
                    stats.bytes += c.length();
                } catch (IOException e) {
                    stats.errors.add(rel + ": " + e.getMessage());
                }
            }
        }
    }

    /**
     * Rekursive Löschung (Existenz optional). Symlinks werden NICHT abgestiegen:
     * nur das Link-Objekt selbst wird gelöscht (Schutz vor Zyklen und Löschungen
     * außerhalb des Ziel-Ordners). Fehler pro Eintrag optional in {@code errors}
     * sammeln (null = still).
     */
    private static void deleteRecursively(File f, List<String> errors) throws IOException {
        if (!f.exists()) return;
        if (Files.isSymbolicLink(f.toPath())) {
            if (errors != null) errors.add(f.getName() + ": Symlink übersprungen (nur Link gelöscht)");
            if (!f.delete() && f.exists())
                throw new IOException("Konnte nicht löschen: " + f.getAbsolutePath());
            return;
        }
        if (f.isDirectory()) {
            File[] children = f.listFiles();
            if (children != null) for (File c : children) deleteRecursively(c, errors);
        }
        if (!f.delete() && f.exists())
            throw new IOException("Konnte nicht löschen: " + f.getAbsolutePath());
    }

    /** true, wenn c der .checkpoints-Root selbst ist (Lösch-Schutz bei projectRoot == workspaceRoot). */
    private boolean isCheckpointsRoot(File c) {
        try {
            return c.getCanonicalFile().equals(checkpointsRoot.getCanonicalFile());
        } catch (IOException e) {
            return c.getAbsolutePath().equals(checkpointsRoot.getAbsolutePath());
        }
    }

    /** Summiert Datei-Bytes; Symlinks werden übersprungen, Tiefe gegen {@link #MAX_DEPTH} begrenzt. */
    private static long dirSize(File d, int depth) {
        if (depth > MAX_DEPTH) return 0;
        File[] children = d.listFiles();
        if (children == null) return 0;
        long sum = 0;
        for (File c : children) {
            if (Files.isSymbolicLink(c.toPath())) continue;   // Symlinks nicht folgen
            sum += c.isDirectory() ? dirSize(c, depth + 1) : c.length();
        }
        return sum;
    }
}
