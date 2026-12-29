package com.fullaicontr;

import org.junit.Test;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import static org.junit.Assert.*;

/**
 * Tests für die JVM-testbaren Teile der neuen Chat-UX-Features:
 * Markdown-Export ({@link ChatExport#toMarkdown}) und Regenerieren-Index-Logik
 * ({@link ChatExport#lastUserBeforeAssistant}). Dialog-/Adapter-UI-Teile bleiben
 * wie üblich ungetestet (Android-Stubs in JVM-Tests).
 */
public class ChatUxTest {

    private static ChatAdapter.DisplayMessage msg(int type, String text) {
        return new ChatAdapter.DisplayMessage(type, text, null, false);
    }

    private static ChatMessage hmsg(int type, String text) {
        return new ChatMessage(type, text);
    }

    // ----- toMarkdown: Kopf & leere Fälle -----

    @Test public void emptyListYieldsHeaderOnly() {
        String md = ChatExport.toMarkdown(Collections.<ChatAdapter.DisplayMessage>emptyList());
        assertTrue("Kopf muss vorhanden sein", md.startsWith("# FullAiContr-Verlauf "));
        assertFalse("Keine Sektionen bei leerem Chat", md.contains("## ["));
    }

    @Test public void nullListYieldsHeaderOnly() {
        String md = ChatExport.toMarkdown(null);
        assertTrue(md.startsWith("# FullAiContr-Verlauf "));
        assertFalse(md.contains("## ["));
    }

    // ----- toMarkdown: Reihenfolge & Rollen-Labels -----

    @Test public void roleLabelsAndOrderPreserved() {
        List<ChatAdapter.DisplayMessage> items = Arrays.asList(
                msg(ChatAdapter.TYPE_USER, "Hallo, was kannst du?"),
                msg(ChatAdapter.TYPE_BOT, "Ich antworte."),
                msg(ChatAdapter.TYPE_USER, "Und jetzt?"),
                msg(ChatAdapter.TYPE_BOT, "Zweite Antwort"));
        String md = ChatExport.toMarkdown(items);
        assertTrue("Nutzer-Label", md.contains("## [Nutzer]"));
        assertTrue("Assistant-Label", md.contains("## [Assistant]"));
        int u1 = md.indexOf("Hallo, was kannst du?");
        int a1 = md.indexOf("Ich antworte.");
        int u2 = md.indexOf("Und jetzt?");
        int a2 = md.indexOf("Zweite Antwort");
        assertTrue(u1 >= 0 && a1 > u1 && u2 > a1 && a2 > u2);
        assertEquals("Jede Nachricht hat genau eine Sektion", 2, count(md, "## [Nutzer]"));
        assertEquals(2, count(md, "## [Assistant]"));
    }

    @Test public void codeBlocksKeptVerbatim() {
        String bot = "Vor dem Block\n```python\nprint('hi')\nprint('bye')\n```\nnach dem Block";
        String md = ChatExport.toMarkdown(Collections.singletonList(msg(ChatAdapter.TYPE_BOT, bot)));
        assertTrue("Codeblock unverändert", md.contains("```python\nprint('hi')\nprint('bye')\n```"));
        assertTrue(md.contains("Vor dem Block"));
        assertTrue(md.contains("nach dem Block"));
    }

    @Test public void systemAndToolCardsSkipped() {
        List<ChatAdapter.DisplayMessage> items = Arrays.asList(
                msg(ChatAdapter.TYPE_SYSTEM, "FullAiContr bereit"),
                msg(ChatAdapter.TYPE_USER, "Frage"),
                ChatAdapter.DisplayMessage.tool("read_file", "path=x"),
                msg(ChatAdapter.TYPE_BOT, "Antwort"));
        String md = ChatExport.toMarkdown(items);
        assertFalse("System-Meldungen nicht exportieren", md.contains("FullAiContr bereit"));
        assertFalse("Tool-Karten nicht exportieren", md.contains("read_file"));
        assertTrue(md.contains("## [Nutzer]\n\nFrage"));
        assertTrue(md.contains("## [Assistant]\n\nAntwort"));
    }

    @Test public void blankOrNullTextSkipped() {
        String md = ChatExport.toMarkdown(Arrays.asList(
                msg(ChatAdapter.TYPE_BOT, null),
                msg(ChatAdapter.TYPE_BOT, "   "),
                msg(ChatAdapter.TYPE_USER, "ok")));
        assertFalse(md.contains("## [Assistant]"));
        assertEquals(1, count(md, "## [Nutzer]"));
    }

    // ----- lastUserBeforeAssistant: Regenerieren-Logik -----

    @Test public void normalPairReturnsUserIndex() {
        List<ChatMessage> h = Arrays.asList(hmsg(ChatMessage.TYPE_USER, "u1"), hmsg(ChatMessage.TYPE_ASSISTANT, "a1"));
        assertEquals(0, ChatExport.lastUserBeforeAssistant(h));
    }

    @Test public void multiTurnReturnsLastUser() {
        List<ChatMessage> h = Arrays.asList(
                hmsg(ChatMessage.TYPE_USER, "u1"), hmsg(ChatMessage.TYPE_ASSISTANT, "a1"),
                hmsg(ChatMessage.TYPE_USER, "u2"), hmsg(ChatMessage.TYPE_ASSISTANT, "a2"));
        assertEquals(2, ChatExport.lastUserBeforeAssistant(h));
    }

    @Test public void noAssistantReturnsMinus1() {
        List<ChatMessage> h = Arrays.asList(hmsg(ChatMessage.TYPE_USER, "u1"), hmsg(ChatMessage.TYPE_USER, "u2"));
        assertEquals(-1, ChatExport.lastUserBeforeAssistant(h));
    }

    @Test public void emptyOrNullHistoryReturnsMinus1() {
        assertEquals(-1, ChatExport.lastUserBeforeAssistant(new ArrayList<ChatMessage>()));
        assertEquals(-1, ChatExport.lastUserBeforeAssistant(null));
    }

    @Test public void assistantOnlyReturnsMinus1() {
        List<ChatMessage> h = Collections.singletonList(hmsg(ChatMessage.TYPE_ASSISTANT, "a1"));
        assertEquals(-1, ChatExport.lastUserBeforeAssistant(h));
    }

    @Test public void trailingUnansweredUserIsIgnored() {
        // Nach Stop kann eine USER-Nachricht ohne Antwort offen bleiben – Regenerieren
        // zielt auf die letzte BEANTWORTETE Frage (u1), nicht auf die offene (u2).
        List<ChatMessage> h = Arrays.asList(
                hmsg(ChatMessage.TYPE_USER, "u1"), hmsg(ChatMessage.TYPE_ASSISTANT, "a1"),
                hmsg(ChatMessage.TYPE_USER, "u2"));
        assertEquals(0, ChatExport.lastUserBeforeAssistant(h));
    }

    @Test public void systemEntriesBetweenUserAndAssistantSkipped() {
        List<ChatMessage> h = Arrays.asList(
                hmsg(ChatMessage.TYPE_SYSTEM, "sys"),
                hmsg(ChatMessage.TYPE_USER, "u1"),
                hmsg(ChatMessage.TYPE_ASSISTANT, "a1"));
        assertEquals(1, ChatExport.lastUserBeforeAssistant(h));
    }

    @Test public void errorAssistantCountsAsAnswer() {
        // Auch Fehler-Antworten sind Assistant-Einträge → Regenerieren = Wiederholung
        List<ChatMessage> h = Arrays.asList(
                hmsg(ChatMessage.TYPE_USER, "u1"),
                hmsg(ChatMessage.TYPE_ASSISTANT, "Fehler: Timeout"));
        assertEquals(0, ChatExport.lastUserBeforeAssistant(h));
    }

    private static int count(String haystack, String needle) {
        int c = 0, idx = 0;
        while ((idx = haystack.indexOf(needle, idx)) >= 0) { c++; idx += needle.length(); }
        return c;
    }
}
