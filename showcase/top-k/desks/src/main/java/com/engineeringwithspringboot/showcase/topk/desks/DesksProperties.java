package com.engineeringwithspringboot.showcase.topk.desks;

import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** The {@code desks.*} part of desks.yaml, which says what each is for. */
@ConfigurationProperties("desks")
public record DesksProperties(boolean demo, URI dueslipUrl, String passKey, String openingFigures, int firstLoans, Duration sealEvery,
                              Duration giveUpAfter, Duration retryFirst, Duration retryMost, Duration settleWithin, Duration countedWithin,
                              Duration lookEvery) {

    public DesksProperties {
        Secrets.require("DESK_PASS_KEY", passKey);
        if (demo && openingFigures.isBlank()) {
            throw new IllegalStateException("OPENING_FIGURES names no file: the desks have no titles to lend");
        }
    }

    @Override
    public String toString() {
        return "DesksProperties[" + dueslipUrl + ", demo " + demo + "]";
    }
}
