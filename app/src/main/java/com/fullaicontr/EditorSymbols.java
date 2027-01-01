package com.fullaicontr;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Lightweight line-based outline for common Java type and method declarations. */
final class EditorSymbols {
    private static final Pattern TYPE = Pattern.compile(
            "^(?:(?:public|protected|private|abstract|final|static|sealed|non-sealed|strictfp)\\s+)*"
                    + "(class|interface|enum|record)\\s+([A-Za-z_$][\\w$]*).*");
    private static final Pattern METHOD = Pattern.compile(
            "^(?:(?:public|protected|private|static|final|abstract|synchronized|native|default|strictfp)"
                    + "\\s+)*(?:[\\w$?.<>\\[\\],]+\\s+)+([A-Za-z_$][\\w$]*)\\s*"
                    + "\\([^;{}]*\\)\\s*(?:throws\\s+[\\w$., ]+)?\\s*\\{.*");

    private EditorSymbols() { }

    static List<Symbol> find(String source) {
        String text = source == null ? "" : source;
        List<Symbol> symbols = new ArrayList<>();
        int line = 1;
        int start = 0;
        while (start <= text.length()) {
            int end = text.indexOf('\n', start);
            if (end < 0) end = text.length();
            String declaration = text.substring(start, end).trim();
            Matcher type = TYPE.matcher(declaration);
            if (type.matches()) {
                symbols.add(new Symbol(type.group(1), type.group(2), line, start));
            } else {
                Matcher method = METHOD.matcher(declaration);
                if (method.matches()) {
                    symbols.add(new Symbol("method", method.group(1), line, start));
                }
            }
            if (end == text.length()) break;
            start = end + 1;
            line++;
        }
        return symbols;
    }

    static final class Symbol {
        final String kind;
        final String name;
        final int line;
        final int offset;
        Symbol(String kind, String name, int line, int offset) {
            this.kind = kind;
            this.name = name;
            this.line = line;
            this.offset = offset;
        }

        String label() {
            return "Zeile " + line + " · " + kind + " " + name;
        }
    }
}
