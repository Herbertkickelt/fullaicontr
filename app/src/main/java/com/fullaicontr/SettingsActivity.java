package com.fullaicontr;

import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.ArrayAdapter;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.appcompat.widget.Toolbar;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.function.IntConsumer;

/**
 * ⚙️ Einstellungen als eigene Activity (Phase A8) – Ablösung des Settings-Dialogs in MainActivity.
 * Statt aufklappbarer Karten eine FLAT-Liste mit Abschnitts-Headern; jede Zeile trägt Such-
 * Schlüsselwörter im Tag {@code R.id.settings_searchable}. Die Suchzeile blendet Zeilen, deren
 * Tag/sichtbarer Text nicht matcht, per GONE aus (leer = alles sichtbar) – zugehörige Labels
 * sitzen in derselben Zeile und werden mit ausgeblendet.
 *
 * Controls + Save-Handler sind 1:1 aus MainActivity.showSettingsDialog() übernommen (gleiche
 * Schreib-Reihenfolge). Gespeichert wird direkt in Prefs (Speichern-Button, fixiert unter der
 * Liste); Dark Mode wird hier angewendet, weitere UI-Refreshs (refreshModels, chatAdapter-
 * Schriftgröße, Copy-Button-Sichtbarkeit) macht MainActivity in onResume. Aufruf später durch
 * startActivity aus MainActivity (singleTop, nicht exportiert, kein Ergebnis-Protokoll).
 */
public class SettingsActivity extends AppCompatActivity {

    /** Eine suchbare Zeile; Keywords stehen im settings_searchable-Tag der View. */
    private static class Row {
        final View view;
        Row(View view) { this.view = view; }
    }

    private Prefs prefs;
    private LinearLayout contentRoot;
    private EditText searchInput;
    /** Alle suchbaren Zeilen in Aufbau-Reihenfolge (Abschnitts-Header inklusive). */
    private final List<Row> rows = new ArrayList<>();

    // ---- Control-Referenzen für den Save-Handler (Reihenfolge wie showSettingsDialog()) ----
    private CheckBox autoRouteCheck, routeUnlimitedCheck, autoApproveCheck, compressCheck, cleanViewCheck;
    private EditText budgetMaxInput;
    private CheckBox freeOnlyCheck, reviewGateCheck;
    private EditText promptPlanner, promptExplorer, promptCoder, promptReviewer;
    private EditText rolePlanner, roleExplorer, roleCoder, roleReviewer;
    private CheckBox fPaidCheck, fFreeCheck, fAnonymCheck, fFilterlessCheck, fUncensoredCheck;
    private CheckBox onlyTestedCheck;
    private EditText catalogUrlInput;
    private CheckBox fallbackCheck, ipRotateCheck;
    private EditText ipProxiesInput;
    private Button proxyCatalogBtn;
    private CheckBox streamingCheck, sendEnterCheck;
    private CheckBox ghAutoPushCheck;   // 🤖 Auto-Push nach Agent-Lauf (Opt-in)
    private TextView tempLabel, tokLabel, histLabel, sizeLabel, delLabel;
    private SeekBar tempBar, tokBar, histBar, sizeBar, delBar;
    private EditText promptInput;
    private CheckBox darkCheck, showProvCheck, autoScrollCheck, animCheck, timeCheck, latCheck, notiCheck, copyCheck;
    private Spinner editorIndentSpinner;
    private Spinner editorThemeSpinner;
    private Spinner editorModifierSpinner;
    private SeekBar editorFontBar;
    private TextView editorFontLabel;
    private CheckBox editorUseSpacesCheck;

    /** SAF: Key-Sicherung exportieren/importieren (eigene Launcher, Logik wie in MainActivity). */
    private androidx.activity.result.ActivityResultLauncher<String> keyExportLauncher;
    private androidx.activity.result.ActivityResultLauncher<String[]> keyImportLauncher;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        com.google.android.material.color.DynamicColors.applyIfAvailable(this); // M3: Android 12+ Wallpaper-Farben
        prefs = new Prefs(this);
        if (prefs.getDarkMode()) AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES);
        else AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_NO);   // FIX: sonst folgt die App dem System-Theme trotz Einstellung "aus"
        setContentView(R.layout.activity_settings);

        Toolbar toolbar = findViewById(R.id.settings_toolbar);
        setSupportActionBar(toolbar);
        if (getSupportActionBar() != null) getSupportActionBar().setDisplayHomeAsUpEnabled(true);
        toolbar.setNavigationOnClickListener(v -> finish());

        // Key-Sicherung (überlebt App-Deinstallation): SAF-Launcher registrieren
        keyExportLauncher = registerForActivityResult(
                new androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/json"),
                uri -> {
                    if (uri == null) return;
                    if (writeBackupTo(uri)) {
                        prefs.setBackupUri(uri.toString());
                        try { getContentResolver().takePersistableUriPermission(uri,
                                Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION); } catch (Exception ignored) { }
                        Toast.makeText(this, "✅ Keys gesichert – Auto-Sync schreibt Änderungen fortan in die Datei", Toast.LENGTH_LONG).show();
                    } else Toast.makeText(this, "❌ Export fehlgeschlagen", Toast.LENGTH_LONG).show();
                });
        keyImportLauncher = registerForActivityResult(
                new androidx.activity.result.contract.ActivityResultContracts.OpenDocument(),
                uri -> { if (uri != null) importBackupFrom(uri); });

        contentRoot = findViewById(R.id.settings_content_root);
        buildContent();

        findViewById(R.id.settings_save_button).setOnClickListener(v -> save());

        // 🔍 Suche: Zeilen ohne Treffer auf Tag/sichtbaren Text ausblenden (leer = alles VISIBLE)
        searchInput = findViewById(R.id.settings_search_input);
        searchInput.addTextChangedListener(new TextWatcher() {
            @Override public void afterTextChanged(Editable s) { applyFilter(s.toString()); }
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
        });
    }

    // ================= Flacher Aufbau: Header + Controls 1:1 aus showSettingsDialog() =================

    /** Abschnitts-Header (einfache fette Überschrift, suchbar über den Abschnitts-Union). */
    private void sectionHeader(String title, String keywords) {
        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(16);
        t.setTypeface(null, android.graphics.Typeface.BOLD);
        t.setPadding(0, dp(16), 0, dp(6));
        row(keywords + " " + title.toLowerCase(Locale.GERMAN)).addView(t);
    }

    /** Neue suchbare Zeile: Keywords wandern in den settings_searchable-Tag. */
    private LinearLayout row(String keywords) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.VERTICAL);
        r.setTag(R.id.settings_searchable, keywords);
        contentRoot.addView(r);
        rows.add(new Row(r));
        return r;
    }

    private void buildContent() {
        int withKey = 0;
        for (String p2 : ApiClient.getAllProviderNames(prefs)) if (!ApiClient.keyFor(p2, prefs).isEmpty()) withKey++;

        // ============ Abschnitt 1: Agent & Routen ============
        sectionHeader("Agent & Routen", "agent routen multi-route budget rollen prompts subagent reviewer gate auto-approve freigabe kompression clean vordergrund billig gratis unbegrenzt");
        autoRouteCheck = new CheckBox(this);
        autoRouteCheck.setText("Multi-Route: bei Limit/Quota automatisch über andere Modelle/Provider weitermachen (inkl. IP-Wechsel)");
        autoRouteCheck.setChecked(prefs.isAutoRoute());
        row("multi-route limit quota ip wechsel weitermachen").addView(autoRouteCheck);
        routeUnlimitedCheck = new CheckBox(this);
        routeUnlimitedCheck.setText("Unbegrenzt: nach erschöpften Routen weiter in Runden (15 s Pause) bis Erfolg oder Stop");
        routeUnlimitedCheck.setChecked(prefs.isRouteUnlimited());
        row("unbegrenzt routen runden pause erfolg stop").addView(routeUnlimitedCheck);
        autoApproveCheck = new CheckBox(this);
        autoApproveCheck.setText("Schreib-Operationen automatisch genehmigen (unsicher; AUS fragt vor jeder Freigabe)");
        autoApproveCheck.setChecked(prefs.isAgentAutoApprove());
        row("schreib operationen automatisch genehmigen freigabe erfragen approval").addView(autoApproveCheck);
        compressCheck = new CheckBox(this);
        compressCheck.setText("Kontext-Kompression: älteren Verlauf zusammenfassen statt abschneiden");
        compressCheck.setChecked(prefs.isContextCompression());
        row("kontext kompression verlauf zusammenfassen abschneiden").addView(compressCheck);
        cleanViewCheck = new CheckBox(this);
        cleanViewCheck.setText("Clean-Vordergrund: nur Frage/Antwort/Code/Dateien anzeigen");
        cleanViewCheck.setChecked(prefs.isCleanView());
        row("clean vordergrund frage antwort code dateien").addView(cleanViewCheck);
        LinearLayout budgetRow = row("budget provider tag limit unbegrenzt kosten");
        budgetRow.addView(label("Budget pro Provider/Tag (0 = unbegrenzt): " + prefs.getBudgetMaxPerProvider()));
        budgetMaxInput = numberInput(String.valueOf(prefs.getBudgetMaxPerProvider()));
        budgetRow.addView(budgetMaxInput);
        freeOnlyCheck = new CheckBox(this);
        freeOnlyCheck.setText("Billig-Modus: nur keyless/Gratis-Routen");
        freeOnlyCheck.setChecked(prefs.isBudgetFreeOnly());
        row("billig modus keyless gratis routen").addView(freeOnlyCheck);
        reviewGateCheck = new CheckBox(this);
        reviewGateCheck.setText("Reviewer-Gate: finale Antwort muss von der reviewer-Rolle freigegeben werden");
        reviewGateCheck.setChecked(prefs.isReviewerGate());
        row("reviewer gate finale antwort freigeben rolle").addView(reviewGateCheck);
        row("rollen prompts leer eingebaut planner explorer coder reviewer").addView(label("Rollen-Prompts (leer = eingebaut):"));
        promptPlanner = textInput("planner", prefs.getRolePromptPlanner());
        row("rollen prompt planner").addView(promptPlanner);
        promptExplorer = textInput("explorer", prefs.getRolePromptExplorer());
        row("rollen prompt explorer").addView(promptExplorer);
        promptCoder = textInput("coder", prefs.getRolePromptCoder());
        row("rollen prompt coder").addView(promptCoder);
        promptReviewer = textInput("reviewer", prefs.getRolePromptReviewer());
        row("rollen prompt reviewer").addView(promptReviewer);
        row("subagent rollen modell provider modellid haupt-modell").addView(label("Subagent-Rollen-Modell (Format Provider|ModellId, leer = Haupt-Modell):"));
        rolePlanner = textInput("planner: " + prefs.getRoleModelPlanner(), prefs.getRoleModelPlanner());
        row("subagent rollen modell planner").addView(rolePlanner);
        roleExplorer = textInput("explorer: " + prefs.getRoleModelExplorer(), prefs.getRoleModelExplorer());
        row("subagent rollen modell explorer").addView(roleExplorer);
        roleCoder = textInput("coder: " + prefs.getRoleModelCoder(), prefs.getRoleModelCoder());
        row("subagent rollen modell coder").addView(roleCoder);
        roleReviewer = textInput("reviewer: " + prefs.getRoleModelReviewer(), prefs.getRoleModelReviewer());
        row("subagent rollen modell reviewer").addView(roleReviewer);

        // ============ Abschnitt 2: Modelle & Filter ============
        sectionHeader("Modelle & Filter (" + withKey + " Provider mit Key · " + ModelCatalog.getAll().size() + " Modelle)",
                "modelle filter kategorien kostenpflichtig kostenlos anonym filterlos unzensiert getestet katalog remote url dropdown provider");
        TextView filterTitle = new TextView(this);
        filterTitle.setText("Dropdown zeigt nur Modelle, auf die ALLE aktivierten Kategorien zutreffen. Alles aus = alle Modelle.");
        filterTitle.setTextSize(12);
        row("dropdown modelle kategorien zutreffen").addView(filterTitle);
        fPaidCheck = new CheckBox(this); fPaidCheck.setText("Kostenpflichtig"); fPaidCheck.setChecked(prefs.getModelFilterPaid());
        row("kostenpflichtig paid bezahlt").addView(fPaidCheck);
        fFreeCheck = new CheckBox(this); fFreeCheck.setText("Kostenlos (Gratis-Tier / keyless)"); fFreeCheck.setChecked(prefs.getModelFilterFree());
        row("kostenlos gratis tier keyless").addView(fFreeCheck);
        fAnonymCheck = new CheckBox(this); fAnonymCheck.setText("Anonym (ohne Key/Registrierung, HF-Space)"); fAnonymCheck.setChecked(prefs.getModelFilterAnonym());
        row("anonym ohne key registrierung hf space").addView(fAnonymCheck);
        fFilterlessCheck = new CheckBox(this); fFilterlessCheck.setText("Filterlos (No Filter)"); fFilterlessCheck.setChecked(prefs.getModelFilterFilterless());
        row("filterlos no filter").addView(fFilterlessCheck);
        fUncensoredCheck = new CheckBox(this); fUncensoredCheck.setText("Unzensiert (Kategorie Uncensored)"); fUncensoredCheck.setChecked(prefs.getModelFilterUncensored());
        row("unzensiert uncensored kategorie").addView(fUncensoredCheck);
        row("beispiel kategorien kombination hf-space").addView(label("Beispiel: Filterlos+Anonym = nur der anonyme HF-Space · Kostenlos+Kostenpflichtig = nichts"));
        onlyTestedCheck = new CheckBox(this);
        onlyTestedCheck.setText("Nur positiv getestete Provider/Modelle anzeigen");
        onlyTestedCheck.setChecked(prefs.isShowOnlyTested());
        row("nur positiv getestete provider modelle anzeigen").addView(onlyTestedCheck);
        Button testAllBtn = new Button(this);
        testAllBtn.setText("Alle Provider & Modelle testen (speichert Vorab-Manifest)");
        testAllBtn.setOnClickListener(v -> runAllProviderTests());
        row("alle provider modelle testen vorab manifest").addView(testAllBtn);
        LinearLayout catalogUrlRow = row("remote katalog url json replace aktualisieren app-update");
        catalogUrlRow.addView(label("Remote-Katalog-URL (JSON mit replace) – aktualisiert Modelle ohne App-Update:"));
        catalogUrlInput = new EditText(this);
        catalogUrlInput.setText(prefs.getCatalogUrl());
        catalogUrlInput.setHint("https://…/catalog.json");
        catalogUrlInput.setTextSize(12);
        catalogUrlRow.addView(catalogUrlInput);
        Button refreshBtn = new Button(this);
        refreshBtn.setText("Katalog jetzt aktualisieren");
        refreshBtn.setOnClickListener(v -> {
            prefs.setCatalogUrl(catalogUrlInput.getText().toString().trim());
            refreshRemoteCatalog();
        });
        row("katalog jetzt aktualisieren refresh remote laden").addView(refreshBtn);
        Button catalogBtn = new Button(this);
        catalogBtn.setText("Modell-Katalog öffnen (" + ModelCatalog.getAll().size() + " Modelle)");
        catalogBtn.setOnClickListener(v -> showModelCatalog());
        row("modell katalog öffnen durchsuchen").addView(catalogBtn);

        // ============ Abschnitt 3: Keys & Sicherung ============
        sectionHeader("Keys & Sicherung (" + withKey + " Keys hinterlegt)",
                "keys api-key sicherung backup export import wiederherstellen provider verwaltung klartext auto-sync");
        Button provBtn = new Button(this);
        provBtn.setText("API-Keys eintragen — alle Provider (" + ApiClient.getAllProviderNames(prefs).size() + " Provider)");
                provBtn.setOnClickListener(v -> startActivity(new android.content.Intent(this, ProviderKeysActivity.class)));
        row("provider api keys verwalten eintragen").addView(provBtn);
        // ============ GitHub (K12: Login, Repo-Anzeige, Push, Klonen) ============
        Button ghBtn = new Button(this);
        ghBtn.setText("🐙 GitHub öffnen" + (prefs.getGitHubLogin().isEmpty() ? " – Login, Repos, Push, Klonen"
                : " – angemeldet: " + prefs.getGitHubLogin()));
        ghBtn.setOnClickListener(v -> startActivity(new android.content.Intent(this, GitHubActivity.class)));
        row("github login token repo push klonen verknüpfen commits").addView(ghBtn);
        Button releasesButton = new Button(this);
        releasesButton.setText("Release- und Rollback-Hinweise prüfen");
        releasesButton.setOnClickListener(v -> showReleaseHints(releasesButton));
        row("release update version rollback apk wiederherstellen").addView(releasesButton);
        ghAutoPushCheck = new CheckBox(this);
        ghAutoPushCheck.setText("🤖 Auto-Push: nach jedem Agent-Lauf automatisch ins verknüpfte GitHub-Repo pushen (1 Commit „Agent: …“ – braucht Token + Projekt↔Repo-Verknüpfung)");
        ghAutoPushCheck.setChecked(prefs.isGitHubAutoPush());
        row("github auto push automatisch agent lauf commit hintergrund").addView(ghAutoPushCheck);
        Button backupBtn = new Button(this);
        backupBtn.setText("Keys sichern (Datei – überlebt App-Deinstallation)");
        backupBtn.setOnClickListener(v -> keyExportLauncher.launch("fullaicontr-keys.json"));
        row("keys sichern export datei deinstallation backup").addView(backupBtn);
        Button restoreBtn = new Button(this);
        restoreBtn.setText("Keys laden (Sicherung importieren)");
        restoreBtn.setOnClickListener(v -> keyImportLauncher.launch(new String[]{"application/json", "text/plain", "*/*"}));
        row("keys laden sicherung importieren wiederherstellen import").addView(restoreBtn);
        Button activityLogButton = new Button(this);
        activityLogButton.setText("Lokales Aktivitätsprotokoll anzeigen");
        activityLogButton.setOnClickListener(v -> showActivityLog());
        row("lokales aktivitätsprotokoll diagnose ereignisse").addView(activityLogButton);
        row("sicherungsdatei klartext eigenes gerät auto-sync").addView(label("Die Sicherungsdatei enthält Keys im Klartext – nur auf eigenem Gerät. Auto-Sync aktualisiert sie bei jeder Änderung."));

        // ============ Abschnitt 4: Netzwerk & Ausgabe ============
        sectionHeader("Netzwerk & Ausgabe",
                "netzwerk fallback ausweichen ip rotation tor orbot eigene proxies streaming enter senden ausgabe");
        fallbackCheck = new CheckBox(this);
        fallbackCheck.setText("Ausweichen (Fallback): bei Fehler/fehlendem Key andere Provider versuchen. AUS = echte Fehlerursache direkt anzeigen");
        fallbackCheck.setChecked(prefs.getFallbackEnabled());
        row("fallback ausweichen fehler fehlender key provider fehlerursache").addView(fallbackCheck);
        ipRotateCheck = new CheckBox(this);
        ipRotateCheck.setText("Automatischer IP-Wechsel bei aufgebrauchten Anfragen pro IP (direkt ↔ Tor/Orbot ↔ eigene Proxys)");
        ipRotateCheck.setChecked(prefs.isIpAutoRotate());
        row("ip wechsel rotation anfragen tor orbot proxies").addView(ipRotateCheck);
        LinearLayout proxiesRow = row("eigene rotations proxies kommagetrennt host port typ");
        proxiesRow.addView(label("Eigene Rotations-Proxys (kommagetrennt, host:port:typ):"));
        ipProxiesInput = new EditText(this);
        ipProxiesInput.setText(prefs.getRotateProxies());
        ipProxiesInput.setHint("leer = nur direkt/Tor");
        proxiesRow.addView(ipProxiesInput);
        proxyCatalogBtn = new Button(this);
        proxyCatalogBtn.setText("100 oeffentliche Proxies laden (UNTRUSTED)");
        proxyCatalogBtn.setOnClickListener(v -> refreshProxyCatalog());
        proxiesRow.addView(proxyCatalogBtn);
        streamingCheck = new CheckBox(this);
        streamingCheck.setText("Streaming: Antwort wächst live mit (OpenAI-kompatible, Anthropic, Gemini, Gradio)");
        streamingCheck.setChecked(prefs.isStreaming());
        row("streaming antwort live openai kompatibel").addView(streamingCheck);
        sendEnterCheck = new CheckBox(this);
        sendEnterCheck.setText("Enter sendet (AUS = Enter = neue Zeile)");
        sendEnterCheck.setChecked(prefs.isSendOnEnter());
        row("enter sendet neue zeile taste tastatur").addView(sendEnterCheck);

        // ============ Abschnitt 5: Modellverhalten & Darstellung ============
        sectionHeader("Modellverhalten & Darstellung",
                "modellverhalten darstellung temperatur tokens system-prompt historie fenster kontext schriftgröße dark mode provider scroll animationen timestamps latenz benachrichtigungen copy-button verlauf auto-löschen");
        tempLabel = label("Temperatur (0 = präzise, 2 = kreativ): " + prefs.getTemperature());
        LinearLayout tempRow = row("temperatur präzise kreativ");
        tempRow.addView(tempLabel);
        tempBar = new SeekBar(this); tempBar.setMax(200); tempBar.setProgress((int) (prefs.getTemperature() * 100));
        tempBar.setOnSeekBarChangeListener(simpleSeek(v -> tempLabel.setText("Temperatur (0 = präzise, 2 = kreativ): " + String.format("%.2f", v / 100.0))));
        tempRow.addView(tempBar);
        tokLabel = label("Max. Tokens: " + prefs.getMaxTokens());
        LinearLayout tokRow = row("max tokens maximale länge");
        tokRow.addView(tokLabel);
        tokBar = new SeekBar(this); tokBar.setMax(4000); tokBar.setProgress(prefs.getMaxTokens());
        tokBar.setOnSeekBarChangeListener(simpleSeek(v -> tokLabel.setText("Max. Tokens: " + v)));
        tokRow.addView(tokBar);
        LinearLayout sysPromptRow = row("system prompt grundanweisung modell");
        sysPromptRow.addView(label("System-Prompt (Grundanweisung an das Modell):"));
        promptInput = new EditText(this); promptInput.setText(prefs.getSystemPrompt()); promptInput.setMinLines(3);
        sysPromptRow.addView(promptInput);
        histLabel = label("Historie-Fenster (Kontext): " + prefs.getHistoryWindow());
        LinearLayout histRow = row("historie fenster kontext verlauf");
        histRow.addView(histLabel);
        histBar = new SeekBar(this); histBar.setMax(30); histBar.setProgress(prefs.getHistoryWindow());
        histBar.setOnSeekBarChangeListener(simpleSeek(v -> histLabel.setText("Historie-Fenster (Kontext): " + v)));
        histRow.addView(histBar);
        sizeLabel = label("Schriftgröße im Chat: " + prefs.getFontSize());
        LinearLayout sizeRow = row("schriftgröße chat schrift texte");
        sizeRow.addView(sizeLabel);
        sizeBar = new SeekBar(this); sizeBar.setMax(30); sizeBar.setProgress(prefs.getFontSize() - 10);
        sizeBar.setOnSeekBarChangeListener(simpleSeek(v -> sizeLabel.setText("Schriftgröße im Chat: " + (v + 10))));
        sizeRow.addView(sizeBar);
        LinearLayout editorIndentRow = row("editor einrückung tab leerzeichen indents 2 4 8");
        editorIndentRow.addView(label("Editor-Einrückung (Tab-Größe):"));
        editorIndentSpinner = new Spinner(this);
        String[] indentLabels = {"2 Leerzeichen", "4 Leerzeichen", "8 Leerzeichen", "Tab-Zeichen"};
        editorIndentSpinner.setAdapter(new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_dropdown_item, indentLabels));
        int indent = prefs.getEditorIndentSize();
        int indentSelection = prefs.getEditorUseSpaces()
                ? (indent == 2 ? 0 : indent == 8 ? 2 : 1) : 3;
        editorIndentSpinner.setSelection(indentSelection);
        editorIndentRow.addView(editorIndentSpinner);
        editorUseSpacesCheck = new CheckBox(this);
        editorUseSpacesCheck.setText("Leerzeichen statt Tab-Zeichen verwenden");
        editorUseSpacesCheck.setChecked(prefs.getEditorUseSpaces());
        editorUseSpacesCheck.setOnCheckedChangeListener((button, checked) -> {
            if (!checked && editorIndentSpinner.getSelectedItemPosition() != 3)
                editorIndentSpinner.setSelection(3);
            else if (checked && editorIndentSpinner.getSelectedItemPosition() == 3)
                editorIndentSpinner.setSelection(1);
        });
        editorIndentSpinner.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(android.widget.AdapterView<?> parent,
                                                 android.view.View view, int position, long id) {
                editorUseSpacesCheck.setChecked(position != 3);
            }
            @Override public void onNothingSelected(android.widget.AdapterView<?> parent) { }
        });
        row("editor leerzeichen tab einrückung").addView(editorUseSpacesCheck);
        LinearLayout editorFontRow = row("editor schriftgröße zoom barrierefreiheit");
        editorFontLabel = label("Editor-Schriftgröße: " + prefs.getEditorFontSize() + " sp");
        editorFontRow.addView(editorFontLabel);
        editorFontBar = new SeekBar(this);
        editorFontBar.setMax(14);
        editorFontBar.setProgress(prefs.getEditorFontSize() - 10);
        editorFontBar.setOnSeekBarChangeListener(simpleSeek(
                value -> editorFontLabel.setText("Editor-Schriftgröße: " + (value + 10) + " sp")));
        editorFontRow.addView(editorFontBar);
        LinearLayout editorThemeRow = row("editor theme hell dunkel kontrast");
        editorThemeRow.addView(label("Editor-Farbschema:"));
        editorThemeSpinner = new Spinner(this);
        String[] themes = {"System", "Hell", "Dunkel", "Hoher Kontrast"};
        editorThemeSpinner.setAdapter(new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_dropdown_item, themes));
        String currentTheme = prefs.getEditorTheme();
        editorThemeSpinner.setSelection("light".equals(currentTheme) ? 1
                : "dark".equals(currentTheme) ? 2 : "contrast".equals(currentTheme) ? 3 : 0);
        editorThemeRow.addView(editorThemeSpinner);
        LinearLayout editorModifierRow = row("editor tastatur kürzel keymap ctrl meta cmd");
        editorModifierRow.addView(label("Primärtastaturkürzel:"));
        editorModifierSpinner = new Spinner(this);
        editorModifierSpinner.setAdapter(new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_dropdown_item,
                new String[]{"Ctrl", "Meta / Cmd"}));
        editorModifierSpinner.setSelection(
                "meta".equals(prefs.getEditorShortcutModifier()) ? 1 : 0);
        editorModifierRow.addView(editorModifierSpinner);
        darkCheck = new CheckBox(this); darkCheck.setText("Dark Mode"); darkCheck.setChecked(prefs.getDarkMode());
        row("dark mode dunkel hell theme").addView(darkCheck);
        showProvCheck = new CheckBox(this); showProvCheck.setText("Provider unter jeder Antwort anzeigen"); showProvCheck.setChecked(prefs.getShowProvider());
        row("provider unter antwort anzeigen").addView(showProvCheck);
        autoScrollCheck = new CheckBox(this); autoScrollCheck.setText("Auto-Scroll"); autoScrollCheck.setChecked(prefs.getAutoScroll());
        row("auto scroll automatisch scrollen").addView(autoScrollCheck);
        animCheck = new CheckBox(this); animCheck.setText("Animationen"); animCheck.setChecked(prefs.getAnimations());
        row("animationen effekte").addView(animCheck);
        timeCheck = new CheckBox(this); timeCheck.setText("Timestamps anzeigen"); timeCheck.setChecked(prefs.getShowTimestamps());
        row("timestamps uhrzeit anzeigen zeit").addView(timeCheck);
        latCheck = new CheckBox(this); latCheck.setText("Latenz anzeigen"); latCheck.setChecked(prefs.getShowLatency());
        row("latenz anzeigen dauer ms").addView(latCheck);
        notiCheck = new CheckBox(this); notiCheck.setText("Benachrichtigungen"); notiCheck.setChecked(prefs.getNotifications());
        row("benachrichtigungen notification").addView(notiCheck);
        copyCheck = new CheckBox(this); copyCheck.setText("Copy-Button"); copyCheck.setChecked(prefs.getCopyButton());
        row("copy button kopieren").addView(copyCheck);
        delLabel = label("Chatverlauf auto-löschen nach Tagen (0 = aus): " + prefs.getAutoDeleteDays());
        LinearLayout delRow = row("chatverlauf auto löschen tage automatisch");
        delRow.addView(delLabel);
        delBar = new SeekBar(this); delBar.setMax(30); delBar.setProgress(prefs.getAutoDeleteDays());
        delBar.setOnSeekBarChangeListener(simpleSeek(v -> delLabel.setText("Chatverlauf auto-löschen nach Tagen (0 = aus): " + v)));
        delRow.addView(delBar);
    }

    private void showActivityLog() {
        try {
            List<String> entries = LocalActivityLog.read(this);
            AlertDialog.Builder dialog = new AlertDialog.Builder(this)
                    .setTitle("Lokales Aktivitätsprotokoll");
            if (entries.isEmpty()) dialog.setMessage("Noch keine Ereignisse protokolliert.");
            else dialog.setItems(entries.toArray(new String[0]), null)
                    .setNeutralButton("Leeren", (d, w) -> confirmClearActivityLog());
            dialog.setPositiveButton("Schließen", null).show();
        } catch (RuntimeException e) {
            Toast.makeText(this, "Protokoll konnte nicht gelesen werden: " + e.getMessage(),
                    Toast.LENGTH_LONG).show();
        }
    }

    private void showReleaseHints(Button button) {
        button.setEnabled(false);
        button.setText("Release-Informationen werden geladen …");
        new Thread(() -> {
            List<GitHubReleaseChecker.Release> releases = null;
            String error = null;
            try {
                releases = GitHubReleaseChecker.fetch();
            } catch (Exception e) {
                error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            }
            List<GitHubReleaseChecker.Release> result = releases;
            String failure = error;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                button.setEnabled(true);
                button.setText("Release- und Rollback-Hinweise prüfen");
                if (failure != null) {
                    Toast.makeText(this, "Release-Informationen nicht verfügbar: " + failure,
                            Toast.LENGTH_LONG).show();
                    return;
                }
                displayReleaseHints(result);
            });
        }, "release-hints").start();
    }

    private void displayReleaseHints(List<GitHubReleaseChecker.Release> releases) {
        String installed = "unbekannt";
        try {
            String version = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
            if (version != null && !version.isEmpty()) installed = version;
        } catch (Exception e) {
            installed = "nicht ermittelbar: " + e.getMessage();
        }
        if (releases == null || releases.isEmpty()) {
            new AlertDialog.Builder(this).setTitle("Release- und Rollback-Hinweise")
                    .setMessage("Installierte Version: " + installed
                            + "\nEs gibt noch keine veröffentlichten stabilen Releases.")
                    .setPositiveButton("Schließen", null).show();
            return;
        }
        GitHubReleaseChecker.Release latest = releases.get(0);
        String note = "Installiert: " + installed + "\nNeuester stabiler Release: "
                + latest.displayName()
                + "\n\nEs wird nichts automatisch heruntergeladen oder installiert. "
                + "Für ein Rollback vorher Workspace sichern und eine ältere Version auf der "
                + "offiziellen Releases-Seite auswählen. Android kann bei abweichender Signatur "
                + "eine Deinstallation vor dem Downgrade verlangen.";
        AlertDialog.Builder dialog = new AlertDialog.Builder(this)
                .setTitle("Release- und Rollback-Hinweise")
                .setMessage(note)
                .setPositiveButton("Release-Seite öffnen", (d, w) -> openReleasePage(latest));
        if (releases.size() > 1)
            dialog.setNeutralButton("Ältere Releases", (d, w) -> displayOlderReleases(releases));
        dialog.setNegativeButton("Schließen", null).show();
    }

    private void displayOlderReleases(List<GitHubReleaseChecker.Release> releases) {
        List<GitHubReleaseChecker.Release> older =
                new ArrayList<>(releases.subList(1, releases.size()));
        String[] labels = new String[older.size()];
        for (int i = 0; i < older.size(); i++) labels[i] = older.get(i).displayName();
        new AlertDialog.Builder(this).setTitle("Ältere Releases (Rollback)")
                .setItems(labels, (dialog, selected) -> openReleasePage(older.get(selected)))
                .setNegativeButton("Schließen", null).show();
    }

    private void openReleasePage(GitHubReleaseChecker.Release release) {
        if (release == null || release.url.isEmpty()) {
            Toast.makeText(this, "Für diesen Release gibt es keinen sicheren offiziellen Link",
                    Toast.LENGTH_LONG).show();
            return;
        }
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(release.url)));
        } catch (Exception e) {
            Toast.makeText(this, "Release-Seite konnte nicht geöffnet werden: " + e.getMessage(),
                    Toast.LENGTH_LONG).show();
        }
    }

    private void confirmClearActivityLog() {
        new AlertDialog.Builder(this).setTitle("Protokoll leeren?")
                .setMessage("Alle lokal gespeicherten Aktivitätsereignisse werden gelöscht.")
                .setNegativeButton("Abbrechen", null)
                .setPositiveButton("Leeren", (dialog, selected) -> {
                    try {
                        LocalActivityLog.clear(this);
                        Toast.makeText(this, "Aktivitätsprotokoll geleert", Toast.LENGTH_SHORT).show();
                    } catch (RuntimeException e) {
                        Toast.makeText(this, "Protokoll konnte nicht geleert werden: "
                                + e.getMessage(), Toast.LENGTH_LONG).show();
                    }
                }).show();
    }

    // ================= 🔍 Suchmechanik =================

    /**
     * Filter: Zeile sichtbar, wenn ihr Keywords-Tag ODER ihr sichtbarer Text/Hint die
     * (kleingeschriebene) Eingabe enthält; bei leerer Eingabe alle Zeilen VISIBLE.
     * Abschnitts-Header tragen die Union der Abschnitts-Schlüsselwörter und bleiben daher
     * sichtbar, solange irgendein Control des Abschnitts matcht.
     */
    private void applyFilter(String raw) {
        String q = raw == null ? "" : raw.trim().toLowerCase(Locale.GERMAN);
        if (q.isEmpty()) {
            for (Row r : rows) r.view.setVisibility(View.VISIBLE);
            return;
        }
        for (Row r : rows) {
            Object tag = r.view.getTag(R.id.settings_searchable);
            String kw = tag instanceof String ? (String) tag : "";
            r.view.setVisibility((kw.contains(q) || visibleTextContains(r.view, q)) ? View.VISIBLE : View.GONE);
        }
    }

    /** Scannt rekursiv Text/Hint aller TextView-Nachfahren (CheckBox/Button/EditText sind TextViews). */
    private boolean visibleTextContains(View v, String q) {
        if (v instanceof TextView) {
            TextView t = (TextView) v;
            if (t.getText() != null && t.getText().toString().toLowerCase(Locale.GERMAN).contains(q)) return true;
            if (t.getHint() != null && t.getHint().toString().toLowerCase(Locale.GERMAN).contains(q)) return true;
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) if (visibleTextContains(g.getChildAt(i), q)) return true;
        }
        return false;
    }

    // ================= 💾 Speichern (1:1 die Positive-Button-Logik des Dialogs) =================

    private void save() {
        prefs.setTemperature(tempBar.getProgress() / 100.0);
        prefs.setMaxTokens(tokBar.getProgress());
        prefs.setSystemPrompt(promptInput.getText().toString().trim());
        prefs.setHistoryWindow(histBar.getProgress());
        prefs.setFallbackEnabled(fallbackCheck.isChecked());
        prefs.setDarkMode(darkCheck.isChecked());
        prefs.setShowProvider(showProvCheck.isChecked());
        prefs.setAutoScroll(autoScrollCheck.isChecked());
        prefs.setAnimations(animCheck.isChecked());
        prefs.setShowTimestamps(timeCheck.isChecked());
        prefs.setShowLatency(latCheck.isChecked());
        prefs.setNotifications(notiCheck.isChecked());
        prefs.setCopyButton(copyCheck.isChecked());
        prefs.setFontSize(sizeBar.getProgress() + 10);
        int indentSelection = editorIndentSpinner.getSelectedItemPosition();
        prefs.setEditorUseSpaces(indentSelection != 3);
        prefs.setEditorIndentSize(indentSelection == 0 ? 2
                : indentSelection == 2 ? 8 : 4);
        prefs.setEditorFontSize(editorFontBar.getProgress() + 10);
        int themeSelection = editorThemeSpinner.getSelectedItemPosition();
        prefs.setEditorTheme(themeSelection == 1 ? "light"
                : themeSelection == 2 ? "dark" : themeSelection == 3 ? "contrast" : "system");
        prefs.setEditorShortcutModifier(editorModifierSpinner.getSelectedItemPosition() == 1
                ? "meta" : "ctrl");
        prefs.setAutoDeleteDays(delBar.getProgress());
        prefs.setAutoRoute(autoRouteCheck.isChecked());
        prefs.setRouteUnlimited(routeUnlimitedCheck.isChecked());
        prefs.setAgentAutoApprove(autoApproveCheck.isChecked());
        prefs.setContextCompression(compressCheck.isChecked());
        prefs.setCleanView(cleanViewCheck.isChecked());
        try { prefs.setBudgetMaxPerProvider(Integer.parseInt(budgetMaxInput.getText().toString().trim())); } catch (Exception ignored) { }
        prefs.setBudgetFreeOnly(freeOnlyCheck.isChecked());
        prefs.setRoleModelPlanner(rolePlanner.getText().toString().trim());
        prefs.setRoleModelExplorer(roleExplorer.getText().toString().trim());
        prefs.setRoleModelCoder(roleCoder.getText().toString().trim());
        prefs.setRoleModelReviewer(roleReviewer.getText().toString().trim());
        prefs.setReviewerGate(reviewGateCheck.isChecked());
        prefs.setRolePromptPlanner(promptPlanner.getText().toString().trim());
        prefs.setRolePromptExplorer(promptExplorer.getText().toString().trim());
        prefs.setRolePromptCoder(promptCoder.getText().toString().trim());
        prefs.setRolePromptReviewer(promptReviewer.getText().toString().trim());
        prefs.setModelFilterPaid(fPaidCheck.isChecked());
        prefs.setModelFilterFree(fFreeCheck.isChecked());
        prefs.setModelFilterAnonym(fAnonymCheck.isChecked());
        prefs.setModelFilterFilterless(fFilterlessCheck.isChecked());
        prefs.setModelFilterUncensored(fUncensoredCheck.isChecked());
        prefs.setShowOnlyTested(onlyTestedCheck.isChecked());
        prefs.setCatalogUrl(catalogUrlInput.getText().toString().trim());
        prefs.setIpAutoRotate(ipRotateCheck.isChecked());
        prefs.setRotateProxies(ipProxiesInput.getText().toString());
        prefs.setStreaming(streamingCheck.isChecked());
        prefs.setGitHubAutoPush(ghAutoPushCheck.isChecked());
        prefs.setSendOnEnter(sendEnterCheck.isChecked());
        if (darkCheck.isChecked()) AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES);
        else AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_NO);
        Toast.makeText(this, getString(R.string.settings_saved), Toast.LENGTH_SHORT).show();
        // UI-Refreshs (refreshModels, chatAdapter.setFontSize, copyButton-Sichtbarkeit) macht MainActivity in onResume.
    }

    // ================= Aktions-Buttons (Replicas aus MainActivity, ohne deren UI-Refreshs) =================

    /** 🧪 Alle Provider testen – wie MainActivity.runAllProviderTests, nur ohne Modell-Refresh. */
    private void runAllProviderTests() {
        List<String> custom = new ArrayList<>();
        for (CustomProvider cp : prefs.getCustomProviders()) custom.add(cp.name);
        // 1) VORAB: Manifest aller Provider + Modelle speichern
        prefs.setTestManifest(ProviderTester.buildManifest(ModelCatalog.getAll(), custom));

        List<String> providers = new ArrayList<>(ApiClient.getAllProviderNames(prefs));
        Collections.sort(providers, String.CASE_INSENSITIVE_ORDER);
        final List<String> fProviders = providers;

        LinearLayout lay = new LinearLayout(this);
        lay.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        lay.setPadding(pad, pad, pad, pad);
        TextView log = new TextView(this);
        log.setTextSize(12);
        log.setText("Speichere Manifest (" + fProviders.size() + " Provider + Modelle) …\nHinweis: echte Mini-Anfragen (keyless brauchen 45 s Abstand).\n");
        ScrollView sc = new ScrollView(this);
        sc.addView(lay);
        lay.addView(log);
        AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle("🧪 Provider-Test (" + fProviders.size() + " Provider)")
                .setView(sc)
                .setNegativeButton("Fenster schließen", null)
                .show();

        new Thread(() -> {
            List<ProviderTester.TestEntry> results = new ArrayList<>();
            int ok = 0, err = 0, nokey = 0, lim = 0;
            for (String p : fProviders) {
                if (isFinishing() || !dlg.isShowing()) break;
                ProviderTester.TestEntry t = testProviderNow(p);
                results.add(t);
                switch (t.status) {
                    case ProviderTester.OK: ok++; break;
                    case ProviderTester.ERROR: err++; break;
                    case ProviderTester.NO_KEY: nokey++; break;
                    default: lim++; break;
                }
                String icon = t.status.equals(ProviderTester.OK) ? "✅" : t.status.equals(ProviderTester.ERROR) ? "❌"
                        : t.status.equals(ProviderTester.NO_KEY) ? "⏳" : "🚦";
                String line = icon + " " + t.provider + " · " + t.status
                        + (t.status.equals(ProviderTester.OK) ? " (" + t.latencyMs + " ms)" : "")
                        + (t.status.equals(ProviderTester.ERROR) && !t.detail.isEmpty() ? " – " + cut60(t.detail) : "") + "\n";
                runOnUiThread(() -> log.append(line));
            }
            prefs.setTestResults(ProviderTester.buildResultsJson(results));
            final String summary = "\n─────\n✅ OK: " + ok + "  ·  ❌ Fehler: " + err + "  ·  🚦 limitiert: " + lim
                    + "  ·  ⏳ ohne Key: " + nokey
                    + "\nErgebnisse gespeichert. ⚙️ „✅ Nur positiv getestete anzeigen\" filtert das Dropdown.";
            runOnUiThread(() -> log.append(summary));
        }, "provider-test-suite").start();
    }

    /** Einzelner Provider-Ping (wie MainActivity.testProviderNow). */
    private ProviderTester.TestEntry testProviderNow(String prov) {
        long start = System.currentTimeMillis();
        String model = "";
        try {
            ModelCatalog.ModelEntry first = null;
            for (ModelCatalog.ModelEntry e : ModelCatalog.getAll())
                if (e.provider.equals(prov)) { first = e; break; }
            model = prefs.getProviderModel(prov);
            if (model == null || model.isEmpty()) model = first != null ? first.modelId : "";
            ApiClient.Result r = ApiClient.callSingle(ApiClient.getProviderInfo(prov, prefs), prefs,
                    new ArrayList<>(), "ping", null);
            long latency = System.currentTimeMillis() - start;
            String status = ProviderTester.classify(r.isError, r.text);
            String detail = r.isError ? (r.text == null ? "" : r.text) : ("Antwort: " + (r.text == null ? "" : r.text));
            if (detail.length() > 300) detail = detail.substring(0, 300) + " …";
            return new ProviderTester.TestEntry(prov, status, detail, latency, model, System.currentTimeMillis());
        } catch (Exception e) {
            return new ProviderTester.TestEntry(prov, ProviderTester.ERROR,
                    "Test-Fehler: " + (e.getMessage() == null ? e.toString() : e.getMessage()),
                    System.currentTimeMillis() - start, model, System.currentTimeMillis());
        }
    }

    private static String cut60(String s) {
        if (s == null) return "";
        return s.length() <= 60 ? s : s.substring(0, 60) + "…";
    }

    /** Remote-Katalog laden und spiegeln (wie MainActivity.refreshRemoteCatalog, ohne Modell-Refresh). */
    private void refreshRemoteCatalog() {
        String url = prefs.getCatalogUrl();
        if (url.isEmpty()) { Toast.makeText(this, "Erst Katalog-URL in Einstellungen setzen", Toast.LENGTH_LONG).show(); return; }
        Toast.makeText(this, "Lade Remote-Katalog …", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            try {
                int n = CatalogRemote.applyFromUrl(url);
                prefs.setRawPref("catalog_remote_mirror", CatalogRemote.toJsonForSave(ModelCatalog.getRemoteOverrides()));
                if (!isFinishing()) runOnUiThread(() ->
                        Toast.makeText(this, "Katalog aktualisiert (" + n + " Overrides)", Toast.LENGTH_LONG).show());
            } catch (Exception ex) {
                if (!isFinishing()) runOnUiThread(() ->
                        Toast.makeText(this, "Katalog-Refresh: " + ex.getMessage(), Toast.LENGTH_LONG).show());
            }
        }, "catalog-refresh").start();
    }

    private void refreshProxyCatalog() {
        proxyCatalogBtn.setEnabled(false);
        Toast.makeText(this, "Lade 100 oeffentliche, nicht vertrauenswürdige Proxies …", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            try {
                List<String> entries = ProxyCatalog.fetch();
                if (entries.isEmpty()) throw new IllegalStateException("Keine gültigen Proxy-Einträge gefunden");
                String csv = ProxyCatalog.toCsv(entries);
                runOnUiThread(() -> {
                    ipProxiesInput.setText(csv);
                    prefs.setRotateProxies(csv);
                    proxyCatalogBtn.setEnabled(true);
                    Toast.makeText(this, entries.size() + " Proxies geladen – vor Nutzung prüfen", Toast.LENGTH_LONG).show();
                });
            } catch (Exception ex) {
                runOnUiThread(() -> {
                    proxyCatalogBtn.setEnabled(true);
                    Toast.makeText(this, "Proxy-Refresh: " + ex.getMessage(), Toast.LENGTH_LONG).show();
                });
            }
        }, "proxy-catalog-refresh").start();
    }

    /** 📚 Katalog-Browser (wie MainActivity.showModelCatalog); die Modell-Auswahl selbst passiert
     *  im Chat-Dropdown von MainActivity, hier nur Ansehen + Key-Hinweis. */
    private void showModelCatalog() {
        String[] mainCategories = {"No Filter", "Filtered"};
        String[] mainLabels = {
                "🟢 No Filter – unzensiert / offen (" + ModelCatalog.getByFilterType("No Filter").size() + " Modelle)",
                "🔵 Filtered – mit Safety-Filter (" + ModelCatalog.getByFilterType("Filtered").size() + " Modelle)"
        };
        new AlertDialog.Builder(this)
                .setTitle("📚 KI-Katalog")
                .setItems(mainLabels, (d, which) -> {
                    String filterType = mainCategories[which];
                    final List<ModelCatalog.ModelEntry> entries = ModelCatalog.getByFilterType(filterType);
                    if (entries.isEmpty()) {
                        Toast.makeText(this, "Keine Modelle in dieser Kategorie.", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    final List<String> itemLabels = new ArrayList<>();
                    final List<ModelCatalog.ModelEntry> orderedEntries = new ArrayList<>();
                    for (String cat : ModelCatalog.getAllCategories(filterType)) {
                        for (ModelCatalog.ModelEntry e : entries) {
                            if (e.category.equals(cat)) {
                                String icon = "Uncensored".equals(cat) ? "🔞" : "Coding".equals(cat) ? "💻" : "Reasoning".equals(cat) ? "🧮" : "Image".equals(cat) ? "🖼️" : "🤖";
                                String label = icon + " " + cat + " | " + e.name + " [" + e.provider + "]";
                                if (e.free) label += " 🆓";
                                if (e.needsKey) label += " 🔑";
                                if (e.description != null && !e.description.isEmpty()) label += "\n     ↳ " + e.description;
                                itemLabels.add(label);
                                orderedEntries.add(e);
                            }
                        }
                    }
                    new AlertDialog.Builder(this)
                            .setTitle("🔹 " + filterType)
                            .setItems(itemLabels.toArray(new String[0]), (d2, which2) -> {
                                ModelCatalog.ModelEntry selected = orderedEntries.get(which2);
                                if (selected.needsKey && ApiClient.keyFor(selected.provider, prefs).isEmpty())
                                    Toast.makeText(this, "ℹ️ " + ApiClient.noKeyHint(selected.provider), Toast.LENGTH_LONG).show();
                                Toast.makeText(this, "✅ " + selected.name + " [" + selected.provider
                                        + "] – im Chat-Dropdown wählen (Filter „" + filterType + "\")", Toast.LENGTH_LONG).show();
                            })
                            .setNegativeButton("Zurück", null)
                            .show();
                })
                .setNegativeButton("Schließen", null)
                .show();
    }

    // ================= Key-Sicherung (wie MainActivity.writeBackupTo/importBackupFrom) =================

    private String buildBackupJson() {
        return KeyBackup.buildJson(prefs.dumpProviderPrefs(),
                prefs.getRawPref("custom_providers"), prefs.getRawPref("custom_personalities"));
    }

    private boolean writeBackupTo(Uri uri) {
        try (java.io.OutputStream os = getContentResolver().openOutputStream(uri)) {
            if (os == null) return false;
            os.write(buildBackupJson().getBytes("UTF-8"));
            os.flush();
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private void importBackupFrom(Uri uri) {
        try (java.io.InputStream is = getContentResolver().openInputStream(uri)) {
            if (is == null) throw new IllegalStateException("Datei nicht lesbar");
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n; long total = 0;
            while ((n = is.read(buf)) > 0) { bo.write(buf, 0, n); total += n;
                if (total > 2_000_000) throw new IllegalStateException("Datei zu groß (max ~2 MB) – ist das wirklich eine Key-Sicherung?"); }
            String json = new String(bo.toByteArray(), "UTF-8");
            int count = prefs.restoreProviderPrefs(KeyBackup.parsePrefs(json));
            String cp = KeyBackup.parseCustomProviders(json);
            if (cp != null) prefs.setRawPref("custom_providers", cp);
            String pers = KeyBackup.parsePersonalities(json);
            if (pers != null) prefs.setRawPref("custom_personalities", pers);
            prefs.setBackupUri(uri.toString());
            try { getContentResolver().takePersistableUriPermission(uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION); } catch (Exception ignored) { }
            Toast.makeText(this, "✅ " + count + " Einträge wiederhergestellt"
                    + (cp != null ? " + Custom-Provider" : "") + " · Auto-Sync aktiv", Toast.LENGTH_LONG).show();
            // Persönlichkeiten/Modelle lädt MainActivity beim onResume selbst neu.
        } catch (Exception e) {
            Toast.makeText(this, "❌ Import fehlgeschlagen: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    // ================= UI-Helfer (wie im Dialog) =================

    private TextView label(String text) {
        TextView t = new TextView(this);
        t.setText(text); t.setTextSize(12);
        return t;
    }

    private EditText textInput(String hint, String value) {
        EditText e = new EditText(this);
        e.setHint(hint); e.setText(value == null ? "" : value);
        e.setTextSize(12);
        return e;
    }

    private EditText numberInput(String value) {
        EditText e = new EditText(this);
        e.setText(value); e.setInputType(InputType.TYPE_CLASS_NUMBER); e.setTextSize(12);
        return e;
    }

    private SeekBar.OnSeekBarChangeListener simpleSeek(IntConsumer onUpdate) {
        return new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar s, int v, boolean fromUser) { onUpdate.accept(v); }
            public void onStartTrackingTouch(SeekBar s) { }
            public void onStopTrackingTouch(SeekBar s) { }
        };
    }

    private int dp(int value) {
        float density = getResources().getDisplayMetrics().density;
        return Math.round(value * density);
    }
}
