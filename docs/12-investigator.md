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
the exact set of members after the model proposes a path. These are positive
cases only. A high score here says nothing about false alarms or detection on
real ledgers. The simulator assigns consecutive IDs and sends ring payments
in order, making this an easy test.

For a live local demo server on port 8080 with a populated case queue,
`python3 ml/investigate.py --case 1` uses an MCP session. It reads
`around_case` and expands up to eight accounts with the first twenty
payments each via `list_payments`. It can miss a distant edge. A transaction
outside the time window may complete a cycle. The model gets one retry.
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
