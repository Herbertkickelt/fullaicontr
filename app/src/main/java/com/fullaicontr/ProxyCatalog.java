package com.fullaicontr;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/** Ladebarer Katalog untrusted, kostenloser oeffentlicher HTTP/SOCKS5-Proxies. */
public final class ProxyCatalog {

    public static final int LIMIT = 100;
    public static final String HTTP_SOURCE =
            "https://raw.githubusercontent.com/TheSpeedX/PROXY-List/master/http.txt";
    public static final String SOCKS5_SOURCE =
            "https://raw.githubusercontent.com/TheSpeedX/PROXY-List/master/socks5.txt";

    private static final int MAX_BODY_BYTES = 256 * 1024;
    private static final OkHttpClient CLIENT = new OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build();

    private ProxyCatalog() {}

    /** Parst host:port pro Zeile, normalisiert Typ und begrenzt auf max eindeutige Eintraege. */
    public static List<String> parse(String text, String type, int max) {
        List<String> out = new ArrayList<>();
        if (text == null || text.trim().isEmpty()) return out;
        String normalizedType = normalizeType(type);
        if (normalizedType == null || max <= 0) return out;
        Set<String> seen = new LinkedHashSet<>();
        for (String line : text.split("\\r?\\n")) {
            String entry = line.trim();
            int colon = entry.lastIndexOf(':');
            if (colon <= 0 || colon == entry.length() - 1) continue;
            String host = entry.substring(0, colon).trim();
            String portText = entry.substring(colon + 1).trim();
            if (host.isEmpty() || host.contains("://") || host.indexOf(':') >= 0) continue;
            try {
                int port = Integer.parseInt(portText);
                if (port <= 0 || port > 65535) continue;
                seen.add(host + ":" + port + ":" + normalizedType);
            } catch (NumberFormatException ignored) {}
            if (seen.size() >= max) break;
        }
        out.addAll(seen);
        return out;
    }

    private static String normalizeType(String type) {
        if (type == null) return null;
        String t = type.trim().toLowerCase(Locale.ROOT);
        if ("http".equals(t)) return "http";
        if ("socks5".equals(t) || "socks".equals(t)) return "socks5";
        return null;
    }

    /** Laedt HTTP- und SOCKS5-Listen und liefert maximal 100 eindeutige CSV-Eintraege. */
    public static List<String> fetch() throws IOException {
        Set<String> merged = new LinkedHashSet<>();
        merged.addAll(parse(fetchText(HTTP_SOURCE), "http", LIMIT));
        if (merged.size() < LIMIT) {
            merged.addAll(parse(fetchText(SOCKS5_SOURCE), "socks5",
                    LIMIT - merged.size()));
        }
        List<String> out = new ArrayList<>(merged);
        if (out.size() > LIMIT) out = out.subList(0, LIMIT);
        return out;
    }

    private static String fetchText(String url) throws IOException {
        Request request = new Request.Builder().url(url)
                .header("User-Agent", "FullAiContr-ProxyCatalog").build();
        try (Response response = CLIENT.newCall(request).execute()) {
            if (!response.isSuccessful()) {
                throw new IOException("HTTP " + response.code() + " beim Proxy-Katalog von " + url);
            }
            if (response.body() == null) return "";
            return readCappedUtf8(response.body().byteStream());
        }
    }

    private static String readCappedUtf8(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] chunk = new byte[8192];
        int read;
        while ((read = in.read(chunk)) != -1) {
            if (out.size() + read > MAX_BODY_BYTES) {
                throw new IOException("Proxy-Liste zu gross (max 256 KB)");
            }
            out.write(chunk, 0, read);
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    public static String toCsv(List<String> entries) {
        if (entries == null || entries.isEmpty()) return "";
        return String.join(",", entries);
    }
}
