package com.fullaicontr;

import com.fullaicontr.tools.ToolResult;
import org.junit.Test;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import static org.junit.Assert.*;

/**
 * Secret-Redaction (K13 #6): API-Keys/GitHub-Token dürfen NIE in Tool-Outputs, Diffs oder
 * Chat-Antworten landen. SecretRedactor.redact ersetzt jeden Secret durch eine Maske –
 * längste zuerst (überlappende Keys), Mindestlänge schützt vor Fehltreffern.
 */
public class SecretRedactorTest {

    private static final String KEY = "sk-abcd1234efgh5678";

    // =====================================================================================
    // redact: Ersetzen, Mehrfach-Vorkommen, null/leer
    // =====================================================================================

    @Test
    public void redactsAllOccurrences() {
        String in = "Key: " + KEY + " und nochmal " + KEY + "!";
        String out = SecretRedactor.redact(in, Arrays.asList(KEY));
        assertEquals("Key: " + SecretRedactor.MASK + " und nochmal " + SecretRedactor.MASK + "!", out);
        assertFalse(out.contains(KEY));
    }

    @Test
    public void longestFirstAvoidsPartialOverlap() {
        // "sk-long-key-full" enthält "sk-long-key" – der LANGE muss zuerst ersetzt werden
        String long1 = "sk-long-key-full";
        String short1 = "sk-long-key";
        String out = SecretRedactor.redact("Hier: " + long1, Arrays.asList(short1, long1));
        assertFalse(out.contains(short1));
        assertFalse(out.contains(long1));
        assertTrue(out.contains(SecretRedactor.MASK));
    }

    @Test
    public void shortSecretsIgnored() {
        // < MIN_SECRET_LEN (8): keine Ersetzung (Schutz vor Zufalls-Treffern wie "Projekt")
        assertEquals("kurz", SecretRedactor.redact("kurz", Arrays.asList("kurz", "1234567")));
        assertEquals("abc", SecretRedactor.redact("abc", null));
    }

    @Test
    public void nullAndEmptySafe() {
        assertNull(SecretRedactor.redact(null, Arrays.asList(KEY)));
        assertEquals("", SecretRedactor.redact("", Arrays.asList(KEY)));
        assertEquals("kein Secret", SecretRedactor.redact("kein Secret", new ArrayList<String>()));
        assertEquals("text", SecretRedactor.redact("text", null));
        assertEquals("text", SecretRedactor.redact("text", Arrays.asList(null, "  ")));
    }

    @Test
    public void notContainedTextUnchanged() {
        String in = "völlig harmloser Text";
        assertSame(in, SecretRedactor.redact(in, Arrays.asList(KEY)));
    }

    // =====================================================================================
    // secrets(prefs): null-safe, leer ohne Prefs
    // =====================================================================================

    @Test
    public void secretsNullPrefsGivesEmptyList() {
        assertTrue(SecretRedactor.secrets(null).isEmpty());
    }

    // =====================================================================================
    // apply: ToolResult (output + diff), unverändert ohne Secrets
    // =====================================================================================

    @Test
    public void applyRedactsOutputAndDiff() {
        ToolResult r = new ToolResult(true, "Datei gelesen:\n1→ key=" + KEY, "@@ -1 +1 @@\n-key=alt\n+key=" + KEY);
        ToolResult out = SecretRedactor.apply(r, Arrays.asList(KEY));
        assertTrue(out.success);
        assertFalse(out.output.contains(KEY));
        assertTrue(out.output.contains(SecretRedactor.MASK));
        assertFalse(out.diff.contains(KEY));
        assertTrue(out.diff.contains(SecretRedactor.MASK));
    }

    @Test
    public void applyKeepsDiffNull() {
        ToolResult r = ToolResult.ok("ok");
        ToolResult out = SecretRedactor.apply(r, Arrays.asList(KEY));
        assertNull(out.diff);
        assertEquals("ok", out.output);
    }

    @Test
    public void applyNullResultOrEmptySecretsUnchanged() {
        assertNull(SecretRedactor.apply(null, Arrays.asList(KEY)));
        ToolResult r = ToolResult.ok("hallöchen");
        assertSame(r, SecretRedactor.apply(r, new ArrayList<String>()));
        assertSame(r, SecretRedactor.apply(r, (java.util.Collection<String>) null));
    }
}
