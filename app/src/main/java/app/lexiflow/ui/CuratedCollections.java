package app.lexiflow.ui;

import app.lexiflow.R;
import app.lexiflow.data.DictionaryRepository;
import java.util.ArrayList;
import java.util.List;

/** Exact sense references in the Stage 2 baseline and its approved extensions. */
final class CuratedCollections {
    record Word(DictionaryRepository.Entry entry,DictionaryRepository.Sense sense) {}
    record Collection(String language,int title,int icon,List<Word> words) {}
    private record Topic(String language,int title,int icon,String... ids) {}

    private static final List<Topic> TOPICS = List.of(
            new Topic("en",R.string.collection_conversation,R.drawable.ic_vocabulary,
                    "3660824e-f10c-5bea-bfa5-6edcd5cd5739/653543b2-b81e-533f-b543-a3d152532ff6",
                    "d6cb344a-9dc4-5ee9-a217-c6b146d1f5eb/302ffade-4db7-5721-855d-90a42c4392c4",
                    "06878df5-5a4c-56e3-9105-096783f6e0d4/2b1e013a-5c2f-50e6-b04f-650a4d1e0568",
                    "cefda97d-736f-53eb-a768-9f7cb32b7d8a/f8f2d204-a84d-5671-80b2-c7ee83fc3c59",
                    "0a58ee58-2368-5acd-9d43-dd867d1c5939/2653af41-7774-54c2-9aac-5d10005e41d4",
                    "4fa76f46-004a-57b7-9b36-a8bef297a7d4/1c00cf5a-5957-5fe0-8b2f-7773720acf88",
                    "8cce729d-7991-5cc7-8d7a-7d84025a0b47/a47a36fb-2176-5c7e-9145-369a95f80fb3",
                    "69f6a81e-5991-5b6c-b27b-612a9360f2e3/d0ca9c89-71f5-513c-97b6-23c04d8f4375",
                    "11fc1a5d-9a7a-5924-ab9d-b3a9d8aac6a5/e09476ee-c443-5005-99ce-7e5496b6c60d"),
            new Topic("en",R.string.collection_travel_city,R.drawable.ic_folder,
                    "01b41729-f3b6-52bf-b8a2-9ba67684dfa5/82ea1e31-7e93-5037-be41-0c8c0d058ea5",
                    "817c9c9a-fff1-5d1d-8049-a4c66cb703be/1deea213-c774-5e49-bd37-f43983302449",
                    "f42b9db0-887e-5586-8d55-008d68151442/93102b32-ba81-5b07-94a4-eb3e4ab7f3de",
                    "78ca14e9-e016-5c6c-a048-dd4c5408fe7f/8d985728-b3dc-5929-b24b-563305df12eb",
                    "fd0c9ef0-ff9e-5e21-a2f5-591db546df59/ce2cf161-7c53-51f7-8c09-f2a087bcfe6a",
                    "02a11c83-02b8-5adf-b03d-79bea4e89f47/8a0574be-5efc-5eef-94a3-43dd79446eae",
                    "d21914d7-141a-5ba1-9ecb-019e385c23f7/c40b094b-820a-5d44-b80c-dcbba4fde915",
                    "31368463-9556-58f6-8cdf-ab7faf4dda9c/4d845562-9e45-54b9-b87c-a42eb17fcbba",
                    "7e5eebcb-ebf5-5415-9fee-133e5d3650c0/ffa9e330-2a29-52e1-b06e-a1b404e60259",
                    "58a8b1b5-66bf-565b-82bf-6458ec1a71b4/52aa8491-fa53-527f-9c21-a45a9ab0e48c"),
            new Topic("en",R.string.collection_education,R.drawable.ic_rank_book,
                    "2d301c6e-cf33-5219-9eac-201269748984/e3195abf-7e70-58c9-b92f-acfb6b6f4c74",
                    "b8c35bfa-b89c-597a-90fa-ba7dc96afd2c/373f2086-d168-5f18-ba8d-73a9d294461f",
                    "2e422fcd-895c-52c8-9d62-18c60abbe055/aadf8fae-f3cd-59fd-aaf1-e2df8521b69c",
                    "1b07f221-ada5-5e5d-9c9f-0b18a91621e4/d8058d19-d03b-5faa-a713-67a08700d919",
                    "29ec5fce-60c0-53f6-85d1-006f4696aa58/5681bc7e-c33a-56e8-9fdb-be4b1032120b",
                    "8dec1698-7bba-5d74-aa5c-0a48d0aec919/ea320eea-df08-5a85-8e6b-1cd409c8e543",
                    "bd4b400c-bf49-5bf3-b4ad-f1d2edb9ce22/6885d42d-fb31-562f-ab24-3d9ec9641f01",
                    "b95e3bbe-802d-5208-879d-e572107603d8/3c4496d2-0b8f-5ff0-93e1-90db6086865f",
                    "dbd95d78-dd0d-5195-a001-f59ae6720442/b6a8c54f-4850-5a8b-9688-6cf7b7000f55",
                    "ef3da5b4-c896-5376-aaf9-9ab74e18611f/dd8bed5a-928a-556d-a8b7-5267f8a2929d"),
            new Topic("en",R.string.collection_work_tech,R.drawable.ic_folder,
                    "ab2d1ea9-0ef3-53a3-bb62-5bf08c09d6fd/7aa42d52-c0ed-5e26-b776-d58dc0ed0aff",
                    "2f0dbec1-77cf-57de-9c11-525f447eabd9/d3e67090-bd2f-5e06-ac52-4541ab593cbc",
                    "37433d07-6959-50d3-b81a-18c931384569/1eb24ce6-c0a3-508d-92eb-24784c0b5302",
                    "1fd74639-7615-5f72-95f4-7301164f3882/69b2415b-e454-55d4-9a05-8737152bc523",
                    "cb16acc4-f9ef-52dc-8fdb-7e3449efa57b/21ebc7b9-4804-53d3-8c80-b1820a853471",
                    "7743ed44-e48f-5d43-8957-3d933df4689d/1e5cb3f2-a257-58b9-bc9d-ab6221844f2a",
                    "682e8d66-86d2-58e2-9fa2-c8e4a0cfbe00/f3b5e90d-b2af-5f3e-ac85-757f4e3de2a9",
                    "63203766-ac96-5d2d-8472-90a6f0914c24/3df9abc4-6495-5edf-ab8e-e80251405db8",
                    "4054c3be-449d-5972-b5d0-a31de8b97761/55e2b9f8-24a4-53ee-bd74-8696333120c9",
                    "546deb70-7c7d-51c2-b46f-1888ee8c2ddf/e69556c3-06da-5cd1-b893-de08e1a6633c"),
            new Topic("en",R.string.collection_food,R.drawable.ic_folder,
                    "0d2e3814-7ebb-59f0-ae40-56e96ef3e11c/d969e1f8-5ec3-5ffd-a41a-574ee9c9bfaf",
                    "7c22157d-bf4e-53d0-9900-ecbd57311f54/7a3dc315-db30-5c2e-b10f-a8286027db5f",
                    "929a819a-b23c-571f-af2c-96c2e6c93658/da0ba4ad-4971-5d2c-97fa-417726ea6d8c",
                    "54128980-9597-599d-8b1a-2063436ac5e8/563ef312-8cb0-5a5d-a372-3bfd08049e17",
                    "b2b119de-0f5d-580d-94fc-448fc26b8190/9ea745a7-6b21-52a9-80de-ea2dd029c85b",
                    "45a9c0e2-4391-5a51-83de-d9d45b9bc981/a2246a7c-fdb4-54f9-bd67-9561040938a8",
                    "05614b3f-ce3e-5032-9e38-dc886ea4a41e/40978a22-7c88-5a5a-a5f4-c80e7d9297ec",
                    "9b765f31-fe51-5e37-89c3-73196847a2cc/c3ae73e7-a91b-5d5e-917d-aa5c14fda835"),
            new Topic("de",R.string.collection_work,R.drawable.ic_folder,
                    "518b5f18-3ae5-57d3-96f1-00cba52574ce/d155058c-4498-581d-ade3-e34ca44de3fc",
                    "0e6b8a9f-b260-5e29-b4a6-e7df01e3606a/f7bda8f1-e5ae-5105-a40d-0afb9fb4a316",
                    "60aacb5b-6357-5c6b-aafd-a57f0767af25/b32cf4be-fa46-53d1-b1fb-1f7a3a15f00a",
                    "fe5c6bd9-da9a-566c-8ee0-1eef18823662/7fc51b73-2679-51bd-8034-85370da4a1b6",
                    "22207a24-bf81-5ef4-85d0-a08b823741e1/d7a14fbf-515c-5277-aa0a-6f9f1f4e839a",
                    "9e1ed20a-8afe-5b65-9e42-ce11b38dd67f/e58df89b-ea32-54e3-8991-c61947e7a91d",
                    "c0877125-1996-5351-92c0-307a02a4db38/036150e4-d728-5d21-bb44-07d2c7a6a0c3"),
            new Topic("de",R.string.collection_time_place,R.drawable.ic_folder,
                    "46f82de3-75dd-5d2b-a4ea-710fa56d1607/421e60a3-fe8d-55b7-9927-7e5939957ee6",
                    "7ef7aabc-dae8-5efc-9e47-02b3861dfdee/a5355f00-1dfd-5d43-b65c-ed9b19581f46",
                    "f6965a41-f58f-5df3-b44e-abbf7bd400a7/85fad39a-181b-5e65-ad75-028d12865942",
                    "20235fd9-ec1f-5b4b-ade7-2ae9befd7574/79d592aa-1299-5669-9dfc-3755ecc76de8",
                    "cdd9a524-33d0-5f3f-a3ea-fbd60ce21b38/f1ddd2f5-9c46-56eb-90da-5bed5b18b9d9",
                    "a496f18d-391e-515f-a9c7-e84b5aad99cc/3b953deb-9ba8-5523-8b63-0a00512539b4",
                    "7ef8cb48-2500-5f86-8340-0354935a0968/7217d2b1-0de7-5127-ad04-b8c432d73c1c"),
            new Topic("de",R.string.collection_verbs,R.drawable.ic_vocabulary,
                    "c44dc028-35b4-5b7e-b47a-94802e7710b5/211bd51f-5277-51b3-8341-a0de752cb3ce",
                    "63dd655c-25cc-550a-b1c5-4b8e39c09630/45f2f7d5-0070-544c-b655-2bd1dcf3a619",
                    "68a1edb3-192c-513b-8052-cf591e9663ce/e8fe669b-f7a3-573d-b1fa-aee1a9805ad9",
                    "ccb26bfd-93eb-5901-8c22-61e83095cbbd/49e8140d-3303-5a52-90d8-3b61c5fe566c",
                    "d2094a55-c8ae-5960-bf52-fd2c5a141711/c0720a85-fa4a-5b7b-8141-f75e9edad31f",
                    "3ddbda10-35d8-566e-b690-46631e097a77/aee72741-c9f5-5156-8afa-e1240677396f",
                    "7a48d78b-2b5c-589e-9c33-fe17b246c052/06b49c93-c411-5c0b-8911-cdb67d252310"),
            new Topic("es",R.string.collection_time_place,R.drawable.ic_folder,
                    "336b4646-ab85-52a3-8787-46de673e7cd1/90084a50-5119-5460-ab01-2c8e37afe96f",
                    "cf960b97-c75f-5dcd-bd9a-e6fc83448e43/8afeb88d-525b-54cd-a4ff-afbb0cd9bbcc",
                    "59b68cc8-c343-5426-ab8b-f96609c4487c/8db1cee2-c587-5d6d-80c0-d49e41f7b0ec",
                    "fa6eef43-56fa-5b23-8f2b-a6e913bd8a61/3c3439e2-50e6-562f-9269-72184f1f6ecc",
                    "7f6e66b3-c40b-575b-aa04-707e0a15656a/6535ba24-70bb-5478-8bc7-e0893974ea7d",
                    "f52dc5c5-dd5f-5af0-b69c-6711727d13aa/b3aa947b-4f86-589b-b648-da823dd2e6ae",
                    "545b4cbd-c8b1-542a-aae7-a7c798244346/583caa11-88e6-57b9-850b-097555456ce5"),
            new Topic("es",R.string.collection_conversation,R.drawable.ic_vocabulary,
                    "73b1f3ef-d235-5218-86ba-2239a0d80602/77ebdd6b-11ea-5496-9abf-07e61210f441",
                    "a69840a8-d4f5-548f-b9b8-0b5e89dd1e31/c777a6fa-ac07-5996-8c30-095069c65b11",
                    "fbcec521-4860-5efd-a1f6-1bf97b61d7e4/6ee7f720-b30c-583a-9b0f-2cd79fc0411c",
                    "bd5f4b26-bb8d-5842-a936-63ddffeab20a/c6fde12a-39d7-52d5-8934-b423368b2231",
                    "bf25a20e-c81b-574e-9b6d-c067599f5082/61aed5f0-54c1-5fa1-86b4-4121efbcfd58",
                    "60d376f4-6bdc-56b7-9bde-b20e79a80a5f/5356fa1c-7189-563f-9c4e-b562f8bba38a",
                    "229b834e-f495-55bb-8fcc-cd0830e74407/57143976-6dc5-5fab-965f-3d45238ec5b2"),
            new Topic("es",R.string.collection_public_life,R.drawable.ic_rank_book,
                    "c3923f0b-febc-5b30-b63e-1c6fea497156/fb6eb67e-f50e-5fea-8a9d-01bfe7bdf297",
                    "322a513a-defe-524b-9ca4-8068224db695/59753341-434f-5980-b756-07a1100a59c6",
                    "58c9fc83-cf7f-5861-b76d-465decbe6195/795a7b4c-56f2-5db2-bd13-15fc6d7d19f0",
                    "76228460-2b8a-58cb-9ee0-caade71d23a4/f5a103aa-4674-52e5-8f47-41012e5131e9",
                    "0cfc13fa-137e-5458-b387-074287295742/d6949caa-61ed-5a1e-84c3-5b129c688c54",
                    "f8b18191-65f6-5790-8e21-b2b78c9eeade/4c998664-f483-53e2-8d3d-a7159e1e1476",
                    "04a0e6fe-d3ca-5197-8351-cef627356554/9b5e7d08-113c-5055-b0cd-319b251a1f55"),
            new Topic("fr",R.string.collection_describing,R.drawable.ic_vocabulary,
                    "fa850259-6066-54c4-ad6e-b087c99650e9/f6d1c3ff-01b8-5698-8921-16433a399d0f",
                    "664c2f59-afc7-5000-a581-734860806fe1/ad8bdb37-860f-5a49-b172-5416c14f05af",
                    "f296e06d-7ffe-54c2-9860-33fa3f05eaac/40da4c43-f3be-50b7-b797-c0b79f8b69b7",
                    "de7e852d-ef82-51e5-b6d1-e0711656ee49/c466218d-9b40-5ea7-af9a-b518c77f7515",
                    "e2115bf8-2f74-55c3-9927-f22de827dcd0/a4ba682a-b6ca-50a3-b90a-61b139d17722",
                    "35e684b1-365d-5936-b8e6-1c41a74caecf/f1f658b6-3efd-5401-801a-85961860c3eb",
                    "fd330a28-9889-56ec-85bc-0bcf2a7eeaa8/c7dbfc54-1b86-5cac-877b-dbd127e4fae0"),
            new Topic("fr",R.string.collection_public_life,R.drawable.ic_rank_book,
                    "a8f53379-ee51-5852-8ade-79b3c9db4f46/8482cb16-c25d-55ff-aac3-1cbd824b7837",
                    "1e3fdbbc-d0ef-5986-8057-61c6545f6b82/cb7dd89a-30a3-5b28-925d-d092b5a4bb3d",
                    "738e102b-552b-5d48-b408-47f6f504dccd/ee93c9db-4232-5416-aa50-d6ac392d4eea",
                    "421cc66d-8aa8-5528-b326-c175799f1e62/414d5db1-769f-529b-ab8a-f95d2ccd0086",
                    "909c0c1c-9c9d-5b8d-993e-61082bb83913/107cf71a-4d66-5b37-9e43-01897b75856a",
                    "1a35ad16-e43e-515d-a3b5-db2ea6feb9c2/7fc66b5b-7bef-51db-94eb-64f1f73a8a41",
                    "677663c6-0b58-5670-a330-4cc523833b67/cfa58bd8-8c39-5e37-823e-6da68e68e21e"),
            new Topic("it",R.string.collection_conversation,R.drawable.ic_vocabulary,
                    "2a1f028d-5c85-51c3-8377-7314b0d2c113/1fca49c6-e041-5b42-b40c-0774a2914552",
                    "33514e83-4b78-512b-9fd3-94985c37c1d2/6e6a0f5a-cbf7-5bc6-ae3a-86d6b8b5519f",
                    "c258e2de-346a-513f-bf5d-46acb674fef7/5bffc87d-67cc-5809-b454-0b66dd5d4a65",
                    "7d6facc3-01a2-5e94-93f4-f79ba6149334/95e3fefc-06bf-5aed-bce0-8f2b97966f31",
                    "58d2a0f2-c93e-5707-9912-965680eae34a/951f47da-49e5-569f-b4ff-9ed6390d3f80",
                    "f097b383-af42-55ab-aac4-3d4c1254cd65/c77b4a96-d994-5d3c-a272-d8425d3bac2e",
                    "67306d22-318e-52c4-9caa-25c8084faa94/e205bf72-924a-5dee-992f-a2f5e96f7504"),
            new Topic("it",R.string.collection_properties,R.drawable.ic_rank_book,
                    "c83e27da-3454-5f8c-8223-69c8f5833bd4/e666ed7e-2120-5a3a-9411-e071fd948dd1",
                    "8e9f24b4-a144-5113-abe9-6f2bb81ef24a/ff2ff88f-fa58-5d42-8275-90ae4c284e6f",
                    "7ccfe619-3f71-5608-ae25-4d0ea1c4bcc3/5b55849e-c448-5e2c-852f-52a7efc40c4c",
                    "8e58f8c1-8ae9-582f-8b44-91a870c0e9c7/14644a2b-65d5-5988-b0da-5a916f34214c",
                    "c1f1ca0b-ecc4-5850-af18-f959e5cb672c/9d5819d2-84aa-54ca-887f-ea5ddcb264fc",
                    "0b349a01-ffdd-570d-a0fb-094998e8ac4c/8c2b8085-7a20-536a-8661-2ff4a8c9e103",
                    "78e63421-2019-55bc-ac3f-cb8aafad7217/61a96848-4bab-52dc-93ec-55c086d907d3"),
            new Topic("it",R.string.collection_people_institutions,R.drawable.ic_folder,
                    "109f2d9f-7657-53ba-93df-8587c39fdd33/08fbe75d-e685-59df-a02f-bdff8af0879b",
                    "28242143-c19a-5a91-adf0-7de3c8a63685/e1731142-581f-555a-92eb-24bcd2a5ab82",
                    "622648c9-88bf-5f6e-a3bd-38ed5e2abdea/3b582b23-4068-52bf-8064-303abad35d75",
                    "bccbc0b1-d3d4-5b61-b588-fdde5e8b80bd/9e2c48e3-2beb-5e37-96ad-bf3cec7c8612",
                    "0859dd32-f78e-5320-badf-5c510565fa3c/6f515e68-4b28-5a70-aaef-f6c1a5b39838",
                    "a8e40b99-60e6-5cac-9247-0b5f8e29dc15/9b329fbb-bf38-515c-bb9d-9bbf3833b9a2",
                    "af1cf9be-044c-5d32-90d0-d962edc9f801/5afe6e53-ff18-5c75-8a4d-44ef36831b28"));

    private CuratedCollections() {}

    static List<Collection> load(DictionaryRepository dictionary) {
        var result = new ArrayList<Collection>();
        for (var topic : TOPICS) {
            if (!dictionary.installedLanguages().contains(topic.language())) continue;
            var words = new ArrayList<Word>();
            for (var ids : topic.ids()) {
                var pair = ids.split("/",2);
                var entry = dictionary.entry(pair[0]);
                if (entry == null || !topic.language().equals(entry.language())) continue;
                for (var sense : entry.senses()) {
                    if (pair[1].equals(sense.id()) && !ArticleDisplay.translations(sense,false).isEmpty()) {
                        words.add(new Word(entry,sense));
                        break;
                    }
                }
            }
            if (words.size() == topic.ids().length) {
                result.add(new Collection(topic.language(),topic.title(),topic.icon(),List.copyOf(words)));
            }
        }
        return List.copyOf(result);
    }
}
