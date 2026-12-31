package com.fullaicontr;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Local Git-style change helpers for projects without an embedded native Git client. */
public final class GitWorkspaceTools {
    private GitWorkspaceTools() { }

    public static final class Hunk {
        public final String path;
        public final String kind;
        public final String patch;
        Hunk(String path, String kind, String patch) {
            this.path = path; this.kind = kind; this.patch = patch;
        }
    }

    public static final class Conflict {
        public final String path;
        public final int startLine;
        public final int conflictCount;
        Conflict(String path, int startLine, int conflictCount) {
            this.path = path; this.startLine = startLine; this.conflictCount = conflictCount;
        }
    }

    public static List<Hunk> hunks(Workspace ws, Map<String, String> baseline) throws IOException {
        if (ws == null) throw new IOException("Workspace fehlt");
        Map<String, String> local = PushSnapshot.scanGit(ws, ws.getActiveProject());
        TreeMap<String, String> base = baseline == null ? new TreeMap<>() : new TreeMap<>(baseline);
        List<Hunk> result = new ArrayList<>();
        for (String path : allPaths(base, local)) {
            String before = base.get(path);
            String after = local.get(path);
            if (before == null && after != null)
                result.add(new Hunk(path, "added", DiffUtil.unifiedDiff("", after, path)));
            else if (before != null && after == null)
                result.add(new Hunk(path, "deleted", DiffUtil.unifiedDiff(before, "", path)));
            else if (!before.equals(after))
                result.add(new Hunk(path, "changed", DiffUtil.unifiedDiff(before, after, path)));
        }
        Collections.sort(result, (a, b) -> a.path.compareToIgnoreCase(b.path));
        return result;
    }

    public static String statusText(PushSnapshot.Diff diff) {
        if (diff == null) return "Kein Änderungsvergleich verfügbar.";
        if (diff.isEmpty()) return "Keine Änderungen gegenüber dem gespeicherten Push-Snapshot.";
        StringBuilder out = new StringBuilder("Änderungen gegenüber dem letzten Push: ")
                .append(diff.summary()).append('\n');
        appendPaths(out, "NEU", diff.added);
        appendPaths(out, "GEÄNDERT", diff.changed);
        appendPaths(out, "GELÖSCHT", diff.deleted);
        return out.toString().trim();
    }

    private static void appendPaths(StringBuilder out, String label, List<String> paths) {
        for (String path : paths) out.append('\n').append('[').append(label).append("] ").append(path);
    }

    private static List<String> allPaths(Map<String, String> a, Map<String, String> b) {
        TreeMap<String, Boolean> paths = new TreeMap<>();
        for (String path : a.keySet()) paths.put(path, true);
        for (String path : b.keySet()) paths.put(path, true);
        return new ArrayList<>(paths.keySet());
    }

    public static List<Conflict> findConflicts(Workspace ws) throws IOException {
        List<Conflict> result = new ArrayList<>();
        for (File file : WorkspaceIdeTools.sourceFiles(ws)) {
            String content = ws.readFile(file);
            String[] lines = content.split("\\n", -1);
            int count = 0, start = -1;
            for (int i = 0; i < lines.length; i++) {
                if (lines[i].startsWith("<<<<<<< ")) {
                    if (start < 0) start = i + 1;
                    count++;
                }
            }
            if (count > 0) result.add(new Conflict(ws.relPath(file), start, count));
        }
        return result;
    }

    public static String resolveConflict(String content, boolean keepLocal) {
        if (content == null) return "";
        String[] lines = content.split("\\n", -1);
        StringBuilder result = new StringBuilder();
        int state = 0;
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            if (i == lines.length - 1 && line.isEmpty()) break;
            if (line.startsWith("<<<<<<< ")) { state = 1; continue; }
            if (line.startsWith("=======") && state == 1) { state = 2; continue; }
            if (line.startsWith(">>>>>>> ") && (state == 1 || state == 2)) { state = 0; continue; }
            if (state == 1 && keepLocal) result.append(line).append('\n');
            if (state == 2 && !keepLocal) result.append(line).append('\n');
            if (state == 0) result.append(line).append('\n');
        }
        if (result.length() > 0 && content.endsWith("\n") == false)
            return result.substring(0, Math.max(0, result.length() - 1));
        return result.toString();
    }
}
