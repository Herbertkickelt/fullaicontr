package com.fullaicontr;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Diff-Review-Bausteine für den Checkpoint-Vergleich (Phase A5): vergleicht einen
 * Checkpoint-Ordner mit dem aktuellen Projekt-Stand und bereitet das Ergebnis als Text für
 * den BottomSheet-Drawer auf. Reine JVM-Logik (kein Android-Import) – der eigentliche
 * BottomSheetDialog wird vom Aufrufer gebaut.
 *
 * Implementierungs-Notiz: FileExplorerActivity enthält eine ähnliche Logik
 * (buildCheckpointDiff), aber mit Workspace-Signatur. Diese Klasse ist eigenständig
 * implementiert (File-basiert, eigene Rekursion mit Symlink-/Tiefenschutz, Byte-Vergleich
 * nur unterhalb des Inline-Caps, sonst Größen-Vergleich).
 */
public class DiffDrawer {

    /** Art der Änderung einer Datei (Checkpoint ↔ aktueller Stand). */
    public static final String KIND_CHANGED = "CHANGED";
    /** Datei existiert im Checkpoint, aber nicht mehr im Projekt. */
    public static final String KIND_REMOVED = "REMOVED";
    /** Datei existiert im Projekt, aber nicht im Checkpoint. */
    public static final String KIND_ADDED = "ADDED";
    /** Datei ist identisch (nur für Aufrufer gedacht – von {@link #compareWithCheckpoint} nie geliefert). */
    public static final String KIND_SAME = "SAME";

    /** Größen-Cap für Byte-Vergleich: darunter echter Byte-Compare, darüber nur Existenz+Größe. */
    public static final long INLINE_BYTES = 512 * 1024;
    /** Max. Rekursionstiefe – Schutz vor Symlink-Zyklen und zu tiefen Strukturen. */
    public static final int MAX_DEPTH = 200;
    /** Max. Einträge pro Kategorie im {@link #render}-Output. */
    public static final int RENDER_CAP = 20;

    /** Eine Datei-Änderung: relativer Pfad ("/"-separiert) + Art ({@link #KIND_CHANGED} …). */
    public static class FileChange {
        public final String relPath;
        public final String kind;

        public FileChange(String relPath, String kind) {
            this.relPath = relPath;
            this.kind = kind;
        }

        @Override
        public String toString() {
            return kind + " " + relPath;
        }
    }

    /**
     * Vergleicht checkpointDir mit projectRoot: relPath-Sets beider Bäume (eigene Rekursion,
     * Symlinks übersprungen, Tiefe &gt; {@link #MAX_DEPTH} übersprungen) und Inhaltsvergleich
     * (Dateien &lt; {@link #INLINE_BYTES} per Byte-Vergleich, größere bei gleicher Größe als
     * gleich). Ergebnis alphabetisch sortiert, je Kategorie auf {@code maxPerKind} Einträge
     * begrenzt (Werte &lt;= 0 = unbegrenzt); identische Dateien ({@link #KIND_SAME}) werden
     * NICHT geliefert.
     */
    public static List<FileChange> compareWithCheckpoint(File checkpointDir, File projectRoot, int maxPerKind) {
        List<FileChange> out = new ArrayList<>();
        if (checkpointDir == null || projectRoot == null) return out;
        if (!checkpointDir.isDirectory() || !projectRoot.isDirectory()) return out;

        TreeMap<String, File> oldFiles = new TreeMap<>();
        collectFiles(checkpointDir, "", oldFiles, 0);
        TreeMap<String, File> newFiles = new TreeMap<>();
        collectFiles(projectRoot, "", newFiles, 0);

        int cap = maxPerKind <= 0 ? Integer.MAX_VALUE : maxPerKind;
        int changed = 0, removed = 0, added = 0;
        for (Map.Entry<String, File> e : oldFiles.entrySet()) {
            File now = newFiles.get(e.getKey());
            if (now == null) {
                if (removed++ < cap) out.add(new FileChange(e.getKey(), KIND_REMOVED));
            } else if (!filesContentEquals(e.getValue(), now)) {
                if (changed++ < cap) out.add(new FileChange(e.getKey(), KIND_CHANGED));
            }
        }
        for (String rel : newFiles.keySet())
            if (!oldFiles.containsKey(rel) && added++ < cap)
                out.add(new FileChange(rel, KIND_ADDED));
        return out;
    }

    /**
     * Kompakte Zusammenfassung: {@code "3 geändert · 1 entfernt · 2 neu"} – 0er-Kategorien
     * entfallen; keine Änderungen → {@code "keine Änderungen"}.
     */
    public static String summary(List<FileChange> changes) {
        int changed = 0, removed = 0, added = 0;
        if (changes != null)
            for (FileChange c : changes) {
                if (KIND_CHANGED.equals(c.kind)) changed++;
                else if (KIND_REMOVED.equals(c.kind)) removed++;
                else if (KIND_ADDED.equals(c.kind)) added++;
            }
        StringBuilder sb = new StringBuilder();
        if (changed > 0) sb.append(changed).append(" geändert");
        if (removed > 0) {
            if (sb.length() > 0) sb.append(" · ");
            sb.append(removed).append(" entfernt");
        }
        if (added > 0) {
            if (sb.length() > 0) sb.append(" · ");
            sb.append(added).append(" neu");
        }
        return sb.length() == 0 ? "keine Änderungen" : sb.toString();
    }

    /**
     * Gruppierte Textliste für den Drawer-TextView (monospace): je Kategorie eine Überschrift
     * (GEÄNDERT / ENTFERNT / NEU), darunter max. {@link #RENDER_CAP} Pfade eingerückt, Rest
     * als {@code "… und n weitere"}. Leere Liste → {@code "keine Änderungen"}.
     */
    public static String render(List<FileChange> changes) {
        StringBuilder sb = new StringBuilder();
        appendGroup(sb, changes, KIND_CHANGED, "GEÄNDERT");
        appendGroup(sb, changes, KIND_REMOVED, "ENTFERNT");
        appendGroup(sb, changes, KIND_ADDED, "NEU");
        return sb.length() == 0 ? "keine Änderungen" : sb.toString();
    }

    // ===================== intern =====================

    /** Eine Kategorie (Überschrift + max. RENDER_CAP Pfade) an die Render-Liste anhängen. */
    private static void appendGroup(StringBuilder sb, List<FileChange> changes, String kind, String label) {
        if (changes == null) return;
        int total = 0;
        for (FileChange c : changes)
            if (kind.equals(c.kind)) total++;
        if (total == 0) return;
        if (sb.length() > 0) sb.append('\n');
        sb.append(label);
        int shown = Math.min(RENDER_CAP, total);
        int seen = 0;
        for (FileChange c : changes) {
            if (!kind.equals(c.kind)) continue;
            if (seen++ >= shown) break;
            sb.append('\n').append("  ").append(c.relPath);
        }
        if (total > shown)
            sb.append('\n').append("  … und ").append(total - shown).append(" weitere");
    }

    /**
     * Walk: alle Dateien unter dir als relPath → File sammeln. Symlinks werden übersprungen
     * (Zyklus-/Escape-Schutz), Tiefe gegen {@link #MAX_DEPTH} begrenzt. TreeMap liefert
     * alphabetische Sortierung.
     */
    private static void collectFiles(File dir, String prefix, Map<String, File> out, int depth) {
        if (depth > MAX_DEPTH) return;
        File[] children = dir.listFiles();
        if (children == null) return;
        for (File c : children) {
            if (Files.isSymbolicLink(c.toPath())) continue;
            String rel = prefix.isEmpty() ? c.getName() : prefix + "/" + c.getName();
            if (c.isDirectory()) collectFiles(c, rel, out, depth + 1);
            else if (c.isFile()) out.put(rel, c);
        }
    }

    /**
     * Inhalt-Vergleich zweier Dateien: unterschiedliche Größe → ungleich; große Dateien
     * (≥ {@link #INLINE_BYTES}) gelten bei gleicher Größe als gleich (kein Inline-Compare);
     * kleine Dateien werden byteweise verglichen; unlesbar → ungleich.
     */
    private static boolean filesContentEquals(File a, File b) {
        if (a.length() != b.length()) return false;
        if (a.length() >= INLINE_BYTES) return true;
        try {
            return Arrays.equals(Files.readAllBytes(a.toPath()), Files.readAllBytes(b.toPath()));
        } catch (IOException e) {
            return false;
        }
    }
}
