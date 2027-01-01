package com.fullaicontr;

import android.app.AlertDialog;
import android.os.Bundle;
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
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Multi-file workspace editor with session tabs, optional split pane and conflict-aware saves. */
public class MultiFileEditorActivity extends AppCompatActivity {
    private Workspace workspace;
    private final List<Buffer> buffers = new ArrayList<>();
    private LinearLayout tabs;
    private LinearLayout panes;
    private LinearLayout breadcrumbs;
    private BreakpointManager breakpoints;
    private EditorRecoveryStore recoveryStore;
    private final Handler recoveryHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService recoveryExecutor = Executors.newSingleThreadExecutor();
    private Runnable pendingRecoverySave;
    private boolean split;
    private boolean recoveryHandled;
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
        List<EditorSnippets.Stop> snippetStops = new ArrayList<>();
        int snippetStopIndex;
        boolean insertingSnippet;
        Buffer(File file, String path, String content) {
            this.file = file; this.path = path; this.original = content; this.text = content;
            this.history = new EditorHistory(content);
        }
        boolean dirty() { return !original.equals(text); }
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        workspace = Workspace.forContext(this);
        breakpoints = new BreakpointManager(this);
        recoveryStore = new EditorRecoveryStore(getFilesDir());
        try { workspace.setActiveProject(new Prefs(this).getActiveProject()); }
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
        LinearLayout foldActions = new LinearLayout(this);
        foldActions.setOrientation(LinearLayout.HORIZONTAL);
        addAction(foldActions, "Codeblock falten / entfalten", v -> toggleFold());
        addAction(foldActions, "Formatieren", v -> showFormatOptions());
        addAction(foldActions, "Quick-Fix", v -> showQuickFix());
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

        panes = new LinearLayout(this);
        panes.setOrientation(LinearLayout.HORIZONTAL);
        root.addView(panes, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        setContentView(root);
    }

    private void addAction(LinearLayout parent, String label, View.OnClickListener listener) {
        Button button = new Button(this);
        button.setText(label);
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
                if (file.isFile() && file.length() <= 512 * 1024 && WorkspaceIdeTools.isTextFile(file))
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
                } else if (entry.length() <= 512 * 1024 && WorkspaceIdeTools.isTextFile(entry)) {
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
            if (!file.isFile() || file.length() > 512 * 1024 || !WorkspaceIdeTools.isTextFile(file)) {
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
            Buffer buffer = new Buffer(file, normalized, workspace.readFile(file));
            loadPinnedState(buffer);
            buffers.add(buffer);
            activeIndex = buffers.size() - 1;
            recordRecentPath(normalized);
            render();
        } catch (Exception e) { toast("Datei konnte nicht geöffnet werden: " + e.getMessage()); }
    }

    private void loadPinnedState(Buffer buffer) {
        buffer.pinned = editorTabPreferences().getBoolean(pinnedKey(buffer.path), false);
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
            Button tab = new Button(this);
            Buffer buffer = buffers.get(index);
            tab.setText((buffer.pinned ? "📌 " : "")
                    + (buffer.dirty() ? "● " : "") + new File(buffer.path).getName());
            tab.setOnClickListener(v -> select(selectedIndex));
            tab.setOnLongClickListener(v -> {
                if (buffers.get(selectedIndex).pinned) {
                    toast("Angeheftete Tabs erst lösen, bevor sie geschlossen werden");
                    return true;
                }
                closeBuffer(selectedIndex);
                return true;
            });
            tabs.addView(tab);
        }
        renderBreadcrumbs();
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

    private void addBreadcrumb(String label, Runnable action) {
        Button crumb = new Button(this);
        crumb.setText(label);
        crumb.setOnClickListener(v -> action.run());
        breadcrumbs.addView(crumb, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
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
        EditText editor = new EditText(this);
        editor.setGravity(android.view.Gravity.TOP | android.view.Gravity.START);
        editor.setTypeface(android.graphics.Typeface.MONOSPACE);
        editor.setTextSize(13);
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
                scheduleRecoverySave();
            }
            @Override public void afterTextChanged(Editable s) { }
        });
        editor.setSelection(Math.min(buffer.cursor, editor.length()));
        editor.setOnKeyListener((view, keyCode, event) -> {
            if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
            if (event.isCtrlPressed()) {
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
        if (event.isCtrlPressed()) {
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
            String disk = buffer.file.isFile() ? workspace.readFile(buffer.file) : null;
            if (disk == null) { toast("Datei wurde entfernt: " + buffer.path); return; }
            if (!buffer.original.equals(disk)) {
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
        try {
            workspace.writeFile(buffer.file, buffer.text);
            buffer.original = buffer.text;
            scheduleRecoverySave();
            render();
            toast("Gespeichert: " + buffer.path);
        } catch (IOException e) { toast("Speichern fehlgeschlagen: " + e.getMessage()); }
    }

    private void saveAll() {
        List<Buffer> dirty = new ArrayList<>();
        List<String> conflicts = new ArrayList<>();
        try {
            for (Buffer buffer : buffers) {
                if (!buffer.dirty()) continue;
                dirty.add(buffer);
                String disk = buffer.file.isFile() ? workspace.readFile(buffer.file) : null;
                if (disk == null || !buffer.original.equals(disk)) conflicts.add(buffer.path);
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
                workspace.writeFile(buffer.file, buffer.text);
                buffer.original = buffer.text;
            }
            scheduleRecoverySave();
            render();
            toast(dirty.size() + " Dateien gespeichert");
        } catch (IOException e) { toast("Speichern fehlgeschlagen: " + e.getMessage()); }
    }

    private void toast(String message) { Toast.makeText(this, message, Toast.LENGTH_LONG).show(); }

    @Override public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (event.isCtrlPressed()) {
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
        }
        return super.onKeyDown(keyCode, event);
    }

    private String recoveryProject() {
        String project = workspace.getActiveProject();
        return project == null ? "" : project;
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
                if (!file.isFile() || file.length() > 512 * 1024 || !WorkspaceIdeTools.isTextFile(file))
                    continue;
                String normalized = workspace.relPath(file);
                boolean alreadyOpen = false;
                for (Buffer buffer : buffers) if (buffer.path.equals(normalized)) { alreadyOpen = true; break; }
                if (!alreadyOpen && !workspace.readFile(file).equals(draft.content)) {
                    buffers.add(new Buffer(file, normalized, draft.original));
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
        if (pendingRecoverySave != null) recoveryHandler.removeCallbacks(pendingRecoverySave);
        if (recoveryHandled) enqueueRecoverySave();
        super.onStop();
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
