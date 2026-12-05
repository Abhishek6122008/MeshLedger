package com.meshledger.model;

import jakarta.persistence.*;
import org.hibernate.annotations.Immutable;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * One line of the double-entry journal (Fineract lesson 3). Every movement of
 * money is two lines of the same amount: a DEBIT on the account it leaves and
 * a CREDIT on the account it reaches. A balance is then never trusted on its
 * own: it must equal the account's credits minus its debits.
 *
 * Lines are never changed or deleted (lesson 4): the entity is immutable and
 * its repository has no delete. A mistake is undone by posting a reversal.
 */
@Entity
@Immutable
@Table(name = "journal_entries")
public class JournalEntry {

    public enum Direction { DEBIT, CREDIT }

    /** Where opening balances come from: the bank's own side of the books, not a customer account. */
    public static final String OPENING_EQUITY = "equity:opening";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // The ledger row this line belongs to; null for an opening balance.
    @Column(name = "transaction_id")
    private Long transactionId;

    @Column(nullable = false)
    private String accountVpa;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 6)
    private Direction direction;

    @Column(nullable = false, precision = 19, scale = 2)
    private BigDecimal amount;

    @Column(nullable = false)
    private Instant postedAt;

    protected JournalEntry() {}

    public JournalEntry(Long transactionId, String accountVpa, Direction direction, BigDecimal amount, Instant postedAt) {
        this.transactionId = transactionId;
        this.accountVpa = accountVpa;
        this.direction = direction;
        this.amount = amount;
        this.postedAt = postedAt;
    }

    public Long getId() { return id; }
    public Long getTransactionId() { return transactionId; }
    public String getAccountVpa() { return accountVpa; }
    public Direction getDirection() { return direction; }
    public BigDecimal getAmount() { return amount; }
    public Instant getPostedAt() { return postedAt; }
}
