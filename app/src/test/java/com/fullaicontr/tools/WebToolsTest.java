package com.fullaicontr.tools;

import com.fullaicontr.Workspace;
import org.json.JSONObject;
import org.junit.Ignore;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** web_fetch: validateUrl (SSRF-Schutz), stripHtml, Fehlpfade ohne Netz. Live-HTTP bewusst @Ignore. */
public class WebToolsTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private ToolResult fetch(String url) throws Exception {
        return WebTools.fetch(new Workspace(tmp.getRoot()), new JSONObject().put("url", url), "test-agent");
    }

    // ---------- validateUrl: erlaubte URLs ----------

    @Test
    public void validateUrlAllowsHttpAndHttps() {
        assertNull(WebTools.validateUrl("https://example.com"));
        assertNull(WebTools.validateUrl("http://example.com/pfad?query=1"));
        assertNull(WebTools.validateUrl("http://example.com:80"));
        assertNull(WebTools.validateUrl("https://example.com:443/x"));
        assertTrue(WebTools.isAllowedHost("https://example.com"));
        assertTrue(WebTools.isAllowedHost("http://example.com"));
    }

    // ---------- validateUrl: SSRF-Blocklist ----------

    @Test
    public void validateUrlBlocksNonHttpSchemes() {
        assertNotNull(WebTools.validateUrl("ftp://example.com/file.txt"));
        assertNotNull(WebTools.validateUrl("file:///etc/passwd"));
        assertNotNull(WebTools.validateUrl("javascript:alert(1)"));
        assertFalse(WebTools.isAllowedHost("ftp://example.com/file.txt"));
    }

    @Test
    public void validateUrlBlocksLoopbackAndLocalhost() {
        assertNotNull(WebTools.validateUrl("http://localhost/"));
        assertNotNull(WebTools.validateUrl("http://LOCALHOST/admin"));
        assertNotNull(WebTools.validateUrl("http://127.0.0.1/"));
        assertNotNull(WebTools.validateUrl("http://127.5.5.5:80/x"));
        assertNotNull(WebTools.validateUrl("http://0.0.0.0/"));
    }

    @Test
    public void validateUrlBlocksPrivateAndLinkLocalRanges() {
        assertNotNull(WebTools.validateUrl("http://10.0.0.1/"));
        assertNotNull(WebTools.validateUrl("http://10.255.0.3/x"));
        assertNotNull(WebTools.validateUrl("http://192.168.1.1/"));
        assertNotNull(WebTools.validateUrl("http://172.16.5.4/"));
        assertNotNull(WebTools.validateUrl("http://172.31.9.9/"));
        assertNotNull(WebTools.validateUrl("http://169.254.1.1/meta"));
    }

    @Test
    public void validateUrlAllowsOutsidePrivate172Range() {
        // 172.32+ und 172.15- gehören NICHT zum privaten 172.16/12-Block
        assertNull(WebTools.validateUrl("http://172.32.0.1/"));
        assertNull(WebTools.validateUrl("http://172.15.0.1/"));
    }

    @Test
    public void validateUrlBlocksIpv6LoopbackAndLinkLocal() {
        assertNotNull(WebTools.validateUrl("http://[::1]/"));
        assertNotNull(WebTools.validateUrl("http://[fe80::1]/"));
        assertNotNull(WebTools.validateUrl("http://[::ffff:127.0.0.1]/"));
    }

    // ---------- validateUrl: IPv4/IPv6-Literal-Bypass (Integer-/Hex-Formen) ----------

    /** FIX: "http://2130706433/" ist die Integer-Form von 127.0.0.1 und flog früher durch. */
    @Test
    public void validateUrlBlocksDecimalIntegerIpv4Literal() {
        assertNotNull(WebTools.validateUrl("http://2130706433/"));
        assertNotNull(WebTools.validateUrl("https://2130706433/admin"));
        // Hinweis: "0177.0.0.1" wird auf modernen JVMs als 177.0.0.1 (öffentlich) geparst und
        // ist daher korrekt erlaubt – die Blocklist-Prüfung läuft über die ERGEBENDE IP.
        assertFalse(WebTools.isAllowedHost("http://2130706433/"));
    }

    /** FIX: Hex-Formen (0x7f000001, 0x7f.0.0.1, ::ffff:7f00:1) werden jetzt aufgelöst und erkannt. */
    @Test
    public void validateUrlBlocksHexLiteralForms() {
        assertNotNull(WebTools.validateUrl("http://0x7f000001/"));
        assertNotNull(WebTools.validateUrl("http://0x7f.0.0.1/"));
        assertNotNull(WebTools.validateUrl("http://[::ffff:7f00:1]/"));
    }

    @Test
    public void validateUrlAllowsPublicLiteralIps() {
        assertNull(WebTools.validateUrl("http://93.184.216.34/"));
        assertNull(WebTools.validateUrl("http://8.8.8.8/dns-query"));
    }

    /** FIX (Teil 2): Ergebnis-IP wird byte-weise gegen die Blocklist geprüft. */
    @Test
    public void isBlockedIpDetectsPrivateAndLoopbackRanges() throws Exception {
        assertTrue(WebTools.isBlockedIp(java.net.InetAddress.getByName("127.0.0.1")));
        assertTrue(WebTools.isBlockedIp(java.net.InetAddress.getByName("10.1.2.3")));
        assertTrue(WebTools.isBlockedIp(java.net.InetAddress.getByName("192.168.0.1")));
        assertTrue(WebTools.isBlockedIp(java.net.InetAddress.getByName("172.16.0.1")));
        assertTrue(WebTools.isBlockedIp(java.net.InetAddress.getByName("172.31.255.255")));
        assertTrue(WebTools.isBlockedIp(java.net.InetAddress.getByName("169.254.169.254")));   // Cloud-Metadaten
        assertTrue(WebTools.isBlockedIp(java.net.InetAddress.getByName("0.0.0.0")));
        assertTrue(WebTools.isBlockedIp(java.net.InetAddress.getByName("::1")));
        assertTrue(WebTools.isBlockedIp(java.net.InetAddress.getByName("fd00::1")));   // IPv6-ULA
        assertTrue(WebTools.isBlockedIp(null));
    }

    @Test
    public void isBlockedIpAllowsPublicIps() throws Exception {
        assertFalse(WebTools.isBlockedIp(java.net.InetAddress.getByName("93.184.216.34")));
        assertFalse(WebTools.isBlockedIp(java.net.InetAddress.getByName("8.8.8.8")));
        assertFalse(WebTools.isBlockedIp(java.net.InetAddress.getByName("2606:2800:220:1:248:1893:25c8:1946")));
    }

    @Test
    public void validateUrlBlocksDisallowedPorts() {
        assertNotNull(WebTools.validateUrl("http://example.com:8080/"));
        assertNotNull(WebTools.validateUrl("https://example.com:8443/x"));
        assertNotNull(WebTools.validateUrl("http://example.com:22/"));
        assertTrue(WebTools.validateUrl("http://example.com:8080/").contains("8080"));
    }

    @Test
    public void validateUrlRejectsGarbage() {
        assertNotNull(WebTools.validateUrl(null));
        assertNotNull(WebTools.validateUrl(""));
        assertNotNull(WebTools.validateUrl("keine url"));
    }

    // ---------- stripHtml ----------

    @Test
    public void stripHtmlRemovesScriptStyleHeadAndTags() {
        String html = "<html><head><title>Geheimtitel</title></head>"
                + "<body><script>alert('evil');</script>"
                + "<style>.x { color: red; }</style>"
                + "<h1>  Hallo</h1> <b>Welt</b><p>Text</p></body></html>";
        String out = WebTools.stripHtml(html);
        assertFalse(out, out.contains("evil"));
        assertFalse(out, out.contains("color"));
        assertFalse(out, out.contains("Geheimtitel"));
        assertFalse(out, out.contains("<"));
        assertTrue(out, out.contains("Hallo"));
        assertTrue(out, out.contains("Welt"));
        assertTrue(out, out.contains("Text"));
        assertEquals("Hallo Welt Text", out);
    }

    @Test
    public void stripHtmlDecodesEntitiesCaseInsensitive() {
        String html = "<P>a &amp; b &lt;c&gt; &quot;z&quot; &#39;x&#39;&nbsp;Ende</P>";
        assertEquals("a & b <c> \"z\" 'x' Ende", WebTools.stripHtml(html));
    }

    @Test
    public void stripHtmlHandlesNullAndPlainText() {
        assertEquals("", WebTools.stripHtml(null));
        assertEquals("nur text", WebTools.stripHtml("nur text"));
    }

    /** FIX: linearer Char-Scan statt .*?-Regex – 60k "<a" darf nicht mehr Sekunden frissen. */
    @Test
    public void stripHtmlHandlesHugeDegenerateTagSoupLinearly() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 60_000; i++) sb.append("<a");
        long start = System.currentTimeMillis();
        String out = WebTools.stripHtml(sb.toString());
        long elapsed = System.currentTimeMillis() - start;
        assertEquals("", out.trim());   // alles war Tag-Müll, nichts bleibt übrig
        assertTrue("stripHtml soll linear bleiben (war " + elapsed + "ms)", elapsed < 10_000);
    }

    @Test
    public void stripHtmlDropsRestAfterUnclosedScriptBlock() {
        String out = WebTools.stripHtml("<p>vorher</p><script>alert('x'); <b>danach");
        assertTrue(out, out.contains("vorher"));
        assertFalse(out, out.contains("danach"));   // ungeschlossenes Script: Rest fällt weg
    }

    @Test
    public void stripHtmlKeepsHeaderTagsButNotHeadBlocks() {
        // "<header>" ist NICHT "<head"-Block – Inhalt muss erhalten bleiben
        String out = WebTools.stripHtml("<header>Logo &amp; Titel</header><head>Geheim</head><p>Body</p>");
        assertTrue(out, out.contains("Logo & Titel"));
        assertFalse(out, out.contains("Geheim"));
        assertTrue(out, out.contains("Body"));
    }

    /** MINOR-Fix: numerische Entities &#NNN; und &#xHH; werden dekodiert. */
    @Test
    public void stripHtmlDecodesNumericEntities() {
        assertEquals("Hello AB", WebTools.stripHtml("&#72;&#101;&#108;&#108;&#111; &#x41;&#X42;"));
        assertEquals("ä", WebTools.stripHtml("&#228;"));
        // Ungültige/zahllose Entities bleiben als Text stehen
        assertEquals("&#99999999;", WebTools.stripHtml("&#99999999;"));
        assertEquals("&#xZZ;", WebTools.stripHtml("&#xZZ;"));
    }

    // ---------- Charset aus Content-Type ----------

    @Test
    public void charsetFromContentTypeParsesCharsetParameter() {
        assertEquals(java.nio.charset.StandardCharsets.ISO_8859_1,
                WebTools.charsetFromContentType("text/html; charset=iso-8859-1"));
        assertEquals(java.nio.charset.StandardCharsets.ISO_8859_1,
                WebTools.charsetFromContentType("Text/HTML; Charset=\"ISO-8859-1\"; other=1"));
        assertEquals(java.nio.charset.StandardCharsets.US_ASCII,
                WebTools.charsetFromContentType("text/plain;charset=US-ASCII"));
        assertEquals(java.nio.charset.StandardCharsets.UTF_8, WebTools.charsetFromContentType(null));
        assertEquals(java.nio.charset.StandardCharsets.UTF_8,
                WebTools.charsetFromContentType("application/json"));
        assertEquals(java.nio.charset.StandardCharsets.UTF_8,
                WebTools.charsetFromContentType("text/plain; charset=kein-gueltiges-charset"));
    }

    // ---------- fetch: Fehlpfade (kein Netz nötig) ----------

    @Test
    public void fetchRejectsFileSchemeBeforeAnyRequest() throws Exception {
        ToolResult r = fetch("file:///etc/passwd");
        assertFalse(r.success);
        assertTrue(r.output, r.output.contains("Nur http/https"));
    }

    @Test
    public void fetchRejectsLoopbackBeforeAnyRequest() throws Exception {
        ToolResult r = fetch("http://127.0.0.1:80/admin");
        assertFalse(r.success);
        assertTrue(r.output, r.output.contains("blockiert"));
    }

    @Test
    public void fetchRejectsDisallowedPort() throws Exception {
        ToolResult r = fetch("http://example.com:8080/");
        assertFalse(r.success);
        assertTrue(r.output, r.output.contains("Port"));
    }

    @Test
    public void fetchFailsGracefullyWithoutUrl() throws Exception {
        ToolResult r = WebTools.fetch(new Workspace(tmp.getRoot()), new JSONObject(), "test-agent");
        assertFalse(r.success);
        assertTrue(r.output, r.output.contains("url"));
    }

    @Test
    public void fetchReportsConnectionErrorsAsFailure() throws Exception {
        // Nicht registrierte TLD-Host unter Port 80 – Resolvierung/Verbindungsfehler statt Exception nach außen
        ToolResult r = fetch("http://fullaicontr-web-fetch-test.invalid/");
        assertFalse(r.success);
        assertFalse(r.output, r.output.isEmpty());
    }

    // ---------- Live-Test (bewusst deaktiviert, nur manuell) ----------

    @Ignore("Live-HTTP – nur manuell ausführen")
    @Test
    public void liveFetchExampleCom() throws Exception {
        ToolResult r = fetch("https://example.com");
        assertTrue(r.output, r.success);
        assertTrue(r.output, r.output.contains("Example"));
    }
}
