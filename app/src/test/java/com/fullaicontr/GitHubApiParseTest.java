package com.fullaicontr;

import org.json.JSONObject;
import org.junit.Test;
import java.util.List;
import static org.junit.Assert.*;

/**
 * GitHub-Integration: Parser für die REST-API-Antworten (reine Statik, JVM-testbar –
 * Netzwerk-Calls selbst laufen nur on-device). Die JSON-Formate entsprechen
 * api.github.com (/user, /user/repos, /repos/../commits, /repos/../contents, PUT-Body).
 */
public class GitHubApiParseTest {

    // =====================================================================================
    // /user (Login)
    // =====================================================================================

    @Test
    public void userParsed() {
        GitHubApi.RepoUser u = GitHubApi.parseUser(
                "{\"login\":\"Herbertkickelt\",\"name\":\"Herbert\",\"id\":123}");
        assertNotNull(u);
        assertEquals("Herbertkickelt", u.login);
        assertEquals("Herbert", u.name);
    }

    @Test
    public void userNullOnBrokenOrEmpty() {
        assertNull(GitHubApi.parseUser(null));
        assertNull(GitHubApi.parseUser(""));
        assertNull(GitHubApi.parseUser("kein json"));
        assertNull(GitHubApi.parseUser("{\"id\":1}"));   // ohne login
    }

    // =====================================================================================
    // /user/repos (Repo-Liste)
    // =====================================================================================

    @Test
    public void reposParsedWithDefaults() {
        List<GitHubApi.RepoInfo> repos = GitHubApi.parseRepos("[" +
                "{\"full_name\":\"Herbertkickelt/fullaicontr\",\"private\":false," +
                 "\"default_branch\":\"main\",\"description\":\"AI-Coding-Agent\"," +
                 "\"stargazers_count\":7,\"pushed_at\":\"2026-12-29T18:42:20Z\"}," +
                "{\"full_name\":\"Herbertkickelt/orion\",\"private\":true," +
                 "\"description\":null,\"pushed_at\":null}" +
                "]");
        assertEquals(2, repos.size());
        GitHubApi.RepoInfo r = repos.get(0);
        assertEquals("Herbertkickelt/fullaicontr", r.fullName);
        assertEquals("main", r.defaultBranch);
        assertFalse(r.privateRepo);
        assertEquals("AI-Coding-Agent", r.description);
        assertEquals(7, r.stargazers);
        assertEquals("Herbertkickelt/orion", repos.get(1).fullName);
        assertTrue(repos.get(1).privateRepo);
        assertEquals("", repos.get(1).defaultBranch);   // fehlt → leer (UI zeigt "–")
    }

    @Test
    public void reposEmptyOnBrokenOrNonArray() {
        assertTrue(GitHubApi.parseRepos(null).isEmpty());
        assertTrue(GitHubApi.parseRepos("{}").isEmpty());
        assertTrue(GitHubApi.parseRepos("kaputt").isEmpty());
        assertTrue(GitHubApi.parseRepos("[{\"not\":\"a repo\"}, 5]").isEmpty());
    }

    // =====================================================================================
    // /repos/{owner}/{repo}/commits (Log-Anzeige)
    // =====================================================================================

    @Test
    public void commitsParsed() {
        List<GitHubApi.CommitEntry> cs = GitHubApi.parseCommits("[" +
                "{\"sha\":\"bf9b4ac1234567890abcdef\",\"commit\":{" +
                 "\"message\":\"Gradio-Live-Streaming (Chat+Agent)\\n\\nDetails…\",\"author\":{" +
                 "\"name\":\"Herbertkickelt\",\"date\":\"2026-12-29T18:42:20Z\"}}," +
                 "\"parents\":[{\"sha\":\"parent1\"},{\"sha\":\"parent2\"}],"+
                 "\"author\":{\"login\":\"Herbertkickelt\"}}," +
                "{\"sha\":\"6570d44\",\"commit\":{\"message\":\"Refusal-Bypass\"," +
                 "\"author\":{\"name\":\"Herbert\",\"date\":\"2026-12-29T17:49:15Z\"}}," +
                 "\"author\":null}" +
                "]");
        assertEquals(2, cs.size());
        GitHubApi.CommitEntry c = cs.get(0);
        assertEquals("bf9b4ac1", c.sha8());
        assertEquals("Gradio-Live-Streaming (Chat+Agent)", c.firstLine());
        assertEquals("Herbertkickelt", c.author);   // commit.author.name
        assertEquals(java.util.Arrays.asList("parent1", "parent2"), c.parents);
        GitHubApi.CommitEntry c2 = cs.get(1);
        assertEquals("Herbert", c2.author);
        assertTrue(c2.parents.isEmpty());
        assertEquals("Refusal-Bypass", c2.firstLine());
    }

    @Test
    public void commitsEmptyOnBroken() {
        assertTrue(GitHubApi.parseCommits(null).isEmpty());
        assertTrue(GitHubApi.parseCommits("[]").isEmpty());
        assertTrue(GitHubApi.parseCommits("kaputt").isEmpty());
    }

    @Test
    public void fileCommitUrlEncodesPathAndBranchAndClampsLimit() {
        String url = GitHubApi.fileCommitsUrl("owner", "repo", "feature/fix",
                "src/Main file.java", 500);
        assertTrue(url.contains("/commits?per_page=100"));
        assertTrue(url.contains("sha=feature%2Ffix"));
        assertTrue(url.contains("path=src%2FMain+file.java"));
    }

    @Test
    public void fileCommitRequestRejectsMissingOrOversizedPathsBeforeNetworking() {
        assertEquals("Dateipfad fehlt",
                GitHubApi.listFileCommits(null, "owner", "repo", "main", " ", 20).error);
        String tooLong = new String(new char[4097]).replace('\0', 'x');
        assertEquals("Dateipfad ist zu lang",
                GitHubApi.listFileCommits(null, "owner", "repo", "main", tooLong, 20).error);
    }

    @Test
    public void workflowRunsParseStatusBranchAndConclusion() {
        List<GitHubApi.WorkflowRun> runs = GitHubApi.parseWorkflowRuns("{\"workflow_runs\":["
                + "{\"id\":123,\"name\":\"Android CI\",\"status\":\"completed\","
                + "\"conclusion\":\"success\",\"head_branch\":\"main\","
                + "\"head_sha\":\"abcdef123456\",\"html_url\":\"https://github.com/o/r/actions/runs/123\","
                + "\"created_at\":\"2027-01-01T12:00:00Z\"}]}");
        assertEquals(1, runs.size());
        GitHubApi.WorkflowRun run = runs.get(0);
        assertEquals(123, run.id);
        assertEquals("Android CI", run.name);
        assertEquals("completed", run.status);
        assertEquals("success", run.conclusion);
        assertEquals("main", run.branch);
        assertTrue(run.url.startsWith("https://github.com/"));
        assertTrue(run.sha.startsWith("abcdef"));
    }

    @Test
    public void pullRequestsParseHeadBaseAndAuthor() {
        List<GitHubApi.PullRequestEntry> prs = GitHubApi.parsePullRequests("["
                + "{\"number\":42,\"title\":\"Fix CI\",\"state\":\"open\","
                + "\"head\":{\"ref\":\"feature-ci\"},\"base\":{\"ref\":\"main\"},"
                + "\"html_url\":\"https://github.com/o/r/pull/42\","
                + "\"user\":{\"login\":\"Herbert\"}}]");
        assertEquals(1, prs.size());
        GitHubApi.PullRequestEntry pr = prs.get(0);
        assertEquals(42, pr.number);
        assertEquals("Fix CI", pr.title);
        assertEquals("feature-ci", pr.head);
        assertEquals("main", pr.base);
        assertEquals("Herbert", pr.user);
        assertTrue(pr.url.startsWith("https://github.com/"));
    }

    @Test
    public void reconnectRetriesOnlyTransientReadFailures() {
        assertTrue(GitHubApi.isRetryableReadStatus(500));
        assertTrue(GitHubApi.isRetryableReadStatus(502));
        assertTrue(GitHubApi.isRetryableReadStatus(503));
        assertTrue(GitHubApi.isRetryableReadStatus(504));
        assertFalse(GitHubApi.isRetryableReadStatus(200));
        assertFalse(GitHubApi.isRetryableReadStatus(401));
        assertFalse(GitHubApi.isRetryableReadStatus(404));
        assertFalse(GitHubApi.isRetryableReadStatus(429));
    }

    @Test
    public void blameRangesParseAndGraphQlErrorsAreRejected() {
        GitHubApi.BlameResult result = GitHubApi.parseBlame("{\"data\":{\"repository\":{\"object\":{"
                + "\"blame\":{\"ranges\":[{\"startingLine\":2,\"endingLine\":4,\"age\":12,"
                + "\"commit\":{\"oid\":\"abcdef012345\",\"messageHeadline\":\"Add method\","
                + "\"committedDate\":\"2026-12-30T12:00:00Z\",\"author\":{\"name\":\"Herbert\"}}}]}}}}}");
        assertNotNull(result);
        assertFalse(result.truncated);
        assertEquals(1, result.ranges.size());
        assertEquals(2, result.ranges.get(0).startingLine);
        assertEquals(4, result.ranges.get(0).endingLine);
        assertEquals("abcdef012345", result.ranges.get(0).sha);
        assertEquals("Add method", result.ranges.get(0).message);
        assertEquals("Herbert", result.ranges.get(0).author);

        assertNull(GitHubApi.parseBlame("{\"errors\":[{\"message\":\"Resource not accessible\"}]}"));
        assertNull(GitHubApi.parseBlame("broken"));
        assertTrue(GitHubApi.parseBlame("{\"data\":{\"repository\":null}}").ranges.isEmpty());
    }

    // =====================================================================================
    // /repos/{owner}/{repo}/commits/{sha} (Commit-Diff K12 #8)
    // =====================================================================================

    @Test
    public void commitDetailParsed() {
        GitHubApi.CommitDetail d = GitHubApi.parseCommitDetail("{" +
                "\"sha\":\"bf9b4ac1234567890abcdef\"," +
                "\"commit\":{\"message\":\"Fix: NPE im Editor\\n\\nBody\",\"author\":" +
                 "{\"name\":\"Herbert\",\"date\":\"2026-12-29T18:42:20Z\"}}," +
                "\"stats\":{\"additions\":12,\"deletions\":3,\"total\":15}," +
                "\"files\":" +
                "[{\"filename\":\"app/Main.java\",\"status\":\"modified\"," +
                 "\"additions\":10,\"deletions\":2,\"changes\":12," +
                 "\"patch\":\"@@ -1,3 +1,5 @@\\n+neu\\n-alt\"}," +
                "{\"filename\":\"docs/R.md\",\"status\":\"added\"," +
                 "\"additions\":2,\"deletions\":0,\"changes\":2,\"patch\":\"+Zeile\"}]}" );
        assertEquals("bf9b4ac1", d.sha8());
        assertEquals("Fix: NPE im Editor", d.firstLine());
        assertEquals("Herbert", d.author);
        assertEquals(12, d.totalAdditions);
        assertEquals(3, d.totalDeletions);
        assertEquals(2, d.files.size());
        GitHubApi.FileStat f = d.files.get(0);
        assertEquals("app/Main.java", f.filename);
        assertEquals("✎", f.statusIcon());
        assertEquals("+10 −2", f.plusMinus());
        assertTrue(f.patch.startsWith("@@ -1,3 +1,5 @@"));
        assertEquals("✚", d.files.get(1).statusIcon());
    }

    @Test
    public void commitDetailToleratesMissingParts() {
        // ohne commit/stats/files → leere Defaults, sha entscheidet
        GitHubApi.CommitDetail d = GitHubApi.parseCommitDetail("{\"sha\":\"6570d44\"}");
        assertEquals("6570d44", d.sha8());
        assertEquals("", d.firstLine());
        assertEquals(0, d.totalAdditions);
        assertTrue(d.files.isEmpty());
        // kaputte Datei-Einträge (ohne filename) werden übersprungen
        d = GitHubApi.parseCommitDetail("{\"sha\":\"abc\",\"files\":[{\"filename\":\"x\"}," +
                "{\"status\":\"modified\"},{\"filename\":\"y\",\"status\":\"removed\",\"additions\":0,\"deletions\":5}]}");
        assertEquals(2, d.files.size());
        assertEquals("y", d.files.get(1).filename);
        assertEquals("🗑", d.files.get(1).statusIcon());
        assertEquals(5, d.files.get(1).deletions);
        assertEquals("", d.files.get(1).patch);   // patch fehlt → ""
    }

    @Test
    public void commitDetailNullOnBroken() {
        assertNull(GitHubApi.parseCommitDetail(null));
        assertNull(GitHubApi.parseCommitDetail(""));
        assertNull(GitHubApi.parseCommitDetail("kaputt"));
        assertNull(GitHubApi.parseCommitDetail("{\"no_sha\":1}"));   // ohne sha → null
    }

    @Test
    public void commitFirstLineWithoutNewline() {
        GitHubApi.CommitEntry c = GitHubApi.parseCommits(
                "[{\"sha\":\"abc\",\"commit\":{\"message\":\"kurz\",\"author\":{}}}]").get(0);
        assertEquals("kurz", c.firstLine());
    }

    // =====================================================================================
    // GET/PUT contents (Push: remote blob sha + Base64-Body)
    // =====================================================================================

    @Test
    public void contentsShaExtracted() {
        assertEquals("9c48ad0d7a3b",
                GitHubApi.parseContentsSha("{\"name\":\"A.java\",\"path\":\"src/A.java\"," +
                        "\"sha\":\"9c48ad0d7a3b\",\"type\":\"file\",\"content\":\"…\"}"));
    }

    @Test
    public void contentsShaNullWhenMissing() {
        assertNull(GitHubApi.parseContentsSha(null));
        assertNull(GitHubApi.parseContentsSha("{}"));
        assertNull(GitHubApi.parseContentsSha("kaputt"));
        assertNull(GitHubApi.parseContentsSha("{\"sha\":\"\"}"));
    }

    @Test
    public void putBodyBuiltForCreate() throws Exception {
        JSONObject body = GitHubApi.buildPutBody("Push von FullAiContr", "Hallo Welt\n".getBytes("UTF-8"), null, "main");
        assertEquals("Push von FullAiContr", body.getString("message"));
        assertEquals("main", body.getString("branch"));
        // Base64 ohne Zeilenumbrüche, STANDARD-Decoder round-trip
        assertEquals("Hallo Welt\n", new String(java.util.Base64.getDecoder().decode(body.getString("content")), "UTF-8"));
        assertFalse(body.has("sha"));
    }

    @Test
    public void putBodyBuiltForUpdate() throws Exception {
        JSONObject body = GitHubApi.buildPutBody("m", new byte[]{1, 2, (byte) 0xFF}, "abc123", "dev");
        assertEquals("abc123", body.getString("sha"));   // Update braucht remote blob sha
        assertEquals("dev", body.getString("branch"));
        byte[] decoded = java.util.Base64.getDecoder().decode(body.getString("content"));
        assertArrayEquals(new byte[]{1, 2, (byte) 0xFF}, decoded);
    }

    @Test
    public void binaryBase64RoundTrip() {
        byte[] b = new byte[256];
        for (int i = 0; i < b.length; i++) b[i] = (byte) i;
        String enc = GitHubApi.encodeContent(b);
        assertFalse(enc.contains("\n"));
        assertArrayEquals(b, java.util.Base64.getDecoder().decode(enc));
    }

    // =====================================================================================
// friendlyHttp: Fehlerursachen statt Rätselraten
    // =====================================================================================

    @Test
    public void friendlyErrors() {
        assertEquals("Token ungültig oder abgelaufen", GitHubApi.friendlyHttp(401, ""));
        assertTrue(GitHubApi.friendlyHttp(403, "").contains("Zugriff verweigert"));
        assertTrue(GitHubApi.friendlyHttp(404, "").contains("nicht gefunden"));
        assertTrue(GitHubApi.friendlyHttp(422, "{\"message\":\"sha wasn't supplied\"}").contains("sha"));
        assertTrue(GitHubApi.friendlyHttp(429, "").contains("Rate-Limit"));
        assertTrue(GitHubApi.friendlyHttp(500, "").contains("HTTP 500"));
        assertTrue(GitHubApi.friendlyHttp(200, "{\"message\":\"insbesondere Meldung\"}").contains("Meldung"));
    }

    // =====================================================================================
    // owner/repo-Splitting (Repo-Adressierung überall)
    // =====================================================================================

    @Test
    public void ownerRepoSplit() {
        String[] parts = GitHubApi.splitOwnerRepo("Herbertkickelt/fullaicontr");
        assertEquals(2, parts.length);
        assertEquals("Herbertkickelt", parts[0]);
        assertEquals("fullaicontr", parts[1]);
    }

    @Test
    public void ownerRepoInvalid() {
        assertNull(GitHubApi.splitOwnerRepo(null));
        assertNull(GitHubApi.splitOwnerRepo(""));
        assertNull(GitHubApi.splitOwnerRepo("fullaicontr"));
        assertNull(GitHubApi.splitOwnerRepo("a/b/c"));
        assertNull(GitHubApi.splitOwnerRepo(" / "));
    }
}
