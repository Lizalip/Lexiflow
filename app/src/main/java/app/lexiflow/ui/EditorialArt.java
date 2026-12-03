package app.lexiflow.ui;

import app.lexiflow.R;

/** Approved art keyed by existing content resources rather than translated titles. */
final class EditorialArt {
    private static final int[] GENERAL = {
        R.drawable.lf_rank_01, R.drawable.lf_rank_02, R.drawable.lf_rank_03, R.drawable.lf_rank_04,
        R.drawable.lf_rank_05, R.drawable.lf_rank_06, R.drawable.lf_rank_07, R.drawable.lf_rank_08,
        R.drawable.lf_rank_09, R.drawable.lf_rank_10
    };
    private static final int[] MULTILINGUAL = {
        R.drawable.lf_multi_rank_01,
        R.drawable.lf_multi_rank_02,
        R.drawable.lf_multi_rank_03,
        R.drawable.lf_multi_rank_04,
        R.drawable.lf_multi_rank_05,
        R.drawable.lf_multi_rank_06,
        R.drawable.lf_multi_rank_07,
        R.drawable.lf_multi_rank_08,
        R.drawable.lf_multi_rank_09,
        R.drawable.lf_multi_rank_10
    };

    private EditorialArt() {}

    static int rank(boolean multilingual,int index) {
        return (multilingual ? MULTILINGUAL : GENERAL)[Math.max(0,index)];
    }

    static int guide(int title) {
        if (title == R.string.guide_grammar) return R.drawable.lf_motif_open_book;
        if (title == R.string.guide_sounds) return R.drawable.lf_motif_telescope;
        if (title == R.string.guide_english) return R.drawable.lf_art_gift_books;
        if (title == R.string.guide_german) return R.drawable.lf_art_ink_quill;
        if (title == R.string.guide_spanish) return R.drawable.lf_motif_signpost;
        if (title == R.string.guide_french) return R.drawable.lf_art_magnifier;
        if (title == R.string.guide_italian) return R.drawable.lf_art_architecture;
        if (title == R.string.guide_languages) return R.drawable.lf_art_calendar;
        if (title == R.string.guide_spacing) return R.drawable.lf_motif_hourglass;
        if (title == R.string.guide_recall) return R.drawable.lf_art_target;
        if (title == R.string.guide_personal) return R.drawable.lf_motif_reading_room;
        if (title == R.string.guide_lexiflow) return R.drawable.lf_art_notebook;
        return R.drawable.lf_motif_open_book;
    }

    static int collection(int title) {
        if (title == R.string.collection_conversation) return R.drawable.lf_motif_open_book;
        if (title == R.string.collection_travel) return R.drawable.lf_motif_balloon;
        if (title == R.string.collection_travel_city) return R.drawable.lf_motif_journey;
        if (title == R.string.collection_education) return R.drawable.lf_motif_lantern;
        if (title == R.string.collection_work) return R.drawable.lf_motif_reading_room;
        if (title == R.string.collection_work_tech) return R.drawable.lf_motif_telescope;
        if (title == R.string.collection_technology) return R.drawable.lf_motif_telescope;
        if (title == R.string.collection_food) return R.drawable.lf_motif_reading_room;
        if (title == R.string.collection_verbs) return R.drawable.lf_motif_study_book;
        if (title == R.string.collection_emotions) return R.drawable.lf_motif_moon_city;
        if (title == R.string.collection_city) return R.drawable.lf_motif_signpost;
        if (title == R.string.collection_time_place) return R.drawable.lf_motif_compass;
        if (title == R.string.collection_public_life) return R.drawable.lf_motif_arch;
        if (title == R.string.collection_describing) return R.drawable.lf_motif_journey;
        if (title == R.string.collection_properties) return R.drawable.lf_motif_study_book;
        if (title == R.string.collection_people_institutions) return R.drawable.lf_motif_globe;
        return R.drawable.lf_art_gift_books;
    }
}
