package com.fullaicontr;

import org.json.JSONObject;
import org.junit.Test;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import static org.junit.Assert.*;

/**
 * GitHub v2 – Multi-File-Commits über die Git-Data-API (EIN Commit pro Push statt N
 * Einzel-Commits über die Contents-API): Ref→Commit→Tree-Kette, lokaler git-blob-SHA
 * (SHA-1 wie git hash-object), Tree-/Commit-/Ref-Body-Bau. Reine Statik – JVM-testbar.
 */
public class GitHubApiGitDataTest {

    // =====================================================================================
    // Branch-Liste (GET /repos/{o}/{r}/branches)
    // =====================================================================================

    @Test
    public void branchNamesParsed() {
        java.util.List<String> names = GitHubApi.parseBranchNames("[" +
                "{\"name\":\"main\",\"commit\":{\"sha\":\"abc\"}}," +
                "{\"name\":\"dev\",\"commit\":{\"sha\":\"def\"}}," +
                "{\"name\":\"feature-agent\"}]");
        assertEquals(3, names.size());
        assertEquals("main", names.get(0));
        assertEquals("dev", names.get(1));
        assertEquals("feature-agent", names.get(2));
    }

    @Test
    public void branchNamesEmptyOnBroken() {
        assertTrue(GitHubApi.parseBranchNames(null).isEmpty());
        assertTrue(GitHubApi.parseBranchNames("{}").isEmpty());
        assertTrue(GitHubApi.parseBranchNames("kaputt").isEmpty());
        // Einträge ohne Name überspringen
        assertEquals(1, GitHubApi.parseBranchNames("[{\"name\":\"x\"},{\"commit\":{}}]").size());
    }

    // =====================================================================================
    // Ref/Commit/Tree-Parsing (GET-Kette)
    // =====================================================================================

    @Test
    public void refShaExtracted() {
        assertEquals("bf9b4ac123", GitHubApi.parseRefSha(
                "{\"ref\":\"refs/heads/main\",\"object\":{\"sha\":\"bf9b4ac123\",\"type\":\"commit\"}}"));
    }

    @Test
    public void refShaNullOnBroken() {
        assertNull(GitHubApi.parseRefSha(null));
        assertNull(GitHubApi.parseRefSha("{}"));
        assertNull(GitHubApi.parseRefSha("{\"object\":{}}"));
        assertNull(GitHubApi.parseRefSha("kaputt"));
    }

    @Test
    public void commitTreeShaExtracted() {
        assertEquals("tree1", GitHubApi.parseCommitTreeSha(
                "{\"sha\":\"c1\",\"tree\":{\"sha\":\"tree1\"},\"parents\":[\"p1\"]}"));
    }

    @Test
    public void commitTreeShaNullOnBroken() {
        assertNull(GitHubApi.parseCommitTreeSha(null));
        assertNull(GitHubApi.parseCommitTreeSha("{\"tree\":{}}"));
        assertNull(GitHubApi.parseCommitTreeSha("kaputt"));
    }

    @Test
    public void treeParsesOnlyBlobs() {
        Map<String, String> m = GitHubApi.parseTree("{\"sha\":\"t\",\"truncated\":false,\"tree\":[" +
                "{\"path\":\"README.md\",\"mode\":\"100644\",\"type\":\"blob\",\"sha\":\"b1\",\"size\":5}," +
                "{\"path\":\"src\",\"mode\":\"040000\",\"type\":\"tree\",\"sha\":\"t2\"}," +
                "{\"path\":\"src/A.java\",\"mode\":\"100644\",\"type\":\"blob\",\"sha\":\"b2\"}," +
                "{\"path\":\"link\",\"mode\":\"120000\",\"type\":\"blob\",\"sha\":\"b3\"}]}");
        assertEquals(3, m.size());                 // nur type==blob (Symlink zählt als blob)
        assertEquals("b1", m.get("README.md"));
        assertEquals("b2", m.get("src/A.java"));
        assertEquals("b3", m.get("link"));
        assertFalse(m.containsKey("src"));
    }

    @Test
    public void treeEmptyOrBrokenGivesEmptyMap() {
        assertTrue(GitHubApi.parseTree(null).isEmpty());
        assertTrue(GitHubApi.parseTree("{}").isEmpty());
        assertTrue(GitHubApi.parseTree("kaputt").isEmpty());
        assertTrue(GitHubApi.parseTree("{\"tree\":[]}").isEmpty());
    }

    @Test
    public void treeTruncatedDetected() {
        assertTrue(GitHubApi.isTreeTruncated("{\"truncated\":true,\"tree\":[]}"));
        assertFalse(GitHubApi.isTreeTruncated("{\"truncated\":false,\"tree\":[]}"));
        assertFalse(GitHubApi.isTreeTruncated("{}"));   // fehlt = nicht truncated
        assertFalse(GitHubApi.isTreeTruncated(null));
    }

    @Test
    public void blobShaExtracted() {
        assertEquals("s1", GitHubApi.parseBlobSha("{\"sha\":\"s1\",\"url\":\"…\"}"));
        assertNull(GitHubApi.parseBlobSha(null));
        assertNull(GitHubApi.parseBlobSha("{}"));
        assertNull(GitHubApi.parseBlobSha("kaputt"));
    }

    // =====================================================================================
    // Lokaler git-blob-SHA (SHA-1 "blob <len>\0<content>" wie git hash-object)
    // =====================================================================================

    @Test
    public void gitBlobShaMatchesGitFormat() {
        assertEquals("8ab686eafeb1f44702738c8b0f24f2567c36da6d",
                GitHubApi.gitBlobSha("Hello, World!\n".getBytes()));
        assertEquals("a869c28495266ce277963307009946887ad25470",
                GitHubApi.gitBlobSha("class A {}\n".getBytes()));
    }

    @Test
    public void gitBlobShaEmptyContentIsKnownEmptyBlob() {
        // e69de29… = git-Standard-SHA der leeren Datei
        assertEquals("e69de29bb2d1d6434b8b29ae775ad8c2e48c5391",
                GitHubApi.gitBlobSha(new byte[0]));
        assertEquals("e69de29bb2d1d6434b8b29ae775ad8c2e48c5391", GitHubApi.gitBlobSha(null));
    }

    // =====================================================================================
    // Body-Bau: blob / tree / commit / ref
    // =====================================================================================

    @Test
    public void blobBodyBuilt() throws Exception {
        JSONObject b = GitHubApi.buildBlobBody("Hi\n".getBytes());
        assertEquals("base64", b.getString("encoding"));
        assertEquals("Hi\n", new String(java.util.Base64.getDecoder().decode(b.getString("content")), "UTF-8"));
    }

    @Test
    public void treeBodyWithCreateUpdateDeleteEntries() throws Exception {
        List<String[]> entries = new ArrayList<>();
        entries.add(new String[]{"neu.txt", "abc123"});
        entries.add(new String[]{"geaendert.txt", "def456"});
        entries.add(new String[]{"geloescht.txt", null});   // null = Eintrag löschen
        JSONObject b = GitHubApi.buildTreeBody("basetree1", entries);
        assertEquals("basetree1", b.getString("base_tree"));
        org.json.JSONArray tree = b.getJSONArray("tree");
        assertEquals(3, tree.length());
        assertEquals("neu.txt", tree.getJSONObject(0).getString("path"));
        assertEquals("abc123", tree.getJSONObject(0).getString("sha"));
        assertEquals("blob", tree.getJSONObject(0).getString("type"));
        assertEquals("100644", tree.getJSONObject(0).getString("mode"));
        assertTrue(tree.getJSONObject(2).isNull("sha"));   // Löschen
    }

    @Test
    public void treeBodyEmptyEntriesAllowed() throws Exception {
        // leerer Push (diff leer) baut einen leeren tree-Body – Caller bricht vorher ab
        JSONObject b = GitHubApi.buildTreeBody("base", new ArrayList<>());
        assertEquals(0, b.getJSONArray("tree").length());
    }

    @Test
    public void commitBodyBuilt() throws Exception {
        JSONObject b = GitHubApi.buildCommitBody("Mein Commit", "tree9", "parent1");
        assertEquals("Mein Commit", b.getString("message"));
        assertEquals("tree9", b.getString("tree"));
        assertEquals(1, b.getJSONArray("parents").length());
        assertEquals("parent1", b.getJSONArray("parents").getString(0));
    }

    @Test
    public void commitBodyInitialCommitHasNoParents() throws Exception {
        JSONObject b = GitHubApi.buildCommitBody("Initial", "t", null);
        assertEquals(0, b.getJSONArray("parents").length());   // leerer Push: Initial-Commit
    }

    @Test
    public void refUpdateBodyBuilt() throws Exception {
        JSONObject b = GitHubApi.buildRefBody("commit42");
        assertEquals("commit42", b.getString("sha"));
    }

    @Test
    public void createRefBodyBuilt() throws Exception {
        JSONObject b = GitHubApi.buildCreateRefBody("main", "commit42");
        assertEquals("refs/heads/main", b.getString("ref"));
        assertEquals("commit42", b.getString("sha"));
    }
}
