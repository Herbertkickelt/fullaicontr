package com.fullaicontr;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** Read-only public release lookup; never downloads or installs an APK. */
final class GitHubReleaseChecker {
    private static final String RELEASES_API =
            "https://api.github.com/repos/Herbertkickelt/fullaicontr/releases?per_page=5";
    private static final int MAX_RESPONSE_BYTES = 1_000_000;
    private static final OkHttpClient CLIENT = new OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .build();

    static final class Release {
        final String tag;
        final String name;
        final String url;
        Release(String tag, String name, String url) {
            this.tag = tag;
            this.name = name;
            this.url = url;
        }
        String displayName() { return name.isEmpty() ? tag : name + " (" + tag + ")"; }
    }

    private GitHubReleaseChecker() { }

    static List<Release> fetch() throws IOException, JSONException {
        Request request = new Request.Builder().url(RELEASES_API)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "FullAiContr-Android")
                .get().build();
        try (Response response = CLIENT.newCall(request).execute()) {
            if (!response.isSuccessful())
                throw new IOException("GitHub antwortete mit HTTP " + response.code());
            if (response.body() == null) throw new IOException("GitHub lieferte keine Daten");
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int total = 0;
            int count;
            while ((count = response.body().byteStream().read(buffer)) != -1) {
                total += count;
                if (total > MAX_RESPONSE_BYTES)
                    throw new IOException("Release-Antwort überschreitet das Größenlimit");
                output.write(buffer, 0, count);
            }
            return parse(new String(output.toByteArray(), StandardCharsets.UTF_8));
        }
    }

    static List<Release> parse(String json) throws JSONException {
        JSONArray releases = new JSONArray(json);
        List<Release> result = new ArrayList<>();
        for (int i = 0; i < releases.length(); i++) {
            JSONObject item = releases.optJSONObject(i);
            if (item == null || item.optBoolean("draft", false)
                    || item.optBoolean("prerelease", false)) continue;
            String tag = item.optString("tag_name", "").trim();
            if (tag.isEmpty()) continue;
            String name = item.optString("name", "").trim();
            String url = safeReleaseUrl(item.optString("html_url", ""));
            result.add(new Release(tag, name, url));
        }
        return result;
    }

    static String safeReleaseUrl(String value) {
        try {
            URI uri = new URI(value);
            String path = uri.getPath();
            if ("https".equalsIgnoreCase(uri.getScheme())
                    && "github.com".equalsIgnoreCase(uri.getHost())
                    && uri.getUserInfo() == null && uri.getPort() == -1
                    && path != null
                    && path.matches("/Herbertkickelt/fullaicontr/releases/tag/[^/]+"))
                return uri.toASCIIString();
        } catch (Exception ignored) {
            return "";
        }
        return "";
    }
}
