package com.fullaicontr;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Reine (JVM-testbare) Hilfslogik für die Chat-UX-Features Markdown-Export und
 * "Letzte Antwort neu generieren" – bewusst ohne Android-Abhängigkeiten, gleiche
 * Trennung wie MarkdownFormatter/HighlightRules.
 */
final class ChatExport {

    private ChatExport() { }

    /**
     * Gesamter Chat als Markdown: Kopf "# FullAiContr-Verlauf &lt;Datum&gt;" + je Nachricht
     * eine Sektion "## [Nutzer]" bzw. "## [Assistant]" mit dem Original-Text (Codeblöcke
     * bleiben unverändert erhalten). System-/Tool-Karten und leere Texte werden übersprungen.
     */
    static String toMarkdown(List<ChatAdapter.DisplayMessage> items) {
        StringBuilder sb = new StringBuilder();
        sb.append("# FullAiContr-Verlauf ")
                .append(new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.GERMAN).format(new Date()))
                .append('\n');
        if (items == null) return sb.toString();
        for (ChatAdapter.DisplayMessage m : items) {
            if (m == null) continue;
            String label;
            if (m.type == ChatAdapter.TYPE_USER) label = "Nutzer";
            else if (m.type == ChatAdapter.TYPE_BOT) label = "Assistant";
            else continue;   // System-/Tool-Karten gehören nicht in den Export
            String text = m.text == null ? "" : m.text;
            if (text.trim().isEmpty()) continue;
            sb.append("\n## [").append(label).append("]\n\n").append(text).append('\n');
        }
        return sb.toString();
    }

    /**
     * Index der letzten USER-Nachricht, deren Antwort neu generiert werden kann:
     * letzte Assistant-Nachricht suchen (keine → -1), dann den letzten TYPE_USER davor.
     * Einträge NACH der letzten Assistant-Nachricht (z.B. nach Stop offen gebliebene,
     * unbeantwortete USER-Nachricht) zählen nicht als Kandidat. Aufrufer entfernt
     * alles ab dem zurückgegebenen Index und sendet den Text erneut.
     */
    static int lastUserBeforeAssistant(List<ChatMessage> history) {
        if (history == null) return -1;
        int lastAssistant = -1;
        for (int i = history.size() - 1; i >= 0; i--) {
            if (history.get(i).type == ChatMessage.TYPE_ASSISTANT) { lastAssistant = i; break; }
        }
        if (lastAssistant < 0) return -1;
        for (int u = lastAssistant - 1; u >= 0; u--) {
            if (history.get(u).type == ChatMessage.TYPE_USER) return u;
        }
        return -1;
    }
}
