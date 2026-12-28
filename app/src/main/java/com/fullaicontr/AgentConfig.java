package com.fullaicontr;

/**
 * Immutable Agent-Konfiguration (DESIGN.md §7). Public final Felder + Wither-Methoden
 * (Builder-artig) statt Getter-Boilerplate – im Stil von ChatMessage/ToolResult.
 * Prefs/Workspace werden nur in fromPrefs() gelesen; die Klasse selbst ist Android-frei
 * und damit JVM-testbar.
 */
public class AgentConfig {

    public final int maxIter;
    /** Temperatur in Promille (700 = 0.7), damit kein double-Vergleich nötig ist. */
    public final int temperaturePromille;
    public final int maxTokens;
    /** Optionaler Zusatz an den Systemprompt (z. B. Projekt-Regeln). */
    public final String systemExtra;

    public AgentConfig() {
        this(12, 700, 4096, "");
    }

    public AgentConfig(int maxIter, int temperaturePromille, int maxTokens, String systemExtra) {
        this.maxIter = maxIter > 0 ? maxIter : 12;
        this.temperaturePromille = temperaturePromille;
        this.maxTokens = maxTokens > 0 ? maxTokens : 4096;
        this.systemExtra = systemExtra == null ? "" : systemExtra;
    }

    public AgentConfig withMaxIter(int v) { return new AgentConfig(v, temperaturePromille, maxTokens, systemExtra); }
    public AgentConfig withTemperaturePromille(int v) { return new AgentConfig(maxIter, v, maxTokens, systemExtra); }
    public AgentConfig withMaxTokens(int v) { return new AgentConfig(maxIter, temperaturePromille, v, systemExtra); }
    public AgentConfig withSystemExtra(String v) { return new AgentConfig(maxIter, temperaturePromille, maxTokens, v); }

    /** Liest die Agent-Einstellungen aus Prefs (agentMaxIter etc.), Workspace-Parameter unbenutzt. */
    public static AgentConfig fromPrefs(Prefs prefs, Workspace unused) {
        int maxIter = prefs != null ? prefs.getAgentMaxIter() : 12;
        double temp = prefs != null ? prefs.getTemperature() : 0.7;
        return new AgentConfig(maxIter, (int) Math.round(temp * 1000), 4096, "");
    }
}
