package com.fullaicontr;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Parse provider/model hints returned by AskOrth discovery endpoints. */
public final class AskOrthProviderCatalog {
    public static final String ASKORTH_URL = "https://www.askorth.com";

    public static final class Entry {
        public final String name;
        public final String model;
        public final String baseUrl;
        public final boolean keyless;
        Entry(String name, String model, String baseUrl, boolean keyless) {
            this.name = name;
            this.model = model;
            this.baseUrl = baseUrl;
            this.keyless = keyless;
        }
    }

    private AskOrthProviderCatalog() { }

    public static String[] discoveryPaths() {
        return new String[]{
                "/api/providers", "/api/models", "/v1/models", "/models"
        };
    }

    public static List<String> candidateUrls(String baseUrl) {
        String base = normalizeBase(baseUrl);
        List<String> urls = new ArrayList<>();
        for (String path : discoveryPaths())
            urls.add(base + path);
        return Collections.unmodifiableList(urls);
    }

    public static String normalizeBase(String baseUrl) {
        String base = baseUrl == null ? ASKORTH_URL : baseUrl.trim();
        if (base.isEmpty()) base = ASKORTH_URL;
        while (base.endsWith("/")) base = base.substring(0, base.length() - 1);
        return base;
    }

    public static List<Entry> parse(String json) throws JSONException {
        if (json == null || json.trim().isEmpty()) return Collections.emptyList();
        JSONObject root = new JSONObject(json);
        JSONArray providerArray = root.optJSONArray("providers");
        JSONArray modelArray = root.optJSONArray("models");
        JSONArray dataArray = root.optJSONArray("data");
        Map<String, Entry> entries = new LinkedHashMap<>();

        if (providerArray != null) {
            for (int i = 0; i < providerArray.length(); i++) {
                JSONObject item = providerArray.optJSONObject(i);
                if (item != null) addProvider(entries, item);
            }
        }
        if (modelArray != null) {
            for (int i = 0; i < modelArray.length(); i++) {
                JSONObject item = modelArray.optJSONObject(i);
                if (item != null) addModel(entries, item);
            }
        }
        if (dataArray != null) {
            for (int i = 0; i < dataArray.length(); i++) {
                JSONObject item = dataArray.optJSONObject(i);
                if (item != null) addModel(entries, item);
            }
        }
        return Collections.unmodifiableList(new ArrayList<>(entries.values()));
    }

    private static void addProvider(Map<String, Entry> entries, JSONObject item) {
        String name = first(item, "name", "id", "provider");
        if (name.isEmpty()) return;
        String model = first(item, "model", "default_model", "defaultModel");
        String baseUrl = first(item, "baseUrl", "base_url", "apiBase");
        boolean keyless = item.optBoolean("keyless", item.optBoolean("free", false));
        entries.put(name, new Entry(name, model, baseUrl, keyless));
    }

    private static void addModel(Map<String, Entry> entries, JSONObject item) {
        String model = first(item, "id", "model", "name");
        if (model.isEmpty()) return;
        String provider = first(item, "provider", "owned_by", "name");
        if (provider.isEmpty()) provider = "AskOrth";
        String baseUrl = first(item, "baseUrl", "base_url", "apiBase");
        boolean keyless = item.optBoolean("keyless", item.optBoolean("free", false));
        Entry previous = entries.get(provider);
        if (previous == null) entries.put(provider, new Entry(provider, model, baseUrl, keyless));
        else if (previous.model.isEmpty()) entries.put(provider,
                new Entry(provider, model, previous.baseUrl, previous.keyless || keyless));
    }

    private static String first(JSONObject item, String... keys) {
        for (String key : keys) {
            String value = item.optString(key, "").trim();
            if (!value.isEmpty()) return value;
        }
        return "";
    }
}
