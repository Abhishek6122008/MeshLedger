#!/usr/bin/env bash
# Day 18: a reconnect storm against one server, once per claim store, from a fresh ledger each time.
#
#   bench/reconnect-storm.sh memory redis gratis:39f0113 gratis:34ad72b
#
# Each target: Postgres from scratch, the app on the host (postgres profile), WARMUPS warm-up storms, then RUNS
# measured storms with seeds 1..RUNS, so every target sees the same payments. A gratis:<sha> target is an image
# from Gratis's bench/build-image.sh. Raw results go to $OUT/<target>.jsonl; bench/report.py makes the table.
#
# Needs: Docker, JDK 17+, the jar (./mvnw package -DskipTests), deploy/server-key.pem (deploy/make-server-key.sh).
set -uo pipefail
cd "$(dirname "$0")/.."
RUNS=${RUNS:-5} WARMUPS=${WARMUPS:-3} PAYMENTS=${PAYMENTS:-500} COPIES=${COPIES:-3} BRIDGES=${BRIDGES:-200}
OUT=${OUT:-bench/results/day18}
JAR=$(ls target/meshledger-*.jar | head -1)
PORT=8095
mkdir -p "$OUT"

storm() { # seed
  java -cp "$JAR" -Dloader.main=com.meshledger.tools.Storm org.springframework.boot.loader.launch.PropertiesLauncher \
    --url=http://localhost:$PORT --payments="$PAYMENTS" --copies="$COPIES" --bridges="$BRIDGES" --seed="$1" 2>/dev/null
}

for target in "$@"; do
  name=${target//[:\/]/-}
  echo "== $target"
  docker compose up -d postgres >/dev/null 2>&1
  for _ in $(seq 60); do docker compose exec -T postgres pg_isready -qU meshledger && break; sleep 1; done
  docker compose exec -T postgres psql -qU meshledger -d postgres -c "DROP DATABASE IF EXISTS meshledger WITH (FORCE)" -c "CREATE DATABASE meshledger" >/dev/null
  store=redis redis_port=6379
  case "$target" in
    memory) store=memory ;;
    redis)  docker compose up -d redis >/dev/null 2>&1; docker compose exec -T redis redis-cli flushall >/dev/null ;;
    gratis:*) docker rm -f day18-gratis >/dev/null 2>&1; docker run -d --name day18-gratis -p 6390:6379 "$target" >/dev/null; redis_port=6390; sleep 2 ;;
    *) echo "unknown target $target"; continue ;;
  esac
  SPRING_PROFILES_ACTIVE=postgres POSTGRES_PORT=5433 UPI_MESH_IDEMPOTENCY_STORE=$store UPI_MESH_REDIS_URL=redis://localhost:$redis_port \
    UPI_MESH_SERVER_KEY_FILE=deploy/server-key.pem java -jar "$JAR" --server.port=$PORT > "$OUT/$name.app.log" 2>&1 &
  app=$!
  for _ in $(seq 90); do curl -sf localhost:$PORT/api/books >/dev/null && break; sleep 1; done
  : > "$OUT/$name.jsonl"
  for w in $(seq 1 "$WARMUPS"); do storm "$((1000 + w))" > "$OUT/$name.warmup$w.txt"; done # JIT, pools, caches
  for seed in $(seq 1 "$RUNS"); do
    storm "$seed" > "$OUT/$name.run$seed.txt"
    line=$(grep '^RESULT ' "$OUT/$name.run$seed.txt" | sed 's/^RESULT //')
    if [ -z "$line" ]; then line="{\"ok\":false,\"error\":\"storm failed, see $name.run$seed.txt\"}"; fi
    echo "$line" | sed "s/^{/{\"target\":\"$target\",\"run\":$seed,/" >> "$OUT/$name.jsonl"
    echo "   run $seed: $(grep -E '^[0-9]+ bridges|^latency|^ledger' "$OUT/$name.run$seed.txt" | tr '\n' ' ')"
  done
  kill $app; wait $app 2>/dev/null
  docker rm -f day18-gratis >/dev/null 2>&1
done
