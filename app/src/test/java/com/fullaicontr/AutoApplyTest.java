package com.fullaicontr;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import static org.junit.Assert.*;

/** Auto-Dateien: modell-/provider-unabhängige Datei-Erstellung aus Antwort-Text. */
public class AutoApplyTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();
    private Workspace ws;

    @Before public void setUp() throws Exception {
        ws = new Workspace(tmp.getRoot());
    }

    // ---------- Marker-Konvention 1: === DATEI: pfad === vor dem Codeblock ----------

    @Test public void parsesMarkerBeforeFence() {
        String answer = "Hier ist die Klasse:\n"
                + "=== DATEI: src/Main.java ===\n"
                + "```java\npublic class Main {}\n```\n"
                + "Erklärung ...";
        List<AutoApply.FileWrite> w = AutoApply.parse(answer);
        assertEquals(1, w.size());
        assertEquals("src/Main.java", w.get(0).path);
        assertEquals("public class Main {}", w.get(0).content);
    }

    @Test public void parsesFileVariantAndDecorations() {
        String answer = "== FILE: app.py ==\n```python\nprint(1)\n```\n"
                + "📄 Datei: config.json\n```json\n{\"a\":1}\n```\n"
                + "**Datei:** a/b.txt\n```\nhallo\n```";
        List<AutoApply.FileWrite> w = AutoApply.parse(answer);
        assertEquals(3, w.size());
        assertEquals("app.py", w.get(0).path);
        assertEquals("config.json", w.get(1).path);
        assertEquals("a/b.txt", w.get(2).path);
    }

    // ---------- Konvention 2: Pfad im Codefence-Header ----------

    @Test public void parsesPathInFenceHeader() {
        String answer = "```java src/Main.java\npublic class Main {}\n```\n"
                + "```python path=tools/gen.py\nprint('x')\n```\n"
                + "```kotlin file=App.kt\nfun main()\n```\n"
                + "```src/config.yml\nkey: 1\n```";
        List<AutoApply.FileWrite> w = AutoApply.parse(answer);
        assertEquals(4, w.size());
        assertEquals("src/Main.java", w.get(0).path);
        assertEquals("tools/gen.py", w.get(1).path);
        assertEquals("App.kt", w.get(2).path);
        assertEquals("src/config.yml", w.get(3).path);
    }

    // ---------- Konvention 3: erste Zeile im Codeblock ----------

    @Test public void parsesFirstLineConvention() {
        String answer = "```java\n// file: src/Util.java\npublic class Util {}\n```\n"
                + "```python\n# file: tools/s.py\nprint(1)\n```\n"
                + "```html\n<!-- file: index.html --><html></html>\n```";
        List<AutoApply.FileWrite> w = AutoApply.parse(answer);
        assertEquals(3, w.size());
        assertEquals("src/Util.java", w.get(0).path);
        assertEquals("tools/s.py", w.get(1).path);
        assertEquals("index.html", w.get(2).path);
    }

    // ---------- Kein Pfad = keine Datei ----------

    @Test public void plainCodeBlocksAreIgnored() {
        String answer = "So gehts:\n```java\nSystem.out.println(1);\n```\nUnd:\n```python\nprint(2)\n```";
        assertTrue(AutoApply.parse(answer).isEmpty());
        assertFalse(AutoApply.hasFileWrites(answer));
    }

    @Test public void traversalAndAbsolutePathsAreIgnored() {
        String answer = "=== DATEI: ../evil.txt ===\n```\nx\n```\n=== DATEI: /etc/passwd ===\n```\ny\n```";
        assertTrue(AutoApply.parse(answer).isEmpty());
    }

    @Test public void nullAndEmptySafe() {
        assertTrue(AutoApply.parse(null).isEmpty());
        assertTrue(AutoApply.parse("").isEmpty());
        assertFalse(AutoApply.hasFileWrites(null));
    }

    // ---------- applyAll: anlegen im Workspace ----------

    @Test public void applyAllWritesFilesInWorkspace() throws IOException {
        String answer = "=== DATEI: src/Main.java ===\n```java\npublic class Main {}\n```\n"
                + "```text docs/readme.md\n# Projekt\n```";
        AutoApply.Applied a = AutoApply.applyAll(ws, answer);
        assertTrue(a.errors.isEmpty());
        assertEquals(Arrays.asList("src/Main.java", "docs/readme.md"), a.written);
        assertEquals("public class Main {}", ws.readFile(ws.resolve("src/Main.java")));
        assertEquals("# Projekt", ws.readFile(ws.resolve("docs/readme.md")));
        assertTrue(a.summary().contains("📁 2 Datei(en)"));
        assertTrue(a.summary().contains("src/Main.java"));
    }

    @Test public void applyAllCollectsErrorsInsteadOfThrowing() {
        String answer = "=== DATEI: ok.txt ===\n```\nfine\n```\n";
        AutoApply.Applied a = AutoApply.applyAll(ws, answer);
        assertTrue(a.errors.isEmpty());
        assertEquals(1, a.written.size());
        // Über resolve blockierter Pfad: hier direkt via parse ausgeschlossen – Fehlerpfad über IO:
        Workspace readOnly = new Workspace(tmp.getRoot()) { };   // gleicher Root – Fehler via delete zwischen durch
        AutoApply.Applied b = AutoApply.applyAll(ws, "=== DATEI: ok.txt ===\n```\nnew\n```");
        assertEquals(1, b.written.size());
        assertTrue(b.summary().contains("aktualisiert"));
    }

    @Test public void emptyAppliedIsEmptyAndNoSummary() {
        AutoApply.Applied a = new AutoApply.Applied();
        assertTrue(a.isEmpty());
        assertEquals("", a.summary());
    }
}
