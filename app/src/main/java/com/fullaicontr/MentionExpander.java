package com.fullaicontr;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Expands @-Mentions in a prompt into file-content blocks before sending:
 * <pre>
 * [Datei: src/Main.java]
 * &lt;Inhalt, max. 12000 Zeichen je Datei&gt;
 * [Ende: src/Main.java]
 * </pre>
 * Pure JVM logic: file access is abstracted via {@link FileSource}, so tests can
 * use a Workspace adapter ({@link #forWorkspace(Workspace)}) or a plain lambda.
 */
public final class MentionExpander {

    /** Liefert den Inhalt einer Workspace-relativen Datei oder null, wenn nicht lesbar. */
    public interface FileSource {
        String read(String relPath); /* null = nicht lesbar */
    }

    public static final int DEFAULT_MAX_PER_PROMPT = 8;
    /** Cap pro Datei (Zeichen). */
    public static final int MAX_CHARS_PER_FILE = 12000;
    /** Output-Gesamt-Cap (Zeichen): danach bleiben restliche Mentions unverändert. */
    public static final int MAX_TOTAL_CHARS = 60000;

    /**
     * Mention muss eine Extension haben, damit ein normales "@" (z.B. E-Mail oder
     * Anrede) nicht matcht. Erlaubt sind Datei-Pfad-Zeichen inkl. Leerzeichen und
     * Umlauten, aber kein "@" selbst und keine Satzzeichen danach.
     */
    private static final Pattern MENTION =
            Pattern.compile("@([A-Za-z0-9 _\\-./()äöüÄÖÜß]+\\.[A-Za-z0-9]{1,8})");

    private MentionExpander() {}

    /** Workspace-Adapter: resolve() + readFile(); Fehler (nicht gefunden, Traversal) → null. */
    public static FileSource forWorkspace(final Workspace ws) {
        return relPath -> {
            try {
                return ws.readFile(ws.resolve(relPath));
            } catch (Exception notReadable) {
                return null;
            }
        };
    }

    public static String expand(String prompt, FileSource src) {
        return expand(prompt, src, DEFAULT_MAX_PER_PROMPT);
    }

    /**
     * Ersetzt die ersten {@code maxPerPrompt} Mentions durch Datei-Blöcke.
     * Doppelte Pfade werden nur einmal gelesen (Cache) und durch denselben Block
     * ersetzt. Nicht lesbare Dateien und Mentions über den Limits hinaus bleiben
     * unverändert im Text.
     */
    public static String expand(String prompt, FileSource src, int maxPerPrompt) {
        if (prompt == null || prompt.isEmpty() || src == null || maxPerPrompt <= 0) return prompt;
        Matcher m = MENTION.matcher(prompt);
        StringBuilder out = new StringBuilder();
        Map<String, String> blockCache = new LinkedHashMap<>(); // Pfad → Block
        Set<String> failed = new HashSet<>();                   // Pfad → nicht lesbar
        int expanded = 0;
        int last = 0;
        boolean capReached = false;
        while (m.find()) {
            out.append(prompt, last, m.start());
            String path = m.group(1);
            String block = null;
            if (expanded < maxPerPrompt && !capReached && !failed.contains(path)) {
                block = blockCache.get(path);
                if (block == null) {
                    String content = null;
                    try {
                        content = src.read(path);
                    } catch (Exception notReadable) {
                        content = null;
                    }
                    if (content == null) {
                        failed.add(path);
                    } else {
                        if (content.length() > MAX_CHARS_PER_FILE) content = content.substring(0, MAX_CHARS_PER_FILE);
                        block = "[Datei: " + path + "]\n" + content + "\n[Ende: " + path + "]";
                        blockCache.put(path, block);
                    }
                }
            }
            // Gesamt-Cap: passt der nächste Block nicht mehr, bleiben diese und
            // alle restlichen Mentions unverändert ("danach restliche unverändert")
            if (block != null && out.length() + block.length() > MAX_TOTAL_CHARS) {
                block = null;
                capReached = true;
            }
            if (block != null) {
                out.append(block);
                expanded++;
            } else {
                out.append(m.group(0)); // Mention bleibt roh im Text
            }
            last = m.end();
        }
        out.append(prompt, last, prompt.length());
        return out.toString();
    }
}
