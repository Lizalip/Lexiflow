package app.lexiflow.data;

/** R04 state for a saved dictionary sense. */
public record MasteryState(int score, boolean auto, boolean manual, boolean warning, int recovery) {
    public static final int THRESHOLD = 12;
    public static final MasteryState EMPTY = new MasteryState(0, false, false, false, 0);

    public enum Kind {
        CHOICE, WRITTEN_TRANSLATION, MISSING_LETTERS, CONTEXT_CHOICE, CONTEXT_INPUT
    }

    public enum Direction { FOREIGN_TO_RU, RU_TO_FOREIGN, NEUTRAL }

    public MasteryState {
        if (score < 0 || score > THRESHOLD || auto != (score == THRESHOLD)
                || (warning && !auto) || recovery < 0 || recovery > 2
                || (!warning && recovery != 0)) {
            throw new IllegalArgumentException("Invalid mastery state");
        }
    }

    public boolean known() {
        return auto || manual;
    }

    public boolean visibleWarning() {
        return warning && !manual;
    }

    public MasteryState withManual(boolean marked) {
        return new MasteryState(score, auto, marked, warning, recovery);
    }

    public MasteryState answer(Kind kind, Direction direction, boolean correct) {
        validateExercise(kind, direction);
        if (manual) return this;
        if (auto) {
            if (!correct) return new MasteryState(score, true, false, true, 0);
            if (!warning) return this;
            if (recovery == 2) return new MasteryState(score, true, false, false, 0);
            return new MasteryState(score, true, false, true, recovery + 1);
        }
        int points = kind == Kind.WRITTEN_TRANSLATION ? 2 : 1;
        int next = Math.max(0, Math.min(THRESHOLD, score + (correct ? points : -1)));
        return new MasteryState(next, next == THRESHOLD, false, false, 0);
    }

    static void validateExercise(Kind kind, Direction direction) {
        if (kind == null || direction == null
                || (kind == Kind.WRITTEN_TRANSLATION && direction != Direction.RU_TO_FOREIGN)) {
            throw new IllegalArgumentException("Invalid exercise kind or direction");
        }
    }
}
