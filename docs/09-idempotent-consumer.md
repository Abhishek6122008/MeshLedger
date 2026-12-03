# 9. The idempotent consumer: the approach (Day 17, yours to write)

> **In one minute**
> - Day 17 puts Kafka between "received" and "settled". The roadmap marks the consumer **[ME]**: you write it. This page is the approach; nothing here is code yet.
> - Kafka delivers **at least once**. So the consumer will see some messages twice, and must move money once anyway.
> - The pieces it needs are already in `main`: the claim (with its lease and recorded answer), the ledger's unique keys, ordered account locks, and the settle retry.

## What changes

Today `/api/bridge/ingest` claims, decrypts, checks freshness and settles, all in the request. With the `kafka` profile:

1. **Ingest** still fingerprints and claims the packet, and decrypts it (a packet that doesn't open never reaches Kafka). It publishes the payment to a topic, **keyed by sender VPA**, and answers the bridge `ACCEPTED` (no transaction id yet: settlement is now later).
2. **The consumer** reads the topic and settles each payment.

Keying by sender puts all of one sender's payments in one partition, in order. Two payments from the same sender then can't race each other at all, which is the collision Day 16's locks and Day 17's retry deal with from the other side.

## Why "idempotent" is the whole job

The consumer commits its Kafka offset *after* it settles. If it dies between the two, Kafka hands it the same message again. If it commits *before* settling and then dies, the payment is lost. So: settle, then commit, and make settling the same message twice harmless.

What makes the second time harmless is already in the schema:

| Guard | What it catches |
|---|---|
| `transactions.packet_hash` unique | The same packet settled twice |
| `uk_sender_nonce` (sender, nonce) unique | The same payment sealed twice |
| `SettlementService.AlreadyBooked` | Checked before any money moves |

So the consumer's rule is: **a message whose payment is already booked is a success, not an error.** Commit its offset and move on.

## Things to decide, and traps

- **What goes in the message.** The decrypted `PaymentInstruction` plus `packetHash`, `bridgeNodeId`, `hopCount`, not the ciphertext: the consumer shouldn't need the private key. Ask yourself whether that's OK (the topic then holds cleartext amounts).
- **Who records the claim's answer.** Today ingest records it. With Kafka, only the consumer knows it. Until then a duplicate hears `IN_PROGRESS`, which is right.
- **The lease.** A claim's lease is 30 s. If the consumer lags more than that, a second copy of the packet can re-claim and publish again. That's safe (the ledger's keys stop a second settlement) but it means duplicate messages are normal, not rare. Either renew the claim when publishing (`SET … XX PX`), or accept it and lean on the keys. Write down which.
- **Poison messages.** A message that fails every time (say, a bug) blocks its whole partition, so every later payment from that sender. After N tries, move it to a dead-letter topic and commit.
- **Retries inside the consumer.** `settleWithRetry` already retries collisions. Don't add a second retry loop around it.
- **Transactions.** Settle in one DB transaction, then commit the offset. Kafka transactions (exactly-once between topics) don't help here, because the effect is in Postgres, not in Kafka.

## The tests I'll run against it

1. **Redelivery.** Publish one payment, let the consumer settle it, then deliver the same message again: one ledger row, books balance.
2. **Crash between settle and commit.** Settle, kill the consumer before the offset commit, restart: the redelivered message is a no-op.
3. **Same sender, many payments.** 100 payments from Alice in one partition: they settle in order, none as `INTERNAL_ERROR`.
4. **Poison message.** One message that always throws: it lands in the dead-letter topic and Alice's next payment still settles.
5. **The Day 16 storm through Kafka.** `Storm` against three replicas with the `kafka` profile: one ledger row per payment, `/api/books` 200.

When you push the consumer, tell me and I'll write these against it.
