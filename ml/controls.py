"""Pair each shuffled alert with a copy missing the receiver's outgoing edges."""
import json
import random
import sys


def pair(case):
    rng = random.Random(case["center"])
    rows = case["payments"].copy()
    rng.shuffle(rows)
    ids = rng.sample(range(100000, 1000000), len(rows))
    payments = [dict(p, transactionId=i) for p, i in zip(rows, ids)]
    index = next(i for i, p in enumerate(rows) if p["transactionId"] == case["center"])
    alert = payments[index]
    if alert["sender"] == alert["receiver"]:
        raise ValueError("self transfer")
    positive = dict(case, payments=payments, center=alert["transactionId"])
    negative = dict(positive, expected=[], payments=[
        p for p in payments if p["sender"] != alert["receiver"]])
    return positive, negative


if __name__ == "__main__":
    for line in sys.stdin:
        for item in pair(json.loads(line)):
            print(json.dumps(item))
