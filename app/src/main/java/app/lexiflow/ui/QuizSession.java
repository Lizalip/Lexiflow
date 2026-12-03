package app.lexiflow.ui;

import app.lexiflow.data.PersonalDatabase.Library.QuizGrade;
import app.lexiflow.data.MasteryState.Direction;
import app.lexiflow.data.MasteryState.Kind;
import app.lexiflow.data.ReviewScheduler;
import app.lexiflow.data.StudyLanguages;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Random;
import java.util.UUID;

/** The current view of a local study session. Answers are journaled before advancing. */
final class QuizSession implements Serializable {
    private static final long serialVersionUID = 1L;

    record Word(long card,long saved,long due,int days,String spelling,String language,boolean sourceAnswer,
                String entryId,String senseId,boolean reviewedBefore) implements Serializable {
        Word(long card,long saved,long due,int days,String spelling,String language) {
            this(card,saved,due,days,spelling,language,true,"","",false);
        }
    }
    record Question(Word word,boolean reverse,String prompt,String correct,List<String> options,boolean retry,UUID id,
                    Kind kind,String cue,String source)
            implements Serializable {
        Question {
            // Older saved Activity state contains choice questions only.
            if (kind == null) kind = Kind.CHOICE;
            if (id == null) id = UUID.randomUUID();
            if (cue == null) cue = "";
            if (source == null) source = "";
            options = Collections.unmodifiableList(new ArrayList<>(options));
        }

        Question(Word word,boolean reverse,String prompt,String correct,List<String> options,boolean retry) {
            this(word,reverse,prompt,correct,options,retry,null,Kind.CHOICE,"","");
        }

        Direction direction() {
            if (kind == Kind.WRITTEN_TRANSLATION) return Direction.RU_TO_FOREIGN;
            if (kind != Kind.CHOICE) return Direction.NEUTRAL;
            return choiceDirection(word.language(),reverse);
        }

        String snapshotPrompt() {
            return String.join("\n",prompt,cue,source,String.join("\n",options));
        }

        Question repeated(Random random) {
            var shuffled = new ArrayList<>(options);
            Collections.shuffle(shuffled,random);
            if (shuffled.equals(options)) Collections.rotate(shuffled,1);
            return new Question(word,reverse,prompt,correct,shuffled,true,null,kind,cue,source);
        }
    }
    record Subject(String language,String lemma) implements Serializable {}
    private record Attempt(Word word,boolean reverse,boolean correct,boolean neutral,boolean newlyKnown,
                           Subject subject) implements Serializable {}

    static Direction choiceDirection(String language,boolean reverse) {
        return StudyLanguages.SUPPORTED.contains(language) != reverse
                ? Direction.FOREIGN_TO_RU : Direction.RU_TO_FOREIGN;
    }

    private final int limit;
    private final ArrayList<Question> queue;
    private final ArrayList<Attempt> attempts = new ArrayList<>();
    private UUID studyId;
    private int position;
    private int selected = -1;
    private String typedAnswer;
    private boolean saved;
    private Long nextDue;

    QuizSession(int limit,List<Question> questions) {
        this.limit = limit;
        queue = new ArrayList<>(questions);
    }

    Question question() { return position < queue.size() ? queue.get(position) : null; }
    int position() { return position; }
    int total() { return queue.size(); }
    int selected() { return selected; }
    boolean hasAnswer() { return selected >= 0 || typedAnswer != null; }
    boolean lastCorrect() { return !attempts.isEmpty() && attempts.get(attempts.size()-1).correct(); }
    boolean finished() { return question() == null; }
    boolean saved() { return saved; }
    void markSaved(Long nextDue) { saved = true; this.nextDue = nextDue; }
    Long nextDue() { return nextDue; }
    UUID studyId() { return studyId; }
    void attachStudy(UUID id) { studyId = id; }

    void excludeUnanswered(long savedId) {
        int firstUnanswered = position + (hasAnswer() ? 1 : 0);
        queue.subList(firstUnanswered,queue.size()).removeIf(question -> question.word().saved() == savedId);
    }

    boolean answer(int index,Random random) {
        var question = question();
        if (question == null || index < 0 || index >= question.options().size()) return false;
        String text = question.options().get(index);
        return applyAnswer(index,text,question.correct().equals(text),false,random);
    }

    boolean applyAnswer(int index,String text,boolean correct,boolean newlyKnown,Random random) {
        var current = question();
        var word = current == null ? null : current.word();
        // Legacy choices have no journal identity. Only synthetic/unit words have no entry ID.
        var subject = word != null && word.entryId().isEmpty() && StudyLanguages.SUPPORTED.contains(word.language())
                ? new Subject(word.language(),word.spelling()) : null;
        return applyAnswer(index,text,correct,newlyKnown,subject,random);
    }

    boolean applyAnswer(int index,String text,boolean correct,boolean newlyKnown,Subject subject,Random random) {
        var question = question();
        if (question == null || hasAnswer()) return false;
        selected = index;
        if (index < 0) typedAnswer = text;
        attempts.add(new Attempt(question.word(),question.reverse(),correct,question.direction() == Direction.NEUTRAL,
                newlyKnown,subject));
        if (!correct && !question.retry() && position + 1 < limit) {
            if (queue.size() == limit) queue.remove(queue.size()-1);
            int retry = Math.min(position+3,queue.size());
            if (position+1 < queue.size() && retry < queue.size()
                    && queue.get(retry).word().saved() == question.word().saved()) retry++;
            queue.add(retry,question.repeated(random));
        }
        return true;
    }

    boolean advance() {
        if (!hasAnswer() || finished()) return false;
        position++;
        selected = -1;
        typedAnswer = null;
        return true;
    }

    int answered() { return attempts.size(); }
    int correct() { return (int)attempts.stream().filter(Attempt::correct).count(); }
    int newlyKnown() {
        return (int)attempts.stream().filter(Attempt::newlyKnown).map(Attempt::subject)
                .filter(java.util.Objects::nonNull).distinct().count();
    }
    int wordsToReview() { return (int)queue.stream().map(Question::word).filter(Word::reviewedBefore).map(Word::saved).distinct().count(); }
    int newWords() { return (int)queue.stream().map(Question::word).filter(word -> !word.reviewedBefore()).map(Word::saved).distinct().count(); }
    int uniqueWords() {
        return (int)attempts.stream().map(Attempt::subject).filter(java.util.Objects::nonNull).distinct().count();
    }

    static int rating(int attempts,int correct,int directions,boolean lastCorrect) {
        return ReviewScheduler.rating(attempts,correct,directions,lastCorrect);
    }

    List<QuizGrade> grades() {
        var grouped = new LinkedHashMap<Word,List<Attempt>>();
        for (var attempt : attempts) grouped.computeIfAbsent(attempt.word(),key -> new ArrayList<>()).add(attempt);
        var result = new ArrayList<QuizGrade>();
        for (var row : grouped.entrySet()) {
            var word = row.getKey();
            int directions = 0;
            int correct = 0;
            for (var attempt : row.getValue()) {
                if (!attempt.neutral()) directions |= attempt.reverse() ? 2 : 1;
                if (attempt.correct()) correct++;
            }
            int count = row.getValue().size();
            int rating = rating(count,correct,directions,row.getValue().get(count-1).correct());
            result.add(new QuizGrade(word.card(),word.saved(),word.due(),word.days(),rating));
        }
        return result;
    }
}
