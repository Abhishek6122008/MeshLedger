package com.meshledger.sim;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/** Score before consulting labels. Select the first flagged payment per mule ring for evaluation.
 * Evidence includes unrelated transfers at the same minute. Only the evaluator gets the answer key. */
public final class RingDemoCli {
    public static void main(String[] args) throws Exception {
        List<Payment> log = new FraudSimulator(EvaluateReceiverCli.cli(2)).run();
        LogisticModel model = LogisticModel.server();
        var seen = new HashSet<String>();
        var json = new ObjectMapper();
        for (var row : ServerFeatures.of(log)) {
            Payment center = row.payment();
            double score = model.score(row.x());
            if (score < 0.5 || center.kind() != Kind.MULE || !seen.add(center.group())) continue;
            var members = new TreeSet<String>();
            var evidence = log.stream().filter(p -> p.minute() == center.minute()).map(p -> {
                if (center.group().equals(p.group())) members.add(p.sender());
                return Map.of("transactionId", p.id(), "sender", p.sender(), "receiver", p.receiver());
            }).toList();
            System.out.println(json.writeValueAsString(Map.of("center", center.id(), "score", score,
                    "reasons", model.reasons(row.x(), 3), "payments", evidence, "expected", members)));
        }
        if (seen.isEmpty()) throw new IllegalStateException("No flagged ring");
    }
}
