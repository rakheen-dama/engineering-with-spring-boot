package com.engineeringwithspringboot.showcase.topk.loancounter.counting;

import java.time.Instant;

/** @param receivedAt when it was handed in, by loan-ingest's clock */
public record Loan(String titleId, Instant loanedAt, Instant receivedAt) {
}
