#!/usr/bin/env python3
"""Median and min-max per target from bench/reconnect-storm.sh's .jsonl files, as a Markdown table."""
import json, statistics, sys, pathlib, os

out = pathlib.Path(sys.argv[1] if len(sys.argv) > 1 else "bench/results/day18")
print("| claim store | deliveries/s | p50 ms | p99 ms | ledger rows = payments | books |")
print("|---|---|---|---|---|---|")
expected = int(os.environ.get("RUNS", "5"))
files = sorted(out.glob("*.jsonl"))
if expected < 1 or not files:
    sys.exit("Expected a positive RUNS and at least one JSONL file")
failed = False
for f in files:
    runs = [json.loads(l) for l in f.read_text().splitlines() if l.strip()]
    target = runs[0].get("target", f.stem) if runs else f.stem
    if len(runs) != expected or (any("run" in r for r in runs) and
                                 {r.get("run") for r in runs} != set(range(1, expected + 1))):
        print(f"| {target} | N/A: expected runs 1 through {expected} | | | | |")
        failed = True
        continue
    good = [r for r in runs if r.get("ok") and r["booksBalanced"]
            and r["settled"] + r["rejected"] == r["payments"]]
    if len(good) < len(runs) or not good:
        failed = True
        print(f"| {target} | N/A: {len(runs) - len(good)} of {len(runs)} runs failed | | | | |")
        continue
    def cell(key, fmt):
        v = [r[key] for r in good]
        return f"{fmt(statistics.median(v))} ({fmt(min(v))}–{fmt(max(v))})"
    print(f"| {target} | {cell('throughput', lambda x: f'{x:,.0f}')} | {cell('p50Ms', lambda x: f'{x:.1f}')} "
          f"| {cell('p99Ms', lambda x: f'{x:.0f}')} | yes | balanced |")
sys.exit(int(failed))
