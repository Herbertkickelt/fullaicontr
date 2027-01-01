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
        if (result.size() < boundedLimit) result.add(0, path);
        return result;
    }
}
