package com.fullaicontr;

import org.junit.Test;
import java.util.Map;
import static org.junit.Assert.*;

public class RunEnvironmentTest {
    @Test
    public void parsesAssignmentsWithoutLosingEqualsInValues() {
        Map<String, String> env = RunEnvironment.parseLines(
                "MODE=dev\r\nTOKEN=part=two\r\nEMPTY=\r\n");
        assertEquals(3, env.size());
        assertEquals("dev", env.get("MODE"));
        assertEquals("part=two", env.get("TOKEN"));
        assertEquals("", env.get("EMPTY"));
    }

    @Test
    public void rejectsMalformedDuplicateAndOversizedVariables() {
        assertInvalid("=missing-name");
        assertInvalid("BAD-NAME=value");
        assertInvalid("DUP=one\nDUP=two");
        assertInvalid("VALUE=" + repeat('x', 4097));
        assertInvalid(repeat("V", 33, "=x\n"));
        assertInvalid(repeat('x', 16 * 1024 + 1));
        assertInvalid("VALUE=has\ttab");
    }

    private static void assertInvalid(String input) {
        try {
            RunEnvironment.parseLines(input);
            fail("invalid environment input must be rejected");
        } catch (IllegalArgumentException expected) {
            assertFalse(expected.getMessage().isEmpty());
        }
    }

    private static String repeat(char value, int count) {
        char[] chars = new char[count];
        java.util.Arrays.fill(chars, value);
        return new String(chars);
    }

    private static String repeat(String value, int count, String suffix) {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < count; i++) text.append(value).append(i).append(suffix);
        return text.toString();
    }
}
