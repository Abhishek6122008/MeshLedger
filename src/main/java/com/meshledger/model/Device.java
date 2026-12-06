package com.meshledger.model;

import jakarta.persistence.*;

import java.time.Instant;

/**
 * A phone allowed to pay offline from one account. It holds an Ed25519 key
 * pair; the server keeps the public half, so it (and any receiver that has the
 * device's signed snapshot) can check that a payment really came from it.
 */
@Entity
@Table(name = "devices")
public class Device {

    @Id
    @Column(length = 64)
    private String deviceId;

    @Column(nullable = false)
    private String accountVpa;

    /** X.509 (SubjectPublicKeyInfo) encoding of the Ed25519 public key, in Base64. */
    @Column(nullable = false)
    private String publicKey;

    @Column(nullable = false)
    private Instant registeredAt;

    protected Device() {}

    public Device(String deviceId, String accountVpa, String publicKey, Instant registeredAt) {
        this.deviceId = deviceId;
        this.accountVpa = accountVpa;
        this.publicKey = publicKey;
        this.registeredAt = registeredAt;
    }

    public String getDeviceId() { return deviceId; }
    public String getAccountVpa() { return accountVpa; }
    public String getPublicKey() { return publicKey; }
    public Instant getRegisteredAt() { return registeredAt; }
}
