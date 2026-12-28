package com.fullaicontr;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * Multi-Route-Kandidaten für den Agent-Modus (Free-Tier-Failover über verschiedene
 * Modelle/Provider): Nutzer-Wahl zuerst, dann keyless (kein Account nötig), dann
 * Free-Tier-Provider mit hinterlegtem Key. Dedupe pro Provider. JVM-testbar.
 */
public final class AgentRoutes {

    private AgentRoutes() { }

    /** Key-Prüfung abstrahiert (Prefs/ApiClient in Tests nicht instanzierbar). */
    public interface HasKey { boolean hasKey(String provider); }

    /**
     * Baut die Routen-Reihenfolge:
     *   1. current (Nutzer-Wahl) – auch wenn nicht "free"
     *   2. keyless (needsKey=false, keine Image-Modelle)
     *   3. free == true mit vorhandem (Gratis-)Key
     */
    public static List<ModelCatalog.ModelEntry> candidates(ModelCatalog.ModelEntry current,
                                                           List<ModelCatalog.ModelEntry> catalog,
                                                           HasKey hasKey) {
        LinkedHashSet<String> seenProviders = new LinkedHashSet<>();
        List<ModelCatalog.ModelEntry> out = new ArrayList<>();
        if (current != null && !"Image".equalsIgnoreCase(current.category)) {
            out.add(current);
            seenProviders.add(current.provider);
        }
        // keyless zuerst (HF-Space, Pollinations): funktionieren ohne jeden Account
        for (ModelCatalog.ModelEntry e : catalog) {
            if (!e.needsKey && !"Image".equalsIgnoreCase(e.category) && seenProviders.add(e.provider)) out.add(e);
        }
        // dann Gratis-Tier mit hinterlegtem Key (OpenRouter :free, Groq, Cerebras, Mistral …)
        for (ModelCatalog.ModelEntry e : catalog) {
            if (e.needsKey && e.free && !"Image".equalsIgnoreCase(e.category)
                    && hasKey.hasKey(e.provider) && seenProviders.add(e.provider)) out.add(e);
        }
        return out;
    }
}
