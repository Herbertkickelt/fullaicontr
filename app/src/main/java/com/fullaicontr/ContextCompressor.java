package com.fullaicontr;

import java.util.ArrayList;
import java.util.List;

/**
 * Kontext-Kompression: Statt einen langen Gesprächsverlauf hart abzuschneiden, wird der
 * ältere Teil als Text an einen Summarizer gegeben (in der Praxis das Modell selbst,
 * siehe AgentLoop.summarizeWithEngine) und durch eine einzige TYPE_SYSTEM-Zusammenfassung
 * ersetzt; die letzten keepLast Nachrichten bleiben unverändert erhalten.
 * Reine JVM-Logik (kein Android/org.json), dadurch direkt JVM-testbar.
 */
public final class ContextCompressor {

    /** Feste Kopfzeile jeder Zusammenfassung – dient auch der Erkennung in AgentLoop.run(). */
    public static final String SUMMARY_PREFIX = "Zusammenfassung des bisherigen Verlaufs:\n";

    /** Harte Zeichengrenze für den zusammenzufassenden Verlaufs-Text. */
    public static final int INPUT_CAP = 8000;

    private ContextCompressor() {}

    /** Liefert den älteren Verlauf als Joined-Text; Fehler (auch null/leer) führen zum Fallback. */
    public interface Summarizer {
        String summarize(String joinedConversation);
    }

    /** Summary-Nachricht (TYPE_SYSTEM mit SUMMARY_PREFIX) erkennen. */
    public static boolean isSummary(ChatMessage m) {
        return m != null && m.type == ChatMessage.TYPE_SYSTEM
                && m.text != null && m.text.startsWith(SUMMARY_PREFIX);
    }

    /**
     * Verdichtet den älteren Verlauf zu einer Zusammenfassung.
     * - history == null/leer oder size() <= keepLast + 2: unverändert (gleiche Liste).
     * - Sonst: älterer Teil -> Joined-Text (cap {@link #INPUT_CAP}) -> Summarizer;
     *   schlägt der fehl (Exception/null/leer), Fallback-Text mit Nachrichtenzahl.
     * - Ergebnis: neue Liste [TYPE_SYSTEM-Zusammenfassung] + letzte keepLast Nachrichten;
     *   die Original-Liste wird NICHT mutiert.
     */
    public static List<ChatMessage> compress(List<ChatMessage> history, int keepLast, Summarizer s) {
        if (history == null || history.isEmpty() || history.size() <= keepLast + 2) return history;

        int split = history.size() - keepLast;   // älterer Teil: [0, split), behalten: [split, size)
        List<ChatMessage> older = history.subList(0, split);
        List<ChatMessage> keep = history.subList(split, history.size());

        StringBuilder joined = new StringBuilder();
        for (ChatMessage m : older) {
            if (m == null || m.isError) continue;                       // Fehler nicht summarizen
            if (m.type == ChatMessage.TYPE_SYSTEM) continue;            // System-Meldungen auslassen
            if (m.type != ChatMessage.TYPE_USER && m.type != ChatMessage.TYPE_ASSISTANT) continue;
            if (m.text == null || m.text.trim().isEmpty()) continue;
            joined.append(m.type == ChatMessage.TYPE_USER ? "Nutzer: " : "Assistent: ")
                    .append(m.text).append('\n');
        }
        if (joined.length() > INPUT_CAP) {                              // hart cappen + Abschnitt signalisieren
            joined.setLength(INPUT_CAP);
            joined.append('…');
        }

        String summary = null;
        try {
            summary = s.summarize(joined.toString());
        } catch (Exception ignored) { /* Fallback greift */ }
        if (summary == null || summary.trim().isEmpty()) {
            summary = "(Früherer Verlauf gekürzt – " + older.size() + " Nachrichten wurden zusammengefasst)";
        }

        List<ChatMessage> out = new ArrayList<>(keep.size() + 1);
        out.add(new ChatMessage(ChatMessage.TYPE_SYSTEM, SUMMARY_PREFIX + summary, false));
        out.addAll(keep);   // Referenzen kopieren – Original-Liste bleibt unangetastet
        return out;
    }
}
