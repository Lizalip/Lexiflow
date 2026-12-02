package app.lexiflow.ui;

import app.lexiflow.R;
import app.lexiflow.data.DictionaryRepository;
import app.lexiflow.data.StudyLanguages;
import java.util.ArrayList;
import java.util.List;

/** Snapshot of sense IDs reviewed against the Stage 2 EN/RU baseline. */
final class CuratedCollections {
    record Word(DictionaryRepository.Entry entry,DictionaryRepository.Sense sense) {}
    record Collection(int title,int icon,List<Word> words) {}
    private record Topic(int title,int icon,String... ids) {}

    private static final List<Topic> TOPICS = List.of(
            new Topic(R.string.collection_conversation,R.drawable.ic_vocabulary,
                    "3660824e-f10c-5bea-bfa5-6edcd5cd5739/653543b2-b81e-533f-b543-a3d152532ff6",
                    "d6cb344a-9dc4-5ee9-a217-c6b146d1f5eb/302ffade-4db7-5721-855d-90a42c4392c4",
                    "06878df5-5a4c-56e3-9105-096783f6e0d4/2b1e013a-5c2f-50e6-b04f-650a4d1e0568"),
            new Topic(R.string.collection_travel,R.drawable.ic_folder,
                    "01b41729-f3b6-52bf-b8a2-9ba67684dfa5/82ea1e31-7e93-5037-be41-0c8c0d058ea5",
                    "817c9c9a-fff1-5d1d-8049-a4c66cb703be/1deea213-c774-5e49-bd37-f43983302449",
                    "f42b9db0-887e-5586-8d55-008d68151442/93102b32-ba81-5b07-94a4-eb3e4ab7f3de"),
            new Topic(R.string.collection_education,R.drawable.ic_rank_book,
                    "2d301c6e-cf33-5219-9eac-201269748984/e3195abf-7e70-58c9-b92f-acfb6b6f4c74",
                    "b8c35bfa-b89c-597a-90fa-ba7dc96afd2c/373f2086-d168-5f18-ba8d-73a9d294461f",
                    "2e422fcd-895c-52c8-9d62-18c60abbe055/aadf8fae-f3cd-59fd-aaf1-e2df8521b69c"),
            new Topic(R.string.collection_work,R.drawable.ic_folder,
                    "ab2d1ea9-0ef3-53a3-bb62-5bf08c09d6fd/7aa42d52-c0ed-5e26-b776-d58dc0ed0aff",
                    "2f0dbec1-77cf-57de-9c11-525f447eabd9/d3e67090-bd2f-5e06-ac52-4541ab593cbc",
                    "37433d07-6959-50d3-b81a-18c931384569/1eb24ce6-c0a3-508d-92eb-24784c0b5302"),
            new Topic(R.string.collection_technology,R.drawable.ic_settings,
                    "1fd74639-7615-5f72-95f4-7301164f3882/69b2415b-e454-55d4-9a05-8737152bc523",
                    "cb16acc4-f9ef-52dc-8fdb-7e3449efa57b/21ebc7b9-4804-53d3-8c80-b1820a853471",
                    "7743ed44-e48f-5d43-8957-3d933df4689d/1e5cb3f2-a257-58b9-bc9d-ab6221844f2a"),
            new Topic(R.string.collection_food,R.drawable.ic_folder,
                    "0d2e3814-7ebb-59f0-ae40-56e96ef3e11c/d969e1f8-5ec3-5ffd-a41a-574ee9c9bfaf",
                    "7c22157d-bf4e-53d0-9900-ecbd57311f54/7a3dc315-db30-5c2e-b10f-a8286027db5f",
                    "929a819a-b23c-571f-af2c-96c2e6c93658/da0ba4ad-4971-5d2c-97fa-417726ea6d8c"),
            new Topic(R.string.collection_verbs,R.drawable.ic_vocabulary,
                    "1b07f221-ada5-5e5d-9c9f-0b18a91621e4/d8058d19-d03b-5faa-a713-67a08700d919",
                    "29ec5fce-60c0-53f6-85d1-006f4696aa58/5681bc7e-c33a-56e8-9fdb-be4b1032120b",
                    "8dec1698-7bba-5d74-aa5c-0a48d0aec919/ea320eea-df08-5a85-8e6b-1cd409c8e543"),
            new Topic(R.string.collection_emotions,R.drawable.ic_rank_book,
                    "cefda97d-736f-53eb-a768-9f7cb32b7d8a/f8f2d204-a84d-5671-80b2-c7ee83fc3c59",
                    "0a58ee58-2368-5acd-9d43-dd867d1c5939/2653af41-7774-54c2-9aac-5d10005e41d4",
                    "4fa76f46-004a-57b7-9b36-a8bef297a7d4/1c00cf5a-5957-5fe0-8b2f-7773720acf88"),
            new Topic(R.string.collection_city,R.drawable.ic_folder,
                    "78ca14e9-e016-5c6c-a048-dd4c5408fe7f/8d985728-b3dc-5929-b24b-563305df12eb",
                    "fd0c9ef0-ff9e-5e21-a2f5-591db546df59/ce2cf161-7c53-51f7-8c09-f2a087bcfe6a",
                    "02a11c83-02b8-5adf-b03d-79bea4e89f47/8a0574be-5efc-5eef-94a3-43dd79446eae"));

    private CuratedCollections() {}

    static List<Collection> load(DictionaryRepository dictionary) {
        var result = new ArrayList<Collection>();
        if (!dictionary.installedLanguages().contains(StudyLanguages.DEFAULT)) return result;
        for (var topic : TOPICS) {
            var words = new ArrayList<Word>();
            for (var ids : topic.ids()) {
                var pair = ids.split("/",2);
                var entry = dictionary.entry(pair[0]);
                if (entry == null || !StudyLanguages.DEFAULT.equals(entry.language())) continue;
                for (var sense : entry.senses()) {
                    if (pair[1].equals(sense.id()) && !ArticleDisplay.translations(sense,false).isEmpty()) {
                        words.add(new Word(entry,sense));
                        break;
                    }
                }
            }
            if (words.size() >= 2) result.add(new Collection(topic.title(),topic.icon(),List.copyOf(words)));
        }
        return List.copyOf(result);
    }
}
