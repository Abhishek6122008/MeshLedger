package com.meshledger;

import com.meshledger.crypto.*;
import com.meshledger.idempotency.InMemoryIdempotencyStore;
import com.meshledger.model.MeshPacket;
import com.meshledger.service.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;

/** Session-local model. No repositories, shared claims or settlement APIs. */
final class Playground {
    record Entry(String id, String account, int debit, int credit) {}
    record View(String event, String id, String stage, Map<String,Integer> devices,
                int alice, int bob, List<Entry> journal, boolean balanced) {}

    private final DemoService demo;
    private final HybridCryptoService crypto;
    private final MeshSimulatorService mesh = new MeshSimulatorService(4, 1);
    private final InMemoryIdempotencyStore claims = new InMemoryIdempotencyStore(Clock.systemUTC());
    private final List<Entry> journal = new ArrayList<>();
    private MeshPacket packet;
    private int alice = 1000;
    private int bob = 0;
    private String stage = "Ready";

    Playground(DemoService demo, HybridCryptoService crypto) {
        this.demo = demo;
        this.crypto = crypto;
    }

    static boolean valid(String action) {
        return action.matches("PAY ([1-9][0-9]?|1[0-9]{2}|2[0-4][0-9]|250)|GOSSIP|SYNC|REPLAY|ATTACK");
    }

    View run(String action) throws Exception {
        String event = perform(action);
        int debit = journal.stream().mapToInt(Entry::debit).sum();
        int credit = journal.stream().mapToInt(Entry::credit).sum();
        return new View(event, packet == null ? "" : packet.getPacketId(), stage, mesh.snapshotMap(),
                alice, bob, List.copyOf(journal), debit == credit && alice == 1000 - debit && bob == credit);
    }

    private String perform(String action) throws Exception {
        if (action.equals("ATTACK")) return attack();
        if (action.startsWith("PAY ")) {
            if (stage.equals("Offline") || stage.equals("Relayed")) return "Sync the pending packet first";
            int amount = Integer.parseInt(action.substring(4));
            if (amount > alice || journal.size() >= 40) return "Balance or 20-payment limit reached";
            packet = demo.createPacket("alice@demo", "bob@demo", BigDecimal.valueOf(amount), "1234", 5);
            mesh.resetMesh();
            mesh.inject("phone-alice", packet);
            stage = "Offline";
            return "Sealed ₹" + amount + " on Alice · no debit yet";
        }
        if (packet == null) return "Create a packet first";
        if (action.equals("GOSSIP") && stage.equals("Offline")) {
            int transfers = mesh.gossipOnce().transfers();
            stage = "Relayed";
            return transfers + " copies forwarded · bridge ready";
        }
        if (!(action.equals("SYNC") && stage.equals("Relayed")
                || action.equals("REPLAY") && stage.equals("Posted"))) return "Action unavailable in " + stage;
        var upload = mesh.collectBridgeUploads().get(0).packet();
        byte[] bytes = crypto.decodeCanonical(upload.getCiphertext());
        String hash = crypto.fingerprint(bytes);
        var lease = Duration.ofHours(1);
        if (!claims.claim(hash, lease).first()) return "DUPLICATE · fingerprint already claimed · no new entries";
        int amount;
        try {
            amount = crypto.decrypt(bytes).getAmount().intValueExact();
        } catch (Exception error) {
            claims.release(hash);
            throw error;
        }
        alice -= amount;
        bob += amount;
        journal.add(new Entry(upload.getPacketId(), "Alice", amount, 0));
        journal.add(new Entry(upload.getPacketId(), "Bob", 0, amount));
        claims.complete(hash, Outcome.SETTLED, null, (long) journal.size() / 2, lease);
        stage = "Posted";
        return "FIRST · posted ₹" + amount + " once";
    }

    private String attack() {
        var device = DeviceKeys.generate();
        var amount = BigDecimal.valueOf(80);
        var a = SpendTag.sign(device, 1, amount, amount, "to-bob");
        var b = SpendTag.sign(device, 1, amount, amount, "to-carol");
        var left = new SpendTagBook();
        var right = new SpendTagBook();
        left.see(a);
        right.see(b);
        int isolated = left.conflicts().size() + right.conflicts().size();
        left.see(b);
        return "₹100 hold · two signed ₹80 spends · isolated conflicts: " + isolated
                + " · after exchange: " + left.conflicts().size() + " · balances unchanged";
    }
}
