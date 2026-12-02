package app.lexiflow.ui;

import app.lexiflow.R;
import app.lexiflow.data.StudyLanguages;
import java.util.Set;
import org.junit.Test;
import static org.junit.Assert.*;

public class LanguageScopeTest {
    @Test public void defaultsOnlyToAnInstalledLanguageWhenAvailable() {
        assertEquals("es",StudyLanguages.availableOrFirst("es",Set.of("es","it")));
        assertEquals("fr",StudyLanguages.availableOrFirst("en",Set.of("fr","it")));
        assertEquals("en",StudyLanguages.availableOrFirst("de",Set.of("en")));
    }

    @Test public void englishGuidesCannotLeakToOtherLanguages() {
        for (String code : StudyLanguages.SUPPORTED) {
            long english = LearningGuides.ALL.stream().filter(guide -> "en".equals(guide.language())
                    && guide.available(code)).count();
            assertEquals("en".equals(code) ? 3 : 0,english);
            assertTrue(LearningGuides.ALL.stream().anyMatch(guide -> guide.title()==R.string.guide_lexiflow
                    && guide.available(code)));
        }
    }
}
