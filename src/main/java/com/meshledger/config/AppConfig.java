package com.meshledger.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

import java.time.Clock;

@Configuration
@EnableScheduling
public class AppConfig {

    /**
     * The one source of "now" for the business logic. Tests swap in a fixed or
     * moved clock to check freshness windows and expiries without sleeping.
     */
    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }
}
