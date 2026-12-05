package com.meshledger.idempotency;

import com.meshledger.service.Outcome;
import com.meshledger.service.Reason;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ClaimRecordTest {

    @Test
    void recordsSurviveTheirTextForm() {
        for (ClaimRecord r : new ClaimRecord[] {
                ClaimRecord.IN_PROGRESS,
                ClaimRecord.done(Outcome.SETTLED, null, 42L),
                ClaimRecord.done(Outcome.REJECTED, Reason.INSUFFICIENT_FUNDS, 7L),
                ClaimRecord.done(Outcome.INVALID, Reason.UNKNOWN_ACCOUNT, null)}) {
            assertEquals(r, ClaimRecord.decode(r.encode()));
        }
        assertEquals("DONE SETTLED - 42", ClaimRecord.done(Outcome.SETTLED, null, 42L).encode());
    }
}
