package com.fullaicontr;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Expands simple numbered snippet placeholders into editor text and tab stops. */
final class EditorSnippets {
    private static final Pattern PLACEHOLDER = Pattern.compile("\\$\\{([0-9]+)(?::([^}]*))?}");

    private EditorSnippets() { }

    static Insertion insert(String source, int selectionStart, int selectionEnd, String template) {
        String text = source == null ? "" : source;
        int start = clamp(selectionStart, text.length());
        int end = clamp(selectionEnd, text.length());
        if (start > end) {
            int swap = start;
            start = end;
            end = swap;
        }

        Expansion expansion = expand(template);
        String result = text.substring(0, start) + expansion.text + text.substring(end);
        List<Stop> stops = new ArrayList<>();
        for (Stop stop : expansion.stops) {
            stops.add(new Stop(start + stop.start, start + stop.end));
        }
        return new Insertion(result, stops,
                stops.isEmpty() ? start + expansion.text.length() : stops.get(0).start);
    }

    private static Expansion expand(String template) {
        String source = template == null ? "" : template;
        StringBuilder text = new StringBuilder();
        List<Stop> stops = new ArrayList<>();
        Matcher matcher = PLACEHOLDER.matcher(source);
        int previous = 0;
        while (matcher.find()) {
            text.append(source, previous, matcher.start());
            int start = text.length();
            String value = matcher.group(2);
            if (value != null) text.append(value);
            stops.add(new Stop(start, text.length(), Integer.parseInt(matcher.group(1))));
            previous = matcher.end();
        }
        text.append(source.substring(previous));
        Collections.sort(stops, Comparator.comparingInt(stop -> stop.order));
        return new Expansion(text.toString(), stops);
    }

    private static int clamp(int value, int length) {
        return Math.max(0, Math.min(value, length));
    }

    static final class Stop {
        int start;
        int end;
        final int order;
        Stop(int start, int end) { this(start, end, 0); }
        Stop(int start, int end, int order) {
            this.start = start;
            this.end = end;
            this.order = order;
        }
    }

    static final class Insertion {
        final String text;
        final List<Stop> stops;
        final int cursor;
        Insertion(String text, List<Stop> stops, int cursor) {
            this.text = text;
            this.stops = stops;
            this.cursor = cursor;
        }
    }

    private static final class Expansion {
        final String text;
        final List<Stop> stops;
        Expansion(String text, List<Stop> stops) {
            this.text = text;
            this.stops = stops;
        }
    }
}
