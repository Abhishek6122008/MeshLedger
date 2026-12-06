package com.meshledger.model;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

import java.math.BigDecimal;
import java.util.List;

/** Append-only: lines can be added and read, never updated or deleted. */
public interface JournalRepository extends Repository<JournalEntry, Long> {

    JournalEntry save(JournalEntry entry);

    List<JournalEntry> findByTransactionId(Long transactionId);

    long count();

    @Query("select coalesce(sum(j.amount), 0) from JournalEntry j where j.direction = ?1")
    BigDecimal total(JournalEntry.Direction direction);

    @Query("select coalesce(sum(case when j.direction = 'CREDIT' then j.amount else -j.amount end), 0)"
            + " from JournalEntry j where j.accountVpa = ?1")
    BigDecimal net(String accountVpa);
}
