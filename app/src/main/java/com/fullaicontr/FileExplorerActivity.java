package com.fullaicontr;

import android.Manifest;
import android.app.AlertDialog;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.ProgressDialog;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.text.format.DateUtils;
import android.provider.OpenableColumns;
import android.view.LayoutInflater;
import android.view.KeyEvent;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.content.Intent;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.Spinner;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.appcompat.widget.Toolbar;
import androidx.core.app.NotificationCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.annotation.NonNull;
import com.google.android.material.tabs.TabLayout;
import com.fullaicontr.tools.FileTools;
import com.fullaicontr.tools.ToolResult;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.json.JSONObject;

/**
 * Datei-Browser für den Agent-Workspace (DESIGN.md §11): RecyclerView-Baum mit ein/ausklappbaren
 * Verzeichnissen, Viewer/Editor-Dialog (SyntaxHighlighter-Vorschau, Bearbeiten-Toggle, Speichern
 * mit Verwerfen-Bestätigung), neue Datei (FAB), neuer Ordner, Löschen und Umbenennen
 * (Long-Click) – alles über die Workspace-Methoden mit Pfad-Traversal-Schutz.
 * A7: Tab-Leiste „Dateien · Versionen · Diffs" – Checkpoint-Historie und Checkpoint-Diff
 * sind eingebettete Tabs statt verstreuter Menüpunkte/Dialoge.
 */
public class FileExplorerActivity extends AppCompatActivity {
    private static final String WORKBENCH_NOTIFICATION_CHANNEL = "workbench_tasks";

    private Prefs prefs;
    private Workspace ws;
    private FileAdapter adapter;
    private final List<Entry> entries = new ArrayList<>();
    private final Set<File> expandedDirs = new HashSet<>();
    /** Aktiver Dateiname-Filter (kleingeschrieben, getrimmt; leer = Baum-Modus). */
    private String searchFilter = "";
    /** Debounce für die Suchzeile: 250ms nach der letzten Eingabe wird rebuild() ausgelöst. */
    private final Handler searchDebounce = new Handler(Looper.getMainLooper());
    private Runnable searchDebounceRunnable;

    /** SAF: "Exportieren" fragt den Ziel-Ort ab (Name vorbefüllt = aktives Projekt + ".zip"). */
    private androidx.activity.result.ActivityResultLauncher<String> zipExportLauncher;
    /** SAF: "Importieren" fragt die ZIP-Datei ab (auch x-zip-compressed + Wildcard). */
    private androidx.activity.result.ActivityResultLauncher<String[]> zipImportLauncher;
    /** Geöffneter InputStream der importierten ZIP – bleibt bis zur Namens-Bestätigung offen. */
    private java.io.InputStream zipImportStream;

    /** ANR-Fix A1: Guard gegen doppelte/gleichzeitige ZIP-Operationen (Export/Import). */
    private boolean zipBusy;
    private volatile boolean activityResumed;

    // A7 Explorer-Tabs: Container der 3 Bereiche + eingebettete Versions-/Diff-Ansichten
    private LinearLayout tabFiles, tabVersions, tabDiffs;
    /** Tab 2 „Versionen": dynamisch befüllter Inhalts-Container (renderVersionsTab). */
    private LinearLayout versionsContainer;
    /** Tab 3 „Diffs": Checkpoint-Auswahl + Vergleichstext. */
    private Spinner diffSpinner;
    private TextView diffTextView;
    /** Im Diff-Tab gewählter Checkpoint (bleibt über Re-Renders erhalten, wenn noch existiert). */
    private String selectedDiffId;

    /** Ein Eintrag der flachen Baum-Liste. */
    private static class Entry {
        final File file;
        final int depth;
        final boolean isDir;
        Entry(File file, int depth, boolean isDir) { this.file = file; this.depth = depth; this.isDir = isDir; }
    }

    private static class EntryViewHolder extends RecyclerView.ViewHolder {
        final TextView tvName;
        EntryViewHolder(TextView tv) {
            super(tv);
            tvName = tv;
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        com.google.android.material.color.DynamicColors.applyIfAvailable(this); // M3: Android 12+ Wallpaper-Farben
        prefs = new Prefs(this);
        if (prefs.getDarkMode()) AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES);
        else AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_NO);   // FIX: sonst folgt die App dem System-Theme trotz Einstellung "aus"
        ws = Workspace.forContext(this);
        // Zuletzt gewähltes Projekt aktivieren (Agent arbeitet danach nur darin)
        try { ws.setActiveProject(prefs.getActiveProject()); }
        catch (Exception e) { ws.clearActiveProject(); prefs.setActiveProject(""); }
        setContentView(R.layout.activity_file_explorer);

        Toolbar toolbar = findViewById(R.id.toolbar);
        setSupportActionBar(toolbar);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
            updateSubtitle();
        }
        toolbar.setNavigationOnClickListener(v -> finish());

        RecyclerView recycler = findViewById(R.id.fileRecycler);
        recycler.setLayoutManager(new LinearLayoutManager(this));
        adapter = new FileAdapter();
        recycler.setAdapter(adapter);

        // Suchzeile: Filter mit 250ms-Debounce (Thread-Sache bleibt im UI-Thread, Liste ist klein)
        EditText searchInput = findViewById(R.id.searchInput);
        searchInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override public void afterTextChanged(Editable s) {
                if (searchDebounceRunnable != null) searchDebounce.removeCallbacks(searchDebounceRunnable);
                final String text = s.toString();
                searchDebounceRunnable = () -> {
                    searchFilter = text.trim().toLowerCase(Locale.ROOT);
                    rebuild();
                };
                searchDebounce.postDelayed(searchDebounceRunnable, 250);
            }
        });
        findViewById(R.id.searchClear).setOnClickListener(v -> {
            if (searchInput.getText().length() > 0) searchInput.setText("");   // TextWatcher löst rebuild() aus
            else rebuild();
        });

        findViewById(R.id.fabNewFile).setOnClickListener(v -> showCreateDialog(true));

        // A7 Explorer-Tabs: Dateien · Versionen · Diffs (Sichtbarkeiten + Rendering bei Wechsel)
        tabFiles = findViewById(R.id.tabFiles);
        tabVersions = findViewById(R.id.tabVersions);
        tabDiffs = findViewById(R.id.tabDiffs);
        versionsContainer = findViewById(R.id.versionsContainer);
        diffSpinner = findViewById(R.id.diffCheckpointSpinner);
        diffTextView = findViewById(R.id.diffTextView);
        TabLayout tabs = findViewById(R.id.explorerTabs);
        tabs.addTab(tabs.newTab().setText("📁 Dateien"));
        tabs.addTab(tabs.newTab().setText("🕘 Versionen"));
        tabs.addTab(tabs.newTab().setText("🔍 Diffs"));
        tabs.addOnTabSelectedListener(new TabLayout.OnTabSelectedListener() {
            @Override public void onTabSelected(TabLayout.Tab tab) { showTab(tab.getPosition()); }
            @Override public void onTabUnselected(TabLayout.Tab tab) { }
            @Override public void onTabReselected(TabLayout.Tab tab) { showTab(tab.getPosition()); }
        });
        diffSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                Object sel = diffSpinner.getSelectedItem();
                selectedDiffId = sel instanceof String ? (String) sel : null;
                updateDiffText();
            }
            @Override public void onNothingSelected(AdapterView<?> parent) {
                selectedDiffId = null;
                updateDiffText();
            }
        });
        findViewById(R.id.btnRefreshDiff).setOnClickListener(v -> {
            renderDiffsTab();
            toast("🔄 Vergleich aktualisiert");
        });

        zipExportLauncher = registerForActivityResult(new ActivityResultContracts.CreateDocument("application/zip"),
                uri -> { if (uri != null) exportActiveTo(uri); });
        zipImportLauncher = registerForActivityResult(new ActivityResultContracts.OpenDocument(),
                uri -> { if (uri != null) askImportName(uri); });

        rebuild();
    }

    /** Untertitel = aktives Projekt bzw. Workspace-Root. */
    private void updateSubtitle() {
        String proj = ws.getActiveProject();
        if (getSupportActionBar() != null)
            getSupportActionBar().setSubtitle(proj == null
                    ? "Workspace (kein Projekt)"
                    : "📁 Projekt: " + proj + "  (Arbeits-Ordner)");
    }

    @Override
    protected void onResume() {
        super.onResume();
        activityResumed = true;
    }

    @Override
    protected void onPause() {
        activityResumed = false;
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        searchDebounce.removeCallbacksAndMessages(null);   // ausstehenden Filter-Rebuild verwerfen
        closeZipImportStream();   // FIX (Review): SAF-Stream bei Zerstörung schließen (FD-Leak)
        super.onDestroy();
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.file_explorer_menu, menu);
        menu.removeItem(R.id.action_versions);   // A7: „Versionen" ist jetzt eigener Tab
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        int id = item.getItemId();
        if (id == R.id.action_new_folder) { showCreateDialog(false); return true; }
        if (id == R.id.action_projects) { showProjectsDialog(); return true; }
        if (id == R.id.action_workbench) { showWorkbench(); return true; }
        if (id == R.id.action_multi_editor) {
            startActivity(new Intent(this, MultiFileEditorActivity.class));
            return true;
        }
        if (id == R.id.action_terminal) {
            startActivity(new Intent(this, TerminalActivity.class));
            return true;
        }
        if (id == R.id.action_palette) { showCommandPalette(); return true; }
        if (id == R.id.action_refresh) { rebuild(); toast("Aktualisiert"); return true; }
        return super.onOptionsItemSelected(item);
    }

    private void showWorkbench() {
        String[] actions = {
                "🔍 Projektweit suchen", "♻️ Suchen/Ersetzen mit Vorschau", "⌕ Symbol suchen",
                "▶ Tests ausführen", "⌨ Befehl ausführen", "📦 Abhängigkeiten & Lizenzdateien",
                "🔐 Geheimnisse prüfen", "🧱 Projektvorlage erstellen", "▶ Run-Konfiguration",
                "🧹 Datei formatieren", "📝 Markdown/HTML-Vorschau", "🐙 GitHub / Branches",
                "📋 Lokale Hunks", "⚠ Merge-Konflikte", "🗂 Projektprofile",
                "🔎 Lokale Diagnostik", "🔁 Symbol umbenennen", "↗ Call-/Referenzsuche",
                "🧹 Linter-Übersicht", "📊 Git-Dateistatus", "🎯 Test filtern/einzeln ausführen",
                ".* Regex-Suche", "↻ Letzten Test erneut ausführen", "🧩 Projekt-Skills"
        };
        new AlertDialog.Builder(this).setTitle("Coding-Workbench")
                .setItems(actions, (d, which) -> {
                    switch (which) {
                        case 0: promptText("Projektweit suchen", "Suchtext", this::searchProject); break;
                        case 1: promptReplace(); break;
                        case 2: promptText("Symbol suchen", "Klassen- oder Funktionsname", this::searchSymbols); break;
                        case 3: runTests(); break;
                        case 4: promptText("Befehl ausführen", "Programm und Argumente (keine Shell)", this::runCommand); break;
                        case 5: showDependencies(); break;
                        case 6: scanSecrets(); break;
                        case 7: chooseTemplate(); break;
                        case 8: showRunConfiguration(); break;
                        case 9: chooseFileToFormat(); break;
                        case 10: choosePreviewFile(); break;
                        case 11: startActivity(new Intent(this, GitHubActivity.class)); break;
                        case 12: showLocalHunks(); break;
                        case 13: showMergeConflicts(); break;
                        case 14: showProjectProfiles(); break;
                        case 15: showDiagnostics(); break;
                        case 16: promptRenameSymbol(); break;
                        case 17: promptText("Call-/Referenzsuche", "Symbolname",
                                this::showCallReferences); break;
                        case 18: showLintSummary(); break;
                        case 19: showGitFileStatus(); break;
                        case 20: promptTestFilter(); break;
                        case 21: promptText("Projektweite Regex-Suche", "Regulärer Ausdruck",
                                this::searchProjectRegex); break;
                        case 22: rerunLastTest(); break;
                        case 23: showSkillManager(); break;
                        default: break;
                    }
                }).show();
    }

    private static final class PaletteAction {
        final String label;
        final Runnable run;
        PaletteAction(String label, Runnable run) { this.label = label; this.run = run; }
    }

    private void showCommandPalette() {
        List<PaletteAction> actions = new ArrayList<>();
        actions.add(new PaletteAction("Datei öffnen / Multi-Datei-Editor", () ->
                startActivity(new Intent(this, MultiFileEditorActivity.class))));
        actions.add(new PaletteAction("Terminal öffnen", () ->
                startActivity(new Intent(this, TerminalActivity.class))));
        actions.add(new PaletteAction("Projektweite Suche", () ->
                promptText("Projektweit suchen", "Suchtext", this::searchProject)));
        actions.add(new PaletteAction("Projektweite Regex-Suche", () ->
                promptText("Projektweite Regex-Suche", "Regulärer Ausdruck",
                        this::searchProjectRegex)));
        actions.add(new PaletteAction("Projektweit ersetzen", this::promptReplace));
        actions.add(new PaletteAction("Symbol suchen", () ->
                promptText("Symbol suchen", "Klassen- oder Funktionsname", this::searchSymbols)));
        actions.add(new PaletteAction("Tests ausführen", this::runTests));
        actions.add(new PaletteAction("Test filtern/einzeln ausführen", this::promptTestFilter));
        actions.add(new PaletteAction("Letzten Test erneut ausführen", this::rerunLastTest));
        actions.add(new PaletteAction("Projekt-Skills verwalten", this::showSkillManager));
        actions.add(new PaletteAction("Run-Konfiguration", this::showRunConfiguration));
        actions.add(new PaletteAction("Geheimnisse prüfen", this::scanSecrets));
        actions.add(new PaletteAction("Merge-Konflikte", this::showMergeConflicts));
        actions.add(new PaletteAction("Lokale Git-Hunks", this::showLocalHunks));
        actions.add(new PaletteAction("Git-Dateistatus", this::showGitFileStatus));
        actions.add(new PaletteAction("Projekt auswählen", this::showProjectsDialog));
        actions.add(new PaletteAction("Projektprofile verwalten", this::showProjectProfiles));
        actions.add(new PaletteAction("Lokale Diagnostik", this::showDiagnostics));
        actions.add(new PaletteAction("Symbol umbenennen", this::promptRenameSymbol));
        actions.add(new PaletteAction("Call-/Referenzsuche", () ->
                promptText("Call-/Referenzsuche", "Symbolname", this::showCallReferences)));
        actions.add(new PaletteAction("Linter-Übersicht", this::showLintSummary));
        actions.add(new PaletteAction("Roadmap öffnen", () ->
                startActivity(new Intent(this, RoadmapActivity.class))));
        EditText query = new EditText(this);
        query.setSingleLine(true);
        query.setHint("Befehl suchen");
        ListView results = new ListView(this);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this,
                android.R.layout.simple_list_item_1, new ArrayList<>());
        results.setAdapter(adapter);
        List<Integer> indexes = new ArrayList<>();
        Runnable filter = () -> {
            String needle = query.getText().toString().trim().toLowerCase(Locale.ROOT);
            adapter.clear();
            indexes.clear();
            for (int i = 0; i < actions.size(); i++) {
                if (needle.isEmpty() || actions.get(i).label.toLowerCase(Locale.ROOT).contains(needle)) {
                    indexes.add(i);
                    adapter.add(actions.get(i).label);
                }
            }
        };
        query.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { filter.run(); }
            @Override public void afterTextChanged(Editable s) { }
        });
        filter.run();
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("⌘ Befehlspalette").create();
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (12 * getResources().getDisplayMetrics().density);
        content.setPadding(pad, 0, pad, 0);
        content.addView(query);
        content.addView(results, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, (int) (360 * getResources().getDisplayMetrics().density)));
        dialog.setView(content);
        results.setOnItemClickListener((parent, view, position, id) -> {
            int actionIndex = indexes.get(position);
            dialog.dismiss();
            actions.get(actionIndex).run.run();
        });
        dialog.show();
    }

    @Override public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (event.isCtrlPressed() && event.isShiftPressed()
                && (keyCode == KeyEvent.KEYCODE_P || keyCode == KeyEvent.KEYCODE_K)) {
            showCommandPalette();
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    private interface TextAction { void run(String value); }

    private void promptText(String title, String hint, TextAction action) {
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setHint(hint);
        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        input.setPadding(pad, pad, pad, pad);
        new AlertDialog.Builder(this).setTitle(title).setView(input)
                .setNegativeButton("Abbrechen", null)
                .setPositiveButton("Suchen", (d, w) -> action.run(input.getText().toString().trim()))
                .show();
    }

    private interface WorkbenchTask { String run() throws Exception; }

    private void runWorkbenchTask(String title, WorkbenchTask task) {
        runWorkbenchTask(title, task, result -> showWorkbenchResult(title, result));
    }

    private void runWorkbenchTask(String title, WorkbenchTask task, TextAction completion) {
        ProgressDialog progress = new ProgressDialog(this);
        progress.setMessage(title + " …");
        progress.setCancelable(false);
        progress.show();
        new Thread(() -> {
            String result;
            try { result = task.run(); }
            catch (Exception e) {
                result = "Fehler: " + (e.getMessage() == null ? e.toString() : e.getMessage());
            }
            final String output = result;
            runOnUiThread(() -> {
                progress.dismiss();
                if (isFinishing()) return;
                if (!activityResumed) {
                    notifyWorkbenchResult(title, output);
                    return;
                }
                completion.run(output);
            });
        }, "coding-workbench").start();
    }

    private void notifyWorkbenchResult(String title, String result) {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) return;
        NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (manager == null) return;
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel channel = new NotificationChannel(WORKBENCH_NOTIFICATION_CHANNEL,
                    "Workbench-Aktionen", NotificationManager.IMPORTANCE_DEFAULT);
            channel.setDescription("Meldet den Abschluss von Workbench-Aktionen im Hintergrund");
            manager.createNotificationChannel(channel);
        }
        int notificationId = (int) (System.currentTimeMillis() & 0x7fffffff);
        Intent openExplorer = new Intent(this, FileExplorerActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent contentIntent = PendingIntent.getActivity(this, notificationId, openExplorer,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        boolean failed = result != null && result.startsWith("Fehler:");
        NotificationCompat.Builder notification = new NotificationCompat.Builder(
                this, WORKBENCH_NOTIFICATION_CHANNEL)
                .setSmallIcon(android.R.drawable.ic_menu_manage)
                .setContentTitle(title)
                .setContentText(failed ? "Workbench-Aktion fehlgeschlagen" : "Workbench-Aktion abgeschlossen")
                .setContentIntent(contentIntent)
                .setAutoCancel(true);
        manager.notify(notificationId, notification.build());
    }

    private void showWorkbenchResult(String title, String text) {
        TextView output = new TextView(this);
        output.setText(text == null || text.isEmpty() ? "Keine Treffer." : text);
        output.setTextIsSelectable(true);
        output.setTextSize(13);
        output.setPadding(24, 16, 24, 16);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(output);
        new AlertDialog.Builder(this).setTitle(title).setView(scroll).setPositiveButton("Schließen", null).show();
    }

    private void searchProject(String query) {
        if (query.isEmpty()) { toast("Suchtext darf nicht leer sein"); return; }
        runWorkbenchTask("Suche", () -> {
            List<WorkspaceIdeTools.Match> hits = WorkspaceIdeTools.search(ws, query, 200);
            StringBuilder out = new StringBuilder(hits.isEmpty() ? "Keine Treffer." : hits.size() + " Treffer:\n");
            for (WorkspaceIdeTools.Match hit : hits) out.append("\n").append(hit);
            if (hits.size() == 200) out.append("\n… Trefferlimit erreicht.");
            return out.toString();
        });
    }

    private void searchProjectRegex(String query) {
        if (query.isEmpty()) { toast("Regex darf nicht leer sein"); return; }
        runWorkbenchTask("Regex-Suche", () -> {
            ToolResult result = FileTools.searchFiles(ws,
                    new JSONObject().put("query", query).put("regex", true));
            if (!result.success) throw new IllegalArgumentException(result.output);
            return result.output;
        });
    }

    private void searchSymbols(String query) {
        runWorkbenchTask("Symbolindex", () -> {
            List<WorkspaceIdeTools.Match> hits = WorkspaceIdeTools.findSymbols(ws, query, 200);
            StringBuilder out = new StringBuilder(hits.isEmpty() ? "Keine Symbole gefunden."
                    : hits.size() + " Definitionen (heuristische Quelltextsuche, kein Language Server):\n");
            for (WorkspaceIdeTools.Match hit : hits) out.append("\n").append(hit);
            return out.toString();
        });
    }

    private void promptReplace() {
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        form.setPadding(pad, 0, pad, 0);
        EditText find = new EditText(this);
        find.setSingleLine(true);
        find.setHint("Zu suchender Text");
        EditText replace = new EditText(this);
        replace.setSingleLine(true);
        replace.setHint("Ersetzen durch");
        form.addView(find);
        form.addView(replace);
        new AlertDialog.Builder(this).setTitle("Projektweit ersetzen").setView(form)
                .setNegativeButton("Abbrechen", null)
                .setPositiveButton("Vorschau", (d, w) -> {
                    String needle = find.getText().toString();
                    String replacement = replace.getText().toString();
                    if (needle.isEmpty()) { toast("Suchtext darf nicht leer sein"); return; }
                    java.util.concurrent.atomic.AtomicReference<List<WorkspaceIdeTools.Replacement>> pending =
                            new java.util.concurrent.atomic.AtomicReference<>();
                    runWorkbenchTask("Ersetzungsvorschau", () -> {
                        List<WorkspaceIdeTools.Replacement> changes = WorkspaceIdeTools.previewReplace(ws, needle, replacement);
                        pending.set(changes);
                        int occurrences = 0;
                        StringBuilder preview = new StringBuilder();
                        for (WorkspaceIdeTools.Replacement change : changes) {
                            occurrences += change.occurrences;
                            if (preview.length() < 2500) {
                                preview.append("\n").append(ws.relPath(change.file)).append(" (")
                                        .append(change.occurrences).append(" Treffer)");
                            }
                        }
                        if (changes.isEmpty()) return "Keine Treffer.";
                        return changes.size() + " Dateien, " + occurrences + " Ersetzungen." + preview;
                    }, summary -> {
                        List<WorkspaceIdeTools.Replacement> changes = pending.get();
                        if (changes == null || changes.isEmpty()) {
                            showWorkbenchResult("Ersetzungsvorschau", summary);
                            return;
                        }
                        new AlertDialog.Builder(this)
                                .setTitle("Änderungen übernehmen?")
                                .setMessage(summary)
                                .setNegativeButton("Abbrechen", null)
                                .setPositiveButton("Ersetzen", (dialog, which) -> runWorkbenchTask(
                                        "Ersetzen", () -> "Ersetzt: "
                                                + WorkspaceIdeTools.applyReplacements(ws, changes)
                                                + " Vorkommen in " + changes.size() + " Dateien."))
                                .show();
                    });
                }).show();
    }

    private void runTests() {
        runTests("");
    }

    private void promptTestFilter() {
        promptText("Test filtern / einzeln ausführen",
                "Gradle: Klassen-/Testmuster · pytest: -k Ausdruck", this::runTests);
    }

    private void rerunLastTest() {
        try {
            TestRunHistory.Entry latest = TestRunHistory.latest(
                    prefs.getRawPref("ide_test_run_history"));
            if (latest == null) {
                toast("Noch kein Testlauf vorhanden");
                return;
            }
            runTests(latest.filter);
        } catch (Exception e) {
            toast("Testverlauf konnte nicht gelesen werden");
        }
    }

    private void showSkillManager() {
        List<String> names = ContextInjector.skillNames(ws);
        String[] actions = names.isEmpty()
                ? new String[]{"Skill erstellen"}
                : new String[names.size() + 1];
        if (!names.isEmpty()) {
            for (int i = 0; i < names.size(); i++) actions[i] = names.get(i);
            actions[names.size()] = "Neuen Skill erstellen";
        }
        new AlertDialog.Builder(this).setTitle("Projekt-Skills")
                .setItems(actions, (dialog, which) -> {
                    if (names.isEmpty() || which == names.size()) showCreateSkill();
                    else showSkillOptions(names.get(which));
                }).setNegativeButton("Schließen", null).show();
    }

    private void showCreateSkill() {
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        form.setPadding(pad, pad / 2, pad, pad / 2);
        EditText name = new EditText(this);
        name.setHint("Skill-Dateiname, z. B. review.md");
        name.setSingleLine(true);
        EditText content = new EditText(this);
        content.setHint("Skill-Inhalt für spätere Agent-Läufe");
        content.setMinLines(4);
        form.addView(name);
        form.addView(content);
        new AlertDialog.Builder(this).setTitle("Projekt-Skill erstellen")
                .setView(form).setNegativeButton("Abbrechen", null)
                .setPositiveButton("Speichern", (dialog, which) -> {
                    try {
                        ContextInjector.writeSkill(ws, name.getText().toString().trim(),
                                content.getText().toString());
                        toast("Projekt-Skill gespeichert");
                    } catch (Exception e) {
                        toast("Skill-Fehler: " + e.getMessage());
                    }
                }).show();
    }

    private void showSkillOptions(String name) {
        new AlertDialog.Builder(this).setTitle(name)
                .setItems(new String[]{"Inhalt anzeigen", "Inhalt ersetzen", "Löschen"},
                        (dialog, which) -> {
                            if (which == 0) showSkillContent(name);
                            else if (which == 1) editSkillContent(name);
                            else confirmDeleteSkill(name);
                        }).setNegativeButton("Schließen", null).show();
    }

    private void showSkillContent(String name) {
        try {
            File file = ws.resolve(".fullaicontr/skills/" + name);
            String content = ws.readFile(file);
            showWorkbenchResult(name, content);
        } catch (Exception e) {
            toast("Skill konnte nicht gelesen werden");
        }
    }

    private void editSkillContent(String name) {
        try {
            File file = ws.resolve(".fullaicontr/skills/" + name);
            String existing = ws.readFile(file);
            EditText content = new EditText(this);
            content.setText(existing);
            content.setMinLines(6);
            new AlertDialog.Builder(this).setTitle(name)
                    .setView(content).setNegativeButton("Abbrechen", null)
                    .setPositiveButton("Speichern", (dialog, which) -> {
                        try {
                            ContextInjector.writeSkill(ws, name, content.getText().toString());
                            toast("Projekt-Skill aktualisiert");
                        } catch (Exception e) {
                            toast("Skill-Fehler: " + e.getMessage());
                        }
                    }).show();
        } catch (Exception e) {
            toast("Skill konnte nicht gelesen werden");
        }
    }

    private void confirmDeleteSkill(String name) {
        new AlertDialog.Builder(this).setTitle("Skill löschen")
                .setMessage(name + " aus diesem Projekt entfernen?")
                .setNegativeButton("Abbrechen", null)
                .setPositiveButton("Löschen", (dialog, which) -> {
                    try {
                        ContextInjector.deleteSkill(ws, name);
                        toast("Projekt-Skill gelöscht");
                    } catch (Exception e) {
                        toast("Skill konnte nicht gelöscht werden");
                    }
                }).show();
    }

    private void runTests(String testFilter) {
        runWorkbenchTask("Test-Explorer", () -> {
            JSONObject args = new JSONObject();
            if (testFilter != null && !testFilter.trim().isEmpty())
                args.put("testFilter", testFilter.trim());
            com.fullaicontr.tools.RunTools.TestRunResult run =
                    com.fullaicontr.tools.RunTools.runTestsDetailed(ws, args);
            List<String> secrets = SecretRedactor.secrets(prefs);
            StringBuilder output = new StringBuilder();
            if (testFilter != null && !testFilter.trim().isEmpty())
                output.append("Filter: ").append(SecretRedactor.redact(testFilter.trim(), secrets)).append('\n');
            if (!run.command.isEmpty())
                output.append("Runner: ").append(SecretRedactor.redact(String.join(" ", run.command), secrets)).append('\n');
            if (run.summary.total > 0) {
                output.append(run.completedSuccessfully ? "✅ " : "❌ ")
                        .append(run.summary.total).append(" Tests, ")
                        .append(run.summary.failed).append(" fehlgeschlagen\n");
            } else {
                output.append(run.completedSuccessfully
                        ? "✅ Lauf abgeschlossen; der Runner hat keine Testanzahl ausgegeben.\n"
                        : "❌ Lauf fehlgeschlagen oder Test-Setup nicht erkannt.\n");
            }
            if (!run.summary.failingNames.isEmpty()) {
                output.append("\nFehlgeschlagene Tests:\n");
                for (String name : run.summary.failingNames)
                    output.append("• ").append(SecretRedactor.redact(name, secrets)).append('\n');
            }
            output.append("\n").append(SecretRedactor.redact(run.result.output, secrets));
            try {
                String previous = prefs.getRawPref("ide_test_run_history");
                prefs.setRawPref("ide_test_run_history",
                        TestRunHistory.record(previous, testFilter == null ? "" : testFilter,
                                run.completedSuccessfully, System.currentTimeMillis(),
                                run.summary.total, run.summary.failed));
            } catch (Exception ignored) {
                // Testlauf bleibt nutzbar, wenn die reine Verlaufs-Persistenz fehlschlägt.
            }
            return output.toString();
        });
    }

    private void showDiagnostics() {
        runWorkbenchTask("Lokale Diagnostik", () -> {
            List<WorkspaceIdeTools.Match> findings = WorkspaceIdeTools.diagnostics(ws, 200);
            if (findings.isEmpty()) return "Keine lokalen Diagnosen gefunden.";
            StringBuilder out = new StringBuilder(findings.size() + " Diagnosen:");
            for (WorkspaceIdeTools.Match finding : findings) out.append("\n").append(finding);
            return out.toString();
        });
    }

    private void promptRenameSymbol() {
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        form.setPadding(pad, 0, pad, 0);
        EditText symbol = new EditText(this);
        symbol.setHint("Symbolname");
        EditText replacement = new EditText(this);
        replacement.setHint("Neuer Name");
        form.addView(symbol);
        form.addView(replacement);
        new AlertDialog.Builder(this).setTitle("Symbol umbenennen")
                .setMessage("Heuristische projektweite Umbenennung als Vorschau; keine sprachanalytische Bindung.")
                .setView(form)
                .setNegativeButton("Abbrechen", null)
                .setPositiveButton("Vorschau", (dialog, which) -> {
                    String oldName = symbol.getText().toString().trim();
                    String newName = replacement.getText().toString().trim();
                    if (oldName.isEmpty() || newName.isEmpty()) {
                        toast("Alter und neuer Symbolname müssen angegeben werden");
                        return;
                    }
                    if (!newName.matches("[A-Za-z_$][A-Za-z0-9_$]*")) {
                        toast("Neuer Name ist kein einfacher Bezeichner");
                        return;
                    }
                    runWorkbenchTask("Umbenennungsvorschau", () -> {
                        List<WorkspaceIdeTools.Replacement> preview =
                                WorkspaceIdeTools.previewReplace(ws, oldName, newName);
                        if (preview.isEmpty()) return "Keine Textreferenzen gefunden.";
                        int occurrences = 0;
                        StringBuilder summary = new StringBuilder();
                        for (WorkspaceIdeTools.Replacement change : preview) {
                            occurrences += change.occurrences;
                            summary.append("\n").append(ws.relPath(change.file))
                                    .append(" (").append(change.occurrences).append(")");
                        }
                        return preview.size() + " Dateien, " + occurrences
                                + " Textreferenzen." + summary;
                    }, summary -> {
                        if (!summary.contains("Dateien,")) {
                            showWorkbenchResult("Umbenennung", summary);
                            return;
                        }
                        runWorkbenchTask("Umbenennung", () -> {
                            List<WorkspaceIdeTools.Replacement> preview =
                                    WorkspaceIdeTools.previewReplace(ws, oldName, newName);
                            int changed = WorkspaceIdeTools.applyReplacements(ws, preview);
                            return "Umbenannt: " + changed + " Textreferenzen in "
                                    + preview.size() + " Dateien.";
                        });
                    });
                }).show();
    }

    private void showCallReferences(String symbol) {
        if (symbol.isEmpty()) { toast("Symbolname darf nicht leer sein"); return; }
        runWorkbenchTask("Call-/Referenzsuche", () -> {
            List<WorkspaceIdeTools.Match> refs =
                    WorkspaceIdeTools.callReferences(ws, symbol, 200);
            if (refs.isEmpty()) return "Keine Textreferenzen für \"" + symbol + "\" gefunden.";
            StringBuilder out = new StringBuilder(refs.size() + " Referenzen:");
            for (WorkspaceIdeTools.Match ref : refs) out.append("\n").append(ref);
            return out.toString();
        });
    }

    private void showLintSummary() {
        runWorkbenchTask("Linter-Übersicht", () -> {
            List<String> result = WorkspaceIdeTools.lintSummary(ws);
            StringBuilder out = new StringBuilder();
            for (String line : result) {
                if (out.length() > 0) out.append('\n');
                out.append(line);
            }
            return out.toString();
        });
    }

    private void showLocalHunks() {
        java.util.concurrent.atomic.AtomicReference<List<GitWorkspaceTools.Hunk>> pending =
                new java.util.concurrent.atomic.AtomicReference<>();
        runWorkbenchTask("Lokale Hunks", () -> {
            String project = prefs.getActiveProject();
            Map<String, String> baseline = PushSnapshot.load(ws, project);
            List<GitWorkspaceTools.Hunk> hunks = GitWorkspaceTools.hunks(ws, baseline);
            pending.set(hunks);
            if (hunks.isEmpty()) return "Keine Änderungen gegenüber dem letzten gespeicherten Stand.";
            StringBuilder out = new StringBuilder(hunks.size() + " Datei-Hunks:\n");
            for (GitWorkspaceTools.Hunk hunk : hunks) {
                out.append("\n[").append(hunk.kind).append("] ").append(hunk.path)
                        .append("\n").append(hunk.patch, 0, Math.min(hunk.patch.length(), 5000));
            }
            return out.toString();
        }, summary -> {
            List<GitWorkspaceTools.Hunk> hunks = pending.get();
            if (hunks == null || hunks.isEmpty()) { showWorkbenchResult("Lokale Hunks", summary); return; }
            String[] labels = new String[hunks.size()];
            boolean[] staged = new boolean[hunks.size()];
            Set<String> previouslyStaged = stagedPaths(projectKey());
            for (int i = 0; i < hunks.size(); i++) {
                labels[i] = "[" + hunks.get(i).kind + "] " + hunks.get(i).path;
                staged[i] = previouslyStaged.contains(hunks.get(i).path);
            }
            new AlertDialog.Builder(this).setTitle("Hunks zum Commit stagen")
                    .setMultiChoiceItems(labels, staged, (d, which, checked) -> staged[which] = checked)
                    .setNegativeButton("Abbrechen", null)
                    .setPositiveButton("Staging speichern", (d, w) -> {
                        Set<String> selected = new HashSet<>();
                        for (int i = 0; i < hunks.size(); i++)
                            if (staged[i]) selected.add(hunks.get(i).path);
                        prefs.setRawPref(projectKey() + "_staged_paths", String.join("\n", selected));
                        toast(selected.size() + " Datei-Hunks vorgemerkt");
                        showWorkbenchResult("Lokale Hunks", summary);
                    }).show();
        });
    }

    private void showGitFileStatus() {
        runWorkbenchTask("Git-Dateistatus", () -> {
            String project = prefs.getActiveProject();
            if (project == null || project.trim().isEmpty())
                return "Wähle zuerst ein Projekt aus; der Status vergleicht es mit seinem letzten Push-Snapshot.";
            Map<String, String> baseline = PushSnapshot.load(ws, project);
            if (baseline == null)
                return "Kein gültiger Push-Snapshot für dieses Projekt. Nach einem GitHub-Push ist der Vergleich verfügbar.";
            Map<String, String> current = PushSnapshot.scanGit(ws, project);
            return GitWorkspaceTools.statusText(PushSnapshot.diff(baseline, current));
        });
    }

    private String projectKey() {
        String project = prefs.getActiveProject();
        return "ide_git_" + (project == null || project.isEmpty() ? "workspace" : project);
    }

    private Set<String> stagedPaths(String key) {
        String raw = prefs.getRawPref(key + "_staged_paths");
        Set<String> result = new HashSet<>();
        if (raw == null || raw.isEmpty()) return result;
        for (String path : raw.split("\\n")) if (!path.trim().isEmpty()) result.add(path.trim());
        return result;
    }

    private void showMergeConflicts() {
        runWorkbenchTask("Merge-Konflikte", () -> {
            List<GitWorkspaceTools.Conflict> conflicts = GitWorkspaceTools.findConflicts(ws);
            if (conflicts.isEmpty()) return "Keine Merge-Konfliktmarker gefunden.";
            runOnUiThread(() -> {
                String[] labels = new String[conflicts.size()];
                for (int i = 0; i < conflicts.size(); i++) {
                    GitWorkspaceTools.Conflict conflict = conflicts.get(i);
                    labels[i] = conflict.path + " ab Zeile " + conflict.startLine
                            + " (" + conflict.conflictCount + ")";
                }
                new AlertDialog.Builder(this).setTitle("Konfliktdatei auswählen")
                        .setItems(labels, (d, which) -> resolveConflict(conflicts.get(which))).show();
            });
            return "Gefunden: " + conflicts.size() + " Konfliktdatei(en).";
        });
    }

    private void resolveConflict(GitWorkspaceTools.Conflict conflict) {
        runWorkbenchTask("Konflikt prüfen", () -> {
            File file = ws.resolve(conflict.path);
            String content = ws.readFile(file);
            runOnUiThread(() -> new AlertDialog.Builder(this)
                    .setTitle("Merge-Konflikt lösen")
                    .setMessage(conflict.path + "\nAlle Konfliktmarker in der Datei werden aufgelöst.")
                    .setNegativeButton("Abbrechen", null)
                    .setNeutralButton("Remote/Incoming", (d, w) -> writeConflictResolution(
                            file, content, false))
                    .setPositiveButton("Lokal/Current", (d, w) -> writeConflictResolution(
                            file, content, true))
                    .show());
            return "Konfliktdatei bereit: " + conflict.path;
        });
    }

    private void writeConflictResolution(File file, String content, boolean keepLocal) {
        runWorkbenchTask("Konflikt speichern", () -> {
            if (!content.equals(ws.readFile(file))) throw new IOException("Datei wurde seit dem Prüfen geändert");
            ws.writeFile(file, GitWorkspaceTools.resolveConflict(content, keepLocal));
            return "Konflikt gespeichert: " + ws.relPath(file);
        });
    }

    private void runCommand(String command) {
        runCommand(command, RunEnvironment.parseLines(""));
    }

    private void runCommand(String command, Map<String, String> environment) {
        if (command.isEmpty()) { toast("Befehl darf nicht leer sein"); return; }
        runWorkbenchTask("Befehl", () -> {
            JSONObject args = new JSONObject();
            args.put("command", command);
            JSONObject env = new JSONObject();
            for (Map.Entry<String, String> entry : environment.entrySet())
                env.put(entry.getKey(), entry.getValue());
            args.put("env", env);
            com.fullaicontr.tools.ToolResult result = com.fullaicontr.tools.RunTools.run(ws, args);
            List<String> secrets = SecretRedactor.secrets(prefs);
            for (String value : environment.values())
                if (value.length() >= SecretRedactor.MIN_SECRET_LEN) secrets.add(value);
            return (result.success ? "Erfolgreich\n\n" : "Fehlgeschlagen oder blockiert\n\n")
                    + SecretRedactor.redact(result.output, secrets);
        });
    }

    private void showDependencies() {
        runWorkbenchTask("Abhängigkeiten", () -> {
            List<String> dependencies = WorkspaceIdeTools.dependencyOverview(ws);
            StringBuilder out = new StringBuilder(
                    "Deklarierte Pakete und Versionen (lokale Manifeste, keine Netzwerkabfrage):");
            if (dependencies.isEmpty()) out.append("\nKeine statischen Abhängigkeiten in package.json, "
                    + "requirements.txt oder Gradle-Manifests gefunden.");
            for (String dependency : dependencies) out.append("\n• ").append(dependency);
            out.append("\n\nLizenzdateien:");
            boolean licenseFound = false;
            for (File f : WorkspaceIdeTools.sourceFiles(ws)) {
                String name = f.getName().toLowerCase(Locale.ROOT);
                if (name.startsWith("license") || name.startsWith("copying") || name.startsWith("notice")) {
                    out.append("\n• ").append(ws.relPath(f));
                    licenseFound = true;
                }
            }
            if (!licenseFound) out.append("\nKeine erkannt.");
            return out.toString();
        });
    }

    private void scanSecrets() {
        runWorkbenchTask("Geheimnisse prüfen", () -> {
            List<WorkspaceIdeTools.Match> findings = WorkspaceIdeTools.scanSecrets(ws, 100);
            StringBuilder out = new StringBuilder(findings.isEmpty()
                    ? "Keine einfachen Schlüssel-/Passwortmuster gefunden."
                    : "Fundstellen (Werte sind redigiert):");
            for (WorkspaceIdeTools.Match finding : findings) out.append("\n").append(finding);
            return out.toString();
        });
    }

    private void chooseTemplate() {
        String[] labels = {"Java (Main.java)", "Python (main.py)", "Web (index.html)",
                "Java + Gradle project", "Python package + smoke test", "Web app (HTML/CSS/JS)",
                "Node.js CLI"};
        String[] ids = {"java", "python", "web", "java-gradle", "python-package", "web-app", "node-cli"};
        new AlertDialog.Builder(this).setTitle("Projektvorlage").setItems(labels, (d, which) -> {
            if (which >= 3) {
                EditText folder = new EditText(this);
                folder.setSingleLine(true);
                folder.setHint("Projektordner, z. B. demo");
                new AlertDialog.Builder(this).setTitle("Projektordner").setView(folder)
                        .setNegativeButton("Abbrechen", null)
                        .setPositiveButton("Erstellen", (dialog, button) ->
                                createStarterTemplate(ids[which], folder.getText().toString().trim()))
                        .show();
                return;
            }
            EditText path = new EditText(this);
            path.setSingleLine(true);
            path.setText(which == 0 ? "Main.java" : which == 1 ? "main.py" : "index.html");
            new AlertDialog.Builder(this).setTitle("Zieldatei").setView(path)
                    .setNegativeButton("Abbrechen", null)
                    .setPositiveButton("Erstellen", (dialog, button) -> {
                        String target = path.getText().toString().trim();
                        runWorkbenchTask("Vorlage erstellen", () -> {
                            File file = ws.resolve(target);
                            if (file.exists()) throw new IOException("Zieldatei existiert bereits: " + target);
                            ws.writeFile(file, WorkspaceIdeTools.template(ids[which]));
                            return "Vorlage erstellt: " + target;
                        });
                    }).show();
        }).show();
    }

    private void createStarterTemplate(String templateId, String folder) {
        runWorkbenchTask("Projektvorlage erstellen", () -> {
            if (folder.isEmpty() || !folder.matches("[A-Za-z0-9._-]+(?:/[A-Za-z0-9._-]+)*")
                    || folder.equals(".") || folder.equals("..")
                    || folder.contains("/../") || folder.startsWith("../") || folder.endsWith("/..")) {
                throw new IOException("Bitte einen relativen, sicheren Projektordner angeben.");
            }
            File root = ws.resolve(folder);
            if (root.exists()) throw new IOException("Zielordner existiert bereits: " + folder);
            Map<String, String> files = WorkspaceIdeTools.starterTemplateFiles(templateId);
            for (String relativePath : files.keySet()) {
                File target = ws.resolve(folder + "/" + relativePath);
                if (target.exists()) throw new IOException("Zieldatei existiert bereits: " + relativePath);
            }
            if (!root.mkdirs()) throw new IOException("Projektordner konnte nicht erstellt werden.");
            for (Map.Entry<String, String> entry : files.entrySet()) {
                File target = ws.resolve(folder + "/" + entry.getKey());
                File parent = target.getParentFile();
                if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
                    throw new IOException("Unterordner konnte nicht erstellt werden: " + entry.getKey());
                }
                ws.writeFile(target, entry.getValue());
            }
            return "Projekt erstellt: " + folder + " (" + files.size() + " Dateien)";
        });
    }

    private void showRunConfiguration() {
        String saved = prefs.getRawPref("ide_run_config_command");
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        form.setPadding(pad, 0, pad, 0);
        EditText command = new EditText(this);
        command.setSingleLine(true);
        command.setHint("Programm und Argumente, z. B. python main.py");
        command.setText(saved);
        EditText environment = new EditText(this);
        environment.setSingleLine(false);
        environment.setMinLines(2);
        environment.setMaxLines(5);
        environment.setHint("Optionale Umgebungsvariablen: NAME=Wert pro Zeile");
        form.addView(command);
        form.addView(environment);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Run-Konfiguration · Projekt-Root")
                .setMessage("Lokal, ohne Shell. Umgebungsvariablen gelten nur für diesen Start und werden nicht gespeichert.")
                .setView(form).setNegativeButton("Schließen", null)
                .setNeutralButton("Speichern", (d, w) -> {
                    String value = command.getText().toString().trim();
                    if (value.isEmpty()) toast("Befehl darf nicht leer sein");
                    else { prefs.setRawPref("ide_run_config_command", value); toast("Run-Konfiguration gespeichert"); }
                }).setPositiveButton("Speichern & starten", null).create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(v -> {
                    String value = command.getText().toString().trim();
                    if (value.isEmpty()) { toast("Befehl darf nicht leer sein"); return; }
                    final Map<String, String> env;
                    try {
                        env = RunEnvironment.parseLines(environment.getText().toString());
                    } catch (IllegalArgumentException e) {
                        environment.setError(e.getMessage());
                        return;
                    }
                    prefs.setRawPref("ide_run_config_command", value);
                    dialog.dismiss();
                    runCommand(value, env);
                }));
        dialog.show();
    }

    private void showProjectProfiles() {
        String[] actions = {"Profil speichern", "Profil laden", "Profil löschen"};
        new AlertDialog.Builder(this).setTitle("Projektprofile")
                .setItems(actions, (dialog, which) -> {
                    if (which == 0) saveProjectProfile();
                    else if (which == 1) loadProjectProfile();
                    else deleteProjectProfile();
                }).show();
    }

    private void saveProjectProfile() {
        EditText name = new EditText(this);
        name.setSingleLine(true);
        name.setHint("Profilname");
        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        name.setPadding(pad, pad, pad, pad);
        new AlertDialog.Builder(this).setTitle("Projektprofil speichern")
                .setView(name)
                .setNegativeButton("Abbrechen", null)
                .setPositiveButton("Speichern", (dialog, which) -> {
                    String profileName = name.getText().toString().trim();
                    if (profileName.isEmpty()) { toast("Profilname darf nicht leer sein"); return; }
                    try {
                        String project = ws.getActiveProject() == null ? "" : ws.getActiveProject();
                        String runCommand = prefs.getRawPref("ide_run_config_command");
                        String updated = ProjectProfileManager.save(
                                prefs.getRawPref(ProjectProfileManager.STORE_KEY),
                                profileName, project, runCommand);
                        prefs.setRawPref(ProjectProfileManager.STORE_KEY, updated);
                        toast("Profil gespeichert: " + profileName);
                    } catch (Exception e) {
                        toast("Profil konnte nicht gespeichert werden: " + e.getMessage());
                    }
                }).show();
    }

    private void loadProjectProfile() {
        List<String> names = ProjectProfileManager.names(
                prefs.getRawPref(ProjectProfileManager.STORE_KEY));
        if (names.isEmpty()) { toast("Keine Projektprofile gespeichert"); return; }
        String[] labels = names.toArray(new String[0]);
        new AlertDialog.Builder(this).setTitle("Projektprofil laden")
                .setItems(labels, (dialog, which) -> {
                    ProjectProfileManager.Profile profile = ProjectProfileManager.load(
                            prefs.getRawPref(ProjectProfileManager.STORE_KEY), labels[which]);
                    if (profile == null) { toast("Profil nicht gefunden"); return; }
                    prefs.setRawPref("ide_run_config_command", profile.runCommand);
                    if (!profile.project.isEmpty()) {
                        try {
                            ws.setActiveProject(profile.project);
                            prefs.setActiveProject(profile.project);
                            updateSubtitle();
                            rebuild();
                            toast("Profil geladen: " + profile.name);
                        } catch (Exception e) {
                            toast("Projektprofil konnte nicht aktiviert werden: " + e.getMessage());
                        }
                    } else {
                        ws.clearActiveProject();
                        prefs.setActiveProject("");
                        updateSubtitle();
                        rebuild();
                        toast("Profil geladen: " + profile.name);
                    }
                }).show();
    }

    private void deleteProjectProfile() {
        List<String> names = ProjectProfileManager.names(
                prefs.getRawPref(ProjectProfileManager.STORE_KEY));
        if (names.isEmpty()) { toast("Keine Projektprofile gespeichert"); return; }
        String[] labels = names.toArray(new String[0]);
        new AlertDialog.Builder(this).setTitle("Projektprofil löschen")
                .setItems(labels, (dialog, which) -> new AlertDialog.Builder(this)
                        .setTitle("Profil löschen?")
                        .setMessage(labels[which])
                        .setNegativeButton("Abbrechen", null)
                        .setPositiveButton("Löschen", (confirm, button) -> {
                            String updated = ProjectProfileManager.remove(
                                    prefs.getRawPref(ProjectProfileManager.STORE_KEY), labels[which]);
                            prefs.setRawPref(ProjectProfileManager.STORE_KEY, updated);
                            toast("Profil gelöscht: " + labels[which]);
                        }).show())
                .show();
    }

    private void chooseFileToFormat() {
        runWorkbenchTask("Dateien laden", () -> {
            List<File> files = WorkspaceIdeTools.sourceFiles(ws);
            List<File> candidates = new ArrayList<>();
            for (File f : files) {
                String n = f.getName().toLowerCase(Locale.ROOT);
                if (n.endsWith(".java") || n.endsWith(".kt") || n.endsWith(".js")
                        || n.endsWith(".ts") || n.endsWith(".py") || n.endsWith(".json")
                        || n.endsWith(".xml") || n.endsWith(".md") || n.endsWith(".html")
                        || n.endsWith(".css")) candidates.add(f);
            }
            runOnUiThread(() -> {
                String[] labels = new String[candidates.size()];
                for (int i = 0; i < candidates.size(); i++) labels[i] = ws.relPath(candidates.get(i));
                new AlertDialog.Builder(this).setTitle("Datei auswählen")
                        .setItems(labels, (dialog, which) -> previewFormat(candidates.get(which))).show();
            });
            return candidates.size() + " formatierbare Dateien gefunden.";
        });
    }

    private void previewFormat(File file) {
        java.util.concurrent.atomic.AtomicReference<String> formatted =
                new java.util.concurrent.atomic.AtomicReference<>();
        java.util.concurrent.atomic.AtomicReference<String> original =
                new java.util.concurrent.atomic.AtomicReference<>();
        runWorkbenchTask("Formatierungsvorschau", () -> {
            String before = ws.readFile(file);
            String after = WorkspaceIdeTools.formatFileContent(file.getName(), before);
            if (before.equals(after)) return "Keine Formatierungsänderung nötig: " + ws.relPath(file);
            original.set(before);
            formatted.set(after);
            return "Datei: " + ws.relPath(file)
                    + "\nJSON/XML werden strukturell formatiert; andere unterstützte Dateien "
                    + "normalisieren Whitespace.\n\nVorschau:\n"
                    + after.substring(0, Math.min(after.length(), 1800));
        }, preview -> {
            if (formatted.get() == null) {
                showWorkbenchResult("Formatierungsvorschau", preview);
                return;
            }
            new AlertDialog.Builder(this).setTitle("Formatierung übernehmen?")
                    .setMessage(preview).setNegativeButton("Abbrechen", null)
                    .setPositiveButton("Formatieren", (d, w) -> runWorkbenchTask("Formatieren", () -> {
                        String before = original.get();
                        String after = formatted.get();
                        if (!before.equals(ws.readFile(file))) throw new IOException("Datei wurde inzwischen geändert");
                        ws.writeFile(file, after);
                        return "Formatiert: " + ws.relPath(file);
                    })).show();
        });
    }

    private void choosePreviewFile() {
        runWorkbenchTask("Vorschau-Dateien laden", () -> {
            List<File> files = WorkspaceIdeTools.sourceFiles(ws);
            List<File> candidates = new ArrayList<>();
            for (File f : files) {
                String n = f.getName().toLowerCase(Locale.ROOT);
                if (n.endsWith(".md") || n.endsWith(".html")) candidates.add(f);
            }
            runOnUiThread(() -> {
                String[] labels = new String[candidates.size()];
                for (int i = 0; i < candidates.size(); i++) labels[i] = ws.relPath(candidates.get(i));
                new AlertDialog.Builder(this).setTitle("Markdown/HTML auswählen")
                        .setItems(labels, (dialog, which) -> showPreview(candidates.get(which))).show();
            });
            return candidates.size() + " Vorschau-Dateien gefunden.";
        });
    }

    private void showPreview(File file) {
        runWorkbenchTask("Vorschau laden", () -> {
            String content = ws.readFile(file);
            runOnUiThread(() -> {
                android.webkit.WebView web = new android.webkit.WebView(this);
                web.getSettings().setJavaScriptEnabled(false);
                web.getSettings().setAllowFileAccess(false);
                web.getSettings().setAllowContentAccess(false);
                web.setWebViewClient(new android.webkit.WebViewClient() {
                    @Override public boolean shouldOverrideUrlLoading(
                            android.webkit.WebView view, android.webkit.WebResourceRequest request) {
                        return true;
                    }
                    @Override public android.webkit.WebResourceResponse shouldInterceptRequest(
                            android.webkit.WebView view, android.webkit.WebResourceRequest request) {
                        String scheme = request.getUrl().getScheme();
                        if ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme))
                            return new android.webkit.WebResourceResponse("text/plain", "UTF-8",
                                    new java.io.ByteArrayInputStream(new byte[0]));
                        return super.shouldInterceptRequest(view, request);
                    }
                });
                String html;
                if (file.getName().toLowerCase(Locale.ROOT).endsWith(".html")) html = content;
                else html = markdownPreviewHtml(content);
                web.loadDataWithBaseURL("about:blank", html, "text/html", "UTF-8", null);
                new AlertDialog.Builder(this).setTitle(ws.relPath(file)).setView(web)
                        .setPositiveButton("Schließen", null).show();
            });
            return "Vorschau geöffnet: " + ws.relPath(file);
        });
    }

    private String markdownPreviewHtml(String markdown) {
        String escaped = markdown.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
        escaped = escaped.replaceAll("(?m)^### (.+)$", "<h3>$1</h3>")
                .replaceAll("(?m)^## (.+)$", "<h2>$1</h2>")
                .replaceAll("(?m)^# (.+)$", "<h1>$1</h1>")
                .replaceAll("\\*\\*(.+?)\\*\\*", "<strong>$1</strong>")
                .replaceAll("`([^`]+)`", "<code>$1</code>")
                .replace("\n", "<br>");
        return "<!doctype html><meta charset=\"utf-8\"><meta name=\"viewport\" "
                + "content=\"width=device-width, initial-scale=1\"><style>"
                + "body{font-family:sans-serif;padding:16px;line-height:1.55;word-wrap:break-word}"
                + "code{font-family:monospace;background:#eee;padding:2px}</style><body>" + escaped + "</body>";
    }

    // =====================================================================================
    // Projekte: auswählen / anlegen / löschen – der Agent darf NUR im aktiven Projekt arbeiten
    // =====================================================================================

    private void showProjectsDialog() {
        List<String> projects = ws.listProjects();
        String active = ws.getActiveProject();
        LinearLayout lay = new LinearLayout(this);
        lay.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        lay.setPadding(pad, pad, pad, pad);

        TextView hint = new TextView(this);
        hint.setText("Antippen = Projekt als Arbeits-Ordner aktivieren (Agent + Datei-Tools arbeiten danach NUR darin).\nLong-Click = löschen.");
        hint.setTextSize(12);
        lay.addView(hint);

        TextView none = new TextView(this);
        none.setText("🈳 Kein Projekt (Workspace-Root als Arbeits-Ordner)");
        none.setPadding(0, pad, 0, pad / 2);
        none.setTextIsSelectable(false);
        if (active == null) none.setText("✅ " + none.getText());
        none.setOnClickListener(v -> {
            ws.clearActiveProject();
            prefs.setActiveProject("");
            updateSubtitle(); rebuild();
            toast("Arbeits-Ordner: Workspace-Root");
        });
        lay.addView(none);

        for (String p : projects) {
            TextView tv = new TextView(this);
            tv.setTextSize(16);
            tv.setPadding(0, pad / 2, 0, pad / 2);
            tv.setText((p.equals(active) ? "✅ 📁 " : "📁 ") + p);
            tv.setOnClickListener(v -> switchProject(p));
            tv.setOnLongClickListener(v -> { confirmDeleteProject(p); return true; });
            lay.addView(tv);
        }
        if (projects.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("  (noch keine Projekte – unten anlegen)");
            empty.setTextSize(12);
            lay.addView(empty);
        }

        ScrollView sc = new ScrollView(this);
        sc.addView(lay);
        AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle("🗂️ Projekte")
                .setView(sc)
                .setNegativeButton("Schließen", null)
                .create();

        Button newBtn = new Button(this);
        newBtn.setText("➕ Neues Projekt");
        newBtn.setOnClickListener(v -> showNewProjectDialog());
        lay.addView(newBtn);

        Button exportBtn = new Button(this);
        exportBtn.setText("📤 Projekt exportieren (ZIP)");
        exportBtn.setOnClickListener(v -> { dlg.dismiss(); startZipExport(); });
        lay.addView(exportBtn);

        Button importBtn = new Button(this);
        importBtn.setText("📥 Projekt importieren (ZIP)");
        importBtn.setOnClickListener(v -> { dlg.dismiss(); startZipImport(); });
        lay.addView(importBtn);

        Button selfMirrorBtn = new Button(this);
        selfMirrorBtn.setText("🪞 Eigene App als Spiegelprojekt");
        selfMirrorBtn.setOnClickListener(v -> {
            dlg.dismiss();
            showSelfMirrorDialog();
        });
        lay.addView(selfMirrorBtn);

        dlg.show();
    }

    private void showSelfMirrorDialog() {
        EditText nameInput = new EditText(this);
        nameInput.setText("FullAiContr-Self");
        nameInput.setSingleLine(true);
        new AlertDialog.Builder(this)
                .setTitle("🪞 FullAiContr spiegeln")
                .setMessage("Lädt den aktuellen GitHub-Stand von "
                        + "Herbertkickelt/fullaicontr als isoliertes Projekt herunter. "
                        + "Im Spiegelprojekt müssen Schreibaktionen einzeln bestätigt werden.")
                .setView(nameInput)
                .setNegativeButton("Abbrechen", null)
                .setPositiveButton("Spiegelprojekt erstellen", (dialog, which) -> {
                    String name = Workspace.normalizeProjectName(nameInput.getText().toString());
                    if (!Workspace.isValidProjectName(name)) {
                        toast("Ungültiger Projektname");
                        return;
                    }
                    mirrorOwnRepository(name);
                }).show();
    }

    private void mirrorOwnRepository(String projectName) {
        runWorkbenchTask("Eigene App spiegeln", () -> {
            if (ws.projectExists(projectName))
                throw new IOException("Projekt existiert bereits: " + projectName);
            String previousProject = ws.getActiveProject();
            String previousPreference = prefs.getActiveProject();
            String checkpointId = timestampedCheckpointId(projectName, "self-mirror");
            try {
                ProjectArchive.Stats stats;
                try (InputStream zip = GitHubApi.openZipStream(
                        prefs.getGitHubToken(), "Herbertkickelt", "fullaicontr", "main")) {
                    stats = ProjectArchive.importZipFlat(ws, zip, projectName);
                }
                if (stats.files == 0 || stats.skipped > 0 || !stats.errors.isEmpty()
                        || stats.truncated) {
                    throw new IOException("Repository-Import ist unvollständig: " + stats.summary()
                            + (stats.errors.isEmpty() ? "" : "\n" + stats.errors.get(0)));
                }
                CheckpointManager.Stats checkpoint = snapshotComplete(projectName, checkpointId);
                prefs.setRawPref("self_improvement_project", projectName);
                prefs.setGitHubRepo(projectName, "Herbertkickelt/fullaicontr");
                prefs.setGitHubBranch(projectName, "main");
                prefs.setActiveProject(projectName);
                return "Spiegelprojekt erstellt: " + projectName + "\n"
                        + stats.summary() + "\nAusgangs-Checkpoint: " + checkpointId
                        + " (" + checkpoint.summary() + ")"
                        + "\nSchreibaktionen im Agent benötigen weiterhin einzelne Freigaben.";
            } catch (Exception failure) {
                IOException cleanupFailure = null;
                try {
                    checkpoints().deleteCheckpoint(projectName, checkpointId);
                } catch (Exception e) {
                    cleanupFailure = new IOException("Checkpoint-Bereinigung fehlgeschlagen: "
                            + e.getMessage(), e);
                }
                try {
                    if (ws.projectExists(projectName)) ws.deleteProject(projectName);
                } catch (Exception e) {
                    if (cleanupFailure == null)
                        cleanupFailure = new IOException("Projekt-Bereinigung fehlgeschlagen: "
                                + e.getMessage(), e);
                    else cleanupFailure.addSuppressed(e);
                }
                try {
                    if (previousProject != null && ws.projectExists(previousProject))
                        ws.setActiveProject(previousProject);
                    else ws.clearActiveProject();
                    prefs.setActiveProject(previousPreference);
                } catch (Exception e) {
                    if (cleanupFailure == null)
                        cleanupFailure = new IOException("Vorheriges Projekt konnte nicht aktiviert werden: "
                                + e.getMessage(), e);
                    else cleanupFailure.addSuppressed(e);
                }
                if (cleanupFailure != null) {
                    failure.addSuppressed(cleanupFailure);
                    throw new IOException((failure.getMessage() == null
                            ? "Spiegelprojekt-Erstellung fehlgeschlagen" : failure.getMessage())
                            + "\n" + cleanupFailure.getMessage(), failure);
                }
                throw failure;
            }
        }, result -> {
            if (!result.startsWith("Fehler:")) {
                ws.setActiveProject(projectName);
                updateSubtitle();
                rebuild();
            }
            showWorkbenchResult("Eigene App spiegeln", result);
        });
    }

    private void showNewProjectDialog() {
        EditText input = new EditText(this);
        input.setHint("z.B. Meine App");
        input.setText("Projekt");
        new AlertDialog.Builder(this)
                .setTitle("➕ Neues Projekt anlegen")
                .setMessage("Ordner: " + Workspace.PROJECTS_DIR + "/<Name>. Der Name darf Buchstaben, Ziffern, Leerzeichen und _ - . () enthalten.")
                .setView(input)
                .setPositiveButton("Anlegen", (d, w) -> {
                    try {
                        String name = Workspace.normalizeProjectName(input.getText().toString());
                        ws.createProject(name);
                        switchProject(name);
                        toast("✅ Projekt angelegt: " + name);
                    } catch (Exception e) {
                        toast("❌ " + e.getMessage());
                    }
                })
                .setNegativeButton("Abbrechen", null)
                .show();
    }

    private void switchProject(String name) {
        try {
            ws.setActiveProject(name);
            prefs.setActiveProject(name);
            updateSubtitle();
            rebuild();
            toast("📁 Arbeits-Ordner: " + name + " – Agent arbeitet nur darin");
        } catch (Exception e) {
            toast("❌ " + e.getMessage());
        }
    }

    private void confirmDeleteProject(String name) {
        new AlertDialog.Builder(this)
                .setTitle("🗑️ Projekt löschen")
                .setMessage("Projekt \"" + name + "\" inkl. aller Dateien endgültig löschen?")
                .setPositiveButton("Löschen", (d, w) -> {
                    try {
                        ws.deleteProject(name);
                        prefs.setActiveProject(ws.getActiveProject() == null ? "" : ws.getActiveProject());
                        updateSubtitle();
                        rebuild();
                        toast("🗑️ Projekt gelöscht: " + name);
                    } catch (Exception e) {
                        toast("❌ " + e.getMessage());
                    }
                })
                .setNegativeButton("Abbrechen", null)
                .show();
    }

    // =====================================================================================
    // Projekt als ZIP exportieren / importieren (SAF – ProjectArchive, siehe DESIGN.md)
    // =====================================================================================

    private void startZipExport() {
        String active = ws.getActiveProject();
        if (active == null) { toast("Erst ein Projekt wählen"); return; }
        zipExportLauncher.launch(active + ".zip");
    }

    /** Schreibt das aktive Projekt als ZIP in die gewählte SAF-Zieldatei.
     *  ANR-Fix A1: openOutputStream + exportZip im Hintergrund-Thread, UI-Rückmeldung via runOnUiThread. */
    private void exportActiveTo(Uri uri) {
        if (zipBusy) { toast("⏳ ZIP-Aktion läuft bereits …"); return; }
        zipBusy = true;
        toast("📤 Exportiere …");
        new Thread(() -> {
            String summary = null, error = null;
            try (OutputStream out = getContentResolver().openOutputStream(uri)) {
                if (out == null) {
                    error = "Ziel nicht beschreibbar";
                } else {
                    ProjectArchive.Stats s = ProjectArchive.exportZip(ws, out);
                    summary = s.summary();
                }
            } catch (Exception e) {
                error = "Export fehlgeschlagen: " + e.getMessage();
            }
            final String fSummary = summary, fError = error;
            runOnUiThread(() -> {
                zipBusy = false;
                if (fError != null) toast("❌ " + fError);
                else toast("✅ Export: " + fSummary);
            });
        }, "zip-export").start();
    }

    private void startZipImport() {
        zipImportLauncher.launch(new String[]{"application/zip", "application/x-zip-compressed", "*/*"});
    }

    /** Stream öffnen und halten, dann Projektnamen abfragen (Vorbefüllung = Dateiname ohne .zip). */
    private void askImportName(Uri uri) {
        try { zipImportStream = getContentResolver().openInputStream(uri); }
        catch (IOException e) { toast("❌ Öffnen fehlgeschlagen: " + e.getMessage()); return; }
        if (zipImportStream == null) { toast("❌ Datei nicht lesbar"); return; }

        String suggest = suggestNameFromUri(uri);
        EditText input = new EditText(this);
        input.setText(suggest);
        input.setSelection(suggest.length());
        new AlertDialog.Builder(this)
                .setTitle("📥 Projekt importieren (ZIP)")
                .setMessage("Projektname:\nDie ZIP-Struktur wird 1:1 ins neue Projekt übernommen.")
                .setView(input)
                .setPositiveButton("Importieren", (d, w) -> importFrom(uri, input.getText().toString()))
                .setNegativeButton("Abbrechen", (d, w) -> closeZipImportStream())
                .setOnCancelListener(d -> closeZipImportStream())
                .show();
    }

    /** Importiert die gehaltene ZIP als neues Projekt; danach Projekt aktiv lassen + UI aktualisieren.
     *  ANR-Fix A1: importZip im Hintergrund-Thread, UI-Updates via runOnUiThread, zipBusy-Guard
     *  gegen Doppel-Import; Dialog ist beim positiven Button bereits geschlossen. */
    private void importFrom(Uri uri, String name) {
        if (zipBusy) { toast("⏳ ZIP-Aktion läuft bereits …"); return; }
        try {
            if (zipImportStream == null) zipImportStream = getContentResolver().openInputStream(uri);
        } catch (IOException e) {
            toast("❌ Öffnen fehlgeschlagen: " + e.getMessage());
            return;
        }
        zipBusy = true;
        new Thread(() -> {
            String summary = null, error = null;
            try {
                ProjectArchive.Stats s = ProjectArchive.importZip(ws, zipImportStream, name);
                summary = s.summary();
            } catch (IllegalStateException e) {
                error = e.getMessage();
            } catch (Exception e) {
                error = "Import fehlgeschlagen: " + e.getMessage();
            } finally {
                closeZipImportStream();   // Stream in jedem Fall schließen (FD-Leak-Schutz)
            }
            final String fSummary = summary, fError = error;
            runOnUiThread(() -> {
                zipBusy = false;
                if (fError != null) {
                    toast("❌ " + fError);
                } else {
                    prefs.setActiveProject(ws.getActiveProject());
                    updateSubtitle();
                    rebuild();
                    toast("✅ Import: " + fSummary);
                }
            });
        }, "zip-import").start();
    }

    private void closeZipImportStream() {
        if (zipImportStream != null) {
            try { zipImportStream.close(); } catch (IOException ignore) {}
            zipImportStream = null;
        }
    }

    /** Dateiname aus der SAF-Uri (DISPLAY_NAME, Fallback LastPathSegment), ohne ".zip", gesäubert. */
    private String suggestNameFromUri(Uri uri) {
        String name = null;
        try (Cursor c = getContentResolver().query(uri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) name = c.getString(idx);
            }
        } catch (Exception ignore) { }
        if (name == null || name.trim().isEmpty()) {
            String last = uri.getLastPathSegment();
            name = last == null ? "Import" : last;
        }
        if (name.toLowerCase(Locale.ROOT).endsWith(".zip")) name = name.substring(0, name.length() - 4);
        StringBuilder sb = new StringBuilder();
        for (char ch : name.toCharArray())
            if (Character.isLetterOrDigit(ch) || " _.-()".indexOf(ch) >= 0) sb.append(ch);
        String cleaned = sb.toString().trim();
        return cleaned.isEmpty() ? "Import" : cleaned;
    }

    // =====================================================================================
    // Checkpoint-Historie: Snapshots ansehen / wiederherstellen / vergleichen / löschen.
    // Speicherort: <workspaceRoot>/.checkpoints/<projekt>/<id> (AUSSERHALB des Arbeits-Roots,
    // daher nie im Baum sichtbar). CheckpointManager wird nur genutzt, nicht verändert.
    // =====================================================================================

    /** Frischer CheckpointManager auf dem Workspace-Root (zustandslos, nutzt nur java.io). */
    private CheckpointManager checkpoints() {
        return new CheckpointManager(ws.getWorkspaceRoot());
    }

    // =====================================================================================
    // A7 Explorer-Tabs. Tab 2 „Versionen": Checkpoint-Historie eingebettet (statt Dialog);
    // Tab 3 „Diffs": Checkpoint ↔ aktueller Stand als monospace-Text. Nach Restore/Löschen/
    // Snapshot läuft die Konsistenz über rebuild() → refreshVisibleTabs() (Versions-Tab neu).
    // =====================================================================================

    /** Tab wechseln: Container-Sichtbarkeiten umschalten, Versionen/Diffs bei Bedarf rendern. */
    private void showTab(int pos) {
        tabFiles.setVisibility(pos == 0 ? View.VISIBLE : View.GONE);
        tabVersions.setVisibility(pos == 1 ? View.VISIBLE : View.GONE);
        tabDiffs.setVisibility(pos == 2 ? View.VISIBLE : View.GONE);
        if (pos == 1) renderVersionsTab(versionsContainer);
        if (pos == 2) renderDiffsTab();
    }

    /** Sichtbare Sonder-Tabs nach Inhalts-Änderungen frisch rendern (von rebuild() aus). */
    private void refreshVisibleTabs() {
        if (tabVersions.getVisibility() == View.VISIBLE) renderVersionsTab(versionsContainer);
        if (tabDiffs.getVisibility() == View.VISIBLE) renderDiffsTab();
    }

    /**
     * Tab 2 „Versionen": Inhalt des früheren Checkpoints-Dialogs als eingebettete Ansicht –
     * Liste der Checkpoints (dynamische TextViews, Long-Press = Optionen) + Snapshot-Button.
     */
    private void renderVersionsTab(LinearLayout container) {
        container.removeAllViews();
        final String proj = ws.getActiveProject();
        int pad = dp(16);
        container.setPadding(pad, pad, pad, pad);

        TextView hint = new TextView(this);
        hint.setText("Long-Press = Wiederherstellen / Vergleichen / Löschen. Stashes sind "
                + "vollständige Workspace-Snapshots und verändern den Arbeitsstand beim Sichern nicht.");
        hint.setTextSize(12);
        container.addView(hint);

        if (proj == null || proj.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("⚠️ Erst ein Projekt wählen (Menü 🗂️ Projekte).");
            empty.setTextSize(14);
            empty.setPadding(0, pad, 0, 0);
            container.addView(empty);
            return;
        }

        List<String> cps = checkpoints().listCheckpoints(proj);
        if (cps.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("  (noch keine Checkpoints – unten einen Snapshot erstellen)");
            empty.setTextSize(12);
            empty.setPadding(0, pad / 2, 0, 0);
            container.addView(empty);
        }
        for (String cpId : cps) {
            TextView tv = new TextView(this);
            tv.setTextSize(16);
            tv.setPadding(0, pad / 2, 0, pad / 2);
            tv.setTextIsSelectable(false);
            tv.setTypeface(android.graphics.Typeface.MONOSPACE);
            tv.setText((cpId.startsWith("stash-") ? "🧳 " : "🕘 ") + cpId);
            tv.setOnLongClickListener(v -> { showCheckpointOptions(proj, cpId); return true; });
            container.addView(tv);
        }

        Button snapBtn = new Button(this);
        snapBtn.setText("📸 Neuen Snapshot jetzt");
        snapBtn.setOnClickListener(v -> showSnapshotDialog(proj));
        container.addView(snapBtn);

        Button stashBtn = new Button(this);
        stashBtn.setText("🧳 Workspace-Stash sichern");
        stashBtn.setOnClickListener(v -> saveWorkspaceStash(proj));
        container.addView(stashBtn);
    }

    /** Long-Press-Optionen für einen Checkpoint: Wiederherstellen / Vergleichen / Löschen. */
    private void showCheckpointOptions(final String proj, final String id) {
        new AlertDialog.Builder(this)
                .setTitle((id.startsWith("stash-") ? "🧳 Workspace-Stash · " : "🕘 Version · ") + id)
                .setItems(new String[]{"⏪ Wiederherstellen", "🔍 Vergleichen mit aktuell", "🗑️ Löschen"},
                        (d, which) -> {
                            if (which == 0) confirmRestore(proj, id);
                            else if (which == 1) showDiffDialog(proj, id);
                            else confirmDeleteCheckpoint(proj, id);
                        })
                .setNegativeButton("Abbrechen", null)
                .show();
    }

    /** Restore mit Warnung: ALLE aktuellen Dateien werden ersetzt. Danach rebuild + Stats-Toast. */
    private void confirmRestore(final String proj, final String id) {
        final String safetyId = timestampedCheckpointId(proj, "before-restore");
        new AlertDialog.Builder(this)
                .setTitle(id.startsWith("stash-")
                        ? "⏪ Workspace-Stash wiederherstellen" : "⏪ Version wiederherstellen")
                .setMessage("ALLE aktuellen Dateien von \"" + proj + "\" werden ersetzt durch den Stand von \""
                        + id + "\". Zuvor wird der jetzige Zustand als \"" + safetyId
                        + "\" gesichert. Fortfahren?")
                .setPositiveButton("Wiederherstellen", (d, w) -> {
                    try {
                        snapshotComplete(proj, safetyId);
                    } catch (Exception e) {
                        toast("❌ Wiederherstellung abgebrochen; Schutzkopie fehlgeschlagen: "
                                + e.getMessage());
                        return;
                    }
                    try {
                        CheckpointManager.Stats s = checkpoints().restore(proj, id, ws.getRoot());
                        expandedDirs.clear();   // alte Ordner-Objekte können nach dem Restore weg sein
                        rebuild();
                        toast((s.errors.isEmpty() && !s.truncated
                                ? "✅ Wiederhergestellt: " : "⚠ Wiederherstellung unvollständig: ")
                                + s.summary() + " · Schutzkopie: " + safetyId);
                    } catch (Exception e) {
                        toast("❌ Wiederherstellen fehlgeschlagen: " + e.getMessage()
                                + " · Schutzkopie vorhanden: " + safetyId);
                    }
                })
                .setNegativeButton("Abbrechen", null)
                .show();
    }

    private void confirmDeleteCheckpoint(final String proj, final String id) {
        new AlertDialog.Builder(this)
                .setTitle("🗑️ Version löschen")
                .setMessage("Gesicherten Stand \"" + id + "\" endgültig löschen?")
                .setPositiveButton("Löschen", (d, w) -> {
                    try {
                        checkpoints().deleteCheckpoint(proj, id);
                        toast("🗑️ Gesicherter Stand gelöscht: " + id);
                    } catch (Exception e) {
                        toast("❌ Löschen fehlgeschlagen: " + e.getMessage());
                    }
                    rebuild();   // A7: Versionen-Tab über refreshVisibleTabs neu rendern
                })
                .setNegativeButton("Abbrechen", null)
                .show();
    }

    /** Snapshot-Dialog: ID abfragen (Default "cp-<Zeitstempel>"), dann snapshot(). */
    private void showSnapshotDialog(final String proj) {
        String suggest = "cp-" + new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(new Date());
        EditText input = new EditText(this);
        input.setText(suggest);
        input.setSelection(suggest.length());
        input.setTypeface(android.graphics.Typeface.MONOSPACE);
        new AlertDialog.Builder(this)
                .setTitle("📸 Neuen Snapshot erstellen")
                .setMessage("Es wird der GESAMTE aktuelle Stand von \"" + proj + "\" gesichert.\nCheckpoint-ID:")
                .setView(input)
                .setPositiveButton("Snapshot erstellen", (d, w) -> {
                    String id = input.getText().toString().trim();
                    if (!CheckpointManager.isValidId(id)) {
                        toast("❌ Ungültige ID (erlaubt: A-Z a-z 0-9 _ -, max. 64 Zeichen)");
                        return;
                    }
                    try {
                        CheckpointManager.Stats s = checkpoints().snapshot(proj, id, ws.getRoot());
                        toast("📸 Snapshot \"" + id + "\": " + s.summary());
                        rebuild();   // A7: Versionen-Tab + Diff-Auswahl frisch aufbauen
                    } catch (Exception e) {
                        toast("❌ Snapshot fehlgeschlagen: " + e.getMessage());
                    }
                })
                .setNegativeButton("Abbrechen", null)
                .show();
    }

    private void saveWorkspaceStash(String proj) {
        final String id = timestampedCheckpointId(proj, "stash");
        runWorkbenchTask("Workspace-Stash sichern", () -> {
            if (!CheckpointManager.isValidId(id)) throw new IOException("Ungültige Stash-ID");
            CheckpointManager.Stats stats = snapshotComplete(proj, id);
            return "Workspace-Stash \"" + id + "\" erstellt: " + stats.summary()
                    + "\nDer aktuelle Arbeitsstand wurde nicht verändert.";
        }, result -> {
            rebuild();
            showWorkbenchResult("Workspace-Stash", result);
        });
    }

    private CheckpointManager.Stats snapshotComplete(String project, String id) throws IOException {
        CheckpointManager manager = checkpoints();
        CheckpointManager.Stats stats = manager.snapshot(project, id, ws.getRoot());
        if (stats.errors.isEmpty() && !stats.truncated) return stats;
        if (!manager.deleteCheckpoint(project, id))
            throw new IOException("Snapshot unvollständig und Teil-Snapshot konnte nicht entfernt werden: " + id);
        throw new IOException("Snapshot unvollständig; Wiederherstellung/Sichern abgebrochen: " + stats.summary());
    }

    private String timestampedCheckpointId(String project, String prefix) {
        String base = prefix + "-" + new SimpleDateFormat("yyyyMMdd-HHmmss-SSS", Locale.ROOT)
                .format(new Date());
        String id = base;
        int suffix = 2;
        List<String> existing = checkpoints().listCheckpoints(project);
        while (existing.contains(id)) id = base + "-" + suffix++;
        return id;
    }

    /** Zeigt den kompaken Vergleich Checkpoint ↔ aktueller Stand als Textliste. */
    private void showDiffDialog(String proj, String id) {
        String diff = buildCheckpointDiff(proj, id);
        TextView tv = new TextView(this);
        tv.setTypeface(android.graphics.Typeface.MONOSPACE);
        tv.setTextSize(12);
        tv.setTextIsSelectable(true);
        tv.setPadding(dp(16), dp(12), dp(16), dp(12));
        tv.setText(diff);
        ScrollView sc = new ScrollView(this);
        sc.addView(tv);
        new AlertDialog.Builder(this)
                .setTitle("🔍 " + id + " ↔ aktuell")
                .setView(sc)
                .setPositiveButton("OK", null)
                .show();
    }

    // ---------------------------------------------------------------------------------
    // A7 Tab 3 „Diffs": Spinner-Checkpoint-Auswahl + buildCheckpointDiff als Text
    // ---------------------------------------------------------------------------------

    /** Tab 3 aufbauen: Checkpoint-Spinner füllen (Auswahl erhalten, wenn möglich) + Text aktualisieren. */
    private void renderDiffsTab() {
        String proj = ws.getActiveProject();
        List<String> cps = (proj == null || proj.isEmpty())
                ? new ArrayList<>() : checkpoints().listCheckpoints(proj);
        ArrayAdapter<String> ad = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, cps);
        ad.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        diffSpinner.setAdapter(ad);
        if (selectedDiffId != null) {
            int idx = cps.indexOf(selectedDiffId);
            if (idx >= 0) diffSpinner.setSelection(idx);
        }
        updateDiffText();
    }

    /** Vergleichstext zum aktuell gewählten Checkpoint setzen (inkl. Hinweise ohne Projekt/Checkpoints). */
    private void updateDiffText() {
        String proj = ws.getActiveProject();
        if (proj == null || proj.isEmpty()) {
            diffTextView.setText("⚠️ Erst ein Projekt wählen (Menü 🗂️ Projekte).\n\n"
                    + "Hier siehst du die Unterschiede zwischen einem Checkpoint und dem aktuellen Projektstand.");
            return;
        }
        Object sel = diffSpinner.getSelectedItem();
        if (!(sel instanceof String)) {
            diffTextView.setText("(noch keine Checkpoints – im Tab „Versionen“ einen Snapshot erstellen)");
            return;
        }
        diffTextView.setText(buildCheckpointDiff(proj, (String) sel));
    }

    /** Größen-Cap für Byte-Vergleich: darunter echter Byte-Compare, darüber nur Existenz+Größe. */
    private static final long DIFF_INLINE_BYTES = 512 * 1024;

    /**
     * Kompakter Vergleich Checkpoint ↔ aktueller Projekt-Stand: relPath-Sets beider Bäume
     * vergleichen (Checkpoint-Ordner walken + ws.getRoot() walken), identische Dateien per
     * Byte-Vergleich erkennen (nur kleine Dateien <512 KB; große zählen bei gleicher Größe
     * als unverändert). Ausgabe: "Geändert (n): …" / "Entfernt (n): …" / "Neu (n): …",
     * max. 20 Namen je Kategorie.
     */
    private String buildCheckpointDiff(String project, String id) {
        File cpDir = new File(new File(new File(ws.getWorkspaceRoot(), CheckpointManager.CHECKPOINTS_DIR), project), id);
        if (!cpDir.isDirectory()) return "Checkpoint nicht gefunden: " + project + "/" + id;

        Map<String, File> oldFiles = new TreeMap<>();
        collectRelFiles(cpDir, "", oldFiles, new int[]{CheckpointManager.MAX_FILES}, 0);
        Map<String, File> newFiles = new TreeMap<>();
        collectRelFiles(ws.getRoot(), "", newFiles, new int[]{CheckpointManager.MAX_FILES}, 0);

        List<String> changed = new ArrayList<>(), removed = new ArrayList<>();
        for (Map.Entry<String, File> e : oldFiles.entrySet()) {
            File now = newFiles.get(e.getKey());
            if (now == null) removed.add(e.getKey());
            else if (!fileContentEquals(e.getValue(), now)) changed.add(e.getKey());
        }
        List<String> added = new ArrayList<>();
        for (String rel : newFiles.keySet())
            if (!oldFiles.containsKey(rel)) added.add(rel);

        if (changed.isEmpty() && removed.isEmpty() && added.isEmpty())
            return "✅ Keine Unterschiede – Checkpoint und aktueller Stand sind identisch.";

        StringBuilder sb = new StringBuilder("Vergleich: \"")
                .append(id).append("\" ↔ aktueller Stand von \"").append(project).append("\"\n\n");
        appendDiffSection(sb, "Geändert", changed);
        appendDiffSection(sb, "Entfernt", removed);
        appendDiffSection(sb, "Neu", added);
        return sb.toString();
    }

    /** Eine Kategorie an die Diff-Liste anhängen (max. 20 Namen, Rest als "… und n weitere"). */
    private static void appendDiffSection(StringBuilder sb, String label, List<String> names) {
        if (names.isEmpty()) return;
        sb.append(label).append(" (").append(names.size()).append("): ");
        int shown = Math.min(20, names.size());
        for (int i = 0; i < shown; i++) {
            if (i > 0) sb.append(", ");
            sb.append(names.get(i));
        }
        if (names.size() > shown)
            sb.append("\n   … und ").append(names.size() - shown).append(" weitere");
        sb.append("\n");
    }

    /**
     * Walk: alle Dateien unter dir als relPath → File sammeln (budget[0] = Eintrage-Cap,
     * Symlinks überspringen, Tiefe gegen Zyklen begrenzt).
     */
    private static void collectRelFiles(File dir, String prefix, Map<String, File> out, int[] budget, int depth) {
        if (depth > CheckpointManager.MAX_DEPTH || budget[0] <= 0) return;
        File[] children = dir.listFiles();
        if (children == null) return;
        for (File c : children) {
            if (budget[0] <= 0) return;
            budget[0]--;
            if (Files.isSymbolicLink(c.toPath())) continue;
            String rel = prefix.isEmpty() ? c.getName() : prefix + "/" + c.getName();
            if (c.isDirectory()) collectRelFiles(c, rel, out, budget, depth + 1);
            else if (c.isFile()) out.put(rel, c);
        }
    }

    /** Byte-Vergleich kleiner Dateien; große (>512 KB) und unlesbare gelten bei gleicher Größe als gleich. */
    private static boolean fileContentEquals(File a, File b) {
        if (a.length() != b.length()) return false;
        if (a.length() > DIFF_INLINE_BYTES) return true;   // große Dateien: nur Existenz+Größe vergleichen
        try {
            return Arrays.equals(Files.readAllBytes(a.toPath()), Files.readAllBytes(b.toPath()));
        } catch (IOException e) {
            return false;
        }
    }

    /** Wie viele Checkpoints des aktiven Projekts diese Datei (relPath) enthalten. */
    private int checkpointCountFor(File f) {
        String proj = ws.getActiveProject();
        if (proj == null || proj.isEmpty()) return 0;
        String rel = ws.relPath(f);
        int n = 0;
        try {
            File projCpRoot = new File(new File(ws.getWorkspaceRoot(), CheckpointManager.CHECKPOINTS_DIR), proj);
            for (String cpId : checkpoints().listCheckpoints(proj))
                if (new File(projCpRoot, cpId + "/" + rel).isFile()) n++;
        } catch (Exception ignore) { }   // Feature 3 ist best-effort
        return n;
    }

    // =====================================================================================
    // Baum-Liste: flache Entry-Liste, Dirs toggeln ihre Kinder
    // =====================================================================================

    private void rebuild() {
        entries.clear();
        if (searchFilter.isEmpty()) {
            walk(ws.getRoot(), 0);
        } else {
            // Flat-Modus: rekursiv alle Dateien des Arbeits-Roots, Dirs ausblenden, Depth 0
            // (kein Padding), nur Treffer – Name ODER relativer Pfad enthält den Filter.
            for (File f : ws.listFiles(ws.getRoot(), true, 2000)) {
                if (f.isDirectory()) continue;
                String name = f.getName().toLowerCase(Locale.ROOT);
                String path = ws.relPath(f).toLowerCase(Locale.ROOT);
                if (name.contains(searchFilter) || path.contains(searchFilter))
                    entries.add(new Entry(f, 0, false));
            }
        }
        adapter.notifyDataSetChanged();
        updateDashboard();
        refreshVisibleTabs();   // A7: Versionen/Diffs mit aktuellem Stand halten
    }

    private void walk(File dir, int depth) {
        List<File> children = ws.listFiles(dir, false, 500);
        for (File f : children) {
            boolean isDir = f.isDirectory();
            entries.add(new Entry(f, depth, isDir));
            if (isDir && expandedDirs.contains(f)) walk(f, depth + 1);
        }
    }

    private void toggleDir(File dir) {
        if (expandedDirs.contains(dir)) expandedDirs.remove(dir);
        else expandedDirs.add(dir);
        rebuild();
    }

    // =====================================================================================
    // Dashboard-Kopf: Projekt-Statistik über den gesamten Arbeits-Root (<3000 Einträge, UI-Thread)
    // =====================================================================================

    /** Setzt dashboardHead: "📁 <Projekt> · N Dateien · M Ordner · X KB · zuletzt: <relativ>". */
    private void updateDashboard() {
        TextView head = findViewById(R.id.dashboardHead);
        if (head == null) return;
        int files = 0, dirs = 0;
        long bytes = 0, newest = 0;
        for (File f : ws.listFiles(ws.getRoot(), true, 3000)) {
            if (f.isDirectory()) { dirs++; continue; }
            files++;
            bytes += f.length();
            long lm = f.lastModified();
            if (lm > newest) newest = lm;
        }
        String proj = ws.getActiveProject();
        StringBuilder sb = new StringBuilder("📁 ")
                .append(proj == null || proj.isEmpty() ? "Workspace" : proj)
                .append(" · ").append(files).append(files == 1 ? " Datei" : " Dateien")
                .append(" · ").append(dirs).append(dirs == 1 ? " Ordner" : " Ordner")
                .append(" · ").append(bytesLabel(bytes));
        if (newest > 0) sb.append(" · zuletzt: ").append(DateUtils.getRelativeTimeSpanString(newest));
        head.setText(sb.toString());
    }

    /** Kompakte Gesamtgröße (B/KB/MB, deutsche Dezimalstellen) für den Dashboard-Kopf. */
    private static String bytesLabel(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024L * 1024) return String.format(Locale.GERMAN, "%.1f KB", bytes / 1024.0);
        return String.format(Locale.GERMAN, "%.1f MB", bytes / (1024.0 * 1024.0));
    }

    // =====================================================================================
    // Viewer/Editor-Dialog: Vorschau mit Highlighting, Toggle "Bearbeiten", Speichern
    // =====================================================================================

    private void openViewer(File f) {
        String content;
        try { content = ws.readFile(f); }
        catch (IOException e) { toast("❌ Lesen fehlgeschlagen: " + e.getMessage()); return; }
        final String original = content;
        // Feature 3: Hinweis, in wie vielen Checkpoints diese Datei bereits vorkommt (best-effort)
        int cpCount = checkpointCountFor(f);
        if (cpCount > 0) toast("🕘 Datei ist in " + cpCount + (cpCount == 1 ? " Checkpoint" : " Checkpoints"));
        String lang = langOf(f.getName());

        LinearLayout lay = new LinearLayout(this);
        lay.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(12);
        lay.setPadding(pad, pad, pad, pad);

        TextView tvPreview = new TextView(this);
        tvPreview.setTypeface(android.graphics.Typeface.MONOSPACE);
        tvPreview.setTextSize(12);
        tvPreview.setTextIsSelectable(true);
        tvPreview.setMaxLines(500);
        tvPreview.setText(SyntaxHighlighter.highlight(content, lang));

        ScrollView sc = new ScrollView(this);
        sc.addView(tvPreview);

        EditText edEdit = new EditText(this);
        edEdit.setTypeface(android.graphics.Typeface.MONOSPACE);
        edEdit.setTextSize(12);
        edEdit.setMinLines(6);
        edEdit.setGravity(android.view.Gravity.TOP);
        edEdit.setVisibility(View.GONE);

        lay.addView(sc);
        lay.addView(edEdit);

        final boolean[] editing = {false};
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("📄 " + ws.relPath(f))
                .setView(lay)
                .setPositiveButton("💾 Speichern", (d, w) -> {
                    try {
                        ws.writeFile(f, edEdit.getText().toString());
                        toast("✅ Gespeichert: " + ws.relPath(f));
                        rebuild();
                    } catch (IOException e) {
                        toast("❌ Schreiben fehlgeschlagen: " + e.getMessage());
                    }
                })
                .setNeutralButton("✏️ Bearbeiten", null)   // wird unten über onShow überschrieben (Dialog bleibt offen)
                .setNegativeButton("✖ Schließen", null)    // ebenso (Verwerfen-Bestätigung)
                .create();

        dialog.setOnShowListener(d -> {
            Button toggleBtn = dialog.getButton(AlertDialog.BUTTON_NEUTRAL);
            Button closeBtn = dialog.getButton(AlertDialog.BUTTON_NEGATIVE);
            toggleBtn.setOnClickListener(v -> {
                editing[0] = !editing[0];
                if (editing[0]) {
                    edEdit.setText(original);
                    sc.setVisibility(View.GONE);
                    edEdit.setVisibility(View.VISIBLE);
                    toggleBtn.setText("👁 Vorschau");
                } else {
                    // Vorschau mit dem (evtl. geänderten) Editor-Stand neu highlighten
                    tvPreview.setText(SyntaxHighlighter.highlight(edEdit.getText().toString(), lang));
                    edEdit.setVisibility(View.GONE);
                    sc.setVisibility(View.VISIBLE);
                    toggleBtn.setText("✏️ Bearbeiten");
                }
            });
            closeBtn.setOnClickListener(v -> {
                boolean changed = editing[0] && !edEdit.getText().toString().equals(original);
                if (!changed) { dialog.dismiss(); return; }
                new AlertDialog.Builder(this)
                        .setTitle("Ungespeicherte Änderungen")
                        .setMessage("Ungespeicherte Änderungen verwerfen?")
                        .setPositiveButton("Verwerfen", (d2, w2) -> dialog.dismiss())
                        .setNegativeButton("Weiter bearbeiten", null)
                        .show();
            });
        });
        dialog.show();
    }

    // =====================================================================================
    // Löschen / Umbenennen (Long-Click), Erstellen (FAB/Menu)
    // =====================================================================================

    private void showEntryOptions(Entry e) {
        new AlertDialog.Builder(this)
                .setTitle((e.isDir ? "📁 " : "📄 ") + e.file.getName())
                .setItems(new String[]{"🗑️ Löschen", "✏️ Umbenennen"}, (d, which) -> {
                    if (which == 0) confirmDelete(e.file);
                    else renameDialog(e.file);
                })
                .setNegativeButton("Abbrechen", null)
                .show();
    }

    private void confirmDelete(File f) {
        new AlertDialog.Builder(this)
                .setTitle("Löschen?")
                .setMessage(ws.relPath(f) + (f.isDirectory() ? " (inkl. Inhalt)" : "") + " wird gelöscht.")
                .setPositiveButton("Löschen", (d, w) -> {
                    try {
                        ws.deleteFile(f);
                        toast("🗑️ Gelöscht: " + ws.relPath(f));
                        rebuild();
                    } catch (IOException e) {
                        toast("❌ Löschen fehlgeschlagen: " + e.getMessage());
                    }
                })
                .setNegativeButton("Abbrechen", null)
                .show();
    }

    private void renameDialog(File f) {
        EditText input = new EditText(this);
        input.setText(f.getName());
        input.setSelection(f.getName().length());
        new AlertDialog.Builder(this)
                .setTitle("✏️ Umbenennen")
                .setView(input)
                .setPositiveButton("Umbenennen", (d, w) -> {
                    String name = input.getText().toString().trim();
                    if (name.isEmpty() || name.equals(f.getName())) return;
                    // FIX: Namen validieren – keine Pfade/Traversal-Segmente als neuer Name
                    if (name.contains("/") || name.contains(File.separator) || name.contains("\\")
                            || name.contains("..") || ".".equals(name)) {
                        toast("❌ Ungültiger Name: kein '/', kein '..'");
                        return;
                    }
                    File parent = f.getParentFile() != null ? f.getParentFile() : ws.getRoot();
                    try {
                        // FIX: Containment über ws.resolve statt String-Präfix-Vergleich
                        File target = ws.resolve(ws.relPath(parent) + "/" + name);
                        if (target.exists()) { toast("❌ Existiert bereits: " + name); return; }
                        if (f.renameTo(target)) {
                            toast("✅ Umbenannt: " + name);
                            rebuild();
                        } else {
                            // Fallback: read + write + delete (renameTo schlägt z.B. bei Dateisystem-Grenzen fehl)
                            try {
                                String content = ws.readFile(f);
                                ws.writeFile(target, content);
                                ws.deleteFile(f);
                                toast("✅ Umbenannt: " + name);
                                rebuild();
                            } catch (IOException e) {
                                toast("❌ Umbenennen fehlgeschlagen: " + e.getMessage());
                            }
                        }
                    } catch (IllegalArgumentException e) {
                        toast("❌ Ziel liegt außerhalb des Workspace");
                    }
                })
                .setNegativeButton("Abbrechen", null)
                .show();
    }

    /** Neue Datei (isFile=true, FAB) oder neuer Ordner (Menu). */
    private void showCreateDialog(final boolean isFile) {
        EditText input = new EditText(this);
        input.setHint(isFile ? "z.B. src/Main.java" : "z.B. src/neu");
        new AlertDialog.Builder(this)
                .setTitle(isFile ? "➕ Neue Datei" : "📁 Neuer Ordner")
                .setMessage("Relativer Pfad im Workspace:")
                .setView(input)
                .setPositiveButton(isFile ? "Erstellen" : "Anlegen", (d, w) -> {
                    String path = input.getText().toString().trim();
                    if (path.isEmpty()) { toast("Bitte Pfad angeben"); return; }
                    try {
                        File f = ws.resolve(path);
                        if (f.exists()) { toast("❌ Existiert bereits: " + ws.relPath(f)); return; }
                        if (isFile) {
                            ws.writeFile(f, "");
                        } else {
                            if (!f.mkdirs()) { toast("❌ Ordner konnte nicht angelegt werden"); return; }
                        }
                        toast("✅ Angelegt: " + ws.relPath(f));
                        // Eltern-Ordner aufklappen, damit der neue Eintrag sichtbar ist
                        File parent = f.getParentFile();
                        while (parent != null && !parent.equals(ws.getRoot())) { expandedDirs.add(parent); parent = parent.getParentFile(); }
                        rebuild();
                    } catch (IllegalArgumentException e) {
                        toast("❌ " + e.getMessage());
                    } catch (IOException e) {
                        toast("❌ Anlegen fehlgeschlagen: " + e.getMessage());
                    }
                })
                .setNegativeButton("Abbrechen", null)
                .show();
    }

    // =====================================================================================
    // Adapter
    // =====================================================================================

    private class FileAdapter extends RecyclerView.Adapter<EntryViewHolder> {

        @NonNull
        @Override
        public EntryViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            TextView tv = new TextView(FileExplorerActivity.this);
            tv.setTextSize(15);
            tv.setPadding(dp(16), dp(8), dp(12), dp(8));
            tv.setTextIsSelectable(false);
            return new EntryViewHolder(tv);
        }

        @Override
        public void onBindViewHolder(@NonNull EntryViewHolder h, int position) {
            Entry e = entries.get(position);
            String icon = iconFor(e);
            String name = e.file.getName() + (e.isDir ? "/" : "") + (e.isDir || expandedDirs.contains(e.file) ? "" : "  " + sizeLabel(e.file.length()));
            h.tvName.setText(icon + "  " + name);
            int padStart = dp(16 + e.depth * 18);
            h.tvName.setPadding(padStart, dp(8), dp(12), dp(8));
            h.tvName.setTypeface(android.graphics.Typeface.MONOSPACE);

            h.itemView.setOnClickListener(v -> {
                if (e.isDir) toggleDir(e.file);
                else openViewer(e.file);
            });
            h.itemView.setOnLongClickListener(v -> { showEntryOptions(e); return true; });
        }

        @Override
        public int getItemCount() { return entries.size(); }
    }

    /** Icon nach Typ/Endung (dirs: 📁/📂, files nach Extension, default 📄). */
    private String iconFor(Entry e) {
        if (e.isDir) return expandedDirs.contains(e.file) ? "📂" : "📁";
        switch (extOf(e.file.getName())) {
            case "java": case "txt": return "📄";
            case "py": return "🐍";
            case "js": case "ts": return "🟨";
            case "html": return "🌐";
            case "md": return "📝";
            case "xml": return "🧩";
            case "json": return "🧾";
            default: return "📄";
        }
    }

    private static String extOf(String name) {
        int dot = name.lastIndexOf('.');
        if (dot < 0 || dot == name.length() - 1) return "";
        return name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    /** Sprache für SyntaxHighlighter.highlight – Endungs-Aliase wie in HighlightRules.canonical. */
    private static String langOf(String name) {
        return HighlightRules.canonical(extOf(name));
    }

    private static String sizeLabel(long bytes) {
        if (bytes < 1024) return "(" + bytes + " B)";
        if (bytes < 1024 * 1024) return String.format(Locale.GERMAN, "(%.1f KB)", bytes / 1024.0);
        return String.format(Locale.GERMAN, "(%.1f MB)", bytes / (1024.0 * 1024.0));
    }

    private void toast(String msg) { Toast.makeText(this, msg, Toast.LENGTH_SHORT).show(); }

    private int dp(int value) {
        float density = getResources().getDisplayMetrics().density;
        return Math.round(value * density);
    }
}
