package com.meshledger.risk;

import org.springframework.data.domain.Limit;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** The case queue, read-only: what the Day 25 investigator and a person reviewing cases read. */
@RestController
@RequestMapping("/api/risk")
public class RiskController {

    static final int MAX_PAGE = 500;

    private final RiskCaseRepository cases;
    private final RiskService risk;

    public RiskController(RiskCaseRepository cases, RiskService risk) {
        this.cases = cases;
        this.risk = risk;
    }

    /**
     * Cases after {@code after}, oldest first, at most {@code limit} (500 at most). Pass the answer's {@code next} as
     * {@code after} for the following page; it is null on the last one. Keyset paging, so a page costs the same however
     * many cases there are, and cases opened while paging are not skipped.
     */
    public record Page(List<RiskCase> cases, Long next) {}

    @GetMapping("/cases")
    public Page cases(@RequestParam(defaultValue = "0") long after, @RequestParam(defaultValue = "50") int limit) {
        int size = Math.max(1, Math.min(limit, MAX_PAGE));
        List<RiskCase> page = cases.findByIdGreaterThanOrderByIdAsc(after, Limit.of(size));
        return new Page(page, page.size() < size ? null : page.get(page.size() - 1).getId());
    }

    /** Payments looked at and scored, cases opened, and the average time the check took per payment. */
    @GetMapping("/stats")
    public RiskService.Stats stats() {
        return risk.stats();
    }
}
