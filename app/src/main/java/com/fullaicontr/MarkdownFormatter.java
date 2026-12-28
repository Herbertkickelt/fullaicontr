package com.fullaicontr;

import java.util.ArrayList;
import java.util.List;

/**
 * Minimal-Markdown fuer Fließtext (ohne Android-Abhaengigkeiten, damit unit-testbar):
 *   **fett**            -> Marker entfernt, Bereich in {@link Result#bold}
 *   `inline-code`       -> Marker entfernt, Bereich in {@link Result#mono}
 *   "## Ueberschrift"   -> "##" entfernt, ganze Zeile fett
 *   "- Punkt"           -> "• Punkt"
 *   "1. Punkt"          -> Einrueckung entfernt
 * Code-Bloecke (``` ...) werden hier NICHT behandelt - dafuer ist CodeBlockParser zustaendig.
 */
public final class MarkdownFormatter {
    public static final class Result {
        public final String text;
        public final List<int[]> bold = new ArrayList<>();
        public final List<int[]> mono = new ArrayList<>();
        Result(String text) { this.text = text; }
        public boolean hasSpans() { return !bold.isEmpty() || !mono.isEmpty(); }
    }

    private MarkdownFormatter() {}

    public static Result format(String src) {
        StringBuilder out = new StringBuilder();
        if (src == null) return new Result("");
        List<int[]> bold = new ArrayList<>(), mono = new ArrayList<>();
        for (String raw : src.split("\n", -1)) {
            String line = raw;
            boolean header = false;
            String t = line.trim();
            if (t.startsWith("#") && !t.startsWith("#!")) {            // Ueberschrift (#! = Shebang, keine Ueberschrift)
                line = t.replaceFirst("^#+\\s*", "");
                header = true;
            } else if (t.startsWith("- ")) {                              // Listenpunkt
                line = "• " + t.substring(2);
            } else if (t.matches("^\\d+\\. .*")) {                          // "1. Punkt" -> Einrueckung weg
                line = t;
            }
            if (out.length() > 0) out.append('\n');
            int start = out.length();
            int end = inline(line, out, bold, mono);
            if (header && end > start) bold.add(new int[]{start, end});
        }
        Result res = new Result(out.toString());
        res.bold.addAll(bold);
        res.mono.addAll(mono);
        return res;
    }

    /** Verarbeitet eine Zeile: entfernt **- und `-Marker, merkt sich die Span-Bereiche. Liefert Endindex im StringBuilder. */
    private static int inline(String line, StringBuilder out, List<int[]> bold, List<int[]> mono) {
        int i = 0, n = line.length();
        while (i < n) {
            char c = line.charAt(i);
            if (c == '*' && i + 1 < n && line.charAt(i + 1) == '*') {
                int j = line.indexOf("**", i + 2);
                if (j > i + 2) { int s = out.length(); out.append(line, i + 2, j); bold.add(new int[]{s, out.length()}); i = j + 2; continue; }
            }
            if (c == '`') {
                int j = line.indexOf('`', i + 1);
                if (j > i + 1) { int s = out.length(); out.append(line, i + 1, j); mono.add(new int[]{s, out.length()}); i = j + 1; continue; }
            }
            out.append(c);
            i++;
        }
        return out.length();
    }
}
