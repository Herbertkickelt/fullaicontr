package com.fullaicontr;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** Parses per-run environment input without evaluating it as a shell expression. */
public final class RunEnvironment {
    private static final int MAX_INPUT_CHARS = 16 * 1024;
    private static final int MAX_VARIABLES = 32;
    private static final int MAX_VALUE_CHARS = 4096;

    private RunEnvironment() { }

    public static Map<String, String> parseLines(String input) {
        String text = input == null ? "" : input;
        if (text.length() > MAX_INPUT_CHARS)
            throw new IllegalArgumentException("Umgebungsvariablen-Eingabe ist zu groß");

        Map<String, String> result = new LinkedHashMap<>();
        for (String line : text.split("\\r\\n|\\n|\\r", -1)) {
            if (line.trim().isEmpty()) continue;
            int equals = line.indexOf('=');
            if (equals <= 0) throw new IllegalArgumentException("Erwartet wird NAME=Wert pro Zeile");
            String name = line.substring(0, equals);
            String value = line.substring(equals + 1);
            if (!name.matches("[A-Za-z_][A-Za-z0-9_]*"))
                throw new IllegalArgumentException("Ungültiger Variablenname: " + name);
            if (value.length() > MAX_VALUE_CHARS || containsControlCharacter(value))
                throw new IllegalArgumentException("Ungültiger oder zu langer Wert für " + name);
            if (result.containsKey(name))
                throw new IllegalArgumentException("Variable doppelt angegeben: " + name);
            if (result.size() >= MAX_VARIABLES)
                throw new IllegalArgumentException("Maximal " + MAX_VARIABLES + " Variablen pro Lauf");
            result.put(name, value);
        }
        return Collections.unmodifiableMap(result);
    }

    private static boolean containsControlCharacter(String value) {
        for (int i = 0; i < value.length(); i++) {
            if (Character.isISOControl(value.charAt(i))) return true;
        }
        return false;
    }
}
