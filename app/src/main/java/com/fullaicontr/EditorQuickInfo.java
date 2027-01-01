package com.fullaicontr;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Conservative local documentation and signature lookup for the identifier at the caret. */
final class EditorQuickInfo {
    private static final Pattern IDENTIFIER = Pattern.compile("[A-Za-z_$][\\w$]*");
    private static final Pattern SIGNATURE = Pattern.compile(
            "(?m)^\\s*(?:(?:public|protected|private|static|final|abstract|synchronized|native|default)"
                    + "\\s+)*(?:[\\w$?.<>\\[\\],]+\\s+)+"
                    + "([A-Za-z_$][\\w$]*)\\s*\\([^;{}]*\\)\\s*(?:throws\\s+[\\w$., ]+)?\\s*\\{?");

    private EditorQuickInfo() { }

    static String identifierAt(String source, int cursor) {
        String text = source == null ? "" : source;
        int position = Math.max(0, Math.min(cursor, text.length()));
        int start = position;
        int end = position;
        if (start == text.length() || start >= 0 && start < text.length()
                && !Character.isJavaIdentifierPart(text.charAt(start))) start--;
        while (start >= 0 && Character.isJavaIdentifierPart(text.charAt(start))) start--;
        while (end < text.length() && Character.isJavaIdentifierPart(text.charAt(end))) end++;
        if (start + 1 >= end) return "";
        String identifier = text.substring(start + 1, end);
        Matcher matcher = IDENTIFIER.matcher(identifier);
        return matcher.matches() ? identifier : "";
    }

    static String lookup(String source, int cursor, String symbol) {
        String text = source == null ? "" : source;
        String name = symbol == null || symbol.isEmpty() ? identifierAt(text, cursor) : symbol;
        if (name.isEmpty()) return "";
        String[] lines = text.split("\\n", -1);
        String signature = "";
        String documentation = "";
        int declarationLine = findDeclaration(lines, name);
        if (declarationLine >= 0) {
            signature = lines[declarationLine].trim();
            int commentStart = declarationLine - 1;
            while (commentStart >= 0 && lines[commentStart].trim().isEmpty()) commentStart--;
            if (commentStart >= 0 && lines[commentStart].trim().endsWith("*/")) {
                int begin = commentStart;
                while (begin >= 0 && !lines[begin].contains("/**")) begin--;
                if (begin >= 0) {
                    StringBuilder doc = new StringBuilder();
                    for (int i = begin; i <= commentStart; i++) {
                        if (doc.length() > 0) doc.append('\n');
                        doc.append(lines[i].trim().replaceFirst("^\\* ?", ""));
                    }
                    documentation = doc.toString();
                }
            }
        }
        if (signature.isEmpty()) return "Symbol: " + name + "\nKeine lokale Deklaration gefunden.";
        return (documentation.isEmpty() ? "" : documentation + "\n\n")
                + signature;
    }

    private static int findDeclaration(String[] lines, String symbol) {
        Pattern declaration = Pattern.compile(
                "(?<![\\w$])" + Pattern.quote(symbol) + "\\s*\\([^;{}]*\\)\\s*(?:throws\\s+[\\w$., ]+)?\\s*\\{?");
        for (int i = 0; i < lines.length; i++) {
            if (SIGNATURE.matcher(lines[i]).find() && declaration.matcher(lines[i]).find()) return i;
        }
        for (int i = 0; i < lines.length; i++) {
            if (lines[i].matches(".*\\b(class|interface|enum|record)\\s+"
                    + Pattern.quote(symbol) + "\\b.*")) return i;
        }
        return -1;
    }
}
