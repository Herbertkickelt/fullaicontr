package com.fullaicontr;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Bounded identifier completion from currently open editor buffers. */
final class EditorCompletion {
    private static final int MAX_SOURCE_CHARS = 1_000_000;

    private EditorCompletion() { }

    static final class Result {
        final String text;
        final int cursor;
        Result(String text, int cursor) {
            this.text = text;
            this.cursor = cursor;
        }
    }

    static List<String> suggestions(List<String> sources, String text, int cursor, int maxResults) {
        String current = text == null ? "" : text;
        int position = Math.max(0, Math.min(cursor, current.length()));
        int prefixStart = position;
        while (prefixStart > 0 && Character.isJavaIdentifierPart(current.charAt(prefixStart - 1)))
            prefixStart--;
        if (prefixStart == position
                || !Character.isJavaIdentifierStart(current.charAt(prefixStart))) return Collections.emptyList();
        String prefix = current.substring(prefixStart, position);

        Set<String> matches = new HashSet<>();
        int remaining = MAX_SOURCE_CHARS;
        if (sources != null) {
            for (String source : sources) {
                if (source == null || remaining <= 0) continue;
                int length = Math.min(source.length(), remaining);
                collect(source, length, prefix, matches);
                remaining -= length;
            }
        }
        matches.remove(prefix);
        List<String> result = new ArrayList<>(matches);
        result.sort(Comparator.comparing((String word) -> word.toLowerCase(java.util.Locale.ROOT))
                .thenComparing(Comparator.naturalOrder()));
        int limit = Math.max(0, Math.min(maxResults, 100));
        if (result.size() > limit) return new ArrayList<>(result.subList(0, limit));
        return result;
    }

    static Result complete(String text, int cursor, String replacement) {
        String source = text == null ? "" : text;
        String value = replacement == null ? "" : replacement;
        int position = Math.max(0, Math.min(cursor, source.length()));
        int start = position;
        while (start > 0 && Character.isJavaIdentifierPart(source.charAt(start - 1))) start--;
        if (start == position || !Character.isJavaIdentifierStart(source.charAt(start)))
            return new Result(source, position);
        String result = source.substring(0, start) + value + source.substring(position);
        return new Result(result, start + value.length());
    }

    private static void collect(String source, int length, String prefix, Set<String> matches) {
        int i = 0;
        while (i < length) {
            if (!Character.isJavaIdentifierStart(source.charAt(i))) { i++; continue; }
            int start = i++;
            while (i < length && Character.isJavaIdentifierPart(source.charAt(i))) i++;
            if (i - start > prefix.length() && source.regionMatches(start, prefix, 0, prefix.length()))
                matches.add(source.substring(start, i));
        }
    }
}
