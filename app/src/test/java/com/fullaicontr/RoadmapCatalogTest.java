package com.fullaicontr;

import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class RoadmapCatalogTest {
    @Test public void stableIdsAreUniqueAndCoverAllEightyRoadmapItems() {
        assertEquals(80, RoadmapCatalog.size());
        assertTrue(RoadmapCatalog.hasUniqueIds());
    }

    @Test public void defaultsDistinguishImplementedPartialAndPlannedWork() {
        assertEquals("done", RoadmapCatalog.defaultStatus("k01-line-numbers-goto"));
        assertEquals("done", RoadmapCatalog.defaultStatus("k50-workspace-storage-overview"));
        assertEquals("progress", RoadmapCatalog.defaultStatus("g06-desktop-editor"));
        assertEquals("progress", RoadmapCatalog.defaultStatus("k02-code-folding"));
        assertEquals("progress", RoadmapCatalog.defaultStatus("k03-minimap"));
        assertEquals("done", RoadmapCatalog.defaultStatus("k22-indentation-settings"));
        assertEquals("done", RoadmapCatalog.defaultStatus("k18-branch-selection"));
        assertEquals("progress", RoadmapCatalog.defaultStatus("k04-completion"));
        assertEquals("progress", RoadmapCatalog.defaultStatus("k05-snippets-tab-stops"));
        assertEquals("progress", RoadmapCatalog.defaultStatus("k06-json-xml-whitespace-formatting"));
        assertEquals("progress", RoadmapCatalog.defaultStatus("k07-quick-fixes"));
        assertEquals("progress", RoadmapCatalog.defaultStatus("k08-file-symbol-outline"));
        assertEquals("progress", RoadmapCatalog.defaultStatus("k09-breadcrumb-navigation"));
        assertEquals("progress", RoadmapCatalog.defaultStatus("k12-regex-search"));
        assertEquals("progress", RoadmapCatalog.defaultStatus("k19-reopen-files"));
        assertEquals("progress", RoadmapCatalog.defaultStatus("k23-bracket-matching"));
        assertEquals("progress", RoadmapCatalog.defaultStatus("k28-pinned-tabs"));
        assertEquals("progress", RoadmapCatalog.defaultStatus("g07-git-hunk-workflow"));
        assertEquals("planned", RoadmapCatalog.defaultStatus("g01-language-server"));
    }
}
