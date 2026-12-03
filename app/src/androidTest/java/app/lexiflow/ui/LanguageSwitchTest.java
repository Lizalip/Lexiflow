package app.lexiflow.ui;

import androidx.lifecycle.ViewModelProvider;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import app.lexiflow.R;
import java.util.concurrent.TimeUnit;
import org.junit.Test;
import org.junit.runner.RunWith;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.*;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.ViewMatchers.*;
import static org.junit.Assert.*;
import static org.junit.Assume.assumeTrue;

@RunWith(AndroidJUnit4.class)
public class LanguageSwitchTest {
    @Test public void switchesThroughHeaderAndKeepsSeparateDraftsAndHistoryAfterRecreation() throws Exception {
        var target = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assumeTrue("isolated languagecheck required","app.lexiflow.languagecheck".equals(target.getPackageName()));
        try (var scenario = ActivityScenario.launch(MainActivity.class)) {
            awaitDictionary(scenario);
            scenario.onActivity(activity -> assertTrue(model(activity).selectLanguage("en")));
            onView(withId(R.id.query)).perform(replaceText("book"),closeSoftKeyboard());
            scenario.onActivity(activity -> model(activity).recordSearch());
            onView(withId(R.id.study_language)).perform(click());
            onView(withText(R.string.language_german)).perform(click());
            onView(withId(R.id.direction)).check(matches(withText("Немецкий → Русский")));
            onView(withId(R.id.query)).perform(replaceText("Straße"),closeSoftKeyboard());
            scenario.onActivity(activity -> {
                var model = model(activity);
                model.recordSearch();
                assertEquals("Straße",model.searchHistory().get(0));
                assertFalse(model.searchHistory().contains("book"));
            });
            scenario.recreate();
            awaitDictionary(scenario);
            onView(withId(R.id.query)).check(matches(withText("Straße")));
            onView(withId(R.id.study_language)).perform(click());
            onView(withText(R.string.language_english)).perform(click());
            onView(withId(R.id.query)).check(matches(withText("book")));
            scenario.onActivity(activity -> {
                assertTrue(model(activity).searchHistory().contains("book"));
                assertFalse(model(activity).searchHistory().contains("Straße"));
            });
            onView(withId(R.id.study_language)).perform(click());
            onView(withText("Французский")).perform(click());
            onView(withId(R.id.direction)).check(matches(withText("Французский → Русский")));
            onView(withId(R.id.query)).perform(replaceText("école"),closeSoftKeyboard());
            scenario.onActivity(activity -> model(activity).recordSearch());
            onView(withId(R.id.query)).perform(replaceText("jardin"),closeSoftKeyboard());
            scenario.onActivity(activity -> model(activity).recordSearch());
            onView(withId(R.id.query)).perform(replaceText(""),closeSoftKeyboard());
            onView(withText(R.string.search_history)).perform(scrollTo(),click());
            onView(withText("école")).perform(click());
            onView(withText(R.string.search_history_remove)).perform(click());
            scenario.onActivity(activity -> assertFalse(model(activity).searchHistory().contains("école")));
            onView(withText(R.string.search_history_clear)).perform(click());
            onView(withText(R.string.search_history_clear)).perform(click());
            scenario.onActivity(activity -> assertTrue(model(activity).searchHistory().isEmpty()));
            onView(withContentDescription(R.string.editorial_all_guides)).perform(scrollTo(),click());
            onView(withText(R.string.guides_all)).perform(scrollTo(),click());
            onView(withText(R.string.editorial_recommendations)).perform(click());
            onView(withText(R.string.guide_grammar)).check(androidx.test.espresso.assertion.ViewAssertions.doesNotExist());
            onView(withText(R.string.guide_lexiflow)).perform(scrollTo()).check(matches(isDisplayed()));
        }
    }

    private static FoundationViewModel model(MainActivity activity) {
        return new ViewModelProvider(activity).get(FoundationViewModel.class);
    }

    private static void awaitDictionary(ActivityScenario<MainActivity> scenario) throws Exception {
        long deadline = android.os.SystemClock.elapsedRealtime()+TimeUnit.SECONDS.toMillis(120);
        while (android.os.SystemClock.elapsedRealtime()<deadline) {
            var ready = new java.util.concurrent.atomic.AtomicBoolean();
            scenario.onActivity(activity -> ready.set(model(activity).availableStatisticsLanguages().size()==5));
            if (ready.get()) return;
            Thread.sleep(100);
        }
        fail("pinned multilingual dictionary did not load");
    }
}
