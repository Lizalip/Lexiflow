package app.lexiflow.ui;

import app.lexiflow.data.MasteryState;

record MasteryDisplay(int score, Band band) {
    enum Band { RED, YELLOW, GREEN }
    enum Mode { OFF, PERSONAL, ALL;
        boolean shows(boolean personal) { return this == ALL || this == PERSONAL && personal; }
    }

    static MasteryDisplay from(MasteryState state) {
        int score = state.known() ? MasteryState.THRESHOLD : state.score();
        Band band = state.known() ? Band.GREEN : score * 100 >= 45 * MasteryState.THRESHOLD ? Band.YELLOW : Band.RED;
        return new MasteryDisplay(score,band);
    }
}
