package com.fullaicontr;

import java.util.ArrayList;
import java.util.List;

/** Ordered, duplicate-free recent-file history for the editor tab picker. */
final class EditorRecentFiles {
    private EditorRecentFiles() { }

    static List<String> add(List<String> history, String path, int limit) {
        List<String> result = new ArrayList<>();
        if (limit <= 0) return result;
        if (path != null && !path.trim().isEmpty()) result.add(path);
        if (history != null) {
            for (String item : history) {
                if (item == null || item.trim().isEmpty() || result.contains(item)) continue;
                if (result.size() >= limit) break;
                result.add(item);
            }
        }
        return result;
    }
}
