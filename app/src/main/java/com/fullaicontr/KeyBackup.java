package com.fullaicontr;

import org.json.JSONArray;
import org.json.JSONObject;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Key-/Provider-Konfiguration als Datei sichern (überlebt App-Deinstallation):
 * {"app":"fullaicontr","version":1,
 *  "prefs":{ "key_<Provider>": "...", "url_<Provider>": "...", "model_<Provider>": "..." },
 *  "customProviders":[...], "personalities":[...]}
 *
 * Die App-Dateien (EncryptedSharedPreferences) werden bei Deinstallation gelöscht – die
 * Sicherungsdatei (SAF, z.B. Downloads) bleibt bestehen und kann nach der Neuinstallation
 * wieder importiert werden. Auto-Sync: solange die App installiert ist, schreibt sie nach
 * jeder Änderung zurück in die gemerkte Datei (Persistable URI).
 *
 * JSON-Bau/-Parse ist reine org.json-Logik – JVM-testbar.
 */
public final class KeyBackup {

    public static final int VERSION = 1;

    private KeyBackup() { }

    /** Sicheraufbau bauen. prefsDump = alle key_/url_/model_-Einträge, custom/personalities = rohe JSON-Arrays (nullable). */
    public static String buildJson(Map<String, String> prefsDump, String customProvidersJson, String personalitiesJson) {
        try {
            JSONObject root = new JSONObject()
                    .put("app", "fullaicontr")
                    .put("version", VERSION);
            JSONObject prefs = new JSONObject();
            if (prefsDump != null)
                for (Map.Entry<String, String> e : prefsDump.entrySet()) prefs.put(e.getKey(), e.getValue());
            root.put("prefs", prefs);
            if (customProvidersJson != null && !customProvidersJson.trim().isEmpty())
                root.put("customProviders", new JSONArray(customProvidersJson));
            if (personalitiesJson != null && !personalitiesJson.trim().isEmpty())
                root.put("personalities", new JSONArray(personalitiesJson));
            return root.toString(2);
        } catch (Exception e) {
            return "{}";
        }
    }

    /** prefs-Einträge aus Sicherung lesen (key_/url_/model_), leer wenn ungültig. */
    public static Map<String, String> parsePrefs(String json) {
        Map<String, String> out = new LinkedHashMap<>();
        try {
            JSONObject root = new JSONObject(json);
            if (!"fullaicontr".equals(root.optString("app"))) return out;
            JSONObject prefs = root.optJSONObject("prefs");
            if (prefs == null) return out;
            java.util.Iterator<String> it = prefs.keys();
            while (it.hasNext()) {
                String k = it.next();
                if (k.startsWith("key_") || k.startsWith("url_") || k.startsWith("model_")) {
                    String v = prefs.optString(k, null);
                    if (v != null) out.put(k, v);
                }
            }
        } catch (Exception ignored) { }
        return out;
    }

    /** Custom-Provider-JSON-Array aus Sicherung (null wenn nicht enthalten). */
    public static String parseCustomProviders(String json) {
        try {
            JSONObject root = new JSONObject(json);
            if (root.has("customProviders")) return root.getJSONArray("customProviders").toString();
        } catch (Exception ignored) { }
        return null;
    }

    /** Persönlichkeiten-JSON-Array aus Sicherung (null wenn nicht enthalten). */
    public static String parsePersonalities(String json) {
        try {
            JSONObject root = new JSONObject(json);
            if (root.has("personalities")) return root.getJSONArray("personalities").toString();
        } catch (Exception ignored) { }
        return null;
    }
}
