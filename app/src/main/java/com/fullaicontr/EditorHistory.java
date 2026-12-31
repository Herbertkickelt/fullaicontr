package com.fullaicontr;

import java.util.ArrayList;
import java.util.List;

/** Bounded snapshot history for one editor buffer. */
final class EditorHistory {
    private static final int MAX_STATES = 50;
    private static final int MAX_RETAINED_CHARS = 200_000;

    private final List<String> states = new ArrayList<>();
    private int cursor;
    private int retainedChars;

    EditorHistory(String initial) {
        String text = initial == null ? "" : initial;
        states.add(text);
        retainedChars = text.length();
    }

    void record(String text) {
        if (text == null) text = "";
        if (text.equals(states.get(cursor))) return;

        while (states.size() > cursor + 1)
            retainedChars -= states.remove(states.size() - 1).length();

        if (text.length() > MAX_RETAINED_CHARS) {
            reset(text);
            return;
        }
        while (states.size() >= MAX_STATES
                || (long) retainedChars + text.length() > MAX_RETAINED_CHARS) {
            if (states.size() <= 1) {
                reset(text);
                return;
            }
            retainedChars -= states.remove(0).length();
            cursor--;
        }
        states.add(text);
        retainedChars += text.length();
        cursor = states.size() - 1;
    }

    boolean canUndo() { return cursor > 0; }
    boolean canRedo() { return cursor + 1 < states.size(); }

    String undo() {
        if (canUndo()) cursor--;
        return states.get(cursor);
    }

    String redo() {
        if (canRedo()) cursor++;
        return states.get(cursor);
    }

    private void reset(String text) {
        states.clear();
        states.add(text);
        retainedChars = text.length();
        cursor = 0;
    }
}
