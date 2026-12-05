package com.meshledger.service;

import com.meshledger.crypto.DeviceKeys;
import com.meshledger.crypto.SpendTag;
import com.meshledger.model.MeshPacket;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.security.KeyPair;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The roadmap's Day 20 proof. Alice has 100 held and pays Bob 80 and Carol 80, tagging both as her first spend. In one
 * basement the two payments meet and every phone flags her. In two basements that never touch, nobody can.
 */
class DoubleSpendInTheMeshTest {

    private final KeyPair alice = DeviceKeys.generate();
    private final String pseudonym = SpendTag.pseudonymOf(DeviceKeys.encode(alice.getPublic()));

    private MeshPacket packet(String id, String amount, String cumulative) {
        MeshPacket p = new MeshPacket();
        p.setPacketId(id);
        p.setTtl(5);
        p.setCiphertext("sealed-" + id); // relays never open it; the tag is all they read
        p.setSpendTag(SpendTag.sign(alice, 1, new BigDecimal(amount), new BigDecimal(cumulative), id));
        return p;
    }

    @Test
    void inOneBasementEveryPhoneFlagsTheDoubleSpender() {
        MeshSimulatorService mesh = new MeshSimulatorService(6, 1);
        mesh.inject("phone-stranger1", packet("packet-to-bob", "80.00", "80.00"));
        mesh.inject("phone-stranger2", packet("packet-to-carol", "80.00", "80.00"));
        mesh.gossipOnce();
        for (VirtualDevice phone : mesh.getDevices()) {
            assertTrue(phone.spendTags().flagged(pseudonym), phone.getDeviceId() + " should have caught it");
        }
    }

    @Test
    void anHonestSenderIsNotFlagged() {
        MeshSimulatorService mesh = new MeshSimulatorService(6, 1);
        mesh.inject("phone-stranger1", packet("packet-to-bob", "30.00", "30.00"));
        mesh.inject("phone-stranger2", packet("packet-to-carol", "50.00", "80.00"));
        mesh.gossipOnce();
        for (VirtualDevice phone : mesh.getDevices()) assertFalse(phone.spendTags().flagged(pseudonym));
    }

    // The limit, stated plainly: tags only help where the conflicting payments meet.
    @Test
    void acrossTwoBasementsThatNeverTouchNobodyCanTell() {
        MeshSimulatorService basementA = new MeshSimulatorService(5, 1), basementB = new MeshSimulatorService(5, 1);
        basementA.inject("phone-stranger1", packet("packet-to-bob", "80.00", "80.00"));
        basementB.inject("phone-stranger1", packet("packet-to-carol", "80.00", "80.00"));
        basementA.gossipOnce();
        basementB.gossipOnce();
        for (VirtualDevice phone : basementA.getDevices()) assertFalse(phone.spendTags().flagged(pseudonym));
        for (VirtualDevice phone : basementB.getDevices()) assertFalse(phone.spendTags().flagged(pseudonym));
    }

    @Test
    void aForgedTagCantFrameAnHonestSender() {
        MeshSimulatorService mesh = new MeshSimulatorService(5, 1);
        mesh.inject("phone-stranger1", packet("packet-to-bob", "80.00", "80.00"));
        MeshPacket forged = packet("packet-framed", "80.00", "80.00");
        SpendTag t = forged.getSpendTag();
        forged.setSpendTag(new SpendTag(t.devicePublicKey(), 1, t.amount(), t.cumulative(), "packet-framed",
                DeviceKeys.sign(DeviceKeys.generate().getPrivate(), t.signedText())));
        mesh.inject("phone-stranger2", forged);
        mesh.gossipOnce();
        for (VirtualDevice phone : mesh.getDevices()) assertFalse(phone.spendTags().flagged(pseudonym));
    }
}
