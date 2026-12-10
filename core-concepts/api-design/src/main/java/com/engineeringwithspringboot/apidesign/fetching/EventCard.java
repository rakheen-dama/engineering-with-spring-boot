package com.engineeringwithspringboot.apidesign.fetching;

import java.math.BigDecimal;
import java.time.Instant;

/** What the phone's event list shows per event: four fields. */
public record EventCard(String name, Instant startsAt, String venueName, BigDecimal lowestPrice) {

    public EventCard {
        // 45.00 from REST and 45.0 from GraphQL's Float are the same price.
        lowestPrice = lowestPrice == null ? null : lowestPrice.stripTrailingZeros();
    }
}
