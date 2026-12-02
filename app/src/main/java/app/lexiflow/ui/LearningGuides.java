package app.lexiflow.ui;

import app.lexiflow.R;
import java.util.List;

final class LearningGuides {
    enum Category { LANGUAGES, APP }
    record Guide(int title,int body,Category category) {}
    static final List<Guide> ALL = List.of(
            new Guide(R.string.guide_grammar,R.string.guide_grammar_body,Category.LANGUAGES),
            new Guide(R.string.guide_sounds,R.string.guide_sounds_body,Category.LANGUAGES),
            new Guide(R.string.guide_english,R.string.guide_english_body,Category.LANGUAGES),
            new Guide(R.string.guide_languages,R.string.guide_languages_body,Category.LANGUAGES),
            new Guide(R.string.guide_spacing,R.string.guide_spacing_body,Category.APP),
            new Guide(R.string.guide_recall,R.string.guide_recall_body,Category.APP),
            new Guide(R.string.guide_personal,R.string.guide_personal_body,Category.APP),
            new Guide(R.string.guide_lexiflow,R.string.guide_lexiflow_body,Category.APP));

    private LearningGuides() {}
}
