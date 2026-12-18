package com.engineeringwithspringboot.showcase.digitalwallet.funding.requests;

import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.Fact;
import java.util.List;

/** What a POST came to: the request as it is now, and whether this call made it or its key had been used before. */
public record Started(MoneyRequest request, boolean isNew, List<Fact> extraFacts) {

    public static Started now(MoneyRequest request, Fact... extraFacts) {
        return new Started(request, true, List.of(extraFacts));
    }

    public static Started before(MoneyRequest request) {
        return new Started(request, false, List.of());
    }
}
