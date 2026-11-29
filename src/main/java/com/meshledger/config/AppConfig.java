package com.meshledger.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

import java.time.Clock;

@Configuration
@EnableScheduling
public class AppConfig {

    /**
     * The one source of "now". Code asks this clock instead of calling Instant.now(), so tests and the simulator can
     * move time forward without waiting (Fineract's business date, lesson 10).
     */
    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }
}
