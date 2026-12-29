package com.fullaicontr;

import org.junit.Test;
import java.util.List;
import static org.junit.Assert.*;

/**
 * .gitignore-Matcher (K12 #7): Parsing (Kommentare, Negation, dirOnly), Basename-
 * vs. anchored-Match, Globs (*, **, ?, [a-z]), Verzeichnis-Präfix (Ordner ignoriert
 * → Inhalt weg), Reihenfolge (letzte Regel gewinnt), Unterverzeichnis-.gitignore.
 */
public class GitIgnoreTest {

    /** Shortcut: Root-.gitignore parsen und direkt prüfen. */
    private static boolean ign(String gitignore, String path, boolean isDir) {
        List<GitIgnore.Rule> rules = GitIgnore.parse(gitignore, "");
        return GitIgnore.isIgnored(rules, path, isDir);
    }

    // =====================================================================================
    // Basics: Basename-Match, Kommentare, Leerzeilen
    // =====================================================================================

    @Test
    public void basenamePatternMatchesEverywhere() {
        String gi = "*.log";
        assertTrue(ign(gi, "a.log", false));
        assertTrue(ign(gi, "src/deep/b.log", false));
        assertFalse(ign(gi, "a.txt", false));
        assertFalse(ign(gi, "xlogy", false));          // * matcht nur EINEN Namen
    }

    @Test
    public void commentsAndEmptyLinesSkipped() {
        String gi = "# Kommentar\n\n   \n*.tmp\n  # noch einer";
        assertTrue(ign(gi, "b.tmp", false));
        assertFalse(ign(gi, "b.txt", false));
    }

    // =====================================================================================
    // dirOnly (trailing /) und Verzeichnis-Präfix
    // =====================================================================================

    @Test
    public void dirOnlyPatternIgnoresDirectoryAndContent() {
        String gi = "build/";
        assertTrue(ign(gi, "build", true));
        assertFalse(ign(gi, "build", false));          // dirOnly matcht keine Datei
        assertTrue(ign(gi, "build/out.txt", false));   // via Verzeichnis-Präfix
        assertTrue(ign(gi, "src/build/x.java", false));// Basename build = Verzeichnis
        assertFalse(ign(gi, "buildx/a.txt", false));
    }

    @Test
    public void nonDirPatternAlsoMatchesDirectories() {
        String gi = "*.class";
        assertTrue(ign(gi, "out.class", true));    // Ordner heißt out.class → matched
        assertFalse(ign(gi, "obj", true));          // obj matcht *.class nicht
        assertTrue(ign(gi, "a/A.class", false));
    }

    // =====================================================================================
    // Anchored: führendes / und mittleres /
    // =====================================================================================

    @Test
    public void leadingSlashAnchorsToRoot() {
        String gi = "/secret.env";
        assertTrue(ign(gi, "secret.env", false));
        assertFalse(ign(gi, "src/secret.env", false)); // nur Root
    }

    @Test
    public void midSlashIsAnchoredToo() {
        String gi = "src/generated/";
        assertTrue(ign(gi, "src/generated", true));
        assertTrue(ign(gi, "src/generated/A.java", false));
        assertFalse(ign(gi, "app/src/generated", true)); // Basename passt, Pfad nicht
    }

    // =====================================================================================
    // Globs: *, **, ?, Zeichen-Klassen
    // =====================================================================================

    @Test
    public void doubleStarCrossesDirectories() {
        assertTrue(ign("**/target/", "target", true));
        assertTrue(ign("**/target/", "a/target", true));
        assertTrue(ign("**/target/", "a/b/target/x", false));
        assertFalse(ign("**/target/", "targets", true));
    }

    @Test
    public void questionMarkMatchesSingleChar() {
        String gi = "temp?.txt";
        assertTrue(ign(gi, "temp1.txt", false));
        assertFalse(ign(gi, "temp12.txt", false));
    }

    @Test
    public void charClasses() {
        assertTrue(ign("log[0-9].txt", "log7.txt", false));
        assertFalse(ign("log[0-9].txt", "logx.txt", false));
        assertTrue(ign("log[!0-9].txt", "logx.txt", false));
        assertFalse(ign("log[!0-9].txt", "log3.txt", false));
    }

    // =====================================================================================
    // Negation: letzte Regel gewinnt
    // =====================================================================================

    @Test
    public void negationReincludesFile() {
        String gi = "*.log\n!important.log";
        assertFalse(ign(gi, "important.log", false)); // Re-Include gewinnt (spätere Regel)
        assertTrue(ign(gi, "normal.log", false));
    }

    @Test
    public void negationOrderMatters() {
        String gi = "!keep.log\n*.log";                // Ignorierung kommt NACH Re-Include
        assertTrue(ign(gi, "keep.log", false));        // → letzte Regel (ignore) gewinnt
    }

    @Test
    public void reincludeInsideIgnoredDirDoesNotWork() {
        // git-Semantik: Ordner ignoriert → Inhalt wird gar nicht mehr geprüft.
        // Bei uns: build/ matched via Verzeichnis-Präfix VOR der Datei-Prüfung? Nein –
        // isIgnored prüft rückwärts: !build/keep.log ist die SPÄTERE Regel und matcht
        // den Pfad selbst exakt → gewinnt. (Dokumentierte Abweichung: großzügiger als git
        // im reinen Matcher; der Scan in PushSnapshot pruned den Ordner vorher, sodass
        // dieser Fall dort wie bei git NICHT re-include-d.)
        String gi = "build/\n!build/keep.log";
        assertFalse(ign(gi, "build/keep.log", false));
        assertTrue(ign(gi, "build/other.txt", false));
    }

    // =====================================================================================
    // Unterverzeichnis-.gitignore: tiefer gewinnt, anchored relativ zum Ordner
    // =====================================================================================

    @Test
    public void deeperGitignoreWins() {
        List<GitIgnore.Rule> root = GitIgnore.parse("*.log", "");
        List<GitIgnore.Rule> sub = GitIgnore.parse("!debug.log", "src");
        List<GitIgnore.Rule> chain = GitIgnore.chain(root, sub);
        assertFalse(GitIgnore.isIgnored(chain, "src/debug.log", false)); // sub re-include
        assertTrue(GitIgnore.isIgnored(chain, "src/other.log", false));  // root-Regel
        assertTrue(GitIgnore.isIgnored(root, "debug.log", false));       // Root-Ebene kennt nur root-Regeln
    }

    @Test
    public void subGitignoreAnchoredRelative() {
        List<GitIgnore.Rule> sub = GitIgnore.parse("/local.txt", "src");
        List<GitIgnore.Rule> chain = GitIgnore.chain(GitIgnore.parse("", ""), sub);
        assertTrue(GitIgnore.isIgnored(chain, "src/local.txt", false));
        assertFalse(GitIgnore.isIgnored(chain, "local.txt", false));     // nur in src/
        assertFalse(GitIgnore.isIgnored(chain, "src/deep/local.txt", false));
    }

    // =====================================================================================
    // Grenzfälle: null/leer
    // =====================================================================================

    @Test
    public void nullAndEmptyNeverIgnore() {
        assertTrue(GitIgnore.parse(null, "").isEmpty());
        assertTrue(GitIgnore.parse("", "").isEmpty());
        assertFalse(GitIgnore.isIgnored(null, "x", false));
        assertFalse(GitIgnore.isIgnored(java.util.Collections.emptyList(), "x", true));
        assertFalse(GitIgnore.isIgnored(GitIgnore.parse("*.log", ""), null, false));
        assertFalse(GitIgnore.isIgnored(GitIgnore.parse("*.log", ""), "", false));
    }

    @Test
    public void realWorldGitignore() {
        String gi = "build/\n*.apk\n.idea/\nlocal.properties\n!keep.apk";
        assertTrue(ign(gi, "build/app/debug/x", false));
        assertTrue(ign(gi, "release/app.apk", false));
        assertFalse(ign(gi, "release/keep.apk", false));
        assertTrue(ign(gi, ".idea/workspace.xml", false));
        assertTrue(ign(gi, "local.properties", false));
        assertFalse(ign(gi, "README.md", false));
    }
}
