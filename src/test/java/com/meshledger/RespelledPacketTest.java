package com.meshledger;

import com.meshledger.model.AccountRepository;
import com.meshledger.model.MeshPacket;
import com.meshledger.service.BridgeIngestionService;
import com.meshledger.service.DemoService;
import com.meshledger.service.Outcome;
import com.meshledger.service.Reason;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Day 0 hole: the fingerprint was the hash of the Base64 text, so a relay could
 * re-spell the same bytes, get a fresh fingerprint, and settle a payment twice.
 */
@SpringBootTest
class RespelledPacketTest {

    @Autowired private DemoService demo;
    @Autowired private BridgeIngestionService bridge;
    @Autowired private AccountRepository accounts;

    /** A packet whose Base64 ends in padding, so there is a second spelling of it. */
    private MeshPacket paddedPacket() throws Exception {
        for (int i = 0; i < 50; i++) {
            MeshPacket p = demo.createPacket("carol@demo", "dave@demo", new BigDecimal("10.00"), "1234", 5);
            if (p.getCiphertext().endsWith("=")) return p;
        }
        throw new AssertionError("no padded packet in 50 tries");
    }

    private static MeshPacket copy(MeshPacket p, String ciphertext) {
        MeshPacket c = new MeshPacket();
        c.setPacketId(p.getPacketId());
        c.setTtl(p.getTtl());
        c.setCreatedAt(p.getCreatedAt());
        c.setCiphertext(ciphertext);
        return c;
    }

    @Test
    void aPacketWithItsPaddingDroppedIsRefusedAndMoneyMovesOnce() throws Exception {
        BigDecimal before = accounts.findById("carol@demo").orElseThrow().getBalance();
        MeshPacket packet = paddedPacket();
        String unpadded = packet.getCiphertext().replaceAll("=+$", "");

        assertEquals(Outcome.SETTLED, bridge.ingest(packet, "bridge-a", 2).outcome());
        BridgeIngestionService.IngestResult second = bridge.ingest(copy(packet, unpadded), "bridge-b", 2);
        assertEquals(Outcome.INVALID, second.outcome());
        assertEquals(Reason.BAD_ENCODING, second.reason());

        BigDecimal after = accounts.findById("carol@demo").orElseThrow().getBalance();
        assertEquals(before.subtract(new BigDecimal("10.00")), after);
    }

    @Test
    void textThatIsNotBase64IsRefused() {
        MeshPacket junk = new MeshPacket();
        junk.setPacketId("id");
        junk.setCiphertext("not base64!");
        BridgeIngestionService.IngestResult r = bridge.ingest(junk, "bridge-a", 1);
        assertEquals(Outcome.INVALID, r.outcome());
        assertEquals(Reason.BAD_ENCODING, r.reason());
    }
}
