package com.fullaicontr;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * ContextInjector (Claude-Code-CLAUDE.md-Parallele): Projekt-Konventionen aus dem Workspace
 * automatisch in den Systemprompt einbringen. Zwei Quellen im Arbeits-Root:
 * <ul>
 *   <li>{@code AGENT.md} – Projekt-Regeln/-Konventionen (cap 8000 Zeichen)</li>
 *   <li>{@code .fullaicontr/skills/*.md} – Skill-Dateien, alphabetisch (je cap 2000, gesamt cap 6000)</li>
 * </ul>
 * Die Verdrahtung in den Systemprompt liegt beim Aufrufer (Runner:
 * {@code cfg = cfg.withSystemExtra(ContextInjector.combined(ws))}). Reine java.io-Logik –
 * JVM-testbar. Traversal-sicher (alles über {@link Workspace#resolve}) und nie werfend:
 * Fehler führen dazu, dass der jeweilige Anteil leer bleibt ("").
 */
public final class ContextInjector {

    /** Cap für AGENT.md. */
    static final int MEMORY_CAP = 8000;
    /** Cap je Skill-Datei. */
    static final int SKILL_CAP = 2000;
    /** Gesamt-Cap aller Skills. */
    static final int SKILLS_TOTAL_CAP = 6000;
    /** Trennlinie zwischen Projekt-Memory und Skills in {@link #combined}. */
    static final String SEPARATOR = "---- Skills ----";

    private ContextInjector() { }

    public static List<String> skillNames(Workspace ws) {
        if (ws == null) return Collections.emptyList();
        try {
            File dir = ws.resolve(".fullaicontr/skills");
            File[] files = dir.listFiles();
            if (files == null) return Collections.emptyList();
            List<String> names = new ArrayList<>();
            for (File file : files)
                if (file.isFile() && file.getName().toLowerCase(java.util.Locale.ROOT).endsWith(".md"))
                    names.add(file.getName());
            Collections.sort(names);
            return Collections.unmodifiableList(names);
        } catch (Exception e) {
            return Collections.emptyList();
        }
    }

    public static void writeSkill(Workspace ws, String name, String content) throws IOException {
        if (ws == null) throw new IOException("Workspace fehlt");
        if (name == null || !name.matches("[A-Za-z0-9_-]{1,64}\\.md"))
            throw new IOException("Ungültiger Skillname (nur Buchstaben, Zahlen, _ und -, mit .md)");
        if (content == null) content = "";
        if (content.length() > SKILL_CAP)
            throw new IOException("Skill überschreitet das Größenlimit von " + SKILL_CAP + " Zeichen");
        File dir = ws.resolve(".fullaicontr/skills");
        if (!dir.isDirectory() && !dir.mkdirs())
            throw new IOException("Skill-Ordner konnte nicht angelegt werden");
        ws.writeFile(new File(dir, name), content);
    }

    public static boolean deleteSkill(Workspace ws, String name) throws IOException {
        if (ws == null) throw new IOException("Workspace fehlt");
        if (name == null || !name.matches("[A-Za-z0-9_-]{1,64}\\.md"))
            throw new IOException("Ungültiger Skillname");
        File file = ws.resolve(".fullaicontr/skills/" + name);
        if (!file.isFile()) return false;
        if (!file.delete()) throw new IOException("Skill konnte nicht gelöscht werden");
        return true;
    }

    /** Liest {@code <Arbeits-Root>/AGENT.md} (cap 8000); nicht vorhanden/Fehler → "". */
    public static String projectMemory(Workspace ws) {
        if (ws == null) return "";
        try {
            File f = ws.resolve("AGENT.md");
            if (!f.isFile()) return "";
            return cap(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8), MEMORY_CAP);
        } catch (Exception e) {
            return "";
        }
    }

    /** Liest alle {@code *.md} aus {@code <Arbeits-Root>/.fullaicontr/skills/} (alphabetisch,
     *  je cap 2000, gesamt cap 6000), formatiert als "### Skill: &lt;dateiname&gt;\n&lt;inhalt&gt;";
     *  Ordner fehlt/Fehler → "". */
    public static String skills(Workspace ws) {
        if (ws == null) return "";
        try {
            File dir = ws.resolve(".fullaicontr/skills");
            File[] files = dir.listFiles();
            if (files == null) return ""; // Ordner fehlt oder ist keine Datei-Verzeichnis
            List<File> mdFiles = new ArrayList<>();
            for (File f : files) {
                if (f.isFile() && f.getName().toLowerCase().endsWith(".md")) mdFiles.add(f);
            }
            Collections.sort(mdFiles);
            StringBuilder sb = new StringBuilder();
            for (File f : mdFiles) {
                if (sb.length() >= SKILLS_TOTAL_CAP) break;
                String block;
                try {
                    block = "### Skill: " + f.getName() + "\n"
                            + cap(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8), SKILL_CAP);
                } catch (Exception e) {
                    continue; // einzelne unlesbare Skill-Datei überspringen
                }
                int remaining = SKILLS_TOTAL_CAP - sb.length() - (sb.length() > 0 ? 1 : 0); // 1 = Trennzeichen
                if (remaining <= 0) break;
                if (block.length() > remaining) block = block.substring(0, remaining);
                if (sb.length() > 0) sb.append('\n');
                sb.append(block);
            }
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    /** AGENT.md + Skills mit Trennlinie; beide leer → "". */
    public static String combined(Workspace ws) {
        String mem = projectMemory(ws);
        String sk = skills(ws);
        if (mem.isEmpty() && sk.isEmpty()) return "";
        if (mem.isEmpty()) return sk;
        if (sk.isEmpty()) return mem;
        return mem + "\n\n" + SEPARATOR + "\n\n" + sk;
    }

    /** Hart kappen (Zeichen). */
    private static String cap(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max);
    }
}
