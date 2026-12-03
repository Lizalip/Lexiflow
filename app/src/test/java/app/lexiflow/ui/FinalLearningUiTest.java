package app.lexiflow.ui;

import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public class FinalLearningUiTest {
    @Test public void composesAccentsAndPreservesVisibleLetters() {
        assertEquals("école",MissingLetters.answer("_c_le",List.of("e\u0301","o")));
        assertEquals("Straße",MissingLetters.answer("Stra_e",List.of("ß")));
        assertEquals("",MissingLetters.answer("déj_",List.of("")));
        assertEquals("",MissingLetters.answer("déj_",List.of("ab")));
        assertEquals("",MissingLetters.answer("déj_",List.of("4")));
    }

    @Test public void passiveCardsCanFlipRepeatAndFinish() {
        var first = new FlashcardDeck.Card("Woche","неделя","de");
        var second = new FlashcardDeck.Card("giorno","день","it");
        var deck = new FlashcardDeck(List.of(first,second));
        deck.flip();
        assertTrue(deck.revealed());
        deck.advance(true);
        assertFalse(deck.revealed());
        assertEquals(second,deck.current());
        deck.advance(false);
        assertEquals(first,deck.current());
        deck.advance(false);
        assertNull(deck.current());
    }

    @Test public void restoresInvalidAndUnavailableSettings() {
        assertEquals(new StudySettings(true,20,StudySettings.ALL),StudySettings.restorePremium(999,0,true));
        assertEquals(new StudySettings(true,30,StudySettings.BASE_TYPES),
                StudySettings.restorePremium(30,StudySettings.Category.CONTEXT.bit(),true));
        assertEquals(new StudySettings(true,10,StudySettings.Category.CHOICE.bit()),
                StudySettings.restorePremium(10,StudySettings.Category.CHOICE.bit() | 32,true));
    }
}
