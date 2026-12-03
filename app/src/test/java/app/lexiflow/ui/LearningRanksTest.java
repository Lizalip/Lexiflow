package app.lexiflow.ui;

import java.util.List;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class LearningRanksTest {
    @Test public void usualRanksUseKnownLemmaThresholds() {
        assertEquals(new LearningRanks.Rank(0,10),LearningRanks.summarize(0,List.of()).general());
        assertEquals(new LearningRanks.Rank(1,15),LearningRanks.summarize(10,List.of(10)).general());
        assertEquals(new LearningRanks.Rank(9,0),LearningRanks.summarize(4000,List.of(4000)).general());
    }

    @Test public void multilingualRankRequiresProgressInAtLeastTwoLanguages() {
        assertEquals(new LearningRanks.Rank(-1,5),LearningRanks.summarize(4000,List.of(4000,0)).multilingual());
        assertEquals(new LearningRanks.Rank(0,5),LearningRanks.summarize(4005,List.of(5,4000,3)).multilingual());
        assertEquals(new LearningRanks.Rank(9,0),LearningRanks.summarize(6000,List.of(2000,4000)).multilingual());
    }

    @Test public void multilingualSeriesAppearsWhenTwoLanguagesHaveKnownWords() {
        assertFalse(LearningRanks.summarize(0,List.of(0,0,0)).showMultilingual());
        assertFalse(LearningRanks.summarize(20,List.of(20,0,0)).showMultilingual());
        var firstSteps = LearningRanks.summarize(21,List.of(20,0,1));
        assertTrue(firstSteps.showMultilingual());
        assertEquals(new LearningRanks.Rank(-1,4),firstSteps.multilingual());
        assertTrue(LearningRanks.summarize(30,List.of(20,10)).showMultilingual());
    }
}
