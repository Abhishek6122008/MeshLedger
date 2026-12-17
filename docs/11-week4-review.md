# Week 4 review (Day 28)

What was read again after Days 22 to 27, what was fixed, and what is left, so the `v2-risk` tag marks a known state.

## Fixed in the review

| Where | Problem | Fix |
|---|---|---|
| `GratisRiskCounters` | Places, payees and payers were counted per calendar day on Gratis, but over the 24 hours before the payment in memory and in training. A payment just after midnight saw nobody. | A set per person per hour; the day is `SUNION` of the 25 hourly sets (Gratis #75). Both stores now pass the same contract, including across midnight. About 0.37 ms per payment, as before. |
| `GratisBlocklistBuilder` | Each rebuild (every 5 minutes) wrote a new key kept for a day: up to 288 copies of the filter in Gratis. | The previous key is deleted once the new one is built. |

## Known gaps, not fixed

| Where | Gap | Why it waits |
|---|---|---|
| Investigator (Day 25) | The original review lacked a model run. | [Later evaluation](12-investigator.md) covers positive and broken cycles with local Gemma. Generalization to real payments remains untested. |
| Investigator tools | Read-only transactions, not a database user without write rights. | Needs a Liquibase-managed role on Postgres and a second datasource; worth doing with the model run. |
| `/mcp`, `/api/risk/*`, `/api/blocklist` | No authentication, like every other endpoint. | The v2 plan treats authentication as out of scope (see 04-money-safety.md). |
| Risk cases | A case can only be `OPEN`: nothing closes one, so a sender stays on the blocklist for good. | Closing needs an analyst action and an audit trail: a Day 29+ decision. |
| `InMemoryRiskCounters` | Keeps a map entry per account and per pair for as long as the server runs. | Fine for one server and tests; the Gratis store expires its keys. |
| `CitationCheck` | Reads "tx 5 and 2 more" as citing tx 2. | It errs on the strict side: a false citation can only fail a report, never pass a bad one. |
| Receiver model | Its Day 27 result depends on the simulator's tell (one payment of 80% of the allowance); in pieces it saves nothing. | That is a finding, written up in 10-headline.md, not a bug. The blocklist carries the headline. |
| Blocklist | Only as fresh as a phone's last sync; each double-spender's first day gets through. | Inherent to offline: the remaining ~14% of losses in 10-headline.md. |

## Checked and fine

- A risk check that throws never changes a payment's answer (`RiskFailureTest`).
- Every tool the investigator has is read-only and capped at 100 rows; an unknown id is an error.
- The Java Bloom filter and Gratis's give identical bytes for the same accounts (`GratisBloomTest`).
- The sync answer keeps its `snapshot` and `signature` fields; the blocklist is an added field.
- 175+ tests run with nothing skipped, Gratis-backed ones included, locally and in CI.
