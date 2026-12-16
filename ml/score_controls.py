"""Score paired investigator output separately from the publication checks."""
import json
import sys
import re
from itertools import zip_longest


def score(cases, results):
    pairs = exact = abstained = unseen = rejected = false_reports = 0
    for i, (case, result) in enumerate(zip_longest(cases, results)):
        if case is None or result is None:
            raise ValueError("incomplete evaluation")
        if bool(case["expected"]) != (i % 2 == 0):
            raise ValueError("expected alternating alerts and controls")
        unseen += result["errors"].count("unseen ID")
        if result["report"]:
            edges = {p["transactionId"] for p in case["payments"]}
            cited = re.findall(r"tx (\d+) ", result["report"])
            if not cited or any(int(tx) not in edges for tx in cited):
                raise ValueError("unchecked citation")
        elif not result.get("abstained"):
            rejected += 1
        if case["expected"]:
            exact += sorted(result["members"]) == sorted(case["expected"])
        else:
            pairs += 1
            abstained += bool(result.get("abstained"))
            false_reports += bool(result["report"])
    if not pairs or i % 2 == 0:
        raise ValueError("missing pair")
    return dict(pairs=pairs, exact=exact, abstained=abstained, unseen_drafts=unseen,
                rejected=rejected, false_reports=false_reports)


if __name__ == "__main__":
    with open(sys.argv[1]) as cases, open(sys.argv[2]) as results:
        print(score(map(json.loads, cases), (json.loads(r) for r in results if r.startswith("{"))))
