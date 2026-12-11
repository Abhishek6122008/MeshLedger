package com.meshledger.blocklist;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class BlocklistConfig {

    /** Where the filter is built: {@code memory} (the default) or {@code gratis}, at {@code upi.mesh.blocklist.gratis-url}. */
    @Bean
    BlocklistBuilder blocklistBuilder(@Value("${upi.mesh.blocklist.builder:memory}") String where,
                                      @Value("${upi.mesh.blocklist.gratis-url:redis://localhost:6379}") String url) {
        return switch (where) {
            case "memory" -> BlocklistBuilder.IN_MEMORY;
            case "gratis" -> new GratisBlocklistBuilder(url);
            default -> throw new IllegalArgumentException("upi.mesh.blocklist.builder must be memory or gratis, not " + where);
        };
    }
}
