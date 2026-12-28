package com.fullaicontr;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Modell-/Provider-unabhängige Dateierstellung (DESIGN.md-Erweiterung "Auto-Dateien"):
 * erkennt in FREIEN Modell-Antworten Datei-Marker und legt die Dateien im aktiven Projekt an.
 * Funktioniert mit JEDEM Modell (auch ohne natives Tool-Calling), denn es liest nur den
 * Antwort-Text. Erkannte Konventionen (alle gängigen Schreibweisen):
 *
 *   1. Marker vor dem Codeblock:  === DATEI: src/Main.java ===  (auch: FILE, Datei:, File:, 📄)
 *   2. Pfad im Codefence-Header:  ```java src/Main.java  |  ```java path=src/Main.java
 *                                  ```java file=src/Main.java  |  ```src/Main.java
 *   3. Erste Zeile im Codeblock:  // file: src/Main.java  |  # file: src/Main.java
 *                                  // path: src/Main.java  |  <!-- file: src/Main.java -->
 *
 * Codeblöcke OHNE erkennbaren Pfad werden NICHT angelegt (normale Chat-Code-Boxen bleiben Boxen).
 * Pfade müssen relativ sein – resolve() blockiert Traversal. JVM-testbar.
 */
public final class AutoApply {

    private AutoApply() { }

    /** Eine erkannte Datei-Schreiboperation. */
    public static class FileWrite {
        public final String path;      // relativ zum Arbeits-Root
        public final String content;
        public FileWrite(String path, String content) { this.path = path; this.content = content; }
    }

    /** Ergebnis von applyAll: angelegte/geänderte Pfade + Fehler (pro Datei). */
    public static class Applied {
        public final List<String> written = new ArrayList<>();
        public final List<String> errors = new ArrayList<>();
        public boolean isEmpty() { return written.isEmpty() && errors.isEmpty(); }
        /** Kompakte Zusammenfassung fürs Chat-UI ("📁 3 Dateien: a, b, c"). */
        public String summary() {
            if (isEmpty()) return "";
            StringBuilder sb = new StringBuilder("📁 ");
            if (!written.isEmpty()) sb.append(written.size()).append(" Datei(en) angelegt/aktualisiert: ")
                    .append(String.join(", ", written));
            if (!errors.isEmpty()) {
                if (sb.length() > 2) sb.append(" · ");
                sb.append("❌ ").append(errors.size()).append(" Fehler: ").append(String.join(", ", errors));
            }
            return sb.toString();
        }
    }

    // Marker: === DATEI: pfad === | === FILE: pfad === | 📄 DATEI: pfad | **Datei:** pfad ...
    private static final Pattern MARKER = Pattern.compile(
            "(?:^|\\n)\\s*(?:={2,}|-{2,})?\\s*(?:📄\\s*)?\\**\\s*(?:DATEI|FILE|Datei|File)\\s*[:=]\\s*\\**\\s*([A-Za-z0-9 _./\\-()äöüÄÖÜß]+)\\s*\\**\\s*(?:={2,}|-{2,})?\\s*(?:\\n|$)",
            Pattern.CASE_INSENSITIVE);

    // Erste Zeile im Codeblock: // file: x | // path: x | # file: x | <!-- file: x --> | /* file: x */
    // (Pfad ohne Leerzeichen – sonst frisst die Gruppe bei <!-- file: x --> das "--" mit)
    private static final Pattern FIRST_LINE = Pattern.compile(
            "^\\s*(?://+|#+|/\\*+|<!--|--)\\s*(?:file|pfad|path|datei)\\s*[:=]\\s*\\**\\s*([^\\s]+)",
            Pattern.CASE_INSENSITIVE);

    /** Sieht eine Info "wie einen Dateipfad" aus (Extension oder Slash)? */
    static boolean looksLikePath(String s) {
        if (s == null) return false;
        String t = s.trim();
        if (t.isEmpty() || t.length() > 200) return false;
        if (t.startsWith("/") || t.contains("..")) return false;   // nur relativ + kein Traversal
        return t.contains("/") || t.toLowerCase(Locale.GERMAN).matches(".*\\.[a-z0-9]{1,8}");
    }

    private static String clean(String raw) {
        String t = raw == null ? "" : raw.trim();
        // häufige Verzierungen entfernen
        t = t.replaceFirst("^`+", "").replaceFirst("`+$", "");
        t = t.replaceFirst("^\\*+", "").replaceFirst("\\*+$", "");
        return t.trim();
    }

    /**
     * Parst eine Antwort in Datei-Operationen. pathHint aus dem Codefence-Header
     * (z.B. "java src/Main.java" oder "path=src/Main.java") wird bevorzugt, dann der
     * Text-Marker unmittelbar über dem Block, dann die erste Zeile im Block.
     */
    public static List<FileWrite> parse(String answer) {
        List<FileWrite> out = new ArrayList<>();
        if (answer == null || answer.isEmpty()) return out;
        List<CodeBlockParser.Segment> segs = CodeBlockParser.parse(answer);
        String lastText = "";   // Text unmittelbar vor dem aktuellen Codeblock
        for (CodeBlockParser.Segment s : segs) {
            if (!s.isCode) { lastText = s.text; continue; }
            String path = null;
            // 2a) Codefence-Header: "lang path" | "path" | "lang path=x" | "lang file=x"
            String info = s.lang == null ? "" : s.lang.trim();
            if (!info.isEmpty()) {
                Matcher m = Pattern.compile("(?:path|file|datei|pfad)\\s*=\\s*([^\\s]+)", Pattern.CASE_INSENSITIVE).matcher(info);
                if (m.find()) path = clean(m.group(1));
                else {
                    // erstes Token = Sprache (falls bekannt), Rest = Pfad?
                    int sp = info.indexOf(' ');
                    String first = sp < 0 ? info : info.substring(0, sp);
                    String rest = sp < 0 ? "" : info.substring(sp + 1).trim();
                    if (!rest.isEmpty()) {
                        // "java src/Main.java" oder direkt "src/Main.java"
                        if (looksLikePath(first)) path = clean(first);
                        else if (looksLikePath(rest)) path = clean(rest);
                    } else if (looksLikePath(first)) {
                        path = clean(first);   // Fence-Header ist nur ein Pfad (```src/config.yml)
                    }
                }
            }
            // 1) Marker im Text direkt vor dem Block
            if (path == null && !lastText.isEmpty()) {
                Matcher m = MARKER.matcher(lastText);
                if (m.find()) {
                    String c = clean(m.group(1));
                    if (looksLikePath(c)) path = c;
                }
            }
            // 3) erste Zeile im Block
            if (path == null) {
                String firstLine = s.text.split("\n", 2)[0];
                Matcher m = FIRST_LINE.matcher(firstLine);
                if (m.find()) {
                    String c = clean(m.group(1));
                    if (looksLikePath(c)) path = c;
                }
            }
            if (path != null && looksLikePath(path)) out.add(new FileWrite(path, s.text));
            lastText = "";
        }
        return out;
    }

    /** Antwort kommt vom AgentLoop – enthält bereits den Finaltext; Convenience für apply. */
    public static boolean hasFileWrites(String answer) {
        return !parse(answer).isEmpty();
    }

    /**
     * Legt alle erkannten Dateien im Arbeits-Root an (überschreibt bestehende).
     * Fehler (z.B. Traversal, IO) landen einzeln in Applied.errors – nie Exceptions nach außen.
     */
    public static Applied applyAll(Workspace ws, String answer) {
        Applied res = new Applied();
        for (FileWrite w : parse(answer)) {
            try {
                File f = ws.resolve(w.path);
                ws.writeFile(f, w.content);
                res.written.add(w.path);
            } catch (IllegalArgumentException | IOException e) {
                res.errors.add(w.path + " (" + e.getMessage() + ")");
            }
        }
        return res;
    }
}
