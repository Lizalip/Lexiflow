package app.lexiflow.ui;

import java.util.Collection;

/** Preliminary product thresholds, expressed as known lemmas rather than exercise counts. */
final class LearningRanks {
    private static final int[] GENERAL = {0, 10, 25, 50, 100, 200, 400, 800, 1600, 3200};
    private static final int[] MULTILINGUAL = {5, 10, 25, 50, 100, 200, 400, 800, 1200, 2000};

    record Rank(int index,int remaining) {}
    record Summary(Rank general,Rank multilingual) {
        boolean showMultilingual() { return multilingual.index() >= 0 || multilingual.remaining() < MULTILINGUAL[0]; }
    }

    static int threshold(boolean multilingual,int index) {
        return (multilingual ? MULTILINGUAL : GENERAL)[index];
    }

    static int percent(Rank rank,boolean multilingual) {
        if (rank.remaining() == 0) return 100;
        int next = threshold(multilingual,rank.index()+1);
        int previous = rank.index() < 0 ? 0 : threshold(multilingual,rank.index());
        return 100 * (next - previous - rank.remaining()) / (next - previous);
    }

    private LearningRanks() {}

    static Summary summarize(int known,Collection<Integer> knownPerLanguage) {
        int secondLanguage = knownPerLanguage.stream().sorted(java.util.Comparator.reverseOrder())
                .skip(1).findFirst().orElse(0);
        return new Summary(rank(known,GENERAL),rank(secondLanguage,MULTILINGUAL));
    }

    private static Rank rank(int count,int[] thresholds) {
        int index = thresholds.length - 1;
        while (index >= 0 && count < thresholds[index]) index--;
        int remaining = index == thresholds.length - 1 ? 0 : thresholds[index + 1] - count;
        return new Rank(index,remaining);
    }
}
