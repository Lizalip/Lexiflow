package app.lexiflow.ui;

import app.lexiflow.R;
import java.util.List;

final class LearningGuides {
    enum Category { LANGUAGES, APP }
    record Guide(int title,int body,Category category,String language) {
        Guide(int title,int body,Category category) { this(title,body,category,null); }
        boolean available(String selected) { return language == null || language.equals(selected); }
    }
    static final List<Guide> ALL = List.of(
            new Guide(R.string.guide_grammar,R.string.guide_grammar_body,Category.LANGUAGES,"en"),
            new Guide(R.string.guide_sounds,R.string.guide_sounds_body,Category.LANGUAGES,"en"),
            new Guide(R.string.guide_english,R.string.guide_english_body,Category.LANGUAGES,"en"),
            new Guide(R.string.guide_german,R.string.guide_german_body,Category.LANGUAGES,"de"),
            new Guide(R.string.guide_spanish,R.string.guide_spanish_body,Category.LANGUAGES,"es"),
            new Guide(R.string.guide_french,R.string.guide_french_body,Category.LANGUAGES,"fr"),
            new Guide(R.string.guide_italian,R.string.guide_italian_body,Category.LANGUAGES,"it"),
            new Guide(R.string.guide_languages,R.string.guide_languages_body,Category.LANGUAGES),
            new Guide(R.string.guide_spacing,R.string.guide_spacing_body,Category.LANGUAGES),
            new Guide(R.string.guide_recall,R.string.guide_recall_body,Category.LANGUAGES),
            new Guide(R.string.guide_personal,R.string.guide_personal_body,Category.APP),
            new Guide(R.string.guide_lexiflow,R.string.guide_lexiflow_body,Category.APP));

    static List<Guide> visible(String language, Category category) {
        return ALL.stream().filter(guide -> guide.available(language)
                && (category == null || guide.category() == category)).collect(java.util.stream.Collectors.toList());
    }

    private LearningGuides() {}
}
