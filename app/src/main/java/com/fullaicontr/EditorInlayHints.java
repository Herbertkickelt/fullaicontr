package com.fullaicontr;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Bounded local inlay hints for Java-style declarations and call parameter names. */
final class EditorInlayHints {
    private static final int MAX_HINTS = 100;
    private static final Pattern DECLARATION = Pattern.compile(
            "(?m)^\\s*(?:(?:public|protected|private|static|final|abstract)\\s+)*"
                    + "(?:[A-Za-z_$][\\w$?.<>\\[\\]]*)\\s+"
                    + "([A-Za-z_$][\\w$]*)\\s*=\\s*([^;\\n]+);");
    private static final Pattern CALL_PARAMETER = Pattern.compile(
            "(\\b[A-Za-z_$][\\w$]*)\\s*\\(([^;{}\\n]*)\\)");

    private EditorInlayHints() { }

    static final class Hint {
        final int line;
        final String text;
        Hint(int line, String text) { this.line = line; this.text = text; }
    }

    static List<Hint> hints(String source) {
        String text = source == null ? "" : source;
        if (text.length() > 1_000_000) text = text.substring(0, 1_000_000);
        List<Hint> out = new ArrayList<>();
        Matcher declaration = DECLARATION.matcher(text);
        while (declaration.find() && out.size() < MAX_HINTS) {
            int line = lineAt(text, declaration.start()) + 1;
            String name = declaration.group(1);
            String value = declaration.group(2).trim();
            if (value.length() <= 32)
                out.add(new Hint(line, " ↦ " + name));
        }
        Matcher call = CALL_PARAMETER.matcher(text);
        while (call.find() && out.size() < MAX_HINTS) {
            String method = call.group(1);
            List<String> parameters = EditorParameterHelp.parameterNames(text, method);
            if (parameters.isEmpty()) continue;
            int line = lineAt(text, call.start()) + 1;
            out.add(new Hint(line, " · " + method + ": " + parameters.get(0)));
        }
        Collections.sort(out, (a, b) -> Integer.compare(a.line, b.line));
        return out;
    }

    private static int lineAt(String text, int position) {
        int line = 0;
        for (int i = 0; i < position && i < text.length(); i++)
            if (text.charAt(i) == '\n') line++;
        return line;
    }
}
