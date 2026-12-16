package com.meshledger.model;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface TransactionRepository extends JpaRepository<Transaction, Long> {
    List<Transaction> findTop20ByOrderByIdDesc();
    java.util.Optional<Transaction> findByPacketHash(String packetHash);
    boolean existsByPacketHash(String packetHash);
    boolean existsBySenderVpaAndNonce(String senderVpa, String nonce);

    long countByStatus(Transaction.Status status);

    /** An account's payments, sent or received, after {@code afterId}, oldest first (keyset paging). */
    @org.springframework.data.jpa.repository.Query("select t from Transaction t where (t.senderVpa = :vpa or t.receiverVpa = :vpa)"
            + " and t.id > :afterId order by t.id")
    List<Transaction> activity(@org.springframework.data.repository.query.Param("vpa") String vpa,
                               @org.springframework.data.repository.query.Param("afterId") long afterId,
                               org.springframework.data.domain.Limit limit);

    /** Payments touching any of these accounts, signed in [from, to], in signing order. */
    @org.springframework.data.jpa.repository.Query("select t from Transaction t where (t.senderVpa in :people or t.receiverVpa in :people)"
            + " and t.signedAt between :from and :to order by t.signedAt, t.id")
    List<Transaction> around(@org.springframework.data.repository.query.Param("people") java.util.Collection<String> people,
                             @org.springframework.data.repository.query.Param("from") java.time.Instant from,
                             @org.springframework.data.repository.query.Param("to") java.time.Instant to,
                             org.springframework.data.domain.Limit limit);
}
