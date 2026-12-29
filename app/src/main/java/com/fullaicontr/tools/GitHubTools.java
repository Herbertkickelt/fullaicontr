package com.fullaicontr.tools;

import com.fullaicontr.AgentLoop;
import com.fullaicontr.GitHubApi;
import com.fullaicontr.Prefs;
import com.fullaicontr.PushSnapshot;
import com.fullaicontr.Workspace;
import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * github_push-Tool (Agent integriert GitHub): pusht das AKTIVE Projekt als EINEN Commit
 * ins verknüpfte GitHub-Repo (Git-Data-API, gleicher Flow wie der Push-Button in der
 * GitHubActivity). Voraussetzungen: GitHub-Token + Projekt↔Repo-Verknüpfung (Prefs).
 *
 * Der Agent lernt fehlende Voraussetzungen aus dem fail-Text (Root-Cause-Stil der App),
 * statt dass das Tool stillschweigend aus dem Schema verschwindet. Gated über
 * ToolRegistry.APPROVAL (schreibt nach außen). CANCELLED wird zwischen Blobs und vor
 * Tree/Commit/Ref geprüft – Abbruch NACH Ref-Update ist ein gültiger Push (idempotent
 * beim nächsten Versuch: Diff läuft gegen den Remote-Tree).
 *
 * Precondition-Check und Ergebnis-Text sind reine Statik (GitHubToolsTest, JVM);
 * der Netz-Teil läuft synchron im Agent-Thread.
 */
public class GitHubTools {

    private GitHubTools() {}

    /**
     * Precondition (rein, testbar): null = alles da; sonst menschenlesbare Fehlerursache.
     * Reihenfolge: Token → aktives Projekt → Repo-Verknüpfung → Format.
     */
    public static String precheck(String token, String project, String repoLink) {
        if (token == null || token.trim().isEmpty())
            return "Kein GitHub-Token hinterlegt – in den Einstellungen unter 🐙 GitHub eintragen.";
        if (project == null || project.trim().isEmpty())
            return "Kein aktives Projekt – im Datei-Explorer (📂) ein Projekt wählen.";
        if (repoLink == null || repoLink.trim().isEmpty())
            return "Projekt \"" + project + "\" ist mit keinem GitHub-Repo verknüpft – in den Einstellungen unter 🐙 GitHub verknüpfen.";
        if (GitHubApi.splitOwnerRepo(repoLink) == null)
            return "Ungültige Repo-Verknüpfung: \"" + repoLink + "\" (Format: owner/repo)";
        return null;
    }

    /** Ergebnis-Text (rein, testbar): synchron-Meldung oder Commit-Zusammenfassung; ignoredPaths = Zahl der durch .gitignore ausgeschlossenen Pfade (0 = kein Hinweis). */
    static String statusText(PushSnapshot.Diff d, String ownerRepo, String branch, String commitSha, int ignoredPaths) {
        String note = ignoredPaths <= 0 ? "" : " · 🚫 " + ignoredPaths + " Pfad(e) durch .gitignore ausgeschlossen";
        if (d == null || d.isEmpty()) return "Repo und Projekt sind synchron – nichts zu pushen." + note;
        String sha8 = commitSha == null ? "" : commitSha.substring(0, Math.min(8, commitSha.length()));
        return "Push: 1 Commit (" + d.summary() + ") → " + ownerRepo + "@" + branch
                + (sha8.isEmpty() ? "" : " (" + sha8 + ")") + note;
    }

    /**
     * Der eigentliche Push (Netz; läuft im Agent-Thread, Approval wurde vorher geprüft).
     * Fehler pro Datei sammeln und als fail melden – Commits werden nur bei komplett
     * erfolgreicher Blob-Übertragung erstellt (atomar aus Agent-Sicht).
     */
    /** Effektiver Push/Pull-Branch: Projekt-Override gewinnt, sonst Repo-Default ("" → "main"). Rein, testbar. */
    public static String effectiveBranch(String override, String defaultBranch) {
        String o = override == null ? "" : override.trim();
        if (!o.isEmpty()) return o;
        String d = defaultBranch == null ? "" : defaultBranch.trim();
        return d.isEmpty() ? "main" : d;
    }

    /** Commit-Message für den Auto-Push nach einem Agent-Lauf: "Agent: <erste Zeile der Aufgabe, max 60>" (rein, testbar). */
    public static String autoPushMessage(String userText) {
        String t = userText == null ? "" : userText.trim();
        int nl = t.indexOf('\n');
        if (nl >= 0) t = t.substring(0, nl);
        if (t.length() > 60) t = t.substring(0, 60) + "…";
        return "Agent: " + (t.isEmpty() ? "Aufgabe" : t);
    }

    public static ToolResult push(Workspace ws, Prefs prefs, String message) {
        try {
            String project = ws == null ? "" : ws.getActiveProject();
            String link = (project.isEmpty() || prefs == null) ? "" : prefs.getGitHubRepo(project);
            String token = prefs == null ? "" : prefs.getGitHubToken();
            String err = precheck(token, project, link);
            if (err != null) return ToolResult.fail(err);

            String[] or = GitHubApi.splitOwnerRepo(link);
            if (message == null || message.trim().isEmpty())
                message = "Update von FullAiContr (" + project + ")";

            PushSnapshot.ScanResult scan = PushSnapshot.scanGitFull(ws, project);
            Map<String, String> local = scan.files;
            if (local.size() > GitHubApi.MAX_PUSH_FILES)
                return ToolResult.fail("Zu viele Dateien (" + local.size() + " > " + GitHubApi.MAX_PUSH_FILES + ") – Push abgelehnt");
            final int ignoredPaths = scan.ignored;

            // Branch: Projekt-Override (z.B. Agent-Experiment-Branch) gewinnt, sonst Repo-Default
            String branchOverride = prefs == null ? "" : prefs.getGitHubBranch(project);
            GitHubApi.GH<GitHubApi.RepoInfo> info = GitHubApi.repoInfo(token, or[0], or[1]);
            if (!info.isOk()) return ToolResult.fail("GitHub: " + info.error);
            final String branch = effectiveBranch(branchOverride, info.data.defaultBranch);

            final String parentSha, baseTree;
            final Map<String, String> remoteMap;
            GitHubApi.GH<String> head = GitHubApi.getHeadSha(token, or[0], or[1], branch);
            if (head.isOk()) {
                parentSha = head.data;
                GitHubApi.GH<String> treeSha = GitHubApi.getTreeShaOfCommit(token, or[0], or[1], parentSha);
                if (!treeSha.isOk()) return ToolResult.fail("GitHub: " + treeSha.error);
                baseTree = treeSha.data;
                GitHubApi.GH<Map<String, String>> tree = GitHubApi.getTree(token, or[0], or[1], baseTree);
                if (!tree.isOk()) return ToolResult.fail("GitHub: " + tree.error);
                remoteMap = tree.data;
            } else {
                parentSha = null;   // Branch existiert nicht → Initial-Commit
                baseTree = null;
                remoteMap = new TreeMap<>();
            }

            PushSnapshot.Diff d = PushSnapshot.diff(remoteMap, local);
            if (d.isEmpty()) return ToolResult.ok(statusText(null, link, branch, null, ignoredPaths));

            // Blobs für neue/geänderte Dateien
            File projDir = new File(new File(ws.getWorkspaceRoot(), Workspace.PROJECTS_DIR), project);
            List<String[]> entries = new ArrayList<>();
            List<String> errors = new ArrayList<>();
            List<String> putPaths = new ArrayList<>();
            putPaths.addAll(d.added);
            putPaths.addAll(d.changed);
            for (String path : putPaths) {
                if (AgentLoop.CANCELLED) return ToolResult.fail("(Abgebrochen vor Push)");
                try {
                    File f = new File(projDir, path.replace('/', File.separatorChar));
                    if (f.length() > GitHubApi.MAX_FILE_BYTES) {
                        errors.add(path + ": Datei zu groß (>" + (GitHubApi.MAX_FILE_BYTES / 1024 / 1024) + " MB)");
                        continue;
                    }
                    byte[] content = Files.readAllBytes(f.toPath());
                    GitHubApi.GH<String> blob = GitHubApi.createBlob(token, or[0], or[1], content);
                    if (!blob.isOk()) { errors.add(path + ": " + blob.error); continue; }
                    entries.add(new String[]{path, blob.data});
                } catch (Exception e) {
                    errors.add(path + ": " + (e.getMessage() == null ? e.toString() : e.getMessage()));
                }
            }
            if (!errors.isEmpty())
                return ToolResult.fail("Push abgebrochen – Fehler (" + errors.size() + "):\n" + join(errors, 10));
            for (String path : d.deleted) entries.add(new String[]{path, null});
            if (entries.isEmpty()) return ToolResult.ok(statusText(null, link, branch, null, ignoredPaths));

            if (AgentLoop.CANCELLED) return ToolResult.fail("(Abgebrochen vor Commit)");
            GitHubApi.GH<String> tree = GitHubApi.createTree(token, or[0], or[1], baseTree, entries);
            if (!tree.isOk()) return ToolResult.fail("GitHub Tree: " + tree.error);
            GitHubApi.GH<String> commit = GitHubApi.createCommit(token, or[0], or[1], message, tree.data, parentSha);
            if (!commit.isOk()) return ToolResult.fail("GitHub Commit: " + commit.error);
            if (AgentLoop.CANCELLED) return ToolResult.fail("(Abgebrochen nach Commit-Erstellung, vor Branch-Update)");
            GitHubApi.GH<String> ref = parentSha != null
                    ? GitHubApi.updateRef(token, or[0], or[1], branch, commit.data)
                    : GitHubApi.createRef(token, or[0], or[1], branch, commit.data);
            if (!ref.isOk()) return ToolResult.fail("GitHub Branch-Update: " + ref.error);

            // Snapshot pflegen (Offline-Status „zuletzt gepusht“)
            Map<String, String> newSnap = new TreeMap<>(remoteMap);
            for (String[] e : entries) {
                if (e[1] == null) newSnap.remove(e[0]);
                else newSnap.put(e[0], local.get(e[0]));
            }
            try { PushSnapshot.store(ws, project, newSnap); } catch (Exception ignored) { }

            return ToolResult.ok(statusText(d, link, branch, commit.data, ignoredPaths));
        } catch (Exception e) {
            return ToolResult.fail("github_push: " + (e.getMessage() == null ? e.toString() : e.getMessage()));
        }
    }

    private static String join(List<String> l, int max) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < l.size() && i < max; i++) sb.append("\n• ").append(l.get(i));
        if (l.size() > max) sb.append("\n• … (").append(l.size() - max).append(" weitere)");
        return sb.toString();
    }
}
