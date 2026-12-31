package com.fullaicontr;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/** Local source breakpoints. They are persisted per project and expose Android hosts to external debuggers. */
public final class BreakpointManager {
    private final SharedPreferences prefs;

    public BreakpointManager(Context context) {
        prefs = context.getSharedPreferences("fullaicontr_breakpoints", Context.MODE_PRIVATE);
    }

    private static String key(String project, String path) {
        return (project == null ? "" : project) + "|" + (path == null ? "" : path);
    }

    public List<Integer> lines(String project, String path) {
        String raw = prefs.getString(key(project, path), "");
        TreeSet<Integer> lines = new TreeSet<>();
        if (raw.isEmpty()) return Collections.emptyList();
        for (String value : raw.split(",")) {
            try {
                int line = Integer.parseInt(value);
                if (line > 0) lines.add(line);
            } catch (NumberFormatException ignored) { }
        }
        return new ArrayList<>(lines);
    }

    public boolean toggle(String project, String path, int line) {
        TreeSet<Integer> lines = new TreeSet<>(lines(project, path));
        boolean enabled = lines.add(line);
        if (!enabled) lines.remove(line);
        StringBuilder raw = new StringBuilder();
        for (Integer value : lines) {
            if (raw.length() > 0) raw.append(',');
            raw.append(value);
        }
        prefs.edit().putString(key(project, path), raw.toString()).commit();
        return enabled;
    }

    public int count(String project) {
        int count = 0;
        String prefix = (project == null ? "" : project) + "|";
        for (Map.Entry<String, ?> entry : prefs.getAll().entrySet()) {
            String key = String.valueOf(entry.getKey());
            if (key.startsWith(prefix) && entry.getValue() instanceof String) {
                String lines = (String) entry.getValue();
                if (!lines.isEmpty()) count += lines.split(",").length;
            }
        }
        return count;
    }
}
