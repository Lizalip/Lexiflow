package app.lexiflow.ui;

import androidx.test.core.app.ActivityScenario;
import androidx.lifecycle.Lifecycle;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.lifecycle.ViewModelProvider;
import com.google.android.material.appbar.MaterialToolbar;
import app.lexiflow.R;
import app.lexiflow.data.DictionaryRepository;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.Test;
import org.junit.runner.RunWith;
import static androidx.test.espresso.Espresso.*;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.action.ViewActions.closeSoftKeyboard;
import static androidx.test.espresso.action.ViewActions.replaceText;
import static androidx.test.espresso.action.ViewActions.scrollTo;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.ViewMatchers.*;
import static org.hamcrest.Matchers.anyOf;
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.startsWith;
import static org.hamcrest.Matchers.containsString;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

@RunWith(AndroidJUnit4.class)
public class NavigationTest {
    @Test public void measureSearchDebounceThroughResultLayout() throws InterruptedException {
        try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
            awaitDictionary(scenario);
            boolean[] synthetic = {false};
            scenario.onActivity(activity -> {
                var view = new ViewModelProvider(activity).get(FoundationViewModel.class).dictionaryView.getValue();
                synthetic[0] = view != null && view.synthetic();
            });
            org.junit.Assume.assumeTrue("synthetic debug dictionary required",synthetic[0]);
            long[] elapsed = new long[3];
            String[] keys = {"zeta-demo","zeta-demos","zeta"};
            for (int i = 0; i < keys.length; i++) {
                String key = keys[i];
                int index = i;
                CountDownLatch ready = new CountDownLatch(1);
                scenario.onActivity(activity -> {
                    var model = new ViewModelProvider(activity).get(FoundationViewModel.class);
                    var root = activity.findViewById(R.id.root);
                    long start = android.os.SystemClock.elapsedRealtime();
                    root.getViewTreeObserver().addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {
                        @Override public boolean onPreDraw() {
                            var view = model.dictionaryView.getValue();
                            if (view != null && view.status() == DictionaryRepository.Status.AVAILABLE
                                    && !view.hits().isEmpty()) {
                                root.getViewTreeObserver().removeOnPreDrawListener(this);
                                elapsed[index] = android.os.SystemClock.elapsedRealtime()-start;
                                ready.countDown();
                            }
                            return true;
                        }
                    });
                    ((android.widget.EditText) activity.findViewById(R.id.query)).setText(key);
                });
                assertTrue("search results rendered",ready.await(5,TimeUnit.SECONDS));
            }
            java.util.Arrays.sort(elapsed);
            android.util.Log.i("LexiFlowReceipt","search UI through pre-draw ms="+java.util.Arrays.toString(elapsed));
        }
    }

    @Test public void launchShowsDictionaryStateAndTabsSwitchSections() throws InterruptedException {
        long launch = android.os.SystemClock.elapsedRealtime();
        try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
            onView(withText(R.string.dictionary_greeting)).check(matches(isDisplayed()));
            onView(withId(R.id.navigation)).check(matches(isDisplayed()));
            scenario.onActivity(activity -> {
                var navigation = (com.google.android.material.bottomnavigation.BottomNavigationView) activity.findViewById(R.id.navigation);
                assertEquals(3,navigation.getMenu().size());
                assertEquals(com.google.android.material.navigation.NavigationBarView.LABEL_VISIBILITY_UNLABELED,
                        navigation.getLabelVisibilityMode());
                float density = activity.getResources().getDisplayMetrics().density;
                assertTrue(navigation.findViewById(R.id.profile).getHeight() >= Math.round(48 * density));
            });
            assertToolbarIcon(scenario,false);
            awaitDictionary(scenario);
            onView(withId(R.id.panel_title)).check(matches(anyOf(
                    withText(R.string.no_corpus),withText(R.string.dictionary_prompt))));
            onView(withId(R.id.query)).check(matches(isDisplayed()));
            android.util.Log.i("LexiFlowStartup","small fixture visible after launch ms="
                    + (android.os.SystemClock.elapsedRealtime()-launch));
            onView(withId(R.id.home_vocabulary)).perform(click());
            onView(withId(R.id.title)).check(matches(withText(R.string.vocabulary)));
            pressBack();
            onView(withId(R.id.profile)).perform(click());
            onView(withId(R.id.title)).check(matches(withText(R.string.profile)));
            onView(withId(R.id.review)).perform(click());
            onView(withId(R.id.title)).check(matches(withText(R.string.review)));
            onView(withId(R.id.search)).perform(click());
            onView(withId(R.id.title)).check(matches(withText(R.string.dictionary)));
        }
    }

    @Test public void clearButtonRemovesTypedQuery() {
        try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
            String draft = "Ёж — it's time";
            onView(withId(R.id.query)).perform(click(), replaceText(draft), closeSoftKeyboard());
            onView(withId(R.id.query)).check(matches(withText(draft)));
            onView(allOf(withId(com.google.android.material.R.id.text_input_end_icon),
                    isDescendantOfA(withId(R.id.query_box)))).perform(click());
            onView(withId(R.id.query)).check(matches(withText("")));
        }
    }

    @Test public void profileLinksOpenRealScreensAndReturnToProfile() {
        try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
            selectPrimary(scenario,R.id.profile);
            EnrichedAdmissionTest.defenceCapture("profile");
            int[] links = {R.id.profile_statistics,R.id.profile_vocabulary,R.id.profile_collections,R.id.profile_settings};
            Screen[] screens = {Screen.PROGRESS,Screen.VOCABULARY,Screen.COLLECTIONS,Screen.SETTINGS};
            for (int index=0;index<links.length;index++) {
                Screen expected = screens[index];
                onView(withId(links[index])).perform(scrollTo(),click());
                if (expected == Screen.PROGRESS) EnrichedAdmissionTest.defenceCapture("statistics");
                scenario.onActivity(activity -> assertEquals(expected,new ViewModelProvider(activity)
                        .get(FoundationViewModel.class).screen()));
                onView(withContentDescription(R.string.back)).perform(click());
                onView(withId(R.id.title)).check(matches(withText(R.string.profile)));
            }
        }
    }

    @Test public void themePersistsAcrossRecreationAndCoreScreensRemainReachable() throws Exception {
        var instrumentation = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation();
        var context = instrumentation.getTargetContext();
        org.junit.Assume.assumeTrue(app.lexiflow.data.LocalDictionaryRepository.isResearchProfile(context));
        Appearance original = Appearance.read(context);
        try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
            scenario.onActivity(Appearance.LIGHT::select);
            awaitTheme(scenario,false);
            awaitDictionary(scenario);
            onView(withId(R.id.query)).perform(click(),replaceText("book"),closeSoftKeyboard());
            awaitDictionary(scenario);
            IsolatedPersonalFlowTest.capture(scenario,"p4c-search-light");
            openBook(scenario);
            IsolatedPersonalFlowTest.capture(scenario,"p4c-article-light");

            openProfileShortcut(scenario,R.id.profile_settings);
            var originalModel = new java.util.concurrent.atomic.AtomicReference<FoundationViewModel>();
            scenario.onActivity(activity -> originalModel.set(new ViewModelProvider(activity).get(FoundationViewModel.class)));
            chooseTheme(context,R.string.appearance_dark);
            awaitTheme(scenario,true);
            scenario.recreate();
            awaitTheme(scenario,true);
            scenario.onActivity(activity -> {
                var model = new ViewModelProvider(activity).get(FoundationViewModel.class);
                org.junit.Assert.assertSame(originalModel.get(),model);
                assertEquals(Screen.SETTINGS,model.screen());
                assertEquals("book",model.query());
                assertEquals(Appearance.DARK,Appearance.read(activity));
            });

            chooseTheme(context,R.string.appearance_system);
            assertEquals(Appearance.SYSTEM,Appearance.read(context));
            chooseTheme(context,R.string.appearance_dark);
            awaitTheme(scenario,true);
            selectPrimary(scenario,R.id.search);
            awaitDictionary(scenario);
            IsolatedPersonalFlowTest.capture(scenario,"p4c-search-dark");
            openBook(scenario);
            IsolatedPersonalFlowTest.capture(scenario,"p4c-article-dark");
            openProfileShortcut(scenario,R.id.profile_vocabulary);
            onView(withId(R.id.saved_query)).check(matches(isDisplayed()));
            selectPrimary(scenario,R.id.review);
            onView(withId(R.id.title)).check(matches(withText(R.string.review)));
        } finally {
            instrumentation.runOnMainSync(() -> original.select(context));
        }
    }

    private static void chooseTheme(android.content.Context context,int label) {
        onView(withText(startsWith(context.getString(R.string.appearance_title)))).perform(scrollTo(),click());
        onView(withText(label)).perform(click());
    }

    private static void awaitTheme(ActivityScenario<MainActivity> scenario,boolean dark) {
        var matches = new java.util.concurrent.atomic.AtomicBoolean();
        long until = android.os.SystemClock.elapsedRealtime()+10_000;
        do {
            scenario.onActivity(activity -> {
                int night = activity.getResources().getConfiguration().uiMode
                        & android.content.res.Configuration.UI_MODE_NIGHT_MASK;
                matches.set(dark == (night == android.content.res.Configuration.UI_MODE_NIGHT_YES));
            });
            if (matches.get()) return;
            android.os.SystemClock.sleep(100);
        } while (android.os.SystemClock.elapsedRealtime()<until);
        throw new AssertionError("Theme was not applied");
    }

    private static void openBook(ActivityScenario<MainActivity> scenario) throws InterruptedException {
        var hit = new java.util.concurrent.atomic.AtomicReference<DictionaryRepository.Hit>();
        scenario.onActivity(activity -> hit.set(new ViewModelProvider(activity).get(FoundationViewModel.class)
                .dictionaryView.getValue().hits().stream().filter(row -> "book".equals(row.spelling())).findFirst().orElseThrow()));
        onView(withTagValue(org.hamcrest.Matchers.is((Object)hit.get().senseId()))).perform(scrollTo(),click());
        awaitDictionary(scenario);
        onView(withId(R.id.article_word)).check(matches(withText("book")));
    }

    @Test public void reverseSearchOpensSenseAndRestoresResultsOnBack() throws InterruptedException {
        try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
            awaitDictionary(scenario);
            boolean[] synthetic = {false};
            scenario.onActivity(activity -> {
                var view = new ViewModelProvider(activity).get(FoundationViewModel.class).dictionaryView.getValue();
                synthetic[0] = view != null && view.synthetic();
            });
            org.junit.Assume.assumeTrue("synthetic debug dictionary required",synthetic[0]);
            onView(withId(R.id.direction)).perform(click()).check(matches(withText("Русский → Английский")));
            String draft = "ДЕМО-ОБЪЕКТ";
            onView(withId(R.id.query)).perform(click(),replaceText(draft),closeSoftKeyboard());
            awaitDictionary(scenario);
            var result = allOf(withId(R.id.result_word),withText("zeta-demo"));
            onView(result).perform(scrollTo(),click());
            awaitDictionary(scenario);
            onView(withId(R.id.title)).check(matches(withEffectiveVisibility(Visibility.GONE)));
            onView(withId(R.id.article_word)).check(matches(withText("zeta-demo")));
            onView(withText(R.string.article_more)).perform(scrollTo(),click());
            onView(withText(containsString("zeta-demos"))).check(matches(isDisplayed()));
            onView(withContentDescription(R.string.back)).perform(click());
            awaitDictionary(scenario);
            onView(withId(R.id.query)).check(matches(withText(draft)));
            onView(result).check(matches(isDisplayed()));
        }
    }

    @Test public void returningFromRecreatedEntryRestoresQuery() throws InterruptedException {
        try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
            awaitDictionary(scenario);
            boolean[] available = {false};
            scenario.onActivity(activity -> available[0] = new ViewModelProvider(activity)
                    .get(FoundationViewModel.class).hasDictionary());
            String draft = available[0] ? "zeta demo phrase" : "два слова";
            onView(withId(R.id.query)).perform(click(), replaceText("outdated search"), replaceText(draft), closeSoftKeyboard());
            awaitDictionary(scenario);
            if (available[0]) {
                onView(allOf(withId(R.id.result_word),withText("zeta demo phrase"))).perform(scrollTo(),click());
            } else {
                onView(withId(R.id.action)).perform(scrollTo(), click());
            }
            scenario.recreate();
            onView(withId(R.id.title)).check(matches(withEffectiveVisibility(Visibility.GONE)));
            onView(withContentDescription(R.string.back)).perform(click());
            onView(withId(R.id.title)).check(matches(withText(R.string.dictionary)));
            onView(withId(R.id.query)).check(matches(withText(draft)));
        }
    }

    @Test public void settingsReturnsToProgressAndKeepsPrimaryNavigation() throws InterruptedException {
        try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
            onView(withId(R.id.review)).perform(click());
            assertToolbarIcon(scenario,false);
            openProfileShortcut(scenario,R.id.profile_statistics);
            onView(withId(R.id.title)).check(matches(withText(R.string.progress)));
            assertToolbarIcon(scenario,true);
            onView(withId(R.id.settings)).perform(click());
            onView(withId(R.id.title)).check(matches(withText(R.string.settings)));
            assertToolbarIcon(scenario,true);
            awaitDictionary(scenario);
            onView(withId(R.id.panel_title)).check(matches(anyOf(
                    withText(R.string.no_installed_dictionary),withText(R.string.dictionary_available))));
            onView(withContentDescription(R.string.back)).perform(click());
            onView(withId(R.id.title)).check(matches(withText(R.string.progress)));
            assertToolbarIcon(scenario,true);
            selectPrimary(scenario,R.id.review);
            onView(withId(R.id.title)).check(matches(withText(R.string.review)));
            assertToolbarIcon(scenario,false);
            onView(withId(R.id.navigation)).check(matches(isDisplayed()));
        }
    }

    private static void assertToolbarIcon(ActivityScenario<MainActivity> scenario, boolean expected) {
        scenario.onActivity(activity -> {
            MaterialToolbar toolbar = activity.findViewById(R.id.toolbar);
            if (expected) {
                assertNotNull(toolbar.getNavigationIcon());
            } else {
                assertNull(toolbar.getNavigationIcon());
            }
        });
    }

    static void selectPrimary(ActivityScenario<MainActivity> scenario,int id) {
        for (int step=0;step<6;step++) {
            boolean[] root = {false};
            scenario.onActivity(activity -> {
                Screen screen = new ViewModelProvider(activity).get(FoundationViewModel.class).screen();
                root[0] = screen.parent() == screen;
            });
            if (root[0]) {
                onView(withId(id)).perform(click());
                return;
            }
            pressBack();
        }
        throw new AssertionError("Could not return to a primary section");
    }

    static void openProfileShortcut(ActivityScenario<MainActivity> scenario,int shortcut) {
        selectPrimary(scenario,R.id.profile);
        onView(withId(shortcut)).perform(scrollTo(),click());
    }

    @Test public void collectionsSurvivesRecreationAndReturnsToVocabulary() {
        try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
            openProfileShortcut(scenario,R.id.profile_vocabulary);
            onView(withId(R.id.vocabulary_collections)).perform(click());
            scenario.recreate();
            onView(withId(R.id.title)).check(matches(withText(R.string.collections)));
            pressBack();
            onView(withId(R.id.title)).check(matches(withText(R.string.vocabulary)));
        }
    }

    @Test public void latestReverseQuerySurvivesBackgroundAndRapidTabChanges() throws InterruptedException {
        try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
            awaitDictionary(scenario);
            boolean[] synthetic = {false};
            scenario.onActivity(activity -> {
                var view = new ViewModelProvider(activity).get(FoundationViewModel.class).dictionaryView.getValue();
                synthetic[0] = view != null && view.synthetic();
            });
            org.junit.Assume.assumeTrue("synthetic debug dictionary required",synthetic[0]);
            onView(withId(R.id.direction)).perform(click());
            onView(withId(R.id.query)).perform(replaceText("zeta-de"),replaceText("демо-объект"),closeSoftKeyboard());
            openProfileShortcut(scenario,R.id.profile_vocabulary);
            selectPrimary(scenario,R.id.review);
            onView(withId(R.id.search)).perform(click());
            scenario.moveToState(Lifecycle.State.CREATED);
            scenario.moveToState(Lifecycle.State.RESUMED);
            awaitDictionary(scenario);
            onView(withId(R.id.query)).check(matches(withText("демо-объект")));
            onView(allOf(withId(R.id.result_word),withText("zeta-demo"))).check(matches(isDisplayed()));
        }
    }

    @Test public void failedPersonalBackgroundTaskLeavesLaterActionsAvailable() throws InterruptedException {
        try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
            openProfileShortcut(scenario,R.id.profile_vocabulary);
            var continued = new CountDownLatch(1);
            scenario.onActivity(activity -> {
                var model = new ViewModelProvider(activity).get(FoundationViewModel.class);
                model.changePersonal(library -> {
                    throw new android.database.sqlite.SQLiteException("synthetic failed personal operation");
                });
                model.changePersonal(library -> continued.countDown());
            });
            assertTrue("next personal operation reached the worker",continued.await(5,TimeUnit.SECONDS));
            selectPrimary(scenario,R.id.review);
            onView(withId(R.id.title)).check(matches(withText(R.string.review)));
            openProfileShortcut(scenario,R.id.profile_vocabulary);
            onView(withId(R.id.title)).check(matches(withText(R.string.vocabulary)));
        }
    }

    static void awaitDictionary(ActivityScenario<MainActivity> scenario) throws InterruptedException {
        CountDownLatch ready = new CountDownLatch(1);
        androidx.lifecycle.Observer<FoundationViewModel.DictionaryView> observer = state -> {
            if (state != null && state.status() != DictionaryRepository.Status.LOADING) ready.countDown();
        };
        scenario.onActivity(activity -> new ViewModelProvider(activity).get(FoundationViewModel.class)
                .dictionaryView.observeForever(observer));
        try {
            var target = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().getTargetContext();
            long timeout = app.lexiflow.data.LocalDictionaryRepository.isResearchProfile(target) ? 60 : 5;
            assertTrue("dictionary settled",ready.await(timeout,TimeUnit.SECONDS));
        } finally {
            scenario.onActivity(activity -> new ViewModelProvider(activity).get(FoundationViewModel.class)
                    .dictionaryView.removeObserver(observer));
        }
    }
}
