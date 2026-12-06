package com.meshledger.service;

import com.meshledger.crypto.Allowance;
import com.meshledger.crypto.DeviceKeys;
import com.meshledger.crypto.ServerKeyHolder;
import com.meshledger.model.Account;
import com.meshledger.model.AccountRepository;
import com.meshledger.model.Device;
import com.meshledger.model.DeviceRepository;
import com.meshledger.model.Hold;
import com.meshledger.model.HoldRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * Sync: a device online for a moment asks for an offline allowance. The
 * server releases what the device's previous hold had left, places a new hold
 * (capped at what the account can spend), and returns a signed snapshot of it.
 */
@Service
public class AllowanceService {

    @Autowired private DeviceRepository devices;
    @Autowired private AccountRepository accounts;
    @Autowired private HoldRepository holds;
    @Autowired private ServerKeyHolder serverKey;
    @Autowired private Clock clock;

    @Value("${upi.mesh.allowance-valid-hours:24}")
    private long validHours;

    /** A sync request must be signed within this long of reaching the server. */
    static final Duration SYNC_REQUEST_WINDOW = Duration.ofMinutes(5);

    public record Synced(Allowance snapshot, String signature) {}

    @Transactional
    public Synced sync(String deviceId, BigDecimal requested, long requestedAtMillis, String deviceSignature) {
        Device device = devices.findById(deviceId).orElseThrow(() -> new IllegalArgumentException("unknown device"));
        if (!DeviceKeys.verify(DeviceKeys.decode(device.getPublicKey()),
                Allowance.syncRequest(deviceId, requested, requestedAtMillis), deviceSignature)) {
            throw new IllegalArgumentException("sync request not signed by this device");
        }
        Instant now = Instant.now(clock);
        if (Duration.between(Instant.ofEpochMilli(requestedAtMillis), now).abs().compareTo(SYNC_REQUEST_WINDOW) > 0) {
            throw new IllegalArgumentException("sync request too old or from the future");
        }
        if (requested.signum() <= 0 || requested.stripTrailingZeros().scale() > 2) {
            throw new IllegalArgumentException("allowance must be a positive amount with at most 2 decimal places");
        }

        // Lock the account, as settlement does, so a payment can't spend the money between our check and the hold.
        Account account = accounts.lockInOrder(List.of(device.getAccountVpa())).get(0);
        for (Hold previous : holds.findByDeviceIdAndStatus(deviceId, Hold.Status.ACTIVE)) previous.release();
        holds.flush();
        BigDecimal withdrawable = account.getBalance().subtract(holds.reserved(account.getVpa()));
        BigDecimal amount = requested.min(withdrawable).max(BigDecimal.ZERO).setScale(2);
        if (amount.signum() == 0) throw new IllegalArgumentException("nothing left to hold");

        long seq = holds.findFirstByDeviceIdOrderBySeqDesc(deviceId).map(Hold::getSeq).orElse(0L) + 1;
        Instant validUntil = now.plus(Duration.ofHours(validHours));
        holds.save(new Hold(deviceId, account.getVpa(), seq, amount, now, validUntil));

        Allowance snapshot = new Allowance(deviceId, account.getVpa(), device.getPublicKey(), amount, seq,
                validUntil.toEpochMilli());
        return new Synced(snapshot, snapshot.sign(serverKey.getPrivateKey()));
    }
}
