package com.engineeringwithspringboot.showcase.topk.loancounter.counting;

import java.time.Instant;

/**
 * A record that makes no loan.
 *
 * @param requestKey null if the record doesn't say it as it should; {@code copy} likewise
 * @param loanedFrom when it can have been lent: from here until before {@code loanedTo}
 */
public record Unreadable(int partition, long offset, String requestKey, String copy, Instant loanedFrom, Instant loanedTo) {
}
