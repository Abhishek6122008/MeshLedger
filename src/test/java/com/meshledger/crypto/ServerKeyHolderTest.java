package com.meshledger.crypto;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.util.Base64;

import com.meshledger.model.PaymentInstruction;

import static org.junit.jupiter.api.Assertions.*;

/** Two replicas given the same key can open each other's packets; two left to make their own can't. */
class ServerKeyHolderTest {

    private static String pkcs8(KeyPair pair) {
        return Base64.getEncoder().encodeToString(pair.getPrivate().getEncoded());
    }

    private static ServerKeyHolder holder(String key, String file) throws Exception {
        ServerKeyHolder h = new ServerKeyHolder();
        ReflectionTestUtils.setField(h, "keyBase64", key);
        ReflectionTestUtils.setField(h, "keyFile", file);
        h.init();
        return h;
    }

    private static HybridCryptoService crypto(ServerKeyHolder key) {
        HybridCryptoService c = new HybridCryptoService();
        ReflectionTestUtils.setField(c, "serverKey", key);
        return c;
    }

    private static PaymentInstruction payment() {
        return new PaymentInstruction("alice@demo", "bob@demo", new BigDecimal("1.00"), "pin", "n-1",
                System.currentTimeMillis());
    }

    @Test
    void replicasWithTheSameKeyOpenEachOthersPackets() throws Exception {
        KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
        gen.initialize(2048);
        KeyPair pair = gen.generateKeyPair();
        Path pem = Files.createTempFile("server-key", ".pem");
        Files.writeString(pem, "-----BEGIN PRIVATE KEY-----\n"
                + Base64.getMimeEncoder().encodeToString(pair.getPrivate().getEncoded())
                + "\n-----END PRIVATE KEY-----\n");

        ServerKeyHolder a = holder(pkcs8(pair), "");
        ServerKeyHolder b = holder("", pem.toString());
        assertEquals(a.getPublicKeyBase64(), b.getPublicKeyBase64());
        assertEquals(Base64.getEncoder().encodeToString(pair.getPublic().getEncoded()), a.getPublicKeyBase64());

        String sealedForA = crypto(a).encrypt(payment(), a.getPublicKey());
        assertEquals("n-1", crypto(b).decrypt(sealedForA).getNonce());
    }

    @Test
    void replicasThatMakeTheirOwnKeysCannot() throws Exception {
        ServerKeyHolder a = holder("", "");
        ServerKeyHolder b = holder("", "");
        String sealedForA = crypto(a).encrypt(payment(), a.getPublicKey());
        assertThrows(Exception.class, () -> crypto(b).decrypt(sealedForA));
    }
}
