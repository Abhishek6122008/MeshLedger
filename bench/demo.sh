#!/usr/bin/env bash
# Run from the repo root after a clean verify. Prepare before recording.
set -euo pipefail
java_cli() {
  java -Duser.language=en -cp target/meshledger-*.jar -Dloader.main="com.meshledger.$1" \
    org.springframework.boot.loader.launch.PropertiesLauncher "${@:2}"
}
out=target/demo
case ${1:-} in
  prepare)
    mkdir -p "$out"
    java_cli sim.RingDemoCli >"$out/cases.jsonl"
    head -1 "$out/cases.jsonl" | python3 ml/investigate.py >"$out/report.tmp"
    mv "$out/report.tmp" "$out/report.txt"
    java_cli sim.HeadlineCli --out="$out" >"$out/headline.txt"
    ;;
  alert)
    python3 - "$out/cases.jsonl" <<'PY'
import json
import sys

with open(sys.argv[1]) as f:
    case = json.loads(next(f))
tx = next(p for p in case["payments"] if p["transactionId"] == case["center"])
print(f'Simulation, seed 2 | tx {case["center"]} | {tx["sender"]} → {tx["receiver"]}')
print(f'Server score {case["score"]:.4f} | review threshold 0.5')
print('Top reasons:', ', '.join(case["reasons"]))
PY
    ;;
  ring)
    python3 - "$out/report.txt" <<'PY'
import json
import sys

with open(sys.argv[1]) as f:
    print(json.loads(next(f))["report"].replace(", tx", "\n  tx"))
PY
    ;;
  losses)
    awk '/^seed / || /^  (defence|protocol|blocklist )/ {print}' "$out/headline.txt"
    ;;
  *) echo "usage: $0 prepare|alert|ring|losses" >&2; exit 2 ;;
esac
