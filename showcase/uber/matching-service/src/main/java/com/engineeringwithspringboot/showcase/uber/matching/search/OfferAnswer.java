package com.engineeringwithspringboot.showcase.uber.matching.search;

import java.time.Instant;

/**
 * What came of asking a driver.
 *
 * @param expiresAt only with OFFERED: until then they may answer
 */
public record OfferAnswer(Result result, Instant expiresAt) {

    public enum Result { OFFERED, DRIVER_BUSY, NOT_PUSHED, OFFER_OPEN, TOO_LATE, RIDE_CLOSED }

    public static OfferAnswer of(Result result) {
        return new OfferAnswer(result, null);
    }
}
