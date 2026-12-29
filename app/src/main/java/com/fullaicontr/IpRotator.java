package com.fullaicontr;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Automatischer IP-Wechsel bei aufgebrauchten Anfragen pro IP (keyless/IP-limitierte Provider:
 * anonymes HF-Space mit ZeroGPU-Kontingent, Pollinations-Rate-Limit, allgemeine 429s).
 *
 * Pfade (zyklische Rotation, immer ein ANDERER als der aktuelle):
 *   "direct"                 – keine Proxy ( Mobilfunk/WLAN-IP)
 *   "socks5@127.0.0.1:9050"  – Tor/Orbot (wenn Port erreichbar)
 *   "http@host:port"/"socks5@host:port" – eigene Rotations-Proxys (Prefs-Liste)
 *
 * Reine String-Logik – JVM-testbar. Die Anwendung (Proxy setzen) macht ApiClient.rotateIp().
 */
public final class IpRotator {

    private IpRotator() { }

    public static final String DIRECT = "direct";
    /** Orbot/Tor-Default-SOCKS5-Endpunkt. */
    public static final String TOR = "socks5@127.0.0.1:9050";

    /** Port-Probe (in Tests gemockt; in Produktion ApiClient.isPortOpen). */
    public interface PortProbe { boolean open(String host, int port, int timeoutMs); }

    /** Pfad encodieren: "http@host:port" / "socks5@host:port" (null bei ungültigen Eingaben). */
    public static String encodePath(String type, String host, Integer port) {
        if (host == null || host.trim().isEmpty() || port == null || port <= 0 || port > 65535) return null;
        String t = ("socks".equalsIgnoreCase(type) || "socks5".equalsIgnoreCase(type)) ? "socks5" : "http";
        return t + "@" + host.trim() + ":" + port;
    }

    /** Pfad parsen: {"type","host","port"} oder null (invalid/direct). */
    public static String[] parsePath(String path) {
        if (path == null) return null;
        String p = path.trim();
        if (p.isEmpty() || DIRECT.equals(p)) return null;
        int at = p.indexOf('@');
        int colon = p.lastIndexOf(':');
        if (at <= 0 || colon <= at) return null;
        String type = p.substring(0, at).toLowerCase(Locale.GERMAN);
        String host = p.substring(at + 1, colon).trim();
        String portS = p.substring(colon + 1).trim();
        if (!("http".equals(type) || "socks5".equals(type)) || host.isEmpty()) return null;
        try {
            int port = Integer.parseInt(portS);
            if (port <= 0 || port > 65535) return null;
            return new String[]{type, host, String.valueOf(port)};
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** Menschliche Beschreibung eines Pfads (für Toasts/System-Meldungen). */
    public static String describe(String path) {
        if (path == null || DIRECT.equals(path)) return "direkt (eigene IP)";
        String[] parts = parsePath(path);
        if (parts == null) return path;
        if (TOR.equals(path)) return "Tor/Orbot (127.0.0.1:9050)";
        return (parts[0].equals("socks5") ? "SOCKS5-Proxy " : "HTTP-Proxy ") + parts[1] + ":" + parts[2];
    }

    /**
     * Mögliche Pfade: immer "direct", Tor nur wenn Port 9050 erreichbar, dann eigene Proxys
     * (CSV "host:port:type,host2:port2:type"; ungültige Einträge werden übersprungen).
     */
    public static List<String> candidatePaths(boolean torReachable, String customCsv, PortProbe probe) {
        List<String> out = new ArrayList<>();
        out.add(DIRECT);
        boolean tor = torReachable;
        if (probe != null) tor = tor || probe.open("127.0.0.1", 9050, 400);
        if (tor) out.add(TOR);
        if (customCsv != null && !customCsv.trim().isEmpty()) {
            for (String entry : customCsv.split("[,;]")) {
                String e = entry.trim();
                if (e.isEmpty()) continue;
                String type = null, host = null, port = null;
                String[] parts = e.split(":");
                if (parts.length == 3) { host = parts[0]; port = parts[1]; type = parts[2]; }
                else if (parts.length == 2) { host = parts[0]; port = parts[1]; type = "socks5"; }
                String path = encodePath(type, host, parsePort(port));
                if (path != null && !out.contains(path)) out.add(path);
            }
        }
        return out;
    }

    private static Integer parsePort(String s) {
        try { return s == null ? null : Integer.parseInt(s.trim()); } catch (NumberFormatException e) { return null; }
    }

    /** Nächster ANDERER Pfad (zyklisch); null wenn weniger als 2 Kandidaten existieren. */
    public static String nextPath(String current, List<String> candidates) {
        if (candidates == null || candidates.size() < 2) return null;
        String cur = current == null ? DIRECT : current;
        int idx = candidates.indexOf(cur);
        int start = idx >= 0 ? idx : candidates.size() - 1;
        for (int i = 1; i <= candidates.size(); i++) {
            String cand = candidates.get((start + i) % candidates.size());
            if (!cand.equals(cur)) return cand;
        }
        return null;
    }

    /**
     * Erkennt "Anfragen pro IP aufgebraucht": ZeroGPU-Kontingent (auch deutsche Meldung),
     * allgemeine Quota-/Limit-Meldungen und HTTP 429 / Rate-Limit. Auch Limit-TEXT im
     * Antwort-Body (Pollinations: "Free limit reached: 1 reply every 45 seconds").
     */
    public static boolean isQuotaSignal(String text) {
        if (text == null) return false;
        String t = text.toLowerCase(Locale.GERMAN);
        return t.contains("zerogpu")
                || t.contains("runs limit")
                || t.contains("kontingent")
                || t.contains("quota")
                || t.contains("exceeded")
                || t.contains("429")
                || t.contains("rate limit")
                || t.contains("too many requests")
                || t.contains("limit reached")
                || t.contains("free limit")
                || t.contains("please wait");
    }

    /** Wartezeit aus Limit-Text lesen ("Please wait 41 seconds", "every 45 seconds") – 0 wenn keine.
     *  Konkreter "wait"-Hinweis dominiert über die Policy-Rate ("every N seconds").
     *  Zahl-Sicherheit: >10 Ziffern werden vorab abgelehnt, Parse-Fehler → Cap 300 – KEIN
     *  NumberFormatException mehr (das war ein App-Crash im Agent-Thread). */
    public static int waitSeconds(String text) {
        if (text == null) return 0;
        int out = 0;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile(
                "every\\s+(\\d+)\\s*seconds?", java.util.regex.Pattern.CASE_INSENSITIVE).matcher(text);
        if (m.find()) out = parseSeconds(m.group(1));
        m = java.util.regex.Pattern.compile(
                "wait(?:ing)?\\s+(\\d+)\\s*(?:s\\b|sec|seconds?)", java.util.regex.Pattern.CASE_INSENSITIVE).matcher(text);
        if (m.find()) out = parseSeconds(m.group(1));   // konkretes "wait" gewinnt
        return Math.min(out, 300);   // sinnvolles Cap
    }

    /** Zahl sicher parsen: >10 Ziffern vorab ablehnen, NFE/Overflow → 300 (Cap statt Crash). */
    static int parseSeconds(String digits) {
        if (digits == null || digits.isEmpty()) return 0;
        String d = digits.trim();
        if (d.length() > 10) return 300;   // absurde Zahlen vorab ablehnen
        try {
            long v = Long.parseLong(d);
            return v > 300 ? 300 : (int) v;   // Cap direkt hier, kein int-Overflow
        } catch (NumberFormatException e) {
            return 300;   // Cap bei Parse-Fehlern (kein Crash im Agent-Thread)
        }
    }
}
