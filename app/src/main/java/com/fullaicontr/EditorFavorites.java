package com.fullaicontr;

import java.util.ArrayList;
import java.util.List;

/** Bounded, duplicate-free favorites list for project-local editor paths. */
final class EditorFavorites {
    private EditorFavorites() { }

    static List<String> toggle(List<String> favorites, String path, int limit) {
        List<String> result = new ArrayList<>();
        int boundedLimit = Math.max(0, limit);
        if (favorites != null && boundedLimit > 0) {
            for (String favorite : favorites) {
                if (favorite != null && !favorite.trim().isEmpty() && !result.contains(favorite))
                    result.add(favorite);
                if (result.size() >= boundedLimit) break;
            }
        }
        if (path == null || path.trim().isEmpty()) return result;
        if (result.remove(path)) return result;
        if (boundedLimit == 0) return result;
        result.add(0, path);
        while (result.size() > boundedLimit) result.remove(result.size() - 1);
        return result;
    }
}
