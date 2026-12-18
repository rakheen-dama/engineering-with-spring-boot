package com.engineeringwithspringboot.showcase.digitalwallet.outside.network;

import com.engineeringwithspringboot.showcase.digitalwallet.outside.support.PollLog;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Ends charges and payouts whose time has come, quiet or not, and also those that came due while nobody was here. */
@Component
class Settling {

    private static final Logger log = LoggerFactory.getLogger(Settling.class);

    private final Payments payments;
    private final PollLog polls = new PollLog(log, "settling");

    Settling(Payments payments) {
        this.payments = payments;
    }

    @Scheduled(fixedDelayString = "${outside.network.settle-every}")
    void settleDue() {
        polls.poll(() -> {
            for (var kind : Kind.values()) {
                while (payments.settleNext(kind)) {
                    // the next one
                }
            }
        });
    }
}
