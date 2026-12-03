package app.lexiflow.ui;

import app.lexiflow.R;
import java.util.Map;
import org.junit.Test;
import static org.junit.Assert.*;

public class LearningGuidesTest {
    @Test public void showsEachIntroductionOnlyForItsLanguageAndKeepsGeneralGuides() {
        var introductions = Map.of("en",R.string.guide_grammar,"de",R.string.guide_german,
                "es",R.string.guide_spanish,"fr",R.string.guide_french,"it",R.string.guide_italian);
        assertEquals(12,LearningGuides.ALL.size());
        for (String code : introductions.keySet()) {
            var visible = LearningGuides.ALL.stream().filter(guide -> guide.available(code))
                    .map(LearningGuides.Guide::title).collect(java.util.stream.Collectors.toSet());
            assertTrue(visible.contains(introductions.get(code)));
            assertTrue(visible.contains(R.string.guide_lexiflow));
            assertEquals("en".equals(code) ? 8 : 6,visible.size());
            for (String other : introductions.keySet()) {
                if (!other.equals(code)) assertFalse(visible.contains(introductions.get(other)));
            }
        }
    }
}
