package com.fullaicontr;

import android.os.Bundle;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.appcompat.widget.Toolbar;

/** Project roadmap with persisted status changes. */
public class RoadmapActivity extends AppCompatActivity {
    private Prefs prefs;
    private LinearLayout list;
    private TextView summary;
    private EditText search;

    private static final String[] ITEMS = {
            "[GROSS] Echter Language-Server mit Diagnostik",
            "[GROSS] Laufzeit-Debugger und Breakpoint-Steuerung",
            "[GROSS] Repo-Map und symbolischer Kontext",
            "[GROSS] Semantische Projekt-/Symbolsuche",
            "[GROSS] Mehrdatei-Editor mit Tabs und Split",
            "[GROSS] Desktop-reifer Editor mit Faltung und Undo",
            "[GROSS] Git-Hunk-Staging und Commit-Workflow",
            "[GROSS] Branch-, Rebase- und Cherry-Pick-Workflow",
            "[GROSS] Vollständiger Konflikt-/Three-Way-Merge",
            "[GROSS] MCP-/Tool-Gateway und Berechtigungen",
            "[GROSS] Streaming-Terminal mit PTY/Sitzungen",
            "[GROSS] Test-Explorer und Fehlernavigation",
            "[GROSS] CI/CD-Ausführung und Statusrückmeldung",
            "[GROSS] Umgebungsvariablen und Run-Profile",
            "[GROSS] Secrets-, Lizenz- und Schwachstellenscan",
            "[GROSS] Freigaben-/Sandbox-/Audit-System",
            "[GROSS] Laufzeit-Checkpoints und Replay",
            "[GROSS] Aufgabenwarteschlange und Prioritäten",
            "[GROSS] Hintergrund-Agenten mit Restart/Resume",
            "[GROSS] Multi-Device-Sync und Verschlüsselung",
            "[GROSS] Kontext-Kompression und -Budget",
            "[GROSS] Intelligenter Modell-/Provider-Router",
            "[GROSS] Skills-/Prompt-/Tool-Packs",
            "[GROSS] Onboarding, Projekte und Vorlagen",
            "[GROSS] Team-/Review-Zusammenarbeit",
            "[GROSS] Lokale Offline-/On-Device-Modelle",
            "[GROSS] Mobile-first Editor-/Chat-Arbeitfläche",
            "[GROSS] Barrierefreiheit und Bedienungsprofile",
            "[GROSS] Plugin-/Extension-SDK",
            "[GROSS] Releases, Updates und Telemetrie",
            "[KLEIN] Zeilennummern und Go-to-Line",
            "[KLEIN] Codefaltung",
            "[KLEIN] Minimap",
            "[KLEIN] Auto-Vervollständigung",
            "[KLEIN] Snippets und Tab-Stops",
            "[KLEIN] JSON-, XML- und Whitespace-Formatierung",
            "[KLEIN] Quick-Fixes",
            "[KLEIN] Dateisymbol- und Klassenübersicht",
            "[KLEIN] Breadcrumb-Navigation",
            "[KLEIN] Projektweite Textsuche",
            "[KLEIN] Suchen/Ersetzen",
            "[KLEIN] Regex-Suche",
            "[KLEIN] Unified-Diff-Ansicht",
            "[KLEIN] Merge-Konfliktmarker",
            "[KLEIN] Git-Blame",
            "[KLEIN] Git-Stash",
            "[KLEIN] Geändert-/Neu-/Gelöscht-Status",
            "[KLEIN] Branch-Auswahl",
            "[KLEIN] Dateien wieder öffnen",
            "[KLEIN] Encoding-Auswahl",
            "[KLEIN] Zeilenenden-Auswahl",
            "[KLEIN] Einrückungs-/Tab-Einstellungen",
            "[KLEIN] Klammertreffer",
            "[KLEIN] Hover-Dokumentation",
            "[KLEIN] Parameter-Hilfe",
            "[KLEIN] Inlay-Hints",
            "[KLEIN] Favoriten",
            "[KLEIN] Angeheftete Tabs",
            "[KLEIN] Drag-and-Drop-Tabs",
            "[KLEIN] Multi-Cursor",
            "[KLEIN] Gefilterte Befehlspalette",
            "[KLEIN] Tastaturkürzel",
            "[KLEIN] Konfigurierbare Keymaps",
            "[KLEIN] Hell-/Dunkel-/Kontrastthemen",
            "[KLEIN] Schrift-/Zoom-Einstellungen",
            "[KLEIN] Statuszeile",
            "[KLEIN] Aktion-/Fehler-Benachrichtigungen",
            "[KLEIN] Pfad kopieren/öffnen",
            "[KLEIN] Datei in externer App öffnen",
            "[KLEIN] Dateisystem-Watcher",
            "[KLEIN] Debounced Autosave",
            "[KLEIN] Crash-/Session-Recovery",
            "[KLEIN] Netzwerk-Reconnect",
            "[KLEIN] Test einzeln erneut ausführen",
            "[KLEIN] Testfilter",
            "[KLEIN] Run-Environment-Variablen",
            "[KLEIN] Secret-Redaction",
            "[KLEIN] Lokale Aktivitätslogs",
            "[KLEIN] Update-/Rollback-Hinweise",
            "[KLEIN] Workspacespeicher-Übersicht",
    };

    private static final int[] DEFAULT_DONE = {
            4, 10, 11, 16, 18, 20, 21, 22, 26, 28, 29,
            35, 39, 40, 42, 43, 61, 64, 71, 72, 77
    };

    private static final int[] DEFAULT_PLANNED = { };
    private static final int[] DEFAULT_IN_PROGRESS = { };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = new Prefs(this);
        if (prefs.getDarkMode()) AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES);
        else AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_NO);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        Toolbar toolbar = new Toolbar(this);
        toolbar.setTitle("🗺 Coding-Roadmap");
        toolbar.setNavigationIcon(android.R.drawable.ic_media_previous);
        toolbar.setNavigationOnClickListener(v -> finish());
        root.addView(toolbar);

        summary = new TextView(this);
        summary.setText("Status je aktivem Projekt gespeichert");
        summary.setTextSize(13);
        summary.setPadding(24, 16, 24, 8);
        root.addView(summary);

        search = new EditText(this);
        search.setHint("Roadmap durchsuchen");
        search.setPadding(24, 12, 24, 12);
        search.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { render(); }
            @Override public void afterTextChanged(android.text.Editable s) { }
        });
        root.addView(search);

        ScrollView scroll = new ScrollView(this);
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(list);
        root.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        setContentView(root);
        render();
    }

    private String statusKey(int index) {
        String project = prefs.getActiveProject();
        return "roadmap_v2_" + (project == null || project.isEmpty() ? "workspace" : project)
                + "_" + index;
    }

    private String status(int index) {
        String status = prefs.getRawPref(statusKey(index));
        if (!status.isEmpty()) return status;
        for (int done : DEFAULT_DONE) if (done == index) return "done";
        for (int planned : DEFAULT_PLANNED) if (planned == index) return "planned";
        for (int inProgress : DEFAULT_IN_PROGRESS) if (inProgress == index) return "progress";
        return "progress";
    }

    private void setStatus(int index, String status) {
        prefs.setRawPref(statusKey(index), status);
        render();
    }

    private void render() {
        list.removeAllViews();
        String filter = search == null ? "" : search.getText().toString().trim().toLowerCase();
        int done = 0, progress = 0, planned = 0;
        for (String status : statuses()) {
            if ("done".equals(status)) done++;
            else if ("progress".equals(status)) progress++;
            else planned++;
        }
        summary.setText(done + " erledigt · " + progress + " in Arbeit · " + planned
                + " geplant · Fortschritt " + (done * 100 / ITEMS.length)
                + "% · 30 große Themen · 50 kleine Themen");

        for (int i = 0; i < ITEMS.length; i++) {
            if (!filter.isEmpty() && !ITEMS[i].toLowerCase().contains(filter)) continue;
            String status = status(i);
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setPadding(24, 16, 24, 16);
            card.setBackgroundResource(R.drawable.chip_bg);

            TextView title = new TextView(this);
            title.setText((i + 1) + ". " + ITEMS[i]);
            title.setTextSize(15);
            card.addView(title);

            TextView state = new TextView(this);
            state.setText(statusLabel(status));
            state.setTextSize(12);
            state.setPadding(0, 6, 0, 6);
            card.addView(state);

            ProgressBar bar = new ProgressBar(this, null,
                    android.R.attr.progressBarStyleHorizontal);
            bar.setMax(100);
            bar.setProgress("done".equals(status) ? 100 :
                    "progress".equals(status) ? 50 : 10);
            card.addView(bar);

            final int index = i;
            card.setOnClickListener(v -> {
                String current = status(index);
                String next = "planned".equals(current) ? "progress"
                        : "progress".equals(current) ? "done" : "planned";
                setStatus(index, next);
                Toast.makeText(this, ITEMS[index] + ": " + statusLabel(next),
                        Toast.LENGTH_SHORT).show();
            });
            list.addView(card);
            TextView gap = new TextView(this);
            gap.setHeight(10);
            list.addView(gap);
        }
    }

    private String[] statuses() {
        String[] result = new String[ITEMS.length];
        for (int i = 0; i < ITEMS.length; i++) result[i] = status(i);
        return result;
    }

    private String statusLabel(String status) {
        if ("done".equals(status)) return "✅ Erledigt";
        if ("progress".equals(status)) return "⏳ In Arbeit";
        return "◻️ Geplant";
    }
}
