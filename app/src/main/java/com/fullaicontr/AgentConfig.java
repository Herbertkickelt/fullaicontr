package com.fullaicontr;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Immutable Agent-Konfiguration (DESIGN.md §7): maxIter, Temperatur, maxTokens, System-Prompt-Extra,
 * Rollen-Engines (Per-Rolle-Modellwahl) und allowTools (Tools dem Modell anbieten? — false bei
 * trivialem Input wie "hi", damit keine Workspace-Zugriffe/Calls möglich sind). JVM-testbar.
 */
public class AgentConfig {

    public final int maxIter;
    public final int temperaturePromille;
    public final int maxTokens;
    public final String systemExtra;
    public final Map<String, Engine> roleEngines;
    /** false = dem Modell werden KEINE Tool-Schemata angeboten (reine Antwort). */
    public final boolean allowTools;

    public AgentConfig() {
        this(12, 700, 4096, "", null, true);
    }

    public AgentConfig(int maxIter, int temperaturePromille, int maxTokens, String systemExtra) {
        this(maxIter, temperaturePromille, maxTokens, systemExtra, null, true);
    }

    public AgentConfig(int maxIter, int temperaturePromille, int maxTokens, String systemExtra,
                       Map<String, Engine> roleEngines, boolean allowTools) {
        this.maxIter = maxIter > 0 ? maxIter : 12;
        this.temperaturePromille = temperaturePromille;
        this.maxTokens = maxTokens > 0 ? maxTokens : 4096;
        this.systemExtra = systemExtra == null ? "" : systemExtra;
        this.roleEngines = roleEngines == null || roleEngines.isEmpty()
                ? Collections.<String, Engine>emptyMap()
                : Collections.unmodifiableMap(new LinkedHashMap<>(roleEngines));
        this.allowTools = allowTools;
    }

    public AgentConfig withMaxIter(int v) { return new AgentConfig(v, temperaturePromille, maxTokens, systemExtra, roleEngines, allowTools); }
    public AgentConfig withTemperaturePromille(int v) { return new AgentConfig(maxIter, v, maxTokens, systemExtra, roleEngines, allowTools); }
    public AgentConfig withMaxTokens(int v) { return new AgentConfig(maxIter, temperaturePromille, v, systemExtra, roleEngines, allowTools); }
    public AgentConfig withSystemExtra(String v) { return new AgentConfig(maxIter, temperaturePromille, maxTokens, v, roleEngines, allowTools); }
    public AgentConfig withAllowTools(boolean v) { return new AgentConfig(maxIter, temperaturePromille, maxTokens, systemExtra, roleEngines, v); }

    /**
     * Rollen-Engine setzen (neue Instanz, bestehende Konfig bleibt unverändert).
     * engine == null entfernt den Eintrag; ohne gültigen Rollennamen ein No-Op.
     */
    public AgentConfig withRoleEngine(String role, Engine engine) {
        if (role == null || role.trim().isEmpty()) return this;
        Map<String, Engine> m = new LinkedHashMap<>(roleEngines);
        if (engine == null) m.remove(role); else m.put(role, engine);
        return new AgentConfig(maxIter, temperaturePromille, maxTokens, systemExtra, m, allowTools);
    }

    /**
     * Liest die Agent-Einstellungen aus Prefs (agentMaxIter etc.), Workspace-Parameter unbenutzt.
     * Bei prefs != null werden zusätzlich die Per-Rollen-Modelle verdrahtet (Keys
     * role_model_planner/explorer/coder/reviewer, Format "Provider|ModelId"): zur Spec wird
     * der passende ModelCatalog-Eintrag gesucht und via ApiClient.engineFor eine Engine
     * gebaut (SubagentManager.runTask nutzt sie statt der Loop-Engine). Ungültige/unbekannte
     * Specs werden still ignoriert (Rolle fällt auf die Loop-Engine zurück); JVM-Tests
     * übergeben prefs = null und laufen durch den Zweig gar nicht erst.
     */
    public static AgentConfig fromPrefs(Prefs prefs, Workspace unused) {
        int maxIter = prefs != null ? prefs.getAgentMaxIter() : 12;
        double temp = prefs != null ? prefs.getTemperature() : 0.7;
        AgentConfig cfg = new AgentConfig(maxIter, (int) Math.round(temp * 1000), 4096, "", null, true);
        if (prefs != null) {
            String[][] roles = {
                    {"planner", prefs.getRoleModelPlanner()},
                    {"explorer", prefs.getRoleModelExplorer()},
                    {"coder", prefs.getRoleModelCoder()},
                    {"reviewer", prefs.getRoleModelReviewer()}};
            for (String[] r : roles) {
                String spec = r[1];
                if (spec == null || spec.trim().isEmpty()) continue;
                int bar = spec.indexOf('|');
                if (bar <= 0 || bar >= spec.length() - 1) continue;   // leerer Provider oder ModelId
                String provider = spec.substring(0, bar).trim();
                String modelId = spec.substring(bar + 1).trim();
                try {
                    for (ModelCatalog.ModelEntry e : ModelCatalog.getAll()) {
                        if (provider.equals(e.provider) && modelId.equals(e.modelId)) {
                            cfg = cfg.withRoleEngine(r[0], ApiClient.engineFor(e, prefs));
                            break;
                        }
                    }
                } catch (Exception ignored) {
                    // ungültige Rollen-Spec: Rolle nutzt weiterhin die Loop-Engine
                }
            }
        }
        return cfg;
    }
}
