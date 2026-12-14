#!/usr/bin/env python3
"""Draw the README's charts as SVG from the evaluation CSVs. Standard library only, like the trainer.

    python3 ml/charts.py bench/results docs/img

Reads <results>/headline/headline-seed2-*.csv (HeadlineCli) and <results>/blocklist/false-positives.csv
(EvaluateBlocklistCli --out) and writes headline.svg and blocklist.svg. Colours are mid-tones with grey text, so they
read on GitHub's light and dark themes alike.
"""
import csv
import math
import os
import sys

TEXT, GRID, BASE, PIECES = "#6e7781", "#8c959f", "#4f7cba", "#e0823d"
FONT = 'font-family="-apple-system, Segoe UI, Helvetica, Arial, sans-serif"'


def rows(path):
    with open(path, newline="") as f:
        return list(csv.DictReader(f))


def pick(rs, defence, threshold=""):
    for r in rs:
        if r["defence"] == defence and r["threshold"] == threshold:
            return r
    raise KeyError((defence, threshold))


def text(x, y, s, size=12, anchor="start", weight="normal", fill=TEXT):
    return f'<text x="{x:.1f}" y="{y:.1f}" {FONT} font-size="{size}" text-anchor="{anchor}" font-weight="{weight}" fill="{fill}">{s}</text>'


def headline(results, out):
    trained = rows(os.path.join(results, "headline", "headline-seed2-one-payment.csv"))
    pieces = rows(os.path.join(results, "headline", "headline-seed2-6-pieces.csv"))
    lines = [("Protocol only", "protocol", ""), ("Day 20 rules", "rules", ""),
             ("Receiver model @ 0.35", "model", "0.35"), ("Blocklist", "blocklist", ""),
             ("Model + blocklist @ 0.35", "model+blocklist", "0.35")]
    top = max(float(pick(w, d, t)["loss_rupees"]) for w in (trained, pieces) for _, d, t in lines)
    left, width, row, bar = 190, 430, 46, 15
    height = 70 + row * len(lines) + 40
    svg = [f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 760 {height}" width="760" height="{height}">',
           text(10, 22, "Double-spend losses in a simulated week, by defence (seed 2)", 15, weight="600"),
           text(10, 42, "Bars: rupees the receivers lost. Right: honest payments declined.", 12),
           text(745, 56, "honest declined", 11, "end", "600")]
    for i, k in enumerate((0, 100_000, 200_000, 300_000)):
        x = left + width * k / top
        svg.append(f'<line x1="{x:.1f}" y1="58" x2="{x:.1f}" y2="{60 + row * len(lines)}" stroke="{GRID}" stroke-opacity="0.35" stroke-width="1"/>')
        svg.append(text(x, 72 + row * len(lines), f"₹{k // 1000}k", 11, "middle"))
    for i, (label, d, t) in enumerate(lines):
        y = 64 + row * i
        svg.append(text(left - 10, y + bar + 4, label, 12, "end"))
        for j, (world, colour) in enumerate(((trained, BASE), (pieces, PIECES))):
            r = pick(world, d, t)
            w = width * float(r["loss_rupees"]) / top
            svg.append(f'<rect x="{left}" y="{y + j * (bar + 2)}" width="{max(w, 1):.1f}" height="{bar}" fill="{colour}" rx="2"/>')
            svg.append(text(left + max(w, 1) + 5, y + j * (bar + 2) + 12, f"₹{float(r['loss_rupees']) / 1000:,.0f}k", 11))
        honest = max(float(pick(w, d, t)["honest_declined_pct"]) for w in (trained, pieces))
        svg.append(text(745, y + bar + 4, f"{honest:.2f}%", 12, "end"))
    ly = height - 14
    svg += [f'<rect x="{left}" y="{ly - 10}" width="12" height="12" fill="{BASE}" rx="2"/>',
            text(left + 18, ly, "double-spend as one payment (as trained)", 11),
            f'<rect x="{left + 260}" y="{ly - 10}" width="12" height="12" fill="{PIECES}" rx="2"/>',
            text(left + 278, ly, "in six honest-sized pieces", 11), "</svg>"]
    with open(os.path.join(out, "headline.svg"), "w") as f:
        f.write("\n".join(svg) + "\n")


def blocklist(results, out):
    rs = [r for r in rows(os.path.join(results, "blocklist", "false-positives.csv")) if r["blocked"] == "10000"]
    left, right, top_y, bottom = 70, 720, 50, 300
    lo, hi = math.log10(0.0001), math.log10(20)  # percent

    def y_of(pct):
        return bottom - (math.log10(max(pct, 0.0001)) - lo) / (hi - lo) * (bottom - top_y)

    kb_max = 40

    def x_of(kb):
        return left + kb / kb_max * (right - left)

    svg = ['<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 760 350" width="760" height="350">',
           text(10, 22, "Blocklist: honest senders wrongly flagged, against its size (10,000 blocked)", 15, weight="600")]
    for pct in (0.001, 0.01, 0.1, 1, 10):
        y = y_of(pct)
        svg.append(f'<line x1="{left}" y1="{y:.1f}" x2="{right}" y2="{y:.1f}" stroke="{GRID}" stroke-opacity="0.35" stroke-width="1"/>')
        svg.append(text(left - 8, y + 4, f"{pct:g}%", 11, "end"))
    for kb in range(0, kb_max + 1, 10):
        svg.append(text(x_of(kb), bottom + 18, f"{kb} KB", 11, "middle"))
    for r in rs:
        kb, pct = int(r["bytes"]) / 1000, 100 * float(r["false_positive_rate"])
        served = int(r["capacity"]) == 2 * int(r["blocked"])
        colour = BASE if served else PIECES
        x, y = x_of(kb), y_of(pct)
        svg.append(f'<circle cx="{x:.1f}" cy="{y:.1f}" r="6" fill="{colour}"/>')
        shown = f"{pct:.2f}" if pct >= 0.1 else f"{pct:.2g}"
        label = f"target {float(r['target']) * 100:g}%: {shown}%"
        if x > 560:
            svg.append(text(x - 10, y + 4, label, 11, "end"))
        else:
            svg.append(text(x + 10, y + 4, label, 11))
    svg += [f'<circle cx="{left + 6}" cy="{bottom + 36}" r="6" fill="{BASE}"/>',
            text(left + 18, bottom + 40, "as served (room for twice the accounts)", 11),
            f'<circle cx="{left + 286}" cy="{bottom + 36}" r="6" fill="{PIECES}"/>',
            text(left + 298, bottom + 40, "filled to capacity", 11), "</svg>"]
    with open(os.path.join(out, "blocklist.svg"), "w") as f:
        f.write("\n".join(svg) + "\n")


def main(results, out):
    os.makedirs(out, exist_ok=True)
    headline(results, out)
    blocklist(results, out)
    print(f"wrote {out}/headline.svg and {out}/blocklist.svg")


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2])
