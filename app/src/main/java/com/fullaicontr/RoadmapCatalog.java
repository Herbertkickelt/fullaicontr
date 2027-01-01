package com.fullaicontr;

import java.util.HashSet;
import java.util.Set;

/** Stable roadmap identifiers and conservative defaults for the displayed roadmap order. */
final class RoadmapCatalog {
    private static final String[] IDS = {
            "g01-language-server", "g02-runtime-debugger", "g03-repo-map-symbol-index",
            "g04-semantic-project-search", "g05-multifile-editor", "g06-desktop-editor",
            "g07-git-hunk-workflow", "g08-branch-rebase-cherry-pick", "g09-three-way-merge",
            "g10-mcp-tool-gateway", "g11-streaming-pty-terminal", "g12-test-explorer",
            "g13-ci-cd", "g14-run-profiles-environment", "g15-security-license-scan",
            "g16-approval-sandbox-audit", "g17-run-checkpoints-replay", "g18-task-queue",
            "g19-background-agent-resume", "g20-encrypted-device-sync", "g21-context-budget",
            "g22-model-router", "g23-skills-prompt-packs", "g24-onboarding-templates",
            "g25-team-review", "g26-offline-models", "g27-mobile-workbench",
            "g28-accessibility", "g29-plugin-sdk", "g30-release-update-telemetry",
            "k01-line-numbers-goto", "k02-code-folding", "k03-minimap", "k04-completion",
            "k05-snippets-tab-stops", "k06-json-xml-whitespace-formatting", "k07-quick-fixes",
            "k08-file-symbol-outline", "k09-breadcrumb-navigation", "k10-project-text-search",
            "k11-search-replace", "k12-regex-search", "k13-unified-diff", "k14-merge-markers",
            "k15-git-blame", "k16-git-stash", "k17-git-file-status", "k18-branch-selection",
            "k19-reopen-files", "k20-encoding-selection", "k21-line-ending-selection",
            "k22-indentation-settings", "k23-bracket-matching", "k24-hover-documentation",
            "k25-parameter-help", "k26-inlay-hints", "k27-favorites", "k28-pinned-tabs",
            "k29-drag-drop-tabs", "k30-multicursor", "k31-filtered-command-palette",
            "k32-keyboard-shortcuts", "k33-configurable-keymaps", "k34-editor-themes",
            "k35-font-zoom-accessibility", "k36-status-line", "k37-action-error-notifications",
            "k38-copy-open-path", "k39-open-in-external-app", "k40-filesystem-watcher",
            "k41-debounced-autosave", "k42-session-recovery", "k43-network-reconnect",
            "k44-rerun-single-test", "k45-test-filter", "k46-run-environment-variables",
            "k47-secret-redaction", "k48-local-activity-logs", "k49-update-rollback-hints",
            "k50-workspace-storage-overview"
    };

    private static final Set<String> DONE = set(
            "g05-multifile-editor", "g21-context-budget", "k01-line-numbers-goto",
            "k10-project-text-search", "k11-search-replace", "k13-unified-diff",
            "k14-merge-markers", "k31-filtered-command-palette", "k41-debounced-autosave",
            "k42-session-recovery", "k47-secret-redaction", "k50-workspace-storage-overview",
            "k22-indentation-settings", "k18-branch-selection", "k09-breadcrumb-navigation",
            "k12-regex-search", "k19-reopen-files", "k23-bracket-matching",
            "k28-pinned-tabs", "k27-favorites", "k34-editor-themes",
            "k35-font-zoom-accessibility", "k36-status-line", "k38-copy-open-path",
            "k39-open-in-external-app", "k40-filesystem-watcher", "k29-drag-drop-tabs",
            "k20-encoding-selection", "k21-line-ending-selection",
            "k48-local-activity-logs", "g12-test-explorer",
            "g13-ci-cd",
            "g14-run-profiles-environment", "k17-git-file-status",
            "g17-run-checkpoints-replay", "g19-background-agent-resume",
            "g22-model-router", "g23-skills-prompt-packs", "g25-team-review",
            "g27-mobile-workbench", "g26-offline-models",
            "g24-onboarding-templates",
            "k44-rerun-single-test", "k45-test-filter", "k46-run-environment-variables",
            "k25-parameter-help", "k26-inlay-hints", "k32-keyboard-shortcuts",
            "k43-network-reconnect", "k37-action-error-notifications", "k15-git-blame",
            "k16-git-stash", "k33-configurable-keymaps", "k49-update-rollback-hints");
    private static final Set<String> IN_PROGRESS = set(
            "g07-git-hunk-workflow", "g09-three-way-merge",
            "g06-desktop-editor",
            "g15-security-license-scan",
            "g16-approval-sandbox-audit",
            "g29-plugin-sdk", "g30-release-update-telemetry",
            "g03-repo-map-symbol-index", "g28-accessibility",
            "k02-code-folding", "k03-minimap",
            "k04-completion", "k05-snippets-tab-stops",
            "k07-quick-fixes", "k08-file-symbol-outline",
            "k24-hover-documentation",
            "k30-multicursor",
            "k16-git-stash");
    private static final Set<String> PARTIAL_SMALL = set("k06-json-xml-whitespace-formatting");

    private RoadmapCatalog() { }

    static String idAt(int index) {
        if (index < 0 || index >= IDS.length) throw new IndexOutOfBoundsException("roadmap index");
        return IDS[index];
    }

    static int size() {
        return IDS.length;
    }

    static String defaultStatus(String id) {
        if (DONE.contains(id)) return "done";
        if (IN_PROGRESS.contains(id)) return "progress";
        if (PARTIAL_SMALL.contains(id)) return "progress";
        return "planned";
    }

    static boolean hasUniqueIds() {
        Set<String> unique = new HashSet<>();
        for (String id : IDS) {
            if (id == null || id.trim().isEmpty() || !unique.add(id)) return false;
        }
        return true;
    }

    private static Set<String> set(String... values) {
        Set<String> result = new HashSet<>();
        for (String value : values) result.add(value);
        return result;
    }
}
