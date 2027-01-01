package com.fullaicontr;

import org.junit.Test;
import java.util.List;
import static org.junit.Assert.*;

public class TestRunHistoryTest {
    @Test
    public void historyRecordsLatestFirstAndClampsEntries() throws Exception {
        String json = "";
        json = TestRunHistory.record(json, "DemoTest", true, 100, 5, 0);
        json = TestRunHistory.record(json, "broken*", false, 200, 3, 2);
        TestRunHistory.Entry latest = TestRunHistory.latest(json);
        assertEquals("broken*", latest.filter);
        assertFalse(latest.successful);
        assertEquals(200, latest.timestamp);
        assertEquals(3, latest.total);
        assertEquals(2, latest.failed);

        for (int i = 0; i < 15; i++)
            json = TestRunHistory.record(json, "filter-" + i, i % 2 == 0, i, 1, 0);
        assertEquals(10, TestRunHistory.parse(json).size());
    }

    @Test
    public void malformedHistoryReturnsEmptyAndOversizedFiltersAreIgnored() throws Exception {
        assertTrue(TestRunHistory.entries("{bad").isEmpty());
        char[] chars = new char[161];
        java.util.Arrays.fill(chars, 'x');
        String json = "[{\"filter\":\"" + new String(chars)
                + "\",\"successful\":true,\"timestamp\":1,\"total\":1,\"failed\":0}]";
        assertTrue(TestRunHistory.parse(json).isEmpty());
    }
}
