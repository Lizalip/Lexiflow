package app.lexiflow.data;

import androidx.annotation.NonNull;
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
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

import app.lexiflow.data.MasteryState.Direction;
import app.lexiflow.data.MasteryState.Kind;

@Dao
public abstract class StudyJournal {
    private static final List<String> LANGUAGES = Arrays.asList("en", "de", "es", "fr", "it");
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
    }

    @Entity(tableName = "study_attempts",
            foreignKeys = @ForeignKey(entity = Question.class, parentColumns = {"sessionId", "questionId"},
                    childColumns = {"sessionId", "questionId"}),
            indices = @Index(value = {"sessionId", "questionId"}, unique = true))
    public static class Attempt {
        @PrimaryKey @NonNull public String id = "";
        @NonNull public String sessionId = "";
        @NonNull public String questionId = "";
        @NonNull public String submitted = "";
        public boolean correct;
        public long answeredAt;
        @NonNull public String localDay = "";
    }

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
    @Query("SELECT * FROM study_questions WHERE sessionId=:session AND questionId=:question")
    abstract Question question(String session, String question);
    @Query("SELECT * FROM study_attempts WHERE id=:id") abstract Attempt attempt(String id);
    @Query("SELECT EXISTS(SELECT 1 FROM study_attempts WHERE sessionId=:session AND questionId=:question)")
    abstract boolean answered(String session, String question);

    @Query("UPDATE saved_scope SET sourceLang=:source, foreignEntryId=:foreignId, foreignLemma=:lemma WHERE savedId=:id")
    abstract void setScope(long id, String source, String foreignId, String lemma);
    @Upsert abstract void storeMastery(Mastery mastery);
    @Insert abstract void insertSession(Session session);
    @Insert abstract void insertQuestion(Question question);
    @Insert abstract void insertAttempt(Attempt attempt);

    public MasteryState mastery(long savedId) {
        Mastery row = storedMastery(savedId);
        return row == null ? MasteryState.EMPTY : row.state();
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
        if (targetLang == null || !LANGUAGES.contains(targetLang) || startedAt < 0) {
            throw new IllegalArgumentException("Invalid study session");
        }
        UUID id = UUID.randomUUID();
        var row = new Session();
        row.id = id.toString();
        row.targetLang = targetLang;
        row.startedAt = startedAt;
        insertSession(row);
        return id;
    }

    /** The local exercise generator supplies the prompt and verified answer before accepting input. */
    @Transaction
    UUID prepareQuestion(UUID sessionId, long savedId, LocalDictionaryRepository dictionary,
                         Kind kind, Direction direction, String prompt, String expected) {
        MasteryState.validateExercise(kind, direction);
        String answerKey = answerKey(expected, direction);
        if (SearchNormalization.normalize(prompt).isEmpty() || answerKey.isEmpty()) {
            throw new IllegalArgumentException("Empty question");
        }
        Session session = session(sessionId.toString());
        var item = saved(savedId);
        Scope scope = resolveScope(savedId, dictionary);
        if (session == null || item == null || item.senseId.isEmpty() || scope == null || scope.foreignEntryId == null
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
        if (question == null || session == null || question.savedId == null
                || !question.targetLang.equals(session.targetLang) || answer.answeredAt() < session.startedAt) {
            throw new IllegalArgumentException("Answer does not match an active question");
        }
        Direction direction = Direction.valueOf(question.direction);
        Kind kind = Kind.valueOf(question.kind);
        boolean correct = question.answerKey.equals(answerKey(answer.text(), direction));
        MasteryState next = mastery(question.savedId).answer(kind, direction, correct);

        var row = new Attempt();
        row.id = id;
        row.sessionId = sessionId;
        row.questionId = questionId;
        row.submitted = answer.text();
        row.correct = correct;
        row.answeredAt = answer.answeredAt();
        row.localDay = day;
        insertAttempt(row);

        var mastery = new Mastery();
        mastery.savedId = question.savedId;
        mastery.score = next.score();
        mastery.auto = next.auto();
        mastery.manual = next.manual();
        mastery.warning = next.warning();
        mastery.recovery = next.recovery();
        storeMastery(mastery);
        return new Result(true, correct);
    }

    private static String answerKey(String text, Direction direction) {
        SearchNormalization.validateScalars(text);
        if (direction == Direction.FOREIGN_TO_RU) {
            text = Normalizer.normalize(text, Normalizer.Form.NFD).replace("\u0301", "");
        }
        text = EDGE_SPACES.matcher(text).replaceAll("").toLowerCase(Locale.ROOT);
        return Normalizer.normalize(text, Normalizer.Form.NFC);
    }
}
