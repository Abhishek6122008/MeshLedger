package com.meshledger.sim;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;

/**
 * The Day 23 receiver model, run in plain Java: a logistic regression trained by ml/train_receiver.py and loaded from
 * its JSON. Scoring is a dot product and a sigmoid, so a phone can run it with no ML library.
 *
 * {@link #decide} maps the score to the same three answers as the Day 20 rules, at two thresholds.
 */
public final class ReceiverModel {

    public enum Decision { ACCEPT, CONFIRM, REFUSE }

    private final String[] features;
    private final double[] mean, std, weights;
    private final double bias;

    ReceiverModel(String[] features, double[] mean, double[] std, double[] weights, double bias) {
        this.features = features;
        this.mean = mean;
        this.std = std;
        this.weights = weights;
        this.bias = bias;
    }

    /** The model shipped in the app, src/main/resources/models/receiver-v1.json. */
    public static ReceiverModel bundled() {
        try (InputStream in = ReceiverModel.class.getResourceAsStream("/models/receiver-v1.json")) {
            return read(new ObjectMapper().readTree(in));
        } catch (IOException e) {
            throw new IllegalStateException("can't read the bundled receiver model", e);
        }
    }

    static ReceiverModel read(JsonNode m) {
        int k = m.get("features").size();
        String[] names = new String[k];
        double[] mean = new double[k], std = new double[k], w = new double[k];
        for (int j = 0; j < k; j++) {
            names[j] = m.get("features").get(j).asText();
            mean[j] = m.get("mean").get(j).asDouble();
            std[j] = m.get("std").get(j).asDouble();
            w[j] = m.get("weights").get(j).asDouble();
        }
        if (!java.util.Arrays.equals(names, ReceiverFeatures.NAMES)) {
            throw new IllegalArgumentException("model features " + java.util.Arrays.toString(names)
                    + " don't match ReceiverFeatures " + java.util.Arrays.toString(ReceiverFeatures.NAMES));
        }
        return new ReceiverModel(names, mean, std, w, m.get("bias").asDouble());
    }

    /** The chance, by the model, that this payment is fraud. */
    public double score(double[] x) {
        double z = bias;
        for (int j = 0; j < weights.length; j++) z += weights[j] * (x[j] - mean[j]) / std[j];
        return z >= 0 ? 1 / (1 + Math.exp(-z)) : Math.exp(z) / (1 + Math.exp(z));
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
