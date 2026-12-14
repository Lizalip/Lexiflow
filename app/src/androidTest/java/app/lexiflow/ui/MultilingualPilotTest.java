package app.lexiflow.ui;

import android.content.Context;
import android.content.res.Configuration;
import android.os.SystemClock;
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
import app.lexiflow.data.StudyLanguages;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.function.Predicate;
import org.junit.Test;
import org.junit.runner.RunWith;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.*;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.ViewMatchers.*;
import static org.hamcrest.Matchers.is;
import static org.junit.Assert.*;
import static org.junit.Assume.assumeTrue;

@RunWith(AndroidJUnit4.class)
public class MultilingualPilotTest {
    @Test public void englishCollections() { verifyCollections("en",5); }
    @Test public void germanCollections() { verifyCollections("de",3); }
    @Test public void spanishCollections() { verifyCollections("es",3); }
    @Test public void frenchCollections() { verifyCollections("fr",2); }
    @Test public void italianCollections() { verifyCollections("it",3); }

    private void verifyCollections(String language,int count) {
        var target = editionContext();
        var dictionary = load(target);
        var db = Room.inMemoryDatabaseBuilder(target,PersonalDatabase.class).build();
        try {
            assertPilot(dictionary);
            var topics = CuratedCollections.load(dictionary);
            assertEquals(16,topics.size());
            long start = SystemClock.elapsedRealtime();
                var scoped = topics.stream().filter(topic -> language.equals(topic.language()))
                        .collect(java.util.stream.Collectors.toList());
                assertEquals(count,scoped.size());
                for (var topic : scoped) {
                    assertTrue(topic.words().size() >= 7 && topic.words().size() <= 15);
                    assertEquals(topic.words().size(),topic.words().stream()
                            .map(word -> word.entry().spelling()).distinct().count());
                    var exercises = new java.util.ArrayList<PersonalDatabase.Exercise>();
                    for (var word : topic.words()) {
                        assertEquals(language,word.entry().language());
                        assertFalse(word.sense().attribution().isEmpty());
                        var item = new PersonalDatabase.Saved();
                        item.entryId = word.entry().id();
                        item.senseId = word.sense().id();
                        item.spelling = word.entry().spelling();
                        item.answer = String.join(" · ",ArticleDisplay.translations(word.sense(),true));
                        exercises.add(db.library().quizExercise(db.library().learn(item,1,language)));
                    }
                    var quiz = QuizFactory.create(dictionary,exercises,StudySettings.FREE,Map.of(),new Random(24));
                    assertNotNull("Empty practice queue for "+target.getString(topic.title()),quiz.question());
                    assertEquals(language,quiz.question().word().language());
                }
            android.util.Log.i("LexiFlowCollections",language+": "+count+" queues, "
                    +(SystemClock.elapsedRealtime()-start)+" ms");
        } finally {
            db.close();
            dictionary.close();
        }
    }

    @Test public void editorialTabsShowEveryTopicAfterLanguageSwitchAndRestart() {
        var target = editionContext();
        var initial = new String[1];
        var selection = new boolean[1];
        var queries = new java.util.LinkedHashMap<String,String>();
        try {
            try (var scenario = ActivityScenario.launch(MainActivity.class)) {
                if ("app.lexiflow.stage2demo".equals(target.getPackageName())
                        && !onActivity(scenario,FoundationViewModel::demoEditionChosen)) {
                    onView(withText(R.string.demo_choose_free)).perform(click());
                }
                await(scenario,m -> pilotReady(m) && m.curatedCollections.getValue() != null);
                scenario.onActivity(activity -> {
                    initial[0] = model(activity).studyLanguage();
                    selection[0] = model(activity).editorialDecks();
                });
                for (String code : List.of("en","de","es","fr","it","en")) {
                    verifyVisibleCatalog(scenario,code,queries);
                    androidx.test.espresso.Espresso.pressBack();
                }
            }
            try (var restarted = ActivityScenario.launch(MainActivity.class)) {
                await(restarted,m -> pilotReady(m) && m.curatedCollections.getValue() != null);
                assertTrue(onActivity(restarted,m -> "en".equals(m.studyLanguage())));
                verifyVisibleCatalog(restarted,"en",queries);
            }
        } finally {
            if (initial[0] != null) {
                try (var restored = ActivityScenario.launch(MainActivity.class)) {
                    await(restored,MultilingualPilotTest::pilotReady);
                    restored.onActivity(activity -> {
                        var model = model(activity);
                        queries.forEach((code,draft) -> {
                            model.selectLanguage(code);
                            model.setQuery(draft);
                        });
                        model.selectLanguage(initial[0]);
                        model.showEditorialDecks(selection[0]);
                    });
                }
            }
        }
    }

    private static void verifyVisibleCatalog(ActivityScenario<MainActivity> scenario,String code,
                                              Map<String,String> queries) {
        var labels = Map.of("en","Английский","de","Немецкий","es","Испанский","fr","Французский","it","Итальянский");
        onView(withId(R.id.study_language)).perform(scrollTo(),click());
        if ("de".equals(code)) EnrichedAdmissionTest.defenceCapture("language-selection");
        onView(withText(labels.get(code))).perform(click());
        scenario.onActivity(activity -> queries.putIfAbsent(code,model(activity).query()));
        onView(withId(R.id.query)).perform(replaceText(""),closeSoftKeyboard());
        onView(withId(R.id.home_collections)).perform(scrollTo(),click());
        await(scenario,m -> m.personalView.getValue() != null && m.personalView.getValue().screen() == Screen.COLLECTIONS);
        onView(withText(R.string.editorial_editor_decks)).perform(scrollTo(),click());
        if ("en".equals(code)) EnrichedAdmissionTest.defenceCapture("editorial-collections");
        scenario.onActivity(activity -> {
            var rows = (android.widget.LinearLayout)activity.findViewById(R.id.results);
            int cards = 0;
            for (int i = 0; i < rows.getChildCount(); i++) {
                if (rows.getChildAt(i) instanceof com.google.android.material.card.MaterialCardView) cards++;
            }
            assertEquals(Map.of("en",5,"de",3,"es",3,"fr",2,"it",3).get(code).intValue(),cards);
        });
    }

    @Test public void demoTeacherNavigationTracksRoleAndLeavesRestrictedScreen() throws Exception {
        var target = editionContext();
        assumeTrue("Demo edition required","app.lexiflow.stage2demo".equals(target.getPackageName()));
        try (var scenario = ActivityScenario.launch(MainActivity.class)) {
            if (!onActivity(scenario,FoundationViewModel::demoEditionChosen)) {
                onView(withText(R.string.demo_choose_free)).perform(click());
            }
            await(scenario,MultilingualPilotTest::pilotReady);
            boolean teacher = onActivity(scenario,FoundationViewModel::demoTeacher);
            boolean premium = onActivity(scenario,m -> m.studySettings().premium());
            try {
                scenario.onActivity(activity -> model(activity).chooseDemoEdition(true,true));
                scenario.recreate();
                onView(withId(R.id.teacher)).perform(click());
                assertTrue(onActivity(scenario,m -> m.screen() == Screen.TEACHER));
                EnrichedAdmissionTest.defenceCapture("teacher-dashboard");
                onView(withId(R.id.navigation)).check(matches(isDisplayed()));
                onView(withText(R.string.guest_assign_collection)).perform(scrollTo(),click());
                onView(withText(R.string.language_english)).perform(click());
                onView(withText(R.string.teacher_new_collection)).check(matches(isDisplayed()));
                onView(withText(R.string.teacher_open_editorial)).check(matches(isDisplayed()));
                EnrichedAdmissionTest.capture("teacher-selection");
                onView(withText(android.R.string.cancel)).perform(click());
                scenario.onActivity(activity -> model(activity).chooseDemoEdition(true,false));
                scenario.recreate();
                assertTrue(onActivity(scenario,m -> m.screen() == Screen.PROFILE));
                scenario.onActivity(activity -> {
                    var menu = ((com.google.android.material.bottomnavigation.BottomNavigationView)
                            activity.findViewById(R.id.navigation)).getMenu();
                    assertFalse(menu.findItem(R.id.teacher).isVisible());
                    model(activity).open(Screen.TEACHER);
                    assertEquals(Screen.PROFILE,model(activity).screen());
                });
            } finally {
                scenario.onActivity(activity -> model(activity).chooseDemoEdition(premium,teacher));
            }
        }
    }

    @Test public void teacherCopiesAndAssignsAnotherLanguageWhileStudyIsPaused() throws Exception {
        var target = editionContext();
        assumeTrue("Demo edition required","app.lexiflow.stage2demo".equals(target.getPackageName()));
        String prefix = "teacher-study-probe-"+UUID.randomUUID()+"-";
        var isolated = new android.content.ContextWrapper(target) {
            @Override public Context getApplicationContext() { return this; }
            @Override public java.io.File getDatabasePath(String name) { return target.getDatabasePath(prefix+name); }
            @Override public android.content.SharedPreferences getSharedPreferences(String name,int mode) {
                return target.getSharedPreferences(prefix+name,mode);
            }
        };
        var state = new androidx.lifecycle.SavedStateHandle();
        var model = new FoundationViewModel(state);
        var main = InstrumentationRegistry.getInstrumentation();
        var ready = new java.util.concurrent.CountDownLatch(1);
        androidx.lifecycle.Observer<List<CuratedCollections.Collection>> loaded = topics -> ready.countDown();
        main.runOnMainSync(() -> {
            model.connect(isolated);
            model.curatedCollections.observeForever(loaded);
            model.refresh(false);
        });
        try {
            assertTrue("Editorial catalog unavailable",ready.await(120,java.util.concurrent.TimeUnit.SECONDS));
            var completed = new java.util.concurrent.CountDownLatch(1);
            var word = new QuizSession.Word(1,1,1,0,"book","en");
            var question = new QuizSession.Question(word,false,"book","книга",List.of("книга","дом"),false);
            var quiz = new QuizSession(2,List.of(question,question));
            quiz.answer(0,new Random(3));
            quiz.advance();
            var session = UUID.randomUUID();
            quiz.attachStudy(session);
            var student = new GuestApi.Link("demo","Student");
            main.runOnMainSync(() -> {
                model.chooseDemoEdition(true,true);
                model.open(Screen.TEACHER);
                state.set("quiz",quiz);
                assertFalse(model.selectLanguage("de"));
                model.demoAssignments.observeForever(rows -> { if (!rows.isEmpty()) completed.countDown(); });
                var topic = model.curatedCollections.getValue().stream().filter(row -> row.language().equals("de"))
                        .findFirst().orElseThrow();
                model.copyTeacherCollection(topic,"Teacher probe",
                        () -> model.assignmentCollections("de",rows ->
                                model.createAssignment(student,rows.get(0).id(),"de")));
            });
            assertTrue("Teacher assignment did not reach Demo cabinet",
                    completed.await(30,java.util.concurrent.TimeUnit.SECONDS));
            main.runOnMainSync(() -> {
                assertSame(quiz,model.quiz());
                assertEquals(session,quiz.studyId());
                assertEquals(1,quiz.answered());
                assertEquals(1,quiz.position());
                assertEquals("en",model.studyLanguage());
                var assignment = model.demoAssignments.getValue().get(0);
                assertEquals("de",assignment.language());
                assertEquals(7,assignment.words().size());
                assertEquals(Screen.TEACHER,model.screen());
            });
        } finally {
            main.runOnMainSync(() -> {
                model.curatedCollections.removeObserver(loaded);
                model.onCleared();
            });
        }
    }

    @Test public void articleFilterChangesCarouselAndLibraryRemainsReachable() {
        var target = editionContext();
        try (var scenario = ActivityScenario.launch(MainActivity.class)) {
            if ("app.lexiflow.stage2demo".equals(target.getPackageName())
                    && !onActivity(scenario,FoundationViewModel::demoEditionChosen)) {
                onView(withText(R.string.demo_choose_free)).perform(click());
            }
            await(scenario,MultilingualPilotTest::pilotReady);
            onView(withId(R.id.query)).perform(replaceText(""),closeSoftKeyboard());
            onView(withId(R.id.home_filter_all)).check(matches(isChecked()));
            onView(withId(R.id.home_filter_methods)).perform(scrollTo(),click());
            onView(withId(R.id.home_filter_methods)).check(matches(isChecked()));
            onView(withId(R.id.home_filter_all)).check(matches(isNotChecked()));
            onView(withId(R.id.home_filter_app)).perform(scrollTo(),click());
            onView(withId(R.id.home_filter_app)).check(matches(isChecked()));
            onView(withId(R.id.home_filter_app)).perform(click());
            onView(withId(R.id.home_filter_app)).check(matches(isChecked()));
            onView(withText(R.string.guide_lexiflow)).check(matches(withEffectiveVisibility(Visibility.VISIBLE)));
            onView(withText(R.string.guide_spacing)).check(androidx.test.espresso.assertion.ViewAssertions.doesNotExist());
            long openedAt = SystemClock.elapsedRealtime();
            onView(withText(R.string.guide_lexiflow)).perform(scrollTo(),click());
            await(scenario,m -> m.screen() == Screen.GUIDES && m.selectedGuide() == R.string.guide_lexiflow);
            android.util.Log.i("LexiFlowGuides","Single title tap opened guide in "
                    +(SystemClock.elapsedRealtime()-openedAt)+" ms including Espresso");
            onView(withText(R.string.home_all_articles)).perform(scrollTo(),click());
            assertTrue(onActivity(scenario,m -> m.screen() == Screen.GUIDES && m.selectedGuide() == 0));
            androidx.test.espresso.Espresso.pressBack();
            onView(withText(R.string.home_all_articles)).perform(scrollTo(),click());
            assertTrue(onActivity(scenario,m -> m.screen() == Screen.GUIDES));
            androidx.test.espresso.Espresso.pressBack();
            onView(withId(R.id.home_filter_app)).check(matches(isChecked()));
            scenario.recreate();
            onView(withId(R.id.home_filter_app)).check(matches(isChecked()));
            onView(withId(R.id.home_filter_all)).perform(scrollTo(),click());
            onView(withId(R.id.home_filter_all)).check(matches(isChecked()));
        }
    }

    private record Sample(String language, String query, String spelling, String translation,
                          String pos, String senseId) {}

    private static final List<Sample> SAMPLES = List.of(
            new Sample("en","book","book","книга","n",null),
            new Sample("de","U\u0308BER","über","над","preposition","85fad39a-181b-5e65-ad75-028d12865942"),
            new Sample("es","DI\u0301A","día","день","n","90084a50-5119-5460-ab01-2c8e37afe96f"),
            new Sample("fr","ANNE\u0301E","année","год","n","5d295ea5-9ca3-5b96-8368-6cf42d90da61"),
            new Sample("it","CITTA\u0300","città","город","n","d52f728d-511e-5174-9e1d-0dd2046b03ac"));

    @Test public void retainsEnglishLibraryAcrossInPlaceApkUpgrade() {
        String phase = InstrumentationRegistry.getArguments().getString("pilotUpgrade");
        assumeTrue("seed or verify phase required","seed".equals(phase) || "verify".equals(phase));
        var target = editionContext();
        var dictionary = load(target);
        var db = Room.databaseBuilder(target,PersonalDatabase.class,"p3d1-upgrade-test.sqlite").build();
        try {
            var sample = SAMPLES.get(0);
            var hit = find(dictionary,sample);
            var library = db.library();
            if ("seed".equals(phase)) {
                assertEquals(java.util.Set.of("en"),dictionary.installedLanguages());
                if (library.savedId(hit.entryId(),hit.senseId())==0) {
                    var item = saved(hit,sample.translation());
                    item.note = "P3D1 upgrade probe";
                    library.learn(item,1);
                    db.setManualKnown(item,dictionary,"en",true,2);
                }
            } else {
                assertPilot(dictionary);
                assertEquals(1,library.scopedSavedCount("en",false,null));
                assertEquals(0,library.scopedSavedCount("de",false,null));
            }
            var oldRows = library.savedPage(2,0);
            assertEquals(1,oldRows.size());
            var item = oldRows.get(0);
            assertEquals(hit.entryId(),item.entryId);
            assertEquals(hit.senseId(),item.senseId);
            assertEquals("P3D1 upgrade probe",item.note);
            assertEquals(1,db.study().knownLemmaCount("en"));
        } finally {
            db.close();
            dictionary.close();
        }
    }

    @Test public void searchesRealSensesAndStudiesInIsolatedLanguageQueues() {
        var target = editionContext();
        var db = Room.inMemoryDatabaseBuilder(target,PersonalDatabase.class).build();
        var dictionary = load(target);
        try {
            assertPilot(dictionary);
            var journal = db.study();
            var library = db.library();
            var today = LocalDate.now();
            long enSaved = 0;
            for (var sample : SAMPLES) {
                var hit = find(dictionary,sample);
                assertTrue(dictionary.search(sample.translation(),true,sample.language()).stream()
                        .anyMatch(row -> hit.senseId().equals(row.senseId())));
                var entry = dictionary.entry(hit.entryId());
                assertEquals(sample.spelling(),entry.spelling());
                assertEquals(sample.language(),entry.language());
                var sense = entry.senses().stream().filter(row -> row.id().equals(hit.senseId()))
                        .findFirst().orElseThrow(AssertionError::new);
                assertTrue(sense.translations().contains(sample.translation()));
                if (sample.senseId() != null) {
                    assertEquals(sample.pos(),sense.pos());
                    assertTrue(sense.attribution().contains("FreeDict"));
                    assertTrue(sense.attribution().contains("CC BY-SA"));
                }

                var item = saved(hit,sample.translation());
                long card = library.learn(item,1,sample.language());
                var queue = library.quizQueue(1,0,0,40,sample.language());
                assertEquals(1,queue.size());
                assertEquals(card,queue.get(0).id);
                var exercise = queue.get(0);
                assertEquals(1,library.scopedSavedCount(sample.language(),false,null));
                assertEquals(1,library.scopedSavedCount(sample.language(),false,null,1));
                assertEquals(0,library.scopedSavedCount(sample.language(),false,null,2));
                var collection = new PersonalDatabase.Collection();
                collection.name = "P3D1";
                collection.targetLang = sample.language();
                var member = new PersonalDatabase.Member();
                member.collectionId = library.create(collection);
                if (enSaved != 0) {
                    member.savedId = enSaved;
                    assertEquals(-1,library.addMember(member));
                } else enSaved = exercise.savedId;
                member.savedId = exercise.savedId;
                assertTrue(library.addMember(member)>0);
                assertEquals(1,library.collectionSize(member.collectionId));

                var quiz = QuizFactory.create(dictionary,queue,StudySettings.FREE,Map.of(),new Random(24));
                assertNotNull(quiz.question());
                assertEquals(sample.language(),quiz.question().word().language());
                var reviewedOnly = new StudySettings(true,10,StudySettings.Category.WRITTEN.bit());
                assertTrue(QuizFactory.create(dictionary,queue,reviewedOnly,Map.of(),new Random(24)).finished());

                var session = journal.startSession(sample.language(),1);
                var answer = new StudyJournal.Answer(UUID.randomUUID(),session,UUID.randomUUID(),
                        sample.translation(),2,today);
                var snapshot = new StudyJournal.CardSnapshot(card,exercise.savedId,exercise.due,
                        exercise.intervalDays,true);
                assertTrue(journal.recordExercise(answer,snapshot,MasteryState.Kind.CHOICE,
                        MasteryState.Direction.FOREIGN_TO_RU,sample.spelling(),sample.translation(),dictionary).correct());
                assertEquals(1,journal.mastery(exercise.savedId).score());
                assertEquals(1,journal.learningLemmaCount(sample.language()));
                db.setManualKnown(item,dictionary,sample.language(),true,3);
                assertEquals(0,library.scopedSavedCount(sample.language(),false,null,1));
                assertEquals(exercise.savedId,
                        library.scopedSavedPage(sample.language(),false,null,2,true,10,0).get(0).id);
                assertEquals(1,journal.knownLemmaCount(sample.language()));
                assertEquals(1,journal.activityDays(today.toString(),today.toString(),sample.language()).get(0).answers);
            }
        } finally {
            dictionary.close();
            db.close();
        }
    }

    @Test public void switchesThroughPilotPickerAndKeepsThemeAndArticleOnRecreation() {
        var target = editionContext();
        var appearance = Appearance.read(target);
        String[] initialLanguage = new String[1];
        try (var scenario = ActivityScenario.launch(MainActivity.class)) {
            scenario.onActivity(activity -> activity.getWindow().addFlags(
                    android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON));
            if ("app.lexiflow.stage2demo".equals(target.getPackageName())
                    && !onActivity(scenario,FoundationViewModel::demoEditionChosen)) {
                onView(withText(R.string.demo_choose_free)).perform(click());
            }
            await(scenario, model -> model.availableStatisticsLanguages().size()==5 && pilotReady(model));
            scenario.onActivity(activity -> initialLanguage[0] = model(activity).studyLanguage());
            for (var sample : SAMPLES) {
                onView(withId(R.id.study_language)).perform(scrollTo(),click());
                String name = switch (sample.language()) {
                    case "en" -> "Английский";
                    case "de" -> "Немецкий";
                    case "es" -> "Испанский";
                    case "fr" -> "Французский";
                    case "it" -> "Итальянский";
                    default -> throw new AssertionError(sample.language());
                };
                onView(withText(name)).perform(click());
                onView(withId(R.id.study_language)).check(matches(withText(sample.language().toUpperCase(java.util.Locale.ROOT))));
                scenario.onActivity(activity -> {
                    if (model(activity).reverse()) model(activity).toggleDirection();
                });
                onView(withId(R.id.query)).perform(replaceText(sample.query()),closeSoftKeyboard());
                await(scenario, model -> matchingHit(model,sample)!=null);
                onView(withId(R.id.direction)).check(matches(withText(name+" → Русский")));
                onView(withId(R.id.dictionary_pilot_notice)).check(matches(withEffectiveVisibility(Visibility.GONE)));
            }
            var last = SAMPLES.get(SAMPLES.size()-1);
            onView(withTagValue(is((Object)last.senseId()))).perform(scrollTo(),click());
            await(scenario,model -> model.screen()==Screen.ENTRY
                    && model.dictionaryView.getValue().entry()!=null);
            onView(withId(R.id.article_pos_tag)).check(matches(withText(R.string.short_noun)));
            onView(org.hamcrest.Matchers.anyOf(withText(R.string.study_mark_known),withText(R.string.study_unmark_known)))
                    .perform(scrollTo())
                    .check(matches(org.hamcrest.Matchers.instanceOf(com.google.android.material.button.MaterialButton.class)));
            var dark = new java.util.concurrent.atomic.AtomicBoolean();
            scenario.onActivity(activity -> Appearance.DARK.select(activity));
            scenario.recreate();
            await(scenario,model -> model.screen()==Screen.ENTRY
                    && model.dictionaryView.getValue()!=null && model.dictionaryView.getValue().entry()!=null);
            scenario.onActivity(activity -> {
                int nightMode = activity.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
                dark.set(nightMode==Configuration.UI_MODE_NIGHT_YES);
                assertEquals(last.language(),model(activity).studyLanguage());
                assertEquals(last.spelling(),model(activity).dictionaryView.getValue().entry().spelling());
                Appearance.LIGHT.select(activity);
            });
            assertTrue(dark.get());
            scenario.recreate();
            scenario.onActivity(activity -> {
                assertEquals(Configuration.UI_MODE_NIGHT_NO,
                        activity.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK);
                model(activity).selectLanguage(initialLanguage[0]);
                appearance.select(activity);
            });
        } finally {
            InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> appearance.select(target));
        }
    }

    @Test public void interfaceLocaleKeepsDictionaryScopeAndRendersAllRankVectors() {
        var target = editionContext();
        var savedLocale = InterfaceLanguage.read(target);
        try (var scenario = ActivityScenario.launch(MainActivity.class)) {
            if ("app.lexiflow.stage2demo".equals(target.getPackageName())
                    && !onActivity(scenario,FoundationViewModel::demoEditionChosen)) {
                onView(withText(R.string.demo_choose_free)).perform(click());
            }
            await(scenario,MultilingualPilotTest::pilotReady);
            var original = new String[1];
            var direction = new boolean[1];
            scenario.onActivity(activity -> {
                original[0] = model(activity).studyLanguage();
                direction[0] = model(activity).reverse();
                InterfaceLanguage.RUSSIAN.save(activity);
                model(activity).open(Screen.SETTINGS);
            });
            scenario.recreate();
            onView(withText(R.string.interface_language)).perform(scrollTo(),click());
            onView(withText("English")).perform(click());
            scenario.onActivity(activity -> {
                assertEquals("en",activity.getResources().getConfiguration().getLocales().get(0).getLanguage());
                assertEquals("Interface language",activity.getString(R.string.interface_language));
                assertEquals(original[0],model(activity).studyLanguage());
                assertEquals(direction[0],model(activity).reverse());
                for (int i = 0; i < 10; i++) {
                    for (boolean multilingual : new boolean[]{false,true}) {
                        int resource = EditorialArt.rank(multilingual,i);
                        String pattern = multilingual ? "lf_multi_rank_%02d" : "lf_rank_%02d";
                        assertEquals(String.format(java.util.Locale.ROOT,pattern,i+1),
                                activity.getResources().getResourceEntryName(resource));
                        assertTrue(activity.getDrawable(resource) instanceof android.graphics.drawable.VectorDrawable);
                    }
                }
            });
            onView(withText(R.string.interface_language)).perform(scrollTo(),click());
            onView(withText("Русский")).perform(click());
            scenario.onActivity(activity -> {
                assertEquals("ru",activity.getResources().getConfiguration().getLocales().get(0).getLanguage());
                assertEquals(original[0],model(activity).studyLanguage());
                assertEquals(direction[0],model(activity).reverse());
            });
        } finally {
            savedLocale.save(target);
        }
    }

    private static Context editionContext() {
        var target = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assumeTrue(List.of("app.lexiflow.stage2demo","app.lexiflow.stage2guest").contains(target.getPackageName()));
        return target;
    }

    private static LocalDictionaryRepository load(Context target) {
        var dictionary = new LocalDictionaryRepository(target);
        dictionary.load();
        assertEquals(DictionaryRepository.Status.AVAILABLE,dictionary.status());
        return dictionary;
    }

    private static void assertPilot(LocalDictionaryRepository dictionary) {
        assertEquals(LocalDictionaryRepository.MULTILINGUAL_PILOT,dictionary.corpusVersion());
        assertEquals(StudyLanguages.SUPPORTED,dictionary.installedLanguages());
        assertFalse(dictionary.isSynthetic());
    }

    private static DictionaryRepository.Hit find(LocalDictionaryRepository dictionary,Sample sample) {
        return dictionary.search(sample.query(),false,sample.language()).stream()
                .filter(row -> matchesSample(row,sample)).findFirst().orElseThrow(AssertionError::new);
    }

    private static boolean matchesSample(DictionaryRepository.Hit row,Sample sample) {
        return row.language().equals(sample.language()) && row.spelling().equals(sample.spelling())
                && (sample.senseId()==null ? sample.pos().equals(row.pos()) : sample.senseId().equals(row.senseId()));
    }

    private static DictionaryRepository.Hit matchingHit(FoundationViewModel model,Sample sample) {
        var view = model.dictionaryView.getValue();
        return view == null ? null : view.hits().stream().filter(row -> matchesSample(row,sample)).findFirst().orElse(null);
    }

    private static boolean pilotReady(FoundationViewModel model) {
        var view = model.dictionaryView.getValue();
        return view != null && view.status()==DictionaryRepository.Status.AVAILABLE
                && LocalDictionaryRepository.MULTILINGUAL_PILOT.equals(view.corpusVersion());
    }

    private static PersonalDatabase.Saved saved(DictionaryRepository.Hit hit,String answer) {
        var item = new PersonalDatabase.Saved();
        item.entryId = hit.entryId();
        item.senseId = hit.senseId();
        item.spelling = hit.spelling();
        item.answer = answer;
        return item;
    }

    private static FoundationViewModel model(MainActivity activity) {
        return new ViewModelProvider(activity).get(FoundationViewModel.class);
    }

    private static boolean onActivity(ActivityScenario<MainActivity> scenario,Predicate<FoundationViewModel> ready) {
        var matches = new java.util.concurrent.atomic.AtomicBoolean();
        scenario.onActivity(activity -> matches.set(ready.test(model(activity))));
        return matches.get();
    }

    private static void await(ActivityScenario<MainActivity> scenario,Predicate<FoundationViewModel> ready) {
        long deadline = SystemClock.elapsedRealtime()+120_000;
        while (SystemClock.elapsedRealtime()<deadline) {
            if (onActivity(scenario,ready)) return;
            SystemClock.sleep(100);
        }
        fail("Timed out waiting for pilot screen");
    }
}
