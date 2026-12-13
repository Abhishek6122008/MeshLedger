package com.meshledger.risk;

class InMemoryRiskCountersTest extends RiskCountersContract {

    private final InMemoryRiskCounters counters = new InMemoryRiskCounters();

    @Override
    RiskCounters counters() {
        return counters;
    }
}
