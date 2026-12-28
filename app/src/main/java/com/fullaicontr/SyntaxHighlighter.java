package com.fullaicontr;

import android.text.Spannable;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;

import java.util.List;

/**
 * Einfaches Syntax-Highlighting (DESIGN.md §10): mappt die reinen Token-Bereiche aus
 * {@link HighlightRules} (JVM-testbar) auf Farbspans. Läuft synchron, keine Exceptions
 * nach außen: null/leer = leeres Spannable, > {@link HighlightRules#MAX_LINES} Zeilen = plain.
 */
public final class SyntaxHighlighter {

    /** Farben – gespiegelt in res/values/colors.xml (syntaxKeyword/syntaxString/syntaxComment/syntaxNumber). */
    public static final int COLOR_KEYWORD = 0xFFCC7832;
    public static final int COLOR_STRING  = 0xFF6A8759;
    public static final int COLOR_COMMENT = 0xFF808080;
    public static final int COLOR_NUMBER  = 0xFF6897BB;

    /** Diff-Zeilenfarben (+ grün, − rot, @@ grau) – auch für die Tool-Karten (ChatAdapter). */
    public static final int COLOR_DIFF_ADD  = 0xFF6A8759;
    public static final int COLOR_DIFF_DEL  = 0xFFBC3F3C;
    public static final int COLOR_DIFF_HUNK = 0xFF808080;

    private SyntaxHighlighter() {}

    /** Hebt Code hervor; null-sicher (liefert leeres Spannable), unbekannte Sprache = nur Strings/Kommentare/Zahlen. */
    public static Spannable highlight(String code, String lang) {
        if (code == null || code.isEmpty()) return new SpannableString("");
        // Cap: sehr große Codeblöcke ohne Highlighting rendern (Performance)
        if (HighlightRules.countLines(code) > HighlightRules.MAX_LINES) return new SpannableString(code);
        SpannableString sp = new SpannableString(code);
        try {
            List<HighlightRules.Token> tokens = HighlightRules.tokenize(code, lang);
            for (HighlightRules.Token t : tokens) {
                int color = colorFor(t.kind);
                if (color != 0 && t.end > t.start) {
                    sp.setSpan(new ForegroundColorSpan(color), t.start, t.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
            }
        } catch (Exception ignored) {
            return new SpannableString(code);   // nie crashen – plain ist immer ein akzeptables Ergebnis
        }
        return sp;
    }

    private static int colorFor(int kind) {
        switch (kind) {
            case HighlightRules.KIND_KEYWORD: return COLOR_KEYWORD;
            case HighlightRules.KIND_STRING:  return COLOR_STRING;
            case HighlightRules.KIND_COMMENT: return COLOR_COMMENT;
            case HighlightRules.KIND_NUMBER:  return COLOR_NUMBER;
            default: return 0;   // plain: keine Span
        }
    }
}
