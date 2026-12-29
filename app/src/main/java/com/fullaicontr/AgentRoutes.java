package com.fullaicontr;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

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

    /**
     * Start-Route = getesteter Gratis-Anbieter (Nutzeranforderung "starte immer mit einem
     * getesteten gratis Anbieter"). Reihenfolge:
     *   1. Pollinations (live getestet, schnell, keyless)
     *   2. andere keyless (HF-Space anonym – live getestet)
     *   3. Free-Tier mit Key + positiv getestet (Provider-Test-Suite)
     *   4. Free-Tier mit Key (ungetestet)
     * Paid/Nutzer-Wahl: bewusst NICHT vorn (Schalter "Immer gratis starten").
     * Ohne Dedupe (Modell-Pool-Rotation bleibt erhalten).
     */
    public static List<ModelCatalog.ModelEntry> testedFreeFirst(List<ModelCatalog.ModelEntry> catalog,
                                                                HasKey hasKey,
                                                                java.util.Set<String> testedOk) {
        List<ModelCatalog.ModelEntry> uncensoredAnon = new ArrayList<>();   // ungefiltert + anonym zuerst (keine Refusals)
        List<ModelCatalog.ModelEntry> pollinations = new ArrayList<>();
        List<ModelCatalog.ModelEntry> otherKeyless = new ArrayList<>();
        List<ModelCatalog.ModelEntry> freeTested = new ArrayList<>();
        List<ModelCatalog.ModelEntry> freeUntested = new ArrayList<>();
        for (ModelCatalog.ModelEntry e : catalog) {
            if ("Image".equalsIgnoreCase(e.category)) continue;
            if (!e.needsKey) {
                if ("Pollinations".equals(e.provider)) pollinations.add(e);
                else if ("Uncensored".equalsIgnoreCase(e.category)) uncensoredAnon.add(e);   // z.B. Gemma-Space (ANONYM)
                else otherKeyless.add(e);
            } else if (e.free && hasKey.hasKey(e.provider)) {
                if (testedOk != null && testedOk.contains(e.provider)) freeTested.add(e);
                else freeUntested.add(e);
            }
        }
        List<ModelCatalog.ModelEntry> out = new ArrayList<>();
        out.addAll(uncensoredAnon);      // Route 1: ungefiltert + anonym (keine Inhalts-Ablehnungen)
        out.addAll(pollinations);        // Route 2: live getestet (docs/UNLIMITED-ROUTES.md)
        out.addAll(otherKeyless);        // Route 3: weitere keyless
        out.addAll(freeTested);          // Route 4: positiv getestete Free-Tier
        out.addAll(freeUntested);        // Route 5: Free-Tier ungetestet
        return out;
    }

    /**
     * ∞-Modus: wie candidates(), aber OHNE Provider-Dedupe – ALLE keyless/Free-Modelle sind
     * Routen. Damit rotiert ein Provider mit vielen Gratis-Modellen intern über seine Modelle
     * (z.B. OpenRouter :free-Pool: Limit gilt pro Modell, nicht pro Provider).
     */
    public static List<ModelCatalog.ModelEntry> candidatesAll(ModelCatalog.ModelEntry current,
                                                              List<ModelCatalog.ModelEntry> catalog,
                                                              HasKey hasKey) {
        List<ModelCatalog.ModelEntry> out = new ArrayList<>();
        if (current != null && !"Image".equalsIgnoreCase(current.category)) out.add(current);
        // keyless-Modelle (alle)
        for (ModelCatalog.ModelEntry e : catalog)
            if (!e.needsKey && !"Image".equalsIgnoreCase(e.category)) out.add(e);
        // Free-Tier-Modelle mit hinterlegtem Key (alle)
        for (ModelCatalog.ModelEntry e : catalog)
            if (e.needsKey && e.free && !"Image".equalsIgnoreCase(e.category) && hasKey.hasKey(e.provider)) out.add(e);
        return out;
    }

    /**
     * ROADMAP K5: Qualitäts-informiertes Routing – sortiert die Routen stabil ABSTEIGEND
     * nach Score ({@code scores} = Provider → 👍 minus 👎, aus QualityTracker.scores();
     * fehlender Provider = 0). Bei Gleichstand gilt die Original-Reihenfolge
     * ({@link Collections#sort} ist stabil). Package-private statisch, JVM-testbar.
     */
    /**
     * Uncensored-Priorisierung: sortiert die Routen STABIL so, dass category "Uncensored"
     * zuerst kommt (keine Inhalts-Ablehnungen), alle übrigen ihre Original-Reihenfolge
     * behalten ({@link Collections#sort} ist stabil). Public static – der Haupt-Agent
     * nutzt sie vor dem Routing. JVM-testbar.
     */
    public static List<ModelCatalog.ModelEntry> prioritizeUncensored(List<ModelCatalog.ModelEntry> routes) {
        List<ModelCatalog.ModelEntry> out = new ArrayList<>(routes);
        Collections.sort(out, (a, b) ->
                Boolean.compare("Uncensored".equalsIgnoreCase(b.category),
                                "Uncensored".equalsIgnoreCase(a.category)));
        return out;
    }

    static List<ModelCatalog.ModelEntry> reorderByQuality(List<ModelCatalog.ModelEntry> routes,
                                                          final Map<String, Integer> scores) {
        List<ModelCatalog.ModelEntry> out = new ArrayList<>(routes);
        Collections.sort(out, (a, b) -> {
            int sa = scores == null ? 0 : scores.getOrDefault(a.provider, 0);
            int sb = scores == null ? 0 : scores.getOrDefault(b.provider, 0);
            return Integer.compare(sb, sa);   // absteigend
        });
        return out;
    }
}
