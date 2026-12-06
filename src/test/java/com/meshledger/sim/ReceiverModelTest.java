package com.meshledger.sim;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ReceiverModelTest {

    private final ReceiverModel model = ReceiverModel.bundled();

    // Java must score exactly as the Python that trained it: these were computed in Python from the same JSON.
    @Test
    void javaScoresWhatPythonComputes() {
        assertEquals(0.2114492710577437, model.score(new double[] {0.8, 0.8, 0, 0, Math.log1p(1), 0, 0}), 1e-12);
        assertEquals(0.003085926947060808, model.score(new double[] {0.1, 0.3, 0, 0, 0, 0, 0}), 1e-12);
    }

    @Test
    void aBiggerShareOfTheAllowanceScoresHigher() {
        double small = model.score(new double[] {0.1, 0.1, 0, 0, 0, 0, 0});
        double big = model.score(new double[] {0.9, 0.9, 0, 0, 0, 0, 0});
        double over = model.score(new double[] {0.9, 1.4, 1, 0, 0, 0, 0});
        assertTrue(small < big && big < over, small + " " + big + " " + over);
    }

    @Test
    void thresholdsMapTheScoreToThreeAnswers() {
        double[] x = {0.8, 0.8, 0, 0, Math.log1p(1), 0, 0}; // scores about 0.21
        assertEquals(ReceiverModel.Decision.ACCEPT, model.decide(x, 0.5, 0.9));
        assertEquals(ReceiverModel.Decision.CONFIRM, model.decide(x, 0.2, 0.9));
        assertEquals(ReceiverModel.Decision.REFUSE, model.decide(x, 0.1, 0.2));
    }

    @Test
    void theFeaturesMustMatchWhatTheModelWasTrainedOn() {
        assertArrayEquals(ReceiverFeatures.NAMES, model.features());
    }
}
