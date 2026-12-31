package com.fullaicontr;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import static org.junit.Assert.*;

/** Auto-Truncation (ROADMAP K4): Budget-Check, Drop-Älteste-Zuerst, System-Schutz. */
public class ApiClientTruncateTest {

    private static JSONObject msg(String role, String content) throws Exception {
        return new JSONObject().put("role", role).put("content", content);
    }

    private static String padded(String prefix, int len) {
        StringBuilder sb = new StringBuilder(prefix);
        while (sb.length() < len) sb.append('.');
        return sb.toString();
    }

    // ---------- unter Budget: unverändert ----------

    @Test
    public void truncateUnderBudgetUnchanged() throws Exception {
        JSONArray in = new JSONArray();
        in.put(msg("system", "Du bist hilfreich."));
        in.put(msg("user", "Hallo"));
        in.put(msg("assistant", "Hi!"));
        in.put(msg("user", "Noch eine Frage"));
        JSONArray out = ApiClient.truncateMessages(in, 120000);
        assertEquals(in.length(), out.length());
        for (int i = 0; i < in.length(); i++) {
            assertEquals(in.getJSONObject(i).optString("role"), out.getJSONObject(i).optString("role"));
            assertEquals(in.getJSONObject(i).optString("content"), out.getJSONObject(i).optString("content"));
        }
    }

    /** FIX (Review): unter Budget dieselbe Instanz zurückgeben – kein Rebuild, damit z. B.
     *  ein bereits gesetzter Bild-Array-Content in der letzten Nachricht unangetastet bleibt. */
    @Test
    public void underBudgetReturnsSameInstance() throws Exception {
        JSONArray in = new JSONArray();
        in.put(msg("system", "sys"));
        in.put(msg("user", "kurz"));
        assertSame("unter Budget muss die Eingabe-Instanz unverändert zurückkommen",
                in, ApiClient.truncateMessages(in, 120000));
        // Grenzfall: exakt Budget -> ebenfalls unverändert
        JSONArray exact = new JSONArray();
        exact.put(msg("user", "12345"));
        assertSame(exact, ApiClient.truncateMessages(exact, 5));
    }

    // ---------- älteste fällt zuerst ----------

    @Test
    public void truncateDropsOldestFirst() throws Exception {
        JSONArray in = new JSONArray();
        in.put(msg("system", "sys")); // klein, bleibt
        for (int i = 0; i < 8; i++) in.put(msg(i % 2 == 0 ? "user" : "assistant", padded("M" + i, 3000)));
        in.put(msg("user", "LETZTE"));
        // Gesamt: 3 + 8×3000 + 6 = 24009 > Budget 6000 → es passen nur 1 große + letzte
        JSONArray out = ApiClient.truncateMessages(in, 6000);
        assertEquals(3, out.length());
        assertEquals("system", out.getJSONObject(0).optString("role"));
        assertEquals("sys", out.getJSONObject(0).optString("content"));
        // die ältesten großen Nachrichten sind weg
        assertEquals("M7", out.getJSONObject(1).optString("content").substring(0, 2));
        assertFalse(containsContent(out, padded("M0", 3000)));
        // die letzte Nachricht bleibt immer
        assertEquals("LETZTE", out.getJSONObject(out.length() - 1).optString("content"));
        // gesamt unter Budget
        assertTrue(totalLength(out) <= 6000);
    }

    // ---------- System bleibt, wird aber auf 4000 gekürzt ----------

    @Test
    public void systemNeverDroppedButCapped() throws Exception {
        JSONArray in = new JSONArray();
        in.put(msg("system", padded("S", 10000))); // riesiges System
        in.put(msg("user", "letzte"));
        JSONArray out = ApiClient.truncateMessages(in, 5000);
        assertEquals(2, out.length());
        assertEquals("system", out.getJSONObject(0).optString("role"));
        int sysLen = out.getJSONObject(0).optString("content").length();
        assertTrue("System darf max. 4000 Zeichen haben, war: " + sysLen, sysLen <= 4000);
        assertTrue(sysLen > 0); // nicht ganz entfernt
        assertEquals("letzte", out.getJSONObject(1).optString("content"));
        assertTrue(totalLength(out) <= 5000);
    }

    @Test
    public void verySmallBudgetIsNeverExceededAndCurrentMessageWinsOverSystem() throws Exception {
        JSONArray input = new JSONArray()
                .put(msg("system", padded("S", 10000)))
                .put(msg("user", padded("U", 2000)));
        JSONArray out = ApiClient.truncateMessages(input, 500);

        assertEquals(2, out.length());
        assertTrue("budget must be enforced", totalLength(out) <= 500);
        assertTrue("system still has a useful prefix",
                out.getJSONObject(0).optString("content").startsWith("S"));
        assertTrue("current input remains represented",
                out.getJSONObject(1).optString("content").startsWith("U"));
    }

    @Test
    public void oversizedSingleSystemMessageIsNotDuplicated() throws Exception {
        JSONArray input = new JSONArray().put(msg("system", padded("S", 5000)));
        JSONArray out = ApiClient.truncateMessages(input, 200);

        assertEquals(1, out.length());
        assertEquals("system", out.getJSONObject(0).optString("role"));
        assertEquals(200, totalLength(out));
    }

    // ---------- kleine System-Message bleibt ungekürzt ----------

    @Test
    public void smallSystemNotCapped() throws Exception {
        JSONArray in = new JSONArray();
        in.put(msg("system", "kurz"));
        in.put(msg("user", padded("U0", 5000)));
        in.put(msg("assistant", padded("A0", 5000)));
        in.put(msg("user", "ende"));
        JSONArray out = ApiClient.truncateMessages(in, 4000);
        assertEquals("kurz", out.getJSONObject(0).optString("content"));
        assertEquals("ende", out.getJSONObject(out.length() - 1).optString("content"));
        assertTrue(totalLength(out) <= 4000);
    }

    // ---------- leere Eingabe ----------

    @Test
    public void emptyArrayUnchanged() throws Exception {
        JSONArray in = new JSONArray();
        assertSame(in, ApiClient.truncateMessages(in, 1000));
    }

    // ---------- Hilfen ----------

    private static int totalLength(JSONArray msgs) throws Exception {
        int sum = 0;
        for (int i = 0; i < msgs.length(); i++) sum += msgs.getJSONObject(i).optString("content").length();
        return sum;
    }

    private static boolean containsContent(JSONArray msgs, String content) throws Exception {
        for (int i = 0; i < msgs.length(); i++) {
            if (content.equals(msgs.getJSONObject(i).optString("content"))) return true;
        }
        return false;
    }
}
