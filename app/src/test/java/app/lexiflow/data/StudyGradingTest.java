package app.lexiflow.data;

import java.util.Arrays;
import org.junit.Test;

import static app.lexiflow.data.MasteryState.Direction.FOREIGN_TO_RU;
import static app.lexiflow.data.MasteryState.Direction.RU_TO_FOREIGN;
import static org.junit.Assert.*;

public class StudyGradingTest {
    @Test public void groupsBySavedSenseAndUsesBothDirectionsForTheHighestRating() {
        var grades = StudyJournal.grades(Arrays.asList(
                answer(7,11,FOREIGN_TO_RU,true), answer(8,12,FOREIGN_TO_RU,true),
                answer(7,11,RU_TO_FOREIGN,true), answer(8,12,RU_TO_FOREIGN,false),
                answer(9,13,RU_TO_FOREIGN,true)
        ));
        assertEquals(3,grades.size());
        assertEquals(new PersonalDatabase.Library.QuizGrade(11,7,100,5,2),grades.get(0));
        assertEquals(new PersonalDatabase.Library.QuizGrade(12,8,100,5,0),grades.get(1));
        assertEquals(new PersonalDatabase.Library.QuizGrade(13,9,100,5,1),grades.get(2));
    }

    @Test public void aSuccessfulRetryWithAnEarlierErrorUsesRatingOne() {
        var grades = StudyJournal.grades(Arrays.asList(
                answer(7,11,FOREIGN_TO_RU,false), answer(7,11,RU_TO_FOREIGN,true)
        ));
        assertEquals(1,grades.get(0).rating());
    }

    @Test public void aNeutralExerciseDoesNotCountAsTheOtherTranslationDirection() {
        var grades = StudyJournal.grades(Arrays.asList(
                answer(7,11,FOREIGN_TO_RU,true), answer(7,11,MasteryState.Direction.NEUTRAL,true)
        ));
        assertEquals(1,grades.get(0).rating());
    }

    private static StudyJournal.ScheduledAnswer answer(long saved,long card,MasteryState.Direction direction,
                                                        boolean correct) {
        var row = new StudyJournal.ScheduledAnswer();
        row.savedId = saved;
        row.cardId = card;
        row.expectedDue = 100;
        row.intervalDays = 5;
        row.direction = direction.name();
        row.correct = correct;
        return row;
    }
}
