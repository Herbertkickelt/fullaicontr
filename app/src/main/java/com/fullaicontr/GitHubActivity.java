package com.fullaicontr;

import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextWatcher;
import android.text.style.ForegroundColorSpan;
import android.util.TypedValue;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.appcompat.widget.Toolbar;
import java.io.File;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * GitHub-Screen (K12): Login via Personal Access Token (wird gemerkt, verschlüsselt),
 * Repo-Liste + Repo-Panel mit Commit-Log, Klonen als Projekt (zipball → importZipFlat),
 * Push des aktiven Projekts (Diff gegen den letzten Push-Snapshot → Contents-API) und
 * Verknüpfung Projekt ↔ Repo (Prefs). Netzwerk-Calls laufen in EINEM Hintergrund-Thread
 * (Executor); UI-Updates via runOnUiThread. busy-Flag verhindert parallele Läufe.
 *
 * V1-Bewusstsein: Push legt/ändert/löscht Dateien einzeln via Contents-API (jede Datei
 * ein Commit auf dem Default-Branch); Pull in ein BESTEHENDES Projekt kommt später –
 * Klonen erzeugt immer ein frisches Projekt.
 */
public class GitHubActivity extends AppCompatActivity {

    private Prefs prefs;
    private LinearLayout rows;
    private EditText tokenInput;
    private TextView loginStatus;
    private LinearLayout linkBoxView;      // Verknüpfungs-Karte (wird bei Änderung ersetzt)
    private LinearLayout repoListBox;
    private LinearLayout repoPanel;
    private final ExecutorService net = Executors.newSingleThreadExecutor();
    private volatile boolean busy = false;

    private List<GitHubApi.RepoInfo> repos = new ArrayList<>();
    private GitHubApi.RepoInfo selectedRepo;   // aktuell angezeigtes Repo (Panel)

    private static final long MAX_FILE_BYTES = GitHubApi.MAX_FILE_BYTES;   // Push-Cap pro Datei (zentral in GitHubApi)

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = new Prefs(this);
        if (prefs.getDarkMode()) AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES);
        else AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_NO);
        CrashLog.install(this);
        setContentView(R.layout.activity_github);

        Toolbar toolbar = findViewById(R.id.toolbar);
        setSupportActionBar(toolbar);
        if (getSupportActionBar() != null) getSupportActionBar().setDisplayHomeAsUpEnabled(true);
        toolbar.setNavigationOnClickListener(v -> finish());

        rows = findViewById(R.id.ghRows);
        buildUi();

        // Token bereits hinterlegt -> automatisch anmelden und Repos laden
        if (!prefs.getGitHubToken().isEmpty() && !prefs.getGitHubLogin().isEmpty()) {
            loginStatus.setText("🐙 Angemeldet als " + prefs.getGitHubLogin() + " – Repos werden geladen …");
            loadRepos();
        }
    }

    @Override
    protected void onDestroy() {
        net.shutdownNow();
        super.onDestroy();
    }

    // =====================================================================================
    // UI-Aufbau (dynamisch, Stil der App)
    // =====================================================================================

    private void buildUi() {
        int pad = (int) (8 * getResources().getDisplayMetrics().density);

        TextView loginTitle = title("🔐 Login (Personal Access Token)");
        rows.addView(loginTitle);
        rows.addView(note("Token mit Repo-Rechten auf github.com erstellen (Settings → Developer settings → "
                + "Fine-grained/Classic Token, Scope: Contents read & write). Wird verschlüsselt gespeichert."));

        tokenInput = new EditText(this);
        tokenInput.setHint("ghp_… / github_pat_…");
        tokenInput.setText(prefs.getGitHubToken());
        tokenInput.setTextSize(13);
        tokenInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        tokenInput.setBackgroundResource(R.drawable.chip_bg);
        rows.addView(tokenInput);

        LinearLayout loginRow = new LinearLayout(this);
        loginRow.setOrientation(LinearLayout.HORIZONTAL);
        Button loginBtn = new Button(this);
        loginBtn.setText("Anmelden & Repos laden");
        loginBtn.setOnClickListener(v -> {
            String t = tokenInput.getText().toString().trim();
            prefs.setGitHubToken(t);
            if (t.isEmpty()) { Toast.makeText(this, "Kein Token eingetragen", Toast.LENGTH_SHORT).show(); return; }
            prefs.setGitHubLogin("");   // neu verifizieren
            loginStatus.setText("⏳ Token wird geprüft …");
            loadRepos();
        });
        loginRow.addView(loginBtn);
        Button logoutBtn = new Button(this);
        logoutBtn.setText("Abmelden");
        logoutBtn.setOnClickListener(v -> {
            prefs.setGitHubToken("");
            prefs.setGitHubLogin("");
            repos.clear();
            selectedRepo = null;
            rebuildLists();
            loginStatus.setText("⚪ Nicht angemeldet");
            tokenInput.setText("");
            Toast.makeText(this, "GitHub-Token gelöscht", Toast.LENGTH_SHORT).show();
        });
        loginRow.addView(logoutBtn);
        rows.addView(loginRow);

        loginStatus = new TextView(this);
        loginStatus.setTextSize(13);
        loginStatus.setPadding(0, pad, 0, pad);
        loginStatus.setText(prefs.getGitHubLogin().isEmpty() ? "⚪ Nicht angemeldet" : "🐙 Angemeldet als " + prefs.getGitHubLogin());
        rows.addView(loginStatus);

        // 🔗 Verknüpfung aktives Projekt
        rows.addView(title("🔗 Aktives Projekt ↔ Repo"));
        linkBoxView = (LinearLayout) linkBox();
        rows.addView(linkBoxView);

        // Repo-Liste
        rows.addView(title("📦 Deine Repos"));
        repoListBox = new LinearLayout(this);
        repoListBox.setOrientation(LinearLayout.VERTICAL);
        rows.addView(repoListBox);

        // Repo-Panel (Info + Commits + Aktionen)
        rows.addView(title("🐙 Repo"));
        repoPanel = new LinearLayout(this);
        repoPanel.setOrientation(LinearLayout.VERTICAL);
        rows.addView(repoPanel);

        rebuildLists();
    }

    /** Verknüpfungs-Karte: aktives Projekt ↔ gemerktes Repo + Push-Button. */
    private View linkBox() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundResource(R.drawable.chip_bg);
        int pad = (int) (8 * getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad, pad, pad);

        String project = prefs.getActiveProject();
        String ownerRepo = project.isEmpty() ? "" : prefs.getGitHubRepo(project);
        TextView t = new TextView(this);
        t.setTextSize(13);
        if (project.isEmpty()) {
            t.setText("Kein aktives Projekt – im Datei-Explorer (📂) ein Projekt wählen.");
        } else if (ownerRepo.isEmpty()) {
            t.setText("📁 Projekt „" + project + "“ ist noch mit keinem Repo verknüpft – unten ein Repo wählen und „Verknüpfen“ tippen.");
        } else {
            t.setText("📁 " + project + "  ↔  🐙 " + ownerRepo);
        }
        box.addView(t);

        // 📊 Offline-Status: Änderungen seit letztem Push (Snapshot) – echte Remote-Prüfung macht der Push
        if (!project.isEmpty() && !ownerRepo.isEmpty()) {
            final TextView status = new TextView(this);
            status.setTextSize(12);
            status.setText("…");
            box.addView(status);
            final Workspace ws = new Workspace(this);
            final String proj = project;
            new Thread(() -> {
                Map<String, String> last = PushSnapshot.load(ws, proj);
                String text;
                if (last == null) {
                    text = "◯ Noch nie von hier gepusht";
                } else {
                    PushSnapshot.Diff d = PushSnapshot.diff(last, PushSnapshot.scanGit(ws, proj));
                    text = d.isEmpty() ? "✅ Lokal wie beim letzten Push" : "📤 " + d.size() + " Datei(en) seit letztem Push geändert";
                }
                final String fText = text;
                runOnUiThread(() -> { if (status.getParent() != null) status.setText(fText); });
            }, "gh-offline-status").start();

            // ⑂ Branch-Verwaltung (K12 #3): Projekt-Branch wählen/neu anlegen; leer = Repo-Default
            Button branchBtn = new Button(this);
            String curBranch = prefs.getGitHubBranch(project);
            branchBtn.setText("⑂ Branch: " + (curBranch.isEmpty() ? "(Repo-Standard)" : curBranch) + " – wechseln/anlegen");
            branchBtn.setOnClickListener(v -> showBranchDialog(project, ownerRepo));
            box.addView(branchBtn);
        }

        if (!project.isEmpty() && !ownerRepo.isEmpty()) {
            Button pushBtn = new Button(this);
            pushBtn.setText("📤 Projekt „" + project + "“ nach " + ownerRepo + " pushen (1 Commit)");
            pushBtn.setOnClickListener(v -> startPush(ownerRepo));
            box.addView(pushBtn);
            Button pullBtn = new Button(this);
            pullBtn.setText("📥 Repo-Stand ins Projekt ziehen (Pull/Update)");
            pullBtn.setOnClickListener(v -> startPull(ownerRepo));
            box.addView(pullBtn);
            Button unlinkBtn = new Button(this);
            unlinkBtn.setText("Verknüpfung lösen");
            unlinkBtn.setOnClickListener(v -> {
                prefs.setGitHubRepo(project, "");
                refreshLinkBoxes();
                Toast.makeText(this, "Verknüpfung gelöst", Toast.LENGTH_SHORT).show();
            });
            box.addView(unlinkBtn);
        }
        return box;
    }

    private void refreshLinkBoxes() {
        int idx = rows.indexOfChild(linkBoxView);
        if (idx < 0) idx = 0;
        rows.removeView(linkBoxView);
        linkBoxView = (LinearLayout) linkBox();
        rows.addView(linkBoxView, idx);
    }

    private TextView title(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(16);
        t.setTypeface(null, android.graphics.Typeface.BOLD);
        int pad = (int) (10 * getResources().getDisplayMetrics().density);
        t.setPadding(0, pad, 0, pad / 2);
        return t;
    }

    private TextView note(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(12);
        t.setPadding(0, (int) (6 * getResources().getDisplayMetrics().density), 0, (int) (6 * getResources().getDisplayMetrics().density));
        return t;
    }

    // =====================================================================================
    // Login + Repo-Liste
    // =====================================================================================

    private void loadRepos() {
        if (busy) return;
        busy = true;
        final String token = prefs.getGitHubToken();
        net.execute(() -> {
            GitHubApi.GH<GitHubApi.RepoUser> user = GitHubApi.verifyToken(token);
            if (!user.isOk()) {
                ui(() -> { loginStatus.setText("❌ " + user.error); busy = false; });
                return;
            }
            prefs.setGitHubLogin(user.data.login);
            GitHubApi.GH<List<GitHubApi.RepoInfo>> list = GitHubApi.listRepos(token);
            if (!list.isOk()) {
                ui(() -> { loginStatus.setText("❌ " + list.error); busy = false; });
                return;
            }
            repos = list.data;
            ui(() -> {
                loginStatus.setText("🐙 Angemeldet als " + user.data.login + (user.data.name != null && !user.data.name.isEmpty() ? " (" + user.data.name + ")" : "")
                        + "  ·  " + repos.size() + " Repos");
                rebuildLists();
                busy = false;
            });
        });
    }

    private void rebuildLists() {
        repoListBox.removeAllViews();
        if (repos.isEmpty()) {
            repoListBox.addView(note(reposWereLoaded() ? "Keine Repos gefunden (Token-Rechte?)" : "Noch nicht geladen – oben anmelden."));
        }
        for (GitHubApi.RepoInfo r : repos) {
            repoListBox.addView(repoCard(r));
        }
        rebuildPanel();
    }

    private boolean reposWereLoaded() { return !prefs.getGitHubLogin().isEmpty() && !busy; }

    private View repoCard(GitHubApi.RepoInfo r) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.chip_bg);
        int pad = (int) (8 * getResources().getDisplayMetrics().density);
        card.setPadding(pad, pad, pad, pad);
        card.setClickable(true);

        TextView name = new TextView(this);
        name.setText((r.privateRepo ? "🔒 " : "🌐 ") + r.fullName + (r.stargazers > 0 ? "  ⭐ " + r.stargazers : ""));
        name.setTextSize(14);
        name.setTypeface(null, android.graphics.Typeface.BOLD);
        card.addView(name);

        if (!r.description.isEmpty()) {
            TextView d = new TextView(this);
            d.setText(r.description);
            d.setTextSize(12);
            card.addView(d);
        }
        TextView meta = new TextView(this);
        meta.setText("⑂ " + (r.defaultBranch.isEmpty() ? "main?" : r.defaultBranch)
                + (r.pushedAt.isEmpty() ? "" : "  ·  letzter Push: " + fmtDate(r.pushedAt)));
        meta.setTextSize(11);
        card.addView(meta);

        card.setOnClickListener(v -> selectRepo(r));
        return card;
    }

    /**
     * ⑂ Branch-Dialog: Remote-Branches listen ( Hintergrund), Auswahl = Override; plus
     * "Neuen Branch anlegen" (Name eingeben – beim nächsten Push via Git-Data-API erzeugt)
     * und "Repo-Standard nutzen" (Override löschen).
     */
    private void showBranchDialog(String project, String ownerRepo) {
        if (busy) return;
        busy = true;
        final String token = prefs.getGitHubToken();
        String[] or = GitHubApi.splitOwnerRepo(ownerRepo);
        if (or == null) { busy = false; return; }
        uiStatus("⏳ Branches werden geladen …");
        net.execute(() -> {
            GitHubApi.GH<List<String>> res = GitHubApi.listBranches(token, or[0], or[1]);
            ui(() -> {
                uiStatus("");
                loginStatus.setText("🐙 Angemeldet als " + prefs.getGitHubLogin());
                busy = false;
                if (!res.isOk()) {
                    Toast.makeText(this, "❌ " + res.error, Toast.LENGTH_LONG).show();
                    return;
                }
                final List<String> branches = res.data;
                String cur = prefs.getGitHubBranch(project);
                String[] items = new String[branches.size() + 2];
                for (int i = 0; i < branches.size(); i++)
                    items[i] = (branches.get(i).equals(cur) ? "✓ " : "   ") + branches.get(i);
                items[branches.size()] = "   ➕ Neuen Branch anlegen …";
                items[branches.size() + 1] = (cur.isEmpty() ? "✓ " : "   ") + "↩ Repo-Standard nutzen (" + (selectedRepo != null && !selectedRepo.defaultBranch.isEmpty() ? selectedRepo.defaultBranch : "default") + ")";
                new AlertDialog.Builder(this)
                        .setTitle("⑂ Branch für „" + project + "“")
                        .setItems(items, (d, which) -> {
                            if (which == branches.size()) { askNewBranch(project); return; }
                            if (which == branches.size() + 1) {
                                prefs.setGitHubBranch(project, "");
                            } else {
                                prefs.setGitHubBranch(project, branches.get(which));
                            }
                            refreshLinkBoxes();
                        })
                        .setNegativeButton("Abbrechen", null)
                        .show();
            });
        });
    }

    /** Neuen Branch-Namen abfragen (wird beim nächsten Push via createRef erzeugt). */
    private void askNewBranch(String project) {
        EditText input = new EditText(this);
        input.setHint("z.B. agent-experiment");
        new AlertDialog.Builder(this)
                .setTitle("➕ Neuen Branch")
                .setMessage("Der Branch wird beim nächsten Push angelegt (Initial-Commit auf ihm).")
                .setView(input)
                .setPositiveButton("Übernehmen", (d, w) -> {
                    String name = input.getText().toString().trim();
                    if (name.isEmpty() || name.contains(" ") || name.contains("..")) {
                        Toast.makeText(this, "Ungültiger Branch-Name", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    prefs.setGitHubBranch(project, name);
                    refreshLinkBoxes();
                    Toast.makeText(this, "⑂ Push/Pull nutzen ab jetzt Branch „" + name + "“", Toast.LENGTH_LONG).show();
                })
                .setNegativeButton("Abbrechen", null)
                .show();
    }

    // =====================================================================================
    // Repo-Panel: Info, Commit-Log, Verknüpfen, Klonen
    // =====================================================================================

    private void selectRepo(GitHubApi.RepoInfo r) {
        selectedRepo = r;
        rebuildPanel();
        loadCommits(r);
    }

    private void rebuildPanel() {
        repoPanel.removeAllViews();
        if (selectedRepo == null) {
            repoPanel.addView(note("Kein Repo ausgewählt – oben auf eine Repo-Karte tippen."));
            return;
        }
        int pad = (int) (8 * getResources().getDisplayMetrics().density);

        TextView info = new TextView(this);
        info.setText((selectedRepo.privateRepo ? "🔒 " : "🌐 ") + selectedRepo.fullName
                + "\n⑂ Default-Branch: " + (selectedRepo.defaultBranch.isEmpty() ? "main (angenommen)" : selectedRepo.defaultBranch)
                + (selectedRepo.description.isEmpty() ? "" : "\n" + selectedRepo.description));
        info.setTextSize(13);
        info.setBackgroundResource(R.drawable.chip_bg);
        info.setPadding(pad, pad, pad, pad);
        repoPanel.addView(info);

        // Verknüpfen mit aktuellem Projekt
        String project = prefs.getActiveProject();
        if (!project.isEmpty()) {
            String linked = prefs.getGitHubRepo(project);
            Button linkBtn = new Button(this);
            linkBtn.setText(linked.equals(selectedRepo.fullName)
                    ? "✅ Bereits verknüpft mit „" + project + "“ (erneut verknüpfen)"
                    : "🔗 Mit Projekt „" + project + "“ verknüpfen");
            linkBtn.setOnClickListener(v -> {
                prefs.setGitHubRepo(project, selectedRepo.fullName);
                refreshLinkBoxes();
                rebuildPanel();
                Toast.makeText(this, "Projekt „" + project + "“ ↔ " + selectedRepo.fullName, Toast.LENGTH_SHORT).show();
            });
            repoPanel.addView(linkBtn);
        }

        // Push (wenn verknüpft)
        String ownerRepo = project.isEmpty() ? "" : prefs.getGitHubRepo(project);
        if (selectedRepo.fullName.equals(ownerRepo)) {
            Button pushBtn = new Button(this);
            pushBtn.setText("📤 Push: Projekt „" + project + "“ → " + selectedRepo.fullName);
            pushBtn.setOnClickListener(v -> startPush(selectedRepo.fullName));
            repoPanel.addView(pushBtn);
        }

        // Klonen als neues Projekt
        Button cloneBtn = new Button(this);
        cloneBtn.setText("📥 Repo als neues Projekt klonen");
        cloneBtn.setOnClickListener(v -> askCloneName(selectedRepo));
        repoPanel.addView(cloneBtn);

        Button fileHistoryBtn = new Button(this);
        fileHistoryBtn.setText("🕘 Dateiverlauf anzeigen");
        fileHistoryBtn.setOnClickListener(v -> promptFileHistoryPath(selectedRepo));
        repoPanel.addView(fileHistoryBtn);

        Button ciBtn = new Button(this);
        ciBtn.setText("🧪 GitHub Actions / CI-Status");
        ciBtn.setOnClickListener(v -> showWorkflowRuns(selectedRepo));
        repoPanel.addView(ciBtn);

        Button prBtn = new Button(this);
        prBtn.setText("🔀 Offene Pull Requests");
        prBtn.setOnClickListener(v -> showPullRequests(selectedRepo));
        repoPanel.addView(prBtn);

        // Commit-Log
        TextView logTitle = new TextView(this);
        logTitle.setText("📜 Commit-Log (letzte 20) – tippen für Diff");
        logTitle.setTextSize(13);
        logTitle.setTypeface(null, android.graphics.Typeface.BOLD);
        logTitle.setPadding(0, pad, 0, 0);
        repoPanel.addView(logTitle);

        LinearLayout commitsBox = new LinearLayout(this);
        commitsBox.setOrientation(LinearLayout.VERTICAL);
        commitsBox.setTag("commits");
        commitsBox.addView(note("wird geladen …"));
        repoPanel.addView(commitsBox);
    }

    private void promptFileHistoryPath(GitHubApi.RepoInfo repo) {
        EditText path = new EditText(this);
        path.setSingleLine(true);
        path.setHint("Relativer Repo-Pfad, z. B. app/src/Main.java");
        String branch = selectedBranch(repo);
        new AlertDialog.Builder(this).setTitle("Dateiverlauf")
                .setMessage("Branch: " + (branch.isEmpty() ? "Repo-Standard" : branch)
                        + "\nZeigt Commits, die diese Datei geändert haben.")
                .setView(path).setNegativeButton("Abbrechen", null)
                .setPositiveButton("Laden", (dialog, which) -> {
                    String filePath = path.getText().toString().trim();
                    if (filePath.isEmpty()) {
                        Toast.makeText(this, "Dateipfad fehlt", Toast.LENGTH_SHORT).show();
                    } else {
                        loadFileHistory(repo, filePath);
                    }
                }).show();
    }

    private void loadFileHistory(GitHubApi.RepoInfo repoInfo, String path) {
        if (busy) return;
        String[] ownerRepo = GitHubApi.splitOwnerRepo(repoInfo.fullName);
        if (ownerRepo == null) return;
        busy = true;
        final String token = prefs.getGitHubToken();
        final String owner = ownerRepo[0], repo = ownerRepo[1];
        final String branch = selectedBranch(repoInfo);
        uiStatus("⏳ Dateiverlauf wird geladen …");
        net.execute(() -> {
            GitHubApi.GH<List<GitHubApi.CommitEntry>> res =
                    GitHubApi.listFileCommits(token, owner, repo, branch, path, 30);
            ui(() -> {
                uiStatus("");
                busy = false;
                if (!res.isOk()) {
                    Toast.makeText(this, "❌ " + res.error, Toast.LENGTH_LONG).show();
                    return;
                }
                if (res.data.isEmpty()) {
                    new AlertDialog.Builder(this).setTitle("Dateiverlauf")
                            .setMessage("Keine Commits für „" + path + "“ gefunden.")
                            .setPositiveButton("OK", null).show();
                    return;
                }
                String[] items = new String[res.data.size()];
                for (int i = 0; i < res.data.size(); i++) {
                    GitHubApi.CommitEntry commit = res.data.get(i);
                    items[i] = commit.sha8() + "  " + commit.firstLine()
                            + (commit.author.isEmpty() ? "" : "\n" + commit.author
                            + (commit.date.isEmpty() ? "" : " · " + fmtDate(commit.date)))
                            + (commit.parents.size() > 1 ? "\nMerge commit · parent count: "
                            + commit.parents.size() : "");
                }
                new AlertDialog.Builder(this).setTitle("🕘 Dateiverlauf · " + path)
                        .setItems(items, (dialog, which) ->
                                showCommitDiff(owner, repo, res.data.get(which).sha))
                        .setNeutralButton("Zeilen-Blame", (dialog, which) ->
                                loadFileBlame(repoInfo, path))
                        .setPositiveButton("Schließen", null).show();
            });
        });
    }

    private void loadFileBlame(GitHubApi.RepoInfo repoInfo, String path) {
        if (busy) return;
        String[] ownerRepo = GitHubApi.splitOwnerRepo(repoInfo.fullName);
        if (ownerRepo == null) return;
        busy = true;
        final String owner = ownerRepo[0], repo = ownerRepo[1];
        final String branch = selectedBranch(repoInfo);
        final String token = prefs.getGitHubToken();
        uiStatus("⏳ Zeilen-Blame wird geladen …");
        net.execute(() -> {
            GitHubApi.GH<GitHubApi.BlameResult> res =
                    GitHubApi.fileBlame(token, owner, repo, branch, path);
            ui(() -> {
                uiStatus("");
                busy = false;
                if (!res.isOk()) {
                    Toast.makeText(this, "❌ " + res.error, Toast.LENGTH_LONG).show();
                    return;
                }
                if (res.data.ranges.isEmpty()) {
                    new AlertDialog.Builder(this).setTitle("Zeilen-Blame · " + path)
                            .setMessage("Keine Blame-Daten verfügbar (Datei/Ref fehlt oder Inhalt binär).")
                            .setPositiveButton("OK", null).show();
                    return;
                }
                StringBuilder text = new StringBuilder();
                for (GitHubApi.BlameRange range : res.data.ranges) {
                    text.append(range.startingLine);
                    if (range.endingLine != range.startingLine)
                        text.append("–").append(range.endingLine);
                    text.append("  ").append(range.sha.substring(0, Math.min(8, range.sha.length())))
                            .append("  ").append(range.author.isEmpty() ? "Unbekannt" : range.author)
                            .append(range.date.isEmpty() ? "" : " · " + fmtDate(range.date))
                            .append("\n    ").append(range.message).append('\n');
                }
                if (res.data.truncated) text.append("\n… auf 100 Blame-Bereiche begrenzt.");
                TextView output = new TextView(this);
                output.setText(text.toString());
                output.setTextIsSelectable(true);
                output.setTextSize(13);
                output.setTypeface(android.graphics.Typeface.MONOSPACE);
                output.setPadding(dp(16), dp(12), dp(16), dp(12));
                ScrollView scroll = new ScrollView(this);
                scroll.addView(output);
                new AlertDialog.Builder(this).setTitle("Zeilen-Blame · " + path)
                        .setView(scroll).setPositiveButton("Schließen", null).show();
            });
        });
    }

    private String selectedBranch(GitHubApi.RepoInfo repoInfo) {
        String project = prefs.getActiveProject();
        if (project != null && !project.isEmpty()
                && repoInfo.fullName.equals(prefs.getGitHubRepo(project))) {
            String override = prefs.getGitHubBranch(project);
            if (override != null && !override.isEmpty()) return override;
        }
        return repoInfo.defaultBranch == null ? "" : repoInfo.defaultBranch;
    }

    private void showWorkflowRuns(GitHubApi.RepoInfo repoInfo) {
        if (busy) return;
        String[] ownerRepo = GitHubApi.splitOwnerRepo(repoInfo.fullName);
        if (ownerRepo == null) return;
        busy = true;
        final String token = prefs.getGitHubToken();
        final String owner = ownerRepo[0], repo = ownerRepo[1];
        uiStatus("⏳ CI-Läufe werden geladen …");
        net.execute(() -> {
            GitHubApi.GH<List<GitHubApi.WorkflowRun>> res =
                    GitHubApi.listWorkflowRuns(token, owner, repo, 15);
            ui(() -> {
                uiStatus("");
                busy = false;
                if (!res.isOk()) {
                    Toast.makeText(this, "❌ " + res.error, Toast.LENGTH_LONG).show();
                    return;
                }
                if (res.data.isEmpty()) {
                    new AlertDialog.Builder(this).setTitle("GitHub Actions")
                            .setMessage("Keine Workflow-Läufe gefunden.")
                            .setPositiveButton("OK", null).show();
                    return;
                }
                String[] items = new String[res.data.size()];
                for (int i = 0; i < res.data.size(); i++) {
                    GitHubApi.WorkflowRun run = res.data.get(i);
                    String result = run.conclusion.isEmpty() ? run.status : run.conclusion;
                    items[i] = "• " + run.name + " · " + result
                            + (run.branch.isEmpty() ? "" : "\n  ⑂ " + run.branch)
                            + (run.sha.isEmpty() ? "" : " · " + run.sha.substring(0, Math.min(8, run.sha.length())))
                            + (run.createdAt.isEmpty() ? "" : "\n  " + fmtDate(run.createdAt));
                }
                new AlertDialog.Builder(this).setTitle("GitHub Actions / letzte 15 Läufe")
                        .setItems(items, (dialog, which) -> openExternalUrl(
                                res.data.get(which).url))
                        .setPositiveButton("Schließen", null).show();
            });
        });
    }

    private void openExternalUrl(String url) {
        if (url == null || !url.startsWith("https://github.com/")) {
            Toast.makeText(this, "Ungültige GitHub-URL", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Exception e) {
            Toast.makeText(this, "URL konnte nicht geöffnet werden", Toast.LENGTH_SHORT).show();
        }
    }

    private void showPullRequests(GitHubApi.RepoInfo repoInfo) {
        if (busy) return;
        String[] ownerRepo = GitHubApi.splitOwnerRepo(repoInfo.fullName);
        if (ownerRepo == null) return;
        busy = true;
        final String token = prefs.getGitHubToken();
        final String owner = ownerRepo[0], repo = ownerRepo[1];
        uiStatus("⏳ Pull Requests werden geladen …");
        net.execute(() -> {
            GitHubApi.GH<List<GitHubApi.PullRequestEntry>> res =
                    GitHubApi.listPullRequests(token, owner, repo, 30);
            ui(() -> {
                uiStatus("");
                busy = false;
                if (!res.isOk()) {
                    Toast.makeText(this, "❌ " + res.error, Toast.LENGTH_LONG).show();
                    return;
                }
                if (res.data.isEmpty()) {
                    new AlertDialog.Builder(this).setTitle("Pull Requests")
                            .setMessage("Keine offenen Pull Requests.")
                            .setPositiveButton("OK", null).show();
                    return;
                }
                String[] items = new String[res.data.size()];
                for (int i = 0; i < res.data.size(); i++) {
                    GitHubApi.PullRequestEntry pr = res.data.get(i);
                    items[i] = "#" + pr.number + " " + pr.title
                            + "\n  " + pr.head + " → " + pr.base
                            + (pr.user.isEmpty() ? "" : " · @" + pr.user);
                }
                new AlertDialog.Builder(this).setTitle("Offene Pull Requests")
                        .setItems(items, (dialog, which) ->
                                openExternalUrl(res.data.get(which).url))
                        .setPositiveButton("Schließen", null).show();
            });
        });
    }

    private void loadCommits(GitHubApi.RepoInfo r) {
        if (busy) return;
        busy = true;
        final String token = prefs.getGitHubToken();
        String[] or = GitHubApi.splitOwnerRepo(r.fullName);
        if (or == null) { busy = false; return; }
        final String owner = or[0], repo = or[1];
        final String branch = selectedBranch(r);
        net.execute(() -> {
            GitHubApi.GH<List<GitHubApi.CommitEntry>> res = GitHubApi.listCommits(token, owner, repo, branch, 20);
            ui(() -> {
                LinearLayout box = findCommitsBox();
                if (box == null) { busy = false; return; }
                box.removeAllViews();
                if (!res.isOk()) {
                    box.addView(note("❌ " + res.error));
                } else if (res.data.isEmpty()) {
                    box.addView(note("Keine Commits gefunden."));
                } else {
                    TypedValue ripple = new TypedValue();
                    getTheme().resolveAttribute(android.R.attr.selectableItemBackground, ripple, true);
                    for (GitHubApi.CommitEntry c : res.data) {
                        final GitHubApi.CommitEntry fc = c;
                        TextView t = new TextView(this);
                        t.setText("• " + c.sha8() + "  " + c.firstLine()
                                + (c.author.isEmpty() ? "" : "\n  ↳ " + c.author + (c.date.isEmpty() ? "" : ", " + fmtDate(c.date)))
                                + (c.parents.size() > 1 ? "\n  ⇉ Merge · " + c.parents.size() + " Eltern" : ""));
                        t.setTextSize(12);
                        t.setBackgroundResource(ripple.resourceId);
                        t.setClickable(true);
                        t.setFocusable(true);
                        t.setContentDescription("Commit " + c.sha8() + ": " + c.firstLine()
                                + (c.parents.size() > 1 ? ", Merge-Commit mit "
                                + c.parents.size() + " Eltern" : ""));
                        t.setPadding(0, dp(4), 0, dp(4));
                        // 🔍 K12 #8: Commit antippen → Diff (Dateien +/-, Patch pro Datei)
                        t.setOnClickListener(v -> showCommitDiff(owner, repo, fc.sha));
                        box.addView(t);
                    }
                }
                busy = false;
            });
        });
    }

    private LinearLayout findCommitsBox() {
        for (int i = 0; i < repoPanel.getChildCount(); i++) {
            View v = repoPanel.getChildAt(i);
            if ("commits".equals(v.getTag())) return (LinearLayout) v;
        }
        return null;
    }

    // =====================================================================================
    // 🔍 Commit-Diff (K12 #8): Details laden, Datei-Liste, Patch-Anzeige
    // =====================================================================================

    /**
     * Commit-Details (Datei-Statistik) im Hintergrund laden und als Auswahl-Dialog zeigen:
     * Datei antippen → Patch (unified diff, farbige Zeilen). Gesamte +/- im Dialogkopf.
     */
    private void showCommitDiff(String owner, String repo, String sha) {
        if (busy) return;
        busy = true;
        final String token = prefs.getGitHubToken();
        uiStatus("⏳ Commit-Details werden geladen …");
        net.execute(() -> {
            GitHubApi.GH<GitHubApi.CommitDetail> res = GitHubApi.commitDetail(token, owner, repo, sha);
            ui(() -> {
                uiStatus("");
                busy = false;
                if (!res.isOk()) {
                    Toast.makeText(this, "❌ " + res.error, Toast.LENGTH_LONG).show();
                    return;
                }
                GitHubApi.CommitDetail d = res.data;
                if (d.files.isEmpty()) {
                    new AlertDialog.Builder(this)
                            .setTitle("🔍 " + d.sha8())
                            .setMessage(d.firstLine() + "\n\nKeine Datei-Statistik verfügbar (z.B. Merge-Commit).")
                            .setPositiveButton("OK", null).show();
                    return;
                }
                String[] items = new String[d.files.size()];
                for (int i = 0; i < d.files.size(); i++) {
                    GitHubApi.FileStat f = d.files.get(i);
                    items[i] = f.statusIcon() + " " + f.filename + "  " + f.plusMinus();
                }
                String head = d.firstLine()
                        + (d.date.isEmpty() ? "" : "\n" + fmtDate(d.date))
                        + (d.author.isEmpty() ? "" : " · " + d.author)
                        + "\nΣ " + d.files.size() + " Datei(en): +" + d.totalAdditions
                        + " −" + d.totalDeletions + " Zeilen";
                new AlertDialog.Builder(this)
                        .setTitle("🔍 " + d.sha8())
                        .setMessage(head + "\nDatei antippen für Patch:")
                        .setItems(items, (dlg, which) ->
                                showPatchDialog(d.files.get(which).filename, d.files.get(which).patch))
                        .setNegativeButton("Schließen", null)
                        .show();
            });
        });
    }

    /**
     * Patch (unified diff) als Monospace-Text: + grün, − rot, @@ blau, Kontext grau.
     * GitHub kürzt Patches großer Diffs – dann Hinweis statt Patch. Cap 1200 Zeilen.
     */
    private void showPatchDialog(String filename, String patch) {
        ScrollView scroll = new ScrollView(this);
        TextView tv = new TextView(this);
        tv.setTypeface(android.graphics.Typeface.MONOSPACE);
        tv.setTextSize(11);
        if (patch.isEmpty()) {
            tv.setText("Kein Patch verfügbar (zu groß oder Binärdatei) – Statistik oben.");
        } else {
            String[] lines = patch.split("\n", -1);
            int shown = Math.min(lines.length, 1200);
            SpannableString sb = new SpannableString(patch);
            int pos = 0;
            for (int i = 0; i < shown; i++) {
                int end = pos + lines[i].length();
                if (i < shown - 1) end++;   // Zeilenumbruch mit einfärben
                int color = Color.DKGRAY;
                if (lines[i].startsWith("+")) color = 0xFF2E7D32;       // grün
                else if (lines[i].startsWith("-")) color = 0xFFC62828;  // rot
                else if (lines[i].startsWith("@@")) color = 0xFF0277BD; // blau
                sb.setSpan(new ForegroundColorSpan(color), pos, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                pos = end;
            }
            tv.setText(sb);
            if (lines.length > 1200)
                tv.append("\n… (Patch gekürzt, " + (lines.length - 1200) + " weitere Zeilen)");
        }
        tv.setPadding(dp(12), dp(8), dp(12), dp(8));
        scroll.addView(tv);
        new AlertDialog.Builder(this)
                .setTitle("📄 " + filename)
                .setView(scroll)
                .setPositiveButton("OK", null)
                .show();
    }

    /** dp → px (für Paddings). */
    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    // =====================================================================================
    // Klonen (zipball → neues Projekt)
    // =====================================================================================

    private void askCloneName(GitHubApi.RepoInfo r) {
        String[] or = GitHubApi.splitOwnerRepo(r.fullName);
        String suggest = or == null ? "Klon" : or[1];
        EditText input = new EditText(this);
        input.setText(suggest);
        new AlertDialog.Builder(this)
                .setTitle("📥 Als Projekt klonen")
                .setMessage("Repo " + r.fullName + " wird als NEUES Projekt heruntergeladen (zipball) und aktiviert.")
                .setView(input)
                .setPositiveButton("Klonen", (d, w) -> startClone(r.fullName, input.getText().toString().trim()))
                .setNegativeButton("Abbrechen", null)
                .show();
    }

    private void startClone(String fullName, String projectName) {
        if (busy) return;
        if (projectName.isEmpty()) { Toast.makeText(this, "Projektname fehlt", Toast.LENGTH_SHORT).show(); return; }
        busy = true;
        final String token = prefs.getGitHubToken();
        String[] or = GitHubApi.splitOwnerRepo(fullName);
        if (or == null) { busy = false; return; }
        final String owner = or[0], repo = or[1];
        Toast.makeText(this, "⏳ Klonen läuft …", Toast.LENGTH_SHORT).show();
        net.execute(() -> {
            try {
                try (InputStream in = GitHubApi.openZipStream(token, owner, repo, null)) {
                    Workspace ws = new Workspace(this);
                    ProjectArchive.Stats st = ProjectArchive.importZipFlat(ws, in, projectName);
                    ui(() -> {
                        Toast.makeText(this, "✅ Klon fertig: " + st.summary()
                                + (st.errors.isEmpty() ? "" : " (Fehler: " + st.errors.size() + ")"), Toast.LENGTH_LONG).show();
                        refreshLinkBoxes();
                        busy = false;
                    });
                }
            } catch (Exception e) {
                final String msg = e.getMessage() == null ? e.toString() : e.getMessage();
                ui(() -> { Toast.makeText(this, "❌ Klonen fehlgeschlagen: " + msg, Toast.LENGTH_LONG).show(); busy = false; });
            }
        });
    }

    // =====================================================================================
    // Push (v2: Git-Data-API – EIN Commit pro Push)
    // Phase 1 (Hintergrund): Default-Branch + HEAD + Remote-Tree holen, Diff rechnen
    // Phase 2 (nach Commit-Message-Dialog): Blobs → Tree → Commit → Ref; leer Repo = Initial
    // =====================================================================================

    private void startPush(String ownerRepo) {
        if (busy) return;
        String project = prefs.getActiveProject();
        if (project.isEmpty()) { Toast.makeText(this, "Kein aktives Projekt", Toast.LENGTH_SHORT).show(); return; }
        String[] or = GitHubApi.splitOwnerRepo(ownerRepo);
        if (or == null) { Toast.makeText(this, "Ungültige Repo-Angabe: " + ownerRepo, Toast.LENGTH_SHORT).show(); return; }
        busy = true;
        final String token = prefs.getGitHubToken();
        final String owner = or[0], repo = or[1], proj = project;
        final Workspace ws = new Workspace(this);
        final Map<String, String> local = PushSnapshot.scanGit(ws, proj);
        if (local.size() > GitHubApi.MAX_PUSH_FILES) {
            busy = false;
            Toast.makeText(this, "Zu viele Dateien (" + local.size() + " > " + GitHubApi.MAX_PUSH_FILES + ")", Toast.LENGTH_LONG).show();
            return;
        }
        uiStatus("⏳ Repo-Stand wird geprüft …");
        net.execute(() -> {
            GitHubApi.GH<GitHubApi.RepoInfo> info = GitHubApi.repoInfo(token, owner, repo);
            if (!info.isOk()) { uiErr(info.error); return; }
            final String branch = com.fullaicontr.tools.GitHubTools.effectiveBranch(
                    prefs.getGitHubBranch(proj), info.data.defaultBranch);
            final String parentSha, baseTree;
            final Map<String, String> remoteMap;
            GitHubApi.GH<String> head = GitHubApi.getHeadSha(token, owner, repo, branch);
            if (head.isOk()) {
                parentSha = head.data;
                GitHubApi.GH<String> tree = GitHubApi.getTreeShaOfCommit(token, owner, repo, parentSha);
                if (!tree.isOk()) { uiErr(tree.error); return; }
                baseTree = tree.data;
                GitHubApi.GH<Map<String, String>> t = GitHubApi.getTree(token, owner, repo, baseTree);
                if (!t.isOk()) { uiErr(t.error); return; }
                remoteMap = t.data;
            } else {
                // 404 = Branch existiert nicht → leeres Repo: Initial-Commit (createRef meldet
                // Fehler, falls das Repo doch Commits hat – dann Branch-Namen prüfen)
                parentSha = null;
                baseTree = null;
                remoteMap = new TreeMap<>();
            }
            final PushSnapshot.Diff d = PushSnapshot.diff(remoteMap, local);
            if (d.isEmpty()) {
                ui(() -> { uiStatus(""); loginStatus.setText("🐙 Angemeldet als " + prefs.getGitHubLogin());
                        Toast.makeText(this, "✅ Repo und Projekt sind synchron (keine Änderungen)", Toast.LENGTH_LONG).show();
                        busy = false; });
                return;
            }
            ui(() -> { remoteDiffCache = d; askPushMessage(proj, owner, repo, branch, message ->
                    doGitDataPush(proj, owner, repo, branch, message, local, remoteMap, parentSha, baseTree, d)); });
        });
    }

    /** Dialog: Commit-Message + Diff-Zusammenfassung; Callback liefert die Message. */
    private void askPushMessage(String project, String owner, String repo, String branch,
                                java.util.function.Consumer<String> onPush) {
        EditText input = new EditText(this);
        input.setText("Update von FullAiContr (" + project + ")");
        List<String> all = new ArrayList<>();
        all.addAll(remoteDiffCache.added);
        all.addAll(remoteDiffCache.changed);
        all.addAll(remoteDiffCache.deleted);
        StringBuilder files = new StringBuilder();
        for (int i = 0; i < all.size() && i < 10; i++) files.append("\n  • ").append(all.get(i));
        if (all.size() > 10) files.append("\n  … (").append(all.size() - 10).append(" weitere)");
        new AlertDialog.Builder(this)
                .setTitle("📤 Push: " + remoteDiffCache.summary() + " → 1 Commit")
                .setMessage("Projekt „" + project + "“ → " + owner + "/" + repo + "@" + branch
                        + "\nDateien:" + files
                        + "\n\nAlle Änderungen werden als EIN Commit übertragen (Git-Data-API).")
                .setView(input)
                .setPositiveButton("Pushen", (dlg, w) -> onPush.accept(input.getText().toString().trim()))
                .setNegativeButton("Abbrechen", (dlg, w) -> { busy = false; })
                .setOnCancelListener(d -> { busy = false; })
                .show();
    }

    private PushSnapshot.Diff remoteDiffCache;   // Diff aus Phase 1 für den Dialog-Text

    private void doGitDataPush(String project, String owner, String repo, String branch, String message,
                               Map<String, String> local, Map<String, String> remoteMap,
                               String parentSha, String baseTree, PushSnapshot.Diff d) {
        if (busy) return;
        busy = true;
        final String token = prefs.getGitHubToken();
        final Workspace ws = new Workspace(this);
        final File projDir = new File(new File(ws.getWorkspaceRoot(), Workspace.PROJECTS_DIR), project);
        Toast.makeText(this, "⏳ Push läuft (Branch " + branch + ") …", Toast.LENGTH_SHORT).show();
        net.execute(() -> {
            List<String[]> entries = new ArrayList<>();
            List<String> errors = new ArrayList<>();
            Map<String, String> newSnap = new TreeMap<>(remoteMap);

            List<String> putPaths = new ArrayList<>();
            putPaths.addAll(d.added);
            putPaths.addAll(d.changed);
            for (String path : putPaths) {
                uiStatus("⏳ " + path + " …");
                try {
                    File f = new File(projDir, path.replace('/', File.separatorChar));
                    if (f.length() > MAX_FILE_BYTES) {
                        errors.add(path + ": Datei zu groß (>" + (MAX_FILE_BYTES / 1024 / 1024) + " MB)");
                        continue;
                    }
                    byte[] content = Files.readAllBytes(f.toPath());
                    GitHubApi.GH<String> blob = GitHubApi.createBlob(token, owner, repo, content);
                    if (!blob.isOk()) { errors.add(path + ": " + blob.error); continue; }
                    entries.add(new String[]{path, blob.data});
                    newSnap.put(path, local.get(path));
                } catch (Exception e) {
                    errors.add(path + ": " + (e.getMessage() == null ? e.toString() : e.getMessage()));
                }
            }
            for (String path : d.deleted) {
                entries.add(new String[]{path, null});
                newSnap.remove(path);
            }

            if (entries.isEmpty()) {
                final List<String> errF = errors;
                ui(() -> uiErr(errF.isEmpty() ? "Nichts zu übertragen" : join(errF, 8)));
                return;
            }

            GitHubApi.GH<String> tree = GitHubApi.createTree(token, owner, repo, baseTree, entries);
            if (!tree.isOk()) { uiErr("Tree anlegen fehlgeschlagen: " + tree.error); return; }
            GitHubApi.GH<String> commit = GitHubApi.createCommit(token, owner, repo, message, tree.data, parentSha);
            if (!commit.isOk()) { uiErr("Commit fehlgeschlagen: " + commit.error); return; }
            GitHubApi.GH<String> ref = parentSha != null
                    ? GitHubApi.updateRef(token, owner, repo, branch, commit.data)
                    : GitHubApi.createRef(token, owner, repo, branch, commit.data);
            if (!ref.isOk()) { uiErr("Branch aktualisieren fehlgeschlagen: " + ref.error); return; }

            try { PushSnapshot.store(ws, project, newSnap); } catch (Exception ignored) { }

            final int okF = entries.size();
            final List<String> errF = errors;
            ui(() -> {
                uiStatus("");
                loginStatus.setText("🐙 Angemeldet als " + prefs.getGitHubLogin());
                if (errF.isEmpty()) {
                    Toast.makeText(this, "✅ 1 Commit (" + okF + " Dateien) → "
                            + owner + "/" + repo + "@" + branch, Toast.LENGTH_LONG).show();
                } else {
                    new AlertDialog.Builder(this)
                            .setTitle("Push teilweise fehlgeschlagen")
                            .setMessage("Im Commit: " + (okF - errF.size()) + " Dateien\nFehler (" + errF.size() + "):\n" + join(errF, 8))
                            .setPositiveButton("OK", null)
                            .show();
                }
                if (selectedRepo != null) loadCommits(selectedRepo);
                busy = false;
            });
        });
    }

    // =====================================================================================
    // Pull: Repo-Stand ins verknüpfte Projekt ziehen (überschreiben, Extras bleiben)
    // =====================================================================================

    private void startPull(String ownerRepo) {
        if (busy) return;
        String project = prefs.getActiveProject();
        if (project.isEmpty()) { Toast.makeText(this, "Kein aktives Projekt", Toast.LENGTH_SHORT).show(); return; }
        String[] or = GitHubApi.splitOwnerRepo(ownerRepo);
        if (or == null) { Toast.makeText(this, "Ungültige Repo-Angabe: " + ownerRepo, Toast.LENGTH_SHORT).show(); return; }
        busy = true;
        final String token = prefs.getGitHubToken();
        final String owner = or[0], repo = or[1], proj = project;
        final String branch = prefs.getGitHubBranch(project);   // leer = Repo-Default
        Toast.makeText(this, "⏳ Pull läuft" + (branch.isEmpty() ? "" : " (Branch " + branch + ")") + " …", Toast.LENGTH_SHORT).show();
        net.execute(() -> {
            try {
                Workspace ws = new Workspace(this);
                try (InputStream in = GitHubApi.openZipStream(token, owner, repo, branch.isEmpty() ? null : branch)) {
                    ProjectArchive.Stats st = ProjectArchive.updateZipFlat(ws, in, proj);
                    Map<String, String> snap = PushSnapshot.scanGit(ws, proj);
                    try { PushSnapshot.store(ws, proj, snap); } catch (Exception ignored) { }
                    ui(() -> {
                        Toast.makeText(this, "✅ Pull fertig: " + st.summary()
                                + (st.errors.isEmpty() ? "" : " (Fehler: " + st.errors.size() + ")"), Toast.LENGTH_LONG).show();
                        refreshLinkBoxes();
                        if (selectedRepo != null) loadCommits(selectedRepo);
                        busy = false;
                    });
                }
            } catch (Exception e) {
                final String msg = e.getMessage() == null ? e.toString() : e.getMessage();
                ui(() -> uiErr("Pull fehlgeschlagen: " + msg));
            }
        });
    }

    // =====================================================================================
    // Helfer
    // =====================================================================================

    private void ui(Runnable r) { runOnUiThread(r); }

    private void uiErr(String msg) {
        ui(() -> {
            uiStatus("");
            loginStatus.setText("🐙 Angemeldet als " + prefs.getGitHubLogin());
            new AlertDialog.Builder(this)
                    .setTitle("GitHub-Fehler")
                    .setMessage(msg)
                    .setPositiveButton("OK", null)
                    .show();
            busy = false;
        });
    }

    private void uiStatus(String s) {
        ui(() -> {
            if (loginStatus != null && s != null && !s.isEmpty())
                loginStatus.setText(s);   // Fortschrittzeile zweckentfremdet: sichtbarer Platz
        });
    }

    private static String join(List<String> l, int max) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < l.size() && i < max; i++) sb.append("\n• ").append(l.get(i));
        if (l.size() > max) sb.append("\n• … (").append(l.size() - max).append(" weitere)");
        return sb.toString();
    }

    /** "2026-12-29T18:42:20Z" → "2026-12-29 18:42" (Anzeige-Format ohne TZ-Umrechnung). */
    static String fmtDate(String iso) {
        if (iso == null || iso.length() < 16) return iso == null ? "" : iso;
        return iso.substring(0, 10) + " " + iso.substring(11, 16);
    }
}
