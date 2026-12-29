package com.fullaicontr;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/** Unit-Tests für StatsPanel (K15 Budget-/Statistik-Panel), JVM – reine String-Logik. */
public class StatsPanelTest {

    private static ChatMessage msg(int type, String text, boolean isError) {
        return new ChatMessage(type, text, isError);
    }

    @Test
    public void budgetSummaryContainsCountsAndLimit() {
        BudgetManager bm = new BudgetManager("{}");
        for (int i = 0; i < 12; i++) bm.record("Pollinations");
        for (int i = 0; i < 3; i++) bm.record("Groq");

        String s = StatsPanel.budgetSummary(bm, 0, false);
        assertNotNull(s);
        assertTrue(s.contains("Anfragen heute: 15"));
        // Reihenfolge: Pollinations (12) vor Groq (3)
        assertTrue(s.contains("· Pollinations: 12"));
        assertTrue(s.contains("· Groq: 3"));
        assertTrue(s.indexOf("Pollinations") < s.indexOf("Groq"));
        // Limit-Zeile: 0 = unbegrenzt
        assertTrue(s.contains("unbegrenzt"));
        assertFalse(s.contains("Limit: 0/Provider"));
        // Billig-Modus aus
        assertTrue(s.contains("Billig-Modus: aus"));

        // Limit 3 → "3/Provider", Billig-Modus an
        String s2 = StatsPanel.budgetSummary(bm, 3, true);
        assertTrue(s2.contains("Limit: 3/Provider"));
        assertFalse(s2.contains("unbegrenzt"));
        assertTrue(s2.contains("Billig-Modus: an"));
    }

    @Test
    public void budgetSummaryEmptyState() {
        String s = StatsPanel.budgetSummary(new BudgetManager("{}"), 5, false);
        assertTrue(s.contains("Anfragen heute: 0"));
        assertTrue(s.contains("Limit: 5/Provider"));
        assertFalse(s.contains("· ")); // keine Provider-Zeilen
    }

    @Test
    public void usageSummaryEmptySafe() {
        String s = StatsPanel.usageSummary(null);
        assertNotNull(s);
        assertTrue(s.contains("0"));
        String s2 = StatsPanel.usageSummary(new ArrayList<ChatMessage>());
        assertTrue(s2.contains("Nutzer: 0"));
        assertTrue(s2.contains("Assistant: 0"));
        assertTrue(s2.contains("Fehler: 0"));
        assertTrue(s2.contains("Tokens (geschätzt): 0"));
    }

    @Test
    public void usageSummaryCountsAndTokens() {
        List<ChatMessage> history = new ArrayList<>();
        history.add(msg(ChatMessage.TYPE_USER, "abcd", false));           // 4 Zeichen → 1 Token
        StringBuilder forty = new StringBuilder();
        for (int i = 0; i < 10; i++) forty.append("abcd");
        history.add(msg(ChatMessage.TYPE_ASSISTANT, forty.toString(), false)); // 40 Zeichen → 10
        history.add(msg(ChatMessage.TYPE_ASSISTANT, "💥 Fehler", true));   // zählt als Fehler

        String s = StatsPanel.usageSummary(history);
        assertTrue(s, s.contains("Nutzer: 1"));
        assertTrue(s, s.contains("Assistant: 1"));
        assertTrue(s, s.contains("Fehler: 1"));
        // Fehler-Nachricht nicht doppelt als Assistant gezählt
        assertFalse(s, s.contains("Assistant: 2"));
        // Gesamt: 1 + 10 + ~2 = 13 Tokens (exakt: "💥 Fehler" = 9 Chars → ceil(9/4)=3? Nein: (9+3)/4=3)
        int errTokens = BudgetManager.estimateTokens("💥 Fehler");
        assertTrue(s, s.contains("Tokens (geschätzt): " + (1 + 10 + errTokens)));
        assertTrue(errTokens >= 1);
    }

    @Test
    public void usageSummaryShowsDates() {
        List<ChatMessage> history = new ArrayList<>();
        history.add(msg(ChatMessage.TYPE_USER, "hallo", false));
        Calendar c = Calendar.getInstance();
        history.get(0).timestamp = c.getTime();

        String s = StatsPanel.usageSummary(history);
        String expected = new java.text.SimpleDateFormat("dd.MM.", java.util.Locale.GERMAN)
                .format(c.getTime());
        assertTrue(s, s.contains("Älteste: " + expected));
        assertTrue(s, s.contains("Jüngste: " + expected));
    }

    @Test
    public void combinedPanelTrennlinie() {
        BudgetManager bm = new BudgetManager("{}");
        bm.record("Z.ai");
        List<ChatMessage> history = new ArrayList<>();
        history.add(msg(ChatMessage.TYPE_USER, "abcd", false));

        String p = StatsPanel.combinedPanel(bm, 0, true, history);
        assertTrue(p, p.contains(StatsPanel.SEPARATOR));
        assertTrue(p, p.contains("Anfragen heute: 1"));
        assertTrue(p, p.contains("· Z.ai: 1"));
        assertTrue(p, p.contains("Billig-Modus: an"));
        assertTrue(p, p.contains("Nutzer: 1"));
        // Budget-Teil vor Trennlinie, Verlaufs-Teil danach
        assertTrue(p, p.indexOf("Anfragen heute") < p.indexOf(StatsPanel.SEPARATOR));
        assertTrue(p, p.indexOf(StatsPanel.SEPARATOR) < p.indexOf("Nutzer: 1"));

        // null-Argumente Crash-sicher
        assertNotNull(StatsPanel.combinedPanel(null, 0, false, null));
    }
}
