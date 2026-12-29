package com.fullaicontr;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/**
 * Remote-Katalog-Refresh: Ersatz/Aufnahme von Modell-Eintraegen per JSON-Datei von einer URL,
 * OHNE App-Update (praeventiv gegen das "Cohere-Problem": Provider entfernt ein Modell,
 * Katalog-Eintrag wird 404).
 *
 * Format der Remote-Datei:
 * <pre>
 * {"replace":[
 *   {"name":"Command A (Cohere)","provider":"Cohere","modelId":"command-a-03-2025",
 *    "category":"Chat","filterType":"No Filter","description":"Neu",
 *    "needsKey":true,"free":false,"apiBase":"https://api.cohere.com/v2"}
 * ]}
 * </pre>
 * Jeder "replace"-Eintrag ersetzt ALLE Basis-Katalog-Eintraege mit gleichem provider+modelId
 * oder (falls kein Match) wird zusaetzlich aufgenommen - Merge-Logik in
 * {@link ModelCatalog#applyOverrides}.
 *
 * Anschlussstelle (noch nicht verdrahtet): MainActivity-Menue -> Katalog-URL aus Prefs ->
 * {@link #applyFromUrl} in Hintergrund-Thread -> Anzahl/Toast anzeigen. NICHT auf dem
 * UI-Thread aufrufen (Netzwerk-IO).
 */
public final class CatalogRemote {
    /** Hartes Limit der Katalog-Datei: abgeschnittenes JSON waere Muell, also lieber Fehler. */
    private static final int MAX_BODY_BYTES = 1024 * 1024; // 1 MB

    /** Kurze Timeouts (wie WebTools), damit ein haengender Host den Aufrufer nicht blockiert. */
    private static final OkHttpClient CLIENT = new OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build();

    private CatalogRemote() {}

    /**
     * Parst das "replace"-Array in ModelEntries. Ungueltige Eintraege (fehlender/leerer
     * name, provider, modelId oder apiBase; kein Objekt) werden uebersprungen.
     * Defaults: category="Chat", filterType="No Filter", needsKey=true, free=false.
     * null/leerer String -> leere Liste; kaputtes JSON -> IllegalArgumentException.
     */
    public static List<ModelCatalog.ModelEntry> parse(String json) {
        List<ModelCatalog.ModelEntry> out = new ArrayList<>();
        if (json == null || json.trim().isEmpty()) return out;
        JSONObject root;
        try {
            root = new JSONObject(json);
        } catch (JSONException e) {
            throw new IllegalArgumentException("Katalog-JSON ungueltig: " + e.getMessage(), e);
        }
        JSONArray replace = root.optJSONArray("replace");
        if (replace == null) return out;
        for (int i = 0; i < replace.length(); i++) {
            JSONObject o = replace.optJSONObject(i);
            if (o == null) continue; // Array-Element ist kein Objekt -> skip
            String name = o.optString("name", "").trim();
            String provider = o.optString("provider", "").trim();
            String modelId = o.optString("modelId", "").trim();
            String apiBase = o.optString("apiBase", "").trim();
            if (name.isEmpty() || provider.isEmpty() || modelId.isEmpty() || apiBase.isEmpty()) continue;
            String category = o.optString("category", "").trim();
            if (category.isEmpty()) category = "Chat";
            String filterType = o.optString("filterType", "").trim();
            if (filterType.isEmpty()) filterType = "No Filter";
            out.add(new ModelCatalog.ModelEntry(name, provider, modelId, category, filterType,
                    o.optString("description", ""), o.optBoolean("needsKey", true),
                    o.optBoolean("free", false), apiBase));
        }
        return out;
    }

    /**
     * GET auf die Katalog-URL mit OkHttp (10s Connect / 20s Read), max 1 MB, UTF-8.
     * HTTP != 2xx -> IllegalArgumentException mit Status. Nur http/https (file:// & Co
     * werden abgelehnt).
     */
    public static String fetch(String url) {
        if (url == null) throw new IllegalArgumentException("Katalog-URL fehlt");
        String u = url.trim();
        if (!u.startsWith("http://") && !u.startsWith("https://"))
            throw new IllegalArgumentException("Katalog-URL muss http/https sein: " + u);
        Request request = new Request.Builder().url(u)
                .header("User-Agent", "FullAiContr-Catalog").build();
        try (Response response = CLIENT.newCall(request).execute()) {
            int code = response.code();
            if (code < 200 || code >= 300)
                throw new IllegalArgumentException("HTTP " + code + " beim Katalog-Fetch von " + u);
            return readCappedUtf8(response.body() == null ? null : response.body().byteStream());
        } catch (IllegalArgumentException e) {
            throw e; // Status/Limit-Fehler unveraendert weiterreichen
        } catch (Exception e) {
            throw new IllegalArgumentException("Katalog-Fetch fehlgeschlagen: "
                    + (e.getMessage() != null ? e.getMessage() : e.toString()), e);
        }
    }

    /** Liest bis MAX_BODY_BYTES als UTF-8; mehr Daten -> IllegalArgumentException. */
    private static String readCappedUtf8(InputStream in) throws java.io.IOException {
        if (in == null) return "";
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        byte[] chunk = new byte[8192];
        int n;
        while ((n = in.read(chunk)) != -1) {
            if (buf.size() + n > MAX_BODY_BYTES)
                throw new IllegalArgumentException("Katalog-Datei zu gross (max 1 MB)");
            buf.write(chunk, 0, n);
        }
        in.close();
        return new String(buf.toByteArray(), StandardCharsets.UTF_8);
    }

    /**
     * fetch + parse + {@link ModelCatalog#applyRemote}. Rueckgabe: Anzahl uebernommener
     * Overrides. Wirft Exception bei Netz-/Format-Fehlern - Aufrufer (UI) zeigt Toast.
     */
    public static int applyFromUrl(String url) {
        List<ModelCatalog.ModelEntry> overrides = parse(fetch(url));
        ModelCatalog.applyRemote(overrides);
        return overrides.size();
    }

    /**
     * Serialisiert Overrides in das gleiche JSON-Format (fuer lokale Spiegelung/Cache,
     * z. B. in den Prefs) - Roundtrip ueber {@link #parse} verlustfrei.
     */
    public static String toJsonForSave(List<ModelCatalog.ModelEntry> entries) {
        try {
            JSONArray arr = new JSONArray();
            if (entries != null) {
                for (ModelCatalog.ModelEntry e : entries) {
                    JSONObject o = new JSONObject();
                    o.put("name", e.name);
                    o.put("provider", e.provider);
                    o.put("modelId", e.modelId);
                    o.put("category", e.category);
                    o.put("filterType", e.filterType);
                    o.put("description", e.description);
                    o.put("needsKey", e.needsKey);
                    o.put("free", e.free);
                    o.put("apiBase", e.apiBase);
                    arr.put(o);
                }
            }
            return new JSONObject().put("replace", arr).toString(2);
        } catch (JSONException e) {
            throw new IllegalStateException("Serialisierung des Katalog-JSON fehlgeschlagen", e);
        }
    }
}
