package app.lexiflow.ui;

import app.lexiflow.data.LocalDictionaryRepository;
import app.lexiflow.data.MasteryState.Direction;
import app.lexiflow.data.MasteryState.Kind;
import app.lexiflow.data.PersonalDatabase;
import app.lexiflow.data.StudyJournal;
import app.lexiflow.data.StudyLanguages;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;

final class QuizFactory {
    /** Input supplied only after a cue and, where present, the example span and attribution are reviewed. */
    record ReviewedCue(String cue,String example,int start,int end,String attribution,List<String> contextWrong,
                       boolean written) {
        ReviewedCue(String cue,String example,int start,int end,String attribution,List<String> contextWrong) {
            this(cue,example,start,end,attribution,contextWrong,true);
        }
    }

    private QuizFactory() {}

    static QuizSession create(LocalDictionaryRepository dictionary,List<PersonalDatabase.Exercise> eligible,
                              StudySettings settings,Map<String,ReviewedCue> reviewed,Random random) {
        return create(dictionary,eligible,settings,reviewed,random,() -> false);
    }

    static QuizSession create(LocalDictionaryRepository dictionary,List<PersonalDatabase.Exercise> eligible,
                              StudySettings settings,Map<String,ReviewedCue> reviewed,Random random,
                              java.util.function.BooleanSupplier cancelled) {
        var pools = new ArrayList<List<QuizSession.Question>>();
        var seen = new HashSet<Long>();
        for (var card : eligible) {
            if (cancelled.getAsBoolean()) break;
            if (pools.size() >= settings.limit()) break;
            if (!seen.add(card.savedId)) continue;
            var entry = dictionary.entry(card.entryId);
            if (entry == null) continue;
            var sense = entry.senses().stream().filter(value -> value.id().equals(card.senseId)).findFirst().orElse(null);
            List<String> translations = card.sourceAnswer
                    ? TranslationDisplay.alternatives(sense == null
                        ? java.util.Arrays.asList(card.answer.split(" · ")) : sense.translations())
                    : Collections.singletonList(card.answer.trim());
            String translation = translations.stream().filter(QuizFactory::validOption).findFirst().orElse("");
            if (translation.isEmpty()) continue;
            String spelling = TranslationDisplay.russian(entry.spelling());
            var word = new QuizSession.Word(card.id,card.savedId,card.due,card.intervalDays,spelling,
                    entry.language(),card.sourceAnswer,card.entryId,card.senseId,card.studied);
            String pos = sense != null && sense.pos() != null ? sense.pos() : entry.pos();
            var pool = new ArrayList<QuizSession.Question>();
            if (settings.includes(Kind.CHOICE)) {
                var accepted = new ArrayList<>(translations);
                accepted.addAll(TranslationDisplay.alternatives(dictionary.quizKnownTranslations(entry.language(),entry.spelling())));
                var forward = new ArrayList<String>();
                for (var row : dictionary.quizCandidates(entry.language(),pos,entry.spelling(),null)) {
                    if (!key(row.spelling(),Direction.NEUTRAL).equals(key(spelling,Direction.NEUTRAL))) {
                        forward.addAll(TranslationDisplay.alternatives(Collections.singletonList(row.translation())));
                    }
                }
                add(pool,options(word,false,spelling,translation,accepted,forward,random));
                if (card.sourceAnswer) {
                    var reverse = new ArrayList<String>();
                    var seenHeadwords = new HashSet<String>();
                    boolean foreign = StudyLanguages.SUPPORTED.contains(entry.language());
                    Direction answerLanguage = foreign ? Direction.RU_TO_FOREIGN : Direction.FOREIGN_TO_RU;
                    Direction cueLanguage = foreign ? Direction.FOREIGN_TO_RU : Direction.RU_TO_FOREIGN;
                    String cueKey = key(translation,cueLanguage);
                    for (var row : dictionary.quizCandidates(entry.language(),pos,entry.spelling(),translation)) {
                        if (cancelled.getAsBoolean()) break;
                        String candidate = TranslationDisplay.russian(row.spelling());
                        if (!seenHeadwords.add(key(candidate,answerLanguage))) continue;
                        var candidateTranslations = TranslationDisplay.alternatives(
                                dictionary.quizKnownTranslations(entry.language(),row.spelling()));
                        if (candidateTranslations.stream().noneMatch(value -> cueKey.equals(key(value,cueLanguage)))) {
                            reverse.add(candidate);
                            if (reverse.size() >= 12) break;
                        }
                    }
                    add(pool,options(word,true,translation,spelling,Collections.singletonList(spelling),reverse,random));
                }
            }
            if (card.sourceAnswer && sense != null && StudyLanguages.SUPPORTED.contains(entry.language())) {
                if (settings.includes(Kind.MISSING_LETTERS) && !reveals(translation,spelling)) {
                    // The visible mask must identify exactly one spelling in the active dictionary.
                    for (int attempt=0;attempt<4;attempt++) {
                        String masked = mask(entry.spelling(),random);
                        if (masked == null) break;
                        if (dictionary.uniqueStudyMask(masked,entry.spelling(),entry.language())) {
                            pool.add(question(word,Kind.MISSING_LETTERS,masked,entry.spelling(),
                                    Collections.emptyList(),translation,""));
                            break;
                        }
                    }
                }
                pool.addAll(reviewedQuestions(word,entry.spelling(),translation,reviewed.get(sense.id()),settings,random));
            }
            if (!pool.isEmpty()) pools.add(pool);
        }
        return new QuizSession(settings.limit(),interleave(pools,settings.limit(),random));
    }

    private static void add(List<QuizSession.Question> pool,QuizSession.Question question) {
        if (question != null) pool.add(question);
    }

    static List<QuizSession.Question> reviewedQuestions(QuizSession.Word word,String spelling,String translation,
                                                       ReviewedCue reviewed,StudySettings settings,Random random) {
        var result = new ArrayList<QuizSession.Question>();
        if (reviewed == null || reviewed.cue().trim().isEmpty()
                || reveals(reviewed.cue(),spelling) || reveals(translation,spelling)) return result;
        if (reviewed.written() && settings.includes(Kind.WRITTEN_TRANSLATION)) {
            result.add(question(word,Kind.WRITTEN_TRANSLATION,translation,spelling,
                    Collections.emptyList(),reviewed.cue(),""));
        }
        if (settings.includes(Kind.CONTEXT_INPUT)) {
            String context = contextPrompt(reviewed,spelling);
            if (context != null && !reveals(context,spelling)) {
                result.add(question(word,Kind.CONTEXT_INPUT,context,spelling,
                        Collections.emptyList(),reviewed.cue(),reviewed.attribution()));
                var options = choiceList(spelling,Collections.emptyList(),reviewed.contextWrong(),
                        context,Direction.NEUTRAL,random);
                if (!options.isEmpty()) result.add(question(word,Kind.CONTEXT_CHOICE,context,spelling,
                        options,reviewed.cue(),reviewed.attribution()));
            }
        }
        return result;
    }

    private static QuizSession.Question question(QuizSession.Word word,Kind kind,String prompt,String answer,
                                                  List<String> options,String cue,String source) {
        return new QuizSession.Question(word,false,prompt,answer,options,false,null,kind,cue,source);
    }

    private enum Bucket { FORWARD, REVERSE, WRITTEN, LETTERS, CONTEXT_CHOICE, CONTEXT_INPUT }

    private static Bucket bucket(QuizSession.Question question) {
        return switch (question.kind()) {
            case CHOICE -> question.direction() == Direction.FOREIGN_TO_RU ? Bucket.FORWARD : Bucket.REVERSE;
            case WRITTEN_TRANSLATION -> Bucket.WRITTEN;
            case MISSING_LETTERS -> Bucket.LETTERS;
            case CONTEXT_CHOICE -> Bucket.CONTEXT_CHOICE;
            case CONTEXT_INPUT -> Bucket.CONTEXT_INPUT;
        };
    }

    static List<QuizSession.Question> interleave(List<List<QuizSession.Question>> pools,int limit,Random random) {
        var pending = new ArrayList<ArrayList<QuizSession.Question>>();
        for (var pool : pools) pending.add(new ArrayList<>(pool));
        var result = new ArrayList<QuizSession.Question>();
        var counts = new EnumMap<Bucket,Integer>(Bucket.class);
        while (!pending.isEmpty() && result.size() < limit) {
            var next = new ArrayList<ArrayList<QuizSession.Question>>();
            for (var pool : pending) {
                if (result.size() == limit) break;
                if (pool.isEmpty()) continue;
                int min = Integer.MAX_VALUE;
                var balanced = new ArrayList<QuizSession.Question>();
                for (var question : pool) {
                    int count = counts.getOrDefault(bucket(question),0);
                    if (count < min) { min = count; balanced.clear(); }
                    if (count == min) balanced.add(question);
                }
                var picked = balanced.get(random.nextInt(balanced.size()));
                result.add(picked);
                counts.merge(bucket(picked),1,Integer::sum);
                pool.remove(picked);
                if (!pool.isEmpty()) next.add(pool);
            }
            pending = next;
        }
        return result;
    }

    static QuizSession.Question options(QuizSession.Word word,boolean reverse,String prompt,String correct,
                                        List<String> accepted,List<String> pool,Random random) {
        var direction = QuizSession.choiceDirection(word.language(),reverse);
        var options = choiceList(correct,accepted,pool,prompt,direction,random);
        return options.isEmpty() ? null : new QuizSession.Question(word,reverse,prompt,correct,options,false);
    }

    private static List<String> choiceList(String correct,List<String> accepted,List<String> pool,String prompt,
                                           Direction direction,Random random) {
        var known = new HashSet<String>();
        for (String answer : accepted) known.add(key(answer,direction));
        known.add(key(correct,direction));
        known.add(key(prompt,direction));
        var distractors = new ArrayList<String>();
        for (String candidate : pool) {
            String normalized = key(candidate,direction);
            if (validOption(candidate) && !normalized.isEmpty() && known.add(normalized)) distractors.add(candidate);
        }
        if (distractors.size()<3) return Collections.emptyList();
        Collections.shuffle(distractors,random);
        var result = new ArrayList<>(distractors.subList(0,3));
        result.add(correct);
        Collections.shuffle(result,random);
        return result;
    }

    static String mask(String spelling,Random random) {
        int[] letters = Normalizer.normalize(spelling,Normalizer.Form.NFC).codePoints().toArray();
        if (letters.length < 3) return null;
        var positions = new ArrayList<Integer>();
        for (int i=0;i<letters.length;i++) {
            if (!Character.isLetter(letters[i]) || Character.UnicodeScript.of(letters[i]) != Character.UnicodeScript.LATIN) {
                return null;
            }
            if (i>0) positions.add(i);
        }
        Collections.shuffle(positions,random);
        int count = letters.length <= 5 ? 1 : letters.length <= 8 ? 2 : 3;
        for (int i=0;i<count;i++) letters[positions.get(i)] = '_';
        return new String(letters,0,letters.length);
    }

    static String contextPrompt(ReviewedCue reviewed,String spelling) {
        if (reviewed.example().isEmpty() || reviewed.attribution().trim().isEmpty()) return null;
        String text = reviewed.example();
        int size = text.codePointCount(0,text.length());
        if (reviewed.start()<0 || reviewed.end()>size || reviewed.start()>=reviewed.end()) return null;
        int start = text.offsetByCodePoints(0,reviewed.start());
        int end = text.offsetByCodePoints(0,reviewed.end());
        if (!key(text.substring(start,end),Direction.NEUTRAL).equals(key(spelling,Direction.NEUTRAL))
                || start>0 && wordPart(text.codePointBefore(start)) || end<text.length() && wordPart(text.codePointAt(end))) {
            return null;
        }
        String before = text.substring(0,start);
        String after = text.substring(end);
        return (before+after).codePoints().anyMatch(Character::isLetter) ? before+"___"+after : null;
    }

    private static boolean wordPart(int cp) {
        int type = Character.getType(cp);
        return Character.isLetterOrDigit(cp) || type == Character.NON_SPACING_MARK || type == Character.COMBINING_SPACING_MARK
                || type == Character.ENCLOSING_MARK || cp=='_' || cp=='\'' || cp=='’' || cp=='-';
    }

    private static boolean reveals(String cue,String spelling) {
        return key(cue,Direction.NEUTRAL).contains(key(spelling,Direction.NEUTRAL));
    }

    private static boolean validOption(String text) {
        return !text.trim().isEmpty() && !text.contains("[[") && !text.contains("{{");
    }

    private static String key(String text,Direction direction) {
        return StudyJournal.normalizedAnswer(text,direction);
    }
}
