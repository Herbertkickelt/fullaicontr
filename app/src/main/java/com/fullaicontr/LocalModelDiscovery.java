package com.fullaicontr;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/** Discovers models from Ollama, LM Studio, and llama.cpp OpenAI-compatible runtimes. */
public final class LocalModelDiscovery {
    public static final String OLLAMA_URL = "http://127.0.0.1:11434";
    public static final String LM_STUDIO_URL = "http://127.0.0.1:1234";
    public static final String LLAMA_CPP_URL = "http://127.0.0.1:8080";

    private static final OkHttpClient CLIENT = new OkHttpClient.Builder()
            .connectTimeout(800, TimeUnit.MILLISECONDS)
            .readTimeout(2, TimeUnit.SECONDS)
            .build();

    private LocalModelDiscovery() { }

    public static final class Result {
        public final String runtime;
        public final String baseUrl;
        public final List<String> models;
        public final boolean reachable;
        Result(String runtime, String baseUrl, List<String> models, boolean reachable) {
            this.runtime = runtime;
            this.baseUrl = baseUrl;
            this.models = models == null
                    ? Collections.emptyList()
                    : Collections.unmodifiableList(new ArrayList<>(models));
            this.reachable = reachable;
        }
    }

    public static List<Result> discoverLocal() {
        List<Result> results = new ArrayList<>();
        results.add(discover("Ollama", OLLAMA_URL,
                "/api/tags", "/v1/models"));
        results.add(discover("LM Studio", LM_STUDIO_URL,
                "/v1/models", "/v1/models"));
        results.add(discover("llama.cpp", LLAMA_CPP_URL,
                "/v1/models", "/v1/models"));
        return Collections.unmodifiableList(results);
    }

    public static Result discover(String runtime, String baseUrl,
                                  String nativePath, String openAiPath) {
        String base = normalizeBase(baseUrl);
        List<String> models = null;
        boolean reachable = false;
        if (nativePath != null) {
            try {
                String json = get(endpoint(base, nativePath));
                reachable = true;
                models = parseNative(runtime, json);
            } catch (Exception ignored) { }
        }
        if (models == null || models.isEmpty()) {
            try {
                String json = get(endpoint(base, openAiPath));
                reachable = true;
                models = parseOpenAiModels(json);
            } catch (Exception ignored) { }
        }
        if (models == null) models = Collections.emptyList();
        Map<String, Boolean> unique = new LinkedHashMap<>();
        for (String model : models)
            if (model != null && !model.trim().isEmpty())
                unique.put(model.trim(), true);
        return new Result(runtime, base, new ArrayList<>(unique.keySet()), reachable);
    }

    public static Result discoverEndpoint(String runtime, String baseUrl) {
        String nativePath = "Ollama".equals(runtime) ? "/api/tags" : null;
        return discover(runtime, baseUrl, nativePath, "/v1/models");
    }

    /**
     * Validates a model-server base URL. Cleartext is intentionally restricted to device
     * loopback; a server on another device must use HTTPS to avoid exposing prompts on the LAN.
     */
    public static String validateBaseUrl(String baseUrl) {
        String base = normalizeBase(baseUrl);
        final URI uri;
        try {
            uri = URI.create(base);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Ungültige Server-URL", e);
        }
        String scheme = uri.getScheme();
        String host = uri.getHost();
        if (scheme == null || host == null || uri.getRawUserInfo() != null
                || uri.getRawQuery() != null || uri.getRawFragment() != null
                || !("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme))) {
            throw new IllegalArgumentException("Bitte eine HTTP(S)-Basis-URL ohne Zugangsdaten, Query oder Fragment angeben.");
        }
        int port = uri.getPort();
        if (port == 0 || port > 65535) {
            throw new IllegalArgumentException("Ungültiger Server-Port");
        }
        if ("http".equalsIgnoreCase(scheme) && !isLocalHost(host)) {
            throw new IllegalArgumentException("HTTP ist nur für Loopback erlaubt. Für einen PC-/LAN-Server HTTPS verwenden.");
        }
        return base;
    }

    public static String normalizeBase(String baseUrl) {
        String base = baseUrl == null ? "" : baseUrl.trim();
        while (base.endsWith("/")) base = base.substring(0, base.length() - 1);
        return base;
    }

    private static String endpoint(String base, String path) {
        if (path.startsWith("/v1/") && base.endsWith("/v1"))
            return base + path.substring(3);
        return base + path;
    }

    private static String get(String url) throws IOException {
        try (Response response = CLIENT.newCall(new Request.Builder().url(url)
                .header("Accept", "application/json").build()).execute()) {
            if (!response.isSuccessful())
                throw new IOException("HTTP " + response.code());
            if (response.body() == null) throw new IOException("Leere Antwort");
            return readCapped(response.body().byteStream());
        }
    }

    private static String readCapped(InputStream input) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[2048];
        int count;
        int total = 0;
        while ((count = input.read(buffer)) != -1) {
            total += count;
            if (total > 1_000_000) throw new IOException("Lokale Modellliste zu groß");
            out.write(buffer, 0, count);
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    public static List<String> parseNative(String runtime, String json) throws JSONException {
        JSONObject root = new JSONObject(json);
        if ("Ollama".equals(runtime)) {
            JSONArray models = root.optJSONArray("models");
            List<String> out = new ArrayList<>();
            if (models != null) {
                for (int i = 0; i < models.length(); i++) {
                    JSONObject model = models.optJSONObject(i);
                    if (model != null) {
                        String name = model.optString("name", "").trim();
                        if (!name.isEmpty()) out.add(name);
                    }
                }
            }
            return out;
        }
        return parseOpenAiModels(json);
    }

    public static List<String> parseOpenAiModels(String json) throws JSONException {
        JSONArray models = new JSONObject(json).optJSONArray("data");
        List<String> out = new ArrayList<>();
        if (models != null) {
            for (int i = 0; i < models.length(); i++) {
                JSONObject model = models.optJSONObject(i);
                if (model == null) continue;
                String id = model.optString("id", "").trim();
                if (!id.isEmpty()) out.add(id);
            }
        }
        return out;
    }

    public static boolean isLocalHost(String host) {
        if (host == null) return false;
        String value = host.trim().toLowerCase(java.util.Locale.ROOT);
        return "127.0.0.1".equals(value) || "localhost".equals(value)
                || "::1".equals(value) || "[::1]".equals(value);
    }

    public static String openAiBase(String runtime, String baseUrl) {
        String base = normalizeBase(baseUrl);
        if (base.isEmpty()) {
            if ("Ollama".equals(runtime)) base = OLLAMA_URL;
            else if ("LM Studio".equals(runtime)) base = LM_STUDIO_URL;
            else base = LLAMA_CPP_URL;
        }
        if ("llama.cpp".equalsIgnoreCase(runtime)) return base;
        if (base.endsWith("/v1")) return base;
        return base + "/v1";
    }
}
