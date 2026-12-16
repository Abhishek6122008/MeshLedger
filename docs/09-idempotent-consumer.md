# Settlement through Kafka

The default HTTP path settles synchronously. Activate `kafka` to put a queue
between receipt and settlement. With a broker on localhost:9092, a single app
can use `--spring.profiles.active=kafka --upi.mesh.server-key-file=deploy/server-key.pem`.
Use Postgres, a shared claim store and the same persistent RSA key across restarts
and replicas. H2 and in-memory claims are for one-process experiments.

## Follow a payment

1. Ingress claims the canonical ciphertext hash, opens the packet and checks its
   value date. It publishes the sealed packet, bridge and hop count to
   `meshledger.payments`, keyed by sender VPA. The key is visible to Kafka.
   Keeping ciphertext costs a second decryption but avoids putting amounts
   and the full instruction in the topic. Keep old keys available until queues
   and dead letters are drained. There is no automatic key rotation.
2. HTTP 202 ACCEPTED means the broker acknowledged the write. No transaction ID
   exists in this reply. If the send fails the bridge gets 503 and can retry.
   A timeout can be ambiguous, so both copies might reach Kafka.
3. One consumer in the settlement group owns each partition. Payments from the
   same sender are processed in broker order. The consumer verifies the sender
   key against the decrypted instruction. Freshness was checked at ingress, so
   queue lag does not turn a valid packet stale. Only trusted ingress should
   be allowed to publish. The single-node plaintext Compose broker is for demos.
4. The consumer settles with the existing lock retry, then remembers the answer.
   Record acknowledgment commits the offset after the listener returns.
   An existing booking is success. Replay of the same ciphertext recovers its
   original receipt from the ledger, even if a crash lost the claim. A different
   ciphertext with the same sender and nonce gets ALREADY_IN_LEDGER.
5. Until the consumer answers, copies see IN_PROGRESS. The lease can expire
   and permit another publication. The database unique keys and ordered locks
   protect balances. The claim store is an early filter. Risk observation is
   best effort and can be missed by a crash just after database commit.

Malformed records and failures escaping settlement go directly to the matching
partition of `meshledger.payments.DLT`. Only the settlement layer retries lock
collisions. A failed DLT send causes redelivery. Operators must investigate and
replay dead letters after fixing the cause, preserving key and payload.
This protects against duplicate postings, with no guarantee of eventual
settlement during a persistent outage.

## Reproduce

With Java 17, Docker, Compose and a locally built Gratis image, run

```bash
./mvnw -B clean verify -Dgratis.image=gratis:354961d
deploy/make-server-key.sh
APP_PROFILES=postgres,kafka GRATIS_IMAGE=gratis:354961d bench/replicas.sh gratis
```

`KafkaSettlementTest` starts a real broker, puts malformed JSON ahead of 100
payments from one sender, checks their ledger order and the dead-letter offset,
stops the listener, clears the claims and rewinds the group. That reconstructs
the state after a database commit with no offset commit. After restart the test
checks offset progress, the original receipt, the row count and balanced books.
The storm measures HTTP delivery through nginx. Its separate 90-second drain
allows settlement to catch up before checking ledger growth and the books.
Use a fresh database with no unrelated writers for that count.

On 2026-12-16, with a verified JDK 17 jar and the command above, all five
seeds gave 500 ACCEPTED replies from 1,500 deliveries through 200 bridges,
500 new ledger rows after drain and balanced books. Rejections count as rows.
HTTP throughput was 694 deliveries/s (251–934), p50 183.7 ms (129.8–315.3)
and p99 488 ms (376–3,716), median and range of five with no warm-up.
These are ingress measurements. They exclude the time to drain Kafka.
