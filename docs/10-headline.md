# The headline: what the risk layer saves, and what it costs

Day 27. Every number here comes from `HeadlineCli`, on simulated worlds the models never trained on (seeds 2 and 3: 5,000 users, 100 basements, 7 days). Re-run it with:

```sh
./mvnw -q package -DskipTests
java -cp target/meshledger-*.jar -Dloader.main=com.meshledger.sim.HeadlineCli \
     org.springframework.boot.loader.launch.PropertiesLauncher --out=bench/results/headline
```

It prints the tables and writes one CSV per world to `bench/results/headline/`, with every threshold. `HeadlineTest` holds the conclusions below as tests.

## What is measured

Each offline payment is decided by the receiver: hand the goods over (**accept**), or don't (**refuse**, or **confirm** first: both are a decline here).

- A **loss** is a payment the receiver accepted that the server can't settle, because the sender's real running total for that hold passed the allowance. The receiver gave goods for money that never comes. Counted in rupees.
- The **cost** is the share of honest users' payments that were declined. Payments the fraudsters made don't count here: declining those costs nobody honest.

The defences:

| Defence | What declines a payment |
|---|---|
| protocol | A spend tag whose own running total passes the allowance (Day 19). Always on; the rows below add to it |
| rules | The Day 20 rules: a conflicting tag seen in this basement, a burst from one sender |
| model @ t | The Day 23 receiver model scores t or more |
| blocklist | The sender is on the Day 26 blocklist from the last sync: everyone the server couldn't settle on an earlier day, in a 1% Bloom filter |
| model + blocklist @ t | Either |

Two worlds per seed:
- **as trained:** a double-spend is one payment of 80% of the allowance in each of two basements, the simulator's default and what the model learned from;
- **in pieces:** the same 80% in six honest-sized payments per basement (`doubleSpendPieces=6`). No single payment looks unusual.

## Results

**Seed 2, double-spend in six pieces per basement**

| Defence | Honest payments declined | Losses | Lost payments |
|---|---|---|---|
| protocol | 0.00% (0) | ₹289,716 | 3597 |
| rules | 0.00% (0) | ₹289,566 | 3595 |
| blocklist | 0.00% (0) | ₹40,830 | 513 |
| model @ 0.2 | 0.19% (35) | ₹289,716 | 3597 |
| model+blocklist @ 0.2 | 0.19% (35) | ₹40,830 | 513 |
| model @ 0.35 | 0.01% (1) | ₹289,716 | 3597 |
| model+blocklist @ 0.35 | 0.01% (1) | ₹40,830 | 513 |
| model @ 0.5 | 0.00% (0) | ₹289,716 | 3597 |
| model+blocklist @ 0.5 | 0.00% (0) | ₹40,830 | 513 |

**Seed 2, double-spend as one payment per basement**

| Defence | Honest payments declined | Losses | Lost payments |
|---|---|---|---|
| protocol | 0.00% (0) | ₹325,010 | 687 |
| rules | 0.00% (0) | ₹325,010 | 687 |
| blocklist | 0.00% (0) | ₹47,166 | 98 |
| model @ 0.2 | 0.23% (44) | ₹0 | 0 |
| model+blocklist @ 0.2 | 0.23% (44) | ₹0 | 0 |
| model @ 0.35 | 0.02% (4) | ₹0 | 0 |
| model+blocklist @ 0.35 | 0.02% (4) | ₹0 | 0 |
| model @ 0.5 | 0.00% (0) | ₹316,829 | 671 |
| model+blocklist @ 0.5 | 0.00% (0) | ₹46,142 | 96 |

**Seed 3, double-spend in six pieces per basement**

| Defence | Honest payments declined | Losses | Lost payments |
|---|---|---|---|
| protocol | 0.00% (0) | ₹294,479 | 3595 |
| rules | 0.00% (0) | ₹294,421 | 3594 |
| blocklist | 0.00% (0) | ₹42,756 | 520 |
| model @ 0.2 | 0.25% (47) | ₹294,479 | 3595 |
| model+blocklist @ 0.2 | 0.25% (47) | ₹42,756 | 520 |
| model @ 0.35 | 0.00% (0) | ₹294,479 | 3595 |
| model+blocklist @ 0.35 | 0.00% (0) | ₹42,756 | 520 |
| model @ 0.5 | 0.00% (0) | ₹294,479 | 3595 |
| model+blocklist @ 0.5 | 0.00% (0) | ₹42,756 | 520 |

**Seed 3, double-spend as one payment per basement**

| Defence | Honest payments declined | Losses | Lost payments |
|---|---|---|---|
| protocol | 0.00% (0) | ₹323,398 | 686 |
| rules | 0.00% (0) | ₹323,398 | 686 |
| blocklist | 0.00% (0) | ₹47,902 | 96 |
| model @ 0.2 | 0.27% (51) | ₹0 | 0 |
| model+blocklist @ 0.2 | 0.27% (51) | ₹0 | 0 |
| model @ 0.35 | 0.01% (1) | ₹0 | 0 |
| model+blocklist @ 0.35 | 0.01% (1) | ₹0 | 0 |
| model @ 0.5 | 0.00% (0) | ₹315,269 | 672 |
| model+blocklist @ 0.5 | 0.00% (0) | ₹46,203 | 93 |

## What it says

1. **Without the risk layer, every loss is a double-spend.** The protocol already refuses every spend tag that admits to passing its allowance: overspends, and mule payments past their allowance. What gets through is the double-spend, whose second half, in another basement, claims the same money. That is about ₹290k to ₹325k a week in these worlds.
2. **The Day 20 rules save almost nothing** (₹0, ₹58 or ₹150 a week). Their strongest rule needs both halves of a double-spend in the same basement, and a double-spender makes sure they never are.
3. **The receiver model's win is the simulator's tell.** In the world it trained on, a threshold of 0.3 to 0.4 stops every double-spend for 0.00% to 0.05% of honest payments, because no honest user pays 80% of an allowance at once. Split the same double-spend into honest-sized pieces and the model saves **nothing at any threshold**. Treat its numbers as an upper bound, as Day 23 warned.
4. **The blocklist is what holds up.** It cuts losses by **85% to 86% in both worlds** (₹325k to ₹47k; ₹290k to ₹41k), and declines **no honest payment**: the filter is far from full, so a false positive is rare enough that none happened in 18,500 to 18,900 honest payments per world. It works whatever the payments look like, because the server sees both halves once they are uploaded, and the phones stop the same sender from the next day's sync on.
5. **What the blocklist can't stop** is the rest: each double-spender's first day, before any sync has carried their name, and payments on the first day of the week, when the list is empty. Faster syncs would shrink it; nothing offline removes it.

So v2 is a **measured reduction**: about 86% of double-spend losses, at no measured cost to honest users, in a simulator whose fraud is simpler than real fraud. Not "double-spending solved".
