package com.meshledger.sim;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class EvaluationTest {

    @Test
    void aPerfectRankingScoresOne() {
        assertEquals(1.0, Evaluation.averagePrecision(new double[] {0.9, 0.8, 0.1, 0.0},
                new boolean[] {true, true, false, false}), 1e-12);
    }

    @Test
    void aKnownRanking() {
        // ranks: fraud, honest, fraud -> precision 1/1 at the first, 2/3 at the second: (1 + 2/3) / 2
        assertEquals((1 + 2.0 / 3) / 2, Evaluation.averagePrecision(new double[] {0.9, 0.5, 0.1},
                new boolean[] {true, false, true}), 1e-12);
    }

    // A score that says the same thing for everyone knows nothing: it scores the share of fraud.
    @Test
    void aConstantScoreGetsTheShareOfFraud() {
        assertEquals(0.25, Evaluation.averagePrecision(new double[] {0, 0, 0, 0},
                new boolean[] {true, false, false, false}), 1e-12);
    }

    @Test
    void theRulesRefuseConfirmOrAccept() {
        assertEquals(1, Evaluation.rules(new double[] {0.5, 1.2, 1, 0, 0, 0, 0}));
        assertEquals(1, Evaluation.rules(new double[] {0.5, 0.5, 0, 1, 0, 0, 0}));
        assertEquals(0.5, Evaluation.rules(new double[] {0.1, 0.1, 0, 0, Math.log1p(6), 0, 0}));
        assertEquals(0, Evaluation.rules(new double[] {0.1, 0.1, 0, 0, Math.log1p(5), 0, 0}));
    }

    // The roadmap's Day 23 proof, kept as a test so it can't quietly regress: on rings it never saw, the model beats
    // the rules.
    @Test
    void onHeldOutRingsTheModelBeatsTheRules() {
        java.util.List<Payment> log = new FraudSimulator(EvaluateReceiverCli.cli(1)).run();
        java.util.Set<Long> test = new java.util.HashSet<>();
        for (Payment p : Split.byGroup(log, 0.3, 1).test()) test.add(p.id());
        var rows = ReceiverFeatures.of(log).stream().filter(r -> test.contains(r.payment().id())).toList();
        Evaluation.Report r = Evaluation.compare("held out", rows, LogisticModel.receiver());
        assertTrue(r.model() > r.rules(), "model " + r.model() + " vs rules " + r.rules());
    }

    // Day 24's proof: on the same held-out payments the server, seeing every basement, beats the rules run on what it
    // sees, which beat the receiver's model, which sees one basement. And working out one payment stays cheap.
    @Test
    void theServerSeesMoreThanTheReceiver() {
        java.util.List<Payment> log = new FraudSimulator(EvaluateReceiverCli.cli(1)).run();
        java.util.Set<Long> test = new java.util.HashSet<>();
        for (Payment p : Split.byGroup(log, 0.3, 1).test()) test.add(p.id());
        var seen = ServerFeatures.of(log).stream().filter(r -> test.contains(r.payment().id())).toList();
        var offline = ReceiverFeatures.of(log).stream().filter(r -> test.contains(r.payment().id())).toList();
        Evaluation.Report server = Evaluation.compare("server", seen, LogisticModel.server());
        Evaluation.Report receiver = Evaluation.compare("receiver", offline, LogisticModel.receiver());
        assertTrue(server.model() > server.rules() && server.rules() > receiver.model(),
                "server " + server.model() + ", rules on its features " + server.rules() + ", receiver " + receiver.model());
        assertTrue(EvaluateServerCli.microsPerPayment(log, LogisticModel.server()) < 1_000, "under a millisecond each");
    }
}
