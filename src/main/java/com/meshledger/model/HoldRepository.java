package com.meshledger.model;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface HoldRepository extends JpaRepository<Hold, Long> {

    /** What the account's active holds still reserve: their amounts less what was used. */
    @Query("select coalesce(sum(h.amount - h.used), 0) from Hold h where h.accountVpa = ?1 and h.status = 'ACTIVE'")
    BigDecimal reserved(String accountVpa);

    Optional<Hold> findByDeviceIdAndSeq(String deviceId, long seq);

    Optional<Hold> findFirstByDeviceIdOrderBySeqDesc(String deviceId);

    List<Hold> findByDeviceIdAndStatus(String deviceId, Hold.Status status);

    List<Hold> findByStatusAndValidUntilBefore(Hold.Status status, Instant moment);
}
