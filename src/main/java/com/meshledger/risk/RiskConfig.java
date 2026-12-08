package com.meshledger.risk;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class RiskConfig {

    /** In this server's memory. Several replicas each see only their own share; Gratis counters come next. */
    @Bean
    RiskCounters riskCounters() {
        return new InMemoryRiskCounters();
    }
}
