package com.fullaicontr;

import org.junit.Test;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** Unit-Tests für BudgetManager (K15: Budget-/Kosten-Management), JVM mit echter org.json (#16). */
public class BudgetManagerTest {

    @Test
    public void recordAndCount() {
        BudgetManager bm = new BudgetManager("{}");
        bm.record("Z.ai");
        bm.record("Z.ai");
        assertEquals(2, bm.count("Z.ai"));
        assertEquals(0, bm.count("Pollinations"));

        // Round-Trip: toJson → neuer BudgetManager → Counts bleiben erhalten (gleiches Datum)
        BudgetManager reloaded = new BudgetManager(bm.toJson());
        assertEquals(2, reloaded.count("Z.ai"));
    }

    @Test
    public void oldStateIsReset() {
        String yesterday = LocalDate.now().minusDays(1).toString();
        String state = "{\"date\":\"" + yesterday + "\",\"counts\":{\"Z.ai\":9,\"Pollinations\":12}}";
        BudgetManager bm = new BudgetManager(state);
        assertEquals(0, bm.count("Z.ai"));
        assertEquals(0, bm.count("Pollinations"));
    }

    @Test
    public void allowsRespectsLimit() {
        BudgetManager bm = new BudgetManager("{}");
        // max=2: nach 2× record kein Request mehr erlaubt
        bm.record("Z.ai");
        bm.record("Z.ai");
        assertFalse(bm.allows("Z.ai", 2));
        assertTrue(bm.allows("Z.ai", 3));
        // max=0 = unbegrenzt: immer erlaubt
        assertTrue(bm.allows("Z.ai", 0));
        assertTrue(bm.allows("Z.ai", -1));
        // anderer Provider unberührt
        assertTrue(bm.allows("Pollinations", 2));
    }

    @Test
    public void estimateTokens() {
        assertEquals(0, BudgetManager.estimateTokens(null));
        assertEquals(0, BudgetManager.estimateTokens(""));
        // 40 Zeichen / 4 = exakt 10 Tokens
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 10; i++) sb.append("abcd");
        assertEquals(40, sb.length());
        assertEquals(10, BudgetManager.estimateTokens(sb.toString()));
    }

    @Test
    public void estimateConversationTokens() {
        List<ChatMessage> history = new ArrayList<>();
        StringBuilder forty = new StringBuilder();
        for (int i = 0; i < 10; i++) forty.append("abcd");
        history.add(new ChatMessage(ChatMessage.TYPE_USER, forty.toString()));
        history.add(new ChatMessage(ChatMessage.TYPE_ASSISTANT, forty.toString()));

        String userText = forty.toString();
        int total = BudgetManager.estimateConversationTokens(history, userText);

        assertTrue(total > 0);
        // plausibel: 3 × 40 Zeichen / 4 = 30
        assertEquals(30, total);
        // null-Verlauf: nur userText
        assertEquals(10, BudgetManager.estimateConversationTokens(null, userText));
        // leere Liste + null Text → 0
        assertEquals(0, BudgetManager.estimateConversationTokens(new ArrayList<ChatMessage>(), null));
    }

    @Test
    public void corruptStateIsSafe() {
        BudgetManager bm = new BudgetManager("kaputt");
        assertEquals(0, bm.count("Z.ai"));
        // record danach funktioniert normal
        bm.record("Z.ai");
        assertEquals(1, bm.count("Z.ai"));
        // null/leer ebenfalls sicher
        assertEquals(0, new BudgetManager(null).count("Z.ai"));
        assertEquals(0, new BudgetManager("").count("Z.ai"));
    }
}
