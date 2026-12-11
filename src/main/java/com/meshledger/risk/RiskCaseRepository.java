package com.meshledger.risk;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface RiskCaseRepository extends JpaRepository<RiskCase, Long> {

    /** Keyset paging (the Fineract habit): the next cases after {@code afterId}, oldest first. */
    List<RiskCase> findByIdGreaterThanOrderByIdAsc(long afterId, Limit limit);

    List<RiskCase> findBySenderVpa(String senderVpa);

    /** Everyone who sent a payment that has an open case: the Day 26 blocklist. */
    @org.springframework.data.jpa.repository.Query("select distinct c.senderVpa from RiskCase c where c.status = :status order by c.senderVpa")
    List<String> senders(@org.springframework.data.repository.query.Param("status") RiskCase.Status status);
}
