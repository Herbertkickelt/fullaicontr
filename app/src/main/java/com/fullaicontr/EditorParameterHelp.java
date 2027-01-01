package com.fullaicontr;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Conservative parameter hint lookup for calls near the caret. */
final class EditorParameterHelp {
    private static final Pattern CALL = Pattern.compile(
            "([A-Za-z_$][\\w$]*)\\s*(\\([^;{}]*)$");
    private static final Pattern DECLARATION = Pattern.compile(
            "(?m)^\\s*(?:(?:public|protected|private|static|final|abstract|synchronized|native)"
                    + "\\s+)*[^;{}]*\\b([A-Za-z_$][\\w$]*)\\s*\\(([^)]*)\\)\\s*(?:throws[^\\{]*)?\\{?");

    private EditorParameterHelp() { }

    static String lookup(String source, int cursor) {
        String text = source == null ? "" : source;
        int position = Math.max(0, Math.min(cursor, text.length()));
        int lineStart = text.lastIndexOf('\n', position - 1) + 1;
        String beforeCursor = text.substring(lineStart, position);
        Matcher call = CALL.matcher(beforeCursor);
        if (!call.find()) return "";
        String name = call.group(1);
        String arguments = call.group(2);
        int open = arguments.indexOf('(');
        int commaDepth = 0, commas = 0;
        for (int i = open + 1; i < arguments.length(); i++) {
            char c = arguments.charAt(i);
            if (c == '(' || c == '[' || c == '{') commaDepth++;
            else if (c == ')' || c == ']' || c == '}') commaDepth--;
            else if (c == ',' && commaDepth == 0) commas++;
        }
        Matcher declaration = DECLARATION.matcher(text);
        while (declaration.find()) {
            if (!name.equals(declaration.group(1))) continue;
            String rawParameters = declaration.group(2).trim();
            if (rawParameters.isEmpty()) return name + "()\nAktive Parameter: keine";
            String[] parameters = rawParameters.split(",");
            int active = Math.min(commas, parameters.length - 1);
            StringBuilder out = new StringBuilder(name).append("(").append(rawParameters).append(")");
            out.append("\nAktiver Parameter ").append(active + 1).append("/").append(parameters.length)
                    .append(": ").append(parameters[active].trim());
            return out.toString();
        }
        return name + "(…)\nKeine lokale Signatur gefunden.";
    }

    static List<String> parameterNames(String source, String method) {
        List<String> out = new ArrayList<>();
        if (source == null || method == null || method.isEmpty()) return out;
        Matcher declaration = DECLARATION.matcher(source);
        while (declaration.find()) {
            if (!method.equals(declaration.group(1))) continue;
            String raw = declaration.group(2).trim();
            if (!raw.isEmpty()) {
                for (String parameter : raw.split(",")) out.add(parameter.trim());
            }
            break;
        }
        return out;
    }
}
