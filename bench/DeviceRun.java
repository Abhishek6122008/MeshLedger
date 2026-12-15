import com.meshledger.MeshLedgerApplication;
import com.meshledger.crypto.Allowance;
import com.meshledger.crypto.DeviceKeys;
import com.meshledger.crypto.HybridCryptoService;
import com.meshledger.crypto.ServerKeyHolder;
import com.meshledger.model.MeshPacket;
import com.meshledger.model.PaymentInstruction;
import com.meshledger.risk.RiskCaseRepository;
import com.meshledger.risk.RiskService;
import com.meshledger.service.AllowanceService;
import com.meshledger.service.BooksCheck;
import com.meshledger.service.BridgeIngestionService;
import com.meshledger.service.DeviceService;
import com.meshledger.service.Outcome;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;

import java.math.BigDecimal;
import java.security.KeyPair;
import java.util.Arrays;
import java.util.UUID;

/** Local H2 experiment. Device work stays outside the timer. Only the demo opens a loopback HTTP port. */
public class DeviceRun {
    private final ConfigurableApplicationContext app;
    private final BridgeIngestionService bridge;

    DeviceRun(ConfigurableApplicationContext app) {
        this.app = app;
        bridge = app.getBean(BridgeIngestionService.class);
    }

    private class Phone {
        final String owner;
        final String device = UUID.randomUUID().toString();
        final KeyPair keys = DeviceKeys.generate();
        final long seq;

        Phone(String owner) {
            this.owner = owner;
            app.getBean(DeviceService.class).register(device, owner, DeviceKeys.encode(keys.getPublic()));
            long now = System.currentTimeMillis();
            var amount = new BigDecimal("100.00");
            String signed = DeviceKeys.sign(keys.getPrivate(), Allowance.syncRequest(device, amount, now));
            seq = app.getBean(AllowanceService.class).sync(device, amount, now, signed).snapshot().seq();
        }

        long pay(String receiver, String amount) throws Exception {
            var p = new PaymentInstruction(owner, receiver, new BigDecimal(amount), "demo",
                    UUID.randomUUID().toString(), System.currentTimeMillis());
            p.setDeviceId(device);
            p.setHoldSeq(seq);
            p.setDeviceSignature(DeviceKeys.sign(keys.getPrivate(), p.signedText()));
            var packet = new MeshPacket();
            packet.setPacketId(UUID.randomUUID().toString());
            packet.setCiphertext(app.getBean(HybridCryptoService.class).encrypt(p,
                    app.getBean(ServerKeyHolder.class).getPublicKey()));
            long start = System.nanoTime();
            var answer = bridge.ingest(packet, "device-run", 1);
            long elapsed = System.nanoTime() - start;
            if (answer.outcome() != Outcome.SETTLED) throw new IllegalStateException(answer.toString());
            return elapsed;
        }
    }

    void ring() throws Exception {
        String[] accounts = {"alice@demo", "bob@demo", "carol@demo", "dave@demo"};
        for (int i = 0; i < accounts.length; i++) {
            var phone = new Phone(accounts[i]);
            String next = accounts[(i + 1) % accounts.length];
            // Give the first sender velocity. The other three transfers close the cycle.
            if (i == 0) for (int n = 0; n < 8; n++) phone.pay(next, "0.10");
            phone.pay(next, "98.00");
        }
        var cases = app.getBean(RiskCaseRepository.class).findBySenderVpa(accounts[0]);
        if (cases.isEmpty()) throw new IllegalStateException("No alert");
        System.out.println("Investigate case " + cases.get(0).getId());
    }

    void measure(String mode) throws Exception {
        var phone = new Phone("carol@demo");
        RiskService risk = app.getBean(RiskService.class);
        for (int n = 0; n < 200; n++) phone.pay("bob@demo", "0.10");
        var before = risk.stats();
        long[] samples = new long[500];
        for (int i = 0; i < samples.length; i++) samples[i] = phone.pay("bob@demo", "0.10");
        var after = risk.stats();
        long scored = after.scored() - before.scored();
        if (scored != (mode.equals("off") ? 0 : samples.length)) throw new IllegalStateException("scored " + scored);
        double micros = after.averageMicros() * after.observed() - before.averageMicros() * before.observed();
        Arrays.sort(samples);
        System.out.printf(java.util.Locale.ROOT, "RESULT %s scored=%d p50_ms=%.3f p99_ms=%.3f mean_risk_us=%.3f%n",
                mode, scored, (samples[249] + samples[250]) / 2e6, samples[494] / 1e6, micros / samples.length);
    }

    public static void main(String[] args) throws Exception {
        String mode = args[0];
        boolean ring = mode.equals("ring");
        try (var app = SpringApplication.run(MeshLedgerApplication.class,
                "--spring.profiles.active=device-run", "--spring.datasource.url=jdbc:h2:mem:device",
                "--server.address=127.0.0.1", "--server.port=" + (ring ? 8080 : 0),
                "--upi.mesh.idempotency.store=memory", "--upi.mesh.risk.enabled=" + !mode.equals("off"),
                "--upi.mesh.risk.counters=" + (mode.equals("gratis") ? "gratis" : "memory"),
                "--logging.level.root=WARN")) {
            DeviceRun run = new DeviceRun(app);
            if (ring) run.ring();
            else run.measure(mode);
            if (!app.getBean(BooksCheck.class).run().balanced()) throw new IllegalStateException("Unbalanced");
            if (ring) Thread.currentThread().join();
        }
    }
}
