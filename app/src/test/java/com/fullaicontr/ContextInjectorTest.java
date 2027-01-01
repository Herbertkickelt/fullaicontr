package com.fullaicontr;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.File;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/** ContextInjector: AGENT.md-Projekt-Memory + .fullaicontr/skills in den Systemprompt-Injection-String. */
public class ContextInjectorTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private Workspace ws;

    @Before
    public void setUp() throws Exception {
        ws = new Workspace(tmp.getRoot());
    }

    private File skillsDir() throws Exception {
        File dir = new File(ws.getRoot(), ".fullaicontr/skills");
        assertTrue(dir.mkdirs() || dir.isDirectory());
        return dir;
    }

    // ---------- projectMemory ----------

    @Test
    public void projectMemoryReadsAgentMd() throws Exception {
        ws.writeFile(ws.resolve("AGENT.md"), "# Konventionen\n- JUnit 4\n");
        String s = ContextInjector.projectMemory(ws);
        assertTrue(s, s.contains("Konventionen"));
        assertTrue(s, s.contains("JUnit 4"));
    }

    @Test
    public void projectMemoryMissingIsEmpty() {
        assertEquals("", ContextInjector.projectMemory(ws));
    }

    @Test
    public void projectMemoryCappedAt8000() throws Exception {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 1000; i++) sb.append("0123456789"); // 10000 Zeichen
        ws.writeFile(ws.resolve("AGENT.md"), sb.toString());
        String s = ContextInjector.projectMemory(ws);
        assertEquals(8000, s.length());
    }

    @Test
    public void projectMemoryNeverThrowsOnDirectoryInsteadOfFile() throws Exception {
        // AGENT.md ist ein Verzeichnis → isFile() false → ""
        assertTrue(new File(ws.getRoot(), "AGENT.md").mkdirs());
        assertEquals("", ContextInjector.projectMemory(ws));
    }

    @Test
    public void projectMemoryNullWorkspaceIsEmpty() {
        assertEquals("", ContextInjector.projectMemory(null));
    }

    // ---------- skills ----------

    @Test
    public void skillsAreFormattedAndAlphabetical() throws Exception {
        File dir = skillsDir();
        ws.writeFile(new File(dir, "b-second.md"), "Zweiter Skill");
        ws.writeFile(new File(dir, "a-first.md"), "Erster Skill");
        String s = ContextInjector.skills(ws);
        assertTrue(s, s.contains("### Skill: a-first.md\nErster Skill"));
        assertTrue(s, s.contains("### Skill: b-second.md\nZweiter Skill"));
        assertTrue("alphabetisch: a vor b", s.indexOf("a-first.md") < s.indexOf("b-second.md"));
    }

    @Test
    public void skillsMissingDirIsEmpty() {
        assertEquals("", ContextInjector.skills(ws));
    }

    @Test
    public void skillCrudCreatesListsUpdatesAndDeletesSafely() throws Exception {
        ContextInjector.writeSkill(ws, "review.md", "Prüfe Fehler und Secrets.");
        assertEquals(java.util.Arrays.asList("review.md"), ContextInjector.skillNames(ws));
        assertTrue(ContextInjector.skills(ws).contains("Prüfe Fehler"));

        ContextInjector.writeSkill(ws, "review.md", "Aktualisierte Regeln.");
        assertTrue(ContextInjector.skills(ws).contains("Aktualisierte Regeln"));
        assertTrue(ContextInjector.deleteSkill(ws, "review.md"));
        assertTrue(ContextInjector.skillNames(ws).isEmpty());

        try {
            ContextInjector.writeSkill(ws, "../escape.md", "not allowed");
            fail("invalid skill names must be rejected");
        } catch (java.io.IOException expected) {
            assertTrue(expected.getMessage().contains("Ungültiger Skillname"));
        }
    }

    @Test
    public void skillsIgnoreNonMarkdownFiles() throws Exception {
        File dir = skillsDir();
        ws.writeFile(new File(dir, "notes.txt"), "kein Skill");
        ws.writeFile(new File(dir, "real.md"), "echter Skill");
        String s = ContextInjector.skills(ws);
        assertTrue(s, s.contains("real.md"));
        assertFalse(s, s.contains("notes.txt"));
    }

    @Test
    public void skillsPerFileCap2000AndTotalCap6000() throws Exception {
        File dir = skillsDir();
        StringBuilder big = new StringBuilder();
        for (int i = 0; i < 300; i++) big.append("abcdefghij"); // 3000 Zeichen
        ws.writeFile(new File(dir, "big.md"), big.toString());
        String s = ContextInjector.skills(ws);
        assertTrue("je Skill cap 2000", s.length() <= 2000 + "### Skill: big.md\n".length());

        File dir2 = skillsDir(); // zwei weitere kleine Skills
        ws.writeFile(new File(dir2, "a.md"), "A");
        ws.writeFile(new File(dir2, "b.md"), "B");
        ws.writeFile(new File(dir2, "c.md"), "C");
        String all = ContextInjector.skills(ws);
        assertTrue("alle Skills enthalten", all.contains("### Skill: a.md"));
        assertTrue(all, all.length() <= ContextInjector.SKILLS_TOTAL_CAP);
    }

    @Test
    public void skillsTotalCapTruncatesCombinedOutput() throws Exception {
        File dir = skillsDir();
        StringBuilder skill = new StringBuilder();
        for (int i = 0; i < 100; i++) skill.append("0123456789012345678901234567890123456789"); // 4000 Zeichen
        for (int i = 0; i < 3; i++) {
            StringBuilder capped = new StringBuilder(skill.substring(0, ContextInjector.SKILL_CAP)); // je 2000
            ws.writeFile(new File(dir, "s" + i + ".md"), capped.toString());
        }
        String s = ContextInjector.skills(ws);
        assertTrue("Gesamt-Cap 6000", s.length() <= ContextInjector.SKILLS_TOTAL_CAP);
        assertTrue("erster Skill vollständig drin", s.contains("### Skill: s0.md"));
    }

    // ---------- combined ----------

    @Test
    public void combinedEmptyWhenNothingPresent() {
        assertEquals("", ContextInjector.combined(ws));
    }

    @Test
    public void combinedJoinsMemoryAndSkillsWithSeparator() throws Exception {
        ws.writeFile(ws.resolve("AGENT.md"), "Regeln");
        File dir = skillsDir();
        ws.writeFile(new File(dir, "style.md"), "Stil-Tipps");
        String s = ContextInjector.combined(ws);
        assertTrue(s, s.contains("Regeln"));
        assertTrue(s, s.contains("### Skill: style.md"));
        assertTrue(s, s.contains(ContextInjector.SEPARATOR));
        assertTrue("Memory vor Skills", s.indexOf("Regeln") < s.indexOf("style.md"));
    }

    @Test
    public void combinedReturnsOnlyMemoryWithoutSkills() throws Exception {
        ws.writeFile(ws.resolve("AGENT.md"), "Nur Regeln");
        String s = ContextInjector.combined(ws);
        assertEquals("Nur Regeln", s);
        assertFalse(s, s.contains(ContextInjector.SEPARATOR));
    }
}
