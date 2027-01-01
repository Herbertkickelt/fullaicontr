package com.fullaicontr;

import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.view.KeyEvent;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.widget.*;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.appcompat.widget.Toolbar;
import androidx.appcompat.widget.SwitchCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import com.fullaicontr.tools.ToolCall;
import com.fullaicontr.tools.GitHubTools;
import com.fullaicontr.tools.ToolRegistry;
import com.fullaicontr.tools.ToolResult;
import java.io.File;
import java.io.FileOutputStream;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.Socket;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import okhttp3.*;
import org.json.JSONArray;
import org.json.JSONObject;

public class MainActivity extends AppCompatActivity {
    private Prefs prefs;
    private EditText inputText;
    private ImageButton sendButton, stopButton, copyButton, attachButton;
    private Spinner filterSpinner, modelSpinner, personalitySpinner;
    private RecyclerView chatRecycler;
    private ChatAdapter chatAdapter;
    private String currentProvider = "OpenRouter";
    private String currentCategory = "Chat";
    private String currentPersonality = "Freundlicher Assistent";
    private List<ChatMessage> history = new ArrayList<>();
    private AtomicBoolean isProcessing = new AtomicBoolean(false);
    private volatile int currentRequestGen = 0;   // FIX #2: jede Anfrage bekommt eine Generation; veraltete Antworten werden verworfen
    private Thread currentThread;
    private SimpleDateFormat timeFormat = new SimpleDateFormat("HH:mm", Locale.getDefault());
    private OkHttpClient httpClient = new OkHttpClient();
    private static final String CONTROL_URL = "http://127.0.0.1:8888";
    private List<PersonalityManager.Personality> allPers;
    private List<ModelCatalog.ModelEntry> currentModels = new ArrayList<>();
    // FIX #14: der aktuell gewaehlte Katalog-Eintrag bestimmmt Modell + URL (statt pauschal
    // prefs.getProviderModel(provider), wodurch mehrere Modelle eines Providers nicht wahlbar waren)
    private ModelCatalog.ModelEntry currentEntry;

    // Geheim-Modus / Proxy
    private boolean secretMode = false;

    private BudgetManager budget;               // 💰 Budget-Verdrahtung (ROADMAP K15)
    private String runningTask = "";            // für AgentRunState (Crash-Recovery)
    private TextView statusLine;
    private android.widget.TextView diffBadge;   // 🔍 Badge: Änderungen vs. letzter Checkpoint
    private android.widget.TextView chipModel;  // Composer-Modell-Chip
    private android.widget.LinearLayout suggestionRow;   // Vorschläge im leeren Chat
    private android.widget.TextView composerCounter;
    private android.widget.TextView attachmentChip;
    private View requestProgressRow;
    private TextView requestProgressText;
    private ChatSessions sessions;              // Multi-Konversationen
    private QualityTracker qualityTracker;      // Daumen-Bewertungen
    private final TaskDashboard dash = new TaskDashboard();   // A6: Schritte während des Laufs pro Provider
    private android.net.ConnectivityManager connectivityManager;
    private boolean networkAvailable;
    private final android.net.ConnectivityManager.NetworkCallback networkCallback =
            new android.net.ConnectivityManager.NetworkCallback() {
                @Override public void onAvailable(android.net.Network network) {
                    networkAvailable = hasUsableNetwork();
                    runIfAlive(MainActivity.this::updateStatusLine);
                }
                @Override public void onCapabilitiesChanged(android.net.Network network,
                        android.net.NetworkCapabilities capabilities) {
                    networkAvailable = capabilities.hasCapability(
                            android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET);
                    runIfAlive(MainActivity.this::updateStatusLine);
                }
                @Override public void onLost(android.net.Network network) {
                    networkAvailable = hasUsableNetwork();
                    runIfAlive(MainActivity.this::updateStatusLine);
                }
            };

    /** UI-Callback nur an lebender Activity ausführen (verhindert BadTokenException bei Dialogen). */
    private void runIfAlive(Runnable r) {
        if (isDestroyed() || isFinishing()) return;
        runOnUiThread(r);
    }

    private boolean hasUsableNetwork() {
        if (connectivityManager == null) return false;
        android.net.Network active = connectivityManager.getActiveNetwork();
        android.net.NetworkCapabilities capabilities = active == null ? null
                : connectivityManager.getNetworkCapabilities(active);
        return capabilities != null && capabilities.hasCapability(
                android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET);
    }

    // Key-Sicherung (SAF): Export-Zieldatei wählen / Import-Quelle wählen; Auto-Sync in onPause
    private androidx.activity.result.ActivityResultLauncher<String> keyExportLauncher;
    private androidx.activity.result.ActivityResultLauncher<String[]> keyImportLauncher;

    // Chat als Markdown exportieren (SAF CreateDocument): Zieldatei vom Nutzer wählen lassen
    private androidx.activity.result.ActivityResultLauncher<String> markdownExportLauncher;

    // 🖼 Bild-Eingabe (Vision, v1 nur Chat-Pfad): GetContent-Launcher + gemerktes Base64 des
    // angehängten Bilds (null = kein Bild). Wird vor dem ApiClient-Aufruf in
    // ApiClient.PENDING_IMAGE_BASE64 übernommen und dort im finally wieder gelöscht.
    private androidx.activity.result.ActivityResultLauncher<String> imagePickerLauncher;
    private String pendingImageBase64;
    private String pendingImageMime = "image/jpeg";

    // 🔊 TTS (Vorlesen) + 📥 Share-In: on-device Sprachausgabe + aus anderen Apps geteilter Text
    private TtsManager tts = new TtsManager();
    private String pendingShareText;   // via Share-In empfangener Text (Agent-Prompt vorbereitet)
    private static final String ACTION_SHORTCUT_AGENT = "com.fullaicontr.SHORTCUT_AGENT";
    private static final String ACTION_SHORTCUT_FILES = "com.fullaicontr.SHORTCUT_FILES";

    /** @-Mentions expandieren (Datei-I/O); Fehler → Original-Text. */
    private static String safeExpand(String text, Workspace ws) {
        try { return MentionExpander.expand(text, MentionExpander.forWorkspace(ws)); }
        catch (Exception e) { return text; }
    }

    private String safeMime(android.net.Uri u) {
        String t = getContentResolver().getType(u);
        return (t == null || !t.startsWith("image/")) ? "image/jpeg" : t;
    }
    private static final long IMAGE_CAP_BYTES = 3_500_000L;   // ~3.5 MB Rohdaten-Cap
    private static final float ATTACH_ALPHA_IDLE = 0.6f;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        com.google.android.material.color.DynamicColors.applyIfAvailable(this); // M3: Android 12+ Wallpaper-Farben
        prefs = new Prefs(this);
        connectivityManager = (android.net.ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
        networkAvailable = hasUsableNetwork();
        CrashLog.install(this);
        // FIX: Secret-Modus nach Neustart wiederherstellen (Menütitel + Historie bleibt leer)
        secretMode = prefs.isSecureMode();
        if (prefs.isPlaintextFallback()) {
            new AlertDialog.Builder(this)
                    .setTitle("⚠️ Sicherheitshinweis")
                    .setMessage("Der verschlüsselte Speicher ist auf diesem Gerät nicht verfügbar. "
                            + "API-Keys werden dann unverschlüsselt gespeichert.\n\n"
                    + "Möglichst keine Keys hinterlegen oder Gerät/Keystore prüfen.")
                    .setPositiveButton("OK", null)
                    .show();
        }
        if (prefs.getDarkMode()) AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES);
        else AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_NO);   // FIX: sonst folgt die App dem System-Theme trotz Einstellung "aus"
        // 💾 Auto-Übernahme bei Neuinstallation: keine Keys vorhanden → einmalig nach Sicherungsdatei fragen
        if (prefs.countKeys() == 0 && !prefs.getBoolean("restore_prompt_shown", true)) {
            prefs.setBoolean("restore_prompt_shown", true);
            new AlertDialog.Builder(this)
                    .setTitle("Keys automatisch übernehmen")
                    .setMessage("Bestehende API-Keys aus einer Sicherungsdatei automatisch übernehmen? "
                            + "Die Datei bleibt auf dem Gerät erhalten — Updates und Neuinstallationen übernehmen die Keys damit automatisch.")
                    .setPositiveButton("Sicherungsdatei wählen", (d, w) -> keyImportLauncher.launch(new String[]{"application/json", "text/plain", "*/*"}))
                    .setNeutralButton("Später", null)
                    .show();
        }
        // 💥 Crash-Diagnose: letzten Absturz kopierbar anzeigen (für Fehlerberichte)
        String lastCrash = CrashLog.last(this);
        if (lastCrash != null && !lastCrash.isEmpty()) {
            new AlertDialog.Builder(this)
                    .setTitle("Letzter Absturz (Bitte melden!)")
                    .setMessage(lastCrash)
                    .setPositiveButton("📋 Text kopieren", (d, w) -> {
                        android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(android.content.Context.CLIPBOARD_SERVICE);
                        if (cm != null) cm.setPrimaryClip(android.content.ClipData.newPlainText("crash", lastCrash));
                        Toast.makeText(this, "Crash-Log kopiert – bitte an den Entwickler senden", Toast.LENGTH_LONG).show();
                    })
                    .setNeutralButton("OK", (d, w) -> CrashLog.clear(this))
                    .setNegativeButton("Behalten", null)
                    .show();
        }
        currentPersonality = prefs.getPersonality();
        PersonalityManager.Personality p = PersonalityManager.findByName(currentPersonality, prefs);
        prefs.setSystemPrompt(p.systemPrompt);
        prefs.setTemperature(p.temperature);
        prefs.setMaxTokens(p.maxTokens);

        setContentView(R.layout.activity_main);

        Toolbar toolbar = findViewById(R.id.toolbar);
        setSupportActionBar(toolbar);

        try {
// [isolierter Init-Block]
        statusLine = findViewById(R.id.statusLine);
        diffBadge = findViewById(R.id.diffBadge);
        if (diffBadge != null) diffBadge.setOnClickListener(v -> showDiffDrawer());
        chipModel = findViewById(R.id.chipModel);
        if (chipModel != null) chipModel.setOnClickListener(v -> showModelCatalog());
        android.widget.TextView chipAt = findViewById(R.id.chipAt);
        if (chipAt != null) chipAt.setOnClickListener(v -> {
            int pos = Math.max(0, inputText.getSelectionStart());
            inputText.getText().insert(pos, "@");
        });
        android.widget.ImageButton scrollFab = findViewById(R.id.scrollFab);
        if (scrollFab != null) scrollFab.setOnClickListener(v -> scrollToBottom());
        suggestionRow = findViewById(R.id.suggestionRow);
        if (suggestionRow != null) {
            String[][] tips = {
                    {"Was ist in diesem Projekt? Fasse Struktur und Zweck zusammen."},
                    {"Schreibe Unit-Tests für die wichtigste Klasse im Projekt."},
                    {"Erstelle eine README für dieses Projekt."}};
            for (int ti = 0; ti < tips.length; ti++) {
                android.widget.TextView chip = new android.widget.TextView(this);
                chip.setText(tips[ti][0]);
                chip.setTextSize(13);
                chip.setPadding(dp(12), dp(8), dp(12), dp(8));
                chip.setMinHeight(dp(48));
                chip.setBackgroundResource(R.drawable.chip_bg);
                chip.setClickable(true);
                chip.setFocusable(true);
                int tIdx = ti;
                chip.setOnClickListener(v -> {
                    inputText.setText(tips[tIdx][0]);
                    inputText.setSelection(inputText.getText().length());
                });
                suggestionRow.addView(chip);
                android.widget.LinearLayout.LayoutParams lp = new android.widget.LinearLayout.LayoutParams(
                        android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
                        android.widget.LinearLayout.LayoutParams.WRAP_CONTENT);
                lp.setMargins(dp(4), 0, dp(4), 0);
                chip.setLayoutParams(lp);
            }
        }
        filterSpinner = findViewById(R.id.filterSpinner);
        modelSpinner = findViewById(R.id.modelSpinner);
        personalitySpinner = findViewById(R.id.personalitySpinner);
        filterSpinner.setContentDescription("Modellliste nach Filterkategorie auswählen");
        modelSpinner.setContentDescription("Modell und Anbieter auswählen");
        personalitySpinner.setContentDescription("Assistenten-Persönlichkeit auswählen");
        chatRecycler = findViewById(R.id.chatRecycler);
        inputText = findViewById(R.id.inputText);
        composerCounter = findViewById(R.id.composerCounter);
        attachmentChip = findViewById(R.id.attachmentChip);
        requestProgressRow = findViewById(R.id.requestProgressRow);
        requestProgressText = findViewById(R.id.requestProgressText);
        sendButton = findViewById(R.id.sendButton);
        stopButton = findViewById(R.id.stopButton);
        copyButton = findViewById(R.id.copyButton);

        chatAdapter = new ChatAdapter();
        chatAdapter.setFontSize(prefs.getFontSize());   // Einstellung war bisher gespeichert, aber nie angewendet
        chatRecycler.setLayoutManager(new LinearLayoutManager(this));
        chatRecycler.setItemAnimator(prefs.getAnimations()
                ? new androidx.recyclerview.widget.DefaultItemAnimator() : null);
        if (scrollFab != null) {
            chatRecycler.addOnScrollListener(new androidx.recyclerview.widget.RecyclerView.OnScrollListener() {
                @Override public void onScrolled(@NonNull androidx.recyclerview.widget.RecyclerView rv, int dx, int dy) {
                    updateScrollFab(scrollFab);
                }
            });
            chatAdapter.registerAdapterDataObserver(new androidx.recyclerview.widget.RecyclerView.AdapterDataObserver() {
                @Override public void onChanged() { chatRecycler.post(() -> updateScrollFab(scrollFab)); }
                @Override public void onItemRangeInserted(int positionStart, int itemCount) {
                    chatRecycler.post(() -> updateScrollFab(scrollFab));
                }
                @Override public void onItemRangeRemoved(int positionStart, int itemCount) {
                    chatRecycler.post(() -> updateScrollFab(scrollFab));
                }
            });
            updateScrollFab(scrollFab);
        }
        statusLine = findViewById(R.id.statusLine);
        try { String mirror = prefs.getRawPref("catalog_remote_mirror");
            if (mirror != null && !mirror.isEmpty()) ModelCatalog.applyRemote(CatalogRemote.parse(mirror)); } catch (Exception ignored) { }
        qualityTracker = new QualityTracker(prefs.getQualityState());
        updateSuggestions();
        sessions = new ChatSessions(prefs.getChatSessions());
        chatAdapter.setMessageMenuListener(this::showMessageMenu);
        chatAdapter.setRetryListener(prompt -> new AlertDialog.Builder(this)
                .setTitle("Anfrage erneut senden?")
                .setMessage(prompt.length() > 240 ? prompt.substring(0, 240) + "…" : prompt)
                .setNegativeButton("Abbrechen", null)
                .setPositiveButton("Erneut versuchen", (dialog, which) -> submit(prompt))
                .show());
        } catch (Throwable t) { CrashLog.note(this, "composer/status-init: " + t); }
        // 💥 Crash-Recovery: App wurde während eines Agent-Laufs beendet?
        if (prefs.hasCrashedRun()) {
            final AgentRunState st = AgentRunState.parse(prefs.getAgentRunState());
            if (st != null && st.isRunning()) {
                prefs.setAgentRunState(AgentRunState.toJson(st.task, st.provider,
                        st.startedAt, AgentRunState.STATUS_CRASHED,
                        st.historySize, st.historyJson));
            }
            final AgentRunState crashed = AgentRunState.parse(prefs.getAgentRunState());
            if (crashed != null && crashed.isCrashed() && !crashed.task.isEmpty()) {
                new AlertDialog.Builder(this)
                        .setTitle("Lauf abgebrochen")
                        .setMessage("Die Aufgabe wurde unterbrochen (App beendet?):\n\n\""
                                + (crashed.task.length() > 200 ? crashed.task.substring(0, 200) + "…" : crashed.task) + "\"\n\nAufgabe wieder ins Eingabefeld legen?")
                        .setPositiveButton("Ja, fortsetzen", (d2, w2) -> inputText.setText(crashed.task))
                        .setNegativeButton("Verwerfen", null)
                        .show();
            }
            prefs.clearAgentRunState();
        }

        chatAdapter.setQualityCallback((prov, good) -> {
            qualityTracker.record(prov, good);
            prefs.setQualityState(qualityTracker.toJson());
        }, () -> currentProvider);
        chatRecycler.setAdapter(chatAdapter);

        // Aktives Projekt aus Prefs im Workspace aktivieren (Agent + Explorer arbeiten nur darin)
        Workspace appWs = Workspace.forContext(this);
        try { appWs.setActiveProject(prefs.getActiveProject()); }
        catch (Exception e) { appWs.clearActiveProject(); prefs.setActiveProject(""); }

        // Umschaltbare Ansichten (Agent-Events / Subagenten / nur Antworten) – nur im Agent-Modus sichtbar
        View chipsBar = findViewById(R.id.viewChipsBar);
        chipsBar.setVisibility(prefs.isAgentMode() ? View.VISIBLE : View.GONE);
        setupViewChips(chipsBar);

        if (!prefs.getCopyButton()) copyButton.setVisibility(View.GONE);

        // FIX: beschriftete Dropdown-Eintraege - vorher nur "No Filter"/"Filtered" ohne Erklaerung
        String[] filterLabels = {
                "🟢 No Filter – unzensiert / offen",
                "🔵 Filtered – mit Safety-Filter"
        };
        ArrayAdapter<String> filterAdapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, filterLabels);
        filterSpinner.setAdapter(filterAdapter);
        filterSpinner.setSelection(0);
        filterSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) { refreshModels(FILTER_OPTIONS[pos]); }
            @Override public void onNothingSelected(AdapterView<?> parent) {}
        });
        filterSpinner.setOnLongClickListener(v -> {
            Toast.makeText(this, "No Filter: Open-Weight-Modelle ohne bzw. mit schwacher Zensur (Dolphin, Cydonia, MythoMax …).\nFiltered: Hersteller-Modelle mit Safety-Filter (OpenAI, Anthropic, Google).", Toast.LENGTH_LONG).show();
            return true;
        });

        modelSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                if (pos >= 0 && pos < currentModels.size()) applyModel(currentModels.get(pos));
            }
            @Override public void onNothingSelected(AdapterView<?> parent) {}
        });

        loadPersonalities();

        // Key-Sicherung (überlebt App-Deinstallation): SAF-Launcher registrieren + Restore-Autostart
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
        // Nach (Re-)Installation ohne Keys: gemerkte Sicherung automatisch laden (falls App-Daten noch da)
        if (prefs.countKeys() == 0 && !prefs.getBackupUri().isEmpty()) {
            try { importBackupFrom(Uri.parse(prefs.getBackupUri())); } catch (Exception ignored) { }
        }
        personalitySpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                if (pos >= 0 && pos < allPers.size()) {
                    PersonalityManager.Personality sel = allPers.get(pos);
                    currentPersonality = sel.name;
                    prefs.setPersonality(sel.name);
                    prefs.setSystemPrompt(sel.systemPrompt);
                    prefs.setTemperature(sel.temperature);
                    prefs.setMaxTokens(sel.maxTokens);
                    if (sel.provider != null && !sel.provider.isEmpty()) {
                        boolean found = false;
                        for (int mi = 0; mi < currentModels.size(); mi++) {
                            if (currentModels.get(mi).provider.equals(sel.provider)) {
                                modelSpinner.setSelection(mi);
                                applyModel(currentModels.get(mi));
                                found = true;
                                break;
                            }
                        }
                        if (!found) Toast.makeText(MainActivity.this, "Hinweis: Provider \"" + sel.provider + "\" aktuell nicht im Filter sichtbar.", Toast.LENGTH_LONG).show();
                    }
                }
            }
            @Override public void onNothingSelected(AdapterView<?> parent) {}
        });

        // FIX #15: Enter sendet weiterhin, aber mehrzeilige Eingabe ist jetzt moeglich.
        // Shift+Enter (Hardware-Tastatur) oder Strg+Enter fuegt einen Zeilenumbruch ein.
        // Einstellbar (send_on_enter, default an): aus = Enter fuegt nur einen Zeilenumbruch ein.
        inputText.setOnKeyListener((v, keyCode, event) -> {
            if (keyCode == KeyEvent.KEYCODE_ENTER && event.getAction() == KeyEvent.ACTION_DOWN) {
                boolean shift = event.isShiftPressed() || event.isCtrlPressed() || event.isAltPressed();
                if (!shift && event.getRepeatCount() == 0 && prefs.isSendOnEnter()) { sendMessage(); return true; }
            }
            return false;   // ohne sendOnEnter: Standard-Verhalten (Zeilenumbruch im EditText)
        });
        inputText.setHint(prefs.isSendOnEnter()
                ? "Nachricht …  (Shift+Enter = neue Zeile)"
                : "Nachricht …  (Enter = neue Zeile)");
        inputText.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (composerCounter != null) {
                    int length = s == null ? 0 : s.length();
                    composerCounter.setText(length == 1 ? "1 Zeichen" : length + " Zeichen");
                    composerCounter.setContentDescription(length + " Zeichen eingegeben");
                }
                updateComposerState();
            }
            @Override public void afterTextChanged(android.text.Editable s) { }
        });
        updateComposerState();
        // Long-Press auf Senden = Zeilenumbruch einfuegen (fuer Software-Tastaturen ohne Shift)
        sendButton.setOnLongClickListener(v -> {
            inputText.getText().append("\n");
            return true;
        });
        sendButton.setOnClickListener(v -> sendMessage());
        stopButton.setOnClickListener(v -> stopProcessing());
        copyButton.setOnClickListener(v -> copyLastMessage());

        // 🖼 Bild-Anhang: Bild wählen -> Base64 merken -> mit der nächsten Chat-Nachricht senden
        attachButton = findViewById(R.id.attachButton);
        imagePickerLauncher = registerForActivityResult(
                new androidx.activity.result.contract.ActivityResultContracts.GetContent(),
                this::handlePickedImage);
        attachButton.setOnClickListener(v -> imagePickerLauncher.launch("image/*"));
        attachmentChip.setOnClickListener(v -> {
            pendingImageBase64 = null;
            attachButton.setAlpha(ATTACH_ALPHA_IDLE);
            updateAttachmentChip();
        });

        // Chat-Export: SAF "Datei erstellen" mit Markdown-MIME; geschrieben wird in exportChatTo()
        markdownExportLauncher = registerForActivityResult(
                new androidx.activity.result.contract.ActivityResultContracts.CreateDocument("text/markdown"),
                this::exportChatTo);

        loadHistory();
        if (secretMode) {
            addSystemMessage("🕵️ Geheim-Modus aktiv – Verlauf wird nicht gespeichert");
        } else {
            addSystemMessage("FullAiContr bereit");
        }

        filterSpinner.setSelection(0);
        refreshModels("No Filter");
        if (!currentModels.isEmpty()) {
            modelSpinner.setSelection(0);
            applyModel(currentModels.get(0));
        }

        // Notification-Recht ab SDK 33 nötig, damit die Foreground-Notification des Agent-Laufs sichtbar ist
        if (android.os.Build.VERSION.SDK_INT >= 33 && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != android.content.pm.PackageManager.PERMISSION_GRANTED) requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1001);

        // 🔊 TTS: on-device Engine vorbereiten (gratis, kein Cloud-Dienst); Fehler → Callback, kein Crash
        tts.init(this, null);

        // 📥 Share-In & Launcher-Shortcuts: Intent auswerten (am Ende von onCreate, nach dem Setup;
        // bei singleTop-Wiederaufrufen übernimmt onNewIntent dieselbe Logik)
        handleIntent(getIntent());
    }

    /** Umschaltbare Ansichten: Alle / Agent-Events / Subagenten / nur Antworten (DESIGN.md §12-Erweiterung). */
    private void setupViewChips(View chipsBar) {
        Button bAll = chipsBar.findViewById(R.id.viewBtnAll);
        Button bAgent = chipsBar.findViewById(R.id.viewBtnAgent);
        Button bSubs = chipsBar.findViewById(R.id.viewBtnSubs);
        Button bText = chipsBar.findViewById(R.id.viewBtnText);
        View[] buttons = {bAll, bAgent, bSubs, bText};
        int[] modes = {ChatAdapter.VIEW_ALL, ChatAdapter.VIEW_AGENT, ChatAdapter.VIEW_SUBS, ChatAdapter.VIEW_TEXT};
        View.OnClickListener click = v -> {
            int mode = ChatAdapter.VIEW_ALL;
            for (int i = 0; i < buttons.length; i++)
                if (buttons[i] == v) { mode = modes[i]; buttons[i].setAlpha(1f); }
                else buttons[i].setAlpha(0.5f);
            chatAdapter.setViewMode(mode);
            if (prefs.getAutoScroll()) scrollToBottom();
        };
        for (View b : buttons) { b.setAlpha(0.5f); b.setOnClickListener(click); }
        bAll.setAlpha(1f);   // Start-Ansicht: Alle
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.main_menu, menu);
        MenuItem secretItem = menu.findItem(R.id.action_secret);
        if (secretItem != null) secretItem.setTitle(secretMode ? "🕵️✔️ Geheim-Modus (aktiv)" : "🕵️ Geheim-Modus");
        // 🔊 Vorlesen-Toggle: Zustand im Menütitel spiegeln
        MenuItem ttsItem = menu.findItem(R.id.action_tts);
        if (ttsItem != null) ttsItem.setTitle(prefs.isTts() ? "🔊 Vorlesen: AN (umschalten)" : "🔇 Vorlesen: AUS (umschalten)");
        // Agent-Modus-Schalter (DESIGN.md §13): Zustand aus Prefs, Toggle schreibt Prefs.
        MenuItem agentItem = menu.findItem(R.id.action_agent_mode);
        if (agentItem != null && agentItem.getActionView() instanceof SwitchCompat) {
            SwitchCompat sw = (SwitchCompat) agentItem.getActionView();
            sw.setText("🤖 Agent");
            sw.setChecked(prefs.isAgentMode());   // vor dem Listener setzen (kein Feedback-Loop)
            sw.setOnCheckedChangeListener((b, checked) -> {
                prefs.setAgentMode(checked);
                View chipsBar = findViewById(R.id.viewChipsBar);
                if (chipsBar != null) chipsBar.setVisibility(checked ? View.VISIBLE : View.GONE);
                Toast.makeText(this, checked
                        ? "🤖 Agent-Modus AN – Tools & Workspace aktiv"
                        : "💬 Agent-Modus AUS – normaler Chat", Toast.LENGTH_SHORT).show();
            });
        }
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        int id = item.getItemId();
        if (id == R.id.action_files) { startActivity(new Intent(this, FileExplorerActivity.class)); return true; }
        if (id == R.id.action_askorth) { startActivity(new Intent(this, AskOrthActivity.class)); return true; }
        if (id == R.id.action_roadmap) { startActivity(new Intent(this, RoadmapActivity.class)); return true; }
        if (id == R.id.action_settings) { startActivity(new Intent(this, SettingsActivity.class)); return true; }
                if (id == R.id.action_add_provider) { startActivity(new Intent(this, ProviderKeysActivity.class)); return true; }
        if (id == R.id.action_catalog) { showModelCatalog(); return true; }
        if (id == R.id.action_add_personality) { showAddPersonalityDialog(); return true; }
        if (id == R.id.action_image) { showImageDialog(); return true; }
        if (id == R.id.action_server) { toggleLocalServer(); return true; }
        if (id == R.id.action_secret) { toggleSecretMode(); return true; }
        if (id == R.id.action_search) { showSearchDialog(); return true; }
        if (id == R.id.action_share_last) { shareLastAnswer(); return true; }
        if (id == R.id.action_chats) { openChats(); return true; }
        if (id == R.id.action_stats) { showStatsDialog(); return true; }
        if (id == R.id.action_catalog_refresh) { refreshRemoteCatalog(); return true; }
        if (id == R.id.action_diffs) { showDiffsDialog(); return true; }
        if (id == R.id.action_export_md) { markdownExportLauncher.launch("fullaicontr-verlauf.md"); return true; }
        if (id == R.id.action_regen) { resendLast(); return true; }
        if (id == R.id.action_tts) {
            prefs.setTts(!prefs.isTts());
            if (!prefs.isTts()) tts.stop();   // laufendes Vorlesen beim Abschalten sofort beenden
            invalidateOptionsMenu();   // Menütitel (AN/AUS) auffrischen
            Toast.makeText(this, prefs.isTts() ? "🔊 Vorlesen AN" : "🔇 Vorlesen AUS", Toast.LENGTH_SHORT).show();
            return true;
        }
        if (id == R.id.action_clear) { confirmClearChat(); return true; }
        return super.onOptionsItemSelected(item);
    }

    // ----- Geheim-Modus / Proxy (aus dem letzten Script uebernommen, vollstaendig) -----
    private void toggleSecretMode() {
        if (isProcessing.get()) { Toast.makeText(this, "Bitte erst Stoppen", Toast.LENGTH_SHORT).show(); return; }
        if (!secretMode) {
            new AlertDialog.Builder(this)
                    .setTitle("🕵️ Geheim-Modus")
                    .setMessage("Im Geheim-Modus wird der Chatverlauf nicht gespeichert. Proxy aktivieren?")
                    .setPositiveButton("Tor (SOCKS5 127.0.0.1:9050)", (d, w) -> {
                        setProxy(Proxy.Type.SOCKS, "127.0.0.1", 9050);
                    })
                    .setNeutralButton("Eigener Proxy", (d, w) -> showProxyDialog())
                    .setNegativeButton("Nur ohne Speichern (kein Proxy)", (d, w) -> activateSecretMode())
                    .setOnCancelListener(d -> { /* nichts aktivieren */ })
                    .show();
        } else {
            secretMode = false;
            prefs.setSecureMode(false);
            ApiClient.disableProxy();
            invalidateOptionsMenu();
            Toast.makeText(this, "Geheim-Modus deaktiviert", Toast.LENGTH_SHORT).show();
        }
    }

    private void activateSecretMode() {
        secretMode = true;
        prefs.setSecureMode(true);
        // FIX #10: bisher blieb die alte Historie unangetastet gespeichert, obwohl der
        // Nutzer "Verlauf wird nicht gespeichert" zugesagt bekam. Jetzt wirklich loeschen.
        history.clear();
        chatAdapter.clear();
        prefs.wipeHistory();
        invalidateOptionsMenu();
        Toast.makeText(this, "🕵️ Geheim-Modus aktiv – Verlauf wird nicht gespeichert", Toast.LENGTH_LONG).show();
    }

    private void showProxyDialog() {
        LinearLayout lay = new LinearLayout(this);
        lay.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        lay.setPadding(pad, pad, pad, pad);

        Spinner typeSpinner = new Spinner(this);
        typeSpinner.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, new String[]{"HTTP", "SOCKS"}));
        lay.addView(typeSpinner);

        EditText hostInput = new EditText(this);
        hostInput.setHint("Host (z.B. 127.0.0.1)");
        lay.addView(hostInput);

        EditText portInput = new EditText(this);
        portInput.setHint("Port (z.B. 9050)");
        portInput.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        lay.addView(portInput);

        new AlertDialog.Builder(this)
                .setTitle("Proxy-Einstellungen")
                .setView(lay)
                .setPositiveButton("OK", (d, w) -> {
                    String host = hostInput.getText().toString().trim();
                    String portStr = portInput.getText().toString().trim();
                    if (host.isEmpty() || portStr.isEmpty()) {
                        Toast.makeText(this, "Bitte Host und Port angeben", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    int port;
                    try { port = Integer.parseInt(portStr); } catch (NumberFormatException e) {
                        Toast.makeText(this, "Ungültiger Port", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    Proxy.Type type = typeSpinner.getSelectedItemPosition() == 0 ? Proxy.Type.HTTP : Proxy.Type.SOCKS;
                    setProxy(type, host, port);
                })
                .setNegativeButton("Abbrechen", null)
                .show();
    }

    // FIX: erst pruefen, ob der Proxy ueberhaupt erreichbar ist (laeuft Tor/Orbot?),
    // bevor er aktiviert wird. Sonst stirbt jede Anfrage nach 30s Timeout mit
    // "failed to connect to /127.0.0.1:9050 ... ECONNREFUSED".
    private void setProxy(Proxy.Type type, String host, int port) {
        Toast.makeText(this, "Prüfe " + host + ":" + port + " …", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            boolean ok = false;
            try (Socket s = new Socket()) {
                s.connect(new InetSocketAddress(host, port), 2500);
                ok = true;
            } catch (Exception ignored) { }
            final boolean reachable = ok;
            runOnUiThread(() -> {
                if (reachable) {
                    ApiClient.setProxy(new Proxy(type, new InetSocketAddress(host, port)));
                    activateSecretMode();
                    Toast.makeText(this, "Proxy aktiv: " + host + ":" + port, Toast.LENGTH_LONG).show();
                } else {
                    new AlertDialog.Builder(MainActivity.this)
                            .setTitle("Proxy nicht erreichbar")
                            .setMessage(host + ":" + port + " antwortet nicht.\n\nLäuft Tor/Orbot auf dem Gerät?\n\nHinweis: Anfragen an lokale Server (127.0.0.1) gehen ab jetzt immer direkt – auch mit Proxy.")
                            .setPositiveButton("Trotzdem verwenden", (d, w) -> {
                                ApiClient.setProxy(new Proxy(type, new InetSocketAddress(host, port)));
                                activateSecretMode();
                            })
                            .setNeutralButton("Ohne Proxy fortfahren", (d, w) -> activateSecretMode())
                            .setNegativeButton("Abbrechen", null)
                            .show();
                }
            });
        }).start();
    }

    // Filter-Typ bleibt stabil, auch wenn die Anzeige-Labels im Dropdown laenger sind
    private static final String[] FILTER_OPTIONS = {"No Filter", "Filtered"};
    private String currentFilter() {
        int pos = filterSpinner.getSelectedItemPosition();
        return (pos >= 0 && pos < FILTER_OPTIONS.length) ? FILTER_OPTIONS[pos] : "No Filter";
    }

    private void refreshModels(String filterType) {
        currentModels = new ArrayList<>(ModelCatalog.getByFilterType(filterType));
        for (CustomProvider cp : prefs.getCustomProviders()) {
            boolean keyless = "local".equals(cp.type) || cp.baseUrl.contains("text.pollinations.ai");
            currentModels.add(new ModelCatalog.ModelEntry(cp.name, cp.name, cp.model, "Custom", filterType, "Eigener Provider", !keyless, keyless, cp.baseUrl));
        }
        // Modell-Filter (An/Aus in den Einstellungen, AND-Logik): z. B. Filterlos+Anonym -> nur der
        // anonyme HF-Space. Alle Schalter aus -> alle Modelle.
        currentModels = ModelFilter.apply(currentModels, prefs);
        // ✅ Nur positiv getestete: Provider mit bestandenem 🧪-Test (Ergebnisse in Prefs)
        if (prefs.isShowOnlyTested()) {
            java.util.Map<String, Boolean> okMap = ProviderTester.parseOkMap(prefs.getTestResults());
            if (!okMap.isEmpty()) {
                List<ModelCatalog.ModelEntry> tested = new ArrayList<>();
                for (ModelCatalog.ModelEntry e : currentModels) {
                    Boolean okB = okMap.get(e.provider);
                    if (okB != null && okB) tested.add(e);
                }
                currentModels = tested;
            }
        }
        List<String> modelNames = new ArrayList<>();
        for (ModelCatalog.ModelEntry e : currentModels) {
            // FIX: Kategorie-Icon + Kontext/Preis-Hinweis im Dropdown, damit man weiss was man waehlt
            String icon;
            switch (e.category) {
                case "Uncensored": icon = "🔞"; break;
                case "Coding":     icon = "💻"; break;
                case "Reasoning":  icon = "🧮"; break;
                case "Image":      icon = "🖼️"; break;
                case "Custom":     icon = "⚙️"; break;
                default:            icon = "🤖"; break;
            }
            StringBuilder label = new StringBuilder(icon).append(' ').append(e.name);
            label.append("  [").append(e.provider).append(']');
            if (e.free) label.append(" 🆓");
            modelNames.add(label.toString());
        }
        if (modelNames.isEmpty()) modelNames.add(prefs.isShowOnlyTested()
                ? "— Keine positiv getesteten Modelle: 🧪 Provider-Test ausführen —"
                : ModelFilter.EMPTY_HINT);   // leerer Filter: klarer Hinweis statt leerem Dropdown
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, modelNames);
        modelSpinner.setAdapter(adapter);
        if (!currentModels.isEmpty()) {
            modelSpinner.setSelection(0);
            applyModel(currentModels.get(0));
        }
    }

    private void applyModel(ModelCatalog.ModelEntry entry) {
        currentEntry = entry;
        currentProvider = entry.provider;
        currentCategory = entry.category;
        inputText.setHint("Nachricht an " + entry.name + " ...");
        if (chipModel != null) {
            chipModel.setText((entry.free ? "✓ " : "") + entry.name);
            chipModel.setContentDescription("Modell " + entry.name + " von " + entry.provider
                    + (entry.free ? ", kostenlos markiert" : "") + ". Tippen, um ein anderes Modell zu wählen.");
        }
        updateStatusLine();
        // FIX: Key-Hinweis nur, wenn der Provider wirklich einen Key braucht (Pollinations/LocalLLM nie).
        // Kein Persistieren von URL/Modell mehr hier - der Eintrag wird direkt an ApiClient uebergeben.
        if (ApiClient.needsKey(entry.provider, prefs) && ApiClient.keyFor(entry.provider, prefs).isEmpty()) {
            Toast.makeText(this, "ℹ️ " + ApiClient.noKeyHint(entry.provider), Toast.LENGTH_LONG).show();
        }
    }

    /** Waehlt einen Katalog-Eintrag im Modell-Spinner (falls im aktuellen Filter sichtbar). */
    private void selectCatalogEntry(ModelCatalog.ModelEntry selected) {
        for (int mi = 0; mi < currentModels.size(); mi++) {
            ModelCatalog.ModelEntry e = currentModels.get(mi);
            if (e.provider.equals(selected.provider) && e.name.equals(selected.name)) {
                modelSpinner.setSelection(mi);
                applyModel(currentModels.get(mi));
                Toast.makeText(this, "✅ " + selected.name + " [" + selected.provider + "] gewählt", Toast.LENGTH_SHORT).show();
                return;
            }
        }
        Toast.makeText(this, "Eintrag im aktuellen Filter nicht sichtbar – Filter wechseln.", Toast.LENGTH_SHORT).show();
    }

    private void loadPersonalities() {
        allPers = new ArrayList<>();
        allPers.addAll(PersonalityManager.getDefaultPersonalities());
        allPers.addAll(PersonalityManager.loadCustom(prefs));
        List<String> persNames = new ArrayList<>();
        for (PersonalityManager.Personality per : allPers) persNames.add(per.icon + " " + per.name);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, persNames);
        personalitySpinner.setAdapter(adapter);
        int idx = -1;
        for (int i = 0; i < allPers.size(); i++) if (allPers.get(i).name.equals(currentPersonality)) { idx = i; break; }
        if (idx >= 0) personalitySpinner.setSelection(idx);
    }

    private void showSettingsDialog() {
        ScrollView sc = new ScrollView(this);
        LinearLayout lay = new LinearLayout(this);
        lay.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        lay.setPadding(pad, pad, pad, pad);

        int withKey = 0;
        for (String p2 : ApiClient.getAllProviderNames(prefs)) if (!ApiClient.keyFor(p2, prefs).isEmpty()) withKey++;

        // ============ Karte 1: Agent & Routen ============
        LinearLayout c1 = card(lay, "Agent & Routen",
                "Multi-Route " + (prefs.isAutoRoute() ? "an" : "aus") + " · Budget " + prefs.getBudgetMaxPerProvider() + "/Tag");
        CheckBox autoRouteCheck = new CheckBox(this);
        autoRouteCheck.setText("Multi-Route: bei Limit/Quota automatisch über andere Modelle/Provider weitermachen (inkl. IP-Wechsel)");
        autoRouteCheck.setChecked(prefs.isAutoRoute());
        c1.addView(autoRouteCheck);
        CheckBox routeUnlimitedCheck = new CheckBox(this);
        routeUnlimitedCheck.setText("Unbegrenzt: nach erschöpften Routen weiter in Runden (15 s Pause) bis Erfolg oder Stop");
        routeUnlimitedCheck.setChecked(prefs.isRouteUnlimited());
        c1.addView(routeUnlimitedCheck);
        CheckBox startFreeCheck = new CheckBox(this);
        startFreeCheck.setText("Immer mit getestetem Gratis-Anbieter starten (Pollinations → HF-Space → Free-Tier; Nutzer-Wahl rückt ans Ende)");
        startFreeCheck.setChecked(prefs.isStartFreeTested());
        c1.addView(startFreeCheck);
        CheckBox autoApproveCheck = new CheckBox(this);
        autoApproveCheck.setText("Schreib-Operationen automatisch genehmigen (unsicher; AUS fragt vor jeder Freigabe)");
        autoApproveCheck.setChecked(prefs.isAgentAutoApprove());
        c1.addView(autoApproveCheck);
        CheckBox compressCheck = new CheckBox(this);
        compressCheck.setText("Kontext-Kompression: älteren Verlauf zusammenfassen statt abschneiden");
        compressCheck.setChecked(prefs.isContextCompression());
        c1.addView(compressCheck);
        CheckBox cleanViewCheck = new CheckBox(this);
        cleanViewCheck.setText("Clean-Vordergrund: nur Frage/Antwort/Code/Dateien anzeigen");
        cleanViewCheck.setChecked(prefs.isCleanView());
        c1.addView(cleanViewCheck);
        c1.addView(label("Budget pro Provider/Tag (0 = unbegrenzt): " + prefs.getBudgetMaxPerProvider()));
        EditText budgetMaxInput = numberInput(String.valueOf(prefs.getBudgetMaxPerProvider()));
        c1.addView(budgetMaxInput);
        CheckBox freeOnlyCheck = new CheckBox(this);
        freeOnlyCheck.setText("Billig-Modus: nur keyless/Gratis-Routen");
        freeOnlyCheck.setChecked(prefs.isBudgetFreeOnly());
        c1.addView(freeOnlyCheck);
        CheckBox refusalCheck = new CheckBox(this);
        refusalCheck.setText("Refusals umgehen: bei Inhalts-Ablehnung automatisch zum nächsten ungefilterten Anbieter");
        refusalCheck.setChecked(prefs.isRefusalBypass());
        c1.addView(refusalCheck);
        CheckBox reviewGateCheck = new CheckBox(this);
        reviewGateCheck.setText("Reviewer-Gate: finale Antwort muss von der reviewer-Rolle freigegeben werden");
        reviewGateCheck.setChecked(prefs.isReviewerGate());
        c1.addView(reviewGateCheck);
        c1.addView(label("Rollen-Prompts (leer = eingebaut):"));
        EditText promptPlanner = textInput("planner", prefs.getRolePromptPlanner()); c1.addView(promptPlanner);
        EditText promptExplorer = textInput("explorer", prefs.getRolePromptExplorer()); c1.addView(promptExplorer);
        EditText promptCoder = textInput("coder", prefs.getRolePromptCoder()); c1.addView(promptCoder);
        EditText promptReviewer = textInput("reviewer", prefs.getRolePromptReviewer()); c1.addView(promptReviewer);
        c1.addView(label("Subagent-Rollen-Modell (Format Provider|ModellId, leer = Haupt-Modell):"));
        EditText rolePlanner = textInput("planner: " + prefs.getRoleModelPlanner(), prefs.getRoleModelPlanner()); c1.addView(rolePlanner);
        EditText roleExplorer = textInput("explorer: " + prefs.getRoleModelExplorer(), prefs.getRoleModelExplorer()); c1.addView(roleExplorer);
        EditText roleCoder = textInput("coder: " + prefs.getRoleModelCoder(), prefs.getRoleModelCoder()); c1.addView(roleCoder);
        EditText roleReviewer = textInput("reviewer: " + prefs.getRoleModelReviewer(), prefs.getRoleModelReviewer()); c1.addView(roleReviewer);

        // ============ Karte 2: Modelle & Filter ============
        LinearLayout c2 = card(lay, "Modelle & Filter",
                withKey + " Provider mit Key · " + ModelCatalog.getAll().size() + " Modelle");
        TextView filterTitle = new TextView(this);
        filterTitle.setText("Dropdown zeigt nur Modelle, auf die ALLE aktivierten Kategorien zutreffen. Alles aus = alle Modelle.");
        filterTitle.setTextSize(12);
        c2.addView(filterTitle);
        CheckBox fPaidCheck = new CheckBox(this); fPaidCheck.setText("Kostenpflichtig"); fPaidCheck.setChecked(prefs.getModelFilterPaid()); c2.addView(fPaidCheck);
        CheckBox fFreeCheck = new CheckBox(this); fFreeCheck.setText("Kostenlos (Gratis-Tier / keyless)"); fFreeCheck.setChecked(prefs.getModelFilterFree()); c2.addView(fFreeCheck);
        CheckBox fAnonymCheck = new CheckBox(this); fAnonymCheck.setText("Anonym (ohne Key/Registrierung, HF-Space)"); fAnonymCheck.setChecked(prefs.getModelFilterAnonym()); c2.addView(fAnonymCheck);
        CheckBox fFilterlessCheck = new CheckBox(this); fFilterlessCheck.setText("Filterlos (No Filter)"); fFilterlessCheck.setChecked(prefs.getModelFilterFilterless()); c2.addView(fFilterlessCheck);
        CheckBox fUncensoredCheck = new CheckBox(this); fUncensoredCheck.setText("Unzensiert (Kategorie Uncensored)"); fUncensoredCheck.setChecked(prefs.getModelFilterUncensored()); c2.addView(fUncensoredCheck);
        c2.addView(label("Beispiel: Filterlos+Anonym = nur der anonyme HF-Space · Kostenlos+Kostenpflichtig = nichts"));
        CheckBox onlyTestedCheck = new CheckBox(this);
        onlyTestedCheck.setText("Nur positiv getestete Provider/Modelle anzeigen");
        onlyTestedCheck.setChecked(prefs.isShowOnlyTested());
        c2.addView(onlyTestedCheck);
        Button testAllBtn = new Button(this);
        testAllBtn.setText("Alle Provider & Modelle testen (speichert Vorab-Manifest)");
        testAllBtn.setOnClickListener(v -> runAllProviderTests());
        c2.addView(testAllBtn);
        c2.addView(label("Remote-Katalog-URL (JSON mit replace) – aktualisiert Modelle ohne App-Update:"));
        EditText catalogUrlInput = new EditText(this);
        catalogUrlInput.setText(prefs.getCatalogUrl());
        catalogUrlInput.setHint("https://…/catalog.json");
        catalogUrlInput.setTextSize(12);
        c2.addView(catalogUrlInput);
        Button refreshBtn = new Button(this);
        refreshBtn.setText("Katalog jetzt aktualisieren");
        refreshBtn.setOnClickListener(v -> {
            prefs.setCatalogUrl(catalogUrlInput.getText().toString().trim());
            refreshRemoteCatalog();
        });
        c2.addView(refreshBtn);
        Button catalogBtn = new Button(this);
        catalogBtn.setText("Modell-Katalog öffnen (" + ModelCatalog.getAll().size() + " Modelle)");
        catalogBtn.setOnClickListener(v -> showModelCatalog());
        c2.addView(catalogBtn);

        // ============ Karte 3: Keys & Sicherung ============
        LinearLayout c3 = card(lay, "Keys & Sicherung", withKey + " Keys hinterlegt");
        Button provBtn = new Button(this);
        provBtn.setText("Provider & API-Keys (" + ApiClient.getAllProviderNames(prefs).size() + " Provider)");
        provBtn.setOnClickListener(v -> showProviderPicker());
        c3.addView(provBtn);
        Button backupBtn = new Button(this);
        backupBtn.setText("Keys sichern (Datei – überlebt App-Deinstallation)");
        backupBtn.setOnClickListener(v -> keyExportLauncher.launch("fullaicontr-keys.json"));
        c3.addView(backupBtn);
        Button restoreBtn = new Button(this);
        restoreBtn.setText("Keys laden (Sicherung importieren)");
        restoreBtn.setOnClickListener(v -> keyImportLauncher.launch(new String[]{"application/json", "text/plain", "*/*"}));
        c3.addView(restoreBtn);
        c3.addView(label("Die Sicherungsdatei enthält Keys im Klartext – nur auf eigenem Gerät. Auto-Sync aktualisiert sie bei jeder Änderung."));

        // ============ Karte 4: Netzwerk & Ausgabe ============
        LinearLayout c4 = card(lay, "Netzwerk & Ausgabe",
                "Fallback " + (prefs.getFallbackEnabled() ? "an" : "aus") + " · Streaming " + (prefs.isStreaming() ? "an" : "aus"));
        CheckBox fallbackCheck = new CheckBox(this);
        fallbackCheck.setText("Ausweichen (Fallback): bei Fehler/fehlendem Key andere Provider versuchen. AUS = echte Fehlerursache direkt anzeigen");
        fallbackCheck.setChecked(prefs.getFallbackEnabled());
        c4.addView(fallbackCheck);
        CheckBox ipRotateCheck = new CheckBox(this);
        ipRotateCheck.setText("Automatischer IP-Wechsel bei aufgebrauchten Anfragen pro IP (direkt ↔ Tor/Orbot ↔ eigene Proxys)");
        ipRotateCheck.setChecked(prefs.isIpAutoRotate());
        c4.addView(ipRotateCheck);
        c4.addView(label("Eigene Rotations-Proxys (kommagetrennt, host:port:typ):"));
        EditText ipProxiesInput = new EditText(this);
        ipProxiesInput.setText(prefs.getRotateProxies());
        ipProxiesInput.setHint("leer = nur direkt/Tor");
        c4.addView(ipProxiesInput);
        Button proxyCatalogBtn = new Button(this);
        proxyCatalogBtn.setText("100 oeffentliche Proxies laden (UNTRUSTED)");
        proxyCatalogBtn.setOnClickListener(v -> refreshProxyCatalog(ipProxiesInput, proxyCatalogBtn));
        c4.addView(proxyCatalogBtn);
        CheckBox streamingCheck = new CheckBox(this);
        streamingCheck.setText("Streaming: Antwort wächst live mit (nur OpenAI-kompatible Provider)");
        streamingCheck.setChecked(prefs.isStreaming());
        c4.addView(streamingCheck);
        CheckBox sendEnterCheck = new CheckBox(this);
        sendEnterCheck.setText("Enter sendet (AUS = Enter = neue Zeile)");
        sendEnterCheck.setChecked(prefs.isSendOnEnter());
        c4.addView(sendEnterCheck);

        // ============ Karte 5: Modellverhalten & Darstellung ============
        LinearLayout c5 = card(lay, "Modellverhalten & Darstellung",
                "Temp " + prefs.getTemperature() + " · " + prefs.getMaxTokens() + " Tokens · Schrift " + prefs.getFontSize());
        TextView tempLabel = label("Temperatur (0 = präzise, 2 = kreativ): " + prefs.getTemperature());
        c5.addView(tempLabel);
        SeekBar tempBar = new SeekBar(this); tempBar.setMax(200); tempBar.setProgress((int) (prefs.getTemperature() * 100));
        tempBar.setOnSeekBarChangeListener(simpleSeek(v -> tempLabel.setText("Temperatur (0 = präzise, 2 = kreativ): " + String.format("%.2f", v / 100.0))));
        c5.addView(tempBar);
        TextView tokLabel = label("Max. Tokens: " + prefs.getMaxTokens());
        c5.addView(tokLabel);
        SeekBar tokBar = new SeekBar(this); tokBar.setMax(4000); tokBar.setProgress(prefs.getMaxTokens());
        tokBar.setOnSeekBarChangeListener(simpleSeek(v -> tokLabel.setText("Max. Tokens: " + v)));
        c5.addView(tokBar);
        c5.addView(label("System-Prompt (Grundanweisung an das Modell):"));
        EditText promptInput = new EditText(this); promptInput.setText(prefs.getSystemPrompt()); promptInput.setMinLines(3);
        c5.addView(promptInput);
        TextView histLabel = label("Historie-Fenster (Kontext): " + prefs.getHistoryWindow());
        c5.addView(histLabel);
        SeekBar histBar = new SeekBar(this); histBar.setMax(30); histBar.setProgress(prefs.getHistoryWindow());
        histBar.setOnSeekBarChangeListener(simpleSeek(v -> histLabel.setText("Historie-Fenster (Kontext): " + v)));
        c5.addView(histBar);
        TextView sizeLabel = label("Schriftgröße im Chat: " + prefs.getFontSize());
        c5.addView(sizeLabel);
        SeekBar sizeBar = new SeekBar(this); sizeBar.setMax(30); sizeBar.setProgress(prefs.getFontSize() - 10);
        sizeBar.setOnSeekBarChangeListener(simpleSeek(v -> sizeLabel.setText("Schriftgröße im Chat: " + (v + 10))));
        c5.addView(sizeBar);
        CheckBox darkCheck = new CheckBox(this); darkCheck.setText("Dark Mode"); darkCheck.setChecked(prefs.getDarkMode()); c5.addView(darkCheck);
        CheckBox showProvCheck = new CheckBox(this); showProvCheck.setText("Provider unter jeder Antwort anzeigen"); showProvCheck.setChecked(prefs.getShowProvider()); c5.addView(showProvCheck);
        CheckBox autoScrollCheck = new CheckBox(this); autoScrollCheck.setText("Auto-Scroll"); autoScrollCheck.setChecked(prefs.getAutoScroll()); c5.addView(autoScrollCheck);
        CheckBox animCheck = new CheckBox(this); animCheck.setText("Animationen"); animCheck.setChecked(prefs.getAnimations()); c5.addView(animCheck);
        CheckBox timeCheck = new CheckBox(this); timeCheck.setText("Timestamps anzeigen"); timeCheck.setChecked(prefs.getShowTimestamps()); c5.addView(timeCheck);
        CheckBox latCheck = new CheckBox(this); latCheck.setText("Latenz anzeigen"); latCheck.setChecked(prefs.getShowLatency()); c5.addView(latCheck);
        CheckBox notiCheck = new CheckBox(this); notiCheck.setText("Benachrichtigungen"); notiCheck.setChecked(prefs.getNotifications()); c5.addView(notiCheck);
        CheckBox copyCheck = new CheckBox(this); copyCheck.setText("Copy-Button"); copyCheck.setChecked(prefs.getCopyButton()); c5.addView(copyCheck);
        TextView delLabel = label("Chatverlauf auto-löschen nach Tagen (0 = aus): " + prefs.getAutoDeleteDays());
        c5.addView(delLabel);
        SeekBar delBar = new SeekBar(this); delBar.setMax(30); delBar.setProgress(prefs.getAutoDeleteDays());
        delBar.setOnSeekBarChangeListener(simpleSeek(v -> delLabel.setText("Chatverlauf auto-löschen nach Tagen (0 = aus): " + v)));
        c5.addView(delBar);

        sc.addView(lay);
        new AlertDialog.Builder(this)
                .setTitle("Einstellungen")
                .setView(sc)
                .setPositiveButton("Speichern", (d, w) -> {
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
                    chatAdapter.setFontSize(prefs.getFontSize());
                    prefs.setAutoDeleteDays(delBar.getProgress());
                    copyButton.setVisibility(copyCheck.isChecked() ? View.VISIBLE : View.GONE);
                    prefs.setAutoRoute(autoRouteCheck.isChecked());
                    prefs.setStartFreeTested(startFreeCheck.isChecked());
                    prefs.setRouteUnlimited(routeUnlimitedCheck.isChecked());
                    prefs.setAgentAutoApprove(autoApproveCheck.isChecked());
                    prefs.setContextCompression(compressCheck.isChecked());
                    prefs.setCleanView(cleanViewCheck.isChecked());
                    try { prefs.setBudgetMaxPerProvider(Integer.parseInt(budgetMaxInput.getText().toString().trim())); } catch (Exception ignored) { }
                    prefs.setBudgetFreeOnly(freeOnlyCheck.isChecked());
                    prefs.setRefusalBypass(refusalCheck.isChecked());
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
                    prefs.setSendOnEnter(sendEnterCheck.isChecked());
                    if (darkCheck.isChecked()) AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES);
                    else AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_NO);
                    refreshModels(currentFilter());
                    Toast.makeText(this, "Einstellungen gespeichert", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("Abbrechen", null)
                .show();
    }

    /** Aufklappbare Einstellungs-Karte: Header (Titel + Kurzinfo + Pfeil) toggelt den Inhalt. */
    private LinearLayout card(LinearLayout parent, String title, String summary) {
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setPadding(dp(4), dp(10), dp(4), dp(10));
        header.setClickable(true);
        TextView t = new TextView(this);
        t.setText(title); t.setTextSize(16); t.setTypeface(null, android.graphics.Typeface.BOLD);
        TextView s = new TextView(this);
        s.setText(" — " + summary); s.setTextSize(12); s.setTextColor(0xFF8A93A0);
        TextView arrow = new TextView(this);
        arrow.setText("▸"); arrow.setTextSize(16); arrow.setPadding(dp(6), 0, 0, 0);
        header.addView(t); header.addView(s); header.addView(arrow);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(8), 0, 0, dp(8));
        content.setVisibility(View.GONE);
        header.setOnClickListener(v -> {
            boolean open = content.getVisibility() == View.VISIBLE;
            content.setVisibility(open ? View.GONE : View.VISIBLE);
            arrow.setText(open ? "▸" : "▾");
        });
        wrap.addView(header);
        wrap.addView(content);
        parent.addView(wrap);
        return content;
    }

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
        e.setText(value); e.setInputType(android.text.InputType.TYPE_CLASS_NUMBER); e.setTextSize(12);
        return e;
    }

    private android.widget.SeekBar.OnSeekBarChangeListener simpleSeek(java.util.function.IntConsumer onUpdate) {
        return new android.widget.SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(android.widget.SeekBar s, int v, boolean fromUser) { onUpdate.accept(v); }
            public void onStartTrackingTouch(android.widget.SeekBar s) { }
            public void onStopTrackingTouch(android.widget.SeekBar s) { }
        };
    }

    private void showProviderPicker() {
        // Nutzeranforderung: ALLE Provider auf einer Seite, je Provider ein Key-Feld
        // + Button der die API-/Key-Seite im Browser öffnet.
        final List<String> providers = ApiClient.getAllProviderNames(prefs);
        java.util.Collections.sort(providers, String.CASE_INSENSITIVE_ORDER);
        final java.util.Map<String, android.widget.EditText> keyFields = new java.util.LinkedHashMap<>();

        LinearLayout lay = new LinearLayout(this);
        lay.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(10);
        lay.setPadding(pad, pad, pad, pad);

        lay.addView(label("Alle Provider: Key eintragen, unten Speichern. 🌐 = API-/Key-Seite öffnen. Name antippen = Details (URL/Modell/Test)."));

        for (String prov : providers) {
            ProviderInfo info = ApiClient.getProviderInfo(prov, prefs);
            boolean needs = ApiClient.needsKey(prov, prefs);
            String key = ApiClient.keyFor(prov, prefs);

            // Kopfzeile: Status + Name (+ Gratis-Hinweis)
            String status = !needs ? "🆓 ohne Key" : (!key.isEmpty() ? "🔑 Key gesetzt" : "⚠️ kein Key");
            LinearLayout head = new LinearLayout(this);
            head.setOrientation(LinearLayout.HORIZONTAL);
            TextView nameView = new TextView(this);
            nameView.setText((!needs ? "🟢 " : (!key.isEmpty() ? "🟡 " : "⚪ ")) + prov + "  · " + status);
            nameView.setTextSize(14);
            android.widget.LinearLayout.LayoutParams hlp = new android.widget.LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            nameView.setLayoutParams(hlp);
            nameView.setClickable(true);
            nameView.setOnClickListener(v -> showProviderDialog(prov));   // Details (URL/Modell/Test)
            head.addView(nameView);
            lay.addView(head);
            if (info != null && info.freeInfo != null && !info.freeInfo.isEmpty()) {
                TextView fi = label("    ↳ " + info.freeInfo);
                fi.setTextSize(11);
                lay.addView(fi);
            }

            // Zeile: Key-Feld + Browser-Button
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            android.widget.EditText keyInput = new android.widget.EditText(this);
            keyInput.setHint(needs ? "API-Key" : "(optional)");
            keyInput.setText(key);
            keyInput.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
            keyInput.setTextSize(13);
            android.widget.LinearLayout.LayoutParams klp = new android.widget.LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            klp.setMargins(0, dp(2), dp(6), dp(2));
            keyInput.setLayoutParams(klp);
            row.addView(keyInput);
            keyFields.put(prov, keyInput);

            android.widget.Button webBtn = new android.widget.Button(this);
            webBtn.setText("🌐");
            webBtn.setTextSize(12);
            webBtn.setPadding(dp(8), dp(2), dp(8), dp(2));
            webBtn.setOnClickListener(v -> {
                // API-/Key-Seite des Providers: keyUrl vorziehen, sonst API-Basis
                String url = (info != null && info.keyUrl != null && !info.keyUrl.isEmpty()) ? info.keyUrl : null;
                if (url == null && info != null && info.baseUrl != null && !info.baseUrl.isEmpty()) url = info.baseUrl;
                if (url == null || url.isEmpty()) { Toast.makeText(this, "Keine URL hinterlegt", Toast.LENGTH_SHORT).show(); return; }
                try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); }
                catch (Exception ex) { Toast.makeText(this, "Fehler: " + ex.getMessage(), Toast.LENGTH_SHORT).show(); }
            });
            row.addView(webBtn);
            lay.addView(row);
        }

        ScrollView sc = new ScrollView(this);
        sc.addView(lay);
        new AlertDialog.Builder(this)
                .setTitle("Provider & API-Keys (" + providers.size() + ")")
                .setView(sc)
                .setPositiveButton("Alle speichern", (d, w) -> {
                    int saved = 0;
                    for (java.util.Map.Entry<String, android.widget.EditText> e : keyFields.entrySet()) {
                        prefs.setApiKey(e.getKey(), e.getValue().getText().toString().trim());
                        saved++;
                    }
                    Toast.makeText(this, "✅ " + saved + " Provider-Keys gespeichert", Toast.LENGTH_SHORT).show();
                    refreshModels(currentFilter());
                })
                .setNeutralButton("Abbrechen", null)
                .show();
    }

    private void showProviderDialog(String prov) {
        ProviderInfo b = ApiClient.getBuiltin(prov);
        boolean needs = ApiClient.needsKey(prov, prefs);
        LinearLayout lay = new LinearLayout(this);
        lay.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        lay.setPadding(pad, pad, pad, pad);

        if (b != null && b.freeInfo != null && !b.freeInfo.isEmpty()) {
            TextView info = new TextView(this);
            info.setText((b.freeInfo.toLowerCase(Locale.GERMAN).contains("gratis") || b.freeInfo.contains("$0") ? "🆓 " : "ℹ️ ") + b.freeInfo);
            info.setTextSize(13);
            lay.addView(info);
        }
        if ("uai".equals(b == null ? "" : b.type)) {
            TextView uai = new TextView(this);
            uai.setText("Uncensored.ai: Auf uncensored.ai kostenlosen Account anlegen (Captcha nur im Browser möglich). " +
                    "Dann hier als Key \"email:passwort\" eintragen. Gratis: 3 Antworten/Tag.");
            uai.setTextSize(12);
            lay.addView(uai);
        }

        EditText keyInput = null;
        if (needs) {
            keyInput = new EditText(this);
            keyInput.setHint(b != null && b.keyHint != null && !b.keyHint.isEmpty() ? b.keyHint : "API-Key");
            keyInput.setText(ApiClient.keyFor(prov, prefs));
            keyInput.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
            lay.addView(keyInput);
        } else {
            TextView nokey = new TextView(this);
            nokey.setText("✅ Dieser Provider braucht keinen API-Key.");
            nokey.setTextColor(0xFF2E7D32);
            lay.addView(nokey);
        }

        // URL automatisch vorbelegt (Nutzeranforderung: nur der Key muss eingetragen werden)
        String defaultEndpoint = b != null && b.baseUrl != null && !b.baseUrl.isEmpty()
                ? ApiClient.normalizeUrl(b.baseUrl, b.type) : "";
        String urlOverride = prefs.getProviderUrl(prov);
        final EditText urlInput = new EditText(this);
        urlInput.setHint("URL (leer = automatisch)");
        urlInput.setText(urlOverride != null && !urlOverride.isEmpty() ? urlOverride : defaultEndpoint);
        urlInput.setTextSize(12);
        lay.addView(urlInput);
        lay.addView(label("↳ URL ist automatisch ermittelt — normalerweise nichts ändern."));

        // Modell: ALLE Katalog-Modelle des Providers als Dropdown (Nutzeranforderung: auswählbar statt Freitext)
        List<ModelCatalog.ModelEntry> provModels = new ArrayList<>();
        for (ModelCatalog.ModelEntry e : ModelCatalog.getAll())
            if (e.provider.equals(prov)) provModels.add(e);
        String modelOverride = prefs.getProviderModel(prov);
        String autoModel = b != null && b.model != null && !b.model.isEmpty() ? b.model
                : (!provModels.isEmpty() ? provModels.get(0).modelId : "");
        final Spinner modelSpinnerDlg = new Spinner(this);
        final EditText modelInput;
        if (!provModels.isEmpty()) {
            List<String> mLabels = new ArrayList<>();
            List<String> mIds = new ArrayList<>();
            mLabels.add("Automatisch (Standard: " + (autoModel.isEmpty() ? "Katalog" : autoModel) + ")");
            mIds.add("");
            for (ModelCatalog.ModelEntry e : provModels) { mLabels.add(e.name); mIds.add(e.modelId); }
            modelSpinnerDlg.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, mLabels));
            int sel = 0;
            String target = modelOverride != null && !modelOverride.isEmpty() ? modelOverride : autoModel;
            for (int i2 = 0; i2 < mIds.size(); i2++) if (mIds.get(i2).equals(target)) { sel = i2; break; }
            modelSpinnerDlg.setSelection(sel);
            lay.addView(modelSpinnerDlg);
            final List<String> fIds = mIds;
            modelInput = new EditText(this); modelInput.setVisibility(View.GONE);   // nicht genutzt, Kompatibilität
            lay.addView(modelInput);
        } else {
            // Custom-Provider ohne Katalog-Modelle: Freitext wie bisher
            modelInput = new EditText(this);
            modelInput.setHint("Modell (Freitext)");
            modelInput.setText(modelOverride);
            lay.addView(modelInput);
        }

        String keyUrl = b == null ? "" : b.keyUrl;
        if (keyUrl != null && !keyUrl.isEmpty()) {
            Button keyButton = new Button(this);
            keyButton.setText(needs ? "🔑 Key / Account erhalten →" : "🌐 Website öffnen →");
            keyButton.setOnClickListener(v -> startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(keyUrl))));
            lay.addView(keyButton);
        }

        final EditText keyField = keyInput;
        // 💾 Auto-Save: Key wird automatisch gespeichert (Debounce, ohne Speichern-Button) + Sofort-Sync zur Sicherung
        final String[] pendingKey = {null};
        keyField.addTextChangedListener(new android.text.TextWatcher() {
            private final android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
            private Runnable pending;
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(android.text.Editable s) {
                if (pending != null) h.removeCallbacks(pending);
                pending = () -> {
                    String v = keyField.getText().toString().trim();
                    prefs.setApiKey(prov, v);                    // automatisch lokal speichern
                    autoSyncBackup();                            // Sicherungsdatei sofort aktualisieren
                };
                h.postDelayed(pending, 500);
            }
        });

        // 🧪 Einzel-Test: speichern + Ping mit hinterlegtem Key – zeigt den echten Root-Cause
        // (z.B. Z.ai: "token expired or incorrect") statt stiller Fallbacks.
        Button testBtn = new Button(this);
        testBtn.setText("🧪 Provider testen (speichern + Ping)");
        testBtn.setOnClickListener(v -> {
            if (keyField != null) prefs.setApiKey(prov, keyField.getText().toString().trim());
            prefs.setProviderUrl(prov, urlInput.getText().toString().trim());
            prefs.setProviderModel(prov, modelInput.getText().toString().trim());
            Toast.makeText(this, "🧪 Teste " + prov + " …", Toast.LENGTH_SHORT).show();
            runSingleProviderTest(prov);
        });
        lay.addView(testBtn);

        ScrollView sc = new ScrollView(this);
        sc.addView(lay);
        new AlertDialog.Builder(this)
                .setTitle((needs ? "🔑 " : "🆓 ") + prov)
                .setView(sc)
                .setPositiveButton("Speichern", (d, w) -> {
                    if (keyField != null) prefs.setApiKey(prov, keyField.getText().toString().trim());
                    prefs.setProviderUrl(prov, urlInput.getText().toString().trim());
                    if (modelSpinnerDlg != null && modelSpinnerDlg.getVisibility() == View.VISIBLE
                            && modelSpinnerDlg.getAdapter() != null) {
                        // Dropdown: modelId aus Auswahl übernehmen ("" = automatisch/Standard)
                        String chosen = (String) modelSpinnerDlg.getAdapter().getItem(modelSpinnerDlg.getSelectedItemPosition() < 0 ? 0 : modelSpinnerDlg.getSelectedItemPosition());
                        // label -> modelId zurückschließen (Position reicht: gleiche Reihenfolge beim Aufbau)
                        int pos = modelSpinnerDlg.getSelectedItemPosition();
                        List<ModelCatalog.ModelEntry> pm = new ArrayList<>();
                        for (ModelCatalog.ModelEntry e2 : ModelCatalog.getAll()) if (e2.provider.equals(prov)) pm.add(e2);
                        String modelId = (pos <= 0 || pm.isEmpty()) ? "" : pm.get(Math.min(pos - 1, pm.size() - 1)).modelId;
                        prefs.setProviderModel(prov, modelId);
                    } else {
                        prefs.setProviderModel(prov, modelInput.getText().toString().trim());
                    }
                    Toast.makeText(this, "✅ " + prov + " gespeichert", Toast.LENGTH_SHORT).show();
                    if (currentEntry != null && currentEntry.provider.equals(prov)) applyModel(currentEntry);
                })
                .setNeutralButton("Zurück", (d, w) -> showProviderPicker())
                .setNegativeButton("Abbrechen", null)
                .show();
    }

    // ===================== 🧪 Provider-Test-Suite =====================

    /** Einzel-Test eines Providers (Thread → classify → speichern → Root-Cause-Dialog). */
    private void runSingleProviderTest(String prov) {
        new Thread(() -> {
            ProviderTester.TestEntry t = testProviderNow(prov);
            upsertTestResult(t);
            runOnUiThread(() -> {
                String msg;
                switch (t.status) {
                    case ProviderTester.OK:
                        msg = "✅ " + prov + " OK\n" + t.model + " · " + t.latencyMs + " ms"; break;
                    case ProviderTester.LIMIT:
                        msg = "⏳ " + prov + " limitiert (Key/Route funktioniert, Kontingent aufgebraucht):\n" + t.detail; break;
                    case ProviderTester.NO_KEY:
                        msg = "⏳ " + prov + " ohne Key – Test nicht möglich\nKey hinterlegen und erneut testen"; break;
                    default:
                        msg = "❌ " + prov + " FEHLER:\n" + t.detail + "\n\n↳ Das ist die echte Ursache (kein stiller Ausweich).";
                }
                new AlertDialog.Builder(this)
                        .setTitle("🧪 Test: " + prov)
                        .setMessage(msg)
                        .setPositiveButton("OK", null)
                        .show();
            });
        }, "provider-test-" + prov).start();
    }

    /** Testet einen Provider JETZT (Ping über callSingle mit hinterlegtem Key bzw. keyless). */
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

    /** Testergebnis in Prefs mergen (Einzel-Test). */
    private void upsertTestResult(ProviderTester.TestEntry t) {
        try {
            JSONArray arr = new JSONArray(prefs.getTestResults());
            JSONArray out = new JSONArray();
            for (int i = 0; i < arr.length(); i++)
                if (!prov(arr.getJSONObject(i)).equals(t.provider)) out.put(arr.get(i));
            out.put(new JSONObject()
                    .put("provider", t.provider).put("status", t.status).put("ok", t.ok())
                    .put("detail", t.detail == null ? "" : t.detail).put("latencyMs", t.latencyMs)
                    .put("model", t.model == null ? "" : t.model).put("testedAt", t.testedAt));
            prefs.setTestResults(out.toString(2));
        } catch (Exception ignored) { }
    }

    private static String prov(JSONObject o) { return o == null ? "" : o.optString("provider"); }

    /** Suite: VORAB Manifest aller Provider+Modelle speichern, dann ALLE testen, Ergebnisse speichern. */
    private void runAllProviderTests() {
        List<String> custom = new ArrayList<>();
        for (com.fullaicontr.CustomProvider cp : prefs.getCustomProviders()) custom.add(cp.name);
        // 1) VORAB: Manifest aller Provider + Modelle speichern
        prefs.setTestManifest(ProviderTester.buildManifest(ModelCatalog.getAll(), custom));

        List<String> providers = new ArrayList<>(ApiClient.getAllProviderNames(prefs));
        java.util.Collections.sort(providers, String.CASE_INSENSITIVE_ORDER);
        List<String> fProviders = providers;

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
                if (isFinishing() || dlg.isShowing() == false) break;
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
            runOnUiThread(() -> {
                log.append(summary);
                refreshModels(currentFilter());
            });
        }, "provider-test-suite").start();
    }

    private void showModelCatalog() {
        final String[] mainCategories = FILTER_OPTIONS;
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
                                // FIX #14: Katalog-Eintrag nicht mehr als Custom-Provider duplizieren (das hat
                                // einen zweiten, kaputten Provider angelegt). Stattdessen direkt anwaehlen.
                                // Ohne Key wird der Eintrag trotzdem gewaehlt: ApiClient antwortet dann anonym
                                // ueber den HF-Space/Pollinations (siehe callWithFallback) - kein toter Endpunkt mehr.
                                if (selected.needsKey && ApiClient.keyFor(selected.provider, prefs).isEmpty()) {
                                    Toast.makeText(this, "ℹ️ " + ApiClient.noKeyHint(selected.provider), Toast.LENGTH_LONG).show();
                                }
                                if (!currentFilter().equals(filterType)) {
                                    filterSpinner.setSelection(Arrays.asList(FILTER_OPTIONS).indexOf(filterType));
                                    refreshModels(filterType);
                                }
                                selectCatalogEntry(selected);
                            })
                            .setNegativeButton("Zurück", null)
                            .show();
                })
                .setNegativeButton("Schließen", null)
                .show();
    }

    private void showAddPersonalityDialog() {
        LinearLayout lay = new LinearLayout(this);
        lay.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        lay.setPadding(pad, pad, pad, pad);

        EditText nameInput = new EditText(this); nameInput.setHint("Name"); lay.addView(nameInput);
        EditText descInput = new EditText(this); descInput.setHint("Beschreibung"); lay.addView(descInput);
        EditText promptInput = new EditText(this); promptInput.setHint("System-Prompt"); lay.addView(promptInput);

        Spinner provSpinner = new Spinner(this);
        List<String> provNames = ApiClient.getAllProviderNames(prefs);
        provSpinner.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, provNames));
        lay.addView(provSpinner);

        EditText tempInput = new EditText(this); tempInput.setHint("Temperature (0.0-2.0)"); lay.addView(tempInput);
        EditText tokInput = new EditText(this); tokInput.setHint("Max Tokens"); lay.addView(tokInput);
        EditText iconInput = new EditText(this); iconInput.setHint("Icon (Emoji)"); lay.addView(iconInput);

        new AlertDialog.Builder(this)
                .setTitle("🧠 Neue Persönlichkeit")
                .setView(lay)
                .setPositiveButton("Speichern", (d, w) -> {
                    String name = nameInput.getText().toString().trim();
                    String desc = descInput.getText().toString().trim();
                    String prompt = promptInput.getText().toString().trim();
                    String provider = provNames.get(provSpinner.getSelectedItemPosition());
                    double temp = 0.7;
                    try { temp = Double.parseDouble(tempInput.getText().toString()); } catch (Exception ignored) {}
                    int tokens = 1024;
                    try { tokens = Integer.parseInt(tokInput.getText().toString()); } catch (Exception ignored) {}
                    String icon = iconInput.getText().toString().trim();
                    if (icon.isEmpty()) icon = "🧠";
                    if (name.isEmpty() || prompt.isEmpty()) {
                        Toast.makeText(this, "Name und Prompt benötigt", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    PersonalityManager.Personality newP = new PersonalityManager.Personality(name, desc, prompt, provider, temp, tokens, icon);
                    List<PersonalityManager.Personality> customs = PersonalityManager.loadCustom(prefs);
                    customs.add(newP);
                    PersonalityManager.saveCustom(customs, prefs);
                    Toast.makeText(this, "Persönlichkeit gespeichert!", Toast.LENGTH_SHORT).show();
                    loadPersonalities();
                })
                .setNegativeButton("Abbrechen", null)
                .show();
    }

    private void showImageDialog() {
        LinearLayout lay = new LinearLayout(this);
        lay.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        lay.setPadding(pad, pad, pad, pad);
        TextView hint = new TextView(this);
        hint.setText("Bildbeschreibung eingeben (aktuell: OpenAI DALL-E 3 und Google Imagen 3):");
        lay.addView(hint);
        EditText promptInput = new EditText(this);
        promptInput.setHint("z.B. ein Fuchs im Schnee, digital art");
        lay.addView(promptInput);

        Spinner provSpinner = new Spinner(this);
        provSpinner.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, new String[]{"OpenAI (DALL-E 3)", "Google (Imagen 3)"}));
        lay.addView(provSpinner);

        new AlertDialog.Builder(this)
                .setTitle("🖼️ Bildgenerierung")
                .setView(lay)
                .setPositiveButton("Erzeugen", (d, w) -> {
                    String prompt = promptInput.getText().toString().trim();
                    if (prompt.isEmpty()) return;
                    if (isProcessing.get()) { Toast.makeText(this, "Bitte warten – eine Anfrage läuft bereits.", Toast.LENGTH_SHORT).show(); return; }
                    String provider = provSpinner.getSelectedItemPosition() == 0 ? "OpenAI" : "Google";
                    addMessage(prompt, true, null);
                    addSystemMessage("⏳ Bild wird erzeugt...");
                    isProcessing.set(true);
                    updateComposerState();
                    setRequestProgress(true, "Bild wird erstellt …");
                    stopButton.setEnabled(true);
                    stopButton.setAlpha(1.0f);
                    final int gen = ++currentRequestGen;
                    new Thread(() -> {
                        ApiClient.Result res = ApiClient.generateImage(provider, prefs, prompt);
                        runOnUiThread(() -> {
                            if (gen != currentRequestGen || !isProcessing.get()) return;  // FIX #2
                            removeLastSystemMessage();
                            isProcessing.set(false);
                            updateComposerState();
                            setRequestProgress(false, "");
                            stopButton.setEnabled(false);
                            stopButton.setAlpha(0.4f);
                            if (res.isImage && res.imageBytes != null) {
                                String path = saveImageToDownloads(res.imageBytes);
                                if (path != null) addMessage("🖼️ Bild gespeichert: " + path, false, null);
                                else addMessage("❌ Bild konnte nicht gespeichert werden.", false, null);
                            } else {
                                addMessage(res.isError ? "❌ " + res.text : res.text, false, null);
                            }
                        });
                    }).start();
                })
                .setNegativeButton("Abbrechen", null)
                .show();
    }

    // FIX: App-eigener externer Speicher statt oeffentlichem Pictures-Ordner - braucht auf Android 10+
    // (Scoped Storage) keine zusaetzliche Permission und schlaegt daher nicht zur Laufzeit fehl.
    // Erreichbar ueber einen Dateimanager unter Android/data/com.fullaicontr/files/Pictures.
    private String saveImageToDownloads(byte[] bytes) {
        try {
            File dir = getExternalFilesDir(Environment.DIRECTORY_PICTURES);
            if (dir == null) return null;
            if (!dir.exists()) dir.mkdirs();
            File out = new File(dir, "fullaicontr_" + System.currentTimeMillis() + ".png");
            try (FileOutputStream fos = new FileOutputStream(out)) {
                fos.write(bytes);
            }
            return out.getAbsolutePath();
        } catch (Exception e) {
            return null;
        }
    }

    private void confirmClearChat() {
        // FIX (Review): Beim Leeren während einer laufenden Anfrage kann der Hintergrund-Thread
        // in die soeben geleerte Liste schreiben (ConcurrentModificationException). Erst stoppen.
        if (isProcessing.get()) {
            Toast.makeText(this, "Bitte erst Stoppen", Toast.LENGTH_SHORT).show();
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("Chat leeren?")
                .setMessage("Der gesamte sichtbare Verlauf wird gelöscht.")
                .setPositiveButton("Löschen", (d, w) -> {
                    history.clear();
                    chatAdapter.clear();
                    saveHistory();
                    addSystemMessage("Chat geleert.");
                })
                .setNegativeButton("Abbrechen", null)
                .show();
    }

    private void toggleLocalServer() {
        new Thread(() -> {
            try {
                Request statusReq = new Request.Builder().url(CONTROL_URL + "/status").get().build();
                Response resp = httpClient.newCall(statusReq).execute();
                String status = resp.body().string().trim();
                if ("RUNNING".equals(status)) {
                    httpClient.newCall(new Request.Builder().url(CONTROL_URL + "/stop").post(RequestBody.create(null, "")).build()).execute();
                    runOnUiThread(() -> addSystemMessage("🖥️ Server gestoppt"));
                } else {
                    httpClient.newCall(new Request.Builder().url(CONTROL_URL + "/start").post(RequestBody.create(null, "")).build()).execute();
                    runOnUiThread(() -> addSystemMessage("🖥️ Server gestartet"));
                }
            } catch (Exception e) {
                runOnUiThread(() -> addSystemMessage("❌ Steuerdienst nicht erreichbar. Läuft llama_control.sh?"));
            }
        }).start();
    }

    /** 🖼 Gewähltes Bild laden (Cap ~3.5 MB), Base64 (NO_WRAP) merken + Button-Highlight.
     *  Das Bild wird erst mit der nächsten Chat-Nachricht konsumiert (sendMessage). */
    private void handlePickedImage(Uri uri) {
        if (uri == null) return;
        try (java.io.InputStream is = getContentResolver().openInputStream(uri)) {
            if (is == null) { Toast.makeText(this, "❌ Bild konnte nicht geöffnet werden", Toast.LENGTH_SHORT).show(); return; }
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            long total = 0;
            while ((n = is.read(buf)) > 0) {
                total += n;
                if (total > IMAGE_CAP_BYTES) {
                    Toast.makeText(this, "🖼 Bild zu groß (max ~3.5 MB)", Toast.LENGTH_LONG).show();
                    return;
                }
                bo.write(buf, 0, n);
            }
            pendingImageMime = safeMime(uri);
            pendingImageBase64 = android.util.Base64.encodeToString(bo.toByteArray(), android.util.Base64.NO_WRAP);
            attachButton.setAlpha(1f);   // Highlight bis gesendet
            updateAttachmentChip();
            Toast.makeText(this, "🖼 Bild angehängt (" + Math.max(1, total / 1024) + " KB) – wird mitgesendet", Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            pendingImageBase64 = null;
            attachButton.setAlpha(ATTACH_ALPHA_IDLE);
                updateAttachmentChip();
            Toast.makeText(this, "❌ Bild konnte nicht geladen werden: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    /** 🖥 Share-In (ACTION_SEND) + Launcher-Shortcuts: gemeinsame Intent-Auswertung.
     *  Wird von onCreate (Kaltstart) UND onNewIntent (singleTop, App läuft schon) benutzt. */
    private void handleIntent(Intent intent) {
        if (intent == null || intent.getAction() == null) return;
        String action = intent.getAction();
        // Launcher-Shortcut "Neuer Agent-Task": Agent-Modus einschalten
        if (ACTION_SHORTCUT_AGENT.equals(action)) {
            prefs.setAgentMode(true);
            View chipsBar = findViewById(R.id.viewChipsBar);
            if (chipsBar != null) chipsBar.setVisibility(View.VISIBLE);
            Toast.makeText(this, "🤖 Agent-Modus AN – Task beschreiben und senden", Toast.LENGTH_SHORT).show();
            return;
        }
        // Launcher-Shortcut "Dateien": direkt in den Explorer
        if (ACTION_SHORTCUT_FILES.equals(action)) {
            startActivity(new Intent(this, FileExplorerActivity.class));
            return;
        }
        // 📥 Share-In aus anderen Apps
        if (Intent.ACTION_SEND.equals(action)) {
            String type = intent.getType();
            if (type != null && type.startsWith("image/")) {
                Uri img = intent.getParcelableExtra(Intent.EXTRA_STREAM);
                if (img != null) handlePickedImage(img);   // gleiche Behandlung wie Bild-Eingabe (Cap 3.5 MB → Base64 + MIME)
            } else {
                String shared = intent.getStringExtra(Intent.EXTRA_TEXT);   // nur EXTRA_TEXT (kein Subject-Handling)
                if (shared != null && !shared.trim().isEmpty()) {
                    pendingShareText = shared.trim();
                    inputText.setText(pendingShareText);
                    Toast.makeText(this, "Geteilter Text übernommen – Agent auswählen und senden", Toast.LENGTH_LONG).show();
                }
            }
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIntent(intent);
    }

    private void sendMessage() {
        submit(inputText.getText().toString());
    }

    /** Gemeinsamer Einstieg für Senden UND "Letzte Antwort neu generieren" (resendLast):
     *  Text als Parameter statt direkt aus inputText, alles andere identisch zu vorher. */
    private void submit(String rawText) {
        if (isProcessing.get()) return;
        String userText = rawText == null ? "" : rawText.trim();
        if (userText.isEmpty()) return;
        final boolean agentMode = prefs.isAgentMode();
        // 🖼 Bild-Anhang sichern und verbrauchen (Highlight zurück) – nur der Chat-Pfad sendet es (Agent = P2)
        final String imageB64 = agentMode ? null : pendingImageBase64;
        if (!agentMode && imageB64 != null) {
            pendingImageBase64 = null;
            attachButton.setAlpha(ATTACH_ALPHA_IDLE);
            updateAttachmentChip();
        }
        inputText.setText("");
        addMessage(userText, true, null);
        if (imageB64 != null) chatAdapter.last().imageBase64 = imageB64;   // Bild-Vorschau über dem Text
        ChatMessage userMsg = new ChatMessage(ChatMessage.TYPE_USER, userText, false);
        userMsg.imageBase64 = imageB64;   // nur in-memory (saveHistory serialisiert das Feld nicht)
        history.add(userMsg);
        addSystemMessage(prefs.isAgentMode() ? "⏳ Agent arbeitet ..." : "⏳ Antwort wird geladen...");
        isProcessing.set(true);
        updateComposerState();
        setRequestProgress(true, agentMode ? "Agent arbeitet …" : "Antwort wird erstellt …");
        stopButton.setEnabled(true);
        stopButton.setAlpha(1.0f);
        final int gen = ++currentRequestGen;   // FIX #2
        if (agentMode) {
            if (pendingImageBase64 != null)
                Toast.makeText(this, "ℹ️ Bild-Anhang wird im Agent-Modus noch nicht mitgesendet (nur Chat-Modus)", Toast.LENGTH_LONG).show();
            runAgent(userText, gen); return;   // DESIGN.md §13
        }
        currentThread = new Thread(() -> {
            // @-Mentions vor dem Senden expandieren (Datei-I/O im Worker-Thread, kein UI-Block)
            final String fUser = safeExpand(userText, Workspace.forContext(this));
            // Antwort-Streaming (Chat): Live-Deltas in die letzte Bot-Message. Nur der
            // openai-kompatible Pfad streamt wirklich; andere Protokolle liefern alles
            // am Stück (dann bleibt appendToLast unbeutzt). Agent-Pfad: kein Streaming.
            final boolean live = prefs.isStreaming();
            final int[] liveIdx = {-1};   // Position der Live-Bot-Message in ALLEN items
            if (live) {
                ApiClient.TEXT_CHUNK = chunk -> runOnUiThread(() -> {
                    if (gen != currentRequestGen || !isProcessing.get()) return;   // FIX #2: veraltete Deltas verwerfen
                    if (liveIdx[0] == -1) {
                        chatAdapter.appendToLast(chunk);   // legt Bot-Message an (letzte ist die ⏳-System-Message)
                        liveIdx[0] = chatAdapter.size() - 1;
                    } else if (liveIdx[0] < chatAdapter.size() && chatAdapter.get(liveIdx[0]).type == ChatAdapter.TYPE_BOT) {
                        chatAdapter.get(liveIdx[0]).text += chunk;
                        chatAdapter.notifyDataSetChanged();
                    } else {
                        chatAdapter.appendToLast(chunk);   // Defensive: Zwischen-Item gelandet -> neue Message
                        liveIdx[0] = chatAdapter.size() - 1;
                    }
                    if (prefs.getAutoScroll()) scrollToBottom();
                });
            }
            try {
                final ModelCatalog.ModelEntry entry = currentEntry;
                // 🖼 Bild für callOpenAICompatible/callGemini bereitstellen (eine Anfrage
                // gleichzeitig via isProcessing-Guard); finally löscht es wieder.
                ApiClient.PENDING_IMAGE_BASE64 = imageB64;
                ApiClient.PENDING_IMAGE_MIME = pendingImageMime;
                ApiClient.Result result = entry != null
                        ? ApiClient.callWithFallback(entry, prefs, history, userText)
                        : ApiClient.callWithFallback(currentProvider, prefs, history, userText, currentCategory);
                runOnUiThread(() -> {
                    if (gen != currentRequestGen || !isProcessing.get()) return;  // FIX #2: veraltete Antwort verwerfen
                    ApiClient.TEXT_CHUNK = null;
                    if (liveIdx[0] >= 0) chatAdapter.removeAt(liveIdx[0]);   // Live-Message entfernen (VOR removeLastSystemMessage, sonst bleibt ⏳ hängen)
                    removeLastSystemMessage();
                    if (result.isError) {
                        addErrorMessage("❌ Fehler: " + result.text, imageB64 == null ? userText : null);
                        history.add(new ChatMessage(ChatMessage.TYPE_ASSISTANT, "Fehler: " + result.text, true));
                    } else {
                        String meta = null;
                        if (prefs.getShowProvider()) meta = result.actualProvider + (prefs.getShowLatency() ? " · " + result.latency + "ms" : "");
                        if (prefs.getShowTimestamps()) meta = (meta == null ? "" : meta + " · ") + timeFormat.format(new Date());
                        if (result.note != null) meta = result.note + (meta == null ? "" : " · " + meta);   // z.B. "Kein Key fuer X - geantwortet hat Y"
                        // 🔒 Secret-Redaction: Keys nie in Chat-Antwort/Verlauf (Modell könnte User-Keys echoen)
                        String safeText = SecretRedactor.redact(result.text, SecretRedactor.secrets(prefs));
                        addMessage(safeText, false, meta);
                        history.add(new ChatMessage(ChatMessage.TYPE_ASSISTANT, safeText, false));
                        if (prefs.isTts()) tts.speak(safeText);   // 🔊 automatisch vorlesen (QUEUE_FLUSH stoppt vorheriges)
                    }
                    isProcessing.set(false);
                    updateComposerState();
                    setRequestProgress(false, "");
                    stopButton.setEnabled(false);
                    stopButton.setAlpha(0.4f);
                    saveHistory();
                    if (prefs.getNotifications()) Toast.makeText(MainActivity.this, "Neue Antwort von " + result.actualProvider, Toast.LENGTH_SHORT).show();
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (gen != currentRequestGen || !isProcessing.get()) return;  // FIX #2
                    ApiClient.TEXT_CHUNK = null;
                    if (liveIdx[0] >= 0) chatAdapter.removeAt(liveIdx[0]);
                    removeLastSystemMessage();
                    addErrorMessage("❌ Fehler: " + e.getMessage(), imageB64 == null ? userText : null);
                    isProcessing.set(false);
                    updateComposerState();
                    setRequestProgress(false, "");
                    stopButton.setEnabled(false);
                    stopButton.setAlpha(0.4f);
                });
            } finally {
                ApiClient.PENDING_IMAGE_BASE64 = null;   // 🖼 nie für Folge-Requests aktiv lassen
                ApiClient.TEXT_CHUNK = null;   // auch bei Exception/Stop – nie für Folge-Requests aktiv lassen
            }
        });
        currentThread.start();
    }

    private void stopProcessing() {
        // FIX (Review): Stop-Pfad muss Service/WakeLock + Approval-Gate aufräumen –
        // die Runner-Threads kehren bei Cancel mit return zurück (finishProcessingUI wird
        // dann nicht erreicht) und die Notification/WakeLock würden sonst weiterlaufen.
        AgentForegroundService.stop(this);
        ToolRegistry.APPROVAL = null;
        prefs.clearAgentRunState();   // abgebrochener Lauf gilt nicht als crashed
        ApiClient.TEXT_CHUNK = null;
        ApiClient.TEXT_CHUNK = null;
        currentRequestGen++;               // FIX #2: laufende Anfrage entwerten
        isProcessing.set(false);
        updateComposerState();
        setRequestProgress(false, "");
        AgentLoop.CANCELLED = true;       // Agent-Schleife am nächsten Kopf graceful beenden (DESIGN.md §13)
        ApiClient.cancelActiveCall();     // FIX #11: HTTP-Request wirklich abbrechen (interrupt() wirkt bei OkHttp nicht)
        if (currentThread != null) currentThread.interrupt();
        chatAdapter.finalizeRunningTools();   // FIX (Review): hängende "läuft"-Tool-Karten auf ❌ stellen
        stopButton.setEnabled(false);
        stopButton.setAlpha(0.4f);
        updateComposerState();
        removeLastSystemMessage();
        addSystemMessage("⏹ Anfrage abgebrochen.");
    }

    private boolean stale(int gen) {
        return gen != currentRequestGen || !isProcessing.get();   // FIX #2: veraltete Antworten verwerfen
    }

    // =====================================================================================
    // Agent-Modus (DESIGN.md §13): AgentLoop + Tool-Karten im Chat. Bestehende Chat-Pfade
    // bleiben unverändert, wenn der Modus aus ist (SendMessage verzweigt vorher).
    // =====================================================================================

    private void runAgent(String userText, int gen) {
        final Workspace ws = Workspace.forContext(this);   // gleiche Instanz wie FileExplorerActivity
        // Arbeits-Ordner = aktives Projekt (nur darin darf der Agent arbeiten); falls es geloescht wurde: abwählen
        try { ws.setActiveProject(prefs.getActiveProject()); }
        catch (Exception e) { ws.clearActiveProject(); prefs.setActiveProject(""); }
        AgentForegroundService.start(this, userText);
        // 🛡 Approval-Gate: Auto-Approve gilt nie für das eigene Spiegelprojekt.
        String activeProject = ws.getActiveProject();
        String mirrorProject = prefs.getRawPref("self_improvement_project");
        boolean selfMirror = activeProject != null && !activeProject.isEmpty()
                && activeProject.equals(mirrorProject);
        ToolRegistry.APPROVAL = (!prefs.isAgentAutoApprove() || selfMirror)
                ? buildApprovalHandler() : null;
                ToolRegistry.setCustomTools(com.fullaicontr.tools.CustomToolLoader.load(ws));   // Custom-Tools aus .fullaicontr/tools.json
        String mem = ContextInjector.combined(ws);   // AGENT.md + Skills (Projekt-Konventionen)
        boolean trivial = isTrivialInput(userText);   // "hi" & Co: keine Tools, direkte Antwort
        final AgentConfig cfg = (mem.isEmpty() ? AgentConfig.fromPrefs(prefs, null)
                : AgentConfig.fromPrefs(prefs, null).withSystemExtra(mem)).withAllowTools(!trivial);
        final long start = System.currentTimeMillis();
        // 💰 Budget-Zähler (persistiert sofort)
        budget = new BudgetManager(prefs.getBudgetState());
        // 💥 Lauf-State für Crash-Recovery ("running" = bei App-Kill gilt der Lauf als crashed)
        runningTask = userText;
        prefs.setAgentRunState(AgentRunState.toJson(userText,
                currentEntry != null ? currentEntry.provider : currentProvider,
                System.currentTimeMillis(), AgentRunState.STATUS_RUNNING,
                history.size(), prefs.getHistory()));
        // 🗂 Auto-Checkpoint vor dem Lauf (nur bei aktivem Projekt)
        if (ws.getActiveProject() != null) {
            try { new CheckpointManager(ws.getWorkspaceRoot()).snapshot(ws.getActiveProject(),
                    "auto-" + System.currentTimeMillis(), ws.getRoot()); }
            catch (Exception ignored) { }
        }

        // Clean-Vordergrund: nur Frage/Antwort/Code/Dateien – Tool-Karten bleiben über "🛠 Agent" abrufbar
        if (prefs.isCleanView()) runOnUiThread(() -> chatAdapter.setViewMode(ChatAdapter.VIEW_TEXT));

        // Datei-Snapshot vor dem Lauf (für 📁-Zusammenfassung im Vordergrund)
        final java.util.Map<String, Long> snapshot = new java.util.HashMap<>();
        for (File f : ws.listFiles(ws.getRoot(), true, 2000))
            if (f.isFile()) snapshot.put(ws.relPath(f), f.lastModified());

        // 📡 SUBAGENT-Streaming: was Subagenten tun/treiben wird live in ihre task-Karte gestreamt
        // (Sichtbar im "Subagenten"-Tab). Haupt-Antworten erscheinen NUR fertig nach Abschluss (Nutzerwunsch).
        // 📡 Antwort-Streaming (Nutzer bestätigt gewollt): Haupt-Antwort live im Chat, Subagent-Deltas in deren task-Karten
        final int[] liveIdx = {-1};
        final long[] lastNotify = {0};
        ApiClient.TEXT_CHUNK = chunk -> runIfAlive(() -> {
            if (stale(gen)) return;
            if (liveIdx[0] < 0) {
                chatAdapter.add(new ChatAdapter.DisplayMessage(ChatAdapter.TYPE_BOT, chunk, null, false));
                liveIdx[0] = chatAdapter.size() - 1;
            } else {
                ChatAdapter.DisplayMessage lm = chatAdapter.get(liveIdx[0]);
                if (lm != null) lm.text = (lm.text == null ? "" : lm.text) + chunk;
                long now = android.os.SystemClock.elapsedRealtime();
                if (now - lastNotify[0] >= 150) { lastNotify[0] = now; chatAdapter.notifyItemAt(liveIdx[0]); }   // Throttle 150 ms
            }
            if (prefs.getAutoScroll() && !prefs.isCleanView()) scrollToBottom();
        });
        // 🔍 Subagent-Deltas -> in die zugehörige task-Karte streamen (Subagenten-Tab)
        ApiClient.SUB_TEXT_CHUNK = delta -> runIfAlive(() -> {
            if (stale(gen)) return;
            int idx = chatAdapter.findLastRunningTool("task");
            if (idx >= 0) {
                ChatAdapter.DisplayMessage tm = chatAdapter.get(idx);
                tm.toolDetail = (tm.toolDetail == null ? "" : tm.toolDetail) + delta;
                if (tm.toolDetail.length() > 4000) tm.toolDetail = tm.toolDetail.substring(tm.toolDetail.length() - 4000);
                chatAdapter.notifyItemAt(idx);
            }
        });

        // UI-Listener für Tool-Karten (im Clean-View unsichtbar, über "🛠 Agent" einblendbar).
        // onDone/onError steuert hier NICHT das UI – das macht der Multi-Route-Runner am Ende.
        final AgentLoop.Listener uiListener = new AgentLoop.Listener() {
            @Override public void onToolCall(ToolCall c) {
                runOnUiThread(() -> {
                    if (stale(gen)) return;
                    dash.add(c.name, buildArgsSummary(c));
                    statusLine.setText("🤖 " + c.name + " " + buildArgsSummary(c));
                    chatAdapter.add(ChatAdapter.DisplayMessage.tool(c.name, buildArgsSummary(c)));
                    chatAdapter.setDashboard(dash.render());
                    if (liveIdx[0] >= 0) { chatAdapter.removeAt(liveIdx[0]); liveIdx[0] = -1; }   // Zwischentext der Iteration entfernen
                    if (prefs.getAutoScroll() && !prefs.isCleanView()) scrollToBottom();
                });
            }
            @Override public void onToolResult(ToolCall c, ToolResult r) {
                runOnUiThread(() -> {
                    if (stale(gen)) return;
                    int idx = chatAdapter.findLastRunningTool(c.name);
                    ChatAdapter.DisplayMessage tm;
                    if (idx >= 0) {
                        tm = chatAdapter.get(idx);
                    } else {
                        tm = ChatAdapter.DisplayMessage.tool(c.name, buildArgsSummary(c));
                        chatAdapter.add(tm);
                    }
                    tm.toolStatus = r.success ? 1 : 2;
                    tm.toolDetail = buildToolDetail(c, r);
                    tm.toolDiff = r.diff;
                    dash.complete(c.name, buildArgsSummary(c), r.success);
                    statusLine.setText("✓ " + c.name + " fertig");
                    chatAdapter.setDashboard(dash.render());
                    if (idx >= 0) chatAdapter.notifyItemAt(idx);   // FIX: items-Index -> sichtbare Position
                    if (prefs.getAutoScroll() && !prefs.isCleanView()) scrollToBottom();
                });
            }
            @Override public void onDone(String finalText, int toolCalls, int iterations) { /* Runner entscheidet */ }
            @Override public void onError(String msg) { /* Runner entscheidet */ }
        };

        currentThread = new Thread(() -> {
            // @-Mentions im Agent-Pfad (Worker-Thread, Datei-I/O blockiert nicht das UI)
            final String fUser = safeExpand(userText, ws);
            // ---- Multi-Route-Kandidaten: ∞-Modus = Modell-Pool (kein Dedupe), sonst Provider-Wechsel ----
            List<ModelCatalog.ModelEntry> cands;
            java.util.Set<String> testedOk = ProviderTester.parseOkMap(prefs.getTestResults())
                    .entrySet().stream().filter(Map.Entry::getValue)
                    .map(Map.Entry::getKey).collect(java.util.stream.Collectors.toSet());
            if (prefs.isStartFreeTested()) {
                // Nutzeranforderung: IMMER mit einem getesteten Gratis-Anbieter starten
                // (Pollinations → HF-Space → positiv getestete Free-Tier → Free-Tier)
                cands = AgentRoutes.testedFreeFirst(ModelCatalog.getAll(),
                        p -> !ApiClient.keyFor(p, prefs).isEmpty(), testedOk);
                if (prefs.isRouteUnlimited()) {
                    List<ModelCatalog.ModelEntry> pool = AgentRoutes.candidatesAll(null, ModelCatalog.getAll(),
                            p -> !ApiClient.keyFor(p, prefs).isEmpty());
                    // getestete Gratis-Modelle zuerst, dann Rest des Pools (dedupliziert)
                    List<ModelCatalog.ModelEntry> merged = new ArrayList<>(cands);
                    for (ModelCatalog.ModelEntry e : pool) if (!merged.contains(e)) merged.add(e);
                    cands = merged;
                }
            } else if (prefs.isAutoRoute()) {
                cands = (prefs.isRouteUnlimited()
                        ? AgentRoutes.candidatesAll(currentEntry, ModelCatalog.getAll(),
                                p -> !ApiClient.keyFor(p, prefs).isEmpty())
                        : AgentRoutes.candidates(currentEntry, ModelCatalog.getAll(),
                                p -> !ApiClient.keyFor(p, prefs).isEmpty()));
            } else {
                cands = new ArrayList<>(Collections.singletonList(currentEntry));
            }
            if (cands.isEmpty()) cands = new ArrayList<>(Collections.singletonList(currentEntry));   // kein Kandidat: Nutzer-Wahl (auch null-Wert erträglich)
            // ROADMAP K5: Qualitäts-informiertes Routing – sobald Daumen-Bewertungen vorliegen,
            // Provider mit Score (👍 minus 👎) vorne; Metrik-Kette: Score desc, dann Original-Reihenfolge.
            java.util.Map<String, Integer> qScores = new QualityTracker(prefs.getQualityState()).scores();
            if (!qScores.isEmpty()) cands = AgentRoutes.reorderByQuality(cands, qScores);
            final List<ModelCatalog.ModelEntry> routes = cands;
            int maxRounds = prefs.isRouteUnlimited() ? Integer.MAX_VALUE : 3;

            String finalText = null, failLog = "";
            Engine winEngine = null;
            ModelCatalog.ModelEntry winner = null;
            int winTools = 0, winIters = 0;
            boolean cooldownDone = false;   // Cooldown-Route (z.B. Pollinations 45 s) max. 1x pro Lauf
            boolean refusalSeen = false;    // 🚫 Inhalts-Ablehnung trat auf → Runden-Neustart sortiert ungefilterte zuerst

            outer:
            for (int round = 1; round <= maxRounds; round++) {
                for (int i = 0; i < cands.size(); i++) {
                    ModelCatalog.ModelEntry c = cands.get(i);
                    if (AgentLoop.CANCELLED || gen != currentRequestGen) return;   // Stop wurde bereits im UI bedient
                    // LocalLLM nur anlaufen lassen, wenn der llama.cpp-Server auch läuft
                    if ("LocalLLM".equals(c.provider) && !ApiClient.isLocalLlmUp()) { failLog += "LocalLLM: Server aus · "; continue; }
                    // 💰 Billig-Modus + Budget-Limit pro Provider/Tag
                    if (prefs.isBudgetFreeOnly() && !c.free) continue;
                    if (!budget.allows(c.provider, prefs.getBudgetMaxPerProvider())) {
                        final String hint = "Budget: " + c.provider + " erschöpft (" + budget.count(c.provider)
                                + "/" + prefs.getBudgetMaxPerProvider() + " heute) – Route übersprungen";
                        runIfAlive(() -> { if (!stale(gen)) addSystemMessage(hint); });
                        continue;
                    }
                    budget.record(c.provider);
                    prefs.setBudgetState(budget.toJson());
                    final String status = "♻️ Route " + (i + 1) + "/" + routes.size() + " · " + c.provider + " (Runde " + round + ")";
                    runIfAlive(() -> { if (!stale(gen)) { statusLine.setText(status); if (!prefs.isCleanView()) addSystemMessage(status); } });
                    // Recorder: Ergebnis des Sub-Loops fangen, UI nicht doppelt bedienen
                    final String[] res = {null};
                    final int[] resTools = {0}, resIters = {0};
                    AgentLoop.Listener recorder = new AgentLoop.Listener() {
                        @Override public void onToolCall(ToolCall c2) { uiListener.onToolCall(c2); }
                        @Override public void onToolResult(ToolCall c2, ToolResult r2) { uiListener.onToolResult(c2, r2); }
                        @Override public void onDone(String t, int tc, int it) { res[0] = t; resTools[0] = tc; resIters[0] = it; }
                        @Override public void onError(String m) { res[0] = "__ERR__" + m; }
                    };
                    Engine candEngine = ApiClient.engineFor(c, prefs);
                    try {
                        new AgentLoop(candEngine, ws, cfg, prefs, c, recorder)
                                .run(new ArrayList<>(history.subList(0, Math.max(0, history.size() - 1))), fUser);
                    } catch (Exception e) {
                        res[0] = "__ERR__" + (e.getMessage() == null ? e.toString() : e.getMessage());
                    }
                    String r = res[0] == null ? "__ERR__keine Antwort" : res[0];
                    if (AgentLoop.CANCELLED || gen != currentRequestGen) return;

                    if (r.startsWith("__ERR__")) {
                        String err = r.length() > 7 ? r.substring(7) : "unbekannt";
                        failLog += c.provider + ": " + cut60(err) + " · ";
                        // Quota/429 auch im Fehlerfall -> IP wechseln, bevor der nächste Kandidat kommt
                        if (IpRotator.isQuotaSignal(err)) ApiClient.rotateIp(prefs);
                        // Grund sichtbar (auch Clean-View): Warum die Route sprang
                        final String why = "⚠️ Route " + c.provider + ": " + cut60(err);
                        runIfAlive(() -> { if (!stale(gen)) { statusLine.setText(why); if (!prefs.isCleanView()) addSystemMessage(why); } });
                        continue;
                    }
                    // 🚫 Refusal-Bypass: Modell verweigert aus Inhaltsgründen -> sofort zum nächsten
                    // UNGEFILTERTEN Anbieter (Nutzeranforderung: Anfragen werden nicht abgelehnt)
                    if (prefs.isRefusalBypass() && RefusalDetector.isRefusal(r)) {
                        failLog += c.provider + ": Inhalts-Ablehnung · ";
                        int jump = -1;
                        for (int j = i + 1; j < cands.size(); j++)
                            if ("Uncensored".equalsIgnoreCase(cands.get(j).category)) { jump = j; break; }
                        if (jump >= 0) i = jump - 1;   // continue -> springt direkt dorthin
                        else refusalSeen = true;       // keine uncensored mehr in dieser Runde -> Runden-Reset sortiert um
                        final String whyR = "🚫 " + c.provider + " verweigert (Inhalte) → wechsle zu ungefiltertem Anbieter";
                        runIfAlive(() -> { if (!stale(gen)) { statusLine.setText(whyR); if (!prefs.isCleanView()) addSystemMessage(whyR); } });
                        continue;
                    }
                    if (IpRotator.isQuotaSignal(r)) {
                        failLog += c.provider + ": limitiert · ";
                        String d = ApiClient.rotateIp(prefs);
                        // 🔍 Token-Diagnose: Wurde der hinterlegte Key gesendet? (HF FREE-Token hat trotzdem kleines ZeroGPU-Kontingent)
                        boolean hasTok = !ApiClient.keyFor(c.provider, prefs).isEmpty();
                        final String whyQ = "🚦 " + c.provider + " limitiert" + (hasTok ? " (MIT Token — Free-Token hat trotzdem kleines Kontingent; Pro-Token nötig)" : " (OHNE Token — Token hinterlegen!)")
                                + " → nächste Route" + (d != null ? " · IP: " + d : "");
                        runIfAlive(() -> { if (!stale(gen)) { statusLine.setText(whyQ); if (!prefs.isCleanView()) addSystemMessage(whyQ); } });
                        // Cooldown-Route: Server nennt Wartezeit (z.B. Pollinations "wait 41 seconds",
                        // "every 45 seconds") -> kurz pausieren und GLEICHE Route erneut (∞ ohne Wechsel)
                        int waitS = IpRotator.waitSeconds(r);
                        if (!cooldownDone && waitS > 0 && !AgentLoop.CANCELLED) {
                            cooldownDone = true;
                            final int secs = Math.min(waitS, 120);
                            runOnUiThread(() -> { if (!stale(gen)) addSystemMessage("⏳ " + c.provider + " limitiert – Cooldown " + secs + " s, dann gleiche Route erneut"); });
                            for (int s = 0; s < secs * 2 && !AgentLoop.CANCELLED && gen == currentRequestGen; s++) {
                                try { Thread.sleep(500); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); break outer; }
                            }
                            runOnUiThread(() -> { if (!stale(gen)) removeLastSystemMessage(); });
                            i--;
                        }
                        continue;
                    }
                    winner = c; finalText = r; winTools = resTools[0]; winIters = resIters[0];
                    winEngine = candEngine;   // 🔍 Reviewer-Gate nutzt die Gewinner-Engine
                    break outer;
                }
                // Runde erschöpft: im ∞-Modus pausieren und erneut (Stop bricht ab)
                if (refusalSeen && round < maxRounds) {
                    cands = AgentRoutes.prioritizeUncensored(cands);
                    final int nextRound = round + 1;
                    runIfAlive(() -> { if (!stale(gen)) statusLine.setText("🚫 Inhalts-Ablehnungen — ungefilterte Anbieter zuerst (Runde " + nextRound + ")"); });
                }
                if (round < maxRounds && prefs.isRouteUnlimited() && !AgentLoop.CANCELLED) {
                    final String wait = "♻️ Alle " + routes.size() + " Routen limitiert – warte 15 s, dann Runde " + (round + 1) + " (∞-Modus · IP-Wechsel aktiv · Stop beendet)";
                    runOnUiThread(() -> { if (!stale(gen)) { removeLastSystemMessage(); addSystemMessage(wait); } });
                    for (int s = 0; s < 30 && !AgentLoop.CANCELLED && gen == currentRequestGen; s++) {
                        try { Thread.sleep(500); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); break outer; }
                    }
                }
            }

            final String fFailLog = failLog;
            final ModelCatalog.ModelEntry fWinner = winner;
            final Engine fWinEngine = winEngine;
            final String fFinal = finalText;
            // 🔍 Reviewer-Gate: finale Antwort muss von der reviewer-Rolle freigegeben werden (max. 2 Runden Feedback)
            if (prefs.isReviewerGate() && fFinal != null && fWinEngine != null && !AgentLoop.CANCELLED) {
                for (int rr = 1; rr <= 2; rr++) {
                    final String roundHint = "🔍 Review-Runde " + rr + "/2 …";
                    runIfAlive(() -> { if (!stale(gen)) { statusLine.setText(roundHint); if (!prefs.isCleanView()) addSystemMessage(roundHint); } });
                    ToolResult rev = SubagentManager.runReview(fFinal, fWinEngine, fWinner, cfg, prefs, ws);
                    if (rev.success) break;
                    runIfAlive(() -> { if (!stale(gen)) addSystemMessage("❌ Review abgelehnt (Runde " + rr + "/2): "
                            + (rev.output.length() > 600 ? rev.output.substring(0, 600) + "…" : rev.output)
                            + "\n↳ 'Weiter' schreiben, damit der Agent die Befunde behebt."); });
                    break;   // 1 Feedback-Runde: Ablehnung wird sichtbar, Nutzer steuert weiter (kein ∞-Review-Loop)
                }
            }

            final int fTools = winTools, fIters = winIters;
            runOnUiThread(() -> {
                if (stale(gen)) return;
                removeLastSystemMessage();
                long ms = System.currentTimeMillis() - start;
                if (fFinal == null) {
                    String msg = "❌ " + (prefs.isRouteUnlimited() ? "∞-Modus abgebrochen – " : "")
                            + "keine Route erfolgreich (" + routes.size() + " Provider × " + maxRounds + " Runde(n))"
                            + (fFailLog.isEmpty() ? "" : "\n" + fFailLog)
                            + "\n🌐 Tipp: Tor/Orbot starten oder eigene Rotations-Proxys in ⚙️ Einstellungen hinterlegen";
                    addMessage(msg, false, null);
                    history.add(new ChatMessage(ChatMessage.TYPE_ASSISTANT, msg, true));
                    finishProcessingUI();
                    saveHistory();
                    return;
                }
                String meta = (prefs.isAutoRoute() ? "♻️ " : "Agent · ")
                        + fWinner.provider + " · " + fTools + " Tools · " + fIters + " Iterationen · "
                        + String.format(java.util.Locale.GERMAN, "%.1fs", ms / 1000.0);
                if (prefs.getShowTimestamps()) meta += " · " + timeFormat.format(new Date());
                if (fFinal.contains("(Maximale Iterationen erreicht")) meta += " · unvollständig – 'Weiter' schreiben";
                if (liveIdx[0] >= 0) { chatAdapter.removeAt(liveIdx[0]); liveIdx[0] = -1; }
                // 🔒 Secret-Redaction: Keys nie in Agent-Antwort/Verlauf/TTS (Modell könnte User-Keys echoen).
                // Auto-Dateien bekommen das ORIGINAL – Dateiinhalte werden nicht maskiert/verfälscht.
                String safeFinal = SecretRedactor.redact(fFinal, SecretRedactor.secrets(prefs));
                addMessage(safeFinal, false, meta);
                history.add(new ChatMessage(ChatMessage.TYPE_ASSISTANT, safeFinal, false));
                if (prefs.isTts()) tts.speak(safeFinal);   // 🔊 Agent-Finaltext vorlesen (Cap 5000 im TtsManager)

                // ---- Auto-Dateien: modell-/provider-unabhängig aus dem Antwort-Text ----
                applyAutoFiles(ws, fFinal, snapshot);

                // ---- 🤖 Auto-Push (Opt-in, Prefs): nach erfolgreichem Agent-Lauf ins verknüpfte GitHub-Repo ----
                if (prefs.isGitHubAutoPush()) autoPushAfterRun(ws, userText);

                finishProcessingUI();
                saveHistory();
            });
        });
        currentThread.start();
    }

    /**
     * Auto-Dateien (DESIGN.md-Erweiterung): erkannte Datei-Marker der Antwort im Arbeits-Root
     * anlegen – modell-/provider-unabhängig. Wenn kein Projekt gewählt ist: VOR der Erstellung
     * nach Projektnamen fragen und das Projekt anlegen. Zusammenfassung als System-Message.
     */
    /**
     * 🤖 Auto-Push (Opt-in): nach einem erfolgreichen Agent-Lauf das aktive Projekt als EINEN
     * Commit ins verknüpfte GitHub-Repo pushen. Still bei fehlenden Voraussetzungen (Token/
     * Projekt/Verknüpfung – sonst würde jeder Lauf ohne GitHub-Setup eine Meldung produzieren)
     * und bei „synchron“ (nichts zu tun); Erfolg und echte Push-Fehler werden als System-
     * Nachricht sichtbar. Läuft im Hintergrund-Thread (Netzwerk).
     */
    private void autoPushAfterRun(Workspace ws, String userText) {
        final String project = ws == null ? "" : ws.getActiveProject();
        final String link = project.isEmpty() ? "" : prefs.getGitHubRepo(project);
        if (GitHubTools.precheck(prefs.getGitHubToken(), project, link) != null) return;   // still
        final Workspace fWs = ws;
        final String msg = GitHubTools.autoPushMessage(userText);
        new Thread(() -> {
            ToolResult r = GitHubTools.push(fWs, prefs, msg);
            runOnUiThread(() -> {
                if (r == null) return;
                if (r.success) {
                    if (!r.output.contains("synchron")) addSystemMessage("📤 Auto-Push: " + r.output);
                } else {
                    addSystemMessage("📤 Auto-Push fehlgeschlagen: " + r.output);
                }
            });
        }, "gh-autopush").start();
    }

    private void applyAutoFiles(Workspace ws, String answer, java.util.Map<String, Long> snapshot) {
        if (!AutoApply.hasFileWrites(answer)) return;
        if (ws.getActiveProject() == null) {
            // VOR Datei-Erstellung nach Projektnamen fragen und Projekt anlegen
            final Workspace fWs = ws;
            EditText input = new EditText(this);
            input.setHint("z.B. Meine App");
            new AlertDialog.Builder(this)
                    .setTitle("🗂️ Projekt für Datei-Erstellung")
                    .setMessage("Die Antwort enthält Dateien, aber es ist kein Projekt gewählt. Unter welchem Projekt soll gearbeitet werden? (Ordner: workspace/projects/<Name>)")
                    .setView(input)
                    .setPositiveButton("Anlegen & Dateien erstellen", (d, w) -> {
                        try {
                            String name = Workspace.normalizeProjectName(input.getText().toString());
                            try { fWs.createProject(name); } catch (IllegalStateException already) { /* existiert: aktivieren reicht */ }
                            fWs.setActiveProject(name);
                            prefs.setActiveProject(name);
                            AutoApply.Applied applied = AutoApply.applyAll(fWs, answer);
                            summarizeAutoFiles(fWs, applied, snapshot);
                        } catch (Exception e) {
                            Toast.makeText(this, "❌ Projekt/Dateien: " + e.getMessage(), Toast.LENGTH_LONG).show();
                        }
                    })
                    .setNeutralButton("Nur Text anzeigen", null)
                    .setNegativeButton("Abbrechen", null)
                    .show();
            return;
        }
        AutoApply.Applied applied = AutoApply.applyAll(ws, answer);
        summarizeAutoFiles(ws, applied, snapshot);
    }

    /** Vordergrund-Zusammenfassung: 📁 angelegte Dateien + geänderte/neue Dateien gegenüber dem Snapshot. */
    private void summarizeAutoFiles(Workspace ws, AutoApply.Applied applied, java.util.Map<String, Long> snapshot) {
        StringBuilder sb = new StringBuilder();
        if (!applied.isEmpty()) sb.append(applied.summary());
        // Geänderte/neue Dateien gegenüber dem Snapshot (auch via Agent-Tools geschrieben)
        List<String> changed = new ArrayList<>();
        for (File f : ws.listFiles(ws.getRoot(), true, 2000)) {
            if (!f.isFile()) continue;
            String rel = ws.relPath(f);
            Long old = snapshot.get(rel);
            if (old == null || old != f.lastModified()) changed.add(rel);
        }
        if (!changed.isEmpty()) {
            if (sb.length() > 0) sb.append('\n');
            sb.append("📁 Arbeits-Ordner ").append(ws.getActiveProject() == null ? "(Workspace)" : ws.getActiveProject())
                    .append(": ").append(changed.size()).append(" Datei(en) neu/geändert");
            for (int i = 0; i < changed.size() && i < 20; i++) sb.append(i == 0 ? ": " : ", ").append(changed.get(i));
            if (changed.size() > 20) sb.append(" … (+").append(changed.size() - 20).append(")");
        }
        if (sb.length() > 0) {
            addSystemMessage(sb.toString());
            if (prefs.getAutoScroll()) scrollToBottom();
        }
    }

    // ===================== Key-Sicherung (überlebt App-Deinstallation) =====================

    /** Sichern-JSON bauen: key_/url_/model_-Prefs + Custom-Provider + Persönlichkeiten. */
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
            loadPersonalities();
            refreshModels(currentFilter());
        } catch (Exception e) {
            Toast.makeText(this, "❌ Import fehlgeschlagen: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    /** Auto-Sync: gemerkte Sicherung bei jedem Hintergrundwechsel aktualisieren. */
    private void autoSyncBackup() {
        String b = prefs.getBackupUri();
        if (b == null || b.isEmpty()) return;
        try { writeBackupTo(Uri.parse(b)); } catch (Exception ignored) { }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (statusLine != null) updateStatusLine();
        chatAdapter.setFontSize(prefs.getFontSize());
        chatRecycler.setItemAnimator(prefs.getAnimations()
                ? new androidx.recyclerview.widget.DefaultItemAnimator() : null);
        if (copyButton != null) copyButton.setVisibility(prefs.getCopyButton() ? View.VISIBLE : View.GONE);
        refreshModels(currentFilter());
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (connectivityManager != null) {
            connectivityManager.registerDefaultNetworkCallback(networkCallback);
            networkAvailable = hasUsableNetwork();
            updateStatusLine();
        }
    }

    @Override
    protected void onStop() {
        if (connectivityManager != null) {
            connectivityManager.unregisterNetworkCallback(networkCallback);
        }
        super.onStop();
    }

    @Override
    protected void onPause() {
        super.onPause();
        autoSyncBackup();
    }

    @Override
    protected void onDestroy() {
        // FIX (Review): App-/Activity-Ende bricht den Lauf ab (statische Felder sonst Cross-Talk)
        currentRequestGen++;
        AgentLoop.CANCELLED = true;
        ApiClient.cancelActiveCall();
        AgentForegroundService.stop(this);   // falls Agent noch läuft: Notification + WakeLock sauber beenden
        tts.shutdown();   // 🔊 Sprachausgabe sauber freigeben
        super.onDestroy();
    }

    /** 🔍 Diff-Review-Drawer (Badge-Klick): letzter Auto-Checkpoint vs. aktuell, Restore pro Datei. */
    private void showDiffDrawer() {
        Workspace ws = Workspace.forContext(this);
        String project = ws.getActiveProject();
        if (project == null || ws.getActiveProject() == null) { Toast.makeText(this, "Kein Projekt aktiv", Toast.LENGTH_SHORT).show(); return; }
        // letzter Auto-Checkpoint finden
        CheckpointManager cm = new CheckpointManager(ws.getWorkspaceRoot());
        java.util.List<String> ids = cm.listCheckpoints(project);
        String latest = null;
        for (String id : ids) if (id.startsWith("auto-")) { latest = id; break; }
        if (latest == null && !ids.isEmpty()) latest = ids.get(0);
        if (latest == null) { Toast.makeText(this, "Keine Checkpoints vorhanden", Toast.LENGTH_SHORT).show(); return; }
        java.io.File cpDir = new java.io.File(new java.io.File(
                new java.io.File(ws.getWorkspaceRoot(), CheckpointManager.CHECKPOINTS_DIR), project), latest);
        java.util.List<DiffDrawer.FileChange> changes =
                DiffDrawer.compareWithCheckpoint(cpDir, ws.getRoot(), 0);
        final String cpId = latest;
        TextView tv = new TextView(this);
        tv.setText("Checkpoint: " + cpId + "\n" + DiffDrawer.summary(changes));
        tv.setTextSize(11); tv.setTypeface(android.graphics.Typeface.MONOSPACE);
        tv.setPadding(dp(12), dp(12), dp(12), dp(12));
        android.widget.LinearLayout body = new android.widget.LinearLayout(this);
        body.setOrientation(android.widget.LinearLayout.VERTICAL);
        body.addView(tv);
        // A5-Vervollständigung: pro geänderter/entfernter Datei ein Einzel-Restore-Button
        for (DiffDrawer.FileChange fc : changes) {
            if (DiffDrawer.KIND_ADDED.equals(fc.kind)) continue;   // neu = nichts zu restaurieren
            android.widget.LinearLayout row = new android.widget.LinearLayout(this);
            row.setOrientation(android.widget.LinearLayout.HORIZONTAL);
            row.setPadding(dp(12), dp(2), dp(12), dp(2));
            android.widget.TextView name = new android.widget.TextView(this);
            name.setText((DiffDrawer.KIND_CHANGED.equals(fc.kind) ? "↺ " : "♻ ") + fc.relPath);
            name.setTextSize(12);
            android.widget.LinearLayout.LayoutParams nlp = new android.widget.LinearLayout.LayoutParams(
                    0, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            name.setLayoutParams(nlp);
            row.addView(name);
            android.widget.Button rb = new android.widget.Button(this);
            rb.setText("Datei zurücksetzen");
            rb.setTextSize(11);
            rb.setOnClickListener(v -> new AlertDialog.Builder(this)
                    .setTitle("Datei zurücksetzen")
                    .setMessage("\"" + fc.relPath + "\" auf den Stand von \"" + cpId + "\" setzen?")
                    .setPositiveButton("Ja", (d, w) -> new Thread(() -> {
                        try {
                            cm.restoreFile(project, cpId, fc.relPath, ws.getRoot());
                            runIfAlive(() -> Toast.makeText(this, "✅ Wiederhergestellt: " + fc.relPath, Toast.LENGTH_SHORT).show());
                        } catch (Exception ex) {
                            runIfAlive(() -> Toast.makeText(this, "❌ " + ex.getMessage(), Toast.LENGTH_LONG).show());
                        }
                    }).start())
                    .setNegativeButton("Abbrechen", null).show());
            row.addView(rb);
            body.addView(row);
        }
        android.widget.Button restoreAll = new android.widget.Button(this);
        restoreAll.setText("Alles auf Checkpoint zurücksetzen");
        restoreAll.setOnClickListener(v -> {
            new AlertDialog.Builder(this)
                    .setTitle("Restore bestätigen")
                    .setMessage("Alle Dateien auf Checkpoint \"" + cpId + "\" zurücksetzen?")
                    .setPositiveButton("Restore", (d, w) -> {
                        new Thread(() -> {
                            try {
                                CheckpointManager.Stats st = cm.restore(project, cpId, ws.getRoot());
                                runIfAlive(() -> Toast.makeText(this, "Restore: " + st.summary(), Toast.LENGTH_LONG).show());
                            } catch (Exception ex) {
                                runIfAlive(() -> Toast.makeText(this, "Restore fehlgeschlagen: " + ex.getMessage(), Toast.LENGTH_LONG).show());
                            }
                        }).start();
                    })
                    .setNegativeButton("Abbrechen", null).show();
        });
        body.addView(restoreAll);
        com.google.android.material.bottomsheet.BottomSheetDialog bs =
                new com.google.android.material.bottomsheet.BottomSheetDialog(this);
        bs.setContentView(body);
        runIfAlive(bs::show);
    }

    /** Diff-Badge im Status-Header: Anzahl geänderter Dateien vs. letztem Snapshot. */
    private void updateDiffBadge() {
        if (diffBadge == null) return;
        Workspace ws = Workspace.forContext(this);
        String project = ws.getActiveProject();
        CheckpointManager cm = new CheckpointManager(ws.getWorkspaceRoot());
        java.util.List<String> ids = project == null ? java.util.Collections.emptyList() : cm.listCheckpoints(project);
        if (ids.isEmpty()) { diffBadge.setVisibility(android.view.View.GONE); return; }
        String latest = null;
        for (String id : ids) if (id.startsWith("auto-")) { latest = id; break; }
        if (latest == null) latest = ids.get(0);
        java.io.File cpDir = new java.io.File(new java.io.File(
                new java.io.File(ws.getWorkspaceRoot(), CheckpointManager.CHECKPOINTS_DIR), project), latest);
        int n = DiffDrawer.compareWithCheckpoint(cpDir, ws.getRoot(), 0).size();
        if (n == 0) { diffBadge.setVisibility(android.view.View.GONE); return; }
        diffBadge.setVisibility(android.view.View.VISIBLE);
        diffBadge.setText("🔍 " + n + " geänderte Dateien");
        diffBadge.setContentDescription(n + " geänderte Dateien anzeigen");
    }

    /** 📊 Statistik-Panel: Budget heute + Verlauf-Nutzung (StatsPanel, ROADMAP K10/K15). */
    private void showStatsDialog() {
        BudgetManager bm = new BudgetManager(prefs.getBudgetState());
        String text = StatsPanel.combinedPanel(bm, prefs.getBudgetMaxPerProvider(), prefs.isBudgetFreeOnly(), history)
                + "\n" + StatsPanel.qualitySummary(qualityTracker);
        runIfAlive(() -> new AlertDialog.Builder(this)
                .setTitle("📊 Statistik")
                .setMessage(text)
                .setPositiveButton("OK", null)
                .show());
    }

    /** 🔍 Diff-Zentralansicht: alle Datei-Diffs der Tool-Karten im Verlauf gesammelt. */
    private void showDiffsDialog() {
        StringBuilder sb = new StringBuilder();
        int count = 0;
        for (ChatAdapter.DisplayMessage m : chatAdapter.snapshotItems()) {
            if (m.type == ChatAdapter.TYPE_TOOL && m.toolDiff != null && !m.toolDiff.isEmpty()) {
                count++;
                if (sb.length() > 0) sb.append("\n\n─────\n\n");
                sb.append("🛠 ").append(m.toolName == null ? "?" : m.toolName)
                  .append("  ").append(m.toolArgsSummary == null ? "" : m.toolArgsSummary)
                  .append("\n").append(m.toolDiff);
                if (sb.length() > 40_000) { sb.append("\n… (gekürzt)"); break; }
            }
        }
        if (count == 0) { Toast.makeText(this, "Keine Datei-Diffs im Verlauf", Toast.LENGTH_SHORT).show(); return; }
        final int fCount = count; final String fText = sb.toString();
        runIfAlive(() -> {
            TextView tv = new TextView(this);
            tv.setText(fText); tv.setTextSize(11); tv.setTypeface(android.graphics.Typeface.MONOSPACE);
            tv.setPadding(dp(12), dp(12), dp(12), dp(12));
            ScrollView s = new ScrollView(this); s.addView(tv);
            new AlertDialog.Builder(this)
                    .setTitle("Diffs (" + fCount + ")")
                    .setView(s)
                    .setPositiveButton("OK", null)
                    .show();
        });
    }

    /** 🛡 Approval-Handler: UI-Dialog pro Schreib-Operation; Worker-Thread blockiert (max. 90 s → ablehnen). */
    private ApprovalHandler buildApprovalHandler() {
        return (toolName, summary) -> {
            final java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
            final boolean[] ok = {false};
            runOnUiThread(() -> {
                // FIX (Review): Dialog nur an lebender Activity zeigen (sonst BadTokenException-Crash)
                if (isDestroyed() || isFinishing()) { latch.countDown(); return; }
                try {
                    new AlertDialog.Builder(this)
                            .setTitle("🛡 Freigabe erforderlich")
                            .setMessage("Der Agent möchte ausführen: " + toolName + "\n\n" + summary)
                            .setPositiveButton("✅ Erlauben", (d, w) -> { ok[0] = true; latch.countDown(); })
                            .setNegativeButton("❌ Ablehnen", (d, w) -> latch.countDown())
                            .setOnCancelListener(d -> latch.countDown())
                            .show();
                } catch (Exception e) { latch.countDown(); }
            });
            try { latch.await(90, java.util.concurrent.TimeUnit.SECONDS); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            return ok[0];
        };
    }

    /** Remote-Katalog-Refresh: Overrides von URL laden (Netz-IO im Thread). */
    private void refreshRemoteCatalog() {
        String url = prefs.getCatalogUrl();
        if (url.isEmpty()) { Toast.makeText(this, "Erst Katalog-URL in Einstellungen setzen", Toast.LENGTH_LONG).show(); return; }
        Toast.makeText(this, "Lade Remote-Katalog …", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            try {
                int n = CatalogRemote.applyFromUrl(url);
                prefs.setRawPref("catalog_remote_mirror", CatalogRemote.toJsonForSave(ModelCatalog.getRemoteOverrides()));
                runIfAlive(() -> { refreshModels(currentFilter()); Toast.makeText(this, "Katalog aktualisiert (" + n + " Overrides)", Toast.LENGTH_LONG).show(); });
            } catch (Exception ex) {
                runIfAlive(() -> Toast.makeText(this, "Katalog-Refresh: " + ex.getMessage(), Toast.LENGTH_LONG).show());
            }
        }, "catalog-refresh").start();
    }

    private void refreshProxyCatalog(EditText target, Button button) {
        button.setEnabled(false);
        Toast.makeText(this, "Lade 100 oeffentliche, nicht vertrauenswürdige Proxies …", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            try {
                List<String> entries = ProxyCatalog.fetch();
                if (entries.isEmpty()) throw new IllegalStateException("Keine gültigen Proxy-Einträge gefunden");
                String csv = ProxyCatalog.toCsv(entries);
                runIfAlive(() -> {
                    target.setText(csv);
                    prefs.setRotateProxies(csv);
                    button.setEnabled(true);
                    Toast.makeText(this, entries.size() + " Proxies geladen – vor Nutzung prüfen", Toast.LENGTH_LONG).show();
                });
            } catch (Exception ex) {
                runIfAlive(() -> {
                    button.setEnabled(true);
                    Toast.makeText(this, "Proxy-Refresh: " + ex.getMessage(), Toast.LENGTH_LONG).show();
                });
            }
        }, "proxy-catalog-refresh").start();
    }

    /** ⋮-Menü einer Bot-Nachricht: Kopieren / Teilen / Bewerten / Löschen. */
    private void showMessageMenu(int itemIdx) {
        ChatAdapter.DisplayMessage msg = chatAdapter.get(itemIdx);
        String text = msg.text == null ? "" : msg.text;
        android.widget.PopupMenu pm = new android.widget.PopupMenu(this, findViewById(R.id.chatRecycler));
        pm.getMenu().add("📋 Kopieren").setOnMenuItemClickListener(x -> { copyText(text); return true; });
        pm.getMenu().add("📤 Teilen").setOnMenuItemClickListener(x -> {
            startActivity(new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text));
            return true; });
        pm.getMenu().add("👍 Gut bewerten").setOnMenuItemClickListener(x -> { rateCurrent(true); return true; });
        pm.getMenu().add("👎 Schlecht bewerten").setOnMenuItemClickListener(x -> { rateCurrent(false); return true; });
        pm.getMenu().add("🗑 Löschen").setOnMenuItemClickListener(x -> { chatAdapter.removeAt(itemIdx); return true; });
        runIfAlive(pm::show);
    }

    private void copyText(String text) {
        android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(android.content.Context.CLIPBOARD_SERVICE);
        if (cm != null) cm.setPrimaryClip(android.content.ClipData.newPlainText("FullAiContr", text));
        Toast.makeText(this, "Kopiert", Toast.LENGTH_SHORT).show();
    }

    private void rateCurrent(boolean good) {
        qualityTracker.record(currentProvider, good);
        prefs.setQualityState(qualityTracker.toJson());
        Toast.makeText(this, good ? "Gut bewertet" : "Schlecht bewertet", Toast.LENGTH_SHORT).show();
    }

    /** 💬 Konversationen öffnen + Session-Wechsel laden. */
    private androidx.activity.result.ActivityResultLauncher<String> chatsLauncher;
    private void openChats() {
        if (isProcessing.get()) { Toast.makeText(this, "Bitte erst Stoppen", Toast.LENGTH_SHORT).show(); return; }
        saveHistory();
        chatsLauncher.launch("");
    }

    /** Lädt die aktive Session-Historie in den Adapter (Session-Wechsel). */
    private void loadActiveSession() {
        sessions = new ChatSessions(prefs.getChatSessions());
        String id = sessions.activeId();
        chatAdapter.clear();
        if (!id.isEmpty()) {
            ChatSessions.Session s = sessions.get(id);
            if (s != null) {
                history = new ArrayList<>();
                try {
                    JSONArray arr = new JSONArray(s.historyJson);
                    for (int i2 = 0; i2 < arr.length(); i2++) {
                        JSONObject o = arr.getJSONObject(i2);
                        ChatMessage cm2 = new ChatMessage(o.optInt("type", 0), o.optString("text", ""), o.optBoolean("isError", false));
                        cm2.timestamp = new Date(o.optLong("timestamp", System.currentTimeMillis()));
                        history.add(cm2);
                    }
                } catch (Exception ignored) { }
                for (ChatMessage cm2 : history) {
                    if (cm2.type == ChatMessage.TYPE_USER) chatAdapter.add(new ChatAdapter.DisplayMessage(ChatAdapter.TYPE_USER, cm2.text, null, false));
                    else if (cm2.type == ChatMessage.TYPE_ASSISTANT) chatAdapter.add(new ChatAdapter.DisplayMessage(ChatAdapter.TYPE_BOT, cm2.text, null, cm2.isError));
                }
            }
        }
        updateStatusLine();
    }

    /** Kompakter Status: Projekt · Modell (ROADMAP K10: Status in einer Zeile). */
    private void updateStatusLine() {
        if (statusLine == null) return;
        String proj = prefs.getActiveProject();
        String model = currentEntry != null ? currentEntry.modelId : currentProvider;
        String network = networkAvailable ? "● Online" : "○ Offline";
        statusLine.setText(network + "  ·  📁 " + (proj == null || proj.isEmpty() ? "kein Projekt" : proj)
                + "  ·  🤖 " + model);
        statusLine.setContentDescription((networkAvailable ? "Netzwerk verfügbar" : "Keine Netzwerkverbindung")
                + ", Projekt " + (proj == null || proj.isEmpty() ? "nicht ausgewählt" : proj)
                + ", Modell " + model);
    }

    private void updateComposerState() {
        if (sendButton == null) return;
        boolean hasText = inputText != null && inputText.getText() != null
                && inputText.getText().toString().trim().length() > 0;
        boolean canSend = hasText && !isProcessing.get();
        sendButton.setEnabled(canSend);
        sendButton.setAlpha(canSend ? 1f : 0.45f);
    }

    private void updateAttachmentChip() {
        if (attachmentChip == null) return;
        boolean attached = pendingImageBase64 != null;
        attachmentChip.setVisibility(attached ? View.VISIBLE : View.GONE);
        attachmentChip.setContentDescription(attached
                ? "Bild angehängt. Tippen, um das Bild zu entfernen."
                : "Kein Bild angehängt");
    }

    private void setRequestProgress(boolean visible, String label) {
        if (requestProgressRow == null) return;
        requestProgressRow.setVisibility(visible ? View.VISIBLE : View.GONE);
        if (requestProgressText != null && label != null) {
            requestProgressText.setText(label);
            requestProgressText.setContentDescription(label);
        }
    }

    private void updateScrollFab(View fab) {
        if (fab == null || chatRecycler == null || chatRecycler.getAdapter() == null) return;
        int range = chatRecycler.computeVerticalScrollRange();
        int extent = chatRecycler.computeVerticalScrollExtent();
        int offset = chatRecycler.computeVerticalScrollOffset();
        boolean awayFromBottom = range > extent && range - (offset + extent) > dp(96);
        fab.setVisibility(awayFromBottom ? View.VISIBLE : View.GONE);
    }

    /** Vorschlags-Chips nur anzeigen, wenn der Chat leer ist. */
    private void updateSuggestions() {
        if (suggestionRow == null) return;
        suggestionRow.setVisibility(chatAdapter.getItemCount() == 0 ? android.view.View.VISIBLE : android.view.View.GONE);
    }

    /**
     * Triviale Eingabe (Begrüßung/Kurzfrage): der Agent bekommt KEINE Tools und antwortet
     * direkt — kein get_workspace_tree, kein planner-Subagent (Nutzerbefund bei "hi").
     */
    static boolean isTrivialInput(String text) {
        if (text == null) return true;
        String t = text.trim();
        if (t.isEmpty() || t.length() > 24) return false;
        String low = t.toLowerCase(java.util.Locale.ROOT);
        // Workspace-/Aufgaben-Signale verhindern Trivial-Einstufung
        if (low.contains("/") || low.contains(".java") || low.contains(".md") || low.contains(".py")
                || low.contains(".kt") || low.contains(".txt") || low.contains(".json")) return false;
        String[] taskWords = {"erstell", "schreib", "mache", "mach ", "fixe", "reparier", "lese", "prüf",
                "teste", "refactor", "implementier", "lösch", "lösche", "ändere", "baue", "debugg",
                "suche", "füge hinzu", "entferne", "benenne", "refaktorier", "erstelle", "generier"};
        for (String w : taskWords) if (low.contains(w)) return false;
        return true;   // kurze Eingabe ohne Aufgaben-Signal → reine Antwort
    }

    private void finishProcessingUI() {
        AgentForegroundService.stop(this);
        ToolRegistry.APPROVAL = null;   // Lauf fertig: Foreground-Notification + WakeLock beenden
        ApiClient.TEXT_CHUNK = null;
        prefs.setAgentRunState(AgentRunState.toJson(runningTask == null ? "" : runningTask,
                currentEntry != null ? currentEntry.provider : currentProvider,
                System.currentTimeMillis(), AgentRunState.STATUS_DONE,
                history.size(), prefs.getHistory()));
        chatAdapter.setDashboard("");
        updateStatusLine();
        updateDiffBadge();
        ApiClient.TEXT_CHUNK = null;
        isProcessing.set(false);
        updateSuggestions();
        updateComposerState();
        setRequestProgress(false, "");
        stopButton.setEnabled(false);
        stopButton.setAlpha(0.4f);
    }

    /** Kurze args-Zusammenfassung für den Tool-Karten-Kopf: primary-Arg (path/query/role) gekürzt. */
    private static String buildArgsSummary(ToolCall c) {
        String summary = null;
        try {
            org.json.JSONObject args = new org.json.JSONObject(c.argsJson == null ? "{}" : c.argsJson);
            if (args.has("path")) summary = "path=" + cut60(args.optString("path"));
            else if (args.has("query")) summary = "query=" + cut60(args.optString("query"));
            else if (args.has("role")) summary = "role=" + args.optString("role") + ": " + cut60(args.optString("prompt"));
        } catch (Exception ignored) { }
        if (summary == null || summary.isEmpty()) summary = cut60(c.argsJson == null ? "" : c.argsJson);
        return summary;
    }

    /** Detail-Text der Tool-Karte: args + Tool-Output (Cap 4000 macht der ChatAdapter beim Setzen). */
    private static String buildToolDetail(ToolCall c, ToolResult r) {
        StringBuilder sb = new StringBuilder();
        sb.append("args: ").append(c.argsJson == null ? "{}" : c.argsJson);
        sb.append("\n────\n");
        sb.append(r.output == null ? "" : r.output);
        return sb.toString();
    }

    private static String cut60(String s) {
        if (s == null) return "";
        return s.length() <= 60 ? s : s.substring(0, 60) + "…";
    }

    private void addMessage(String text, boolean isUser, String meta) {
        chatAdapter.add(new ChatAdapter.DisplayMessage(isUser ? ChatAdapter.TYPE_USER : ChatAdapter.TYPE_BOT, text, meta, false));
        if (prefs.getAutoScroll()) scrollToBottom();
    }

    private void addErrorMessage(String text, String retryPrompt) {
        ChatAdapter.DisplayMessage error =
                new ChatAdapter.DisplayMessage(ChatAdapter.TYPE_BOT, text, null, true);
        error.retryPrompt = retryPrompt;
        chatAdapter.add(error);
        if (prefs.getAutoScroll()) scrollToBottom();
    }

    private void addSystemMessage(String text) {
        chatAdapter.add(new ChatAdapter.DisplayMessage(ChatAdapter.TYPE_SYSTEM, text, null, false));
        if (prefs.getAutoScroll()) scrollToBottom();
    }

    private void removeLastSystemMessage() {
        ChatAdapter.DisplayMessage last = chatAdapter.last();
        // FIX #3: "wird erzeugt" (Bild) wurde vorher nicht erkannt und blieb im Chat stehen
        if (last != null && last.type == ChatAdapter.TYPE_SYSTEM
                && (last.text.contains("wird geladen") || last.text.contains("wird erzeugt") || last.text.startsWith("⏳"))) chatAdapter.removeLast();
    }

    private void scrollToBottom() {
        chatRecycler.post(() -> { int p = chatAdapter.getItemCount() - 1; if (p >= 0) chatRecycler.smoothScrollToPosition(p); });   // FIX: sichtbare Position
    }

    private void copyLastMessage() {
        ChatAdapter.DisplayMessage last = chatAdapter.last();
        if (last != null && last.type == ChatAdapter.TYPE_BOT) {
            android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            cm.setPrimaryClip(android.content.ClipData.newPlainText("Copied Text", last.text));
            Toast.makeText(this, "📋 Kopiert!", Toast.LENGTH_SHORT).show();
        }
    }

    // =====================================================================================
    // Chat-UX: 🔍 Verlauf-Suche · 📤 Teilen · 📝 Markdown-Export · 🔄 Regenerieren
    // =====================================================================================

    /** 🔍 Verlauf-Suche: AlertDialog mit EditText + Live-Ergebnisliste (dynamisches
     *  LinearLayout in ScrollView, kein extra Layout-File). Durchsucht text, toolDetail, toolName. */
    private void showSearchDialog() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        root.setPadding(pad, pad, pad, pad);

        final EditText input = new EditText(this);
        input.setHint("Suchbegriff …");
        input.setInputType(android.text.InputType.TYPE_CLASS_TEXT);
        root.addView(input);

        final ScrollView scroll = new ScrollView(this);
        final LinearLayout results = new LinearLayout(this);
        results.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(results);
        root.addView(scroll);

        new AlertDialog.Builder(this)
                .setTitle("🔍 Verlauf durchsuchen")
                .setView(root)
                .setNegativeButton("Schließen", null)
                .show();

        input.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(android.text.Editable s) {
                renderSearchResults(s.toString(), results);
            }
        });
    }

    /** Live-Ergebnisliste: pro Treffer "Typ: Anfang des Texts (100 Zeichen)";
     *  Klick springt zur (sichtbaren) Position + kurzes Toast "Treffer i/j". */
    private void renderSearchResults(String query, LinearLayout results) {
        results.removeAllViews();
        String q = query == null ? "" : query.trim();
        if (q.isEmpty()) {
            results.addView(searchResultView("Tippe, um den Verlauf zu durchsuchen …"));
            return;
        }
        String needle = q.toLowerCase(Locale.getDefault());
        List<ChatAdapter.DisplayMessage> items = chatAdapter.snapshotItems();
        List<Integer> hits = new ArrayList<>();
        for (int i = 0; i < items.size(); i++) {
            if (chatItemMatches(items.get(i), needle)) hits.add(i);
        }
        if (hits.isEmpty()) {
            results.addView(searchResultView("Keine Treffer."));
            return;
        }
        for (int h = 0; h < hits.size(); h++) {
            final int itemIdx = hits.get(h);
            final int no = h + 1;
            final int total = hits.size();
            TextView tv = searchResultView(typeLabel(items.get(itemIdx).type) + ": "
                    + preview(searchText(items.get(itemIdx)), 100));
            tv.setOnClickListener(v -> jumpToSearchHit(itemIdx, no, total));
            results.addView(tv);
        }
    }

    private static boolean chatItemMatches(ChatAdapter.DisplayMessage m, String needleLower) {
        String t = searchText(m);
        return t != null && t.toLowerCase(Locale.getDefault()).contains(needleLower);
    }

    /** Such-/Vorschau-Text eines Items: Bot-/User-Text, bei Tool-Karten das Detail (sonst Name). */
    private static String searchText(ChatAdapter.DisplayMessage m) {
        if (m.text != null && !m.text.isEmpty()) return m.text;
        if (m.toolDetail != null && !m.toolDetail.isEmpty()) return m.toolDetail;
        return m.toolName;
    }

    private static String typeLabel(int type) {
        switch (type) {
            case ChatAdapter.TYPE_USER: return "Nutzer";
            case ChatAdapter.TYPE_BOT: return "Bot";
            case ChatAdapter.TYPE_TOOL: return "Tool";
            default: return "System";
        }
    }

    private static String preview(String s, int max) {
        if (s == null) return "";
        String flat = s.replace("\n", " ").trim();
        return flat.length() <= max ? flat : flat.substring(0, max) + "…";
    }

    private TextView searchResultView(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 14f);
        int pad = dp(8);
        tv.setPadding(pad, pad, pad, pad);
        return tv;
    }

    /** Sprung zum Treffer: sichtbare Adapter-Position (visibleIndexOf respektiert den
     *  Ansichts-Filter; bei ausgeblendeten Items nur Toast ohne Sprung – best effort). */
    private void jumpToSearchHit(int itemIdx, int hitNo, int total) {
        int pos = chatAdapter.visibleIndexOf(itemIdx);
        if (pos >= 0) chatRecycler.scrollToPosition(pos);
        Toast.makeText(this, "Treffer " + hitNo + "/" + total
                + (pos < 0 ? " (in aktueller Ansicht ausgeblendet)" : ""), Toast.LENGTH_SHORT).show();
    }

    /** 📤 Letzte Bot-Antwort über den System-Share-Dialog teilen (ACTION_SEND, text/plain). */
    private void shareLastAnswer() {
        ChatAdapter.DisplayMessage lastBot = null;
        for (int i = chatAdapter.size() - 1; i >= 0; i--) {
            if (chatAdapter.get(i).type == ChatAdapter.TYPE_BOT) { lastBot = chatAdapter.get(i); break; }
        }
        if (lastBot == null || lastBot.text == null || lastBot.text.isEmpty()) {
            Toast.makeText(this, "Keine Antwort zum Teilen", Toast.LENGTH_SHORT).show();
            return;
        }
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("text/plain");
        send.putExtra(Intent.EXTRA_TEXT, lastBot.text);
        startActivity(Intent.createChooser(send, "Antwort teilen"));
    }

    /** 📝 Chat-Items als Markdown-Datei schreiben (SAF-Ziel, UTF-8) – Aufbau in ChatExport. */
    private void exportChatTo(Uri uri) {
        try (java.io.OutputStream os = getContentResolver().openOutputStream(uri)) {
            if (os == null) throw new IllegalStateException("Zieldatei nicht beschreibbar");
            String md = ChatExport.toMarkdown(chatAdapter.snapshotItems());
            os.write(md.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            Toast.makeText(this, "✅ Chat als Markdown exportiert", Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(this, "❌ Export fehlgeschlagen: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    /** 🔄 Letzte Antwort neu generieren (nur bei !isProcessing und mind. 1 Assistant-Eintrag):
     *  letzte beantwortete USER-Nachricht + alles danach aus history und Adapter entfernen,
     *  dann exakt denselben submit()-Fluss wie sendMessage mit dem alten Text starten. */
    private void resendLast() {
        if (isProcessing.get()) {
            Toast.makeText(this, "Bitte warten – eine Anfrage läuft bereits.", Toast.LENGTH_SHORT).show();
            return;
        }
        int userIdx = ChatExport.lastUserBeforeAssistant(history);
        if (userIdx < 0) {
            Toast.makeText(this, "Keine Antwort zum Neugenerieren", Toast.LENGTH_SHORT).show();
            return;
        }
        String lastUserText = history.get(userIdx).text;
        // History-Bereinigung: (letzte beantwortete) USER-Nachricht + alles danach weg –
        // submit() fügt die USER-Nachricht neu ein (kein Duplikat).
        while (history.size() > userIdx) history.remove(history.size() - 1);
        // Adapter-Bereinigung: alle Karten ab der letzten USER-Karte entfernen
        // (gleiches removeAt-Pattern wie beim Streaming-Remove der Live-Message)
        int lastUserItem = -1;
        for (int i = chatAdapter.size() - 1; i >= 0; i--) {
            if (chatAdapter.get(i).type == ChatAdapter.TYPE_USER) { lastUserItem = i; break; }
        }
        if (lastUserItem >= 0) {
            while (chatAdapter.size() > lastUserItem) chatAdapter.removeAt(chatAdapter.size() - 1);
        }
        saveHistory();
        submit(lastUserText);
    }

    // ----- Historie: jetzt MIT Zeitstempel + echtem Auto-Loeschen (vorher nur eine Attrappe) -----
    private void loadHistory() {
        if (secretMode) return;   // FIX #10: im Geheim-Modus wird gespeicherter Verlauf nie geladen
        try {
            String rawJson = prefs.getHistory();
            if (rawJson != null && !rawJson.isEmpty() && !"[]".equals(rawJson)) {
                org.json.JSONArray rawArr = new org.json.JSONArray(rawJson);
                org.json.JSONArray arr = Prefs.filterHistoryByAge(rawArr, prefs.getAutoDeleteDays());
                for (int i = 0; i < arr.length(); i++) {
                    org.json.JSONObject obj = arr.getJSONObject(i);
                    int type = obj.getInt("type");
                    String text = obj.getString("text");
                    boolean err = obj.optBoolean("isError", false);
                    ChatMessage cm = new ChatMessage(type, text, err);
                    long ts = obj.optLong("timestamp", 0);          // FIX #1: echten Zeitstempel wiederherstellen
                    if (ts > 0) cm.timestamp = new Date(ts);
                    if (type == ChatMessage.TYPE_TOOL) continue;   // Tool-Karten sind reine UI (nicht persistiert)
                    history.add(cm);
                    if (type == ChatMessage.TYPE_USER) addMessage(text, true, null);
                    else if (type == ChatMessage.TYPE_ASSISTANT) addMessage(text, false, null);
                }
                // Wenn durch Auto-Loeschen Eintraege weggefallen sind, das gekuerzte Ergebnis gleich zurueckschreiben
                if (arr.length() != rawArr.length()) {
                    prefs.saveHistory(arr.toString());
                }
            }
        } catch (Exception ignored) {}
    }

    private void saveHistory() {
        try {
            org.json.JSONArray arr = new org.json.JSONArray();
            for (ChatMessage m : history) {
                if (m.type == ChatMessage.TYPE_TOOL) continue;   // Agent-Tool-Karten NICHT speichern (nur finaler Text)
                org.json.JSONObject o = new org.json.JSONObject();
                o.put("type", m.type);
                o.put("text", m.text);
                o.put("isError", m.isError);
                o.put("timestamp", m.timestamp == null ? System.currentTimeMillis() : m.timestamp.getTime());  // FIX #1
                arr.put(o);
            }
            prefs.saveHistory(arr.toString());
            if (sessions != null && !sessions.activeId().isEmpty()) {
                sessions.setHistory(sessions.activeId(), arr.toString());
                prefs.setChatSessions(sessions.toJson());
            }
        } catch (Exception ignored) {}
    }

    private int dp(int value) {
        float density = getResources().getDisplayMetrics().density;
        return Math.round(value * density);
    }
}
