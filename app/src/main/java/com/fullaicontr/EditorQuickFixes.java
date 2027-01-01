package com.fullaicontr;

/** Small, deterministic editor fixes that never infer or rewrite source semantics. */
final class EditorQuickFixes {
    private EditorQuickFixes() { }

    static Fix removeTrailingWhitespace(String source, int cursor) {
        String text = source == null ? "" : source;
        int position = Math.max(0, Math.min(cursor, text.length()));
        int lineStart = text.lastIndexOf('\n', Math.max(0, position - 1)) + 1;
        int lineEnd = text.indexOf('\n', position);
        if (lineEnd < 0) lineEnd = text.length();
        int contentEnd = lineEnd;
        while (contentEnd > lineStart
                && (text.charAt(contentEnd - 1) == ' ' || text.charAt(contentEnd - 1) == '\t')) {
            contentEnd--;
        }
        if (contentEnd == lineEnd) return null;
        String fixed = text.substring(0, contentEnd) + text.substring(lineEnd);
        int fixedCursor = Math.min(position, contentEnd);
        return new Fix(fixed, fixedCursor);
    }

    static final class Fix {
        final String text;
        final int cursor;
        Fix(String text, int cursor) {
            this.text = text;
            this.cursor = cursor;
        }
    }
}
