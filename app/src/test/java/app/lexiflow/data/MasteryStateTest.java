package app.lexiflow.data;

import org.junit.Test;

import static app.lexiflow.data.MasteryState.Direction.FOREIGN_TO_RU;
import static app.lexiflow.data.MasteryState.Direction.RU_TO_FOREIGN;
import static app.lexiflow.data.MasteryState.EMPTY;
import static app.lexiflow.data.MasteryState.Kind.CHOICE;
import static app.lexiflow.data.MasteryState.Kind.CONTEXT_CHOICE;
import static app.lexiflow.data.MasteryState.Kind.CONTEXT_INPUT;
import static app.lexiflow.data.MasteryState.Kind.MISSING_LETTERS;
import static app.lexiflow.data.MasteryState.Kind.WRITTEN_TRANSLATION;
import static org.junit.Assert.*;

public class MasteryStateTest {
    @Test public void r04ScoringVectors() {
        // R04 test_vectors.json: choice_only, written_only, context_input, error_floor, mixed, cap.
        assertEquals(new MasteryState(12, true, false, false, 0), correct(EMPTY, CHOICE, 12));
        assertEquals(new MasteryState(12, true, false, false, 0), correct(EMPTY, WRITTEN_TRANSLATION, 6));
        assertEquals(new MasteryState(6, false, false, false, 0), correct(EMPTY, CONTEXT_INPUT, 6));
        assertEquals(EMPTY, wrong(wrong(wrong(EMPTY))));
        assertEquals(new MasteryState(4, false, false, false, 0),
                correct(wrong(correct(EMPTY, WRITTEN_TRANSLATION, 2)), CHOICE, 1));
        assertEquals(new MasteryState(12, true, false, false, 0), correct(correct(EMPTY, CHOICE, 11), WRITTEN_TRANSLATION, 1));
        assertEquals(1, EMPTY.answer(MISSING_LETTERS, RU_TO_FOREIGN, true).score());
        assertEquals(1, EMPTY.answer(CONTEXT_CHOICE, FOREIGN_TO_RU, true).score());
    }

    @Test public void r04ManualVectors() {
        // manual, undo, auto_manual_undo.
        MasteryState learning = correct(EMPTY, CHOICE, 2);
        MasteryState marked = learning.withManual(true);
        assertEquals(new MasteryState(2, false, true, false, 0), marked);
        assertTrue(marked.known());
        assertEquals(learning, correct(wrong(marked), CHOICE, 1).withManual(false));

        MasteryState warned = wrong(correct(EMPTY, WRITTEN_TRANSLATION, 6));
        assertFalse(warned.withManual(true).visibleWarning());
        assertTrue(warned.withManual(true).withManual(false).visibleWarning());
        assertEquals(warned, warned.withManual(true).withManual(false));
    }

    @Test public void r04WarningVectors() {
        // known_error, recover, recovery_reset.
        MasteryState known = correct(EMPTY, WRITTEN_TRANSLATION, 6);
        MasteryState warned = wrong(known);
        assertEquals(new MasteryState(12, true, false, true, 0), warned);
        assertEquals(known, correct(warned, CHOICE, 3));
        MasteryState recovery = correct(wrong(correct(warned, CHOICE, 2)), CHOICE, 1);
        assertEquals(new MasteryState(12, true, false, true, 1), recovery);
    }

    @Test public void rejectsInvalidStateAndWrittenDirection() {
        assertThrows(IllegalArgumentException.class, () -> new MasteryState(13, true, false, false, 0));
        assertThrows(IllegalArgumentException.class, () -> new MasteryState(12, false, false, false, 0));
        assertThrows(IllegalArgumentException.class, () -> new MasteryState(0, false, false, false, 1));
        assertThrows(IllegalArgumentException.class, () -> EMPTY.answer(WRITTEN_TRANSLATION, FOREIGN_TO_RU, true));
    }

    private static MasteryState correct(MasteryState state, MasteryState.Kind kind, int count) {
        var direction = kind == WRITTEN_TRANSLATION ? RU_TO_FOREIGN : FOREIGN_TO_RU;
        for (int i = 0; i < count; i++) state = state.answer(kind, direction, true);
        return state;
    }

    private static MasteryState wrong(MasteryState state) {
        return state.answer(CHOICE, FOREIGN_TO_RU, false);
    }
}
