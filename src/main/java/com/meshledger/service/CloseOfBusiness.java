package com.meshledger.service;

import com.meshledger.model.Hold;
import com.meshledger.model.HoldRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.List;

/**
 * The nightly close of business (Fineract lesson 10), run by the business
 * clock, not the wall clock, so a test can run "tonight" by moving the clock.
 *
 *   1. Release holds whose time ran out, so their money is spendable online
 *      again. A payment signed while one was valid can still arrive and settle
 *      afterwards, from the balance, if the money is still there.
 *   2. Check the books balance, and log loudly if they don't.
 *
 * A single scheduled method, not Fineract's Spring Batch: there are no
 * millions of loans to partition here.
 */
@Service
public class CloseOfBusiness {

    private static final Logger log = LoggerFactory.getLogger(CloseOfBusiness.class);

    @Autowired private HoldRepository holds;
    @Autowired private BooksCheck books;
    @Autowired private Clock clock;

    public record Report(int holdsReleased, BooksCheck.Result books) {}

    @Scheduled(cron = "${upi.mesh.cob-cron:0 30 0 * * *}", zone = "${upi.mesh.cob-zone:Asia/Kolkata}")
    public void nightly() {
        run();
    }

    @Transactional
    public Report run() {
        Instant now = Instant.now(clock);
        List<Hold> expired = holds.findByStatusAndValidUntilBefore(Hold.Status.ACTIVE, now);
        for (Hold h : expired) h.release();
        holds.flush();
        BooksCheck.Result result = books.run();
        if (result.balanced()) {
            log.info("Close of business: released {} expired holds; books balance", expired.size());
        } else {
            log.error("Close of business: released {} expired holds; BOOKS DON'T BALANCE: {}",
                    expired.size(), result.problems());
        }
        return new Report(expired.size(), result);
    }
}
