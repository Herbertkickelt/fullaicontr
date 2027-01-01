package com.fullaicontr;

import org.json.JSONException;
import org.junit.Test;
import java.util.List;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class GitHubReleaseCheckerTest {
    @Test public void keepsStableReleasesAndValidatesOfficialReleaseLinks() throws Exception {
        String json = "["
                + "{\"tag_name\":\"v2\",\"name\":\"Stable 2\",\"html_url\":\"https://github.com/Herbertkickelt/fullaicontr/releases/tag/v2\"},"
                + "{\"tag_name\":\"preview\",\"prerelease\":true},"
                + "{\"tag_name\":\"draft\",\"draft\":true},"
                + "{\"tag_name\":\"spoof\",\"html_url\":\"https://example.com/releases/tag/x\"}]";
        List<GitHubReleaseChecker.Release> releases = GitHubReleaseChecker.parse(json);
        assertEquals(2, releases.size());
        assertEquals("Stable 2 (v2)", releases.get(0).displayName());
        assertTrue(releases.get(0).url.endsWith("/releases/tag/v2"));
        assertEquals("", releases.get(1).url);
    }

    @Test(expected = JSONException.class)
    public void rejectsMalformedReleaseJson() throws Exception {
        GitHubReleaseChecker.parse("{");
    }

    @Test public void refusesNonOfficialAndUnencryptedLinks() {
        assertEquals("", GitHubReleaseChecker.safeReleaseUrl("http://github.com/Herbertkickelt/fullaicontr/releases/tag/v1"));
        assertEquals("", GitHubReleaseChecker.safeReleaseUrl("https://evil.example/Herbertkickelt/fullaicontr/releases/tag/v1"));
    }
}
