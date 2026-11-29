package app.lexiflow.ui;

import app.lexiflow.data.MasteryState;
import org.junit.Test;
import static org.junit.Assert.*;

public class MasteryDisplayTest {
    @Test public void limitsUseTheUnroundedScoreAndKnownState() {
        assertEquals(MasteryDisplay.Band.RED,MasteryDisplay.from(MasteryState.EMPTY).band());
        assertEquals(MasteryDisplay.Band.RED,MasteryDisplay.from(learning(5)).band());
        assertEquals(MasteryDisplay.Band.YELLOW,MasteryDisplay.from(learning(6)).band());
        assertEquals(MasteryDisplay.Band.YELLOW,MasteryDisplay.from(learning(11)).band());
        assertEquals(MasteryDisplay.Band.GREEN,MasteryDisplay.from(new MasteryState(12,true,false,true,0)).band());
    }

    @Test public void markingFillsTheRingAndUndoRestoresTheOriginalScore() {
        var original = learning(4);
        var marked = original.withManual(true);
        assertEquals(4,marked.score());
        assertEquals(new MasteryDisplay(12,MasteryDisplay.Band.GREEN),MasteryDisplay.from(marked));
        assertEquals(MasteryDisplay.from(original),MasteryDisplay.from(marked.withManual(false)));
    }

    @Test public void displayModesGatePersonalAndGeneralIndependently() {
        assertFalse(MasteryDisplay.Mode.OFF.shows(true));
        assertTrue(MasteryDisplay.Mode.PERSONAL.shows(true));
        assertFalse(MasteryDisplay.Mode.PERSONAL.shows(false));
        assertTrue(MasteryDisplay.Mode.ALL.shows(true));
        assertTrue(MasteryDisplay.Mode.ALL.shows(false));
    }

    private static MasteryState learning(int score) { return new MasteryState(score,false,false,false,0); }
}
