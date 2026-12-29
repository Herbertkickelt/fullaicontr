package com.fullaicontr;

import org.junit.Test;
import static org.junit.Assert.*;

/** SSE-Delta-Parser für das Chat-Streaming (ApiClient.sseDeltaContent):
 *  OpenAI-Delta-Zeilen, role-only-Deltas, [DONE], kaputte Zeilen – nie eine Exception. */
public class SseTest {

    @Test
    public void deltaContentExtracted() {
        assertEquals("Hallo", ApiClient.sseDeltaContent("{\"choices\":[{\"delta\":{\"content\":\"Hallo\"}}]}"));
    }

    @Test
    public void deltaContentMultiline() {
        assertEquals("a\nb", ApiClient.sseDeltaContent("{\"choices\":[{\"delta\":{\"content\":\"a\\nb\"}}]}"));
    }

    @Test
    public void roleOnlyDeltaIsEmpty() {
        // Manche Provider schicken zuerst ein role-only-Delta (content fehlt/null) -> überspringen, kein Crash
        assertEquals("", ApiClient.sseDeltaContent("{\"choices\":[{\"delta\":{\"role\":\"assistant\"}}]}"));
        assertEquals("", ApiClient.sseDeltaContent("{\"choices\":[{\"delta\":{\"role\":\"assistant\",\"content\":null}}]}"));
    }

    @Test
    public void finishReasonDeltaIsEmpty() {
        String r = ApiClient.sseDeltaContent("{\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\",\"index\":0}]}");
        assertTrue(r == null || r.isEmpty());
    }

    @Test
    public void doneIsNull() {
        assertNull(ApiClient.sseDeltaContent("[DONE]"));
    }

    @Test
    public void brokenLineNoException() {
        // weder Exception noch content: null oder "" erlaubt (Caller überspringt und liest weiter)
        String r = ApiClient.sseDeltaContent("kaputt");
        assertTrue(r == null || r.isEmpty());
    }

    @Test
    public void emptyOrNullPayloadIsNull() {
        assertNull(ApiClient.sseDeltaContent(null));
        assertNull(ApiClient.sseDeltaContent(""));
        assertNull(ApiClient.sseDeltaContent("   "));
    }

    @Test
    public void jsonWithoutChoicesIsNull() {
        String r = ApiClient.sseDeltaContent("{\"error\":\"quota exceeded\"}");
        assertTrue(r == null || r.isEmpty());
    }

    @Test
    public void emptyChoicesIsNull() {
        assertNull(ApiClient.sseDeltaContent("{\"choices\":[]}"));
    }

    @Test
    public void nonDeltaChoiceIsNull() {
        // Choice ohne delta- und message-Objekt -> null (Caller überspringt)
        assertNull(ApiClient.sseDeltaContent("{\"choices\":[{\"index\":0}]}"));
    }

    @Test
    public void completeMessageFallbackInStreamBody() {
        // Provider ignoriert stream:true und schickt message statt delta -> trotzdem lesbar
        assertEquals("Volltext", ApiClient.sseDeltaContent("{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"Volltext\"}}]}"));
    }

    @Test
    public void trimmedPayloadAccepted() {
        assertEquals("Hi", ApiClient.sseDeltaContent("  {\"choices\":[{\"delta\":{\"content\":\"Hi\"}}]}  "));
    }
}
