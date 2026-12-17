# Investigate a flagged transfer locally

Use synthetic accounts only. Start Ollama on loopback with a local model
(`gemma4:e4b-it-qat` here). Python 3 uses only its standard library.
The model receives transaction IDs and payment endpoints. This includes
account names, so use a local model and keep the service private.

```bash
./mvnw -B clean verify
python3 -B -m unittest discover -s ml
java -cp target/meshledger-*.jar -Dloader.main=com.meshledger.sim.RingDemoCli \
  org.springframework.boot.loader.launch.PropertiesLauncher >target/cases.jsonl
head -5 target/cases.jsonl | python3 ml/investigate.py
# Or run the whole set
python3 ml/investigate.py <target/cases.jsonl
```

The CLI scores seed 2 with the bundled server model, then uses labels to select
the first flag at or above 0.5 per mule ring. Each case includes the full minute
of transfers, including unrelated payments. This is retrospective. The final
edge can arrive after the alert. Python holds back the answer key and compares
the exact set of members after the model proposes a path. These original examples are positive
cases only. A high score here says nothing about false alarms or detection on
real ledgers. The simulator assigns consecutive IDs and sends ring payments
in order, making this an easy test.

For a live local demo server on port 8080 with a populated case queue,
`python3 ml/investigate.py --case 1` uses an MCP session. It reads
`around_case` and expands up to eight accounts with the first twenty
payments each via `list_payments`. It can miss a distant edge. A transaction
outside the time window may complete a cycle. The investigator follows outgoing transfers from the flagged receiver,
stopping expansion when it gets back to the sender. It sends reachable
edges to the model in breadth-first order. Fewer than three edges cannot
form a qualifying cycle, so the investigator abstains without a model call.
Otherwise the model can return an empty list or propose a cycle. An invalid
proposal gets one retry.
Only distinct, observed transfers forming a simple directed cycle through
the alert are rendered into a report. Live drafts also have to pass
`check_report`. No validated cycle means no report, which leaves the case
open for human review. A cycle alone does not establish fraud.

## Recorded run

On 2026-12-16, the first five of 25 seed-2 cases gave five exact member
sets, no retries and zero unseen transaction IDs in drafts. Ollama model
`gemma4:e4b-it-qat`, digest
`ee665637121887cf3befff38abbb1be4ee117c7db867d97a67e29049ecd7e15f`.

## Live local check

After clean verify, run `bench/devices.sh ring` on a free loopback port 8080.
It starts a fresh H2 app, registers four devices and sends signed payments
through the ingestion service. Keep it running. In another terminal, use

```bash
curl -fs localhost:8080/api/risk/cases
python3 ml/investigate.py --case 1
```

Stop the demo with Ctrl+C. On 2026-12-16, eight small transfers preceded
Alice's ₹98 payment. Its score was 0.7441 (sender velocity, amount ratio
and cumulative ratio). The live model returned tx 9–12 connecting Alice,
Bob, Carol and Dave back to Alice. The MCP session approved all four
citations. This is one constructed example. The risk alert concerns one
payment and the investigator reconstructs the cycle after all four arrive.

## Shuffled alerts and broken cycles

From the same seed-2 cases above, shuffle each minute and replace transaction
IDs with distinct six-digit numbers using the alert ID as the random seed.
Pair each alert with a copy that omits every outgoing payment by its receiver.
The copy cannot close a cycle through that alert. No other labels go into
the prompt. The offline comparison keeps the original full minute available
through a flag. Live MCP always uses the graph filter.

```bash
python3 ml/controls.py <target/cases.jsonl >target/paired
python3 ml/investigate.py <target/paired >target/filtered
python3 ml/score_controls.py target/paired target/filtered
```

For the ablation use `python3 ml/investigate.py --full-minute <target/paired >target/evaluation`.
It returns a nonzero status for any missed case. Score even an imperfect
run with `python3 ml/score_controls.py target/paired target/evaluation`.
A pair of rejected drafts never counts as a correct abstention.

### December 17, 2026

One pass over 25 pairs with the Gemma digest above. Both used the same
empty-array option and one retry. The scorer checked every published
citation against the supplied transaction IDs.

| Evidence | Exact positive sets | Correct abstentions | Drafts with unseen IDs | Cases rejected after both attempts | Reports on controls |
|---|---:|---:|---:|---:|---:|
| Full minute | 3/25 | 12/25 | 24 | 27 | 0 |
| Reachable edges | 25/25 | 25/25 | 0 | 0 | 0 |

The graph filter did most of the work. Each positive reduced to just the
four cycle edges in traversal order. All 25 controls stopped before model
inference. This tests the complete investigator on constructed examples.
It cannot estimate precision in production or establish that a model
outperforms a graph search. The live four-device check also passed for
transactions 9–12 and the recording script reproduced the seed-2 cycle.
