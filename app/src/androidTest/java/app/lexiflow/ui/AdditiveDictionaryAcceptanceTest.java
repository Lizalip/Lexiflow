package app.lexiflow.ui;

import android.os.SystemClock;
import android.util.Log;
import android.widget.TextView;
import androidx.lifecycle.SavedStateHandle;
import androidx.lifecycle.ViewModelProvider;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import app.lexiflow.data.DictionaryRepository;
import app.lexiflow.data.LocalDictionaryRepository;
import app.lexiflow.data.MasteryState;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;
import static org.junit.Assume.assumeTrue;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.replaceText;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.ViewMatchers.*;
import static org.hamcrest.Matchers.not;

@RunWith(AndroidJUnit4.class)
public class AdditiveDictionaryAcceptanceTest {
    private static final String MANIFEST = "a461bdc70f9cc3e106e631a3ceb561827cae5ca5621b41f3db487c201186021a";
    private record Probe(String language, String spelling, String translation, String prefix, String senseId) {}
    private static final List<Probe> PROBES = List.of(
            new Probe("de", "Tod", "смерть", "To", "3569f09d-ccd3-5d7d-8c7b-2989fff6d6e4"),
            new Probe("es", "sabana", "саванна", "saban", "bcdc9a62-00b9-577a-9bd3-2ac618e148c2"),
            new Probe("fr", "matin", "утро", "mati", "2dc12d9e-b76d-50dd-ab2d-7f90fd44d237"),
            new Probe("it", "errore", "ошибка", "error", "ea21dc61-6adc-5013-b43e-dbd9beb5e275"));

    @Test public void searchesExactNewSensesAndKeepsExistingEditorialReferences() {
        var instrumentation = InstrumentationRegistry.getInstrumentation();
        assumeTrue("explicit live dictionary acceptance required",
                "true".equals(InstrumentationRegistry.getArguments().getString("additiveAcceptance")));
        var context = instrumentation.getTargetContext();
        assertEquals("app.lexiflow.stage2guest", context.getPackageName());
        var dictionary = new LocalDictionaryRepository(context);
        var samples = new ArrayList<Long>();
        try {
            long opened = SystemClock.elapsedRealtime();
            dictionary.load();
            assertEquals(DictionaryRepository.Status.AVAILABLE, dictionary.status());
            assertEquals(MANIFEST, dictionary.corpusManifestSha256());
            assertEquals(Set.of("en", "de", "es", "fr", "it"), dictionary.installedLanguages());
            Log.i("LexiFlowAdditiveCheck", "existing dictionary open ms=" + (SystemClock.elapsedRealtime() - opened));
            for (var probe : PROBES) {
                var hits = dictionary.search(probe.spelling(), false, probe.language());
                var hit = hits.stream().filter(row -> row.senseId().equals(probe.senseId()))
                        .findFirst().orElseThrow(() -> new AssertionError("Direct search in " + probe.language()));
                assertEquals(probe.spelling(), hit.spelling());
                assertEquals(probe.language(), hit.language());
                var entry = dictionary.entry(hit.entryId());
                assertNotNull(entry);
                assertEquals(probe.language(), entry.language());
                assertEquals(probe.spelling(), entry.spelling());
                assertTrue(entry.senses().stream().anyMatch(sense -> sense.id().equals(probe.senseId())
                        && sense.translations().contains(probe.translation()) && !sense.attribution().isBlank()));
                var otherLanguages = Set.of("en", "de", "es", "fr", "it");
                for (String other : otherLanguages) {
                    if (!other.equals(probe.language())) {
                        assertFalse(hasSense(dictionary.search(probe.spelling(), false, other), probe));
                    }
                }
                for (int repeat = 0; repeat < 5; repeat++) {
                    long start = SystemClock.elapsedRealtimeNanos();
                    assertTrue(hasSense(dictionary.search(probe.spelling(), false, probe.language()), probe));
                    assertTrue(hasSense(dictionary.search(probe.prefix(), false, probe.language()), probe));
                    assertTrue(hasSense(dictionary.search(probe.translation(), true, probe.language()), probe));
                    samples.add(SystemClock.elapsedRealtimeNanos() - start);
                }
            }
            var curated = CuratedCollections.load(dictionary);
            assertEquals(16, curated.size());
            assertEquals(124, curated.stream().mapToInt(topic -> topic.words().size()).sum());
            assertTrue(curated.stream().flatMap(topic -> topic.words().stream())
                    .anyMatch(word -> word.sense().metadata().stream().anyMatch(item -> item.kind().equals("definition"))));
            samples.sort(Long::compareTo);
            Log.i("LexiFlowAdditiveCheck", "median of 20 three-search probes ns=" + samples.get(samples.size()/2));
        } finally {
            dictionary.close();
        }
    }

    @Test public void wrapsLongRealMissingLetterCueAndAcceptsSlotInput() throws Exception {
        assumeTrue("explicit live dictionary acceptance required",
                "true".equals(InstrumentationRegistry.getArguments().getString("additiveAcceptance")));
        var target = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("app.lexiflow.stage2guest", target.getPackageName());
        var dictionary = new LocalDictionaryRepository(target);
        String entryId = "bca020d4-f079-5c50-bb72-4c9263b08d72";
        String senseId = "648f978b-75d7-579a-b4cc-a16199d9f385";
        String cue;
        try {
            dictionary.load();
            assertEquals(MANIFEST, dictionary.corpusManifestSha256());
            var entry = dictionary.entry(entryId);
            assertEquals("moratorium", entry.spelling());
            var sense = entry.senses().stream().filter(row -> row.id().equals(senseId)).findFirst().orElseThrow();
            cue = TranslationDisplay.alternatives(sense.translations()).get(0);
            assertTrue(cue.length() > 45);
            assertTrue(dictionary.uniqueStudyMask("morator_um","moratorium","en"));
        } finally {
            dictionary.close();
        }

        var stateField = FoundationViewModel.class.getDeclaredField("state");
        stateField.setAccessible(true);
        var render = MainActivity.class.getDeclaredMethod("render");
        render.setAccessible(true);
        try (var scenario = ActivityScenario.launch(MainActivity.class)) {
            scenario.onActivity(activity -> {
                var model = new ViewModelProvider(activity).get(FoundationViewModel.class);
                var word = new QuizSession.Word(0,0,0,0,"moratorium","en",true,entryId,senseId,false);
                var question = new QuizSession.Question(word,false,"morator_um","moratorium",List.of(),
                        false,null,MasteryState.Kind.MISSING_LETTERS,cue,"");
                try {
                    // This unsaved question exercises the real UI. No session or answer is written to Room.
                    ((SavedStateHandle)stateField.get(model)).set("quiz",new QuizSession(1,List.of(question)));
                    model.setAnswerDraft("");
                    model.open(Screen.STUDY);
                    render.invoke(activity);
                } catch (ReflectiveOperationException error) {
                    throw new AssertionError(error);
                }
            });
            var cueBottom = new int[1];
            onView(withText(cue)).check((view,error) -> {
                if (error != null) throw error;
                var label = (TextView)view;
                var layout = label.getLayout();
                assertNotNull(layout);
                assertTrue("Long cue wraps on the phone",layout.getLineCount() > 1);
                assertEquals(cue.length(),layout.getLineEnd(layout.getLineCount()-1));
                for (int line = 0; line < layout.getLineCount(); line++) {
                    assertEquals(0,layout.getEllipsisCount(line));
                }
                var location = new int[2];
                label.getLocationInWindow(location);
                cueBottom[0] = location[1]+label.getHeight();
            });
            String slotDescription = target.getString(app.lexiflow.R.string.editorial_missing_letter,1);
            onView(withContentDescription(slotDescription)).check((view,error) -> {
                if (error != null) throw error;
                var slot = new int[2];
                view.getLocationInWindow(slot);
                assertTrue("Cue does not overlap input",cueBottom[0] <= slot[1]);
            });
            onView(withText(app.lexiflow.R.string.quiz_submit)).check(matches(not(isEnabled())));
            onView(withContentDescription(slotDescription)).perform(replaceText("i"));
            onView(withText(app.lexiflow.R.string.quiz_submit)).check(matches(isEnabled()));
            scenario.onActivity(activity -> {
                var model = new ViewModelProvider(activity).get(FoundationViewModel.class);
                assertEquals("moratorium",MissingLetters.answer("morator_um",List.of(model.answerDraft())));
                try {
                    ((SavedStateHandle)stateField.get(model)).remove("quiz");
                } catch (IllegalAccessException error) {
                    throw new AssertionError(error);
                }
                model.open(Screen.SEARCH);
            });
        }
    }

    private static boolean hasSense(List<DictionaryRepository.Hit> hits, Probe probe) {
        return hits.stream().anyMatch(row -> row.language().equals(probe.language())
                && row.senseId().equals(probe.senseId()));
    }
}
