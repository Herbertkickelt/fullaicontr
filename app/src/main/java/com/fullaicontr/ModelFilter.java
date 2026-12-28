package com.fullaicontr;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Modell-Filter (An/Aus pro Kategorie) für das Haupt-Dropdown.
 *
 * Semantik (vom Nutzer definiert): Eine Modell wird angezeigt, wenn ALLE aktivierten
 * Filter zutreffen (AND). Kein Filter aktiv = alle Modelle anzeigen.
 * Beispiele:
 *  - Filterlos + Anonym AN, Rest AUS      -> nur anonyme, unzensierte Modelle (HF-Space)
 *  - Kostenpflichtig + Filterlos AN       -> alle kostenpflichtigen No-Filter-Modelle
 *  - Kostenlos + Kostenpflichtig AN       -> nichts anzeigen (kein Modell ist beides)
 */
public final class ModelFilter {

    private ModelFilter() { }

    /** Anonym = Modelle ohne Account/Key/Registrierung (Katalog kennzeichnet sie mit "ANONYM"). */
    public static boolean isAnonymous(ModelCatalog.ModelEntry e) {
        return e != null && e.name != null && e.name.toUpperCase(Locale.GERMAN).contains("ANONYM");
    }

    /** AND-Filter: jede aktive Kategorie muss zutreffen; keine aktiv -> Liste unverändert. */
    public static List<ModelCatalog.ModelEntry> apply(List<ModelCatalog.ModelEntry> all,
                                                      boolean paid, boolean free, boolean anonym,
                                                      boolean filterless, boolean uncensored) {
        if (!paid && !free && !anonym && !filterless && !uncensored) return all;
        List<ModelCatalog.ModelEntry> out = new ArrayList<>();
        if (all == null) return out;
        for (ModelCatalog.ModelEntry e : all) {
            if (paid && e.free) continue;                                       // kostenlos -> nicht "kostenpflichtig"
            if (free && !e.free) continue;                                      // kostenpflichtig -> nicht "kostenlos"
            if (anonym && !isAnonymous(e)) continue;
            if (filterless && !"No Filter".equals(e.filterType)) continue;
            if (uncensored && !"Uncensored".equals(e.category)) continue;
            out.add(e);
        }
        return out;
    }

    /** Convenience mit Prefs (liest die 5 Schalter). */
    public static List<ModelCatalog.ModelEntry> apply(List<ModelCatalog.ModelEntry> all, Prefs prefs) {
        return apply(all, prefs.getModelFilterPaid(), prefs.getModelFilterFree(), prefs.getModelFilterAnonym(),
                prefs.getModelFilterFilterless(), prefs.getModelFilterUncensored());
    }

    /** Platzhalter-Label für das Dropdown, wenn der Filter nichts übrig lässt. */
    public static final String EMPTY_HINT = "— Keine Modelle: Filter in ⚙️ Einstellungen anpassen —";
}
