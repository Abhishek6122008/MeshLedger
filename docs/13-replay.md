# Replaying the release measurements

Use a fresh checkout, Bash, JDK 17, Docker Compose v2 and Python 3.
The measured server used Temurin 17.0.20.1+1. In a full checkout of Gratis,
run `bench/build-image.sh 354961d` first. That is the merged Gratis source used
for these runs. Return to MeshLedger, set JAVA_HOME and run these serially.

```bash
export PATH="$JAVA_HOME/bin:$PATH"
export GRATIS_IMAGE=gratis:354961d
OUT=bench/results/eval bench/evaluate.sh -Dgratis.image="$GRATIS_IMAGE"
deploy/make-server-key.sh
OUT=bench/results/single bench/reconnect-storm.sh memory redis "$GRATIS_IMAGE"
python3 bench/report.py bench/results/single
bench/replicas.sh gratis redis
APP_PROFILES=postgres,kafka bench/replicas.sh gratis
bench/devices.sh | tee bench/results/devices.log
```

Use a new OUT for each evaluation. The script runs clean verify, then the
receiver, server, headline and Bloom CLIs five times and compares the CSVs.
The receiver and server use the bundled model weights. Repeating a seed
checks reproducibility, it does not create independent test populations.
The storm scripts use new Compose projects and ephemeral ports. Each device
run starts with a new H2 ledger. The Gratis counter runs get a fresh server.

## Record a 90-second risk demo

With a verified jar and the local model in [the investigator setup](12-investigator.md),
run `bench/demo.sh prepare` before recording. This saves the actual model report
and headline run in target/demo. The recording replays these files.

| Time | Screen and narration |
|---|---|
| 0–20 s | Run `bench/demo.sh alert`. “This is a simulated payment in a world the model never trained on. The score crossed the review threshold. These are the top contributors.” |
| 20–45 s | Run `bench/demo.sh ring`. Follow the four transfers back to the sender. “The model proposed these IDs. Code checked every endpoint, the starting alert and the closing edge. This is evidence for a reviewer. It doesn't prove fraud.” |
| 45–70 s | Run `bench/demo.sh losses`. “A separate experiment measures double-spends. For each world, compare protocol alone with the synced blocklist. See what happens even when one spend is split six ways.” |
| 70–90 s | Point to the nonzero losses and honest-decline column. “The first day still costs money. A Bloom hit asks for confirmation. Zero honest declines here doesn't mean real customers never wait.” |

## Measurements on 2026-12-16

All five runs produced identical headline and Bloom CSVs. Seed 1 held-out
server PR-AUC was 0.9996, rules 0.9769 and receiver 0.9006. The server CLI
reported 2.55 µs/payment (2.13–2.66) for in-process features and scoring,
median and range across five invocations, each reporting its best warmed run.
With 10,000 blocked accounts in 24,008 bytes, 43 of 200,000 honest probes
hit the filter (0.0215%).

| Seed | Pieces | Protocol loss | Blocklist loss | Honest declined by blocklist |
|---|---:|---:|---:|---:|
| 2 | 1 | ₹325,010.00 | ₹47,166.00 | 0 |
| 2 | 6 | ₹289,716.34 | ₹40,829.63 | 0 |
| 3 | 1 | ₹323,398.00 | ₹47,902.00 | 0 |
| 3 | 6 | ₹294,479.29 | ₹42,755.99 | 0 |

**Resume bullets**

- Built a simulated offline payment ledger with double-entry reconciliation.
  Across five Kafka storms on three replicas with Gratis claims, each set
  of 1,500 deliveries produced 500 ledger rows and balanced books.
- Evaluated a synced Bloom blocklist across four simulated fraud scenarios.
  Double-spend losses fell 85–86% with zero honest payments declined in those runs.

### Reconnect storms

One server on Postgres, 200 bridges, 500 payments sent three times each.
Three warm-ups per store, then five measured storms. Each run added 500
rows including rejections and passed the books check. Median (min–max).

| Store | Deliveries/s | p50 ms | p99 ms |
|---|---:|---:|---:|
| Memory | 725 (604–845) | 4.8 (4.1–5.9) | 857 (771–1,247) |
| Redis 8 | 668 (544–692) | 6.7 (5.5–9.2) | 1,073 (846–1,079) |
| Gratis 354961d | 618 (534–784) | 6.8 (5.2–8.8) | 1,226 (753–1,559) |

Before adding Kafka, five synchronous storms per store against three
replicas behind nginx passed the same checks on both Redis and Gratis.
They used the same verified jar on all replicas, no warm-up and seeds 1–5.
Median throughput was 354/s (200–501) with Redis and 349/s (176–412)
with Gratis. See [asynchronous measurements](09-idempotent-consumer.md)
for the separate Kafka experiment.

### Signed-device ingest

One device sends ₹0.10 repeatedly from a ₹100 hold to the same receiver,
first 200 warm-ups then 500 timed calls to the ingestion service. The timer
excludes encryption, signing and HTTP. Each risk-enabled run scored all 500.
This hot sender generates many cases, so the risk column includes writing
cases as well as feature collection and scoring. It doesn't isolate counter
latency. Each row gives median (min–max) across five fresh JVMs in milliseconds.

| Mode | Ingest p50 | Ingest p99 | Mean risk time |
|---|---:|---:|---:|
| Off | 5.081 (4.592–5.184) | 9.083 (7.616–10.641) | — |
| In memory | 6.211 (6.050–6.266) | 10.837 (9.298–11.462) | 1.169 (1.138–1.176) |
| Gratis | 7.040 (6.895–7.230) | 11.672 (10.851–12.158) | 1.954 (1.905–1.994) |
