package app.lexiflow.ui;

import androidx.lifecycle.SavedStateHandle;
import java.util.HashMap;
import java.util.Map;
import org.junit.Test;
import static org.junit.Assert.*;

public class FoundationViewModelTest {
    @Test public void activityAssignsReviewsToLocalDaysAcrossDaylightSavingTransition() {
        var zone = java.time.ZoneId.of("Europe/Berlin");
        var first = java.time.LocalDate.of(2026,10,23);
        var before = first.plusDays(1).atTime(23,59).atZone(zone).toInstant().toEpochMilli();
        var after = first.plusDays(2).atStartOfDay(zone).toInstant().toEpochMilli();
        var last = first.plusDays(6).atTime(23,59).atZone(zone).toInstant().toEpochMilli();
        var outside = first.plusDays(7).atStartOfDay(zone).toInstant().toEpochMilli();
        var days = FoundationViewModel.activityDays(first,zone,java.util.List.of(before,after,after,last,outside));
        assertEquals(7,days.size());
        assertEquals(java.util.List.of(0,1,2,0,0,0,1),
                days.stream().map(FoundationViewModel.ActivityDay::reviews).collect(java.util.stream.Collectors.toList()));
    }

    @Test public void emptyInstallationStartsInDictionary() {
        FoundationViewModel model = new FoundationViewModel(new SavedStateHandle());
        assertEquals(Screen.SEARCH, model.screen());
        assertEquals("", model.query());
        assertFalse(model.hasDictionary());
    }

    @Test public void settingsReturnsToEachDetailThenItsSection() {
        for (Screen root : new Screen[]{Screen.SEARCH, Screen.VOCABULARY}) {
            FoundationViewModel model = new FoundationViewModel(new SavedStateHandle());
            model.open(root);
            model.open(root.detail());
            model.open(Screen.SETTINGS);
            model.back();
            assertEquals(root.detail(), model.screen());
            model.back();
            assertEquals(root, model.screen());
            model.back();
            assertEquals(Screen.SEARCH, model.screen());
        }
    }

    @Test public void recreatedModelReadsDraftAndRouteFromSavedState() {
        SavedStateHandle state = new SavedStateHandle();
        FoundationViewModel model = new FoundationViewModel(state);
        model.setQuery("Ё — EN");
        model.open(Screen.ENTRY);
        model.open(Screen.SETTINGS);
        FoundationViewModel restored = restore(state);
        assertEquals(Screen.SETTINGS, restored.screen());
        restored.back();
        assertEquals(Screen.ENTRY, restored.screen());
        assertEquals("Ё — EN", restored.query());
    }

    @Test public void eachSectionOpensItsOwnDetail() {
        assertEquals(Screen.ENTRY, Screen.SEARCH.detail());
        assertEquals(Screen.COLLECTIONS, Screen.VOCABULARY.detail());
        assertEquals(Screen.PROGRESS, Screen.REVIEW.detail());
    }

    @Test public void switchingSectionsPreservesDraftAndBackReturnsToSearch() {
        FoundationViewModel model = new FoundationViewModel(new SavedStateHandle());
        String draft = "Ёж — it's time";
        model.setQuery(draft);
        model.open(Screen.VOCABULARY);
        assertEquals(Screen.VOCABULARY, model.screen());
        model.open(Screen.REVIEW);
        assertEquals(Screen.REVIEW, model.screen());
        model.back();
        assertEquals(Screen.SEARCH, model.screen());
        assertEquals(draft, model.query());
    }

    @Test public void profileAndHomeShortcutsPreserveTheirOwnBackOrigins() {
        var model = new FoundationViewModel(new SavedStateHandle());
        model.open(Screen.VOCABULARY);
        model.back();
        assertEquals(Screen.SEARCH,model.screen());
        model.open(Screen.PROFILE);
        model.open(Screen.PROGRESS);
        model.open(Screen.SETTINGS);
        model.back();
        assertEquals(Screen.PROGRESS,model.screen());
        model.back();
        assertEquals(Screen.PROFILE,model.screen());
        model.open(Screen.COLLECTIONS);
        model.back();
        assertEquals(Screen.PROFILE,model.screen());
    }

    @Test public void settingsReturnsToTheSectionThatOpenedIt() {
        FoundationViewModel model = new FoundationViewModel(new SavedStateHandle());
        for (Screen section : new Screen[]{Screen.SEARCH, Screen.VOCABULARY, Screen.REVIEW, Screen.PROGRESS}) {
            model.open(section);
            model.open(Screen.SETTINGS);
            assertEquals(Screen.SETTINGS, model.screen());
            model.back();
            assertEquals(section, model.screen());
        }
    }

    @Test public void clearedQueryStaysEmptyOnReturnToSearch() {
        FoundationViewModel model = new FoundationViewModel(new SavedStateHandle());
        model.setQuery("draft");
        assertEquals("draft", model.query());
        model.setQuery("");
        model.open(Screen.ENTRY);
        model.back();
        assertEquals("", model.query());
    }

    @Test public void savedQueryKeepsItsOwnDraftAndTreatsGlobSyntaxLiterally() {
        SavedStateHandle state = new SavedStateHandle();
        FoundationViewModel model = new FoundationViewModel(state);
        model.setQuery("dictionary");
        model.setSavedQuery("  Ё[*]?  ");
        model.open(Screen.VOCABULARY);
        model.open(Screen.COLLECTIONS);
        model.back();
        FoundationViewModel restored = new FoundationViewModel(state);
        assertEquals("dictionary",restored.query());
        assertEquals("  Ё[*]?  ",restored.savedQuery());
        assertEquals("*[ёЁ][[][*]][?]*",FoundationViewModel.savedPattern(restored.savedQuery()));
        assertNull(FoundationViewModel.savedPattern(" "));
        restored.setSavedQuery("");
        assertEquals("",new FoundationViewModel(state).savedQuery());
    }

    @Test public void freshModelRestoresSelectedQuizAnswerAndPreviousSearchPosition() {
        SavedStateHandle state = new SavedStateHandle();
        var word = new QuizSession.Word(1,2,100,0,"book","en");
        var question = new QuizSession.Question(word,false,"book","книга",java.util.List.of("книга","дом"),false);
        var quiz = new QuizSession(10,java.util.List.of(question));
        state.set("quiz",quiz);
        FoundationViewModel model = new FoundationViewModel(state);
        model.setQuery("demo");
        model.setSearchScroll(180);
        model.open(Screen.STUDY);
        model.answerQuiz(0);
        FoundationViewModel restored = restore(state);
        assertEquals(Screen.STUDY,restored.screen());
        assertTrue(restored.canResumeStudy());
        assertEquals(question,restored.quiz().question());
        assertEquals(0,restored.quiz().selected());
        restored.back();
        assertEquals(Screen.REVIEW,restored.screen());
        restored.back();
        assertEquals(Screen.SEARCH,restored.screen());
        assertEquals("demo",restored.query());
        assertEquals(180,restored.searchScroll());
    }

    private static FoundationViewModel restore(SavedStateHandle state) {
        Map<String,Object> snapshot = new HashMap<>();
        for (String key : state.keys()) snapshot.put(key,state.get(key));
        return new FoundationViewModel(new SavedStateHandle(snapshot));
    }
}
