package app.lexiflow.ui;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import app.lexiflow.data.DictionaryRepository;
import java.util.List;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class ReviewedCueCatalogTest {
    // Synthetic sense and example used only to exercise the loader.
    private static final String FIXTURE = """
            {"schema":1,"manifest_sha256":"fixture","cues":[{"entry_id":"entry","sense_id":"sense",
              "cue":"Бумажное издание","reviewed":true,"written":false,"accepted_spellings":["book"],
              "context":{"sentence":"Read the book.","start_code_point":9,"end_code_point":13,
              "license":"CC0 1.0","author":"Fixture","tatoeba_id":1,"reviewed_distractors":[]}}]}
            """;

    @Test public void reviewedContextIsBoundToManifestAndSense() throws JSONException {
        var catalog = ReviewedCueCatalog.parse(new JSONObject(FIXTURE),"fixture",this::entry);
        assertEquals("Read the ___.",QuizFactory.contextPrompt(catalog.get("sense"),"book"));
        assertFalse(catalog.get("sense").written());
        assertTrue(ReviewedCueCatalog.parse(new JSONObject(FIXTURE),"other",this::entry).isEmpty());
    }

    @Test public void rejectsUnknownSenseUnreviewedEvidenceAndAmbiguity() {
        for (String invalid : List.of(FIXTURE.replace("\"sense\"","\"missing\""),
                FIXTURE.replace("\"reviewed\":true","\"reviewed\":false"),
                FIXTURE.replace("\"book\"]","\"book\",\"volume\"]"),
                FIXTURE.replace("\"end_code_point\":13","\"end_code_point\":12"))) {
            assertThrows(JSONException.class,
                    () -> ReviewedCueCatalog.parse(new JSONObject(invalid),"fixture",this::entry));
        }
    }

    private DictionaryRepository.Entry entry(String id) {
        if (!"entry".equals(id)) return null;
        var sense = new DictionaryRepository.Sense("sense",1,List.of("книга"),List.of(),"Fixture",List.of(),null);
        return new DictionaryRepository.Entry("entry","book","n",List.of(sense),"Fixture",List.of(),List.of(),"en");
    }
}
