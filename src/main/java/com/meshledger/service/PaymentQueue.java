package com.meshledger.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.context.annotation.Profile;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;

/** An acknowledged write can still be replayed. Carry the original sealed bytes through every retry. */
@Component
@Profile("kafka")
class PaymentQueue {
    static final String TOPIC = "meshledger.payments";
    record Delivery(String ciphertext, String bridge, int hops) {}

    private final KafkaTemplate<String, String> kafka;
    private final ObjectMapper json;

    PaymentQueue(KafkaTemplate<String, String> kafka, ObjectMapper json) {
        this.kafka = kafka;
        this.json = json;
    }

    void publish(String sender, Delivery payment) throws Exception {
        try {
            kafka.send(TOPIC, sender, json.writeValueAsString(payment)).get(20, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw e;
        }
    }
}
