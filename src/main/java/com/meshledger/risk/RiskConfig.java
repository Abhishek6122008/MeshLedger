package com.meshledger.risk;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class RiskConfig {

    /**
     * Where the risk counters live: {@code memory} (the default; each replica sees only its own payments) or
     * {@code gratis}, shared by every replica, at {@code upi.mesh.risk.gratis-url}.
     */
    @Bean
    RiskCounters riskCounters(@Value("${upi.mesh.risk.counters:memory}") String where,
                              @Value("${upi.mesh.risk.gratis-url:redis://localhost:6379}") String url) {
        return switch (where) {
            case "memory" -> new InMemoryRiskCounters();
            case "gratis" -> new GratisRiskCounters(url);
            default -> throw new IllegalArgumentException("upi.mesh.risk.counters must be memory or gratis, not " + where);
        };
    }
}
