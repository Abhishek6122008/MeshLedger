#!/usr/bin/env bash
# Day 18: a reconnect storm against one server, once per claim store, from a fresh ledger each time.
#
#   bench/reconnect-storm.sh memory redis gratis:354961d
#
# Each target: Postgres from scratch, the app on the host (postgres profile), WARMUPS warm-up storms, then RUNS
# measured storms with seeds 1..RUNS, so every target sees the same payments. A gratis:<sha> target is an image
# from Gratis's bench/build-image.sh. Raw results go to $OUT/<target>.jsonl; bench/report.py makes the table.
#
# Needs: Docker, JDK 17+, the jar (./mvnw package -DskipTests), deploy/server-key.pem (deploy/make-server-key.sh).
set -euo pipefail
cd "$(dirname "$0")/.."
RUNS=${RUNS:-5} WARMUPS=${WARMUPS:-3} PAYMENTS=${PAYMENTS:-500} COPIES=${COPIES:-3} BRIDGES=${BRIDGES:-200}
OUT=${OUT:-bench/results/day18}
JAR=$(ls target/meshledger-*.jar | head -1)
mkdir -p "$OUT"

storm() { # seed
  java -cp "$JAR" -Dloader.main=com.meshledger.tools.Storm org.springframework.boot.loader.launch.PropertiesLauncher \
    --url=http://localhost:$PORT --payments="$PAYMENTS" --copies="$COPIES" --bridges="$BRIDGES" --seed="$1"
}

# A fresh project and random loopback ports keep developer databases and claim stores untouched.
work=$(mktemp -d "$OUT/storm.XXXXXXXX")
project=storm-${work##*.}
project=${project,,}
compose() {
  docker compose -p "$project" --project-directory "$PWD" -f "$work/compose.yml" --profile gratis "$@"
}
sed -E 's/127.0.0.1:[0-9]+:/127.0.0.1::/g' docker-compose.yml >"$work/compose.yml"
app=
cleanup() {
  if [[ -n "$app" ]]; then
    kill "$app" 2>/dev/null || true
    wait "$app" 2>/dev/null || true
    app=
  fi
  compose down -v
}
trap cleanup EXIT

for target in "$@"; do
  name=${target//[:\/]/-}
  echo "== $target"
  store=redis
  redis_port=6379
  services=(postgres)
  case "$target" in
    memory) store=memory ;;
    redis) services+=(redis) ;;
    gratis:*) export GRATIS_IMAGE="$target"; services+=(gratis) ;;
    *) echo "unknown target $target" >&2; exit 1 ;;
  esac
  compose up -d --wait "${services[@]}"
  pg=$(compose port postgres 5432)
  if [[ "$store" == redis ]]; then
    address=$(compose port "${services[1]}" 6379)
    redis_port=${address##*:}
  fi
  SPRING_PROFILES_ACTIVE=postgres POSTGRES_PORT=${pg##*:} UPI_MESH_IDEMPOTENCY_STORE=$store UPI_MESH_REDIS_URL=redis://localhost:$redis_port \
    UPI_MESH_SERVER_KEY_FILE=deploy/server-key.pem java -jar "$JAR" --server.address=127.0.0.1 --server.port=0 > "$OUT/$name.app.log" 2>&1 &
  app=$!
  for _ in $(seq 90); do
    kill -0 "$app"
    PORT=$(awk '/Tomcat started on port / {split($0,a,"Tomcat started on port "); print a[2]+0; exit}' "$OUT/$name.app.log")
    [[ -n "$PORT" ]] && break
    sleep 1
  done
  [[ -n "$PORT" ]]
  kill -0 "$app"
  curl -fs "localhost:$PORT/api/books" >/dev/null
  : > "$OUT/$name.jsonl"
  for w in $(seq 1 "$WARMUPS"); do storm "$((1000 + w))" > "$OUT/$name.warmup$w.txt"; done # JIT, pools, caches
  for seed in $(seq 1 "$RUNS"); do
    storm "$seed" > "$OUT/$name.run$seed.txt"
    line=$(grep '^RESULT ' "$OUT/$name.run$seed.txt" | sed 's/^RESULT //')
    python3 -c 'import json,sys; sys.exit(0 if json.loads(sys.argv[1]).get("ok") else 1)' "$line"
    echo "$line" | sed "s/^{/{\"target\":\"$target\",\"run\":$seed,/" >> "$OUT/$name.jsonl"
    echo "   run $seed: $(grep -E '^[0-9]+ bridges|^latency|^ledger' "$OUT/$name.run$seed.txt" | tr '\n' ' ')"
  done
  cleanup
done
trap - EXIT
