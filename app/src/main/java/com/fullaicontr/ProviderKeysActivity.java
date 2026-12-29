package com.fullaicontr;

import android.app.AlertDialog;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.appcompat.widget.Toolbar;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

/**
 * API-Keys eintragen (Nutzeranforderung): EIN extra Screen, der ALLE Provider zeigt —
 * pro Provider NUR ein Key-Feld (Auto-Save, keine URLs/Modelle/sonstiges einzutragen).
 * Speicherung: EncryptedSharedPreferences + Auto-Sync zur Sicherungsdatei.
 */
public class ProviderKeysActivity extends AppCompatActivity {

    private Prefs prefs;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = new Prefs(this);
        if (prefs.getDarkMode()) AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES);
        else AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_NO);
        CrashLog.install(this);
        setContentView(R.layout.activity_provider_keys);

        Toolbar toolbar = findViewById(R.id.toolbar);
        setSupportActionBar(toolbar);
        if (getSupportActionBar() != null) getSupportActionBar().setDisplayHomeAsUpEnabled(true);
        toolbar.setNavigationOnClickListener(v -> finish());

        LinearLayout rows = findViewById(R.id.keyRows);
        java.util.List<String> providers = ApiClient.getAllProviderNames(prefs);
        java.util.Collections.sort(providers, String.CASE_INSENSITIVE_ORDER);

        rows.addView(note("API-Key eintragen — wird automatisch gespeichert. Reihenfolge beim Agent: getestete Gratis-Anbieter zuerst (unger filterbar in den Einstellungen)."));

        for (String prov : providers) {
            ProviderInfo info = ApiClient.getProviderInfo(prov, prefs);
            boolean needs = ApiClient.needsKey(prov, prefs);
            String key = ApiClient.keyFor(prov, prefs);

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.VERTICAL);
            int pad = (int) (8 * getResources().getDisplayMetrics().density);
            row.setPadding(0, pad, 0, pad);

            TextView name = new TextView(this);
            String status = !needs ? "🟢 ohne Key nutzbar" : (!key.isEmpty() ? "🟡 Key vorhanden" : "⚪ Key fehlt");
            name.setText(prov + "  ·  " + status);
            name.setTextSize(14);
            name.setTypeface(null, android.graphics.Typeface.BOLD);
            row.addView(name);
            if (info != null && info.freeInfo != null && !info.freeInfo.isEmpty()) {
                TextView fi = new TextView(this);
                fi.setText("  ↳ " + info.freeInfo);
                fi.setTextSize(11);
                row.addView(fi);
            }

            EditText keyInput = new EditText(this);
            keyInput.setHint(needs ? "API-Key hier eintragen" : "(optional — normalerweise leer lassen)");
            keyInput.setText(key);
            keyInput.setTextSize(13);
            keyInput.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
            row.addView(keyInput);

            // 💾 Auto-Save: 500 ms nach dem Tippen wird der Key automatisch gespeichert
            final String[] lastSaved = {key};
            keyInput.addTextChangedListener(new TextWatcher() {
                private final android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
                private Runnable pending;
                @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
                @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
                @Override public void afterTextChanged(Editable s) {
                    if (pending != null) h.removeCallbacks(pending);
                    pending = () -> {
                        String v = keyInput.getText().toString().trim();
                        if (v.equals(lastSaved[0])) return;   // nur bei echter Änderung
                        prefs.setApiKey(prov, v);
                        lastSaved[0] = v;
                        name.setText(prov + "  ·  " + (!needs ? "🟢 ohne Key nutzbar" : (v.isEmpty() ? "⚪ Key fehlt" : "🟡 Key vorhanden")));
                        // Sofort-Sync zur Sicherungsdatei (falls eingerichtet)
                        autoSync();
                    };
                    h.postDelayed(pending, 500);
                }
                private ProviderKeysActivity this2() { return ProviderKeysActivity.this; }
            });

            row.setBackgroundResource(R.drawable.chip_bg);
            rows.addView(row);
        }

        if (providers.isEmpty()) rows.addView(note("Keine Provider gefunden."));
    }

    private TextView note(String text) {
        TextView t = new TextView(this);
        t.setText(text); t.setTextSize(12);
        t.setPadding(0, (int) (8 * getResources().getDisplayMetrics().density), 0, 0);
        return t;
    }

    /** Sicherungsdatei sofort aktualisieren (falls eingerichtet). */
    private void autoSync() {
        String bUri = prefs.getBackupUri();
        if (bUri == null || bUri.isEmpty()) return;
        try (java.io.OutputStream os = getContentResolver().openOutputStream(android.net.Uri.parse(bUri))) {
            if (os == null) return;
            os.write(KeyBackup.buildJson(prefs.dumpProviderPrefs(), prefs.getRawPref("custom_providers"),
                    prefs.getRawPref("custom_personalities")).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            os.flush();
        } catch (Exception ignored) { }
    }

    @Override
    protected void onPause() {
        super.onPause();
        String bUri = prefs.getBackupUri();
        if (bUri != null && !bUri.isEmpty()) {
            try (java.io.OutputStream os = getContentResolver().openOutputStream(android.net.Uri.parse(bUri))) {
                if (os != null) {
                    os.write(KeyBackup.buildJson(prefs.dumpProviderPrefs(), prefs.getRawPref("custom_providers"),
                            prefs.getRawPref("custom_personalities")).getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    os.flush();
                }
            } catch (Exception ignored) { }
        }
    }
}
