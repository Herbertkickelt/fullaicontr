package com.fullaicontr;

/** Applies one literal replacement to every non-overlapping occurrence in a buffer. */
final class EditorMultiEdit {
    private EditorMultiEdit() { }

    static int countOccurrences(String text, String target) {
        if (text == null || target == null || target.isEmpty()) return 0;
        int count = 0;
        int from = 0;
        while (true) {
            int found = text.indexOf(target, from);
            if (found < 0) return count;
            count++;
            from = found + target.length();
        }
    }

    static Result replaceAll(String text, String target, String replacement) {
        String source = text == null ? "" : text;
        if (target == null || target.isEmpty())
            return new Result(source, 0, 0);
        String value = replacement == null ? "" : replacement;
        StringBuilder output = new StringBuilder(source.length());
        int from = 0;
        int count = 0;
        int cursor = 0;
        while (true) {
            int found = source.indexOf(target, from);
            if (found < 0) {
                output.append(source, from, source.length());
                break;
            }
            output.append(source, from, found).append(value);
            if (count == 0) cursor = output.length();
            count++;
            from = found + target.length();
        }
        return new Result(count == 0 ? source : output.toString(), count, cursor);
    }

    static final class Result {
        final String text;
        final int replacements;
        final int cursor;
        Result(String text, int replacements, int cursor) {
            this.text = text;
            this.replacements = replacements;
            this.cursor = cursor;
        }
    }
}
