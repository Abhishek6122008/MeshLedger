package com.meshledger.risk;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/**
 * A payment the risk model thought suspicious enough for a person to look at (Day 24): the case queue. A case never
 * changes what happened to the money; the payment was already settled or rejected when it opened. One per ledger row.
 */
@Entity
@Table(name = "risk_cases")
public class RiskCase {

    public enum Status { OPEN }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "transaction_id", nullable = false, unique = true)
    private Long transactionId;

    @Column(nullable = false)
    private String senderVpa;

    @Column(nullable = false)
    private String receiverVpa;

    @Column(nullable = false)
    private double score;

    // The features that pushed the score up most, comma-separated, biggest first.
    @Column(nullable = false)
    private String reasons;

    // Which model opened it, e.g. server-v1, so cases stay explainable after the model changes.
    @Column(nullable = false, length = 64)
    private String model;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 8)
    private Status status = Status.OPEN;

    @Column(nullable = false)
    private Instant openedAt;

    protected RiskCase() {}

    public RiskCase(Long transactionId, String senderVpa, String receiverVpa, double score, String reasons, String model,
                    Instant openedAt) {
        this.transactionId = transactionId;
        this.senderVpa = senderVpa;
        this.receiverVpa = receiverVpa;
        this.score = score;
        this.reasons = reasons;
        this.model = model;
        this.openedAt = openedAt;
    }

    public Long getId() { return id; }
    public Long getTransactionId() { return transactionId; }
    public String getSenderVpa() { return senderVpa; }
    public String getReceiverVpa() { return receiverVpa; }
    public double getScore() { return score; }
    public String getReasons() { return reasons; }
    public String getModel() { return model; }
    public Status getStatus() { return status; }
    public Instant getOpenedAt() { return openedAt; }
}
