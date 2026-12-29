package com.fullaicontr;

import java.util.ArrayList;
import java.util.List;

/**
 * Task-Dashboard (Phase A6): aggregiert die Werkzeug-Schritte eines Agent-Laufs zu
 * einer kompakten Zeile, z. B.
 * <pre>"Schritte: read_file src/A.java ✓ · write_file src/B.java ⏳ · task(coder) ⏳"</pre>
 * Reine JVM-Logik (unit-testbar); die Darstellung übernimmt die Dashboard-Karte im
 * ChatAdapter (der Runner in MainActivity ruft {@code setDashboard(dashboard.render())}).
 * Cap: maximal 8 Einträge, älteste fliegen zuerst raus.
 */
public class TaskDashboard {

    /** Maximal angezeigte Schritte (älteste werden entfernt). */
    static final int MAX_ENTRIES = 8;

    static final String RUNNING = "⏳";
    static final String OK = "✓";
    static final String FAILED = "✗";

    private static final class Step {
        final String toolName;
        final String argSummary;
        String status;   // RUNNING / OK / FAILED

        Step(String toolName, String argSummary, String status) {
            this.toolName = toolName;
            this.argSummary = argSummary;
            this.status = status;
        }
    }

    private final List<Step> steps = new ArrayList<>();

    /** Neuen Schritt im Zustand "läuft" (⏳) anhängen. */
    public void add(String toolName, String argSummary) {
        steps.add(new Step(toolName, argSummary, RUNNING));
        trimToCap();
    }

    /**
     * Schritt abschließen: markiert den letzten ⏳-Eintrag mit gleichem name + argSummary
     * als ✓/✗; passt kein ⏳ dazu, wird der letzte ⏳ überhaupt markiert; läuft nichts,
     * wird ein neuer ✓/✗-Eintrag angehängt (Nachtrag nach Cap-Verlust).
     */
    public void complete(String toolName, String argSummary, boolean ok) {
        String target = ok ? OK : FAILED;
        // 1) letzter ⏳ mit gleichem name + argSummary
        for (int i = steps.size() - 1; i >= 0; i--) {
            Step s = steps.get(i);
            if (RUNNING.equals(s.status) && eq(s.toolName, toolName) && eq(s.argSummary, argSummary)) {
                s.status = target;
                return;
            }
        }
        // 2) Fallback: letzter ⏳ überhaupt
        for (int i = steps.size() - 1; i >= 0; i--) {
            Step s = steps.get(i);
            if (RUNNING.equals(s.status)) {
                s.status = target;
                return;
            }
        }
        // 3) nichts läuft → neuen ✓/✗-Eintrag anhängen
        steps.add(new Step(toolName, argSummary, target));
        trimToCap();
    }

    /** "Schritte: …" (Einträge per " · " verkettet, älteste zuerst); leer → "". */
    public String render() {
        if (steps.isEmpty()) return "";
        StringBuilder sb = new StringBuilder("Schritte:");
        for (Step s : steps) {
            sb.append(' ').append(s.toolName == null ? "?" : s.toolName);
            if (s.argSummary != null && !s.argSummary.isEmpty()) {
                sb.append(' ').append(s.argSummary);
            }
            sb.append(' ').append(s.status).append(" ·");
        }
        return sb.substring(0, sb.length() - 2);   // letztes " ·" abschneiden
    }

    /** Anzahl der aktuell geführten Schritte (nach Cap max. {@value #MAX_ENTRIES}). */
    public int size() { return steps.size(); }

    /** Cap 8: älteste Einträge (vorn) entfernen, bis die Liste wieder passt. */
    private void trimToCap() {
        while (steps.size() > MAX_ENTRIES) {
            steps.remove(0);
        }
    }

    private static boolean eq(String a, String b) {
        return a == null ? b == null : a.equals(b);
    }
}
