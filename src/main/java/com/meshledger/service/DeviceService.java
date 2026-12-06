package com.meshledger.service;

import com.meshledger.crypto.DeviceKeys;
import com.meshledger.model.AccountRepository;
import com.meshledger.model.Device;
import com.meshledger.model.DeviceRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;

/** The device registry: which phone pays from which account, with which key. */
@Service
public class DeviceService {

    @Autowired private DeviceRepository devices;
    @Autowired private AccountRepository accounts;
    @Autowired private Clock clock;

    /** Registers a phone's public key for an account. A device id is registered once; it can't be moved or rekeyed. */
    @Transactional
    public Device register(String deviceId, String accountVpa, String publicKey) {
        if (deviceId == null || deviceId.isBlank() || deviceId.length() > 64) {
            throw new IllegalArgumentException("device id must be 1 to 64 characters");
        }
        DeviceKeys.decode(publicKey); // refuses anything that isn't an Ed25519 key
        if (!accounts.existsById(accountVpa)) throw new IllegalArgumentException("unknown account " + accountVpa);
        if (devices.existsById(deviceId)) throw new IllegalArgumentException("device " + deviceId + " is already registered");
        return devices.save(new Device(deviceId, accountVpa, publicKey, Instant.now(clock)));
    }
}
