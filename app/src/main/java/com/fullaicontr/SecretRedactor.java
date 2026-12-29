package com.fullaicontr;

import com.fullaicontr.tools.ToolResult;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Secret-Redaction (K13 #6): API-Keys (Provider) und der GitHub-Token dürfen NIE in
 * Tool-Outputs, Diffs oder Chat-Antworten sichtbar werden – weder fürs Modell noch in
 * der Timeline-UI oder im gespeicherten Verlauf.
 *
 * Quellen ({@link #secrets(Prefs)}): alle key_-Prefs der Provider, github_token und die
 * apiKey-Felder der Custom-Provider. {@link #redact(String, java.util.Collection)} ist
 * reine Statik (SecretRedactorTest, JVM); Secrets unter {@link #MIN_SECRET_LEN} werden
 * ignoriert (Schutz vor Zufalls-Treffern), die längsten zuerst ersetzt (Überlappungen).
 *
 * Wichtig: Nur die ANZEIGE/der Output wird maskiert – write_file legt Dateien weiterhin
 * mit dem echten (vom Modell geschriebenen) Inhalt an; die Aktion wird nicht verfälscht.
 */
public final class SecretRedactor {

    /** Secrets kürzer als das werden nicht ersetzt (Fehltreffer-Schutz). */
    public static final int MIN_SECRET_LEN = 8;

    /** Maske für ersetzte Secrets. */
    public static final String MASK = "••••••••[secret]";

    private SecretRedactor() {}

    /**
     * Ersetzt jedes Vorkommen aller Secrets (≥ {@link #MIN_SECRET_LEN}) durch {@link #MASK}.
     * Längste Secrets zuerst (überlappende Keys), null-safe, unverändert wenn kein Treffer.
     */
    public static String redact(String text, java.util.Collection<String> secrets) {
        if (text == null || text.isEmpty() || secrets == null || secrets.isEmpty()) return text;
        List<String> sorted = new ArrayList<>();
        for (String s : secrets) {
            if (s == null) continue;
            String t = s.trim();
            if (t.length() >= MIN_SECRET_LEN) sorted.add(t);
        }
        if (sorted.isEmpty()) return text;
        sorted.sort((a, b) -> Integer.compare(b.length(), a.length()));
        String out = text;
        for (String s : sorted) {
            if (out.indexOf(s) >= 0) out = out.replace(s, MASK);
        }
        return out;
    }

    /**
     * Alle Secrets aus Prefs (null-safe): Provider-Keys (key_*), GitHub-Token und
     * Custom-Provider-Keys. Android-seitig (SharedPreferences im RAM).
     */
    public static List<String> secrets(Prefs prefs) {
        List<String> out = new ArrayList<>();
        if (prefs == null) return out;
        try {
            for (Map.Entry<String, String> e : prefs.dumpProviderPrefs().entrySet()) {
                if (e.getKey() != null && e.getKey().startsWith("key_")
                        && e.getValue() != null && !e.getValue().isEmpty()) {
                    out.add(e.getValue());
                }
            }
        } catch (Exception ignored) { }
        try {
            String gh = prefs.getGitHubToken();
            if (gh != null && !gh.isEmpty()) out.add(gh);
        } catch (Exception ignored) { }
        try {
            for (CustomProvider cp : prefs.getCustomProviders()) {
                if (cp != null && cp.apiKey != null && !cp.apiKey.isEmpty()) out.add(cp.apiKey);
            }
        } catch (Exception ignored) { }
        return out;
    }

    /**
     * Redactiert output + diff eines ToolResults (für die zentrale Stelle in
     * ToolRegistry.execute – betrifft Modell-Kontext, Timeline-Karten und Lauf-Summary).
     * Liefert dieselbe Instanz zurück, wenn nichts zu ersetzen ist (null/leer/kein Treffer).
     */
    public static ToolResult apply(ToolResult r, java.util.Collection<String> secrets) {
        if (r == null || secrets == null || secrets.isEmpty()) return r;
        String out = redact(r.output, secrets);
        String diff = redact(r.diff, secrets);
        if (out == r.output && diff == r.diff) return r;   // keine Treffer → unverändert
        return new ToolResult(r.success, out, diff);
    }

    /** Convenience: {@link #apply(ToolResult, java.util.Collection)} mit Secrets aus Prefs. */
    public static ToolResult apply(ToolResult r, Prefs prefs) {
        if (r == null || prefs == null) return r;
        return apply(r, secrets(prefs));
    }
}
