package com.fullaicontr;

import org.json.JSONException;
import org.json.JSONObject;

import java.time.LocalDate;
import java.util.Iterator;
import java.util.List;

/**
 * Budget-/Kosten-Management (ROADMAP K15.3/K15.4/K15.6-Logik, UI-Anbindung separat).
 *
 * Zählt Requests pro Provider und Tag, prüft Limits, unterstützt die Token-/Char-Schätzung.
 * Reine org.json/java.util-Logik – JVM-testbar (#16), Persistenz über Prefs.getBudgetState().
 *
 * State-JSON: {"date":"2026-12-28","counts":{"Z.ai":3,"Pollinations":12}}
 * Anderes/fehlendes Datum (neuer Tag) oder kaputtes JSON → Zähler starten bei 0.
 */
public class BudgetManager {
    private final String date;
    private final JSONObject counts;

    /** Aus State-JSON wiederherstellen; fehlerhaftes JSON oder anderes Datum → leere Counts. */
    public BudgetManager(String stateJson) {
        this.date = LocalDate.now().toString();
        JSONObject loaded = new JSONObject();
        if (stateJson != null && !stateJson.trim().isEmpty()) {
            try {
                JSONObject o = new JSONObject(stateJson);
                if (date.equals(o.optString("date", ""))) {
                    JSONObject c = o.optJSONObject("counts");
                    if (c != null) {
                        Iterator<String> it = c.keys();
                        while (it.hasNext()) {
                            String k = it.next();
                            loaded.put(k, c.optInt(k));
                        }
                    }
                }
            } catch (JSONException ignored) {
                // kaputtes State-JSON: Zähler einfach bei 0 starten
            }
        }
        this.counts = loaded;
    }

    /** Serialisieren (z. B. für Prefs.setBudgetState). */
    public String toJson() {
        JSONObject o = new JSONObject();
        try {
            o.put("date", date);
            o.put("counts", counts);
        } catch (JSONException ignored) {}
        return o.toString();
    }

    /** Einen Request für den Provider zählen (count++). */
    public void record(String provider) {
        if (provider == null || provider.isEmpty()) return;
        try {
            counts.put(provider, count(provider) + 1);
        } catch (JSONException ignored) {}
    }

    /** Bisherige Request-Anzahl des Providers heute (0 = unbekannt). */
    public int count(String provider) {
        if (provider == null) return 0;
        return counts.optInt(provider, 0);
    }

    /**
     * Limit-Prüfung vor dem nächsten Request.
     * @param maxPerProviderPerDay max. Requests pro Provider/Tag; {@code <= 0} = unbegrenzt
     * @return true, wenn der Provider noch unter dem Limit liegt
     */
    public boolean allows(String provider, int maxPerProviderPerDay) {
        if (maxPerProviderPerDay <= 0) return true;
        return count(provider) < maxPerProviderPerDay;
    }

    /** Grobe Token-Schätzung: ~4 Zeichen pro Token; null/leer → 0. */
    public static int estimateTokens(String text) {
        if (text == null || text.isEmpty()) return 0;
        return (text.length() + 3) / 4; // aufrunden: halbe Tokens zählen mit
    }

    /**
     * Grobe Kosten-Kennzahl für einen Request: Summe der Token-Schätzungen
     * aller Nachrichten im Verlauf + der neuen Nutzereingabe.
     */
    public static int estimateConversationTokens(List<ChatMessage> history, String userText) {
        int total = estimateTokens(userText);
        if (history != null) {
            for (ChatMessage m : history) {
                if (m != null) total += estimateTokens(m.text);
            }
        }
        return total;
    }
}
