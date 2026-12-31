package com.fullaicontr.tools;

import com.fullaicontr.DiffUtil;
import com.fullaicontr.Workspace;
import org.json.JSONObject;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.PathMatcher;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Datei-Tools fuer den Agent (DESIGN.md §3). Alles statisch, workspace-gebunden, org.json-Argumente.
 * Regel: JEDER Fehler (IOException, IllegalArgument, fehlende Parameter) wird zu
 * ToolResult.fail(message) umgesetzt – nie wirft eine Methode nach oben.
 */
public class FileTools {

    static final int MAX_LIST = 200;
    static final int DEFAULT_READ_LIMIT = 400;
    static final int MAX_READ_CHARS = 60_000;
    static final int MAX_SEARCH_HITS = 50;
    /** Zeilen werden vor dem Regex-Match auf diese Länge gecappt (Backtracking-/SOE-Schutz). */
    static final int MAX_SEARCH_LINE_CHARS = 4096;
    static final long MAX_TEXT_FILE_BYTES = 512 * 1024;
    static final int DEFAULT_FIND_RESULTS = 100;
    static final int MAX_FIND_RESULTS = 200;
    static final int MAX_FIND_SCAN = 20_000;
    static final int MAX_FIND_OUTPUT_CHARS = 20_000;

    // =====================================================================================
    // list_files: path (default "."), recursive (default false) – max 200 Einträge
    // =====================================================================================
    public static ToolResult listFiles(Workspace ws, JSONObject args) {
        try {
            String path = args == null ? "." : args.optString("path", ".");
            boolean recursive = args != null && args.optBoolean("recursive", false);
            File dir = ws.resolve(path);
            if (!dir.exists() || !dir.isDirectory()) {
                // Selbstkorrektur-Hilfe: dem Modell die Wurzel-Einträge zeigen, damit es den
                // richtigen Pfad findet (Befund: Agent rief list_files("Projekt") bei anderem Namen).
                StringBuilder hint = new StringBuilder("Verzeichnis/Datei nicht gefunden: " + path);
                try {
                    List<File> root = ws.listFiles(ws.getRoot(), false, 30);
                    if (!root.isEmpty()) {
                        hint.append("\nWurzel-Einträge: ");
                        for (int i = 0; i < root.size() && i < 30; i++)
                            hint.append(i == 0 ? "" : ", ").append(ws.relPath(root.get(i)));
                    }
                } catch (Exception ignored) { }
                return ToolResult.fail(hint.toString());
            }
            List<File> all = ws.listFiles(dir, recursive, MAX_LIST + 1);
            boolean capped = all.size() > MAX_LIST;
            if (capped) all = all.subList(0, MAX_LIST);
            StringBuilder sb = new StringBuilder();
            for (File f : all) {
                if (f.isDirectory()) sb.append(ws.relPath(f)).append("/\n");
                else sb.append(ws.relPath(f)).append(" (").append(f.length()).append(" B)\n");
            }
            if (capped) sb.append("… (gekürzt, mehr als ").append(MAX_LIST).append(" Einträge)");
            return ToolResult.ok(sb.toString());
        } catch (Exception e) {
            return ToolResult.fail(errMsg(e));
        }
    }

    // =====================================================================================
    // read_file: path, offset (Zeile, 1-basiert, optional), limit (default 400) – "N→text",
    // Gesamt-Output cap 60 000 Zeichen
    // =====================================================================================
    public static ToolResult readFile(Workspace ws, JSONObject args) {
        try {
            if (args == null || !args.has("path")) return ToolResult.fail("Parameter 'path' fehlt");
            String path = args.optString("path", ".");
            int offset = args.optInt("offset", 1);
            if (offset < 1) offset = 1;
            int limit = args.optInt("limit", DEFAULT_READ_LIMIT);
            if (limit < 1) limit = DEFAULT_READ_LIMIT;
            File f = ws.resolve(path);
            if (!f.isFile()) return ToolResult.fail("Datei nicht gefunden: " + path);
            String[] lines = linesOf(ws.readFile(f));
            // FIX: offset hinter dem Dateiende ist ein Fehler statt einer stillen Leer-Antwort
            if (offset > lines.length) {
                return ToolResult.fail("offset über Dateiende (Datei hat " + lines.length + " Zeilen)");
            }
            StringBuilder sb = new StringBuilder();
            boolean truncated = false;
            int end = Math.min(lines.length, offset - 1 + limit);
            for (int i = offset - 1; i < end; i++) {
                String line = (i + 1) + "→" + lines[i] + "\n";
                if (sb.length() + line.length() > MAX_READ_CHARS) { truncated = true; break; }
                sb.append(line);
            }
            if (truncated) sb.append("… (gekürzt, erneut mit offset/limit lesen)");
            return ToolResult.ok(sb.toString());
        } catch (Exception e) {
            return ToolResult.fail(errMsg(e));
        }
    }

    // =====================================================================================
    // write_file: path + content (required) – diff gegen alten Stand, Output mit +X −Y
    // =====================================================================================
    public static ToolResult writeFile(Workspace ws, JSONObject args) {
        try {
            if (args == null || !args.has("path")) return ToolResult.fail("Parameter 'path' fehlt");
            if (!args.has("content")) return ToolResult.fail("Parameter 'content' fehlt");
            String path = args.getString("path");
            String content = args.optString("content", "");
            File f = ws.resolve(path);
            boolean existed = f.isFile();
            String old = existed ? ws.readFile(f) : null;
            if (existed && old.equals(content)) {
                return ToolResult.ok("Geschrieben: " + path + " (" + linesOf(content).length + " Zeilen, +0 −0)");
            }
            String diff = existed ? DiffUtil.unifiedDiff(old, content, ws.relPath(f)) : null;   // Diff nur gegen bestehende Datei
            ws.writeFile(f, content);
            int added, removed;
            if (existed && diff != null && !diff.isEmpty()) {
                int[] c = diffCounts(diff);
                added = c[0];
                removed = c[1];
            } else {
                added = linesOf(content).length;
                removed = 0;
            }
            String out = "Geschrieben: " + path + " (" + linesOf(content).length + " Zeilen, +" + added + " −" + removed + ")";
            return diff != null ? ToolResult.ok(out, diff) : ToolResult.ok(out);
        } catch (Exception e) {
            return ToolResult.fail(errMsg(e));
        }
    }

    // =====================================================================================
    // edit_file: path, oldText, newText (required), replaceAll (default false) –
    // 0 Treffer = fail, >1 Treffer ohne replaceAll = fail (nicht eindeutig)
    // =====================================================================================
    public static ToolResult editFile(Workspace ws, JSONObject args) {
        try {
            if (args == null || !args.has("path")) return ToolResult.fail("Parameter 'path' fehlt");
            if (!args.has("oldText")) return ToolResult.fail("Parameter 'oldText' fehlt");
            if (!args.has("newText")) return ToolResult.fail("Parameter 'newText' fehlt");
            String path = args.getString("path");
            String oldText = args.optString("oldText", "");
            String newText = args.optString("newText", "");
            boolean replaceAll = args.optBoolean("replaceAll", false);
            File f = ws.resolve(path);
            if (!f.isFile()) return ToolResult.fail("Datei nicht gefunden: " + path);
            String content = ws.readFile(f);
            int hits = countOccurrences(content, oldText);
            if (hits == 0) return ToolResult.fail("oldText nicht gefunden");
            if (!replaceAll && hits > 1) return ToolResult.fail("oldText nicht eindeutig (" + hits + " Treffer) – mehr Kontext angeben");
            String updated = replaceAll ? content.replace(oldText, newText) : replaceFirst(content, oldText, newText);
            String diff = DiffUtil.unifiedDiff(content, updated, ws.relPath(f));
            ws.writeFile(f, updated);
            int[] c = diffCounts(diff);
            return ToolResult.ok("Editiert: " + path + " (+" + c[0] + " −" + c[1] + ")", diff);
        } catch (Exception e) {
            return ToolResult.fail(errMsg(e));
        }
    }

    // =====================================================================================
    // delete_file: path – muss existieren
    // =====================================================================================
    public static ToolResult deleteFile(Workspace ws, JSONObject args) {
        try {
            if (args == null || !args.has("path")) return ToolResult.fail("Parameter 'path' fehlt");
            String path = args.getString("path");
            File f = ws.resolve(path);
            // FIX: Workspace-Root ("." oder "") darf nie gelöscht werden
            if (f.equals(ws.getRoot())) return ToolResult.fail("Workspace-Root kann nicht gelöscht werden");
            if (!f.exists()) return ToolResult.fail("Nicht gefunden: " + path);
            ws.deleteFile(f);
            return ToolResult.ok("Gelöscht: " + path);
        } catch (Exception e) {
            return ToolResult.fail(errMsg(e));
        }
    }

    // =====================================================================================
    // search_files: query (required), path (default "."), regex (default false) –
    // case-insensitive, Textdateien nur (skip >512 KB oder Null-Bytes), max 50 Treffer
    // =====================================================================================
    public static ToolResult searchFiles(Workspace ws, JSONObject args) {
        try {
            if (args == null || !args.has("query")) return ToolResult.fail("Parameter 'query' fehlt");
            String query = args.optString("query", "");
            String path = args.optString("path", ".");
            boolean regex = args.optBoolean("regex", false);
            Pattern p;
            try {
                p = Pattern.compile(regex ? query : Pattern.quote(query), Pattern.CASE_INSENSITIVE);
            } catch (PatternSyntaxException e) {
                return ToolResult.fail("Ungültiger Regex: " + e.getMessage());
            }
            File dir = ws.resolve(path);
            if (!dir.exists()) return ToolResult.fail("Pfad nicht gefunden: " + path);
            List<File> files = dir.isDirectory() ? ws.listFiles(dir, true, 2000) : java.util.Collections.singletonList(dir);
            StringBuilder sb = new StringBuilder();
            int hits = 0;
            for (File f : files) {
                if (!f.isFile() || f.length() > MAX_TEXT_FILE_BYTES || isBinary(f)) continue;
                String[] lines = linesOf(ws.readFile(f));
                for (int i = 0; i < lines.length; i++) {
                    // Zeile vor dem Match cappen – sehr lange Zeilen können katastrophales
                    // Regex-Backtracking bis zum StackOverflowError auslösen.
                    String line = lines[i].length() > MAX_SEARCH_LINE_CHARS
                            ? lines[i].substring(0, MAX_SEARCH_LINE_CHARS) : lines[i];
                    Matcher m = p.matcher(line);
                    boolean found;
                    try {
                        found = m.find();
                    } catch (Throwable t) {
                        // StackOverflowError & Co. (Error, nicht Exception) → Suche sauber abbrechen
                        return ToolResult.fail("Regex zu komplex: "
                                + (t.getMessage() != null ? t.getMessage() : t.toString()));
                    }
                    if (!found) continue;
                    sb.append(ws.relPath(f)).append(':').append(i + 1).append(": ").append(snippet(lines[i])).append('\n');
                    hits++;
                    if (hits >= MAX_SEARCH_HITS) return ToolResult.ok(sb.append("… (max ").append(MAX_SEARCH_HITS).append(" Treffer)").toString());
                }
            }
            return ToolResult.ok(hits == 0 ? "Keine Treffer für '" + query + "'" : sb.toString());
        } catch (Exception e) {
            return ToolResult.fail(errMsg(e));
        }
    }

    // =====================================================================================
    // find_files: Glob-Muster relativ zu path – workspace-relative Treffer, begrenzter Scan
    // =====================================================================================
    public static ToolResult findFiles(Workspace ws, JSONObject args) {
        try {
            if (args == null || !args.has("pattern")) return ToolResult.fail("Parameter 'pattern' fehlt");
            String pattern = args.optString("pattern", "").trim();
            if (pattern.isEmpty()) return ToolResult.fail("Parameter 'pattern' darf nicht leer sein");
            if (pattern.length() > 512 || pattern.startsWith("/") || pattern.indexOf('\0') >= 0)
                return ToolResult.fail("Ungültiges Glob-Muster (max. 512 Zeichen, relativer Pfad erwartet)");
            String path = args.optString("path", ".");
            File start = ws.resolve(path);
            if (!start.isDirectory()) return ToolResult.fail("Verzeichnis nicht gefunden: " + path);
            if (Files.isSymbolicLink(start.toPath()))
                return ToolResult.fail("Symlink-Verzeichnisse werden bei find_files nicht durchsucht");

            PathMatcher matcher = FileSystems.getDefault().getPathMatcher("glob:" + pattern);
            PathMatcher rootMatcher = pattern.startsWith("**/")
                    ? FileSystems.getDefault().getPathMatcher("glob:" + pattern.substring(3)) : null;
            int maxResults = args.optInt("maxResults", DEFAULT_FIND_RESULTS);
            if (maxResults <= 0) maxResults = DEFAULT_FIND_RESULTS;
            if (maxResults > MAX_FIND_RESULTS) maxResults = MAX_FIND_RESULTS;

            String startRel = ws.relPath(start);
            Deque<File> pending = new ArrayDeque<>();
            List<String> matches = new ArrayList<>();
            pending.add(start);
            int scanned = 0;
            boolean scanCapped = false;
            boolean resultsCapped = false;
            while (!pending.isEmpty() && !scanCapped && !resultsCapped) {
                File dir = pending.removeFirst();
                if (Files.isSymbolicLink(dir.toPath())) continue;
                try (DirectoryStream<Path> children = Files.newDirectoryStream(dir.toPath())) {
                    for (Path childPath : children) {
                        if (scanned >= MAX_FIND_SCAN) {
                            scanCapped = true;
                            break;
                        }
                        scanned++;
                        if (Files.isSymbolicLink(childPath)) continue;
                        File child = childPath.toFile();
                        String childRel = ws.relPath(child);
                        ws.resolve(childRel);
                        if (child.isDirectory()) {
                            pending.addLast(child);
                            continue;
                        }
                        if (!child.isFile()) continue;
                        String matchPath = ".".equals(startRel)
                                ? childRel : childRel.substring(startRel.length() + 1);
                        Path relativePath = java.nio.file.Paths.get(matchPath);
                        boolean matchesPattern = matcher.matches(relativePath)
                                || (rootMatcher != null && relativePath.getNameCount() == 1
                                && rootMatcher.matches(relativePath));
                        if (!matchesPattern) continue;
                        if (matches.size() >= maxResults) {
                            resultsCapped = true;
                            break;
                        }
                        matches.add(childRel);
                    }
                }
            }
            Collections.sort(matches, String.CASE_INSENSITIVE_ORDER);
            StringBuilder out = new StringBuilder();
            boolean outputCapped = false;
            for (String match : matches) {
                if (out.length() + match.length() + 1 > MAX_FIND_OUTPUT_CHARS) {
                    outputCapped = true;
                    break;
                }
                out.append(match).append('\n');
            }
            if (matches.isEmpty()) out.append("Keine Dateien für Glob '").append(pattern).append("'");
            if (resultsCapped) out.append("… (Trefferlimit ").append(maxResults).append(" erreicht)\n");
            if (scanCapped) out.append("… (Suchraum nach ").append(MAX_FIND_SCAN).append(" Einträgen gekappt)\n");
            if (outputCapped) out.append("… (Ergebnis nach ").append(MAX_FIND_OUTPUT_CHARS).append(" Zeichen gekappt)\n");
            return ToolResult.ok(out.toString());
        } catch (Exception e) {
            return ToolResult.fail(errMsg(e));
        }
    }

    // =====================================================================================
    // Helfer
    // =====================================================================================

    /** Binär-Heuristik: Null-Byte in den ersten 1024 Bytes. */
    static boolean isBinary(File f) {
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] buf = new byte[1024];
            int n = in.read(buf);
            for (int i = 0; i < n; i++) if (buf[i] == 0) return true;
            return false;
        } catch (IOException e) {
            return true;
        }
    }

    static String snippet(String line) {
        String t = line.trim();
        return t.length() <= 160 ? t : t.substring(0, 160) + "…";
    }

    static int countOccurrences(String haystack, String needle) {
        if (needle == null || needle.isEmpty()) return 0;
        int count = 0, idx = 0;
        while ((idx = haystack.indexOf(needle, idx)) >= 0) { count++; idx += needle.length(); }
        return count;
    }

    static String replaceFirst(String content, String oldText, String newText) {
        int idx = content.indexOf(oldText);
        if (idx < 0) return content;
        return content.substring(0, idx) + newText + content.substring(idx + oldText.length());
    }

    /** +/−-Zeilen aus einem Unified Diff (---/+++ Kopfzeilen nicht mitgezählt). */
    static int[] diffCounts(String diff) {
        int added = 0, removed = 0;
        if (diff == null) return new int[]{0, 0};
        for (String line : diff.split("\n")) {
            if (line.startsWith("+++") || line.startsWith("---")) continue;
            if (line.startsWith("+")) added++;
            else if (line.startsWith("-")) removed++;
        }
        return new int[]{added, removed};
    }

    static String[] linesOf(String s) {
        return DiffUtil.linesOf(s == null ? "" : s);
    }

    static String errMsg(Exception e) {
        return e.getMessage() != null ? e.getMessage() : e.toString();
    }
}
