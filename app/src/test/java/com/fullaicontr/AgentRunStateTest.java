package com.fullaicontr;

import org.junit.Test;

import static org.junit.Assert.*;

/** AgentRunState: Roundtrip, kaputtes JSON, Status-Helfer und 1:1-Weiterreichen des History-JSONs. */
public class AgentRunStateTest {

    @Test
    public void roundTrip() {
        // echtes Prefs.getHistory()-Format: [{"type","text","timestamp"}]
        String history = "[{\"type\":0,\"text\":\"hallo\",\"timestamp\":1700000000000}]";
        String json = AgentRunState.toJson("Datei fixen", "openrouter", 1700000001000L,
                AgentRunState.STATUS_RUNNING, 7, history);

        AgentRunState st = AgentRunState.parse(json);
        assertNotNull(st);
        assertEquals("Datei fixen", st.task);
        assertEquals("openrouter", st.provider);
        assertEquals(1700000001000L, st.startedAt);
        assertEquals(7, st.historySize);
        assertEquals(history, st.historyJson);
        assertTrue(st.isRunning());
        assertFalse(st.isCrashed());
    }

    @Test
    public void parseBroken() {
        assertNull(AgentRunState.parse("kaputt"));
        assertNull(AgentRunState.parse(null));
        assertNull(AgentRunState.parse(""));
        assertNull(AgentRunState.parse("{unterminated"));
        assertNull(AgentRunState.parse("[1,2,3]")); // JSON, aber kein Objekt
    }

    @Test
    public void runningVsDone() {
        AgentRunState running = AgentRunState.parse(AgentRunState.toJson("t", "p", 1L,
                AgentRunState.STATUS_RUNNING, 0, "[]"));
        assertTrue(running.isRunning());
        assertFalse(running.isCrashed());

        AgentRunState done = AgentRunState.parse(AgentRunState.toJson("t", "p", 1L,
                AgentRunState.STATUS_DONE, 0, "[]"));
        assertFalse(done.isRunning());
        assertFalse(done.isCrashed());

        AgentRunState crashed = AgentRunState.parse(AgentRunState.toJson("t", "p", 1L,
                AgentRunState.STATUS_CRASHED, 0, "[]"));
        assertFalse(crashed.isRunning());
        assertTrue(crashed.isCrashed());
    }

    @Test
    public void historyJsonSurvives() {
        // History-JSON mit Anführungszeichen/Klammern: toJson escaped, parse liefert 1:1 zurück
        String tricky = "\"[{\"type\":0}]\":[\"";
        String json = AgentRunState.toJson("task", "provider", 42L, "running", 3, tricky);
        AgentRunState st = AgentRunState.parse(json);
        assertNotNull(st);
        assertEquals(tricky, st.historyJson);

        // Realistischer Fall: echtes Prefs.getHistory()-Format [{"type","text","timestamp"}]
        String history = "[{\"type\":0,\"text\":\"mach das [Wichtig]\",\"timestamp\":1700000000000}," +
                "{\"type\":1,\"text\":\"erledigt \\\"ok\\\"\",\"timestamp\":1700000001000}]";
        String json2 = AgentRunState.toJson("Lese Datei", "gemini", 1700000000000L,
                "running", 2, history);
        AgentRunState st2 = AgentRunState.parse(json2);
        assertNotNull(st2);
        assertEquals(history, st2.historyJson);
        assertEquals(2, st2.historySize);
    }

    @Test
    public void nullSafetyAndDefaults() {
        // null-Felder werden zu "" normalisiert, parse liefert Defaults für fehlende Keys
        String json = AgentRunState.toJson(null, null, 0L, null, -1, null);
        AgentRunState st = AgentRunState.parse(json);
        assertNotNull(st);
        assertEquals("", st.task);
        assertEquals("", st.provider);
        assertEquals("", st.status);
        assertFalse(st.isRunning());
        assertFalse(st.isCrashed());

        // Fehlende Keys in vorhandenem JSON
        AgentRunState sparse = AgentRunState.parse("{\"task\":\"nur task\"}");
        assertNotNull(sparse);
        assertEquals("nur task", sparse.task);
        assertEquals("", sparse.provider);
        assertEquals(0L, sparse.startedAt);
        assertEquals(0, sparse.historySize);
        assertEquals("", sparse.historyJson);
    }

    /** Prefs.hasCrashedRun()-Logik auf parse-Ebene nachgestellt (Prefs selbst ist nicht JVM-instanziierbar). */
    @Test
    public void hasCrashedRunLogic() {
        // leer/null → kein Crash
        String s = "";
        assertFalse(s != null && !s.isEmpty() && isRunningState(s));
        assertFalse(isRunningState(null));

        // status "running" geblieben → crashed
        assertTrue(isRunningState(AgentRunState.toJson("t", "p", 1L, "running", 0, "[]")));
        // done/crashed → kein Crash-Erkennungsfall
        assertFalse(isRunningState(AgentRunState.toJson("t", "p", 1L, "done", 0, "[]")));
        assertFalse(isRunningState(AgentRunState.toJson("t", "p", 1L, "crashed", 0, "[]")));
    }

    private static boolean isRunningState(String s) {
        if (s == null || s.isEmpty()) return false;
        AgentRunState st = AgentRunState.parse(s);
        return st != null && st.isRunning();
    }
}
