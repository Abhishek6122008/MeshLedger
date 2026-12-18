#!/usr/bin/env bash
# Run a verified jar on three replicas with isolated data, one load balancer and no published DB ports.
# Usage: GRATIS_IMAGE=gratis:<sha> bench/replicas.sh gratis redis
#        APP_PROFILES=postgres,kafka GRATIS_IMAGE=gratis:<sha> bench/replicas.sh gratis
set -euo pipefail
cd "$(dirname "$0")/.."
[[ $# -gt 0 && -s deploy/server-key.pem ]] || { echo "Run deploy/make-server-key.sh and choose gratis or redis" >&2; exit 2; }
out=${OUT:-bench/results/replicas-$(date -u +%Y%m%dT%H%M%SZ)}
mkdir -p "$out"
work=$(mktemp -d "$out/run.XXXXXXXX")
project=replicas-${work##*.}
compose() {
  docker compose -p "${project,,}" --project-directory "$PWD" -f "$work/compose.json" --profile replicas --profile gratis "$@"
}
for host in "$@"; do
  case "$host" in
    gratis) : "${GRATIS_IMAGE:?set GRATIS_IMAGE to the local image tag}" ;;
    redis) ;;
    *) echo "unknown claim store $host" >&2; exit 2 ;;
  esac
  export CLAIM_STORE_HOST=$host
  docker compose --profile replicas --profile gratis config --format json >"$work/base.json"
  python3 - "$work" <<'PY'
import json
import pathlib
import sys

work = pathlib.Path(sys.argv[1])
config = json.loads((work / 'base.json').read_text())
jar, = pathlib.Path("target").glob("meshledger-*.jar")
for name, service in config["services"].items():
    if name == "lb":
        service["ports"][0].pop("published")
    else:
        service.pop("ports", None)
    if name in ("app1", "app2", "app3"):
        del service["build"]
        service["image"] = "maven:3.9-eclipse-temurin-17"
        service["command"] = ["java", "-Xmx384m", "-jar", "/ml.jar"]
        service["volumes"].append(f"{jar.resolve()}:/ml.jar:ro")
# Compose creates a network in this run's own project.
config.pop("networks", None)
for service in config["services"].values():
    service.pop("networks", None)
(work / 'compose.json').write_text(json.dumps(config))
PY
  trap 'compose down -v' EXIT
  if [[ ",${APP_PROFILES:-postgres}," == *,kafka,* ]]; then compose up -d kafka; fi
  compose up -d --wait postgres "$host" lb
  address=$(compose port lb 8080)
  for ((i=1; i<=${RUNS:-5}; i++)); do
    java -cp target/meshledger-*.jar -Dloader.main=com.meshledger.tools.Storm \
      org.springframework.boot.loader.launch.PropertiesLauncher --url="http://$address" --seed="$i" --drain-seconds=90 \
      | tee "$work/$host-$i.txt"
    grep '^RESULT ' "$work/$host-$i.txt" | sed "s/^RESULT {/{\"run\":$i,/" >>"$work/$host.jsonl"
  done
  compose down -v
  trap - EXIT
done
RUNS=${RUNS:-5} python3 bench/report.py "$work"
