package com.fullaicontr;

import android.content.Context;
import android.content.SharedPreferences;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

public class Prefs {
    private SharedPreferences sp;
    private boolean secureMode = false;
    private boolean plaintextFallback = false;   // FIX #18

    public Prefs(Context ctx) {
        try {
            sp = CryptoHelper.getEncryptedPrefs(ctx);
        } catch (Exception e) {
            sp = ctx.getSharedPreferences("fullaicontr_fallback", Context.MODE_PRIVATE);
            plaintextFallback = true;
        }
        // FIX: Secret-Modus ueberlebt jetzt den App-Neustart (vorher nur im RAM)
        secureMode = sp.getBoolean("secure_mode", false);
    }

    /** true, wenn die verschluesselten Prefs nicht verfuegbar waren und Keys unverschluesselt landen wuerden. */
    public boolean isPlaintextFallback() { return plaintextFallback; }

    public void setSecureMode(boolean enabled) {
        this.secureMode = enabled;
        sp.edit().putBoolean("secure_mode", enabled).apply();
    }
    public boolean isSecureMode() { return secureMode; }

    public String getApiKey(String provider) { return sp.getString("key_" + provider, ""); }
    public void setApiKey(String provider, String key) { sp.edit().putString("key_" + provider, key).apply(); }
    public String getProviderUrl(String provider) { return sp.getString("url_" + provider, ""); }
    public void setProviderUrl(String provider, String url) { sp.edit().putString("url_" + provider, url).apply(); }
    public String getProviderModel(String provider) { return sp.getString("model_" + provider, ""); }
    public void setProviderModel(String provider, String model) { sp.edit().putString("model_" + provider, model).apply(); }
    public String getHistory() { return sp.getString("chat_history", "[]"); }
    public void saveHistory(String json) { if (!secureMode) sp.edit().putString("chat_history", json).apply(); }
    /** FIX #10: Loescht die gespeicherte Historie wirklich (auch zur Laufzeit, nicht nur .apply-Queue). */
    public void wipeHistory() {
        sp.edit().remove("chat_history").commit();
    }
    /** Multi-Konversationen (ChatSessions-JSON). */
    public String getChatSessions() { return sp.getString("chat_sessions", "{\"active\":\"\",\"sessions\":[]}"); }
    public void setChatSessions(String v) { sp.edit().putString("chat_sessions", v == null ? "" : v).apply(); }
    public double getTemperature() { return sp.getFloat("temperature", 0.7f); }
    public void setTemperature(double v) { sp.edit().putFloat("temperature", (float) v).apply(); }
    public int getMaxTokens() { return sp.getInt("max_tokens", 1024); }
    public void setMaxTokens(int v) { sp.edit().putInt("max_tokens", v).apply(); }
    public boolean getFallbackEnabled() { return sp.getBoolean("fallback_enabled", true); }
    public void setFallbackEnabled(boolean v) { sp.edit().putBoolean("fallback_enabled", v).apply(); }
    public int getHistoryWindow() { return sp.getInt("history_window", 8); }
    public void setHistoryWindow(int v) { sp.edit().putInt("history_window", v).apply(); }

    /** Kontext-Kompression: älteren Verlauf automatisch zusammenfassen statt hart abzuschneiden (default true). */
    public boolean isContextCompression() { return sp.getBoolean("context_compression", true); }
    public void setContextCompression(boolean v) { sp.edit().putBoolean("context_compression", v).apply(); }
    public String getSystemPrompt() { return sp.getString("system_prompt", "Du bist ein hilfreicher KI-Assistent."); }
    public void setSystemPrompt(String v) { sp.edit().putString("system_prompt", v).apply(); }
    public boolean getAutoScroll() { return sp.getBoolean("auto_scroll", true); }
    public void setAutoScroll(boolean v) { sp.edit().putBoolean("auto_scroll", v).apply(); }
    public boolean getShowProvider() { return sp.getBoolean("show_provider", true); }
    public void setShowProvider(boolean v) { sp.edit().putBoolean("show_provider", v).apply(); }
    public boolean getDarkMode() { return sp.getBoolean("dark_mode", false); }
    public void setDarkMode(boolean v) { sp.edit().putBoolean("dark_mode", v).apply(); }
    public int getFontSize() { return sp.getInt("font_size", 18); }
    public void setFontSize(int v) { sp.edit().putInt("font_size", v).apply(); }
    public int getEditorIndentSize() {
        int value = sp.getInt("editor_indent_size", 4);
        return value == 2 || value == 8 ? value : 4;
    }
    public void setEditorIndentSize(int v) {
        sp.edit().putInt("editor_indent_size", v == 2 || v == 8 ? v : 4).apply();
    }
    public boolean getEditorUseSpaces() { return sp.getBoolean("editor_use_spaces", true); }
    public void setEditorUseSpaces(boolean v) { sp.edit().putBoolean("editor_use_spaces", v).apply(); }
    public int getEditorFontSize() {
        return Math.max(10, Math.min(24, sp.getInt("editor_font_size", 13)));
    }
    public void setEditorFontSize(int size) {
        sp.edit().putInt("editor_font_size", Math.max(10, Math.min(24, size))).apply();
    }
    public String getEditorTheme() { return sp.getString("editor_theme", "system"); }
    public void setEditorTheme(String theme) {
        if (!"system".equals(theme) && !"light".equals(theme)
                && !"dark".equals(theme) && !"contrast".equals(theme)) theme = "system";
        sp.edit().putString("editor_theme", theme).apply();
    }
    public String getEditorShortcutModifier() {
        return EditorKeymap.normalizeModifier(sp.getString("editor_shortcut_modifier", "ctrl"));
    }
    public void setEditorShortcutModifier(String modifier) {
        sp.edit().putString("editor_shortcut_modifier",
                EditorKeymap.normalizeModifier(modifier)).apply();
    }
    public boolean getQuickReplies() { return sp.getBoolean("quick_replies", true); }
    public void setQuickReplies(boolean v) { sp.edit().putBoolean("quick_replies", v).apply(); }
    public boolean getCopyButton() { return sp.getBoolean("copy_button", true); }
    public void setCopyButton(boolean v) { sp.edit().putBoolean("copy_button", v).apply(); }
    public boolean getNotifications() { return sp.getBoolean("notifications", true); }
    public void setNotifications(boolean v) { sp.edit().putBoolean("notifications", v).apply(); }
    public boolean getAnimations() { return sp.getBoolean("animations", true); }
    public void setAnimations(boolean v) { sp.edit().putBoolean("animations", v).apply(); }
    public boolean getShowTimestamps() { return sp.getBoolean("show_timestamps", true); }
    public void setShowTimestamps(boolean v) { sp.edit().putBoolean("show_timestamps", v).apply(); }
    public boolean getShowLatency() { return sp.getBoolean("show_latency", true); }
    public void setShowLatency(boolean v) { sp.edit().putBoolean("show_latency", v).apply(); }
    public int getAutoDeleteDays() { return sp.getInt("auto_delete_days", 0); }
    public void setAutoDeleteDays(int v) { sp.edit().putInt("auto_delete_days", v).apply(); }
    public String getPersonality() { return sp.getString("personality", "Freundlicher Assistent"); }
    public void setPersonality(String v) { sp.edit().putString("personality", v).apply(); }
    public String getCustomPersonalities() { return sp.getString("custom_personalities", "[]"); }
    public void saveCustomPersonalities(String json) { sp.edit().putString("custom_personalities", json).apply(); }

    public List<CustomProvider> getCustomProviders() {
        String json = sp.getString("custom_providers", "");
        if (!json.isEmpty()) {
            try {
                JSONArray arr = new JSONArray(json);
                List<CustomProvider> list = new ArrayList<>();
                for (int i = 0; i < arr.length(); i++) list.add(CustomProvider.fromJson(arr.getJSONObject(i)));
                return list;
            } catch (JSONException ignored) {}
        }
        return new ArrayList<>();
    }
    public void addCustomProvider(CustomProvider p) {
        List<CustomProvider> list = getCustomProviders(); list.add(p);
        try {
            JSONArray arr = new JSONArray();
            for (CustomProvider cp : list) arr.put(cp.toJson());
            sp.edit().putString("custom_providers", arr.toString()).apply();
        } catch (JSONException ignored) {}
    }
    public void removeCustomProvider(String name) {
        List<CustomProvider> out = new ArrayList<>();
        for (CustomProvider cp : getCustomProviders()) if (!cp.name.equals(name)) out.add(cp);
        setCustomProviders(out);
    }
    /** Ersetzt die komplette Liste (fuer Bearbeiten/Loeschen im ProviderManagerDialog). */
    public void setCustomProviders(List<CustomProvider> list) {
        try {
            JSONArray arr = new JSONArray();
            for (CustomProvider cp : list) arr.put(cp.toJson());
            sp.edit().putString("custom_providers", arr.toString()).apply();
        } catch (JSONException ignored) {}
    }

    // =====================================================================================
    // Antwort-Streaming (Chat): Token-für-Token-Anzeige während der Antwort (default an).
    // Wirkt in openai-kompatiblen, anthropic- und gemini-Chat-Pfaden ("stream": true + SSE)
    // sowie Gradio; llamacpp/local bleibt blockierend.
    // =====================================================================================
    /** Antwort-Streaming im Chat (SSE-Deltas live anzeigen, default true). */
    public boolean isStreaming() { return sp.getBoolean("chat_streaming", true); }
    public void setStreaming(boolean v) { sp.edit().putBoolean("chat_streaming", v).apply(); }

    // =====================================================================================
    // 🔊 Text-to-Speech (Vorlesen): on-device über TtsManager (gratis, kein Cloud-Dienst).
    // =====================================================================================
    /** Antworten automatisch vorlesen (default false) – on-device TTS. */
    public boolean isTts() { return sp.getBoolean("tts_enabled", false); }
    public void setTts(boolean v) { sp.edit().putBoolean("tts_enabled", v).apply(); }

    // =====================================================================================
    // Agent-Modus (DESIGN.md §15): Modus-Schalter, Iterationen und Approval-Verhalten.
    // =====================================================================================
    /** Agent-Modus ein/aus (default true) – anstatt Plain-Chat startet sendMessage den AgentLoop. */
    public boolean isAgentMode() { return sp.getBoolean("agent_mode_enabled", true); }
    public void setAgentMode(boolean v) { sp.edit().putBoolean("agent_mode_enabled", v).apply(); }

    /** Maximale Agent-Iterationen pro Aufgabe (default 12). */
    public int getAgentMaxIter() { return sp.getInt("agent_max_iter", 12); }
    public void setAgentMaxIter(int v) { sp.edit().putInt("agent_max_iter", v).apply(); }

    /** Auto-Approve: Schreib-Tools ohne Bestätigung ausführen (default false). */
    public boolean isAgentAutoApprove() { return sp.getBoolean("agent_auto_approve", false); }
    public void setAgentAutoApprove(boolean v) { sp.edit().putBoolean("agent_auto_approve", v).apply(); }

    // ---- Lauf-State für Crash-Recovery/Session-Resume (JSON von AgentRunState) ----
    /** Lauf-State für Crash-Recovery/Session-Resume (JSON von AgentRunState). */
    public String getAgentRunState() { return sp.getString("agent_run_state", ""); }
    public void setAgentRunState(String v) { sp.edit().putString("agent_run_state", v == null ? "" : v).apply(); }

    /** Crushed-Flag (wird beim Start geprüft; App-Kill während Lauf = status bleibt "running" → gilt als crashed). */
    public boolean hasCrashedRun() {
        String s = getAgentRunState();
        if (s == null || s.isEmpty()) return false;
        AgentRunState st = AgentRunState.parse(s);
        return st != null && st.isRunning();
    }
    public void clearAgentRunState() { setAgentRunState(""); }

    // ---- Rollen-Modell-Overrides für Subagenten (Feature: Per-Rolle-Modellwahl) ----
    /** Format "Provider|Modell-Id"; leer = Loop-Entry des Haupt-Agenten. */
    public String getRoleModelPlanner() { return sp.getString("role_model_planner", ""); }
    public void setRoleModelPlanner(String v) { sp.edit().putString("role_model_planner", v == null ? "" : v).apply(); }

    public String getRoleModelExplorer() { return sp.getString("role_model_explorer", ""); }
    public void setRoleModelExplorer(String v) { sp.edit().putString("role_model_explorer", v == null ? "" : v).apply(); }

    public String getRoleModelCoder() { return sp.getString("role_model_coder", ""); }
    public void setRoleModelCoder(String v) { sp.edit().putString("role_model_coder", v == null ? "" : v).apply(); }

    public String getRoleModelReviewer() { return sp.getString("role_model_reviewer", ""); }
    public void setRoleModelReviewer(String v) { sp.edit().putString("role_model_reviewer", v == null ? "" : v).apply(); }

    // ---- Eigene Rollen-Prompts für Subagenten (Feature: editierbare Rollen-Prompts) ----
    /** Eigener Rollen-Prompt (leer = eingebauter Prompt aus SubagentManager.rolePrompt). */
    public String getRolePromptPlanner() { return sp.getString("role_prompt_planner", ""); }
    public void setRolePromptPlanner(String v) { sp.edit().putString("role_prompt_planner", v == null ? "" : v).apply(); }

    public String getRolePromptExplorer() { return sp.getString("role_prompt_explorer", ""); }
    public void setRolePromptExplorer(String v) { sp.edit().putString("role_prompt_explorer", v == null ? "" : v).apply(); }

    public String getRolePromptCoder() { return sp.getString("role_prompt_coder", ""); }
    public void setRolePromptCoder(String v) { sp.edit().putString("role_prompt_coder", v == null ? "" : v).apply(); }

    public String getRolePromptReviewer() { return sp.getString("role_prompt_reviewer", ""); }
    public void setRolePromptReviewer(String v) { sp.edit().putString("role_prompt_reviewer", v == null ? "" : v).apply(); }

    /** Reviewer-Gate: nach dem Haupt-Loop einen Reviewer-Run ausführen und nur bei "FREIGABE" akzeptieren (default false). */
    public boolean isReviewerGate() { return sp.getBoolean("reviewer_gate", false); }
    public void setReviewerGate(boolean v) { sp.edit().putBoolean("reviewer_gate", v).apply(); }

    // ---- Modell-Filter (An/Aus pro Kategorie, AND-Logik; alle aus = alle Modelle anzeigen) ----
    public boolean getModelFilterPaid() { return sp.getBoolean("model_filter_paid", false); }
    public void setModelFilterPaid(boolean v) { sp.edit().putBoolean("model_filter_paid", v).apply(); }
    public boolean getModelFilterFree() { return sp.getBoolean("model_filter_free", false); }
    public void setModelFilterFree(boolean v) { sp.edit().putBoolean("model_filter_free", v).apply(); }
    public boolean getModelFilterAnonym() { return sp.getBoolean("model_filter_anonym", false); }
    public void setModelFilterAnonym(boolean v) { sp.edit().putBoolean("model_filter_anonym", v).apply(); }
    public boolean getModelFilterFilterless() { return sp.getBoolean("model_filter_filterless", false); }
    public void setModelFilterFilterless(boolean v) { sp.edit().putBoolean("model_filter_filterless", v).apply(); }
    public boolean getModelFilterUncensored() { return sp.getBoolean("model_filter_uncensored", false); }
    public void setModelFilterUncensored(boolean v) { sp.edit().putBoolean("model_filter_uncensored", v).apply(); }

    public boolean anyModelFilterActive() {
        return getModelFilterPaid() || getModelFilterFree() || getModelFilterAnonym()
                || getModelFilterFilterless() || getModelFilterUncensored();
    }

    /** Aktives Projekt im Datei-Explorer/Workspace ("" = kein Projekt, Arbeits-Root = Workspace-Root). */
    public String getActiveProject() { return sp.getString("workspace_active_project", ""); }
    public void setActiveProject(String v) { sp.edit().putString("workspace_active_project", v == null ? "" : v).apply(); }

    /** Automatischer IP-Wechsel bei aufgebrauchten Anfragen pro IP (default true). */
    public boolean isIpAutoRotate() { return sp.getBoolean("ip_auto_rotate", true); }
    public void setIpAutoRotate(boolean v) { sp.edit().putBoolean("ip_auto_rotate", v).apply(); }

    /** Eigene Rotations-Proxys, CSV "host:port:type(=socks5|http)" (zusätzlich zu direct/Tor). */
    public String getRotateProxies() { return sp.getString("ip_rotate_proxies", ""); }
    public void setRotateProxies(String v) { sp.edit().putString("ip_rotate_proxies", v == null ? "" : v.trim()).apply(); }

    /** Multi-Route-Failover: bei Limit/Quota über andere Modelle/Provider (Free-Tier) weitermachen (default true). */
    public boolean isAutoRoute() { return sp.getBoolean("agent_auto_route", true); }
    public void setAutoRoute(boolean v) { sp.edit().putBoolean("agent_auto_route", v).apply(); }

    /** ∞-Modus: nach erschöpften Routen weiter in Runden (mit Pause) bis Erfolg oder Stop (default false). */
    public boolean isRouteUnlimited() { return sp.getBoolean("agent_route_unlimited", false); }
    public void setRouteUnlimited(boolean v) { sp.edit().putBoolean("agent_route_unlimited", v).apply(); }

    /** Clean-Vordergrund: nur Frage/Antwort/Code/Dateien zeigen – Agent-/Tool-Events nur auf Wunsch (default true). */
    public boolean isCleanView() { return sp.getBoolean("agent_clean_view", true); }
    public void setCleanView(boolean v) { sp.edit().putBoolean("agent_clean_view", v).apply(); }

    // ---- Budget / Kosten-Management (K15): Limits, Billig-Modus, Zähler-State ----

    /** Budget: max. Requests pro Provider und Tag (0 = unbegrenzt, default 0). */
    public int getBudgetMaxPerProvider() { return sp.getInt("budget_max_per_provider", 0); }
    public void setBudgetMaxPerProvider(int v) { sp.edit().putInt("budget_max_per_provider", Math.max(0, v)).apply(); }

    /** 🚫 Refusal-Bypass: bei Inhalts-Ablehnung automatisch zum nächsten ungefilterten Anbieter (default true). */
    public boolean isRefusalBypass() { return sp.getBoolean("refusal_bypass", true); }
    public void setRefusalBypass(boolean v) { sp.edit().putBoolean("refusal_bypass", v).apply(); }

    /** Starte immer mit einem getesteten Gratis-Anbieter (Pollinations zuerst) statt Nutzer-Wahl (default true). */
    public boolean isStartFreeTested() { return sp.getBoolean("start_free_tested", true); }
    public void setStartFreeTested(boolean v) { sp.edit().putBoolean("start_free_tested", v).apply(); }

    /** Billig-Modus: nur keyless/Gratis-Modelle als Routen (kein Key-Provider) (default false). */
    public boolean isBudgetFreeOnly() { return sp.getBoolean("budget_free_only", false); }
    public void setBudgetFreeOnly(boolean v) { sp.edit().putBoolean("budget_free_only", v).apply(); }

    /** Budget-Zähler-State (BudgetManager-JSON). */
    public String getBudgetState() { return sp.getString("budget_state", "{}"); }
    public void setBudgetState(String v) { sp.edit().putString("budget_state", v == null ? "{}" : v).apply(); }

    // ---- GitHub-Integration (K12: Remote push/pull via REST) ----

    /** GitHub Personal Access Token (fine-grained mit repo/contents-Rechten); verschlüsselt wie API-Keys. */
    public String getGitHubToken() { return sp.getString("github_token", ""); }
    public void setGitHubToken(String v) { sp.edit().putString("github_token", v == null ? "" : v.trim()).apply(); }

    /** Login-Name des verifizierten Tokens ("" = nicht angemeldet) – wird für "Angemeldet als …" gemerkt. */
    public String getGitHubLogin() { return sp.getString("github_login", ""); }
    public void setGitHubLogin(String v) { sp.edit().putString("github_login", v == null ? "" : v.trim()).apply(); }

    /** Repo-Verknüpfung eines Projekts: "owner/repo" ("" = keine). Key je Projekt. */
    public String getGitHubRepo(String project) {
        return sp.getString("gh_repo_" + (project == null ? "" : project), "");
    }
    public void setGitHubRepo(String project, String ownerRepo) {
        sp.edit().putString("gh_repo_" + (project == null ? "" : project),
                ownerRepo == null ? "" : ownerRepo.trim()).apply();
    }

    /** Branch-Override des Projekts ("" = Repo-Default-Branch, z.B. main). Experiment-Branch für den Agent. */
    public String getGitHubBranch(String project) {
        return sp.getString("gh_branch_" + (project == null ? "" : project), "");
    }
    public void setGitHubBranch(String project, String branch) {
        sp.edit().putString("gh_branch_" + (project == null ? "" : project),
                branch == null ? "" : branch.trim()).apply();
    }

    /** Auto-Push: nach jedem erfolgreichen Agent-Lauf automatisch ins verknüpfte Repo pushen (default false, Opt-in). */
    public boolean isGitHubAutoPush() { return sp.getBoolean("github_auto_push", false); }
    public void setGitHubAutoPush(boolean v) { sp.edit().putBoolean("github_auto_push", v).apply(); }

    // ---- Key-/Konfigurations-Sicherung (überlebt App-Deinstallation) ----

    /** Alle key_/url_/model_-Einträge (für KeyBackup.export). */
    public java.util.Map<String, String> dumpProviderPrefs() {
        java.util.Map<String, String> out = new java.util.LinkedHashMap<>();
        for (java.util.Map.Entry<String, ?> e : sp.getAll().entrySet()) {
            if (e.getValue() == null) continue;
            String k = e.getKey();
            if (k.startsWith("key_") || k.startsWith("url_") || k.startsWith("model_"))
                out.put(k, String.valueOf(e.getValue()));
        }
        return out;
    }

    /** Wiederherstellen aus Sicherung; liefert Anzahl der geschriebenen Einträge. */
    public int restoreProviderPrefs(java.util.Map<String, String> kv) {
        int n = 0;
        android.content.SharedPreferences.Editor ed = sp.edit();
        for (java.util.Map.Entry<String, String> e : kv.entrySet()) { ed.putString(e.getKey(), e.getValue()); n++; }
        ed.apply();
        return n;
    }

    /** Anzahl vorhandener Keys (für "keine Keys vorhanden"-Erkennung beim Restore-Hinweis). */
    public int countKeys() {
        int n = 0;
        for (java.util.Map.Entry<String, ?> e : sp.getAll().entrySet())
            if (e.getKey().startsWith("key_") && e.getValue() != null && !String.valueOf(e.getValue()).isEmpty()) n++;
        return n;
    }

    /** Qualitäts-Tracking-State (Daumen pro Provider). */
    public String getQualityState() { return sp.getString("quality_state", "{}"); }
    public void setQualityState(String v) { sp.edit().putString("quality_state", v == null ? "{}" : v).apply(); }

    /** Enter sendet die Nachricht (default: an); aus = Enter fügt nur einen Zeilenumbruch ein. */
    public boolean isSendOnEnter() { return sp.getBoolean("send_on_enter", true); }
    public void setSendOnEnter(boolean v) { sp.edit().putBoolean("send_on_enter", v).apply(); }

    /** Remote-Katalog-URL (leer = kein Refresh). */
    public String getCatalogUrl() { return sp.getString("catalog_url", ""); }
    public void setCatalogUrl(String v) { sp.edit().putString("catalog_url", v == null ? "" : v.trim()).apply(); }

    /** Auto-Übernahme-Hinweis nur einmal zeigen. */
    public boolean getBoolean(String key, boolean def) { return sp.getBoolean(key, def); }
    public void setBoolean(String key, boolean v) { sp.edit().putBoolean(key, v).apply(); }

    /** Gemerkte Sicherungs-Datei (SAF-URI) für Auto-Sync; "" = keine. */
    public String getBackupUri() { return sp.getString("key_backup_uri", ""); }
    public void setBackupUri(String v) { sp.edit().putString("key_backup_uri", v == null ? "" : v).apply(); }

    /** Roh-Zugriff auf einen String-Pref (für KeyBackup-Export: custom_providers etc.). */
    public String getRawPref(String key) { return sp.getString(key, ""); }
    public void setRawPref(String key, String v) { sp.edit().putString(key, v == null ? "" : v).apply(); }

    // ---- Provider-Test-Suite: Vorab-Manifest + Ergebnisse + Dropdown-Filter ----

    /** Vor dem Test gespeicherten Snapshot aller Provider+Modelle. */
    public String getTestManifest() { return sp.getString("provider_test_manifest", "[]"); }
    public void setTestManifest(String v) { sp.edit().putString("provider_test_manifest", v == null ? "[]" : v).apply(); }

    /** Test-Ergebnisse (JSON von ProviderTester.buildResultsJson). */
    public String getTestResults() { return sp.getString("provider_test_results", "[]"); }
    public void setTestResults(String v) { sp.edit().putString("provider_test_results", v == null ? "[]" : v).apply(); }

    /** ✅ Nur positiv getestete Provider/Modelle im Dropdown anzeigen (default false). */
    public boolean isShowOnlyTested() { return sp.getBoolean("show_only_tested", false); }
    public void setShowOnlyTested(boolean v) { sp.edit().putBoolean("show_only_tested", v).apply(); }

    // statisch: reine JSON-Logik ohne SharedPreferences - damit unit-testbar (#16)
    public static JSONArray filterHistoryByAge(JSONArray arr, int maxAgeDays) {
        if (maxAgeDays <= 0) return arr;
        long now = System.currentTimeMillis();
        long cutoff = now - (maxAgeDays * 24L * 60 * 60 * 1000);
        JSONArray filtered = new JSONArray();
        for (int i = 0; i < arr.length(); i++) {
            try {
                JSONObject obj = arr.getJSONObject(i);
                long ts = obj.optLong("timestamp", now);
                if (ts >= cutoff) filtered.put(obj);
            } catch (JSONException ignored) {}
        }
        return filtered;
    }
}
