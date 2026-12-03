package app.lexiflow.ui;

import app.lexiflow.data.StudyJournal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

record LearningStatistics(int known, int learning, int completed, int currentStreak, int bestStreak,
                          List<Day> month,Map<LocalDate,Integer> activity) {
    record Day(LocalDate date,int answers) {}

    static LearningStatistics summarize(int known,int learning,List<StudyJournal.ActivityDay> journal,LocalDate today) {
        var days = new TreeMap<LocalDate,Integer>();
        int total = 0;
        for (var row : journal) {
            total += row.answers;
            LocalDate date = LocalDate.parse(row.localDay);
            if (row.answers > 0 && !date.isAfter(today)) days.merge(date,row.answers,Integer::sum);
        }
        int run = 0;
        int best = 0;
        LocalDate previous = null;
        for (var day : days.entrySet()) {
            run = day.getKey().minusDays(1).equals(previous) ? run + 1 : 1;
            best = Math.max(best,run);
            previous = day.getKey();
        }
        int current = today.equals(previous) || today.minusDays(1).equals(previous) ? run : 0;
        var month = new ArrayList<Day>(30);
        for (LocalDate day=today.minusDays(29); !day.isAfter(today); day=day.plusDays(1)) {
            month.add(new Day(day,days.getOrDefault(day,0)));
        }
        return new LearningStatistics(known,learning,total,current,best,List.copyOf(month),Map.copyOf(days));
    }

    List<Day> calendar(YearMonth selected) {
        var result = new ArrayList<Day>(selected.lengthOfMonth());
        for (int day=1;day<=selected.lengthOfMonth();day++) {
            LocalDate date = selected.atDay(day);
            result.add(new Day(date,activity.getOrDefault(date,0)));
        }
        return result;
    }

    static int intensity(int answers) {
        if (answers >= 20) return 4;
        if (answers >= 10) return 3;
        if (answers >= 4) return 2;
        return answers > 0 ? 1 : 0;
    }
}
