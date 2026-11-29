package app.lexiflow.data;

import android.database.sqlite.SQLiteException;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;

import static app.lexiflow.data.MasteryState.Direction.FOREIGN_TO_RU;
import static app.lexiflow.data.MasteryState.Direction.RU_TO_FOREIGN;
import static app.lexiflow.data.StudyJournal.CloseReason.COMPLETED;
import static app.lexiflow.data.StudyJournal.CloseReason.INTERRUPTED;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class StudyPersistenceTest {
    private static final LocalDate DAY = LocalDate.of(2026, 11, 29);
    private final android.content.Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
    private final String name = "study-persistence-" + UUID.randomUUID() + ".sqlite";
    private PersonalDatabase room = PersonalDatabase.builder(context, name).build();
    private final LocalDictionaryRepository dictionary = new LocalDictionaryRepository(context);

    @After public void tearDown() {
        dictionary.close();
        room.close();
        context.deleteDatabase(name);
    }

    @Test public void repeatedClosureAndEarlyStudyPreserveSchedule() {
        var journal = room.study();
        var due = save("en", "cat", "1", 90, 7);
        var early = save("en", "bird", "1", 110, 4);
        UUID session = journal.startSession("en",100);
        var first = answer(session,101,"кот");
        assertTrue(choice(first,due,FOREIGN_TO_RU,"cat","кот").recorded());
        assertTrue(choice(answer(session,102,"cat"),due,RU_TO_FOREIGN,"кот","cat").correct());
        assertTrue(choice(answer(session,103,"птица"),early,FOREIGN_TO_RU,"bird","птица").correct());
        assertEquals(2,journal.mastery(due.savedId()).score());
        assertEquals(1,journal.mastery(early.savedId()).score());
        assertEquals(3,journal.activityDays(DAY.toString(),DAY.toString(),null).get(0).answers);
        assertEquals(0,room.library().reviewCount());

        assertTrue(room.closeStudy(session,COMPLETED,120));
        assertFalse(room.closeStudy(session,INTERRUPTED,125));
        assertEquals("COMPLETED",journal.session(session.toString()).closeReason);
        assertEquals(1,room.library().reviewCount());
        assertEquals(14,room.library().quizExercise(due.cardId()).intervalDays);
        assertEquals(120+14*86_400_000L,room.library().quizExercise(due.cardId()).due);
        assertEquals(110,room.library().quizExercise(early.cardId()).due);
        assertEquals(4,room.library().quizExercise(early.cardId()).intervalDays);
        assertEquals(new StudyJournal.Result(false,true),choice(first,due,FOREIGN_TO_RU,"cat","кот"));
        assertThrows(IllegalArgumentException.class,() -> choice(first,due,FOREIGN_TO_RU,"different prompt","кот"));
        assertThrows(IllegalArgumentException.class,() -> choice(answer(session,130,"кот"),due,FOREIGN_TO_RU,"cat","кот"));
        assertEquals(2,journal.mastery(due.savedId()).score());
    }

    @Test public void rollbackLeavesAnswersForRecoveryAcrossDatabaseReopen() {
        var item = save("en","cat","1",90,3);
        var stale = save("en","dog","1",90,3);
        UUID session = room.study().startSession("en",100);
        choice(answer(session,101,"wrong"),item,FOREIGN_TO_RU,"cat","кот");
        choice(answer(session,102,"пёс"),stale,FOREIGN_TO_RU,"dog","пёс");
        assertEquals(1,room.library().reschedule(stale.cardId(),90,90,5));
        var db = room.getOpenHelper().getWritableDatabase();
        db.execSQL("CREATE TRIGGER reject_review BEFORE INSERT ON review_events BEGIN SELECT RAISE(ABORT,'test failure'); END");
        assertThrows(SQLiteException.class,() -> room.closeStudy(session,INTERRUPTED,103));
        assertNull(room.study().session(session.toString()).closedAt);
        assertEquals(90,room.library().quizExercise(item.cardId()).due);
        assertEquals(0,room.library().reviewCount());
        db.execSQL("DROP TRIGGER reject_review");
        room.close();
        room = PersonalDatabase.builder(context,name).build();

        assertEquals(1,room.recoverStudySessions(110));
        assertEquals(0,room.recoverStudySessions(111));
        assertEquals("INTERRUPTED",room.study().session(session.toString()).closeReason);
        assertEquals(1,room.library().reviewCount());
        assertEquals(110+600_000L,room.library().quizExercise(item.cardId()).due);
        assertEquals(90,room.library().quizExercise(stale.cardId()).due);
        assertEquals(5,room.library().quizExercise(stale.cardId()).intervalDays);
        assertEquals(2,room.study().activityDays(DAY.toString(),DAY.toString(),"en").get(0).answers);
    }

    @Test public void manualMarkPreservesAutomaticEvidenceAndCountsUniqueLanguageLemmas() {
        var journal = room.study();
        var first = save("en","cat","1",90,3);
        var second = save("en","cat","2",90,3);
        var german = save("de","cat","1",90,3);
        var unresolved = save("en",null,"3",90,3);
        var previous = new StudyJournal.Mastery();
        previous.savedId = first.savedId();
        previous.score = 12;
        previous.auto = true;
        previous.warning = true;
        previous.recovery = 2;
        journal.storeMastery(previous);

        for (var row : new StudyJournal.CardSnapshot[]{first, second, german, unresolved}) {
            journal.setManualKnown(row.savedId(),true,100);
        }
        journal.setManualKnown(first.savedId(),true,101);
        assertEquals(2,journal.knownLemmaCount(null));
        assertEquals(1,journal.knownLemmaCount("en"));
        assertTrue(room.library().quizQueue(101,0,0,20).isEmpty());
        UUID session = journal.startSession("en",101);
        choice(answer(session,102,"кот"),first,FOREIGN_TO_RU,"cat","кот");
        assertFalse(journal.mastery(first.savedId()).visibleWarning());
        journal.setManualKnown(first.savedId(),false,103);
        assertEquals(previous.state(),journal.mastery(first.savedId()));
        assertEquals(90,room.library().quizExercise(first.cardId()).due);
        room.library().remove(german.savedId());
        assertEquals(1,journal.knownLemmaCount(null));
        try (var rows = room.getOpenHelper().getWritableDatabase().query("SELECT count(*) FROM known_events")) {
            assertTrue(rows.moveToFirst());
            assertEquals(6,rows.getInt(0));
        }
    }

    @Test public void rejectsCrossLanguageMembershipAndAllowsNamesPerLanguage() {
        var enWord = save("en","cat","1",90,3);
        var deWord = save("de","Katze","1",90,3);
        var enCollection = collection("en");
        var deCollection = collection("de");
        assertEquals(-1,room.library().create(collectionRow("en")));
        assertEquals(-1,addMember(enCollection,deWord.savedId()));
        assertEquals(-1,addMember(deCollection,enWord.savedId()));
        assertTrue(addMember(enCollection,enWord.savedId()) > 0);
        assertTrue(addMember(deCollection,deWord.savedId()) > 0);
        assertEquals(1,room.library().collections().size());
        assertEquals(deCollection,room.library().collections("de").get(0).id);
        assertTrue(room.library().quizQueue(100,0,deCollection,20,"en").isEmpty());
        assertEquals(deWord.savedId(),room.library().quizQueue(100,0,deCollection,20,"de").get(0).savedId);
    }

    @Test public void typedAnswersOnlyCreditTheExactFormAndKeepLettersNeutral() {
        var journal = room.study();
        var card = save("en","café","1",90,3);
        var session = journal.startSession("en",100);
        var written = answer(session,101,"  CAFE\u0301  ");
        var kind = MasteryState.Kind.WRITTEN_TRANSLATION;
        assertTrue(journal.recordExercise(written,card,kind,RU_TO_FOREIGN,"кафе","café",dictionary).correct());
        assertFalse(journal.recordExercise(written,card,kind,RU_TO_FOREIGN,"кафе","café",dictionary).recorded());
        assertEquals(2,journal.mastery(card.savedId()).score());
        var neutral = MasteryState.Direction.NEUTRAL;
        var letters = MasteryState.Kind.MISSING_LETTERS;
        assertFalse(journal.recordExercise(answer(session,102,"cafe"),card,letters,neutral,"caf_","café",dictionary).correct());
        assertTrue(journal.recordExercise(answer(session,103,"CAFÉ"),card,letters,neutral,"caf_","café",dictionary).correct());
        assertEquals(2,journal.mastery(card.savedId()).score());
        assertTrue(room.closeStudy(session,COMPLETED,104));
        assertEquals(1,room.library().reviewCount());
        assertEquals(1,room.library().quizExercise(card.cardId()).intervalDays);
    }

    @Test public void statisticsUseAttemptedLemmasAndExcludeLegacyReviewEvents() {
        var journal = room.study();
        var first = save("en","cat","1",90,3);
        var second = save("en","cat","2",90,3);
        var legacy = save("en","dog","1",90,3);
        var event = new PersonalDatabase.Event();
        event.cardId = legacy.cardId();
        event.reviewedAt = 95;
        event.rating = 2;
        room.library().addEvent(event);
        assertEquals(0,journal.learningLemmaCount());
        var session = journal.startSession("en",100);
        choice(answer(session,101,"wrong"),first,FOREIGN_TO_RU,"cat","кот");
        choice(answer(session,102,"кот"),second,FOREIGN_TO_RU,"cat","кот");
        assertEquals(0,journal.mastery(first.savedId()).score());
        assertEquals(1,journal.learningLemmaCount());
        assertEquals(2,journal.activityDays(DAY.toString(),DAY.toString(),"en").get(0).answers);
        journal.setManualKnown(second.savedId(),true,103);
        assertEquals(1,journal.knownLemmaCount("en"));
        assertEquals(0,journal.learningLemmaCount());
        journal.setManualKnown(second.savedId(),false,104);
        assertEquals(0,journal.knownLemmaCount("en"));
        assertEquals(1,journal.learningLemmaCount());
        assertTrue(room.closeStudy(session,COMPLETED,105));
        assertEquals(2,journal.activityDays(DAY.toString(),DAY.toString(),"en").get(0).answers);
    }

    private StudyJournal.CardSnapshot save(String language,String lemma,String sense,long due,int days) {
        var item = new PersonalDatabase.Saved();
        item.entryId = language + "-" + lemma;
        item.senseId = sense;
        item.answer = "answer";
        long id = room.library().save(item,language);
        if (lemma != null) room.study().setScope(id,language,item.entryId,lemma);
        var card = new PersonalDatabase.Card();
        card.savedId = id;
        card.due = due;
        card.intervalDays = days;
        return new StudyJournal.CardSnapshot(room.library().addCard(card),id,due,days,true);
    }

    private StudyJournal.Answer answer(UUID session,long time,String text) {
        return new StudyJournal.Answer(UUID.randomUUID(),session,UUID.randomUUID(),text,time,DAY);
    }

    private StudyJournal.Result choice(StudyJournal.Answer answer,StudyJournal.CardSnapshot card,
                                        MasteryState.Direction direction,String prompt,String expected) {
        return room.study().recordChoice(answer,card,direction,prompt,expected,dictionary);
    }

    private PersonalDatabase.Collection collectionRow(String language) {
        var row = new PersonalDatabase.Collection();
        row.name = "Words";
        row.targetLang = language;
        return row;
    }

    private long collection(String language) {
        long id = room.library().create(collectionRow(language));
        assertTrue(id > 0);
        return id;
    }

    private long addMember(long collection,long saved) {
        var item = new PersonalDatabase.Member();
        item.collectionId = collection;
        item.savedId = saved;
        return room.library().addMember(item);
    }
}
