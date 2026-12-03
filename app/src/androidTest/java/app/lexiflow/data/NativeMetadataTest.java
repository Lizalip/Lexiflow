package app.lexiflow.data;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import java.util.Map;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;
import static org.junit.Assume.assumeTrue;

@RunWith(AndroidJUnit4.class)
public class NativeMetadataTest {
    @Test public void opensPinnedFixtureAndReadsNativeDefinitions() {
        var target = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assumeTrue("isolated languagecheck required","app.lexiflow.languagecheck".equals(target.getPackageName()));
        var dictionary = new LocalDictionaryRepository(target);
        try {
            dictionary.load();
            assertEquals(DictionaryRepository.Status.AVAILABLE,dictionary.status());
            assertTrue(dictionary.isSynthetic());
            for (var word : Map.of("de","Gebäude","es","edificio","fr","bâtiment","it","edificio").entrySet()) {
                var hits = dictionary.search(word.getValue(),false,word.getKey());
                assertFalse(hits.isEmpty());
                var entry = dictionary.entry(hits.get(0).entryId());
                assertTrue(entry.senses().stream().flatMap(sense -> sense.metadata().stream()).anyMatch(metadata ->
                        "definition".equals(metadata.kind()) && word.getKey().equals(metadata.language())
                                && !metadata.attribution().isBlank()));
            }
        } finally {
            dictionary.close();
        }
    }
}
