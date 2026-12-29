package com.fullaicontr;

import org.junit.After;
import org.junit.Test;
import org.json.JSONArray;
import org.json.JSONObject;
import static org.junit.Assert.*;

/** 🖼 Bild-Eingabe (Vision): Body-Bau für Bild-Anhänge.
 *  OpenAI: letzte user-message bekommt content-ARRAY [{type:text},{type:image_url,data-URL}].
 *  Gemini: letzte user-parts bekommen {inline_data:{mime_type,data}} angehängt.
 *  (MainActivity/Layouts sind absichtlich nicht JVM-testbar – hier nur die reinen
 *  JSON-Transformationen aus ApiClient.) */
public class ImageInputTest {

    /** Fake-Payload (nur String-Verarbeitung – die Methoden dekodieren nichts). */
    private static final String B64 = "aGVsbG8=";

    // ---------- applyImageToLastUser (OpenAI-Format) ----------

    @Test public void openAiContentArrayOfLastUserIsCorrect() throws Exception {
        JSONArray msgs = new JSONArray()
                .put(new JSONObject().put("role", "system").put("content", "du bist hilfreich"))
                .put(new JSONObject().put("role", "user").put("content", "Was ist auf dem Bild?"));
        JSONArray out = ApiClient.applyImageToLastUser(msgs, B64);
        assertEquals("Anzahl Nachrichten unverändert", 2, out.length());

        JSONObject last = out.getJSONObject(1);
        assertEquals("user", last.optString("role"));
        JSONArray content = last.optJSONArray("content");
        assertNotNull("content muss zum Array-Format werden", content);
        assertEquals(2, content.length());

        JSONObject textPart = content.getJSONObject(0);
        assertEquals("text", textPart.optString("type"));
        assertEquals("Was ist auf dem Bild?", textPart.optString("text"));

        JSONObject imgPart = content.getJSONObject(1);
        assertEquals("image_url", imgPart.optString("type"));
        JSONObject imgUrl = imgPart.optJSONObject("image_url");
        assertNotNull("image_url-Objekt fehlt", imgUrl);
        assertEquals("data:image/jpeg;base64," + B64, imgUrl.optString("url"));

        // System-Message bleibt String-Content
        assertTrue(out.getJSONObject(0).optString("content").equals("du bist hilfreich"));
        assertNull(out.getJSONObject(0).optJSONArray("content"));
    }

    @Test public void openAiOnlyLastUserGetsImage() throws Exception {
        JSONArray msgs = new JSONArray()
                .put(new JSONObject().put("role", "user").put("content", "frühere Frage"))
                .put(new JSONObject().put("role", "assistant").put("content", "frühere Antwort"))
                .put(new JSONObject().put("role", "user").put("content", "neue Frage"));
        JSONArray out = ApiClient.applyImageToLastUser(msgs, B64);
        assertEquals(3, out.length());
        // Erste user-message bleibt String-Content
        assertTrue("frühere user-message unverändert", out.getJSONObject(0).optString("content").equals("frühere Frage"));
        assertNull(out.getJSONObject(0).optJSONArray("content"));
        // Assistant unverändert
        assertEquals("assistant", out.getJSONObject(1).optString("role"));
        assertEquals("frühere Antwort", out.getJSONObject(1).optString("content"));
        // Nur die LETZTE user-message hat das content-Array
        JSONArray content = out.getJSONObject(2).optJSONArray("content");
        assertNotNull("letzte user-message muss Array-Content haben", content);
        assertEquals("neue Frage", content.getJSONObject(0).optString("text"));
    }

    @Test public void openAiWithoutImageUnchanged() throws Exception {
        JSONArray msgs = new JSONArray()
                .put(new JSONObject().put("role", "system").put("content", "sys"))
                .put(new JSONObject().put("role", "user").put("content", "hallo"));
        assertEquals(msgs.toString(), ApiClient.applyImageToLastUser(msgs, null).toString());
        assertEquals(msgs.toString(), ApiClient.applyImageToLastUser(msgs, "").toString());
    }

    @Test public void openAiWithoutUserMessageUnchanged() throws Exception {
        JSONArray msgs = new JSONArray()
                .put(new JSONObject().put("role", "system").put("content", "sys"))
                .put(new JSONObject().put("role", "assistant").put("content", "ok"));
        JSONArray out = ApiClient.applyImageToLastUser(msgs, B64);
        assertEquals(msgs.toString(), out.toString());
    }

    @Test public void openAiAssistantBeforeImageKeepsStringContent() throws Exception {
        JSONArray msgs = new JSONArray()
                .put(new JSONObject().put("role", "assistant").put("content", "a"))
                .put(new JSONObject().put("role", "user").put("content", "q"));
        JSONArray out = ApiClient.applyImageToLastUser(msgs, B64);
        assertNull("assistant-content bleibt String", out.getJSONObject(0).optJSONArray("content"));
    }

    // ---------- applyImageToGeminiParts ----------

    @Test public void geminiInlineDataAppended() throws Exception {
        JSONArray parts = new JSONArray().put(new JSONObject().put("text", "Beschreibe das Bild"));
        JSONArray out = ApiClient.applyImageToGeminiParts(parts, B64);
        assertEquals(2, out.length());
        assertEquals("Beschreibe das Bild", out.getJSONObject(0).optString("text"));
        JSONObject inline = out.getJSONObject(1).optJSONObject("inline_data");
        assertNotNull("inline_data-Part fehlt", inline);
        assertEquals("image/jpeg", inline.optString("mime_type"));
        assertEquals(B64, inline.optString("data"));
    }

    @Test public void geminiPreservesExistingParts() throws Exception {
        JSONArray parts = new JSONArray()
                .put(new JSONObject().put("text", "Erster Teil"))
                .put(new JSONObject().put("text", "Zweiter Teil"));
        JSONArray out = ApiClient.applyImageToGeminiParts(parts, B64);
        assertEquals(3, out.length());
        assertEquals("Erster Teil", out.getJSONObject(0).optString("text"));
        assertEquals("Zweiter Teil", out.getJSONObject(1).optString("text"));
        assertTrue("inline_data nur am Ende", out.getJSONObject(2).has("inline_data"));
    }

    @Test public void geminiWithoutImageUnchanged() throws Exception {
        JSONArray parts = new JSONArray().put(new JSONObject().put("text", "hallo"));
        assertEquals(parts.toString(), ApiClient.applyImageToGeminiParts(parts, null).toString());
        assertEquals(parts.toString(), ApiClient.applyImageToGeminiParts(parts, "").toString());
    }

    // ---------- FIX (Review): PENDING_IMAGE_MIME (hartkodierten JPEG-MIME ersetzen) ----------

    @After
    public void resetPendingImageMime() {
        ApiClient.PENDING_IMAGE_MIME = null;   // Feld immer zurücksetzen (volatile, global)
    }

    @Test public void pendingImageMimeUsedInDataUrl() throws Exception {
        ApiClient.PENDING_IMAGE_MIME = "image/png";
        JSONArray msgs = new JSONArray().put(new JSONObject().put("role", "user").put("content", "Was ist das?"));
        JSONArray out = ApiClient.applyImageToLastUser(msgs, B64);
        JSONArray content = out.getJSONObject(0).optJSONArray("content");
        assertNotNull("content muss Array-Format haben", content);
        assertEquals("data:image/png;base64," + B64,
                content.getJSONObject(1).getJSONObject("image_url").optString("url"));
    }

    @Test public void pendingImageMimeUsedInGeminiParts() throws Exception {
        ApiClient.PENDING_IMAGE_MIME = "image/png";
        JSONArray parts = new JSONArray().put(new JSONObject().put("text", "Was ist das?"));
        JSONArray out = ApiClient.applyImageToGeminiParts(parts, B64);
        assertEquals("image/png", out.getJSONObject(1).optJSONObject("inline_data").optString("mime_type"));
    }

    @Test public void nullOrEmptyMimeFallsBackToJpeg() throws Exception {
        // Default (null): data-URL mit image/jpeg wie bisher
        JSONArray msgs = new JSONArray().put(new JSONObject().put("role", "user").put("content", "q"));
        JSONArray out = ApiClient.applyImageToLastUser(msgs, B64);
        assertEquals("data:image/jpeg;base64," + B64,
                out.getJSONObject(0).optJSONArray("content").getJSONObject(1).getJSONObject("image_url").optString("url"));
        // Leer-String fällt ebenfalls auf image/jpeg zurück
        ApiClient.PENDING_IMAGE_MIME = "";
        JSONArray parts = new JSONArray().put(new JSONObject().put("text", "t"));
        JSONArray out2 = ApiClient.applyImageToGeminiParts(parts, B64);
        assertEquals("image/jpeg", out2.getJSONObject(1).optJSONObject("inline_data").optString("mime_type"));
    }
}
