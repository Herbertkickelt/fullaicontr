package com.fullaicontr;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Reine (JVM-testbare) Text-Bausteine für das Budget-/Statistik-Panel (K15-UI).
 * Bewusst KEIN Android-UI: die Methoden bauen nur Strings, die der Aufrufer
 * (MainActivity) in einen AlertDialog speist – gleiche Trennung wie ChatExport/
 * MarkdownFormatter/HighlightRules.
 */
public final class StatsPanel {

    /** Trennlinie zwischen Budget- und Verlaufs-Teil im kombinierten Panel. */
    public static final String SEPARATOR = "─────";

    private static final int TOP_PROVIDER_LINES = 5;
    private static final String DATE_FMT = "dd.MM.";

    private StatsPanel() { }

    /**
     * Budget-Teil des Panels: Gesamt-Anfragen heute, je Top-Provider eine Zeile
     * "· name: count", Limit-Zeile ("Limit: X/Provider" bzw. "unbegrenzt" bei X &lt;= 0)
     * und der Billig-Modus ("Billig-Modus: an (nur Gratis-Modelle)" / "…: aus").
     */
    public static String budgetSummary(BudgetManager bm, int maxPerProvider, boolean freeOnly) {
        StringBuilder sb = new StringBuilder();
        int total = bm == null ? 0 : bm.totalCount();
        sb.append("Anfragen heute: ").append(total).append('\n');
        if (bm != null) {
            List<String[]> top = bm.topProviders(TOP_PROVIDER_LINES);
            for (String[] e : top) {
                sb.append("· ").append(e[0]).append(": ").append(e[1]).append('\n');
            }
        }
        if (maxPerProvider <= 0) {
            sb.append("Limit: unbegrenzt\n");
        } else {
            sb.append("Limit: ").append(maxPerProvider).append("/Provider\n");
        }
        sb.append(freeOnly ? "Billig-Modus: an (nur Gratis-Modelle)" : "Billig-Modus: aus");
        return sb.toString();
    }

    /**
     * Verlaufs-Teil des Panels: Anzahl Nutzer-/Assistant-/Fehler-Nachrichten,
     * geschätzte Gesamt-Tokens (BudgetManager.estimateTokens je Nachricht) sowie
     * älteste/jüngste Nachricht im Format "tt.MM." (SimpleDateFormat, Locale.GERMAN).
     * Null-/leerer Verlauf → "0"-Ausgabe ohne Crash. Fehler-Nachrichten (isError)
     * zählen als "Fehler" und nicht zusätzlich als Nutzer/Assistant.
     */
    public static String usageSummary(List<ChatMessage> history) {
        int user = 0, assistant = 0, errors = 0, tokens = 0;
        Date oldest = null, newest = null;
        int size = history == null ? 0 : history.size();
        for (int i = 0; i < size; i++) {
            ChatMessage m = history.get(i);
            if (m == null) continue;
            if (m.isError) {
                errors++;
            } else if (m.type == ChatMessage.TYPE_USER) {
                user++;
            } else if (m.type == ChatMessage.TYPE_ASSISTANT) {
                assistant++;
            }
            tokens += BudgetManager.estimateTokens(m.text);
            Date ts = m.timestamp;
            if (ts != null) {
                if (oldest == null || ts.before(oldest)) oldest = ts;
                if (newest == null || ts.after(newest)) newest = ts;
            }
        }
        SimpleDateFormat fmt = new SimpleDateFormat(DATE_FMT, Locale.GERMAN);
        StringBuilder sb = new StringBuilder();
        sb.append("Verlauf: ").append(size).append(size == 1 ? " Nachricht" : " Nachrichten").append('\n');
        sb.append("Nutzer: ").append(user).append('\n');
        sb.append("Assistant: ").append(assistant).append('\n');
        sb.append("Fehler: ").append(errors).append('\n');
        sb.append("Tokens (geschätzt): ").append(tokens).append('\n');
        sb.append("Älteste: ").append(oldest == null ? "–" : fmt.format(oldest)).append('\n');
        sb.append("Jüngste: ").append(newest == null ? "–" : fmt.format(newest));
        return sb.toString();
    }

    /**
     * Kombiniertes Panel: budgetSummary + Trennlinie + usageSummary.
     * Alle Parameter null-safe (leerer Verlauf/kein Budget-State → "0"-Ausgabe).
     */
    public static String combinedPanel(BudgetManager bm, int maxPerProvider, boolean freeOnly,
                                       List<ChatMessage> history) {
        return budgetSummary(bm, maxPerProvider, freeOnly)
                + '\n' + SEPARATOR + '\n'
                + usageSummary(history);
    }

    /**
     * Qualitäts-Teil des Panels: Kopfzeile "Bewertungen:" und je Provider mit ≥ 1 Bewertung
     * eine Zeile "· name: 3/4 gut" (Reihenfolge = QualityTracker.ranked, Quote absteigend).
     * Ohne Daten: "Bewertungen:" + "keine Bewertungen". Null-Tracker → ebenfalls keine Daten.
     */
    public static String qualitySummary(QualityTracker qt) {
        StringBuilder sb = new StringBuilder("Bewertungen:");
        List<String[]> ranked = qt == null ? java.util.Collections.emptyList() : qt.ranked();
        if (ranked.isEmpty()) {
            sb.append("\nkeine Bewertungen");
            return sb.toString();
        }
        for (String[] e : ranked) {
            sb.append('\n').append("· ").append(e[0]).append(": ").append(e[1]);
        }
        return sb.toString();
    }
}
