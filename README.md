# MeshLedger — UPI Without Internet

[Live playground](https://meshledger.abhishek-6122008.workers.dev) · [Architecture](docs/02-hld.md) · [Money safety](docs/04-money-safety.md) · [Experiment methods](docs/10-headline.md) · [Hosting and limits](HOSTING.md)

The playground uses simulated phones, real Java claims and a disposable journal. No real money or persistent settlement. [Replica results](docs/07-roadmap.md) include rejections. Offline conflicts can remain invisible until sync.

[Deploy the restricted public demo on the free tiers](HOSTING.md)

Offline UPI payments that travel phone to phone through a Bluetooth-style mesh until some phone gets signal and uploads them. This repo is the **server**, plus a simulator of the phones and the mesh. You're in a basement with no connectivity, you pay a friend ₹500, and the payment hops between strangers' phones until one walks outside: the server decrypts it, records one settlement or rejection for duplicate deliveries in the tested configuration, and keeps the books balanced.

**v2** adds what offline payments need to be trusted with money: an allowance each phone reserves before going offline (a *hold*, signed by the server), spend tags that let phones spot a double-spend between them, three server replicas on one Postgres ledger with exactly-once settlement on Redis or [Gratis](https://github.com/Abhishek6122008/Gratis), and a risk layer: models, a case queue, an AI investigator's tools, and a blocklist phones carry offline.

## The result

![Double-spend losses by defence](docs/img/headline.svg)

In a simulated week (5,000 people, 100 basements, a world the models never trained on), with nothing but the protocol, receivers lose **₹290k to ₹325k** to double-spends: a sender spends the same allowance in two basements that never meet. The **blocklist cuts that by 85 to 86%** and declines **no honest payment**. The receiver model looks perfect only while each double-spend is one big payment; split into honest-sized pieces, it saves nothing. So v2 is a **measured reduction in risk, not "double-spending solved"**: what is left is each double-spender's first day, before a sync carries their name to the phones. [The full write-up](docs/10-headline.md).

![Blocklist false positives against size](docs/img/blocklist.svg)

The blocklist is a Bloom filter that Gratis builds and phones download when they sync: 24 KB for 10,000 blocked accounts, wrongly flagging **0.02%** of honest senders, who are asked to wait for a check rather than refused.

Other measured numbers, each with its command in the [roadmap](docs/07-roadmap.md):
- **Exactly once across 3 replicas:** 500 payments × 3 copies through nginx to three servers: 500 ledger rows, books balanced, on Redis and on Gratis.
- **Claim store latency** (reconnect storm, median of 5): in memory p50 9.2 ms; Redis 13.5 ms; Gratis 13.0 ms.
- **Server risk model:** PR-AUC 0.9996 against 0.977 for the rules and 0.90 for the phone's model, about 1.8 µs per payment in process; the live check adds about 0.8 ms per payment.

## Architecture

```mermaid
flowchart LR
    subgraph Offline["Offline: phones in a basement"]
        S["Sender phone<br/>hold + device key"] -- "encrypted payment<br/>+ spend tag" --> M["Strangers' phones<br/>(gossip)"]
        R["Receiver phone<br/>OfflinePolicy + blocklist"] -. "sees tags" .- M
    end
    M --> B["Bridge phone<br/>gets signal"]
    B -- "HTTPS POST /api/bridge/ingest" --> LB["nginx"]
    LB --> A1["App replica 1"] & A2["App replica 2"] & A3["App replica 3"]
    subgraph Server
        A1 & A2 & A3 --> PG[("Postgres<br/>ledger + journal<br/>holds, cases")]
        A1 & A2 & A3 --> G[("Gratis / Redis<br/>claims, risk counters,<br/>blocklist filter")]
        A1 & A2 & A3 --> RK["Risk check<br/>server model → case queue"]
        RK --> PG
        INV["AI investigator<br/>(MCP, read-only)"] --> PG
    end
    S -- "sync: hold, signed snapshot,<br/>blocklist" --> A1
```

What one payment goes through on the server: decode and fingerprint the ciphertext; **claim** the fingerprint in the shared store (a duplicate gets the first copy's answer); decrypt; check its value date; **settle** in one database transaction with both accounts locked in order, from the device's hold, writing a double-entry journal; record the answer on the claim; then **score** it and open a case if it looks bad. Details: [high-level](docs/02-hld.md) and [low-level](docs/03-lld.md) design, and [money safety](docs/04-money-safety.md).

## Reproduce it

For the clean builds, storm tables and a 90-second recording, see
[release measurements](docs/13-replay.md). The [local investigator](docs/12-investigator.md)
also runs against a live four-device demo.

```sh
./mvnw -B verify                      # 175+ tests; the Redis, Postgres and Gratis ones need Docker (Gratis is built from source)
java -jar target/meshledger-*.jar     # one server, in-memory database, on :8080; the dashboard is at /

# Three replicas behind nginx, on Postgres, claims in Redis (or Gratis: see docker-compose.yml)
deploy/make-server-key.sh
docker compose --profile replicas up -d --build

# The evaluations, and the charts above
run() { java -cp target/meshledger-*.jar -Dloader.main="$1" org.springframework.boot.loader.launch.PropertiesLauncher "${@:2}"; }
run com.meshledger.sim.EvaluateServerCli                                   # server model vs rules vs phone model
run com.meshledger.sim.HeadlineCli --out=bench/results/headline            # the headline
run com.meshledger.blocklist.EvaluateBlocklistCli --out=bench/results/blocklist
python3 ml/charts.py bench/results docs/img
```

The simulator is seeded, so the same commands give the same numbers.

## Docs

Plain-language docs live in [`docs/`](docs/README.md):
- [overview](docs/01-overview.md);
- [high-level](docs/02-hld.md) and [low-level](docs/03-lld.md) design;
- [money safety](docs/04-money-safety.md);
- [the AI layer](docs/05-ai-layer.md);
- [lessons from Apache Fineract](docs/06-fineract-lessons.md);
- the day-by-day [roadmap](docs/07-roadmap.md);
- a [glossary](docs/08-glossary.md);
- the [idempotent Kafka consumer](docs/09-idempotent-consumer.md);
- the [headline result](docs/10-headline.md) and the [Week 4 review](docs/11-week4-review.md).

---

## Table of Contents

1. [The v1 demo: what it proves](#the-v1-demo-what-it-proves)
2. [How to run it](#how-to-run-it)
3. [The demo flow (step by step)](#the-demo-flow-step-by-step)
4. [Inside /api/bridge/ingest](#inside-apibridgeingest)
5. [The three hard problems and how they're solved](#the-three-hard-problems-and-how-theyre-solved)
6. [File-by-file walkthrough](#file-by-file-walkthrough)
7. [API reference](#api-reference)
8. [Tests](#tests)
9. [What's NOT real (and what would change for production)](#whats-not-real-and-what-would-change-for-production)
10. [Honest limitations of the concept](#honest-limitations-of-the-concept)

---

## The v1 demo: what it proves

The rest of this README walks through the original single-server demo, which still runs as it did. The system shows three things working end to end:

1. **A payment can travel from sender to backend through untrusted intermediaries** without any of them being able to read or tamper with it. (Hybrid RSA + AES-GCM encryption.)
2. **Even if the same payment reaches the backend simultaneously through multiple bridge nodes, it settles exactly once.** (Idempotency via atomic compare-and-set on the ciphertext hash.)
3. **A tampered or replayed packet is rejected** before it touches the ledger.

You'll see all three in the dashboard.

---

## How to run it

### Prerequisites

- **JDK 17 or newer** installed and on PATH (or `JAVA_HOME` set). Check with `java -version`.
- That's it. No database, no Redis, no Maven (the wrapper handles it). Just Java.

### Run on Windows

Open a terminal in the project folder and run:

```cmd
mvnw.cmd spring-boot:run
```

The first run downloads Maven (~10 MB) and all dependencies (~80 MB) — give it a couple of minutes. Subsequent runs start in a few seconds.

### Run on Mac/Linux

```bash
./mvnw spring-boot:run
```

### Open the dashboard

Once you see `Started MeshLedgerApplication in X.XXX seconds`, open:

**http://localhost:8080**

You'll get a dark dashboard with everything you need to drive the demo.

### Stop the server

`Ctrl+C` in the terminal.

### Run the tests

```cmd
mvnw.cmd test
```

On Mac/Linux:

```bash
./mvnw test
```

The interesting one is `IdempotencyConcurrencyTest` — it fires three threads delivering the same packet simultaneously and asserts that exactly one settles. `RedisIdempotencyConcurrencyTest` does the same with the claims in a real Redis; it needs Docker and is skipped without it.

### Run with the claims in Redis

One server can keep its claims in memory. Several servers behind a load balancer must share them, so they go in Redis (or [Gratis](https://github.com/Abhishek6122008/Gratis), which speaks the same protocol):

```bash
docker compose up -d redis
./mvnw spring-boot:run -Dspring-boot.run.arguments=--upi.mesh.idempotency.store=redis
```

`upi.mesh.redis.url` (default `redis://localhost:6379`) says where Redis is. `docker-compose.yml` also has Postgres (on host port 5433) and Kafka, for the shared ledger and optional asynchronous settlement.

---

## The demo flow (step by step)

The dashboard has four buttons that walk through the full pipeline. The intended sequence:

### Step 1 — Compose a payment

Choose sender, receiver, amount, PIN. Click **"📤 Inject into Mesh"**.

**What actually happens on the backend:**
- The server pretends to be the sender's phone.
- It builds a `PaymentInstruction` with a unique nonce and current timestamp.
- It encrypts that with the server's RSA public key (using hybrid encryption — see below).
- It wraps the ciphertext in a `MeshPacket` with a TTL of 5.
- It hands the packet to `phone-alice`, an offline virtual device.

You'll see `phone-alice` now holds 1 packet.

### Step 2 — Run gossip rounds

Click **"🔄 Run Gossip Round"**. Then click it again.

Each round, every device that holds a packet broadcasts it to every other device within "Bluetooth range" (which, in our simulator, means everyone). TTL decrements per hop.

After 1 round: every device holds the packet. After 2 rounds: still every device — TTL is just lower.

In the real system this would happen organically as people walk past each other in the basement.

### Step 3 — Bridge node walks outside

Click **"📡 Bridges Upload to Backend"**.

`phone-bridge` is the only device with `hasInternet=true`. The dashboard simulates that phone walking outside and getting 4G. It POSTs every packet it holds to `/api/bridge/ingest`.

The backend pipeline runs:
1. Hash the ciphertext (`SHA-256`).
2. Try to claim the hash in the idempotency cache.
3. If claimed: decrypt with the server's RSA private key.
4. Verify freshness (signedAt within 24 hours).
5. Run the debit/credit in a single DB transaction.

Watch the **Account Balances** table — money has moved. Watch the **Transaction Ledger** — a new row appears.

### Step 4 — Demonstrate idempotency (the killer feature)

Reset the mesh. Inject a single packet. Run gossip 2 times. Now **all 5 devices hold the same packet, including multiple bridges in a more complex setup**.

To really see idempotency in action, modify `MeshSimulatorService.java` to seed multiple bridge devices, or just:

1. Click "Inject" once.
2. Click "Gossip" twice.
3. Click "Flush Bridges" — only `phone-bridge` is a bridge in the default seed, so just one upload happens.

To exercise the *concurrent duplicate* case properly, run the test:
```cmd
mvnw.cmd test -Dtest=IdempotencyConcurrencyTest#singlePacketDeliveredByThreeBridgesSettlesExactlyOnce
```

This test creates one packet, fires 3 threads at `BridgeIngestionService.ingest()` simultaneously, and verifies that exactly one settles, two are dropped as duplicates, and the sender is debited exactly once.

---

## Inside /api/bridge/ingest

The v1 picture of one packet's path; v2 adds the hold, the journal and the risk check (see [Architecture](#architecture) above).

```
┌─────────────────────────────────────────────────────────────────────────┐
│                         SENDER PHONE (offline)                          │
│  PaymentInstruction { sender, receiver, amount, pinHash, nonce, time }  │
│              │                                                          │
│              ▼ encrypt with server's RSA public key                     │
│   MeshPacket { packetId, ttl, createdAt, ciphertext }                   │
└──────────────────────────────────────┬──────────────────────────────────┘
                                       │ Bluetooth gossip
                                       ▼
        ┌─────────┐  hop   ┌─────────┐  hop   ┌─────────┐
        │stranger1│ ─────▶ │stranger2│ ─────▶ │ bridge  │ ◀── walks outside
        └─────────┘        └─────────┘        └────┬────┘     gets 4G
                                                   │
                                                   ▼ HTTPS POST
┌─────────────────────────────────────────────────────────────────────────┐
│                     SPRING BOOT BACKEND (this project)                  │
│                                                                         │
│  /api/bridge/ingest                                                     │
│       │                                                                 │
│       ▼                                                                 │
│  [1] decode (canonical Base64 only), SHA-256 of the bytes               │
│       │                                                                 │
│       ▼                                                                 │
│  [2] IdempotencyStore.claim(hash)    ◀── atomic (memory, or Redis       │
│       │                                  SET NX). Duplicates get the    │
│       │                                  first copy's answer here.      │
│       ▼                                                                 │
│  [3] HybridCryptoService.decrypt(ciphertext)                            │
│       │       (RSA-OAEP unwraps AES key, AES-GCM decrypts payload       │
│       │        AND verifies the auth tag — tampering = exception)       │
│       ▼                                                                 │
│  [4] Freshness check: signedAt within last 24h                          │
│       │                                                                 │
│       ▼                                                                 │
│  [5] SettlementService.settle()                                         │
│       @Transactional: debit sender, credit receiver, write ledger       │
│       @Version on Account = optimistic locking (defense in depth)       │
└─────────────────────────────────────────────────────────────────────────┘
```

---

## The three hard problems and how they're solved

### Problem 1: Untrusted intermediates

A random stranger's phone is carrying your transaction. How do you stop them from reading the amount or changing it?

**Solution: Hybrid encryption (RSA-OAEP + AES-GCM).**

The sender encrypts the payload with the server's public key. Only the server holds the private key, so intermediates see opaque ciphertext.

But RSA can only encrypt small data (~245 bytes for a 2048-bit key), and our payload is JSON that could exceed that. So we use the standard hybrid pattern:

1. Generate a fresh AES-256 key for *this packet*.
2. Encrypt the JSON with **AES-256-GCM** (fast + authenticated).
3. Encrypt just the AES key with **RSA-OAEP**.
4. Concatenate: `[256 bytes RSA-encrypted AES key][12 bytes IV][AES ciphertext + 16-byte GCM tag]`.

**Why GCM specifically?** It's authenticated encryption. If an intermediate flips one bit anywhere in the ciphertext, decryption throws an exception — the GCM tag won't verify. The server cannot be tricked into processing tampered data.

This is the same scheme TLS uses. See `HybridCryptoService.java`.

### Problem 2: The duplicate-storm

Three bridge nodes hold the same packet. They all walk outside at the same instant. They all POST to `/api/bridge/ingest` within milliseconds of each other. If you naively process all three, the sender is debited ₹1500 instead of ₹500.

**Solution: Atomic compare-and-set on the ciphertext hash.**

The very first thing the server does on receiving a packet is decode the ciphertext (only the canonical Base64 spelling is accepted), compute `SHA-256` of the bytes, and try to "claim" that hash in the `IdempotencyStore`:

```java
// InMemoryIdempotencyStore.java: compute runs atomically per key
Held held = claims.compute(key, (k, old) -> {
    if (old != null && now.isBefore(old.expiresAt())) return old;   // taken: hand back its record
    first[0] = true;
    return new Held(ClaimRecord.IN_PROGRESS, now.plus(ttl));
});
```

Even if 100 threads claim the same hash at the same instant, exactly one is first. Only the first claimer proceeds to decrypt and settle, and then the claim records its answer. A later copy gets `DUPLICATE` with that original answer (outcome, reason, transaction id), or `IN_PROGRESS` while the first copy is still running. If settling crashes, the claim is released, so the packet isn't blocked.

The Redis store does the same with one key per claim, `meshledger:claim:<hash>`:

| Step | Command sent |
|---|---|
| claim | `SET meshledger:claim:<hash> IN_PROGRESS EX 86400 NX`, then `GET` if it was taken |
| record the answer | `SET meshledger:claim:<hash> "DONE SETTLED - 42" EX 86400` |
| release after a crash | `DEL meshledger:claim:<hash>` |

**Why hash the ciphertext, not the packetId or the cleartext?**
- `packetId` can be rewritten by a malicious intermediate. Two copies of the same payment could have different packetIds. Bad key.
- The cleartext requires decryption first. We want to dedupe *before* spending CPU on RSA.
- The ciphertext is authenticated by GCM, so any tampering is detectable on decrypt. Two legitimate deliveries of the same payment have byte-identical ciphertexts (AES is deterministic for a given key+IV+plaintext, and the same packet means the same key+IV+plaintext).

There's also a defense-in-depth fallback: `transactions.packet_hash` has a unique index, and so does `(sender_vpa, nonce)`. If the claim store ever fails, or the same payment is sealed a second time (new bytes, so a new hash, but the same nonce), the database rejects the second row and the bridge gets `DUPLICATE / ALREADY_IN_LEDGER`.

### Problem 3: Replay attacks

An attacker who captured a ciphertext weeks ago could replay it whenever convenient.

**Solution: Two layers.**

1. **Inside the encrypted payload**, the sender includes `signedAt` (epoch millis). The server rejects any packet older than 24 hours. The attacker can't change `signedAt` without breaking the GCM tag.
2. **Inside the encrypted payload**, the sender includes a **nonce** (UUID). Even if Alice legitimately sends Bob ₹100 twice, the nonces differ → ciphertexts differ → hashes differ → both settle. But a *replay* of one specific signed packet is byte-identical, so the idempotency cache catches it.

See `BridgeIngestionService.java` for the freshness check.

---

## File-by-file walkthrough

```
MeshLedger/
├── pom.xml                                  Maven build, Spring Boot 3.3, Java 17
├── mvnw, mvnw.cmd                           Maven wrapper (no install needed)
├── README.md                                this file
└── src/main/
    ├── resources/
    │   ├── application.properties           H2 in-memory DB, port 8080, TTLs
    │   └── templates/dashboard.html         The interactive demo UI
    └── java/com/meshledger/
        ├── MeshLedgerApplication.java          Spring Boot main class
        │
        ├── model/                           ── Domain layer
        │   ├── Account.java                 JPA entity. @Version = optimistic lock
        │   ├── AccountRepository.java       Spring Data JPA
        │   ├── Transaction.java             Settled-tx ledger. unique idx on packetHash
        │   ├── TransactionRepository.java   Spring Data JPA
        │   ├── MeshPacket.java              Wire format. Outer fields readable, ciphertext opaque
        │   └── PaymentInstruction.java      Decrypted payload (sender/receiver/amount/nonce/time)
        │
        ├── crypto/                          ── Cryptography layer
        │   ├── ServerKeyHolder.java         Generates RSA-2048 keypair on startup
        │   └── HybridCryptoService.java     RSA-OAEP + AES-256-GCM encrypt/decrypt + ciphertext hash
        │
        ├── service/                         ── Business logic
        │   ├── DemoService.java             Seeds accounts, simulates a sender phone
        │   ├── VirtualDevice.java           One simulated phone in the mesh
        │   ├── MeshSimulatorService.java    Gossip protocol across virtual devices
        │   ├── Outcome.java / Reason.java   What happened to a packet, and why
        │   ├── SettlementService.java       @Transactional debit + credit + ledger insert
        │   └── BridgeIngestionService.java  THE pipeline: hash → claim → decrypt → freshness → settle
        │
        ├── idempotency/                     ── The claim store ("seen it" list)
        │   ├── IdempotencyStore.java        claim / complete / release, chosen by upi.mesh.idempotency.store
        │   ├── InMemoryIdempotencyStore.java  ConcurrentHashMap (the default, one server)
        │   └── RedisIdempotencyStore.java   SET NX EX in Redis or Gratis (shared by replicas)
        │
        ├── controller/                      ── HTTP layer
        │   ├── ApiController.java           All REST endpoints
        │   └── DashboardController.java     Serves the dashboard HTML at /
        │
        └── config/
            └── AppConfig.java               @EnableScheduling for cache eviction

src/test/java/com/meshledger/
└── IdempotencyConcurrencyTest.java          The 3-bridges-at-once test + tamper test
```

---

## API reference

| Method | Path | What it does |
|---|---|---|
| GET | `/` | Dashboard HTML |
| GET | `/api/server-key` | Server's RSA public key (base64) |
| GET | `/api/accounts` | All accounts and balances |
| GET | `/api/transactions` | Last 20 transactions |
| GET | `/api/mesh/state` | Current state of every virtual device |
| POST | `/api/demo/send` | Simulate sender phone — encrypt + inject packet |
| POST | `/api/mesh/gossip` | Run one round of gossip across the mesh |
| POST | `/api/mesh/flush` | Bridges with internet upload to backend (parallel) |
| POST | `/api/mesh/reset` | Clear the mesh, and the claims if they are in memory |
| POST | `/api/bridge/ingest` | **The production endpoint.** Real bridges POST here |
| POST | `/api/device/register` | A phone registers its Ed25519 public key for an account (Day 19) |
| POST | `/api/device/sync` | A device, signed, asks for an offline allowance: a hold, a snapshot the server signed (Day 19), and the blocklist unless it has that version (Day 26) |
| GET | `/api/books` | Do the books balance? 200 with the totals, or 409 with the problems (Day 16) |
| GET | `/api/ledger/summary` | Ledger rows by status, for benchmarks (Day 18) |
| GET | `/api/risk/cases?after=&limit=` | The case queue: payments the server model found suspicious, with their top reasons; pass `next` back as `after` (Day 24) |
| GET | `/api/risk/stats` | Payments the risk check looked at and scored, cases opened, average time per payment (Day 24) |
| POST | `/mcp` | The investigator's read-only tools over MCP (JSON-RPC): cases, payments, who paid whom around a case, and `check_report` for citations (Day 25) |
| GET | `/api/blocklist` | The blocklist phones get on sync: senders with open cases, as a Bloom filter (Base64), with its version and size (Day 26) |
| GET | `/h2-console` | Browse the in-memory database (not with the `postgres` profile) |

H2 console login: JDBC URL `jdbc:h2:mem:meshledger`, username `sa`, no password.

### Request format for `/api/bridge/ingest`

```http
POST /api/bridge/ingest
Content-Type: application/json
X-Bridge-Node-Id: phone-bridge-42
X-Hop-Count: 3

{
  "packetId": "550e8400-e29b-41d4-a716-446655440000",
  "ttl": 2,
  "createdAt": 1730000000000,
  "ciphertext": "base64-encoded-RSA-and-AES-blob"
}
```

Response (HTTP 200, unless noted):
```json
{
  "outcome": "SETTLED",
  "packetHash": "a3f8c9...",
  "reason": null,
  "transactionId": 42,
  "original": null
}
```

| `outcome` | HTTP | Meaning | `reason` |
|---|---|---|---|
| `SETTLED` | 200 | Money moved; `transactionId` is the ledger row | — |
| `REJECTED` | 200 | A final no, recorded as a `REJECTED` ledger row | `INSUFFICIENT_FUNDS`, `OVER_ALLOWANCE` |
| `DUPLICATE` | 200 | Already handled: `original`, `reason` and `transactionId` are the first copy's | the first copy's, or `ALREADY_IN_LEDGER` |
| `IN_PROGRESS` | 425 | Another copy is being processed: send it again later | — |
| `INVALID` | 200 | Can never settle, nothing moved | `BAD_ENCODING`, `DECRYPTION_FAILED`, `STALE_PACKET`, `FUTURE_DATED`, `UNKNOWN_ACCOUNT`, `BAD_AMOUNT`, `BAD_NONCE`, `BAD_SIGNATURE`, `NO_SUCH_HOLD`, `SIGNED_OUTSIDE_HOLD` |
| `ERROR` | 503 | Something broke, nothing moved, the claim was released: send it again | `INTERNAL_ERROR` |

The full list is `service/Outcome.java` and `service/Reason.java`.

---

## Tests

Run all tests:
```
mvnw.cmd test      (Windows)
./mvnw test        (Mac/Linux)
```

The main ones:

- **`singlePacketDeliveredByThreeBridgesSettlesExactlyOnce`** (`IdempotencyConcurrencyTest`, and again with Redis in `RedisIdempotencyConcurrencyTest`) — the headline test. Three threads, one packet, simultaneous delivery. Asserts exactly one `SETTLED`, the other two `DUPLICATE` or `IN_PROGRESS`, and that the sender's balance changed by exactly the amount once.
- **`tamperedCiphertextIsRejected`** and **`encryptDecryptRoundTrip`** — tampering gives `INVALID`; hybrid encryption round-trips.
- **`FingerprintTest`** — the same payment re-spelled in Base64, or sealed a second time, settles once.
- **`IngestOutcomesTest`** — an overspend is `REJECTED`, an unknown account is `INVALID / UNKNOWN_ACCOUNT`, and amounts that break the money rules (zero, over 2 decimals, over the limit) are `INVALID / BAD_AMOUNT`.
- **`ClaimAnswersTest`** — a later copy gets the first copy's answer, and a crash releases the claim so the next copy settles.
- **`FreshnessTest`** — winds the injected `Clock` to show the 24 h window.
- **`InMemoryIdempotencyStoreTest`** / **`RedisIdempotencyStoreTest`** — the same store contract on both stores.
- **`BooksTest`** / **`PostgresBooksTest`** — a storm of concurrent payments on the same accounts; the double-entry books still balance, on H2 and on Postgres.
- **`OfflinePaymentTest`**, **`SyncTest`**, **`OfflinePolicyTest`** — holds, signed snapshots, spend tags and the phone's offline rules, blocklist included.
- **`RiskCaseTest`**, **`RiskFailureTest`**, **`GratisRiskCountersTest`** — the live risk check opens cases, never changes a payment's answer, and counts the same on Gratis as in memory.
- **`McpControllerTest`**, **`CitationCheckTest`** — the investigator's tools are read-only, and a report can cite only transactions a tool showed it.
- **`GratisBloomTest`** — the Java Bloom filter and Gratis's give identical bytes.
- **`HeadlineTest`** — the headline's conclusions, held as tests.

---

## What's NOT real (and what would change for production)

This is a teaching demo. To make it production-grade you'd swap these things:

| What's in the demo | What it would be in production |
|---|---|
| H2 in memory by default (Postgres with the `postgres` profile, as the replicas use) | Postgres with replicas and backups |
| Claims and risk counters in memory by default (Redis or Gratis when configured) | A replicated Redis or Gratis |
| The server's RSA key from a file shared by the replicas (`deploy/make-server-key.sh`) | Private key in an HSM (AWS KMS, HashiCorp Vault); public key cached on devices |
| Phones simulated on the server (`DemoService`, `MeshSimulatorService`, `VirtualDevice`) | The same code on Android, over real BLE GATT or Wi-Fi Direct |
| One settlement service that owns the ledger | Integration with NPCI / a real bank core |
| No authentication on any endpoint, `/mcp` and `/api/bridge/ingest` included | Mutual TLS or signed bridge certificates; operator login for cases |
| Demo accounts seeded by Liquibase | Real KYC'd users, real VPAs, real PIN verification against the bank |
| H2 console exposed | Disabled |
| Fraud models trained on a simulator | Trained on real, labelled cases, and watched for drift |
| Risk cases can only be opened | An analyst workflow to close them, with an audit trail |

The cryptography and idempotency code is essentially production-shaped. The infrastructure around it is what changes.

---

## Honest limitations of the concept

I want this README to be useful to you when someone reviews the project, so let's be straight about what this design **does not** solve. These are not implementation bugs — they're inherent to "no internet, anywhere in the chain":

1. **Offline, a receiver can only trust the allowance.** v2's hold reserves money before a phone goes offline and the server signs it, so a payment within the allowance always settles. Past it, the payment is refused and the receiver is out of pocket: who should carry that loss is an [open question](docs/07-roadmap.md#open-questions). *This is why real offline UPI (UPI Lite) uses a pre-funded, hardware-backed wallet.*
2. **A sender can still double-spend offline**, by spending one allowance in two places whose phones never meet. v2 makes it visible where they do meet (spend tags) and costly where they don't (the blocklist): in simulation it cuts the losses by 85 to 86%, not to zero. Each double-spender's first day gets through. See [the headline](docs/10-headline.md).
3. **Bluetooth in real life is hard.** Background BLE on Android is heavily throttled since Android 8. iOS peripheral mode is locked down. Two strangers' phones reliably forming a GATT connection while the apps aren't actively open is genuinely difficult and a lot of energy. This demo skips that problem entirely by simulating the mesh.
4. **Privacy / liability.** A stranger carries your encrypted transaction packet on their phone. They can't read it, but its existence is metadata. In a real deployment you'd want to think about regulatory disclosures and what happens if a device is seized.

Name the concept honestly as **"mesh-routed deferred settlement with measured risk reduction"** rather than "real-time offline UPI", and never as "double-spending solved". The cryptography, exactly-once settlement and the measured risk layer are the real engineering here.

---

## Troubleshooting

**`java: command not found`** — Install JDK 17+. On Windows, `winget install EclipseAdoptium.Temurin.17.JDK` or download from adoptium.net.

**Port 8080 already in use** — Change `server.port` in `application.properties`.

**First `mvnw.cmd` run hangs for a long time** — It's downloading Maven (~10 MB) then dependencies (~80 MB). Give it 2–3 minutes on a normal connection. After that, startup is ~5 seconds.

**`mvnw.cmd : The term 'mvnw.cmd' is not recognized`** — On PowerShell you need to prefix with `.\`: `.\mvnw.cmd spring-boot:run`.

**Tests fail intermittently** — The concurrency test is timing-sensitive. If it ever flakes, run it 3x; if it consistently fails on your hardware, file the actual failure output.

---

## License

Demo code, no license. Use it however you want for learning.
