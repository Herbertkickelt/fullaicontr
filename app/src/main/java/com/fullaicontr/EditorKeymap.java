package com.fullaicontr;

/** Small configurable portion of the editor keymap shared by its shortcut handlers. */
final class EditorKeymap {
    private EditorKeymap() { }

    static String normalizeModifier(String modifier) {
        return "meta".equalsIgnoreCase(modifier) ? "meta" : "ctrl";
    }

    static boolean isPrimaryModifierPressed(boolean controlPressed, boolean metaPressed,
                                            String modifier) {
        return "meta".equals(normalizeModifier(modifier)) ? metaPressed : controlPressed;
    }
}
