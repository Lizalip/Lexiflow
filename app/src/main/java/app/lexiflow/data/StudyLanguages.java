package app.lexiflow.data;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.Map;

public final class StudyLanguages {
    public static final String DEFAULT = "en";
    public static final String TRANSLATION = "ru";
    public static final Set<String> SUPPORTED = Collections.unmodifiableSet(
            new LinkedHashSet<>(Arrays.asList(DEFAULT,"de","es","fr","it")));
    record ResearchSource(String pair,String sha256) {
        String url() {
            return "https://download.freedict.org/dictionaries/"+pair+"/2025.11.23/freedict-"+pair+"-2025.11.23.src.tar.xz";
        }
    }
    static final Map<String,ResearchSource> ADDITIONS = Map.of(
            "de",new ResearchSource("deu-rus","8bd193eeb058e65d9085beb7e90ef48e8ea7de16afaae4af637821c40de9ed4c"),
            "es",new ResearchSource("spa-rus","1a64b0d8b3af5ec9258c91adf9b1b099c36fc62e9d474a9862b81e2d813bba67"),
            "fr",new ResearchSource("fra-rus","b54d42d111328d57d2f101bb250fc62028f4808f95ffd924803d858b2ed8b371"),
            "it",new ResearchSource("ita-rus","8f922871ab613613ed43952a831d35c58e31bda59975e86a87c135ec2c64c823"));

    public static String availableOrFirst(String preferred,Set<String> available) {
        if (preferred != null && available.contains(preferred)) return preferred;
        return SUPPORTED.stream().filter(available::contains).findFirst().orElse(DEFAULT);
    }

    private StudyLanguages() {}

    static String translationOf(String articleLanguage) {
        return TRANSLATION.equals(articleLanguage) ? DEFAULT : TRANSLATION;
    }
}
