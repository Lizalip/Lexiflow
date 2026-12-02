package app.lexiflow.data;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

public final class StudyLanguages {
    public static final String DEFAULT = "en";
    public static final String TRANSLATION = "ru";
    public static final Set<String> SUPPORTED = Collections.unmodifiableSet(
            new LinkedHashSet<>(Arrays.asList(DEFAULT,"de","es","fr","it")));

    private StudyLanguages() {}

    static String translationOf(String articleLanguage) {
        return TRANSLATION.equals(articleLanguage) ? DEFAULT : TRANSLATION;
    }
}
