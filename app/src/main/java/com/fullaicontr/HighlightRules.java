package com.fullaicontr;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Reine Highlight-Logik fuer den {@link SyntaxHighlighter} (DESIGN.md §10) – bewusst OHNE
 * Android-Klassen (kein android.text), damit sie wie MarkdownFormatter JVM-testbar ist.
 * Das Tokenizing liefert Zeichenbereiche + Art; der SyntaxHighlighter mappt sie auf Farbspans.
 *
 * Erkannt werden: Schluesselwoerter (je Sprache, Wortgrenzen-exakt via Identifier-Scan),
 * Strings ("..." '...' mit \-Escape, enden am Zeilenende), einzeilige Kommentare
 * (//, #, -- je nach Sprache), Blockkommentare (Stern-Form bzw. HTML-Kommentar-Form)
 * und Zahlen (dezimal, hex, mit .-Dezimalteil und f/l-Suffix).
 */
public final class HighlightRules {

    public static final int KIND_PLAIN = 0;
    public static final int KIND_KEYWORD = 1;
    public static final int KIND_STRING = 2;
    public static final int KIND_COMMENT = 3;
    public static final int KIND_NUMBER = 4;

    /** Cap: Code mit mehr Zeilen wird gar nicht erst tokenisiert (Rendering zu teuer). */
    public static final int MAX_LINES = 5000;

    public static final class Token {
        public final int start, end, kind;
        public Token(int start, int end, int kind) { this.start = start; this.end = end; this.kind = kind; }
    }

    private HighlightRules() {}

    // =====================================================================================
    // Sprach-Tabelle: kanonische Sprache + Schluesselwoerter (kompakte Leerzeichen-Listen)
    // =====================================================================================
    private static final String JAVA = "abstract assert boolean break byte case catch char class const continue default do double else enum extends final finally float for goto if implements import instanceof int interface long native new package private protected public return short static strictfp super switch synchronized this throw throws transient try void volatile while var record sealed yields true false null";
    private static final String KOTLIN = "as break class continue do else false for fun if in interface is null object package return super this throw true try typealias val var when while by catch constructor data enum final finally import init internal open operator override private protected public reified sealed suspend abstract actual annotation companion const crossinline expect external field file get infix inline inner lateinit noinline out param property receiver set setparam where dynamic";
    private static final String PYTHON = "and as assert async await break class continue def del elif else except False finally for from global if import in is lambda None nonlocal not or pass raise return True try while with yield match case self print";
    private static final String JS = "break case catch class const continue debugger default delete do else export extends false finally for function if import in instanceof new null return super switch this throw true try typeof var void while with yield async await let static of get set interface type namespace declare enum implements private protected public readonly any boolean never number string unknown symbol bigint";
    private static final String CPP = "auto break case char const constexpr continue default do double else enum extern float for goto if inline int long register return short signed sizeof static struct switch template typedef typename union unsigned virtual void volatile while class new delete this private protected public operator namespace using try catch throw bool true false nullptr include define ifndef endif pragma override final";
    private static final String CSS = "media import font-face keyframes supports charset page from to and or not only important url var calc";
    private static final String SH = "if then else elif fi for while until do done case esac function in return exit export local read echo printf cd set unset shift source alias break continue declare eval exec trap true false sudo apt chmod mkdir rm cp mv ls grep sed awk cat";
    private static final String SQL = "select from where insert into values update set delete create table drop alter add index view join inner left right outer full cross on group by order having limit offset as and or not null is in like between distinct union all primary key foreign references default check unique cascade commit rollback begin end transaction exists case when then else if while declare exec grant revoke asc desc";
    private static final String JSON = "true false null";

    private static final Map<String, String[]> TABLE = new HashMap<>();
    static {
        TABLE.put("java", JAVA.split(" "));
        TABLE.put("kotlin", KOTLIN.split(" "));
        TABLE.put("python", PYTHON.split(" "));
        TABLE.put("js", JS.split(" "));
        TABLE.put("c", CPP.split(" "));
        TABLE.put("css", CSS.split(" "));
        TABLE.put("sh", SH.split(" "));
        TABLE.put("sql", SQL.split(" "));
        TABLE.put("json", JSON.split(" "));
        // xml/html und md/markdown: bewusst keine Schluesselwoerter (Tags/Attribute/Md-Syntax
        // sind keine Woerter) – Strings/Kommentare/Zahlen werden trotzdem erkannt.
        TABLE.put("xml", new String[0]);
        TABLE.put("md", new String[0]);
    }

    /** Normalisiert einen Sprach-Alias auf die kanonische Tabelle; "" wenn unbekannt. */
    public static String canonical(String lang) {
        if (lang == null) return "";
        String l = lang.trim().toLowerCase(Locale.ROOT);
        switch (l) {
            case "java": return "java";
            case "kotlin": case "kt": return "kotlin";
            case "python": case "py": return "python";
            case "javascript": case "js": case "typescript": case "ts": return "js";
            case "c": case "cpp": case "c++": case "h": case "hpp": return "c";
            case "xml": case "html": case "xhtml": case "svg": return "xml";
            case "css": case "scss": case "less": return "css";
            case "sh": case "bash": case "shell": case "zsh": return "sh";
            case "sql": return "sql";
            case "json": return "json";
            case "md": case "markdown": return "md";
            default: return "";
        }
    }

    /** true, wenn die Sprache eine Keyword-Tabelle hat (auch leere wie xml/md zaehlen als bekannt). */
    public static boolean isKnownLanguage(String lang) { return TABLE.containsKey(canonical(lang)); }

    /** Schluesselwoerter der Sprache; unbekannt/leer = leeres Array (nie null). */
    public static String[] keywordsFor(String lang) {
        String[] kw = TABLE.get(canonical(lang));
        return kw == null ? new String[0] : kw;
    }

    /** Zeilen zaehlen (Null-sicher; "" = 0 Zeilen). */
    public static int countLines(String code) {
        if (code == null || code.isEmpty()) return 0;
        int lines = 1;
        for (int i = code.indexOf('\n'); i >= 0; i = code.indexOf('\n', i + 1)) lines++;
        return lines;
    }

    // =====================================================================================
    // Kommentar-Syntax je Sprache
    // =====================================================================================
    private static String[] lineCommentStarters(String canon) {
        switch (canon) {
            case "java": case "kotlin": case "js": case "c": case "css": return new String[]{"//"};
            case "python": case "sh": return new String[]{"#"};
            case "sql": return new String[]{"--"};
            case "json": case "md": return new String[0];
            default: return new String[]{"//", "#", "--"};   // unbekannte Sprache: alles probieren
        }
    }

    /** Blockkommentar {start,end}; null wenn die Sprache keine hat. */
    private static String[] blockComment(String canon) {
        switch (canon) {
            case "java": case "kotlin": case "js": case "c": case "css": case "sql": return new String[]{"/*", "*/"};
            case "xml": return new String[]{"<!--", "-->"};
            default: return canon.isEmpty() ? new String[]{"/*", "*/"} : null;
        }
    }

    // =====================================================================================
    // Tokenizer: ein Durchlauf, Zustandsmaschine (Kommentar/String außen, Rest nach Art)
    // =====================================================================================
    public static List<Token> tokenize(String code, String lang) {
        List<Token> out = new ArrayList<>();
        if (code == null || code.isEmpty()) return out;
        String canon = canonical(lang);
        Map<String, Boolean> keywords = null;        if (!canon.isEmpty()) {
            keywords = new HashMap<>();
            for (String k : TABLE.get(canon)) keywords.put(k, Boolean.TRUE);
        }
        String[] lineStarters = lineCommentStarters(canon);
        String[] block = blockComment(canon);

        int n = code.length();
        int i = 0;
        while (i < n) {
            char c = code.charAt(i);

            // Blockkommentar (/* ... */ bzw. <!-- ... -->)
            if (block != null && startsWith(code, i, block[0]) && boundaryBefore(code, i)) {
                int stop = indexOfNotEscaped(code, block[1], i + block[0].length());
                if (stop < 0) stop = n; else stop += block[1].length();
                out.add(new Token(i, stop, KIND_COMMENT));
                i = stop;
                continue;
            }
            // Einzeiliger Kommentar bis zum Zeilenende
            if (matchedAny(code, i, lineStarters) && boundaryBefore(code, i)) {
                int nl = code.indexOf('\n', i);
                int stop = nl < 0 ? n : nl;
                out.add(new Token(i, stop, KIND_COMMENT));
                i = stop;
                continue;
            }
            // String: "..." / '...' / `...`, \-Escape, endet spaetestens am Zeilenende
            if (c == '"' || c == '\'' || c == '`') {
                int j = i + 1;
                while (j < n) {
                    char d = code.charAt(j);
                    if (d == '\\' && j + 1 < n) { j += 2; continue; }
                    if (d == c) { j++; break; }
                    if (d == '\n') break;
                    j++;
                }
                out.add(new Token(i, j, KIND_STRING));
                i = j;
                continue;
            }
            // Zahl: dezimal (mit .-Dezimalteil), hex (0x...), Suffix f/l
            if (Character.isDigit(c)) {
                int j = scanNumber(code, i);
                out.add(new Token(i, j, KIND_NUMBER));
                i = j;
                continue;
            }
            // Identifier/Schluesselwort – der ganze Wort-Token muss exakt passen (Wortgrenze)
            if (Character.isLetter(c) || c == '_' || c == '$') {
                int j = i + 1;
                while (j < n && isIdentChar(code.charAt(j))) j++;
                if (keywords != null && isKeywordMatch(canon, keywords, code.substring(i, j))) {
                    out.add(new Token(i, j, KIND_KEYWORD));
                }
                i = j;
                continue;
            }
            i++;
        }
        return out;
    }

    private static int scanNumber(String code, int i) {
        int n = code.length();
        int j = i;
        if (code.charAt(i) == '0' && i + 1 < n && (code.charAt(i + 1) == 'x' || code.charAt(i + 1) == 'X')) {
            j = i + 2;
            while (j < n && isHex(code.charAt(j))) j++;
        } else {
            while (j < n) {
                char d = code.charAt(j);
                if (Character.isDigit(d)) { j++; continue; }
                if (d == '.' && j + 1 < n && Character.isDigit(code.charAt(j + 1))) { j += 2; continue; }
                break;
            }
        }
        // Suffixe (123f, 42L) – nur direkt an die Ziffern anschließend
        while (j < n && "fFlLdD".indexOf(code.charAt(j)) >= 0) j++;
        return j;
    }

    private static boolean isKeywordMatch(String canon, Map<String, Boolean> keywords, String word) {
        if (keywords.containsKey(word)) return true;
        // SQL ist ueblicherweise groºgeschrieben – dort keywords case-insensitive matchen
        return "sql".equals(canon) && keywords.containsKey(word.toLowerCase(Locale.ROOT));
    }

    private static boolean isIdentChar(char c) { return Character.isLetterOrDigit(c) || c == '_' || c == '$'; }
    private static boolean isHex(char c) { return Character.isDigit(c) || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F'); }

    /** Kommentar-Start nur, wenn das Zeichen davor kein Wortzeichen ist (Wortgrenze, z.B. "a#b" ist kein Kommentar). */
    private static boolean boundaryBefore(String code, int i) {
        if (i == 0) return true;
        return !isIdentChar(code.charAt(i - 1));
    }

    private static boolean startsWith(String code, int i, String marker) {
        if (i + marker.length() > code.length()) return false;
        return code.regionMatches(i, marker, 0, marker.length());
    }

    private static boolean matchedAny(String code, int i, String[] markers) {
        for (String m : markers) if (startsWith(code, i, m)) return true;
        return false;
    }

    /** Index eines Markers ab from (nicht Escape-empfindlich – Blockkommentare haben kein \-Escaping); -1 wenn fehlend. */
    private static int indexOfNotEscaped(String code, String marker, int from) {
        return code.indexOf(marker, from);
    }
}
