package com.fullaicontr;

import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.List;

/**
 * Provider-Test-Suite: testet ALLE Provider mit hinterlegtem Key (bzw. keyless direkt),
 * speichert VORAB einen Manifest aller Provider+Modelle und DANACH die Ergebnisse.
 * ⚙️ Einstellungen → „✅ Nur positiv getestete anzeigen" filtert das Modell-Dropdown
 * auf Provider mit bestandenem Test.
 *
 * JVM-testbare Teile: Klassifizierung, Manifest- und Ergebnis-JSON. Der HTTP-Test selbst
 * läuft app-seitig über ApiClient.callSingle (nutzt den hinterlegten Key bzw. keyless).
 */
public final class ProviderTester {

    private ProviderTester() { }

    public static final String OK = "ok", ERROR = "error", NO_KEY = "no-key", LIMIT = "limit";

    /** Ergebnis-Klassifizierung aus einem ApiClient.Result-Text (JVM-testbar). */
    public static String classify(boolean isError, String text) {
        if (!isError) return OK;
        if (text != null && text.startsWith("Kein API-Key")) return NO_KEY;
        if (IpRotator.isQuotaSignal(text)) return LIMIT;
        return ERROR;
    }

    /** Vorab-Manifest: alle Provider (alphabetisch) mit ihren Katalog-Modellen als JSON. */
    public static String buildManifest(List<ModelCatalog.ModelEntry> catalog, List<String> customProviderNames) {
        try {
            java.util.LinkedHashMap<String, JSONArray> byProvider = new java.util.LinkedHashMap<>();
            for (ModelCatalog.ModelEntry e : catalog) {
                if ("Image".equalsIgnoreCase(e.category)) continue;
                JSONArray arr = byProvider.get(e.provider);
                if (arr == null) { arr = new JSONArray(); byProvider.put(e.provider, arr); }
                arr.put(new JSONObject().put("model", e.modelId).put("name", e.name)
                        .put("free", e.free).put("needsKey", e.needsKey));
            }
            if (customProviderNames != null)
                for (String c : customProviderNames)
                    byProvider.putIfAbsent(c, new JSONArray().put(new JSONObject().put("model", "(eigener)").put("name", c).put("free", false).put("needsKey", true)));
            JSONArray root = new JSONArray();
            List<String> names = new ArrayList<>(byProvider.keySet());
            java.util.Collections.sort(names, String.CASE_INSENSITIVE_ORDER);
            for (String p : names)
                root.put(new JSONObject().put("provider", p).put("models", byProvider.get(p)));
            return root.toString(2);
        } catch (Exception e) {
            return "[]";
        }
    }

    /** Ergebnisse als JSON: [{"provider","status","ok","detail","latencyMs","model","testedAt"}]. */
    public static String buildResultsJson(List<TestEntry> results) {
        try {
            JSONArray arr = new JSONArray();
            for (TestEntry t : results) {
                arr.put(new JSONObject().put("provider", t.provider).put("status", t.status)
                        .put("ok", t.status.equals(OK)).put("detail", t.detail == null ? "" : t.detail)
                        .put("latencyMs", t.latencyMs).put("model", t.model == null ? "" : t.model)
                        .put("testedAt", t.testedAt));
            }
            return arr.toString(2);
        } catch (Exception e) {
            return "[]";
        }
    }

    /** Ergebnisse aus gespeichertem JSON lesen (provider -> ok?). */
    public static java.util.Map<String, Boolean> parseOkMap(String json) {
        java.util.Map<String, Boolean> out = new java.util.LinkedHashMap<>();
        try {
            JSONArray arr = new JSONArray(json);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                out.put(o.optString("provider"), o.optBoolean("ok"));
            }
        } catch (Exception ignored) { }
        return out;
    }

    /** Ergebnis-Eintrag (einfach, public Felder wie im Rest der App üblich). */
    public static class TestEntry {
        public final String provider;
        public final String status;      // ok | error | no-key | limit
        public final String detail;      // Root-Cause (gekürzt) bei error/limit
        public final long latencyMs;
        public final String model;
        public final long testedAt;      // epoch ms
        public TestEntry(String provider, String status, String detail, long latencyMs, String model, long testedAt) {
            this.provider = provider; this.status = status; this.detail = detail;
            this.latencyMs = latencyMs; this.model = model; this.testedAt = testedAt;
        }
        public boolean ok() { return OK.equals(status); }
    }
}
