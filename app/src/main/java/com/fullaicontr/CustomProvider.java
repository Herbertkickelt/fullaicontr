package com.fullaicontr;
import org.json.JSONException;
import org.json.JSONObject;

/** Benutzerdefinierter Provider (selbst angelegt oder aus dem Katalog uebernommen). */
public class CustomProvider {
    public static final String CATEGORY_CHAT = "chat", CATEGORY_CODING = "coding", CATEGORY_IMAGE = "image";
    public String name, baseUrl, apiKey, model, category;
    // Protokoll-Typ (openai|gemini|anthropic|local|uai). Bisher implizit immer "openai" - damit waren
    // Katalog-Eintraege von Google/Anthropic/Uncensored.ai als Custom-Provider unbrauchbar.
    public String type;
    public CustomProvider(String name, String baseUrl, String apiKey, String model, String category) {
        this(name, baseUrl, apiKey, model, category, "openai");
    }
    public CustomProvider(String name, String baseUrl, String apiKey, String model, String category, String type) {
        this.name = name; this.baseUrl = baseUrl; this.apiKey = apiKey; this.model = model;
        this.category = category == null ? CATEGORY_CHAT : category;
        this.type = (type == null || type.isEmpty()) ? "openai" : type;
    }
    public boolean isImageProvider() { return CATEGORY_IMAGE.equals(category); }
    public JSONObject toJson() throws JSONException {
        JSONObject o = new JSONObject();
        o.put("name", name);
        o.put("baseUrl", baseUrl);
        o.put("apiKey", apiKey == null ? "" : apiKey);
        o.put("model", model);
        o.put("category", category);
        o.put("type", type);
        return o;
    }
    public static CustomProvider fromJson(JSONObject o) throws JSONException {
        return new CustomProvider(o.getString("name"), o.getString("baseUrl"),
                o.optString("apiKey", ""), o.getString("model"), o.optString("category", CATEGORY_CHAT),
                o.optString("type", "openai"));
    }
}
