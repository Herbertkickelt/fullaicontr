package com.fullaicontr;

/** Pure line-number helpers shared by the editor UI and JVM tests. */
final class EditorLineNumbers {
    private EditorLineNumbers() { }

    static int lineCount(String text) {
        int lines = 1;
        if (text == null) return lines;
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) == '\n') lines++;
        }
        return lines;
    }

    static String gutterText(String text) {
        int lines = lineCount(text);
        StringBuilder numbers = new StringBuilder(lines * 3);
        for (int line = 1; line <= lines; line++) {
            if (line > 1) numbers.append('\n');
            numbers.append(line);
        }
        return numbers.toString();
    }

    /** Returns the zero-based character offset of a one-based line, or -1 if out of range. */
    static int offsetForLine(String text, int requestedLine) {
        if (requestedLine < 1) return -1;
        String value = text == null ? "" : text;
        int line = 1;
        for (int i = 0; i < value.length(); i++) {
            if (line == requestedLine) return i;
            if (value.charAt(i) == '\n') line++;
        }
        return line == requestedLine ? value.length() : -1;
    }
}
