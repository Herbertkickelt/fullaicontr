package com.fullaicontr;

import android.content.Context;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.List;

/**
 * Workspace-Verwaltung (DESIGN.md §1): alle Agent-Datei-Operationen laufen unter einem
 * Root-Verzeichnis. Pfad-Traversal (".." oder absolute Pfade außerhalb des Roots) wird
 * mit IllegalArgumentException blockiert. Reine java.io-Logik – JVM-testbar.
 */
public class Workspace {

    private final File root;
    /** Kanonischer Root (Symlinks aufgelöst), gecacht für den Containment-Check in resolve(). */
    private final File rootCanonical;

    /** App-weite Singleton-Instanz (FileExplorerActivity + AgentLoop nutzen denselben Root), thread-safe. */
    private static volatile Workspace shared;

    /** Liefert die gemeinsame Workspace-Instanz der App (cached, thread-safe, Application-Context). */
    public static Workspace forContext(Context ctx) {
        Workspace s = shared;
        if (s == null) {
            synchronized (Workspace.class) {
                if (shared == null) shared = new Workspace(ctx.getApplicationContext());
                s = shared;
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

    public File getRoot() { return root; }

    /**
     * Loest einen (moeglichst relativen) Pfad gegen den Workspace-Root auf. ".", ".." und
     * doppelte Slashes werden aufgeloest. Liegt das Ergebnis au�erhalb des Roots (oder der
     * Pfad verlaesst ihn via ".."), gibt es eine IllegalArgumentException mit klarem Text.
     * Leer / "/" / "." = Root selbst.
     */
    public File resolve(String relPath) {
        String p = relPath == null ? "" : relPath.trim();
        if (p.isEmpty() || "/".equals(p) || ".".equals(p) || "./".equals(p)) return root;
        boolean absolute = p.startsWith("/") || p.startsWith("\\");
        Deque<String> stack = new ArrayDeque<>();
        if (!absolute) for (String seg : root.getAbsolutePath().split("[/\\\\]+")) if (!seg.isEmpty()) stack.addLast(seg);
        for (String seg : p.split("[/\\\\]+")) {
            if (seg.isEmpty() || ".".equals(seg)) continue;
            if ("..".equals(seg)) {
                if (stack.isEmpty()) throw new IllegalArgumentException(
                        "Pfad verlässt den Workspace-Root: \"" + relPath + "\" – nur Pfade innerhalb des Workspace sind erlaubt.");
                stack.removeLast();
            } else {
                stack.addLast(seg);
            }
        }
        StringBuilder sb = new StringBuilder();
        if (absolute || root.getAbsolutePath().startsWith(File.separator)) sb.append(File.separatorChar);
        for (String seg : stack) {
            if (sb.length() > 0 && sb.charAt(sb.length() - 1) != File.separatorChar) sb.append(File.separatorChar);
            sb.append(seg);
        }
        File result = new File(sb.toString());
        // Containment nochmals hart pruefen (AbsolutePath-Vergleich)
        String rp = result.getAbsolutePath();
        String rr = root.getAbsolutePath();
        if (!rp.equals(rr) && !rp.startsWith(rr + File.separator)) throw new IllegalArgumentException(
                "Pfad verlässt den Workspace-Root: \"" + relPath + "\" – nur Pfade innerhalb des Workspace sind erlaubt.");
        // FIX: Containment zusätzlich über CanonicalFile – erkannt damit auch Symlink-Escapes
        try {
            File cr = result.getCanonicalFile();
            if (!cr.equals(rootCanonical) && !cr.getPath().startsWith(rootCanonical.getPath() + File.separator))
                throw new IllegalArgumentException(
                        "Pfad verlässt den Workspace-Root: \"" + relPath + "\" – nur Pfade innerhalb des Workspace sind erlaubt.");
        } catch (IOException notResolvable) {
            // Canonical nicht auflösbar -> der AbsolutePath-Vergleich oben genügt
        }
        return result;
    }

    /** Pfad relativ zum Root, immer mit '/'-Trennern ("." wenn f == root). */
    public String relPath(File f) {
        String rp = f.getAbsolutePath();
        String rr = root.getAbsolutePath();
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

    /** Kompakter ASCII-Baum des Workspace (max. 200 Zeilen). */
    public String tree() { return tree(200); }

    /** ASCII-Baum mit "├──/└──"-Einrueckung; Verzeichnisse mit "/", Cap maxLines -> "… (gekürzt)". */
    public String tree(int maxLines) {
        if (maxLines <= 0) return "";
        String name = root.getName() == null || root.getName().isEmpty() ? "workspace" : root.getName();
        StringBuilder sb = new StringBuilder();
        sb.append(name).append("/\n");
        int[] count = {1};
        boolean[] truncated = {false};
        walk(root, "", sb, count, maxLines, truncated);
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

    /** Schreibt eine Datei als UTF-8, fehlende Eltern-Verzeichnisse werden angelegt. */
    public void writeFile(File f, String content) throws IOException {
        File parent = f.getParentFile();
        if (parent != null && !parent.exists()) parent.mkdirs();
        try (FileOutputStream out = new FileOutputStream(f)) {
            out.write((content == null ? "" : content).getBytes(StandardCharsets.UTF_8));
        }
    }

    /** Loescht eine Datei; bei Verzeichnissen rekursiv. Wirft IOException, wenn der Pfad fehlt oder nicht loeschbar ist. */
    public void deleteFile(File f) throws IOException {
        if (!f.exists()) throw new IOException("Nicht gefunden: " + f.getAbsolutePath());
        if (f.isDirectory()) {
            File[] children = f.listFiles();
            if (children != null) for (File c : children) deleteFile(c);
        }
        if (!f.delete()) throw new IOException("Konnte nicht löschen: " + f.getAbsolutePath());
    }
}
