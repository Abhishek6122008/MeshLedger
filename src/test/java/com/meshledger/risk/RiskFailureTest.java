package com.meshledger.risk;

import com.meshledger.model.MeshPacket;
import com.meshledger.model.PaymentInstruction;
import com.meshledger.crypto.HybridCryptoService;
import com.meshledger.crypto.ServerKeyHolder;
import com.meshledger.service.BridgeIngestionService;
import com.meshledger.service.Outcome;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

import java.math.BigDecimal;
import java.time.Clock;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** A broken risk check must not change what happens to the money. */
@SpringBootTest
class RiskFailureTest {

    @TestConfiguration
    static class Broken {
        @Bean @Primary RiskCounters brokenCounters() {
            return event -> { throw new IllegalStateException("counters are down"); };
        }
    }

    @Autowired private BridgeIngestionService bridge;
    @Autowired private HybridCryptoService crypto;
    @Autowired private ServerKeyHolder serverKey;
    @Autowired private Clock clock;

    @Test
    void thePaymentStillSettles() throws Exception {
        PaymentInstruction p = new PaymentInstruction("alice@demo", "bob@demo", new BigDecimal("5.00"), "pin",
                UUID.randomUUID().toString(), clock.millis());
        MeshPacket packet = new MeshPacket();
        packet.setPacketId(UUID.randomUUID().toString());
        packet.setCiphertext(crypto.encrypt(p, serverKey.getPublicKey()));
        assertEquals(Outcome.SETTLED, bridge.ingest(packet, "bridge-f", 1).outcome());
    }
}
