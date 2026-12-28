package com.fullaicontr;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import static org.junit.Assert.*;

/** #16: Auto-Loeschen des Chatverlaufs (reine JSON-Logik, deshalb statisch und testbar). */
public class PrefsTest {

    private static final long DAY = 24L * 60 * 60 * 1000;

    private static JSONObject msg(int ageDays) throws Exception {
        return new JSONObject().put("type", 0).put("text", "x").put("timestamp", System.currentTimeMillis() - ageDays * DAY);
    }

    @Test public void keepsOnlyRecentEntries() throws Exception {
        JSONArray arr = new JSONArray().put(msg(0)).put(msg(2)).put(msg(10)).put(msg(30));
        JSONArray out = Prefs.filterHistoryByAge(arr, 5);
        assertEquals(2, out.length());
        assertEquals("x", out.getJSONObject(0).getString("text"));
    }

    @Test public void zeroDaysDisablesFiltering() throws Exception {
        JSONArray arr = new JSONArray().put(msg(400));
        assertSame(arr, Prefs.filterHistoryByAge(arr, 0));
        assertSame(arr, Prefs.filterHistoryByAge(arr, -3));
    }

    @Test public void missingTimestampCountsAsNow() throws Exception {
        JSONArray arr = new JSONArray().put(new JSONObject().put("text", "alt ohne zeitstempel"));
        assertEquals(1, Prefs.filterHistoryByAge(arr, 1).length());
    }

    @Test public void nonObjectsAreDropped() throws Exception {
        JSONArray arr = new JSONArray().put("kein objekt").put(42).put(msg(0));
        assertEquals(1, Prefs.filterHistoryByAge(arr, 1).length());
    }

    @Test public void boundaryIsInclusive() throws Exception {
        long cutoff = System.currentTimeMillis() - 5 * DAY;
        JSONArray arr = new JSONArray().put(new JSONObject().put("timestamp", cutoff + 1000))
                                      .put(new JSONObject().put("timestamp", cutoff - 1000));
        assertEquals(1, Prefs.filterHistoryByAge(arr, 5).length());
    }
}
