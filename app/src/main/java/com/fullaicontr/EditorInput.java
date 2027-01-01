package com.fullaicontr;

/** Pure text-edit operations used by editor hardware-key bindings. */
final class EditorInput {
    private EditorInput() { }

    static Edit insertIndent(String text, int selectionStart, int selectionEnd, int spaces) {
        String source = text == null ? "" : text;
        int start = clamp(selectionStart, source.length());
        int end = clamp(selectionEnd, source.length());
        if (start > end) {
            int swap = start;
            start = end;
            end = swap;
        }
        String indent = repeat(' ', Math.max(1, Math.min(spaces, 16)));
        String result = source.substring(0, start) + indent + source.substring(end);
        return new Edit(result, start + indent.length());
    }

    static Edit insertIndent(String text, int selectionStart, int selectionEnd,
                             int size, boolean useSpaces) {
        if (useSpaces) return insertIndent(text, selectionStart, selectionEnd, size);
        String source = text == null ? "" : text;
        int start = clamp(selectionStart, source.length());
        int end = clamp(selectionEnd, source.length());
        if (start > end) {
            int swap = start;
            start = end;
            end = swap;
        }
        String indent = "\t";
        String result = source.substring(0, start) + indent + source.substring(end);
        return new Edit(result, start + indent.length());
    }

    static Edit insertNewlineWithIndent(String text, int selectionStart, int selectionEnd) {
        String source = text == null ? "" : text;
        int start = clamp(selectionStart, source.length());
        int end = clamp(selectionEnd, source.length());
        if (start > end) {
            int swap = start;
            start = end;
            end = swap;
        }
        int lineStart = source.lastIndexOf('\n', Math.max(0, start - 1)) + 1;
        int indentEnd = lineStart;
        while (indentEnd < source.length()
                && (source.charAt(indentEnd) == ' ' || source.charAt(indentEnd) == '\t')) indentEnd++;
        String indent = source.substring(lineStart, indentEnd);
        String insertion = "\n" + indent;
        String result = source.substring(0, start) + insertion + source.substring(end);
        return new Edit(result, start + insertion.length());
    }

    private static int clamp(int value, int length) {
        return Math.max(0, Math.min(value, length));
    }

    private static String repeat(char value, int count) {
        char[] chars = new char[count];
        java.util.Arrays.fill(chars, value);
        return new String(chars);
    }

    static final class Edit {
        final String text;
        final int cursor;
        Edit(String text, int cursor) {
            this.text = text;
            this.cursor = cursor;
        }
    }
}
