package com.fullaicontr;

/** Bounded overview geometry for source files, independent of Android drawing APIs. */
final class EditorMinimapModel {
    private EditorMinimapModel() { }

    static int lineCount(String text) {
        int lines = 1;
        if (text != null)
            for (int i = 0; i < text.length(); i++) if (text.charAt(i) == '\n') lines++;
        return lines;
    }

    static float[] bars(String text, int maxBars) {
        String source = text == null ? "" : text;
        int lines = lineCount(source);
        int count = Math.max(1, Math.min(lines, maxBars));
        int[] widths = new int[count];
        int line = 0, lineStart = 0, maxWidth = 0;
        for (int i = 0; i <= source.length(); i++) {
            if (i == source.length() || source.charAt(i) == '\n') {
                int width = i - lineStart;
                int bucket = Math.min(count - 1, (int) ((long) line * count / lines));
                widths[bucket] = Math.max(widths[bucket], width);
                maxWidth = Math.max(maxWidth, width);
                line++;
                lineStart = i + 1;
            }
        }
        float[] result = new float[count];
        if (maxWidth == 0) return result;
        for (int i = 0; i < count; i++) result[i] = (float) widths[i] / maxWidth;
        return result;
    }

    static int lineForY(float y, float height, int lines) {
        if (lines <= 1 || height <= 0) return 0;
        float fraction = Math.max(0f, Math.min(0.999999f, y / height));
        return Math.min(lines - 1, (int) (fraction * lines));
    }
}
