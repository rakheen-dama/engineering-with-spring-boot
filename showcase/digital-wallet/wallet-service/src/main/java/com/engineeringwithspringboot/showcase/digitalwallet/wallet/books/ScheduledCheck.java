package com.engineeringwithspringboot.showcase.digitalwallet.wallet.books;

import com.engineeringwithspringboot.showcase.digitalwallet.wallet.support.DatabaseErrors;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.support.PollLog;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.support.Refused;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Checks the ledger without being asked. Whoever watches the log hears of a difference before anyone opens the Books. */
@Component
class ScheduledCheck {

    private static final Logger log = LoggerFactory.getLogger(ScheduledCheck.class);

    private final LedgerChecks checks;
    private final PollLog database = new PollLog(log, "ledger check");

    ScheduledCheck(LedgerChecks checks) {
        this.checks = checks;
    }

    @Scheduled(initialDelayString = "${wallet.ledger-check.first-after}", fixedRateString = "${wallet.ledger-check.interval}")
    void run() {
        database.poll(() -> {
            try {
                report(checks.run());
            } catch (Refused alreadyRunning) {
                log.debug("ledger check: another one is under way");
            } catch (DataAccessException e) {
                if (!DatabaseErrors.tooSlow(e)) {
                    throw e;
                }
                log.error("ledger check: not finished in time, so nobody knows whether the ledger adds up");
            }
        });
    }

    private static void report(LedgerCheck check) {
        if (check.addsUp()) {
            log.info("ledger check {}: {} movements add up", check.id(), check.movements());
        } else {
            log.error("ledger check {}: THE LEDGER DOESN'T ADD UP: {} movements out of balance {}, {} accounts differ {}, total {}",
                    check.id(), check.outOfBalance().count(), check.outOfBalance().ids(), check.differing().count(),
                    check.differing().ids(), check.total());
        }
    }
}
