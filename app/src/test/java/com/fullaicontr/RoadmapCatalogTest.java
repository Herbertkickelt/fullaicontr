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
        assertEquals("done", RoadmapCatalog.defaultStatus("g12-test-explorer"));
        assertEquals("done", RoadmapCatalog.defaultStatus("g13-ci-cd"));
        assertEquals("done", RoadmapCatalog.defaultStatus("g17-run-checkpoints-replay"));
        assertEquals("done", RoadmapCatalog.defaultStatus("g19-background-agent-resume"));
        assertEquals("done", RoadmapCatalog.defaultStatus("g22-model-router"));
        assertEquals("done", RoadmapCatalog.defaultStatus("g23-skills-prompt-packs"));
        assertEquals("done", RoadmapCatalog.defaultStatus("g24-onboarding-templates"));
        assertEquals("done", RoadmapCatalog.defaultStatus("g25-team-review"));
        assertEquals("done", RoadmapCatalog.defaultStatus("g26-offline-models"));
        assertEquals("done", RoadmapCatalog.defaultStatus("g27-mobile-workbench"));
        assertEquals("progress", RoadmapCatalog.defaultStatus("g29-plugin-sdk"));
        assertEquals("progress", RoadmapCatalog.defaultStatus("g30-release-update-telemetry"));
        assertEquals("done", RoadmapCatalog.defaultStatus("g14-run-profiles-environment"));
        assertEquals("done", RoadmapCatalog.defaultStatus("k17-git-file-status"));
        assertEquals("done", RoadmapCatalog.defaultStatus("k44-rerun-single-test"));
        assertEquals("done", RoadmapCatalog.defaultStatus("k45-test-filter"));
        assertEquals("done", RoadmapCatalog.defaultStatus("k46-run-environment-variables"));
        assertEquals("done", RoadmapCatalog.defaultStatus("k25-parameter-help"));
        assertEquals("done", RoadmapCatalog.defaultStatus("k26-inlay-hints"));
        assertEquals("done", RoadmapCatalog.defaultStatus("k32-keyboard-shortcuts"));
        assertEquals("done", RoadmapCatalog.defaultStatus("k43-network-reconnect"));
        assertEquals("done", RoadmapCatalog.defaultStatus("k37-action-error-notifications"));
        assertEquals("done", RoadmapCatalog.defaultStatus("k15-git-blame"));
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
        assertEquals("done", RoadmapCatalog.defaultStatus("k09-breadcrumb-navigation"));
        assertEquals("done", RoadmapCatalog.defaultStatus("k12-regex-search"));
        assertEquals("done", RoadmapCatalog.defaultStatus("k19-reopen-files"));
        assertEquals("done", RoadmapCatalog.defaultStatus("k23-bracket-matching"));
        assertEquals("done", RoadmapCatalog.defaultStatus("k28-pinned-tabs"));
        assertEquals("progress", RoadmapCatalog.defaultStatus("k24-hover-documentation"));
        assertEquals("done", RoadmapCatalog.defaultStatus("k27-favorites"));
        assertEquals("done", RoadmapCatalog.defaultStatus("k34-editor-themes"));
        assertEquals("done", RoadmapCatalog.defaultStatus("k35-font-zoom-accessibility"));
        assertEquals("done", RoadmapCatalog.defaultStatus("k36-status-line"));
        assertEquals("done", RoadmapCatalog.defaultStatus("k38-copy-open-path"));
        assertEquals("done", RoadmapCatalog.defaultStatus("k39-open-in-external-app"));
        assertEquals("done", RoadmapCatalog.defaultStatus("k40-filesystem-watcher"));
        assertEquals("done", RoadmapCatalog.defaultStatus("k29-drag-drop-tabs"));
        assertEquals("done", RoadmapCatalog.defaultStatus("k20-encoding-selection"));
        assertEquals("done", RoadmapCatalog.defaultStatus("k21-line-ending-selection"));
        assertEquals("done", RoadmapCatalog.defaultStatus("k48-local-activity-logs"));
        assertEquals("done", RoadmapCatalog.defaultStatus("k33-configurable-keymaps"));
        assertEquals("progress", RoadmapCatalog.defaultStatus("k30-multicursor"));
        assertEquals("done", RoadmapCatalog.defaultStatus("k49-update-rollback-hints"));
        assertEquals("progress", RoadmapCatalog.defaultStatus("g07-git-hunk-workflow"));
        assertEquals("progress", RoadmapCatalog.defaultStatus("g28-accessibility"));
        assertEquals("done", RoadmapCatalog.defaultStatus("k15-git-blame"));
        assertEquals("done", RoadmapCatalog.defaultStatus("k16-git-stash"));
        assertEquals("done", RoadmapCatalog.defaultStatus("k37-action-error-notifications"));
        assertEquals("done", RoadmapCatalog.defaultStatus("k43-network-reconnect"));
        assertEquals("planned", RoadmapCatalog.defaultStatus("g01-language-server"));
    }
}
