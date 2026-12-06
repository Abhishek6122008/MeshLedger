# 7. Roadmap: the plan, day by day

> **In one minute**
> - MeshLedger is the second half of a 30-working-day plan. The first half (Days 1–14) mostly builds **Gratis**, my Redis-compatible engine. MeshLedger's own days are **15–30**, plus Day 1's setup.
> - **Week 3** (Days 15–21): the plumbing (a shared claim store, 3 replicas, Kafka, a load test), then the offline protocol (signed allowances, spend tags).
> - **Week 4** (Days 22–28): the AI layer.
> - **Days 29–30**: ship.
> - Each day below says what gets built, how it's proven, which Fineract lesson it uses, and how it differs from the original plan text and why.

**Status key:** Done · In progress · Not started. Numbers are added only after they are measured.

## Day 1 (Done): a fresh start

- **Built.**
  - The new public repo, **MeshLedger**.
  - RupeeRelay v1 rebuilt in 16 small commits (wrapper → app skeleton → CI → models → crypto → services → API → dashboard → Dockerfile → README). Every commit builds and passes its tests.
  - Tag `v1-baseline`, then these docs on branch `v2`.
- **Proven.**
  - 3/3 tests pass.
  - A file-by-file comparison against RupeeRelay v1 (with names mapped) shows only the rename.
  - The Day 0 attack script, re-run against MeshLedger, gives the same results, bugs included.
- **Changed from the plan.** The plan assumed the existing RupeeRelay-v2 repo. Instead the project got a new name and a new repo, rebuilt in small steps, so its history tells the story from the start.

## What MeshLedger needs from Gratis

| Gratis day | Feature | MeshLedger uses it on |
|---|---|---|
| 8 | `SET key value NX EX seconds` | 15–18 (claim store) |
| 13 | `WINCR` / `WCOUNT` windowed counters, event-time aware | 24 (sender velocity) |
| 14 | Bloom filter `BF.RESERVE` / `BF.ADD` / `BF.EXISTS` | 26 (blocklist) |

Gratis v1 crashes on `SET … NX EX …` (seen on Day 0). So in Day 18's chart, the "engine v1" column is marked **N/A, crashes on SET NX EX**.

---

## Week 3: plumbing, then the protocol

### Day 15 (Done): a claim store you can swap

- **Done so far.**
  - The `IdempotencyStore` interface, the in-memory store (default) and the Redis store, picked by `upi.mesh.idempotency.store=memory|redis`. Its claim is `SET meshledger:claim:{hash} IN_PROGRESS EX <ttl> NX`, where `{hash}` is the SHA-256 of the ciphertext's *bytes*.
  - Non-canonical Base64 is refused (`INVALID / BAD_ENCODING`), so a re-spelled packet can't get a second fingerprint. `RespelledPacketTest` reproduces the double settlement without the fix.
  - Unique `(sender, nonce)` in the ledger: the same payment sealed twice is `DUPLICATE / ALREADY_IN_LEDGER`. No usable nonce is `INVALID / BAD_NONCE`.
  - Typed `Outcome` and `Reason`: an overspend is `REJECTED / INSUFFICIENT_FUNDS` (it was answered `SETTLED`), an unknown account is `INVALID / UNKNOWN_ACCOUNT` (it was `internal_error`), and the money rules make zero, negative, over-2-decimal or over-limit amounts `INVALID / BAD_AMOUNT`.
  - `docker-compose.yml` with Redis, Postgres and Kafka. By hand, against `redis:8.2.2` and against Gratis: a packet flushed twice settles once, and the claim key has its 86,400 s TTL.
  - The claim remembers its answer (`SET … "DONE <outcome> <reason> <txId>" EX 86400` in Redis), and a duplicate is told the original's outcome (`original`), reason and transaction id. A copy that arrives mid-payment gets `IN_PROGRESS` (HTTP 425), and a crash answers `ERROR` (HTTP 503) and releases the claim.
  - A `Clock` bean; `FreshnessTest` moves it to check the 24 h window.
  - `RedisClaimStoreTest` runs every concurrency case on `redis:8.2.2` via Testcontainers (skipped without Docker), and on any image with `-Dclaimstore.image`. On Gratis with `SET KEEPTTL` all 5 pass.
  - **Testcontainers:** as feared, Boot 3.3.5's version can't talk to current Docker. Overriding to 1.21.3 wasn't enough on its own (it still asks for API 1.32); `docker-java.properties` with `api.version=1.44` fixes it.
  - **Left for Day 17:** the claim's lease. A claim whose holder crashes still blocks its packet until the TTL ends.

- **Goal.** The "seen it" list can live in memory or in Redis, and the code doesn't care which.
- **Built.**
  - An `IdempotencyStore` interface, extracted from today's `IdempotencyService` rather than rewritten.
  - An in-memory implementation (the default) and a Redis one (`SET NX EX 86400`), chosen by a property.
  - The exact command the client sends, written down.
  - `docker-compose` with Redis, Postgres and Kafka.
- **Also fixed** (Day 0 holes):
  - Fingerprint the decoded bytes and refuse non-canonical Base64.
  - Unique `(sender, nonce)` in the ledger.
  - A real `REJECTED` outcome, and `UNKNOWN_ACCOUNT` instead of `internal_error`.
- **Proven.**
  - `IdempotencyConcurrencyTest` runs on both stores. The Redis run uses Testcontainers and is skipped without Docker.
  - Then the same test runs against Gratis.
  - Plus a regression test for the re-spelled packet.
- **Fineract lessons.**
  - The claim stores its outcome, and duplicates get the original answer back ([1](06-fineract-lessons.md#1-idempotency-that-remembers-the-answer)).
  - Money rules ([6](06-fineract-lessons.md#6-money-has-rules)).
  - Clear outcomes ([7](06-fineract-lessons.md#7-clear-outcomes-not-internal-error)).
  - The `Clock` bean ([10](06-fineract-lessons.md#10-a-clock-the-system-controls-and-a-close-of-business-job)).
- **Changed from the plan.**
  - The Base64 fix comes *before* the Redis key format is written down, so the documented key is the safe one.
  - Spring Boot 3.3.5 pins an old Testcontainers that probably fails on current Docker. The plan is to override its version in the pom, with no Java change. To be checked on the day.
- **Property name (was an open question).** `upi.mesh.idempotency.store`, matching the existing `upi.mesh.*` keys. Easy to rename if you prefer the plan's `upimesh.*`.

### Day 16 (Done): exactly once, across 3 servers

- **Result.** `docker compose --profile replicas` runs app1-3 on Postgres behind nginx, one RSA key, claims in Redis or Gratis. `Storm` (an outside client of `/api/bridge/ingest`), 500 payments × 3 copies on a fresh database:

  | Claim store | SETTLED | REJECTED | DUPLICATE copies | Ledger rows | Books |
  |---|---|---|---|---|---|
  | `redis:8.2.2` | 451 | 49 | 1,000 | 500 | balance |
  | Gratis (`SET KEEPTTL`, #60) | 457 | 43 | 1,000 | 500 | balance |

  Each replica took 500 of the 1,500 deliveries. SETTLED/REJECTED differ between runs only because concurrent payments land in a different order.
- **Found on the way.**
  - Payments on the same accounts at once failed as `INTERNAL_ERROR` (optimistic-lock conflicts on H2, deadlocks on Postgres): 24 and 28 of 40 in `BooksTest`'s storm, each leaving its claim stuck. Settlement now locks both accounts in VPA order, and the storm asserts no such answer.
  - Replicas started together on an empty database raced to create Liquibase's lock table. app1 migrates first; the others wait for it.
- **Built.** Shared key (`upi.mesh.server-key` / `-file`), Liquibase changesets with `ddl-auto=validate` and `ChangelogRegistrationTest`, the double-entry journal, `BooksCheck` and `GET /api/books`, the seed as Liquibase changeset 004, the `postgres` profile and `PostgresBooksTest`, `Storm`, and the compose replicas.
- **Not done.** Retry on lock conflict (lesson 2) stays on Day 17: ordered locks remove the conflicts this storm hit, but not every possible one.

**The plan for the day, as written before it:**

- **Goal.** Three replicas share one ledger, and a duplicate storm still moves money once.
- **Built.**
  - A Postgres profile, because H2 lives inside one JVM and replicas can't share it.
  - One shared RSA key loaded from a keystore file or env var. Today each server makes its own key and can't open packets sealed for another.
  - A single seed step.
  - The simulator as an outside client of `/api/bridge/ingest`.
  - A small load balancer in compose.
- **Proven.**
  - The storm runs on `redis:8` and on Gratis.
  - Then the **books-balance check**: debits = credits, the total of all balances is unchanged, and every balance = opening + credits − debits.
- **Fineract lessons.**
  - The double-entry journal ([3](06-fineract-lessons.md#3-double-entry-every-payment-is-two-equal-lines)).
  - Never delete, reverse ([4](06-fineract-lessons.md#4-never-delete-reverse)).
  - Liquibase plus a registration test ([5](06-fineract-lessons.md#5-liquibase-and-a-check-that-every-migration-is-registered)).
- **Changed from the plan.** Day 0 left "Flyway or validate" open. Now it's Liquibase with `ddl-auto=validate`.

### Day 17 (In progress): Kafka, and no payment blocked forever

- **Done.**
  - The claim's lease: an unanswered claim lapses after `upi.mesh.claim-lease-seconds` (30 s), and a payment that throws releases its claim at once. `LeaseTest` crashes after the claim and the next copy settles.
  - Retry on write collisions: up to 3 attempts, each its own transaction, then the claim is released. `RetryTest` (three cases fail without it). The natural `@Version` collision is gone since Day 16's ordered locks, so the test raises the same exceptions Spring does.
  - The consumer's approach, traps and acceptance tests: [09-idempotent-consumer.md](09-idempotent-consumer.md).
- **Yours.** The Kafka idempotent consumer itself, and with it the `kafka` profile and the producer in ingest.

**The plan for the day, as written before it:**

- **Goal.** Put a queue between "received" and "settled". A claim that crashes must not block its payment.
- **Built.**
  - Kafka between `/api/bridge/ingest` and settlement, keyed by sender.
  - An **idempotent consumer**. **[ME]: you write it.** I explain the approach, then review and test it.
  - The claim gets a lease: an `IN_PROGRESS` claim expires.
  - The database's unique key stays the final guarantee, and the claim stays the early filter.
- **Proven.**
  - A test that crashes after the claim and checks the packet still settles later.
  - A test that reproduces two same-sender payments colliding on `@Version`, then the retry fix.
- **Fineract lessons.**
  - The lease and the "try later" state ([1](06-fineract-lessons.md#1-idempotency-that-remembers-the-answer)).
  - Retry on lock conflicts ([2](06-fineract-lessons.md#2-retry-when-two-writes-collide)).
- **Changed from the plan.** Kafka makes settlement asynchronous, so the bridge no longer gets a transaction id straight away. It sits behind a profile, and the default stays synchronous, so today's tests keep their meaning.

### Day 18 (Done): a reconnect storm

- **Result.** 200 bridges come online at once; 500 payments, each carried by 3 of them (1,500 deliveries). One server on Postgres, a fresh ledger per claim store, 3 warm-up storms, then 5 runs. Median (min–max):

  | Claim store | Deliveries/s | p50 ms | p99 ms | Ledger rows = payments | Books |
  |---|---|---|---|---|---|
  | In-memory | 743 (669–858) | 9.2 (8.9–10.2) | 1,281 (1,042–1,388) | yes, all 5 | balanced |
  | `redis:8.2.2` | 701 (600–801) | 13.5 (12.2–19.7) | 1,347 (1,121–1,433) | yes, all 5 | balanced |
  | Gratis v2 (`34ad72b`) | 686 (609–796) | 13.0 (11.5–17.6) | 1,345 (1,032–1,482) | yes, all 5 | balanced |
  | Gratis v1 (`39f0113`) | 537 (432–564) | 309.8 (259.9–409.4) | 875 (721–1,089) | yes, all 5 | balanced, but its claims don't work (below) |

  Command: `bench/reconnect-storm.sh memory redis gratis:39f0113 gratis:34ad72b`, then `bench/report.py`. 4 CPUs, everything on one machine.
- **What it shows.**
  - Gratis v2 is as fast a claim store as Redis here; in-memory saves about 4 ms at p50 by skipping the network hop.
  - **p99 is the same for every store**, so the claim store isn't what sets it. Every payment moves money between the same 4 demo accounts, so settlements queue on those 4 row locks (Day 16's ordered locking). More accounts would spread that.
  - **Gratis v1 doesn't crash, it ignores `NX`.** The plan expected "N/A, it crashes". With the lease the claim was `SET … 1 PX 30000 NX`; v1 reads `PX 30000`, never looks at the trailing `NX`, and answers `OK` every time (checked by hand: two such SETs both answer OK and the second overwrites the first). So every copy "won" its claim, went all the way to settlement, and only the ledger's unique keys stopped the 1,000 duplicates. That's the high p50. With `NX` first, v1 answers "not an integer", the Day 0 failure.
  - Outcomes are counted from `GET /api/ledger/summary`, not from replies.
- **Caveat.** Throughput rises from run 1 to run 5 for every store, even after 3 warm-ups, so the min–max spreads are wide; the drift is the same for all four, so the comparison holds, but the absolute numbers aren't settled.
- **Built.** `upi.mesh.sim.phones` / `upi.mesh.sim.bridges` (defaults 5 and 1), `Storm` as a reconnect storm (bridges at a starting line, every request timed), `GET /api/ledger/summary`, `bench/reconnect-storm.sh` and `bench/report.py`.

**The plan for the day, as written before it:**

- **Goal.** See how ingest behaves when hundreds of bridges come online at once.
- **Built.**
  - Configurable phone and bridge counts; the defaults stay 5 and 1.
  - A storm generator.
- **Proven.**
  - Ingest p99 latency and throughput for: in-memory vs `redis:8` vs Gratis v1 (N/A, it crashes) vs Gratis v2.
  - 5 runs each, reporting median and spread, with the exact commands.
  - Outcomes are counted **from the ledger**, not from HTTP replies.

### Day 19 (Done): signed allowances and device keys

- **Built.**
  - A device registry (`POST /api/device/register`): each phone's Ed25519 public key, for one account.
  - Holds, one row each (device, seq, amount, used, valid until, ACTIVE/RELEASED). Online spending checks **withdrawable = balance − what active holds have left**.
  - `POST /api/device/sync`: releases the device's previous hold, holds the new allowance (capped at what's withdrawable), and returns the snapshot `{device, account, device key, allowance, seq, validUntil}` signed with the shared server key. The request must be signed by the device and under 5 minutes old.
  - Device-signed payments, settled **from their hold**: the device must be the sender's own, the Ed25519 signature must cover every field that moves money, the hold must exist, and the payment must have been signed while the hold was valid. Beyond the hold, `REJECTED / OVER_ALLOWANCE`.
  - `ValueDates`, the one place that decides how far back is allowed (lesson 9): future-dated is refused for all; unsigned demo payments keep the 24 h window; a device payment only has to be signed inside its hold, however late it arrives.
  - `OfflineVerifier`, the receiver's check with no network: the server signed the snapshot, the device signed the payment, it's against that hold, the hold is live, and it fits in the allowance with what this receiver already took.
  - The nightly close of business (00:30 IST): releases expired holds and checks the books.
- **Proven.** `DeviceRegistryTest` (signature checks), `HoldTest` (withdrawable = balance − holds), `SyncTest`, `OfflinePaymentTest` (signed outside the hold is refused; signed inside but arriving 30 h later settles), `OfflineVerifierTest`, `CloseOfBusinessTest` (expiry with a moved clock).
- **Found on the way.** A payment signed in the same millisecond as its sync looked earlier than its hold (milliseconds vs microseconds); the hold window now compares in milliseconds.
- **The open question.** Built with the draft answer: beyond the allowance the payment is refused and **the receiver carries the loss**, as in v1. The receiver's own check stops this for one receiver; a sender paying two receivers from one hold is only caught at the server. Say if you want it the other way.
- **Not done.** Sync and register have no authentication beyond the device signature on sync; journal lines don't yet store the value date separately from the booking date.

**The plan for the day, as written before it:**

- **Goal.** A receiver can check offline that a payment is backed by real, reserved money.
- **Built.**
  - A device registry with device key pairs.
  - `/api/device/sync`, which places a **hold** for the offline allowance and returns a server-signed snapshot `{device, allowance, seq, validUntil}`.
  - Payments signed by the device.
  - Offline verification at the receiver.
  - A nightly close-of-business job that releases expired holds.
- **Proven.** Tests for:
  - signature checks;
  - "withdrawable = balance − holds";
  - payments signed outside the hold's validity being refused;
  - hold expiry with a moved `Clock`.
- **Fineract lessons.**
  - Holds ([8](06-fineract-lessons.md#8-a-hold-reserves-money-without-spending-it)).
  - Value date vs booking date and the backdated window ([9](06-fineract-lessons.md#9-value-date-vs-booking-date-and-how-far-back-is-allowed)).
  - The business clock and COB ([10](06-fineract-lessons.md#10-a-clock-the-system-controls-and-a-close-of-business-job)).
- **Changed from the plan.**
  - The plan said "a server-signed balance snapshot". Signing the *balance* promises nothing, because the balance can be spent online a minute later. Signing a *hold* promises the money is still there.
  - v1 has no devices or sync at all, so this day also defines them.
- **Open question for you:** who carries the loss when a payment goes beyond the allowance? The draft is "the receiver, as in v1".

### Day 20 (Done): spend tags

- **Built.**
  - `SpendTag`: clear text beside the seal, `{device key (shown as a 16-hex pseudonym), hold seq, amount, running total}`, signed by the device. An honest device's tags for one hold cover back-to-back ranges of the allowance; **overlapping ranges are the same money spent twice**. The signature means a stranger can't frame a sender with a made-up tag.
  - Gossip carries the tag, and every phone keeps a `SpendTagBook`: the valid tags it has seen and the senders it has caught.
  - `OfflinePolicy`, the rule-based baseline: refuse if it doesn't verify, has no matching tag, runs past the allowance, or the sender was seen double-spending; confirm online first if over 2,000 or more than 5 payments from one sender in 10 minutes; otherwise accept.
- **Proven.** `DoubleSpendInTheMeshTest`: Alice holds 100 and pays Bob 80 and Carol 80; in one basement every phone flags her, an honest sender isn't flagged, a forged tag frames nobody, and **across two basements that never touch, no phone can tell**. `SpendTagTest`, `OfflinePolicyTest` (each rule).
- **The limit, stated plainly.** Tags only help where the conflicting payments meet. A sender who spends in two basements that never share a phone is caught only at the server (`OVER_ALLOWANCE`), after the receiver has already handed over the goods. Days 22–27 measure how much the risk layer narrows that.
- **Not done.** The demo's sender (`DemoService`) doesn't tag its packets yet, so the dashboard shows no tags.

**The plan for the day, as written before it:**

- **Goal.** Phones can spot a double-spender when the conflicting payments meet in the mesh.
- **Built.**
  - A clear-text spend tag `{sender pseudonym, snapshot seq, cumulative spent}` that is gossiped with each payment.
  - Simple rule-based offline limits. These are the baseline every model has to beat.
- **Proven.** A simulated double-spend inside one mesh is flagged by the receivers. A cross-basement one is not, and the doc says so.

### Day 21 (Review done; tag waiting for your approval): buffer and review

- **Changed from the plan.** There is no `v2` → `main` PR: every day since Day 15 was merged into `main` through its own PR (MeshLedger #2–#13, plus your #5, #9 and #11), each with its numbers. This day is the review of what landed, and the tag.
- **What Days 15–20 delivered, and the numbers measured.**

  | Day | Delivered | Measured |
  |---|---|---|
  | 15 | Swappable claim store that remembers the answer (memory or Redis/Gratis); canonical Base64; unique (sender, nonce); typed outcomes and money rules; Clock | A re-spelled packet settled twice before the fix (`FingerprintTest`, `RespelledPacketTest`) |
  | 16 | 3 replicas, one Postgres ledger and key; Liquibase; double-entry journal; `/api/books` | Storm, 500 × 3 through nginx: one ledger row per payment, books balanced, on Redis and on Gratis. Lock conflicts had failed 24–28 of 40 payments before ordered locking |
  | 17 | Claim lease, release on failure, retry on collisions (consumer is yours: [09](09-idempotent-consumer.md)) | `LeaseTest`, `RetryTest` fail without the fixes |
  | 18 | Reconnect storm on four claim stores | p50 9.2 ms in-memory, 13.5 ms Redis, 13.0 ms Gratis v2; Gratis v1 ignores `NX` |
  | 19 | Holds, device keys, signed snapshots, value dates, offline verifier, close of business | Signed-inside-the-hold payments settle 30 h late; signed outside are refused |
  | 20 | Spend tags, per-phone tag book, rule-based offline policy | In one basement every phone flags the double-spender; across two that never meet, none can |

- **Re-checked on `main` after #11** (your claim store on top of Days 16–20): 103 tests pass with none skipped, the Redis and Postgres container tests included; and the Day 16 storm through compose (3 replicas, claims in Gratis `daf8a6a`), 500 payments × 3 copies: 500 ledger rows, books balanced, 500 claims each `DONE <outcome> <reason> <id>` with its 24 h TTL.
- **Known gaps carried forward.** The Kafka consumer (yours, Day 17); register/sync have no authentication beyond the device's signature on sync; journal lines don't store the value date separately; the demo sender doesn't tag its packets; most of the README is still v1's until Day 29.
- **The tag.** `v2-protocol` goes on `main` once you approve, as the plan says.

---

## Week 4: the AI layer

See [The AI layer](05-ai-layer.md) for how each part works.

| Day | Goal | Proven by |
|---|---|---|
| **22** (Done) | A fraud simulator: moving phones; honest users, overspenders, double-spenders and mule rings; fixed seeds; a labelled log; split by ring. **Seed 1, 5,000 users, 100 basements, 7 days: 21,421 payments, 6.4% fraud (183 overspends, 700 double-spends, 496 mule payments), byte-identical across runs.** `SimulateCli` writes `train.csv`/`test.csv` | Same seed gives the same log (`FraudSimulatorTest`); every fraud event has a label; no ring on both sides of the split (`SplitTest`) |
| **23** (Done) | Receiver model: logistic regression on 7 offline features (`ReceiverFeatures`), trained by `ml/train_receiver.py` (Python standard library only) and run in plain Java from `models/receiver-v1.json`. **The format question is answered: JSON weights, no ML runtime.** At 0.5 it flags 0.1% of honest payments, catches 100% of mule and 96% of overspend payments, and only 4% of double-spends, which cross basements and can't be seen offline | PR-AUC, model vs Day 20 rules: **0.901 vs 0.563** on held-out rings (seed 1); 0.889 vs 0.526 and 0.871 vs 0.506 on new worlds (seeds 2, 3). Caveat: the simulator's fraud has tells (mules move ~950, double-spenders 80% of the allowance), so these are upper bounds on what real data would give |
| **24** | Server risk consumer: WINCR velocity keyed by signedAt, fan-in/fan-out, bridge spikes and withholding, repeat overspenders; LightGBM via ONNX Runtime; a case queue | PR-AUC vs rules; the time it adds per payment |
| **25** | AI investigator over MCP with read-only tools; case reports that cite IDs | Right ring members named; **zero invented transaction IDs**. LLM choice: ask on the day (a local Ollama model is fine) |
| **26** | Bloom-filter blocklist built by Gratis, downloaded on sync; a hit means "confirm first" | False-positive rate vs filter size |
| **27** | **Headline:** double-spend losses with vs without the risk layer, against % of honest payments wrongly declined, across thresholds; rules vs model | The curve, with every run's command |
| **28** | Buffer and review. PR + tag `v2-risk` | |

The Day 24 habit from Fineract: any job that walks the ledger uses keyset paging (`id > lastId`) and fails loudly.

---

## Ship

- **Day 29.**
  - READMEs with the charts at the top.
  - An architecture diagram and reproduce-it steps.
  - An updated dashboard.
  - The "Honest limitations" section is kept, and v2 is framed as **measured risk reduction**, never "solved double-spending".
- **Day 30.**
  - Re-run every benchmark from a clean clone.
  - Two 90-second demo scripts.
  - Tag `v2.0`.
  - Resume bullets using only real numbers.

## If we fall behind

These come from the original plan, in this order.

**Cut first:**
1. the Day 26 blocklist;
2. the MCP wrapper (use plain tool calls instead);
3. Gratis sharding;
4. the Day 20 spend-tag gossip.

**Never cut:**
- `v1-baseline` and honest benchmarks;
- exactly-once on Gratis across replicas;
- the Day 27 headline metric.

The Fineract additions are small and live inside their days. If one of them squeezes its day, my proposal is to drop the nightly close-of-business *job* first and run the balance check as a test only. The holds themselves stay, because the Day 19 protocol depends on them.

## Open questions

| Question | Needed by |
|---|---|
| Who carries the loss beyond the allowance | Day 19 |
| Which LLM for the investigator | Day 25 |
