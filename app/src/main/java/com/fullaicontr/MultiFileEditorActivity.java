package com.fullaicontr;

import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.FileObserver;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.KeyEvent;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.Toolbar;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Multi-file workspace editor with session tabs, optional split pane and conflict-aware saves. */
public class MultiFileEditorActivity extends AppCompatActivity {
    private Workspace workspace;
    private final List<Buffer> buffers = new ArrayList<>();
    private LinearLayout tabs;
    private LinearLayout panes;
    private LinearLayout breadcrumbs;
    private TextView editorStatus;
    private BreakpointManager breakpoints;
    private EditorRecoveryStore recoveryStore;
    private final Handler recoveryHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService recoveryExecutor = Executors.newSingleThreadExecutor();
    private final Map<String, FileObserver> fileObservers = new HashMap<>();
    private Runnable pendingRecoverySave;
    private boolean split;
    private boolean recoveryHandled;
    private String shortcutModifier = "ctrl";
    private int activeIndex;
    private int splitIndex = -1;

    private static final class Buffer {
        final File file;
        final String path;
        final EditorHistory history;
        String original;
        String text;
        int cursor;
        EditorFolding.FoldRange folded;
        boolean pinned;
        boolean externalPromptOpen;
        volatile boolean saving;
        String encoding = "UTF-8";
        String originalEncoding = "UTF-8";
        String lineEnding = "\n";
        String originalLineEnding = "\n";
        boolean utf8Bom;
        boolean originalUtf8Bom;
        volatile byte[] originalBytes;
        List<EditorSnippets.Stop> snippetStops = new ArrayList<>();
        int snippetStopIndex;
        boolean insertingSnippet;
        Buffer(File file, String path, String content) {
            this.file = file; this.path = path; this.original = content; this.text = content;
            this.history = new EditorHistory(content);
        }
        boolean dirty() {
            return !original.equals(text) || !encoding.equals(originalEncoding)
                    || !lineEnding.equals(originalLineEnding) || utf8Bom != originalUtf8Bom;
        }
    }

    private final class StatusEditText extends EditText {
        StatusEditText() { super(MultiFileEditorActivity.this); }

        @Override protected void onSelectionChanged(int selectionStart, int selectionEnd) {
            super.onSelectionChanged(selectionStart, selectionEnd);
            Object tag = getTag();
            if (tag instanceof Integer) updateEditorStatus((Integer) tag, this);
        }
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        workspace = Workspace.forContext(this);
        breakpoints = new BreakpointManager(this);
        recoveryStore = new EditorRecoveryStore(getFilesDir());
        try {
            Prefs preferences = new Prefs(this);
            workspace.setActiveProject(preferences.getActiveProject());
            shortcutModifier = preferences.getEditorShortcutModifier();
        }
        catch (Exception e) { workspace.clearActiveProject(); }
        buildUi();
        offerRecovery();
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        Toolbar toolbar = new Toolbar(this);
        toolbar.setTitle("Multi-Datei-Editor");
        toolbar.setNavigationIcon(android.R.drawable.ic_media_previous);
        toolbar.setNavigationOnClickListener(v -> finish());
        root.addView(toolbar);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        addAction(actions, "Öffnen", v -> showFilePicker());
        addAction(actions, "Zuletzt", v -> showRecentFiles());
        addAction(actions, "Split", v -> toggleSplit());
        addAction(actions, "Speichern", v -> saveBuffer(activeIndex));
        addAction(actions, "Alle speichern", v -> saveAll());
        root.addView(actions);
        LinearLayout navigationActions = new LinearLayout(this);
        navigationActions.setOrientation(LinearLayout.HORIZONTAL);
        addAction(navigationActions, "Gehe zu Zeile", v -> showGoToLine());
        addAction(navigationActions, "Breakpoint", v -> toggleBreakpoint());
        addAction(navigationActions, "Symbole", v -> showSymbolOutline());
        addAction(navigationActions, "Klammer", v -> showMatchingBracket());
        root.addView(navigationActions);
        LinearLayout historyActions = new LinearLayout(this);
        historyActions.setOrientation(LinearLayout.HORIZONTAL);
        addAction(historyActions, "Undo", v -> undoBuffer());
        addAction(historyActions, "Redo", v -> redoBuffer());
        addAction(historyActions, "Vorschläge", v -> showCompletions());
        addAction(historyActions, "Snippet", v -> showSnippets());
        addAction(historyActions, "Anheften", v -> togglePinnedTab());
        root.addView(historyActions);
        LinearLayout utilityActions = new LinearLayout(this);
        utilityActions.setOrientation(LinearLayout.HORIZONTAL);
        addAction(utilityActions, "Favorit", v -> toggleFavorite());
        addAction(utilityActions, "Favoriten", v -> showFavorites());
        addAction(utilityActions, "Info", v -> showQuickInfo());
        addAction(utilityActions, "Pfad kopieren", v -> copyActivePath());
        addAction(utilityActions, "Extern öffnen", v -> openActiveExternally());
        addAction(utilityActions, "Dateiformat", v -> showFileFormatMenu());
        root.addView(utilityActions);
        LinearLayout multiEditActions = new LinearLayout(this);
        multiEditActions.setOrientation(LinearLayout.HORIZONTAL);
        addAction(multiEditActions, "Mehrfach ersetzen", v -> showMultiEdit());
        root.addView(multiEditActions);
        LinearLayout foldActions = new LinearLayout(this);
        foldActions.setOrientation(LinearLayout.HORIZONTAL);
        addAction(foldActions, "Codeblock falten / entfalten", v -> toggleFold());
        addAction(foldActions, "Formatieren", v -> showFormatOptions());
        addAction(foldActions, "Quick-Fix", v -> showQuickFix());
        addAction(foldActions, "Parameter", v -> showParameterHelp());
        addAction(foldActions, "Inlay-Hints", v -> showInlayHints());
        root.addView(foldActions);

        ScrollView tabScroll = new ScrollView(this);
        tabScroll.setHorizontalScrollBarEnabled(true);
        tabScroll.setFillViewport(false);
        tabs = new LinearLayout(this);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        tabScroll.addView(tabs);
        root.addView(tabScroll);

        ScrollView breadcrumbScroll = new ScrollView(this);
        breadcrumbScroll.setHorizontalScrollBarEnabled(true);
        breadcrumbScroll.setFillViewport(false);
        breadcrumbs = new LinearLayout(this);
        breadcrumbs.setOrientation(LinearLayout.HORIZONTAL);
        breadcrumbScroll.addView(breadcrumbs);
        root.addView(breadcrumbScroll);

        editorStatus = new TextView(this);
        editorStatus.setTextSize(12);
        editorStatus.setPadding(12, 4, 12, 4);
        root.addView(editorStatus);

        panes = new LinearLayout(this);
        panes.setOrientation(LinearLayout.HORIZONTAL);
        root.addView(panes, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        setContentView(root);
    }

    private void addAction(LinearLayout parent, String label, View.OnClickListener listener) {
        Button button = new Button(this);
        button.setText(label);
        button.setContentDescription(label);
        parent.addView(button, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        button.setOnClickListener(listener);
    }

    private void showFilePicker() {
        final List<File> files;
        try { files = workspace.listFiles(workspace.getRoot(), true, 2000); }
        catch (Exception e) { toast("Dateiliste konnte nicht geladen werden: " + e.getMessage()); return; }
        List<File> selectable = new ArrayList<>();
        try {
            for (File file : files) {
                if (file.isFile() && file.length() <= 512 * 1024 && isEditorTextFile(file))
                    selectable.add(file);
            }
        } catch (IOException e) {
            toast("Dateiliste konnte nicht geprüft werden: " + e.getMessage());
            return;
        }
        String[] names = new String[selectable.size()];
        for (int i = 0; i < selectable.size(); i++) names[i] = workspace.relPath(selectable.get(i));
        new AlertDialog.Builder(this).setTitle("Datei öffnen").setItems(names, (d, which) ->
                openFile(workspace.relPath(selectable.get(which)))).setNegativeButton("Schließen", null).show();
    }

    private void showDirectoryPicker(String path) {
        final File directory;
        final List<File> entries;
        try {
            directory = workspace.resolve(path);
            if (!directory.isDirectory()) {
                toast("Ordner nicht gefunden");
                return;
            }
            entries = workspace.listFiles(directory, false, 500);
        } catch (Exception e) {
            toast("Ordner konnte nicht geöffnet werden: " + e.getMessage());
            return;
        }
        List<File> selectable = new ArrayList<>();
        List<String> labels = new ArrayList<>();
        try {
            for (File entry : entries) {
                String relative = workspace.relPath(entry);
                try {
                    workspace.resolve(relative);
                } catch (IllegalArgumentException e) {
                    continue;
                }
                if (entry.isDirectory()) {
                    selectable.add(entry);
                    labels.add(entry.getName() + "/");
                } else if (entry.length() <= 512 * 1024 && isEditorTextFile(entry)) {
                    selectable.add(entry);
                    labels.add(entry.getName());
                }
            }
        } catch (IOException e) {
            toast("Ordnerinhalt konnte nicht geprüft werden: " + e.getMessage());
            return;
        }
        if (selectable.isEmpty()) {
            toast("Keine Unterordner oder Textdateien in diesem Ordner");
            return;
        }
        String title = ".".equals(path) ? "Workspace"
                : (workspace.getActiveProject() == null ? "" : workspace.getActiveProject() + "/") + path;
        new AlertDialog.Builder(this).setTitle(title)
                .setItems(labels.toArray(new String[0]), (dialog, selected) -> {
                    File entry = selectable.get(selected);
                    if (entry.isDirectory()) showDirectoryPicker(workspace.relPath(entry));
                    else openFile(workspace.relPath(entry));
                })
                .setNegativeButton("Schließen", null)
                .show();
    }

    private void openFile(String path) {
        try {
            File file = workspace.resolve(path);
            if (!file.isFile() || file.length() > 512 * 1024 || !isEditorTextFile(file)) {
                toast("Datei fehlt oder ist größer als 512 KiB");
                return;
            }
            String normalized = workspace.relPath(file);
            for (int i = 0; i < buffers.size(); i++) {
                if (buffers.get(i).path.equals(normalized)) {
                    recordRecentPath(normalized);
                    select(i);
                    return;
                }
            }
            Buffer buffer = readBuffer(file, normalized);
            loadPinnedState(buffer);
            buffers.add(buffer);
            activeIndex = buffers.size() - 1;
            recordRecentPath(normalized);
            render();
            recordActivity(LocalActivityLog.Action.FILE_OPENED);
        } catch (Exception e) { toast("Datei konnte nicht geöffnet werden: " + e.getMessage()); }
    }

    private void loadPinnedState(Buffer buffer) {
        buffer.pinned = editorTabPreferences().getBoolean(pinnedKey(buffer.path), false);
    }

    private boolean isEditorTextFile(File file) throws IOException {
        byte[] bytes = Files.readAllBytes(file.toPath());
        try {
            EditorFileFormat.decodeAuto(bytes);
            return true;
        } catch (java.nio.charset.CharacterCodingException e) {
            try {
                EditorFileFormat.decode(bytes, "ISO-8859-1");
                return true;
            } catch (Exception invalid) {
                return false;
            }
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private Buffer readBuffer(File file, String path) throws IOException {
        byte[] bytes = Files.readAllBytes(file.toPath());
        String savedEncoding = editorTabPreferences().getString(formatKey(path, "encoding"), "");
        EditorFileFormat.Decoded decoded;
        try {
            if (!savedEncoding.isEmpty()) decoded = EditorFileFormat.decode(bytes, savedEncoding);
            else {
                try {
                    decoded = EditorFileFormat.decodeAuto(bytes);
                } catch (java.nio.charset.CharacterCodingException invalidUtf8) {
                    decoded = EditorFileFormat.decode(bytes, "ISO-8859-1");
                }
            }
        } catch (Exception e) {
            throw new IOException("Datei kann mit " + (savedEncoding.isEmpty() ? "UTF-8" : savedEncoding)
                    + " nicht dekodiert werden: " + e.getMessage(), e);
        }
        Buffer buffer = new Buffer(file, path, decoded.text);
        buffer.encoding = decoded.encoding;
        buffer.originalEncoding = decoded.encoding;
        buffer.lineEnding = editorTabPreferences().getString(
                formatKey(path, "lineEnding"), decoded.lineEnding);
        buffer.originalLineEnding = buffer.lineEnding;
        buffer.utf8Bom = EditorFileFormat.hasUtf8Bom(bytes);
        buffer.originalUtf8Bom = buffer.utf8Bom;
        buffer.originalBytes = bytes.clone();
        return buffer;
    }

    private String formatKey(String path, String field) {
        return "format:" + projectKey() + ":" + path + ":" + field;
    }

    private byte[] readBufferBytes(Buffer buffer) throws IOException {
        if (!buffer.file.isFile()) return null;
        if (buffer.file.length() > 512 * 1024)
            throw new IOException("Datei überschreitet das Editorlimit: " + buffer.path);
        return Files.readAllBytes(buffer.file.toPath());
    }

    private android.content.SharedPreferences editorTabPreferences() {
        return getSharedPreferences("multi_file_editor_tabs", MODE_PRIVATE);
    }

    private String projectKey() {
        String project = workspace.getActiveProject();
        return project == null || project.trim().isEmpty() ? "workspace" : project;
    }

    private String recentPrefix() {
        return "recent:" + projectKey() + ":";
    }

    private String pinnedKey(String path) {
        return "pinned:" + projectKey() + ":" + path;
    }

    private void recordRecentPath(String path) {
        android.content.SharedPreferences preferences = editorTabPreferences();
        String prefix = recentPrefix();
        int count = Math.min(12, Math.max(0, preferences.getInt(prefix + "count", 0)));
        List<String> history = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            String item = preferences.getString(prefix + i, "");
            if (!item.isEmpty()) history.add(item);
        }
        List<String> updated = EditorRecentFiles.add(history, path, 12);
        android.content.SharedPreferences.Editor edit = preferences.edit()
                .putInt(prefix + "count", updated.size());
        for (int i = 0; i < updated.size(); i++) edit.putString(prefix + i, updated.get(i));
        edit.apply();
    }

    private void showRecentFiles() {
        android.content.SharedPreferences preferences = editorTabPreferences();
        String prefix = recentPrefix();
        int count = Math.min(12, Math.max(0, preferences.getInt(prefix + "count", 0)));
        List<String> paths = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            String path = preferences.getString(prefix + i, "");
            if (!path.isEmpty()) paths.add(path);
        }
        if (paths.isEmpty()) {
            toast("Noch keine zuletzt geöffneten Dateien");
            return;
        }
        new AlertDialog.Builder(this).setTitle("Zuletzt geöffnet")
                .setItems(paths.toArray(new String[0]), (dialog, selected) -> openFile(paths.get(selected)))
                .setNegativeButton("Schließen", null)
                .show();
    }

    private void togglePinnedTab() {
        if (activeIndex < 0 || activeIndex >= buffers.size()) {
            toast("Öffne zuerst eine Datei");
            return;
        }
        Buffer buffer = buffers.get(activeIndex);
        buffer.pinned = !buffer.pinned;
        editorTabPreferences().edit().putBoolean(pinnedKey(buffer.path), buffer.pinned).apply();
        render();
        toast(buffer.pinned ? "Tab angeheftet" : "Tab nicht mehr angeheftet");
    }

    private void select(int index) {
        if (index < 0 || index >= buffers.size()) return;
        activeIndex = index;
        render();
    }

    private void toggleSplit() {
        if (!split) {
            if (buffers.size() < 2) { toast("Öffne mindestens zwei Dateien für die geteilte Ansicht"); return; }
            split = true;
            splitIndex = (activeIndex + 1) % buffers.size();
        } else split = false;
        render();
    }

    private void render() {
        tabs.removeAllViews();
        List<Integer> tabOrder = new ArrayList<>();
        for (int i = 0; i < buffers.size(); i++) tabOrder.add(i);
        Collections.sort(tabOrder,
                (left, right) -> Boolean.compare(buffers.get(right).pinned, buffers.get(left).pinned));
        for (int index : tabOrder) {
            final int selectedIndex = index;
            LinearLayout tabItem = new LinearLayout(this);
            tabItem.setOrientation(LinearLayout.HORIZONTAL);
            Button tab = new Button(this);
            Buffer buffer = buffers.get(index);
            tab.setText((buffer.pinned ? "📌 " : "")
                    + (buffer.dirty() ? "● " : "") + new File(buffer.path).getName());
            tab.setContentDescription((buffer.pinned ? "Angehefteter Tab: " : "Datei-Tab: ")
                    + buffer.path + (buffer.dirty() ? ", ungespeicherte Änderungen" : ""));
            tab.setTag(buffer.path);
            tab.setOnClickListener(v -> select(selectedIndex));
            tab.setOnLongClickListener(v -> {
                android.content.ClipData dragData = android.content.ClipData.newPlainText(
                        "editor-tab-path", buffer.path);
                v.startDragAndDrop(dragData, new View.DragShadowBuilder(v), null, 0);
                return true;
            });
            tab.setOnDragListener((view, event) -> handleTabDrop(view, event));
            tabItem.addView(tab, new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            Button close = new Button(this);
            close.setText("×");
            close.setContentDescription("Tab schließen: " + buffer.path);
            close.setOnClickListener(v -> {
                if (buffers.get(selectedIndex).pinned) {
                    toast("Angeheftete Tabs erst lösen, bevor sie geschlossen werden");
                    return;
                }
                closeBuffer(selectedIndex);
            });
            tabItem.addView(close, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
            tabItem.setTag(buffer.path);
            tabItem.setOnDragListener((view, event) -> handleTabDrop(view, event));
            tabs.addView(tabItem);
        }
        renderBreadcrumbs();
        if (buffers.isEmpty()) editorStatus.setText("Kein aktiver Editor");
        refreshFileObservers();
        panes.removeAllViews();
        if (buffers.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("Öffne eine Datei. Lange auf einen Tab drücken, um ihn zu schließen.");
            panes.addView(empty);
            return;
        }
        panes.addView(editorPane(activeIndex), new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.MATCH_PARENT, split ? 1 : 1));
        if (split && splitIndex >= 0 && splitIndex < buffers.size() && splitIndex != activeIndex)
            panes.addView(editorPane(splitIndex), new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.MATCH_PARENT, 1));
        updateEditorStatus(activeIndex, findEditor(panes, activeIndex));
    }

    private void renderBreadcrumbs() {
        breadcrumbs.removeAllViews();
        if (buffers.isEmpty() || activeIndex < 0 || activeIndex >= buffers.size()) return;
        String project = workspace.getActiveProject();
        addBreadcrumb(project == null ? "Workspace" : project, () -> showDirectoryPicker("."));
        String[] parts = buffers.get(activeIndex).path.split("/");
        String directory = "";
        for (int i = 0; i < parts.length; i++) {
            TextView separator = new TextView(this);
            separator.setText(" › ");
            separator.setGravity(android.view.Gravity.CENTER_VERTICAL);
            breadcrumbs.addView(separator);
            String part = parts[i];
            directory = directory.isEmpty() ? part : directory + "/" + part;
            final String path = directory;
            final boolean isFile = i == parts.length - 1;
            addBreadcrumb(part, () -> {
                if (isFile) select(activeIndex);
                else showDirectoryPicker(path);
            });
        }

    }

    private boolean handleTabDrop(View target, android.view.DragEvent event) {
        if (event.getAction() == android.view.DragEvent.ACTION_DRAG_STARTED)
            return event.getClipDescription() != null
                    && event.getClipDescription().hasMimeType("text/plain");
        if (event.getAction() != android.view.DragEvent.ACTION_DROP) return true;
        Object targetTag = target.getTag();
        if (!(targetTag instanceof String) || event.getClipData().getItemCount() == 0) return false;
        String fromPath = event.getClipData().getItemAt(0).getText().toString();
        String toPath = (String) targetTag;
        List<Buffer> ordered = new ArrayList<>(buffers);
        Collections.sort(ordered,
                (left, right) -> Boolean.compare(right.pinned, left.pinned));
        int from = -1;
        int to = -1;
        for (int i = 0; i < ordered.size(); i++) {
            if (ordered.get(i).path.equals(fromPath)) from = i;
            if (ordered.get(i).path.equals(toPath)) to = i;
        }
        if (from < 0 || to < 0) return false;
        if (ordered.get(from).pinned != ordered.get(to).pinned) {
            toast("Tabs können nur innerhalb ihrer angehefteten Gruppe verschoben werden");
            return false;
        }
        if (!EditorTabOrder.move(ordered, from, to)) return true;
        Buffer active = activeIndex >= 0 && activeIndex < buffers.size() ? buffers.get(activeIndex) : null;
        Buffer splitBuffer = splitIndex >= 0 && splitIndex < buffers.size() ? buffers.get(splitIndex) : null;
        buffers.clear();
        buffers.addAll(ordered);
        activeIndex = active == null ? 0 : buffers.indexOf(active);
        splitIndex = splitBuffer == null ? -1 : buffers.indexOf(splitBuffer);
        render();
        recordActivity(LocalActivityLog.Action.TAB_REORDERED);
        return true;
    }

    private void addBreadcrumb(String label, Runnable action) {
        Button crumb = new Button(this);
        crumb.setText(label);
        crumb.setContentDescription("Pfadsegment öffnen: " + label);
        crumb.setOnClickListener(v -> action.run());
        breadcrumbs.addView(crumb, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
    }

    private void updateEditorStatus(int index, EditText editor) {
        if (editorStatus == null || index < 0 || index >= buffers.size()) return;
        Buffer buffer = buffers.get(index);
        int cursor = editor == null ? buffer.cursor : Math.max(0, editor.getSelectionStart());
        cursor = Math.min(cursor, buffer.text.length());
        int line = 1;
        int lineStart = 0;
        for (int i = 0; i < cursor; i++) {
            if (buffer.text.charAt(i) == '\n') {
                line++;
                lineStart = i + 1;
            }
        }
        editorStatus.setText(buffer.path + (buffer.dirty() ? "  ● Ungespeichert" : "  ✓")
                + "    Zeile " + line + ", Spalte " + (cursor - lineStart + 1)
                + "    " + buffer.text.length() + " Zeichen");
    }

    private void applyEditorTheme(EditText editor, String theme) {
        if ("light".equals(theme)) {
            editor.setTextColor(0xff111111);
            editor.setHintTextColor(0xff666666);
            editor.setBackgroundColor(0xfffafafa);
        } else if ("dark".equals(theme)) {
            editor.setTextColor(0xffeeeeee);
            editor.setHintTextColor(0xffaaaaaa);
            editor.setBackgroundColor(0xff202124);
        } else if ("contrast".equals(theme)) {
            editor.setTextColor(0xffffff00);
            editor.setHintTextColor(0xffffffff);
            editor.setBackgroundColor(0xff000000);
        }
    }

    private String favoritesKey() {
        return "favorites:" + projectKey();
    }

    private List<String> favorites() {
        String encoded = editorTabPreferences().getString(favoritesKey(), "[]");
        List<String> result = new ArrayList<>();
        try {
            org.json.JSONArray array = new org.json.JSONArray(encoded);
            for (int i = 0; i < array.length() && i < 100; i++) {
                String path = array.optString(i, "");
                if (!path.isEmpty() && !result.contains(path)) result.add(path);
            }
        } catch (org.json.JSONException e) {
            toast("Favoritenliste ist beschädigt: " + e.getMessage());
        }
        return result;
    }

    private void saveFavorites(List<String> values) {
        org.json.JSONArray array = new org.json.JSONArray();
        for (String value : values) array.put(value);
        editorTabPreferences().edit().putString(favoritesKey(), array.toString()).apply();
    }

    private void toggleFavorite() {
        if (activeIndex < 0 || activeIndex >= buffers.size()) {
            toast("Öffne zuerst eine Datei");
            return;
        }
        String path = buffers.get(activeIndex).path;
        List<String> updated = EditorFavorites.toggle(favorites(), path, 100);
        saveFavorites(updated);
        toast(updated.contains(path) ? "Zu Favoriten hinzugefügt" : "Aus Favoriten entfernt");
    }

    private void showFavorites() {
        List<String> paths = favorites();
        if (paths.isEmpty()) {
            toast("Noch keine Favoriten gespeichert");
            return;
        }
        new AlertDialog.Builder(this).setTitle("Datei-Favoriten")
                .setItems(paths.toArray(new String[0]),
                        (dialog, selected) -> openFile(paths.get(selected)))
                .setNegativeButton("Schließen", null)
                .show();
    }

    private void copyActivePath() {
        if (activeIndex < 0 || activeIndex >= buffers.size()) {
            toast("Öffne zuerst eine Datei");
            return;
        }
        String path = buffers.get(activeIndex).path;
        android.content.ClipboardManager clipboard = (android.content.ClipboardManager)
                getSystemService(CLIPBOARD_SERVICE);
        if (clipboard == null) {
            toast("Zwischenablage ist nicht verfügbar");
            return;
        }
        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Dateipfad", path));
        toast("Pfad kopiert: " + path);
    }

    private void showQuickInfo() {
        if (activeIndex < 0 || activeIndex >= buffers.size()) {
            toast("Öffne zuerst eine Datei");
            return;
        }
        Buffer buffer = buffers.get(activeIndex);
        EditText editor = findEditor(panes, activeIndex);
        if (editor == null) {
            toast("Kein aktiver Editor");
            return;
        }
        int cursor = editor.getSelectionStart();
        String info = EditorQuickInfo.lookup(buffer.text, cursor, "");
        if (info.isEmpty()) {
            toast("Kein Symbol am Cursor gefunden");
            return;
        }
        new AlertDialog.Builder(this).setTitle("Lokale Dokumentation / Signatur")
                .setMessage(info)
                .setPositiveButton("Schließen", null)
                .show();
    }

    private void showParameterHelp() {
        if (activeIndex < 0 || activeIndex >= buffers.size()) {
            toast("Öffne zuerst eine Datei");
            return;
        }
        EditText editor = findEditor(panes, activeIndex);
        if (editor == null) {
            toast("Kein aktiver Editor");
            return;
        }
        String hint = EditorParameterHelp.lookup(editor.getText().toString(),
                editor.getSelectionStart());
        if (hint.isEmpty()) {
            toast("Kein Aufruf am Cursor");
            return;
        }
        new AlertDialog.Builder(this).setTitle("Lokale Parameterhilfe")
                .setMessage(hint).setPositiveButton("Schließen", null).show();
    }

    private void showInlayHints() {
        if (activeIndex < 0 || activeIndex >= buffers.size()) {
            toast("Öffne zuerst eine Datei");
            return;
        }
        Buffer buffer = buffers.get(activeIndex);
        List<EditorInlayHints.Hint> hints = EditorInlayHints.hints(buffer.text);
        if (hints.isEmpty()) {
            toast("Keine lokalen Inlay-Hints gefunden");
            return;
        }
        StringBuilder text = new StringBuilder();
        for (EditorInlayHints.Hint hint : hints) {
            if (text.length() > 0) text.append('\n');
            text.append("Zeile ").append(hint.line).append(hint.text);
        }
        new AlertDialog.Builder(this).setTitle("Lokale Inlay-Hints")
                .setMessage(text.toString()).setPositiveButton("Schließen", null).show();
    }

    private void showMultiEdit() {
        if (activeIndex < 0 || activeIndex >= buffers.size()) {
            toast("Öffne zuerst eine Datei");
            return;
        }
        Buffer buffer = buffers.get(activeIndex);
        if (buffer.folded != null) {
            toast("Zum Mehrfach-Ersetzen den Codeblock zuerst entfalten");
            return;
        }
        EditText editor = findEditor(panes, activeIndex);
        if (editor == null) {
            toast("Kein aktiver Editor");
            return;
        }
        int selectionStart = editor.getSelectionStart();
        int selectionEnd = editor.getSelectionEnd();
        int start = Math.max(0, Math.min(buffer.text.length(),
                Math.min(selectionStart, selectionEnd)));
        int end = Math.max(0, Math.min(buffer.text.length(),
                Math.max(selectionStart, selectionEnd)));
        String target = start == end
                ? EditorQuickInfo.identifierAt(buffer.text, selectionStart)
                : buffer.text.substring(start, end);
        if (target.isEmpty()) {
            toast("Markiere Text oder setze den Cursor in ein Wort");
            return;
        }
        int occurrences = EditorMultiEdit.countOccurrences(buffer.text, target);
        if (occurrences == 0) {
            toast("Keine passenden Textstellen gefunden");
            return;
        }
        EditText replacement = new EditText(this);
        replacement.setSingleLine(true);
        replacement.setHint("Ersetzung für " + occurrences + " Treffer");
        new AlertDialog.Builder(this).setTitle("Mehrfach-Ersetzen")
                .setMessage("Alle " + occurrences + " literalen Vorkommen von „"
                        + target + "“ im aktiven Dokument ersetzen?")
                .setView(replacement)
                .setNegativeButton("Abbrechen", null)
                .setPositiveButton("Alle ersetzen", (dialog, selected) -> {
                    EditorMultiEdit.Result result = EditorMultiEdit.replaceAll(buffer.text,
                            target, replacement.getText().toString());
                    if (result.replacements == 0) return;
                    editor.getText().replace(0, editor.length(), result.text);
                    editor.setSelection(Math.min(result.cursor, editor.length()));
                    buffer.cursor = editor.getSelectionStart();
                    scheduleRecoverySave();
                    recordActivity(LocalActivityLog.Action.MULTI_EDIT);
                    toast(result.replacements + " Textstellen ersetzt");
                }).show();
    }

    private void showFileFormatMenu() {
        if (activeIndex < 0 || activeIndex >= buffers.size()) {
            toast("Öffne zuerst eine Datei");
            return;
        }
        String[] actions = {"Codierung neu laden…", "Zeilenenden festlegen…"};
        new AlertDialog.Builder(this).setTitle("Dateiformat")
                .setItems(actions, (dialog, selected) -> {
                    if (selected == 0) chooseFileEncoding(buffers.get(activeIndex));
                    else chooseLineEnding(buffers.get(activeIndex));
                })
                .setNegativeButton("Schließen", null)
                .show();
    }

    private void chooseFileEncoding(Buffer buffer) {
        String[] encodings = {"UTF-8", "UTF-8 mit BOM", "UTF-16LE", "UTF-16BE", "ISO-8859-1"};
        new AlertDialog.Builder(this).setTitle("Datei mit Codierung lesen")
                .setItems(encodings, (dialog, selected) -> {
                    String encoding = selected == 1 ? "UTF-8" : encodings[selected];
                    Runnable reload = () -> reloadBufferWithEncoding(buffer, encoding, selected == 1);
                    if (buffer.dirty()) {
                        new AlertDialog.Builder(this).setTitle("Ungespeicherte Änderung")
                                .setMessage("Beim erneuten Dekodieren werden ungespeicherte Änderungen verworfen.")
                                .setNegativeButton("Abbrechen", null)
                                .setPositiveButton("Verwerfen und neu laden",
                                        (d, w) -> reload.run()).show();
                    } else reload.run();
                })
                .setNegativeButton("Abbrechen", null)
                .show();
    }

    private void reloadBufferWithEncoding(Buffer buffer, String encoding, boolean bom) {
        try {
            byte[] bytes = Files.readAllBytes(buffer.file.toPath());
            EditorFileFormat.Decoded decoded = EditorFileFormat.decode(bytes, encoding);
            buffer.text = decoded.text;
            buffer.original = decoded.text;
            buffer.encoding = encoding;
            buffer.originalEncoding = encoding;
            buffer.lineEnding = decoded.lineEnding;
            buffer.originalLineEnding = decoded.lineEnding;
            buffer.utf8Bom = bom || EditorFileFormat.hasUtf8Bom(bytes);
            buffer.originalUtf8Bom = buffer.utf8Bom;
            buffer.originalBytes = bytes.clone();
            buffer.history.record(decoded.text);
            buffer.cursor = Math.min(buffer.cursor, decoded.text.length());
            saveBufferFormat(buffer);
            render();
            toast("Datei mit " + encoding + " neu geladen");
        } catch (Exception e) {
            toast("Codierung konnte nicht angewendet werden: " + e.getMessage());
        }
    }

    private void chooseLineEnding(Buffer buffer) {
        String[] endings = {"LF (Unix)", "CRLF (Windows)", "CR (klassisch Mac)"};
        String[] values = {"\n", "\r\n", "\r"};
        int selected = "\r\n".equals(buffer.lineEnding) ? 1 : "\r".equals(buffer.lineEnding) ? 2 : 0;
        new AlertDialog.Builder(this).setTitle("Zeilenenden")
                .setSingleChoiceItems(endings, selected, (dialog, which) -> {
                    buffer.lineEnding = values[which];
                    saveBufferFormat(buffer);
                    dialog.dismiss();
                    render();
                })
                .setNegativeButton("Abbrechen", null)
                .show();
    }

    private void saveBufferFormat(Buffer buffer) {
        editorTabPreferences().edit()
                .putString(formatKey(buffer.path, "encoding"), buffer.encoding)
                .putString(formatKey(buffer.path, "lineEnding"), buffer.lineEnding)
                .apply();
    }

    private void openActiveExternally() {
        if (activeIndex < 0 || activeIndex >= buffers.size()) {
            toast("Öffne zuerst eine Datei");
            return;
        }
        Buffer buffer = buffers.get(activeIndex);
        try {
            File checked = workspace.resolve(buffer.path);
            Uri uri = androidx.core.content.FileProvider.getUriForFile(this,
                    getPackageName() + ".fileprovider", checked);
            String extension = android.webkit.MimeTypeMap.getFileExtensionFromUrl(buffer.path);
            String mime = android.webkit.MimeTypeMap.getSingleton()
                    .getMimeTypeFromExtension(extension == null ? "" : extension.toLowerCase(java.util.Locale.ROOT));
            Intent view = new Intent(Intent.ACTION_VIEW);
            view.setDataAndType(uri, mime == null ? "text/plain" : mime);
            view.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            view.setClipData(android.content.ClipData.newUri(getContentResolver(), buffer.path, uri));
            startActivity(Intent.createChooser(view, "Datei öffnen"));
        } catch (android.content.ActivityNotFoundException e) {
            toast("Keine externe App kann diesen Dateityp öffnen");
        } catch (Exception e) {
            toast("Datei konnte nicht extern geöffnet werden: " + e.getMessage());
        }
    }

    private void refreshFileObservers() {
        for (FileObserver observer : fileObservers.values()) observer.stopWatching();
        fileObservers.clear();
        for (Buffer buffer : buffers) {
            File parent = buffer.file.getParentFile();
            if (parent == null || !parent.isDirectory()) continue;
            String key = parent.getAbsolutePath();
            if (fileObservers.containsKey(key)) continue;
            FileObserver observer = new FileObserver(parent.getAbsolutePath(),
                    FileObserver.CLOSE_WRITE | FileObserver.MOVED_TO | FileObserver.DELETE) {
                @Override public void onEvent(int event, String filename) {
                    if (filename == null) return;
                    File changed = new File(parent, filename);
                    for (Buffer candidate : new ArrayList<>(buffers)) {
                        if (candidate.file.equals(changed)) checkExternalChange(candidate);
                    }
                }
            };
            fileObservers.put(key, observer);
            observer.startWatching();
        }
    }

    private void checkExternalChange(Buffer buffer) {
        if (buffer.saving) return;
        recoveryExecutor.execute(() -> {
            byte[] diskBytes;
            String readError = null;
            try {
                diskBytes = readBufferBytes(buffer);
                if (diskBytes == null) readError = "Datei wurde entfernt: " + buffer.path;
            } catch (IOException e) {
                diskBytes = null;
                readError = e.getMessage();
            }
            if (readError != null) {
                String error = readError;
                runOnUiThread(() -> {
                    if (!isFinishing() && !isDestroyed() && buffers.contains(buffer))
                        toast("Externe Änderung konnte nicht gelesen werden: " + error);
                });
                return;
            }
            if (diskBytes == null || Arrays.equals(diskBytes, buffer.originalBytes)) return;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()
                        || !buffers.contains(buffer) || buffer.externalPromptOpen) return;
                buffer.externalPromptOpen = true;
                new AlertDialog.Builder(this).setTitle("Externe Änderung erkannt")
                        .setMessage(buffer.dirty()
                                ? buffer.path + " wurde extern geändert. Deine ungespeicherten Änderungen bleiben erhalten, außer du lädst neu."
                                : buffer.path + " wurde außerhalb des Editors geändert. Neu laden?")
                        .setNegativeButton("Später", (dialog, selected) ->
                                buffer.externalPromptOpen = false)
                        .setPositiveButton("Neu laden",
                                (dialog, selected) -> reloadExternalBuffer(buffer))
                        .setOnCancelListener(dialog -> buffer.externalPromptOpen = false)
                        .show();
            });
        });
    }

    private void reloadExternalBuffer(Buffer buffer) {
        recoveryExecutor.execute(() -> {
            String content;
            byte[] bytes;
            try {
                bytes = readBufferBytes(buffer);
                if (bytes == null) throw new IOException("Datei wurde entfernt: " + buffer.path);
                content = EditorFileFormat.decode(bytes, buffer.originalEncoding).text;
            } catch (IOException e) {
                runOnUiThread(() -> {
                    buffer.externalPromptOpen = false;
                    if (!isFinishing() && !isDestroyed())
                        toast("Externe Datei konnte nicht neu geladen werden: " + e.getMessage());
                });
                return;
            }
            String latest = content;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed() || !buffers.contains(buffer)) return;
                buffer.text = latest;
                buffer.original = latest;
                buffer.originalBytes = bytes.clone();
                buffer.history.record(latest);
                buffer.cursor = Math.min(buffer.cursor, latest.length());
                buffer.externalPromptOpen = false;
                render();
                scheduleRecoverySave();
                recordActivity(LocalActivityLog.Action.EXTERNAL_RELOAD);
            });
        });
    }

    private View editorPane(int index) {
        Buffer buffer = buffers.get(index);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);

        TextView gutter = new TextView(this);
        gutter.setText(EditorLineNumbers.gutterText(buffer.text));
        gutter.setTextSize(13);
        gutter.setTypeface(android.graphics.Typeface.MONOSPACE);
        gutter.setGravity(android.view.Gravity.TOP | android.view.Gravity.END);
        gutter.setBackgroundColor(0x11000000);
        EditorMinimapView minimap = new EditorMinimapView(this);
        EditText editor = editorFor(index, gutter, minimap);
        if (split) minimap.setVisibility(View.GONE);
        int gutterSidePadding = Math.round(8 * getResources().getDisplayMetrics().density);
        gutter.setPadding(gutterSidePadding, editor.getCompoundPaddingTop(), gutterSidePadding,
                editor.getCompoundPaddingBottom());
        row.addView(gutter, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.MATCH_PARENT));
        row.addView(editor, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.MATCH_PARENT, 1));
        int minimapWidth = Math.round(48 * getResources().getDisplayMetrics().density);
        row.addView(minimap, new LinearLayout.LayoutParams(minimapWidth,
                LinearLayout.LayoutParams.MATCH_PARENT));
        return row;
    }

    private EditText editorFor(int index, TextView gutter, EditorMinimapView minimap) {
        Buffer buffer = buffers.get(index);
        EditText editor = new StatusEditText();
        editor.setGravity(android.view.Gravity.TOP | android.view.Gravity.START);
        editor.setTypeface(android.graphics.Typeface.MONOSPACE);
        Prefs editorPrefs = new Prefs(this);
        editor.setTextSize(editorPrefs.getEditorFontSize());
        applyEditorTheme(editor, editorPrefs.getEditorTheme());
        editor.setHorizontallyScrolling(true);
        String displayText = buffer.folded == null ? buffer.text
                : EditorFolding.collapse(buffer.text, buffer.folded);
        gutter.setText(EditorLineNumbers.gutterText(displayText));
        editor.setText(displayText);
        editor.setTag(index);
        minimap.setText(displayText);
        minimap.attachEditor(editor);
        if (buffer.folded != null) {
            editor.setFocusable(false);
            editor.setFocusableInTouchMode(false);
        }
        editor.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (buffer.folded != null) return;
                if (!buffer.insertingSnippet) adjustSnippetStops(buffer, start, before, count);
                String updated = s.toString();
                if (!updated.equals(buffer.text)) {
                    buffer.text = updated;
                    buffer.history.record(updated);
                }
                buffer.cursor = editor.getSelectionStart();
                gutter.setText(EditorLineNumbers.gutterText(buffer.text));
                minimap.setText(buffer.text);
                updateTabLabel(index);
                updateEditorStatus(index, editor);
                scheduleRecoverySave();
            }
            @Override public void afterTextChanged(Editable s) { }
        });
        editor.setSelection(Math.min(buffer.cursor, editor.length()));
        editor.setOnKeyListener((view, keyCode, event) -> {
            if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
            if (hasPrimaryModifier(event)) {
                if (keyCode == KeyEvent.KEYCODE_Z) {
                    if (event.isShiftPressed()) redoBuffer(); else undoBuffer();
                    return true;
                }
                if (keyCode == KeyEvent.KEYCODE_Y) { redoBuffer(); return true; }
                if (keyCode == KeyEvent.KEYCODE_S) { saveBuffer(index); return true; }
            }
            if (keyCode == KeyEvent.KEYCODE_TAB) {
                if (moveSnippetStop(buffers.get(index), editor, event.isShiftPressed())) return true;
                Prefs prefs = new Prefs(this);
                EditorInput.Edit edit = EditorInput.insertIndent(editor.getText().toString(),
                        editor.getSelectionStart(), editor.getSelectionEnd(),
                        prefs.getEditorIndentSize(), prefs.getEditorUseSpaces());
                editor.getText().replace(0, editor.length(), edit.text);
                editor.setSelection(edit.cursor);
                return true;
            }
            if (keyCode == KeyEvent.KEYCODE_ENTER && !event.isCtrlPressed()
                    && !event.isAltPressed() && !event.isMetaPressed()) {
                EditorInput.Edit edit = EditorInput.insertNewlineWithIndent(editor.getText().toString(),
                        editor.getSelectionStart(), editor.getSelectionEnd());
                editor.getText().replace(0, editor.length(), edit.text);
                editor.setSelection(edit.cursor);
                return true;
            }
            return false;
        });
        editor.setOnScrollChangeListener((view, scrollX, scrollY, oldScrollX, oldScrollY) -> {
            gutter.scrollTo(0, scrollY);
            minimap.updateViewport();
        });
        return editor;
    }

    @Override public boolean onKeyShortcut(int keyCode, KeyEvent event) {
        if (hasPrimaryModifier(event)) {
            if (keyCode == KeyEvent.KEYCODE_Z) {
                if (event.isShiftPressed()) redoBuffer(); else undoBuffer();
                return true;
            }
            if (keyCode == KeyEvent.KEYCODE_Y) {
                redoBuffer();
                return true;
            }
            if (keyCode == KeyEvent.KEYCODE_S) {
                saveBuffer(activeIndex);
                return true;
            }
        }
        return super.onKeyShortcut(keyCode, event);
    }

    private void undoBuffer() {
        Buffer buffer = activeBufferForHistory();
        if (buffer == null) return;
        if (!buffer.history.canUndo()) { toast("Nichts zum Rückgängigmachen"); return; }
        buffer.text = buffer.history.undo();
        buffer.cursor = Math.min(buffer.cursor, buffer.text.length());
        render();
        scheduleRecoverySave();
    }

    private void redoBuffer() {
        Buffer buffer = activeBufferForHistory();
        if (buffer == null) return;
        if (!buffer.history.canRedo()) { toast("Nichts zum Wiederholen"); return; }
        buffer.text = buffer.history.redo();
        buffer.cursor = Math.min(buffer.cursor, buffer.text.length());
        render();
        scheduleRecoverySave();
    }

    private void showCompletions() {
        if (activeIndex < 0 || activeIndex >= buffers.size()) {
            toast("Öffne zuerst eine Datei");
            return;
        }
        EditText editor = findEditor(panes, activeIndex);
        if (editor == null) {
            toast("Kein aktiver Editor");
            return;
        }
        int cursor = editor.getSelectionStart();
        List<String> sources = new ArrayList<>();
        for (Buffer buffer : buffers) sources.add(buffer.text);
        List<String> suggestions = EditorCompletion.suggestions(sources,
                editor.getText().toString(), cursor, 40);
        if (suggestions.isEmpty()) {
            toast("Keine lokalen Wortvorschläge für diesen Präfix");
            return;
        }
        String[] choices = suggestions.toArray(new String[0]);
        int completionCursor = cursor;
        new AlertDialog.Builder(this)
                .setTitle("Lokale Wortvorschläge")
                .setItems(choices, (dialog, selected) -> {
                    EditorCompletion.Result completion = EditorCompletion.complete(
                            editor.getText().toString(), completionCursor, choices[selected]);
                    editor.getText().replace(0, editor.length(), completion.text);
                    editor.setSelection(completion.cursor);
                    editor.requestFocus();
                })
                .setNegativeButton("Schließen", null)
                .show();
    }

    private void showSnippets() {
        if (activeIndex < 0 || activeIndex >= buffers.size()) {
            toast("Öffne zuerst eine Datei");
            return;
        }
        EditText editor = findEditor(panes, activeIndex);
        if (editor == null) {
            toast("Kein aktiver Editor");
            return;
        }
        Buffer buffer = buffers.get(activeIndex);
        String indent = snippetIndent();
        String[] names = {"if", "for", "Methode", "try/catch"};
        String[] templates = {
                "if (${1:condition}) {\n" + indent + "${2}\n}",
                "for (int ${1:i} = 0; ${2:i < count}; ${3:i++}) {\n"
                        + indent + "${4}\n}",
                "private void ${1:methodName}(${2}) {\n" + indent + "${3}\n}",
                "try {\n" + indent + "${1}\n} catch (Exception ${2:e}) {\n"
                        + indent + "${3}\n}"
        };
        new AlertDialog.Builder(this).setTitle("Code-Snippets")
                .setItems(names, (dialog, selected) ->
                        insertSnippet(editor, buffer, templates[selected]))
                .setNegativeButton("Schließen", null)
                .show();
    }

    private void showFormatOptions() {
        if (activeIndex < 0 || activeIndex >= buffers.size()) {
            toast("Öffne zuerst eine Datei");
            return;
        }
        EditText editor = findEditor(panes, activeIndex);
        if (editor == null) {
            toast("Kein aktiver Editor");
            return;
        }
        String[] formats = {"JSON formatieren", "XML formatieren", "Whitespace bereinigen"};
        new AlertDialog.Builder(this).setTitle("Formatierung")
                .setItems(formats, (dialog, selected) -> formatEditor(editor, selected))
                .setNegativeButton("Schließen", null)
                .show();
    }

    private void showQuickFix() {
        if (activeIndex < 0 || activeIndex >= buffers.size()) {
            toast("Öffne zuerst eine Datei");
            return;
        }
        EditText editor = findEditor(panes, activeIndex);
        if (editor == null) {
            toast("Kein aktiver Editor");
            return;
        }
        if (buffers.get(activeIndex).folded != null) {
            toast("Entfalte den Codeblock vor dem Quick-Fix");
            return;
        }
        int cursor = editor.getSelectionStart();
        EditorQuickFixes.Fix fix = EditorQuickFixes.removeTrailingWhitespace(
                editor.getText().toString(), cursor);
        if (fix == null) {
            toast("Keine Quick-Fixes an dieser Zeile");
            return;
        }
        new AlertDialog.Builder(this).setTitle("Quick-Fix")
                .setMessage("Nachgestellte Leerzeichen dieser Zeile entfernen?")
                .setNegativeButton("Abbrechen", null)
                .setPositiveButton("Anwenden", (dialog, selected) -> {
                    editor.getText().replace(0, editor.length(), fix.text);
                    editor.setSelection(fix.cursor);
                    editor.requestFocus();
                })
                .show();
    }

    private void formatEditor(EditText editor, int format) {
        if (buffers.get(activeIndex).folded != null) {
            toast("Entfalte den Codeblock vor der Formatierung");
            return;
        }
        String source = editor.getText().toString();
        int cursor = editor.getSelectionStart();
        try {
            String formatted;
            if (format == 0) formatted = EditorFormatting.formatJson(source);
            else if (format == 1) formatted = EditorFormatting.formatXml(source);
            else formatted = EditorFormatting.formatWhitespace(source);
            editor.getText().replace(0, editor.length(), formatted);
            editor.setSelection(Math.min(cursor, editor.length()));
            editor.requestFocus();
        } catch (Exception e) {
            toast("Formatierung fehlgeschlagen: " + e.getMessage());
        }
    }

    private String snippetIndent() {
        Prefs prefs = new Prefs(this);
        if (!prefs.getEditorUseSpaces()) return "\t";
        StringBuilder indent = new StringBuilder();
        for (int i = 0; i < prefs.getEditorIndentSize(); i++) indent.append(' ');
        return indent.toString();
    }

    private void insertSnippet(EditText editor, Buffer buffer, String template) {
        EditorSnippets.Insertion insertion = EditorSnippets.insert(editor.getText().toString(),
                editor.getSelectionStart(), editor.getSelectionEnd(), template);
        buffer.insertingSnippet = true;
        try {
            editor.getText().replace(0, editor.length(), insertion.text);
        } finally {
            buffer.insertingSnippet = false;
        }
        buffer.snippetStops = insertion.stops;
        buffer.snippetStopIndex = 0;
        buffer.cursor = insertion.cursor;
        editor.setSelection(insertion.cursor);
        editor.requestFocus();
    }

    private boolean moveSnippetStop(Buffer buffer, EditText editor, boolean backwards) {
        if (buffer.snippetStops.isEmpty()) return false;
        if (backwards) {
            if (buffer.snippetStopIndex > 0) buffer.snippetStopIndex--;
        } else if (buffer.snippetStopIndex + 1 < buffer.snippetStops.size()) {
            buffer.snippetStopIndex++;
        } else {
            buffer.snippetStops.clear();
            buffer.snippetStopIndex = 0;
            return true;
        }
        EditorSnippets.Stop stop = buffer.snippetStops.get(buffer.snippetStopIndex);
        editor.setSelection(stop.start, stop.end);
        buffer.cursor = stop.start;
        return true;
    }

    private void adjustSnippetStops(Buffer buffer, int start, int before, int count) {
        if (buffer.snippetStops.isEmpty()) return;
        int changeEnd = start + before;
        int delta = count - before;
        for (EditorSnippets.Stop stop : buffer.snippetStops) {
            if (start >= stop.start && changeEnd <= stop.end) {
                stop.end += delta;
            } else if (changeEnd <= stop.start) {
                stop.start += delta;
                stop.end += delta;
            } else if (start < stop.end) {
                buffer.snippetStops = new ArrayList<>();
                buffer.snippetStopIndex = 0;
                return;
            }
        }
    }

    private void toggleFold() {
        if (activeIndex < 0 || activeIndex >= buffers.size()) {
            toast("Öffne zuerst eine Datei");
            return;
        }
        Buffer buffer = buffers.get(activeIndex);
        if (buffer.folded != null) {
            buffer.folded = null;
            render();
            return;
        }
        EditText editor = findEditor(panes, activeIndex);
        int cursor = editor == null ? buffer.cursor : editor.getSelectionStart();
        EditorFolding.FoldRange range = EditorFolding.findRange(buffer.text, cursor);
        if (range == null) {
            toast("Kein mehrzeiliger {}-Block am Cursor gefunden");
            return;
        }
        if (editor != null) buffer.cursor = editor.getSelectionStart();
        buffer.folded = range;
        render();
    }

    private Buffer activeBufferForHistory() {
        if (activeIndex < 0 || activeIndex >= buffers.size()) {
            toast("Öffne zuerst eine Datei");
            return null;
        }
        EditText editor = findEditor(panes, activeIndex);
        if (editor != null) buffers.get(activeIndex).cursor = editor.getSelectionStart();
        return buffers.get(activeIndex);
    }

    private EditText findEditor(View view, int index) {
        if (view instanceof EditText && view.getTag() instanceof Integer
                && ((Integer) view.getTag()) == index) return (EditText) view;
        if (view instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                EditText found = findEditor(group.getChildAt(i), index);
                if (found != null) return found;
            }
        }
        return null;
    }

    private void showSymbolOutline() {
        if (activeIndex < 0 || activeIndex >= buffers.size()) {
            toast("Öffne zuerst eine Datei");
            return;
        }
        Buffer buffer = buffers.get(activeIndex);
        if (buffer.folded != null) {
            toast("Entfalte den Codeblock vor der Symbolnavigation");
            return;
        }
        EditText editor = findEditor(panes, activeIndex);
        if (editor == null) {
            toast("Kein aktiver Editor");
            return;
        }
        List<EditorSymbols.Symbol> symbols = EditorSymbols.find(buffer.text);
        if (symbols.isEmpty()) {
            toast("Keine Java-Typen oder Methoden gefunden");
            return;
        }
        String[] labels = new String[symbols.size()];
        for (int i = 0; i < symbols.size(); i++) labels[i] = symbols.get(i).label();
        new AlertDialog.Builder(this).setTitle("Dateisymbole")
                .setItems(labels, (dialog, selected) -> {
                    int offset = Math.min(symbols.get(selected).offset, editor.length());
                    editor.setSelection(offset);
                    editor.requestFocus();
                    buffer.cursor = offset;
                })
                .setNegativeButton("Schließen", null)
                .show();
    }

    private void showMatchingBracket() {
        if (activeIndex < 0 || activeIndex >= buffers.size()) {
            toast("Öffne zuerst eine Datei");
            return;
        }
        Buffer buffer = buffers.get(activeIndex);
        if (buffer.folded != null) {
            toast("Entfalte den Codeblock vor der Klammersuche");
            return;
        }
        EditText editor = findEditor(panes, activeIndex);
        if (editor == null) {
            toast("Kein aktiver Editor");
            return;
        }
        int matching = EditorFolding.findMatchingBracket(buffer.text, editor.getSelectionStart());
        if (matching < 0) {
            toast("Keine passende Klammer am Cursor gefunden");
            return;
        }
        editor.setSelection(matching);
        editor.requestFocus();
        buffer.cursor = matching;
    }

    private void showGoToLine() {
        if (activeIndex < 0 || activeIndex >= buffers.size()) {
            toast("Öffne zuerst eine Datei");
            return;
        }
        EditText editor = findEditor(panes, activeIndex);
        if (editor == null) {
            toast("Kein aktiver Editor");
            return;
        }
        EditText input = new EditText(this);
        input.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        input.setSingleLine(true);
        input.setHint("Zeile 1–" + EditorLineNumbers.lineCount(editor.getText().toString()));
        new AlertDialog.Builder(this).setTitle("Gehe zu Zeile")
                .setView(input)
                .setNegativeButton("Abbrechen", null)
                .setPositiveButton("Gehe", (dialog, which) -> {
                    String value = input.getText().toString().trim();
                    int line;
                    try {
                        line = Integer.parseInt(value);
                    } catch (NumberFormatException e) {
                        toast("Bitte eine gültige Zeilennummer eingeben");
                        return;
                    }
                    int offset = EditorLineNumbers.offsetForLine(editor.getText().toString(), line);
                    if (offset < 0) {
                        toast("Zeile muss zwischen 1 und "
                                + EditorLineNumbers.lineCount(editor.getText().toString()) + " liegen");
                        return;
                    }
                    editor.requestFocus();
                    editor.setSelection(offset);
                }).show();
        input.requestFocus();
    }

    private void updateTabLabel(int index) {
        if (index >= tabs.getChildCount()) return;
        Button tab = (Button) tabs.getChildAt(index);
        tab.setText((buffers.get(index).dirty() ? "● " : "") + new File(buffers.get(index).path).getName());
    }

    private void closeBuffer(int index) {
        Buffer buffer = buffers.get(index);
        if (buffer.dirty()) {
            new AlertDialog.Builder(this).setTitle("Ungespeicherte Änderung")
                    .setMessage(buffer.path + " verwerfen?")
                    .setNegativeButton("Abbrechen", null)
                    .setPositiveButton("Verwerfen", (d, w) -> removeBuffer(index)).show();
        } else removeBuffer(index);
    }

    private void removeBuffer(int index) {
        buffers.remove(index);
        if (activeIndex >= buffers.size()) activeIndex = Math.max(0, buffers.size() - 1);
        split = false;
        splitIndex = -1;
        render();
    }

    private void toggleBreakpoint() {
        if (activeIndex < 0 || activeIndex >= buffers.size()) return;
        EditText activeEditor = findEditor(panes, activeIndex);
        if (activeEditor == null) { toast("Kein aktiver Editor"); return; }
        String text = activeEditor.getText().toString();
        int offset = Math.max(0, activeEditor.getSelectionStart());
        int line = 1;
        for (int i = 0; i < Math.min(offset, text.length()); i++)
            if (text.charAt(i) == '\n') line++;
        Buffer buffer = buffers.get(activeIndex);
        String project = workspace.getActiveProject();
        boolean enabled = breakpoints.toggle(project == null ? "" : project, buffer.path, line);
        toast((enabled ? "🔴 Breakpoint gesetzt" : "Breakpoint entfernt") + ": " + buffer.path + ":" + line);
    }

    private void saveBuffer(int index) {
        if (index < 0 || index >= buffers.size()) return;
        Buffer buffer = buffers.get(index);
        try {
            byte[] disk = readBufferBytes(buffer);
            if (disk == null) { toast("Datei wurde entfernt: " + buffer.path); return; }
            if (!Arrays.equals(buffer.originalBytes, disk)) {
                new AlertDialog.Builder(this).setTitle("Datei wurde extern geändert")
                        .setMessage(buffer.path + " trotzdem mit dem Editorinhalt überschreiben?")
                        .setNegativeButton("Abbrechen", null)
                        .setPositiveButton("Überschreiben", (d, w) -> writeBuffer(buffer)).show();
                return;
            }
            writeBuffer(buffer);
        } catch (IOException e) { toast("Speichern fehlgeschlagen: " + e.getMessage()); }
    }

    private void writeBuffer(Buffer buffer) {
        buffer.saving = true;
        try {
            byte[] encoded = EditorFileFormat.encode(buffer.text, buffer.encoding,
                    buffer.lineEnding, buffer.utf8Bom);
            workspace.writeFile(buffer.file, encoded);
            buffer.original = buffer.text;
            buffer.originalBytes = encoded.clone();
            buffer.originalEncoding = buffer.encoding;
            buffer.originalLineEnding = buffer.lineEnding;
            buffer.originalUtf8Bom = buffer.utf8Bom;
            saveBufferFormat(buffer);
            scheduleRecoverySave();
            render();
            toast("Gespeichert: " + buffer.path);
            recordActivity(LocalActivityLog.Action.FILE_SAVED);
        } catch (Exception e) { toast("Speichern fehlgeschlagen: " + e.getMessage()); }
        finally { buffer.saving = false; }
    }

    private void saveAll() {
        List<Buffer> dirty = new ArrayList<>();
        List<String> conflicts = new ArrayList<>();
        try {
            for (Buffer buffer : buffers) {
                if (!buffer.dirty()) continue;
                dirty.add(buffer);
                byte[] disk = readBufferBytes(buffer);
                if (disk == null || !Arrays.equals(buffer.originalBytes, disk))
                    conflicts.add(buffer.path);
            }
        } catch (IOException e) {
            toast("Speichern fehlgeschlagen: " + e.getMessage());
            return;
        }
        if (dirty.isEmpty()) { toast("Alle Dateien sind gespeichert"); return; }
        if (!conflicts.isEmpty()) {
            new AlertDialog.Builder(this).setTitle("Externe Änderungen erkannt")
                    .setMessage("Trotzdem alle offenen Änderungen speichern und folgende Dateien überschreiben?\n"
                            + String.join("\n", conflicts))
                    .setNegativeButton("Abbrechen", null)
                    .setPositiveButton("Überschreiben", (d, w) -> writeAll(dirty)).show();
        } else writeAll(dirty);
    }

    private void writeAll(List<Buffer> dirty) {
        try {
            for (Buffer buffer : dirty) {
                buffer.saving = true;
                try {
                    byte[] encoded = EditorFileFormat.encode(buffer.text, buffer.encoding,
                            buffer.lineEnding, buffer.utf8Bom);
                    workspace.writeFile(buffer.file, encoded);
                    buffer.original = buffer.text;
                    buffer.originalBytes = encoded.clone();
                    buffer.originalEncoding = buffer.encoding;
                    buffer.originalLineEnding = buffer.lineEnding;
                    buffer.originalUtf8Bom = buffer.utf8Bom;
                    saveBufferFormat(buffer);
                    recordActivity(LocalActivityLog.Action.FILE_SAVED);
                } finally {
                    buffer.saving = false;
                }
            }
            scheduleRecoverySave();
            render();
            toast(dirty.size() + " Dateien gespeichert");
        } catch (Exception e) { toast("Speichern fehlgeschlagen: " + e.getMessage()); }
    }

    private void toast(String message) { Toast.makeText(this, message, Toast.LENGTH_LONG).show(); }

    private void recordActivity(LocalActivityLog.Action action) {
        try {
            LocalActivityLog.record(this, action);
        } catch (RuntimeException e) {
            toast("Aktivitätsprotokoll konnte nicht aktualisiert werden: " + e.getMessage());
        }
    }

    @Override public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (hasPrimaryModifier(event)) {
            if (keyCode == KeyEvent.KEYCODE_S && event.isShiftPressed()) {
                saveAll();
                return true;
            }
            if (keyCode == KeyEvent.KEYCODE_S) {
                saveBuffer(activeIndex);
                return true;
            }
            if (keyCode == KeyEvent.KEYCODE_O) {
                showFilePicker();
                return true;
            }
            if (keyCode == KeyEvent.KEYCODE_G) {
                showGoToLine();
                return true;
            }
            if (keyCode == KeyEvent.KEYCODE_P) {
                showParameterHelp();
                return true;
            }
            if (keyCode == KeyEvent.KEYCODE_F) {
                showCompletions();
                return true;
            }
        }
        if (keyCode == KeyEvent.KEYCODE_F2) {
            showQuickInfo();
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    private String recoveryProject() {
        String project = workspace.getActiveProject();
        return project == null ? "" : project;
    }

    private boolean hasPrimaryModifier(KeyEvent event) {
        return EditorKeymap.isPrimaryModifierPressed(event.isCtrlPressed(),
                event.isMetaPressed(), shortcutModifier);
    }

    private void offerRecovery() {
        final List<EditorRecoveryStore.Draft> drafts;
        try { drafts = recoveryStore.load(recoveryProject()); }
        catch (IOException e) {
            toast("Wiederherstellung konnte nicht gelesen werden: " + e.getMessage());
            recoveryHandled = true;
            openInitialFileOrPicker();
            return;
        }
        if (drafts.isEmpty()) {
            recoveryHandled = true;
            openInitialFileOrPicker();
            return;
        }
        new AlertDialog.Builder(this).setTitle("Ungespeicherte Entwürfe gefunden")
                .setMessage(drafts.size() + " Dateiänderungen aus einer früheren Sitzung wiederherstellen?")
                .setCancelable(false)
                .setNegativeButton("Verwerfen", (d, w) -> {
                    recoveryHandled = true;
                    try { recoveryStore.clear(recoveryProject()); }
                    catch (IOException e) { toast("Entwürfe konnten nicht gelöscht werden: " + e.getMessage()); }
                    openInitialFileOrPicker();
                })
                .setPositiveButton("Wiederherstellen", (d, w) -> {
                    recoveryHandled = true;
                    restoreDrafts(drafts);
                    openInitialFileOrPicker();
                }).show();
    }

    private void restoreDrafts(List<EditorRecoveryStore.Draft> drafts) {
        int restored = 0;
        for (EditorRecoveryStore.Draft draft : drafts) {
            try {
                File file = workspace.resolve(draft.path);
                if (!file.isFile() || file.length() > 512 * 1024 || !isEditorTextFile(file))
                    continue;
                String normalized = workspace.relPath(file);
                boolean alreadyOpen = false;
                for (Buffer buffer : buffers) if (buffer.path.equals(normalized)) { alreadyOpen = true; break; }
                Buffer restoredBuffer = alreadyOpen ? null : readBuffer(file, normalized);
                if (!alreadyOpen && !restoredBuffer.text.equals(draft.content)) {
                    restoredBuffer.original = draft.original;
                    restoredBuffer.history.record(draft.content);
                    buffers.add(restoredBuffer);
                    Buffer buffer = buffers.get(buffers.size() - 1);
                    loadPinnedState(buffer);
                    buffer.text = draft.content;
                    activeIndex = buffers.size() - 1;
                    recordRecentPath(normalized);
                    restored++;
                }
            } catch (Exception e) {
                toast("Entwurf übersprungen (" + draft.path + "): " + e.getMessage());
            }
        }
        render();
        if (restored > 0) toast(restored + " Entwurf/Entwürfe wiederhergestellt");
        scheduleRecoverySave();
    }

    private void openInitialFileOrPicker() {
        String first = getIntent().getStringExtra("file");
        if (first != null && !first.isEmpty()) openFile(first);
        if (buffers.isEmpty()) showFilePicker();
    }

    private void scheduleRecoverySave() {
        if (pendingRecoverySave != null) recoveryHandler.removeCallbacks(pendingRecoverySave);
        pendingRecoverySave = this::enqueueRecoverySave;
        recoveryHandler.postDelayed(pendingRecoverySave, 600);
    }

    private void enqueueRecoverySave() {
        List<EditorRecoveryStore.Draft> drafts = new ArrayList<>();
        for (Buffer buffer : buffers) {
            if (buffer.dirty())
                drafts.add(new EditorRecoveryStore.Draft(buffer.path, buffer.original, buffer.text));
        }
        String project = recoveryProject();
        recoveryExecutor.execute(() -> {
            try { recoveryStore.save(project, drafts); }
            catch (IOException e) {
                runOnUiThread(() -> {
                    if (!isFinishing()) toast("Autosave fehlgeschlagen: " + e.getMessage());
                });
            }
        });
    }

    @Override protected void onStop() {
        for (FileObserver observer : fileObservers.values()) observer.stopWatching();
        fileObservers.clear();
        if (pendingRecoverySave != null) recoveryHandler.removeCallbacks(pendingRecoverySave);
        if (recoveryHandled) enqueueRecoverySave();
        super.onStop();
    }

    @Override protected void onStart() {
        super.onStart();
        if (!buffers.isEmpty()) refreshFileObservers();
    }

    @Override protected void onDestroy() {
        recoveryHandler.removeCallbacksAndMessages(null);
        recoveryExecutor.shutdown();
        super.onDestroy();
    }

    @Override public void onBackPressed() {
        for (Buffer buffer : buffers) {
            if (buffer.dirty()) {
                new AlertDialog.Builder(this).setTitle("Ungespeicherte Dateien")
                        .setMessage("Änderungen speichern, bevor der Editor geschlossen wird?")
                        .setNegativeButton("Schließen", (d, w) -> finish())
                        .setNeutralButton("Abbrechen", null)
                        .setPositiveButton("Speichern", (d, w) -> { saveAll(); })
                        .show();
                return;
            }
        }
        super.onBackPressed();
    }
}
