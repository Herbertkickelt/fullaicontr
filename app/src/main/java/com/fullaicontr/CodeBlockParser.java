package com.fullaicontr;

import java.util.ArrayList;
import java.util.List;

/**
 * Zerlegt eine Modell-Antwort in Text- und Code-Segmente.
 *
 * Erkannt werden:
 *   - ```-Zäune  (```java ... ```)
 *   - ~~~-Zäune (~~~python ... ~~~)
 *   - nicht geschlossene Zäune (Rest der Nachricht gilt als Code - LLMs brechen oft mitten im Code ab)
 *   - "Text davor: ```lang" (Zaufe mitten in der Zeile: Text davor bleibt Text)
 * Inline-Code (`x = 1`) bleibt im Text unangetastet.
 */
public final class CodeBlockParser {
    public static final class Segment {
        public final boolean isCode;
        public final String text;   // bei Code ohne Zäune, ohne abschließenden Zeilenumbruch
        public final String lang;   // z.B. "python", "" wenn unbekannt
        Segment(boolean isCode, String text, String lang) { this.isCode = isCode; this.text = text; this.lang = lang; }
    }

    private CodeBlockParser() {}

    public static List<Segment> parse(String src) {
        List<Segment> out = new ArrayList<>();
        if (src == null || src.isEmpty()) return out;
        String[] lines = src.split("\n", -1);
        StringBuilder text = new StringBuilder();
        StringBuilder code = new StringBuilder();
        String fence = null;
        String lang = "";
        for (String raw : lines) {
            String line = raw.replace("\r", "");
            String t = line.trim();
            if (fence == null) {
                int fi = fenceIndex(line);
                if (fi < 0) {
                    appendLine(text, line);
                } else {
                    String before = line.substring(0, fi).trim();
                    if (!before.isEmpty()) appendLine(text, before);
                    flushText(out, text);
                    fence = line.substring(fi, fi + 3);
                    lang = line.substring(fi + 3).trim();
                    code.setLength(0);
                }
            } else if (t.startsWith(fence)) {
                out.add(new Segment(true, code.toString(), lang));
                fence = null;
            } else {
                appendLine(code, line);
            }
        }
        if (fence != null) out.add(new Segment(true, code.toString(), lang));   // Zaun nie geschlossen
        flushText(out, text);
        return out;
    }

    /** Index eines öffnenden Zaufens am Zeilenanfang/-ende; -1 wenn keiner (oder zwei in einer Zeile = Inline). */
    private static int fenceIndex(String line) {
        int i = line.indexOf("```");
        String f = "```";
        int j = line.indexOf("~~~");
        if (j >= 0 && (i < 0 || j < i)) { i = j; f = "~~~"; }
        if (i < 0) return -1;
        if (line.indexOf(f, i + 3) >= 0) return -1;          // "a ```b``` c" -> Inline, kein Block
        return i;
    }

    private static void appendLine(StringBuilder sb, String line) {
        if (sb.length() > 0) sb.append('\n');
        sb.append(line);
    }

    private static void flushText(List<Segment> out, StringBuilder text) {
        String t = text.toString().trim();
        text.setLength(0);
        if (!t.isEmpty()) out.add(new Segment(false, t, ""));
    }

    public static boolean containsCode(String src) {
        for (Segment s : parse(src)) if (s.isCode) return true;
        return false;
    }
}
