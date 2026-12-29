package com.fullaicontr;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;

/**
 * Qualitäts-Tracking pro Provider (Daumen 👍/👎 im Chat). Reine org.json/java.util-Logik –
 * JVM-testbar (#16), Persistenz über Prefs macht der Aufrufer (gleiche Trennung wie
 * BudgetManager). Die Daumen-UI sitzt im ChatAdapter (QualityCallback), das Panel-Auslesen
 * in StatsPanel.qualitySummary.
 *
 * State-JSON: {"providers":{"Pollinations":{"good":3,"bad":1},"Z.ai":{"good":0,"bad":2}}}
 * Kaputtes JSON → leerer State ("keine Daten").
 */
public class QualityTracker {
    /** Schwelle für "gut": Anteil guter Bewertungen >= 0.6, sonst "schlecht". */
    static final double GOOD_RATIO = 0.6;

    private final JSONObject providers;

    /** Aus State-JSON wiederherstellen; kaputtes/leeres JSON → leerer State. */
    public QualityTracker(String stateJson) {
        JSONObject loaded = new JSONObject();
        if (stateJson != null && !stateJson.trim().isEmpty()) {
            try {
                JSONObject o = new JSONObject(stateJson);
                JSONObject p = o.optJSONObject("providers");
                if (p != null) {
                    Iterator<String> it = p.keys();
                    while (it.hasNext()) {
                        String k = it.next();
                        JSONObject v = p.optJSONObject(k);
                        if (v == null) continue;
                        JSONObject entry = new JSONObject();
                        entry.put("good", Math.max(0, v.optInt("good", 0)));
                        entry.put("bad", Math.max(0, v.optInt("bad", 0)));
                        loaded.put(k, entry);
                    }
                }
            } catch (JSONException ignored) {
                // kaputtes State-JSON: ohne Daten starten
            }
        }
        this.providers = loaded;
    }

    /** Eine Bewertung zählen (good = 👍, sonst 👎). Null/leerer Provider wird ignoriert. */
    public void record(String provider, boolean good) {
        if (provider == null || provider.isEmpty()) return;
        try {
            JSONObject entry = providers.optJSONObject(provider);
            if (entry == null) {
                entry = new JSONObject();
                entry.put("good", 0);
                entry.put("bad", 0);
                providers.put(provider, entry);
            }
            String key = good ? "good" : "bad";
            entry.put(key, entry.optInt(key, 0) + 1);
        } catch (JSONException ignored) {}
    }

    /** Anzahl 👍-Bewertungen des Providers (0 = unbekannt). */
    public int good(String provider) {
        return count(provider, "good");
    }

    /** Anzahl 👎-Bewertungen des Providers (0 = unbekannt). */
    public int bad(String provider) {
        return count(provider, "bad");
    }

    private int count(String provider, String key) {
        if (provider == null) return 0;
        JSONObject e = providers.optJSONObject(provider);
        return e == null ? 0 : e.optInt(key, 0);
    }

    /**
     * "keine Daten" (0 Bewertungen) | "gut (3/4)" (Quote >= {@link #GOOD_RATIO})
     * | "schlecht (0/2)".
     */
    public String rating(String provider) {
        int g = good(provider);
        int t = g + bad(provider);
        if (t == 0) return "keine Daten";
        return isGood(g, t) ? "gut (" + g + "/" + t + ")" : "schlecht (" + g + "/" + t + ")";
    }

    /** Serialisieren (z. B. für Prefs). */
    public String toJson() {
        JSONObject o = new JSONObject();
        try {
            o.put("providers", providers);
        } catch (JSONException ignored) {}
        return o.toString();
    }

    /**
     * Alle Provider mit >= 1 Bewertung, sortiert nach Quote absteigend (bei Gleichstand
     * mehr Bewertungen zuerst, dann Name aufsteigend).
     * Einträge: {@code [provider, "3/4 gut"]}.
     */
    public List<String[]> ranked() {
        List<Object[]> tmp = new ArrayList<>();   // [name, goodCount, total]
        Iterator<String> it = providers.keys();
        while (it.hasNext()) {
            String k = it.next();
            int g = good(k);
            int t = g + bad(k);
            if (t > 0) tmp.add(new Object[]{k, g, t});
        }
        Collections.sort(tmp, (a, b) -> {
            double ra = (Integer) a[1] / (double) (Integer) a[2];
            double rb = (Integer) b[1] / (double) (Integer) b[2];
            if (ra != rb) return Double.compare(rb, ra);
            int ta = (Integer) a[2], tb = (Integer) b[2];
            if (ta != tb) return Integer.compare(tb, ta);
            return ((String) a[0]).compareTo((String) b[0]);
        });
        List<String[]> out = new ArrayList<>();
        for (Object[] e : tmp) {
            int g = (Integer) e[1], t = (Integer) e[2];
            out.add(new String[]{(String) e[0], g + "/" + t + (isGood(g, t) ? " gut" : " schlecht")});
        }
        return out;
    }

    private static boolean isGood(int goodCount, int total) {
        return goodCount / (double) total >= GOOD_RATIO;
    }

    /**
     * Score je Provider: 👍 minus 👎 (nur Provider mit >= 1 Bewertung).
     * Grundlage für qualitäts-informiertes Routing (AgentRoutes.reorderByQuality, ROADMAP K5).
     */
    public java.util.Map<String, Integer> scores() {
        java.util.Map<String, Integer> out = new java.util.LinkedHashMap<>();
        Iterator<String> it = providers.keys();
        while (it.hasNext()) {
            String k = it.next();
            int g = good(k), b = bad(k);
            if (g + b > 0) out.put(k, g - b);
        }
        return out;
    }
}
