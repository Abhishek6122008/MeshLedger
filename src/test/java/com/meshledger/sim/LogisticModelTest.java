package com.meshledger.sim;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class LogisticModelTest {

    private final LogisticModel model = LogisticModel.receiver();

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
        assertEquals(LogisticModel.Decision.ACCEPT, model.decide(x, 0.5, 0.9));
        assertEquals(LogisticModel.Decision.CONFIRM, model.decide(x, 0.2, 0.9));
        assertEquals(LogisticModel.Decision.REFUSE, model.decide(x, 0.1, 0.2));
    }

    @Test
    void theFeaturesMustMatchWhatTheModelWasTrainedOn() {
        assertArrayEquals(ReceiverFeatures.NAMES, model.features());
    }

    @Test
    void aModelTrainedOnOtherFeaturesIsRefused() throws Exception {
        var json = new com.fasterxml.jackson.databind.ObjectMapper().readTree(
                "{\"features\":[\"a\"],\"mean\":[0],\"std\":[1],\"weights\":[1],\"bias\":0}");
        assertThrows(IllegalArgumentException.class, () -> LogisticModel.read(json, ReceiverFeatures.NAMES));
        assertEquals(0.5, LogisticModel.read(json, new String[] {"a"}).score(new double[] {0}), 1e-12);
    }

    // The server model too must score exactly as Python does on its JSON.
    @Test
    void theServerModelScoresWhatPythonComputes() {
        LogisticModel server = LogisticModel.server();
        assertArrayEquals(ServerFeatures.NAMES, server.features());
        assertEquals(0.07444183930646243,
                server.score(new double[] {0.8, 0.8, 0, 0, Math.log1p(1), 0, Math.log1p(1), 0, 0, 0}), 1e-12);
        assertEquals(0.9999386057546745,
                server.score(new double[] {0.5, 1.3, 1, 1, 0, Math.log1p(1), 0, 0, 0, Math.log1p(2)}), 1e-12);
    }

    @Test
    void theReasonsAreTheFeaturesThatPushedTheScoreUp() throws Exception {
        var json = new com.fasterxml.jackson.databind.ObjectMapper().readTree("{\"features\":[\"a\",\"b\",\"c\"],"
                + "\"mean\":[0,0,0],\"std\":[1,1,1],\"weights\":[1,3,-2],\"bias\":0}");
        LogisticModel m = LogisticModel.read(json, new String[] {"a", "b", "c"});
        assertEquals(java.util.List.of("b", "a"), m.reasons(new double[] {2, 1, 1}, 3)); // 3 > 2; c pulls down
        assertEquals(java.util.List.of("b"), m.reasons(new double[] {2, 1, 1}, 1));
        assertEquals(java.util.List.of(), m.reasons(new double[] {0, 0, 1}, 3));
    }
}
