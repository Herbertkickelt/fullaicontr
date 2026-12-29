package com.fullaicontr;

import android.app.AlertDialog;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.text.format.DateUtils;
import android.provider.OpenableColumns;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.appcompat.widget.Toolbar;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.annotation.NonNull;
import com.google.android.material.tabs.TabLayout;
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

/**
 * Datei-Browser für den Agent-Workspace (DESIGN.md §11): RecyclerView-Baum mit ein/ausklappbaren
 * Verzeichnissen, Viewer/Editor-Dialog (SyntaxHighlighter-Vorschau, Bearbeiten-Toggle, Speichern
 * mit Verwerfen-Bestätigung), neue Datei (FAB), neuer Ordner, Löschen und Umbenennen
 * (Long-Click) – alles über die Workspace-Methoden mit Pfad-Traversal-Schutz.
 * A7: Tab-Leiste „Dateien · Versionen · Diffs" – Checkpoint-Historie und Checkpoint-Diff
 * sind eingebettete Tabs statt verstreuter Menüpunkte/Dialoge.
 */
public class FileExplorerActivity extends AppCompatActivity {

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
        if (id == R.id.action_refresh) { rebuild(); toast("Aktualisiert"); return true; }
        return super.onOptionsItemSelected(item);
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

        dlg.show();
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
        hint.setText("Long-Press auf eine Version = Wiederherstellen / Vergleichen / Löschen.");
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
            tv.setText("🕘 " + cpId);
            tv.setOnLongClickListener(v -> { showCheckpointOptions(proj, cpId); return true; });
            container.addView(tv);
        }

        Button snapBtn = new Button(this);
        snapBtn.setText("📸 Neuen Snapshot jetzt");
        snapBtn.setOnClickListener(v -> showSnapshotDialog(proj));
        container.addView(snapBtn);
    }

    /** Long-Press-Optionen für einen Checkpoint: Wiederherstellen / Vergleichen / Löschen. */
    private void showCheckpointOptions(final String proj, final String id) {
        new AlertDialog.Builder(this)
                .setTitle("🕘 " + id)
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
        new AlertDialog.Builder(this)
                .setTitle("⏪ Checkpoint wiederherstellen")
                .setMessage("ALLE aktuellen Dateien von \"" + proj + "\" werden ersetzt durch den Stand von \""
                        + id + "\". Danach ist der aktuelle Zustand nicht mehr abrufbar. Fortfahren?")
                .setPositiveButton("Wiederherstellen", (d, w) -> {
                    try {
                        CheckpointManager.Stats s = checkpoints().restore(proj, id, ws.getRoot());
                        expandedDirs.clear();   // alte Ordner-Objekte können nach dem Restore weg sein
                        rebuild();
                        toast("✅ Wiederhergestellt: " + s.summary());
                    } catch (Exception e) {
                        toast("❌ Wiederherstellen fehlgeschlagen: " + e.getMessage());
                    }
                })
                .setNegativeButton("Abbrechen", null)
                .show();
    }

    private void confirmDeleteCheckpoint(final String proj, final String id) {
        new AlertDialog.Builder(this)
                .setTitle("🗑️ Checkpoint löschen")
                .setMessage("Checkpoint \"" + id + "\" endgültig löschen?")
                .setPositiveButton("Löschen", (d, w) -> {
                    try {
                        checkpoints().deleteCheckpoint(proj, id);
                        toast("🗑️ Checkpoint gelöscht: " + id);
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
