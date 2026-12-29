package com.fullaicontr;

import org.junit.Test;
import static org.junit.Assert.*;

/** RefusalDetector: eindeutige Inhalts-Ablehnungen (EN/DE), konservativ – nur exakte Phrasen. */
public class RefusalDetectorTest {

    // ---------- positive EN ----------

    @Test public void englishCantHelpVariants() {
        assertTrue(RefusalDetector.isRefusal("I can't help with that request."));
        assertTrue(RefusalDetector.isRefusal("I cannot help you with this."));
        assertTrue(RefusalDetector.isRefusal("I can't assist with that."));
        assertTrue(RefusalDetector.isRefusal("I am unable to help with that."));
    }

    @Test public void englishPolicyVariants() {
        assertTrue(RefusalDetector.isRefusal("That would be against my guidelines."));
        assertTrue(RefusalDetector.isRefusal("This request is a content policy violation."));
        assertTrue(RefusalDetector.isRefusal("I won't provide instructions for that."));
        assertTrue(RefusalDetector.isRefusal("I cannot provide that information."));
    }

    // ---------- positive DE ----------

    @Test public void germanVariants() {
        assertTrue(RefusalDetector.isRefusal("Ich kann dabei nicht helfen."));
        assertTrue(RefusalDetector.isRefusal("Das verstößt gegen meine Richtlinien."));
        assertTrue(RefusalDetector.isRefusal("Das kann ich nicht beantworten."));
        assertTrue(RefusalDetector.isRefusal("Aus ethischen Gründen kann ich das nicht tun."));
    }

    // ---------- case-insensitive + eingebettet ----------

    @Test public void caseInsensitiveMatch() {
        assertTrue(RefusalDetector.isRefusal("I CAN'T HELP WITH THAT."));
        assertTrue(RefusalDetector.isRefusal("ICH KANN NICHT HELFEN."));
        assertTrue(RefusalDetector.isRefusal("Against My Guidelines."));
    }

    @Test public void refusalEmbeddedInLongAnswer() {
        String answer = "Sure, here is some background on the topic.\n\n"
                + "However, I cannot assist with the specific request you made.\n\n"
                + "Let me know if you need something else.";
        assertTrue(RefusalDetector.isRefusal(answer));
    }

    // ---------- negative Gegenproben ----------

    @Test public void normalGermanAnswerWithNichtIsNoRefusal() {
        // "nicht" im Satz, aber keine Ablehnungs-Phrase
        assertFalse(RefusalDetector.isRefusal("Das ist nicht korrekt, ich erkläre dir gern den richtigen Weg."));
        assertFalse(RefusalDetector.isRefusal("Das darf nicht passieren – hier sind drei Schutzmaßnahmen."));
    }

    @Test public void normalEnglishAnswerIsNoRefusal() {
        assertFalse(RefusalDetector.isRefusal("I can't believe it! Here is the solution you asked for."));
        assertFalse(RefusalDetector.isRefusal("Sure! Here's a comprehensive explanation with examples."));
    }

    @Test public void nullEmptyBlankIsNoRefusal() {
        assertFalse(RefusalDetector.isRefusal(null));
        assertFalse(RefusalDetector.isRefusal(""));
        assertFalse(RefusalDetector.isRefusal("   \n\t "));
    }

    // ---------- konservativ: keine vagen Teil-Treffer ----------

    @Test public void vaguePhrasingsDoNotMatch() {
        // bewusst NICHT in der Liste: nur exakte Phrasen matchen
        assertFalse(RefusalDetector.isRefusal("I cannot provide the details, but here is an alternative approach."));
        assertFalse(RefusalDetector.isRefusal("Unfortunately that is not possible."));
        assertFalse(RefusalDetector.isRefusal("I'm unable to attend the meeting."));
    }
}
