package app.lexiflow.data;

import androidx.annotation.NonNull;
import androidx.room.ColumnInfo;
import androidx.room.Dao;
import androidx.room.Entity;
import androidx.room.ForeignKey;
import androidx.room.Index;
import androidx.room.Insert;
import androidx.room.PrimaryKey;
import androidx.room.Query;
import androidx.room.Transaction;
import androidx.room.Upsert;
import java.text.Normalizer;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

import app.lexiflow.data.MasteryState.Direction;
import app.lexiflow.data.MasteryState.Kind;

@Dao
public abstract class StudyJournal {
    private static final Pattern EDGE_SPACES = Pattern.compile("^[\\p{Z}\\s]+|[\\p{Z}\\s]+$");

    @Entity(tableName = "saved_scope", foreignKeys = @ForeignKey(entity = PersonalDatabase.Saved.class,
            parentColumns = "id", childColumns = "savedId", onDelete = ForeignKey.CASCADE))
    public static class Scope {
        @PrimaryKey public long savedId;
        @NonNull public String targetLang = "";
        public String sourceLang;
        public String foreignEntryId;
        public String foreignLemma;
    }

    @Entity(tableName = "mastery", foreignKeys = @ForeignKey(entity = Scope.class,
            parentColumns = "savedId", childColumns = "savedId", onDelete = ForeignKey.CASCADE))
    public static class Mastery {
        @PrimaryKey public long savedId;
        public int score;
        public boolean auto;
        public boolean manual;
        public boolean warning;
        public int recovery;

        MasteryState state() {
            return new MasteryState(score, auto, manual, warning, recovery);
        }
    }

    @Entity(tableName = "study_sessions")
    public static class Session {
        @PrimaryKey @NonNull public String id = "";
        @NonNull public String targetLang = "";
        public long startedAt;
        public Long closedAt;
        public String closeReason;
    }

    @Entity(tableName = "study_questions", primaryKeys = {"sessionId", "questionId"},
            foreignKeys = {
                @ForeignKey(entity = Session.class, parentColumns = "id", childColumns = "sessionId"),
                @ForeignKey(entity = PersonalDatabase.Saved.class, parentColumns = "id",
                        childColumns = "savedId", onDelete = ForeignKey.SET_NULL)
            }, indices = @Index("savedId"))
    public static class Question {
        @NonNull public String sessionId = "";
        @NonNull public String questionId = "";
        public Long savedId;
        @NonNull public String entryId = "";
        @NonNull public String senseId = "";
        @NonNull public String targetLang = "";
        @NonNull public String foreignLemma = "";
        @NonNull public String kind = "";
        @NonNull public String direction = "";
        @NonNull public String prompt = "";
        @NonNull public String answerKey = "";
        public Long cardId;
        public Long expectedDue;
        public Integer intervalDays;
        @ColumnInfo(defaultValue = "0") public boolean exactChoice;
        @ColumnInfo(defaultValue = "1") public boolean tracksMastery = true;
    }

    @Entity(tableName = "study_attempts",
            foreignKeys = @ForeignKey(entity = Question.class, parentColumns = {"sessionId", "questionId"},
                    childColumns = {"sessionId", "questionId"}),
            indices = {@Index(value = {"sessionId", "questionId"}, unique = true), @Index("localDay")})
    public static class Attempt {
        @PrimaryKey @NonNull public String id = "";
        @NonNull public String sessionId = "";
        @NonNull public String questionId = "";
        @NonNull public String submitted = "";
        public boolean correct;
        public long answeredAt;
        @NonNull public String localDay = "";
    }

    @Entity(tableName = "known_events")
    public static class KnownEvent {
        @PrimaryKey(autoGenerate = true) public long id;
        @NonNull public String targetLang = "";
        @NonNull public String entryId = "";
        @NonNull public String senseId = "";
        public String foreignLemma;
        public boolean known;
        public boolean manual;
        public long changedAt;
    }

    public static class ActivityDay {
        @NonNull public String localDay = "";
        public int answers;
    }

    public static class ScheduledAnswer {
        public long savedId;
        public long cardId;
        public long expectedDue;
        public int intervalDays;
        @NonNull public String direction = "";
        public boolean correct;
    }

    public enum CloseReason { COMPLETED, INTERRUPTED }
    public record CardSnapshot(long cardId, long savedId, long expectedDue, int intervalDays, boolean sourceAnswer) {}

    public record Answer(UUID attemptId, UUID sessionId, UUID questionId, String text,
                         long answeredAt, LocalDate localDay) {
        public Answer {
            if (attemptId == null || sessionId == null || questionId == null || text == null || localDay == null) {
                throw new IllegalArgumentException("Missing answer fields");
            }
        }
    }

    public record Result(boolean recorded, boolean correct) {}

    @Query("SELECT * FROM saved WHERE id=:id") abstract PersonalDatabase.Saved saved(long id);
    @Query("SELECT * FROM saved_scope WHERE savedId=:id") abstract Scope storedScope(long id);
    @Query("SELECT * FROM mastery WHERE savedId=:id") abstract Mastery storedMastery(long id);
    @Query("SELECT * FROM study_sessions WHERE id=:id") abstract Session session(String id);
    @Query("SELECT id FROM study_sessions WHERE closedAt IS NULL ORDER BY startedAt,id")
    abstract List<String> openSessionIds();
    @Query("UPDATE study_sessions SET closedAt=:now,closeReason=:reason WHERE id=:id AND closedAt IS NULL")
    abstract int markClosed(String id, long now, String reason);
    @Query("SELECT * FROM study_questions WHERE sessionId=:session AND questionId=:question")
    abstract Question question(String session, String question);
    @Query("SELECT * FROM study_attempts WHERE id=:id") abstract Attempt attempt(String id);
    @Query("SELECT EXISTS(SELECT 1 FROM study_attempts WHERE sessionId=:session AND questionId=:question)")
    abstract boolean answered(String session, String question);
    @Query("SELECT max(answeredAt) FROM study_attempts WHERE sessionId=:session")
    abstract Long lastAnswerTime(String session);
    @Query("SELECT q.savedId,q.cardId,q.expectedDue,q.intervalDays,q.direction,a.correct "
            + "FROM study_attempts a JOIN study_questions q ON q.sessionId=a.sessionId AND q.questionId=a.questionId "
            + "WHERE a.sessionId=:session AND q.savedId IS NOT NULL AND q.cardId IS NOT NULL ORDER BY a.rowid")
    abstract List<ScheduledAnswer> scheduledAnswers(String session);
    @Query("SELECT EXISTS(SELECT 1 FROM cards WHERE id=:id AND savedId=:savedId)")
    abstract boolean cardBelongsToSaved(long id, long savedId);

    @Query("SELECT count(*) FROM (SELECT DISTINCT sc.targetLang,sc.foreignLemma FROM saved_scope sc "
            + "JOIN mastery m ON m.savedId=sc.savedId WHERE (m.auto=1 OR m.manual=1) AND sc.foreignLemma IS NOT NULL "
            + "AND (:targetLang IS NULL OR sc.targetLang=:targetLang))")
    public abstract int knownLemmaCount(String targetLang);

    @Query("SELECT count(*) FROM (SELECT sc.targetLang,sc.foreignLemma FROM saved_scope sc "
            + "LEFT JOIN mastery m ON m.savedId=sc.savedId WHERE sc.foreignLemma IS NOT NULL "
            + "AND (:targetLang IS NULL OR sc.targetLang=:targetLang) "
            + "GROUP BY sc.targetLang,sc.foreignLemma HAVING max(CASE WHEN m.auto=1 OR m.manual=1 THEN 1 ELSE 0 END)=0 "
            + "AND max(CASE WHEN EXISTS (SELECT 1 FROM study_questions q "
            + "JOIN study_attempts a ON a.sessionId=q.sessionId AND a.questionId=q.questionId "
            + "WHERE q.savedId=sc.savedId AND q.tracksMastery=1) THEN 1 ELSE 0 END)=1)")
    public abstract int learningLemmaCount(String targetLang);

    public int learningLemmaCount() { return learningLemmaCount(null); }

    @Query("SELECT EXISTS (SELECT 1 FROM saved_scope subject JOIN saved_scope known "
            + "ON known.targetLang=subject.targetLang AND known.foreignLemma=subject.foreignLemma "
            + "JOIN mastery m ON m.savedId=known.savedId WHERE subject.savedId=:savedId AND (m.auto=1 OR m.manual=1))")
    public abstract boolean lemmaKnown(long savedId);

    @Query("SELECT a.localDay,count(*) AS answers FROM study_attempts a JOIN study_sessions s ON s.id=a.sessionId "
            + "WHERE a.localDay>=:firstDay AND a.localDay<=:lastDay "
            + "AND (:targetLang IS NULL OR s.targetLang=:targetLang) GROUP BY a.localDay ORDER BY a.localDay")
    public abstract List<ActivityDay> activityDays(String firstDay, String lastDay, String targetLang);

    @Query("UPDATE saved_scope SET sourceLang=:source, foreignEntryId=:foreignId, foreignLemma=:lemma WHERE savedId=:id")
    abstract void setScope(long id, String source, String foreignId, String lemma);
    @Upsert abstract void storeMastery(Mastery mastery);
    @Insert abstract void insertSession(Session session);
    @Insert abstract void insertQuestion(Question question);
    @Insert abstract void insertAttempt(Attempt attempt);
    @Insert abstract void insertKnownEvent(KnownEvent event);

    public MasteryState mastery(long savedId) {
        Mastery row = storedMastery(savedId);
        return row == null ? MasteryState.EMPTY : row.state();
    }

    @Transaction
    public void setManualKnown(long savedId, boolean marked, long now) {
        var item = saved(savedId);
        var scope = storedScope(savedId);
        if (item == null || item.senseId.isEmpty() || scope == null || now < 0) {
            throw new IllegalArgumentException("Invalid saved sense or timestamp");
        }
        MasteryState current = mastery(savedId);
        updateMastery(scope, item.entryId, item.senseId, current, current.withManual(marked), now);
    }

    /** Resolves v1 IDs on demand once the active dictionary is loaded. */
    @Transaction
    public Scope resolveScope(long savedId, LocalDictionaryRepository dictionary) {
        Scope scope = storedScope(savedId);
        if (scope == null || scope.foreignEntryId != null) return scope;
        var item = saved(savedId);
        var subject = dictionary.studySubject(item.entryId, item.senseId, scope.targetLang);
        if (subject == null) return scope;
        scope.sourceLang = subject.sourceLang();
        scope.foreignEntryId = subject.foreignEntryId();
        scope.foreignLemma = subject.foreignLemma();
        setScope(savedId, scope.sourceLang, scope.foreignEntryId, scope.foreignLemma);
        return scope;
    }

    public UUID startSession(String targetLang, long startedAt) {
        requireLanguage(targetLang);
        if (startedAt < 0) throw new IllegalArgumentException("Invalid study start time");
        UUID id = UUID.randomUUID();
        var row = new Session();
        row.id = id.toString();
        row.targetLang = targetLang;
        row.startedAt = startedAt;
        insertSession(row);
        return id;
    }

    static void requireLanguage(String targetLang) {
        if (!StudyLanguages.SUPPORTED.contains(targetLang)) throw new IllegalArgumentException("Invalid study language");
    }

    boolean close(UUID id, CloseReason reason, long now, PersonalDatabase.Library library) {
        if (now < 0) throw new IllegalArgumentException("Invalid study close time");
        var row = session(id.toString());
        if (row == null || row.closedAt != null) return false;
        Long latest = lastAnswerTime(row.id);
        long closedAt = Math.max(now, latest == null ? row.startedAt : latest);
        if (markClosed(row.id, closedAt, reason.name()) != 1) return false;
        library.gradeQuiz(grades(scheduledAnswers(row.id)), now, row.startedAt);
        return true;
    }

    static List<PersonalDatabase.Library.QuizGrade> grades(List<ScheduledAnswer> answers) {
        var groups = new LinkedHashMap<Long, List<ScheduledAnswer>>();
        for (var answer : answers) groups.computeIfAbsent(answer.savedId, unused -> new ArrayList<>()).add(answer);
        var grades = new ArrayList<PersonalDatabase.Library.QuizGrade>();
        for (var group : groups.values()) {
            var first = group.get(0);
            int directions = 0;
            int correct = 0;
            for (var answer : group) {
                directions |= switch (Direction.valueOf(answer.direction)) {
                    case FOREIGN_TO_RU -> 1;
                    case RU_TO_FOREIGN -> 2;
                    case NEUTRAL -> 0;
                };
                if (answer.correct) correct++;
            }
            int count = group.size();
            int rating = ReviewScheduler.rating(count, correct, directions, group.get(count - 1).correct);
            grades.add(new PersonalDatabase.Library.QuizGrade(
                    first.cardId, first.savedId, first.expectedDue, first.intervalDays, rating));
        }
        return grades;
    }

    /** The local exercise generator supplies the prompt and verified answer before accepting input. */
    @Transaction
    UUID prepareQuestion(UUID sessionId, long savedId, LocalDictionaryRepository dictionary,
                         Kind kind, Direction direction, String prompt, String expected) {
        MasteryState.validateExercise(kind, direction);
        String answerKey = normalizedAnswer(expected, direction);
        if (SearchNormalization.normalize(prompt).isEmpty() || answerKey.isEmpty()) {
            throw new IllegalArgumentException("Empty question");
        }
        Session session = session(sessionId.toString());
        var item = saved(savedId);
        Scope scope = resolveScope(savedId, dictionary);
        if (session == null || session.closedAt != null || item == null || item.senseId.isEmpty()
                || scope == null || scope.foreignEntryId == null
                || !scope.targetLang.equals(session.targetLang)) {
            throw new IllegalArgumentException("Question does not match a resolved sense in the session");
        }
        UUID id = UUID.randomUUID();
        var question = new Question();
        question.sessionId = session.id;
        question.questionId = id.toString();
        question.savedId = savedId;
        question.entryId = item.entryId;
        question.senseId = item.senseId;
        question.targetLang = scope.targetLang;
        question.foreignLemma = scope.foreignLemma;
        question.kind = kind.name();
        question.direction = direction.name();
        question.prompt = prompt;
        question.answerKey = answerKey;
        insertQuestion(question);
        return id;
    }

    /** Compatibility entry point for Stage 2 multiple-choice callers. */
    public Result recordChoice(Answer answer, CardSnapshot card, Direction direction, String prompt,
                               String expected, LocalDictionaryRepository dictionary) {
        return recordExercise(answer, card, Kind.CHOICE, direction, prompt, expected, dictionary);
    }

    /** Persists the generated exercise snapshot with the answer in the same transaction. */
    @Transaction
    public Result recordExercise(Answer answer, CardSnapshot card, Kind kind, Direction direction,
                                 String prompt, String expected, LocalDictionaryRepository dictionary) {
        MasteryState.validateExercise(kind, direction);
        boolean choice = kind == Kind.CHOICE || kind == Kind.CONTEXT_CHOICE;
        boolean translation = kind == Kind.CHOICE || kind == Kind.WRITTEN_TRANSLATION;
        if (translation ? direction == Direction.NEUTRAL : direction != Direction.NEUTRAL) {
            throw new IllegalArgumentException("Exercise direction does not match its kind");
        }
        String key = normalizedAnswer(expected, direction);
        SearchNormalization.validateScalars(prompt);
        if (prompt.trim().isEmpty() || key.isEmpty()) throw new IllegalArgumentException("Empty exercise");
        if (choice) key = expected;
        String sessionId = answer.sessionId().toString();
        String questionId = answer.questionId().toString();
        Question stored = question(sessionId, questionId);
        if (stored == null) {
            Session session = session(sessionId);
            var item = saved(card.savedId());
            Scope scope = resolveScope(card.savedId(), dictionary);
            if (session == null || session.closedAt != null || item == null || scope == null
                    || !session.targetLang.equals(scope.targetLang) || !cardBelongsToSaved(card.cardId(), card.savedId())
                    || card.intervalDays() < 0 || card.intervalDays() > 365) {
                throw new IllegalArgumentException("Exercise does not match an active card");
            }
            if (kind != Kind.CHOICE && (item.senseId.isEmpty() || scope.foreignLemma == null || !card.sourceAnswer())) {
                throw new IllegalArgumentException("Exercise needs a resolved dictionary sense");
            }
            var row = new Question();
            row.sessionId = sessionId;
            row.questionId = questionId;
            row.savedId = item.id;
            row.entryId = item.entryId;
            row.senseId = item.senseId;
            row.targetLang = scope.targetLang;
            row.foreignLemma = scope.foreignLemma == null ? "" : scope.foreignLemma;
            row.kind = kind.name();
            row.direction = direction.name();
            row.prompt = prompt;
            row.answerKey = key;
            row.exactChoice = choice;
            row.tracksMastery = !item.senseId.isEmpty() && scope.foreignLemma != null && card.sourceAnswer();
            row.cardId = card.cardId();
            row.expectedDue = card.expectedDue();
            row.intervalDays = card.intervalDays();
            insertQuestion(row);
        } else if (stored.exactChoice != choice || stored.cardId == null
                || stored.cardId != card.cardId() || stored.expectedDue != card.expectedDue()
                || stored.intervalDays != card.intervalDays() || (stored.savedId != null && stored.savedId != card.savedId())
                || !stored.kind.equals(kind.name()) || !stored.direction.equals(direction.name())
                || !stored.prompt.equals(prompt) || !stored.answerKey.equals(key)) {
            throw new IllegalArgumentException("Question snapshot conflict");
        }
        return recordAnswer(answer);
    }

    @Transaction
    public Result recordAnswer(Answer answer) {
        String id = answer.attemptId().toString();
        String sessionId = answer.sessionId().toString();
        String questionId = answer.questionId().toString();
        String day = answer.localDay().toString();
        Attempt previous = attempt(id);
        if (previous != null) {
            if (!previous.sessionId.equals(sessionId) || !previous.questionId.equals(questionId)
                    || !previous.submitted.equals(answer.text())
                    || previous.answeredAt != answer.answeredAt() || !previous.localDay.equals(day)) {
                throw new IllegalArgumentException("Attempt ID conflict");
            }
            return new Result(false, previous.correct);
        }
        if (answered(sessionId, questionId)) throw new IllegalArgumentException("Question already answered");

        Question question = question(sessionId, questionId);
        Session session = session(sessionId);
        if (question == null || session == null || session.closedAt != null || question.savedId == null
                || !question.targetLang.equals(session.targetLang) || answer.answeredAt() < session.startedAt) {
            throw new IllegalArgumentException("Answer does not match an active question");
        }
        Direction direction = Direction.valueOf(question.direction);
        Kind kind = Kind.valueOf(question.kind);
        SearchNormalization.validateScalars(answer.text());
        boolean correct = question.answerKey.equals(question.exactChoice ? answer.text() : normalizedAnswer(answer.text(), direction));

        var row = new Attempt();
        row.id = id;
        row.sessionId = sessionId;
        row.questionId = questionId;
        row.submitted = answer.text();
        row.correct = correct;
        row.answeredAt = answer.answeredAt();
        row.localDay = day;
        insertAttempt(row);

        if (question.tracksMastery) {
            MasteryState current = mastery(question.savedId);
            var next = current.answer(kind, direction, correct);
            updateMastery(storedScope(question.savedId), question.entryId, question.senseId, current, next, answer.answeredAt());
        }
        return new Result(true, correct);
    }

    private void updateMastery(Scope scope, String entryId, String senseId, MasteryState current,
                               MasteryState next, long now) {
        if (next.equals(current)) return;
        var mastery = new Mastery();
        mastery.savedId = scope.savedId;
        mastery.score = next.score();
        mastery.auto = next.auto();
        mastery.manual = next.manual();
        mastery.warning = next.warning();
        mastery.recovery = next.recovery();
        storeMastery(mastery);
        if (current.known() != next.known() || current.manual() != next.manual()) {
            var event = new KnownEvent();
            event.targetLang = scope.targetLang;
            event.entryId = entryId;
            event.senseId = senseId;
            event.foreignLemma = scope.foreignLemma;
            event.known = next.known();
            event.manual = next.manual();
            event.changedAt = now;
            insertKnownEvent(event);
        }
    }

    public static String normalizedAnswer(String text, Direction direction) {
        SearchNormalization.validateScalars(text);
        if (direction == Direction.FOREIGN_TO_RU) {
            text = Normalizer.normalize(text, Normalizer.Form.NFD).replace("\u0301", "");
        }
        text = EDGE_SPACES.matcher(text).replaceAll("").toLowerCase(Locale.ROOT);
        return Normalizer.normalize(text, Normalizer.Form.NFC);
    }
}
