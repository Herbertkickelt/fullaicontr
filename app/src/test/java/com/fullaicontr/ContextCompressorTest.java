package com.fullaicontr;

import org.junit.Test;
import java.util.ArrayList;
import java.util.List;
import static org.junit.Assert.*;

/** ContextCompressor: Zusammenfassung des älteren Verlaufs, Fallback, Cap, Original bleibt unangetastet. */
public class ContextCompressorTest {

    /** Fake-Summarizer mit festem Ergebnis und Capturing des Joined-Texts. */
    private static class FakeSummarizer implements ContextCompressor.Summarizer {
        final String result;
        String joined;
        boolean called;

        FakeSummarizer(String result) { this.result = result; }

        @Override public String summarize(String joinedConversation) {
            called = true;
            joined = joinedConversation;
            return result;
        }
    }

    private static ChatMessage user(String text) { return new ChatMessage(ChatMessage.TYPE_USER, text); }
    private static ChatMessage assistant(String text) { return new ChatMessage(ChatMessage.TYPE_ASSISTANT, text); }

    private static List<ChatMessage> history(int count) {
        List<ChatMessage> h = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            h.add(i % 2 == 0 ? user("Frage " + i) : assistant("Antwort " + i));
        }
        return h;
    }

    // ---------- kurze Historie bleibt unverändert ----------

    @Test
    public void compressKeepsShortHistory() {
        List<ChatMessage> h = history(5);
        List<ChatMessage> out = ContextCompressor.compress(h, 4, new FakeSummarizer("SUMME"));

        assertSame("Zu kurze Historie wird 1:1 durchgereicht", h, out);
        assertEquals(5, out.size());
    }

    // ---------- älterer Teil wird zusammengefasst ----------

    @Test
    public void compressSummarizesOlderMessages() {
        List<ChatMessage> h = history(10);
        FakeSummarizer s = new FakeSummarizer("SUMME");

        List<ChatMessage> out = ContextCompressor.compress(h, 4, s);

        assertTrue("Summarizer wurde aufgerufen", s.called);
        assertEquals(1 + 4, out.size());

        ChatMessage first = out.get(0);
        assertEquals(ChatMessage.TYPE_SYSTEM, first.type);
        assertFalse(first.isError);
        assertTrue(first.text, first.text.contains("Zusammenfassung"));
        assertTrue(first.text, first.text.contains("SUMME"));

        // Joined-Text enthält Nutzer-/Assistent-Präfixe und die älteren Inhalte
        assertTrue(s.joined, s.joined.contains("Nutzer: Frage 0"));
        assertTrue(s.joined, s.joined.contains("Assistent: Antwort 1"));
        assertFalse("Behaltene Nachrichten gehören nicht in die Zusammenfassung", s.joined.contains("Frage 8"));

        // Letzte 4 = originale Nachrichten (Typen + Inhalte identisch, gleiche Referenzen)
        for (int i = 0; i < 4; i++) {
            ChatMessage orig = h.get(6 + i);
            ChatMessage got = out.get(1 + i);
            assertSame(orig, got);
            assertEquals(orig.type, got.type);
            assertEquals(orig.text, got.text);
        }

        // Original-Liste unverändert
        assertEquals(10, h.size());
        assertEquals("Frage 0", h.get(0).text);
        assertEquals(ChatMessage.TYPE_USER, h.get(0).type);
        assertEquals("Antwort 9", h.get(9).text);
    }

    // ---------- Summarizer-Fehler -> Fallback ----------

    @Test
    public void compressFallbackOnSummarizerFailure() {
        List<ChatMessage> h = history(10);
        ContextCompressor.Summarizer boom = joined -> { throw new RuntimeException("Modell weg"); };

        List<ChatMessage> out = ContextCompressor.compress(h, 4, boom);

        assertEquals(5, out.size());
        ChatMessage first = out.get(0);
        assertEquals(ChatMessage.TYPE_SYSTEM, first.type);
        assertTrue(first.text, first.text.contains("gekürzt"));
        assertTrue(first.text, first.text.contains("6"));   // 10 - 4 = 6 zusammengefasste Nachrichten
    }

    // ---------- TYPE_SYSTEM / isError fließen nicht in den Joined-Text ----------

    @Test
    public void compressIgnoresSystemAndErrorMessages() {
        List<ChatMessage> h = new ArrayList<>();
        h.add(user("Alles klar"));
        h.add(assistant("Ja"));
        h.add(new ChatMessage(ChatMessage.TYPE_SYSTEM, "Geheim-Modus aktiviert", false));
        h.add(new ChatMessage(ChatMessage.TYPE_ASSISTANT, "Fehler passiert", true));
        h.add(new ChatMessage(ChatMessage.TYPE_TOOL, "Tool-Karte"));
        h.add(user("Nächste Frage"));
        h.add(assistant("Nächste Antwort"));
        h.add(user("Letzte Frage"));
        h.add(assistant("Letzte Antwort"));

        FakeSummarizer s = new FakeSummarizer("SUMME");
        List<ChatMessage> out = ContextCompressor.compress(h, 4, s);

        assertEquals(5, out.size());
        assertTrue(s.called);
        assertTrue(s.joined, s.joined.contains("Nutzer: Alles klar"));
        assertFalse(s.joined, s.joined.contains("Geheim-Modus"));
        assertFalse(s.joined, s.joined.contains("Fehler passiert"));
        assertFalse(s.joined, s.joined.contains("Tool-Karte"));
    }

    // ---------- Eingabe-Cap 8000 Zeichen ----------

    @Test
    public void compressInputCap() {
        List<ChatMessage> h = new ArrayList<>();
        StringBuilder big = new StringBuilder();
        for (int i = 0; i < 200; i++) big.append("x");   // 200 Zeichen pro Nachricht
        for (int i = 0; i < 60; i++) h.add(user(big.toString()));   // 12000 Zeichen gesamt
        for (int i = 0; i < 4; i++) h.add(user("Behalten " + i));

        FakeSummarizer s = new FakeSummarizer("SUMME");
        List<ChatMessage> out = ContextCompressor.compress(h, 4, s);

        assertEquals(5, out.size());
        assertTrue(s.called);
        assertTrue("Joined-Text muss gecappt sein: " + s.joined.length(), s.joined.length() <= 8100);
        assertTrue(s.joined.endsWith("…"));
    }
}
