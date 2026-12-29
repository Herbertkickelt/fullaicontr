package com.fullaicontr;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import java.util.List;
import static org.junit.Assert.*;

/** Multi-Konversationen (Phase A2): ChatSessions-State als reine JSON-Logik (JVM-testbar). */
public class ChatSessionsTest {

    private static void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignored) {}
    }

    // ---------- Konstruktor / kaputte States ----------

    @Test public void brokenJsonYieldsEmptyState() {
        for (String bad : new String[]{"", "   ", "kein json", "[1,2]"}) {
            ChatSessions s = new ChatSessions(bad);
            assertEquals("", s.activeId());
            assertTrue(bad + " → leer", s.list().isEmpty());
        }
        ChatSessions s = new ChatSessions(null);
        assertEquals("", s.activeId());
        assertTrue(s.list().isEmpty());
    }

    @Test public void activeSurvivesWithoutSessions() {
        ChatSessions s = new ChatSessions("{\"active\":\"a\"}");
        assertEquals("a", s.activeId());   // gültige ID ohne Sessions bleibt erhalten
        assertTrue(s.list().isEmpty());
        ChatSessions bad = new ChatSessions("{\"active\":\"pfa../d\",\"sessions\":[]}");
        assertEquals("", bad.activeId());  // ungültige ID → ""
    }

    @Test public void validStateIsLoaded() throws Exception {
        String json = "{\"active\":\"abc-123\",\"sessions\":[" +
                "{\"id\":\"abc-123\",\"title\":\"Erster\",\"createdAt\":\"1000\",\"updatedAt\":\"2000\",\"historyJson\":\"[]\"}," +
                "{\"id\":\"xyz_9\",\"title\":\"Zweiter\",\"createdAt\":\"100\",\"updatedAt\":\"1500\"}]}";
        ChatSessions s = new ChatSessions(json);
        assertEquals("abc-123", s.activeId());
        List<ChatSessions.Session> list = s.list();
        assertEquals(2, list.size());
        assertEquals("abc-123", list.get(0).id);            // updatedAt absteigend
        assertEquals("xyz_9", list.get(1).id);
        assertEquals("[]", s.get("xyz_9").historyJson);      // fehlendes Feld → Default
        assertEquals(100, Long.parseLong(s.get("xyz_9").createdAt));
    }

    @Test public void invalidEntriesAreDroppedAndDeduped() {
        String json = "{\"active\":\"\",\"sessions\":[" +
                "{\"id\":\"pfa../d\",\"title\":\"Traversal\"}," +          // ungültige ID
                "{\"id\":\"" + "x" + "\",\"title\":\"zu kurz? nein ok\"}," +
                "\"kein objekt\"," +                                       // kein JSONObject
                "{\"id\":\"dupe1\",\"title\":\"Erster\"}," +
                "{\"id\":\"dupe1\",\"title\":\"Doppel\"}]}";               // Doppel-ID
        ChatSessions s = new ChatSessions(json);
        assertEquals(2, s.list().size());
        assertEquals("Erster", s.get("dupe1").title);   // erster Eintrag gewinnt
        assertNull(s.get("pfa../d"));
    }

    // ---------- create / get / setActive ----------

    @Test public void createMakesValidSessionWithEmptyHistory() {
        ChatSessions s = new ChatSessions(null);
        String id = s.create("Hallo Welt");
        assertTrue(id.matches("[A-Za-z0-9_-]{1,64}"));
        ChatSessions.Session ses = s.get(id);
        assertNotNull(ses);
        assertEquals("Hallo Welt", ses.title);
        assertEquals("[]", ses.historyJson);
        assertFalse(ses.createdAt.isEmpty());
        assertEquals(ses.createdAt, ses.updatedAt);
        assertEquals("", s.activeId());   // create aktiviert NICHT selbst (FAB ruft setActive)
    }

    @Test public void createWithEmptyTitleUsesFallback() {
        ChatSessions s = new ChatSessions(null);
        assertEquals(ChatSessions.DEFAULT_TITLE, s.get(s.create("   ")).title);
        assertEquals(ChatSessions.DEFAULT_TITLE, s.get(s.create(null)).title);
    }

    @Test public void getWithInvalidOrUnknownIdIsNull() {
        ChatSessions s = new ChatSessions(null);
        s.create("eins");
        assertNull(s.get(null));
        assertNull(s.get(""));
        assertNull(s.get("pfa../d"));
        assertNull(s.get("unbekannt"));
        assertNull(s.get("unbekannt_neu-1"));   // gültiges Muster, aber nicht angelegt → null
    }

    @Test public void setActiveIgnoresInvalidOrUnknownIds() {
        ChatSessions s = new ChatSessions(null);
        String id = s.create("eins");
        s.setActive("unbekannt");
        assertEquals("", s.activeId());
        s.setActive("pfa../d");
        assertEquals("", s.activeId());
        s.setActive(null);
        assertEquals("", s.activeId());
        s.setActive(id);
        assertEquals(id, s.activeId());
    }

    // ---------- rename / setHistory ----------

    @Test public void renameChangesTitleAndIgnoresUnknown() {
        ChatSessions s = new ChatSessions(null);
        String id = s.create("alt");
        s.rename("unbekannt", "egal");   // kein Crash
        s.rename(id, "  neu  ");
        assertEquals("neu", s.get(id).title);
        s.rename(id, "   ");
        assertEquals(ChatSessions.DEFAULT_TITLE, s.get(id).title);
        s.rename(id, null);
        assertEquals(ChatSessions.DEFAULT_TITLE, s.get(id).title);
    }

    @Test public void setHistoryStoresAndBumpsUpdatedAt() throws Exception {
        ChatSessions s = new ChatSessions(null);
        String id = s.create("eins");
        long created = Long.parseLong(s.get(id).updatedAt);
        sleep(5);
        String hist = new JSONArray().put(new JSONObject().put("type", 0)).toString();
        s.setHistory(id, hist);
        assertEquals(hist, s.get(id).historyJson);
        assertTrue(Long.parseLong(s.get(id).updatedAt) > created);
    }

    @Test public void setHistoryRejectsInvalidJsonAndUnknownIds() throws Exception {
        ChatSessions s = new ChatSessions(null);
        String id = s.create("eins");
        String before = s.get(id).historyJson;
        long beforeTs = Long.parseLong(s.get(id).updatedAt);
        sleep(5);
        s.setHistory(id, "kein array");   // kein JSONArray → ignorieren
        s.setHistory(id, null);
        s.setHistory("unbekannt", "[]");
        assertEquals(before, s.get(id).historyJson);
        assertEquals(beforeTs, Long.parseLong(s.get(id).updatedAt));
    }

    // ---------- delete ----------

    @Test public void deleteInactiveKeepsActive() {
        ChatSessions s = new ChatSessions(null);
        String a = s.create("a"), b = s.create("b");
        s.setActive(a);
        s.delete(b);
        assertEquals(a, s.activeId());
        assertNotNull(s.get(a));
        assertNull(s.get(b));
    }

    @Test public void deleteActivePromotesNewestRemaining() throws Exception {
        ChatSessions s = new ChatSessions(null);
        String a = s.create("a"), b = s.create("b"), c = s.create("c");
        s.setActive(a);
        sleep(5);
        s.setHistory(b, "[]");   // b wird zur neuesten Session
        s.delete(a);
        assertEquals(b, s.activeId());
        s.delete(b);
        assertEquals(c, s.activeId());
        s.delete(c);
        assertEquals("", s.activeId());
        assertTrue(s.list().isEmpty());
    }

    @Test public void deleteInvalidOrUnknownIdIsNoOp() {
        ChatSessions s = new ChatSessions(null);
        String id = s.create("eins");
        s.setActive(id);
        s.delete(null);
        s.delete("pfa../d");
        s.delete("unbekannt");
        assertEquals(1, s.list().size());
        assertEquals(id, s.activeId());
    }

    // ---------- newTitle ----------

    @Test public void newTitleTruncatesToForty() {
        String forty = "1234567890123456789012345678901234567890";          // 40 Zeichen
        String long_ = forty + "mehr";
        assertEquals(forty, ChatSessions.newTitle(long_));
        assertEquals(40, ChatSessions.newTitle(long_).length());
        assertEquals(forty, ChatSessions.newTitle(forty));
    }

    @Test public void newTitleCollapsesWhitespaceAndFallsBack() {
        assertEquals("a b c", ChatSessions.newTitle("  a \n b\tc  "));
        assertEquals(ChatSessions.DEFAULT_TITLE, ChatSessions.newTitle("   "));
        assertEquals(ChatSessions.DEFAULT_TITLE, ChatSessions.newTitle(""));
        assertEquals(ChatSessions.DEFAULT_TITLE, ChatSessions.newTitle(null));
    }

    // ---------- toJson / Roundtrip ----------

    @Test public void toJsonRoundtripKeepsEverything() throws Exception {
        ChatSessions s = new ChatSessions(null);
        String a = s.create("Erster"), b = s.create("Zweiter");
        s.setActive(a);
        sleep(5);
        String hist = new JSONArray().put(new JSONObject().put("type", 0).put("text", "hi")).toString();
        s.setHistory(a, hist);

        ChatSessions s2 = new ChatSessions(s.toJson());
        assertEquals(a, s2.activeId());
        List<ChatSessions.Session> list = s2.list();
        assertEquals(2, list.size());
        assertEquals(a, list.get(0).id);   // a hat zuletzt updatedAt bekommen
        assertEquals("Erster", list.get(0).title);
        assertEquals(hist, list.get(0).historyJson);
        assertEquals(1, new JSONArray(list.get(0).historyJson).length());
        assertEquals("Zweiter", s2.get(b).title);
        // erneuter Roundtrip stabil
        assertEquals(s2.toJson(), new ChatSessions(s2.toJson()).toJson());
    }

    @Test public void emptyStateSerializesToEmptySessions() throws Exception {
        JSONObject root = new JSONObject(new ChatSessions(null).toJson());
        assertEquals("", root.getString("active"));
        assertEquals(0, root.getJSONArray("sessions").length());
    }
}
