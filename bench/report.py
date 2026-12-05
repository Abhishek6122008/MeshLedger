#!/usr/bin/env python3
"""Median and min-max per target from bench/reconnect-storm.sh's .jsonl files, as a Markdown table."""
import json, statistics, sys, pathlib

out = pathlib.Path(sys.argv[1] if len(sys.argv) > 1 else "bench/results/day18")
print("| claim store | deliveries/s | p50 ms | p99 ms | ledger rows = payments | books |")
print("|---|---|---|---|---|---|")
for f in sorted(out.glob("*.jsonl")):
    runs = [json.loads(l) for l in f.read_text().splitlines() if l.strip()]
    target = runs[0].get("target", f.stem) if runs else f.stem
    good = [r for r in runs if r.get("ok")]
    if len(good) < len(runs) or not good:
        print(f"| {target} | N/A: {len(runs) - len(good)} of {len(runs)} runs failed | | | | |")
        continue
    def cell(key, fmt):
        v = [r[key] for r in good]
        return f"{fmt(statistics.median(v))} ({fmt(min(v))}–{fmt(max(v))})"
    rows = all(r["settled"] + r["rejected"] == r["payments"] for r in good)
    books = all(r["booksBalanced"] for r in good)
    print(f"| {target} | {cell('throughput', lambda x: f'{x:,.0f}')} | {cell('p50Ms', lambda x: f'{x:.1f}')} "
          f"| {cell('p99Ms', lambda x: f'{x:.0f}')} | {'yes' if rows else 'NO'} | {'balanced' if books else 'NOT balanced'} |")
