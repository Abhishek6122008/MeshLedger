#!/usr/bin/env python3
"""Train a logistic regression on a feature CSV (the columns before `fraud`), written as JSON for LogisticModel to run:
the Day 23 receiver model on ReceiverFeatures, and the Day 24 server model on ServerFeatures.

Standard library only, so it runs anywhere Python 3.9+ does, with nothing to install, and gives the same model every
time for the same input (no randomness: the weights start at zero and full-batch gradient descent is deterministic).

    python3 ml/train_logistic.py bench/results/sim/receiver-train.csv src/main/resources/models/receiver-v1.json
    python3 ml/train_logistic.py bench/results/sim/server-train.csv src/main/resources/models/server-v1.json
"""
import csv
import json
import math
import sys


def load(path):
    with open(path, newline="") as f:
        reader = csv.reader(f)
        header = next(reader)
        n = header.index("fraud")
        names = header[:n]
        xs, ys = [], []
        for row in reader:
            xs.append([float(v) for v in row[:n]])
            ys.append(float(row[n]))
    return names, xs, ys


def standardise(xs):
    k = len(xs[0])
    mean = [sum(x[j] for x in xs) / len(xs) for j in range(k)]
    std = []
    for j in range(k):
        var = sum((x[j] - mean[j]) ** 2 for x in xs) / len(xs)
        std.append(math.sqrt(var) or 1.0)  # a constant feature keeps std 1 and ends up with no effect
    return mean, std


def sigmoid(z):
    return 1 / (1 + math.exp(-z)) if z >= 0 else math.exp(z) / (1 + math.exp(z))


def train(zs, ys, l2=1e-3, rate=0.5, epochs=600):
    k = len(zs[0])
    w, b = [0.0] * k, 0.0
    n = len(zs)
    for _ in range(epochs):
        gw, gb = [0.0] * k, 0.0
        for z, y in zip(zs, ys):
            err = sigmoid(b + sum(wj * zj for wj, zj in zip(w, z))) - y
            gb += err
            for j in range(k):
                gw[j] += err * z[j]
        b -= rate * gb / n
        w = [wj - rate * (gj / n + l2 * wj) for wj, gj in zip(w, gw)]
    return w, b


def log_loss(zs, ys, w, b):
    total = 0.0
    for z, y in zip(zs, ys):
        p = min(max(sigmoid(b + sum(wj * zj for wj, zj in zip(w, z))), 1e-12), 1 - 1e-12)
        total -= y * math.log(p) + (1 - y) * math.log(1 - p)
    return total / len(zs)


def main(train_csv, model_json):
    names, xs, ys = load(train_csv)
    mean, std = standardise(xs)
    zs = [[(x[j] - mean[j]) / std[j] for j in range(len(x))] for x in xs]
    w, b = train(zs, ys)
    model = {"model": "logistic-regression", "version": 1, "features": names, "mean": mean, "std": std,
             "weights": w, "bias": b,
             "trainedOn": {"file": train_csv.split("/")[-1], "rows": len(ys), "fraud": int(sum(ys))}}
    with open(model_json, "w") as f:
        json.dump(model, f, indent=2)
        f.write("\n")
    print(f"trained on {len(ys)} rows ({int(sum(ys))} fraud), log loss {log_loss(zs, ys, w, b):.4f}")
    for name, wj in sorted(zip(names, w), key=lambda t: -abs(t[1])):
        print(f"  {name:16s} {wj:+.3f}")


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2])
