package app.lexiflow.ui;

import app.lexiflow.data.StudyJournal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public class LearningStatisticsTest {
    private final LocalDate today = LocalDate.of(2026,11,29);

    @Test public void emptyJournalHasThirtyEmptyDaysAndZeroStreaks() {
        var stats = LearningStatistics.summarize(0,0,List.of(),today);
        assertEquals(0,stats.completed());
        assertEquals(0,stats.currentStreak());
        assertEquals(0,stats.bestStreak());
        assertEquals(30,stats.month().size());
        assertEquals(today.minusDays(29),stats.month().get(0).date());
        assertEquals(today,stats.month().get(29).date());
    }

    @Test public void yesterdayKeepsTheStreakAndOldHistoryCanSetTheRecord() {
        var journal = List.of(day(today.minusDays(41),2),day(today.minusDays(40),1),day(today.minusDays(39),1),
                day(today.minusDays(2),3),day(today.minusDays(1),2),day(today.minusDays(1),1));
        var stats = LearningStatistics.summarize(5,4,journal,today);
        assertEquals(5,stats.known());
        assertEquals(4,stats.learning());
        assertEquals(10,stats.completed());
        assertEquals(2,stats.currentStreak());
        assertEquals(3,stats.bestStreak());
        assertEquals(3,stats.month().get(28).answers());
    }

    @Test public void gapsAndFutureLocalDatesDoNotExtendStreaks() {
        var rows = List.of(day(today.minusDays(2),1),day(today.plusDays(1),2));
        var stats = LearningStatistics.summarize(0,0,rows,today);
        assertEquals(0,stats.currentStreak());
        assertEquals(1,stats.bestStreak());
        assertEquals(3,stats.completed());
        assertEquals(0,stats.month().get(29).answers());
        assertEquals(2,LearningStatistics.summarize(0,0,List.of(day(today.minusDays(1),2),day(today,1)),today).currentStreak());
    }

    @Test public void calendarUsesWholeHistoricalMonthsAndMergesLocalDates() {
        var leapDay = LocalDate.of(2024,2,29);
        var stats = LearningStatistics.summarize(0,0,List.of(
                day(leapDay,4),day(leapDay,6),day(today.plusDays(1),5)),today);
        var february = stats.calendar(YearMonth.of(2024,2));
        assertEquals(29,february.size());
        assertEquals(10,february.get(28).answers());
        assertEquals(leapDay,february.get(28).date());
        assertEquals(31,stats.calendar(YearMonth.of(2025,12)).size());
        assertEquals(0,stats.calendar(YearMonth.of(2026,11)).get(29).answers());
    }

    @Test public void activityIntensityChangesOnlyAtDocumentedBoundaries() {
        for (int[] example : new int[][] {{0,0},{1,1},{3,1},{4,2},{9,2},{10,3},{19,3},{20,4}}) {
            assertEquals(example[1],LearningStatistics.intensity(example[0]));
        }
    }

    private static StudyJournal.ActivityDay day(LocalDate date,int count) {
        var row = new StudyJournal.ActivityDay();
        row.localDay = date.toString();
        row.answers = count;
        return row;
    }
}
