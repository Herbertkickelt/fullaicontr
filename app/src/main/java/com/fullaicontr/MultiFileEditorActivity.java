package com.fullaicontr;

import android.app.AlertDialog;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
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
import java.util.List;

/** Multi-file workspace editor with session tabs, optional split pane and conflict-aware saves. */
public class MultiFileEditorActivity extends AppCompatActivity {
    private Workspace workspace;
    private final List<Buffer> buffers = new ArrayList<>();
    private LinearLayout tabs;
    private LinearLayout panes;
    private BreakpointManager breakpoints;
    private boolean split;
    private int activeIndex;
    private int splitIndex = -1;

    private static final class Buffer {
        final File file;
        final String path;
        String original;
        String text;
        Buffer(File file, String path, String content) {
            this.file = file; this.path = path; this.original = content; this.text = content;
        }
        boolean dirty() { return !original.equals(text); }
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        workspace = Workspace.forContext(this);
        breakpoints = new BreakpointManager(this);
        try { workspace.setActiveProject(new Prefs(this).getActiveProject()); }
        catch (Exception e) { workspace.clearActiveProject(); }
        buildUi();
        String first = getIntent().getStringExtra("file");
        if (first != null && !first.isEmpty()) openFile(first);
        if (buffers.isEmpty()) showFilePicker();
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
        addAction(actions, "Split", v -> toggleSplit());
        addAction(actions, "Speichern", v -> saveBuffer(activeIndex));
        addAction(actions, "Alle speichern", v -> saveAll());
        addAction(actions, "Breakpoint", v -> toggleBreakpoint());
        root.addView(actions);

        ScrollView tabScroll = new ScrollView(this);
        tabScroll.setHorizontalScrollBarEnabled(true);
        tabScroll.setFillViewport(false);
        tabs = new LinearLayout(this);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        tabScroll.addView(tabs);
        root.addView(tabScroll);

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

    private void openFile(String path) {
        try {
            File file = workspace.resolve(path);
            if (!file.isFile() || file.length() > 512 * 1024 || !WorkspaceIdeTools.isTextFile(file)) {
                toast("Datei fehlt oder ist größer als 512 KiB");
                return;
            }
            String normalized = workspace.relPath(file);
            for (int i = 0; i < buffers.size(); i++) {
                if (buffers.get(i).path.equals(normalized)) { select(i); return; }
            }
            buffers.add(new Buffer(file, normalized, workspace.readFile(file)));
            activeIndex = buffers.size() - 1;
            render();
        } catch (Exception e) { toast("Datei konnte nicht geöffnet werden: " + e.getMessage()); }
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
        for (int i = 0; i < buffers.size(); i++) {
            final int index = i;
            Button tab = new Button(this);
            tab.setText((buffers.get(i).dirty() ? "● " : "") + new File(buffers.get(i).path).getName());
            tab.setOnClickListener(v -> select(index));
            tab.setOnLongClickListener(v -> {
                closeBuffer(index);
                return true;
            });
            tabs.addView(tab);
        }
        panes.removeAllViews();
        if (buffers.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("Öffne eine Datei. Lange auf einen Tab drücken, um ihn zu schließen.");
            panes.addView(empty);
            return;
        }
        panes.addView(editorFor(activeIndex), new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.MATCH_PARENT, split ? 1 : 1));
        if (split && splitIndex >= 0 && splitIndex < buffers.size() && splitIndex != activeIndex)
            panes.addView(editorFor(splitIndex), new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.MATCH_PARENT, 1));
    }

    private EditText editorFor(int index) {
        Buffer buffer = buffers.get(index);
        EditText editor = new EditText(this);
        editor.setGravity(android.view.Gravity.TOP | android.view.Gravity.START);
        editor.setTypeface(android.graphics.Typeface.MONOSPACE);
        editor.setTextSize(13);
        editor.setHorizontallyScrolling(true);
        editor.setText(buffer.text);
        editor.setTag(index);
        editor.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                buffer.text = s.toString();
                updateTabLabel(index);
            }
            @Override public void afterTextChanged(Editable s) { }
        });
        return editor;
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
        EditText activeEditor = null;
        for (int i = 0; i < panes.getChildCount(); i++) {
            View child = panes.getChildAt(i);
            if (child instanceof EditText && ((Integer) child.getTag()) == activeIndex) {
                activeEditor = (EditText) child;
                break;
            }
        }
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
            render();
            toast(dirty.size() + " Dateien gespeichert");
        } catch (IOException e) { toast("Speichern fehlgeschlagen: " + e.getMessage()); }
    }

    private void toast(String message) { Toast.makeText(this, message, Toast.LENGTH_LONG).show(); }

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
