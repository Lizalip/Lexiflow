package app.lexiflow.data;

import androidx.room.Room;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import java.time.LocalDate;
import java.util.Set;
import java.util.UUID;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;
import static org.junit.Assume.assumeTrue;

@RunWith(AndroidJUnit4.class)
public class LanguageDictionaryTest {
    @Test public void validatesPinnedFixtureAndScopesSearchSavesQueuesAndMastery() {
        var context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assumeTrue("isolated languagecheck required","app.lexiflow.languagecheck".equals(context.getPackageName()));
        var dictionary = new LocalDictionaryRepository(context);
        var db = Room.inMemoryDatabaseBuilder(context,PersonalDatabase.class).build();
        try {
            dictionary.load();
            assertEquals(DictionaryRepository.Status.AVAILABLE,dictionary.status());
            assertEquals(StudyLanguages.SUPPORTED,dictionary.installedLanguages());
            assertTrue(dictionary.isSynthetic());
            var building = dictionary.search("здание",true,"en");
            assertEquals("building",building.get(0).spelling());
            assertTrue(building.stream().allMatch(row -> "en".equals(row.language())));
            var german = dictionary.search("здание",true,"de");
            assertEquals("Gebäude",german.get(0).spelling());
            assertTrue(german.stream().allMatch(row -> "de".equals(row.language())));
            for (String code : Set.of("es","fr","it")) {
                var hits = dictionary.search("здание",true,code);
                assertEquals(1,hits.size());
                assertEquals(code,hits.get(0).language());
                assertEquals(hits.get(0).senseId(),dictionary.search(hits.get(0).spelling(),false,code).get(0).senseId());
            }
            var streets = dictionary.search("STRASSE",false,"de");
            assertEquals(2,streets.size());
            assertEquals("Straße",streets.get(0).spelling());
            assertEquals("phrase",streets.get(1).pos());
            var senses = dictionary.entry(streets.get(0).entryId()).senses();
            assertEquals(senses.get(0).id(),senses.get(1).parentSenseId());
            assertEquals("phrase",senses.get(1).pos());
            assertTrue(dictionary.search("STRASSE",false,"en").stream().noneMatch(row -> "de".equals(row.language())));
            assertEquals("strasse",SearchNormalization.normalize("Straße"));
            assertEquals("über",SearchNormalization.normalize("U\u0308BER"));
            assertEquals("зда́ние",SearchNormalization.normalize(" ЗДА́НИЕ "));

            var library = db.library();
            long enCard = library.learn(saved(building.get(0)),1,"en");
            long deCard = library.learn(saved(german.get(0)),1,"de");
            assertEquals(1,library.scopedSavedCount("en",false,null));
            assertEquals(1,library.scopedSavedCount("de",false,null));
            assertEquals(enCard,library.quizQueue(1,0,0,40,"en").get(0).id);
            assertEquals(deCard,library.quizQueue(1,0,0,40,"de").get(0).id);
            var exercise = library.quizExercise(deCard);
            var journal = db.study();
            var session = journal.startSession("de",1);
            var now = LocalDate.of(2026,12,2);
            String selected = german.get(0).translation();
            var answer = new StudyJournal.Answer(UUID.randomUUID(),session,UUID.randomUUID(),selected,2,now);
            var snapshot = new StudyJournal.CardSnapshot(deCard,exercise.savedId,exercise.due,
                    exercise.intervalDays,true);
            assertTrue(journal.recordExercise(answer,snapshot,MasteryState.Kind.CHOICE,
                    MasteryState.Direction.FOREIGN_TO_RU,"Gebäude",selected,dictionary).correct());
            assertEquals(1,journal.mastery(exercise.savedId).score());
            assertEquals(1,journal.learningLemmaCount("de"));
            assertEquals(0,journal.learningLemmaCount("en"));
            db.setManualKnown(saved(german.get(0)),dictionary,"de",true,3);
            assertEquals(1,journal.knownLemmaCount("de"));
            assertEquals(0,journal.knownLemmaCount("en"));
            assertEquals(1,journal.activityDays(now.toString(),now.toString(),"de").get(0).answers);
            for (String code : Set.of("es","fr","it")) {
                var hit = dictionary.search("здание",true,code).get(0);
                var item = saved(hit);
                long card = library.learn(item,4,code);
                assertEquals(card,library.quizQueue(4,0,0,40,code).get(0).id);
                var collection = new PersonalDatabase.Collection();
                collection.name = "Fixture";
                collection.targetLang = code;
                long collectionId = library.create(collection);
                var member = new PersonalDatabase.Member();
                member.collectionId = collectionId;
                member.savedId = exercise.savedId;
                assertEquals(-1,library.addMember(member));
                member.savedId = library.savedId(item.entryId,item.senseId);
                assertTrue(library.addMember(member)>0);
                assertEquals(1,library.collectionSize(collectionId));
                assertEquals(1,library.scopedSavedCount(code,false,null));
                db.setManualKnown(item,dictionary,code,true,5);
                assertEquals(1,journal.knownLemmaCount(code));
                assertTrue(journal.activityDays(now.toString(),now.toString(),code).isEmpty());
            }
        } finally {
            db.close();
            dictionary.close();
        }
    }

    private static PersonalDatabase.Saved saved(DictionaryRepository.Hit hit) {
        var row = new PersonalDatabase.Saved();
        row.entryId = hit.entryId();
        row.senseId = hit.senseId();
        row.spelling = hit.spelling();
        row.answer = hit.translation();
        return row;
    }
}
