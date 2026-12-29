package com.fullaicontr.tools;

import com.fullaicontr.Workspace;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import org.json.JSONObject;

/**
 * web_fetch-Tool: holt Text-Inhalte (HTML/JSON/XML/Text) über http(s) und wandelt HTML in
 * lesbaren Text um. SSRF-Schutz VOR jedem Request: nur http/https, nur Ports 80/443, keine
 * lokalen/internen Hosts (localhost, 127/8, 10/8, 192.168/16, 172.16-31, 169.254/16, IPv6
 * Loopback/Link-Local). Reine Java/OkHttp-Logik – JVM-testbar (Validierung ohne Netz).
 */
public class WebTools {

    static final String DEFAULT_USER_AGENT = "FullAiContr/1.0 (web-fetch tool)";
    private static final int DEFAULT_MAX_CHARS = 20_000;
    /** Body-Leselimit (Bytes) – schützt vor riesigen Responses. */
    private static final int MAX_BODY_BYTES = 200_000;
    /** Feher-Snippet-Länge bei HTTP-Fehlern. */
    private static final int MAX_ERROR_SNIPPET = 200;
    /** Maximale Redirect-Hops (manuell gefolgt, damit jeder Hop validiert wird). */
    static final int MAX_REDIRECTS = 5;

    /** Eigener Client: kurze Timeouts, damit der Agent-Loop nicht blockiert wird.
     *  SSRF-Schutz: KEIN Auto-Follow von Redirects – sonst würde ein 302 auf
     *  http://127.0.0.1 o.ä. die URL-Validierung komplett umgehen. Redirect-Kette
     *  wird stattdessen in fetch() HOP FÜR HOP manuell verfolgt und validiert. */
    private static final OkHttpClient CLIENT = new OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build();

    /**
     * Führt einen GET-Request aus. args: url (Pflicht), maxChars (default 20000).
     * Nur Text-Content-Types werden akzeptiert; HTML wird zu Text umgewandelt.
     * Redirects werden MANUELL gefolgt (max MAX_REDIRECTS Hops): pro Hop wird die
     * Ziel-URL erneut validiert, relative Locations werden aufgelöst.
     */
    public static ToolResult fetch(Workspace ws, JSONObject args, String userAgent) {
        try {
            if (args == null) return ToolResult.fail("web_fetch braucht 'url'");
            String url = args.optString("url", "").trim();
            if (url.isEmpty()) return ToolResult.fail("web_fetch braucht 'url'");

            int maxChars = args.optInt("maxChars", DEFAULT_MAX_CHARS);
            if (maxChars <= 0) maxChars = DEFAULT_MAX_CHARS;
            String ua = userAgent == null || userAgent.trim().isEmpty() ? DEFAULT_USER_AGENT : userAgent.trim();

            String currentUrl = url;
            for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
                // SSRF-Schutz: Validierung vor JEDEM Request (auch vor jedem Redirect-Hop)
                String invalid = validateUrl(currentUrl);
                if (invalid != null) return ToolResult.fail(invalid);

                Request request = new Request.Builder()
                        .url(currentUrl)
                        .header("User-Agent", ua)
                        .build();
                try (Response response = CLIENT.newCall(request).execute()) {
                    int code = response.code();
                    if (isRedirectCode(code)) {
                        String location = response.header("Location");
                        if (location == null || location.trim().isEmpty()) {
                            return ToolResult.fail("Redirect ohne Location-Header (HTTP " + code + ")");
                        }
                        // Relative Location gegen die vorherige URL auflösen
                        String next = new java.net.URL(new java.net.URL(currentUrl), location.trim()).toExternalForm();
                        String invalidNext = validateUrl(next);
                        if (invalidNext != null) {
                            return ToolResult.fail("Redirect blockiert: " + next);
                        }
                        currentUrl = next;
                        continue;
                    }
                    String contentType = response.header("Content-Type");
                    String type = contentType == null ? "" : contentType.toLowerCase();
                    if (!isTextContentType(type)) {
                        return ToolResult.fail("Nur Text-Inhalte (HTML/JSON/XML/Text), Content-Type war: "
                                + (contentType == null ? "unbekannt" : contentType));
                    }
                    String body = readCapped(response.body() == null ? null : response.body().byteStream(),
                            MAX_BODY_BYTES, charsetFromContentType(contentType));
                    if (code < 200 || code >= 300) {
                        String snippet = body == null ? "" : body.trim().replaceAll("\\s+", " ");
                        if (snippet.length() > MAX_ERROR_SNIPPET) snippet = snippet.substring(0, MAX_ERROR_SNIPPET) + "…";
                        return ToolResult.fail("HTTP " + code + ": " + snippet);
                    }
                    String text = body == null ? "" : body;
                    if (looksLikeHtml(type, text)) text = stripHtml(text);
                    if (text.length() > maxChars) text = text.substring(0, maxChars) + "… (gekürzt)";
                    return ToolResult.ok(text);
                }
            }
            return ToolResult.fail("Zu viele Redirects (max " + MAX_REDIRECTS + ")");
        } catch (Exception e) {
            return ToolResult.fail("Fetch fehlgeschlagen: " + (e.getMessage() != null ? e.getMessage() : e.toString()));
        }
    }

    /** true für 301/302/303/307/308. */
    private static boolean isRedirectCode(int code) {
        return code == 301 || code == 302 || code == 303 || code == 307 || code == 308;
    }

    // =====================================================================================
    // URL-Validierung (SSRF-Schutz)
    // =====================================================================================

    /** true, wenn die URL http(s) mit erlaubtem Port und nicht-blockiertem Host ist. */
    static boolean isAllowedHost(String url) {
        return validateUrl(url) == null;
    }

    /** Liefert eine Fehlermeldung bei unzulässiger URL, sonst null. */
    static String validateUrl(String raw) {
        if (raw == null || raw.trim().isEmpty()) return "web_fetch braucht 'url'";
        java.net.URL u;
        try {
            u = new java.net.URL(raw.trim());
        } catch (Exception e) {
            return "Ungültige URL: " + raw;
        }
        String scheme = u.getProtocol() == null ? "" : u.getProtocol().toLowerCase();
        if (!"http".equals(scheme) && !"https".equals(scheme)) {
            return "Nur http/https-URLs erlaubt (war: " + scheme + ")";
        }
        int port = u.getPort();
        if (port != -1 && port != 80 && port != 443) {
            return "Nur Ports 80/443 erlaubt (war: " + port + ")";
        }
        String host = u.getHost() == null ? "" : u.getHost().toLowerCase();
        if (host.startsWith("[")) host = host.substring(1);
        if (host.endsWith("]")) host = host.substring(0, host.length() - 1);
        if (isBlockedHost(host)) {
            return "Zugriff auf lokale/interne Adressen blockiert: " + u.getHost();
        }
        // IPv4/IPv6-Literal-Bypass abdecken: "http://2130706433/" ist 127.0.0.1 (Integer-Form),
        // "0x7f000001"/"0x7f.0.0.1" Hex-Formen, "0177.0.0.1" Oktal, "::ffff:7f00:1" IPv6-Hex –
        // String-Präfixe greifen da nicht. Numerisch aussehende Hosts auflösen und die
        // ERGEBENDE IP byte-weise prüfen (getByName parst Literale OHNE DNS-Aufruf).
        boolean numericLiteral = host.matches("[0-9a-fA-FxX.]+")
                || (host.contains(":") && host.matches("[0-9a-fA-F:]+"));
        if (numericLiteral) {
            java.net.InetAddress ip;
            try {
                ip = java.net.InetAddress.getByName(host);
            } catch (Exception e) {
                return "Nicht auflösbare Host-Adresse blockiert: " + u.getHost();
            }
            if (isBlockedIp(ip)) {
                return "Zugriff auf lokale/interne Adressen blockiert: " + u.getHost();
            }
        }
        return null;
    }

    /**
     * IP byte-weise gegen die Blocklist prüfen: 127/8, 10/8, 192.168/16, 172.16-31,
     * 169.254/16, 0.0.0.0/8, IPv6 Loopback/Link-Local/Unspecified + fc00::/7 (ULA).
     * Package-private: JVM-testbar.
     */
    static boolean isBlockedIp(java.net.InetAddress ip) {
        if (ip == null) return true;
        if (ip.isLoopbackAddress() || ip.isLinkLocalAddress() || ip.isAnyLocalAddress()) return true;
        byte[] b = ip.getAddress();
        if (ip instanceof java.net.Inet4Address) {
            int o1 = b[0] & 0xFF, o2 = b[1] & 0xFF;
            return o1 == 127                        // 127/8 Loopback
                    || o1 == 10                     // 10/8 privat
                    || (o1 == 192 && o2 == 168)     // 192.168/16 privat
                    || (o1 == 172 && o2 >= 16 && o2 <= 31) // 172.16/12 privat
                    || (o1 == 169 && o2 == 254)     // 169.254/16 Link-Local
                    || o1 == 0;                     // 0.0.0.0/8 (This-network)
        }
        // IPv6: fe80::/10 und ::1/:: oben abgedeckt; fc00::/7 Unique-Local ergänzen
        return (b[0] & 0xFE) == 0xFC;
    }

    /** Host-Blocklist: Loopback, private Netze, Link-Local, IPv6 Loopback/Link-Local/ULA. */
    private static boolean isBlockedHost(String host) {
        if (host == null || host.isEmpty()) return true;
        if (host.equals("localhost") || host.endsWith(".localhost")) return true;
        if (host.equals("0.0.0.0")) return true;
        if (host.startsWith("127.") || host.startsWith("10.")
                || host.startsWith("192.168.") || host.startsWith("169.254.")) return true;
        // 172.16.0.0/12 (172.16-31.x.x)
        if (host.matches("172\\.(1[6-9]|2[0-9]|3[01])\\..+")) return true;
        if (host.contains(":")) { // IPv6
            if (host.equals("::1") || host.equals("::") || host.startsWith("fe80:")
                    || host.startsWith("fc") || host.startsWith("fd")
                    || host.startsWith("0:0:0:0:0:0:0:1")) return true;
            // IPv4-mapped (::ffff:127.0.0.1): gemappten Teil erneut prüfen
            if (host.startsWith("::ffff:")) return isBlockedHost(host.substring(7));
        }
        return false;
    }

    // =====================================================================================
    // Content-Type / HTML-Umwandlung
    // =====================================================================================

    /** Nur Text-Arten zulassen: text/*, JSON, XML, XHTML (text/html steckt in text/*). */
    private static boolean isTextContentType(String lowerType) {
        if (lowerType == null || lowerType.isEmpty()) return true; // fehlender Header: als Text versuchen
        return lowerType.contains("text/")
                || lowerType.contains("application/json")
                || lowerType.contains("application/xml")
                || lowerType.contains("application/xhtml");
    }

    /** HTML-Erkennung: Content-Type oder dokument-typische Marker. */
    private static boolean looksLikeHtml(String contentType, String body) {
        if (contentType != null && contentType.contains("html")) return true;
        if (body == null) return false;
        String lower = body.trim().toLowerCase();
        return lower.startsWith("<!doctype html") || lower.contains("<html");
    }

    /**
     * HTML → Text: script/style/head-Inhalte entfernen, Kommentare und Tags durch Space ersetzen,
     * typische Entities auflösen, Whitespace kollabieren. LINEARER Char-Scan statt .*?-Regex
     * über den Body (das hatte quadratisches Backtracking: 60k "<a" → Sekunden bis Minuten).
     */
    static String stripHtml(String html) {
        if (html == null) return "";
        String lower = html.toLowerCase(java.util.Locale.ROOT);
        StringBuilder out = new StringBuilder(html.length());
        int i = 0;
        while (i < html.length()) {
            if (lower.startsWith("<script", i) && isTagOpenEnd(lower, i + 7)) {
                int end = lower.indexOf("</script>", i + 7);
                i = end >= 0 ? end + "</script>".length() : html.length();   // ungeschlossen: Rest fällt weg
                out.append(' ');
                continue;
            }
            if (lower.startsWith("<style", i) && isTagOpenEnd(lower, i + 6)) {
                int end = lower.indexOf("</style>", i + 6);
                i = end >= 0 ? end + "</style>".length() : html.length();
                out.append(' ');
                continue;
            }
            if (lower.startsWith("<head", i) && isTagOpenEnd(lower, i + 5)) {
                int end = lower.indexOf("</head>", i + 5);
                i = end >= 0 ? end + "</head>".length() : html.length();
                out.append(' ');
                continue;
            }
            if (lower.startsWith("<!--", i)) {
                int end = lower.indexOf("-->", i + 2);
                i = end >= 0 ? end + "-->".length() : html.length();
                out.append(' ');
                continue;
            }
            char c = html.charAt(i);
            if (c == '<') {
                int gt = html.indexOf('>', i + 1);
                i = gt >= 0 ? gt + 1 : html.length();   // kein '>': Rest ist Tag-Müll → weg
                out.append(' ');
                continue;
            }
            out.append(c);
            i++;
        }
        String s = out.toString();
        // Entities: nur auf dem EINMAL erzeugten Ergebnis, ohne Whole-Body-Regex.
        // Benannte … ("&amp;" zuletzt, damit kein Doppel-Unescaping entsteht)
        s = s.replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
                .replace("&nbsp;", " ")
                .replace("&amp;", "&");
        // … und numerische (&#NNN; / &#xHH;)
        s = decodeNumericEntities(s);
        return collapseWhitespace(s);
    }

    /** true, wenn direkt nach "<script"-Präfix das Tag-Öffnen endet: '>'/'/' oder Whitespace
     *  (verhindert, dass "<header>" als "<head"-Block missdeutet wird). */
    private static boolean isTagOpenEnd(String lower, int pos) {
        if (pos >= lower.length()) return true;
        char c = lower.charAt(pos);
        return c == '>' || c == '/' || Character.isWhitespace(c);
    }

    /** Numerische Entities &#NNN; / &#xHH; linear dekodieren (Suchfenster ≤ 8 Zeichen, kein Regex). */
    private static String decodeNumericEntities(String s) {
        if (s.indexOf('&') < 0) return s;
        StringBuilder sb = new StringBuilder(s.length());
        int i = 0;
        while (i < s.length()) {
            if (s.charAt(i) == '&' && i + 2 < s.length() && s.charAt(i + 1) == '#') {
                boolean hex = false;
                int semi = -1;
                int j = i + 2;
                for (; j < s.length() && j <= i + 9; j++) {
                    char d = s.charAt(j);
                    if (d == ';') { semi = j; break; }
                    if (j == i + 2 && (d == 'x' || d == 'X')) { hex = true; continue; }
                    boolean digit = d >= '0' && d <= '9';
                    boolean hexDigit = digit || (d >= 'a' && d <= 'f') || (d >= 'A' && d <= 'F');
                    if (!(hex ? hexDigit : digit)) break;
                }
                if (semi > 0) {
                    String num = s.substring(i + (hex ? 3 : 2), semi);
                    try {
                        int code = Integer.parseInt(num, hex ? 16 : 10);
                        if (code > 0 && code <= Character.MAX_CODE_POINT) {
                            if (code > 0xFFFF) sb.append(Character.toChars(code));
                            else sb.append((char) code);
                            i = semi + 1;
                            continue;
                        }
                    } catch (NumberFormatException ignored) {
                        // ungültige Zahl → Literal stehen lassen
                    }
                }
            }
            sb.append(s.charAt(i));
            i++;
        }
        return sb.toString();
    }

    /** Whitespace (Space/Tab/CR/LF/FF) linear zu je einem Space kollabieren + trimmen. */
    private static String collapseWhitespace(String s) {
        StringBuilder sb = new StringBuilder(s.length());
        boolean pendingSpace = true;   // trimmt führenden Whitespace gleich mit
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == ' ' || c == '\t' || c == '\r' || c == '\n' || c == '\f') {
                if (!pendingSpace) sb.append(' ');
                pendingSpace = true;
            } else {
                sb.append(c);
                pendingSpace = false;
            }
        }
        int end = sb.length();
        while (end > 0 && sb.charAt(end - 1) == ' ') end--;   // trim end
        return sb.substring(0, end);
    }

    /** Charset aus Content-Type parsen ("…; charset=iso-8859-1"), default UTF-8. */
    static java.nio.charset.Charset charsetFromContentType(String contentType) {
        if (contentType == null) return StandardCharsets.UTF_8;
        String lower = contentType.toLowerCase(java.util.Locale.ROOT);
        int idx = lower.indexOf("charset=");
        if (idx < 0) return StandardCharsets.UTF_8;
        int start = idx + "charset=".length();
        int end = lower.indexOf(';', start);
        String name = (end >= 0 ? lower.substring(start, end) : lower.substring(start)).trim();
        if (name.length() >= 2 && name.startsWith("\"") && name.endsWith("\"")) {
            name = name.substring(1, name.length() - 1).trim();
        }
        try {
            return java.nio.charset.Charset.forName(name);
        } catch (Exception e) {
            return StandardCharsets.UTF_8;   // unbekanntes/invalides Charset → UTF-8
        }
    }

    /** Liest bis zu maxBytes Bytes aus dem Stream und dekodiert mit dem gegebenen Charset
     *  (new String ist automatisch tolerant gegen abgeschnittene UTF-8-Sequenzen am Cap-Ende). */
    private static String readCapped(InputStream in, int maxBytes, java.nio.charset.Charset charset) throws Exception {
        if (in == null) return "";
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[8192];
        try (InputStream stream = in) {
            int remaining = maxBytes;
            int n;
            while (remaining > 0 && (n = stream.read(chunk, 0, Math.min(chunk.length, remaining))) != -1) {
                buffer.write(chunk, 0, n);
                remaining -= n;
            }
        }
        return new String(buffer.toByteArray(), charset);
    }
}
