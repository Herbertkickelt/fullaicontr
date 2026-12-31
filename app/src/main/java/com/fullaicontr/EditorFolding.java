package com.fullaicontr;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/** Heuristic brace-based folding for source text; ignores braces in common comments and strings. */
final class EditorFolding {
    private EditorFolding() { }

    static final class FoldRange {
        final int open;
        final int close;
        final int hiddenLines;
        FoldRange(int open, int close, int hiddenLines) {
            this.open = open;
            this.close = close;
            this.hiddenLines = hiddenLines;
        }
    }

    static FoldRange findRange(String text, int cursor) {
        if (text == null || text.isEmpty()) return null;
        List<FoldRange> ranges = ranges(text);
        FoldRange best = null;
        int position = Math.max(0, Math.min(cursor, text.length()));
        for (FoldRange range : ranges) {
            boolean containsCursor = position >= range.open && position <= range.close;
            boolean sameLineAhead = position < range.open
                    && lineStart(text, position) == lineStart(text, range.open);
            if ((containsCursor || sameLineAhead)
                    && (best == null || range.close - range.open < best.close - best.open))
                best = range;
        }
        return best;
    }

    static String collapse(String text, FoldRange range) {
        if (text == null || range == null || range.open < 0 || range.close >= text.length()
                || range.open >= range.close || text.charAt(range.open) != '{'
                || text.charAt(range.close) != '}') return text;
        return text.substring(0, range.open + 1) + " … " + range.hiddenLines
                + " Zeilen gefaltet … " + text.substring(range.close);
    }

    private static List<FoldRange> ranges(String text) {
        List<FoldRange> result = new ArrayList<>();
        Deque<Integer> opens = new ArrayDeque<>();
        int state = 0;
        boolean escaped = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            char next = i + 1 < text.length() ? text.charAt(i + 1) : '\0';
            if (state == 1) {
                if (c == '\n') state = 0;
                continue;
            }
            if (state == 2) {
                if (c == '*' && next == '/') { state = 0; i++; }
                continue;
            }
            if (state == 3 || state == 4 || state == 5) {
                if (escaped) escaped = false;
                else if (c == '\\') escaped = true;
                else if ((state == 3 && c == '"') || (state == 4 && c == '\'')
                        || (state == 5 && c == '`')) state = 0;
                continue;
            }
            if (c == '/' && next == '/') { state = 1; i++; continue; }
            if (c == '/' && next == '*') { state = 2; i++; continue; }
            if (c == '"') { state = 3; continue; }
            if (c == '\'') { state = 4; continue; }
            if (c == '`') { state = 5; continue; }
            if (c == '{') opens.push(i);
            else if (c == '}' && !opens.isEmpty()) {
                int open = opens.pop();
                int hiddenLines = countNewlines(text, open + 1, i);
                if (hiddenLines > 0) result.add(new FoldRange(open, i, hiddenLines));
            }
        }
        return result;
    }

    private static int lineStart(String text, int position) {
        int newline = text.lastIndexOf('\n', Math.max(0, position - 1));
        return newline + 1;
    }

    private static int countNewlines(String text, int start, int end) {
        int count = 0;
        for (int i = start; i < end; i++) if (text.charAt(i) == '\n') count++;
        return count;
    }
}
