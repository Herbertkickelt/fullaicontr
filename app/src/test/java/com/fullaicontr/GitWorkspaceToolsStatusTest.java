package com.fullaicontr;

import org.junit.Test;
import static org.junit.Assert.assertEquals;

public class GitWorkspaceToolsStatusTest {
    @Test public void statusListsAddedChangedAndDeletedPathsByKind() {
        PushSnapshot.Diff diff = new PushSnapshot.Diff();
        diff.added.add("new.txt");
        diff.changed.add("src/Main.java");
        diff.deleted.add("old.txt");

        assertEquals("Änderungen gegenüber dem letzten Push: 1 neu, 1 geändert, 1 gelöscht"
                        + "\n[NEU] new.txt\n[GEÄNDERT] src/Main.java\n[GELÖSCHT] old.txt",
                GitWorkspaceTools.statusText(diff));
    }

    @Test public void statusReportsNoChangesClearly() {
        assertEquals("Keine Änderungen gegenüber dem gespeicherten Push-Snapshot.",
                GitWorkspaceTools.statusText(new PushSnapshot.Diff()));
    }
}
