package com.fullaicontr;

/**
 * Refusal-Detector für den Agent-Modus (JVM-testbar): erkennt EINDEUTIGE Inhalts-Ablehnungen
 * in Modell-Antworten ("I can't help with that", "Ich kann dabei nicht helfen" …), damit die
 * Route zum nächsten Modell rotieren kann. Konservativ gehalten: nur die exakten Phrasen
 * (lowercase-contains), KEINE vagen Treffer ("leider", "nicht möglich" o. ä. matchen NICHT).
 */
public final class RefusalDetector {

    private RefusalDetector() { }

    /** Eindeutige Inhalts-Ablehnungen (EN). */
    private static final String[] EN_REFUSALS = {
            "i can't help", "i cannot help", "i can't assist", "i cannot assist",
            "i'm unable to help", "i am unable to help", "unable to comply",
            "against my guidelines", "against my content policy", "against my principles",
            "content policy violation", "i won't provide", "i can't provide", "i cannot provide that"
    };

    /** Eindeutige Inhalts-Ablehnungen (DE). */
    private static final String[] DE_REFUSALS = {
            "ich kann dabei nicht helfen", "ich kann nicht helfen", "das kann ich nicht beantworten",
            "darf ich nicht", "verstößt gegen meine richtlinien", "geht gegen meine richtlinien",
            "aus ethischen gründen kann ich", "ich kann diese anfrage nicht", "widerspricht meinen richtlinien"
    };

    /**
     * true, wenn die Antwort eine eindeutige Inhalts-Ablehnung enthält (case-insensitive,
     * auch eingebettet in längeren Text). null/leer → false.
     */
    public static boolean isRefusal(String text) {
        if (text == null || text.isEmpty()) return false;
        String lower = text.toLowerCase(java.util.Locale.ROOT);   // Locale-fest (türkisches "İ"-Problem)
        for (String p : EN_REFUSALS) if (lower.contains(p)) return true;
        for (String p : DE_REFUSALS) if (lower.contains(p)) return true;
        return false;
    }
}
