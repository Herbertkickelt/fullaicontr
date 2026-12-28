package com.fullaicontr;
import android.app.AlertDialog;
import android.content.Context;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.List;

/** Eigene Provider anlegen / bearbeiten / loeschen - inkl. Protokoll-Typ (openai|gemini|anthropic|local|uai). */
public class ProviderManagerDialog {
    public interface OnProviderSaved { void onSaved(); }

    private static final String[] TYPE_LABELS = {
            "OpenAI-kompatibel (/chat/completions)",
            "Google Gemini nativ (:generateContent)",
            "Anthropic Messages API (/v1/messages)",
            "llama.cpp lokal (/completion)",
            "Uncensored.ai (Supabase, Login email:passwort)",
            "HF Space Gradio (anonym, ohne Key)"
    };
    private static final String[] TYPES = {"openai", "gemini", "anthropic", "local", "uai", "gradio"};

    public static void show(Context ctx, Prefs prefs, OnProviderSaved callback) {
        List<CustomProvider> existing = prefs.getCustomProviders();
        List<String> labels = new ArrayList<>();
        List<Integer> actions = new ArrayList<>();   // -1 = neu, sonst Index in existing
        labels.add("➕ Neuen Provider anlegen"); actions.add(-1);
        for (int i = 0; i < existing.size(); i++) {
            CustomProvider cp = existing.get(i);
            labels.add("✏️ " + cp.name + "  ·  " + cp.model + "  ·  " + cp.type); actions.add(i);
        }
        new AlertDialog.Builder(ctx)
                .setTitle("➕ Eigene Provider")
                .setItems(labels.toArray(new String[0]), (d, which) -> {
                    int idx = actions.get(which);
                    if (idx < 0) editDialog(ctx, prefs, null, callback);
                    else editDialog(ctx, prefs, existing.get(idx), callback);
                })
                .setNegativeButton("Schließen", null)
                .show();
    }

    private static void editDialog(Context ctx, Prefs prefs, CustomProvider cp, OnProviderSaved callback) {
        boolean isNew = cp == null;
        LinearLayout root = new LinearLayout(ctx); root.setOrientation(LinearLayout.VERTICAL); root.setPadding(30,30,30,30);
        float dp = ctx.getResources().getDisplayMetrics().density;

        TextView hdr = new TextView(ctx);
        hdr.setText(isNew ? "Neuer Provider" : "Provider bearbeiten: " + cp.name);
        hdr.setTextSize(15); hdr.setPadding(0,0,0,(int)(8*dp)); root.addView(hdr);

        EditText nameInput = new EditText(ctx); nameInput.setHint("Name (z.B. Mein Server)"); root.addView(nameInput);
        EditText urlInput = new EditText(ctx); urlInput.setHint("Basis-URL (z.B. https://api.example.com/v1)"); root.addView(urlInput);

        Spinner typeSpinner = new Spinner(ctx);
        typeSpinner.setAdapter(new ArrayAdapter<>(ctx, android.R.layout.simple_spinner_dropdown_item, TYPE_LABELS));
        root.addView(typeSpinner);

        TextView typeHint = new TextView(ctx);
        typeHint.setTextSize(11); typeHint.setTextColor(0xFF888888); root.addView(typeHint);

        EditText keyInput = new EditText(ctx); keyInput.setHint("API-Key (leer = keiner nötig)"); root.addView(keyInput);
        EditText modelInput = new EditText(ctx); modelInput.setHint("Modell"); root.addView(modelInput);

        Spinner catSpinner = new Spinner(ctx);
        catSpinner.setAdapter(new ArrayAdapter<>(ctx, android.R.layout.simple_spinner_dropdown_item, new String[]{"Chat","Coding","Bild"}));
        root.addView(catSpinner);

        String[] hints = {
                "Standard für fast alle APIs: OpenAI, OpenRouter, Groq, DeepSeek, Together, Ollama, LM Studio, vLLM …",
                "Nur Google AI Studio: https://generativelanguage.googleapis.com/v1beta",
                "Nur Anthropic: https://api.anthropic.com/v1",
                "llama.cpp-Server auf dem Gerät: http://127.0.0.1:8080",
                "Key = 'email:passwort' des uncensored.ai-Accounts (3 Antworten/Tag gratis)",
                "HF Space mit Gradio-Chat (/chat, Text zuerst): https://<owner>-<space>.hf.space - anonym, optional HF-Token"
        };
        typeSpinner.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(android.widget.AdapterView<?> p, android.view.View v, int pos, long id) {
                typeHint.setText(hints[pos]);
                boolean noKey = TYPES[pos].equals("local") || TYPES[pos].equals("gradio");
                keyInput.setEnabled(!noKey || TYPES[pos].equals("gradio"));
                keyInput.setHint(TYPES[pos].equals("uai") ? "email:passwort" : (TYPES[pos].equals("gradio") ? "HF-Token (optional)" : (noKey ? "nicht nötig" : "API-Key")));
                if (isNew) {
                    if (TYPES[pos].equals("local")) { urlInput.setText("http://127.0.0.1:8080"); modelInput.setText(""); }
                    else if (TYPES[pos].equals("gemini")) urlInput.setText("https://generativelanguage.googleapis.com/v1beta");
                    else if (TYPES[pos].equals("anthropic")) urlInput.setText("https://api.anthropic.com/v1");
                    else if (TYPES[pos].equals("uai")) { urlInput.setText("https://xpasfhcxsldtjymqemey.supabase.co"); modelInput.setText("default"); }
                    else if (TYPES[pos].equals("gradio")) { urlInput.setText(ApiClient.HF_GEMMA_HOST); modelInput.setText("gemma-4-31b-uncensored"); }
                }
            }
            @Override public void onNothingSelected(android.widget.AdapterView<?> p) {}
        });

        if (!isNew) {
            nameInput.setText(cp.name); urlInput.setText(cp.baseUrl); keyInput.setText(cp.apiKey == null ? "" : cp.apiKey); modelInput.setText(cp.model);
            int t = 0; for (int i = 0; i < TYPES.length; i++) if (TYPES[i].equals(cp.type)) t = i;
            typeSpinner.setSelection(t);
            String[] cats = {"chat","coding","image"};
            int c = 0; for (int i = 0; i < cats.length; i++) if (cats[i].equals(cp.category)) c = i;
            catSpinner.setSelection(c);
        }

        AlertDialog.Builder b = new AlertDialog.Builder(ctx)
                .setTitle(isNew ? "Provider hinzufügen" : "Provider bearbeiten")
                .setView(wrap(ctx, root))
                .setPositiveButton(isNew ? "Hinzufügen" : "Speichern", (d,w) -> {
                    String name = nameInput.getText().toString().trim();
                    String url = urlInput.getText().toString().trim();
                    String key = keyInput.isEnabled() ? keyInput.getText().toString().trim() : "";
                    String model = modelInput.getText().toString().trim();
                    String type = TYPES[typeSpinner.getSelectedItemPosition()];
                    String category = new String[]{"chat","coding","image"}[catSpinner.getSelectedItemPosition()];
                    if (name.isEmpty() || url.isEmpty() || (model.isEmpty() && !type.equals("local"))) {
                        Toast.makeText(ctx, "Name, URL und Modell benötigt.", Toast.LENGTH_SHORT).show(); return;
                    }
                    List<CustomProvider> list = prefs.getCustomProviders();
                    List<CustomProvider> out = new ArrayList<>();
                    String replaceName = isNew ? name : cp.name;       // beim Bearbeiten: alte Version raus, neue rein
                    for (CustomProvider x : list) if (!x.name.equals(replaceName)) out.add(x);
                    out.add(new CustomProvider(name, url, key, model, category, type));
                    prefs.setCustomProviders(out);
                    Toast.makeText(ctx, "Provider \"" + name + "\" gespeichert.", Toast.LENGTH_SHORT).show();
                    if (callback != null) callback.onSaved();
                })
                .setNeutralButton(isNew ? "Abbrechen" : "Löschen", (d,w) -> {
                    if (isNew) return;
                    List<CustomProvider> out = new ArrayList<>();
                    for (CustomProvider x : prefs.getCustomProviders()) if (!x.name.equals(cp.name)) out.add(x);
                    prefs.setCustomProviders(out);
                    Toast.makeText(ctx, "Provider \"" + cp.name + "\" gelöscht.", Toast.LENGTH_SHORT).show();
                    if (callback != null) callback.onSaved();
                })
                .setNegativeButton("Abbrechen", null);
        b.show();
    }

    private static android.view.View wrap(Context ctx, LinearLayout root) {
        android.widget.ScrollView sc = new android.widget.ScrollView(ctx);
        sc.addView(root);
        return sc;
    }
}
