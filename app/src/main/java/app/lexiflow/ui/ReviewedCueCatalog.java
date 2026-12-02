package app.lexiflow.ui;

import android.content.res.AssetManager;
import app.lexiflow.data.DictionaryRepository;
import app.lexiflow.data.LocalDictionaryRepository;
import app.lexiflow.data.MasteryState.Direction;
import app.lexiflow.data.StudyJournal;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import org.json.JSONException;
import org.json.JSONObject;

/** Optional reviewed inputs tied to one immutable dictionary manifest. */
final class ReviewedCueCatalog {
    private static final String ASSET = "reviewed-cues.json";
    private static final int MAX_BYTES = 1_000_000;
    private static final Set<String> LICENSES = Set.of("CC BY 2.0 FR","CC0 1.0");

    private ReviewedCueCatalog() {}

    static Map<String,QuizFactory.ReviewedCue> load(AssetManager assets,LocalDictionaryRepository dictionary) {
        String hash = dictionary.corpusManifestSha256();
        if (hash == null) return Map.of();
        try (var stream = assets.open(ASSET)) {
            var data = new ByteArrayOutputStream();
            byte[] chunk = new byte[8192];
            for (int count; (count = stream.read(chunk)) != -1;) {
                if (data.size() + count > MAX_BYTES) return Map.of();
                data.write(chunk,0,count);
            }
            return parse(new JSONObject(new String(data.toByteArray(),StandardCharsets.UTF_8)),hash,dictionary::entry);
        } catch (java.io.FileNotFoundException missing) {
            return Map.of();
        } catch (IOException | JSONException | IllegalArgumentException invalid) {
            android.util.Log.w("LexiFlowStudy","Reviewed cue catalog failed validation");
            return Map.of();
        }
    }

    static Map<String,QuizFactory.ReviewedCue> parse(JSONObject doc,String hash,
                                                     Function<String,DictionaryRepository.Entry> entries)
            throws JSONException {
        if (doc.getInt("schema") != 1 || !hash.equals(doc.getString("manifest_sha256"))) return Map.of();
        var catalog = new HashMap<String,QuizFactory.ReviewedCue>();
        var records = doc.getJSONArray("cues");
        for (int i=0;i<records.length();i++) {
            var row = records.getJSONObject(i);
            var senseId = row.getString("sense_id");
            var entry = entries.apply(row.getString("entry_id"));
            if (!row.getBoolean("reviewed") || entry == null
                    || entry.senses().stream().noneMatch(sense -> senseId.equals(sense.id()))) {
                throw new JSONException("Unreviewed cue or missing sense");
            }
            String cue = row.getString("cue").trim();
            var answers = row.getJSONArray("accepted_spellings");
            boolean written = row.getBoolean("written");
            if (cue.isEmpty() || answers.length() != 1
                    || !key(entry.spelling()).equals(key(answers.getString(0)))) {
                throw new JSONException("Invalid cue or ambiguous answer");
            }
            var example = row.optJSONObject("context");
            String sentence = "";
            String attribution = "";
            int start = 0;
            int end = 0;
            List<String> distractors = List.of();
            if (example != null) {
                sentence = example.getString("sentence");
                start = example.getInt("start_code_point");
                end = example.getInt("end_code_point");
                var license = example.getString("license");
                var author = example.getString("author").trim();
                long id = example.getLong("tatoeba_id");
                if (!LICENSES.contains(license) || author.isEmpty() || id <= 0) {
                    throw new JSONException("Unverified attribution");
                }
                attribution = "Tatoeba #" + id + " · " + author + " · " + license;
                var options = example.getJSONArray("reviewed_distractors");
                var words = new ArrayList<String>();
                for (int j=0;j<options.length();j++) {
                    String item = options.getString(j).trim();
                    if (item.isEmpty() || key(item).equals(key(entry.spelling()))) {
                        throw new JSONException("Invalid distractor");
                    }
                    words.add(item);
                }
                distractors = List.copyOf(words);
            }
            var reviewed = new QuizFactory.ReviewedCue(cue,sentence,start,end,attribution,distractors,written);
            if ((!written && example == null) || (example != null && QuizFactory.contextPrompt(reviewed,entry.spelling()) == null)
                    || catalog.putIfAbsent(senseId,reviewed) != null) {
                throw new JSONException("Invalid contextual span or duplicate sense");
            }
        }
        return Map.copyOf(catalog);
    }

    private static String key(String value) { return StudyJournal.normalizedAnswer(value,Direction.NEUTRAL); }
}
