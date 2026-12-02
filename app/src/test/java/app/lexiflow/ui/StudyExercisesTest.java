package app.lexiflow.ui;

import app.lexiflow.data.MasteryState.Direction;
import app.lexiflow.data.MasteryState.Kind;
import app.lexiflow.data.StudyJournal;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import org.junit.Test;

import static org.junit.Assert.*;

public class StudyExercisesTest {
    private final Random random = new Random(42);
    private final QuizSession.Word word = new QuizSession.Word(1,1,100,1,"book","en");

    @Test public void freeUsesAllTypesAndPremiumRequiresAnEnabledCategory() {
        var free = new StudySettings(false,30,0);
        assertEquals(20,free.limit());
        for (Kind kind : Kind.values()) assertTrue(free.includes(kind));
        var context = new StudySettings(true,10,StudySettings.Category.CONTEXT.bit());
        assertTrue(context.includes(Kind.CONTEXT_CHOICE));
        assertTrue(context.includes(Kind.CONTEXT_INPUT));
        assertFalse(context.includes(Kind.CHOICE));
        assertThrows(IllegalArgumentException.class,() -> new StudySettings(true,20,0));
        assertThrows(IllegalArgumentException.class,() -> new StudySettings(true,15,StudySettings.ALL));
    }

    @Test public void strictInputKeepsDiacriticsAndInternalPunctuation() {
        assertEquals("café",StudyJournal.normalizedAnswer("  CAFE\u0301  ",Direction.RU_TO_FOREIGN));
        assertNotEquals("café",StudyJournal.normalizedAnswer("cafe",Direction.RU_TO_FOREIGN));
        assertNotEquals("strasse",StudyJournal.normalizedAnswer("Straße",Direction.NEUTRAL));
        assertEquals("two  words",StudyJournal.normalizedAnswer(" TWO  WORDS ",Direction.RU_TO_FOREIGN));
        assertNotEquals("reenter",StudyJournal.normalizedAnswer("Re-enter",Direction.RU_TO_FOREIGN));
        assertEquals("ёлка",StudyJournal.normalizedAnswer("Ёлка\u0301",Direction.FOREIGN_TO_RU));
        assertNotEquals("елка",StudyJournal.normalizedAnswer("Ёлка",Direction.FOREIGN_TO_RU));
    }

    @Test public void supportedStudyLanguagesUseForeignDirectionsAndKeepLegacyRussianDirection() {
        for (String code : List.of("en","de","fr","es","it")) {
            assertEquals(Direction.FOREIGN_TO_RU,QuizSession.choiceDirection(code,false));
            assertEquals(Direction.RU_TO_FOREIGN,QuizSession.choiceDirection(code,true));
        }
        assertEquals(Direction.RU_TO_FOREIGN,QuizSession.choiceDirection("ru",false));
        assertEquals(Direction.FOREIGN_TO_RU,QuizSession.choiceDirection("ru",true));
    }

    @Test public void masksKeepOriginalLettersAndRejectUnsupportedSpellings() {
        String masked = QuizFactory.mask("Book",random);
        assertTrue(masked.matches("B[o_k][o_k][o_k]"));
        assertEquals(1,masked.chars().filter(value -> value == '_').count());
        assertNull(QuizFactory.mask("go",random));
        assertNull(QuizFactory.mask("two words",random));
        assertNull(QuizFactory.mask("слово",random));
        assertNull(QuizFactory.mask("re-enter",random));
        assertEquals(3,QuizFactory.mask("Waterfall",random).chars().filter(value -> value == '_').count());
    }

    @Test public void reviewedInputAndContextRequireAnUnspoiledCueAndMarkedLicensedSpan() {
        var distractors = Arrays.asList("lamp","desk","door");
        var reviewed = new QuizFactory.ReviewedCue("Печатное издание","📚 Read the book.",11,15,
                "fixture attribution",distractors);
        var questions = QuizFactory.reviewedQuestions(word,"book","книга",reviewed,StudySettings.FREE,random);
        assertEquals(3,questions.size());
        assertEquals(Kind.WRITTEN_TRANSLATION,questions.get(0).kind());
        assertEquals(Direction.RU_TO_FOREIGN,questions.get(0).direction());
        assertEquals("📚 Read the ___.",questions.get(1).prompt());
        assertEquals("fixture attribution",questions.get(1).source());
        assertEquals(Direction.NEUTRAL,questions.get(1).direction());
        assertEquals(4,questions.get(2).options().size());

        var contextOnly = new StudySettings(true,10,StudySettings.Category.CONTEXT.bit());
        var incomplete = new QuizFactory.ReviewedCue("Печатное издание","Read the book.",9,13,"",distractors);
        var partial = new QuizFactory.ReviewedCue("Печатное издание","A notebook.",6,10,"fixture attribution",distractors);
        var leaks = new QuizFactory.ReviewedCue("Answer: book","Read the book.",9,13,"fixture attribution",distractors);
        for (var rejected : Arrays.asList(incomplete,partial,leaks,null)) {
            assertTrue(QuizFactory.reviewedQuestions(word,"book","книга",rejected,contextOnly,random).isEmpty());
        }
    }

    @Test public void queueUsesOnlyAvailableQuestionsAndRetryGetsANewIdWithinTheCap() {
        assertTrue(QuizFactory.interleave(Collections.emptyList(),20,random).isEmpty());
        var first = new QuizSession.Question(word,false,"B_ok","Book",Collections.emptyList(),
                false,null,Kind.MISSING_LETTERS,"книга","");
        var second = new QuizSession.Question(word,true,"книга","book",List.of("book","lamp","desk","door"),false);
        var quiz = new QuizSession(2,QuizFactory.interleave(List.of(List.of(first),List.of(second)),2,random));
        assertEquals(first,quiz.question());
        assertTrue(quiz.applyAnswer(-1,"Bok",false,false,random));
        assertFalse(quiz.applyAnswer(-1,"Book",true,false,random));
        assertTrue(quiz.advance());
        assertTrue(quiz.question().retry());
        assertNotEquals(first.id(),quiz.question().id());
        assertEquals(2,quiz.total());
        assertTrue(quiz.applyAnswer(-1,"Book",true,false,random));
        assertTrue(quiz.advance());
        assertTrue(quiz.finished());
        assertEquals(1,quiz.grades().get(0).rating());
    }
}
