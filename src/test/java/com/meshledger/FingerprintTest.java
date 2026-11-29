package com.meshledger;

import com.meshledger.model.AccountRepository;
import com.meshledger.model.MeshPacket;
import com.meshledger.service.BridgeIngestionService;
import com.meshledger.service.BridgeIngestionService.IngestResult;
import com.meshledger.service.DemoService;
import com.meshledger.service.Outcome;
import com.meshledger.service.Reason;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.math.BigDecimal;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

/** Day 0 bug 1: the same payment, spelled a second way in Base64, settled twice. */
@SpringBootTest
class FingerprintTest {

    @Autowired private DemoService demo;
    @Autowired private BridgeIngestionService bridge;
    @Autowired private AccountRepository accounts;

    private BigDecimal balance(String vpa) {
        return accounts.findById(vpa).orElseThrow().getBalance();
    }

    private record Padded(MeshPacket packet, BigDecimal amount) {}

    // A packet whose Base64 ends in padding, so its last data character has unused low bits (as in the Day 0 probe).
    // The JSON inside grows by a byte per digit of the amount, so one of three lengths in a row needs padding.
    private Padded paddedPacket() throws Exception {
        for (String amount : new String[] {"1.00", "10.00", "100.00"}) {
            MeshPacket packet = demo.createPacket("alice@demo", "bob@demo", new BigDecimal(amount), "1234", 3);
            if (packet.getCiphertext().endsWith("=")) return new Padded(packet, new BigDecimal(amount));
        }
        throw new AssertionError("no amount gave a padded ciphertext");
    }

    private static MeshPacket withCiphertext(MeshPacket packet, String ciphertext) {
        MeshPacket copy = new MeshPacket();
        copy.setPacketId(packet.getPacketId());
        copy.setTtl(packet.getTtl());
        copy.setCreatedAt(packet.getCreatedAt());
        copy.setCiphertext(ciphertext);
        return copy;
    }

    @Test
    void aReSpelledCopyIsRefusedAndMoneyMovesOnce() throws Exception {
        Padded padded = paddedPacket();
        MeshPacket packet = padded.packet();
        String canonical = packet.getCiphertext();
        char[] chars = canonical.toCharArray();
        chars[canonical.indexOf('=') - 1]++; // flips only the unused padding bits
        String bumped = new String(chars);
        String unpadded = canonical.replace("=", "");
        // Both decode to the very same bytes, which is what fooled v1.
        assertArrayEquals(Base64.getDecoder().decode(canonical), Base64.getDecoder().decode(bumped));
        assertArrayEquals(Base64.getDecoder().decode(canonical), Base64.getDecoder().decode(unpadded));

        BigDecimal alice = balance("alice@demo");
        IngestResult first = bridge.ingest(packet, "bridge-a", 2);
        IngestResult second = bridge.ingest(withCiphertext(packet, bumped), "bridge-b", 2);
        IngestResult third = bridge.ingest(withCiphertext(packet, unpadded), "bridge-c", 2);

        assertEquals(Outcome.SETTLED, first.outcome());
        assertEquals(Outcome.INVALID, second.outcome());
        assertEquals(Reason.BAD_ENCODING, second.reason());
        assertEquals(Outcome.INVALID, third.outcome());
        assertEquals(Reason.BAD_ENCODING, third.reason());
        assertEquals(0, alice.subtract(padded.amount()).compareTo(balance("alice@demo")), "moved exactly once");
    }

    @Test
    void textThatIsNotBase64IsBadEncoding() throws Exception {
        MeshPacket packet = demo.createPacket("alice@demo", "bob@demo", new BigDecimal("1.00"), "1234", 3);
        IngestResult r = bridge.ingest(withCiphertext(packet, "not base64!"), "bridge-a", 1);
        assertEquals(Outcome.INVALID, r.outcome());
        assertEquals(Reason.BAD_ENCODING, r.reason());
    }
}
