package com.meshledger.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;

@Configuration(proxyBeanMethods = false)
@Profile("kafka")
class PaymentConsumer {
    private final BridgeIngestionService bridge;
    private final ObjectMapper json;

    PaymentConsumer(BridgeIngestionService bridge, ObjectMapper json,
                    @Value("${upi.mesh.server-key:}") String key,
                    @Value("${upi.mesh.server-key-file:}") String file) {
        if (key.isBlank() && file.isBlank()) throw new IllegalStateException("Kafka needs a persistent server key");
        this.bridge = bridge;
        this.json = json;
    }

    @Bean
    NewTopic payments() {
        return TopicBuilder.name(PaymentQueue.TOPIC).partitions(6).replicas(1).build();
    }

    @Bean
    NewTopic deadLetters() {
        return TopicBuilder.name(PaymentQueue.TOPIC + ".DLT").partitions(6).replicas(1).build();
    }

    @Bean
    DefaultErrorHandler paymentErrors(KafkaTemplate<String, String> kafka) {
        var recover = new DeadLetterPublishingRecoverer(kafka);
        recover.setFailIfSendResultIsError(true);
        // Settlement already retries lock collisions. Never skip a failed record without a confirmed DLT write.
        return new DefaultErrorHandler(recover, new FixedBackOff(0, 0));
    }

    @KafkaListener(id = "settler", topics = PaymentQueue.TOPIC, groupId = "meshledger-settlement")
    void consume(ConsumerRecord<String, String> record) throws Exception {
        bridge.consume(record.key(), json.readValue(record.value(), PaymentQueue.Delivery.class));
    }
}
