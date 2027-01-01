package com.fullaicontr;

import org.junit.Test;
import java.util.Arrays;
import static org.junit.Assert.assertEquals;

public class LocalActivityLogTest {
    @Test public void retainsOnlyTheNewestEntries() {
        assertEquals(Arrays.asList("c", "d"),
                LocalActivityLog.keepLast(Arrays.asList("a", "b", "c", "d"), 2));
    }

    @Test public void handlesEmptyInputAndNonPositiveLimits() {
        assertEquals(Arrays.asList(), LocalActivityLog.keepLast(null, 10));
        assertEquals(Arrays.asList(), LocalActivityLog.keepLast(Arrays.asList("a"), 0));
    }
}
