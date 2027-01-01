package com.fullaicontr;

import android.content.Context;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.List;

/**
 * Workspace-Verwaltung (DESIGN.md §1): alle Agent-Datei-Operationen laufen unter einem
 * Arbeits-Root. Das ist das aktive Projekt (root/projects/<name>) oder – wenn kein Projekt
 * gewählt ist – der Workspace-Root selbst. Pfad-Traversal (".." oder absolute Pfade außerhalb
 * des Arbeits-Roots) wird mit IllegalArgumentException blockiert; außerhalb des ausgewählten
 * Projekts darf nicht gearbeitet werden. Reine java.io-Logik – JVM-testbar.
 */
public class Workspace {

    private final File root;
    /** Kanonischer Root (Symlinks aufgelöst), gecacht für den Containment-Check in resolve(). */
    private final File rootCanonical;
    /** Alle Projekte liegen als Unterordner dieses Ordners direkt im Workspace-Root. */
    public static final String PROJECTS_DIR = "projects";

    /** Aktives Projekt (null = kein Projekt -> root selbst ist der Arbeits-Root). */
    private String activeProject;
    /** Effektiver Arbeits-Root: root selbst, oder root/projects/<name> wenn ein Projekt aktiv ist. */
    private volatile File projectRoot;
    private volatile File projectRootCanonical;

    /** App-weite Singleton-Instanz (FileExplorerActivity + AgentLoop nutzen denselben Root), thread-safe. */
    private static volatile Workspace shared;

    /** Liefert die gemeinsame Workspace-Instanz der App (cached, thread-safe, Application-Context). */
    public static Workspace forContext(Context ctx) {
        Workspace s = shared;
        if (s == null) {
            synchronized (Workspace.class) {
                if (shared == null) {
                    shared = new Workspace(ctx.getApplicationContext());
                    // Einmalig nach App-Start/Prozess-Kill: Atomic-Write-Temp-Reste aufräumen
                    // (Exceptions werden in cleanupTempFiles geschluckt – startet nie in den Fehler).
                    shared.cleanupTempFiles();
                    s = shared;
                }
            }
        }
        return s;
    }

    /** Legt den Workspace ueber ein direktes Root-Verzeichnis (wird angelegt, falls fehlend). */
    public Workspace(File root) {
        this.root = root;
        if (!root.exists()) root.mkdirs();
        File c;
        try { c = root.getCanonicalFile(); } catch (IOException e) { c = root.getAbsoluteFile(); }
        this.rootCanonical = c;
        this.projectRoot = root;
        this.projectRootCanonical = rootCanonical;
    }

    /** App-Workspace: getExternalFilesDir(null)/workspace, Fallback getFilesDir(). */
    public Workspace(Context ctx) {
        this(rootFrom(ctx));
    }

    private static File rootFrom(Context ctx) {
        File base = ctx.getExternalFilesDir(null);
        if (base == null) base = ctx.getFilesDir();
        return new File(base, "workspace");
    }

    // ===================== Projekte (ausgewählter Arbeits-Ordner) =====================

    /** Gültiger Projekt-Name: Buchstaben/Ziffern/_/-/./()/Leerzeichen, kein "..", nicht leer, max 64. */
    public static boolean isValidProjectName(String name) {
        if (name == null) return false;
        String n = name.trim();
        if (n.isEmpty() || n.length() > 64) return false;
        if (n.contains("/") || n.contains("\\") || n.contains("..")) return false;
        if (".".equals(n)) return false;
        return n.matches("[A-Za-z0-9 _.,()äöüÄÖÜß+-]+");
    }

    /** Namen normalisieren (trim). */
    public static String normalizeProjectName(String name) { return name == null ? "" : name.trim(); }

    private File projectsDir() {
        File d = new File(root, PROJECTS_DIR);
        if (!d.exists()) d.mkdirs();
        return d;
    }

    /** Legt ein Projekt an (Ordner root/projects/<name>); IllegalArgumentException bei ungültigem Namen,
     *  IllegalStateException wenn es schon existiert. Gibt den Projekt-Ordner zurück. */
    public File createProject(String name) {
        String n = normalizeProjectName(name);
        if (!isValidProjectName(n))
            throw new IllegalArgumentException("Ungültiger Projektname: \"" + name + "\" (erlaubt: Buchstaben, Ziffern, Leerzeichen, _ - . ())");
        File dir = new File(projectsDir(), n);
        if (dir.exists()) throw new IllegalStateException("Projekt existiert bereits: " + n);
        if (!dir.mkdirs()) throw new IllegalStateException("Konnte Projekt-Ordner nicht anlegen: " + n);
        return dir;
    }

    /** Alle Projekt-Namen (Unterordner von root/projects), alphabetisch. */
    public List<String> listProjects() {
        List<String> out = new ArrayList<>();
        File[] children = projectsDir().listFiles();
        if (children != null) {
            for (File f : children) if (f.isDirectory()) out.add(f.getName());
            Collections.sort(out, String.CASE_INSENSITIVE_ORDER);
        }
        return out;
    }

    public boolean projectExists(String name) {
        try {
            String normalized = normalizeProjectName(name);
            if (!isValidProjectName(normalized)) return false;
            return new File(projectsDir(), normalized).isDirectory();
        } catch (Exception e) {
            return false;
        }
    }

    /** Aktiviert ein Projekt als ARBEITS-ORDNER (alle Tools arbeiten danach nur noch darin).
     *  IllegalArgumentException bei ungültigem Namen, IllegalStateException wenn nicht vorhanden. */
    public void setActiveProject(String name) {
        if (name == null || normalizeProjectName(name).isEmpty()) { clearActiveProject(); return; }
        String n = normalizeProjectName(name);
        if (!isValidProjectName(n)) throw new IllegalArgumentException("Ungültiger Projektname: " + n);
        File dir = new File(projectsDir(), n);
        if (!dir.isDirectory()) throw new IllegalStateException("Projekt nicht gefunden: " + n);
        this.activeProject = n;
        this.projectRoot = dir;
        try { this.projectRootCanonical = dir.getCanonicalFile(); }
        catch (IOException e) { this.projectRootCanonical = dir.getAbsoluteFile(); }
    }

    /** Projekt abwählen (Arbeits-Root = Workspace-Root). */
    public void clearActiveProject() {
        this.activeProject = null;
        this.projectRoot = root;
        this.projectRootCanonical = rootCanonical;
    }

    /** Aktives Projekt (null = keins). */
    public String getActiveProject() { return activeProject; }

    /** Löscht ein Projekt rekursiv; wenn es aktiv ist, wird es abgewählt. */
    public void deleteProject(String name) throws IOException {
        String n = normalizeProjectName(name);
        if (!isValidProjectName(n)) throw new IllegalArgumentException("Ungültiger Projektname: " + n);
        File dir = new File(projectsDir(), n);
        if (!dir.isDirectory()) throw new IOException("Projekt nicht gefunden: " + n);
        deleteFile(dir);
        if (n.equals(activeProject)) clearActiveProject();
    }

    // ===================== Basis-Operationen (immer im Arbeits-Root) =====================

    /** Physischer Workspace-Ordner (enthält ggf. "projects/"). */
    public File getWorkspaceRoot() { return root; }

    /** Effektiver Arbeits-Root: das aktive Projekt, sonst der Workspace-Root. Root-Lösch-Schutz (FileTools) gilt dafür. */
    public File getRoot() { return projectRoot; }

    /**
     * Loest einen (moeglichst relativen) Pfad gegen den Arbeits-Root auf (aktives Projekt oder
     * Workspace-Root). ".", ".." und doppelte Slashes werden aufgeloest. Liegt das Ergebnis
     * außerhalb des Arbeits-Roots (oder der Pfad verlaesst ihn via ".."), gibt es eine
     * IllegalArgumentException mit klarem Text. Leer / "/" / "." = Arbeits-Root selbst.
     */
    public File resolve(String relPath) {
        File base = projectRoot;
        String p = relPath == null ? "" : relPath.trim();
        if (p.isEmpty() || "/".equals(p) || ".".equals(p) || "./".equals(p)) return base;
        boolean absolute = p.startsWith("/") || p.startsWith("\\");
        Deque<String> stack = new ArrayDeque<>();
        if (!absolute) for (String seg : base.getAbsolutePath().split("[/\\\\]+")) if (!seg.isEmpty()) stack.addLast(seg);
        for (String seg : p.split("[/\\\\]+")) {
            if (seg.isEmpty() || ".".equals(seg)) continue;
            if ("..".equals(seg)) {
                if (stack.isEmpty()) throw new IllegalArgumentException(
                        "Pfad verlässt den Arbeits-Ordner: \"" + relPath + "\" – nur Pfade innerhalb des ausgewählten Ordners sind erlaubt.");
                stack.removeLast();
            } else {
                stack.addLast(seg);
            }
        }
        StringBuilder sb = new StringBuilder();
        if (absolute || base.getAbsolutePath().startsWith(File.separator)) sb.append(File.separatorChar);
        for (String seg : stack) {
            if (sb.length() > 0 && sb.charAt(sb.length() - 1) != File.separatorChar) sb.append(File.separatorChar);
            sb.append(seg);
        }
        File result = new File(sb.toString());
        // Containment nochmals hart pruefen (AbsolutePath-Vergleich)
        String rp = result.getAbsolutePath();
        String rr = base.getAbsolutePath();
        if (!rp.equals(rr) && !rp.startsWith(rr + File.separator)) throw new IllegalArgumentException(
                "Pfad verlässt den Arbeits-Ordner: \"" + relPath + "\" – nur Pfade innerhalb des ausgewählten Ordners sind erlaubt.");
        // FIX: Containment zusätzlich über CanonicalFile – erkannt damit auch Symlink-Escapes
        try {
            File cr = result.getCanonicalFile();
            File bc = projectRootCanonical;
            if (!cr.equals(bc) && !cr.getPath().startsWith(bc.getPath() + File.separator))
                throw new IllegalArgumentException(
                        "Pfad verlässt den Arbeits-Ordner: \"" + relPath + "\" – nur Pfade innerhalb des ausgewählten Ordners sind erlaubt.");
        } catch (IOException notResolvable) {
            // Canonical nicht auflösbar -> der AbsolutePath-Vergleich oben genügt
        }
        return result;
    }

    /** Pfad relativ zum Arbeits-Root, immer mit '/'-Trennern ("." wenn f == Arbeits-Root). */
    public String relPath(File f) {
        String rp = f.getAbsolutePath();
        String rr = projectRoot.getAbsolutePath();
        if (rp.equals(rr)) return ".";
        if (rp.startsWith(rr + File.separator)) return rp.substring(rr.length() + 1).replace(File.separatorChar, '/');
        return rp.replace(File.separatorChar, '/');
    }

    /**
     * Listet den Inhalt von dir: Verzeichnisse zuerst, dann Dateien, jeweils alphabetisch.
     * Bei recursive werden Unterverzeichnisse direkt hinter dem Dir-Eintrag durchlaufen.
     * maxEntries cappt die Ergebnisliste.
     */
    public List<File> listFiles(File dir, boolean recursive, int maxEntries) {
        List<File> out = new ArrayList<>();
        if (dir == null || maxEntries <= 0) return out;
        File[] children = dir.listFiles();
        if (children == null) return out;
        List<File> dirs = new ArrayList<>(), files = new ArrayList<>();
        for (File c : children) (c.isDirectory() ? dirs : files).add(c);
        Comparator<File> byName = (x, y) -> x.getName().compareToIgnoreCase(y.getName());
        Collections.sort(dirs, byName);
        Collections.sort(files, byName);
        for (File d : dirs) {
            if (out.size() >= maxEntries) return out;
            out.add(d);
            if (recursive) {
                for (File sub : listFiles(d, true, maxEntries - out.size())) {
                    out.add(sub);
                    if (out.size() >= maxEntries) return out;
                }
            }
        }
        for (File f : files) {
            if (out.size() >= maxEntries) return out;
            out.add(f);
        }
        return out;
    }

    /** Kompakter ASCII-Baum des Arbeits-Roots (max. 200 Zeilen). */
    public String tree() { return tree(200); }

    /** ASCII-Baum mit "├──/└──"-Einrückung; Verzeichnisse mit "/", Cap maxLines -> "… (gekürzt)". */
    public String tree(int maxLines) {
        if (maxLines <= 0) return "";
        File base = projectRoot;
        String name = base.getName() == null || base.getName().isEmpty() ? "workspace" : base.getName();
        StringBuilder sb = new StringBuilder();
        sb.append(name).append("/\n");
        int[] count = {1};
        boolean[] truncated = {false};
        walk(base, "", sb, count, maxLines, truncated);
        return sb.toString();
    }

    private void walk(File dir, String prefix, StringBuilder sb, int[] count, int maxLines, boolean[] truncated) {
        if (truncated[0]) return;
        List<File> children = listFiles(dir, false, Integer.MAX_VALUE);
        for (int i = 0; i < children.size(); i++) {
            if (count[0] >= maxLines) {
                truncated[0] = true;
                sb.append("… (gekürzt)\n");
                return;
            }
            File f = children.get(i);
            boolean last = i == children.size() - 1;
            sb.append(prefix).append(last ? "└── " : "├── ").append(f.getName()).append(f.isDirectory() ? "/" : "").append('\n');
            count[0]++;
            if (f.isDirectory()) {
                walk(f, prefix + (last ? "    " : "│   "), sb, count, maxLines, truncated);
                if (truncated[0]) return;
            }
        }
    }

    /** Liest eine Datei komplett als UTF-8. */
    public String readFile(File f) throws IOException {
        try (FileInputStream in = new FileInputStream(f)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    /**
     * Schreibt eine Datei als UTF-8, fehlende Eltern-Verzeichnisse werden angelegt.
     * ATOMAR: Es wird zuerst in eine Temp-Datei im selben Verzeichnis geschrieben
     * (Name: <datei>.tmp<nanoTime>), die dann per Files.move mit ATOMIC_MOVE ueber die
     * Zieldatei bewegt wird (Fallback ohne ATOMIC_MOVE, wenn das Dateisystem es nicht
     * unterstuetzt). Bei Abbruch/Crash bleibt also keine halbe Datei zurueck; die
     * Temp-Datei wird im finally-Fall geloescht, falls sie noch existiert.
     */
    public void writeFile(File f, String content) throws IOException {
        writeFile(f, (content == null ? "" : content).getBytes(StandardCharsets.UTF_8));
    }

    /** Atomically writes already-encoded file bytes inside the workspace. */
    public void writeFile(File f, byte[] content) throws IOException {
        File parent = f.getParentFile();
        if (parent != null && !parent.exists()) parent.mkdirs();
        File temp = new File(parent, f.getName() + ".tmp" + System.nanoTime());
        try {
            try (FileOutputStream out = new FileOutputStream(temp)) {
                out.write(content == null ? new byte[0] : content);
            }
            try {
                Files.move(temp.toPath(), f.toPath(),
                        StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                // Dateisystem unterstuetzt kein ATOMIC_MOVE -> normaler Move reicht auch
                Files.move(temp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            if (temp.exists() && !temp.delete()) temp.deleteOnExit();
        }
    }

    /** Loescht eine Datei; bei Verzeichnissen rekursiv. Wirft IOException, wenn der Pfad fehlt oder nicht loeschbar ist.
     *  Symlinks auf Verzeichnisse werden NICHT rekursiv abgestiegen – nur das Link-Objekt selbst wird geloescht
     *  (Schutz vor StackOverflow durch Symlink-Zyklen); die Rekursionstiefe ist auf {@link #MAX_DEPTH} begrenzt. */
    public void deleteFile(File f) throws IOException {
        deleteFile(f, 0);
    }

    private void deleteFile(File f, int depth) throws IOException {
        if (!f.exists()) throw new IOException("Nicht gefunden: " + f.getAbsolutePath());
        if (depth > MAX_DEPTH) throw new IOException("Struktur zu tief (> " + MAX_DEPTH + "): " + f.getAbsolutePath());
        if (f.isDirectory()) {
            // Symlink auf Ordner: nicht absteigen (Zyklus-/Escape-Schutz), nur das Link-Objekt loeschen
            if (Files.isSymbolicLink(f.toPath())) {
                if (!f.delete()) throw new IOException("Konnte nicht löschen: " + f.getAbsolutePath());
                return;
            }
            File[] children = f.listFiles();
            if (children != null) for (File c : children) deleteFile(c, depth + 1);
        }
        if (!f.delete()) throw new IOException("Konnte nicht löschen: " + f.getAbsolutePath());
    }

    // ===================== Temp-Reste aufräumen =====================

    /** Max. Rekursionstiefe für rekursive Operationen (Schutz vor Symlink-Zyklen/zu tiefen Strukturen). */
    private static final int MAX_DEPTH = 200;
    /** Name-Muster der Atomic-Write-Temp-Reste aus {@link #writeFile}: {@code <datei>.tmp<nanoTime>}. */
    private static final String TMP_REST_PATTERN = ".*\\.tmp\\d{9,}";

    /**
     * Loescht Temp-Reste von abgebrochenen Atomic-Writes ({@code <datei>.tmp<nanoTime>},
     * z.B. nach Prozess-Kill) rekursiv ueber den gesamten Workspace-Root. Symlinks werden
     * nicht gefolgt; Fehler werden geschluckt – das Aufraeumen darf den App-Start nie stoeren.
     */
    public void cleanupTempFiles() {
        try {
            cleanupTempFiles(root, 0);
        } catch (Throwable ignored) {
            // Aufräumen ist best-effort
        }
    }

    private void cleanupTempFiles(File dir, int depth) {
        if (dir == null || depth > MAX_DEPTH) return;
        File[] children = dir.listFiles();
        if (children == null) return;
        for (File c : children) {
            if (c.isDirectory()) {
                if (!Files.isSymbolicLink(c.toPath())) cleanupTempFiles(c, depth + 1);   // Symlinks nicht folgen
            } else if (c.isFile() && c.getName().matches(TMP_REST_PATTERN)) {
                try { c.delete(); } catch (Throwable ignored) { }
            }
        }
    }
}
