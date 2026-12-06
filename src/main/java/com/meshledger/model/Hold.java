package com.meshledger.model;

import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Money reserved for one device's offline spending (Fineract lesson 8). A hold
 * doesn't change the account's balance; it changes what can be spent online:
 * withdrawable = balance − what active holds have left. Offline payments signed
 * against the hold settle from it, so the money a receiver was promised is
 * still there when the packet finally arrives.
 *
 * Unlike Fineract's running "on hold" total, each hold is its own row: one
 * device's promise, numbered (seq), with its own expiry and how much of it has
 * been used.
 */
@Entity
@Table(name = "holds")
public class Hold {

    public enum Status {
        /** Payments signed while it was valid can settle from it. */
        ACTIVE,
        /** Replaced by the device's next sync, or expired: what was left went back to the account. */
        RELEASED
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 64)
    private String deviceId;

    @Column(nullable = false)
    private String accountVpa;

    @Column(nullable = false)
    private long seq;

    @Column(nullable = false, precision = 19, scale = 2)
    private BigDecimal amount;

    @Column(nullable = false, precision = 19, scale = 2)
    private BigDecimal used = BigDecimal.ZERO;

    @Column(nullable = false)
    private Instant placedAt;

    @Column(nullable = false)
    private Instant validUntil;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 8)
    private Status status = Status.ACTIVE;

    @Version
    private Long version;

    protected Hold() {}

    public Hold(String deviceId, String accountVpa, long seq, BigDecimal amount, Instant placedAt, Instant validUntil) {
        this.deviceId = deviceId;
        this.accountVpa = accountVpa;
        this.seq = seq;
        this.amount = amount;
        this.placedAt = placedAt;
        this.validUntil = validUntil;
    }

    public BigDecimal remaining() { return amount.subtract(used); }

    public void use(BigDecimal spent) { used = used.add(spent); }

    public void release() { status = Status.RELEASED; }

    public Long getId() { return id; }
    public String getDeviceId() { return deviceId; }
    public String getAccountVpa() { return accountVpa; }
    public long getSeq() { return seq; }
    public BigDecimal getAmount() { return amount; }
    public BigDecimal getUsed() { return used; }
    public Instant getPlacedAt() { return placedAt; }
    public Instant getValidUntil() { return validUntil; }
    public Status getStatus() { return status; }
}
