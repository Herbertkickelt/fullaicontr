package com.fullaicontr;

import org.json.JSONObject;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Push-Snapshot: sha256-Hashes aller Projektdateien (relative Pfade, '/'-Trenner) als
 * "Stand des letzten Pushs". Der Push-Diff (lokal vs. Snapshot) entscheidet, welche
 * Dateien via Contents-API angelegt/geändert/gelöscht werden.
 *
 * Speicherort: {@code <workspace>/.ghpush/<projekt>.json} – außerhalb des Projekt-Ordners,
 * wird also weder exportiert/gezippt noch vom Agent gesehen (symmetrisch zu .checkpoints).
 * Reine java.io-Logik – JVM-testbar (PushSnapshotTest).
 */
public final class PushSnapshot {

    /** Meta-Verzeichnis im Workspace-Root (neben .checkpoints). */
    public static final String GHPUSH_DIR = ".ghpush";

    /** Cap: mehr Dateien im Snapshot = Scan bricht ab (Schutz vor Riesen-Scans). */
    public static final int MAX_FILES = 2000;

    /** Atomic-Write-Reste (gleiche RegExp wie ProjectArchive). */
    static final String TMP_RE = ".*\\.tmp\\d{9,}";

    private PushSnapshot() {}

    // =====================================================================================
    // Scan: Projektdateien hashen
    // =====================================================================================

    /**
     * Alle Dateien des Projekts als Map relPath → sha256-Hex. Übersprungen: .checkpoints
     * (interne Metadaten) und Atomic-Write-Reste (Datei.tmp123456789). Punkt-Dateien wie
     * .gitignore werden GEPUSHT. Fehlender Projekt-Ordner → leere Map. Bei nicht lesbarer
     * Datei steht der Hash auf "ERR" (zählt dann als geändert → Push-Versuch mit Klartext-Fehler).
     */
    public static Map<String, String> scan(Workspace ws, String project) {
        return scanWith(ws, project, PushSnapshot::sha256Hex);
    }

    /**
     * Wie {@link #scan}, aber mit git-blob-SHAs (SHA-1, "blob <len>\0<content>") statt
     * sha256 – direkt mit dem Remote-Tree vergleichbar (Git-Data-API-Push).
     */
    public static Map<String, String> scanGit(Workspace ws, String project) {
        return scanWith(ws, project, f -> {
            try (java.io.InputStream in = new java.io.FileInputStream(f)) {
                java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-1");
                md.update(("blob " + f.length() + "\0").getBytes(java.nio.charset.StandardCharsets.UTF_8));
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
                StringBuilder sb = new StringBuilder();
                for (byte b : md.digest()) sb.append(String.format("%02x", b));
                return sb.toString();
            } catch (Exception e) {
                return "ERR";
            }
        });
    }

    private interface FileHasher { String hash(File f); }

    private static Map<String, String> scanWith(Workspace ws, String project, FileHasher hasher) {
        Map<String, String> out = new TreeMap<>();
        if (ws == null || project == null || project.trim().isEmpty()) return out;
        File projDir = new File(new File(ws.getWorkspaceRoot(), Workspace.PROJECTS_DIR), project.trim());
        if (!projDir.isDirectory()) return out;
        scanRec(projDir, "", out, hasher);
        return out;
    }

    private static void scanRec(File dir, String prefix, Map<String, String> out, FileHasher hasher) {
        File[] children = dir.listFiles();
        if (children == null || out.size() > MAX_FILES) return;
        for (File f : children) {
            String rel = prefix.isEmpty() ? f.getName() : prefix + "/" + f.getName();
            if (f.isDirectory()) {
                if (".checkpoints".equals(f.getName())) continue;   // interne Metadaten
                if (".ghpush".equals(f.getName())) continue;        // defensive (liegt außerhalb, aber sicher)
                scanRec(f, rel, out, hasher);
            } else {
                if (f.getName().matches(TMP_RE)) continue;
                out.put(rel, hasher.hash(f));
            }
        }
    }

    /** sha256 als Hex (klein); "ERR" wenn die Datei nicht lesbar ist. */
    static String sha256Hex(File f) {
        try (InputStream in = new FileInputStream(f)) {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
            StringBuilder sb = new StringBuilder();
            for (byte b : md.digest()) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            return "ERR";
        }
    }

    // =====================================================================================
    // Diff: letzter Push vs. jetzt
    // =====================================================================================

    /** Push-Diff: added/changed (lokal neu oder geändert) und deleted (nur im Snapshot). */
    public static class Diff {
        public final List<String> added = new ArrayList<>();
        public final List<String> changed = new ArrayList<>();
        public final List<String> deleted = new ArrayList<>();

        public boolean isEmpty() { return added.isEmpty() && changed.isEmpty() && deleted.isEmpty(); }

        /** Anzahl Dateien, die die Contents-API anfassen würde. */
        public int size() { return added.size() + changed.size() + deleted.size(); }

        /** "X neu, Y geändert, Z gelöscht" bzw. "nichts zu tun". */
        public String summary() {
            if (isEmpty()) return "nichts zu tun";
            return added.size() + " neu, " + changed.size() + " geändert, " + deleted.size() + " gelöscht";
        }
    }

    /**
     * Diff alt → neu. old == null zählt alles als neu (erster Push). Listen sind sortiert
     * (deterministische Push-Reihenfolge).
     */
    public static Diff diff(Map<String, String> oldSnap, Map<String, String> newSnap) {
        Diff d = new Diff();
        Map<String, String> old = oldSnap == null ? Collections.emptyMap() : oldSnap;
        Map<String, String> neu = newSnap == null ? Collections.emptyMap() : newSnap;
        for (Map.Entry<String, String> e : neu.entrySet()) {
            String prev = old.get(e.getKey());
            if (prev == null) d.added.add(e.getKey());
            else if (!prev.equals(e.getValue())) d.changed.add(e.getKey());
        }
        for (String k : old.keySet()) {
            if (!neu.containsKey(k)) d.deleted.add(k);
        }
        Collections.sort(d.added);
        Collections.sort(d.changed);
        Collections.sort(d.deleted);
        return d;
    }

    // =====================================================================================
    // Store: .ghpush/<projekt>.json
    // =====================================================================================

    /** Snapshot als JSON schreiben (atomic: Temp-Datei + rename wie Workspace.writeFile). */
    public static void store(Workspace ws, String project, Map<String, String> snap) throws IOException {
        File dir = new File(ws.getWorkspaceRoot(), GHPUSH_DIR);
        if (!dir.exists() && !dir.mkdirs())
            throw new IOException("Konnte " + GHPUSH_DIR + " nicht anlegen");
        JSONObject o = new JSONObject();
        try {
            for (Map.Entry<String, String> e : snap.entrySet()) o.put(e.getKey(), e.getValue());
        } catch (org.json.JSONException e) {
            throw new IOException("Snapshot-Serialisierung fehlgeschlagen: " + e.getMessage());
        }
        File target = new File(dir, project.trim() + ".json");
        File tmp = new File(dir, target.getName() + ".tmp" + System.nanoTime());
        try (OutputStream out = new FileOutputStream(tmp)) {
            out.write(o.toString().getBytes(StandardCharsets.UTF_8));
            out.flush();
        }
        if (!tmp.renameTo(target)) {
            tmp.delete();
            // Fallback: direkt schreiben (rename kann über Filesystem-Grenzen scheitern)
            try (OutputStream out = new FileOutputStream(target)) {
                out.write(o.toString().getBytes(StandardCharsets.UTF_8));
                out.flush();
            }
        }
    }

    /** Snapshot laden; null wenn nicht vorhanden oder kaputt (→ erster Push, alles neu). */
    public static Map<String, String> load(Workspace ws, String project) {
        try {
            File f = new File(new File(ws.getWorkspaceRoot(), GHPUSH_DIR), project.trim() + ".json");
            if (!f.isFile()) return null;
            byte[] buf = new byte[(int) Math.min(f.length(), 4_000_000)];
            try (InputStream in = new FileInputStream(f)) {
                int read = 0, n;
                while (read < buf.length && (n = in.read(buf, read, buf.length - read)) > 0) read += n;
                String json = new String(buf, 0, read, StandardCharsets.UTF_8);
                JSONObject o = new JSONObject(json);
                Map<String, String> out = new TreeMap<>();
                for (java.util.Iterator<String> it = o.keys(); it.hasNext(); ) {
                    String k = it.next();
                    out.put(k, o.optString(k, ""));
                }
                return out;
            }
        } catch (Exception e) {
            return null;
        }
    }
}
