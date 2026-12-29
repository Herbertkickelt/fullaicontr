package com.fullaicontr;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * .gitignore-Matcher (K12 #7): Regeln im git-Stil – Kommentare (#), Negation (!),
 * dirOnly (trailing /), Basename-Match (Pattern ohne /) vs. anchored (führendes /
 * oder mittleres /), Globs {@code *}, {@code **}, {@code ?} und Zeichen-Klassen
 * {@code [a-z]}/{@code [!a-z]}. Reine Logik – JVM-testbar (GitIgnoreTest).
 *
 * Semantik (bewusst git-nah, mit einer dokumentierten Vereinfachung):
 * <ul>
 *   <li>Letzte passende Regel gewinnt – Regeln aus tieferen .gitignore-Dateien
 *       schlagen obere (Kette: [obere … eigene], rückwärts ausgewertet).</li>
 *   <li>Ein Pfad gilt als ignoriert, wenn eine Regel auf ihn selbst ODER auf einen
 *       seiner Verzeichnis-Präfixe passt (Verzeichnis ignoriert → Inhalt komplett weg,
 *       wie bei git: Re-Include von Dateien in ignorierten Ordnern wirkt nicht).</li>
 * </ul>
 */
public final class GitIgnore {

    private GitIgnore() {}

    /** Eine Regel (kompiliert); basename-Regeln matchen den Dateinamen, sonst den Pfad. */
    static final class Rule {
        final Pattern pat;
        final boolean negated, dirOnly, basename;

        Rule(Pattern pat, boolean negated, boolean dirOnly, boolean basename) {
            this.pat = pat;
            this.negated = negated;
            this.dirOnly = dirOnly;
            this.basename = basename;
        }

        /** Passt die Regel auf einen Kandidaten (Pfad oder Verzeichnis-Präfix)? */
        boolean matches(String candidate, boolean isDir) {
            if (dirOnly && !isDir) return false;
            String target = basename ? fileName(candidate) : candidate;
            return pat.matcher(target).matches();
        }
    }

    /**
     * .gitignore-Inhalt → Regeln in DATEI-Reihenfolge. dirPrefix = Verzeichnis der
     * .gitignore-Datei ("" = Projekt-Root) – anchored Regeln gelten relativ dazu.
     */
    public static List<Rule> parse(String content, String dirPrefix) {
        List<Rule> out = new ArrayList<>();
        if (content == null) return out;
        String base = dirPrefix == null ? "" : dirPrefix.trim();
        for (String rawLine : content.split("\n", -1)) {
            String line = rawLine.replace("\r", "").trim();
            if (line.isEmpty() || line.startsWith("#")) continue;
            boolean negated = line.startsWith("!");
            if (negated) line = line.substring(1).trim();

            boolean dirOnly = line.endsWith("/");
            while (line.endsWith("/")) line = line.substring(0, line.length() - 1).trim();
            if (line.isEmpty()) continue;

            boolean anchored = line.startsWith("/") || line.contains("/");
            line = line.startsWith("/") ? line.substring(1) : line;

            String regex = globToRegex(line);
            if (regex == null) continue;
            Pattern pat = Pattern.compile(anchored
                    ? "^" + (base.isEmpty() ? "" : Pattern.quote(base) + "/") + regex + "$"
                    : "^" + regex + "$");
            out.add(new Rule(pat, negated, dirOnly, !anchored));
        }
        return out;
    }

    /**
     * Kette (DATEI-Reihenfolge: obere Dateien zuerst, eigene/tiefe zuletzt) rückwärts
     * auswerten: die ERSTE treffende Regel (Pfad selbst oder Verzeichnis-Präfix)
     * entscheidet – negiert = nicht ignoriert. Kein Treffer → nicht ignoriert.
     */
    public static boolean isIgnored(List<Rule> chain, String path, boolean isDir) {
        if (chain == null || chain.isEmpty() || path == null || path.isEmpty()) return false;
        for (int i = chain.size() - 1; i >= 0; i--) {
            Rule r = chain.get(i);
            if (r.matches(path, isDir)) return !r.negated;
            int slash = path.indexOf('/');
            while (slash >= 0) {
                if (r.matches(path.substring(0, slash), true)) return !r.negated;
                slash = path.indexOf('/', slash + 1);
            }
        }
        return false;
    }

    /** Kette für ein Unterverzeichnis: eigene Regeln HINTEN (gewinnen), Parent-Kette davor. */
    static List<Rule> chain(List<Rule> parent, List<Rule> own) {
        List<Rule> out = new ArrayList<>(parent.size() + own.size());
        out.addAll(parent);
        out.addAll(own);
        return out;
    }

    // =====================================================================================
    // Glob → Regex
    // =====================================================================================

    /**
     * Git-Glob → Java-Regex: {@code **} → beliebig (inkl. /), {@code *} → beliebig
     * außer /, {@code ?} → ein Zeichen außer /, {@code [a-z]}/{@code [!a-z]} → Klasse.
     * Rest wird literal gequotet. null = Pattern unbrauchbar (leer).
     */
    static String globToRegex(String glob) {
        StringBuilder sb = new StringBuilder();
        int i = 0;
        if (glob.startsWith("**/")) { sb.append("(?:.*/)?"); i = 3; }   // **/foo matcht auch Root-foo
        while (i < glob.length()) {
            char c = glob.charAt(i);
            if (c == '*') {
                if (i + 1 < glob.length() && glob.charAt(i + 1) == '*') { sb.append(".*"); i += 2; }
                else { sb.append("[^/]*"); i++; }
            } else if (c == '?') {
                sb.append("[^/]"); i++;
            } else if (c == '[') {
                Matcher m = CLASS.matcher(glob.substring(i));
                if (m.find() && m.start() == 0 && !m.group(2).isEmpty()) {
                    String body = m.group(2).replace("^", "\\^");
                    sb.append(m.group(1).isEmpty() ? "[" + body + "]" : "[^" + body + "]");
                    i += m.end();
                } else {
                    sb.append(Pattern.quote("[")); i++;
                }
            } else {
                sb.append(Pattern.quote(String.valueOf(c))); i++;
            }
        }
        return sb.length() == 0 ? null : sb.toString();
    }

    /** Zeichen-Klasse [...] inkl. !-Negation (muss am Anfang des Rest-Patterns stehen). */
    private static final Pattern CLASS = Pattern.compile("\\[(!?)([^\\[\\]]+)\\]");

    /** Letztes Pfad-Segment. */
    static String fileName(String path) {
        int s = path.lastIndexOf('/');
        return s < 0 ? path : path.substring(s + 1);
    }
}
