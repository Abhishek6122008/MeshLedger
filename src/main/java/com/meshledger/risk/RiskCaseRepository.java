package com.meshledger.risk;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface RiskCaseRepository extends JpaRepository<RiskCase, Long> {

    /** Keyset paging (the Fineract habit): the next cases after {@code afterId}, oldest first. */
    List<RiskCase> findByIdGreaterThanOrderByIdAsc(long afterId, Limit limit);

    List<RiskCase> findBySenderVpa(String senderVpa);
}
