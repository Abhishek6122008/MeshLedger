package com.meshledger.service;

import com.meshledger.idempotency.IdempotencyStore;
import com.meshledger.model.Transaction;
import com.meshledger.model.TransactionRepository;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.OffsetSpec;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.Sort;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;

import java.math.BigDecimal;
import java.security.KeyPairGenerator;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:kafka")
@ActiveProfiles("kafka")
@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext
class KafkaSettlementTest {
    @Container
    static final KafkaContainer kafka = new KafkaContainer("apache/kafka:4.4.0");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry properties) throws Exception {
        var rsa = KeyPairGenerator.getInstance("RSA");
        rsa.initialize(2048);
        String key = Base64.getEncoder().encodeToString(rsa.generateKeyPair().getPrivate().getEncoded());
        properties.add("upi.mesh.server-key", () -> key);
        properties.add("spring.kafka.bootstrap-servers", kafka::getBootstrapServers);
    }

    @Autowired DemoService demo;
    @Autowired BridgeIngestionService bridge;
    @Autowired TransactionRepository ledger;
    @Autowired BooksCheck books;
    @Autowired IdempotencyStore claims;
    @Autowired KafkaTemplate<String, String> producer;
    @Autowired KafkaListenerEndpointRegistry listeners;

    @Test
    void poisonThenOrderedPaymentsThenReplayAfterDatabaseCommit() throws Exception {
        String sender = "alice@demo";
        var poison = producer.send(PaymentQueue.TOPIC, sender, "broken").get(20, TimeUnit.SECONDS).getRecordMetadata();
        var partition = new TopicPartition(PaymentQueue.TOPIC, poison.partition());
        var dlt = new TopicPartition(PaymentQueue.TOPIC + ".DLT", poison.partition());
        var hashes = new ArrayList<String>();
        var first = demo.createPacket(sender, "bob@demo", BigDecimal.ONE, "1234", 5);
        for (int i = 0; i < 100; i++) {
            var packet = i == 0 ? first : demo.createPacket(sender, "bob@demo", BigDecimal.ONE, "1234", 5);
            var reply = bridge.ingest(packet, "bridge", 1);
            assertEquals(Outcome.ACCEPTED, reply.outcome());
            assertNull(reply.transactionId());
            hashes.add(reply.packetHash());
        }
        await().atMost(Duration.ofSeconds(45)).until(() -> ledger.count() == 100);
        var rows = ledger.findAll(Sort.by("id"));
        assertEquals(hashes, rows.stream().map(Transaction::getPacketHash).toList());
        assertTrue(rows.stream().allMatch(t -> t.getStatus() == Transaction.Status.SETTLED));

        // Reconstruct the crash boundary: DB committed, answer lost and offset still at the first payment.
        var listener = listeners.getListenerContainer("settler");
        listener.stop();
        try (Admin admin = Admin.create(Map.of("bootstrap.servers", kafka.getBootstrapServers()))) {
            assertEquals(1, admin.listOffsets(Map.of(dlt, OffsetSpec.latest())).all().get().get(dlt).offset());
            claims.clear();
            String group = "meshledger-settlement";
            admin.alterConsumerGroupOffsets(group, Map.of(partition, new OffsetAndMetadata(poison.offset() + 1)))
                    .all().get(20, TimeUnit.SECONDS);
            listener.start();
            await().atMost(Duration.ofSeconds(45)).until(() -> admin.listConsumerGroupOffsets(group)
                    .partitionsToOffsetAndMetadata().get().get(partition).offset() == poison.offset() + 101);
        }
        var duplicate = bridge.ingest(first, "retry", 1);
        assertEquals(Outcome.SETTLED, duplicate.original());
        assertEquals(rows.get(0).getId(), duplicate.transactionId());
        assertEquals(100, ledger.count());
        assertTrue(books.run().balanced());
    }
}
