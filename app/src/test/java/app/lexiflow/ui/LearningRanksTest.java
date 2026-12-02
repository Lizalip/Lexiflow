package app.lexiflow.ui;

import java.util.List;
import org.junit.Test;
import static org.junit.Assert.assertEquals;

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
}
