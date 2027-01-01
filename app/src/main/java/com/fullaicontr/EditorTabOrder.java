package com.fullaicontr;

import java.util.List;

/** Reorders an editor's in-memory tab buffers without changing the open documents. */
final class EditorTabOrder {
    private EditorTabOrder() { }

    static <T> boolean move(List<T> tabs, int from, int to) {
        if (tabs == null || from < 0 || from >= tabs.size() || to < 0 || to >= tabs.size())
            return false;
        if (from == to) return false;
        T tab = tabs.remove(from);
        tabs.add(to, tab);
        return true;
    }

    static int movedIndex(int index, int from, int to) {
        if (index == from) return to;
        if (from < to && index > from && index <= to) return index - 1;
        if (to < from && index >= to && index < from) return index + 1;
        return index;
    }
}
