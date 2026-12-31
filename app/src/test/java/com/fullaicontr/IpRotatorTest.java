package com.fullaicontr;

import org.junit.Test;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import static org.junit.Assert.*;

/** IP-Rotations-Logik: Pfade, zyklischer Wechsel, Quota-Signal-Erkennung. */
public class IpRotatorTest {

    // ---------- public proxy catalog ----------

    @Test public void proxyCatalogParseIsLimitedDeduplicatedAndTyped() {
        String text = "192.0.2.1:8080\n192.0.2.1:8080\n192.0.2.2:3128\n"
                + "bad\n2001:db8::1:1080\n198.51.100.3:0\n198.51.100.4:65536";
        List<String> result = ProxyCatalog.parse(text, "http", 2);
        assertEquals(Arrays.asList("192.0.2.1:8080:http", "192.0.2.2:3128:http"), result);
    }

    @Test public void proxyCatalogRejectsUnsupportedTypeAndEmptyText() {
        assertTrue(ProxyCatalog.parse("", "http", 100).isEmpty());
        assertTrue(ProxyCatalog.parse("192.0.2.1:8080", "ftp", 100).isEmpty());
    }

    // ---------- candidatePaths ----------

    @Test public void candidatesAlwaysIncludeDirect() {
        assertTrue(IpRotator.candidatePaths(false, "", (h, p, t) -> false).contains(IpRotator.DIRECT));
    }

    @Test public void torOnlyWhenReachable() {
        List<String> noTor = IpRotator.candidatePaths(false, "", (h, p, t) -> false);
        assertEquals(Collections.singletonList(IpRotator.DIRECT), noTor);

        List<String> withTor = IpRotator.candidatePaths(false, "", (h, p, t) -> true);
        assertEquals(Arrays.asList(IpRotator.DIRECT, IpRotator.TOR), withTor);

        List<String> viaProbe = IpRotator.candidatePaths(true, "", null);   // probe null -> torReachable Flag zählt
        assertEquals(Arrays.asList(IpRotator.DIRECT, IpRotator.TOR), viaProbe);
    }

    @Test public void customProxiesAreParsedAndValidated() {
        List<String> cands = IpRotator.candidatePaths(false,
                "10.0.0.5:8080:http , 192.168.1.7:1080:socks5; bad:entry:x, nurhost, 1.2.3.4:99999:http, 1.2.3.4:abc:http",
                (h, p, t) -> false);
        assertEquals(Arrays.asList(IpRotator.DIRECT,
                "http@10.0.0.5:8080", "socks5@192.168.1.7:1080"), cands);
    }

    @Test public void twoPartCustomEntryDefaultsToSocks5() {
        List<String> cands = IpRotator.candidatePaths(false, "127.0.0.1:9050", (h, p, t) -> false);
        assertEquals(Arrays.asList(IpRotator.DIRECT, "socks5@127.0.0.1:9050"), cands);
    }

    // ---------- nextPath ----------

    @Test public void nextPathCyclesSkippingCurrent() {
        List<String> cands = Arrays.asList(IpRotator.DIRECT, IpRotator.TOR, "http@10.0.0.5:8080");
        assertEquals(IpRotator.TOR, IpRotator.nextPath(IpRotator.DIRECT, cands));
        assertEquals("http@10.0.0.5:8080", IpRotator.nextPath(IpRotator.TOR, cands));
        assertEquals(IpRotator.DIRECT, IpRotator.nextPath("http@10.0.0.5:8080", cands));
    }

    @Test public void nextPathNullWhenNoAlternative() {
        assertNull(IpRotator.nextPath(IpRotator.DIRECT, Collections.singletonList(IpRotator.DIRECT)));
        assertNull(IpRotator.nextPath(IpRotator.DIRECT, new ArrayList<>()));
        assertNull(IpRotator.nextPath(IpRotator.DIRECT, null));
    }

    @Test public void nextPathWithUnknownCurrentStartsAtFirstOther() {
        List<String> cands = Arrays.asList(IpRotator.TOR, IpRotator.DIRECT);
        assertEquals(IpRotator.TOR, IpRotator.nextPath("http@x:1", cands));
    }

    // ---------- parse/encode/describe ----------

    @Test public void encodeParseRoundTrip() {
        String p = IpRotator.encodePath("socks", "127.0.0.1", 9050);
        assertEquals("socks5@127.0.0.1:9050", p);
        String[] parts = IpRotator.parsePath(p);
        assertEquals("socks5", parts[0]);
        assertEquals("127.0.0.1", parts[1]);
        assertEquals("9050", parts[2]);
        assertEquals("http", IpRotator.parsePath(IpRotator.encodePath("HTTP", "h", 80))[0]);
    }

    @Test public void parseRejectsInvalidPaths() {
        assertNull(IpRotator.parsePath(null));
        assertNull(IpRotator.parsePath("direct"));
        assertNull(IpRotator.parsePath(""));
        assertNull(IpRotator.parsePath("noatsign:8080"));
        assertNull(IpRotator.parsePath("http@host:abc"));
        assertNull(IpRotator.parsePath("ftp@host:21"));
        assertNull(IpRotator.parsePath("http@host:70000"));
    }

    @Test public void describeIsHumanReadable() {
        assertEquals("direkt (eigene IP)", IpRotator.describe(IpRotator.DIRECT));
        assertEquals("Tor/Orbot (127.0.0.1:9050)", IpRotator.describe(IpRotator.TOR));
        assertEquals("HTTP-Proxy 10.0.0.5:8080", IpRotator.describe("http@10.0.0.5:8080"));
        assertEquals("SOCKS5-Proxy 10.0.0.5:1080", IpRotator.describe("socks5@10.0.0.5:1080"));
    }

    // ---------- isQuotaSignal ----------

    @Test public void detectsZeroGpuOriginalMessage() {
        assertTrue(IpRotator.isQuotaSignal("Fehler (HF Space): 'You have exceeded your ZeroGPU runs limit. Authenticate with a Hugging Face token for more quota - https://huggingface.co/settings/tokens'"));
    }

    @Test public void detectsGermanQuotaMessage() {
        assertTrue(IpRotator.isQuotaSignal("Fehler (HF Space): anonymes HF-GPU-Kontingent erreicht (180 s/Tag pro IP). Loesung: warten ..."));
    }

    @Test public void detectsRateLimits() {
        assertTrue(IpRotator.isQuotaSignal("Fehler: HTTP 429 Too Many Requests"));
        assertTrue(IpRotator.isQuotaSignal("Fehler: HTTP 429 – rate limit reached"));
    }

    @Test public void normalErrorsAreNotQuotaSignals() {
        assertFalse(IpRotator.isQuotaSignal(null));
        assertFalse(IpRotator.isQuotaSignal("Kein API-Key für OpenAI"));
        assertFalse(IpRotator.isQuotaSignal("Fehler: HTTP 401 Unauthorized"));
        assertFalse(IpRotator.isQuotaSignal("Fehler (HF Space): HTTP 422 input invalid"));
        assertFalse(IpRotator.isQuotaSignal(" Hallo, hier ist deine Antwort "));
    }

    @Test public void detectsPollinationsFreeLimitText() {
        // Live-Signal (getestet 2026-12-28): "Free limit reached: 1 reply every 45 seconds per network"
        assertTrue(IpRotator.isQuotaSignal("Free limit reached: 1 reply every 45 seconds per network. Please wait 41 seconds or get unlimited replies, then try again."));
        assertTrue(IpRotator.isQuotaSignal("free limit reached"));
        assertTrue(IpRotator.isQuotaSignal("please wait 30 seconds"));
    }

    @Test public void waitSecondsParsesWaitHints() {
        assertEquals(41, IpRotator.waitSeconds("Free limit reached: 1 reply every 45 seconds per network. Please wait 41 seconds"));
        assertEquals(45, IpRotator.waitSeconds("Limit: 1 reply every 45 seconds"));
        assertEquals(0, IpRotator.waitSeconds("kein Hinweis"));
        assertEquals(0, IpRotator.waitSeconds(null));
        assertTrue(IpRotator.waitSeconds("Please wait 99999 seconds") <= 300);   // Cap
    }

    // ---------- waitSeconds: Overflow/NFE-Sicherheit (FIX: App-Death bei riesigen Zahlen) ----------

    @Test public void waitSecondsHugeNumbersCapAt300WithoutCrashing() {
        assertEquals(300, IpRotator.waitSeconds("please wait 99999999999 seconds"));   // 11 Ziffern > 10
        assertEquals(300, IpRotator.waitSeconds("every 88888888888 seconds"));          // 11 Ziffern > 10
        assertEquals(300, IpRotator.waitSeconds("Please wait 2147483648 seconds"));     // > Integer.MAX_VALUE
        assertEquals(300, IpRotator.waitSeconds("Please wait 9999999999 seconds"));     // 10 Ziffern, > Cap
    }
}
