package com.meshledger.sim;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;

/**
 * A logistic regression trained by ml/train_logistic.py and run in plain Java from its JSON: the Day 23 receiver model
 * and the Day 24 server model. Scoring is a dot product and a sigmoid, so a phone can run it with no ML library.
 *
 * {@link #decide} maps the score to the same three answers as the Day 20 rules, at two thresholds.
 */
public final class LogisticModel {

    public enum Decision { ACCEPT, CONFIRM, REFUSE }

    private final String[] features;
    private final double[] mean, std, weights;
    private final double bias;

    LogisticModel(String[] features, double[] mean, double[] std, double[] weights, double bias) {
        this.features = features;
        this.mean = mean;
        this.std = std;
        this.weights = weights;
        this.bias = bias;
    }

    /** The receiver model shipped in the app, src/main/resources/models/receiver-v1.json, on ReceiverFeatures. */
    public static LogisticModel receiver() {
        return load("/models/receiver-v1.json", ReceiverFeatures.NAMES);
    }

    /** The server model, src/main/resources/models/server-v1.json, on ServerFeatures (Day 24). */
    public static LogisticModel server() {
        return load("/models/server-v1.json", ServerFeatures.NAMES);
    }

    static LogisticModel load(String resource, String[] expected) {
        try (InputStream in = LogisticModel.class.getResourceAsStream(resource)) {
            if (in == null) throw new IllegalStateException("no model at " + resource);
            return read(new ObjectMapper().readTree(in), expected);
        } catch (IOException e) {
            throw new IllegalStateException("can't read the model " + resource, e);
        }
    }

    /** The model in {@code m}, which must be trained on exactly the features {@code expected}, in that order. */
    static LogisticModel read(JsonNode m, String[] expected) {
        int k = m.get("features").size();
        String[] names = new String[k];
        double[] mean = new double[k], std = new double[k], w = new double[k];
        for (int j = 0; j < k; j++) {
            names[j] = m.get("features").get(j).asText();
            mean[j] = m.get("mean").get(j).asDouble();
            std[j] = m.get("std").get(j).asDouble();
            w[j] = m.get("weights").get(j).asDouble();
        }
        if (!java.util.Arrays.equals(names, expected)) {
            throw new IllegalArgumentException("model features " + java.util.Arrays.toString(names)
                    + " don't match the code's " + java.util.Arrays.toString(expected));
        }
        return new LogisticModel(names, mean, std, w, m.get("bias").asDouble());
    }

    /** The chance, by the model, that this payment is fraud. */
    public double score(double[] x) {
        double z = bias;
        for (int j = 0; j < weights.length; j++) z += weights[j] * (x[j] - mean[j]) / std[j];
        return z >= 0 ? 1 / (1 + Math.exp(-z)) : Math.exp(z) / (1 + Math.exp(z));
    }

    /**
     * The features that pushed this payment's score up the most, biggest first, at most {@code n}: each one's share of
     * the score before the sigmoid, weight times how far the feature is from its training mean. A case shows these so a
     * person (or the Day 25 investigator) can see why it opened.
     */
    public java.util.List<String> reasons(double[] x, int n) {
        java.util.List<Integer> up = new java.util.ArrayList<>();
        double[] part = new double[weights.length];
        for (int j = 0; j < weights.length; j++) {
            part[j] = weights[j] * (x[j] - mean[j]) / std[j];
            if (part[j] > 0) up.add(j);
        }
        up.sort((a, b) -> Double.compare(part[b], part[a]));
        return up.stream().limit(n).map(j -> features[j]).toList();
    }

    /** At or above {@code refuseAt}, refuse; at or above {@code confirmAt}, wait for an online check; else accept. */
    public Decision decide(double[] x, double confirmAt, double refuseAt) {
        double s = score(x);
        return s >= refuseAt ? Decision.REFUSE : s >= confirmAt ? Decision.CONFIRM : Decision.ACCEPT;
    }

    public String[] features() {
        return features.clone();
    }
}
