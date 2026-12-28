package com.fullaicontr.tools;

/**
 * Ergebnis eines Tool-Aufrufs (DESIGN.md §2): Protokoll-neutral, public final Felder
 * im ChatMessage-Stil (keine Getter-Boilerplate). diff = Unified Diff (DiffUtil) bei
 * schreibenden Tools, sonst null.
 */
public class ToolResult {
    public final boolean success;
    public final String output;
    public final String diff;

    public ToolResult(boolean success, String output, String diff) {
        this.success = success;
        this.output = output;
        this.diff = diff;
    }

    public static ToolResult ok(String output) { return new ToolResult(true, output, null); }

    public static ToolResult ok(String output, String diff) { return new ToolResult(true, output, diff); }

    public static ToolResult fail(String output) { return new ToolResult(false, output, null); }
}
