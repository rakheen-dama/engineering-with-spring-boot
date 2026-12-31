package com.engineeringwithspringboot.showcase.topk.loaningest.kafka;

/** A loan as it goes onto the topic (contracts/events/loan.schema.json). */
public record LoanEvent(String titleId, String loanedAt, String receivedAt) {
}
