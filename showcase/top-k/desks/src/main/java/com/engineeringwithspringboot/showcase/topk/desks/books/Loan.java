package com.engineeringwithspringboot.showcase.topk.desks.books;

import java.time.Instant;

/** A title and when it was lent, to the millisecond. */
public record Loan(String titleId, Instant loanedAt) {
}
