package com.fullaicontr;

import android.app.AlertDialog;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.Toolbar;
import com.fullaicontr.tools.RunTools;
import com.fullaicontr.tools.ToolResult;
import org.json.JSONObject;

/** Bounded local command console backed by RunTools safety rules. */
public class TerminalActivity extends AppCompatActivity {
    private Workspace workspace;
    private Prefs prefs;
    private TextView output;
    private EditText command;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = new Prefs(this);
        workspace = Workspace.forContext(this);
        try { workspace.setActiveProject(prefs.getActiveProject()); }
        catch (Exception e) { workspace.clearActiveProject(); }
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        Toolbar toolbar = new Toolbar(this);
        toolbar.setTitle("🖥 Lokales Terminal");
        toolbar.setNavigationIcon(android.R.drawable.ic_media_previous);
        toolbar.setNavigationOnClickListener(v -> finish());
        root.addView(toolbar);

        TextView hint = new TextView(this);
        hint.setText("Projekt-Root · Shell-Nesting und destruktive Befehle sind blockiert");
        hint.setPadding(24, 12, 24, 12);
        root.addView(hint);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        output = new TextView(this);
        output.setTypeface(android.graphics.Typeface.MONOSPACE);
        output.setTextSize(12);
        output.setTextIsSelectable(true);
        output.setPadding(24, 12, 24, 24);
        output.setText("$");
        scroll.addView(output);
        root.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));

        LinearLayout controls = new LinearLayout(this);
        controls.setOrientation(LinearLayout.HORIZONTAL);
        command = new EditText(this);
        command.setSingleLine(true);
        command.setHint("Befehl und Argumente");
        command.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_VARIATION_URI
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        controls.addView(command, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        Button run = new Button(this);
        run.setText("Ausführen");
        run.setOnClickListener(v -> execute());
        controls.addView(run);
        root.addView(controls);
        setContentView(root);
    }

    private void execute() {
        String text = command.getText().toString().trim();
        if (text.isEmpty()) return;
        command.setEnabled(false);
        output.append("\n$ " + text);
        new Thread(() -> {
            JSONObject args = new JSONObject();
            try { args.put("command", text); } catch (Exception ignored) { }
            ToolResult result = RunTools.run(workspace, args);
            runOnUiThread(() -> {
                output.append("\n" + result.output);
                command.setText("");
                command.setEnabled(true);
            });
        }, "terminal-run").start();
    }
}
