package com.engineeringwithspringboot.showcase.digitalwallet.funding.requests;

import java.time.Instant;

/** Something that happened to a top-up or cash-out, and when. {@code movementId}: the ledger's, if it moved money. */
public record Step(String step, Instant at, String movementId) {
}
