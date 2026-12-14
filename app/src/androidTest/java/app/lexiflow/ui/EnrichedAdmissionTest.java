package app.lexiflow.ui;

import android.content.Context;
import android.content.ContextWrapper;
import android.os.SystemClock;
import androidx.lifecycle.SavedStateHandle;
import androidx.lifecycle.ViewModelProvider;
import androidx.room.Room;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import app.lexiflow.R;
import app.lexiflow.data.DictionaryRepository;
import app.lexiflow.data.LocalDictionaryRepository;
import app.lexiflow.data.MasteryState;
import app.lexiflow.data.PersonalDatabase;
import app.lexiflow.data.StudyJournal;
import java.io.File;
import java.io.FileOutputStream;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import org.junit.Test;
import org.junit.runner.RunWith;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.Espresso.pressBack;
import static androidx.test.espresso.action.ViewActions.*;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.ViewMatchers.*;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.is;
import static org.junit.Assert.*;
import static org.junit.Assume.assumeTrue;

@RunWith(AndroidJUnit4.class)
public class EnrichedAdmissionTest {
    private static final String V4 = "44edcacb53eee7646ef86f84787157d6f5a34c69eb669c892e718e6a5bdcdfa4";
    private static final String CREDIT = "LexiFlow editorial draft · AI-assisted";
    private static final String PROBE_NAME = "enriched-upgrade-probe.sqlite";
    private static final LocalDate PROBE_DAY = LocalDate.of(2026,12,3);
    private record Sample(String language, String word, String sense, String translation,
                          String definition, String example, String russian, String usage) {}
    private static final List<Sample> SAMPLES = List.of(
        new Sample("en","office","3df9abc4-6495-5edf-ab8e-e80251405db8","бюро́",
            "A room or building where administrative or professional work is done.",
            "I left the keys at the office.","Я оставил ключи в офисе.","Типичные сочетания: work in an office, at the office."),
        new Sample("de","begleiten","45f2f7d5-0070-544c-b655-2bd1dcf3a619","аккомпанировать",
            "Mit jemandem gehen oder für jemanden musikalisch mitspielen.",
            "Ich begleite dich zum Bahnhof.","Я провожу тебя до вокзала.","jemanden begleiten; begleitet – begleitete – hat begleitet"),
        new Sample("es","día","90084a50-5119-5460-ab01-2c8e37afe96f","день",
            "Período de veinticuatro horas.","El viaje dura un día.","Поездка длится один день.","el día; plural: los días"),
        new Sample("fr","anonyme","c7dbfc54-1b86-5cac-877b-dbd127e4fae0","безымянный",
            "Dont le nom n’est pas connu ou n’est pas indiqué.","Un auteur anonyme a publié ce poème.",
            "Безымянный автор опубликовал это стихотворение.","masculin et féminin: anonyme; pluriel: anonymes"),
        new Sample("it","architetto","9e2c48e3-2beb-5e37-96ad-bf3cec7c8612","архитектор",
            "Professionista che progetta edifici o spazi.","L’architetto ha presentato il progetto della scuola.",
            "Архитектор представил проект школы.","l’architetto (m.); plurale: gli architetti"));

    @Test public void browsesApprovedArticlesInAllLanguages() throws Exception {
        requireEnrichedRun();
        var target = context();
        var dictionary = load(target);
        try (var scenario = ActivityScenario.launch(MainActivity.class)) {
            assertActive(dictionary);
            var originalLanguage = new String[1];
            scenario.onActivity(activity -> originalLanguage[0] = model(activity).studyLanguage());
            if ("app.lexiflow.stage2demo".equals(target.getPackageName())
                    && !onActivity(scenario,FoundationViewModel::demoEditionChosen)) {
                onView(withText(R.string.demo_choose_free)).perform(click());
            }
            try {
                await(() -> onActivity(scenario,model -> model.availableStatisticsLanguages().size()==5));
                capture("home-demo");
                for (var sample : SAMPLES) {
                    var hit = hit(dictionary,sample);
                    var sense = ArticleDisplay.selectedSense(dictionary.entry(hit.entryId()),sample.sense());
                    assertEquals(sample.translation(),sense.translations().get(0));
                    assertTrue(sense.metadata().stream().anyMatch(row -> row.kind().equals("definition")
                            && row.value().equals(sample.definition()) && row.language().equals(sample.language())
                            && row.attribution().contains(CREDIT)));
                    assertTrue(sense.examples().stream().anyMatch(row -> row.body().equals(sample.example())
                            && row.translation().equals(sample.russian()) && row.attribution().contains(CREDIT)));
                    scenario.onActivity(activity -> {
                        var model = model(activity);
                        assertTrue(model.selectLanguage(sample.language()));
                        if (model.reverse()) model.toggleDirection();
                    });
                    onView(withId(R.id.query)).perform(scrollTo(),replaceText(sample.word()),closeSoftKeyboard());
                    await(() -> onActivity(scenario,model -> {
                        var view = model.dictionaryView.getValue();
                        return view != null && view.hits().stream().anyMatch(h -> sample.sense().equals(h.senseId()));
                    }));
                    if ("en".equals(sample.language())) defenceCapture("search");
                    onView(withTagValue(is((Object) sample.sense()))).perform(scrollTo(),click());
                    await(() -> onActivity(scenario,model -> {
                        var view = model.dictionaryView.getValue();
                        return view != null && view.entry()!=null && view.entry().id().equals(hit.entryId());
                    }));
                    checkArticle(sample,true);
                    contains(sample.definition());
                    capture(sample.language()+"-"+sample.word());
                    onView(withText(R.string.article_sources)).perform(scrollTo(),click());
                    contains(CREDIT);
                    pressBack();
                }
            } finally {
                scenario.onActivity(activity -> model(activity).selectLanguage(originalLanguage[0]));
            }
        } finally { dictionary.close(); }
    }

    @Test public void retainsSavedExactSenseCollectionAndProgressAcrossActivation() {
        boolean seed = "seed".equals(InstrumentationRegistry.getArguments().getString("enrichedPhase"));
        if (!seed) requireEnrichedRun();
        var target = context();
        var sample = SAMPLES.get(2);
        var dictionary = load(target);
        var db = Room.databaseBuilder(target,PersonalDatabase.class,PROBE_NAME).build();
        try {
            if (seed) assertEquals(V4,dictionary.corpusManifestSha256());
            else assertActive(dictionary);
            var hit = hit(dictionary,sample);
            var library = db.library();
            if (seed && library.savedId(hit.entryId(),hit.senseId())==0) {
                var item = saved(hit);
                item.note = "Exact reference upgrade probe";
                long card = library.learn(item,1,sample.language());
                var collection = new PersonalDatabase.Collection();
                collection.name = "Upgrade probe";
                collection.targetLang = sample.language();
                var member = new PersonalDatabase.Member();
                member.collectionId = library.create(collection);
                assertEquals(1,member.collectionId);
                member.savedId = library.savedId(hit.entryId(),hit.senseId());
                assertTrue(library.addMember(member)>0);
                var journal = db.study();
                var session = journal.startSession(sample.language(),1);
                var exercise = library.quizExercise(card);
                var snapshot = new StudyJournal.CardSnapshot(card,member.savedId,exercise.due,
                        exercise.intervalDays,true);
                var answer = new StudyJournal.Answer(UUID.randomUUID(),session,UUID.randomUUID(),
                        sample.translation(),2,PROBE_DAY);
                assertTrue(journal.recordExercise(answer,snapshot,MasteryState.Kind.CHOICE,
                        MasteryState.Direction.FOREIGN_TO_RU,sample.word(),sample.translation(),dictionary).correct());
                db.setManualKnown(item,dictionary,sample.language(),true,3);
            }
            var item = library.savedPage(2,0).get(0);
            assertEquals(hit.entryId(),item.entryId);
            assertEquals(sample.sense(),item.senseId);
            assertEquals("Exact reference upgrade probe",item.note);
            assertEquals(1,library.collectionSize(1));
            assertEquals(1,db.study().knownLemmaCount(sample.language()));
            assertEquals(1,db.study().mastery(item.id).score());
            assertEquals(1,db.study().activityDays(PROBE_DAY.toString(),PROBE_DAY.toString(),sample.language()).get(0).answers);
        } finally {
            db.close();
            dictionary.close();
        }
    }

    @Test public void incorrectAnswerRendersTheSameEnrichedSense() throws Exception {
        requireEnrichedRun();
        var target = context();
        var test = InstrumentationRegistry.getInstrumentation();
        String prefix = "enriched-answer-"+UUID.randomUUID()+"-";
        var isolated = new ContextWrapper(target) {
            @Override public Context getApplicationContext() { return this; }
            @Override public File getDatabasePath(String name) { return target.getDatabasePath(prefix+name); }
            @Override public android.content.SharedPreferences getSharedPreferences(String name,int mode) {
                return target.getSharedPreferences(prefix+name,mode);
            }
        };
        var state = new SavedStateHandle();
        var probe = new FoundationViewModel(state);
        var sample = SAMPLES.get(2);
        // Keep only the immutable hit while the activity and isolated learner load their stores.
        DictionaryRepository.Hit hit;
        var dictionary = load(target);
        try {
            assertActive(dictionary);
            hit = hit(dictionary,sample);
        } finally {
            dictionary.close();
        }
        try (var scenario = ActivityScenario.launch(MainActivity.class)) {
            long now = System.currentTimeMillis();
            long card;
            long saved;
            UUID session;
            test.runOnMainSync(() -> {
                probe.connect(isolated);
                probe.refresh(false);
            });
            await(() -> {
                var ready = new java.util.concurrent.atomic.AtomicBoolean();
                test.runOnMainSync(() -> {
                    var view = probe.dictionaryView.getValue();
                    ready.set(view != null && view.status()==DictionaryRepository.Status.AVAILABLE);
                });
                return ready.get();
            });
            var db = PersonalDatabase.open(isolated);
            try {
                card = db.library().learn(saved(hit),now,sample.language());
                saved = db.library().savedId(hit.entryId(),hit.senseId());
                var sibling = new PersonalDatabase.Saved();
                sibling.entryId = hit.entryId();
                sibling.senseId = "isolated-sibling";
                sibling.spelling = hit.spelling();
                sibling.answer = "дневное время";
                db.library().save(sibling,sample.language());
                assertEquals(1,db.library().edit(saved,"Личный вариант","Точная заметка"));
                assertTrue(db.library().exactSaved(hit.entryId(),sibling.senseId).custom.isEmpty());
                session = db.study().startSession(sample.language(),now);
            } finally { db.close(); }
            var word = new QuizSession.Word(card,saved,now,0,sample.word(),sample.language(),true,
                    hit.entryId(),hit.senseId(),false);
            var question = new QuizSession.Question(word,false,sample.word(),sample.translation(),
                    List.of(sample.translation(),"заведомо неверный ответ"),false);
            var quiz = new QuizSession(1,List.of(question));
            quiz.attachStudy(session);
            test.runOnMainSync(() -> {
                probe.selectLanguage(sample.language());
                probe.open(Screen.STUDY);
                state.set("quiz",quiz);
                probe.answerQuiz(1);
            });
            await(() -> {
                var answered = new java.util.concurrent.atomic.AtomicBoolean();
                test.runOnMainSync(() -> answered.set(quiz.hasAnswer() && probe.answerArticle()!=null));
                return answered.get();
            });
            var modelField = MainActivity.class.getDeclaredField("model");
            var render = MainActivity.class.getDeclaredMethod("render");
            modelField.setAccessible(true);
            render.setAccessible(true);
            try {
                scenario.onActivity(activity -> renderWith(activity,probe,modelField,render));
                contains(target.getString(R.string.quiz_incorrect));
                checkArticle(sample,false);
                contains("Личный вариант");
                contains("Точная заметка");
                onView(withText(R.string.personal_edit_details)).perform(scrollTo(),click());
                onView(withId(R.id.edit_saved_translation)).check(matches(withText("Личный вариант")));
                capture("personal-editor");
                onView(withId(R.id.edit_saved_translation)).perform(replaceText(""),closeSoftKeyboard());
                onView(withText(R.string.save)).perform(click());
                await(() -> {
                    var updated = new java.util.concurrent.atomic.AtomicBoolean();
                    test.runOnMainSync(() -> updated.set(probe.answerArticle().personalEntry().custom.isEmpty()));
                    return updated.get();
                });
                var reopened = PersonalDatabase.open(isolated);
                try {
                    var item = reopened.library().exactSaved(hit.entryId(),hit.senseId());
                    assertEquals("",item.custom);
                    assertEquals("Точная заметка",item.note);
                    assertEquals(sample.translation(),item.answer);
                } finally { reopened.close(); }
                scenario.onActivity(activity -> renderWith(activity,probe,modelField,render));
                contains(sample.definition());
                capture("incorrect-answer-es");
                onView(withId(R.id.study_next)).perform(click());
                await(() -> {
                    var finished = new java.util.concurrent.atomic.AtomicBoolean();
                    test.runOnMainSync(() -> finished.set(quiz.finished() && quiz.saved()));
                    return finished.get();
                });
                scenario.onActivity(activity -> renderWith(activity,probe,modelField,render));
                onView(withText(R.string.open_progress)).perform(scrollTo()).check(matches(isDisplayed()));
                capture("session-result");
                test.runOnMainSync(() -> {
                    probe.open(Screen.REVIEW);
                    probe.startFlashcards();
                });
                await(() -> {
                    var ready = new java.util.concurrent.atomic.AtomicBoolean();
                    test.runOnMainSync(() -> ready.set(probe.flashcards()!=null && probe.flashcards().current()!=null));
                    return ready.get();
                });
                scenario.onActivity(activity -> renderWith(activity,probe,modelField,render));
                capture("flashcard-front");
                onView(withText(R.string.editorial_flip)).perform(scrollTo(),click());
                onView(withText(R.string.flashcards_show_word)).check(matches(isDisplayed()));
                capture("flashcard-back");
                onView(withText(R.string.editorial_again)).perform(click());
                onView(withText(R.string.editorial_next_card)).perform(click());
            } finally {
                scenario.onActivity(activity -> renderWith(activity,model(activity),modelField,render));
            }
        } finally {
            test.runOnMainSync(probe::onCleared);
        }
    }

    private static void renderWith(MainActivity activity,FoundationViewModel model,
                                   java.lang.reflect.Field field,java.lang.reflect.Method method) {
        try {
            field.set(activity,model);
            method.invoke(activity);
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        }
    }

    private static void checkArticle(Sample sample,boolean checkAttribution) {
        onView(withId(R.id.article_translation)).perform(scrollTo())
                .check(matches(withText(TranslationDisplay.russian(sample.translation()))));
        contains(sample.definition());
        contains(sample.example());
        contains(sample.russian());
        onView(withText(R.string.article_more)).perform(scrollTo(),click());
        contains(sample.usage());
        if (checkAttribution) onView(withText(R.string.article_sources)).perform(scrollTo())
                .check(matches(isDisplayed()));
    }

    private static void contains(String text) {
        onView(withText(containsString(text))).perform(scrollTo()).check(matches(isDisplayed()));
    }

    static void defenceCapture(String label) {
        if (!"true".equals(InstrumentationRegistry.getArguments().getString("defenceScreenshots"))) return;
        try {
            capture(label);
        } catch (Exception error) {
            throw new AssertionError(error);
        }
    }

    static void capture(String label) throws Exception {
        if (!"true".equals(InstrumentationRegistry.getArguments().getString("enrichedScreenshots"))) return;
        boolean defence = "true".equals(InstrumentationRegistry.getArguments().getString("defenceScreenshots"));
        var directory = new File(context().getExternalFilesDir(null),defence ? "defence-20261214" : "enriched-evidence");
        if (defence) {
            android.os.SystemClock.sleep(400);
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        }
        assertTrue(directory.isDirectory() || directory.mkdirs());
        var bitmap = InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot();
        assertNotNull(bitmap);
        try (var file = new FileOutputStream(new File(directory,label+".png"))) {
            assertTrue(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,file));
        } finally {
            bitmap.recycle();
        }
    }

    private static DictionaryRepository.Hit hit(LocalDictionaryRepository dictionary,Sample sample) {
        return dictionary.search(sample.word(),false,sample.language()).stream()
                .filter(row -> sample.sense().equals(row.senseId())).findFirst().orElseThrow();
    }

    private static PersonalDatabase.Saved saved(DictionaryRepository.Hit row) {
        var item = new PersonalDatabase.Saved();
        item.entryId = row.entryId();
        item.senseId = row.senseId();
        item.spelling = row.spelling();
        item.answer = row.translation();
        return item;
    }

    private static Context context() {
        return InstrumentationRegistry.getInstrumentation().getTargetContext();
    }

    private static LocalDictionaryRepository load(Context target) {
        var dictionary = new LocalDictionaryRepository(target);
        dictionary.load();
        assertEquals(DictionaryRepository.Status.AVAILABLE,dictionary.status());
        return dictionary;
    }

    private static void assertActive(LocalDictionaryRepository dictionary) {
        String pin = InstrumentationRegistry.getArguments().getString("enrichedManifest");
        assertNotNull("Pass the SHA-256 of the enriched manifest",pin);
        assertNotEquals(V4,pin);
        assertEquals(pin,dictionary.corpusManifestSha256());
        assertEquals(LocalDictionaryRepository.MULTILINGUAL_PILOT,dictionary.corpusVersion());
        assertFalse(dictionary.isSynthetic());
    }

    private static void requireEnrichedRun() {
        assumeTrue("Requires the pinned enriched APK",
                InstrumentationRegistry.getArguments().getString("enrichedManifest") != null);
    }

    private static FoundationViewModel model(MainActivity activity) {
        return new ViewModelProvider(activity).get(FoundationViewModel.class);
    }

    private static boolean onActivity(ActivityScenario<MainActivity> scenario,
            java.util.function.Predicate<FoundationViewModel> ready) {
        var result = new java.util.concurrent.atomic.AtomicBoolean();
        scenario.onActivity(activity -> result.set(ready.test(model(activity))));
        return result.get();
    }

    private static void await(BooleanSupplier predicate) {
        long deadline = SystemClock.elapsedRealtime()+120_000;
        while (SystemClock.elapsedRealtime()<deadline) {
            if (predicate.getAsBoolean()) return;
            SystemClock.sleep(100);
        }
        fail("Timed out waiting for enriched article");
    }
}
