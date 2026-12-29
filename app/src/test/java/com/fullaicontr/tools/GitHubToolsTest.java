package com.fullaicontr.tools;

import com.fullaicontr.PushSnapshot;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import java.util.ArrayList;
import java.util.List;
import static org.junit.Assert.*;

/**
 * github_push Agent-Tool: Precondition-Prüfung (Token/Projekt/Verknüpfung), Ergebnis-Text,
 * Smoke-Dispatch ohne Voraussetzungen (fail mit klarer Ursache statt Exception) und
 * Tool-Schema-Registrierung.
 */
public class GitHubToolsTest {

    private static PushSnapshot.Diff diff(String... addedPaths) {
        PushSnapshot.Diff d = new PushSnapshot.Diff();
        for (String p : addedPaths) d.added.add(p);
        return d;
    }

    // =====================================================================================
    // Branch-Verwaltung (K12 #3): effektiver Branch + Branch-Liste
    // =====================================================================================

    @Test
    public void effectiveBranchOverrideWins() {
        assertEquals("feature-agent", GitHubTools.effectiveBranch("feature-agent", "main"));
    }

    @Test
    public void effectiveBranchFallsBackToDefault() {
        assertEquals("main", GitHubTools.effectiveBranch("", "main"));
        assertEquals("main", GitHubTools.effectiveBranch(null, "main"));
        assertEquals("dev", GitHubTools.effectiveBranch("   ", "dev"));
    }

    @Test
    public void effectiveBranchFallbackWhenDefaultEmpty() {
        assertEquals("main", GitHubTools.effectiveBranch("", ""));
    }

    @Test
    public void effectiveBranchOverrideNeverEmptyFallback() {
        // Override ist gesetzt, aber leer-getrimmt => default, nie leerer String
        assertEquals("main", GitHubTools.effectiveBranch("   ", ""));
    }

    @Test
    public void autoPushMessageUsesFirstLine() {
        assertEquals("Agent: Bau mir eine App", GitHubTools.autoPushMessage("Bau mir eine App\nDetails folgen"));
    }

    @Test
    public void autoPushMessageEmptyGivesAufgabe() {
        assertEquals("Agent: Aufgabe", GitHubTools.autoPushMessage(null));
        assertEquals("Agent: Aufgabe", GitHubTools.autoPushMessage(""));
        assertEquals("Agent: Aufgabe", GitHubTools.autoPushMessage("   \n  "));
    }

    @Test
    public void autoPushMessageTruncatedAt60() {
        String longTask = new String(new char[80]).replace('\0', 'x');
        String msg = GitHubTools.autoPushMessage(longTask);
        assertTrue(msg.startsWith("Agent: "));
        assertEquals("Agent: ".length() + 60 + 1, msg.length());   // … als letztes Zeichen
        assertTrue(msg.endsWith("…"));
    }

    // =====================================================================================
    // Precondition-Prüfung (rein)
    // =====================================================================================

    @Test
    public void precheckMissingToken() {
        String err = GitHubTools.precheck("", "Projekt", "owner/repo");
        assertNotNull(err);
        assertTrue(err.contains("GitHub-Token"));
    }

    @Test
    public void precheckMissingProject() {
        String err = GitHubTools.precheck("tok", "", "owner/repo");
        assertNotNull(err);
        assertTrue(err.contains("aktives Projekt"));
    }

    @Test
    public void precheckMissingLink() {
        String err = GitHubTools.precheck("tok", "Projekt", "");
        assertNotNull(err);
        assertTrue(err.contains("verknüpft"));
    }

    @Test
    public void precheckInvalidLink() {
        String err = GitHubTools.precheck("tok", "Projekt", "nur-ein-name");
        assertNotNull(err);
        assertTrue(err.contains("owner/repo"));
    }

    @Test
    public void precheckOkGivesNull() {
        assertNull(GitHubTools.precheck("tok", "Projekt", "owner/repo"));
    }

    // =====================================================================================
    // Ergebnis-Text (rein)
    // =====================================================================================

    @Test
    public void statusTextSynchron() {
        String s = GitHubTools.statusText(new PushSnapshot.Diff(), "owner/repo", "main", null, 0);
        assertEquals("Repo und Projekt sind synchron – nichts zu pushen.", s);
    }

    @Test
    public void statusTextWithDiffAndSha() {
        PushSnapshot.Diff d = new PushSnapshot.Diff();
        d.added.add("a.txt");
        d.changed.add("b.txt");
        d.deleted.add("c.txt");
        String s = GitHubTools.statusText(d, "owner/repo", "main", "bf9b4ac1234567890abcdef", 0);
        assertTrue(s.contains("1 neu, 1 geändert, 1 gelöscht"));
        assertTrue(s.contains("owner/repo@main"));
        assertTrue(s.contains("bf9b4ac"));
        assertFalse(s.contains("1234567890abcdef"));   // nur sha8
    }

    @Test
    public void statusTextWithoutSha() {
        String s = GitHubTools.statusText(diff("x.txt"), "o/r", "main", null, 0);
        assertTrue(s.contains("o/r@main"));
        assertFalse(s.contains("null"));
    }

    @Test
    public void statusTextShowsIgnoredPathsNote() {
        // Nur bei ignoredPaths > 0 erscheint der Hinweis – synchron …
        String s = GitHubTools.statusText(new PushSnapshot.Diff(), "o/r", "main", null, 3);
        assertTrue(s.contains("🚫 3 Pfad(e) durch .gitignore ausgeschlossen"));
        // … als auch nach dem Commit
        String s2 = GitHubTools.statusText(diff("x.txt"), "o/r", "main", "abcdef1234", 1);
        assertTrue(s2.contains("🚫 1 Pfad(e)"));
        // 0 → gar kein Hinweis (keine Noise-Diffs in bestehenden Texten)
        assertFalse(GitHubTools.statusText(diff("x.txt"), "o/r", "main", null, 0).contains("🚫"));
    }

    // =====================================================================================
    // Smoke-Dispatch: ohne Voraussetzungen fail mit klarer Ursache, kein Crash
    // =====================================================================================

    @Test
    public void pushWithoutAnythingFailsCleanly() {
        ToolResult r = GitHubTools.push(null, null, "msg");
        assertNotNull(r);
        assertFalse(r.success);
        assertNotNull(r.output);
        assertTrue(r.output.contains("GitHub-Token"));   // erste Precondition greift
    }

    // =====================================================================================
    // Tool-Schema-Registrierung
    // =====================================================================================

    @Test
    public void schemaRegistered() throws Exception {
        JSONArray schemas = ToolRegistry.schemasJson();
        boolean found = false;
        for (int i = 0; i < schemas.length(); i++) {
            JSONObject fn = schemas.getJSONObject(i).getJSONObject("function");
            if ("github_push".equals(fn.getString("name"))) {
                found = true;
                assertTrue(fn.getString("description").contains("GitHub"));
                JSONObject params = fn.getJSONObject("parameters");
                assertTrue(params.getJSONObject("properties").has("message"));
            }
        }
        assertTrue("github_push fehlt im Tool-Schema", found);
    }
}
